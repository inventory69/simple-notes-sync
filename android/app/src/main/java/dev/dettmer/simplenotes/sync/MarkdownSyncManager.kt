package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.dettmer.simplenotes.models.ChecklistNesting
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.models.holdsLocalEdit
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isTemporary
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.listTreeOrNull
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import java.security.MessageDigest
import java.util.Collections
import java.util.Date
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * 🆕 v2.0.0: Extrahiert Markdown-Export/-Import-Logik aus WebDavSyncService.
 * Verantwortlich für alle Operationen mit notes-md/ auf dem WebDAV-Server.
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
internal class MarkdownSyncManager(
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val eTagCache: ETagCache,
    private val urlBuilder: SyncUrlBuilder,
    private val connectionManager: ConnectionManager,
    private val timestampManager: SyncTimestampManager,
    private val ioDispatcher: CoroutineDispatcher,
    private val folderStore: dev.dettmer.simplenotes.storage.FolderStore
) {
    companion object {
        private const val TAG = "MarkdownSyncManager"
        private const val MAX_FILENAME_LENGTH = 200
        private const val ETAG_PREVIEW_LENGTH = 8
        private const val CONTENT_PREVIEW_LENGTH = 50
        private const val SHORT_ID_LENGTH = 8

        /** 404 = Parent fehlt, 409 = Conflict (Parent-Collection existiert nicht). */
        private val MISSING_DIR_STATUS_CODES = setOf(404, 409)

        private const val FRONTMATTER_END = "\n---\n"
        private val FRONTMATTER_OPEN = Regex("""\A---(\r?\n)""")
    }

    /**
     * 🆕 v2.14.0: URLs der in diesem Sync-Zyklus selbst exportierten MD-Dateien. [importAll]
     * überspringt sie, bevor es sie herunterlädt — bisher wurde die Datei erst geladen und dann
     * anhand der ID aus dem YAML-Header verworfen.
     *
     * Synchronized, weil [exportSingle] aus parallelen Upload-Coroutinen läuft.
     */
    private val exportedThisCycle = Collections.synchronizedSet(mutableSetOf<String>())

    /** Setzt [exportedThisCycle] zurück. Ohne diesen Reset wüchse das Set über Syncs hinweg. */
    fun beginSyncCycle() = exportedThisCycle.clear()

    // ─────────────────────────────────────────────────────────────
    // Export
    // ─────────────────────────────────────────────────────────────

    /**
     * Exportiert einzelne Note als Markdown.
     *
     * 🔧 v1.9.0 (Opt 1): markdownDirExists-Parameter eliminiert redundanten exists()-Call
     * 🔧 v1.9.0 (Opt 6): MD-Content-Hash-Cache für Skip bei unverändertem Inhalt
     */
    fun exportSingle(webdav: WebDavClient, serverUrl: String, note: Note, markdownDirExists: Boolean = true) {
        // 🆕 v2.7.0 (Folders): Basis-md-Ordner sicherstellen, danach ggf. das Subdir der Notiz.
        val mdRootUrl = urlBuilder.getMarkdownUrl(serverUrl)
        if (!markdownDirExists) {
            if (!webdav.exists(mdRootUrl)) {
                webdav.createDirectory(mdRootUrl)
                Logger.d(TAG, "📁 Created notes-md/ directory")
            }
        }
        val mdUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, note.folderName)
        if (note.folderName != null) {
            try {
                webdav.createDirectory(mdUrl)
            } catch (e: Exception) {
                Logger.w(TAG, "createDirectory($mdUrl) failed (continuing): ${e.message}")
            }
        }

        // 🆕 v1.9.0 (Opt 6): MD-Content-Hash berechnen und mit Cache vergleichen
        val mdContentStr = rewriteAssetLinksForMdMirror(note.toMarkdown(), note.folderName)
        val mdContentBytes = mdContentStr.toByteArray()
        val mdHash = MessageDigest.getInstance("SHA-256")
            .digest(mdContentBytes)
            .joinToString("") { "%02x".format(it) }
        val cachedMdHash = prefs.getString("content_hash_md_${note.id}", null)
        val cachedMdETag = eTagCache.getMdETag(note.id)

        // 🐛 #211: Eine falsch benannte Kopie auch bei gleichem Inhalt neu schreiben.
        if (mdHash == cachedMdHash && cachedMdETag != null && !eTagCache.isMdCopyMisnamed(note.id)) {
            Logger.d(TAG, "   ⏭️ MD skip: ${note.title} (content unchanged)")
            return
        }

        val noteUrl = resolveExportUrl(webdav, serverUrl, note)

        // Upload
        val putETag = putMarkdown(webdav, noteUrl, mdContentBytes)
        exportedThisCycle.add(noteUrl)
        replacePreviousCopy(webdav, serverUrl, note.id, noteUrl)

        // 🆕 v1.9.0 (Opt 6): MD-Hash und E-Tag nach erfolgreichem Upload cachen
        // 🆕 v2.14.0: ETag aus der PUT-Antwort bevorzugen — PROPFIND nur als Fallback.
        try {
            val mdETag = putETag ?: webdav.list(noteUrl, 0).firstOrNull()?.etag
            prefs.edit {
                putString("content_hash_md_${note.id}", mdHash)
                if (mdETag != null) {
                    putString("etag_md_${note.id}", mdETag)
                }
            }
            Logger.d(TAG, "   ⚡ MD E-Tag cached: ${mdETag?.takeLast(ETAG_PREVIEW_LENGTH)}")
        } catch (e: Exception) {
            // Non-fatal: Hash trotzdem cachen für nächsten Content-Vergleich
            prefs.edit { putString("content_hash_md_${note.id}", mdHash) }
            Logger.w(TAG, "   ⚠️ MD E-Tag fetch failed: ${e.message}")
        }
    }

    /**
     * Liegt unter dem Titel-Dateinamen bereits die MD-Datei einer ANDEREN Notiz, weicht der
     * Export auf `<titel>_<kurz-id>.md` aus, ebenso, wenn dort ein Ordner liegt (`foo.md`, +1 PROPFIND
     * nur ohne lesbare ID). Fehler beim Check sind non-fatal, dann bleibt es beim Titel-Dateinamen.
     */
    private fun resolveExportUrl(webdav: WebDavClient, serverUrl: String, note: Note): String {
        val (noteUrlByTitle, noteUrlWithId) = copyUrls(serverUrl, note.folderName, note)
        val existingId = try {
            if (!webdav.exists(noteUrlByTitle)) return noteUrlByTitle
            readId(webdav, noteUrlByTitle)
        } catch (e: Exception) {
            Logger.w(TAG, "⚠️ Could not check existing file: ${e.message}")
            null
        }

        if (existingId == note.id || existingId == null && !isFolder(webdav, noteUrlByTitle)) return noteUrlByTitle

        Logger.d(TAG, "📝 Name is taken, using: $noteUrlWithId")
        return noteUrlWithId
    }

    private fun isFolder(webdav: WebDavClient, url: String): Boolean = try {
        webdav.list(url, 0).firstOrNull()?.isDirectory == true
    } catch (e: Exception) {
        Logger.w(TAG, "⚠️ Could not check for a folder at $url: ${e.message}")
        false
    }

    /** Wo die Kopie von [note] in [folder] liegen kann: `<titel>.md`, bei doppeltem Titel `<titel>_<kurz-id>.md`. */
    internal fun copyUrls(serverUrl: String, folder: String?, note: Note): List<String> {
        val title = sanitizeFilename(note.title)
        return listOf("$title.md", "${title}_${note.id.take(SHORT_ID_LENGTH)}.md")
            .map { urlBuilder.getMarkdownFileUrl(serverUrl, folder, it) }
    }

    /**
     * PUT der MD-Datei.
     *
     * 🆕 v2.14.0 Self-Heal: 404/409 heißt, das persistierte "notes-md/ existiert"-Flag ist stale.
     *
     * @return den ETag der PUT-Antwort, oder `null` wenn der Server keinen schickt.
     */
    private fun putMarkdown(webdav: WebDavClient, noteUrl: String, bytes: ByteArray): String? = try {
        webdav.put(noteUrl, bytes, "text/markdown")
    } catch (e: WebDavException) {
        if (e.statusCode in MISSING_DIR_STATUS_CODES) {
            connectionManager.markdownDirEnsured = false
            Logger.d(TAG, "🔄 markdownDirEnsured cleared (PUT → ${e.statusCode})")
        }
        throw e
    }

    /**
     * 🆕 v2.19.0: Die Kopie folgt der Notiz. Lag sie vorher unter einem anderen Pfad (Umbenennen,
     * Ordnerwechsel, Import einer Editor-Datei), wird die alte Datei gelöscht und der neue Pfad
     * gemerkt. Geht das gerade nicht, scheitert der Export: Der alte Pfad bleibt gemerkt, und der
     * nächste Sync holt beides nach.
     *
     * Die ID-Prüfung ([deleteOwnCopy], +1 GET nur bei Pfadwechsel) ist auch hier nötig: Ein
     * gemerkter Pfad kann aus [healStaleMirrors] stammen, und dort gehört die Titeldatei womöglich
     * einer Editor-Notiz, die noch nicht importiert ist.
     */
    private fun replacePreviousCopy(webdav: WebDavClient, serverUrl: String, noteId: String, noteUrl: String) {
        val previous = rememberedMdPath(noteId, serverUrl)
        if (previous != null && previous != noteUrl) deleteOwnCopy(webdav, previous, noteId)
        eTagCache.setMdPath(noteId, noteUrl)
    }

    /** Gemerkter Pfad der MD-Kopie, nur wenn er unter der MD-Wurzel des aktuellen Servers liegt. */
    private fun rememberedMdPath(noteId: String, serverUrl: String): String? =
        eTagCache.getMdPath(noteId)?.takeIf { it.startsWith(urlBuilder.getMarkdownUrl(serverUrl).trimEnd('/') + "/") }

    /**
     * 🐛 #211: Löscht [url] nur, wenn dort die Kopie von [noteId] liegt. Der Name allein beweist das nicht: Die Datei kann
     * einer Notiz mit gleichem Titel gehören, und ein Ordner darf `foo.md` heißen. Jede einzelne Kopie wird hierüber
     * gelöscht, +1 GET.
     *
     * @return `true`, wenn gelöscht wurde. `false`, wenn die Datei fehlt, einer anderen Notiz gehört oder der Server das
     *   Lesen oder Löschen auf Dauer ablehnt. Dann bleibt sie liegen, und die Löschung gilt als erledigt.
     * @throws java.io.IOException wenn ein späterer Versuch gelingen kann. Auftrag und gemerkter Pfad müssen dann bleiben.
     */
    fun deleteOwnCopy(webdav: WebDavClient, url: String, noteId: String): Boolean = unlessRefused(url, false) {
        (readId(webdav, url) == noteId && deleteIfPresent(webdav, url)).also {
            Logger.d(TAG, if (it) "🗑️ Removed MD copy of $noteId: $url" else "ℹ️ No MD copy of $noteId there: $url")
        }
    }

    /** [block], oder [otherwise], wenn der Server auf Dauer ablehnt. Was später gelingen kann, wirft. */
    private inline fun <T> unlessRefused(url: String, otherwise: T, block: () -> T): T = try {
        block()
    } catch (e: WebDavException) {
        if (e.isTemporary()) throw e
        Logger.w(TAG, "   ⚠️ MD copy left as is, server answered ${e.statusCode}: $url")
        otherwise
    }

    /** DELETE, 404-tolerant. @return `false`, wenn die Datei schon fehlte. */
    private fun deleteIfPresent(webdav: WebDavClient, url: String): Boolean = try {
        webdav.delete(url)
        true
    } catch (e: java.io.IOException) {
        if (!e.isWebDavNotFound()) throw e
        false
    }

    /**
     * 🆕 v2.9.0 (Trash): Löscht den Server-Markdown-Spiegel einer Notiz, die soeben in den
     * Papierkorb verschoben wurde. Spiegelt den MD-Delete-Block aus
     * [NoteDownloader.deleteFromServer], 404-tolerant.
     *
     * 🆕 v2.19.0: Der gemerkte Pfad hat Vorrang vor dem Titelpfad, der nach einer Umbenennung ins
     * Leere zeigt. Ohne gemerkten Pfad (die Kopie schrieb ein anderes Gerät) kommen beide Namen in Frage.
     *
     * Invalidiert anschließend MD-Content-Hash + E-Tag, damit ein späteres Restore die Datei neu
     * exportiert (sonst würde der Skip-per-Hash den Re-Export verschlucken).
     */
    fun deleteSingle(webdav: WebDavClient, serverUrl: String, note: Note) {
        val urls = rememberedMdPath(note.id, serverUrl)?.let(::listOf) ?: copyUrls(serverUrl, note.folderName, note)
        urls.any { deleteOwnCopy(webdav, it, note.id) }
        prefs.edit {
            remove("content_hash_md_${note.id}")
            remove("etag_md_${note.id}")
        }
        eTagCache.clearMdPath(note.id)
    }

    /**
     * Löscht die MD-Kopie von [note] in [folder], falls dort eine mit ihrer ID liegt. Für Notizen, die ein
     * anderes Gerät dorthin verschoben hat: deren Pfad ist hier nicht gemerkt, und die Titeldatei kann
     * einer anderen Notiz gehören.
     */
    fun deleteCopyIn(webdav: WebDavClient, serverUrl: String, folder: String?, note: Note) {
        try {
            copyUrls(serverUrl, folder, note).forEach { deleteOwnCopy(webdav, it, note.id) }
        } catch (e: java.io.IOException) {
            Logger.w(TAG, "⚠️ Could not remove the MD copy of ${note.id}: ${e.message}")
        }
    }

    /**
     * Exportiert ALLE lokalen Notizen als Markdown (Initial-Export).
     *
     * Wird beim ersten Aktivieren der Desktop-Integration aufgerufen.
     * Exportiert auch bereits synchronisierte Notizen.
     *
     * @return Anzahl exportierter Notizen
     */
    suspend fun exportAll(
        serverUrl: String,
        username: String,
        password: String,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withContext(ioDispatcher) {
        Logger.d(TAG, "🔄 Starting initial Markdown export for all notes...")

        val webdav = WebDavClient(
            ConnectionManager.buildHttpClient(
                connectionManager.getTimeoutMs(),
                username,
                password,
                TrustedCertificate.pin(prefs, serverUrl)
            )
        )

        try {
            val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)

            // Ordner sollte bereits existieren, aber Sicherheitscheck
            ensureMarkdownDirExists(webdav, serverUrl)

            // Hole ALLE lokalen Notizen (inklusive SYNCED)
            // 🆕 v2.9.0 (Trash): getrashte Notizen nicht exportieren — ihr MD-Spiegel wird beim
            // Trashen gelöscht (siehe deleteSingle), ein Re-Export würde ihn wiederbeleben.
            val allNotes = storage.loadAllNotes().filter { it.trashedAt == null }
            val totalCount = allNotes.size
            var exportedCount = 0

            Logger.d(TAG, "📝 Found $totalCount notes to export")

            // 🆕 v2.7.0 (Folders): Dedup pro Ordner; Subdir idempotent anlegen.
            val usedFilenamesByFolder = mutableMapOf<String?, MutableSet<String>>()
            val ensuredFolders = mutableSetOf<String>()

            allNotes.forEachIndexed { index, note ->
                try {
                    // Progress-Callback
                    onProgress(index + 1, totalCount)

                    val folderUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, note.folderName)
                    if (note.folderName != null && ensuredFolders.add(note.folderName)) {
                        try {
                            webdav.createDirectory(folderUrl)
                        } catch (e: Exception) {
                            Logger.w(TAG, "createDirectory($folderUrl) failed: ${e.message}")
                        }
                    }
                    val used = usedFilenamesByFolder.getOrPut(note.folderName) { mutableSetOf() }
                    val filename = getUniqueFilename(note, used) + ".md"
                    val noteUrl = urlBuilder.getMarkdownFileUrl(serverUrl, note.folderName, filename)

                    // Konvertiere zu Markdown
                    val mdContent = rewriteAssetLinksForMdMirror(note.toMarkdown(), note.folderName).toByteArray()

                    // Upload (überschreibt falls vorhanden)
                    // 🆕 v2.19.0: PUT-ETag merken — sonst erkennt importAll den eigenen Spiegel nicht.
                    webdav.put(noteUrl, mdContent, "text/markdown")?.let { etag ->
                        prefs.edit { putString("etag_md_${note.id}", etag) }
                    }
                    replacePreviousCopy(webdav, serverUrl, note.id, noteUrl)

                    exportedCount++
                    Logger.d(TAG, "   ✅ Exported [${index + 1}/$totalCount]: ${note.title} -> $filename")
                } catch (e: Exception) {
                    Logger.e(TAG, "❌ Failed to export ${note.title}: ${e.message}")
                    // Continue mit nächster Note (keine Abbruch bei Einzelfehlern)
                }
            }

            Logger.d(TAG, "✅ Initial export completed: $exportedCount/$totalCount notes")

            // ⚡ v1.3.1: Set lastSyncTimestamp to enable timestamp-based skip on next sync
            if (exportedCount > 0) {
                val timestamp = System.currentTimeMillis()
                prefs.edit { putLong("last_sync_timestamp", timestamp) }
                Logger.d(TAG, "💾 Set lastSyncTimestamp after initial export (enables fast next sync)")
            }

            return@withContext exportedCount
        } finally {
            // 🐛 FIX: Connection Leak — WebDavClient explizit schließen
            webdav.close()
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Auto-Import
    // ─────────────────────────────────────────────────────────────

    /**
     * Auto-import Markdown files during regular sync.
     * Called automatically if KEY_MARKDOWN_AUTO_IMPORT is enabled.
     *
     * 🆕 v1.11.0: excludeNoteIds verhindert Re-Import von soeben exportierten Dateien.
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    @Suppress("NestedBlockDepth", "LoopWithTooManyJumpStatements", "CyclomaticComplexMethod", "LongMethod")
    suspend fun importAll(webdav: WebDavClient, serverUrl: String, excludeNoteIds: Set<String> = emptySet()): Int {
        return try {
            Logger.d(TAG, "📝 Importing Markdown files...")

            val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)

            // 🆕 v2.14.0: Ist das Verzeichnis für die aktuelle Server-Config schon verifiziert,
            // spart der Short-Circuit den HEAD. Ein zwischenzeitlich gelöschtes notes-md/ fällt
            // beim folgenden list() auf und heilt das Flag dort.
            if (!connectionManager.markdownDirEnsured && !webdav.exists(mdUrl)) {
                Logger.d(TAG, "   ⚠️ notes-md/ directory not found - skipping")
                return 0
            }

            // 🆕 v2.14.0: Einmal pro Server-Config statt bei jedem Import — spart ein PROPFIND
            // auf das komplette WebDAV-Root. Siehe [ConnectionManager.staleRootCleaned].
            if (!connectionManager.staleRootCleaned) {
                cleanupStaleRoot(webdav, serverUrl)
                connectionManager.staleRootCleaned = true
            }

            val mdItems = collectMdItems(webdav, serverUrl)
            val mdResources = mdItems.map { it.resource } // für bestehende Logs/Counts
            val listedUrls = mdItems.mapTo(mutableSetOf()) { it.fileUrl }

            var importedCount = 0
            var skippedCount = 0

            Logger.d(TAG, "   📂 Found ${mdResources.size} markdown files")

            // ⚡ v1.3.1: Performance-Optimierung - Letzten Sync-Zeitpunkt holen
            val lastSyncTime = timestampManager.getLast()
            Logger.d(TAG, "   📅 Last sync: ${Date(lastSyncTime)}")

            // 🆕 v2.28.0: Kopien, die auf eine Entscheidung warten. Hat sie jemand neu geschrieben, muss der Import sie
            // ansehen, auch wenn die Notiz selbst in diesem Sync schon neu kam. Sonst bliebe der Konflikt stehen.
            val heldCopies = storage.loadAllNotes().filter { it.syncStatus == SyncStatus.CONFLICT }
                .mapNotNull { note -> eTagCache.getHeldMd(note.id)?.let { eTagCache.getMdPath(note.id) to it } }.toMap()
            val rewritten = mdItems.filter { it.fileUrl in heldCopies && !etagsMatch(it.resource.etag, heldCopies[it.fileUrl]) }

            // 🔧 v1.11.0: Fast-Path — wenn alle Dateien älter als letzter Sync sind,
            // überspringe die gesamte Schleife und zeige keine IMPORTING_MARKDOWN-Phase.
            if (lastSyncTime > 0 && rewritten.isEmpty()) {
                val allUnchanged = mdResources.all { resource ->
                    val serverModifiedTime = resource.modified?.time ?: 0L
                    serverModifiedTime <= lastSyncTime
                }
                if (allUnchanged) {
                    Logger.d(TAG, "   ⏭️ All ${mdResources.size} markdown files unchanged since last sync (fast-path)")
                    Logger.d(TAG, "   📊 Markdown import complete: 0 imported, ${mdResources.size} skipped (fast-path)")
                    return 0
                }
            }

            var processedCount = 0
            var importPhaseStarted = false
            for (mdItem in mdItems) {
                val resource = mdItem.resource
                processedCount++
                try {
                    val serverModifiedTime = resource.modified?.time ?: 0L

                    // ⚡ v1.3.1: PERFORMANCE - Skip wenn Datei seit letztem Sync nicht geändert wurde
                    val seen = mdItem.fileUrl in heldCopies || lastSyncTime > 0 && serverModifiedTime <= lastSyncTime
                    if (seen && mdItem !in rewritten) {
                        skippedCount++
                        Logger.d(TAG, "   ⏭️ Skipping ${resource.path}: not modified since last sync")
                        continue
                    }

                    // 🆕 v2.14.0: In diesem Zyklus selbst exportiert → gar nicht erst laden.
                    // Die ID-Prüfung gegen excludeNoteIds weiter unten bleibt als zweite
                    // Verteidigungslinie (greift, wenn eine Titeländerung den Pfad verschoben hat).
                    if (mdItem.fileUrl in exportedThisCycle) {
                        skippedCount++
                        Logger.d(TAG, "   ⏭️ Skipping ${resource.path}: just exported in this sync cycle")
                        continue
                    }

                    Logger.d(TAG, "   🔍 Processing: ${resource.path}, modified=${resource.modified}")

                    // Build full URL
                    val mdFileUrl = mdItem.fileUrl

                    // Download MD content
                    val mdContent = webdav.get(mdFileUrl).use { it.bufferedReader().readText() }
                    Logger.d(TAG, "      Downloaded ${mdContent.length} chars")

                    // 🔧 v1.7.2 (IMPL_014): Server mtime übergeben für korrekte Timestamp-Sync
                    val mdNote = Note.fromMarkdown(mdContent, serverModifiedTime)
                    if (mdNote == null) {
                        Logger.w(TAG, "      ⚠️ Failed to parse ${resource.path} - fromMarkdown returned null")
                        continue
                    }

                    // 🐛 #211: Die Kopie schrieb ein anderes Gerät. Ohne ihren Pfad bliebe sie beim Umbenennen liegen.
                    if (rememberedMdPath(mdNote.id, serverUrl) !in listedUrls) eTagCache.setMdPath(mdNote.id, mdFileUrl)

                    // FIX-05 (v2.2.0): Checklist-Import-Logging + Korruptions-Warnung
                    if (mdNote.noteType == NoteType.CHECKLIST) {
                        Logger.d(TAG, "      📋 Checklist import: title='${mdNote.title}', items=${mdNote.checklistItems?.size ?: 0}")
                        if (mdNote.title.contains("[ ]") || mdNote.title.contains("[x]") || mdNote.title.contains("[X]")) {
                            @Suppress("MagicNumber")
                            val previewLength = 200
                            Logger.e(TAG, "🚨 CORRUPTION WARNING: Checklist pattern in title after parse: '${mdNote.title}'")
                            Logger.e(TAG, "🚨 Source: ${resource.path}, first $previewLength chars: ${mdContent.take(previewLength)}")
                        }
                    }

                    // 🆕 v1.11.0: Skip Markdown files whose note ID was just exported in this sync cycle.
                    if (mdNote.id in excludeNoteIds && mdItem !in rewritten) {
                        skippedCount++
                        Logger.d(
                            TAG,
                            "   ⏭️ Skipping ${resource.path}: excluded this cycle (just exported or JSON taken from server, " +
                                "ID=${mdNote.id})"
                        )
                        continue
                    }

                    // 🆕 v2.19.0: Unser eigener, seit dem Export unveränderter Spiegel trägt keine
                    // externe Änderung. Der mtime-Filter oben vergleicht Server- mit Geräte-Uhr und
                    // lässt ihn bei Uhrenversatz durch; ohne diese Prüfung überschrieb er eine
                    // neuere Server-JSON (Force-Zweig + Re-Upload).
                    if (etagsMatch(resource.etag, eTagCache.getMdETag(mdNote.id))) {
                        skippedCount++
                        Logger.d(TAG, "   ⏭️ Skipping ${resource.path}: own mirror, unchanged since export (E-Tag match)")
                        continue
                    }

                    // v1.4.0 FIX: Validierung - leere TEXT-Notizen nicht importieren wenn lokal Content existiert
                    val localNote = storage.loadNote(mdNote.id)
                    // Unterpunkte: flache Datei übernimmt die Struktur der lokalen JSON (ChecklistNesting.withLevelsFrom)
                    val mdChecklist = ChecklistNesting.withLevelsFrom(mdNote.checklistItems, localNote?.checklistItems)
                    // 🆕 v2.7.0 (Folders): Verzeichnis ist autoritativ für folderName.
                    val mdNoteFoldered = mdNote.copy(folderName = mdItem.folder, checklistItems = mdChecklist)
                    if (mdNote.noteType == NoteType.TEXT &&
                        mdNote.content.isBlank() &&
                        localNote != null &&
                        localNote.content.isNotBlank()
                    ) {
                        Logger.w(
                            TAG,
                            "      ⚠️ Skipping ${resource.path}: " +
                                "MD content empty but local has content - likely parse error!"
                        )
                        continue
                    }

                    Logger.d(
                        TAG,
                        "      Parsed: id=${mdNote.id}, title=${mdNote.title}, " +
                            "updatedAt=${Date(mdNote.updatedAt)}, " +
                            "content=${mdNote.content.take(CONTENT_PREVIEW_LENGTH)}..."
                    )

                    Logger.d(
                        TAG,
                        "      Local note: " + if (localNote == null) {
                            "NOT FOUND"
                        } else {
                            "exists, updatedAt=${Date(localNote.updatedAt)}, " +
                                "syncStatus=${localNote.syncStatus}"
                        }
                    )

                    Logger.d(
                        TAG,
                        "      Comparison: mdUpdatedAt=${mdNote.updatedAt}, " +
                            "localUpdated=${localNote?.updatedAt ?: 0L}"
                    )

                    // 🔧 v1.8.2 (IMPL_025): Semantischer Content-Vergleich
                    // Unterpunkte: die Ebene zählt mit, beide Seiten normalisiert (Keep-Ebenen, Invariante)
                    val mdItems = mdChecklist.orEmpty()
                    val localItems = ChecklistNesting.normalize(localNote?.checklistItems.orEmpty().sortedBy { it.order })
                    val checklistContentEqual = when {
                        mdItems.size != localItems.size -> false
                        mdItems.isEmpty() && localItems.isEmpty() -> true
                        else -> mdItems.zip(localItems).all { (md, local) ->
                            md.text == local.text &&
                                md.isChecked == local.isChecked &&
                                md.order == local.order &&
                                md.indentationLevel == local.indentationLevel
                        }
                    }

                    // 🔧 v1.8.2 (IMPL_025 Edit 25.8): Für Checklisten NUR checklistItems vergleichen!
                    val contentChanged = localNote != null &&
                        when (mdNote.noteType) {
                            NoteType.CHECKLIST -> {
                                mdNote.title != localNote.title || !checklistContentEqual
                            }
                            else -> {
                                mdNote.content.trim() != localNote.content.trim() ||
                                    mdNote.title != localNote.title
                            }
                        }

                    if (contentChanged) {
                        Logger.d(TAG, "      📝 Content differs from local!")
                    }

                    importPhaseStarted = true
                    SyncStateManager.updateProgress(
                        phase = SyncPhase.IMPORTING_MARKDOWN,
                        current = processedCount,
                        total = mdResources.size,
                        currentFileName = resource.name
                    )

                    // 🆕 v2.19.0: Neue und per LWW übernommene MD-Fassungen als PENDING speichern, nur
                    // dann bringt der Re-Upload (Step 6) die JSON auf den Server. Mit SYNCED trashte der
                    // nächste Sync eine neue Notiz bzw. die Editor-Änderung erreichte die JSON nie.
                    val held = localNote?.syncStatus == SyncStatus.CONFLICT && eTagCache.getHeldMd(mdNote.id) != null
                    if (held) eTagCache.setHeldMd(mdNote.id, resource.etag)
                    when {
                        localNote == null -> {
                            storage.saveNote(mdNoteFoldered.copy(syncStatus = SyncStatus.PENDING))
                            eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                            writeBackId(webdav, mdItem.fileUrl, mdContent, mdNote.id)
                            importedCount++
                            Logger.d(TAG, "   ✅ Imported new from Markdown: ${mdNote.title}")
                            ActivityLog.log(
                                ActivityLog.Op.CREATE,
                                ActivityLog.Src.REMOTE,
                                id = mdNoteFoldered.id,
                                title = mdNote.title,
                                folder = mdNoteFoldered.folderName,
                                why = "markdown_import"
                            )
                        }
                        localNote.syncStatus == SyncStatus.SYNCED &&
                            !contentChanged &&
                            localNote.updatedAt >= mdNote.updatedAt -> {
                            skippedCount++
                            Logger.d(
                                TAG,
                                "   ⏭️ Skipped ${mdNote.title}: content identical " +
                                    "(local=${localNote.updatedAt}, md=${mdNote.updatedAt})"
                            )
                        }
                        held && !contentChanged -> {
                            // Die Kopie ist wieder ganz. Wer die Notiz inzwischen hier bearbeitet hat, lädt sie hoch.
                            val edited = localNote.textHash() != eTagCache.getBaseHash(mdNote.id)
                            storage.saveNote(localNote.copy(syncStatus = if (edited) SyncStatus.PENDING else SyncStatus.SYNCED))
                            eTagCache.clearHeldMd(mdNote.id)
                            Logger.i(TAG, "   ✅ Markdown copy is complete again, conflict cleared: ${mdNote.id}")
                        }
                        // 🆕 v2.28.0: Abgerissener Upload oder am Ende gekürzt, das sieht gleich aus. Übernehmen kostete
                        // im ersten Fall den Rest der Notiz auf allen Geräten, also entscheidet der Nutzer.
                        contentChanged &&
                            lastSyncTime > 0 &&
                            localNote.syncStatus == SyncStatus.SYNCED &&
                            localNote.trashedAt == null &&
                            isBeginningOfCopy(mdContent, mdNote, localNote, mdItem.folder) -> {
                            storage.saveNote(localNote.copy(syncStatus = SyncStatus.CONFLICT))
                            eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                            eTagCache.setHeldMd(mdNote.id, resource.etag)
                            Logger.w(TAG, "   ⚠️ Conflict: ${resource.path} is only the beginning of ${mdNote.id}")
                            ActivityLog.log(
                                ActivityLog.Op.CONFLICT,
                                ActivityLog.Src.REMOTE,
                                id = mdNote.id,
                                title = localNote.title,
                                folder = localNote.folderName,
                                why = "markdown_shortened"
                            )
                        }
                        // 🆕 v2.9.0 (Trash): trashedAt == null guarden — sonst würde eine veraltete
                        // MD-Datei eine getrashte Notiz über diesen Force-Import-Pfad wiederbeleben.
                        // Ein echt neuerer MD-Import (nächster Branch, LWW) darf bewusst un-trashen.
                        // 🆕 v2.19.0: Ohne Sync-Basis (lastSync == 0 nach Restore/Cache-Räumung, dann
                        // fehlt auch der MD-E-Tag) ist eine externe Änderung nicht von einem veralteten
                        // Spiegel zu unterscheiden → nicht erzwingen, der LWW-Zweig entscheidet.
                        contentChanged &&
                            lastSyncTime > 0 &&
                            localNote.syncStatus == SyncStatus.SYNCED &&
                            localNote.trashedAt == null -> {
                            // 🔧 Force-import of changed MD content fires regardless of timestamp.
                            // When the MD timestamp is tied with (or older than) local, the JSON hash
                            // stays unchanged → the uploader skips the re-upload → endless import loop.
                            // Bump updatedAt so the re-upload actually happens and the note converges.
                            // (A genuinely newer MD keeps its own timestamp.)
                            val mergedUpdatedAt = if (mdNote.updatedAt > localNote.updatedAt) {
                                mdNote.updatedAt
                            } else {
                                System.currentTimeMillis()
                            }
                            val merged = mdNoteFoldered.copy(
                                syncStatus = SyncStatus.PENDING,
                                updatedAt = mergedUpdatedAt,
                                contentUpdatedAt = mergedUpdatedAt, // 🆕 v2.21.0: Inhalt hat sich geändert
                                isPinned = mdNote.isPinned ?: localNote.isPinned,
                                color = mdNote.color ?: localNote.color,
                                archivedAt = mdNote.archivedAt ?: localNote.archivedAt // 🆕 v2.11.0 (Archive)
                            )
                            storage.saveNote(merged)
                            eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                            importedCount++
                            Logger.d(
                                TAG,
                                "   ✅ Imported changed content (marked PENDING for JSON sync): ${mdNote.title}"
                            )
                        }
                        mdNote.updatedAt > localNote.updatedAt -> {
                            Logger.d(TAG, "      Decision: Markdown has newer timestamp!")
                            if (localNote.syncStatus.holdsLocalEdit) {
                                storage.saveNote(localNote.copy(syncStatus = SyncStatus.CONFLICT))
                                Logger.w(TAG, "   ⚠️ Conflict: Markdown vs local pending: ${mdNote.id}")
                            } else {
                                // 🆕 v2.21.0: Neuer kann die MD-Fassung auch nur durch Verschieben/Pin am
                                // Desktop sein. Dann bleibt die Inhaltszeit, sonst überschriebe der
                                // PENDING-Re-Upload sie am Server für alle Clients.
                                val contentUpdatedAt = if (contentChanged) mdNote.updatedAt else localNote.editedAt
                                storage.saveNote(
                                    mdNoteFoldered.copy(syncStatus = SyncStatus.PENDING, contentUpdatedAt = contentUpdatedAt)
                                )
                                eTagCache.setMdPath(mdNote.id, mdItem.fileUrl)
                                importedCount++
                                Logger.d(TAG, "   ✅ Updated from Markdown (newer timestamp): ${mdNote.title}")
                            }
                        }
                        else -> {
                            skippedCount++
                            Logger.d(
                                TAG,
                                "   ⏭️ Skipped ${mdNote.title}: local is newer or pending " +
                                    "(local=${localNote.updatedAt}, md=${mdNote.updatedAt})"
                            )
                        }
                    }
                } catch (e: Exception) {
                    Logger.e(TAG, "   ⚠️ Failed to import ${resource.path}", e)
                    // Continue with other files
                }
            }

            Logger.d(TAG, "   📊 Markdown import complete: $importedCount imported, $skippedCount skipped (unchanged)")
            importedCount
        } catch (e: Exception) {
            Logger.e(TAG, "❌ Markdown import failed", e)
            0
        }
    }

    /**
     * 🆕 v2.28.0: Ist die Datei nur ein Anfang der Kopie, die [local] heute ergäbe? Dann ist ihr Upload abgerissen, oder
     * jemand hat in einem anderen Editor das Ende gelöscht. Eine neuere Zeit im Kopf ist sicher eine Bearbeitung: Beide
     * Apps laden zuerst die JSON hoch und schreiben dieselbe Zeit in die Kopie.
     *
     * Der Kopf zählt nicht mit, die Apps schreiben ihn nicht ganz gleich. Ein Abriss mitten in einem Zeichen hinterlässt
     * beim Lesen U+FFFD.
     */
    private fun isBeginningOfCopy(file: String, parsed: Note, local: Note, folder: String?): Boolean {
        val found = file.substringAfter(FRONTMATTER_END).trimEnd('\uFFFD')
        val whole = rewriteAssetLinksForMdMirror(local.toMarkdown(), folder).substringAfter(FRONTMATTER_END)
        return parsed.updatedAt <= local.updatedAt && found.length < whole.length && whole.startsWith(found)
    }

    private data class MdItem(
        val resource: WebDavResource,
        val fileUrl: String,
        val folder: String?
    )

    /**
     * 🆕 v2.7.0 (Folders): Root-md + alle Subdirs einsammeln, Local-only-Ordner ausgenommen.
     * 🆕 v2.14.0: Deep-PROPFIND statt 1+N (siehe [listTreeOrNull]); `null` → klassisch pro Ordner.
     * Ein Fehler beim Root-Listing wirft, ein Fehler in einem Unterordner überspringt nur ihn.
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand aus importAll, v2.19.0 nur herausgelöst)
    @Suppress("CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
    private fun collectMdItems(webdav: WebDavClient, serverUrl: String): List<MdItem> {
        val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)
        val mdItems = mutableListOf<MdItem>()
        val deepTree = if (connectionManager.deepPropfindRefused) {
            null
        } else {
            webdav.listTreeOrNull(mdUrl) { connectionManager.deepPropfindRefused = true }
        }
        val rootList = deepTree?.get(null) ?: webdav.list(mdUrl)
        rootList.filter { !it.isDirectory && it.name.endsWith(".md") }.forEach {
            mdItems.add(MdItem(it, urlBuilder.getMarkdownFileUrl(serverUrl, null, it.name), null))
        }
        val mdSubDirs = rootList.filter { res ->
            res.isDirectory &&
                res.name.isNotBlank() &&
                res.name != "/" &&
                !mdUrl.trimEnd('/').endsWith("/" + res.name)
        }
        val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
        for (dir in mdSubDirs) {
            val folder = dev.dettmer.simplenotes.utils.FolderNameValidator.sanitize(dir.name) ?: continue
            if (folder.lowercase() in localOnlyFolders) {
                Logger.d(TAG, "   ⏭️ Skipping local-only folder (MD): $folder")
                continue
            }
            val folderUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, folder)
            val sub = deepTree?.get(dir.name) ?: try {
                webdav.list(folderUrl)
            } catch (e: Exception) {
                Logger.w(TAG, "   ⚠️ list($folderUrl) failed: ${e.message}")
                continue
            }
            sub.filter { !it.isDirectory && it.name.endsWith(".md") }.forEach {
                mdItems.add(MdItem(it, urlBuilder.getMarkdownFileUrl(serverUrl, folder, it.name), folder))
            }
        }
        return mdItems
    }

    // ─────────────────────────────────────────────────────────────
    // Einmaliger Aufräumlauf (v2.19.0)
    // ─────────────────────────────────────────────────────────────

    /**
     * 🆕 v2.19.0: Räumt MD-Kopien weg, die ältere Versionen beim Umbenennen oder Löschen haben
     * liegen lassen. Läuft einmal pro Server-Config ([ConnectionManager.mdMirrorsHealed]),
     * danach 0 Requests.
     *
     * Gelöscht wird nur eindeutig:
     * - ein älterer Zwilling einer lokalen Notiz, deren erwartete Datei nachweislich ihr gehört
     *   und nicht älter ist (`modified`). Ein Gerät mit alter App kann nach einer Umbenennung,
     *   die hier noch nicht angekommen ist, die neuere Datei schreiben, die bleibt deshalb stehen.
     * - die Kopie einer lokal unbekannten Notiz, die im Deletion-Tracker steht.
     *
     * Alles andere bleibt. Liegt die einzige Kopie einer Notiz unter einem alten Namen, wird sie
     * als Pfad gemerkt, der nächste Export zieht sie dann über [replacePreviousCopy] um.
     *
     * @return Notizen, deren Kopie dieses Gerät geschrieben hat und die weg ist ([forgetLostCopies]).
     */
    // ponytail: ein GET je nicht erwarteter Datei, einmal pro Config. Bei sehr vielen Editor-Dateien
    // teuer, dann nur Dateien mit `modified` vor dem Upgrade prüfen.
    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth")
    suspend fun healStaleMirrors(webdav: WebDavClient, serverUrl: String): Set<String> {
        if (connectionManager.mdMirrorsHealed) return emptySet()
        val items = try {
            collectMdItems(webdav, serverUrl)
        } catch (e: Exception) {
            Logger.w(TAG, "⚠️ MD mirror heal: listing failed, retrying next sync: ${e.message}")
            return emptySet()
        }
        val byUrl = items.associateBy { it.fileUrl }
        val allNotes = storage.loadAllNotes()
        val knownIds = allNotes.mapTo(mutableSetOf()) { it.id }
        val active = allNotes.filter { it.trashedAt == null }
        val activeIds = active.mapTo(mutableSetOf()) { it.id }

        // Erwartete Datei je Notiz: gemerkter Pfad, sonst `<titel>_<kurz-id>.md` (eindeutig), sonst
        // Titelpfad. Beanspruchen zwei Notizen dieselbe Datei, gilt sie für keine als erwartet.
        val claimed = active.mapNotNull { note ->
            (listOfNotNull(rememberedMdPath(note.id, serverUrl)) + copyUrls(serverUrl, note.folderName, note).reversed())
                .firstOrNull { it in byUrl }?.let { note.id to it }
        }
        val claimCount = claimed.groupingBy { it.second }.eachCount()
        val expected = claimed.filter { claimCount[it.second] == 1 }.toMap()
        expected.forEach { (id, url) ->
            if (eTagCache.getMdPath(id) != url) eTagCache.setMdPath(id, url)
        }

        val expectedUrls = expected.values.toSet()
        val candidatesById = items.filter { it.fileUrl !in expectedUrls }
            .mapNotNull { item -> readFrontmatterId(webdav, item.fileUrl)?.let { it to item } }
            .groupBy({ it.first }, { it.second })

        val tracker = storage.loadDeletionTracker()
        var removed = 0
        for ((id, candidates) in candidatesById) {
            val expectedItem = expected[id]?.let { byUrl[it] }
            val stale = when {
                expectedItem != null -> {
                    val expectedModified = expectedItem.resource.modified?.time
                    val older = candidates.filter { c ->
                        val m = c.resource.modified?.time
                        expectedModified != null && m != null && m <= expectedModified
                    }
                    // Erst jetzt die erwartete Datei prüfen: nur sie belegt, dass die Notiz woanders liegt.
                    if (older.isNotEmpty() && readFrontmatterId(webdav, expectedItem.fileUrl) == id) older else emptyList()
                }
                id !in knownIds && tracker.isDeleted(id) -> candidates
                else -> {
                    if (id in activeIds && candidates.size == 1) {
                        eTagCache.setMdPath(id, candidates.single().fileUrl)
                        Logger.d(TAG, "   📌 Only MD copy under an old name, remembered: ${candidates.single().fileUrl}")
                    }
                    emptyList()
                }
            }
            for (item in stale) {
                try {
                    if (deleteIfPresent(webdav, item.fileUrl)) {
                        removed++
                        Logger.d(TAG, "   🗑️ Removed stale MD copy: ${item.fileUrl}")
                    }
                } catch (e: Exception) {
                    Logger.w(TAG, "   ⚠️ Could not remove stale MD copy ${item.fileUrl}: ${e.message}")
                }
            }
        }
        val found = claimed.mapTo(mutableSetOf()) { it.first } + candidatesById.keys
        val lost = forgetLostCopies(webdav, serverUrl, active.filter { it.id !in found })
        connectionManager.mdMirrorsHealed = true
        val checked = candidatesById.values.sumOf { it.size }
        Logger.i(TAG, "🧹 MD mirror heal: ${items.size} files, $checked checked, $removed removed, ${lost.size} lost")
        return lost
    }

    /**
     * 🐛 #211: Ein `DELETE` auf den Ordner nahm die Kopien aller Notizen darin mit. Der Export überspringt sie seitdem, weil
     * sich ihr Inhalt nicht geändert hat. Hier wird dieser Stand vergessen, der Aufrufer exportiert sie neu.
     *
     * Der HEAD je Notiz ist nötig: Scheitert das Listing eines Ordners, fehlen seine Dateien nur in der Liste, und ein
     * Export überschriebe, was am PC geändert wurde.
     */
    private fun forgetLostCopies(webdav: WebDavClient, serverUrl: String, unlisted: List<Note>): Set<String> {
        val lost = unlisted.filter { note ->
            eTagCache.getMdETag(note.id) != null &&
                try {
                    !webdav.exists(rememberedMdPath(note.id, serverUrl) ?: copyUrls(serverUrl, note.folderName, note).first())
                } catch (e: Exception) {
                    Logger.w(TAG, "   ⚠️ Could not check the MD copy of ${note.id}: ${e.message}")
                    false
                }
        }.mapTo(mutableSetOf()) { it.id }
        prefs.edit {
            lost.forEach {
                remove("content_hash_md_$it")
                remove("etag_md_$it")
            }
        }
        return lost
    }

    /**
     * 🆕 v2.19.0: Eine Editor-Datei ohne `id` bekäme bei jedem Einlesen eine neue Zufalls-ID. Jede
     * Bearbeitung, jeder Restore und jedes weitere Gerät legte dann eine Dublette an. Deshalb wird
     * die ID beim Erstimport zurückgeschrieben (+1 PUT, nur für solche Dateien). Danach erkennt
     * [replacePreviousCopy] die Datei als eigene Kopie. Ein Fehler lässt den Import stehen.
     */
    private fun writeBackId(webdav: WebDavClient, url: String, content: String, id: String) {
        val withId = withFrontmatterId(content, id) ?: return
        try {
            webdav.put(url, withId.toByteArray(), "text/markdown")
            Logger.d(TAG, "   🆔 Wrote id back to $url")
        } catch (e: Exception) {
            Logger.w(TAG, "   ⚠️ Could not write id back to $url: ${e.message}")
        }
    }

    /**
     * Setzt `id: <id>` als erste Frontmatter-Zeile, Zeilenende wie in der Datei. `null`, wenn das
     * Frontmatter schon einen `id`-Schlüssel hat (gleiche Schlüssellogik wie [Note.fromMarkdown]).
     */
    internal fun withFrontmatterId(content: String, id: String): String? {
        val open = FRONTMATTER_OPEN.find(content) ?: return null
        val yaml = content.substring(open.range.last + 1).substringBefore("\n---")
        if (yaml.lineSequence().any { it.substringBefore(":", "").trim() == "id" }) return null
        return content.substring(0, open.range.last + 1) + "id: $id" + open.groupValues[1] +
            content.substring(open.range.last + 1)
    }

    /** `id` aus dem Frontmatter der Datei, `null` bei fehlender ID oder Fehler. */
    private fun readFrontmatterId(webdav: WebDavClient, url: String): String? = try {
        readId(webdav, url)
    } catch (e: Exception) {
        Logger.w(TAG, "   ⚠️ Could not read $url: ${e.message}")
        null
    }

    /** Wie [readFrontmatterId], Fehler werfen. */
    private fun readId(webdav: WebDavClient, url: String): String? =
        frontmatterId(webdav.get(url).use { it.bufferedReader().readText() })

    // ─────────────────────────────────────────────────────────────
    // Utilities
    // ─────────────────────────────────────────────────────────────

    /**
     * 🆕 Bild-Attachments: Der MD-Mirror liegt in `<syncFolder>-md/[<folder>/]<note>.md`, der
     * Asset-Ordner als Geschwister von `<syncFolder>/` — also `../<syncFolder>-assets/<name>`
     * von einer Root-Notiz aus, `../../<syncFolder>-assets/<name>` aus einem Notiz-Ordner heraus.
     * Reines String-Replace: Content-Referenzen bleiben im JSON `.assets/<name>`, nur der
     * exportierte MD-Spiegel bekommt den relativen Pfad, den externe Viewer auflösen können.
     */
    private fun rewriteAssetLinksForMdMirror(content: String, folderName: String?): String {
        val syncFolderName = prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME)
            ?: Constants.DEFAULT_SYNC_FOLDER_NAME
        val depthPrefix = if (folderName != null) "../../" else "../"
        return content.replace("](.assets/", "]($depthPrefix$syncFolderName${SyncUrlBuilder.ASSETS_SUFFIX}/")
    }

    /**
     * `id:` aus dem YAML-Frontmatter; `id` darf die erste Zeile sein. Nur aus dem Kopf und immer der ganze Wert, davon
     * hängt das Löschen ab ([deleteOwnCopy]). Dem Kopf darf das Ende fehlen, so sieht ein abgerissener Upload aus.
     */
    internal fun frontmatterId(content: String): String? = content.lineSequence().map { it.trimEnd() }
        .takeIf { it.first() == "---" }
        ?.drop(1)?.takeWhile { it != "---" }
        ?.firstOrNull { it.substringBefore(":", "").trim() == "id" }
        ?.substringAfter(":")?.trim()?.ifEmpty { null }

    /**
     * Sanitize Filename für sichere Dateinamen.
     * Entfernt Windows/Linux-verbotene Zeichen, begrenzt Länge.
     */
    fun sanitizeFilename(title: String): String {
        return title
            .replace(Regex("[<>:\"/\\\\|?*]"), "_")
            .replace(Regex("\\s+"), " ")
            .take(MAX_FILENAME_LENGTH)
            .trim('_', ' ')
    }

    /**
     * Generiert eindeutigen Markdown-Dateinamen für eine Notiz.
     * Bei Duplikaten wird die Note-ID als Suffix angehängt.
     */
    fun getUniqueFilename(note: Note, usedFilenames: MutableSet<String>): String {
        val baseFilename = sanitizeFilename(note.title)

        return if (usedFilenames.contains(baseFilename)) {
            val shortId = note.id.take(8)
            val uniqueFilename = "${baseFilename}_$shortId"
            usedFilenames.add(uniqueFilename)
            uniqueFilename
        } else {
            usedFilenames.add(baseFilename)
            baseFilename
        }
    }

    /**
     * Deletes all Markdown files in [folder] whose YAML frontmatter carries [noteId].
     * Used when local note is deleted and title is unavailable.
     *
     * 🆕 v2.19.0: alle Treffer statt nur des ersten, ältere Versionen hinterließen Zwillinge.
     *
     * @return ob etwas gelöscht wurde. Fehler wie bei [deleteOwnCopy].
     */
    suspend fun deleteAllByNoteId(webdav: WebDavClient, serverUrl: String, folder: String?, noteId: String): Boolean =
        withContext(ioDispatcher) {
            Logger.d(TAG, "🔍 Scanning MD files for ID: $noteId")
            val mdUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, folder)
            unlessRefused(mdUrl, emptyList()) { webdav.list(mdUrl) }
                .filter { !it.isDirectory && it.name.endsWith(".md") }
                .count { deleteOwnCopy(webdav, urlBuilder.getMarkdownFileUrl(serverUrl, folder, it.name), noteId) } > 0
        }

    /**
     * 🔧 v1.8.2: One-time cleanup of stale "/" directory at WebDAV root.
     */
    fun cleanupStaleRoot(webdav: WebDavClient, serverUrl: String) {
        try {
            val rootUrl = serverUrl.trimEnd('/')
            Logger.d(TAG, "   🔍 Scanning root for stale '/' directory")
            val rootResources = webdav.list(rootUrl)
            // 🔒 v2.14.0: Nur zählen, nicht auflisten. Das Elternverzeichnis der Sync-Ordner
            // gehört dem Nutzer und enthält Fremddateien, die der LogAnonymizer prinzipiell
            // nicht kennt — sie gingen beim Log-Export ungefiltert raus (Datenminimierung).
            Logger.d(
                TAG,
                "   🔍 Found ${rootResources.size} resources at root " +
                    "(${rootResources.count { it.isDirectory }} directories)"
            )
            val staleSlashDir = rootResources.find { res -> res.isDirectory && res.name == "/" }
            if (staleSlashDir != null) {
                Logger.w(
                    TAG,
                    "   🗑️ Found stale '/' directory at root (double-slash bug artifact): " +
                        staleSlashDir.href
                )
                try {
                    webdav.delete(rootUrl + staleSlashDir.path)
                    Logger.d(TAG, "   ✅ Deleted stale '/' directory at root")
                } catch (e: Exception) {
                    Logger.w(TAG, "   ⚠️ Could not delete stale '/' directory: ${e.message}")
                }
            } else {
                Logger.d(TAG, "   ℹ️ No stale '/' directory found at root (checked name field)")
            }
        } catch (e: Exception) {
            Logger.w(TAG, "   ⚠️ Root cleanup check failed: ${e.message}")
        }
    }

    // ─────────────────────────────────────────────────────────────
    // Private helpers
    // ─────────────────────────────────────────────────────────────

    private fun ensureMarkdownDirExists(webdav: WebDavClient, serverUrl: String) {
        if (connectionManager.markdownDirEnsured) return

        try {
            val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)

            // 🔧 v2.2.1 (Issue #50): exists() may return HTTP 405 on bewCloud/some servers,
            // which WebDavClient throws as an IOException. Fallback: try list() — if it succeeds,
            // the directory exists. Identical pattern to WebDavSyncService.ensureMarkdownDirectoryExists().
            val dirExists = try {
                webdav.exists(mdUrl)
            } catch (e: java.io.IOException) {
                Logger.w(TAG, "⚠️ notes-md/ exists() check failed: ${e.message}, trying list()")
                try {
                    webdav.list(mdUrl)
                    true
                } catch (_: java.io.IOException) {
                    false
                }
            }

            if (!dirExists) {
                webdav.createDirectory(mdUrl)
                Logger.d(TAG, "📁 Created notes-md/ directory")
            }
            connectionManager.markdownDirEnsured = true
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to create notes-md/: ${e.message}")
        }
    }
}
