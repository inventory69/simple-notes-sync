package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NoteMutations
import dev.dettmer.simplenotes.utils.Constants
import io.mockk.coEvery
import io.mockk.spyk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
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
 * E2EE-Slice 3: ganze Sync-Zyklen im flachen Layout `<sf>-e2ee/`, noch im Klartext. Alter und neuer Pfad einer
 * verschobenen Notiz sind dort dieselbe Datei (Gefahr 5), der Ordner steht nur im Body.
 */
class WebDavSyncServiceE2eeLayoutTest {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness

    private val loose = Note(title = "Lose", content = "x", deviceId = "test")
    private val filed = Note(title = "Abgelegt", content = "x", deviceId = "test", folderName = WORK)

    @Before fun setUp() {
        phone = SyncHarness().flat()
        tablet = SyncHarness().apply { useServerOf(phone) }.flat()
    }

    @After fun tearDown() {
        tablet.close()
        phone.close()
    }

    private fun SyncHarness.flat() = apply { prefs.edit().putBoolean(Constants.KEY_DEBUG_E2EE_LAYOUT, true).apply() }

    private suspend fun TestScope.sync(vararg devices: SyncHarness) = devices.forEach {
        assertTrue(it.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null).isSuccess)
    }

    private fun folders(device: SyncHarness) = FolderStore(device.context)

    private fun mutations(device: SyncHarness) =
        NoteMutations(device.storage, folders(device), PendingServerDeletions(device.context))

    /** Notiz-Dateien auf dem Server, egal wo. Im flachen Layout liegt jede genau einmal in der Wurzel. */
    private fun serverFiles(note: Note) =
        listOf("/notes-e2ee/", "/notes-e2ee/$WORK/", "/notes-e2ee/$JOB/", "/notes-e2ee/$PRIVATE/", "/notes/", "/notes/$WORK/")
            .filter { phone.dav.exists("$it${note.id}.json") }

    private fun assertOnServerOnce(note: Note) = assertEquals(listOf("/notes-e2ee/"), serverFiles(note))

    private suspend fun assertFolder(device: SyncHarness, note: Note, folder: String?) {
        val local = device.storage.loadNote(note.id)!!
        assertEquals(folder, local.folderName)
        assertNull("im Papierkorb", local.trashedAt)
        assertEquals(SyncStatus.SYNCED, local.syncStatus)
    }

    private suspend fun TestScope.everywhere() {
        folders(phone).addFolder(WORK)
        phone.storage.saveNote(loose)
        phone.storage.saveNote(filed)
        sync(phone, tablet)
        assertFolder(tablet, filed, WORK)
        assertFolder(tablet, loose, null)
    }

    @Test fun `notes of every folder land flat, without markdown and without folder directories`() = runTest {
        phone.prefs.edit()
            .putBoolean(Constants.KEY_MARKDOWN_EXPORT, true)
            .putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, true)
            .apply()

        everywhere()

        assertOnServerOnce(loose)
        assertOnServerOnce(filed)
        assertFalse(phone.dav.exists("/notes-e2ee/$WORK/"))
        assertTrue(phone.dav.exists("/notes-e2ee/folders.json"))
        assertEquals(listOf(WORK), folders(tablet).load())
        assertEquals(emptyList<String>(), phone.dav.requests.filter { "-md" in it || "/notes/" in it })
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it.startsWith("DELETE") })
        // Nur der Ordner selbst. Ein MKCOL je Notizordner träfe im flachen Layout wieder die Wurzel.
        assertEquals(listOf("MKCOL /notes-e2ee/"), phone.dav.requests.filter { it.startsWith("MKCOL") })
    }

    // Die Ordner-URL wäre im flachen Layout die Wurzel `<sf>-e2ee/`. Stehen bliebe sie nur, weil dort noch etwas liegt.
    @Test fun `cleaning up a folder directory sends nothing in the flat layout`() = runTest {
        everywhere()
        phone.dav.clearRequests()

        assertTrue(phone.service(UnconfinedTestDispatcher(testScheduler)).deleteServerFolderIfEmpty(WORK))

        assertEquals(emptyList<String>(), phone.dav.requests)
    }

    // Flach hat jede Notiz nur einen Platz. Fehlt ihre Datei, ist sie nicht umgezogen, und die Suche kostete ein Listing.
    @Test fun `a note missing on the server is uploaded without searching other folders`() = runTest {
        everywhere()
        phone.dav.deleteFile("/notes-e2ee/${loose.id}.json")
        phone.storage.updateNote(loose.id) { it.copy(content = "y", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        phone.dav.clearRequests()

        sync(phone)

        assertOnServerOnce(loose)
        assertEquals(listOf("PROPFIND /notes-e2ee/", "PROPFIND /notes-e2ee/"), phone.dav.requests.filter { it.startsWith("PROPFIND") })
    }

    /** Ein PROPFIND für alle Ordner vor dem Upload, eines für den Download danach. */
    @Test fun `editing notes in two folders lists the server once before the upload`() = runTest {
        everywhere()
        listOf(loose, filed).forEach { note ->
            phone.storage.updateNote(note.id) { it.copy(content = "y", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        }
        phone.dav.clearRequests()

        sync(phone)

        assertEquals(listOf("PROPFIND /notes-e2ee/", "PROPFIND /notes-e2ee/"), phone.dav.requests.filter { it.startsWith("PROPFIND") })
    }

    // Der Snapshot muss die Notiz im Ordner unter der Wurzel finden, sonst gäbe es kein Urteil und der Upload überschriebe.
    @Test fun `the conflict guard still holds for a note in a folder`() = runTest {
        everywhere()
        tablet.storage.updateNote(filed.id) { it.copy(content = "Tablet", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        sync(tablet)
        phone.storage.updateNote(filed.id) { it.copy(content = "Phone", updatedAt = it.updatedAt + 2, syncStatus = SyncStatus.PENDING) }

        sync(phone)

        assertEquals(SyncStatus.CONFLICT, phone.storage.loadNote(filed.id)!!.syncStatus)
        assertTrue(phone.dav.text("/notes-e2ee/${filed.id}.json").orEmpty().contains("Tablet"))
    }

    /** Wie der Debug-Schalter. Zurück muss genauso gehen, ohne dass eine Notiz in den Papierkorb fällt. */
    @Test fun `switching the layout moves every note into the other layout and back`() = runTest {
        WebDavSyncService.switchE2eeLayout(phone.prefs, phone.storage, enabled = false)
        folders(phone).addFolder(WORK)
        phone.storage.saveNote(loose)
        phone.storage.saveNote(filed)
        sync(phone)
        assertEquals(listOf("/notes/$WORK/"), serverFiles(filed))

        assertEquals(2, WebDavSyncService.switchE2eeLayout(phone.prefs, phone.storage, enabled = true))
        phone.dav.clearRequests()
        sync(phone)
        assertEquals(setOf("/notes/", "/notes-e2ee/"), serverFiles(loose).toSet())
        assertEquals(setOf("/notes/$WORK/", "/notes-e2ee/"), serverFiles(filed).toSet())
        // Je Notiz ein PUT: Der Ordner gilt nach dem Umschalten nicht als „schon angelegt“ (dirsFingerprint).
        listOf(loose, filed).forEach { note ->
            assertEquals(1, phone.dav.requests.count { it == "PUT /notes-e2ee/${note.id}.json" })
        }

        assertEquals(2, WebDavSyncService.switchE2eeLayout(phone.prefs, phone.storage, enabled = false))
        sync(phone, phone)
        assertFolder(phone, loose, null)
        assertFolder(phone, filed, WORK)
    }

    // Verlässt man die Einstellungen mittendrin, blieben sonst Notizen SYNCED, die es im neuen Layout nicht gibt.
    // Die nächste Löscherkennung legte sie in den Papierkorb.
    @Test fun `switching the layout finishes even when the caller is cancelled`() = runTest {
        everywhere()
        var layoutBeforeReset: Boolean? = null
        val storage = spyk(phone.storage)
        val job = launch(start = CoroutineStart.LAZY) {
            WebDavSyncService.switchE2eeLayout(phone.prefs, storage, enabled = false)
        }
        coEvery { storage.resetAllSyncStatusToPending() } coAnswers {
            layoutBeforeReset = phone.prefs.getBoolean(Constants.KEY_DEBUG_E2EE_LAYOUT, false)
            job.cancel()
            callOriginal()
        }

        job.join()

        assertEquals("erst PENDING, dann umschalten", true, layoutBeforeReset)
        assertFalse(phone.prefs.getBoolean(Constants.KEY_DEBUG_E2EE_LAYOUT, false))
        assertEquals(setOf(SyncStatus.PENDING), phone.storage.loadAllNotes(forceReload = true).map { it.syncStatus }.toSet())
    }

    @Test fun `an idle sync costs the same requests as in the plain layout`() = runTest {
        everywhere()
        phone.dav.clearRequests()

        sync(phone)

        assertEquals(
            listOf("GET /notes-e2ee/e2ee.json", "GET /notes-e2ee/deletions.json", "PROPFIND /notes-e2ee/", "GET /notes-e2ee/folders.json"),
            phone.dav.requests
        )
    }

    // Gefahr 5: Step 4.5 löschte den "alten" Pfad, der im flachen Layout die eben hochgeladene Datei ist.
    @Test fun `moving a note keeps it on the server`() = runTest {
        everywhere()

        mutations(phone).moveNotes(listOf(loose.id), WORK)
        sync(phone, tablet, phone)

        assertOnServerOnce(loose)
        assertFolder(phone, loose, WORK)
        assertFolder(tablet, loose, WORK)
    }

    @Test fun `renaming a folder keeps its notes on the server`() = runTest {
        everywhere()

        mutations(phone).renameFolder(WORK, JOB, localOnly = false)
        sync(phone, tablet, phone)

        assertOnServerOnce(filed)
        assertFolder(phone, filed, JOB)
        assertFolder(tablet, filed, JOB)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it.startsWith("DELETE") })
    }

    /** Wie MainFolders.deleteFolders mit „Notizen behalten“, danach restoreFolders. */
    @Test fun `deleting a folder and undoing it keeps its notes on the server`() = runTest {
        everywhere()

        mutations(phone).moveNotes(listOf(filed.id), target = null)
        folders(phone).deleteFolder(WORK)
        sync(phone, tablet)
        assertOnServerOnce(filed)
        assertFolder(tablet, filed, null)

        mutations(phone).moveBack(listOf(filed), localOnlyFolders = emptySet())
        folders(phone).addFolder(WORK)
        sync(phone, tablet, phone)

        assertOnServerOnce(filed)
        assertFolder(phone, filed, WORK)
        assertFolder(tablet, filed, WORK)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it == "DELETE /notes-e2ee/" })
    }

    @Test fun `a note moved into a local-only folder and back is on the server once`() = runTest {
        everywhere()
        folders(phone).addFolder(PRIVATE)
        folders(phone).setLocalOnly(PRIVATE, true)

        mutations(phone).moveNotes(listOf(loose.id), PRIVATE, targetLocalOnly = true)
        sync(phone, tablet)
        assertEquals(emptyList<String>(), serverFiles(loose))

        // Sekundenauflösung von getlastmodified: sonst gälte die Rückkehr als älter als die Löschung.
        phone.dav.clockAheadMs = 2_000
        mutations(phone).moveNotes(listOf(loose.id), target = null)
        sync(phone, tablet, phone)

        assertOnServerOnce(loose)
        assertFolder(phone, loose, null)
        assertFolder(tablet, loose, null)
    }

    // Im Klartext fällt das Verzeichnis eines nur-lokalen Ordners beim Listing weg, flach steht er erst im Body.
    @Test fun `a note in a folder that is local-only here is not downloaded`() = runTest {
        folders(phone).addFolder(PRIVATE)
        folders(phone).setLocalOnly(PRIVATE, true)
        val theirs = Note(title = "Fremd", content = "x", deviceId = "test", folderName = PRIVATE)
        folders(tablet).addFolder(PRIVATE)
        tablet.storage.saveNote(theirs)
        sync(tablet, phone)

        assertOnServerOnce(theirs)
        assertNull(phone.storage.loadNote(theirs.id))
    }

    // Flach steht der Ordner nur im Body. Ohne gemerkten ETag kostete so eine Notiz jeden Sync ein GET.
    @Test fun `a note in a local-only folder is fetched again only when it changes or the folder syncs`() = runTest {
        folders(phone).addFolder(PRIVATE)
        folders(phone).setLocalOnly(PRIVATE, true)
        val theirs = Note(title = "Fremd", content = "x", deviceId = "test", folderName = PRIVATE)
        val moving = Note(title = "Wandert", content = "x", deviceId = "test", folderName = PRIVATE)
        folders(tablet).addFolder(PRIVATE)
        tablet.storage.saveNote(theirs)
        tablet.storage.saveNote(moving)
        sync(tablet, phone)
        phone.dav.clearRequests()

        sync(phone)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { theirs.id in it || moving.id in it })

        tablet.dav.clockAheadMs = 2_000
        mutations(tablet).moveNotes(listOf(moving.id), target = null)
        sync(tablet, phone)
        assertFolder(phone, moving, null)
        assertNull(phone.storage.loadNote(theirs.id))

        folders(phone).setLocalOnly(PRIVATE, false)
        sync(phone)
        assertFolder(phone, theirs, PRIVATE)
    }

    /** Die Kopie hier verhält sich wie im Klartext-Layout: Sie geht in den Papierkorb und kommt mit dem Ordner zurück. */
    private suspend fun TestScope.movedIntoFolderThatIsLocalOnlyHere() {
        everywhere()
        folders(phone).addFolder(PRIVATE, dirty = false)
        folders(phone).setLocalOnly(PRIVATE, true)
        folders(tablet).addFolder(PRIVATE)
        mutations(tablet).moveNotes(listOf(loose.id), PRIVATE)
        sync(tablet, phone)
        phone.dav.clearRequests()

        sync(phone)

        assertEquals(SyncStatus.DELETED_ON_SERVER, phone.storage.loadNote(loose.id)!!.syncStatus)
        assertNotNull(phone.storage.loadNote(loose.id)!!.trashedAt)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { loose.id in it })
        assertFolder(phone, filed, WORK)
        assertFolder(tablet, loose, PRIVATE)

        folders(phone).setLocalOnly(PRIVATE, false)
        sync(phone)
        assertFolder(phone, loose, PRIVATE)
    }

    @Test fun `a note moved into a folder that is local-only here leaves this device`() = runTest {
        movedIntoFolderThatIsLocalOnlyHere()
        assertOnServerOnce(loose)
    }

    @Test fun `the plain layout treats that move the same way`() = runTest {
        listOf(phone, tablet).forEach { it.prefs.edit().putBoolean(Constants.KEY_DEBUG_E2EE_LAYOUT, false).apply() }
        movedIntoFolderThatIsLocalOnlyHere()
    }

    // Im Klartext bestimmt der Pfad den Ordner, flach der Body. Mit dem alten Ordner lüde der nächste Sync noch einmal hoch.
    @Test fun `using the server version takes its folder too`() = runTest {
        everywhere()
        folders(tablet).addFolder(JOB)
        mutations(tablet).moveNotes(listOf(filed.id), JOB)
        sync(tablet)
        phone.storage.updateNote(filed.id) { it.copy(content = "Phone", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        sync(phone)
        assertEquals(SyncStatus.CONFLICT, phone.storage.loadNote(filed.id)!!.syncStatus)
        phone.dav.clearRequests()

        assertTrue(SyncConflictResolver(phone.context, phone.storage, UnconfinedTestDispatcher(testScheduler)).useServer(filed.id))

        assertFolder(phone, filed, JOB)
        sync(phone)
        assertFolder(phone, filed, JOB)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it == "PUT /notes-e2ee/${filed.id}.json" })
    }

    private companion object {
        const val WORK = "work"
        const val JOB = "job"
        const val PRIVATE = "privat"
    }
}
