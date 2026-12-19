package dev.dettmer.simplenotes.crypto

import dev.dettmer.simplenotes.sync.TEST_KEY
import dev.dettmer.simplenotes.sync.TEST_MARKER
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** [E2eeState.of]: Marker, Schlüssel und Layout-Flag ergeben genau einen Zustand, nur zwei davon dürfen syncen. */
class E2eeStateTest {
    private val otherKey = ByteArray(E2eeCrypto.KEY_BYTES) { 1 }

    @Test fun `no marker, no key, no flag is plaintext and passes bytes through`() {
        val state = E2eeState.of(null, null, enabled = false)
        assertEquals(E2eeState.Plain, state)
        assertArrayEquals(byteArrayOf(1, 2), state.seal("note:x", byteArrayOf(1, 2)))
        assertArrayEquals(byteArrayOf(1, 2), state.open("note:x", byteArrayOf(1, 2)))
    }

    @Test fun `marker with the fitting key unlocks, sealed bytes open only in their context`() {
        val state = E2eeState.of(TEST_MARKER, TEST_KEY, enabled = true)
        assertTrue(state is E2eeState.Unlocked)
        val sealed = state.seal("note:a", "Hallo".toByteArray())
        assertEquals("SNC1", sealed.copyOf(4).decodeToString())
        assertEquals("Hallo", state.open("note:a", sealed).decodeToString())
        assertThrows(E2eeException::class.java) { state.open("note:b", sealed) }
        assertThrows(E2eeException::class.java) { state.open("note:a", "Hallo".toByteArray()) }
    }

    @Test fun `marker without a fitting key, without the flag or broken is locked`() {
        assertEquals(E2eeState.Locked, E2eeState.of(TEST_MARKER, null, enabled = true))
        assertEquals("canary", E2eeState.Locked, E2eeState.of(TEST_MARKER, otherKey, enabled = true))
        assertEquals("prefs from an old backup", E2eeState.Locked, E2eeState.of(TEST_MARKER, TEST_KEY, enabled = false))
        assertEquals(E2eeState.Locked, E2eeState.of("""{"format":"simple-notes-e2ee"}""", TEST_KEY, enabled = true))
        assertEquals(E2eeState.Locked, E2eeState.of("""{"format":"simple-notes-e2ee","version":0}""", TEST_KEY, enabled = true))
    }

    @Test fun `key or flag without a marker is marker gone, never plaintext`() {
        assertEquals(E2eeState.MarkerGone, E2eeState.of(null, TEST_KEY, enabled = true))
        assertEquals(E2eeState.MarkerGone, E2eeState.of(null, TEST_KEY, enabled = false))
        assertEquals("restored device without key", E2eeState.MarkerGone, E2eeState.of(null, null, enabled = true))
    }

    @Test fun `a newer marker version asks for an update`() {
        val newer = TEST_MARKER.replace("\"version\":1", "\"version\":2")
        assertEquals(E2eeState.NewerVersion, E2eeState.of(newer, TEST_KEY, enabled = true))
        assertEquals(E2eeState.NewerVersion, E2eeState.of(newer, null, enabled = false))
    }

    @Test fun `only plaintext and unlocked may sync, the others neither seal nor open`() {
        assertTrue(E2eeState.Plain.canSync)
        assertTrue(E2eeState.Unlocked(TEST_KEY).canSync)
        for (state in listOf(E2eeState.Locked, E2eeState.MarkerGone, E2eeState.NewerVersion)) {
            assertFalse("$state", state.canSync)
            assertThrows("$state", E2eeException::class.java) { state.seal("note:a", byteArrayOf(1)) }
            assertThrows("$state", E2eeException::class.java) { state.open("note:a", byteArrayOf(1)) }
        }
    }
}
