package dev.dettmer.simplenotes.backup

import android.net.Uri
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NoteMutations
import dev.dettmer.simplenotes.storage.TrashManager
import dev.dettmer.simplenotes.sync.PendingServerDeletions
import dev.dettmer.simplenotes.sync.SyncHarness
import dev.dettmer.simplenotes.utils.Constants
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Endgültig gelöschte Notiz aus einem Backup zurückholen: Sie muss die folgenden Syncs überleben und
 * auf dem Server und den anderen Geräten wieder ankommen. Bis v2.25.0 löschte der nächste Sync sie
 * spurlos, weil sie als SYNCED im Löschtracker stand.
 */
class BackupRestorePurgedNoteTest {
    private lateinit var h: SyncHarness
    private val uri = mockk<Uri>()
    private val backupBytes = ByteArrayOutputStream()

    // Hält das Server-Listing nicht leer, sonst läuft die Löscherkennung gar nicht.
    private val anchor = note("Anker")
    private val lost = note("Verloren")

    @Before fun setUp() {
        h = SyncHarness()
        // Sonst meldet hasUnsyncedChanges() immer true ("Server könnte sich geändert haben").
        h.prefs.edit().putBoolean(Constants.KEY_ALWAYS_CHECK_SERVER, false).apply()
        every { h.context.contentResolver.openOutputStream(uri) } returns backupBytes
        every { h.context.contentResolver.openInputStream(uri) } answers { ByteArrayInputStream(backupBytes.toByteArray()) }
    }

    @After fun tearDown() {
        others.forEach { it.close() }
        h.close()
    }

    private val others = mutableListOf<SyncHarness>()

    private fun otherDevice() = SyncHarness().also {
        it.useServerOf(h)
        others += it
    }

    private fun note(title: String, folder: String? = null) =
        Note(title = title, content = "x", deviceId = "test", createdAt = OLD, updatedAt = OLD, folderName = folder)

    private val TestScope.io get() = UnconfinedTestDispatcher(testScheduler)

    private suspend fun TestScope.sync(device: SyncHarness = h) = assertTrue(device.service(io).syncNotes(trigger = null).isSuccess)

    private suspend fun TestScope.restore(mode: RestoreMode, device: SyncHarness = h) =
        assertTrue(BackupManager(device.context, io).restoreBackup(uri, mode).success)

    /** [notes] liegen synchron auf dem Server und im Backup. */
    private suspend fun TestScope.syncedAndBackedUp(vararg notes: Note) {
        notes.forEach { h.storage.saveNote(it) }
        sync()
        assertTrue(BackupManager(h.context, io).createBackup(uri).success)
    }

    private fun trash(device: SyncHarness = h) =
        TrashManager(device.storage, PendingServerDeletions(device.context), FolderStore(device.context))

    private suspend fun trashAndPurge(id: String) {
        trash().moveToTrash(listOfNotNull(h.storage.loadNote(id)))
        trash().purge(listOfNotNull(h.storage.loadNote(id)))
        assertNull(h.storage.loadNote(id))
    }

    /** Zwischen Löschung und Restore vergeht Zeit. Das Listing ist sekundengenau, der Ledger nicht. */
    private fun someTimePasses() {
        h.dav.clockAheadMs += 2_000
    }

    private suspend fun assertAlive(note: Note, folder: String? = note.folderName, device: SyncHarness = h) {
        val local = device.storage.loadNote(note.id)
        assertNotNull("${note.title}: lokal weg", local)
        assertEquals(SyncStatus.SYNCED, local!!.syncStatus)
        assertNull("${note.title}: im Papierkorb", local.trashedAt)
        assertEquals(folder, local.folderName)
        val remote = h.dav.text(path(note.id, folder))
        assertNotNull("${note.title}: nicht auf dem Server", remote)
        assertNull(Note.fromJson(remote!!)!!.trashedAt)
    }

