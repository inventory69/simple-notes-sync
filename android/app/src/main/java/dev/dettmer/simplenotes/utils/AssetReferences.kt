package dev.dettmer.simplenotes.utils

import dev.dettmer.simplenotes.markdown.imagesOutsideCode
import dev.dettmer.simplenotes.models.Note

/**
 * Extrahiert `.assets/<name>`-Referenzen aus Notiz-Content (Bild-Attachments).
 * Pure Funktionen — kein I/O, dient als Basis für GC (Mark-and-Sweep) und Sync-Diffs.
 */
object AssetReferences {
    private const val NAME_PATTERN = "[A-Za-z0-9][A-Za-z0-9._-]*"
    private val ASSET_LINK_REGEX = Regex("""!\[[^\]]*]\(\.assets/($NAME_PATTERN)\)""")
    private val NAME_REGEX = Regex(NAME_PATTERN)

    fun extractAssetNames(content: String): Set<String> =
        ASSET_LINK_REGEX.findAll(content).map { it.groupValues[1] }.toSet()

    /**
     * Nur die Bilder, die [content] zeigt, ohne Beispiele in Code. Für Fragen an den Nutzer. Aufräumen und Abgleich nehmen
     * [extractAssetNames]: Ein Name zu viel schadet dort nicht, einer zu wenig kostet ein Bild.
     */
    fun extractShownNames(content: String): Set<String> {
        var fenced = false
        return content.lineSequence().flatMapTo(mutableSetOf()) { line ->
            val fence = line.trimStart().startsWith("```")
            if (fence) fenced = !fenced
            if (fence || fenced) emptySequence() else imagesOutsideCode(line).map { it.groupValues[2] }
        }
    }

    /** Über alle Notizen inkl. Trash + Archiv — GC darf referenzierte Assets nie fälschlich löschen. */
    fun extractAllReferenced(notes: List<Note>): Set<String> =
        notes.flatMapTo(mutableSetOf()) { extractAssetNames(it.content) }

    /**
     * Taugt [name] als Dateiname im Asset-Ordner? Schließt Pfade wie `../x` aus.
     * Nullable, weil Gson Non-Null-Typen umgeht (Namen aus Backup-Dateien).
     */
    fun isValidName(name: String?): Boolean = name != null && NAME_REGEX.matches(name)
}
