package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.storage.FolderMeta
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.sanitized
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.toIfMatchValue
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.CancellationException

/**
 * 🆕 v2.7.0 (Folders): Synchronisiert die zentrale `<syncFolder>/folders.json` mit dem Server.
 * Per-Name-LWW-Merge (höchstes updatedAt gewinnt); Tombstones propagieren Löschungen.
 * Alle Fehler sind non-fatal — der Sync-Flow wird nicht unterbrochen.
 */
class FolderSyncManager(
    private val urlBuilder: SyncUrlBuilder,
    private val folderStore: FolderStore,
    private val prefs: SharedPreferences,
    // 🆕 v2.28.0 (E2EE-Slice 4): folders.json verschlüsselt, Kontext `folders`
    private val e2ee: () -> E2eeState = { E2eeState.Plain }
) {
    enum class Outcome { CHANGED, UNCHANGED, FAILED }

    private val gson = Gson()

    /** @param rest die Datei ist nur der Anfang eines abgerissenen Uploads und wird ersetzt. */
    private class Remote(val folders: List<FolderMeta>, val rest: WebDavResource? = null)

    /** Lädt Server-folders.json, merged per-Ordner-LWW mit lokal, schreibt beide Seiten zurück.
     *  Gibt CHANGED zurück, wenn das Merge-Ergebnis vom lokalen Stand abweicht (Farbe/Name/Tombstone).
     *
     *  🆕 v2.8.0 (Local-Only Folders): Local-only-Ordner sind für beide Richtungen unsichtbar —
     *  Remote-Einträge gleichen Namens werden beim Merge ignoriert (sonst würde z. B. ein
     *  Remote-Tombstone den lokalen Ordner löschen) und lokale Einträge nie hochgeladen.
     *  Für die Upload-Seite wird stattdessen der Remote-Stand unverändert durchgereicht
     *  („Auf Server behalten") bzw. als Tombstone geschrieben, wenn der Ordner in der
     *  Server-Removal-Queue steht („Vom Server entfernen"). */
    suspend fun sync(
        webdav: WebDavClient,
        serverUrl: String,
        remoteEtag: String? = null,
        allowSkip: Boolean = false
    ): Outcome {
        return try {
            val url = foldersFileUrl(serverUrl)
            val localOnlyLower = folderStore.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
            val removalQueue = folderStore.getServerRemovalQueue()
            val removalLower = removalQueue.map { it.lowercase() }.toSet()
            val excludedLower = localOnlyLower + removalLower
            val dirty = prefs.getBoolean(Constants.KEY_FOLDERS_DIRTY, false)

            // 🆕 v2.14.0 Fast-Path: unverändertes folders.json + nichts lokal ausstehend →
            // GET und PUT komplett überspringen. Server ohne ETags skippen nie (remoteEtag null).
            if (allowSkip &&
                !dirty &&
                removalQueue.isEmpty() &&
                etagsMatch(remoteEtag, prefs.getString(Constants.KEY_FOLDERS_JSON_ETAG, null))
            ) {
                Logger.d(TAG, "⏭️ folders.json unchanged (E-Tag match) — skipping round-trip")
                return Outcome.UNCHANGED
            }

            val found = downloadRemote(webdav, url, removalQueue) ?: return Outcome.FAILED
            val remote = found.folders
            val local = folderStore.loadMeta()

            val remoteVisible = remote.filterNot { it.name.lowercase() in excludedLower }
            val merged = mergeByName(local, remoteVisible)
            folderStore.replaceMeta(merged)

            val uploadList = buildUploadList(merged, remote, localOnlyLower, removalLower)
            val uploaded = dirty || found.rest != null || uploadList.toSet() != remote.toSet()
            if (uploaded) {
                val bytes = e2ee().seal(E2eeCrypto.FOLDERS, gson.toJson(uploadList).toByteArray(Charsets.UTF_8))
                webdav.put(url, bytes, "application/json", found.rest?.etag?.toIfMatchValue())
            }
            prefs.edit {
                putBoolean(Constants.KEY_FOLDERS_DIRTY, false)
                // Ohne PUT ist der gesehene ETag weiterhin gültig; nach einem PUT ist der neue
                // unbekannt — Key entfernen, der übernächste Sync cached ihn wieder.
                if (uploaded) remove(Constants.KEY_FOLDERS_JSON_ETAG) else putString(Constants.KEY_FOLDERS_JSON_ETAG, remoteEtag)
            }
            // Removal-Intents sind nach erfolgreichem Upload erledigt (Tombstone liegt auf dem Server).
            if (removalQueue.isNotEmpty()) {
                folderStore.setServerRemovalQueue(folderStore.getServerRemovalQueue() - removalQueue)
            }
            Logger.d(TAG, "📁 folders.json synced: ${merged.count { !it.deleted }} active, ${merged.count { it.deleted }} tombstones")
            if (merged.toSet() != local.toSet()) Outcome.CHANGED else Outcome.UNCHANGED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "folders.json sync failed (non-fatal): ${e.javaClass.simpleName}")
            Outcome.FAILED
        }
    }

    /** Upload-Sicht: merged ohne local-only-Einträge; für ausgeblendete Namen den Remote-Stand
     *  durchreichen (keep-on-server) oder tombstonen (Removal-Queue). */
    internal fun buildUploadList(
        merged: List<FolderMeta>,
        remote: List<FolderMeta>,
        localOnlyLower: Set<String>,
        removalLower: Set<String>
    ): List<FolderMeta> {
        val excludedLower = localOnlyLower + removalLower
        val remoteByLower = remote.associateBy { it.name.lowercase() }
        val passThrough = excludedLower.mapNotNull { key ->
            val remoteEntry = remoteByLower[key]
            when {
                key in removalLower -> when {
                    remoteEntry == null -> null // war nie auf dem Server → nichts zu entfernen
                    remoteEntry.deleted -> remoteEntry // bereits Tombstone → konvergiert
                    else -> remoteEntry.copy(deleted = true, updatedAt = System.currentTimeMillis())
                }
                else -> remoteEntry // keep-on-server: Remote-Stand unverändert lassen
            }
        }
        return merged.filterNot { it.name.lowercase() in excludedLower } + passThrough
    }

    /** Migration: Nur bei 404 fehlt die optionale Quelle. Ungültige Antworten brechen den Abgleich ab. */
    internal fun downloadStrict(webdav: WebDavClient, url: String): List<FolderMeta>? =
        webdav.readMetadata(url, e2ee(), E2eeCrypto.FOLDERS)?.folderEntries()

    /**
     * Normaler Sync. Kein vorheriges `exists()`, der 404-Zweig spart einen Request.
     * `null` = nicht lesbar (Netz, 5xx, abgebrochene Antwort, nicht entschlüsselbar, keine Liste): dann nichts schreiben, sonst
     * überschreibt der leere Stand die Ordner, Farben und Tombstones der anderen Geräte.
     *
     * 🆕 v2.28.0: Ausnahme ist der Rest eines abgerissenen Uploads, der beim letzten Sync schon genauso dalag. Er wird ersetzt,
     * danach ergänzt jedes Gerät seine Ordner wieder (wie auf dem Desktop). Was darin stand, ist nicht mehr zu sehen, deshalb
     * gilt [toRemove] als vorhanden: Ohne Tombstone wäre „Vom Server entfernen“ erledigt, und ein anderes Gerät trüge den
     * Ordner wieder ein.
     */
    private fun downloadRemote(webdav: WebDavClient, url: String, toRemove: Set<String>): Remote? = try {
        val text = e2ee().open(E2eeCrypto.FOLDERS, webdav.get(url).use { it.readBytes() }).decodeToString()
        Remote(parse(JsonParser.parseString(text).asJsonArray))
    } catch (e: Exception) {
        when {
            // 404 = folders.json noch nie geschrieben. Normalfall, kein Warnfall.
            e.isWebDavNotFound() -> Remote(emptyList())
            e.meansUnreadable() -> {
                val rest = webdav.findCutOffList(url, e2ee(), E2eeCrypto.FOLDERS)
                Logger.w(TAG, "folders.json not readable (${e.javaClass.simpleName}), cut off=${rest != null}")
                rest?.takeIf { prefs.sawBefore(it, E2eeCrypto.FOLDERS) }?.let { Remote(toRemove.map(::FolderMeta), it) }
            }
            else -> {
                Logger.w(TAG, "download folders.json failed, skipping folder sync: ${e.message}")
                null
            }
        }
    }

    private fun parse(json: JsonArray): List<FolderMeta> = try {
        gson.fromJson<List<FolderMeta>>(json, object : TypeToken<List<FolderMeta>>() {}.type).sanitized()
    } catch (e: JsonParseException) {
        Logger.w(TAG, "folders.json has broken entries, treating as empty: ${e.javaClass.simpleName}")
        emptyList()
    }

    /** Per-Name-Merge (case-insensitiv): höchstes updatedAt gewinnt. Bei Gleichstand bleibt der erste (lokal). */
    internal fun mergeByName(local: List<FolderMeta>, remote: List<FolderMeta>): List<FolderMeta> {
        val byKey = LinkedHashMap<String, FolderMeta>()
        // .sanitized() schützt vor Gson-null-Namen (NPE in name.lowercase()) auch auf der lokalen Seite.
        (local + remote).sanitized().forEach { m ->
            val key = m.name.lowercase()
            val cur = byKey[key]
            if (cur == null || m.updatedAt > cur.updatedAt) byKey[key] = m
        }
        return byKey.values.toList()
    }

    private fun foldersFileUrl(serverUrl: String): String =
        urlBuilder.getNotesUrl(serverUrl).trimEnd('/') + "/" + FOLDERS_FILE_NAME

    companion object {
        private const val TAG = "FolderSyncManager"
        const val FOLDERS_FILE_NAME = "folders.json"
    }
}
