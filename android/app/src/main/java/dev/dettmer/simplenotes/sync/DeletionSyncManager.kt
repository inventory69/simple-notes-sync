package dev.dettmer.simplenotes.sync

import com.google.gson.JsonElement
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.nio.charset.CharacterCodingException
import kotlinx.coroutines.CancellationException

internal class DeletionSyncManager(
    private val urlBuilder: SyncUrlBuilder,
    private val e2ee: () -> E2eeState = { E2eeState.Plain }
) {
    class Upload(val tracker: DeletionTracker, val confirmed: Boolean)

    fun deletionsFileUrl(serverUrl: String): String = urlBuilder.getNotesUrl(serverUrl) + DELETIONS_FILE_NAME

    /** null nur bei 404. Ein Parse- oder Lesefehler darf keinen PUT mit leerer Basis auslösen. */
    fun downloadRemote(webdav: WebDavClient, url: String): DeletionTracker? =
        webdav.readMetadata(url, e2ee(), E2eeCrypto.DELETIONS)?.let(::parseLedger)

    /** Nur ein bestätigter PUT quittiert die Queue. Bei Fehler bleibt der lokale Löschschutz erhalten. */
    fun appendAllAndUpload(webdav: WebDavClient, url: String, records: Collection<DeletionRecord>): Upload {
        var tracker = DeletionTracker()
        return try {
            tracker = downloadRemote(webdav, url) ?: tracker
            merge(tracker, records)
            upload(webdav, url, tracker)
            Upload(tracker, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Ledger update failed (${e.javaClass.simpleName})")
            Upload(merge(tracker, records), false)
        }
    }

    /**
     * 🆕 v2.28.0: Diese Notizen leben wieder, weil eine Bearbeitung nach dem endgültigen Löschen hochging. Bliebe ihr Eintrag,
     * löschten andere Geräte sie ganz statt in den Papierkorb, sobald ihre Datei einmal fehlt. Wie der Desktop.
     *
     * Liest frisch, sonst ginge ein Eintrag verloren, den ein anderes Gerät gerade ergänzt hat.
     */
    // ponytail: Scheitert das, bleibt der Eintrag stehen, bis er abläuft oder die Notiz wieder hochgeht.
    fun removeAndUpload(webdav: WebDavClient, url: String, ids: Set<String>) {
        try {
            val tracker = downloadRemote(webdav, url) ?: return
            val listed = ids.filter(tracker::isDeleted)
            if (listed.isEmpty()) return
            listed.forEach(tracker::removeDeletion)
            upload(webdav, url, tracker)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Ledger clean-up failed (${e.javaClass.simpleName})")
        }
    }

    private fun upload(webdav: WebDavClient, url: String, tracker: DeletionTracker) {
        webdav.put(url, e2ee().seal(E2eeCrypto.DELETIONS, tracker.toJson().toByteArray()), "application/json")
    }

    companion object {
        private const val TAG = "DeletionSyncManager"
        const val DELETIONS_FILE_NAME = "deletions.json"

        fun parseLedger(json: JsonElement): DeletionTracker {
            val obj = json.asJsonObject
            // Desktop bis v0.17.0 legte eine neue Datei mit 0 an, sonst gleich. Das nächste Schreiben macht 1 daraus.
            check(obj.timestamp("version") in 0L..1L)
            val tracker = DeletionTracker()
            for (entry in obj["deletedNotes"].asJsonArray) {
                val record = entry.asJsonObject
                tracker.upsertIfNewer(
                    DeletionRecord(record.requiredString("id"), record.timestamp("deletedAt"), record.requiredString("deviceId"))
                )
            }
            return tracker
        }

        /** `null`: fehlt oder ist unlesbar, etwa von einem abgebrochenen Versuch halb geschrieben. Netzfehler werfen. */
        fun readOrNull(webdav: WebDavClient, url: String, state: E2eeState): DeletionTracker? = try {
            webdav.readMetadata(url, state, E2eeCrypto.DELETIONS)?.let(::parseLedger)
        } catch (e: E2eeException) {
            unreadable(e)
        } catch (e: CharacterCodingException) {
            unreadable(e)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            unreadable(e)
        }

        private fun unreadable(e: Exception): DeletionTracker? {
            Logger.w(TAG, "Ignoring an unreadable deletions.json (${e.javaClass.simpleName})")
            return null
        }

        fun merge(tracker: DeletionTracker, records: Collection<DeletionRecord>): DeletionTracker {
            records.forEach(tracker::upsertIfNewer)
            tracker.pruneOlderThan(Constants.TRASH_RETENTION_MS)
            return tracker
        }
    }
}
