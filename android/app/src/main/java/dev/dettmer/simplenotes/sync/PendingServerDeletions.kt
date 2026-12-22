package dev.dettmer.simplenotes.sync

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FolderNameValidator
import dev.dettmer.simplenotes.utils.Logger
import dev.dettmer.simplenotes.utils.writeTextAtomic
import java.io.File
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Persistent queue for server deletions that couldn't be executed because the server was
 * unreachable at deletion time. Processed during the next successful sync (Step 4.5).
 *
 * 🆕 v2.7.0 (Folders): speichert pro Eintrag den folderName zum Löschzeitpunkt, damit der korrekte
 * Server-Pfad (/notes/<folder>/<id>.json) gelöscht wird. Liest das alte Format (reines String-Array
 * von IDs) backward-kompatibel als {id, folderName=null}.
 *
 * 🔧 v2.22.0: jeder Eintrag ist an sein Sync-Ziel gebunden (`target` = Notes-URL zum
 * Einreihzeitpunkt). Nach einem Server-/Ordnerwechsel liefen die Löschungen sonst gegen das neue
 * Ziel und landeten in dessen `deletions.json`. Abgearbeitet wird nur [getForCurrentTarget];
 * fremde Einträge warten, bis das Ziel wieder aktiv ist, und verfallen nach
 * [Constants.TRASH_RETENTION_MS].
 */
