package dev.dettmer.simplenotes.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

/** Text im gespeicherten Zustand beendet die App beim Verlassen langer Notizen (TransactionTooLargeException). */
class NoteTextSaverTest {
    private fun save(state: TextFieldState): Any = with(noteTextSaver("")) { SaverScope { true }.save(state) }!!

    private fun restore(saved: Any, content: String): Pair<String, TextRange> =
        noteTextSaver(content).restore(saved)!!.let { it.text.toString() to it.selection }

    @Test
    fun `only the cursor is saved, the text comes from the view model`() {
        val saved = save(TextFieldState("some text", TextRange(3, 7)))
        assertEquals(listOf(3, 7), saved)
        assertEquals("some text" to TextRange(3, 7), restore(saved, "some text"))
    }

    @Test
    fun `a shorter version pulls the cursor back into the text`() {
        assertEquals("short" to TextRange(5), restore(save(TextFieldState("a much longer text")), "short"))
    }
}