    private fun path(id: String, folder: String? = null) = "/notes/${folder?.let { "$it/" }.orEmpty()}$id.json"

    private fun purgedNoteSurvives(mode: RestoreMode, syncBeforeRestore: Boolean) = runTest {
        syncedAndBackedUp(anchor, lost)
        trashAndPurge(lost.id)
        if (syncBeforeRestore) {
            sync()
            assertFalse(h.dav.exists(path(lost.id)))
        }

        restore(mode)
        repeat(2) {
            sync()
            assertAlive(lost)
            assertAlive(anchor)
        }
        assertTrue(PendingServerDeletions(h.context).isEmpty())
        assertFalse(h.service(io).hasUnsyncedChanges())
        assertEquals("angezeigtes Bearbeitungsdatum bleibt", OLD, h.storage.loadNote(lost.id)!!.editedAt)
    }

    @Test fun `merge brings a purged note back for good`() = purgedNoteSurvives(RestoreMode.MERGE, true)

    @Test fun `replace brings a purged note back for good`() = purgedNoteSurvives(RestoreMode.REPLACE, true)

    @Test fun `overwrite brings a purged note back for good`() = purgedNoteSurvives(RestoreMode.OVERWRITE_DUPLICATES, true)

    @Test fun `merge before the deletion was synced cancels it`() = purgedNoteSurvives(RestoreMode.MERGE, false)

    @Test fun `replace before the deletion was synced cancels it`() = purgedNoteSurvives(RestoreMode.REPLACE, false)

    @Test fun `overwrite before the deletion was synced cancels it`() =
        purgedNoteSurvives(RestoreMode.OVERWRITE_DUPLICATES, false)

    @Test fun `note moved after the backup leaves no copy in the other folder`() = runTest {
        val moved = note("Umgezogen", folder = "Alt")
        syncedAndBackedUp(anchor, moved)
        NoteMutations(h.storage, FolderStore(h.context), PendingServerDeletions(h.context)).moveNotes(listOf(moved.id), "Neu")
        sync()
        assertTrue(h.dav.exists(path(moved.id, "Neu")))
        trashAndPurge(moved.id)

        restore(RestoreMode.MERGE)
        repeat(2) { sync() }

        assertAlive(moved, "Alt")
        assertFalse(h.dav.exists(path(moved.id, "Neu")))
        assertTrue(PendingServerDeletions(h.context).isEmpty())
    }

    /**
     * Ordner samt Notiz gelöscht: Die Notiz liegt auf Root im Papierkorb, ihre Kopie am alten Pfad ist
     * zum Löschen vorgemerkt, der Ordner ist ein Tombstone.
     */
    private fun noteOfDeletedFolderSurvives(mode: RestoreMode, purge: Boolean, syncBeforeRestore: Boolean) = runTest {
        val folders = FolderStore(h.context)
        val filed = note("Abgelegt", folder = "Ordner")
        folders.addFolder("Ordner")
        // Auch "lost" kommt zurück, dadurch wird Root vor dem Upload mitgelistet.
        syncedAndBackedUp(anchor, filed, lost)
        val before = trash().moveToTrash(listOf(filed, lost), toRootFrom = setOf("Ordner"))
        folders.deleteFolder("Ordner")
        // Alter Pfad vor dem Sync weg statt per Queue: Nur so ist danach der ETag der Papierkorb-Kopie
        // gecacht wie am Emulator (das Abarbeiten der Queue leert ihn).
        if (syncBeforeRestore) {
            h.service(io).noteDownloader.deleteFromServer(filed.id, "Ordner")
        } else {
            trash().queueOldPathDeletions(before, setOf("Ordner"))
        }
        if (purge) trash().purge(listOfNotNull(h.storage.loadNote(filed.id)))
        if (syncBeforeRestore) sync()

        restore(mode)
        repeat(2) {
            sync()
            assertAlive(filed)
            // Die Hauptliste zeigt nur Notizen aus vorhandenen Ordnern.
            assertEquals(listOf("Ordner"), folders.load())
        }
        assertFalse("Papierkorb-Kopie auf Root", h.dav.exists(path(filed.id)))
        assertTrue(PendingServerDeletions(h.context).isEmpty())
    }

