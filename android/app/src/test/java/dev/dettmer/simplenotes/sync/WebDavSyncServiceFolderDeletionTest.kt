package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NoteMutations
import dev.dettmer.simplenotes.storage.TrashManager
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Ordner samt Notizen gelöscht, auf zwei Geräten. Die Notiz lebt im Papierkorb weiter, nur ihr alter
 * Server-Pfad muss weg. Bis v2.25.0 stand sie dafür im geteilten Lösch-Ledger, andere Geräte zeigten
 * sie danach weder in der Liste noch im Papierkorb.
 */
class WebDavSyncServiceFolderDeletionTest {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness

    private val anchor = Note(title = "Anker", content = "x", deviceId = "test")
    private val filed = Note(title = "Abgelegt", content = "x", deviceId = "test", folderName = FOLDER)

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

    private fun queue(device: SyncHarness) = PendingServerDeletions(device.context)

    private fun trash(device: SyncHarness) = TrashManager(device.storage, queue(device), folders(device))

    private fun mutations(device: SyncHarness) = NoteMutations(device.storage, folders(device), queue(device))

    private suspend fun SyncHarness.note(note: Note = filed) = storage.loadNote(note.id)

    private fun serverHas(folder: String?, note: Note = filed) =
        phone.dav.exists("/notes/${folder?.let { "$it/" }.orEmpty()}${note.id}.json")

    private fun ledger() = phone.dav.text("/notes/deletions.json").orEmpty()

    /** Beide Geräte haben den Ordner mit der Notiz. */
    private suspend fun TestScope.everywhere() {
        folders(phone).addFolder(FOLDER)
        phone.storage.saveNote(anchor)
        phone.storage.saveNote(filed)
        sync(phone, tablet)
        assertEquals(FOLDER, tablet.note()!!.folderName)
        assertEquals(listOf(FOLDER), folders(tablet).load())
    }

    /** Wie MainTrash.deleteSelection ohne "Notizen behalten", nach Ablauf des Undo-Fensters. */
    private suspend fun deleteFolderWithNotes(): List<Note> {
        val before = trash(phone).moveToTrash(listOf(filed), toRootFrom = setOf(FOLDER))
        folders(phone).deleteFolder(FOLDER)
        trash(phone).queueOldPathDeletions(before, setOf(FOLDER))
        return before
    }

    /** Wie MainTrash.undoDeleteSelection. */
    private suspend fun undo(before: List<Note>) {
        trash(phone).undoMoveToTrash(before)
        folders(phone).addFolder(FOLDER)
    }

    private suspend fun assertInTrash(device: SyncHarness) {
        val note = device.note()!!
        assertNotNull("nicht im Papierkorb", note.trashedAt)
        assertNull("noch im gelöschten Ordner", note.folderName)
        assertEquals(SyncStatus.SYNCED, note.syncStatus)
        assertEquals(emptyList<String>(), folders(device).load())
    }

    private suspend fun assertBackInFolder(device: SyncHarness) {
        val note = device.note()!!
        assertNull("im Papierkorb", note.trashedAt)
        assertEquals(FOLDER, note.folderName)
        assertEquals(SyncStatus.SYNCED, note.syncStatus)
        assertEquals(listOf(FOLDER), folders(device).load())
    }

    @Test fun `a note deleted with its folder lands in the trash of every device`() = runTest {
        everywhere()
        deleteFolderWithNotes()

        repeat(2) {
            sync(phone, tablet)
            assertInTrash(phone)
            assertInTrash(tablet)
        }

        assertTrue(serverHas(null))
        assertFalse(serverHas(FOLDER))
        assertFalse("lebt noch, gehört nicht in den Ledger", filed.id in ledger())
        assertTrue(queue(phone).isEmpty())
    }

    // Bis v2.25.0 stand die Notiz im Ledger, das andere Gerät behielt sie unsichtbar im gelöschten Ordner.
    @Test fun `a device where the note went missing finds it in the trash after the update`() = runTest {
        everywhere()
        trash(phone).moveToTrash(listOf(filed), toRootFrom = setOf(FOLDER))
        folders(phone).deleteFolder(FOLDER)
        queue(phone).add(listOf(PendingServerDeletions.PendingDeletion(filed.id, FOLDER)))
        sync(phone)
        // Seit v2.28.0 streicht der Upload den Eintrag wieder, darum von Hand wie damals.
        assertFalse(filed.id in ledger())
        phone.dav.putFile("/notes/deletions.json", DeletionTracker().apply { addDeletion(filed.id, "phone") }.toJson())

        repeat(2) {
            sync(tablet, phone)
            assertInTrash(tablet)
            assertInTrash(phone)
        }
    }

