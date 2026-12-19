package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.utils.Constants
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NoteDownloaderFolderReconcileTest {
    private lateinit var tmpDir: File
    private lateinit var prefs: SharedPreferences
    private lateinit var storage: NotesStorage
    private lateinit var downloader: NoteDownloader

    private val serverUrl = "http://server:8080"
    private val noteId = "8aeff7d6-4aa0-447a-960d-572206faeaf5"
    private val lastSync = 2_000_000L
    private val serverModified = 1_000_000L // <= lastSync → Timestamp-Fallback-Skip

    @Before fun setUp() {
        tmpDir = Files.createTempDirectory("notedl-test").toFile()
        prefs = mockk(relaxed = true)
        every { prefs.getLong("last_sync_timestamp", 0L) } returns lastSync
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

    private fun folderDir(dirName: String): WebDavResource = mockk(relaxed = true) {
        every { isDirectory } returns true
        every { name } returns dirName
    }

    private fun noteFile(id: String, etagValue: String? = null): WebDavResource = mockk(relaxed = true) {
        every { isDirectory } returns false
        every { name } returns "$id.json"
        every { etag } returns etagValue
        every { modified } returns Date(serverModified)
    }

    private fun mockWebDav(): WebDavClient = mockk(relaxed = true) {
        every { listOrNull(match { it.endsWith("/notes/") }) } returns listOf(folderDir("Noltenius"))
        every { listOrNull(match { it.contains("Noltenius") }) } returns listOf(noteFile(noteId))
    }

    @Test fun `stale folderName is healed to server path without download`() = runTest {
        storage.saveNote(
            Note(id = noteId, title = "T", content = "C", deviceId = "", syncStatus = SyncStatus.SYNCED, folderName = null)
        )
        val webdav = mockWebDav()

        val result = downloader.downloadAll(webdav, serverUrl)

        assertEquals(0, result.downloadedCount)
        verify(exactly = 0) { webdav.get(any<String>()) }
        assertEquals(1, result.folderReconciledCount)
        val healed = storage.loadNote(noteId)!!
        assertEquals("Noltenius", healed.folderName)
        assertEquals(SyncStatus.SYNCED, healed.syncStatus)
    }

    @Test fun `pending note is not reconciled`() = runTest {
        storage.saveNote(
            Note(id = noteId, title = "T", content = "C", deviceId = "", syncStatus = SyncStatus.PENDING, folderName = null)
        )
        val result = downloader.downloadAll(mockWebDav(), serverUrl)
        assertEquals(0, result.folderReconciledCount)
        assertNull(storage.loadNote(noteId)!!.folderName)
    }

    @Test fun `already correct folder is a no-op`() = runTest {
        storage.saveNote(
            Note(id = noteId, title = "T", content = "C", deviceId = "", syncStatus = SyncStatus.SYNCED, folderName = "Noltenius")
        )
        val result = downloader.downloadAll(mockWebDav(), serverUrl)
        assertEquals(0, result.folderReconciledCount)
        assertEquals("Noltenius", storage.loadNote(noteId)!!.folderName)
    }

    @Test fun `reconcile clears trashedAt when DELETED_ON_SERVER note is present on server`() = runTest {
        storage.saveNote(
            Note(
                id = noteId,
                title = "T",
                content = "C",
                deviceId = "",
                syncStatus = SyncStatus.DELETED_ON_SERVER,
                folderName = null,
                trashedAt = 999L
            )
        )

        val result = downloader.downloadAll(mockWebDav(), serverUrl)

        assertEquals(1, result.folderReconciledCount)
        val healed = storage.loadNote(noteId)!!
        assertEquals(SyncStatus.SYNCED, healed.syncStatus)
        assertNull("trashedAt must be cleared on heal", healed.trashedAt)
    }

    @Test fun `false DELETED_ON_SERVER is cleared when note is still present on server`() = runTest {
        storage.saveNote(
            Note(
                id = noteId,
                title = "T",
                content = "C",
                deviceId = "",
                syncStatus = SyncStatus.DELETED_ON_SERVER,
                folderName = null
            )
        )
        val webdav = mockWebDav()

        val result = downloader.downloadAll(webdav, serverUrl)

        assertEquals(0, result.downloadedCount)
        verify(exactly = 0) { webdav.get(any<String>()) } // kein Download — lokaler Inhalt bleibt
        assertEquals(1, result.folderReconciledCount)
        val healed = storage.loadNote(noteId)!!
        assertEquals(SyncStatus.SYNCED, healed.syncStatus)
        assertEquals("Noltenius", healed.folderName)
    }

    // ── E2EE-Slice 3: flaches Layout, der Body ist autoritativ ──────────────────────────────

    private fun flatWebDav(vararg entries: WebDavResource): WebDavClient = mockk(relaxed = true) {
        every { listOrNull(match { it.endsWith("/notes-e2ee/") }) } returns entries.toList()
    }

    private fun flat() {
        every { prefs.getString(Constants.KEY_SERVER_URL, null) } returns serverUrl
        every { prefs.getString(Constants.KEY_E2EE_LAYOUT_MARKER, null) } returns "$serverUrl/notes-e2ee/e2ee.json"
    }

    /** Ohne Body-Autorität fiele jede übersprungene Notiz in die Wurzel, ohne `updatedAt`-Bump. */
    @Test fun `flat layout keeps the folder of a skipped note`() = runTest {
        flat()
        storage.saveNote(
            Note(id = noteId, title = "T", content = "C", deviceId = "", syncStatus = SyncStatus.SYNCED, folderName = "Noltenius")
        )
        val webdav = flatWebDav(noteFile(noteId))

        val result = downloader.downloadAll(webdav, serverUrl)

        verify(exactly = 0) { webdav.get(any<String>()) }
        assertEquals(0, result.folderReconciledCount)
        assertEquals("Noltenius", storage.loadNote(noteId)!!.folderName)
    }

    @Test fun `flat layout takes the folder from the body and ignores subdirectories`() = runTest {
        flat()
        every { prefs.getInt(Constants.KEY_MAX_PARALLEL_CONNECTIONS, any()) } returns Constants.DEFAULT_MAX_PARALLEL_CONNECTIONS
        val body = Note(id = noteId, title = "T", content = "C", deviceId = "", folderName = "Rezepte").toJson()
        val webdav = flatWebDav(noteFile(noteId, etagValue = "\"1\""), folderDir("Alt"))
        every { webdav.get(any<String>()) } answers { ByteArrayInputStream(body.toByteArray()) }

        val result = downloader.downloadAll(webdav, serverUrl)

        assertEquals(1, result.downloadedCount)
        assertEquals("Rezepte", storage.loadNote(noteId)!!.folderName)
        assertTrue(result.newFoldersDiscovered)
        verify(exactly = 1) { webdav.listOrNull(any()) }
        verify { webdav.get("$serverUrl/notes-e2ee/$noteId.json") }
    }

    /** Wie ein Verzeichnisname im Klartext-Layout. `..` läge nach dem Ausschalten außerhalb des Sync-Ordners. */
    @Test fun `flat layout cleans the folder name from the body`() = runTest {
        flat()
        every { prefs.getInt(Constants.KEY_MAX_PARALLEL_CONNECTIONS, any()) } returns Constants.DEFAULT_MAX_PARALLEL_CONNECTIONS

        for ((raw, expected) in listOf("" to null, ".." to null, " Rezepte " to "Rezepte", "a/b" to "ab")) {
            storage.deleteNote(noteId)
            storage.saveDeletionTracker(DeletionTracker())
            val body = Note(id = noteId, title = "T", content = "C", deviceId = "", folderName = raw).toJson()
            val webdav = flatWebDav(noteFile(noteId, etagValue = "\"1\""))
            every { webdav.get(any<String>()) } answers { ByteArrayInputStream(body.toByteArray()) }

            downloader.downloadAll(webdav, serverUrl)

            assertEquals("'$raw'", expected, storage.loadNote(noteId)!!.folderName)
        }
    }
}
