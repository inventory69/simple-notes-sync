package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.dettmer.simplenotes.utils.Logger
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 🆕 v2.0.0: Extracted from WebDavSyncService.
 * Manages E-Tag caching in SharedPreferences.
 *
 * Key conventions:
 * - JSON notes: "etag_json_<noteId>"
 * - Markdown files: "etag_md_<noteId>"
 * - Markdown file URL: "etag_md_path_<noteId>" (Präfix `etag_md_`, damit `WebDavSyncService.clearServerCaches` ihn mitnimmt)
 * - Text des letzten gemeinsamen Stands: "content_hash_base_<noteId>" ([textHash]), gehört zum JSON-ETag
 * - Geprüfte Zweitkopien, die liegen bleiben: "etag_json_leftover_<noteId>" ([RelocatedNotes.tidy])
 * - Markdown-Kopie, die auf eine Entscheidung wartet: "etag_md_held_<noteId>" ([getHeldMd])
 * - E2EE-Layout, Fassung in einem hier nur-lokalen Ordner: "etag_json_localonly_<noteId>" ([NoteDownloader])
 * - Gemeinsame Listen: "etag_json_rest_<Liste>" ([sawBefore]), "etag_json_deletions_…" ([DeletionSyncManager])
 */
class ETagCache(private val prefs: SharedPreferences) {
    companion object {
        private const val TAG = "ETagCache"
        private const val PREFIX_JSON = "etag_json_"
        private const val PREFIX_MD = "etag_md_"
        private const val PREFIX_MD_PATH = "${PREFIX_MD}path_"
        private const val PREFIX_MD_HELD = "${PREFIX_MD}held_"
        private const val PREFIX_LEFTOVER = "${PREFIX_JSON}leftover_"
        private const val PREFIX_LOCAL_ONLY = "${PREFIX_JSON}localonly_"

        fun jsonETagKey(noteId: String) = "$PREFIX_JSON$noteId"

        /** Wert: ETag und Ordner aus dem Body, durch einen Zeilenumbruch getrennt ([getLocalOnly]). */
        fun localOnlyKey(noteId: String) = "$PREFIX_LOCAL_ONLY$noteId"

        fun contentHashKey(noteId: String) = "content_hash_$noteId"

        fun baseHashKey(noteId: String) = "content_hash_base_$noteId"
    }

    fun getJsonETag(noteId: String): String? = prefs.getString("$PREFIX_JSON$noteId", null)

    fun getMdETag(noteId: String): String? = prefs.getString("$PREFIX_MD$noteId", null)

    /**
     * 🆕 v2.19.0: Volle URL, unter der die MD-Kopie der Notiz zuletzt lag. Überlebt
     * [clearForNote] bewusst (läuft auch nach Downloads), damit ein Export die alte Kopie findet.
     *
     * 🐛 #211: Bis v2.28.0-beta5 stand der Dateiname unkodiert darin. Für `abc #1.md` bekam der Server `abc `, für
     * `50%41.md` `50A.md`. Zurück kommt immer der Pfad, unter dem die Datei wirklich liegt, und `null`, wenn die URL auf
     * einen Ordner zeigt (`#test.md`).
     */
    fun getMdPath(noteId: String): String? {
        val stored = storedMdPath(noteId) ?: return null
        val name = sentFileName(stored)?.takeIf { it.isNotEmpty() } ?: return null
        return stored.substringBeforeLast('/') + "/" + SyncUrlBuilder.encodeSegment(name)
    }

    private fun storedMdPath(noteId: String): String? = prefs.getString("$PREFIX_MD_PATH$noteId", null)

    /** Dateiname, den der Server für [url] bekommt, dekodiert. Leer, wenn sie auf einen Ordner zeigt. */
    private fun sentFileName(url: String): String? = url.toHttpUrlOrNull()?.pathSegments?.last()

