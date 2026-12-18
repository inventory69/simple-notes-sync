package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.TrashManager
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * `folders.json` und `deletions.json` teilen sich alle Geräte. Scheitert das Lesen (5xx, Timeout),
 * darf das Gerät seinen Stand nicht als den ganzen hochladen: bis v2.27.0 galt ein Lesefehler als
 * leere Datei, der folgende PUT löschte die Einträge der anderen Geräte. Auf dem Desktop gefunden.
 */
class WebDavSyncServiceSharedFileReadErrorTest {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness

    private val anchor = Note(title = "Anker", content = "x", deviceId = "test")
    private val first = Note(title = "Erste", content = "x", deviceId = "test")
    private val second = Note(title = "Zweite", content = "x", deviceId = "test")

    @Before fun setUp() {
        phone = SyncHarness()
        tablet = SyncHarness().apply { useServerOf(phone) }
    }

    @After fun tearDown() {
        tablet.close()
        phone.close()
    }

    private suspend fun TestScope.sync(vararg devices: SyncHarness) = devices.forEach {
        assertTrue(it.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null).isSuccess)
    }

    private fun folders(device: SyncHarness) = FolderStore(device.context)

    private fun trash(device: SyncHarness) =
        TrashManager(device.storage, PendingServerDeletions(device.context), folders(device))

    private suspend fun purge(device: SyncHarness, note: Note) {
        trash(device).moveToTrash(listOf(note))
        trash(device).purge(listOf(device.storage.loadNote(note.id)!!))
    }

    @Test fun `an unreadable folders json is not overwritten`() = runTest {
        phone.storage.saveNote(anchor)
        sync(phone, tablet)
        folders(phone).addFolder("Arbeit")
        sync(phone)
        folders(tablet).addFolder("Zuhause")

        phone.dav.respond(FOLDERS, 503, method = "GET")
        sync(tablet)
        assertTrue("Ordner des anderen Geräts weg", "Arbeit" in phone.dav.text(FOLDERS).orEmpty())

        phone.dav.respondNormally(FOLDERS)
        sync(tablet, phone)
        assertEquals(setOf("Arbeit", "Zuhause"), folders(phone).load().toSet())
        assertEquals(setOf("Arbeit", "Zuhause"), folders(tablet).load().toSet())
    }

    @Test fun `an unreadable deletions json is not overwritten`() = runTest {
        listOf(anchor, first, second).forEach { phone.storage.saveNote(it) }
        sync(phone, tablet)
        purge(tablet, first)
        sync(tablet)
        assertTrue(first.id in phone.dav.text(DELETIONS).orEmpty())

        purge(phone, second)
        phone.dav.respond(DELETIONS, 503, method = "GET")
        sync(phone)

        assertFalse(phone.dav.exists("/notes/${second.id}.json"))
        assertTrue("Löschung des anderen Geräts weg", first.id in phone.dav.text(DELETIONS).orEmpty())
    }

    private companion object {
        const val FOLDERS = "/notes/folders.json"
        const val DELETIONS = "/notes/deletions.json"
    }
}
