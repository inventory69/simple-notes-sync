package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.E2eeMarker
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.WebDavSyncService.Companion.removeServerCaches
import dev.dettmer.simplenotes.sync.parallel.DownloadTask
import dev.dettmer.simplenotes.sync.parallel.DownloadTaskResult
import dev.dettmer.simplenotes.sync.parallel.ParallelDownloader
import dev.dettmer.simplenotes.sync.webdav.NotWebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.comparablePath
import dev.dettmer.simplenotes.sync.webdav.deleteIfPresent
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.requireWholeFile
import dev.dettmer.simplenotes.utils.AssetReferences
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

private const val TAG = "E2eeMigration"
private const val SNAPSHOT = "snapshot"
private const val LEDGER = "ledger"

/** Wie oft Kopieren und Prüfen in einem Lauf wechseln, wenn Quelle oder Gerät sich weiter ändern. Danach beim nächsten Sync. */
private const val MAX_ROUNDS = 3

internal enum class MigrationPhase { PREPARED, CLAIMED, SOURCE, SWITCHING, COPY, VERIFY, PUBLISH, DONE }

/**
 * [LEFTOVER]: `<sf>-e2ee/` oder `<sf>-e2ee-assets/` ohne Marker, Rest einer früheren Verschlüsselung. Ersetzen nur nach Rückfrage.
 * [MARKER]: Der Marker eines anderen Geräts. [MARKER_GONE]: Der eigene ist weg. [IMAGE]: Ein Bild fehlt hier und auf dem Server,
 * weiter geht es nach Rückfrage.
 * [ABORTED_ELSEWHERE]: Verworfen, das alte Ziel blieb unangetastet.
 */
internal enum class MigrationStop {
    PAUSED,
    ABORTED,
    ABORTED_ELSEWHERE,
    TARGET,
    MARKER,
    MARKER_GONE,
    OWNERSHIP,
    LEFTOVER,
    STORAGE,
    CONFLICT,
    SOURCE,
    IMAGE,
    NETWORK,

    /** Statt des Servers antwortet eine andere Seite, siehe [E2eeGate.isLoginPage]. */
    LOGIN_PAGE,
    FINISHED
}

/** [notes]: Titel der Notizen, deren Bild fehlt ([MigrationStop.IMAGE]). */
internal data class MigrationStatus(val phase: MigrationPhase?, val reason: MigrationStop, val notes: List<String> = emptyList())

