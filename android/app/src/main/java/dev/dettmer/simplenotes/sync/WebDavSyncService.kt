package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.models.holdsLocalEdit
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.sync.webdav.NotWebDavException
import dev.dettmer.simplenotes.sync.webdav.RedirectException
import dev.dettmer.simplenotes.sync.webdav.RedirectedStream
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.AssetReferences
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.DeviceIdGenerator
import dev.dettmer.simplenotes.utils.Logger
import dev.dettmer.simplenotes.utils.SyncException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Result of manual Markdown sync operation
 */
data class ManualMarkdownSyncResult(val exportedCount: Int, val importedCount: Int)

/**
 * 🆕 v1.11.0: Ergebnis eines Upload-Durchlaufs.
 * Enthält neben der Anzahl auch die IDs der Notizen, für die ein Markdown-Export
 * durchgeführt wurde. Diese werden an importMarkdownFiles() weitergegeben, um
 * Re-Import der soeben exportierten Dateien zu verhindern.
 */
data class UploadBatchResult(
    val uploadedCount: Int,
    val markdownExportedNoteIds: Set<String>,
    // 🆕 v2.16.0: Uploads, die der Server per If-Match abgelehnt hat (412) — fremde Änderung.
    val conflictCount: Int = 0,
    // 🆕 v2.19.0: MD-Spiegel, deren Export/Löschung scheiterte (id → Fehler) — die JSON ist trotzdem oben.
    val markdownFailed: Map<String, Exception> = emptyMap(),
    // Notizen, deren PUT nach allen Versuchen scheiterte. Sie bleiben PENDING.
    val failedCount: Int = 0,
    val uploadedIds: Set<String> = emptySet()
)

/**
 * 🆕 v2.19.0: Ergebnis von [NoteUploader.retryMarkdownMirrors].
 * @param carriedOver ohne Request stehen gelassen — der nächste Upload erledigt sie.
 */
data class MarkdownRetryResult(
    val exportedIds: Set<String> = emptySet(),
    val failed: Map<String, Exception> = emptyMap(),
    val carriedOver: Set<String> = emptySet()
)

