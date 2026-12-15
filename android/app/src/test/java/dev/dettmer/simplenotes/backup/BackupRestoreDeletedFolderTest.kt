package dev.dettmer.simplenotes.backup

import android.net.Uri
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NoteMutations
import dev.dettmer.simplenotes.storage.TrashManager
import dev.dettmer.simplenotes.sync.PendingServerDeletions
import dev.dettmer.simplenotes.sync.SyncHarness
import io.mockk.every
import io.mockk.mockk
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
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
 * Gelöschter Ordner aus einem Backup: Er muss auch auf dem Server und den anderen Geräten wieder da sein.
 * Bis v2.25.0 kam er nur lokal zurück, dorthin verschobene Notizen fehlten anderswo in der Liste.
 */
class BackupRestoreDeletedFolderTest {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness
    private val uri = mockk<Uri>()
    private val backupBytes = ByteArrayOutputStream()

    private val anchor = Note(title = "Anker", content = "x", deviceId = "test")
    private val filed = Note(title = "Abgelegt", content = "x", deviceId = "test", folderName = FOLDER)

    @Before fun setUp() {
        phone = SyncHarness()
        tablet = SyncHarness().apply { useServerOf(phone) }
        listOf(phone, tablet).forEach { device ->
            every { device.context.contentResolver.openOutputStream(uri) } returns backupBytes
            every { device.context.contentResolver.openInputStream(uri) } answers { ByteArrayInputStream(backupBytes.toByteArray()) }
        }
    }

    @After fun tearDown() {
        tablet.close()
        phone.close()
    }

    private val TestScope.io get() = UnconfinedTestDispatcher(testScheduler)

    private suspend fun TestScope.sync(vararg devices: SyncHarness) =
        devices.forEach { assertTrue(it.service(io).syncNotes(trigger = null).isSuccess) }

    private suspend fun TestScope.restore(mode: RestoreMode, device: SyncHarness = phone) =
        assertTrue(BackupManager(device.context, io).restoreBackup(uri, mode).success)

    private fun folders(device: SyncHarness) = FolderStore(device.context)

    private fun queue(device: SyncHarness) = PendingServerDeletions(device.context)

    private fun mutations(device: SyncHarness) = NoteMutations(device.storage, folders(device), queue(device))

    private suspend fun SyncHarness.note(note: Note = filed) = storage.loadNote(note.id)

    /** Ordner und Notizen auf beiden Geräten und im Backup. */
    private suspend fun TestScope.syncedAndBackedUp(color: String? = null) {
        folders(phone).addFolder(FOLDER)
        if (color != null) folders(phone).setColor(FOLDER, color)
        phone.storage.saveNote(anchor)
        phone.storage.saveNote(filed)
        // Danach ist der ETag der folders.json gecacht wie im Alltag, der Sync überspringt sie.
        repeat(3) { sync(phone, tablet) }
        assertTrue(BackupManager(phone.context, io).createBackup(uri).success)
        assertEquals(listOf(FOLDER), folders(tablet).load())
    }

    /** "Notizen behalten". */
    private suspend fun TestScope.deleteFolderEverywhere() {
        mutations(phone).moveNotes(listOf(filed.id), target = null)
        folders(phone).deleteFolder(FOLDER)
        repeat(3) { sync(phone, tablet) }
        assertEquals(emptyList<String>(), folders(tablet).load())
    }

    private fun deletedFolderComesBackEverywhere(mode: RestoreMode) = runTest {
        syncedAndBackedUp(color = "#FF0000")
        deleteFolderEverywhere()

        restore(mode)
        repeat(2) { sync(phone, tablet) }
        mutations(phone).moveNotes(listOf(anchor.id), FOLDER)
        // folders.json ändert sich noch einmal, der Merge läuft also auf beiden Geräten.
        folders(tablet).addFolder("Später")
        repeat(2) { sync(tablet, phone) }

        listOf(phone, tablet).forEach { device ->
            assertEquals(listOf(FOLDER, "Später"), folders(device).load())
            assertEquals("#FF0000", folders(device).loadFolders(emptyList()).first().color)
            assertEquals(FOLDER, device.note(anchor)!!.folderName)
        }
    }

    @Test fun `overwrite brings a deleted folder back on every device`() =
        deletedFolderComesBackEverywhere(RestoreMode.OVERWRITE_DUPLICATES)

    @Test fun `replace brings a deleted folder back on every device`() = deletedFolderComesBackEverywhere(RestoreMode.REPLACE)

    @Test fun `a folder created again after the backup stays, although the backup knows it as deleted`() = runTest {
        RestoreMode.entries.forEach { mode ->
            backupBytes.reset()
            syncedAndBackedUp()
            deleteFolderEverywhere()
            backupBytes.reset()
            assertTrue(BackupManager(phone.context, io).createBackup(uri).success)
            mutations(phone).moveNotes(listOf(filed.id), FOLDER)
            repeat(3) { sync(phone, tablet) }

            restore(mode)
            repeat(2) { sync(phone, tablet) }

            listOf(phone, tablet).forEach {
                assertEquals("$mode", listOf(FOLDER), folders(it).load())
                assertEquals("$mode", FOLDER, it.note()!!.folderName)
            }
        }
    }

