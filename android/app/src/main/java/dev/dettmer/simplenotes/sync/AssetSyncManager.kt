package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import android.webkit.MimeTypeMap
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.toIfMatchValue
import dev.dettmer.simplenotes.utils.AssetReferences
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 🆕 Bild-Attachments: Sync-Gegenstück zu [dev.dettmer.simplenotes.storage.AssetStore].
 * Verantwortlich für Upload/Download/GC von Bild-Assets im Geschwister-Ordner `-assets/`
 * (siehe [SyncUrlBuilder.getAssetsUrl]). Assets sind content-addressed und immutable — es gibt
 * keine Konflikte, kein Deletion-Tracking, nur Mark-and-Sweep-GC (siehe [AssetGc]).
 */
@Suppress("LongParameterList") // zwei davon sind Test-Seams mit Default (MIME, E2EE-Zustand)
internal class AssetSyncManager(
    private val prefs: SharedPreferences,
    private val assetStore: AssetStore,
    private val urlBuilder: SyncUrlBuilder,
    private val connectionManager: ConnectionManager,
    private val ioDispatcher: CoroutineDispatcher,
    // ponytail: injectable so tests avoid the Android MimeTypeMap stub (returns null under plain unit tests)
    private val mimeForExtension: (String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) },
    // 🆕 v2.28.0 (E2EE-Slice 4): Name bleibt content-adressiert, nur die Bytes werden verschlüsselt
    private val e2ee: () -> E2eeState = { E2eeState.Plain }
) {
    companion object {
        private const val TAG = "AssetSyncManager"
        private const val RETRY_COUNT = 2
        private const val RETRY_DELAY_MS = 500L
        private const val FALLBACK_MIME = "application/octet-stream"
    }

    fun ensureAssetsDirectoryExists(webdav: WebDavClient, serverUrl: String) {
        if (connectionManager.assetsDirEnsured) return
        try {
            val url = urlBuilder.getAssetsUrl(serverUrl)
            val dirExists = try {
                webdav.exists(url)
            } catch (e: IOException) {
                Logger.w(TAG, "⚠️ -assets/ exists() check failed: ${e.message}, trying list()")
                try {
                    webdav.list(url)
                    true
                } catch (_: IOException) {
                    false
                }
            }
            if (!dirExists) {
                // Ein anderes Gerät hat eben ausgeschaltet. Schon ein leerer Ordner gälte dort als alte Verschlüsselung.
                if (E2eeGate.markerGone(webdav, urlBuilder, serverUrl)) return
                webdav.createDirectory(url)
                Logger.d(TAG, "📁 Created -assets/ directory")
            }
            connectionManager.assetsDirEnsured = true
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to ensure -assets/ directory: ${e.message}")
        }
    }

    /**
     * 🆕 v2.14.0: [ensureAssetsDirectoryExists] + [listServerAssets] nur, wenn es überhaupt etwas
     * zu diffen gibt. Ohne lokale UND ohne referenzierte Assets kosten die beiden Requests nichts
     * als Zeit — `null` heißt „nicht gelistet, Assets-Zweig übersprungen".
     *
     * Trade-off (bewusst): der Remote-Orphan-Sweep läuft dann nur noch auf Geräten mit Assets.
     */
    fun listServerAssetsIfNeeded(
        webdav: WebDavClient,
        serverUrl: String,
        referenced: Set<String>
    ): Map<String, WebDavResource>? {
        if (referenced.isEmpty() && assetStore.listAssets().isEmpty()) {
            Logger.d(TAG, "⏭️ Assets skipped (no local assets, none referenced)")
            return null
        }
        ensureAssetsDirectoryExists(webdav, serverUrl)
        return listServerAssets(webdav, serverUrl)
    }

    /** Ein PROPFIND für alle drei Diffs (Upload, Download, GC) — siehe Plan-Vorgabe. */
    fun listServerAssets(webdav: WebDavClient, serverUrl: String): Map<String, WebDavResource> = try {
        webdav.list(urlBuilder.getAssetsUrl(serverUrl))
            .filterNot { it.isDirectory }
            .associateBy { it.name }
    } catch (e: Exception) {
        Logger.w(TAG, "⚠️ listServerAssets failed: ${e.message}")
        // 🆕 v2.14.0 Self-Heal: 404 heißt, das persistierte "-assets/ existiert"-Flag ist stale.
        if (e.isWebDavNotFound()) {
            connectionManager.assetsDirEnsured = false
            Logger.d(TAG, "🔄 assetsDirEnsured cleared (directory is gone)")
        }
        emptyMap()
    }

    /**
     * Lokal vorhandene, referenzierte Assets hochladen, die auf dem Server fehlen oder von denen dort nur der Rest eines
     * abgebrochenen Uploads liegt. Den ersetzt das PUT mit `If-Match`, falls ein anderes Gerät es gerade selbst hochlädt.
     */
    suspend fun uploadMissing(
        webdav: WebDavClient,
        serverUrl: String,
        referenced: Set<String>,
        serverAssets: Map<String, WebDavResource>
    ): AssetTransferCount {
        val toUpload = referenced.filter { name ->
            val onServer = serverAssets[name]
            assetStore.getAssetFile(name).exists() && (onServer == null || isCutOff(webdav, serverUrl, name, onServer))
        }
        if (toUpload.isEmpty()) return AssetTransferCount(0, 0)
        Logger.d(TAG, "🚀 Uploading ${toUpload.size} asset(s)")

        return transfer(toUpload) { name -> putWithRetry(webdav, serverUrl, name, replaces = serverAssets[name]?.etag) }
    }

    /**
     * 🆕 v2.28.0: Liegt auf dem Server nur ein Anfang unseres Bilds? Kostet ein GET, aber nur, wenn die Datei dort kürzer ist.
     * Im Zweifel `false`: Dann bleibt sie, wie sie ist.
     */
    // ponytail: GETs nacheinander, so viele Reste gibt es nicht.
    private fun isCutOff(webdav: WebDavClient, serverUrl: String, name: String, onServer: WebDavResource): Boolean {
        val file = assetStore.getAssetFile(name)
        if (onServer.contentLength !in 0 until e2ee().sealedSize(file.length())) return false
        return try {
            val own = file.readBytes()
            AssetStore.isIntact(name, own) &&
                webdav.get(urlBuilder.getAssetUrl(serverUrl, name)).use { it.readBytes() }.let { found ->
                    found.size.toLong() == onServer.contentLength && e2ee().isCutOff(found, own)
                }
        } catch (e: IOException) {
            Logger.w(TAG, "⚠️ Short asset $name not checked: ${e.message}")
            false
        }
    }

    /** 🆕 v2.28.0: Bis v2.27.0 blieb ein halb hochgeladenes Bild auf anderen Geräten für immer halb. */
    private fun isDamaged(name: String, onServer: WebDavResource): Boolean {
        val file = assetStore.getAssetFile(name)
        return e2ee().sealedSize(file.length()) < onServer.contentLength &&
            AssetStore.isHashName(name) &&
            !AssetStore.isIntact(name, file.readBytes())
    }

    /** Referenzierte Assets herunterladen, die lokal fehlen oder beschädigt sind, aber auf dem Server liegen. */
    suspend fun downloadMissing(
        webdav: WebDavClient,
        serverUrl: String,
        referenced: Set<String>,
        serverAssets: Map<String, WebDavResource>
    ): AssetTransferCount {
        val toDownload = referenced.filter { name ->
            val onServer = serverAssets[name]
            onServer != null && (!assetStore.getAssetFile(name).exists() || isDamaged(name, onServer))
        }
        if (toDownload.isEmpty()) return AssetTransferCount(0, 0)
        Logger.d(TAG, "🚀 Downloading ${toDownload.size} asset(s)")

        return transfer(toDownload) { name -> getWithRetry(webdav, serverUrl, name) }
    }

    /**
     * Mark-and-Sweep-GC. [allowRemoteSweep] muss der Aufrufer analog `ALL_DELETED_GUARD_THRESHOLD`
     * auf `false` setzen, wenn die Notizliste leer war oder die Download-Phase fehlschlug.
     *
     * [onlyHere]: Notizen, deren Bilder der Server nicht braucht. Lokal zählen sie weiter als benutzt.
     */
    suspend fun garbageCollect(
        webdav: WebDavClient,
        serverUrl: String,
        allNotes: List<Note>,
        serverAssets: Map<String, WebDavResource>,
        allowRemoteSweep: Boolean,
        onlyHere: (Note) -> Boolean = { false }
    ) {
        val referenced = AssetReferences.extractAllReferenced(allNotes)
        val synced = AssetReferences.extractAllReferenced(allNotes.filterNot(onlyHere))
        val localMtimes = assetStore.listAssets().associate { it.name to it.lastModified() }
        val serverMtimes = serverAssets.mapValues { (_, res) -> res.modified?.time }
        val targets = AssetGc.computeTargets(
            referenced = referenced,
            localMtimes = localMtimes,
            serverMtimes = serverMtimes,
            now = System.currentTimeMillis(),
            allowRemoteSweep = allowRemoteSweep,
            // Fehlt das Bild hier noch, ist die Datei auf dem Server die einzige.
            neededOnServer = referenced.filterTo(mutableSetOf()) { it in synced || it !in localMtimes }
        )

        targets.localToDelete.forEach { name ->
            if (assetStore.deleteAsset(name)) Logger.d(TAG, "🗑️ GC: deleted local orphan asset $name")
        }
        targets.remoteToDelete.forEach { name ->
            try {
                webdav.delete(urlBuilder.getAssetUrl(serverUrl, name))
                Logger.d(TAG, "🗑️ GC: deleted remote orphan asset $name")
            } catch (e: IOException) {
                Logger.w(TAG, "⚠️ GC: failed to delete remote asset $name: ${e.message}")
            }
        }
    }

    /** Zählt parallele Einzel-Transfers aus; `null` heißt Erfolg, sonst der letzte Fehler. */
    private suspend fun transfer(names: List<String>, action: suspend (String) -> Exception?): AssetTransferCount {
        val successCount = AtomicInteger(0)
        val lastError = AtomicReference<Exception?>(null)
        runParallel(names) { name ->
            val error = action(name)
            if (error == null) successCount.incrementAndGet() else lastError.set(error)
        }
        return AssetTransferCount(successCount.get(), names.size - successCount.get(), lastError.get())
    }

    private suspend fun runParallel(names: List<String>, action: suspend (String) -> Unit) {
        val maxParallel = prefs.getInt(
            Constants.KEY_MAX_PARALLEL_CONNECTIONS,
            Constants.DEFAULT_MAX_PARALLEL_CONNECTIONS
        ).coerceAtMost(Constants.MAX_PARALLEL_UPLOADS_CAP)
        val semaphore = Semaphore(maxParallel)
        coroutineScope {
            names.map { name ->
                async(ioDispatcher) {
                    semaphore.withPermit { action(name) }
                }
            }.awaitAll()
        }
    }

    /**
     * @param replaces ETag des Rests, den dieser Upload ersetzt, `null` = die Datei fehlt dort.
     * @return `null` bei Erfolg, sonst der Fehler des letzten Versuchs.
     */
    private suspend fun putWithRetry(webdav: WebDavClient, serverUrl: String, name: String, replaces: String?): Exception? {
        val file = assetStore.getAssetFile(name)
        val url = urlBuilder.getAssetUrl(serverUrl, name)
        val mime = mimeForExtension(file.extension) ?: FALLBACK_MIME
        val ifMatch = replaces?.takeUnless { connectionManager.preconditionsUnsupported }?.toIfMatchValue()
        var lastError: Exception? = null

        repeat(RETRY_COUNT + 1) { attempt ->
            try {
                webdav.put(url, e2ee().seal(E2eeCrypto.assetContext(name), file.readBytes()), mime, ifMatch)
                Logger.d(TAG, "📤 Uploaded asset: $name")
                return null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                Logger.w(TAG, "⚠️ Asset upload failed $name (attempt ${attempt + 1}): ${e.message}")
                if (attempt < RETRY_COUNT) delay(RETRY_DELAY_MS * (attempt + 1))
            }
        }
        Logger.e(TAG, "❌ Asset upload failed after retries: $name")
        return lastError
    }

    /** Binärer Download-Zwilling zu [dev.dettmer.simplenotes.sync.parallel.ParallelDownloader] —
     * dessen `readText()` würde Bilddaten korrumpieren.
     * 🆕 v2.28.0: Entschlüsselt **vor** dem Speichern. Sonst läge Ciphertext dauerhaft unter dem Namen im lokalen
     * Store, und kein Sync lüde das Bild je neu. Nicht entschlüsselbar oder gekürzt: nichts speichern, kein Retry. */
    private suspend fun getWithRetry(webdav: WebDavClient, serverUrl: String, name: String): Exception? {
        val url = urlBuilder.getAssetUrl(serverUrl, name)
        var lastError: Exception? = null

        repeat(RETRY_COUNT + 1) { attempt ->
            try {
                val bytes = e2ee().open(E2eeCrypto.assetContext(name), webdav.get(url).use { it.readBytes() })
                if (AssetStore.isHashName(name) && !AssetStore.isIntact(name, bytes)) {
                    Logger.e(TAG, "❌ Asset incomplete on the server, not saved: $name (${bytes.size} bytes)")
                    return IOException("Asset $name is incomplete on the server")
                }
                // Ein beschädigtes weicht erst jetzt, wo das heile da ist.
                if (assetStore.getAssetFile(name).length() != bytes.size.toLong()) assetStore.deleteAsset(name)
                assetStore.saveAssetAs(bytes, name)
                Logger.d(TAG, "📥 Downloaded asset: $name")
                return null
            } catch (e: CancellationException) {
                throw e
            } catch (e: E2eeException) {
                Logger.e(TAG, "❌ Asset not decryptable, not saved: $name")
                return e
            } catch (e: Exception) {
                lastError = e
                Logger.w(TAG, "⚠️ Asset download failed $name (attempt ${attempt + 1}): ${e.message}")
                if (attempt < RETRY_COUNT) delay(RETRY_DELAY_MS * (attempt + 1))
            }
        }
        Logger.e(TAG, "❌ Asset download failed after retries: $name")
        return lastError
    }
}

/** 🆕 v2.19.0: Ergebnis eines Asset-Transfers; [failed] = alle Retries erschöpft, [lastError] für den Grund. */
internal data class AssetTransferCount(val succeeded: Int, val failed: Int, val lastError: Exception? = null)