    @Test fun `restoring it on the other device brings it back everywhere`() = runTest {
        everywhere()
        deleteFolderWithNotes()
        sync(phone, tablet)

        trash(tablet).restore(tablet.note()!!, folders(tablet).load())
        repeat(2) { sync(tablet, phone) }

        listOf(phone, tablet).forEach {
            assertNull(it.note()!!.trashedAt)
            assertNull(it.note()!!.folderName)
        }
    }

    @Test fun `purged before the next sync it leaves no copy in the old folder`() = runTest {
        everywhere()
        deleteFolderWithNotes()
        trash(phone).purge(listOf(phone.note()!!))

        repeat(2) { sync(phone, tablet) }

        assertGoneEverywhere()
    }

    @Test fun `moved and purged before the next sync it leaves no copy in the old folder`() = runTest {
        everywhere()
        mutations(phone).moveNotes(listOf(filed.id), "Neu")
        trash(phone).moveToTrash(listOf(filed))
        trash(phone).purge(listOf(phone.note()!!))

        repeat(2) { sync(phone, tablet) }

        assertGoneEverywhere()
    }

    @Test fun `moved, synced, moved again and purged leaves no copy anywhere`() = runTest {
        everywhere()
        mutations(phone).moveNotes(listOf(filed.id), "Neu")
        sync(phone)
        assertTrue(serverHas("Neu"))
        mutations(phone).moveNotes(listOf(filed.id), "Dritter")
        trash(phone).moveToTrash(listOf(filed))
        trash(phone).purge(listOf(phone.note()!!))

        repeat(2) { sync(phone, tablet) }

        assertFalse(serverHas("Neu"))
        assertGoneEverywhere()
    }

    private suspend fun assertGoneEverywhere() {
        assertFalse(serverHas(FOLDER))
        assertFalse(serverHas(null))
        assertTrue(filed.id in ledger())
        assertNull(phone.note())
        assertNull(tablet.note())
        assertTrue(queue(phone).isEmpty())
    }

    @Test fun `undo before the sync keeps note and folder`() = runTest {
        everywhere()
        val before = deleteFolderWithNotes()
        undo(before)

        repeat(2) {
            sync(phone, tablet)
            assertBackInFolder(phone)
            assertBackInFolder(tablet)
        }

        assertTrue(serverHas(FOLDER))
        assertFalse(serverHas(null))
        assertTrue(queue(phone).isEmpty())
    }

    // Die Snackbar steht 10 s, der Sync startet schon nach 3,5 s.
    @Test fun `undo after the sync keeps note and folder`() = runTest {
        everywhere()
        val before = deleteFolderWithNotes()
        sync(phone, tablet)
        undo(before)

        repeat(2) { sync(phone, tablet) }

        assertBackInFolder(phone)
        assertBackInFolder(tablet)
        assertTrue(serverHas(FOLDER))
        assertFalse("Papierkorb-Kopie auf Root", serverHas(null))
        assertTrue(queue(phone).isEmpty())
    }

    @Test fun `undo after the sync takes a single note out of the trash everywhere`() = runTest {
        everywhere()
        val before = trash(phone).moveToTrash(listOf(filed))
        sync(phone, tablet)
        assertNotNull(tablet.note()!!.trashedAt)
        trash(phone).undoMoveToTrash(before)

        repeat(2) { sync(phone, tablet) }

        assertBackInFolder(phone)
        assertBackInFolder(tablet)
        assertNull(Note.fromJson(phone.dav.text("/notes/$FOLDER/${filed.id}.json")!!)!!.trashedAt)
    }