    @Test fun `overwrite brings back a trashed note and its deleted folder`() =
        noteOfDeletedFolderSurvives(RestoreMode.OVERWRITE_DUPLICATES, purge = false, syncBeforeRestore = true)

    @Test fun `overwrite brings back a trashed note and its deleted folder before the sync`() =
        noteOfDeletedFolderSurvives(RestoreMode.OVERWRITE_DUPLICATES, purge = false, syncBeforeRestore = false)

    @Test fun `replace brings back a trashed note and its deleted folder`() =
        noteOfDeletedFolderSurvives(RestoreMode.REPLACE, purge = false, syncBeforeRestore = true)

    @Test fun `merge brings back a purged note and its deleted folder`() =
        noteOfDeletedFolderSurvives(RestoreMode.MERGE, purge = true, syncBeforeRestore = true)

    @Test fun `merge brings back a purged note and its deleted folder before the sync`() =
        noteOfDeletedFolderSurvives(RestoreMode.MERGE, purge = true, syncBeforeRestore = false)

    @Test fun `trashed note restored into a local only folder leaves the server`() = runTest {
        val folders = FolderStore(h.context)
        val private = note("Privat", folder = "Privat").copy(syncStatus = SyncStatus.LOCAL_ONLY)
        folders.addFolder("Privat")
        folders.setLocalOnly("Privat", true)
        syncedAndBackedUp(anchor, private)
        // Danach in den Sync aufgenommen, hochgeladen und samt Ordner gelöscht.
        folders.setLocalOnly("Privat", false)
        h.storage.saveNote(private.copy(syncStatus = SyncStatus.PENDING))
        sync()
        val before = trash().moveToTrash(listOf(private), toRootFrom = setOf("Privat"))
        folders.deleteFolder("Privat")
        trash().queueOldPathDeletions(before, setOf("Privat"))
        sync()
        assertTrue(h.dav.exists(path(private.id)))

        restore(RestoreMode.OVERWRITE_DUPLICATES)
        repeat(2) { sync() }

        val local = h.storage.loadNote(private.id)!!
        assertEquals(SyncStatus.LOCAL_ONLY, local.syncStatus)
        assertNull(local.trashedAt)
        assertFalse("Papierkorb-Kopie auf Root", h.dav.exists(path(private.id)))
        assertFalse(h.dav.exists(path(private.id, "Privat")))
        assertTrue(PendingServerDeletions(h.context).isEmpty())
    }

    @Test fun `note trashed in the backup does not bring its deleted folder back`() = runTest {
        val folders = FolderStore(h.context)
        val filed = note("Abgelegt", folder = "Ordner")
        folders.addFolder("Ordner")
        h.storage.saveNote(filed)
        sync()
        trash().moveToTrash(listOf(filed))
        syncedAndBackedUp(anchor)
        trash().purge(listOfNotNull(h.storage.loadNote(filed.id)))
        folders.deleteFolder("Ordner")
        sync()

        restore(RestoreMode.MERGE)
        repeat(2) { sync() }

        assertNotNull(h.storage.loadNote(filed.id)!!.trashedAt)
        assertEquals(emptyList<String>(), folders.load())
    }

    @Test fun `note restored over its trashed version leaves the trash on every device`() = runTest {
        listOf(RestoreMode.REPLACE, RestoreMode.OVERWRITE_DUPLICATES).forEach { mode ->
            val trashed = note("Nur im Papierkorb $mode")
            backupBytes.reset()
            syncedAndBackedUp(anchor, trashed)
            val tablet = otherDevice()
            sync(tablet)
            trash().moveToTrash(listOf(trashed))
            sync()
            sync(tablet)

            restore(mode)
            repeat(2) {
                sync()
                sync(tablet)
            }
            trash(tablet).emptyTrash()
            sync(tablet)
            sync()

            assertAlive(trashed)
            assertAlive(trashed, device = tablet)
        }
    }

