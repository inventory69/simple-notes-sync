package dev.dettmer.simplenotes.markdown

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.dettmer.simplenotes.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Lesemodus: Tipp auf Code kopiert und öffnet dabei nicht das Bearbeiten. */
@RunWith(AndroidJUnit4::class)
class MarkdownPreviewCopyCodeInstrumentedTest {
    @get:Rule val composeTestRule = createComposeRule()

    private val copied = mutableListOf<String>()
    private var confirmations = 0
    private var textTaps = 0

    private val clipboard = object : Clipboard {
        override suspend fun getClipEntry(): ClipEntry? = null

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            copied += clipEntry!!.clipData.getItemAt(0).text.toString()
        }

        @Deprecated("Teil der Schnittstelle, hier ungenutzt")
        @Suppress("DEPRECATION")
        override val nativeClipboard: androidx.compose.ui.platform.NativeClipboard get() = error("unused")
    }

    private fun show(content: String) = composeTestRule.setContent {
        CompositionLocalProvider(LocalClipboard provides clipboard) {
            MarkdownPreview(
                blocks = MarkdownEngine.parse(content),
                onCodeCopied = { confirmations++ },
                onTextTap = { textTaps++ }
            )
        }
    }

    private fun settle() {
        composeTestRule.mainClock.advanceTimeBy(1_000)
        composeTestRule.waitForIdle()
    }

    @Test fun tap_on_inline_code_copies_it_and_tap_beside_it_edits() {
        show("`ls -la` plain")
        composeTestRule.onNodeWithText("ls -la plain").performTouchInput { click(centerLeft.copy(x = 10f)) }
        settle()
        assertEquals(listOf("ls -la"), copied)
        assertEquals(1, confirmations)
        assertEquals(0, textTaps)

        composeTestRule.onNodeWithText("ls -la plain").performTouchInput { click(centerRight.copy(x = right - 10f)) }
        settle()
        assertEquals(1, copied.size)
        assertEquals(1, textTaps)
    }

    @Test fun code_in_headings_lists_and_tables_is_copied() {
        show("# `id`\n\n- `pwd`\n\n- [ ] `date`\n\n| a |\n|---|\n| `whoami` |")
        composeTestRule.onNodeWithText("id").performTouchInput { click(centerLeft.copy(x = 10f)) }
        composeTestRule.onNodeWithText("pwd", substring = true).performTouchInput { click(centerRight.copy(x = right - 10f)) }
        composeTestRule.onNodeWithText("date").performTouchInput { click(centerLeft.copy(x = 10f)) }
        composeTestRule.onNodeWithText("whoami").performTouchInput { click(centerLeft.copy(x = 40f)) }
        settle()
        assertEquals(listOf("id", "pwd", "date", "whoami"), copied)
        assertEquals(0, textTaps)
    }

    @Test fun talkback_gets_a_copy_action() {
        show("`ls -la`")
        val action = composeTestRule.onNodeWithText("ls -la").fetchSemanticsNode().config[SemanticsActions.CustomActions].single()
        composeTestRule.runOnIdle { action.action() }
        settle()
        assertEquals(listOf("ls -la"), copied)
    }

    @Test fun block_icon_copies_and_tap_into_the_block_still_edits() {
        show("```\necho 1\necho 2\n```")
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.markdown_code_copy_cd)
        composeTestRule.onNodeWithContentDescription(label).performClick()
        composeTestRule.mainClock.advanceTimeBy(1_000)
        composeTestRule.runOnIdle {
            assertEquals(listOf("echo 1\necho 2"), copied)
            assertEquals(0, textTaps)
        }
        composeTestRule.onNodeWithText("echo 1", substring = true).performClick()
        composeTestRule.mainClock.advanceTimeBy(1_000)
        composeTestRule.runOnIdle {
            assertEquals(1, copied.size)
            assertEquals(1, textTaps)
        }
    }

    /** Ohne Auswahl öffnete der Tipp danach das Bearbeiten bzw. kopierte; mit Auswahl hebt er nur sie auf. */
    @Test fun long_press_on_code_still_selects_text() {
        show("`selectable`\n\nplain")
        composeTestRule.onNodeWithText("selectable").performTouchInput { longClick(centerLeft.copy(x = 30f)) }
        settle()
        composeTestRule.onNodeWithText("selectable").performTouchInput { click(centerLeft.copy(x = 30f)) }
        settle()
        assertEquals(emptyList<String>(), copied)
        assertEquals(0, textTaps)
    }
}
