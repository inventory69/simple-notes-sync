package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.models.holdsLocalEdit
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.parallel.DownloadTask
import dev.dettmer.simplenotes.sync.parallel.DownloadTaskResult
import dev.dettmer.simplenotes.sync.parallel.ParallelDownloader
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.listTreeOrNull
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FolderNameValidator
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Result of a remote download pass.
 * Moved from WebDavSyncService (v2.0.0, Commit 21).
 */
internal data class DownloadResult(
    val downloadedCount: Int,
    val conflictCount: Int,
    val deletedOnServerCount: Int = 0,
    val folderReconciledCount: Int = 0,
    val trashedDownloadedCount: Int = 0,
    val downloadFailed: Boolean = false,
    val downloadError: String? = null,
    // 🆕 IDs whose JSON was taken from the server this cycle (new, overwritten, remote newer or
    // server edit at tied timestamp). The MD import phase must not override these with a mirror
    // that predates the JSON, so JSON stays authoritative.
    val adoptedNoteIds: Set<String> = emptySet(),
    // 🆕 v2.14.0: ETag der folders.json aus dem Root-Listing — spart dem FolderSyncManager
    // den GET/PUT-Round-Trip, wenn er sich nicht geändert hat.
    val foldersJsonEtag: String? = null,
    // 🆕 v2.14.0: Discovery-only-Ordner setzen kein dirty-Flag; ohne dieses Signal würde ein
    // reiner Server-Unterordner nie in folders.json injiziert.
    val newFoldersDiscovered: Boolean = false,
    // 🆕 Issue #128: Das Server-Listing war unvollständig → Löscherkennung wurde übersprungen.
    val deletionDetectionSkipped: Boolean = false,
    // 🆕 Issue #128: Notizen, deren falsches DELETED_ON_SERVER zurückgenommen wurde.
    val healedCount: Int = 0,
    /** Kopien von Notizen, die auch woanders liegen, und von hier gelöschten. Für [RelocatedNotes.tidy]. */
    val leftovers: List<ServerCopy> = emptyList(),
    /** 🆕 v2.28.0 (E2EE-Slice 4): Notizen, die sich nicht entschlüsseln ließen. Nicht geschrieben, nicht gelöscht. */
    val undecryptableCount: Int = 0,
    /** 🆕 v2.28.0 (E2EE-Slice 4B): Einzelne Downloads, die scheiterten. Der normale Sync versucht sie beim nächsten Mal. */
    val failedCount: Int = 0,
    /** 🆕 v2.28.0: Auf dem Server liegen Notizen eines hier nur lokalen Ordners („auf Server behalten“). */
    val hiddenOnServer: Boolean = false
)

