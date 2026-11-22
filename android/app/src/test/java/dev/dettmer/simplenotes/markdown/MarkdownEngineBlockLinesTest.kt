package dev.dettmer.simplenotes.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** E10 Stufe 2: Ein Tipp im Lesemodus findet den getippten Block im Quelltext wieder. */
class MarkdownEngineBlockLinesTest {
    private val text = listOf(
        "# Titel", // 0
        "",
        "Absatz eins", // 2
        "geht weiter",
        "",
        "| a | b |", // 5
        "|---|---|",
        "| 1 | 2 |",
        "", // 8: drei Leerzeilen, die erste trennt nur
        "",
        "",
        "Text ![x](.assets/bild.webp)", // 11: Absatz und Bild auf einer Zeile
        "```", // 12
        "code",
        "```"
    ).joinToString("\n")

    @Test fun `each block covers its own source lines without trailing blanks`() {
        val ranges = (0 until MarkdownEngine.parse(text).size).map { MarkdownEngine.blockLines(text, it) }

        assertEquals(listOf(0..0, 2..3, 5..7, 8..8, 11..11, 11..11, 12..14), ranges)
    }

    @Test fun `an unknown block has no lines`() {
        assertNull(MarkdownEngine.blockLines(text, -1))
        assertNull(MarkdownEngine.blockLines(text, 99))
    }
}