    /** "Notizen behalten": Die Notiz wandert nach Root, Undo schiebt sie zurück. */
    private fun keptNoteSurvivesUndo(syncBeforeUndo: Boolean) = runTest {
        everywhere()
        val before = phone.note()!!
        mutations(phone).moveNotes(listOf(filed.id), target = null)
        folders(phone).deleteFolder(FOLDER)
        if (syncBeforeUndo) sync(phone, tablet)
        mutations(phone).moveBack(listOf(before), emptySet())
        folders(phone).addFolder(FOLDER)

        repeat(2) { sync(phone, tablet) }

        assertBackInFolder(phone)
        assertBackInFolder(tablet)
        assertTrue(serverHas(FOLDER))
        assertFalse("Kopie auf Root", serverHas(null))
        assertTrue(queue(phone).isEmpty())
    }

    @Test fun `undo before the sync puts a kept note back into its folder`() = keptNoteSurvivesUndo(syncBeforeUndo = false)

    @Test fun `undo after the sync puts a kept note back into its folder`() = keptNoteSurvivesUndo(syncBeforeUndo = true)

    @Test fun `a note moved to a local only folder and back before the sync survives`() = runTest {
        listOf(FOLDER, "Neu").forEach { target ->
            everywhere()
            folders(phone).addFolder("Privat")
            folders(phone).setLocalOnly("Privat", true)
            mutations(phone).moveNotes(listOf(filed.id), "Privat", targetLocalOnly = true)
            mutations(phone).moveNotes(listOf(filed.id), target)

            repeat(2) { sync(phone, tablet) }

            listOf(phone, tablet).forEach {
                assertEquals(target, it.note()?.folderName)
                assertEquals(SyncStatus.SYNCED, it.note()!!.syncStatus)
            }
            assertTrue(serverHas(target))
            assertFalse(filed.id in ledger())
            assertTrue(queue(phone).isEmpty())
        }
    }

    @Test fun `a note moved into a folder that was excluded and included again leaves no old copy`() = runTest {
        everywhere()
        folders(phone).addFolder("Privat")
        folders(phone).setLocalOnly("Privat", true)
        mutations(phone).moveNotes(listOf(filed.id), "Privat", targetLocalOnly = true)
        folders(phone).setLocalOnly("Privat", false)
        mutations(phone).includeInSync(setOf("Privat"))

        repeat(2) { sync(phone, tablet) }

        assertEquals("Privat", tablet.note()?.folderName)
        assertTrue(serverHas("Privat"))
        assertFalse(serverHas(FOLDER))
        assertFalse(filed.id in ledger())
        assertTrue(queue(phone).isEmpty())
    }

    @Test fun `undo after the sync takes a kept note of a local only folder off the server again`() = runTest {
        folders(phone).addFolder(FOLDER)
        folders(phone).setLocalOnly(FOLDER, true)
        phone.storage.saveNote(anchor)
        phone.storage.saveNote(filed.copy(syncStatus = SyncStatus.LOCAL_ONLY))
        sync(phone)
        val before = phone.note()!!
        mutations(phone).moveNotes(listOf(filed.id), target = null)
        folders(phone).deleteFolder(FOLDER, propagateToServer = false)
        sync(phone)
        assertTrue(serverHas(null))
        mutations(phone).moveBack(listOf(before), setOf(FOLDER))
        folders(phone).setLocalOnly(FOLDER, true)
        folders(phone).addFolder(FOLDER, dirty = false)

        repeat(2) { sync(phone, tablet) }

        assertEquals(SyncStatus.LOCAL_ONLY, phone.note()!!.syncStatus)
        assertEquals(FOLDER, phone.note()!!.folderName)
        assertFalse(serverHas(null))
        assertNull(tablet.note())
    }

    @Test fun `folder deleted with keep notes leaves the note in the list of every device`() = runTest {
        everywhere()
        mutations(phone).moveNotes(listOf(filed.id), target = null)
        folders(phone).deleteFolder(FOLDER)

        repeat(2) { sync(phone, tablet) }

        listOf(phone, tablet).forEach {
            assertNull(it.note()!!.trashedAt)
            assertNull(it.note()!!.folderName)
            assertEquals(emptyList<String>(), folders(it).load())
        }
        assertFalse(serverHas(FOLDER))
        assertFalse(filed.id in ledger())
    }

    private companion object {
        const val FOLDER = "Ordner"
    }
}
