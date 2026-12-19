package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.JsonObject
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.E2eeMarker
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.comparablePath
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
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
import kotlinx.coroutines.launch

private const val TAG = "E2eeMigration"

internal enum class MigrationPhase { PREPARED, CLAIMED, SOURCE, SWITCHING, COPY, VERIFY, PUBLISH, DONE }

internal enum class MigrationStop { PAUSED, ABORTED, TARGET, MARKER, OWNERSHIP, STORAGE, CONFLICT, SOURCE, NETWORK }

internal data class MigrationStatus(val phase: MigrationPhase?, val reason: MigrationStop)

/** Läuft ausschließlich unter WebDavSyncService.syncMutex. Kein normaler Sync vor dem Abschluss. */
internal class E2eeMigration(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val dav: WebDavClient
) {
    private val urls = SyncUrlBuilder(prefs)
    private val keys = E2eeKeyStore(context)
    private val source by lazy { MigrationSource(context, prefs, storage, dav) }
    private val server = urls.getServerUrl().orEmpty()
    private val folder = urls.folderName()
    private val markerUrl = urls.getE2eeMarkerUrl(server)
    private val destination = urls.encryptedNotesUrl(server)
    private val assets = urls.encryptedAssetsUrl(server)
    private var phase: MigrationPhase? = null
    private var reason = MigrationStop.TARGET

    suspend fun run(passphrase: String?, recovery: String?): MigrationStatus = guarded {
        execute(passphrase, recovery)
        MigrationStatus(phase, MigrationStop.PAUSED)
    }

    /**
     * Nur vor SWITCHING, danach liegen schon verschlüsselte Daten auf dem Server. Räumt ausschließlich nachweislich
     * eigene Serverreste, erst danach Auftrag und Schlüssel lokal. Jeder Schritt ist wiederholbar.
     */
    suspend fun abort(): MigrationStatus = guarded {
        cancel()
        MigrationStatus(null, MigrationStop.ABORTED)
    }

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
        } catch (e: IOException) {
            stopped(e, MigrationStop.NETWORK)
        } catch (e: Exception) {
            stopped(e, reason)
        } finally {
            observer.cancel()
        }
    }

    private suspend fun execute(passphrase: String?, recovery: String?) {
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
            prepare(user, checkNotNull(passphrase), checkNotNull(recovery))
        }
        resume(job, user, resuming)
    }

    private suspend fun stopped(error: Exception, stop: MigrationStop): MigrationStatus {
        currentCoroutineContext().ensureActive()
        Logger.w(TAG, "Stopped at $phase ($stop, ${error.javaClass.simpleName})")
        return MigrationStatus(phase, stop)
    }

    private fun loadJob(): JsonObject {
        reason = MigrationStop.STORAGE
        return strictJson.fromJson(keys.readMigration(), JsonObject::class.java)
    }

    /** Ziel und Phase des Auftrags. Ohne gesicherten Quellstand sind SWITCHING und alle Folgephasen unzulässig. */
    private fun bind(job: JsonObject, user: String) {
        phase = MigrationPhase.valueOf(job["phase"].asString)
        reason = MigrationStop.TARGET
        check(job["server"].asString == server.trimEnd('/') && job["folder"].asString == folder && job["user"].asString == user)
        reason = MigrationStop.STORAGE
        check(phase == MigrationPhase.PREPARED || phase == MigrationPhase.CLAIMED || phase == MigrationPhase.SOURCE)
        check(!urls.e2eeLayout && !SyncTarget.hasChanged(context, prefs))
    }

    private suspend fun cancel() {
        val job = loadJob()
        bind(job, checkNotNull(CredentialStore.getUsername(context)))
        // In PREPARED ist kein Besitz belegt. Ein vorhandener Zielordner kann einem anderen Gerät gehören.
        if (phase != MigrationPhase.PREPARED) {
            reason = MigrationStop.MARKER
            val remote = readMarker()
            check(remote == null || remote == job["marker"].asString)
            reason = MigrationStop.OWNERSHIP
            check(dav.listOrNull(assets) == null)
            val entries = dav.listOrNull(destination)?.filterNot { it.isSelf(destination) }
            val own = listOfNotNull(remote?.let { comparablePath(URI(markerUrl).path) })
            check(entries == null || entries.map { comparablePath(it.path) } == own)
            // Bestätigte Löschungen dorthin, wo der normale Sync sie veröffentlicht hätte, solange der Marker noch sperrt.
            val confirmed = job["confirmed"]?.let(DeletionSyncManager::parseLedger)?.deletedNotes.orEmpty()
            if (confirmed.isNotEmpty()) {
                reason = MigrationStop.SOURCE
                val ledger = DeletionSyncManager(urls)
                check(ledger.appendAllAndUpload(dav, ledger.deletionsFileUrl(server), confirmed).confirmed)
            }
            reason = MigrationStop.OWNERSHIP
            // Nur eigene Dateien darin: Ordner samt Marker in einem Request.
            if (entries != null) deleteIfPresent(destination)
        }
        reason = MigrationStop.STORAGE
        keys.discardMigration()
    }

    private fun deleteIfPresent(url: String) {
        try {
            dav.delete(url)
        } catch (e: WebDavException) {
            if (!e.isWebDavNotFound()) throw e
        }
    }

    private suspend fun prepare(user: String, passphrase: String, recovery: String): JsonObject {
        reason = MigrationStop.MARKER
        check(readMarker() == null)
        checkFree()
        checkSource()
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
        bind(job, user)
        val master = checkNotNull(keys.load(server, folder))
        val marker = job["marker"].asString
        E2eeMarker.parse(marker).verify(master)
        currentCoroutineContext().ensureActive()
        // commit() kann den sichtbaren Stand auch bei false geändert haben. Neu verschlüsseln
        // erzwingt einen echten Schreibvorgang, bevor dieser Prozess wieder aufs Netz darf.
        if (resuming) keys.checkpoint(job.toString())
        reason = MigrationStop.MARKER
        val initial = phase
        var remote = readMarker()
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
            dav.put(markerUrl, marker.toByteArray(), "application/json", createOnly = true)
            currentCoroutineContext().ensureActive()
            remote = readMarker()
        }
        reason = MigrationStop.MARKER
        check(remote == marker)
        E2eeMarker.parse(remote).verify(master)
        if (phase == MigrationPhase.CLAIMED) advance(job, MigrationPhase.SOURCE)
        reason = MigrationStop.SOURCE
        if (!source.process(job)) {
            reason = MigrationStop.CONFLICT
            error("Deletion requires reconciliation")
        }
    }

    private suspend fun advance(job: JsonObject, next: MigrationPhase) {
        currentCoroutineContext().ensureActive()
        reason = MigrationStop.STORAGE
        job.addProperty("phase", next.name)
        keys.checkpoint(job.toString())
        phase = next
    }

    private suspend fun readMarker(): String? = try {
        currentCoroutineContext().ensureActive()
        dav.get(markerUrl).use {
            val text = E2eeGate.readPrefix(it)
            check(it.read() == -1)
            text
        }
    } catch (e: WebDavException) {
        if (!e.isWebDavNotFound()) throw e
        null
    }

    private suspend fun checkFree() {
        currentCoroutineContext().ensureActive()
        reason = MigrationStop.OWNERSHIP
        check(dav.listOrNull(destination) == null && dav.listOrNull(assets) == null)
    }

    private fun WebDavResource.isSelf(url: String) = isDirectory && comparablePath(path) == comparablePath(URI(url).path)

    private suspend fun checkSource() {
        reason = MigrationStop.SOURCE
        if (!source.preflight()) {
            reason = MigrationStop.CONFLICT
            error("Unresolved conflict")
        }
    }
}
