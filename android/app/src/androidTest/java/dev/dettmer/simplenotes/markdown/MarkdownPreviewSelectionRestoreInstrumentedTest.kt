package dev.dettmer.simplenotes.markdown

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Lesemodus: Drehen oder Aufklappen mit markiertem Text darf nicht abstürzen. */
@RunWith(AndroidJUnit4::class)
class MarkdownPreviewSelectionRestoreInstrumentedTest {
    @get:Rule val composeTestRule = createComposeRule()

    @Test fun recreation_with_a_selection_across_paragraphs_does_not_crash() {
        var taps = 0
        val restoration = StateRestorationTester(composeTestRule)
        restoration.setContent {
            MarkdownPreview(blocks = MarkdownEngine.parse("first paragraph\n\n# second heading"), onTextTap = { taps++ })
        }
        val distance = with(composeTestRule) {
            onNodeWithText("second heading").fetchSemanticsNode().boundsInRoot.center.y -
                onNodeWithText("first paragraph").fetchSemanticsNode().boundsInRoot.center.y
        }
        composeTestRule.onNodeWithText("first paragraph").performTouchInput {
            down(centerLeft.copy(x = 10f))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(10) { moveBy(Offset(5f, distance / 10)) }
            up()
        }
        composeTestRule.waitForIdle()
        assertTrue("long press must select, not edit", taps == 0)

        restoration.emulateSavedInstanceStateRestore()

        composeTestRule.onNodeWithText("second heading").assertExists()
    }
}
