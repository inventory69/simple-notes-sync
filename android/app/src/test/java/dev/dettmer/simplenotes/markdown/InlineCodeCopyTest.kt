package dev.dettmer.simplenotes.markdown

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Was ein Tipp auf `Code` in der Vorschau kopiert, steht als Annotation am Text. */
class InlineCodeCopyTest {
    private fun copyTexts(text: String): List<String> {
        val parsed = parseInlineFormattingWithColors(text, Color.Blue, Color.Gray, Color.Black)
        return parsed.getStringAnnotations(INLINE_CODE_TAG, 0, parsed.length).map { it.item }
    }

    @Test fun `each code span carries its own text without backticks`() {
        assertEquals(listOf("ls -la", "git **status**"), copyTexts("run `ls -la`, then `git **status**` now"))
    }

    @Test fun `a long code span is copied without layout marks`() {
        val code = "x".repeat(2_500)
        val copied = copyTexts("`$code`")
        assertTrue(copied.isNotEmpty())
        assertTrue(copied.all { it == code })
    }
}
