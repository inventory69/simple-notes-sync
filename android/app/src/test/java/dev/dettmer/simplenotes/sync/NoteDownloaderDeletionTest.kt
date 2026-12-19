package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.utils.Constants
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 🆕 v2.9.0 (Trash): Tests für [NoteDownloader.detectDeletions] mit Papierkorb-Semantik.
 */
class NoteDownloaderDeletionTest {
    private lateinit var tmpDir: File
    private lateinit var prefs: SharedPreferences
    private lateinit var storage: NotesStorage
    private lateinit var downloader: NoteDownloader

    @Before fun setUp() {
        tmpDir = Files.createTempDirectory("notedl-deletion-test").toFile()
        prefs = mockk(relaxed = true)
        every { prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, any()) } returns "notes"
        val context = mockk<Context> {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns prefs
        }
        storage = NotesStorage(context)
        downloader = NoteDownloader(
            prefs = prefs,
            storage = storage,
            eTagCache = ETagCache(prefs),
            urlBuilder = SyncUrlBuilder(prefs),
            connectionManager = mockk(relaxed = true),
            markdownSyncManager = mockk(relaxed = true),
            ioDispatcher = Dispatchers.Unconfined,
            folderStore = FolderStore(context)
        )
    }

    @After fun tearDown() {
        tmpDir.deleteRecursively()
    }

    private fun note(
        id: String,
        status: SyncStatus = SyncStatus.SYNCED,
        trashedAt: Long? = null,
        updatedAt: Long = 12_345L
    ) = Note(
        id = id,
        title = "T-$id",
        content = "C",
        deviceId = "dev",
        syncStatus = status,
        trashedAt = trashedAt,
        updatedAt = updatedAt
    )

    @Test fun migrationProtectsOneMissingActiveNote() = migrationGuard(51, 50, null)

    @Test fun migrationProtectsOneMissingTrashedNote() = migrationGuard(51, 50, 999L)

    @Test fun migrationProtectsAllButOneMissingActive() = migrationGuard(50, 1, null)

    @Test fun migrationProtectsAllButOneMissingTrashed() = migrationGuard(50, 1, 999L)

    private fun migrationGuard(count: Int, present: Int, trashedAt: Long?) = runTest {
        val h = SyncHarness()
        try {
            h.enableMigration()
            h.holdMigrationInSource()
            val service = h.service(Dispatchers.Unconfined)
            val status = service.startMigration("test", dev.dettmer.simplenotes.crypto.RecoveryCode.generate())
            assertEquals(MigrationPhase.SOURCE, status.phase)
            val notes = List(count) { note("n$it", trashedAt = trashedAt) }
            notes.forEach { h.storage.saveNote(it) }
            val ids = notes.take(present).mapTo(mutableSetOf()) { it.id }
            val deleted = service.noteDownloader.detectDeletions(ids, notes, listingComplete = true)
            assertEquals(0, deleted)
            val after = h.storage.loadAllNotes(forceReload = true)
            assertEquals(count, after.size)
            assertTrue(after.all { it.syncStatus == SyncStatus.SYNCED && it.trashedAt == trashedAt })

            // Nach Abschluss ist der Auftrag entfernt. Die regulären Schutzgrenzen gelten wieder.
            h.context.getSharedPreferences("e2ee", 0).edit().remove("migration").apply()
            service.noteDownloader.detectDeletions(notes.dropLast(1).mapTo(mutableSetOf()) { it.id }, notes)
            val last = h.storage.loadNote(notes.last().id)
            if (trashedAt == null) assertEquals(SyncStatus.DELETED_ON_SERVER, last?.syncStatus) else assertNull(last)
        } finally {
            h.close()
        }
    }

    @Test fun `active synced note missing on server is moved to trash`() = runTest {
        val n = note("a", trashedAt = null, updatedAt = 12_345L)
        storage.saveNote(n)

        val count = downloader.detectDeletions(serverNoteIds = setOf("present"), localNotes = listOf(n))

        assertEquals(1, count)
        val updated = storage.loadNote("a")!!
        assertEquals(SyncStatus.DELETED_ON_SERVER, updated.syncStatus)
        assertNotNull("trashedAt must be set", updated.trashedAt)
        assertEquals("updatedAt must NOT be bumped", 12_345L, updated.updatedAt)
    }

    @Test fun `trashed synced note missing on server is hard-deleted`() = runTest {
        val n = note("b", trashedAt = 999L)
        storage.saveNote(n)

        val count = downloader.detectDeletions(serverNoteIds = setOf("present"), localNotes = listOf(n))

        assertEquals("hard delete is not counted as moved-to-trash", 0, count)
        assertNull("note must be removed locally", storage.loadNote("b"))
    }

    @Test fun `empty serverNoteIds never deletes anything`() = runTest {
        val n = note("c")
        storage.saveNote(n)

        val count = downloader.detectDeletions(serverNoteIds = emptySet(), localNotes = listOf(n))

        assertEquals(0, count)
        assertNotNull(storage.loadNote("c"))
    }

    @Test fun `active note missing on server but in shared ledger with deletedAt ge updatedAt is hard-deleted`() = runTest {
        val n = note("purged", trashedAt = null, updatedAt = 1_000L)
        storage.saveNote(n)

        val tracker = DeletionTracker()
        tracker.addDeletion("purged", "desktop-abc")
        // Patch the deletedAt to be >= note.updatedAt (addDeletion uses now, which is >> 1_000)
        val count = downloader.detectDeletions(
            serverNoteIds = setOf("other"),
            localNotes = listOf(n),
            deletionTracker = tracker
        )

        assertEquals("purged by shared ledger must not count as moved-to-trash", 0, count)
        assertNull("note must be hard-deleted locally", storage.loadNote("purged"))
    }

    @Test fun `active note in ledger but updatedAt greater than deletedAt is still moved to trash`() = runTest {
        val futureUpdate = System.currentTimeMillis() + 60_000L
        val n = note("resurrected", trashedAt = null, updatedAt = futureUpdate)
        storage.saveNote(n)

        val tracker = DeletionTracker()
        tracker.addDeletion("resurrected", "desktop-abc")
        // deletedAt set by addDeletion is now() which is < futureUpdate → guard kicks in

        val count = downloader.detectDeletions(
            serverNoteIds = setOf("other"),
            localNotes = listOf(n),
            deletionTracker = tracker
        )

        assertEquals("re-created note must be moved to trash, not hard-deleted", 1, count)
        val updated = storage.loadNote("resurrected")!!
        assertEquals(SyncStatus.DELETED_ON_SERVER, updated.syncStatus)
    }

    @Test fun `all-deleted guard aborts when every synced note is missing`() = runTest {
        val notes = (1..10).map { note("guard-$it") }
        notes.forEach { storage.saveNote(it) }

        val count = downloader.detectDeletions(serverNoteIds = setOf("unrelated"), localNotes = notes)

        assertEquals(0, count)
        notes.forEach { assertNotNull(storage.loadNote(it.id)) }
    }

    @Test fun `mass-deletion guard aborts when more than half of the synced notes are missing`() = runTest {
        val notes = (1..50).map { note("mass-$it") }
        notes.forEach { storage.saveNote(it) }

        val count = downloader.detectDeletions(serverNoteIds = setOf("mass-1"), localNotes = notes)

        assertEquals(0, count)
        notes.forEach { assertEquals(SyncStatus.SYNCED, storage.loadNote(it.id)!!.syncStatus) }
    }

    @Test fun `mass-deletion guard lets exactly half of the synced notes through`() = runTest {
        val notes = (1..50).map { note("half-$it") }
        notes.forEach { storage.saveNote(it) }
        val onServer = notes.take(25).map { it.id }.toSet()

        val count = downloader.detectDeletions(serverNoteIds = onServer, localNotes = notes)

        assertEquals(25, count)
        notes.drop(25).forEach { assertEquals(SyncStatus.DELETED_ON_SERVER, storage.loadNote(it.id)!!.syncStatus) }
    }

    @Test fun `few synced notes all missing are still moved to trash (v1_9_0 fix)`() = runTest {
        val notes = (1..3).map { note("few-$it") }
        notes.forEach { storage.saveNote(it) }

        val count = downloader.detectDeletions(serverNoteIds = setOf("unrelated"), localNotes = notes)

        assertEquals(3, count)
    }
}