/** Läuft ausschließlich unter WebDavSyncService.syncMutex. Kein normaler Sync vor dem Abschluss. */
@Suppress("TooManyFunctions", "LargeClass") // Eine Phase je Funktion, die Reihenfolge liest sich besser in einer Klasse.
internal class E2eeMigration(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val dav: WebDavClient,
    /** Normaler Download aus `<sf>/` mit gesperrter Löscherkennung, für den letzten Abgleich vor dem Umschalten. */
    private val downloadSource: suspend () -> DownloadResult = { error("No source download") }
) {
    private val urls = SyncUrlBuilder(prefs)
    private val keys = E2eeKeyStore(context)
    private val folders = FolderStore(context)
    private val source by lazy { MigrationSource(context, prefs, storage, dav) }
    private val server = urls.getServerUrl().orEmpty()
    private val folder = urls.folderName()
    private val markerUrl = urls.getE2eeMarkerUrl(server)
    private val destination = urls.encryptedNotesUrl(server)
    private val assets = urls.encryptedAssetsUrl(server)
    private var phase: MigrationPhase? = null
    private var reason = MigrationStop.TARGET

    suspend fun run(
        passphrase: String?,
        recovery: String?,
        replaceLeftover: Boolean = false,
        skipMissingImages: Boolean = false
    ): MigrationStatus = guarded {
        execute(passphrase, recovery, replaceLeftover, skipMissingImages)
        MigrationStatus(phase, if (phase == MigrationPhase.DONE) MigrationStop.FINISHED else MigrationStop.PAUSED)
    }

    /**
     * Vor SWITCHING, danach liegen schon verschlüsselte Daten auf dem Server. Räumt ausschließlich nachweislich
     * eigene Serverreste, erst danach Auftrag und Schlüssel lokal. Jeder Schritt ist wiederholbar.
     *
     * Ist der eigene Marker weg oder ein anderes Ziel eingestellt, geht es immer und nur lokal ([discard]).
     */
    suspend fun abort(): MigrationStatus = guarded { MigrationStatus(null, cancel()) }

    private suspend fun guarded(block: suspend () -> MigrationStatus): MigrationStatus = coroutineScope {
        // Die WebDAV-Aufrufe blockieren. Auch beim Abbruch unter dem Mutex laufende Calls beenden.
        val observer = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!this@coroutineScope.isActive) dav.cancelRequests()
            }
        }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: WebDavException) {
            stopped(e, reason)
        } catch (e: NotWebDavException) {
            stopped(e, reason)
        } catch (e: IOException) {
            stopped(e, MigrationStop.NETWORK)
        } catch (e: MissingImageException) {
            stopped(e, MigrationStop.IMAGE).copy(notes = e.notes)
        } catch (e: Exception) {
            stopped(e, reason)
        } finally {
            observer.cancel()
        }
    }

    private suspend fun execute(passphrase: String?, recovery: String?, replaceLeftover: Boolean, skipMissingImages: Boolean) {
        val user = checkNotNull(CredentialStore.getUsername(context))
        check(user.isNotEmpty() && server.isNotBlank() && folder.matches(Regex("[a-zA-Z0-9_-]+")))
        val base = URI(server)
        check(base.host != null && base.userInfo == null && base.query == null && base.fragment == null)
        val resuming = keys.migrating
        val job = if (resuming) {
            loadJob()
        } else {
            check(!urls.e2eeLayout && !SyncTarget.hasChanged(context, prefs))
            check(!keys.hasTarget(server, folder))
            prepare(user, checkNotNull(passphrase), checkNotNull(recovery), replaceLeftover, skipMissingImages)
        }
        resume(job, user, resuming)
    }

    private suspend fun stopped(error: Exception, stop: MigrationStop): MigrationStatus {
        currentCoroutineContext().ensureActive()
        // Ohne Phase: noch vor dem gespeicherten Auftrag, bei den Vorprüfungen oder beim Lesen des Auftrags.
        Logger.e(TAG, "Stopped at ${phase ?: "preflight"} ($stop): ${error.message}", error)
        // Ziel und Speicher sind lokale Gründe. Ein falsches Ziel darf gar keine Anfrage bekommen.
        val local = stop == MigrationStop.TARGET || stop == MigrationStop.STORAGE
        val loginPage = !local && E2eeGate.isLoginPage(dav, urls.plainNotesUrl(server), error)
        return MigrationStatus(phase, if (loginPage) MigrationStop.LOGIN_PAGE else stop)
    }

    private fun loadJob(): JsonObject {
        reason = MigrationStop.STORAGE
        return strictJson.fromJson(keys.readMigration(), JsonObject::class.java)
    }

    /**
     * Ziel und Phase des Auftrags. Ohne gesicherten Quellstand sind SWITCHING und alle Folgephasen unzulässig. Bis SOURCE gilt
     * das Klartextziel, ab COPY nur das verschlüsselte. SWITCHING stellt beides in einem Schreibvorgang um.
     */
    private fun bind(job: JsonObject, user: String) {
        val current = MigrationPhase.valueOf(job["phase"].asString)
        phase = current
        reason = MigrationStop.TARGET
        check(isTargetOf(job, user))
        reason = MigrationStop.STORAGE
        check(current != MigrationPhase.DONE && !SyncTarget.hasChanged(context, prefs))
        check(current < MigrationPhase.SWITCHING || job[SNAPSHOT]?.isJsonObject == true)
        check(current < MigrationPhase.PUBLISH || job[LEDGER]?.isJsonPrimitive == true)
        when {
            current < MigrationPhase.SWITCHING -> check(!urls.e2eeLayout)
            current > MigrationPhase.SWITCHING -> check(urls.e2eeLayout)
        }
    }

    private fun isTargetOf(job: JsonObject, user: String?) =
        job["server"].asString == server.trimEnd('/') && job["folder"].asString == folder && job["user"].asString == user

    /** Ein abgebrochener PUT kann nur den Anfang hinterlassen, etwa bei hacdias v6. */
    private fun JsonObject.owns(remote: String) = this["marker"].asString.startsWith(remote)

    /** Der Marker eines anderen Geräts. Eine Fehlerseite mit Status 200 ist keiner. */
    private fun JsonObject.isForeign(remote: String?) =
        remote != null && !owns(remote) && E2eeGate.classify(HTTP_OK, remote) == E2eeGate.Probe.ACTIVE

    private suspend fun cancel(): MigrationStop {
        val job = loadJob()
        val user = checkNotNull(CredentialStore.getUsername(context))
        val current = MigrationPhase.valueOf(job["phase"].asString)
        phase = current
        // In PREPARED ist kein Besitz belegt. Ein vorhandener Zielordner kann einem anderen Gerät gehören.
        if (current == MigrationPhase.PREPARED || !isTargetOf(job, user)) {
            discard(job)
            return if (current == MigrationPhase.PREPARED) MigrationStop.ABORTED else MigrationStop.ABORTED_ELSEWHERE
        }
        reason = MigrationStop.MARKER
        val remote = readMarker()
        when {
            job.isForeign(remote) -> Unit
            remote == null && current > MigrationPhase.SOURCE -> if (!publishConfirmed(job)) {
                Logger.w(TAG, "Deletions confirmed during the migration were not published")
            }
            else -> {
                bind(job, user)
                check(current <= MigrationPhase.SOURCE)
                reason = MigrationStop.MARKER
                check(remote == null || job.owns(remote))
                removeOwnTraces(job, remote)
            }
        }
        discard(job)
        return MigrationStop.ABORTED
    }

    private suspend fun removeOwnTraces(job: JsonObject, remote: String?) {
        reason = MigrationStop.OWNERSHIP
        check(dav.listOrNull(assets) == null)
        val entries = dav.listOrNull(destination)?.filterNot { it.isSelf(destination) }
        val own = listOfNotNull(remote?.let { comparablePath(URI(markerUrl).path) })
        check(entries == null || entries.map { comparablePath(it.path) } == own)
        reason = MigrationStop.SOURCE
        check(publishConfirmed(job))
        reason = MigrationStop.OWNERSHIP
        // Nur eigene Dateien darin: Ordner samt Marker in einem Request.
        if (entries != null) dav.deleteIfPresent(destination)
    }

    /** Bestätigte Löschungen dorthin, wo der normale Sync sie veröffentlicht hätte, solange der Marker noch sperrt. */
    private suspend fun publishConfirmed(job: JsonObject): Boolean {
        val confirmed = confirmed(job).deletedNotes
        if (confirmed.isEmpty()) return true
        val url = urls.plainNotesUrl(server) + DeletionSyncManager.DELETIONS_FILE_NAME
        return DeletionSyncManager(urls).appendAllAndUpload(dav, url, confirmed).confirmed
    }

    /**
     * Nur lokal: Auftrag und Schlüssel weg, zurück zum Klartext, der auf dem Server nie weg war. Nach SWITCHING sind alle
     * Notizen PENDING und ohne ETag. Ohne Vergleich überschriebe der nächste Sync, was andere Geräte seitdem im Klartext
     * geändert haben, deshalb gilt wieder der Stand vom letzten Abgleich.
     * ponytail: Was nur dort geändert wurde, wird so zum Konflikt, denn PENDING sagt nicht mehr, ob hier jemand
     * bearbeitet hat. Sonst müsste SWITCHING sich je Notiz den alten Status merken.
     */
    private suspend fun discard(job: JsonObject) {
        reason = MigrationStop.STORAGE
        if (checkNotNull(phase) >= MigrationPhase.SWITCHING) {
            val cache = ETagCache(prefs)
            val versions = job[SNAPSHOT].asJsonObject.entrySet()
                .associate { (path, version) -> path.substringAfterLast('/').removeSuffix(".json") to version.asString }
            val open = storage.loadAllNotes(forceReload = true)
                .filter { it.syncStatus == SyncStatus.PENDING && cache.getJsonETag(it.id) == null && it.id in versions }
            cache.batchUpdate(open.associate { ETagCache.jsonETagKey(it.id) to versions.getValue(it.id) })
            check(prefs.edit().remove(Constants.KEY_E2EE_LAYOUT_MARKER).commit())
        }
        keys.discardMigration()
    }

    /** Hat ein anderes Gerät den Ordner übernommen, ist der Auftrag hinfällig. Danach fragt die App nach dessen Passphrase. */
    private suspend fun yieldTo(remote: String?, job: JsonObject) {
        if (!job.isForeign(remote)) return
        discard(job)
        phase = null
        reason = MigrationStop.MARKER
        error("Another device encrypted this folder")
    }

    private suspend fun prepare(
        user: String,
        passphrase: String,
        recovery: String,
        replaceLeftover: Boolean,
        skipMissingImages: Boolean
    ): JsonObject {
        reason = MigrationStop.MARKER
        check(readMarker() == null)
        // Ohne Marker und ohne Auftrag gehört ein Zielordner niemandem mehr, etwa nach dem Ausschalten über „Marker fehlt“.
        // Er hält Daten unter einem alten Schlüssel, deshalb nur nach Bestätigung.
        checkFree(MigrationStop.LEFTOVER, replace = replaceLeftover)
        checkSource(skipMissingImages)
        currentCoroutineContext().ensureActive()
        reason = MigrationStop.STORAGE
        val master = E2eeCrypto.randomBytes(E2eeCrypto.KEY_BYTES)
        val job = JsonObject().apply {
            addProperty("server", server.trimEnd('/'))
            addProperty("folder", folder)
            addProperty("user", user)
            addProperty("marker", E2eeMarker.create(master, passphrase, recovery))
            addProperty("phase", MigrationPhase.PREPARED.name)
        }
        currentCoroutineContext().ensureActive()
        keys.prepare(master, server, folder, job.toString())
        return job
    }

    private suspend fun resume(job: JsonObject, user: String, resuming: Boolean) {
        Logger.i(TAG, "${if (resuming) "Resuming" else "Starting"} at $phase")
        bind(job, user)
        val master = checkNotNull(keys.load(server, folder))
        val marker = job["marker"].asString
        E2eeMarker.parse(marker).verify(master)
        currentCoroutineContext().ensureActive()
        // commit() kann den sichtbaren Stand auch bei false geändert haben. Neu verschlüsseln
        // erzwingt einen echten Schreibvorgang, bevor dieser Prozess wieder aufs Netz darf.
        if (resuming) keys.checkpoint(job.toString())
        reason = MigrationStop.MARKER
        val found = readMarker()
        yieldTo(found, job)
        val remote = claim(job, found, resuming)
        yieldTo(remote, job)
        reason = if (remote == null) MigrationStop.MARKER_GONE else MigrationStop.MARKER
        check(remote == marker)
        E2eeMarker.parse(remote).verify(master)
        if (phase == MigrationPhase.CLAIMED) advance(job, MigrationPhase.SOURCE)
        if (phase == MigrationPhase.SOURCE) finishSource(job)
        if (phase == MigrationPhase.SWITCHING) switchLayout(job)
        val state = E2eeState.Unlocked(master)
        if (phase == MigrationPhase.COPY || phase == MigrationPhase.VERIFY) transfer(job, state)
        if (phase == MigrationPhase.PUBLISH) publish(job, state)
    }

    /** Zielordner anlegen und den Marker schreiben, soweit das noch aussteht. @return Marker, wie er danach auf dem Server liegt. */
    private suspend fun claim(job: JsonObject, found: String?, resuming: Boolean): String? {
        val initial = phase
        val marker = job["marker"].asString
        var remote = found
        if (phase == MigrationPhase.CLAIMED && remote != null && remote != marker && job.owns(remote)) {
            reason = MigrationStop.NETWORK
            dropBroken(markerUrl)
            remote = null
        }
        if (phase == MigrationPhase.PREPARED) {
            check(remote == null)
            checkFree()
            if (resuming) checkSource()
            reason = MigrationStop.OWNERSHIP
            currentCoroutineContext().ensureActive()
            check(dav.createDirectory(destination))
            advance(job, MigrationPhase.CLAIMED)
            reason = MigrationStop.MARKER
            remote = readMarker()
        }
        if (phase == MigrationPhase.CLAIMED && remote == null) {
            if (initial == MigrationPhase.CLAIMED) checkSource()
            reason = MigrationStop.OWNERSHIP
            check(dav.listOrNull(assets) == null)
            check(dav.list(destination).single().isSelf(destination))
            reason = MigrationStop.MARKER
            check(readMarker() == null)
            currentCoroutineContext().ensureActive()
            // Nach einem abgerissenen PUT sperrt Nextcloud die Datei etwa zwei Minuten (423).
            reason = MigrationStop.NETWORK
            dav.put(markerUrl, marker.toByteArray(), "application/json", createOnly = true)
            currentCoroutineContext().ensureActive()
            remote = readMarker()
        }
        return remote
    }

    /** Letzter Abgleich mit `<sf>/`: erst merken, was dort liegt, dann herunterladen wie der normale Sync. */
    private suspend fun finishSource(job: JsonObject) {
        reason = MigrationStop.SOURCE
        if (!source.process(job)) conflict("Deletion requires reconciliation")
        job.add(SNAPSHOT, source.snapshot())
        currentCoroutineContext().ensureActive()
        val result = downloadSource()
        // Ein verpasster Download hieße: Die neuere Fassung eines anderen Geräts fehlte im Ziel.
        check(!result.downloadFailed && !result.deletionDetectionSkipped && result.failedCount == 0)
        // Bis hier lässt sich ein Konflikt mit dem normalen Sync lösen, nach einem Abbruch.
        if (storage.loadAllNotes(forceReload = true).any { it.syncStatus == SyncStatus.CONFLICT }) conflict("Conflict in the source")
        advance(job, MigrationPhase.SWITCHING)
    }

    /**
     * Rein lokal und bis zum Commit wiederholbar. Aufträge der alten URL ein letztes Mal, dann die zu übertragenden Notizen
     * auf PENDING. Caches, Layout-Flag und Ziel in einem Schreibvorgang. Die Löschhistorie bleibt.
     */
    private suspend fun switchLayout(job: JsonObject) {
        if (!urls.e2eeLayout) {
            reason = MigrationStop.SOURCE
            // ponytail: Ein Löschauftrag zwischen hier und dem Commit bleibt an der alten URL, die Kopie im Klartextordner.
            if (!source.process(job)) conflict("Deletion requires reconciliation")
            reason = MigrationStop.STORAGE
            for (note in transferable().filter { it.syncStatus == SyncStatus.SYNCED }) {
                storage.updateNote(note.id) { onDisk ->
                    onDisk.copy(syncStatus = SyncStatus.PENDING).takeIf { onDisk.syncStatus == SyncStatus.SYNCED }
                }
            }
            currentCoroutineContext().ensureActive()
            val editor = prefs.edit().apply { removeServerCaches(prefs) }
                .putString(Constants.KEY_E2EE_LAYOUT_MARKER, markerUrl)
                .putString(Constants.KEY_SYNC_STATE_TARGET, SyncTarget.of(context, destination))
            check(editor.commit() && urls.e2eeLayout)
        }
        advance(job, MigrationPhase.COPY)
    }

    /** Kopieren, bis die Prüfung ohne Rest durchgeht. Hält eine Änderung an, geht es beim nächsten Sync weiter. */
    private suspend fun transfer(job: JsonObject, state: E2eeState) {
        repeat(MAX_ROUNDS) {
            if (phase == MigrationPhase.COPY) {
                copy(job, state)
                advance(job, MigrationPhase.VERIFY)
            }
            if (verify(job, state)) {
                reason = MigrationStop.SOURCE
                // Einmal festgelegt, gleich über alle Wiederholungen.
                val deletions = source.metadata(confirmed(job)).deletions
                // Was ins Ziel kopiert ist, lebt. Wie der Desktop.
                transferable().forEach { deletions.removeDeletion(it.id) }
                job.addProperty(LEDGER, deletions.toJson())
                advance(job, MigrationPhase.PUBLISH)
                return
            }
            advance(job, MigrationPhase.COPY)
        }
        Logger.w(TAG, "Notes keep changing, continuing with the next sync")
    }

    /** Lokale Notizen fürs Ziel wie beim regulären Upload: ohne nur lokale Ordner, vom Server gelöschte und Konflikte. */
    private suspend fun transferable(): List<Note> = storage.loadAllNotes(forceReload = true).filter {
        it.syncStatus != SyncStatus.DELETED_ON_SERVER && it.syncStatus != SyncStatus.CONFLICT && !folders.isLocalOnly(it.folderName)
    }

    private fun confirmed(job: JsonObject) = job["confirmed"]?.let(DeletionSyncManager::parseLedger) ?: DeletionTracker()

    /**
     * Bilder vor den Notizen, die auf sie zeigen, zuletzt `folders.json`. Nur dieses Gerät hat den Schlüssel, also gehört alles im
     * Ziel ihm: Überschreiben ohne Vorbedingung ist sicher. Übersprungen wird nur, was die Prüfung schon bestätigt hat.
     */
    private suspend fun copy(job: JsonObject, state: E2eeState) {
        reason = MigrationStop.NETWORK
        if (dav.listOrNull(assets) == null) dav.createDirectory(assets)
        val notes = transferable()
        val hidden = source.hiddenCopies(notes.mapTo(mutableSetOf()) { it.id })
        val present = dav.list(assets).filterNot { it.isDirectory }.mapTo(mutableSetOf()) { it.name }
        parallel((AssetReferences.extractAllReferenced(notes + hidden) - present).toList()) { name ->
            val bytes = assetBytes(name)
            if (bytes == null) {
                // Schon vorher verloren. Hat es ein anderes Gerät noch, lädt es das nach dem Beitritt hoch.
                Logger.w(TAG, "Image $name is missing here and on the server, continuing without it")
                return@parallel
            }
            dav.put(urls.getAssetUrl(server, name), state.seal(E2eeCrypto.assetContext(name), bytes), "application/octet-stream")
        }
        val cache = ETagCache(prefs)
        val due = notes.filter {
            cache.getJsonETag(it.id) == null || prefs.getString(ETagCache.contentHashKey(it.id), null) != it.contentHash()
        }
        parallel(due + hidden) { note ->
            val json = note.copy(syncStatus = SyncStatus.SYNCED).toJson().toByteArray()
            dav.put("$destination${note.id}.json", state.seal(E2eeCrypto.noteContext(note.id), json), "application/json")
        }
        val folderList = Gson().toJson(source.metadata(confirmed(job)).folders).toByteArray()
        dav.put(destination + FolderSyncManager.FOLDERS_FILE_NAME, state.seal(E2eeCrypto.FOLDERS, folderList), "application/json")
    }

    /** Fehlt das Bild hier, kommt es aus `<sf>-assets/`. `null`: Es fehlt auch dort, auch in der Liste des Servers. */
    private fun assetBytes(name: String): ByteArray? {
        val local = AssetStore(context).getAssetFile(name)
        if (local.isFile) return local.readBytes()
        val url = urls.plainAssetsUrl(server) + name
        return try {
            // Eine Fehlerseite verschlüsselte sich klaglos mit und ersetzte das Bild, sobald der Klartext entfernt ist.
            dav.get(url).use { it.readBytes() }.also { if (!AssetStore.isIntact(name, it)) dav.requireWholeFile(url, it.size) }
        } catch (e: WebDavException) {
            if (!e.isWebDavNotFound() || dav.listOrNull(urls.plainAssetsUrl(server)).orEmpty().any { it.name == name }) throw e
            null
        }
    }

    private suspend fun <T> parallel(items: List<T>, action: (T) -> Unit) = coroutineScope {
        for (chunk in items.chunked(ParallelDownloader.DEFAULT_MAX_PARALLEL)) {
            currentCoroutineContext().ensureActive()
            chunk.map { launch(Dispatchers.IO) { action(it) } }.joinAll()
        }
    }

    /**
     * Frisch gelistet, jede Datei zurückgelesen und entschlüsselt. Jede lesbare Fassung stammt von diesem Gerät, sie wird der
     * gemeinsame Stand (ETag, Hashes). SYNCED nur, wo die lokale Notiz noch genau ihr entspricht. Wer inzwischen bearbeitet
     * hat, bleibt PENDING für den ersten regulären Sync.
     *
     * @return true: Ziel vollständig, Quelle unverändert.
     */
    private suspend fun verify(job: JsonObject, state: E2eeState): Boolean {
        reason = MigrationStop.OWNERSHIP
        val listed = dav.list(destination).filterNot { it.isSelf(destination) }
        val files = listed.filterNot { it.name == MARKER_NAME || it.name == FolderSyncManager.FOLDERS_FILE_NAME }
        check(
            files.all { !it.isDirectory && it.name.endsWith(".json") && NoteDownloader.UUID_REGEX.matches(it.name.removeSuffix(".json")) }
        ) { "Foreign file in the target" }
        val remote = readNotes(files, state)
        val notes = transferable()
        val hidden = source.hiddenCopies(notes.mapTo(mutableSetOf()) { it.id })
        var complete = hidden.all { remote[it.id]?.first?.contentHash() == it.contentHash() }
        val updates = mutableMapOf<String, String?>()
        for (note in notes) {
            val (copy, etag) = remote[note.id] ?: (null to null)
            if (copy == null) {
                updates[ETagCache.jsonETagKey(note.id)] = null
                complete = false
                continue
            }
            updates[ETagCache.jsonETagKey(note.id)] = etag
            updates[ETagCache.contentHashKey(note.id)] = copy.contentHash()
            updates[ETagCache.baseHashKey(note.id)] = copy.textHash()
            if (note.syncStatus != SyncStatus.SYNCED && note.contentHash() == copy.contentHash()) {
                storage.updateNote(note.id) { onDisk -> onDisk.copy(syncStatus = SyncStatus.SYNCED).takeIf { onDisk == note } }
            }
        }
        ETagCache(prefs).batchUpdate(updates)
        val assetsComplete = verifyAssets(AssetReferences.extractAllReferenced(notes + hidden), state)
        if (!assetsComplete) complete = false
        reason = MigrationStop.OWNERSHIP
        val written = try {
            dav.readMetadata(destination + FolderSyncManager.FOLDERS_FILE_NAME, state, E2eeCrypto.FOLDERS)?.folderEntries()
        } catch (e: E2eeException) {
            Logger.w(TAG, "folders.json is unreadable, it is uploaded again: ${e.message}")
            null
        }
        reason = MigrationStop.SOURCE
        if (written?.toSet() != source.metadata(confirmed(job)).folders.toSet()) complete = false
        if (source.adoptLate(job[SNAPSHOT].asJsonObject)) complete = false
        return complete
    }

    /**
     * Notiz und ETag je ID. Nur dieses Gerät hat den Schlüssel: Was sich nicht entschlüsseln lässt, ist beschädigt (gekürzt,
     * vertauscht) und wird entfernt, das Kopieren schreibt es neu. Entschlüsselt, aber ungültig: anhalten.
     */
    private suspend fun readNotes(files: List<WebDavResource>, state: E2eeState): Map<String, Pair<Note, String?>> {
        val tasks = files.map { DownloadTask(it.name.removeSuffix(".json"), destination + it.name, it, it.etag, it.modified?.time ?: 0L) }
        val downloader = ParallelDownloader(dav, retryCount = 0) { id, bytes ->
            state.open(E2eeCrypto.noteContext(id), bytes).decodeToString(throwOnInvalidSequence = true)
        }
        val notes = mutableMapOf<String, Pair<Note, String?>>()
        for (batch in tasks.chunked(ParallelDownloader.DEFAULT_MAX_PARALLEL)) {
            for (result in downloader.downloadAll(batch)) {
                if (result is DownloadTaskResult.Failure && result.error is E2eeException) {
                    dropBroken("$destination${result.noteId}.json")
                    continue
                }
                if (result is DownloadTaskResult.Failure) throw result.error
                check(result is DownloadTaskResult.Success)
                notes[result.noteId] = MigrationSource.checkedNote(result.content, result.noteId) to result.etag
            }
        }
        return notes
    }

    /**
     * Jedes Bild aus [needed] entschlüsselt sich und gleicht dem lokalen, falls es hier liegt. Fehlen darf nur eins, das es
     * auch im Klartext nicht gibt.
     */
    private suspend fun verifyAssets(needed: Set<String>, state: E2eeState): Boolean {
        reason = MigrationStop.NETWORK
        val present = dav.list(assets).filterNot { it.isDirectory }.mapTo(mutableSetOf()) { it.name }
        val store = AssetStore(context)
        for (name in needed.intersect(present)) {
            currentCoroutineContext().ensureActive()
            val url = urls.getAssetUrl(server, name)
            val bytes = try {
                state.open(E2eeCrypto.assetContext(name), dav.get(url).use { it.readBytes() })
            } catch (_: E2eeException) {
                dropBroken(url)
                present.remove(name)
                continue
            }
            val local = store.getAssetFile(name)
            reason = MigrationStop.OWNERSHIP
            check(!local.isFile || local.readBytes().contentEquals(bytes))
            reason = MigrationStop.NETWORK
        }
        return (needed - present).all { assetBytes(it) == null }
    }

    private fun dropBroken(url: String) {
        Logger.w(TAG, "Removing an unreadable file from the target, it is uploaded again")
        dav.deleteIfPresent(url)
    }

    /**
     * `deletions.json` als letzte Datei. Erst eine gültige Liste lässt weitere Geräte beitreten (4C). Ein zweites Gerät
     * darf sie danach erweitern. Dann wird nicht überschrieben, es zählt nur, dass die eigenen Einträge drinstehen.
     * Eine unlesbare ist nur halb angekommen, mit ihr konnte niemand beitreten.
     */
    private suspend fun publish(job: JsonObject, state: E2eeState) {
        val text = job[LEDGER].asString
        val url = destination + DeletionSyncManager.DELETIONS_FILE_NAME
        reason = MigrationStop.NETWORK
        val broken = try {
            if (readLedger(url, state) == null) false else null
        } catch (_: E2eeException) {
            true
        }
        if (broken != null) {
            reason = MigrationStop.MARKER
            check(readMarker() == job["marker"].asString)
            reason = MigrationStop.NETWORK
            currentCoroutineContext().ensureActive()
            if (broken) dropBroken(url)
            dav.put(url, state.seal(E2eeCrypto.DELETIONS, text.toByteArray()), "application/json", createOnly = true)
        }
        reason = MigrationStop.OWNERSHIP
        val published = checkNotNull(readLedger(url, state)).deletedNotes
        val cutoff = System.currentTimeMillis() - Constants.TRASH_RETENTION_MS
        val expected = DeletionSyncManager.parseLedger(strictJson.fromJson(text, JsonElement::class.java)).deletedNotes
        // Ein beigetretenes Gerät darf schon streichen: Abgelaufenes und Notizen, die es wieder hochgeladen hat.
        val missing = expected.filter { it.deletedAt > cutoff }.map { "${it.id}.json" } - published.map { "${it.id}.json" }.toSet()
        if (missing.isNotEmpty()) {
            reason = MigrationStop.NETWORK
            val alive = dav.list(destination).map { it.name }
            reason = MigrationStop.OWNERSHIP
            check(alive.containsAll(missing))
        }
        reason = MigrationStop.STORAGE
        currentCoroutineContext().ensureActive()
        keys.finishMigration()
        phase = MigrationPhase.DONE
        Logger.i(TAG, "Migration finished")
    }

    private fun readLedger(url: String, state: E2eeState): DeletionTracker? =
        dav.readMetadata(url, state, E2eeCrypto.DELETIONS)?.let(DeletionSyncManager::parseLedger)

    private fun conflict(why: String): Nothing {
        reason = MigrationStop.CONFLICT
        error(why)
    }

    private suspend fun advance(job: JsonObject, next: MigrationPhase) {
        currentCoroutineContext().ensureActive()
        reason = MigrationStop.STORAGE
        job.addProperty("phase", next.name)
        keys.checkpoint(job.toString())
        phase = next
        Logger.i(TAG, "Phase $next")
    }

    private suspend fun readMarker(): String? = try {
        currentCoroutineContext().ensureActive()
        dav.get(markerUrl).use {
            val text = E2eeGate.readPrefix(it)
            check(it.read() == -1)
            text
        }
    } catch (e: WebDavException) {
        // Gesperrt oder überlastet ist kein fremder Marker.
        if (!e.isWebDavNotFound()) {
            reason = MigrationStop.NETWORK
            throw e
        }
        null
    }

    private suspend fun checkFree(stop: MigrationStop = MigrationStop.OWNERSHIP, replace: Boolean = false) {
        currentCoroutineContext().ensureActive()
        reason = stop
        if (replace) listOf(assets, destination).forEach(dav::deleteIfPresent)
        check(dav.listOrNull(destination) == null && dav.listOrNull(assets) == null)
    }

    private fun WebDavResource.isSelf(url: String) = isDirectory && comparablePath(path) == comparablePath(URI(url).path)

    /** Gefragt wird nur vor dem Auftrag. Danach hält ein verlorenes Bild nie mehr an, wie im Desktop. */
    private suspend fun checkSource(skipMissingImages: Boolean = true) {
        reason = MigrationStop.SOURCE
        if (!source.preflight(skipMissingImages)) conflict("Unresolved conflict")
    }

    private companion object {
        const val MARKER_NAME = "e2ee.json"
        const val HTTP_OK = 200
    }
}
