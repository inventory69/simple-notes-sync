package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger

/**
 * Synchronises the shared `<syncFolder>/deletions.json` ledger with the server.
 * Mirrors the FolderSyncManager pattern: all failures are non-fatal.
 */
internal class DeletionSyncManager(
    private val urlBuilder: SyncUrlBuilder,
    // 🆕 v2.28.0 (E2EE-Slice 4): Ledger verschlüsselt, Kontext `deletions`
    private val e2ee: () -> E2eeState = { E2eeState.Plain }
) {
    fun deletionsFileUrl(serverUrl: String): String =
        urlBuilder.getNotesUrl(serverUrl).trimEnd('/') + "/" + DELETIONS_FILE_NAME

    /**
     * GET deletions.json; 404 oder unparsbarer Inhalt → leerer Tracker.
     * `null` = nicht lesbar (Netz, 5xx, abgebrochene Antwort, nicht entschlüsselbar). Wer dann schreibt, überschreibt
     * die Einträge der anderen Geräte.
     * Kein vorheriges `exists()`, der 404-Zweig spart einen Request.
     */
    fun downloadRemote(webdav: WebDavClient, url: String): DeletionTracker? = try {
        val bytes = e2ee().open(E2eeCrypto.DELETIONS, webdav.get(url).use { it.readBytes() })
        DeletionTracker.fromJson(bytes.decodeToString()) ?: DeletionTracker()
    } catch (e: Exception) {
        // 404 ist der Normalfall, solange auf dem Server noch nie gelöscht wurde — sonst würde
        // jeder Sync eine WARN-Zeile in den Beta-Log schreiben.
        if (e.isWebDavNotFound()) {
            Logger.d(TAG, "download deletions.json: ${e.message}")
            DeletionTracker()
        } else {
            Logger.w(TAG, "download deletions.json failed (non-fatal): ${e.message}")
            null
        }
    }

    /**
     * Read-modify-write für alle [noteIds] auf einmal: ein GET, alle upserten (dedupe by id,
     * neuestes deletedAt gewinnt), Einträge älter als [Constants.TRASH_RETENTION_MS] prunen,
     * ein PUT. Best-effort — loggt bei Fehlern, wirft nie.
     *
     * Gibt den gemergten Tracker zurück — auch wenn der PUT scheitert (dann ist er nur lokal
     * korrekt, was für das nachgelagerte Seeding reicht). Ist der Server-Ledger nicht lesbar,
     * unterbleibt der PUT: die [noteIds] fehlen dann im geteilten Ledger wie nach einem
     * gescheiterten PUT, die Einträge der anderen Geräte bleiben aber stehen.
     */
    fun appendAllAndUpload(
        webdav: WebDavClient,
        url: String,
        noteIds: Collection<String>,
        deviceId: String
    ): DeletionTracker {
        val remote = downloadRemote(webdav, url)
        val tracker = remote ?: DeletionTracker()
        val now = System.currentTimeMillis()
        noteIds.forEach { tracker.upsertIfNewer(DeletionRecord(it, now, deviceId)) }
        tracker.pruneOlderThan(Constants.TRASH_RETENTION_MS, now)
        if (remote == null) return tracker
        try {
            webdav.put(url, e2ee().seal(E2eeCrypto.DELETIONS, tracker.toJson().toByteArray(Charsets.UTF_8)), "application/json")
            Logger.d(TAG, "📝 deletions.json updated: added ${noteIds.size}, ${tracker.deletedNotes.size} entries")
        } catch (e: Exception) {
            Logger.w(TAG, "appendAllAndUpload deletions.json failed (non-fatal): ${e.message}")
        }
        return tracker
    }

    companion object {
        private const val TAG = "DeletionSyncManager"
        const val DELETIONS_FILE_NAME = "deletions.json"
    }
}