    /** 🐛 #211: Heißt die Kopie wegen der unkodierten URL anders als die Notiz? Der nächste Export schreibt sie neu. */
    fun isMdCopyMisnamed(noteId: String): Boolean {
        val stored = storedMdPath(noteId) ?: return false
        val name = stored.substringAfterLast('/')
        val sent = sentFileName(stored)
        return name != sent && name != sent?.let(SyncUrlBuilder::encodeSegment)
    }

    fun misnamedMdCopies(): Set<String> = prefs.all.keys.filter { it.startsWith(PREFIX_MD_PATH) }
        .map { it.removePrefix(PREFIX_MD_PATH) }
        .filterTo(mutableSetOf(), ::isMdCopyMisnamed)

    fun setMdPath(noteId: String, url: String) = prefs.edit { putString("$PREFIX_MD_PATH$noteId", url) }

    fun clearMdPath(noteId: String) = prefs.edit { remove("$PREFIX_MD_PATH$noteId") }

    /**
     * 🆕 v2.28.0: ETag der Markdown-Kopie, wegen der die Notiz auf Konflikt steht: Sie ist nur ein Anfang der Notiz
     * ([MarkdownSyncManager.isBeginningOfCopy]). Leer, wenn der Server keinen nennt. Die Datei liegt unter [getMdPath].
     */
    fun getHeldMd(noteId: String): String? = prefs.getString("$PREFIX_MD_HELD$noteId", null)

    fun setHeldMd(noteId: String, etag: String?) = prefs.edit { putString("$PREFIX_MD_HELD$noteId", etag.orEmpty()) }

    fun clearHeldMd(noteId: String) = prefs.edit { remove("$PREFIX_MD_HELD$noteId") }

    /** „Meine behalten“: Der nächste Export schreibt die Kopie neu, und der Import übergeht die abgelehnte Fassung. */
    fun rejectHeldMd(noteId: String) {
        val rejected = getHeldMd(noteId)
        prefs.edit {
            remove("$PREFIX_MD_HELD$noteId")
            remove("content_hash_md_$noteId")
            if (!rejected.isNullOrEmpty()) putString("$PREFIX_MD$noteId", rejected)
        }
    }

    fun getBaseHash(noteId: String): String? = prefs.getString(baseHashKey(noteId), null)

    /** ETags der Zweitkopien, deren Inhalt schon geprüft ist. */
    fun getLeftovers(noteId: String): List<String> = prefs.getString("$PREFIX_LEFTOVER$noteId", null)?.lines().orEmpty()

    fun setLeftovers(noteId: String, etags: List<String>) = prefs.edit {
        if (etags.isEmpty()) remove("$PREFIX_LEFTOVER$noteId") else putString("$PREFIX_LEFTOVER$noteId", etags.joinToString("\n"))
    }

    /**
     * 🆕 v2.27.0 (E2EE-Slice 3): ETag und Ordner der Fassung, die zuletzt in einem hier nur-lokalen Ordner lag.
     * Im E2EE-Layout steht der Ordner nur im Body, ohne diesen Eintrag kostete die Notiz jeden Sync ein GET.
     */
    fun getLocalOnly(noteId: String): Pair<String, String>? =
        prefs.getString(localOnlyKey(noteId), null)?.split('\n', limit = 2)?.takeIf { it.size == 2 }?.let { it[0] to it[1] }

    /**
     * Batch-updates E-Tags. Keys must include the full prefix (e.g. "etag_json_<id>").
     * Null values remove the corresponding key.
     */
    fun batchUpdate(updates: Map<String, String?>) {
        try {
            var putCount = 0
            var removeCount = 0

            prefs.edit {
                updates.forEach { (key, value) ->
                    if (value != null) {
                        putString(key, value)
                        putCount++
                    } else {
                        remove(key)
                        removeCount++
                    }
                }
            }
            Logger.d(TAG, "⚡ Batch-updated E-Tags: $putCount saved, $removeCount removed")
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to batch-update E-Tags", e)
        }
    }

    /** Removes cached E-Tags for a specific note (json + markdown). */
    fun clearForNote(noteId: String) {
        prefs.edit {
            remove("$PREFIX_JSON$noteId")
            remove("$PREFIX_MD$noteId")
        }
    }
}
