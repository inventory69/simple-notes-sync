package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.gson.JsonElement
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.requireWholeFile
import dev.dettmer.simplenotes.sync.webdav.toIfMatchValue
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.CancellationException

/**
 * Die gemeinsame Löschliste `deletions.json`.
 *
 * 🆕 v2.28.0: Reißt ihr Upload ab, liegt nur noch der Anfang auf dem Server, und kein Gerät kann sie lesen. Dann schreibt
 * sie ein Gerät neu, das sie kannte. Dafür merkt es sich in den Prefs ([prefs]), was zuletzt darin stand. Nicht aus dem
 * lokalen [DeletionTracker]: Der enthält auch Notizen, die hier im Papierkorb lagen und deren Datei auf dem Server fehlte.
 * In der gemeinsamen Liste tilgten andere Geräte sie ganz. Dieselbe Regel gilt in der Desktop-App.
 */
internal class DeletionSyncManager(
    private val urlBuilder: SyncUrlBuilder,
    private val e2ee: () -> E2eeState = { E2eeState.Plain },
    private val prefs: SharedPreferences? = null
) {
    class Upload(val tracker: DeletionTracker, val confirmed: Boolean)

    fun deletionsFileUrl(serverUrl: String): String = urlBuilder.getNotesUrl(serverUrl) + DELETIONS_FILE_NAME

    /** null nur bei 404. Ein Parse- oder Lesefehler darf keinen PUT mit leerer Basis auslösen. */
    fun downloadRemote(webdav: WebDavClient, url: String): DeletionTracker? =
        webdav.readMetadata(url, e2ee(), E2eeCrypto.DELETIONS)?.let(::parseLedger)

    /**
     * Nur ein bestätigter PUT quittiert die Queue. Bei Fehler bleibt der lokale Löschschutz erhalten. Ohne [records] kostet das
     * ein GET, geschrieben wird dann nur, wenn ein früherer PUT unbestätigt blieb oder die Datei ein Rest ist.
     *
     * @param retried IDs aus [records], deren Datei schon ein früherer Sync gelöscht hat.
     * @param alive welche Notizen wieder leben. Läuft nur, wenn ältere Löschungen in die Liste kämen: Inzwischen kann ein
     *   anderes Gerät die Notiz wieder hochgeladen haben, und mit Eintrag wäre sie später endgültig weg. Wirft, wenn das
     *   nicht festzustellen ist.
     */
    fun appendAllAndUpload(
        webdav: WebDavClient,
        url: String,
        records: Collection<DeletionRecord>,
        retried: Set<String> = emptySet(),
        alive: (Collection<DeletionRecord>) -> Set<String> = { emptySet() }
    ): Upload {
        var tracker = DeletionTracker()
        return try {
            var rest: WebDavResource? = null
            tracker = try {
                downloadRemote(webdav, url) ?: tracker
            } catch (e: Exception) {
                rest = if (e.meansUnreadable()) replaceableRest(webdav, url) else null
                if (rest == null) throw e
                tracker
            }
            val listed = tracker.deletedNotes.toSet()
            val (earlier, justDeleted) = records.partition { it.id in retried }
            val older = (if (rest != null || unconfirmed) known() else emptyList()) + earlier
            val living = if (older.isEmpty()) emptySet() else alive(older)
            merge(tracker, older.filterNot { it.id in living } + justDeleted)
            if (rest != null || records.isNotEmpty() || !listed.containsAll(tracker.deletedNotes)) {
                upload(webdav, url, tracker, rest?.etag?.toIfMatchValue())
            } else {
                remember(tracker, confirmed = true)
            }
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
            // Ein PUT von vorhin ist noch offen, seine Einträge gingen mit diesem hier verloren.
            if (unconfirmed) merge(tracker, known())
            listed.forEach(tracker::removeDeletion)
            upload(webdav, url, tracker)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Ledger clean-up failed (${e.javaClass.simpleName})")
        }
    }

    private fun upload(webdav: WebDavClient, url: String, tracker: DeletionTracker, ifMatch: String? = null) {
        val bytes = e2ee().seal(E2eeCrypto.DELETIONS, tracker.toJson().toByteArray())
        remember(tracker, confirmed = false)
        webdav.put(url, bytes, "application/json", ifMatch)
        remember(tracker, confirmed = true)
    }

    /**
     * Der Rest unter [url], wenn dieses Gerät ihn ersetzen darf: Es kennt die Liste, und der Rest lag beim letzten Sync schon
     * genauso da. Ein Gerät ohne eigenen Stand wartet, bis jeder Eintrag darin abgelaufen wäre.
     */
    private fun replaceableRest(webdav: WebDavClient, url: String): WebDavResource? {
        val rest = webdav.findCutOffList(url, e2ee(), E2eeCrypto.DELETIONS) ?: return null
        val knowsList = unconfirmed || known().isNotEmpty()
        val mayReplace = rest.hasOnlyExpiredDeletions() ||
            (knowsList && prefs?.sawBefore(rest, E2eeCrypto.DELETIONS) == true)
        Logger.w(TAG, "deletions.json was cut off at ${rest.contentLength} bytes, rewriting it now: $mayReplace")
        return rest.takeIf { mayReplace }
    }

    private val unconfirmed get() = prefs?.contains(KEY_UNCONFIRMED) == true

    private fun known(): List<DeletionRecord> =
        prefs?.getString(KEY_KNOWN, null)?.let(DeletionTracker::fromJson)?.let { merge(it, emptyList()).deletedNotes }.orEmpty()

    /** Vor dem PUT mit [confirmed] `false`, das überlebt auch einen Absturz mittendrin. */
    private fun remember(tracker: DeletionTracker, confirmed: Boolean) {
        val prefs = prefs ?: return
        val list = tracker.toJson()
        if (confirmed != prefs.contains(KEY_UNCONFIRMED) && list == prefs.getString(KEY_KNOWN, null)) return
        prefs.edit(commit = !confirmed) {
            putString(KEY_KNOWN, list)
            if (confirmed) remove(KEY_UNCONFIRMED) else putBoolean(KEY_UNCONFIRMED, true)
        }
    }

    companion object {
        private const val TAG = "DeletionSyncManager"
        const val DELETIONS_FILE_NAME = "deletions.json"

        // Präfix wie bei den ETags: Beides gilt nur für dieses Ziel und fällt mit ihnen weg (removeServerCaches).
        private const val KEY_KNOWN = "etag_json_deletions_known"
        private const val KEY_UNCONFIRMED = "etag_json_deletions_unconfirmed"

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
        fun readOrNull(webdav: WebDavClient, url: String, state: E2eeState): DeletionTracker? {
            val bytes = try {
                webdav.get(url).use { it.readBytes() }
            } catch (e: WebDavException) {
                if (!e.isWebDavNotFound()) throw e
                return null
            }
            return try {
                parseLedger(parseMetadata(bytes, state, E2eeCrypto.DELETIONS))
            } catch (e: Exception) {
                webdav.requireWholeFile(url, bytes.size)
                Logger.w(TAG, "Ignoring an unreadable deletions.json (${e.javaClass.simpleName})")
                null
            }
        }

        fun merge(tracker: DeletionTracker, records: Collection<DeletionRecord>): DeletionTracker {
            records.forEach(tracker::upsertIfNewer)
            tracker.pruneOlderThan(Constants.TRASH_RETENTION_MS)
            return tracker
        }
    }
}
