package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.parallel.UploadTaskResult
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.toIfMatchValue
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * 🆕 v2.0.0: Extrahiert Upload-Logik aus WebDavSyncService.
 * Verantwortlich für Batch- und Einzel-Uploads von Notizen auf den WebDAV-Server.
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 — LargeClass seit v2.19.0 (MD-Retry teilt syncMarkdownMirror mit dem Upload)
@Suppress("LongParameterList", "LargeClass") // Parameter spiegeln NoteDownloader — beide benötigen folderStore für Local-Only-Filter
internal class NoteUploader(
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val eTagCache: ETagCache,
    private val urlBuilder: SyncUrlBuilder,
    private val ioDispatcher: CoroutineDispatcher,
    private val folderStore: FolderStore, // 🆕 v2.8.0 (Local-Only Folders)
    private val markdownExporter: ((WebDavClient, String, Note, Boolean) -> Unit)? = null,
    // 🆕 v2.9.0 (Trash): löscht den Server-MD-Spiegel getrashter Notizen statt sie zu exportieren.
    private val markdownDeleter: ((WebDavClient, String, Note) -> Unit)? = null,
    // 🆕 v2.14.0 Self-Heal: 404/409 beim PUT heißt, das persistierte "notes/ existiert"-Flag ist stale.
    private val onMissingServerDir: () -> Unit = {},
    // 🆕 v2.14.0: Quelle der persistierten Dir-Flags. null in Tests, die den Flag-Pfad nicht brauchen.
    private val connectionManager: ConnectionManager? = null,
    private val relocatedNotes: RelocatedNotes? = null,
    private val sentUploads: SentUploads? = null, // 🆕 v2.28.0: erkennt den Rest eines eigenen abgebrochenen Uploads
    // 🆕 v2.28.0 (E2EE-Slice 4): Body verschlüsselt, Kontext `note:<id>`. Der Content-Hash bleibt auf dem Klartext.
    private val e2ee: () -> E2eeState = { E2eeState.Plain }
) {
    companion object {
        private const val TAG = "NoteUploader"
        private const val ETAG_PREVIEW_LENGTH = 8

        // 🆕 v2.16.0: Server hat die Datei seit dem letzten Sync geändert (If-Match schlug fehl).
        private const val HTTP_PRECONDITION_FAILED = 412

        // 🆕 v2.16.0: Server kennt das If-Match nicht — einmal ohne Precondition wiederholen
        // und das für diese Server-Config merken.
        private val PRECONDITION_UNSUPPORTED_CODES = setOf(400, 501)
        private const val LOG_PREVIEW_IDS_MAX = 3

        /** 404 = Parent fehlt, 409 = Conflict (Parent-Collection existiert nicht). */
        private val MISSING_DIR_STATUS_CODES = setOf(404, 409)
    }

    /**
     * Upload aller lokalen Notizen mit Status LOCAL_ONLY oder PENDING.
     *
     * Optimierungen:
     * - Opt 1: Einmalige notes-md/ Exists-Prüfung statt N × exists()
     * - Opt 3: Parallelisierung mit Semaphore über alle Notizen
     * - Opt 4: Batch-E-Tag-Fetch per list(depth=1) nach allen Uploads
     * - Opt 5: Upload-Skip per Content-Hash
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    @Suppress("NestedBlockDepth", "CyclomaticComplexMethod", "LongMethod")
    suspend fun uploadAll(
        webdav: WebDavClient,
        serverUrl: String,
        onProgress: (current: Int, total: Int, noteTitle: String) -> Unit = { _, _, _ -> }
    ): UploadBatchResult {
        val localNotes = storage.loadAllNotes()
        val markdownExportEnabled = urlBuilder.markdownExportEnabled
        Logger.d(TAG, "📋 Markdown export enabled: $markdownExportEnabled") // 🔧 v2.2.1 (Issue #50)

        // 🆕 v2.8.0 (Local-Only Folders): Notizen in "nur lokal"-Ordnern nie hochladen.
        // Case-insensitiver Vergleich — Ordnernamen sind im FolderStore case-insensitiv eindeutig.
        val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
        val changedNotes = localNotes.filter {
            (it.syncStatus == SyncStatus.LOCAL_ONLY || it.syncStatus == SyncStatus.PENDING) &&
                it.folderName?.lowercase() !in localOnlyFolders
        }
        val totalToUpload = changedNotes.size

        if (totalToUpload == 0) {
            Logger.d(TAG, "⏭️ No notes to upload")
            return UploadBatchResult(uploadedCount = 0, markdownExportedNoteIds = emptySet())
        }

        // 🆕 v1.9.0 (Opt 1): Einmalige Prüfung statt N × exists(notes-md/)
        // 🆕 v2.14.0: entfällt komplett, wenn das Verzeichnis für die aktuelle Server-Config
        // bereits verifiziert ist (persistiertes Flag) — der Steady-State-Sync macht dann
        // gar keinen Dir-Ensure-Request mehr. Ein 404/409 beim MD-PUT heilt das Flag.
        val markdownDirExists: Boolean = if (markdownExportEnabled && connectionManager?.markdownDirEnsured != true) {
            try {
                val mdUrl = urlBuilder.getMarkdownUrl(serverUrl)
                val exists = webdav.exists(mdUrl)
                if (!exists) {
                    webdav.createDirectory(mdUrl)
                    Logger.d(TAG, "📁 Created notes-md/ directory (one-time check)")
                }
                connectionManager?.markdownDirEnsured = true
                true
            } catch (e: Exception) {
                Logger.w(TAG, "⚠️ notes-md/ check failed, falling back to per-note check: ${e.message}")
                false
            }
        } else {
            true
        }

        // 🆕 v2.16.0: Stand des Servers holen, BEVOR irgendetwas geschrieben wird — sonst
        // gewinnt, wer als Zweiter synct, und der Download sieht den Konflikt nie.
        val syncedBefore = changedNotes.filter { !eTagCache.getJsonETag(it.id).isNullOrBlank() }
        val serverFiles = fetchServerFiles(webdav, serverUrl, syncedBefore)
        val unsettled = settleOwnUploads(webdav, serverUrl, syncedBefore, serverFiles)
        val settledBefore = syncedBefore.filterNot { it.id in unsettled }

        // Liegt eine schon gesyncte Notiz auf dem Server woanders in einer neueren Fassung, wird die zuerst eingearbeitet.
        // 🆕 v2.28.0 (E2EE-Slice 4): Im E2EE-Layout bleibt die Datei liegen, wenn die andere Seite verschiebt. Dann
        // zählt, ob sich die Server-Fassung seit dem letzten Abgleich geändert hat.
        val reconciled = unsettled + relocatedNotes
            ?.reconcile(webdav, serverUrl, settledBefore, serverFiles)
            .orEmpty() + relocatedNotes
            ?.takeIf { urlBuilder.e2eeLayout }
            ?.reconcileFlat(
                webdav,
                serverUrl,
                settledBefore.filter { isStaleAgainstServer(it, eTagCache.getJsonETag(it.id), serverFiles) }
                    .associateWith { serverFiles.inPlace(it)?.etag.orEmpty() }
            )
            .orEmpty()
        val pendingNotes = changedNotes.mapNotNull { note ->
            when (val outcome = reconciled[note.id]) {
                null -> note
                is Reconciled.Upload -> outcome.note
                else -> null
            }
        }
        val settled = reconciled.values.mapNotNull { outcome ->
            when (outcome) {
                is Reconciled.Upload -> null
                is Reconciled.Conflict -> markConflict(outcome.note, why = "moved_and_edited")
                is Reconciled.Postponed -> outcome.result
            }
        }

        // 🆕 v2.7.0 (Folders): benötigte Subdirectories einmalig anlegen (vor parallelem Upload).
        // WebDavClient.createDirectory toleriert 405 (existiert) und macht list()-Fallback bei 404.
        // 🆕 v2.27.0 (E2EE-Slice 3): Im E2EE-Layout keine, alles liegt in der Wurzel.
        val foldersToCreate = pendingNotes.mapNotNull { urlBuilder.serverFolder(it.folderName) }.distinct()
        for (folder in foldersToCreate) {
            try {
                webdav.createDirectory(urlBuilder.getNotesFolderUrl(serverUrl, folder))
                Logger.d(TAG, "📁 Ensured folder dir: $folder")
            } catch (e: Exception) {
                Logger.w(TAG, "⚠️ createDirectory for folder '$folder' failed: ${e.message}")
            }
        }

        Logger.d(TAG, "🚀 Starting parallel upload: $totalToUpload notes")

        // 🔧 v1.9.0: Unified parallel setting, capped for uploads
        val maxParallelSetting = prefs.getInt(
            Constants.KEY_MAX_PARALLEL_CONNECTIONS,
            Constants.DEFAULT_MAX_PARALLEL_CONNECTIONS
        )
        val maxParallel = maxParallelSetting.coerceAtMost(Constants.MAX_PARALLEL_UPLOADS_CAP)
        val semaphore = Semaphore(maxParallel)
        val completedCount = AtomicInteger(0)

        // 🔒 v1.9.0 (Bug B): Mutex für thread-sicheren MD-Export
        // Verhindert Race Condition wenn 2+ Notizen denselben Titel haben:
        // Ohne Mutex: beide prüfen exists() → false → beide schreiben → Überschreibung
        val mdExportMutex = Mutex()
        // 🆕 v2.19.0: id → letzter Fehler. Scheitert schon notes-md/, landet hier jeder Einzel-Export.
        val mdFailed = ConcurrentHashMap<String, Exception>()

        val results: List<UploadTaskResult> = settled + coroutineScope {
            val jobs = pendingNotes.map { note ->
                async(ioDispatcher) {
                    semaphore.withPermit {
                        val result = uploadSingle(
                            webdav = webdav,
                            serverUrl = serverUrl,
                            note = note,
                            markdownExportEnabled = markdownExportEnabled,
                            markdownDirExists = markdownDirExists,
                            mdExportMutex = mdExportMutex,
                            mdFailed = mdFailed,
                            serverFiles = serverFiles // 🆕 v2.16.0
                        )

                        // Progress-Update thread-safe via AtomicInteger
                        val completed = completedCount.incrementAndGet()
                        onProgress(completed, totalToUpload, note.title)

                        result
                    }
                }
            }

            jobs.awaitAll()
        }

        // Statistiken
        val successCount = results.count { it is UploadTaskResult.Success }
        val failureCount = results.count { it is UploadTaskResult.Failure }
        val skippedCount = results.count { it is UploadTaskResult.Skipped }
        val conflictCount = results.count { it is UploadTaskResult.Conflict } // 🆕 v2.16.0
        Logger.d(
            TAG,
            "📊 Upload complete: $successCount success, $failureCount failed, " +
                "$skippedCount skipped, $conflictCount conflicts"
        )

        val successes = results.filterIsInstance<UploadTaskResult.Success>()
        val successfulNoteIds = successes.map { it.noteId }.toSet()

        if (successfulNoteIds.isNotEmpty()) {
            try {
                // 🆕 v2.14.0: ETags aus den PUT-Antworten übernehmen. Nur für Uploads ohne
                // PUT-ETag bleibt der Batch-PROPFIND nötig — und nur in deren Ordnern.
                val batchEtagUpdates = mutableMapOf<String, String?>()
                successes.filter { it.etag != null }.forEach { batchEtagUpdates["etag_json_${it.noteId}"] = it.etag }

                // 🆕 v2.7.0 (Folders): pro Ordner (inkl. Root = null) listen, der erfolgreiche Uploads hatte.
                val foldersWithUploads: Set<String?> = successes
                    .filter { it.etag == null }
                    .mapNotNull { res -> pendingNotes.find { it.id == res.noteId } }
                    .map { urlBuilder.serverFolder(it.folderName) }
                    .toSet()

                Logger.d(
                    TAG,
                    "⚡ E-Tags: ${batchEtagUpdates.size} from PUT responses, " +
                        "batch-fetching the rest across ${foldersWithUploads.size} folder(s)"
                )

                for (folder in foldersWithUploads) {
                    val folderUrl = urlBuilder.getNotesFolderUrl(serverUrl, folder)
                    val allResources = webdav.list(folderUrl, 1)
                    for (resource in allResources) {
                        val filename = resource.name
                        if (!filename.endsWith(".json")) continue
                        val noteId = filename.removeSuffix(".json")
                        if (noteId in successfulNoteIds) {
                            val etag = resource.etag
                            batchEtagUpdates["etag_json_$noteId"] = etag
                            if (etag != null) {
                                Logger.d(TAG, "   ⚡ E-Tag: $noteId → ${etag.takeLast(ETAG_PREVIEW_LENGTH)}")
                            }
                        }
                    }
                }

                // Fehlende E-Tags invalidieren
                val foundIds = batchEtagUpdates.keys.map { it.removePrefix("etag_json_") }.toSet()
                val missingEtags = successfulNoteIds - foundIds
                if (missingEtags.isNotEmpty()) {
                    Logger.w(
                        TAG,
                        "⚠️ No E-Tag found for ${missingEtags.size} notes: ${missingEtags.take(LOG_PREVIEW_IDS_MAX)}"
                    )
                    for (noteId in missingEtags) {
                        batchEtagUpdates["etag_json_$noteId"] = null
                    }
                }

                // Content-Hashes für erfolgreiche Uploads speichern (unverändert)
                for (noteId in successfulNoteIds) {
                    val note = pendingNotes.find { it.id == noteId }
                    if (note != null) {
                        batchEtagUpdates[ETagCache.contentHashKey(noteId)] = computeContentHash(note)
                        batchEtagUpdates[ETagCache.baseHashKey(noteId)] = note.textHash()
                    }
                }

                eTagCache.batchUpdate(batchEtagUpdates)
            } catch (e: Exception) {
                Logger.e(TAG, "⚠️ Batch E-Tag fetch failed: ${e.message}")
                val invalidationMap = successfulNoteIds.associate { "etag_json_$it" to null as String? }
                eTagCache.batchUpdate(invalidationMap)
            }
        }

        // 🆕 v1.11.0: IDs der Notizen sammeln, für die ein Markdown-Export durchgeführt wurde
        val mdExportedIds = results
            .filterIsInstance<UploadTaskResult.Success>()
            .filter { it.markdownExported }
            .map { it.noteId }
            .toSet()

        if (mdExportedIds.isNotEmpty()) {
            Logger.d(
                TAG,
                "📝 Markdown exported for ${mdExportedIds.size} notes: ${mdExportedIds.take(LOG_PREVIEW_IDS_MAX)}"
            )
        }

        return UploadBatchResult(
            uploadedCount = successCount,
            markdownExportedNoteIds = mdExportedIds,
            conflictCount = conflictCount, // 🆕 v2.16.0
            markdownFailed = mdFailed.toMap(),
            failedCount = failureCount,
            uploadedIds = successfulNoteIds
        )
    }

    /**
     * 🆕 v2.19.0: MD-Kopien nachziehen, deren Export in einem früheren Sync scheiterte.
     *
     * Ohne das exportierte erst die nächste Änderung an der Notiz wieder — bis dahin fehlte die
     * Kopie auf dem Server. Kein Request für IDs, die dieser Zyklus ohnehin anders erledigt:
     * - Notiz weg, in einem Local-only-Ordner oder serverseitig gelöscht → fällt raus.
     * - Lokale Fassung noch nicht oben (PENDING/CONFLICT/LOCAL_ONLY) → bleibt stehen. Der nächste
     *   Upload exportiert sie; ein Export jetzt gäbe eine MD-Kopie, die der Server-JSON vorausläuft.
     */
    suspend fun retryMarkdownMirrors(webdav: WebDavClient, serverUrl: String, ids: Set<String>): MarkdownRetryResult {
        if (ids.isEmpty()) return MarkdownRetryResult()
        val notes = storage.loadAllNotes().associateBy { it.id }
        val localOnlyFolders = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
        val markdownDirExists = connectionManager?.markdownDirEnsured == true
        val mutex = Mutex()
        val exported = mutableSetOf<String>()
        val failed = mutableMapOf<String, Exception>()
        val carriedOver = mutableSetOf<String>()

        for (id in ids) {
            val note = notes[id]?.takeIf { it.folderName?.lowercase() !in localOnlyFolders } ?: continue
            when (note.syncStatus) {
                SyncStatus.DELETED_ON_SERVER -> Unit
                SyncStatus.PENDING, SyncStatus.CONFLICT, SyncStatus.LOCAL_ONLY -> carriedOver += id
                SyncStatus.SYNCED -> if (syncMarkdownMirror(webdav, serverUrl, note, markdownDirExists, mutex, failed)) {
                    exported += id
                }
            }
        }
        Logger.d(TAG, "🔁 MD retry: ${exported.size} exported, ${failed.size} failed, ${carriedOver.size} carried over")
        return MarkdownRetryResult(exported, failed, carriedOver)
    }

    /**
     * 🆕 v1.9.0: Upload einer einzelnen Notiz für parallele Ausführung.
     *
     * Optimierungen:
     * - Opt 3: Status-Rückschreiben über setStatusUnlessChangedLocally (serialisiert im Storage)
     * - Opt 3: Retry mit Exponential Backoff
     * - Opt 5: Upload-Skip per Content-Hash
     * - Opt 6: MD-Upload-Skip per Content-Hash (in exportToMarkdown)
     *
     * @return UploadTaskResult mit Erfolgs-/Fehler-Info
     */
    // Trash-Zustand wird schon lokal geloggt (TrashManager) — hier nur echte Content-Uploads.
    private fun logUpload(note: Note) {
        if (note.isTrashed) return
        ActivityLog.log(ActivityLog.Op.UPLOAD, ActivityLog.Src.LOCAL, id = note.id, title = note.title, folder = note.folderName)
    }

    private suspend fun uploadSingle(
        webdav: WebDavClient,
        serverUrl: String,
        note: Note,
        markdownExportEnabled: Boolean,
        markdownDirExists: Boolean,
        mdExportMutex: Mutex,
        mdFailed: MutableMap<String, Exception>,
        serverFiles: NoteFiles
    ): UploadTaskResult {
        val maxRetries = 2
        val retryDelayMs = 500L
        var lastError: Throwable? = null
        // Fassung, die dieser Upload zuletzt auf der Platte gesehen bzw. selbst geschrieben hat.
        var onDisk = note
        // Einmal versiegelt: Verschlüsselt sähe sonst jeder Versuch anders aus, und der nächste überschriebe den Beweis für
        // den Rest, den dieser hinterlässt ([SentUploads]).
        var sealed: ByteArray? = null

        repeat(maxRetries + 1) { attempt ->
            try {
                val notesUrl = urlBuilder.getNotesFolderUrl(serverUrl, note.folderName)
                val noteUrl = "$notesUrl${note.id}.json"

                val cachedETag = eTagCache.getJsonETag(note.id)

                // Skip (Inhalt unverändert) und Konflikt (Server hat sich bewegt) werden beide
                // entschieden, BEVOR irgendetwas geschrieben wird. Danach ist das Listing älter als der eigene Versuch.
                if (sealed == null) preflight(note, cachedETag, serverFiles)?.let { return it }

                val noteToUpload = note.copy(syncStatus = SyncStatus.SYNCED)
                val jsonBytes = sealed ?: sealAndRemember(noteToUpload, cachedETag).also { sealed = it }

                Logger.d(TAG, "   📤 Uploading: ${note.id}.json (${note.title}) [attempt ${attempt + 1}]")
                // 🆕 v2.14.0: ETag direkt aus der PUT-Antwort — spart den Batch-PROPFIND.
                // 🆕 v2.16.0: Mit dem gecachten ETag als If-Match. Ohne die Precondition gewinnt,
                // wer als Zweiter synct — der blinde PUT überschreibt die fremde Fassung, bevor
                // der Download sie überhaupt zu sehen bekommt.
                // Datei fehlt am Zielpfad (verschoben, Ordner umbenannt): den alten ETag als
                // If-Match lehnen Apache und sabre/dav (Nextcloud) mit 412 ab.
                val ifMatchETag = cachedETag.takeUnless { serverFiles.lacks(note.id, urlBuilder.serverFolder(note.folderName)) }
                val putEtag = try {
                    putWithPrecondition(webdav, noteUrl, jsonBytes, ifMatchETag)
                } catch (e: WebDavException) {
                    // 412 heißt: auf dem Server steht eine Fassung, die diese Änderung nicht kennt.
                    // Kein Retry — der nächste Versuch bekäme dieselbe Antwort. Außer, sie stammt vom Versuch davor.
                    if (e.statusCode != HTTP_PRECONDITION_FAILED) throw e
                    if (!adoptOwnUpload(webdav, serverUrl, note, noteUrl)) return preconditionFailed(webdav, serverUrl, note, e)
                    lastError = e
                    return@repeat
                }
                sentUploads?.forget(note.id)
                Logger.d(TAG, "      ✅ Upload successful")

                onDisk = setStatusUnlessChangedLocally(onDisk, SyncStatus.SYNCED)
                logUpload(noteToUpload)

                val didExportMarkdown = if (markdownExportEnabled) {
                    syncMarkdownMirror(webdav, serverUrl, noteToUpload, markdownDirExists, mdExportMutex, mdFailed)
                } else {
                    false
                }

                // 🆕 v1.11.0: markdownExported-Flag für Import-Exclusion
                return UploadTaskResult.Success(
                    noteId = note.id,
                    etag = putEtag,
                    markdownExported = didExportMarkdown
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 🛡️ Cancellation nie verschlucken — sofort propagieren
                throw e
            } catch (e: Exception) {
                lastError = e
                Logger.w(TAG, "⚠️ Upload failed ${note.id} (attempt ${attempt + 1}): ${e.message}")

                if (attempt < maxRetries) {
                    delay(retryDelayMs * (attempt + 1))
                }
            }
        }

        // Alle Retries fehlgeschlagen → Note als PENDING markieren
        Logger.e(TAG, "❌ Upload failed after ${maxRetries + 1} attempts: ${note.id}")
        healServerDirFlagIfMissing(lastError)
        try {
            setStatusUnlessChangedLocally(onDisk, SyncStatus.PENDING)
        } catch (e: Exception) {
            Logger.w(TAG, "Failed to mark note as PENDING: ${e.message}")
        }
        return UploadTaskResult.Failure(note.id, lastError ?: Exception("Unknown upload error"))
    }

    /**
     * 🆕 v2.28.0: Vor allem anderen klären, ob ein abgebrochener Upload von hier auf dem Server liegt ([SentUploads.adopt]).
     *
     * @return Notizen, bei denen das gerade nicht geht. Sie bleiben PENDING: Ein neuer Upload überschriebe die gemerkten
     *   Bytes, und mit ihnen den Beweis.
     */
    private fun settleOwnUploads(
        webdav: WebDavClient,
        serverUrl: String,
        notes: List<Note>,
        files: NoteFiles
    ): Map<String, Reconciled> = notes.filter { sentUploads?.has(it.id) == true }.mapNotNull { note ->
        try {
            val folder = urlBuilder.serverFolder(note.folderName)
            if (files.at(note.id, folder) == null && !files.lacks(note.id, folder)) throw files.failure ?: IOException("not listed")
            files.of(note.id).forEach { sentUploads?.adopt(webdav, serverUrl, it) }
            null
        } catch (e: IOException) {
            Logger.w(TAG, "⚠️ Last upload of ${note.id} not checked, next sync tries again: ${e.message}")
            note.id to Reconciled.Postponed(UploadTaskResult.Failure(note.id, e))
        }
    }.toMap()

    /** Ohne gecachten ETag kann aus dem Upload kein Konflikt werden, dann gibt es nichts zu merken. */
    private fun sealAndRemember(note: Note, cachedETag: String?): ByteArray {
        val bytes = e2ee().seal(E2eeCrypto.noteContext(note.id), note.toJson().toByteArray())
        if (!cachedETag.isNullOrBlank()) sentUploads?.remember(note.id, bytes)
        return bytes
    }

    /** Dasselbe nach einem 412: Hat ein Versuch davor die Datei geschrieben? Netzfehler werfen. */
    private fun adoptOwnUpload(webdav: WebDavClient, serverUrl: String, note: Note, noteUrl: String): Boolean {
        if (sentUploads?.has(note.id) != true) return false
        val file = try {
            webdav.list(noteUrl, 0).firstOrNull()
        } catch (e: WebDavException) {
            if (!e.isWebDavNotFound()) throw e
            null
        }
        return file != null && sentUploads.adopt(webdav, serverUrl, file.toServerCopy(urlBuilder.serverFolder(note.folderName)))
    }

    /**
     * Entscheidet vor dem PUT, ob überhaupt hochgeladen wird.
     *
     * @return [UploadTaskResult.Skipped] wenn der Inhalt unverändert ist (v1.9.0, Opt 5),
     *   [UploadTaskResult.Conflict] wenn auf dem Server inzwischen eine andere Fassung liegt
     *   (🆕 v2.16.0), sonst `null` — dann läuft der Upload.
     */
    private suspend fun preflight(
        note: Note,
        cachedETag: String?,
        serverFiles: NoteFiles
    ): UploadTaskResult? {
        val currentHash = computeContentHash(note)
        val cachedHash = prefs.getString("content_hash_${note.id}", null)

        if (currentHash == cachedHash && cachedETag != null) {
            Logger.d(
                TAG,
                "   ⏭️ Skipping ${note.id} (content unchanged, hash=${currentHash.take(ETAG_PREVIEW_LENGTH)})"
            )
            // Status trotzdem auf SYNCED setzen (war evtl. fälschlich PENDING)
            if (note.syncStatus != SyncStatus.SYNCED) {
                setStatusUnlessChangedLocally(note, SyncStatus.SYNCED)
            }
            return UploadTaskResult.Skipped(noteId = note.id, reason = "Content unchanged (hash match)")
        }

        // 🆕 v2.16.0: Der eigentliche Konfliktschutz — vor dem ersten geschriebenen Byte.
        if (isStaleAgainstServer(note, cachedETag, serverFiles)) {
            return markConflict(note, why = "server_etag_changed")
        }
        return null
    }

    /**
     * 🆕 v2.16.0: Holt vor dem Upload die Dateien der Notizen, die schon einmal oben waren ([notes]).
     *
     * Der eigentliche Schutz gegen "wer als Zweiter synct, gewinnt" — und zwar server**unabhängig**:
     * `If-Match` wertet der in `server/README.md` empfohlene Server (hacdias/webdav) beim PUT
     * gar nicht aus, ein falscher Wert kommt dort als `201` zurück. Der Vergleich muss deshalb
     * hier passieren, mit Daten, die jeder WebDAV-Server liefert.
     *
     * 🔧 v2.28.0: Aus allen Ordnern statt nur aus dem der Notiz, dort sieht man ein Verschieben nicht
     * ([RelocatedNotes.reconcile]). Kosten: ein PROPFIND, auf Servern ohne `Depth: infinity` eines je Ordner.
     * Der No-Op-Sync erreicht diese Stelle gar nicht (früher Ausstieg oben), und ein Erst-Upload lauter
     * neuer Notizen listet ebenfalls nichts: Ohne gecachten ETag gibt es nichts zu vergleichen.
     */
    private fun fetchServerFiles(webdav: WebDavClient, serverUrl: String, notes: List<Note>): NoteFiles =
        if (notes.isEmpty()) {
            NoteFiles()
        } else {
            webdav.findNoteFiles(urlBuilder, connectionManager, serverUrl, notes.mapTo(mutableSetOf()) { it.id })
        }

    /** Die Datei am Platz der Notiz, im E2EE-Layout in der Wurzel. Um Dateien an anderen Plätzen kümmert sich [RelocatedNotes]. */
    private fun NoteFiles.inPlace(note: Note): ServerCopy? = at(note.id, urlBuilder.serverFolder(note.folderName))

    /**
     * 🆕 v2.16.0: Steht auf dem Server eine Fassung, die diese Änderung nicht kennt?
     *
     * Nur dann `true`, wenn das sicher entscheidbar ist. Jeder Zweifelsfall lässt den Upload
     * laufen wie bisher — ein blockierter Upload wäre schlimmer als der fehlende Schutz.
     */
    private fun isStaleAgainstServer(note: Note, cachedETag: String?, files: NoteFiles): Boolean {
        // Ohne gecachten ETag gibt es keinen Bezugspunkt: neue Notiz, oder der Cache wurde
        // geleert (clearServerCaches). Beides ist kein Konflikt.
        if (cachedETag.isNullOrBlank()) return false
        // Datei serverseitig nicht vorhanden → es gibt nichts zu überschreiben. Oder ihr Ordner ließ sich nicht
        // listen → kein Urteil.
        val serverETag = files.inPlace(note)?.etag ?: return false
        // Formattolerant: PUT-Header und PROPFIND-getetag unterscheiden sich in W/ und Quotes.
        return !etagsMatch(serverETag, cachedETag)
    }

    /**
     * MD-Spiegel der Notiz nachziehen (optional, Opt 6: Skip via MD-Hash in exportToMarkdown).
     *
     * 🔒 v1.9.0 (Bug B): Der Mutex serialisiert den MD-Export gegen die Race Condition bei
     * gleichen Titeln — `exists` + `put` müssen atomar sein.
     *
     * @return `true`, wenn tatsächlich exportiert wurde (für die Import-Exclusion, v1.11.0).
     */
    private suspend fun syncMarkdownMirror(
        webdav: WebDavClient,
        serverUrl: String,
        note: Note,
        markdownDirExists: Boolean,
        mdExportMutex: Mutex,
        mdFailed: MutableMap<String, Exception>
    ): Boolean = mdExportMutex.withLock {
        try {
            if (note.isTrashed) {
                // 🆕 v2.9.0 (Trash): MD-Export überspringen, Server-MD stattdessen löschen.
                markdownDeleter?.invoke(webdav, serverUrl, note)
                Logger.d(TAG, "   🗑️ MD deleted (trashed): ${note.title}")
                false
            } else {
                markdownExporter?.invoke(webdav, serverUrl, note, markdownDirExists)
                Logger.d(TAG, "   📝 MD exported: ${note.title}")
                true
            }
        } catch (e: Exception) {
            Logger.e(TAG, "MD-Export/-Delete failed for ${note.id}: ${e.message}")
            mdFailed[note.id] = e
            false
        }
    }

    /**
     * 🆕 v2.16.0: PUT mit `If-Match` aus dem gecachten ETag.
     *
     * Ein echtes `412` fliegt bewusst weiter zum Aufrufer, nur der weiß, dass daraus ein
     * Konflikt wird. `null` bleibt damit die normale Bedeutung "Server schickt keinen ETag".
     *
     * @return den ETag der Antwort, wie [WebDavClient.put].
     */
    private fun putWithPrecondition(
        webdav: WebDavClient,
        noteUrl: String,
        jsonBytes: ByteArray,
        cachedETag: String?
    ): String? {
        val ifMatch = cachedETag
            // Leerer ETag ist kein ETag — ein `If-Match: ""` würde der Server zu Recht ablehnen.
            ?.takeIf { it.isNotBlank() && connectionManager?.preconditionsUnsupported != true }
            ?.toIfMatchValue()
        if (ifMatch == null) return webdav.put(noteUrl, jsonBytes, "application/json")

        return try {
            webdav.put(noteUrl, jsonBytes, "application/json", ifMatch)
        } catch (e: WebDavException) {
            val unsupported = e.statusCode in PRECONDITION_UNSUPPORTED_CODES ||
                (e.statusCode == HTTP_PRECONDITION_FAILED && serverStillReports(webdav, noteUrl, cachedETag))
            if (!unsupported) throw e
            // Der Server kann die Precondition nicht auswerten. Einmal ohne wiederholen
            // und für diese Server-Config merken — ein dauerhaft blockierter Upload wäre
            // schlimmer als der fehlende Konfliktschutz.
            Logger.w(TAG, "⚠️ Server rejects If-Match (${e.statusCode}) — retrying without precondition")
            connectionManager?.preconditionsUnsupported = true
            webdav.put(noteUrl, jsonBytes, "application/json")
        }
    }

    /**
     * 🆕 #182: Meldet der Server nach einem `412` per PROPFIND noch genau den ETag,
     * den das `If-Match` trug, gibt es keine fremde Fassung, der Server wertet die Precondition
     * nur falsch aus. Nutstore/坚果云 lehnt so jedes `If-Match` ab. Kostet einen Request, nur im
     * 412-Fall und danach nie wieder (Flag). Schlägt das Nachsehen fehl, bleibt es ein Konflikt.
     */
    private fun serverStillReports(webdav: WebDavClient, noteUrl: String, cachedETag: String?): Boolean = try {
        etagsMatch(webdav.list(noteUrl, 0).firstOrNull()?.etag, cachedETag)
    } catch (e: IOException) {
        Logger.w(TAG, "⚠️ Re-check after 412 failed: ${e.message}")
        false
    }

    /**
     * Nextcloud antwortet auch dann mit 412, wenn die Datei samt Ordner fehlt. Ist im E2EE-Layout der Marker weg, hat ein
     * anderes Gerät ausgeschaltet: kein Konflikt, die Notiz bleibt PENDING, und `syncNotes` beendet den Lauf.
     */
    private suspend fun preconditionFailed(
        webdav: WebDavClient,
        serverUrl: String,
        note: Note,
        error: WebDavException
    ): UploadTaskResult {
        if (!E2eeGate.markerGone(webdav, urlBuilder, serverUrl)) return markConflict(note)
        onMissingServerDir()
        return UploadTaskResult.Failure(note.id, error)
    }

    /**
     * 🆕 v2.16.0: Die Server-Fassung ist neuer als die, auf der diese Änderung aufsetzt.
     * Lokale Fassung behalten und markieren — der Nutzer entscheidet (siehe Konflikt-Dialog).
     */
    suspend fun markConflict(note: Note, why: String = "if_match_412"): UploadTaskResult {
        Logger.w(TAG, "   ⚠️ Conflict on upload ($why): ${note.id} — server copy differs")
        if (note.syncStatus != SyncStatus.CONFLICT) {
            eTagCache.clearHeldMd(note.id) // Hier geht es um die JSON
            setStatusUnlessChangedLocally(note, SyncStatus.CONFLICT)
            ActivityLog.log(
                ActivityLog.Op.CONFLICT,
                ActivityLog.Src.LOCAL,
                id = note.id,
                title = note.title,
                folder = note.folderName,
                why = why
            )
        }
        return UploadTaskResult.Conflict(note.id)
    }

    /**
     * Setzt den Status nur, wenn auf der Platte noch die Fassung liegt, mit der dieser Upload
     * gestartet ist ([snapshot]). Zwischen Schnappschuss und Rückschreiben liegen Requests: hat der
     * Editor in der Zeit gespeichert, bliebe sonst der alte Schnappschuss stehen, die neuere Fassung
     * wäre lokal weg und ginge als SYNCED auch nie hoch. Sie behält ihren eigenen Status und geht
     * mit dem nächsten Sync hoch. Eine inzwischen gelöschte Notiz entsteht nicht wieder.
     *
     * @return die geschriebene Fassung, sonst unverändert [snapshot].
     */
    private suspend fun setStatusUnlessChangedLocally(snapshot: Note, status: SyncStatus): Note {
        val written = storage.updateNote(snapshot.id) { onDisk ->
            onDisk.copy(syncStatus = status).takeIf {
                onDisk.updatedAt == snapshot.updatedAt && onDisk.syncStatus == snapshot.syncStatus
            }
        }
        if (written == null) Logger.d(TAG, "   ⏭️ ${snapshot.id} changed locally meanwhile, keeping that version")
        return written ?: snapshot
    }

    /**
     * 🆕 v2.14.0 Self-Heal: 404/409 vom PUT heißt "Zielverzeichnis fehlt". Hier gezielt auf
     * [WebDavException] prüfen, nicht auf IOException — die erbt davon, und ein Timeout darf
     * das persistierte Flag nicht löschen.
     */
    private fun healServerDirFlagIfMissing(error: Throwable?) {
        if (error is WebDavException && error.statusCode in MISSING_DIR_STATUS_CODES) {
            Logger.d(TAG, "🔄 Server dir flag cleared (PUT → ${error.statusCode})")
            onMissingServerDir()
        }
    }

    /**
     * 🆕 v1.9.0 (Opt 5): Berechnet SHA-256-Hash des JSON-Inhalts einer Notiz.
     *
     * Verwendet den serialisierten JSON-String (nicht den Rohinhalt),
     * damit Strukturänderungen (z.B. neues Feld) erkannt werden.
     * SyncStatus wird auf SYNCED normalisiert, damit der Hash unabhängig
     * vom aktuellen syncStatus ist.
     *
     * Sichtbarkeit `internal` für Testbarkeit aus dem test-Source-Set.
     *
     * @param note Die Notiz
     * @return Hex-String des SHA-256-Hash (64 Zeichen)
     */
    internal fun computeContentHash(note: Note): String = note.contentHash()
}

/** Siehe [NoteUploader.computeContentHash]. Die Migration (4B) merkt sich damit, welche Fassung bestätigt ist. */
internal fun Note.contentHash(): String {
    val jsonBytes = copy(syncStatus = SyncStatus.SYNCED).toJson().toByteArray()
    val digest = MessageDigest.getInstance("SHA-256").digest(jsonBytes)
    return digest.joinToString("") { "%02x".format(it) }
}