    @Test fun `merge leaves a trashed note in the trash and its folder deleted`() = runTest {
        val folders = FolderStore(h.context)
        val filed = note("Abgelegt", folder = "Ordner")
        folders.addFolder("Ordner")
        syncedAndBackedUp(anchor, filed)
        val before = trash().moveToTrash(listOf(filed), toRootFrom = setOf("Ordner"))
        folders.deleteFolder("Ordner")
        trash().queueOldPathDeletions(before, setOf("Ordner"))
        sync()
        h.dav.clearRequests()

        restore(RestoreMode.MERGE)
        sync()

        assertNotNull(h.storage.loadNote(filed.id)!!.trashedAt)
        assertEquals(emptyList<String>(), folders.load())
        assertEquals(emptyList<String>(), h.dav.writes())
    }

    @Test fun `note that is in the trash in the backup too stays untouched`() = runTest {
        h.storage.saveNote(lost)
        sync()
        trash().moveToTrash(listOf(lost))
        syncedAndBackedUp(anchor)
        h.dav.clearRequests()

        restore(RestoreMode.OVERWRITE_DUPLICATES)
        sync()

        assertNotNull(h.storage.loadNote(lost.id)!!.trashedAt)
        assertEquals(emptyList<String>(), h.dav.writes())
    }

    @Test fun `note purged on another device is uploaded again despite leftover caches`() = runTest {
        RestoreMode.entries.forEach { mode ->
            val remote = note("Woanders gelöscht $mode")
            backupBytes.reset()
            syncedAndBackedUp(anchor, remote)
            h.dav.deleteFile(path(remote.id))
            h.dav.putFile(LEDGER, ledgerOf(remote.id, System.currentTimeMillis()))
            sync()
            assertNull(h.storage.loadNote(remote.id))
            assertNotNull(h.prefs.getString("content_hash_${remote.id}", null))
            assertNotNull(h.prefs.getString("etag_json_${remote.id}", null))

            restore(mode)
            repeat(2) {
                sync()
                assertAlive(remote)
            }
        }
    }

    @Test fun `version edited elsewhere before the deletion was synced becomes a conflict`() = runTest {
        syncedAndBackedUp(anchor, lost)
        trashAndPurge(lost.id)
        val edited = lost.copy(content = "anderswo bearbeitet", updatedAt = OLD + 1_000, syncStatus = SyncStatus.SYNCED)
        h.dav.putFile(path(lost.id), edited.toJson())

        restore(RestoreMode.MERGE)
        repeat(2) { sync() }

        assertEquals("anderswo bearbeitet", Note.fromJson(h.dav.text(path(lost.id))!!)!!.content)
        assertEquals(SyncStatus.CONFLICT, h.storage.loadNote(lost.id)!!.syncStatus)
    }

    @Test fun `note that was not deleted stays synced and never overwrites a newer server version`() = runTest {
        syncedAndBackedUp(anchor, lost)
        val newer = anchor.copy(content = "neuer", updatedAt = OLD + 1_000, syncStatus = SyncStatus.SYNCED)

        // Zweimal je Modus: Nach einem "Ersetzen" stand früher jede Notiz im Löschtracker.
        (RestoreMode.entries + RestoreMode.entries).forEach { mode ->
            h.dav.putFile(path(anchor.id), newer.toJson())
            h.dav.clearRequests()
            restore(mode)

            assertFalse("$mode", h.storage.isNoteDeleted(anchor.id))
            assertFalse("$mode", h.storage.isNoteDeleted(lost.id))
            repeat(2) { sync() }

            assertEquals("$mode", emptyList<String>(), h.dav.writes().filter { anchor.id in it || lost.id in it })
            assertEquals("$mode", "neuer", h.storage.loadNote(anchor.id)!!.content)
            assertAlive(anchor)
            assertAlive(lost)
        }
    }