// Abbau: TECH_DEBT_ROADMAP.md Slice 4
@Suppress("LargeClass", "TooManyFunctions") // Functions extracted into NoteUploader/NoteDownloader/MarkdownSyncManager (v2.0.0)
class WebDavSyncService(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    // 🆕 v2.27.0: Ziel aus den Server-Einstellungen, das noch nicht bestätigt ist (Verbindungstest, Wechsel)
    private val draft: SyncTargetDraft? = null
) {
    /**
     * 🆕 v2.16.0: Wie viele **Notizen** auf eine Konfliktentscheidung warten.
     *
     * Die Phasenzähler summieren Ereignisse, nicht Notizen: Dieselbe Notiz wird in der
     * Upload-Phase erkannt (Server-ETag weicht ab → kein PUT) und in der Download-Phase gleich
     * noch einmal (sie hält jetzt eine lokale Änderung) — das Banner meldete dafür „2 Konflikte".
     * Der Ist-Zustand im Storage zählt dagegen pro Notiz und erfasst zusätzlich die, die aus
     * einem früheren Zyklus unentschieden liegengeblieben sind.
     *
     * Kostet einen Storage-Read pro Sync; der Cache ist an dieser Stelle warm, weil die
     * Phasen davor ohnehin über alle Notizen gelaufen sind. [fallback] greift, falls der Read
     * scheitert — lieber eine zu hohe Zahl als eine verschwiegene Warnung.
     */
    private suspend fun unresolvedConflicts(fallback: Int): Int = try {
        storage.loadAllNotes().count { it.syncStatus == SyncStatus.CONFLICT }
    } catch (e: java.io.IOException) {
        Logger.w(TAG, "⚠️ Could not count unresolved conflicts: ${e.message}")
        fallback
    }

    companion object {
        private const val TAG = "WebDavSyncService"
        private const val LEGACY_DEBUG_E2EE_LAYOUT = "debug_e2ee_layout"
        private const val HTTP_UNAUTHORIZED = 401

        // � v1.3.1: Mutex um parallele Syncs zu verhindern
        private val syncMutex = Mutex()

        /**
         * 🆕 v2.27.0: Für jede Änderung an Server, Ordner oder Benutzer. Wartet einen laufenden Sync ab, ein neuer
         * steigt solange aus. Der Sync liest das Ziel mehrfach: Wechselt es mittendrin, landet der Upload noch im
         * alten Ordner, und die Löscherkennung listet schon den neuen.
         */
        internal suspend fun <T> withSyncPaused(block: suspend () -> T): T = syncMutex.withLock { block() }

        /**
         * Darf [url] gelöscht werden? Nur wenn das PROPFIND das Verzeichnis geliefert hat und es
         * ausser sich selbst nichts enthält.
         *
         * - `entries == null` heisst 404 (siehe [WebDavClient.listOrNull]) — das Verzeichnis
         *   existiert nicht und ist damit *nicht* "leer"; ein DELETE liefe ins Leere (🔧 v2.14.0).
         * - depth=1 liefert das Verzeichnis selbst als Eintrag mit → "leer" = nur Self. Der
         *   Vergleich läuft über den dekodierten Pfad, damit Ordnernamen mit Sonderzeichen
         *   ("Test neu" → "Test%20neu" im href) korrekt als Self erkannt werden.
         */
        internal fun isDeletableEmptyDir(url: String, entries: List<WebDavResource>?): Boolean {
            if (entries == null) return false
            val dirPath = java.net.URI(url).path.trimEnd('/')
            return entries.none { it.href.path.trimEnd('/') != dirPath }
        }

        /**
         * 🔧 v1.9.0 / 🆕 v2.19.0: Löscht alle server-spezifischen Caches. Einzige Räumstelle für
         * Server-/Ordner-Wechsel, Restore und ab E2EE-Slice 4 die Migration.
         *
         * Ohne diesen Clear greift die Content-Hash-Skip-Logik in uploadSingleNoteParallel():
         * Hash matcht (Inhalt gleich) + E-Tag vom alten Server noch vorhanden → Upload übersprungen,
         * Note auf SYNCED gesetzt ohne je auf neuen Server hochgeladen zu werden.
         *
         * Gelöscht werden:
         * - etag_json_*    (JSON-Datei E-Tags, inkl. [Constants.KEY_FOLDERS_JSON_ETAG])
         * - etag_md_*      (Markdown-Datei E-Tags, inkl. etag_md_path_*)
         * - content_hash_* (JSON- und Markdown-Content-Hashes)
         * - lastSyncTimestamp + lastSuccessfulSync (damit hasUnsyncedChanges() korrekt funktioniert)
         * Die lokale Löschhistorie bleibt auch beim Layoutwechsel erhalten.
         *
         * @param keepBaseOf 🆕 v2.27.0: Notizen, die ETag und Textstand behalten, siehe [adoptNewTarget].
         */
        fun clearServerCaches(prefs: SharedPreferences, keepBaseOf: Set<String> = emptySet()) {
            prefs.edit { removeServerCaches(prefs, keepBaseOf) }
            Logger.d(TAG, "🧹 Cleared server caches (E-Tags, content hashes, sync timestamps)")
        }

        /** 🆕 v2.28.0: Für die Migration, die im selben Schreibvorgang das Ziel umstellt. */
        internal fun SharedPreferences.Editor.removeServerCaches(prefs: SharedPreferences, keepBaseOf: Set<String> = emptySet()) {
            val keep = keepBaseOf.flatMapTo(mutableSetOf()) { listOf(ETagCache.jsonETagKey(it), ETagCache.baseHashKey(it)) }
            (prefs.all.keys - keep).filter {
                it.startsWith("etag_json_") || it.startsWith("etag_md_") || it.startsWith("content_hash_")
            }.forEach { key -> remove(key) }
            remove(Constants.KEY_LAST_SYNC)
            remove(Constants.KEY_LAST_SUCCESSFUL_SYNC)
            remove(Constants.KEY_E2EE_UNDECRYPTABLE_IDS)
        }
    }

    private val storage: NotesStorage
    private val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
        .let { if (draft == null) it else it.withTarget(draft.serverUrl, draft.folderName) }
    private val gateChecker = SyncGateChecker(context, prefs, ioDispatcher)
    private val eTagCache = ETagCache(prefs)
    private val timestampManager = SyncTimestampManager(prefs)
    private val exceptionMapper = SyncExceptionMapper(context)
    private val urlBuilder = SyncUrlBuilder(prefs)
    private val connectionManager = ConnectionManager(context, prefs, draft)

    /** 🆕 v1.9.0: Configured sync folder name (loaded at sync start). */
    private var activeSyncFolderName: String = Constants.DEFAULT_SYNC_FOLDER_NAME

    /**
     * 🆕 v2.28.0 (E2EE-Slice 4): Zustand des laufenden Syncs, gesetzt nach der Marker-Prüfung. Außerhalb eines Laufs
     * im E2EE-Layout [E2eeState.Locked]: Wer dann noch liest oder schreibt, bekommt eine [E2eeException] statt
     * Klartext im verschlüsselten Ordner.
     */
    @Volatile private var runState: E2eeState? = null
    private val e2ee: () -> E2eeState = { runState ?: if (urlBuilder.e2eeLayout) E2eeState.Locked else E2eeState.Plain }

    init {
        if (BuildConfig.DEBUG) {
            Logger.d(TAG, "═══════════════════════════════════════")
            Logger.d(TAG, "🏗️ WebDavSyncService INIT")
            Logger.d(TAG, "Context: ${context.javaClass.simpleName}")
            Logger.d(TAG, "Thread: ${Thread.currentThread().name}")
        }

        try {
            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "    Creating NotesStorage...")
            }
            storage = NotesStorage(context)
            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "    ✅ NotesStorage created successfully")
                Logger.d(TAG, "    Notes dir: ${storage.getNotesDir()}")
            }
        } catch (e: Exception) {
            Logger.e(TAG, "💥 CRASH in NotesStorage creation!", e)
            Logger.e(TAG, "Exception: ${e.javaClass.name}: ${e.message}")
            throw e
        }

        if (BuildConfig.DEBUG) {
            Logger.d(TAG, "    SharedPreferences: $prefs")
            Logger.d(TAG, "✅ WebDavSyncService INIT complete")
            Logger.d(TAG, "═══════════════════════════════════════")
        }
    }

    private val folderStore = dev.dettmer.simplenotes.storage.FolderStore(context) // 🆕 v2.7.0 (Folders)

    private val markdownSyncManager = MarkdownSyncManager(
        prefs = prefs,
        storage = storage,
        eTagCache = eTagCache,
        urlBuilder = urlBuilder,
        connectionManager = connectionManager,
        timestampManager = timestampManager,
        ioDispatcher = ioDispatcher,
        folderStore = folderStore
    )

    private val sentUploads = SentUploads(context, eTagCache, urlBuilder) // 🆕 v2.28.0

    private val relocatedNotes = RelocatedNotes(
        storage = storage,
        eTagCache = eTagCache,
        urlBuilder = urlBuilder,
        folderStore = folderStore,
        pendingDeletions = PendingServerDeletions(context),
        markdownSyncManager = markdownSyncManager,
        markdownEnabled = ::markdownFeaturesEnabled,
        sentUploads = sentUploads,
        e2ee = e2ee
    )

    private val noteUploader = NoteUploader(
        prefs = prefs,
        storage = storage,
        eTagCache = eTagCache,
        urlBuilder = urlBuilder,
        ioDispatcher = ioDispatcher,
        folderStore = folderStore, // 🆕 v2.8.0 (Local-Only Folders)
        markdownExporter = { webdav, serverUrl, note, mdDirExists ->
            markdownSyncManager.exportSingle(webdav, serverUrl, note, mdDirExists)
        },
        // 🆕 v2.9.0 (Trash): getrashte Notiz → Server-MD löschen statt exportieren.
        markdownDeleter = { webdav, serverUrl, note ->
            markdownSyncManager.deleteSingle(webdav, serverUrl, note)
        },
        // 🆕 v2.14.0 Self-Heal: PUT-404/409 → das persistierte notes/-Flag ist stale.
        onMissingServerDir = { connectionManager.notesDirEnsured = false },
        connectionManager = connectionManager,
        relocatedNotes = relocatedNotes,
        sentUploads = sentUploads,
        e2ee = e2ee
    )

    @androidx.annotation.VisibleForTesting
    internal val noteDownloader = NoteDownloader(
        prefs = prefs,
        storage = storage,
        eTagCache = eTagCache,
        urlBuilder = urlBuilder,
        connectionManager = connectionManager,
        markdownSyncManager = markdownSyncManager,
        ioDispatcher = ioDispatcher,
        folderStore = folderStore,
        migrating = { E2eeGate.migrating(context) },
        e2ee = e2ee
    )

    private val folderSyncManager = FolderSyncManager( // 🆕 v2.7.0 (Folders)
        urlBuilder = urlBuilder,
        folderStore = folderStore,
        prefs = prefs,
        e2ee = e2ee
    )

    private val deletionSyncManager = DeletionSyncManager(urlBuilder, e2ee, prefs) // 🆕 shared ledger

    // 🆕 Bild-Attachments
    private val assetStore = AssetStore(context)
    private val assetSyncManager = AssetSyncManager(
        prefs = prefs,
        assetStore = assetStore,
        urlBuilder = urlBuilder,
        connectionManager = connectionManager,
        ioDispatcher = ioDispatcher,
        e2ee = e2ee
    )

    /**
     * ⚡ v1.3.1: Gecachten WebDavClient-Client zurückgeben oder erstellen
     * Spart ~100ms pro Aufruf durch Wiederverwendung
     * 🆕 Issue #21: internal für NotesImportWizard-Zugriff
     */
    internal fun getOrCreateWebDavClient(): WebDavClient? = connectionManager.getOrCreateClient()

    /**
     * 🆕 v2.0.0: Delegiert an SyncUrlBuilder (extrahiert in Commit 17).
     */
    internal fun getServerUrl(): String? = urlBuilder.getServerUrl()

    /**
     * 🔧 v2.3.0: Checks if an IOException signals an HTTP 401 authentication failure.
     * Used in directory-ensure methods to let auth errors propagate
     * instead of being masked by the exists/list fallback logic.
     * See: bug-401-error-mapping.md
     */
    private fun isAuthException(e: IOException): Boolean {
        if (e is WebDavException) {
            return e.statusCode == HTTP_UNAUTHORIZED
        }
        val msg = e.message?.lowercase().orEmpty()
        return msg.contains("authentication failed")
    }

    /**
     * Stellt sicher dass notes-md/ Ordner existiert
     *
     * Wird beim ersten erfolgreichen Sync aufgerufen (unabhängig von MD-Feature).
     * Cached in Memory - nur einmal pro App-Session.
     */

    /** MD-Export ODER MD-Auto-Import aktiv — Gate für alle Requests gegen `notes-md/`. Im E2EE-Layout aus. */
    private fun markdownFeaturesEnabled(): Boolean = urlBuilder.markdownExportEnabled || urlBuilder.markdownImportEnabled

    private fun ensureMarkdownDirectoryExists(webdav: WebDavClient, serverUrl: String) {
        if (connectionManager.markdownDirEnsured) return

        try {
            val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)

            // 🔧 v2.0.0 (Issue #44): exists() may throw IOException on servers with auth quirks.
            // Fallback: try list() — if it succeeds, the directory exists.
            val dirExists = try {
                webdav.exists(mdUrl)
            } catch (e: IOException) {
                if (isAuthException(e)) throw e
                Logger.w(TAG, "⚠️ notes-md/ exists() check failed: ${e.message}, trying list()")
                try {
                    webdav.list(mdUrl)
                    true
                } catch (listEx: IOException) {
                    if (isAuthException(listEx)) throw listEx
                    Logger.w(TAG, "⚠️ notes-md/ list() fallback also failed: ${listEx.message}")
                    false
                }
            }

            if (!dirExists) {
                webdav.createDirectory(mdUrl)
                Logger.d(TAG, "📁 Created notes-md/ directory (for future use)")
            }

            connectionManager.markdownDirEnsured = true
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to create notes-md/: ${e.message}")
            // Nicht kritisch - User kann später manuell erstellen
        }
    }

    /**
     * ⚡ v1.3.1: Stellt sicher dass notes/ Ordner existiert (mit Cache)
     *
     * Spart ~500ms pro Sync durch Caching
     * 🔧 v2.0.0 (Issue #44): Fallback auf list() wenn exists() fehlschlägt
     *
     * @return true, wenn der Ordner eben erst angelegt wurde (MKCOL 2xx), siehe [resetAfterFolderRecreated].
     */
    @Suppress("ThrowsCount") // Auth re-throws in exists/list fallback + outer re-throw
    private fun ensureNotesDirectoryExists(webdav: WebDavClient, notesUrl: String): Boolean {
        if (connectionManager.notesDirEnsured) {
            Logger.d(TAG, "⚡ $activeSyncFolderName/ directory already verified (cached)")
            return false
        }

        try {
            Logger.d(TAG, "🔍 Checking if $activeSyncFolderName/ directory exists...")
            // 🔧 v2.0.0 (Issue #44): exists() may throw if server returns unexpected HTTP code.
            // Fallback: try list() — PROPFIND works universally (Jianguoyun, Nextcloud, Apache).
            val dirExists = try {
                webdav.exists(notesUrl)
            } catch (e: IOException) {
                if (isAuthException(e)) throw e
                Logger.w(TAG, "⚠️ exists() check failed: ${e.message}, trying list()")
                try {
                    webdav.list(notesUrl)
                    true
                } catch (listEx: IOException) {
                    if (isAuthException(listEx)) throw listEx
                    Logger.w(TAG, "⚠️ list() fallback also failed: ${listEx.message}")
                    false
                }
            }
            var created = false
            if (!dirExists) {
                Logger.d(TAG, "📁 Creating $activeSyncFolderName/ directory...")
                created = webdav.createDirectory(notesUrl)
            }
            Logger.d(TAG, "    ✅ $activeSyncFolderName/ directory ready")
            connectionManager.notesDirEnsured = true
            return created
        } catch (e: Exception) {
            Logger.e(TAG, "💥 CRASH checking/creating $activeSyncFolderName/ directory!", e)
            throw e
        }
    }

    /**
     * Der Sync-Ordner fehlte auf dem Server (gelöscht, Server neu aufgesetzt): was dort lag, ist weg.
     * Wie bei einem Serverwechsel alles wieder hochladen. Sonst hielte detectDeletions die bisher
     * synchronisierten Notizen für serverseitig gelöscht und legte sie in den Papierkorb. Die Flags
     * der Nachbarordner sind dann genauso veraltet.
     */
    private suspend fun resetAfterFolderRecreated() {
        clearServerCaches(prefs)
        connectionManager.markdownDirEnsured = false
        connectionManager.assetsDirEnsured = false
        val count = storage.resetAllSyncStatusToPending()
        Logger.w(TAG, "🔄 $activeSyncFolderName/ was missing on the server, $count notes queued for upload again")
    }

    /**
     * 🆕 v2.27.0: Der Sync-Status stammt von einem anderen Ziel: in den Einstellungen gewechselt oder ein Backup
     * mit anderem Server eingespielt. Danach gilt er für dieses, und der Sync läuft normal weiter.
     *
     * Was hier fehlt, wird hochgeladen, statt als gelöscht zu gelten. Was hier schon liegt, vergleicht der Download:
     * Die neuere Fassung gewinnt. Alles pauschal hochzuladen überschriebe Änderungen anderer Geräte, schon wenn
     * derselbe Server nur eine neue Adresse bekommt.
     *
     * Passt der ETag noch, ist es dieselbe Datei und der Download fällt weg. Behalten wird er auch bei einer hier
     * geänderten Notiz: Liegt auf dem neuen Ziel ein anderer Text, gibt das einen Konflikt, statt ihn blind zu
     * überschreiben. Ist es noch der zuletzt gemeinsame, lädt die Änderung hoch ([RelocatedNotes.adoptUnchanged]).
     *
     * Scheitert das Listing, scheitert der Sync, und der nächste gleicht erneut ab.
     */
    private suspend fun adoptNewTarget(webdav: WebDavClient, serverUrl: String) {
        val notes = storage.loadAllNotes(forceReload = true).associateBy { it.id }
        // Nur-lokale Ordner überspringt auch der Download, dort zählt eine Notiz nicht als vorhanden.
        val files = webdav.findNoteFiles(urlBuilder, connectionManager, serverUrl, notes.keys)
        files.failure?.let { throw it }
        val present = files.newest().filterValues { !folderStore.isLocalOnly(it.folder) }
        val keepBaseOf = present.filter { (id, copy) ->
            notes.getValue(id).syncStatus.holdsLocalEdit || etagsMatch(copy.etag, eTagCache.getJsonETag(id))
        }
        clearServerCaches(prefs, keepBaseOf.keys)
        val edited = keepBaseOf.mapKeys { (id, _) -> notes.getValue(id) }.filter { (note, copy) ->
            val known = eTagCache.getJsonETag(note.id)
            // Ein offener Konflikt bleibt offen. Ohne gemerkten ETag lädt die Notiz ohnehin hoch.
            note.syncStatus == SyncStatus.PENDING && known != null && !etagsMatch(copy.etag, known)
        }
        relocatedNotes.adoptUnchanged(webdav, serverUrl, edited)
        val count = storage.resetAllSyncStatusToPending(except = present.keys)
        Logger.i(TAG, "🔀 Sync target changed: ${present.size} notes already there, $count queued for upload")
    }

    /**
     * Prüft ob lokale Änderungen seit letztem Sync vorhanden sind (v1.1.2)
     * Performance-Optimierung: Vermeidet unnötige Sync-Operationen
     *
     * @return true wenn unsynced changes vorhanden, false sonst
     */
    // Abbau: TECH_DEBT_ROADMAP.md Slice 4
    @Suppress("CyclomaticComplexMethod")
    suspend fun hasUnsyncedChanges(): Boolean = withContext(ioDispatcher) {
        if (E2eeGate.migrating(context)) return@withContext true
        return@withContext try {
            // 🆕 v2.17.0: Fehlende Zugangsdaten bei konfiguriertem Server sind ein Fehler, kein
            // „nichts zu synchronisieren". Bisher endete der Sync hier lautlos mit „Bereits
            // synchronisiert" — nach einem Gerätewechsel (Credentials kommen by design nicht mit)
            // war der einzige Hinweis eine Notification nach 24 Stunden, mit falscher Diagnose.
            // true → syncNotesInternal() läuft an und liefert die echte Fehlermeldung, die von dort
            // als Banner und Notification hochkommt.
            if (getServerUrl() != null && !CredentialStore.hasCredentials(context)) {
                Logger.w(TAG, "⚠️ Server configured but credentials missing - surfacing as sync error")
                return@withContext true
            }

            // 🆕 v2.20.0 (E2EE-Slice 1): Solange gesperrt, muss jeder Lauf neu prüfen, sonst hebt
            // sich die Sperre bei „Server immer prüfen = aus" ohne lokale Änderung nie auf.
            if (isE2eeBlocked()) {
                Logger.d(TAG, "🔒 Sync paused by encryption marker - re-checking: true")
                return@withContext true
            }

            // Auch ohne lokale Änderung muss „Erneut versuchen“ die Serverfassung neu lesen.
            if (E2eeGate.undecryptableIds(prefs, urlBuilder).isNotEmpty()) return@withContext true

            // 🆕 v2.27.0: Das neue Ziel kennt die Notizen noch nicht
            if (SyncTarget.hasChanged(context, prefs)) {
                Logger.d(TAG, "🔀 Sync target changed - has changes: true")
                return@withContext true
            }

            val lastSyncTime = getLastSyncTimestamp()

            // Check 1: Never synced
            if (lastSyncTime == 0L) {
                Logger.d(TAG, "📝 Never synced - has changes: true")
                return@withContext true
            }

            // 🆕 v2.7.0 (Folders): ungesyncte Ordner-Metadaten (Farbe/Anlage/Rename/Löschung)
            if (prefs.getBoolean(Constants.KEY_FOLDERS_DIRTY, false)) {
                Logger.d(TAG, "📁 Folder metadata dirty - has changes: true")
                return@withContext true
            }

            // 🆕 v2.8.0 (Local-Only Folders): ausstehende „Vom Server entfernen"-Tombstones
            if (folderStore.getServerRemovalQueue().isNotEmpty()) {
                Logger.d(TAG, "📁 Folder server-removal queue pending - has changes: true")
                return@withContext true
            }

            // 🆕 v2.9.x (Trash): ausstehende Server-Löschungen aus „Papierkorb leeren"
            if (PendingServerDeletions(context).getForCurrentTarget().isNotEmpty()) {
                Logger.d(TAG, "🗑️ Pending server deletions - has changes: true")
                return@withContext true
            }

            // 🆕 v2.19.0: offene Export-Probleme — sonst täte ein manueller Sync bei ausgeschaltetem
            // „Server immer prüfen" nichts, und der Retry bliebe wirkungslos. Kostet nur, solange
            // ein Fehler offen ist.
            if (ExportProblems.load(prefs) != null) {
                Logger.d(TAG, "⚠️ Export problems pending - has changes: true")
                return@withContext true
            }

            // Check 2: Local changes (Timestamp ODER SyncStatus)
            // 🛡️ v1.8.2 (IMPL_19a): Klassen-Feld nutzen statt neue Instanz
            val allNotes = storage.loadAllNotes()
            // 🆕 v2.8.0: local-only-Ordner-Notizen ausschließen — PENDING-Notizen dort werden
            // nie hochgeladen und würden sonst eine Endlosschleife im Sync-Scheduler auslösen.
            val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
            // 🛡️ v1.8.2 (IMPL_22): Auch PENDING-Status prüfen —
            // nach Server-Wechsel wird syncStatus auf PENDING gesetzt, aber updatedAt bleibt gleich
            val hasLocalChanges = allNotes.any { note ->
                note.folderName?.lowercase() !in localOnlyFolders &&
                    (
                        note.updatedAt > lastSyncTime ||
                            note.syncStatus == dev.dettmer.simplenotes.models.SyncStatus.PENDING
                        )
            }

            if (hasLocalChanges) {
                val unsyncedByTime = allNotes.count { it.updatedAt > lastSyncTime }
                val unsyncedByStatus = allNotes.count {
                    it.syncStatus ==
                        dev.dettmer.simplenotes.models.SyncStatus.PENDING
                }
                Logger.d(TAG, "📝 Local changes: $unsyncedByTime by timestamp, $unsyncedByStatus PENDING")
                return@withContext true
            }

            // Check 3: Server changes (respects user preference)
            val alwaysCheckServer = prefs.getBoolean(Constants.KEY_ALWAYS_CHECK_SERVER, true)

            if (!alwaysCheckServer) {
                Logger.d(TAG, "⏭️ Server check disabled by user - has changes: false")
                return@withContext false
            }

            // 🆕 v2.14.0: Kein Pre-Check-Request mehr. Der frühere checkServerForChanges()
            // konnte nie false liefern (JSON galt immer als potenziell geändert) — seine
            // 2–3 Requests waren reine Kosten. Die eigentliche Ersparnis liefern die
            // Datei-E-Tags während des Downloads.
            if (getServerUrl() == null) {
                // Kein Server konfiguriert: Konfigurationsfall, kein Fehler.
                Logger.d(TAG, "⏭️ Cannot check server - no server URL configured")
                return@withContext false
            }

            Logger.d(TAG, "📊 Final check: local=false, server assumed changed (file E-Tags decide)")
            true
        } catch (e: Exception) {
            // 🔧 v1.7.2 KRITISCH: Bei Server-Fehler (Timeout, etc.) return TRUE!
            // Grund: Besser fälschlich synchen als "Already synced" zeigen obwohl Server nicht erreichbar
            Logger.e(TAG, "❌ Failed to check server for changes: ${e.message}")
            Logger.d(TAG, "⚠️ Returning TRUE (will attempt sync) - server check failed")
            true // Sicherheitshalber TRUE → Sync wird versucht und gibt dann echte Fehlermeldung
        }
    }

    /**
     * Prüft ob WebDAV-Server erreichbar ist (ohne Sync zu starten)
     * Verwendet einen HTTP-HEAD-Request als Erreichbarkeitsprüfung.
     *
     * @param userAction 🆕 v2.21.0: true bei Nutzeraktionen, dann zählt ein TLS-Fehler als erreichbar
     *   und der folgende Request zeigt die echte Zertifikatsmeldung ([Reachability.TlsError]).
     * @return true wenn Server erreichbar ist, false sonst
     */
    suspend fun isServerReachable(userAction: Boolean = false): Boolean = when (reachability()) {
        Reachability.Reachable -> true
        is Reachability.TlsError -> userAction
        Reachability.Unreachable -> false
    }

    /** 🆕 v2.21.0: Für Hintergrund-Syncs, die einen Zertifikatsfehler anders melden als „nicht erreichbar". */
    suspend fun reachability(): Reachability = gateChecker.checkReachability()

    /** 🆕 v2.20.0 (E2EE-Slice 1): Letzter Sync fand den Ordner verschlüsselt. Kein Request. */
    fun isE2eeBlocked(): Boolean = E2eeGate.migrating(context) || E2eeGate.isBlocked(prefs, urlBuilder)

    /**
     * 🆕 v2.20.0 (E2EE-Slice 1): Für Direktpfade außerhalb des Syncs (Löschen, Ordner räumen,
     * Markdown). Ein GET pro Nutzeraktion, fail-closed, schreibt keinen Zustand. Ohne
     * Zugangsdaten oder URL erreicht der Aufrufer den Server ohnehin nicht.
     */
    suspend fun isServerLocked(): Boolean = withSyncPaused { serverLocked() }

    /** @param failClosed `false`: Prüffehler werfen, für Aufrufer, die den Grund melden. Geschrieben wird so auch nichts. */
    private suspend fun serverLocked(failClosed: Boolean = true): Boolean = withContext(ioDispatcher) {
        if (E2eeGate.migrating(context)) return@withContext true
        val webdav = getOrCreateWebDavClient() ?: return@withContext false
        val serverUrl = getServerUrl() ?: return@withContext false
        if (failClosed) {
            E2eeGate.isLocked(context, webdav, urlBuilder, serverUrl)
        } else {
            !E2eeGate.state(context, webdav, urlBuilder, serverUrl).canSync
        }
    }

    internal var migrationStatus: MigrationStatus? = null
        private set

    internal suspend fun startMigration(
        passphrase: String,
        recovery: String,
        replaceLeftover: Boolean = false,
        skipMissingImages: Boolean = false
    ): MigrationStatus = migrationPaused { run(passphrase, recovery, replaceLeftover, skipMissingImages) }

    /** Siehe [E2eeMigration.abort]. */
    internal suspend fun abortMigration(): MigrationStatus = migrationPaused { abort() }

    private suspend fun migrationPaused(action: suspend E2eeMigration.() -> MigrationStatus) = withSyncPaused {
        withContext(ioDispatcher) {
            try {
                runMigration(action)
            } finally {
                connectionManager.clearSession()
            }
        }
    }

    private suspend fun runMigration(action: suspend E2eeMigration.() -> MigrationStatus = { run(null, null) }): MigrationStatus {
        val status = if (draft != null || !canSync().canSync) {
            MigrationStatus(null, MigrationStop.PAUSED)
        } else {
            connectionManager.clearSession()
            val client = getOrCreateWebDavClient()?.forMigration()
            val serverUrl = getServerUrl()
            if (client == null || serverUrl == null) {
                MigrationStatus(null, MigrationStop.TARGET)
            } else {
                E2eeMigration(context, prefs, storage, client) { noteDownloader.downloadAll(client, serverUrl) }.action()
            }
        }
        migrationStatus = status
        return status
    }

    /**
     * 🆕 v2.28.0 (E2EE-Slice 4C): Dieses Gerät tritt einem von einem anderen Gerät verschlüsselten Ordner bei, siehe
     * [E2eeSwitch.join]. Danach ein normaler Sync. @return Zahl der Notizen, die er hochlädt, `null` = noch nicht bereit.
     */
    internal suspend fun joinEncryption(secret: String): Int? = e2eeSwitch { join(secret) }

    /** 🆕 v2.28.0 (E2EE-Slice 4D): Siehe [E2eeSwitch.disable]. Auch die Antwort auf „Marker fehlt“. */
    internal suspend fun disableEncryption() = e2eeSwitch { disable() }

    /** 🆕 v2.28.0 (E2EE-Slice 5): Siehe [E2eeSwitch.verify]. */
    internal suspend fun verifyEncryptionSecret(secret: String) = e2eeSwitch { verify(secret) }

    /** 🆕 v2.28.0 (E2EE-Slice 5): Siehe [E2eeSwitch.removePlaintext]. */
    internal suspend fun removePlaintextCopy() = e2eeSwitch { removePlaintext() }

    /** 🆕 v2.28.0 (E2EE-Slice 5): Laufende Migration fortsetzen, ohne den normalen Sync danach. */
    internal suspend fun resumeMigration(): MigrationStatus = migrationPaused { run(null, null) }

    /**
     * 🆕 v2.28.0 (E2EE-Slice 5): Zustand des Ziels für die Einstellungen, ein GET. `null` = nicht erreichbar oder kein
     * Server. Schreibt nichts, auch keinen Sperrvermerk.
     *
     * @throws NotWebDavException Dort antwortet eine Anmeldeseite, gleich ob selbst oder per Umleitung.
     */
    internal suspend fun e2eeState(): E2eeState? = withContext(ioDispatcher) {
        try {
            val client = getOrCreateWebDavClient() ?: return@withContext null
            val serverUrl = getServerUrl() ?: return@withContext null
            E2eeGate.state(context, client, urlBuilder, serverUrl)
        } catch (e: NotWebDavException) {
            throw e
        } catch (e: RedirectException) {
            throw NotWebDavException("Not the server: ${e.message}", e)
        } catch (e: IOException) {
            Logger.w(TAG, "E2EE state check failed: ${e.message}")
            null
        } finally {
            connectionManager.clearSession()
        }
    }

    private suspend fun <T> e2eeSwitch(action: suspend E2eeSwitch.() -> T): T = withSyncPaused {
        withContext(ioDispatcher) {
            try {
                val client = checkNotNull(getOrCreateWebDavClient()) { "No credentials" }
                try {
                    E2eeSwitch(context, prefs, storage, client).action()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val folder = urlBuilder.plainNotesUrl(getServerUrl().orEmpty())
                    throw if (E2eeGate.isLoginPage(client, folder, e)) NotWebDavException("Not the server: ${e.message}", e) else e
                }
            } finally {
                connectionManager.clearSession()
            }
        }
    }

    private fun migrationBlocked() = SyncResult(
        isSuccess = false,
        e2eeBlocked = true,
        errorMessage = context.getString(R.string.e2ee_status_migrating)
    )

    fun isOnWiFi(): Boolean = gateChecker.isOnWiFi()

    fun canSync(): SyncGateResult = gateChecker.canSync()

    suspend fun testConnection(): SyncResult = withSyncPaused {
        if (E2eeGate.migrating(context)) migrationBlocked() else testConnectionPaused()
    }

    /** Der HEAD davor folgt auch auf eine Weboberfläche, das PROPFIND nicht. Dann nennt die Meldung deren Adresse. */
    private fun notWebDavMessage(e: Exception): String =
        if (e is RedirectException) mapSyncExceptionToMessage(e) else context.getString(R.string.sync_error_not_webdav)

    private suspend fun testConnectionPaused(): SyncResult = withContext(ioDispatcher) {
        return@withContext try {
            val webdav = getOrCreateWebDavClient() ?: return@withContext SyncResult(
                isSuccess = false,
                errorMessage = context.getString(R.string.error_credentials_not_configured)
            )

            val serverUrl = getServerUrl() ?: return@withContext SyncResult(
                isSuccess = false,
                errorMessage = context.getString(R.string.error_server_url_not_configured)
            )

            // Only test if directory exists or can be created
            // 🔧 v2.0.0 (Issue #44): exists() may throw on Jianguoyun — let it propagate;
            // the outer catch maps it to an error message properly.
            val exists = webdav.exists(serverUrl)
            if (!exists) {
                webdav.createDirectory(serverUrl)
            }

            // 🔧 v2.3.0 (Issue #55): Verify WebDAV capability with PROPFIND.
            // HEAD/exists() can return 200 on any HTTP server, but PROPFIND verifies
            // the URL is an actual WebDAV collection. Without this check, testConnection()
            // reports "Reachable" for non-WebDAV URLs, and the subsequent MKCOL fails with 404.
            try {
                webdav.list(serverUrl)
            } catch (e: Exception) {
                Logger.w(TAG, "⚠️ PROPFIND failed on base URL: ${e.message}")
                return@withContext SyncResult(
                    isSuccess = false,
                    errorMessage = notWebDavMessage(e)
                )
            }

            // 🔧 v1.9.0 Fix: activeSyncFolderName VOR getNotesUrl() laden
            activeSyncFolderName = prefs.getString(
                Constants.KEY_SYNC_FOLDER_NAME,
                Constants.DEFAULT_SYNC_FOLDER_NAME
            ) ?: Constants.DEFAULT_SYNC_FOLDER_NAME

            // 🆕 v2.20.0 (E2EE-Slice 1): verbunden, aber der Ordner ist verschlüsselt → kein
            // „bereit für den ersten Sync". Schreibt keinen Zustand; Prüffehler → normaler Text.
            // 🆕 v2.28.0 (Slice 4): Mit passendem Schlüssel geht es weiter wie im Klartext.
            val e2eeState = try {
                E2eeGate.state(context, webdav, urlBuilder, serverUrl)
            } catch (e: IOException) {
                Logger.d(TAG, "e2ee probe failed during testConnection: ${e.message}")
                E2eeState.Plain
            }
            if (!e2eeState.canSync) {
                val text = if (e2eeState == E2eeState.MarkerGone) {
                    R.string.test_connection_e2ee_marker_gone
                } else {
                    R.string.test_connection_e2ee_blocked
                }
                return@withContext SyncResult(isSuccess = true, infoMessage = context.getString(text, activeSyncFolderName))
            }

            // 🆕 Issue #21: Sync-Ordner prüfen und Status mit Ordnernamen kommunizieren
            val notesUrl = urlBuilder.getNotesUrl(serverUrl)
            val notesExist = try {
                webdav.exists(notesUrl)
            } catch (e: Exception) {
                Logger.d(TAG, "exists() check failed during testConnection: ${e.message}")
                false
            }
            val folderName = activeSyncFolderName
            val infoMessage = if (notesExist) {
                val mdExists = try {
                    webdav.exists(urlBuilder.getMarkdownUrl(serverUrl))
                } catch (e: Exception) {
                    Logger.d(TAG, "md exists() check failed during testConnection: ${e.message}")
                    false
                }
                if (mdExists) {
                    context.getString(R.string.test_connection_success_md_exists, folderName)
                } else {
                    context.getString(R.string.test_connection_success_with_notes, folderName)
                }
            } else {
                context.getString(R.string.test_connection_success_first_sync, folderName)
            }

            SyncResult(
                isSuccess = true,
                syncedCount = 0,
                errorMessage = null,
                infoMessage = infoMessage
            )
        } catch (e: Exception) {
            val cause = redirectBefore(e)
            SyncResult(
                isSuccess = false,
                errorMessage = mapSyncExceptionToMessage(cause),
                untrustedCertificate = untrustedCertificateOf(cause)
            )
        }
    }

    /**
     * Das HEAD folgt auch auf andere Server. Scheitert erst deren Zertifikat, ging eine Umleitung voraus, der das PROPFIND
     * nicht folgt. Dann gilt sie als Fehler, sonst böte der Dialog das falsche Zertifikat zum Vertrauen an.
     */
    private fun redirectBefore(e: Exception): Exception {
        if (SyncExceptionMapper.sslKind(e) == null) return e
        return try {
            getServerUrl()?.let { getOrCreateWebDavClient()?.list(it) }
            e
        } catch (redirect: RedirectException) {
            redirect
        } catch (again: IOException) {
            Logger.d(TAG, "No redirect before the TLS error: ${again.message}")
            e
        }
    }

    /**
     * 🆕 v2.21.0: Zertifikat abgelehnt → Leaf auslesen, der Nutzer kann ihm vertrauen. Nur bei
     * UNTRUSTED: Ein CA-gültiges Zertifikat mit falschem Hostnamen zu pinnen hebelte die
     * Hostname-Prüfung aus. Self-signed ohne SAN scheitert zuerst am Trust und bleibt abgedeckt.
     */
    private fun untrustedCertificateOf(e: Exception): CertificateInfo? {
        if (SyncExceptionMapper.sslKind(e) != SslKind.UNTRUSTED) return null
        return getServerUrl()?.let { TrustedCertificate.fetchLeaf(it, prefs) }
    }

    suspend fun syncNotes(trigger: ActivityLog.Trigger?): SyncResult =
        syncNotesInternal().also { logSyncOutcome(it, trigger) }

    // Ein Ort für alle vier Aufrufer (Worker, pullToRefresh, onResume, Einstellungen):
    // vorher schrieb nur der Worker, ein manueller Sync blieb unsichtbar.
    private fun logSyncOutcome(result: SyncResult, trigger: ActivityLog.Trigger?) {
        when {
            // Die Sperre protokolliert E2eeGate.record beim Übergang, nicht jeder Lauf.
            result.e2eeBlocked -> Unit
            !result.isSuccess -> ActivityLog.log(
                ActivityLog.Op.SYNC_FAIL,
                ActivityLog.Src.LOCAL,
                err = result.errorMessage ?: "unknown",
                trigger = trigger
            )
            // Guard bleibt: Leerlauf-Syncs verdrängen sonst die Zeilen, wegen derer es das Log gibt.
            result.syncedCount > 0 -> ActivityLog.log(
                ActivityLog.Op.SYNC_OK,
                ActivityLog.Src.LOCAL,
                why = "synced=${result.syncedCount}",
                trigger = trigger
            )
        }
    }

    /**
     * 🆕 v2.19.0: Protokolliert Export-Probleme nur beim Übergang, nicht bei jedem Sync, der sie
     * stehen lässt. Sonst verdrängt ein offener Fehler das restliche Protokoll.
     */
    private suspend fun logExportFailTransitions(before: ExportProblems?, after: ExportProblems) {
        val known = before?.markdownFailedIds.orEmpty()
        (after.markdownFailedIds - known).forEach { id ->
            val note = storage.loadNote(id)
            ActivityLog.log(
                ActivityLog.Op.EXPORT_FAIL,
                ActivityLog.Src.LOCAL,
                id = id,
                title = note?.title,
                folder = note?.folderName,
                why = "markdown",
                err = after.markdownReason
            )
        }
        if (after.assetsFailed > 0 && (before?.assetsFailed ?: 0) == 0) {
            ActivityLog.log(ActivityLog.Op.EXPORT_FAIL, ActivityLog.Src.LOCAL, why = "assets", err = after.assetsReason)
        }
        if (after.markdownImportFailed && before?.markdownImportFailed != true) {
            ActivityLog.log(
                ActivityLog.Op.EXPORT_FAIL,
                ActivityLog.Src.LOCAL,
                why = "markdown_import",
                err = after.markdownReason
            )
        }
    }

    /** Prüft den Marker und merkt sich das Ergebnis. @return `null` = weiter, sonst das Ergebnis, mit dem der Lauf endet. */
    private fun passE2eeGate(webdav: WebDavClient, serverUrl: String): SyncResult? {
        val state = E2eeGate.state(context, webdav, urlBuilder, serverUrl)
        E2eeGate.record(context, prefs, urlBuilder.getE2eeMarkerUrl(serverUrl), state)
        if (!state.canSync) {
            return SyncResult(
                isSuccess = false,
                e2eeBlocked = true,
                errorMessage = context.getString(E2eeGate.blockedMessage(state))
            )
        }
        runState = state
        return null
    }

    // Abbau: TECH_DEBT_ROADMAP.md Slice 4
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun syncNotesInternal(): SyncResult = withContext(ioDispatcher) {
        // 🔒 v1.3.1: Verhindere parallele Syncs
        if (!syncMutex.tryLock()) {
            if (E2eeGate.migrating(context)) return@withContext migrationBlocked()
            Logger.d(TAG, "⏭️ Sync already in progress - skipping")
            return@withContext SyncResult(
                isSuccess = true,
                syncedCount = 0,
                errorMessage = null
            )
        }

        try {
            // 🆕 v2.28.0 (E2EE-Slice 4B): Erst nach DONE läuft der normale Sync, dann schon im selben Aufruf.
            // Auch, wenn sie dabei endet, weil ein anderes Gerät den Ordner übernommen hat: Dann sperrt das Gate wie sonst.
            if (E2eeGate.migrating(context)) {
                runMigration()
                if (E2eeGate.migrating(context)) return@withContext migrationBlocked()
            }
            // 🆕 v2.28.0: Der Debug-Schalter aus Slice 3 ist weg. Wer ihn an hatte, lädt einmal alles nach <sf>/ hoch,
            // sonst gälten die Notizen aus <sf>-e2ee/ als synchron, fehlten im Listing und landeten im Papierkorb.
            // Betrifft nur Debug-Geräte mit v2.27.0, mit v2.29.0 löschen.
            if (prefs.contains(LEGACY_DEBUG_E2EE_LAYOUT)) {
                if (prefs.getBoolean(LEGACY_DEBUG_E2EE_LAYOUT, false)) resetAfterFolderRecreated()
                prefs.edit { remove(LEGACY_DEBUG_E2EE_LAYOUT) }
            }
            Logger.d(TAG, "═══════════════════════════════════════")
            Logger.d(TAG, "🔄 syncNotes() ENTRY")
            Logger.d(TAG, "Context: ${context.javaClass.simpleName}")
            Logger.d(TAG, "Thread: ${Thread.currentThread().name}")

            return@withContext try {
                // 🆕 v1.8.0: Banner bleibt in PREPARING bis echte Arbeit (Upload/Download) anfällt

                Logger.d(TAG, "📍 Step 1: Getting WebDavClient client")

                val webdav = try {
                    getOrCreateWebDavClient()
                } catch (e: Exception) {
                    Logger.e(TAG, "💥 CRASH in getOrCreateWebDavClient()!", e)
                    e.printStackTrace()
                    throw e
                }

                if (webdav == null) {
                    Logger.e(TAG, "❌ WebDavClient is null - credentials missing")
                    return@withContext SyncResult(
                        isSuccess = false,
                        errorMessage = context.getString(R.string.error_credentials_not_configured)
                    )
                }
                Logger.d(TAG, "    ✅ WebDavClient client created")

                Logger.d(TAG, "📍 Step 2: Getting server URL")
                val serverUrl = getServerUrl()
                if (serverUrl == null) {
                    Logger.e(TAG, "❌ Server URL is null")
                    return@withContext SyncResult(
                        isSuccess = false,
                        errorMessage = context.getString(R.string.error_server_url_not_configured)
                    )
                }

                Logger.d(TAG, "📡 Server URL: $serverUrl")
                // 🆕 v1.9.0: Load configured sync folder name at sync start
                activeSyncFolderName =
                    prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME)
                        ?: Constants.DEFAULT_SYNC_FOLDER_NAME
                Logger.d(TAG, "📁 Sync folder: $activeSyncFolderName")
                Logger.d(TAG, "🔐 Credentials configured: ${CredentialStore.getUsername(context) != null}")

                // 🆕 v2.20.0 (E2EE-Slice 1): allererster Server-Zugriff, vor jedem MKCOL/PROPFIND/PUT.
                // Bewusst ohne Cache: ein einziger Lauf reicht, um in einen toten Ordner zu schreiben.
                // Prüffehler werfen → normaler Fehlerpfad unten, nichts geschrieben.
                // 🆕 v2.28.0 (Slice 4): Mit passendem Schlüssel weiter, alles Weitere verschlüsselt ([e2ee]).
                passE2eeGate(webdav, serverUrl)?.let { return@withContext it }

                var syncedCount = 0
                var conflictCount = 0
                var purgedFromServerCount = 0
                // 🆕 v2.19.0: Export-Probleme — die Notizen selbst sind trotzdem synchron.
                val mdFailedIds = mutableSetOf<String>()
                var mdLastError: Exception? = null
                var markdownImportFailed = false
                var assetFailedCount = 0
                var assetLastError: Exception? = null
                var uploadFailedCount = 0

                Logger.d(TAG, "📍 Step 3: Checking server directory")
                // ⚡ v1.3.1: Verwende gecachte Directory-Checks
                val notesUrl = urlBuilder.getNotesUrl(serverUrl)
                if (ensureNotesDirectoryExists(webdav, notesUrl)) {
                    resetAfterFolderRecreated()
                } else if (SyncTarget.hasChanged(context, prefs)) {
                    adoptNewTarget(webdav, serverUrl)
                }
                SyncTarget.remember(context, prefs)

                // Ensure notes-md/ directory exists (for Markdown export).
                // 🆕 v2.14.0: nur wenn ein MD-Feature aktiv ist — alle nachgelagerten MD-Pfade
                // legen das Verzeichnis bei Bedarf selbst an.
                if (markdownFeaturesEnabled()) {
                    markdownSyncManager.beginSyncCycle()
                    ensureMarkdownDirectoryExists(webdav, serverUrl)
                }

                // 🆕 Bild-Attachments: -assets/ sicherstellen + einziges PROPFIND für alle drei Diffs
                // 🔧 v2.28.0: Ohne Notizen, die nur noch hier liegen: aus nur lokalen Ordnern und auf dem Server gelöschte.
                val referencedAssets = AssetReferences.extractAllReferenced(
                    storage.loadAllNotes().filterNot {
                        folderStore.isLocalOnly(it.folderName) || it.syncStatus == SyncStatus.DELETED_ON_SERVER
                    }
                )
                var serverAssets =
                    assetSyncManager.listServerAssetsIfNeeded(webdav, serverUrl, referencedAssets)

                uploadReferencedAssets(webdav, serverUrl, referencedAssets, serverAssets).let {
                    assetFailedCount += it.failed
                    assetLastError = it.lastError ?: assetLastError
                }

                Logger.d(TAG, "📍 Step 4: Uploading local notes")
                // Upload local notes
                // 🆕 v1.11.0: UploadBatchResult enthält zusätzlich MD-Export-IDs für Import-Exclusion
                var markdownExportedNoteIds: Set<String> = emptySet()
                var uploadedIds: Set<String> = emptySet()
                // 🆕 IDs whose JSON was adopted at a tied timestamp (server edit wins) — these
                // must be excluded from MD import so a divergent MD mirror cannot override JSON.
                var adoptedFromDownloadIds: Set<String> = emptySet()
                val mdExport = urlBuilder.markdownExportEnabled
                try {
                    Logger.d(TAG, "⬆️ Uploading local notes...")
                    val onUploadProgress = { current: Int, total: Int, noteTitle: String ->
                        SyncStateManager.updateProgress(
                            phase = if (mdExport) SyncPhase.UPLOADING_EXPORTING_MARKDOWN else SyncPhase.UPLOADING,
                            current = current,
                            total = total,
                            currentFileName = noteTitle
                        )
                    }
                    var uploadResult = uploadLocalNotes(webdav, serverUrl, onUploadProgress)
                    // Ordner fehlt auf dem Server, obwohl das Flag ihn als vorhanden führte: der PUT hat mit
                    // 404/409 das Flag gelöscht. Im selben Lauf anlegen und alles einmal nachschieben, sonst
                    // meldete dieser Sync Erfolg und erst der nächste lud hoch. Fehlte nur ein Unterordner,
                    // legt ensure nichts an und es bleibt bei einem Versuch.
                    val folderLost = uploadResult.failedCount > 0 && !connectionManager.notesDirEnsured
                    // Im E2EE-Layout liegt der Marker in diesem Ordner. Ein anderes Gerät hat dann ausgeschaltet, und
                    // neu angelegt stünde der Ordner ohne Marker da. Im Klartext keine zweite Prüfung.
                    // ponytail: zwischen Prüfung und MKCOL bleibt ein Fenster von einem Request.
                    if (folderLost && urlBuilder.e2eeLayout) {
                        passE2eeGate(webdav, serverUrl)?.let { return@withContext it }
                    }
                    if (folderLost && ensureNotesDirectoryExists(webdav, notesUrl)) {
                        resetAfterFolderRecreated()
                        serverAssets = assetSyncManager.listServerAssetsIfNeeded(webdav, serverUrl, referencedAssets)
                        uploadReferencedAssets(webdav, serverUrl, referencedAssets, serverAssets).let {
                            assetFailedCount = it.failed
                            assetLastError = it.lastError
                        }
                        val retry = uploadLocalNotes(webdav, serverUrl, onUploadProgress)
                        uploadResult = retry.copy(
                            uploadedCount = uploadResult.uploadedCount + retry.uploadedCount,
                            markdownExportedNoteIds = uploadResult.markdownExportedNoteIds + retry.markdownExportedNoteIds,
                            conflictCount = uploadResult.conflictCount + retry.conflictCount,
                            markdownFailed = uploadResult.markdownFailed + retry.markdownFailed,
                            uploadedIds = uploadResult.uploadedIds + retry.uploadedIds
                        )
                    }
                    uploadFailedCount = uploadResult.failedCount
                    syncedCount += uploadResult.uploadedCount
                    conflictCount += uploadResult.conflictCount // 🆕 v2.16.0 (If-Match → 412)
                    mdFailedIds += uploadResult.markdownFailed.keys
                    mdLastError = uploadResult.markdownFailed.values.lastOrNull() ?: mdLastError
                    markdownExportedNoteIds = uploadResult.markdownExportedNoteIds
                    uploadedIds = uploadResult.uploadedIds
                    Logger.d(
                        TAG,
                        "✅ Uploaded: ${uploadResult.uploadedCount} notes, " +
                            "Conflicts: ${uploadResult.conflictCount}"
                    )
                } catch (e: Exception) {
                    Logger.e(TAG, "💥 CRASH in uploadLocalNotes()!", e)
                    e.printStackTrace()
                    throw e
                }

                // 🆕 v2.19.0: Step 4.1 — gescheiterte MD-Kopien früherer Syncs nachziehen. Vor dem
                // Import, damit der die frisch geschriebenen Dateien ausschließt.
                var storedExportProblems = ExportProblems.load(prefs)
                if (mdExport) {
                    // ponytail: Hat der Upload eben die Kopie einer getrashten Notiz aus dem Set gelöscht, sucht
                    // der Retry sie ein zweites Mal: zwei GETs mit 404, nur im Fehlerfall.
                    // 🐛 #211: Auch Kopien, die wegen der unkodierten URL falsch heißen. Einmalig, ohne solche 0 Requests.
                    // Wartet die Notiz selbst noch auf etwas, sind sie kein Exportproblem und kommen beim nächsten Sync dran.
                    val failedBefore = storedExportProblems?.markdownFailedIds.orEmpty()
                    val retry = noteUploader.retryMarkdownMirrors(
                        webdav,
                        serverUrl,
                        failedBefore + eTagCache.misnamedMdCopies() - markdownExportedNoteIds - mdFailedIds
                    )
                    mdFailedIds += retry.carriedOver.intersect(failedBefore) + retry.failed.keys
                    mdLastError = retry.failed.values.lastOrNull() ?: mdLastError
                    markdownExportedNoteIds = markdownExportedNoteIds + retry.exportedIds
                }
                // Schon hier merken: Ist das Netz weg, scheitert gleich der ganze Sync. Der nächste hielte die halbe Kopie
                // von diesem Gerät sonst für eine fremde Änderung, statt sie neu zu schreiben.
                if (mdFailedIds.isNotEmpty()) {
                    val soFar = (storedExportProblems ?: ExportProblems()).copy(
                        markdownFailedIds = mdFailedIds.toSet(),
                        markdownReason = mdLastError?.let(::mapSyncExceptionToMessage) ?: storedExportProblems?.markdownReason
                    )
                    logExportFailTransitions(storedExportProblems, soFar)
                    ExportProblems.save(prefs, soFar)
                    storedExportProblems = soFar
                }

                // Step 4.5: Process pending server deletions (queued from offline deletes)
                Logger.d(TAG, "📍 Step 4.5: Processing pending server deletions")
                val pendingOutcome = processPendingServerDeletions(webdav, serverUrl)
                purgedFromServerCount = pendingOutcome.purgedCount
                sentUploads.tidy {
                    (storage.loadAllNotes().map { it.id } + PendingServerDeletions(context).getAll().map { it.id }).toSet()
                }

                // Re-Seed ist Pflicht: deleteFromServer entfernt die ID lokal, das Seeding fügt
                // sie aus dem Ledger wieder ein (nötig für detectDeletions.purgedRemotely).
                seedDeletionTrackerFromSharedLedger(webdav, serverUrl, uploadedIds, pendingOutcome.ledger)

                // 🆕 v1.8.0: Phase 3 - Downloading (Phase wird nur bei echten Downloads gesetzt)
                Logger.d(TAG, "📍 Step 5: Downloading remote notes")
                // Download remote notes
                var deletedOnServerCount = 0 // 🆕 v1.8.0
                var folderReconciledCount = 0 // 🆕 v2.7.2
                var trashedFromServerCount = 0
                var restoredCount = 0 // 🆕 Issue #128
                var deletionDetectionSkipped = false // 🆕 Issue #128
                var undecryptableCount = 0 // 🆕 v2.28.0 (E2EE-Slice 4)
                // 🆕 v2.14.0: aus dem Root-Listing für den folders.json-Fast-Path.
                var foldersJsonEtag: String? = null
                var newFoldersDiscovered = false
                var hiddenOnServer = true
                try {
                    Logger.d(TAG, "⬇️ Downloading remote notes...")
                    val downloadResult = downloadRemoteNotes(
                        webdav,
                        serverUrl,
                        // 🔧 v2.3.0 (Issue #62): Normal sync must NOT scan WebDAV root.
                        // v1.2.0 compat-scan caused phantom "Untitled" notes when foreign
                        // JSONs (info.json, google-services.json, …) sat in the root and
                        // were parsed into Notes with a fresh random UUID each sync.
                        // Legacy v1.2.0 users can still migrate via restoreFromServer().
                        includeRootFallback = false,
                        awaitingDeletion = {
                            PendingServerDeletions(context).getForCurrentTarget().filterNot { it.isMove }.mapTo(mutableSetOf()) { it.id }
                        },
                        onProgress = { current, total, noteTitle ->
                            // 🆕 v1.10.0-P2: Pass actual total from ParallelDownloader for determinate progress
                            SyncStateManager.updateProgress(
                                phase = SyncPhase.DOWNLOADING,
                                current = current,
                                total = total,
                                currentFileName = noteTitle
                            )
                        }
                    )
                    syncedCount += downloadResult.downloadedCount
                    conflictCount += downloadResult.conflictCount
                    deletedOnServerCount = downloadResult.deletedOnServerCount // 🆕 v1.8.0
                    folderReconciledCount = downloadResult.folderReconciledCount // 🆕 v2.7.2
                    trashedFromServerCount = downloadResult.trashedDownloadedCount
                    restoredCount = downloadResult.healedCount // 🆕 Issue #128
                    deletionDetectionSkipped = downloadResult.deletionDetectionSkipped // 🆕 Issue #128
                    adoptedFromDownloadIds = downloadResult.adoptedNoteIds
                    foldersJsonEtag = downloadResult.foldersJsonEtag
                    newFoldersDiscovered = downloadResult.newFoldersDiscovered
                    hiddenOnServer = downloadResult.hiddenOnServer
                    Logger.d(
                        TAG,
                        "✅ Downloaded: ${downloadResult.downloadedCount} notes, " +
                            "Conflicts: ${downloadResult.conflictCount}, " +
                            "Deleted on server: ${downloadResult.deletedOnServerCount}" // 🆕 v1.8.0
                    )

                    // 🛡️ v1.8.2 (IMPL_21): Download-Fehler nicht verschlucken
                    undecryptableCount = downloadResult.undecryptableCount
                    if (undecryptableCount > 0) Logger.w(TAG, "🔐 $undecryptableCount notes not decryptable, left untouched")
                    if (downloadResult.downloadFailed) {
                        Logger.e(TAG, "⚠️ Download hatte Fehler — Sync wird als fehlgeschlagen gemeldet")
                        throw IOException(
                            "Download failed: ${downloadResult.downloadError?.message ?: "Unknown error"}",
                            downloadResult.downloadError
                        )
                    }
                    relocatedNotes.tidy(webdav, serverUrl, downloadResult.leftovers)
                } catch (e: Exception) {
                    Logger.e(TAG, "💥 CRASH in downloadRemoteNotes()!", e)
                    e.printStackTrace()
                    throw e
                }

                downloadAndGcAssets(webdav, serverUrl, serverAssets, hiddenOnServer).let {
                    assetFailedCount += it.failed
                    assetLastError = it.lastError ?: assetLastError
                }

                // 🆕 v2.7.0 (Folders): Step 5.6 — Ordner-Metadaten syncen (Namen + Farben + Tombstones).
                // 🆕 v2.14.0: Skip nur, wenn der Download sauber lief UND keine reinen
                // Discovery-Ordner dazukamen (die setzen kein dirty-Flag, müssten aber hoch).
                val foldersChanged = syncFolderMetadataSafe(
                    webdav,
                    serverUrl,
                    remoteEtag = foldersJsonEtag,
                    // Ein fehlgeschlagener Download hat oben bereits geworfen — hier zählt nur noch,
                    // ob Discovery-Ordner injiziert werden müssen.
                    allowSkip = !newFoldersDiscovered
                )

                // 🆕 v2.19.0: Step 5.7: einmal pro Server-Config alte MD-Kopien räumen. Nach den
                // Downloads (lokale Notizen + Ledger vollständig), vor dem Import (keine Zwillinge
                // als Änderung übernehmen).
                // 🐛 #211: Dabei fallen auch Kopien auf, die ein DELETE auf den Ordner mitgenommen hat.
                if (mdExport) {
                    val lost = markdownSyncManager.healStaleMirrors(webdav, serverUrl)
                    val retry = noteUploader.retryMarkdownMirrors(webdav, serverUrl, lost)
                    mdFailedIds += retry.failed.keys
                    mdLastError = retry.failed.values.lastOrNull() ?: mdLastError
                }

                Logger.d(TAG, "📍 Step 6: Auto-import Markdown (if enabled)")

                // Auto-import Markdown files from server
                var markdownImportedCount = 0
                try {
                    val markdownAutoImportEnabled = urlBuilder.markdownImportEnabled
                    if (markdownAutoImportEnabled) {
                        // 🆕 v1.10.0-P2: Cancel checkpoint before potentially long Markdown import
                        currentCoroutineContext().ensureActive()

                        // 🔧 v1.11.0: Phase IMPORTING_MARKDOWN wird jetzt erst innerhalb von
                        // importMarkdownFiles() gesetzt, und nur wenn tatsächlich Dateien
                        // verarbeitet werden müssen (nicht beim Fast-Path).

                        Logger.d(TAG, "📥 Auto-importing Markdown files...")
                        // 🆕 v1.11.0: Pass exported note IDs to prevent re-import of just-exported files.
                        // 🆕 Also exclude IDs whose JSON was just taken from the server (new, remote
                        // newer, tied-timestamp edit) so a stale MD mirror cannot override it this cycle.
                        // 🆕 v2.28.0: Auch gescheiterte Exporte, dort liegt eine alte oder halbe Kopie von hier.
                        markdownImportedCount = importMarkdownFiles(
                            webdav,
                            serverUrl,
                            markdownExportedNoteIds + adoptedFromDownloadIds + mdFailedIds
                        )
                        Logger.d(TAG, "✅ Auto-imported: $markdownImportedCount Markdown files")

                        // 🔧 v1.7.2 (IMPL_014): Re-upload notes that were updated from Markdown
                        if (markdownImportedCount > 0) {
                            Logger.d(TAG, "📤 Re-uploading notes updated from Markdown (JSON sync)...")
                            val reUploadResult = uploadLocalNotes(webdav, serverUrl)
                            mdFailedIds -= reUploadResult.markdownExportedNoteIds
                            mdFailedIds += reUploadResult.markdownFailed.keys
                            mdLastError = reUploadResult.markdownFailed.values.lastOrNull() ?: mdLastError
                            Logger.d(
                                TAG,
                                "✅ Re-uploaded: ${reUploadResult.uploadedCount} notes (JSON updated on server)"
                            )
                            // 🔧 v1.11.0: Re-Uploads NICHT zum syncedCount addieren.
                            // Re-Uploads sind ein technisches Artefakt der MD→JSON-Sync-Kette,
                            // keine vom User initiierten Aktionen. Die importierten Markdown-Änderungen
                            // werden bereits über markdownImportedCount in effectiveSyncedCount berücksichtigt.
                            // Vorher: syncedCount += reUploadedCount → führte zu Doppelzählung.
                        }
                    } else {
                        // 🔧 v2.2.1 (Issue #50): Include pref values for easier diagnosis
                        val mdExport = prefs.getBoolean(Constants.KEY_MARKDOWN_EXPORT, false)
                        val mdImport = prefs.getBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, false)
                        Logger.d(
                            TAG,
                            "⏭️ Markdown auto-import disabled " +
                                "(KEY_MARKDOWN_EXPORT=$mdExport, KEY_MARKDOWN_AUTO_IMPORT=$mdImport, " +
                                "e2eeLayout=${urlBuilder.e2eeLayout})"
                        )
                    }
                } catch (e: Exception) {
                    Logger.e(TAG, "⚠️ Markdown auto-import failed (non-fatal)", e)
                    // Non-fatal, continue — aber sichtbar machen (v2.19.0)
                    markdownImportFailed = true
                    mdLastError = e
                }

                Logger.d(TAG, "📍 Step 7: Saving sync timestamp")

                // Update last sync timestamp
                try {
                    saveLastSyncTimestamp()
                    Logger.d(TAG, "    ✅ Timestamp saved")
                } catch (e: Exception) {
                    Logger.e(TAG, "💥 CRASH saving timestamp!", e)
                    e.printStackTrace()
                    // Non-fatal, continue
                }

                // ✅ v1.3.0 / 🔧 v1.11.0: Hybrid counting to prevent double-counting
                // - syncedCount = JSON uploads + downloads (unique notes)
                // - markdownImportedCount = .md files that introduced NEW content from desktop editors
                // - Re-uploads (JSON sync after MD import) are NOT counted to prevent inflation
                //
                // 🔧 v1.11.0: Addiere markdownImportedCount nur wenn die Notizen NICHT bereits
                // im syncedCount enthalten sind (= nicht vom Upload stammen). Desktop-Edited
                // Notes werden durch importMarkdownFiles() importiert und via Re-Upload gesynct,
                // aber markdownImportedCount zählt nur echte externe Änderungen.
                val effectiveSyncedCount = syncedCount + markdownImportedCount

                Logger.d(TAG, "🎉 Sync completed successfully: $effectiveSyncedCount notes")
                if (markdownImportedCount > 0 && syncedCount > 0) {
                    Logger.d(TAG, "📝 Including $markdownImportedCount Markdown file updates")
                }
                if (deletedOnServerCount > 0) { // 🆕 v1.8.0
                    Logger.d(TAG, "🗑️ Detected $deletedOnServerCount notes deleted on server")
                }
                Logger.d(TAG, "═══════════════════════════════════════")

                // Ohne neuen Versuch (nur stehen gelassene IDs) bleibt der gespeicherte Grund.
                val exportProblems = ExportProblems(
                    markdownFailedIds = mdFailedIds,
                    markdownImportFailed = markdownImportFailed,
                    assetsFailed = assetFailedCount,
                    markdownReason = mdLastError?.let(::mapSyncExceptionToMessage) ?: storedExportProblems?.markdownReason,
                    assetsReason = assetLastError?.let(::mapSyncExceptionToMessage)
                )
                logExportFailTransitions(storedExportProblems, exportProblems)
                ExportProblems.save(prefs, exportProblems)

                val result = SyncResult(
                    isSuccess = true,
                    syncedCount = effectiveSyncedCount,
                    conflictCount = unresolvedConflicts(conflictCount),
                    deletedOnServerCount = deletedOnServerCount, // 🆕 v1.8.0
                    purgedFromServerCount = purgedFromServerCount, // 🆕 v2.9.x (Trash)
                    trashedFromServerCount = trashedFromServerCount,
                    foldersChanged = foldersChanged, // 🆕 v2.7.0 (Folders)
                    foldersReconciled = folderReconciledCount > 0, // 🆕 v2.7.2
                    restoredCount = restoredCount, // 🆕 Issue #128
                    deletionDetectionSkipped = deletionDetectionSkipped, // 🆕 Issue #128
                    markdownFailedCount = mdFailedIds.size,
                    markdownImportFailed = markdownImportFailed,
                    assetFailedCount = assetFailedCount,
                    uploadFailedCount = uploadFailedCount,
                    undecryptableCount = undecryptableCount,
                    // Sonst meldete ein Retry, der nur Kopien nachholt, „Nichts zu synchronisieren".
                    exportProblemsResolved = storedExportProblems != null && exportProblems.isEmpty
                )

                // 🆕 v1.8.0: Phase 6 - Completed
                // 🆕 v2.19.0: gleich WARNING — sonst blitzt vor dem Warn-Banner kurz der Erfolgs-Haken auf
                SyncStateManager.updateProgress(
                    phase = if (result.isWarning) SyncPhase.WARNING else SyncPhase.COMPLETED,
                    current = effectiveSyncedCount,
                    total = effectiveSyncedCount
                )
                result
            } catch (e: Exception) {
                Logger.e(TAG, "═══════════════════════════════════════")
                Logger.e(TAG, "💥💥💥 FATAL EXCEPTION in syncNotes() 💥💥💥")
                Logger.e(TAG, "Exception type: ${e.javaClass.name}")
                Logger.e(TAG, "Exception message: ${e.message}")
                Logger.e(TAG, "Stack trace:")
                e.printStackTrace()
                Logger.e(TAG, "═══════════════════════════════════════")

                // 🆕 v1.8.0: Phase ERROR
                SyncStateManager.updateProgress(phase = SyncPhase.ERROR)

                SyncResult(
                    isSuccess = false,
                    errorMessage = mapSyncExceptionToMessage(e)
                )
            }
        } finally {
            runState = null
            // ⚡ v1.3.1: Session-Caches leeren
            // 🛡️ v1.8.2 (IMPL_13): try-catch verhindert dass eine Exception in
            // clearSessionCache() den syncMutex.unlock() blockiert → permanenter Deadlock
            try {
                connectionManager.clearSession()
                Logger.d(TAG, "🧹 Session caches cleared")
            } catch (e: Exception) {
                Logger.e(TAG, "⚠️ Session cache clear failed (non-fatal): ${e.message}")
            }
            // 🆕 v1.8.0: Reset progress state
            SyncStateManager.resetProgress()
            // 🔒 v1.3.1: Sync-Mutex freigeben
            syncMutex.unlock()
        }
    }

    /**
     * @param ledger der frisch gemergte Lösch-Ledger, wenn dieser Sync welche geschrieben hat —
     * spart dem nachgelagerten Seeding ein erneutes GET.
     */
    private data class PendingDeletionsOutcome(val purgedCount: Int, val ledger: DeletionTracker?)

    private suspend fun processPendingServerDeletions(
        webdav: WebDavClient,
        serverUrl: String
    ): PendingDeletionsOutcome {
        return try {
            val queue = PendingServerDeletions(context)
            val pending = queue.prepare(urlBuilder.getNotesUrl(serverUrl), DeviceIdGenerator.getDeviceId(context))
            if (pending.isEmpty()) return PendingDeletionsOutcome(0, null)
            val local = storage.loadAllNotes().associateBy { it.id }
            // 🆕 v2.28.0: Lebt die Notiz hier in einem nur lokalen Ordner weiter, landet sie auf anderen Geräten im Papierkorb,
            // dort geht kein Text verloren. Ohne gecachten ETag fehlt der Bezugspunkt (Server ohne ETags, „Meine behalten“).
            val purges = pending.filter { !it.isMove && !it.confirmed && local[it.id] == null && eTagCache.getJsonETag(it.id) != null }
            val spared = if (purges.isEmpty()) {
                emptySet()
            } else {
                // Ein Listing für alle, auch wenn der ganze Papierkorb geleert wird.
                val files = webdav.findNoteFiles(urlBuilder, connectionManager, serverUrl, purges.mapTo(mutableSetOf()) { it.id })
                relocatedNotes.spareUnseenEdits(webdav, serverUrl, purges, files)
            }
            val done = pending.filterNot { it.id in spared }.mapNotNull { entry ->
                if (keepsForeignEdit(webdav, serverUrl, entry, local[entry.id])) null else processDeletion(queue, entry, local[entry.id])
            }
            // Moves und Notizen, die hier in einem nur lokalen Ordner weiterleben, räumen nur einen Pfad. Im Ledger
            // tilgten andere Geräte sie endgültig, ohne Eintrag legen sie sie in den Papierkorb.
            val pathOnly = done.filter { it.isMove || local[it.id]?.let { note -> folderStore.isLocalOnly(note.folderName) } == true }
            val records = (done - pathOnly.toSet()).map { it.record() }
            val ledger = if (records.isEmpty()) {
                null
            } else {
                deletionSyncManager.appendAllAndUpload(
                    webdav,
                    deletionSyncManager.deletionsFileUrl(serverUrl),
                    records,
                    retried = pending.filter { it.confirmed }.mapTo(mutableSetOf()) { it.id },
                    alive = { livingAgain(webdav, serverUrl, it) }
                )
            }
            val acknowledged = done.filter { it in pathOnly || ledger?.confirmed == true }
            if (acknowledged.isNotEmpty()) {
                queue.remove(acknowledged)
                cleanupEmptyFolderDirs(acknowledged)
            }
            val purged = acknowledged.filterNot { it.isMove }.distinctBy { it.id }.size
            PendingDeletionsOutcome(purged, ledger?.tracker)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Pending deletions failed (${e.javaClass.simpleName})")
            PendingDeletionsOutcome(0, null)
        }
    }

    /**
     * 🆕 v2.28.0: Hat ein anderes Gerät die Datei am alten Platz geändert, seit unser Upload sie ersetzt hat? Dann bleibt sie
     * liegen, und die Notiz wird zum Konflikt. Auch `true`, wenn das gerade nicht festzustellen ist.
     *
     * Kostet ein PROPFIND je verschobener Notiz. Ein Listing je Ordner wäre billiger, aber bei einem großen Ordner schon
     * alt, bis die letzte Datei an der Reihe ist.
     */
    // ponytail: zwischen Nachsehen und DELETE bleiben Millisekunden, `If-Match` schlösse sie nur auf Servern, die es dort auswerten.
    private suspend fun keepsForeignEdit(webdav: WebDavClient, serverUrl: String, entry: PendingDeletion, local: Note?): Boolean {
        // Im E2EE-Layout ist die Datei am „alten Platz“ die gültige. In allen anderen Fällen löscht processDeletion
        // sie nicht, oder die Notiz selbst ist gelöscht.
        if (entry.etag == null || urlBuilder.e2eeLayout) return false
        if (local?.syncStatus != SyncStatus.SYNCED || local.folderName == entry.folderName) return false
        val current = try {
            webdav.list(urlBuilder.getNotesFolderUrl(serverUrl, entry.folderName) + "${entry.id}.json", 0).firstOrNull()?.etag
        } catch (e: IOException) {
            if (e.isWebDavNotFound()) return false
            Logger.w(TAG, "⚠️ Old file of ${entry.id} not checked, next sync tries again: ${e.message}")
            return true
        }
        if (etagsMatch(current, entry.etag)) return false
        noteUploader.markConflict(local, why = "moved_and_edited")
        return true
    }

    private suspend fun processDeletion(queue: PendingServerDeletions, entry: PendingDeletion, local: Note?): PendingDeletion? {
        // Undo und das flache Layout lassen am alten Pfad keine Zweitkopie zurück.
        return when {
            // Ohne Löschvermerk ist die Datei nur unlesbar, der alte Pfad bleibt. Mit Vermerk ist er ein Rest.
            entry.isMove && local == null -> when {
                !storage.isNoteDeleted(entry.id) -> null
                urlBuilder.e2eeLayout -> entry
                else -> deleteQueued(queue, entry)
            }
            entry.isMove && local?.folderName == entry.folderName -> entry
            entry.isMove && local?.syncStatus != SyncStatus.SYNCED -> null
            entry.isMove && urlBuilder.e2eeLayout -> entry
            else -> deleteQueued(queue, entry)
        }
    }

    private suspend fun deleteQueued(queue: PendingServerDeletions, entry: PendingDeletion): PendingDeletion? {
        return when {
            entry !in queue.getForCurrentTarget() -> null
            entry.confirmed -> entry
            !noteDownloader.deleteFromServer(entry.id, entry.folderName, entry.isMove) -> null
            entry.isMove -> entry
            else -> queue.confirm(entry)
        }
    }

    private suspend fun cleanupEmptyFolderDirs(done: List<PendingDeletion>) {
        val folderNames = done.mapNotNull { it.folderName?.takeIf(String::isNotBlank) }.toSet()
        if (folderNames.isEmpty()) return
        Logger.d(TAG, "📍 Step 4.6: Cleaning up empty folder directories (${folderNames.size})")
        folderNames.forEach { folderName ->
            try {
                deleteEmptyFolderPaused(folderName)
            } catch (e: Exception) {
                Logger.w(TAG, "⚠️ Folder dir cleanup '$folderName' failed (non-fatal): ${e.message}")
            }
        }
    }

    /**
     * @param uploaded in diesem Lauf hochgeladen. Diese Notizen leben wieder und verlieren ihren Eintrag, außer sie wurden
     * hier inzwischen selbst endgültig gelöscht.
     * @param prefetched frisch gemergter Ledger aus [processPendingServerDeletions] — spart das GET.
     */
    private fun seedDeletionTrackerFromSharedLedger(
        webdav: WebDavClient,
        serverUrl: String,
        uploaded: Set<String>,
        prefetched: DeletionTracker? = null
    ) {
        try {
            val url = deletionSyncManager.deletionsFileUrl(serverUrl)
            val remoteLedger = prefetched
                ?: deletionSyncManager.appendAllAndUpload(webdav, url, emptyList()) { livingAgain(webdav, serverUrl, it) }.tracker
            if (remoteLedger.deletedNotes.isEmpty()) return
            val localTracker = storage.loadDeletionTracker()
            val now = System.currentTimeMillis()
            val revived = uploaded.filterTo(mutableSetOf()) { remoteLedger.isDeleted(it) && storage.loadNoteSync(it) != null }
            if (revived.isNotEmpty()) deletionSyncManager.removeAndUpload(webdav, url, revived)
            remoteLedger.deletedNotes.filterNot { it.id in revived }.forEach(localTracker::upsertIfNewer)
            revived.forEach(localTracker::removeDeletion)
            localTracker.pruneOlderThan(Constants.TRASH_RETENTION_MS, now)
            storage.saveDeletionTracker(localTracker)
            Logger.d(TAG, "📋 Seeded local DeletionTracker from shared ledger (${remoteLedger.deletedNotes.size} remote records)")
        } catch (e: Exception) {
            Logger.w(TAG, "⚠️ Shared deletions ledger seed failed (non-fatal): ${e.message}")
        }
    }

    /**
     * 🆕 v2.28.0: Welche dieser gelöschten Notizen leben wieder? Beim Löschen verschwindet erst die Datei, dann kommt der Eintrag.
     * Liegt sie da, hat ein anderes Gerät die Notiz wieder hochgeladen, auch wenn seine Bearbeitung älter ist als das Löschen.
     * Nur „liegt hier lokal“ reicht nicht, dann stünde das Löschen hier noch aus.
     */
    private fun livingAgain(webdav: WebDavClient, serverUrl: String, records: Collection<DeletionRecord>): Set<String> {
        val files = webdav.findNoteFiles(urlBuilder, connectionManager, serverUrl, records.mapTo(mutableSetOf()) { it.id })
        files.failure?.let { throw it }
        return records.filter { record ->
            files.of(record.id).isNotEmpty() || (storage.loadNoteSync(record.id)?.updatedAt ?: 0L) > record.deletedAt
        }.mapTo(mutableSetOf()) { it.id }
    }

    private suspend fun syncFolderMetadataSafe(
        webdav: WebDavClient,
        serverUrl: String,
        remoteEtag: String? = null,
        allowSkip: Boolean = false
    ): Boolean =
        try {
            folderSyncManager.sync(webdav, serverUrl, remoteEtag, allowSkip) == FolderSyncManager.Outcome.CHANGED
        } catch (e: Exception) {
            Logger.w(TAG, "folder metadata sync failed (non-fatal): ${e.message}")
            false
        }

    /**
     * 🆕 Bild-Attachments: Assets-first (E1) — kein Gerät sieht eine Notiz ohne deren Bilder.
     * Best-effort: ein einzelner fehlgeschlagener Upload blockiert den Notiz-Upload nicht,
     * der Markdown-Renderer zeigt bis zum nächsten Sync einen Platzhalter.
     *
     * @return nicht übertragene Assets samt letztem Fehler (🆕 v2.19.0; Abbruch des Schritts zählt als 1).
     */
    private suspend fun uploadReferencedAssets(
        webdav: WebDavClient,
        serverUrl: String,
        referenced: Set<String>,
        serverAssets: Map<String, WebDavResource>?
    ): AssetTransferCount {
        if (serverAssets == null) return AssetTransferCount(0, 0)
        return try {
            assetSyncManager.uploadMissing(webdav, serverUrl, referenced, serverAssets).also {
                Logger.d(TAG, "✅ Assets uploaded: ${it.succeeded}, failed: ${it.failed}")
            }
        } catch (e: Exception) {
            Logger.e(TAG, "⚠️ Asset upload failed (non-fatal)", e)
            AssetTransferCount(0, 1, e)
        }
    }

    /**
     * 🆕 Bild-Attachments: Download referenzierter, lokal fehlender Assets — Referenzen aus dem
     * frisch aktualisierten Korpus (inkl. der soeben heruntergeladenen Notizen). Danach
     * Mark-and-Sweep-GC. Best-effort, wie [uploadReferencedAssets].
     *
     * @param hiddenOnServer Der Server hält noch Notizen aus hier nur lokalen Ordnern. Ihre Bilder sind hier nicht bekannt,
     *   deshalb bleiben dort dann auch die, die nur solche Ordner zeigen.
     * @return nicht übertragene Assets, wie [uploadReferencedAssets].
     */
    private suspend fun downloadAndGcAssets(
        webdav: WebDavClient,
        serverUrl: String,
        serverAssets: Map<String, WebDavResource>?,
        hiddenOnServer: Boolean
    ): AssetTransferCount {
        return try {
            val freshNotes = storage.loadAllNotes(forceReload = true)
            val referenced = AssetReferences.extractAllReferenced(freshNotes)
            // Late-List-Pflicht: der Skip oben galt für den Stand VOR dem Download. Bringen die
            // frisch geladenen Notizen Asset-Referenzen mit, muss jetzt gelistet werden — sonst
            // zeigt der Renderer bis zum nächsten Sync Platzhalter statt Bilder.
            val assets = serverAssets
                ?: assetSyncManager.listServerAssetsIfNeeded(webdav, serverUrl, referenced)
                ?: return AssetTransferCount(0, 0)
            val count = assetSyncManager.downloadMissing(webdav, serverUrl, referenced, assets)
            Logger.d(TAG, "✅ Assets downloaded: ${count.succeeded}, failed: ${count.failed}")

            // Guard analog ALL_DELETED_GUARD_THRESHOLD: eine leere Notizliste deutet auf einen
            // fehlgeschlagenen Load hin, nicht auf "alle Assets sind Waisen" — Remote-GC würde
            // sonst serverseitige Assets aller Geräte fälschlich löschen.
            assetSyncManager.garbageCollect(
                webdav,
                serverUrl,
                freshNotes,
                assets,
                allowRemoteSweep = freshNotes.isNotEmpty(),
                onlyHere = { !hiddenOnServer && folderStore.isLocalOnly(it.folderName) }
            )
            count
        } catch (e: Exception) {
            Logger.e(TAG, "⚠️ Asset download/GC failed (non-fatal)", e)
            AssetTransferCount(0, 1, e)
        }
    }

    /**
     * 🔧 v1.9.0: Parallele Uploads mit bounded concurrency
     * Analog zu ParallelDownloader-Pattern, aber für Uploads.
     */
    private suspend fun uploadLocalNotes(
        webdav: WebDavClient,
        serverUrl: String,
        onProgress: (current: Int, total: Int, noteTitle: String) -> Unit = { _, _, _ -> }
    ): UploadBatchResult = noteUploader.uploadAll(webdav, serverUrl, onProgress)

    /**
     * 🆕 v1.9.0 (Opt 5): Berechnet SHA-256-Hash des JSON-Inhalts einer Notiz.
     * Sichtbarkeit `internal` für Testbarkeit aus dem test-Source-Set.
     */
    internal fun computeNoteContentHash(note: Note): String = noteUploader.computeContentHash(note)

    /**
     * Exportiert ALLE lokalen Notizen als Markdown — delegiert an MarkdownSyncManager.
     */
    suspend fun exportAllNotesToMarkdown(
        serverUrl: String,
        username: String,
        password: String,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): Int = withSyncPaused { exportPaused(serverUrl, username, password, onProgress) }

    private suspend fun exportPaused(
        serverUrl: String,
        username: String,
        password: String,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): Int {
        // 🆕 v2.20.0 (E2EE-Slice 1): vor dem ersten Request. Deckt auch manualMarkdownSync ab,
        // das zuerst hierher exportiert.
        if (serverLocked(failClosed = false)) throw SyncException(context.getString(R.string.sync_e2ee_locked_short))
        // 🆕 v2.27.0 (E2EE-Slice 3): Im E2EE-Layout gibt es keinen MD-Spiegel.
        if (urlBuilder.e2eeLayout) return 0
        return markdownSyncManager.exportAll(serverUrl, username, password, onProgress)
    }

    /**
     * Delegiert an NoteDownloader (v2.0.0 Commit 21).
     */
    private suspend fun downloadRemoteNotes(
        webdav: WebDavClient,
        serverUrl: String,
        includeRootFallback: Boolean = false,
        forceOverwrite: Boolean = false,
        deletionTracker: DeletionTracker = storage.loadDeletionTracker(),
        awaitingDeletion: suspend () -> Set<String> = { emptySet() },
        onProgress: (current: Int, total: Int, fileName: String) -> Unit = { _, _, _ -> }
    ): DownloadResult = noteDownloader.downloadAll(
        webdav = webdav,
        serverUrl = serverUrl,
        includeRootFallback = includeRootFallback,
        forceOverwrite = forceOverwrite,
        deletionTracker = deletionTracker,
        awaitingDeletion = awaitingDeletion,
        onProgress = onProgress
    )

    private fun saveLastSyncTimestamp() = timestampManager.save()

    fun getLastSyncTimestamp(): Long = timestampManager.getLast()

    fun getLastSuccessfulSyncTimestamp(): Long = timestampManager.getLastSuccessful()

    /**
     * 🆕 v1.10.0: Zentrale Exception-zu-Fehlermeldung-Konvertierung.
     * Delegiert an SyncExceptionMapper (extrahiert in v2.0.0, Commit 16).
     */
    internal fun mapSyncExceptionToMessage(e: Exception): String = exceptionMapper.mapToUserMessage(e, getServerUrl())

    /**
     * Restore all notes from server with different modes (v1.3.0)
     * @param mode RestoreMode (REPLACE, MERGE, or OVERWRITE_DUPLICATES)
     * @param beforeDelete 🆕 v2.27.0: läuft, wenn alle Prüfungen bestanden sind, unmittelbar vor dem Löschen. Der
     *   Wechsel des Ziels trägt es hier ein: Vorher gälte es auch nach einem Abbruch, danach füllte ein Sync den
     *   leeren Speicher wieder aus dem alten.
     * @return RestoreResult with count of restored notes
     */
    suspend fun restoreFromServer(
        mode: dev.dettmer.simplenotes.backup.RestoreMode = dev.dettmer.simplenotes.backup.RestoreMode.REPLACE,
        // 🆕 v2.11.0: Ordnerwechsel-Dialog ("Nicht mitnehmen") — ein legitim leerer
        // neuer Ordner ist kein Fehler. Default false lässt den Backup-Restore-Aufrufer
        // (echte "keine Notizen auf Server" Situation) unverändert.
        emptyIsSuccess: Boolean = false,
        beforeDelete: () -> Unit = {}
    ): RestoreResult = withSyncPaused {
        if (E2eeGate.migrating(context)) {
            RestoreResult(false, context.getString(R.string.restore_e2ee_blocked), 0)
        } else {
            restoreFromServerPaused(mode, emptyIsSuccess, beforeDelete)
        }
    }

    /**
     * Liegen Notizen im Sync-Ordner oder, wie bis v1.2.0, direkt auf dem Server? Wirft, wenn der Sync-Ordner nicht lesbar ist
     * oder keine der Notizen ankommt.
     */
    private fun holdsNotes(webdav: WebDavClient, serverUrl: String): Boolean {
        val files = webdav.findNoteFiles(urlBuilder, connectionManager, serverUrl, ids = null)
        val notes = files.newest().values.sortedByDescending { it.modified }
        if (notes.isNotEmpty()) {
            requireReadable(webdav, notes.map { it.noteId to urlBuilder.getNotesFolderUrl(serverUrl, it.folder) + "${it.noteId}.json" })
            return true
        }
        files.failure?.let { throw it }
        val root = serverUrl.trimEnd('/')
        val oldNotes = try {
            webdav.list(root).filter { it.isNoteFile }
        } catch (e: IOException) {
            Logger.w(TAG, "Server root not listed, no old notes to restore: ${e.message}")
            return false
        }
        if (oldNotes.isEmpty()) return false
        requireReadable(webdav, oldNotes.map { it.name.removeSuffix(".json") to "$root/${it.name}" })
        return true
    }

    /**
     * 🔒 Wirft, wenn von [notes] (ID und Adresse) keine einzige wirklich ankommt. Das Listing und eine 200 beweisen das nicht:
     * Dateien gibt mancher Server anderswo heraus, und dort kann eine Anmeldeseite oder eine Fehlermeldung stehen. Meist reicht
     * ein GET, einzelne kaputte Dateien halten den Restore nicht auf.
     */
    private fun requireReadable(webdav: WebDavClient, notes: List<Pair<String, String>>) {
        var failure: Exception = SyncException(context.getString(R.string.restore_server_no_notes))
        for ((id, url) in notes) {
            try {
                webdav.get(url).use { input ->
                    if (Note.fromJson(input.bufferedReader().readText())?.id == id) return
                    if (input is RedirectedStream) throw input.redirect
                }
            } catch (e: WebDavException) {
                Logger.w(TAG, "Note not readable before restore: ${e.message}")
                failure = e
            }
        }
        throw failure
    }

    // Abbau: TECH_DEBT_ROADMAP.md Slice 4
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun restoreFromServerPaused(
        mode: dev.dettmer.simplenotes.backup.RestoreMode,
        emptyIsSuccess: Boolean,
        beforeDelete: () -> Unit
    ): RestoreResult = withContext(ioDispatcher) {
        return@withContext try {
            val webdav = getOrCreateWebDavClient() ?: return@withContext RestoreResult(
                isSuccess = false,
                errorMessage = context.getString(R.string.error_credentials_not_configured),
                restoredCount = 0
            )

            val serverUrl = getServerUrl() ?: return@withContext RestoreResult(
                isSuccess = false,
                errorMessage = context.getString(R.string.error_server_url_not_configured),
                restoredCount = 0
            )

            Logger.d(TAG, "═══════════════════════════════════════")
            Logger.d(TAG, "🔄 restoreFromServer() ENTRY")
            Logger.d(TAG, "Mode: $mode")
            Logger.d(TAG, "Thread: ${Thread.currentThread().name}")

            // 🆕 v2.20.0 (E2EE-Slice 1, Gefahr 4): vor jedem Löschen. Ohne Schlüssel fände der
            // Download nichts und meldete das erst, nachdem REPLACE alles gelöscht hat. Kein
            // record: Der Ordnerwechsel-Restore prüft ein Ziel, das bei Ablehnung verworfen wird.
            // Prüffehler werfen → catch unten, ebenfalls vor dem Löschen.
            // 🆕 v2.28.0 (Slice 4): auch mit Schlüssel, bis es einen zweiphasigen Restore gibt.
            if (E2eeGate.state(context, webdav, urlBuilder, serverUrl) != E2eeState.Plain) {
                Logger.w(TAG, "🔒 Restore refused: sync folder is end-to-end encrypted")
                return@withContext RestoreResult(
                    isSuccess = false,
                    errorMessage = context.getString(R.string.restore_e2ee_blocked),
                    restoredCount = 0
                )
            }

            // 🐛 v2.28.0: vor dem Löschen. Bisher war der ganze Bestand weg, wenn auf dem Server nichts lag.
            // Auch beim Wechsel des Ziels: Ein unlesbarer Ordner wirft hier, nur ein leerer ist dort kein Fehler.
            if (mode == dev.dettmer.simplenotes.backup.RestoreMode.REPLACE && !holdsNotes(webdav, serverUrl) && !emptyIsSuccess) {
                Logger.w(TAG, "⚠️ No notes found on server, keeping the local ones")
                return@withContext RestoreResult(
                    isSuccess = false,
                    errorMessage = context.getString(R.string.restore_server_no_notes),
                    restoredCount = 0
                )
            }

            val forceOverwrite = (mode == dev.dettmer.simplenotes.backup.RestoreMode.OVERWRITE_DUPLICATES)

            // 🆕 v2.27.0: Die behaltenen Notizen wie im Sync erst abgleichen, auch hier läuft die Löscherkennung
            if (mode != dev.dettmer.simplenotes.backup.RestoreMode.REPLACE && SyncTarget.hasChanged(context, prefs)) {
                adoptNewTarget(webdav, serverUrl)
                SyncTarget.remember(context, prefs)
            }

            // Ein Bestandswechsel ist keine Nutzerlöschung. Echte Löschvermerke bleiben erhalten,
            // fehlgeschlagene Downloads müssen beim nächsten Sync erneut möglich sein.
            withContext(NonCancellable) {
                beforeDelete()
                if (mode == dev.dettmer.simplenotes.backup.RestoreMode.REPLACE) {
                    Logger.d(TAG, "🗑️ REPLACE mode: Clearing local storage...")
                    val emptied = storage.deleteAllNotes(forServerRestore = true)
                    // 🐛 Fix: lokale Ordner-Metadaten wurden bei REPLACE nie zurückgesetzt — NoteDownloader
                    // fügt beim Re-Download nur neue Namen hinzu (folderStore.addFolders), entfernt nie alte.
                    // REPLACE = Server ist die Quelle der Wahrheit → Ordnerliste komplett zurücksetzen,
                    // bevor der Download sie aus den Server-Daten neu aufbaut.
                    folderStore.clear()
                    // 🆕 v2.27.0: Ein leerer Speicher passt zu jedem Ziel
                    if (emptied) SyncTarget.remember(context, prefs)
                }
                clearServerCaches(prefs)
            }

            // 🆕 v1.2.2: Use downloadRemoteNotes() with Root fallback + forceOverwrite
            // 🆕 v1.3.0: Pass FRESH empty tracker to avoid loading stale cached data
            Logger.d(
                TAG,
                "📡 Calling downloadRemoteNotes() - " +
                    "includeRootFallback: true, forceOverwrite: $forceOverwrite"
            )
            val emptyTracker = DeletionTracker() // Fresh empty tracker after clear
            val result = downloadRemoteNotes(
                webdav = webdav,
                serverUrl = serverUrl,
                includeRootFallback = true, // ✅ Enable backward compatibility for restore
                forceOverwrite = forceOverwrite, // ✅ v1.3.0: Force overwrite for OVERWRITE_DUPLICATES mode
                deletionTracker = emptyTracker // ✅ v1.3.0: Use fresh tracker to prevent skipping
            )

            Logger.d(TAG, "📊 Download result: downloaded=${result.downloadedCount}, conflicts=${result.conflictCount}")

            val failure = result.downloadError?.let(::mapSyncExceptionToMessage)
            if (result.downloadedCount == 0 && mode == dev.dettmer.simplenotes.backup.RestoreMode.REPLACE) {
                if (emptyIsSuccess && failure == null) {
                    Logger.d(TAG, "📭 No notes found on server — treated as success (emptyIsSuccess)")
                    return@withContext RestoreResult(isSuccess = true, errorMessage = null, restoredCount = 0)
                }
                Logger.w(TAG, "⚠️ No notes found on server!")
                return@withContext RestoreResult(
                    isSuccess = false,
                    errorMessage = failure ?: context.getString(R.string.restore_server_no_notes),
                    restoredCount = 0
                )
            }

            // NOTE: Code that removes restored notes from deletion tracker is now REDUNDANT
            // because we cleared the tracker at the start. But keep it for safety:
            if (result.downloadedCount > 0) {
                val deletionTracker = storage.loadDeletionTracker()
                val allNotes = storage.loadAllNotes()
                // 🔧 v2.28.0: wie beim Restore aus einem Backup. Ein alter Löschauftrag nähme die Notiz gleich wieder weg.
                PendingServerDeletions(context).keepNotes(allNotes.filterNot { folderStore.isLocalOnly(it.folderName) }.map { it.id })
                var trackingModified = false

                allNotes.forEach { note ->
                    if (deletionTracker.isDeleted(note.id)) {
                        deletionTracker.removeDeletion(note.id)
                        trackingModified = true
                        Logger.d(TAG, "🔓 Removed from deletion tracker: ${note.id} (restored from server)")
                    }
                }

                if (trackingModified) {
                    storage.saveDeletionTracker(deletionTracker)
                    Logger.d(TAG, "💾 Updated deletion tracker after restore")
                }
            }

            // 🐛 Fix: Ordner-Metadaten (Farben, Tombstones, leere Ordner) aus folders.json anwenden.
            // downloadRemoteNotes() legt nur nackte Ordnernamen an — Farben/leere Ordner kommen nur hierüber.
            syncFolderMetadataSafe(webdav, serverUrl)

            if (failure == null) saveLastSyncTimestamp()

            Logger.d(TAG, "✅ Restore completed: ${result.downloadedCount} notes, error=$failure")
            Logger.d(TAG, "═══════════════════════════════════════")

            RestoreResult(
                isSuccess = failure == null,
                errorMessage = failure,
                restoredCount = result.downloadedCount
            )
        } catch (e: Exception) {
            Logger.e(TAG, "═══════════════════════════════════════")
            Logger.e(TAG, "💥 restoreFromServer() EXCEPTION")
            Logger.e(TAG, "Exception type: ${e.javaClass.name}")
            Logger.e(TAG, "Exception message: ${e.message}")
            e.printStackTrace()
            Logger.e(TAG, "═══════════════════════════════════════")
            RestoreResult(
                isSuccess = false,
                errorMessage = mapSyncExceptionToMessage(e),
                restoredCount = 0
            )
        }
    }

    /**
     * Auto-Import Markdown files during regular sync — delegiert an MarkdownSyncManager.
     */
    private suspend fun importMarkdownFiles(webdav: WebDavClient, serverUrl: String, excludeNoteIds: Set<String> = emptySet()): Int =
        markdownSyncManager.importAll(webdav, serverUrl, excludeNoteIds)

    /**
     * „Vom Server entfernen“ sofort ausführen. Nur Aufträge, die schon dauerhaft in der Queue stehen, damit ein Prozessende
     * zwischen DELETE und Ledger nichts verliert. Eine Markerprüfung für alle unter derselben Sperre.
     *
     * @return Zahl der bestätigten DELETEs. Das Ledger schreibt der nächste Sync.
     */
    suspend fun deleteQueuedFromServer(deletions: List<PendingDeletion>, queuedTarget: String, onEach: () -> Unit = {}): Int =
        withSyncPaused {
            if (serverLocked() || getServerUrl()?.let(urlBuilder::getNotesUrl) != queuedTarget) return@withSyncPaused 0
            val queue = PendingServerDeletions(context)
            val pending = queue.prepare(queuedTarget, DeviceIdGenerator.getDeviceId(context))
            deletions.count { deletion ->
                onEach()
                val entry = pending.singleOrNull { !it.isMove && it.id == deletion.id && it.folderName == deletion.folderName }
                entry != null && processDeletion(queue, entry, null) != null
            }
        }

    /**
     * 🆕 v2.7.0 (Folders): Löscht das JSON- und Markdown-Server-Verzeichnis eines Ordners,
     * aber nur wenn beide leer sind. Nicht-leere Verzeichnisse bleiben unangetastet.
     */
    suspend fun deleteServerFolderIfEmpty(folderName: String): Boolean = withSyncPaused {
        when {
            E2eeGate.migrating(context) -> false
            urlBuilder.e2eeLayout -> true
            else -> !serverLocked() && deleteEmptyFolderPaused(folderName)
        }
    }

    private suspend fun deleteEmptyFolderPaused(folderName: String): Boolean = withContext(Dispatchers.IO) {
        // 🆕 v2.27.0 (E2EE-Slice 3): Im E2EE-Layout gibt es keine Ordnerverzeichnisse. Die URL wäre die
        // Wurzel `<sf>-e2ee/`, und nur der Marker darin verhinderte das DELETE.
        if (urlBuilder.e2eeLayout) return@withContext true
        val webdav = connectionManager.getOrCreateClient() ?: return@withContext false
        val serverUrl = urlBuilder.getServerUrl() ?: return@withContext false
        var ok = true
        // 🔧 v2.14.0: MD-Spiegel nur anfassen, wenn ein MD-Feature aktiv ist — dasselbe Gate wie
        // in NoteDownloader.deleteFromServer. Ohne das kostet jeder Ordner-Cleanup einen PROPFIND
        // plus ein 404-DELETE gegen ein Verzeichnis, das es nie gab.
        val urls = buildList {
            add(urlBuilder.getNotesFolderUrl(serverUrl, folderName))
            if (markdownFeaturesEnabled()) add(urlBuilder.getMarkdownFolderUrl(serverUrl, folderName))
        }
        for (url in urls) {
            try {
                if (isDeletableEmptyDir(url, webdav.listOrNull(url))) {
                    webdav.delete(url)
                    Logger.d(TAG, "🗑️ Deleted empty server folder: $url")
                }
            } catch (e: Exception) {
                Logger.w(TAG, "deleteServerFolderIfEmpty($url) skipped: ${e.message}")
                ok = false
            }
        }
        ok
    }

    /**
     * Manual Markdown sync: Export all notes + Import all MD files
     * Used by manual sync button in settings (when Auto-Sync is OFF)
     *
     * @return ManualMarkdownSyncResult with export and import counts
     */
    suspend fun manualMarkdownSync(): ManualMarkdownSyncResult = withSyncPaused {
        if (E2eeGate.migrating(context)) throw SyncException(context.getString(R.string.e2ee_status_migrating))
        manualMarkdownSyncPaused()
    }

    private suspend fun manualMarkdownSyncPaused(): ManualMarkdownSyncResult = withContext(ioDispatcher) {
        return@withContext try {
            val webdav = getOrCreateWebDavClient()
                ?: throw SyncException(context.getString(R.string.error_sardine_client_failed))
            val serverUrl = getServerUrl()
                ?: throw SyncException(context.getString(R.string.error_server_url_not_configured))

            val username = CredentialStore.getUsername(context).orEmpty()
            val password = CredentialStore.getPassword(context).orEmpty()

            if (serverUrl.isBlank() || username.isBlank() || password.isBlank()) {
                throw SyncException(context.getString(R.string.error_server_not_configured))
            }

            Logger.d(TAG, "🔄 Manual Markdown Sync START")
            // 🆕 v2.27.0 (E2EE-Slice 3): Im E2EE-Layout gibt es keinen MD-Spiegel, auch keinen Import.
            if (urlBuilder.e2eeLayout) return@withContext ManualMarkdownSyncResult(exportedCount = 0, importedCount = 0)

            // Step 1: Export alle lokalen Notizen nach Markdown
            val exportedCount = exportPaused(
                serverUrl = serverUrl,
                username = username,
                password = password
            )
            Logger.d(TAG, "   ✅ Export: $exportedCount notes")

            // Step 2: Import alle Server-Markdown-Dateien
            val importedCount = importMarkdownFiles(webdav, serverUrl)
            Logger.d(TAG, "   ✅ Import: $importedCount notes")

            Logger.d(TAG, "🎉 Manual Markdown Sync COMPLETE: exported=$exportedCount, imported=$importedCount")

            ManualMarkdownSyncResult(
                exportedCount = exportedCount,
                importedCount = importedCount
            )
        } catch (e: Exception) {
            Logger.e(TAG, "❌ Manual Markdown Sync FAILED", e)
            throw e
        }
    }
}

data class RestoreResult(val isSuccess: Boolean, val errorMessage: String?, val restoredCount: Int)