class PendingServerDeletions(
    private val context: Context,
    // Nur die Migration bricht bei einer fehlerhaften Datei ab. Sonst fallen ungültige Einträge weg, statt Aufrufer abstürzen zu lassen.
    private val strict: Boolean = false,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    private val file = File(context.filesDir, FILENAME)
    private val gson = Gson()

    data class PendingDeletion(
        @SerializedName("id") val id: String,
        @SerializedName("folderName") val folderName: String? = null,
        // 🆕 true = die Notiz wurde nur verschoben; nur den alten Server-Pfad aufräumen,
        // KEINEN Eintrag im geteilten Lösch-Ledger (deletions.json) erzeugen.
        @SerializedName("isMove") val isMove: Boolean = false,
        // 🔧 v2.22.0: setzt [add] selbst, die Aufrufer lassen beides leer
        @SerializedName("target") val target: String? = null,
        @SerializedName("queuedAt") val queuedAt: Long? = null,
        @SerializedName("deviceId") val deviceId: String? = null,
        @SerializedName("confirmed") val confirmed: Boolean = false,
        // 🆕 v2.28.0: die Fassung am alten Platz, die der Upload am neuen ersetzt hat. Liegt dort eine andere, hat ein
        // anderes Gerät sie geändert. `null` = unbekannt, dann räumt der Sync nach dem Verschieben ungeprüft auf.
        @SerializedName("etag") val etag: String? = null
    ) {
        fun record() = DeletionRecord(id, checkNotNull(queuedAt), checkNotNull(deviceId))
    }

    suspend fun add(deletions: List<PendingDeletion>) = mutex.withLock {
        val current = loadInternal()
        val target = currentTarget()
        val now = nowMs()
        // Die ID landet unkodiert in der URL. Ein unsicherer Pfad wird nie gelöscht, die Aufrufer laufen weiter.
        val (usable, unsafe) = deletions.partition { validPath(it.id, it.folderName) }
        if (unsafe.isNotEmpty()) Logger.w(TAG, "Skipping ${unsafe.size} deletion(s) with an unsafe server path")
        val tagged = usable.map { it.copy(target = target, queuedAt = now, deviceId = null, confirmed = false) }
        // Ein Eintrag je Server-Pfad: Verschoben und dann endgültig gelöscht liegt die Kopie noch am
        // alten Platz. Die Art gilt für die ganze Notiz, eine echte Löschung gewinnt: Bloße Moves
        // blieben sonst liegen, wenn die Notiz nie wieder hochgeht. Beim ETag gilt der zuletzt bekannte.
        val merged = (current + tagged)
            .groupBy { it.id to it.target }
            .flatMap { (_, group) ->
                val real = group.firstOrNull { !it.isMove }
                group.groupBy { it.folderName }.map { (folder, same) ->
                    val first = same.first()
                    when {
                        real == null -> first.copy(etag = same.mapNotNull { it.etag }.lastOrNull())
                        first.isMove -> real.copy(folderName = folder, confirmed = false, etag = first.etag)
                        else -> first
                    }
                }
            }
        saveInternal(merged)
        Logger.d(TAG, "📋 Pending server deletions: +${deletions.size} → ${merged.size} total")
    }

    suspend fun getAll(): List<PendingDeletion> = mutex.withLock { loadInternal() }

    /** Nur die Einträge des aktuellen Sync-Ziels, alles andere wartet. */
    suspend fun getForCurrentTarget(): List<PendingDeletion> = mutex.withLock {
        val target = currentTarget()
        loadInternal().filter { it.target == target }
    }

    /** Gerätekennung und ursprüngliche Zeit vor dem ersten DELETE auf die Platte bringen. */
    internal suspend fun prepare(target: String, device: String): List<PendingDeletion> = mutex.withLock {
        check(target == currentTarget() && device.isNotBlank())
        val raw = loadInternal()
        val tagged = raw.map {
            if (it.target == target && !it.isMove && it.deviceId == null) it.copy(deviceId = device) else it
        }
        if (tagged != raw) saveInternal(tagged)
        tagged.filter { it.target == target }
    }

    /** Bei einem weiteren Versuch nur noch das Ledger schreiben, keine neue Fassung löschen. */
    internal suspend fun confirm(entry: PendingDeletion): PendingDeletion? = mutex.withLock {
        val current = loadInternal()
        if (entry !in current || entry.target != currentTarget()) return@withLock null
        val confirmed = entry.copy(confirmed = true)
        if (!entry.confirmed) saveInternal(current.map { if (it == entry) confirmed else it })
        confirmed
    }

    /** Erledigte Einträge aus [getForCurrentTarget]. Inzwischen geänderte bleiben für den nächsten Sync. */
    suspend fun remove(done: Collection<PendingDeletion>) = mutex.withLock {
        val updated = loadInternal() - done.toSet()
        saveInternal(updated)
        Logger.d(TAG, "📋 Pending server deletions: -${done.size} → ${updated.size} remaining")
    }

    /**
     * Die Notizen leben weiter (Backup-Restore, wieder im Sync): Ihre Löschaufträge werden zu
     * Move-Einträgen. Der Sync verwirft sie, wenn die Notiz wieder im selben Ordner liegt, sonst räumt er
     * nach dem Upload nur den alten Pfad auf. Ein bloßes Entfernen ließe dort eine zweite Kopie liegen.
     */
    suspend fun keepNotes(noteIds: Collection<String>) = mutex.withLock {
        val idSet = noteIds.toSet()
        val current = loadInternal()
        val updated = current.map { if (it.id in idSet) it.copy(isMove = true, deviceId = null, confirmed = false) else it }
        if (updated != current) saveInternal(updated)
    }

    /** Vor dem Upload: Was er an den alten Plätzen ersetzt ([files]). Nur diese Fassungen löscht das Aufräumen danach. */
    internal suspend fun rememberReplaced(files: List<ServerCopy>) = updateCurrentTarget { entry ->
        val replaced = files.find { entry.isMove && it.noteId == entry.id && it.folder == entry.folderName }
        if (replaced == null) entry else entry.copy(etag = replaced.etag)
    }

    /** „Meine behalten“: An den alten Plätzen ist jede Fassung überholt, auch die fremde aus dem Konflikt. */
    suspend fun forgetReplaced(noteId: String) = updateCurrentTarget { if (it.id == noteId) it.copy(etag = null) else it }

    private suspend fun updateCurrentTarget(change: (PendingDeletion) -> PendingDeletion) = mutex.withLock {
        val current = loadInternal()
        val target = currentTarget()
        val updated = current.map { if (it.target == target) change(it) else it }
        if (updated != current) saveInternal(updated)
    }

    suspend fun isEmpty(): Boolean = mutex.withLock { loadInternal().isEmpty() }

    /**
     * 🆕 v2.28.0 (E2EE-Slice 4C): Löschaufträge aus der Zeit vor dem Beitritt gelten danach für das verschlüsselte Ziel, sonst
     * blieben dort Notizen liegen, die hier gelöscht wurden. Verschieben gibt es im flachen Layout nicht.
     */
    suspend fun retarget(from: String, to: String) = mutex.withLock {
        val current = loadInternal()
        val updated = current.filterNot { it.target == from && it.isMove }.map { if (it.target == from) it.copy(target = to) else it }
        if (updated != current) saveInternal(updated)
    }

    /** Notes-URL des aktiven Ziels, frisch aus den Prefs. `null` = kein Server eingerichtet. */
    private fun currentTarget(): String? {
        val urls = SyncUrlBuilder(context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE))
        return urls.getServerUrl()?.let { urls.getNotesUrl(it) }
    }

    /**
     * Altdaten ohne `target` gelten als aktuelles Ziel (beste Schätzung, entspricht dem Verhalten
     * vor v2.22.0) und werden sofort festgeschrieben, damit ein späterer Wechsel sie nicht mitnimmt.
     * Fremde Einträge, die älter als [Constants.TRASH_RETENTION_MS] sind, fliegen raus.
     */
    private fun loadInternal(): List<PendingDeletion> {
        val raw = loadRaw()
        if (raw.isEmpty()) return raw
        val target = currentTarget()
        val now = nowMs()
        val migrated = raw.map { if (it.target == null) it.copy(target = target, queuedAt = it.queuedAt ?: now) else it }
        val kept = migrated.filter { it.target == target || now - (it.queuedAt ?: now) < Constants.TRASH_RETENTION_MS }
        if (kept != raw) {
            if (kept.size < migrated.size) {
                Logger.d(TAG, "📋 Dropped ${migrated.size - kept.size} expired pending deletion(s) of other targets")
            }
            saveInternal(kept)
        }
        return kept
    }

    private fun loadRaw(): List<PendingDeletion> {
        if (!file.exists()) return emptyList()
        val values = try {
            strictJson.fromJson(file.readText(), JsonElement::class.java).asJsonArray.toList()
        } catch (e: Exception) {
            if (strict) throw e
            Logger.e(TAG, "Pending deletions unreadable (${e.javaClass.simpleName})")
            return emptyList()
        }
        return values.mapNotNull { value ->
            try {
                parse(value)
            } catch (e: Exception) {
                if (strict) throw e
                Logger.w(TAG, "Dropping an invalid pending deletion (${e.javaClass.simpleName})")
                null
            }
        }
    }

    private fun parse(value: JsonElement): PendingDeletion {
        val entry = if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
            PendingDeletion(value.asString)
        } else {
            val obj = value.asJsonObject
            obj.requiredString("id")
            for (field in listOf("target", "deviceId", "folderName")) {
                if (obj.has(field)) obj.requiredString(field)
            }
            for (field in listOf("isMove", "confirmed")) {
                if (obj.has(field)) check(obj[field].asJsonPrimitive.isBoolean)
            }
            if (obj.has("etag")) check(obj["etag"].asJsonPrimitive.isString)
            if (obj.has("queuedAt")) obj.timestamp("queuedAt")
            gson.fromJson(obj, PendingDeletion::class.java)
        }
        check(validPath(entry.id, entry.folderName))
        check(entry.target == null || entry.queuedAt != null)
        check(!entry.confirmed || !entry.isMove && entry.deviceId != null && entry.target != null)
        return entry
    }

    /** Ohne [strict] wie bis v2.27: Ein Schreibfehler verliert den Auftrag, ein direktes DELETE findet ihn dann nicht. */
    private fun saveInternal(deletions: List<PendingDeletion>) {
        try {
            file.writeTextAtomic(gson.toJson(deletions))
        } catch (e: IOException) {
            if (strict) throw e
            Logger.e(TAG, "Failed to save pending deletions (${e.javaClass.simpleName})")
        }
    }

    companion object {
        // Punkte sind harmlos: Das Segment ist immer "<id>.json", nie "..".
        private val safeId = Regex("[a-zA-Z0-9._-]+")

        internal fun validPath(id: String, folder: String?) =
            safeId.matches(id) &&
                id !in setOf("folders", "deletions", "e2ee") &&
                (folder == null || FolderNameValidator.isValid(folder))

        private const val TAG = "PendingServerDeletions"

        // Prozessweit: Liste, Papierkorb und Sync-Worker legen je eine eigene Instanz an.
        private val mutex = Mutex()
        const val FILENAME = "pending_server_deletions.json"
    }
}