    @Test fun `merge leaves a deleted folder deleted`() = runTest {
        syncedAndBackedUp()
        deleteFolderEverywhere()
        phone.dav.clearRequests()

        restore(RestoreMode.MERGE)
        sync(phone)

        assertEquals(emptyList<String>(), folders(phone).load())
        assertEquals(emptyList<String>(), phone.dav.writes())
    }

    @Test fun `restore without a deleted folder writes nothing to the server`() = runTest {
        syncedAndBackedUp(color = "#FF0000")

        RestoreMode.entries.forEach { mode ->
            phone.dav.clearRequests()
            restore(mode)
            repeat(2) { sync(phone) }
            assertEquals("$mode", emptyList<String>(), phone.dav.writes())
        }
    }

    /** Ein altes Backup darf weder neuere Farben noch neuere Löschungen anderer Geräte überschreiben. */
    @Test fun `restore keeps a newer color from another device`() = runTest {
        syncedAndBackedUp(color = "#FF0000")
        RestoreMode.entries.forEach { mode ->
            folders(tablet).setColor(FOLDER, "#0000FF")
            sync(tablet)

            restore(mode)
            repeat(2) { sync(phone, tablet) }

            assertEquals("$mode", "#0000FF", folders(phone).loadFolders(emptyList()).single().color)
            assertEquals("$mode", "#0000FF", folders(tablet).loadFolders(emptyList()).single().color)
        }
    }

    @Test fun `restoring a note does not push the old color of its folder`() = runTest {
        RestoreMode.entries.forEach { mode ->
            backupBytes.reset()
            folders(phone).addFolder(FOLDER)
            folders(phone).setColor(FOLDER, "#FF0000")
            val lost = filed.copy(id = Note(title = "", content = "", deviceId = "").id, title = "Verloren $mode")
            phone.storage.saveNote(anchor)
            phone.storage.saveNote(lost)
            repeat(2) { sync(phone, tablet) }
            assertTrue(BackupManager(phone.context, io).createBackup(uri).success)
            val trash = TrashManager(phone.storage, queue(phone), folders(phone))
            trash.moveToTrash(listOf(lost))
            trash.purge(listOf(phone.note(lost)!!))
            sync(phone)
            folders(tablet).setColor(FOLDER, "#0000FF")
            sync(tablet)

            restore(mode)
            repeat(2) { sync(phone, tablet) }

            assertEquals("$mode", FOLDER, phone.note(lost)!!.folderName)
            assertEquals("$mode", "#0000FF", folders(phone).loadFolders(emptyList()).single().color)
            assertEquals("$mode", "#0000FF", folders(tablet).loadFolders(emptyList()).single().color)
        }
    }

    @Test fun `restore keeps a deletion another device synced in the meantime`() = runTest {
        syncedAndBackedUp()
        mutations(tablet).moveNotes(listOf(filed.id), target = null)
        folders(tablet).deleteFolder(FOLDER)
        sync(tablet)

        restore(RestoreMode.OVERWRITE_DUPLICATES)
        repeat(2) { sync(phone, tablet) }

        listOf(phone, tablet).forEach {
            assertEquals(emptyList<String>(), folders(it).load())
            assertNull(it.note()!!.folderName)
        }
    }

    /** Ohne lokalen Tombstone weiß die App nichts von der Löschung, der Server gewinnt wie bei Notizen. */
    @Test fun `on a fresh install the deletion on the server wins and the notes stay visible`() = runTest {
        syncedAndBackedUp()
        deleteFolderEverywhere()
        RestoreMode.entries.forEach { mode ->
            val fresh = SyncHarness().apply { useServerOf(phone) }
            every { fresh.context.contentResolver.openInputStream(uri) } answers { ByteArrayInputStream(backupBytes.toByteArray()) }

            restore(mode, fresh)
            repeat(2) { sync(fresh) }

            assertEquals("$mode", emptyList<String>(), folders(fresh).load())
            assertNull("$mode", fresh.note()!!.folderName)
            assertNull("$mode", fresh.note()!!.trashedAt)
            assertEquals(emptyList<String>(), folders(phone).load())
        }
    }

    @Test fun `a local only folder stays off the server`() = runTest {
        folders(phone).addFolder(FOLDER)
        phone.storage.saveNote(anchor)
        folders(phone).setLocalOnly(FOLDER, true)
        assertTrue(BackupManager(phone.context, io).createBackup(uri).success)
        folders(phone).setLocalOnly(FOLDER, false)
        folders(phone).touch(FOLDER)
        repeat(3) { sync(phone, tablet) }
        folders(phone).deleteFolder(FOLDER)
        repeat(3) { sync(phone, tablet) }
        phone.dav.clearRequests()

        restore(RestoreMode.OVERWRITE_DUPLICATES)
        repeat(2) { sync(phone, tablet) }

        assertEquals(listOf(FOLDER), folders(phone).load())
        assertTrue(folders(phone).isLocalOnly(FOLDER))
        assertEquals(emptyList<String>(), folders(tablet).load())
        assertFalse(phone.dav.writes().any { "folders.json" in it })
    }

    private companion object {
        const val FOLDER = "Neu"
    }
}
