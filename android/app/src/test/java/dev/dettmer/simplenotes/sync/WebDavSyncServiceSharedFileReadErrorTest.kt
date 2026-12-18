package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.TrashManager
import dev.dettmer.simplenotes.utils.ActivityLog
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    // ── E2EE-Slice 4: Nicht entschlüsselbar zählt wie nicht lesbar ──────────────────────────────────────────────

    private fun encryptBoth() {
        phone.encrypt()
        tablet.encrypt(markerOn = null)
    }

    /** Klartext, den der Serverbetreiber in den E2EE-Ordner legt. Er darf weder gelten noch überschrieben werden. */
    @Test fun `an undecryptable folders json is neither used nor overwritten`() = runTest {
        encryptBoth()
        phone.storage.saveNote(anchor)
        sync(phone, tablet)
        val injected = """[{"name":"Fremd","color":null,"updatedAt":9999999999999,"deleted":false}]"""
        phone.dav.putFile(E2EE_FOLDERS, injected)
        folders(tablet).addFolder("Zuhause")

        sync(tablet)

        assertEquals(injected, phone.dav.text(E2EE_FOLDERS))
        assertEquals(listOf("Zuhause"), folders(tablet).load())
    }

    @Test fun `an undecryptable deletions json is not overwritten`() = runTest {
        encryptBoth()
        listOf(anchor, first).forEach { phone.storage.saveNote(it) }
        sync(phone, tablet)
        val injected = """{"deletedNotes":{}}"""
        phone.dav.putFile(E2EE_DELETIONS, injected)

        purge(tablet, first)
        sync(tablet)

        assertFalse(phone.dav.exists("/notes-e2ee/${first.id}.json"))
        assertEquals(injected, phone.dav.text(E2EE_DELETIONS))
    }

    /** Überspringen, zählen, nichts lokal, kein ETag. Die ID bleibt im Listing, die Notiz gilt nicht als gelöscht. */
    @Test fun `an undecryptable note is skipped and counted, the local copy stays`() = runTest {
        encryptBoth()
        listOf(anchor, first).forEach { phone.storage.saveNote(it) }
        sync(phone, tablet)
        val etagBefore = ETagCache(tablet.prefs).getJsonETag(first.id)
        val path = "/notes-e2ee/${first.id}.json"
        val encrypted = phone.dav.bytes(path)!!
        phone.dav.putFile(path, first.copy(content = "vom Server untergeschoben").toJson())

        val result = tablet.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)

        assertTrue(result.isSuccess)
        assertEquals(1, result.undecryptableCount)
        assertTrue(result.isWarning)
        val urls = SyncUrlBuilder(tablet.prefs)
        assertEquals(setOf(first.id), E2eeGate.undecryptableIds(tablet.prefs, urls))
        sync(tablet)
        val entry = tablet.activityLog().single { it.op == ActivityLog.Op.DECRYPT_FAIL }
        assertEquals(first.id, entry.id)
        assertEquals(ActivityLog.deviceDisplayName(), entry.dev)
        val local = tablet.storage.loadNote(first.id)!!
        assertEquals("x", local.content)
        assertEquals(SyncStatus.SYNCED, local.syncStatus)
        assertNull(local.trashedAt)
        assertEquals(etagBefore, ETagCache(tablet.prefs).getJsonETag(first.id))

        phone.dav.respond(path, 503, method = "GET")
        sync(tablet)
        assertEquals(setOf(first.id), E2eeGate.undecryptableIds(tablet.prefs, urls))
        phone.dav.respondNormally(path)
        phone.dav.putFile(path, encrypted)
        sync(tablet)
        assertTrue(E2eeGate.undecryptableIds(tablet.prefs, urls).isEmpty())
    }

    private companion object {
        const val FOLDERS = "/notes/folders.json"
        const val DELETIONS = "/notes/deletions.json"
        const val E2EE_FOLDERS = "/notes-e2ee/folders.json"
        const val E2EE_DELETIONS = "/notes-e2ee/deletions.json"
    }
}