/**
 * 🆕 v2.0.0: Extracts download, deletion-detection and server-delete logic
 * from WebDavSyncService (Commit 21).
 *
 * Responsibilities:
 * - downloadAll()      ← downloadRemoteNotes()
 * - detectDeletions()  ← detectServerDeletions()
 * - deleteFromServer() ← deleteNoteFromServer()
 */
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
internal class NoteDownloader(
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val eTagCache: ETagCache,
    private val urlBuilder: SyncUrlBuilder,
    private val connectionManager: ConnectionManager,
    private val markdownSyncManager: MarkdownSyncManager,
    private val ioDispatcher: CoroutineDispatcher,
    private val folderStore: FolderStore, // 🆕 v2.7.0 (Folders)
    private val migrating: () -> Boolean = { false },
    private val e2ee: () -> E2eeState = { E2eeState.Plain } // 🆕 v2.28.0 (E2EE-Slice 4)
) {
    companion object {
        private const val TAG = "NoteDownloader"
        private const val ETAG_PREVIEW_LENGTH = 8
        private const val FOLDERS_FILE_NAME = "folders.json" // 🆕 v2.7.0 (Folders): von serverNoteIds ausschließen
        private const val ALL_DELETED_GUARD_THRESHOLD = 10
        private const val MASS_DELETION_GUARD_PERCENT = 50

        /** Nur `<uuid>.json` ist eine Notiz. Auch die Migration lässt alles andere im Klartextordner liegen. */
        internal val UUID_REGEX = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }

    /** Current configured sync folder name — read fresh from prefs each access. */
    private val activeSyncFolderName: String
        get() = prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME)
            ?: Constants.DEFAULT_SYNC_FOLDER_NAME

    private fun Note.isHeldForMarkdownOnly() =
        syncStatus == SyncStatus.CONFLICT && eTagCache.getHeldMd(id) != null && textHash() == eTagCache.getBaseHash(id)

    /** MD-Export ODER MD-Auto-Import aktiv — Gate für alle Requests gegen `notes-md/`. */
    private fun markdownFeaturesEnabled(): Boolean = urlBuilder.markdownExportEnabled || urlBuilder.markdownImportEnabled

    // ─────────────────────────────────────────────────────────────────────────
    // Public API
    // ─────────────────────────────────────────────────────────────────────────

    @Suppress(
        "NestedBlockDepth",
        "LoopWithTooManyJumpStatements",
        "LongMethod",
        "ComplexMethod"
    )
    // Sync logic requires nested conditions for comprehensive error handling and conflict resolution
    // 🛡️ v1.8.2 (IMPL_19b): suspend fun ermöglicht coroutineScope statt runBlocking
    suspend fun downloadAll(
        webdav: WebDavClient,
        serverUrl: String,
        includeRootFallback: Boolean = false, // 🆕 v1.2.2: Only for restore from server
        forceOverwrite: Boolean = false, // 🆕 v1.3.0: For OVERWRITE_DUPLICATES mode
        deletionTracker: DeletionTracker = storage.loadDeletionTracker(), // 🆕 v1.3.0: Allow passing fresh tracker
        // 🆕 v2.28.0: Hier endgültig gelöscht, der Auftrag wartet noch. Käme die Notiz zurück, träfe er sie ungeprüft.
        awaitingDeletion: suspend () -> Set<String> = { emptySet() },
        onProgress: (current: Int, total: Int, fileName: String) -> Unit = { _, _, _ -> } // 🆕 v1.8.0
    ): DownloadResult {
        var downloadedCount = 0
        var conflictCount = 0
        var skippedDeleted = 0 // Track skipped deleted notes
        var folderReconciledCount = 0
        var trashedDownloadedCount = 0
        var healedCount = 0 // 🆕 Issue #128: zurückgenommene Falsch-Trashungen
        var failedCount = 0
        var hiddenOnServer = false
        val previousFailures = E2eeGate.undecryptableIds(prefs, urlBuilder)
        val undecryptableIds = mutableSetOf<String>()
        // 🆕 Issue #128: Nur ein nachweislich vollständiges Listing darf Löschungen auslösen.
        // Fällt ein einziger Unterordner aus dem Scan, fehlen dessen Notizen in serverNoteIds —
        // ohne dieses Flag landen sie im Papierkorb, obwohl sie auf dem Server unangetastet sind.
        var listingComplete = true
        val processedIds = mutableSetOf<String>() // 🆕 v1.2.2: Track already loaded notes
        val adoptedNoteIds = mutableSetOf<String>() // 🆕 JSON taken from server this cycle (server wins)

        Logger.d(TAG, "📥 downloadAll() called:")
        Logger.d(TAG, "   includeRootFallback: $includeRootFallback")
        Logger.d(TAG, "   forceOverwrite: $forceOverwrite")

        // Use provided deletion tracker (allows fresh tracker from restore)
        var trackerModified = false

        // 🆕 v1.8.0: Collect server note IDs for deletion detection
        val serverNoteIds = mutableSetOf<String>()
        // 🛡️ v1.8.2 (IMPL_21): Track download errors statt sie zu verschlucken
        var downloadException: Exception? = null

        // 🆕 v2.7.0 (Folders): Server-Pfad ist autoritativ für folderName.
        val folderByNoteId = mutableMapOf<String, String?>()
        val discoveredFolders = mutableSetOf<String>()

        // 🆕 v2.27.0 (E2EE-Slice 3): Im E2EE-Layout liegen alle Notizen flach, autoritativ ist der Body. Für eine
        // übersprungene Notiz ist das ihr Stand hier: gleicher ETag, also seit dem letzten Abgleich derselbe Body.
        val e2eeLayout = urlBuilder.e2eeLayout

        fun serverFolderOf(localNote: Note): String? = if (e2eeLayout) localNote.folderName else folderByNoteId[localNote.id]

        // 🆕 v2.14.0: ETag der folders.json, falls das Root-Listing sie enthält.
        var foldersJsonEtag: String? = null
        val leftovers = mutableListOf<ServerCopy>()

        try {
            // 🆕 PHASE 1: Download from /{syncFolder}/ (configurable since v1.9.0)
            val notesUrl = urlBuilder.getNotesUrl(serverUrl)
            Logger.d(TAG, "🔍 Phase 1: Checking /$activeSyncFolderName/ at: $notesUrl")

            // ⚡ v1.3.1: Performance - Get last sync time for skip optimization
            val lastSyncTime = prefs.getLong("last_sync_timestamp", 0L)
            var skippedUnchanged = 0

            // 🔧 v2.0.0 (Issue #44): Use listOrNull() instead of exists()+list() to avoid
            // false-negative exists() on servers that return 403 for HEAD on collections (Jianguoyun).
            // PROPFIND (list) works universally on all WebDAV servers.
            // 🆕 v2.14.0: Ein Deep-PROPFIND liefert Basis + alle Unterordner auf einmal.
            // `null` → Server kann kein Depth: infinity, unten greift das 1+N-Listing wie bisher.
            // Im E2EE-Layout zählt nur die Wurzel, ein Unterordner dort ist kein Notizordner.
            val deepTree = if (e2eeLayout || connectionManager.deepPropfindRefused) {
                null
            } else {
                webdav.listTreeOrNull(notesUrl) { connectionManager.deepPropfindRefused = true }
            }

            val notesResources: List<WebDavResource>? = deepTree?.get(null) ?: webdav.listOrNull(notesUrl)
            // 🆕 v2.14.0: folders.json steckt schon in diesem Listing — ETag mitnehmen.
            foldersJsonEtag = notesResources
                ?.firstOrNull { !it.isDirectory && it.name == FOLDERS_FILE_NAME }
                ?.etag

            if (notesResources != null) {
                Logger.d(TAG, "   ✅ /$activeSyncFolderName/ exists, scanning...")

                // 🆕 v2.7.0 (Folders): Root-JSONs (folderName=null) + je Subdir ein zweiter list().
                data class ScanItem(val resource: WebDavResource, val folder: String?)
                val scanItems = mutableListOf<ScanItem>()

                // Root-Ebene: nur Top-Level-JSONs der Notes-Basis (ohne href-Self-Eintrag).
                val rootBaseUrl = urlBuilder.getNotesUrl(serverUrl)
                notesResources
                    .filter { !it.isDirectory && it.name.endsWith(".json") && it.name != FOLDERS_FILE_NAME }
                    .forEach { scanItems.add(ScanItem(it, null)) }

                // Subdirectories (Collections), die nicht die Basis selbst sind.
                val subDirs = notesResources.filter { res ->
                    !e2eeLayout &&
                        res.isDirectory &&
                        res.name.isNotBlank() &&
                        res.name != "/" &&
                        !rootBaseUrl.trimEnd('/').endsWith("/" + res.name)
                }
                // 🆕 v2.8.0 (Local-Only Folders): einmalig lesen, alle Subdirs damit filtern.
                // Case-insensitiv — Server-Verzeichnisname kann in der Groß-/Kleinschreibung abweichen.
                val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
                for (dir in subDirs) {
                    val folder = FolderNameValidator.sanitize(dir.name)
                    if (folder == null) {
                        Logger.w(TAG, "   ⚠️ Unusable folder name '${dir.name}' — listing incomplete")
                        listingComplete = false
                        continue
                    }
                    if (folder.lowercase() in localOnlyFolders) {
                        Logger.d(TAG, "   ⏭️ Skipping local-only folder: $folder")
                        hiddenOnServer = true
                        continue
                    }
                    discoveredFolders.add(folder)
                    val folderUrl = urlBuilder.getNotesFolderUrl(serverUrl, folder)
                    val folderResources = deepTree?.get(dir.name) ?: webdav.listOrNull(folderUrl)
                    if (folderResources == null) {
                        // 🛡️ Issue #128: Ordner ist im Root-Listing, listet sich aber nicht (404/Rechte).
                        // Früher ein stilles `continue` — seine Notizen galten dann als server-gelöscht.
                        Logger.w(TAG, "   ⚠️ Folder '$folder' did not list — listing incomplete")
                        listingComplete = false
                        continue
                    }
                    folderResources
                        .filter { !it.isDirectory && it.name.endsWith(".json") }
                        .forEach { scanItems.add(ScanItem(it, folder)) }
                }

                // Deduplizieren: gleiche noteId in mehreren Ordnern (Überbleibsel nach Ordner-Verschiebung)
                // → nur den neuesten Eintrag behalten, damit kein PENDING-Loop entsteht.
                val deduplicatedItems = scanItems
                    .groupBy { it.resource.name.removeSuffix(".json") }
                    .values
                    .mapNotNull { group ->
                        val newest = group.maxByOrNull { it.resource.modified?.time ?: 0L }
                        (group - setOfNotNull(newest)).mapTo(leftovers) { it.resource.toServerCopy(it.folder) }
                        newest
                    }

                val jsonFiles = deduplicatedItems.map { it.resource }
                Logger.d(TAG, "   📊 Found ${jsonFiles.size} JSON files on server (incl. subfolders)")

                // 🆕 v1.8.0 + v2.6.0: serverNoteIds + folderByNoteId füllen
                // 🆕 v2.14.0: Nur echte Notiz-IDs. deletions.json und fremde JSONs verfälschten
                // sonst den serverNotes-Count im Deletion-Log; die Download-Schleife unten filtert
                // sie ohnehin über dasselbe [UUID_REGEX].
                deduplicatedItems.forEach { item ->
                    val noteId = item.resource.name.removeSuffix(".json")
                    if (!UUID_REGEX.matches(noteId)) return@forEach
                    serverNoteIds.add(noteId)
                    folderByNoteId[noteId] = item.folder
                }

                // ════════════════════════════════════════════════════════════════
                // 🆕 v1.8.0: PHASE 1A - Collect Download Tasks
                // ════════════════════════════════════════════════════════════════
                val downloadTasks = mutableListOf<DownloadTask>()
                // Stand, auf dem Änderungen an der Notiz ab jetzt aufsetzen (E-Tag + Text), in einem Write.
                val etagUpdates = mutableMapOf<String, String>()
                val awaiting = awaitingDeletion()

                for (resource in jsonFiles) {
                    currentCoroutineContext().ensureActive() // 🆕 v1.10.0-P2: FGS cancel checkpoint
                    val noteId = resource.name.removeSuffix(".json")
                    val folderForNote = folderByNoteId[noteId]
                    val noteUrl = urlBuilder.getNotesFolderUrl(serverUrl, folderForNote)
                        .trimEnd('/') + "/" + resource.name

                    // 🔧 v1.10.0: UUID-Format-Check — fremde JSONs (z.B. google-services.json) überspringen
                    if (!UUID_REGEX.matches(noteId)) {
                        Logger.d(TAG, "   ⏭️ Skipping non-note JSON: ${resource.name}")
                        continue
                    }

                    // ⚡ v1.3.1: HYBRID PERFORMANCE - Timestamp + E-Tag (like Markdown!)
                    val serverETag = resource.etag
                    val cachedETag = eTagCache.getJsonETag(noteId)
                    val serverModified = resource.modified?.time ?: 0L

                    // 🐛 DEBUG: Log every file check to diagnose performance
                    // takeLast: Apache-artige E-Tags ("<inode>-<size>-<mtime>") teilen sich einen
                    // konstanten Präfix — mit take() sähen alle Notizen im Log identisch aus.
                    val serverETagPreview = serverETag?.takeLast(ETAG_PREVIEW_LENGTH) ?: "null"
                    val cachedETagPreview = cachedETag?.takeLast(ETAG_PREVIEW_LENGTH) ?: "null"
                    Logger.d(
                        TAG,
                        "   🔍 [$noteId] etag=$serverETagPreview/$cachedETagPreview " +
                            "modified=$serverModified lastSync=$lastSyncTime"
                    )

                    if (noteId in awaiting && storage.loadNote(noteId) == null) {
                        Logger.d(TAG, "   ⏭️ Skipping $noteId: its deletion is still pending")
                        processedIds.add(noteId)
                        continue
                    }

                    // FIRST: Check deletion tracker - if locally deleted, skip unless re-created on server
                    // Liegt die Notiz hier noch, entscheidet der normale Abgleich: Bis v2.25.0 stand eine mit
                    // ihrem Ordner gelöschte Notiz im Ledger, obwohl sie im Papierkorb lebt.
                    if (deletionTracker.isDeleted(noteId) && storage.loadNote(noteId) == null) {
                        val deletedAt = deletionTracker.getDeletionTimestamp(noteId)

                        // Smart check: Was note re-created on server after deletion?
                        if (deletedAt != null && serverModified > deletedAt) {
                            Logger.d(TAG, "   📝 Note re-created on server after deletion: $noteId")
                            deletionTracker.removeDeletion(noteId)
                            trackerModified = true
                            // Continue with download below
                        } else {
                            Logger.d(TAG, "   ⏭️ Skipping deleted note: $noteId")
                            skippedDeleted++
                            processedIds.add(noteId)
                            leftovers.add(resource.toServerCopy(folderForNote))
                            continue
                        }
                    }

                    // 🆕 v2.27.0 (E2EE-Slice 3): Diese Fassung lag schon in einem hier nur-lokalen Ordner, also ohne
                    // GET weiter. Der Ordner muss es noch sein, sonst lädt die Notiz nach dem Einschalten nie.
                    val localOnly = if (e2eeLayout && !forceOverwrite) eTagCache.getLocalOnly(noteId) else null
                    if (localOnly != null && etagsMatch(serverETag, localOnly.first) && localOnly.second.lowercase() in localOnlyFolders) {
                        Logger.d(TAG, "   ⏭️ Skipping $noteId: local-only folder, E-Tag unchanged")
                        hiddenOnServer = true
                        serverNoteIds.remove(noteId) // wie unten in Phase 1C
                        processedIds.add(noteId)
                        continue
                    }

                    // Check if file exists locally
                    val localNote = storage.loadNote(noteId)
                    val fileExistsLocally = localNote != null

                    // 🛡️ v1.8.2 (IMPL_23): E-Tag ist PRIMARY — Timestamp nur Fallback
                    // E-Tag ist die einzige zuverlässige Methode um Inhaltsänderungen zu erkennen.
                    // Timestamp-Check kann Änderungen von anderen Geräten verpassen wenn
                    // serverModified < lastSyncTime (Uhren-Drift, Granularität).

                    // PRIMARY: E-Tag check — erkennt Inhaltsänderungen zuverlässig
                    if (!forceOverwrite && fileExistsLocally && etagsMatch(serverETag, cachedETag)) {
                        skippedUnchanged++
                        Logger.d(TAG, "   ⏭️ Skipping $noteId: E-Tag match (content unchanged) [localStatus=${localNote.syncStatus}]")
                        // Vor dem Update gesynct: der gemeinsame Text ist noch nicht gemerkt.
                        if (localNote.syncStatus == SyncStatus.SYNCED && eTagCache.getBaseHash(noteId) == null) {
                            etagUpdates[ETagCache.baseHashKey(noteId)] = localNote.textHash()
                        }
                        // 🆕 Issue #128: reconcileSkippedNote nimmt hier ein falsches
                        // DELETED_ON_SERVER zurück — für die Rückmeldung mitzählen.
                        if (localNote.syncStatus == SyncStatus.DELETED_ON_SERVER) healedCount++
                        if (reconcileSkippedNote(localNote, serverFolderOf(localNote))) folderReconciledCount++
                        processedIds.add(noteId)
                        continue
                    }

                    // SECONDARY: Timestamp fallback — nur wenn kein E-Tag vorhanden
                    // (Erster Sync oder Server liefert keine E-Tags)
                    // Nach einem Entschlüsselungsfehler belegt der Zeitstempel keinen erfolgreichen Download.
                    val noETagAndTimestampUnchanged = !forceOverwrite &&
                        noteId !in previousFailures &&
                        fileExistsLocally &&
                        serverETag == null &&
                        lastSyncTime > 0 &&
                        serverModified <= lastSyncTime
                    if (noETagAndTimestampUnchanged) {
                        skippedUnchanged++
                        Logger.d(
                            TAG,
                            "   ⏭️ Skipping $noteId: No E-Tag, timestamp unchanged (fallback)" +
                                " [localStatus=${localNote.syncStatus}]"
                        )
                        // 🆕 Issue #128: reconcileSkippedNote nimmt hier ein falsches
                        // DELETED_ON_SERVER zurück — für die Rückmeldung mitzählen.
                        if (localNote.syncStatus == SyncStatus.DELETED_ON_SERVER) healedCount++
                        if (reconcileSkippedNote(localNote, serverFolderOf(localNote))) folderReconciledCount++
                        processedIds.add(noteId)
                        continue
                    }

                    // If file doesn't exist locally, always download
                    if (!fileExistsLocally) {
                        Logger.d(TAG, "   📥 File missing locally - forcing download")
                    }

                    // 🐛 DEBUG: Log download reason
                    val downloadReason = when {
                        lastSyncTime == 0L -> "First sync ever"
                        serverModified > lastSyncTime && serverETag == null -> "Modified + no server E-Tag"
                        serverModified > lastSyncTime && cachedETag == null -> "Modified + no cached E-Tag"
                        serverModified > lastSyncTime -> "Modified + E-Tag changed"
                        serverETag == null -> "No server E-Tag"
                        cachedETag == null -> "No cached E-Tag"
                        else -> "E-Tag changed"
                    }
                    Logger.d(TAG, "   📥 Downloading $noteId: $downloadReason")

                    // 🆕 v1.8.0: Add to download tasks
                    downloadTasks.add(
                        DownloadTask(
                            noteId = noteId,
                            url = noteUrl,
                            resource = resource,
                            serverETag = serverETag,
                            serverModified = serverModified
                        )
                    )
                }

                Logger.d(
                    TAG,
                    "   📋 ${downloadTasks.size} files to download, $skippedDeleted skipped (deleted), " +
                        "$skippedUnchanged skipped (unchanged)"
                )

                // ════════════════════════════════════════════════════════════════
                // 🆕 v1.8.0: PHASE 1B - Parallel Download
                // ════════════════════════════════════════════════════════════════
                if (downloadTasks.isNotEmpty()) {
                    // 🔧 v1.9.0: Unified parallel setting
                    val maxParallel = prefs.getInt(
                        Constants.KEY_MAX_PARALLEL_CONNECTIONS,
                        Constants.DEFAULT_MAX_PARALLEL_CONNECTIONS
                    )

                    // 🆕 v2.28.0 (E2EE-Slice 4): Nicht entschlüsselbar wird zur Failure unten, die ID bleibt in serverNoteIds.
                    val state = e2ee()
                    val downloader = ParallelDownloader(
                        webdav = webdav,
                        maxParallelDownloads = maxParallel,
                        decode = { id, bytes -> state.open(E2eeCrypto.noteContext(id), bytes).decodeToString() }
                    )

                    downloader.onProgress = { completed, total, currentFile ->
                        onProgress(completed, total, currentFile ?: "?")
                    }

                    // 🛡️ v1.8.2 (IMPL_19b): coroutineScope statt runBlocking — ermöglicht Cancellation-Propagation
                    val downloadResults: List<DownloadTaskResult> = coroutineScope {
                        downloader.downloadAll(downloadTasks)
                    }

                    // ════════════════════════════════════════════════════════════════
                    // 🆕 v1.8.0: PHASE 1C - Process Results
                    // ════════════════════════════════════════════════════════════════
                    Logger.d(TAG, "   🔄 Processing ${downloadResults.size} download results")

                    // Noch einmal: Der Nutzer kann während des Herunterladens gelöscht haben.
                    val deletedMeanwhile = awaitingDeletion()
                    for (result in downloadResults) {
                        when (result) {
                            is DownloadTaskResult.Success -> {
                                val remoteNote = Note.fromJson(result.content)
                                if (remoteNote == null) {
                                    Logger.w(TAG, "   ⚠️ Failed to parse JSON: ${result.noteId}")
                                    continue
                                }

                                // 🔧 v1.9.0 Fix: Validate note ID matches filename
                                // Legitimate notes: filename = "{noteId}.json" → parsed ID == filename
                                // Foreign JSON (e.g. google-services.json) → random UUID ≠ filename
                                if (remoteNote.id != result.noteId) {
                                    Logger.w(
                                        TAG,
                                        "   ⚠️ Skipping foreign JSON: ${result.noteId}.json " +
                                            "(parsed ID '${remoteNote.id}' doesn't match filename)"
                                    )
                                    processedIds.add(result.noteId) // Prevent re-download attempts
                                    continue
                                }

                                processedIds.add(remoteNote.id)
                                // 🆕 v2.7.0 (Folders): Server-Pfad ist autoritativ, im E2EE-Layout der Body. Der Name
                                // daraus wird bereinigt wie ein Verzeichnisname, sonst käme "", " Work " oder ".." durch.
                                val remoteFolder = if (e2eeLayout) {
                                    remoteNote.folderName?.let(FolderNameValidator::sanitize)
                                } else {
                                    folderByNoteId[result.noteId]
                                }
                                // 🆕 v2.27.0 (E2EE-Slice 3): Im Klartext fällt ein nur-lokaler Ordner schon beim
                                // Listing weg, im E2EE-Layout steht er erst im Body. Auch hier zählt die Notiz dann
                                // nicht als vorhanden: Eine Kopie von vor dem Verschieben geht in den Papierkorb,
                                // statt mit altem Text stehen zu bleiben. Ordner und ETag merken, damit der nächste
                                // Sync dieselbe Fassung ohne GET überspringt (oben in Phase 1A).
                                if (e2eeLayout && remoteFolder != null && remoteFolder.lowercase() in localOnlyFolders) {
                                    Logger.d(TAG, "   ⏭️ Skipping ${result.noteId}: local-only folder")
                                    hiddenOnServer = true
                                    serverNoteIds.remove(result.noteId)
                                    result.etag?.let { etagUpdates[ETagCache.localOnlyKey(result.noteId)] = "$it\n$remoteFolder" }
                                    continue
                                }
                                if (e2eeLayout && remoteFolder != null) discoveredFolders.add(remoteFolder)
                                val stored = storage.loadNote(remoteNote.id)
                                if (stored == null && remoteNote.id in deletedMeanwhile) continue
                                // 🆕 v2.28.0: Wartet sie nur wegen ihrer Markdown-Kopie, ist hier nichts geändert. Die neue
                                // Fassung kommt an wie sonst, und die Frage bleibt nur offen, wenn ihr Text derselbe ist.
                                val held = stored?.takeIf { it.isHeldForMarkdownOnly() }
                                val localNote = held?.copy(syncStatus = SyncStatus.SYNCED) ?: stored
                                val stillHeld = held != null && remoteNote.trashedAt == null && held.textHash() == remoteNote.textHash()
                                val remoteNoteFoldered = remoteNote.copy(folderName = remoteFolder)

                                when {
                                    localNote == null -> {
                                        // New note from server
                                        storage.saveNote(remoteNoteFoldered.copy(syncStatus = SyncStatus.SYNCED))
                                        adoptedNoteIds.add(result.noteId)
                                        if (remoteNote.trashedAt == null) downloadedCount++ else trashedDownloadedCount++
                                        Logger.d(TAG, "   ✅ Downloaded from /$activeSyncFolderName/: ${remoteNote.id}")
                                        if (remoteNote.trashedAt == null) {
                                            ActivityLog.log(
                                                ActivityLog.Op.DOWNLOAD,
                                                ActivityLog.Src.REMOTE,
                                                id = remoteNote.id,
                                                title = remoteNote.title,
                                                folder = remoteNoteFoldered.folderName
                                            )
                                        }

                                        // ⚡ Batch E-Tag for later
                                        if (result.etag != null) {
                                            etagUpdates["etag_json_${result.noteId}"] = result.etag
                                        }
                                    }
                                    forceOverwrite -> {
                                        // OVERWRITE mode: Always replace regardless of timestamps
                                        storage.saveNote(remoteNoteFoldered.copy(syncStatus = SyncStatus.SYNCED))
                                        adoptedNoteIds.add(result.noteId)
                                        if (remoteNote.trashedAt == null) downloadedCount++ else trashedDownloadedCount++
                                        Logger.d(
                                            TAG,
                                            "   ♻️ Overwritten from /$activeSyncFolderName/: ${remoteNote.id}"
                                        )

                                        if (result.etag != null) {
                                            etagUpdates["etag_json_${result.noteId}"] = result.etag
                                        }
                                    }
                                    localNote.updatedAt < remoteNote.updatedAt -> {
                                        // Remote is newer
                                        if (localNote.syncStatus.holdsLocalEdit) {
                                            // Conflict detected. 🆕 v2.16.0: gilt auch für eine bereits
                                            // markierte Notiz — sie bleibt liegen, bis der Nutzer auflöst.
                                            // Markieren und protokollieren aber nur beim ersten Mal, sonst
                                            // schreibt jeder Sync-Zyklus denselben Eintrag ins Activity-Log.
                                            if (localNote.syncStatus != SyncStatus.CONFLICT) {
                                                storage.saveNote(localNote.copy(syncStatus = SyncStatus.CONFLICT))
                                                ActivityLog.log(
                                                    ActivityLog.Op.CONFLICT,
                                                    ActivityLog.Src.REMOTE,
                                                    id = remoteNote.id,
                                                    title = localNote.title,
                                                    folder = localNote.folderName
                                                )
                                            }
                                            conflictCount++
                                            Logger.w(TAG, "   ⚠️ Conflict: ${remoteNote.id}")
                                        } else {
                                            // Safe to overwrite
                                            val status = if (stillHeld) SyncStatus.CONFLICT else SyncStatus.SYNCED
                                            storage.saveNote(remoteNoteFoldered.copy(syncStatus = status))
                                            if (held != null && !stillHeld) eTagCache.clearHeldMd(held.id)
                                            // 🆕 v2.19.0: Der MD-Spiegel ist jetzt älter als die JSON —
                                            // der Import darf ihn in diesem Zyklus nicht zurückschreiben.
                                            adoptedNoteIds.add(result.noteId)
                                            if (remoteNote.trashedAt == null) downloadedCount++ else trashedDownloadedCount++
                                            Logger.d(TAG, "   ✅ Updated from /$activeSyncFolderName/: ${remoteNote.id}")
                                            if (remoteNote.trashedAt == null) {
                                                ActivityLog.log(
                                                    ActivityLog.Op.DOWNLOAD,
                                                    ActivityLog.Src.REMOTE,
                                                    id = remoteNote.id,
                                                    title = remoteNote.title,
                                                    folder = remoteNoteFoldered.folderName
                                                )
                                            }

                                            if (result.etag != null) {
                                                etagUpdates["etag_json_${result.noteId}"] = result.etag
                                            }
                                        }
                                    }
                                    // 🆕 Issue #128: Die Notiz liegt nachweislich auf dem Server —
                                    // ein lokales DELETED_ON_SERVER war also falsch. Ohne diesen
                                    // Zweig heilte nur der ETag-Skip-Pfad; wurde die Server-Datei
                                    // nach der Falsch-Trashung einmal geändert, blieb die Notiz für
                                    // immer im Papierkorb.
                                    localNote.syncStatus == SyncStatus.DELETED_ON_SERVER -> {
                                        storage.saveNote(
                                            localNote.copy(
                                                syncStatus = SyncStatus.SYNCED,
                                                folderName = remoteFolder,
                                                trashedAt = null
                                            )
                                        )
                                        healedCount++
                                        Logger.d(
                                            TAG,
                                            "   🔧 Cleared false DELETED_ON_SERVER for ${result.noteId} " +
                                                "(present on server) → SYNCED"
                                        )
                                        ActivityLog.log(
                                            ActivityLog.Op.RESTORE,
                                            ActivityLog.Src.REMOTE,
                                            id = result.noteId,
                                            title = localNote.title,
                                            folder = remoteFolder,
                                            why = "self_heal_present_on_server"
                                        )
                                    }
                                    else -> {
                                        // Local timestamp is newer or equal to server.
                                        // Only mark PENDING if content actually differs — otherwise
                                        // just refresh the E-Tag. Without this check the upload
                                        // phase skips unchanged notes (hash match) but never
                                        // updates the cached E-Tag, causing an infinite
                                        // download → PENDING → skip-upload → download loop.
                                        if (localNote.syncStatus == SyncStatus.SYNCED ||
                                            localNote.syncStatus == SyncStatus.PENDING
                                        ) {
                                            if (noteContentDiffers(localNote, remoteNote)) {
                                                // 🆕 Tie-break: a server file edited directly (e.g. via WebDAV)
                                                // without bumping `updatedAt` produces an equal timestamp but
                                                // different content. LWW cannot resolve a tie, and the uploader
                                                // skips re-uploading unchanged local content (hash match) →
                                                // endless download → PENDING → skip-upload loop. When the server
                                                // E-Tag changed at a tied timestamp, treat the server edit as
                                                // authoritative and adopt it (server wins, mirrors MD import).
                                                val serverETag = result.etag
                                                val cachedETag = eTagCache.getJsonETag(result.noteId)
                                                if (localNote.updatedAt == remoteNote.updatedAt &&
                                                    localNote.syncStatus == SyncStatus.SYNCED &&
                                                    serverETag != null &&
                                                    !etagsMatch(serverETag, cachedETag)
                                                ) {
                                                    // Adopt the server content, but mark PENDING (not SYNCED) so the
                                                    // next upload re-pushes the JSON and re-exports the MD mirror —
                                                    // otherwise a stale MD file would revert this edit next cycle.
                                                    // adoptedNoteIds guards against the MD import overriding it THIS
                                                    // cycle (see WebDavSyncService → importMarkdownFiles excludeIds).
                                                    storage.saveNote(remoteNoteFoldered.copy(syncStatus = SyncStatus.PENDING))
                                                    if (remoteNote.trashedAt == null) {
                                                        downloadedCount++
                                                    } else {
                                                        trashedDownloadedCount++
                                                    }
                                                    etagUpdates["etag_json_${result.noteId}"] = serverETag
                                                    adoptedNoteIds.add(result.noteId)
                                                    // Drop the stale upload hash so the re-upload is not skipped.
                                                    prefs.edit { remove("content_hash_${result.noteId}") }
                                                    Logger.d(
                                                        TAG,
                                                        "   ⬇️ ${result.noteId}: tied timestamp but server changed " +
                                                            "— adopted remote (server wins, marked PENDING to refresh MD)"
                                                    )
                                                } else if (localNote.syncStatus == SyncStatus.SYNCED) {
                                                    storage.saveNote(
                                                        localNote.copy(syncStatus = SyncStatus.PENDING)
                                                    )
                                                    // Clear stale upload hash so the intended re-upload
                                                    // is not silently skipped by the content-hash cache.
                                                    prefs.edit { remove("content_hash_${result.noteId}") }
                                                    Logger.d(
                                                        TAG,
                                                        "   🔄 ${result.noteId}: local newer with different content " +
                                                            "— marked PENDING for re-upload"
                                                    )
                                                }
                                                // Already PENDING → uploader will handle it next cycle
                                            } else {
                                                // Content identical — server E-Tag changed (e.g. file
                                                // re-saved on another client). Just sync the E-Tag so
                                                // future syncs can skip this note correctly.
                                                if (result.etag != null) {
                                                    etagUpdates["etag_json_${result.noteId}"] = result.etag
                                                }
                                                Logger.d(
                                                    TAG,
                                                    "   ✅ ${result.noteId}: local newer but same content " +
                                                        "— E-Tag refreshed, no upload needed"
                                                )
                                            }
                                        }
                                    }
                                }
                                if (ETagCache.jsonETagKey(result.noteId) in etagUpdates) {
                                    etagUpdates[ETagCache.baseHashKey(result.noteId)] = remoteNote.textHash()
                                }
                            }
                            is DownloadTaskResult.Failure -> {
                                Logger.e(TAG, "   ❌ Download failed: ${result.noteId} - ${result.error.message}")
                                failedCount++
                                // Auch ein Netzfehler beim erneuten Versuch hebt die Warnung nicht auf.
                                if (result.error is E2eeException || result.noteId in previousFailures) {
                                    undecryptableIds.add(result.noteId)
                                }
                                // Fehlerhafte Downloads nicht als verarbeitet markieren
                                // → werden beim nächsten Sync erneut versucht
                            }
                            is DownloadTaskResult.Skipped -> {
                                Logger.d(TAG, "   ⏭️ Skipped: ${result.noteId} - ${result.reason}")
                                processedIds.add(result.noteId)
                            }
                        }
                    }
                }

                // ⚡ Batch-save E-Tags (IMPL_004 optimization)
                if (etagUpdates.isNotEmpty()) eTagCache.batchUpdate(etagUpdates)

                Logger.d(
                    TAG,
                    "   📊 Phase 1: $downloadedCount downloaded, $conflictCount conflicts, " +
                        "$skippedDeleted skipped (deleted), $skippedUnchanged skipped (unchanged)"
                )
            } else {
                Logger.w(TAG, "   ⚠️ /$activeSyncFolderName/ does not exist (404), skipping Phase 1")
                // 🆕 v2.14.0 Self-Heal: das persistierte "verifiziert"-Flag ist offensichtlich stale
                // (Ordner serverseitig gelöscht) — nächster Sync legt ihn wieder an.
                connectionManager.notesDirEnsured = false
                Logger.d(TAG, "   🔄 notesDirEnsured cleared (directory is gone)")
            }

            // 🆕 PHASE 2: BACKWARD-COMPATIBILITY - Download from Root (old structure v1.2.0)
            // ⚠️ ONLY for restore from server! Normal sync should NOT scan Root
            // 🆕 v2.27.0 (E2EE-Slice 3): Im E2EE-Layout nie, dort gibt es keine Altnotizen aus v1.2.0.
            if (includeRootFallback && !e2eeLayout) {
                val rootUrl = serverUrl.trimEnd('/')
                Logger.d(TAG, "🔍 Phase 2: Checking ROOT at: $rootUrl (v1.2.0 compat)")

                try {
                    val rootResources = webdav.list(rootUrl)
                    Logger.d(TAG, "   📂 Found ${rootResources.size} resources in ROOT")

                    val oldNotes = rootResources.filter { resource ->
                        // Backward compat (v1.2.0): Filter for legacy notes in the default
                        // folder "/notes/" and "/notes-md/". These paths are intentionally
                        // hardcoded to the PRE-custom-folder default, not the current folder
                        // configuration. Legacy notes were always stored in /notes/.
                        val legacyNotesPath = "/${Constants.DEFAULT_SYNC_FOLDER_NAME}/"
                        val legacyMarkdownPath = "/${Constants.DEFAULT_SYNC_FOLDER_NAME}${SyncUrlBuilder.MARKDOWN_SUFFIX}/"
                        !resource.isDirectory &&
                            resource.name.endsWith(".json") &&
                            !resource.path.contains(legacyNotesPath) &&
                            !resource.path.contains(legacyMarkdownPath)
                    }

                    Logger.d(TAG, "   🔎 Filtered to ${oldNotes.size} .json files (excluding legacy paths)")

                    if (oldNotes.isNotEmpty()) {
                        Logger.w(TAG, "⚠️ Found ${oldNotes.size} notes in ROOT (old v1.2.0 structure)")

                        for (resource in oldNotes) {
                            // 🔧 Fix: Build full URL instead of using href directly
                            val noteUrl = rootUrl.trimEnd('/') + "/" + resource.name
                            Logger.d(TAG, "   📄 Processing: ${resource.name} from ${resource.path}")

                            // 🔧 v2.3.0 (Issue #62): UUID-Format-Check auf Dateinamen —
                            // spiegelt Phase 1 (siehe UUID_REGEX-Check oben). Verhindert
                            // Parsing von Fremd-JSONs im Root (info.json, google-services.json, …).
                            val rootNoteId = resource.name.removeSuffix(".json")
                            if (!UUID_REGEX.matches(rootNoteId)) {
                                Logger.d(TAG, "   ⏭️ Skipping non-note JSON in ROOT: ${resource.name}")
                                continue
                            }

                            val jsonContent = webdav.get(noteUrl).use { it.bufferedReader().readText() }
                            val remoteNote = Note.fromJson(jsonContent) ?: continue

                            // 🔧 v2.3.0 (Issue #62): ID-Mismatch-Check — spiegelt Phase 1C.
                            // Legitimate notes: filename "{noteId}.json" → parsed ID == filename.
                            // Foreign JSON with random UUID default from NoteRaw → parsed ID ≠ filename.
                            if (remoteNote.id != rootNoteId) {
                                Logger.w(
                                    TAG,
                                    "   ⚠️ Skipping foreign JSON in ROOT: ${resource.name} " +
                                        "(parsed ID '${remoteNote.id}' doesn't match filename)"
                                )
                                processedIds.add(rootNoteId) // Prevent re-processing
                                continue
                            }

                            // Skip if already loaded from /notes/
                            if (processedIds.contains(remoteNote.id)) {
                                Logger.d(TAG, "   ⏭️ Skipping ${remoteNote.id} (already loaded from /notes/)")
                                continue
                            }

                            // Check deletion tracker
                            if (deletionTracker.isDeleted(remoteNote.id)) {
                                val deletedAt = deletionTracker.getDeletionTimestamp(remoteNote.id)
                                if (deletedAt != null && remoteNote.updatedAt > deletedAt) {
                                    deletionTracker.removeDeletion(remoteNote.id)
                                    trackerModified = true
                                } else {
                                    Logger.d(TAG, "   ⏭️ Skipping deleted note: ${remoteNote.id}")
                                    skippedDeleted++
                                    continue
                                }
                            }

                            processedIds.add(remoteNote.id)
                            val localNote = storage.loadNote(remoteNote.id)

                            when {
                                localNote == null -> {
                                    storage.saveNote(remoteNote.copy(syncStatus = SyncStatus.SYNCED))
                                    if (remoteNote.trashedAt == null) downloadedCount++ else trashedDownloadedCount++
                                    Logger.d(TAG, "   ✅ Downloaded from ROOT: ${remoteNote.id}")
                                    if (remoteNote.trashedAt == null) {
                                        ActivityLog.log(
                                            ActivityLog.Op.DOWNLOAD,
                                            ActivityLog.Src.REMOTE,
                                            id = remoteNote.id,
                                            title = remoteNote.title,
                                            folder = null
                                        )
                                    }
                                }
                                forceOverwrite -> {
                                    // OVERWRITE mode: Always replace regardless of timestamps
                                    storage.saveNote(remoteNote.copy(syncStatus = SyncStatus.SYNCED))
                                    if (remoteNote.trashedAt == null) downloadedCount++ else trashedDownloadedCount++
                                    Logger.d(TAG, "   ♻️ Overwritten from ROOT: ${remoteNote.id}")
                                }
                                localNote.updatedAt < remoteNote.updatedAt -> {
                                    if (localNote.syncStatus.holdsLocalEdit) {
                                        if (localNote.syncStatus != SyncStatus.CONFLICT) {
                                            storage.saveNote(localNote.copy(syncStatus = SyncStatus.CONFLICT))
                                            ActivityLog.log(
                                                ActivityLog.Op.CONFLICT,
                                                ActivityLog.Src.REMOTE,
                                                id = remoteNote.id,
                                                title = localNote.title,
                                                folder = null
                                            )
                                        }
                                        conflictCount++
                                    } else {
                                        storage.saveNote(remoteNote.copy(syncStatus = SyncStatus.SYNCED))
                                        if (remoteNote.trashedAt == null) downloadedCount++ else trashedDownloadedCount++
                                        Logger.d(TAG, "   ✅ Updated from ROOT: ${remoteNote.id}")
                                        if (remoteNote.trashedAt == null) {
                                            ActivityLog.log(
                                                ActivityLog.Op.DOWNLOAD,
                                                ActivityLog.Src.REMOTE,
                                                id = remoteNote.id,
                                                title = remoteNote.title,
                                                folder = null
                                            )
                                        }
                                    }
                                }
                                else -> {
                                    // Local is newer - do nothing
                                    Logger.d(TAG, "   ⏭️ Local is newer: ${remoteNote.id}")
                                }
                            }
                        }
                        Logger.d(TAG, "   📊 Phase 2 complete: downloaded ${oldNotes.size} notes from ROOT")
                    } else {
                        Logger.d(TAG, "   ℹ️ No old notes found in ROOT")
                    }
                } catch (e: Exception) {
                    Logger.e(TAG, "⚠️ Failed to scan ROOT directory: ${e.message}", e)
                    Logger.e(TAG, "   Stack trace: ${e.stackTraceToString()}")
                    // Not fatal - new users may not have root access
                }
            } else {
                Logger.d(TAG, "⏭️ Skipping Phase 2 (Root scan) - only enabled for restore from server")
            }
        } catch (e: Exception) {
            Logger.e(TAG, "❌ downloadAll failed", e)
            // 🛡️ v1.8.2 (IMPL_21): Exception merken statt verschlucken — der Tracker-Save läuft
            // trotzdem. 🆕 Issue #128: Die Löscherkennung aber nicht mehr; ein abgebrochener Scan
            // kann kein vollständiges Server-Listing geliefert haben.
            downloadException = e
            listingComplete = false
        }

        if (!listingComplete) undecryptableIds.addAll(previousFailures)
        if (undecryptableIds != previousFailures) {
            for (id in undecryptableIds - previousFailures) {
                ActivityLog.log(ActivityLog.Op.DECRYPT_FAIL, ActivityLog.Src.REMOTE, id = id, title = storage.loadNote(id)?.title)
            }
            prefs.edit { putStringSet(Constants.KEY_E2EE_UNDECRYPTABLE_IDS, undecryptableIds) }
        }

        // Save deletion tracker if modified
        if (trackerModified) {
            storage.saveDeletionTracker(deletionTracker)
            Logger.d(TAG, "💾 Deletion tracker updated")
        }

        // 🆕 v2.7.0 (Folders): entdeckte Server-Ordner lokal registrieren (auch leere).
        val newFoldersDiscovered = discoveredFolders.isNotEmpty() && folderStore.addFolders(discoveredFolders)

        // 🆕 v1.8.0: Server-Deletions erkennen (nach Downloads)
        val allLocalNotes = storage.loadAllNotes()
        val deletedOnServerCount =
            detectDeletions(serverNoteIds, allLocalNotes, deletionTracker, listingComplete = listingComplete && !migrating())

        if (deletedOnServerCount > 0) {
            Logger.d(TAG, "$deletedOnServerCount note(s) detected as deleted on server")
        }

        Logger.d(TAG, "📊 Total: $downloadedCount downloaded, $conflictCount conflicts, $skippedDeleted deleted")
        return DownloadResult(
            downloadedCount = downloadedCount,
            conflictCount = conflictCount,
            deletedOnServerCount = deletedOnServerCount,
            folderReconciledCount = folderReconciledCount,
            trashedDownloadedCount = trashedDownloadedCount,
            downloadFailed = downloadException != null,
            downloadError = downloadException?.message,
            adoptedNoteIds = adoptedNoteIds,
            foldersJsonEtag = foldersJsonEtag,
            newFoldersDiscovered = newFoldersDiscovered,
            deletionDetectionSkipped = !listingComplete,
            healedCount = healedCount,
            leftovers = leftovers,
            undecryptableCount = undecryptableIds.size,
            failedCount = failedCount,
            hiddenOnServer = hiddenOnServer
        )
    }

    /**
     * 🆕 v1.8.0: Erkennt Notizen, die auf dem Server gelöscht wurden.
     * 🔧 v1.8.1: Safety-Guard gegen leere serverNoteIds (verhindert Massenlöschung).
     *
     * Keine zusätzlichen HTTP-Requests! Nutzt die bereits geladene
     * serverNoteIds-Liste aus dem PROPFIND-Request.
     *
     * 🛡️ Issue #128: fail-closed — ein unvollständiges Listing löscht gar nichts.
     *
     * @param serverNoteIds Set aller Note-IDs auf dem Server (aus PROPFIND)
     * @param localNotes Alle lokalen Notizen
     * @param listingComplete false, wenn der Server-Scan nachweislich Lücken hat
     * @return Anzahl der als DELETED_ON_SERVER markierten Notizen
     */
    suspend fun detectDeletions(
        serverNoteIds: Set<String>,
        localNotes: List<Note>,
        deletionTracker: dev.dettmer.simplenotes.models.DeletionTracker = dev.dettmer.simplenotes.models.DeletionTracker(),
        listingComplete: Boolean = true
    ): Int {
        // 🆕 v2.8.0 (Local-Only Folders): Notizen in lokalen Ordnern nie als server-gelöscht markieren.
        val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
        val syncedNotes = localNotes.filter {
            it.syncStatus == SyncStatus.SYNCED && it.folderName?.lowercase() !in localOnlyFolders
        }

        // Die tatsächliche Vollständigkeit des Scans bleibt in DownloadResult erhalten.
        if (deletionDetectionBlocked(serverNoteIds, syncedNotes, localNotes.size, listingComplete && !migrating())) return 0

        // 🆕 v1.8.0 (IMPL_022): Statistik-Log für Debugging
        Logger.d(
            TAG,
            "🔍 detectDeletions: " +
                "serverNotes=${serverNoteIds.size}, " +
                "localSynced=${syncedNotes.size}, " +
                "localTotal=${localNotes.size}"
        )

        var deletedCount = 0
        for (note in syncedNotes) {
            // Nur SYNCED-Notizen prüfen:
            // - LOCAL_ONLY: War nie auf Server → irrelevant
            // - PENDING: Soll hochgeladen werden → nicht überschreiben
            // - CONFLICT: Wird separat behandelt
            // - DELETED_ON_SERVER: Bereits markiert
            if (note.id !in serverNoteIds) {
                val purgedRemotely = deletionTracker.isDeleted(note.id) &&
                    (deletionTracker.getDeletionTimestamp(note.id) ?: 0L) >= note.updatedAt
                if (note.trashedAt != null || purgedRemotely) {
                    // 🆕 v2.9.0 (Trash): already trashed + gone from server → purged on another device.
                    // 🆕 shared ledger: id in deletions.json with deletedAt ≥ updatedAt → hard-delete.
                    // Timestamp guard preserves a note legitimately re-created after the recorded purge.
                    storage.deleteNote(note.id)
                    Logger.d(
                        TAG,
                        "🔥 Note '${note.title}' (${note.id}) purged remotely → hard-deleted locally" +
                            if (purgedRemotely && note.trashedAt == null) " (shared ledger)" else ""
                    )
                } else {
                    // 🆕 v2.9.0 (Trash): Echte Server-Löschung → in den Papierkorb verschieben.
                    // KEIN updatedAt-Bump und KEIN PENDING: Ein Upload würde die Notiz auf dem Server
                    // wiederbeleben und mit dem DeletionTracker des anderen Clients ping-pongen. Ein
                    // bewusstes Restore durch den Nutzer setzt später PENDING + neuen Timestamp.
                    val updatedNote = note.copy(
                        syncStatus = SyncStatus.DELETED_ON_SERVER,
                        trashedAt = System.currentTimeMillis()
                    )
                    storage.saveNote(updatedNote)
                    deletedCount++

                    Logger.d(
                        TAG,
                        "🗑️ Note '${note.title}' (${note.id}) " +
                            "was deleted on server → moved to trash (DELETED_ON_SERVER)"
                    )
                    ActivityLog.log(
                        ActivityLog.Op.TRASH,
                        ActivityLog.Src.REMOTE,
                        id = note.id,
                        title = note.title,
                        folder = note.folderName,
                        why = "server_deletion_detected"
                    )
                }
            }
        }

        if (deletedCount > 0) {
            Logger.d(
                TAG,
                "📊 Server deletion detection complete: " +
                    "$deletedCount of ${syncedNotes.size} synced notes moved to trash"
            )
        }

        return deletedCount
    }

    /**
     * Die Sicherheitsnetze vor der Löscherkennung — true heißt: dieser Zyklus löscht nichts.
     *
     * Reihenfolge = Schärfe des Beweises: ein unvollständiges Listing *weiß*, dass Daten fehlen;
     * die beiden älteren Wächter raten anhand der Mengen.
     */
    private fun deletionDetectionBlocked(
        serverNoteIds: Set<String>,
        syncedNotes: List<Note>,
        localTotal: Int,
        listingComplete: Boolean
    ): Boolean {
        // 🛡️ Issue #128 SAFETY: Ein Ordner, der sich nicht listen ließ, ist nicht dasselbe wie ein
        // gelöschter Ordner. Ohne vollständiges Listing weiß niemand, ob eine Notiz wirklich fehlt —
        // also lieber eine Löschung einen Zyklus später erkennen als eine Notiz fälschlich trashen.
        if (!listingComplete) {
            Logger.w(
                TAG,
                "⚠️ detectDeletions: SKIPPED — server listing was incomplete " +
                    "(a folder failed to list or the scan aborted). " +
                    "serverNotes=${serverNoteIds.size}, localSynced=${syncedNotes.size}"
            )
            ActivityLog.log(
                ActivityLog.Op.DELETION_SKIPPED,
                ActivityLog.Src.LOCAL,
                why = "listing_incomplete"
            )
            return true
        }

        // 🔧 v1.8.1 SAFETY: Wenn serverNoteIds leer ist, NIEMALS Notizen als gelöscht markieren!
        // Ein leeres Set bedeutet wahrscheinlich: PROPFIND fehlgeschlagen, /notes/ nicht gefunden,
        // oder Netzwerkfehler — NICHT dass alle Notizen gelöscht wurden.
        if (serverNoteIds.isEmpty()) {
            Logger.w(
                TAG,
                "⚠️ detectDeletions: serverNoteIds is EMPTY! " +
                    "Skipping deletion detection to prevent data loss. " +
                    "localSynced=${syncedNotes.size}, localTotal=$localTotal"
            )
            return true
        }

        // 🔧 v1.9.0: Guard-Schwellenwert auf ≥10 angehoben
        // Vorher: syncedNotes.size > 1 — blockierte legitime Massenlöschung bei 2–5 Notizen
        // User mit wenigen Notizen, die alle über Nextcloud-Web-UI löschen, bekamen nie
        // DELETED_ON_SERVER. Bei ≥10 Notizen ist "alle gleichzeitig gelöscht" sehr unwahrscheinlich.
        // 🆕 v2.8.0: Schwellenwert bewusst auf die GEFILTERTE Menge (ohne local-only-Ordner) —
        // nur sie kann markiert werden. Ein Gesamt-Count würde z. B. bei 1 fehlenden Notiz +
        // vielen local-only-Notizen legitime Einzellöschungen dauerhaft blockieren.
        // 🆕 v2.19.0: Blockt schon, sobald MEHR ALS die Hälfte fehlt, nicht erst bei allen. Vorher
        // wanderten bei 49 von 50 fehlenden Notizen 49 in den Papierkorb, bereits getrashte wurden
        // endgültig gelöscht. Die Untergrenze von 10 bleibt, damit der v1.9.0-Fix für 2 bis 5
        // Notizen intakt ist.
        val potentialDeletions = syncedNotes.count { it.id !in serverNoteIds }
        if (syncedNotes.size >= ALL_DELETED_GUARD_THRESHOLD &&
            potentialDeletions * 100 > syncedNotes.size * MASS_DELETION_GUARD_PERCENT
        ) {
            Logger.e(
                TAG,
                "🚨 detectDeletions: $potentialDeletions of ${syncedNotes.size} synced notes " +
                    "would be marked as deleted! This is almost certainly a bug. " +
                    "serverNoteIds=${serverNoteIds.size}. ABORTING deletion detection."
            )
            ActivityLog.log(
                ActivityLog.Op.DELETION_SKIPPED,
                ActivityLog.Src.LOCAL,
                why = "mass_deletion_guard"
            )
            return true
        }

        return false
    }

    /**
     * Deletes a note from the server (JSON + Markdown).
     * Does NOT delete from local storage!
     *
     * Moved from WebDavSyncService.deleteNoteFromServer() in v2.0.0 (Commit 21).
     *
     * @param noteId The ID of the note to delete
     * @param isMove true, wenn nur der alte Pfad eines Verschiebens/Ordner-Renames aufgeräumt wird
     * @return true if at least one file was deleted (or already absent), false on error
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    @Suppress("CyclomaticComplexMethod")
    suspend fun deleteFromServer(
        noteId: String,
        folderName: String? = null,
        isMove: Boolean = false
    ): Boolean = withContext(ioDispatcher) {
        return@withContext try {
            val webdav = connectionManager.getOrCreateClient() ?: return@withContext false
            val serverUrl = urlBuilder.getServerUrl() ?: return@withContext false

            var deletedJson = false
            var deletedMd = false

            check(PendingServerDeletions.validPath(noteId, folderName))
            // 🔧 v2.0.0 (Issue #44): Use try/delete instead of exists()+delete() to avoid
            // false-negative exists() on servers returning 403 for HEAD on collections.
            val jsonUrl = urlBuilder.getNotesFolderUrl(serverUrl, folderName) + "$noteId.json"
            try {
                webdav.delete(jsonUrl)
                deletedJson = true
                Logger.d(TAG, "🗑️ Deleted from server: $noteId.json (from /$activeSyncFolderName/)")
            } catch (e: java.io.IOException) {
                // 404 bestätigt das Fehlen nur am beauftragten Pfad.
                if (!e.isWebDavNotFound()) throw e
            }

            // 🆕 v2.14.0: MD-Spiegel nur anfassen, wenn ein MD-Feature aktiv ist — sonst kostet
            // jede Löschung einen findAllByNoteId-PROPFIND + DELETE für Dateien, die es nie gab.
            // Trade-off (bewusst): in Mixed-Setups (anderes Gerät exportiert MD) bleiben hier
            // stale Mirrors liegen; das exportierende Gerät räumt sie bei seiner Löschung auf.
            if (markdownFeaturesEnabled()) {
                // Delete Markdown (v1.3.0: YAML-scan based approach)
                val mdUrls = mdMirrorUrls(webdav, serverUrl, folderName, noteId)
                for (mdUrl in mdUrls) {
                    // 🔧 v2.0.0 (Issue #44): try/delete instead of exists()+delete()
                    try {
                        webdav.delete(mdUrl)
                        deletedMd = true
                        Logger.d(TAG, "🗑️ Deleted from server: $mdUrl")
                    } catch (e: java.io.IOException) {
                        if (e.isWebDavNotFound()) {
                            Logger.w(TAG, "⚠️ MD file not found on server: $mdUrl")
                        } else {
                            throw e
                        }
                    }
                }
            }

            if (!deletedJson && !deletedMd) {
                // 🔧 v1.9.0 Fix: Note nicht auf Server = bereits gelöscht = Ziel erreicht
                Logger.w(TAG, "⚠️ Note $noteId not found on server (treating as already deleted)")
                return@withContext true
            }

            // 🆕 v1.9.0 (Opt 5): Content-Hash und E-Tag bei Deletion invalidieren
            // 🔧 v2.14.0: Bei einem Move NICHT — der Upload auf den neuen Pfad ist im selben Sync
            // schon gelaufen und hat den gültigen E-Tag gecacht. Löschen würde die Notiz direkt
            // danach als "Modified + no cached E-Tag" erneut herunterladen (bei Ordner-Rename
            // ein überflüssiger GET pro Notiz).
            if (!isMove) {
                eTagCache.clearForNote(noteId)
                eTagCache.clearMdPath(noteId)
                prefs.edit {
                    remove("content_hash_$noteId")
                    remove("content_hash_md_$noteId")
                    remove(ETagCache.baseHashKey(noteId))
                }
                Logger.d(TAG, "🗑️ Cleared E-Tag + content hash for deleted note: $noteId")
            }

            true
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to delete note from server: $noteId", e)
            false
        }
    }

    /**
     * MD-Kopien einer Notiz in [folderName], die [deleteFromServer] löschen soll.
     *
     * 🆕 v2.19.0: Ist ein Pfad gemerkt, ist er die einzige Kopie. Gelöscht wird er nur, wenn er in
     * genau diesem Ordner liegt: Bei einem Move hat der Export in den neuen Ordner ihn schon
     * umgesetzt und die alte Datei dabei gelöscht (Step 4). Ohne Pfad: Titel der lokalen Notiz,
     * sonst YAML-Scan nach allen Dateien mit der ID.
     */
    private suspend fun mdMirrorUrls(webdav: WebDavClient, serverUrl: String, folderName: String?, noteId: String): List<String> {
        val mdBaseUrl = urlBuilder.getMarkdownFolderUrl(serverUrl, folderName).trimEnd('/')
        val mdRoot = urlBuilder.getMarkdownUrl(serverUrl).trimEnd('/') + "/"
        val remembered = eTagCache.getMdPath(noteId)?.takeIf { it.startsWith(mdRoot) }
        if (remembered != null) return listOfNotNull(remembered.takeIf { it.substringBeforeLast('/') == mdBaseUrl })

        val note = storage.loadNote(noteId)
        if (note != null) {
            // Fast path: Note still exists locally, use title
            Logger.d(TAG, "🔍 MD deletion: Using title from local note")
            return listOf("$mdBaseUrl/" + markdownSyncManager.sanitizeFilename(note.title) + ".md")
        }
        // Fallback: Note deleted locally, scan YAML frontmatter (alle Zwillinge)
        Logger.d(TAG, "⚠️ MD deletion: Note not found locally, scanning YAML...")
        return markdownSyncManager.findAllByNoteId(webdav, "$mdBaseUrl/", noteId).map { "$mdBaseUrl/$it" }
            .ifEmpty {
                Logger.w(TAG, "⚠️ Could not determine MD filename for note $noteId")
                emptyList()
            }
    }

    /**
     * Heilt eine übersprungene, lokal vorhandene Notiz, deren Server-File gerade
     * verarbeitet wird (→ die Notiz ist nachweislich auf dem Server vorhanden), ohne
     * Datei-Download:
     *
     * - DELETED_ON_SERVER: Die Notiz liegt in der aktuellen Server-Liste, wurde aber
     *   lokal fälschlich als „gelöscht" markiert (z. B. durch einen v2.7.0-Ordner-Move-
     *   Race auf E-Tag-losen Servern, der den Eintrag für einen Sync-Durchlauf aus der
     *   PROPFIND-Liste fallen ließ; nichts setzt dieses Flag je zurück). Falsch-Flag
     *   löschen: zurück auf SYNCED + autoritativen Server-Ordner übernehmen. Lokaler
     *   Inhalt bleibt erhalten. Echt gelöschte Notizen sind NICHT in der Liste → ihr
     *   File wird nie verarbeitet → dieser Zweig läuft für sie nie.
     * - SYNCED: veraltetes folderName an den Server-Pfad angleichen.
     * - PENDING / LOCAL_ONLY / CONFLICT: echter lokaler Zustand → unangetastet.
     *
     * @return true wenn auf Platte geschrieben wurde (→ UI muss neu laden).
     */
    private suspend fun reconcileSkippedNote(localNote: Note?, serverFolder: String?): Boolean {
        if (localNote == null) return false
        return when (localNote.syncStatus) {
            SyncStatus.DELETED_ON_SERVER -> {
                // updatedAt NICHT bumpen, Status nicht PENDING → kein Re-Upload, keine Schleife
                // 🆕 v2.9.0 (Trash): trashedAt ebenfalls löschen — die Notiz ist nachweislich auf dem
                // Server vorhanden, die „in den Papierkorb verschoben"-Markierung war also falsch.
                storage.saveNote(
                    localNote.copy(
                        syncStatus = SyncStatus.SYNCED,
                        folderName = serverFolder,
                        trashedAt = null
                    )
                )
                Logger.d(
                    TAG,
                    "   🔧 Cleared false DELETED_ON_SERVER for ${localNote.id}: " +
                        "present in server listing → SYNCED, folder '$serverFolder'"
                )
                ActivityLog.log(
                    ActivityLog.Op.RESTORE,
                    ActivityLog.Src.REMOTE,
                    id = localNote.id,
                    title = localNote.title,
                    folder = serverFolder,
                    why = "self_heal_present_on_server"
                )
                true
            }
            SyncStatus.SYNCED -> {
                if (localNote.folderName == serverFolder) return false // kein unnötiger Write
                storage.saveNote(localNote.copy(folderName = serverFolder))
                Logger.d(
                    TAG,
                    "   📁 Reconciled folder for ${localNote.id}: " +
                        "'${localNote.folderName}' → '$serverFolder'"
                )
                true
            }
            else -> false // PENDING / LOCAL_ONLY / CONFLICT → lokaler Zustand gewinnt
        }
    }

    /**
     * Returns true if the user-visible content of [a] and [b] differs.
     * Intentionally excludes [Note.updatedAt] and [Note.syncStatus] — only the
     * fields a user can read or interact with are compared.
     */
    private fun noteContentDiffers(a: Note, b: Note): Boolean {
        if (a.isPinned != b.isPinned) return true
        if (a.color != b.color) return true
        if (a.folderName != b.folderName) return true
        // 🆕 v2.9.0 (Trash): Trash/Restore ist ein echter Unterschied — sonst schluckt der
        // E-Tag-Refresh-Branch ein Trash/Restore und die Notiz erscheint nicht im Papierkorb.
        if (a.trashedAt != b.trashedAt) return true
        // 🆕 v2.11.0 (Archive): Archivieren/Dearchivieren ist ein echter Unterschied —
        // gleiche Begründung wie trashedAt (ETag-Refresh darf den Zustandswechsel nicht schlucken).
        if (a.archivedAt != b.archivedAt) return true

        // 🔧 v2.21.0: Inhalt wie überall sonst (Typ, Titel, Text bzw. Items nach `order`)
        return a.contentDiffers(b)
    }
}
