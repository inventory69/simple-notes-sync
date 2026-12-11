package dev.dettmer.simplenotes.noteimport.keep.conflict

import dev.dettmer.simplenotes.models.ChecklistItem
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.utils.Logger
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

/**
 * v2.5.0 — Entscheidet pro Kandidat: `Create` / `Replace(existing)` / `Skip(reason)`.
 *
 * Hash-Definition (Analyseplan §7.1.7):
 *   `SHA-256(title + 0x01 + canonicalContent)`
 * mit
 *   - canonicalContent (TEXT)      = `content.trim()`
 *   - canonicalContent (CHECKLIST) = items.sortedBy{order}.joinToString("\n") {
 *                                       "${it.isChecked}\u0001${it.text}" }
 *
 * Der Hash ist **stabil** über Re-Imports desselben Keep-Exports — neue UUIDs
 * pro Kandidat (vom Mapper vergeben) ändern den Hash nicht.
 *
 * Eine Instanz gilt für **genau einen Import**: Der Bestand wird beim ersten Abgleich einmal gehasht,
 * danach hält ihn nur noch [noteSaved] aktuell.
 */
class ConflictResolver(private val storage: NotesStorage) {
    sealed class Resolution {
        object Create : Resolution()

        data class Replace(val existing: Note) : Resolution() {
            /**
             * [imported] an der Stelle von [existing]: ID, Ordner und LOCAL_ONLY bleiben. Ohne den Ordner
             * zöge die Notiz in die Hauptliste um, und eine aus einem nur lokalen Ordner würde hochgeladen.
             * `updatedAt` steigt wie bei jeder Änderung (LWW), sonst stellt ein anderes Gerät mit seiner
             * jüngeren Fassung den alten Stand wieder her. Die Inhaltszeit bleibt die der Quelle.
             */
            fun applyTo(imported: Note, nowMs: Long): Note = imported.copy(
                id = existing.id,
                folderName = existing.folderName,
                updatedAt = nowMs,
                syncStatus = if (existing.syncStatus == SyncStatus.LOCAL_ONLY) SyncStatus.LOCAL_ONLY else SyncStatus.PENDING
            )
        }

        data class Skip(val reason: String) : Resolution()
    }

    /** Content-Hash → IDs der Notizen mit diesem Inhalt. null = noch nicht geladen. */
    private var idsByHash: HashMap<String, MutableList<String>>? = null

    /** In diesem Import geschrieben. Ein weiteres Duplikat überschriebe sonst Farbe, Pin und Etiketten. */
    private val writtenIds = HashSet<String>()

    /**
     * Findet ein bestehendes Note-Match per Content-Hash und wendet die Strategy an.
     * Nach dem Speichern muss der Aufrufer [noteSaved] melden, sonst bleiben Duplikate innerhalb
     * desselben Imports unerkannt.
     */
    suspend fun resolve(candidate: Note, strategy: ConflictStrategy): Resolution {
        if (strategy == ConflictStrategy.ALWAYS_CREATE) return Resolution.Create

        val existing = try {
            findMatch(candidate)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Conflict scan failed: ${e.message}")
            null
        }

        return when {
            existing == null -> Resolution.Create
            // Ein gelöschter Kandidat ersetzt nie etwas, sonst verschwände eine aktive Notiz im Papierkorb
            strategy == ConflictStrategy.SKIP || candidate.isTrashed || existing.id in writtenIds ->
                Resolution.Skip(reason = "duplicate (hash match)")
            else -> Resolution.Replace(existing)
        }
    }

    /** Meldet eine neue oder ersetzte Notiz, damit spätere Kandidaten desselben Imports sie als Duplikat erkennen. */
    fun noteSaved(note: Note) {
        writtenIds += note.id
        idsByHash?.getOrPut(computeContentHash(note)) { mutableListOf() }?.add(note.id)
    }

    private suspend fun findMatch(candidate: Note): Note? {
        val hash = computeContentHash(candidate)
        val index = idsByHash
            ?: storage.loadAllNotes().groupByTo(HashMap(), ::computeContentHash) { it.id }.also { idsByHash = it }
        // Frisch lesen: Sync oder Editor können die Notiz seit dem Aufbau der Tabelle geändert haben,
        // "Ersetzen" würde diese Änderung sonst überschreiben.
        // 🆕 v2.11.0 (Archive): Dedup muss auch archivierte Notizen matchen (archiviert ≠ gelöscht).
        // 🆕 v2.9.0 (Trash): getrashte Notizen ignorieren — der Import legt sonst keine frische
        // Kopie an, sondern überspringt still gegen eine bereits gelöschte Notiz. Ist der Kandidat
        // selbst gelöscht, zählen sie mit, sonst verdoppelte jeder weitere Import den Papierkorb.
        return index[hash]?.firstNotNullOfOrNull { id ->
            storage.loadNote(id)?.takeIf {
                (candidate.isTrashed || !it.isTrashed) && computeContentHash(it) == hash
            }
        }
    }

    fun computeContentHash(note: Note): String {
        val canonical = canonicalContent(note)
        val seed = note.title + SEPARATOR + canonical
        return sha256Hex(seed.toByteArray(Charsets.UTF_8))
    }

    private fun canonicalContent(note: Note): String =
        when (note.noteType) {
            NoteType.TEXT -> note.content.trim()
            NoteType.CHECKLIST -> {
                val items = note.checklistItems ?: emptyList()
                canonicalChecklist(items)
            }
        }

    private fun canonicalChecklist(items: List<ChecklistItem>): String =
        items.sortedBy { it.order }
            .joinToString(separator = "\n") { "${it.isChecked}$SEPARATOR${it.text}" }

    private fun sha256Hex(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(HEX_CHARS[(b.toInt() ushr SHIFT_4) and HEX_MASK])
            sb.append(HEX_CHARS[b.toInt() and HEX_MASK])
        }
        return sb.toString()
    }

    companion object {
        private const val TAG = "ConflictResolver"
        private const val SEPARATOR = "\u0001"
        private const val HEX_CHARS = "0123456789abcdef"
        private const val HEX_MASK = 0x0F
        private const val SHIFT_4 = 4
    }
}
