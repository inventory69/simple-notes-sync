package dev.dettmer.simplenotes.markdown

/**
 * Bild-Attachments v2: Größe/Ausrichtung leben als Pipe-Tokens im Alt-Text
 * (Obsidian-Style), z.B. `![Sonnenuntergang|50%|right](.assets/x.webp)`.
 * Damit bleibt der Alt-Text `[^\]]*` in allen Asset-Regexes — null Regex-Änderung
 * für GC/Sync/Share/Extraktion, jeder CommonMark-Renderer rendert das Bild weiter.
 */
enum class ImageAlign { LEFT, CENTER, RIGHT, INLINE }

data class ImageAltInfo(val cleanAlt: String, val sizePercent: Int, val align: ImageAlign)

private const val DEFAULT_SIZE_PERCENT = 50
private val DEFAULT_ALIGN = ImageAlign.CENTER
private const val MIN_SIZE_PERCENT = 1
private const val MAX_SIZE_PERCENT = 100
private val SIZE_TOKEN_REGEX = Regex("""^\d{1,3}%$""")

/** Alt an `|` splitten; Größe/Ausrichtung-Segmente rausziehen (last wins), Rest bleibt Clean-Alt. */
fun parseImageAlt(rawAlt: String): ImageAltInfo {
    if (rawAlt.isEmpty()) return ImageAltInfo("", DEFAULT_SIZE_PERCENT, DEFAULT_ALIGN)

    var sizePercent = DEFAULT_SIZE_PERCENT
    var align = DEFAULT_ALIGN
    val cleanSegments = mutableListOf<String>()

    for (segment in rawAlt.split("|")) {
        val alignValue = ImageAlign.entries.firstOrNull { it.name.equals(segment, ignoreCase = true) }
        when {
            SIZE_TOKEN_REGEX.matches(segment) ->
                sizePercent = segment.dropLast(1).toInt().coerceIn(MIN_SIZE_PERCENT, MAX_SIZE_PERCENT)
            alignValue != null -> align = alignValue
            else -> cleanSegments.add(segment)
        }
    }

    return ImageAltInfo(cleanSegments.joinToString("|"), sizePercent, align)
}

/** Inverse von [parseImageAlt]. Lässt Default-Tokens (100%, center) weg. */
fun buildImageAlt(cleanAlt: String, sizePercent: Int, align: ImageAlign): String {
    val tokens = buildList {
        if (sizePercent != DEFAULT_SIZE_PERCENT) add("$sizePercent%")
        if (align != DEFAULT_ALIGN) add(align.name.lowercase())
    }
    return if (tokens.isEmpty()) cleanAlt else (listOf(cleanAlt) + tokens).joinToString("|")
}

/**
 * Berechnet den Text-Replace für den [ordinal]-ten Bild-Link (Index in
 * `IMAGE_REGEX.findAll(text)` über den Gesamttext) auf neue Größe/Ausrichtung.
 * Asset-Name-Mismatch oder Ordinal außerhalb des Bereichs → `null` (stiller No-op
 * statt eines falschen Links, z.B. wenn der Text sich zwischen Öffnen des
 * Long-Press-Menüs und Auswahl geändert hat).
 */
fun computeImageRewrite(
    text: String,
    ordinal: Int,
    assetName: String,
    sizePercent: Int,
    align: ImageAlign,
    cleanAlt: String? = null
): Pair<IntRange, String>? {
    val match = MarkdownEngine.IMAGE_REGEX.findAll(text).elementAtOrNull(ordinal) ?: return null
    if (match.groupValues[2] != assetName) return null

    val resolvedCleanAlt = cleanAlt ?: parseImageAlt(match.groupValues[1]).cleanAlt
    val newAlt = buildImageAlt(resolvedCleanAlt, sizePercent, align)
    return match.range to "![$newAlt](.assets/$assetName)"
}

private val INLINE_CODE_REGEX = Regex("`[^`]+`")

/**
 * Bild-Links in [text] ohne Beispiele in Code, also in Inline-Code wie `` `![](.assets/x.jpg)` `` und in ```-Blöcken.
 * Die einzige Stelle für diese Regel. Der Desktop zählt genauso, die Fälle in `ImagesOutsideCodeTest` gelten für beide.
 */
internal fun imagesOutsideCode(text: String): Sequence<MatchResult> {
    val images = MarkdownEngine.IMAGE_REGEX.findAll(text)
    if ('`' !in text) return images
    val code = codeRanges(text)
    return images.filter { image -> code.none { image.range.first in it } }
}

/** Ein offener Block reicht bis zum Ende, wie in [MarkdownEngine.parse]. */
private fun codeRanges(text: String): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    var blockStart = -1
    var pos = 0
    for (line in text.split('\n')) {
        val fence = line.trimStart().startsWith("```")
        when {
            fence && blockStart < 0 -> blockStart = pos
            fence -> {
                ranges += blockStart..pos + line.length
                blockStart = -1
            }
            blockStart < 0 -> INLINE_CODE_REGEX.findAll(line).mapTo(ranges) { it.range.first + pos..it.range.last + pos }
        }
        pos += line.length + 1
    }
    if (blockStart >= 0) ranges += blockStart..text.length
    return ranges
}