    @Test fun `leftover deletion record of a note that is still here does not push the backup`() = runTest {
        listOf(RestoreMode.REPLACE, RestoreMode.OVERWRITE_DUPLICATES).forEach { mode ->
            backupBytes.reset()
            syncedAndBackedUp(anchor, lost)
            // So hinterließ "Ersetzen" bis v2.25.0 jede Notiz.
            h.storage.trackDeletionSafe(anchor.id, "test")
            val newer = anchor.copy(content = "neuer", updatedAt = OLD + 1_000, syncStatus = SyncStatus.SYNCED)
            h.dav.putFile(path(anchor.id), newer.toJson())

            restore(mode)
            repeat(2) { sync() }

            assertEquals("$mode", "neuer", Note.fromJson(h.dav.text(path(anchor.id))!!)!!.content)
            assertEquals("$mode", "neuer", h.storage.loadNote(anchor.id)!!.content)
        }
    }

    @Test fun `another device that still holds the trashed version takes the restored one`() = runTest {
        RestoreMode.entries.forEach { mode ->
            val shared = note("Geteilt $mode")
            backupBytes.reset()
            syncedAndBackedUp(anchor, shared)
            val tablet = otherDevice()
            sync(tablet)
            trash().moveToTrash(listOf(shared))
            sync()
            sync(tablet)
            assertNotNull(tablet.storage.loadNote(shared.id)!!.trashedAt)
            trash().purge(listOfNotNull(h.storage.loadNote(shared.id)))
            sync()
            someTimePasses()

            restore(mode)
            repeat(2) {
                sync()
                sync(tablet)
            }

            assertAlive(shared)
            assertAlive(shared, device = tablet)
        }
    }

    @Test fun `another device that already dropped the note gets it back`() = runTest {
        syncedAndBackedUp(anchor, lost)
        val tablet = otherDevice()
        sync(tablet)
        trashAndPurge(lost.id)
        sync()
        sync(tablet)
        assertNull(tablet.storage.loadNote(lost.id))
        someTimePasses()

        restore(RestoreMode.MERGE)
        repeat(2) {
            sync()
            sync(tablet)
            assertAlive(lost)
            assertAlive(lost, device = tablet)
        }
    }

    @Test fun `purged note in a local only folder comes back as local only`() = runTest {
        val private = note("Privat", folder = "Privat")
        FolderStore(h.context).addFolder("Privat")
        syncedAndBackedUp(anchor, private)
        trashAndPurge(private.id)
        FolderStore(h.context).setLocalOnly("Privat", true)

        restore(RestoreMode.MERGE)
        repeat(2) { sync() }

        assertEquals(SyncStatus.LOCAL_ONLY, h.storage.loadNote(private.id)!!.syncStatus)
        assertFalse(h.dav.exists(path(private.id, "Privat")))
        assertFalse(h.service(io).hasUnsyncedChanges())
    }

    @Test fun `purged note comes back from a backup that predates newer fields`() = runTest {
        syncedAndBackedUp(anchor, lost)
        // Alt-Backups kennen diese Felder nicht, Gson lässt sie dann null.
        val old = backupBytes.toString().replace(Regex(""",\s*"(noteType|contentUpdatedAt)":\s*[^,}\s]+"""), "")
        assertFalse("noteType" in old)
        backupBytes.reset()
        backupBytes.write(old.toByteArray())
        trashAndPurge(lost.id)
        sync()

        restore(RestoreMode.MERGE)
        repeat(2) { sync() }

        assertAlive(lost)
    }

    private fun ledgerOf(id: String, deletedAt: Long) =
        DeletionTracker().apply { upsertIfNewer(DeletionRecord(id, deletedAt, "tablet")) }.toJson()

    private companion object {
        const val OLD = 1_700_000_000_000L
        const val LEDGER = "/notes/deletions.json"
    }
}
