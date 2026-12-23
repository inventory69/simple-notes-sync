package dev.dettmer.simplenotes.ui.settings

import android.app.Application
import androidx.lifecycle.viewModelScope
import dev.dettmer.simplenotes.backup.RestoreMode
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.sync.SyncHarness
import dev.dettmer.simplenotes.sync.WebDavSyncService
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Wechsel von Server oder Sync-Ordner, während im Hintergrund Syncs laufen: echtes ViewModel und echter Sync
 * gegen [SyncHarness]. Im Ordner `archive` liegt schon die Notiz eines anderen Geräts, erst damit greift die
 * Löscherkennung.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ServerSettingsTargetSwitchTest {
    private lateinit var h: SyncHarness
    private lateinit var app: Application
    private lateinit var vm: SettingsViewModel

    private val note = Note(title = "Meine", content = "x", deviceId = "test")
    private val trashed = Note(title = "Getrasht", content = "x", deviceId = "test", trashedAt = System.currentTimeMillis())
    private val foreign = Note(title = "Fremd", content = "y", deviceId = "other", syncStatus = SyncStatus.SYNCED)

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        h = SyncHarness()
        every { CredentialStore.setCredentials(any(), any(), any()) } returns true
        app = mockk(relaxed = true) {
            every { applicationContext } returns this@mockk
            every { filesDir } answers { h.context.filesDir }
            every { cacheDir } answers { h.context.cacheDir }
            every { noBackupFilesDir } answers { h.context.noBackupFilesDir }
            every { getSharedPreferences(any(), any()) } answers { h.context.getSharedPreferences(firstArg(), secondArg()) }
            every { getString(any()) } returns "msg"
            every { getString(any(), *anyVararg()) } returns "msg"
        }
        save(note)
        save(trashed)
        h.dav.putFile("/archive/${foreign.id}.json", foreign.toJson())
        sync()
        vm = SettingsViewModel(app)
    }

    @After fun tearDown() {
        // Die Erreichbarkeitsprüfung läuft auf IO weiter und käme sonst ohne Main zurück, in einem fremden Test
        runBlocking { vm.viewModelScope.coroutineContext.job.cancelAndJoin() }
        Dispatchers.resetMain()
        h.close()
    }

    /** Wie der Hintergrund-Sync: eigene Instanz, liest alles aus den Prefs. */
    private fun sync() = runBlocking { assertTrue(WebDavSyncService(h.context).syncNotes(trigger = null).isSuccess) }

    private fun save(n: Note) = runBlocking { h.storage.saveNote(n) }

    private fun load(n: Note) = runBlocking { h.storage.loadNote(n.id) }

    private fun await(condition: () -> Boolean) = runBlocking { withTimeout(5_000) { while (!condition()) delay(5) } }

    private fun folderInPrefs() = h.prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, null)

    private fun migrateTo(folder: String) {
        vm.server.updateSyncFolderName(folder)
        vm.server.onFolderChangeConfirmedMigrate()
        await { !vm.server.folderChangeInProgress.value }
    }

    private fun switchTo(folder: String) {
        vm.server.updateSyncFolderName(folder)
        vm.server.onFolderChangeConfirmedSwitch()
        await { !vm.server.folderChangeInProgress.value }
    }

    private fun assertNotesKept() {
        assertNull("in den Papierkorb gelegt", load(note)!!.trashedAt)
        assertEquals(SyncStatus.SYNCED, load(note)!!.syncStatus)
        assertNotNull("endgültig gelöscht", load(trashed))
    }

    private fun assertBothIn(folder: String) = listOf(note, trashed).forEach {
        assertTrue("${it.title} fehlt in $folder", h.dav.exists("$folder${it.id}.json"))
    }

    @Test fun `a background sync keeps using the old folder until the new one is confirmed`() {
        vm.server.updateSyncFolderName("archive")
        h.dav.clearRequests()

        sync()

        assertNotesKept()
        assertNull("fremde Notiz geholt", load(foreign))
        assertEquals(emptyList<String>(), h.dav.requests.filter { "/archive" in it })
    }

    @Test fun `a background sync keeps using the old server and credentials until the new ones are confirmed`() {
        vm.server.updateServerHost("anderswo.invalid")
        vm.server.updateUsername("neu")
        vm.server.updatePassword("geheim")

        sync()

        assertNotesKept()
        verify(exactly = 0) { CredentialStore.setCredentials(any(), any(), any()) }
        vm.server.onFolderChangeCancelled()
        assertEquals(h.server.url("/").toString(), vm.server.currentFullServerUrl())
        assertEquals("user" to "pw", vm.server.username.value to vm.server.password.value)
    }

    @Test fun `typing the old server again stores credentials entered in between`() {
        val host = vm.server.serverHost.value
        vm.server.updateServerHost("anderswo.invalid")
        vm.server.updatePassword("geheim")

        vm.server.updateServerHost(host)

        verify(exactly = 1) { CredentialStore.setCredentials(any(), "user", "geheim") }
    }

    @Test fun `the connection test checks the unconfirmed target without storing it`() {
        vm.server.updateSyncFolderName("archive")
        h.dav.clearRequests()

        vm.connection.testConnection()
        await { vm.connection.serverStatus.value == SettingsViewModel.ServerStatus.Reachable }

        assertTrue(h.dav.requests.toString(), h.dav.requests.any { it == "GET /archive-e2ee/e2ee.json" })
        assertEquals("notes", folderInPrefs())
    }

    @Test fun `taking the notes along uploads everything the new folder does not have`() {
        migrateTo("archive")
        assertEquals("archive", folderInPrefs())
        assertFalse(vm.server.remoteTargetChangePending.value)

        sync()

        assertNotesKept()
        assertBothIn("/archive/")
        assertNotNull(load(foreign))
        assertBothIn("/notes/")
    }

    // Derselbe Server unter neuer Adresse, oder zurück in einen Ordner, in dem andere weitergearbeitet haben.
    @Test fun `taking the notes along keeps a newer version another device put there`() {
        val newer = note.copy(content = "neu vom Tablet", updatedAt = note.updatedAt + 1000, syncStatus = SyncStatus.SYNCED)
        h.dav.putFile("/archive/${note.id}.json", newer.toJson())

        migrateTo("archive")
        sync()

        assertTrue(h.dav.text("/archive/${note.id}.json")!!.contains("neu vom Tablet"))
        assertEquals("neu vom Tablet", load(note)!!.content)
    }

    @Test fun `taking the notes along uploads a newer local version`() {
        h.dav.putFile("/archive/${note.id}.json", note.copy(content = "alt", updatedAt = note.updatedAt - 1000).toJson())

        migrateTo("archive")
        repeat(2) { sync() }

        assertTrue(h.dav.text("/archive/${note.id}.json")!!.contains("\"x\""))
    }

    @Test fun `an unsynced edit meets another version in the new folder as a conflict`() {
        val theirs = note.copy(content = "Tablet", updatedAt = note.updatedAt + 1000, syncStatus = SyncStatus.SYNCED)
        h.dav.putFile("/archive/${note.id}.json", theirs.toJson())
        save(note.copy(content = "Telefon", updatedAt = note.updatedAt + 2000, syncStatus = SyncStatus.PENDING))

        migrateTo("archive")
        sync()

        assertEquals(SyncStatus.CONFLICT, load(note)!!.syncStatus)
        assertTrue(h.dav.text("/archive/${note.id}.json")!!.contains("Tablet"))
    }

    /** Dort wurde seitdem nur die Farbe geändert. Die Änderung muss trotzdem die jüngere sein, sonst übergehen sie andere Geräte. */
    @Test fun `an unsynced edit is uploaded when the new folder still has the last synced text`() {
        val theirs = note.copy(color = "#FF0000", updatedAt = note.updatedAt + 5000, syncStatus = SyncStatus.SYNCED)
        h.dav.putFile("/archive/${note.id}.json", theirs.toJson())
        save(note.copy(content = "Telefon", updatedAt = note.updatedAt + 2000, syncStatus = SyncStatus.PENDING))

        migrateTo("archive")
        sync()

        assertNotesKept()
        val uploaded = Note.fromJson(h.dav.text("/archive/${note.id}.json")!!)!!
        assertEquals("Telefon", uploaded.content)
        assertTrue(uploaded.updatedAt > theirs.updatedAt)
    }

    @Test fun `an unsynced edit asks when the version in the new folder cannot be read`() {
        h.dav.putFile("/archive/${note.id}.json", note.copy(syncStatus = SyncStatus.SYNCED).toJson())
        h.dav.respond("/archive/${note.id}.json", 500, method = "GET")
        save(note.copy(content = "Telefon", updatedAt = note.updatedAt + 2000, syncStatus = SyncStatus.PENDING))

        migrateTo("archive")
        runBlocking { WebDavSyncService(h.context).syncNotes(trigger = null) }

        assertEquals(SyncStatus.CONFLICT, load(note)!!.syncStatus)
        assertEquals("Telefon", load(note)!!.content)
        assertFalse(h.dav.text("/archive/${note.id}.json")!!.contains("Telefon"))
    }

    @Test fun `a failed listing of the new folder changes nothing and is made up for later`() {
        migrateTo("archive")
        h.dav.respond("/archive/", 500)
        runBlocking { assertFalse(WebDavSyncService(h.context).syncNotes(trigger = null).isSuccess) }
        assertNotesKept()

        h.dav.respondNormally("/archive/")
        sync()

        assertNotesKept()
        assertBothIn("/archive/")
    }

    @Test fun `the same server under a new address downloads nothing again`() {
        val address = h.server.url("/").toString()
        val other = if ("localhost" in address) address.replace("localhost", "127.0.0.1") else address.replace("127.0.0.1", "localhost")
        vm.server.updateServerHost(other.removePrefix("http://"))
        assertTrue(vm.server.remoteTargetChangePending.value)
        vm.server.onFolderChangeConfirmedMigrate()
        await { !vm.server.folderChangeInProgress.value }
        h.dav.clearRequests()

        sync()

        assertNotesKept()
        assertEquals(emptyList<String>(), h.dav.requests.filter { note.id in it || trashed.id in it })
    }

    // Geleert gilt als entfernt, danach ist es eine Ersteinrichtung ohne Rückfrage.
    @Test fun `a server entered after clearing the old one gets the notes`() {
        vm.server.updateServerHost("")
        h.dav.putFile("/sub/notes/${foreign.id}.json", foreign.toJson())

        SettingsViewModel(app).server.updateServerHost(h.server.url("/sub").toString().removePrefix("http://"))
        sync()

        assertNotesKept()
        assertBothIn("/sub/notes/")
    }

    @Test fun `another user on the same server gets the notes`() {
        every { CredentialStore.getUsername(any()) } returns "anderer"
        h.dav.wipe() // dessen eigener Baum
        h.dav.putFile("/notes/${foreign.id}.json", foreign.toJson())

        sync()

        assertNotesKept()
        assertBothIn("/notes/")
    }

    @Test fun `missing credentials are reported until both are entered and never in offline mode`() {
        assertFalse(vm.server.credentialsMissing.value)

        vm.server.updatePassword("")
        assertTrue(vm.server.credentialsMissing.value)
        vm.server.setOfflineMode(true)
        assertFalse(vm.server.credentialsMissing.value)
        vm.server.setOfflineMode(false)
        assertTrue(vm.server.credentialsMissing.value)

        vm.server.updatePassword("neu")
        assertFalse(vm.server.credentialsMissing.value)
    }

    @Test fun `switching between http and https is the same target`() {
        val known = h.prefs.getString(Constants.KEY_SYNC_STATE_TARGET, null)!!
        vm.server.updateProtocol(true)

        assertTrue(h.prefs.getString(Constants.KEY_SERVER_URL, "")!!.startsWith("https://"))
        assertFalse(known.contains("http"))
        assertFalse(vm.server.remoteTargetChangePending.value)
    }

    @Test fun `merging from a changed server keeps the notes it does not have`() {
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "archive").apply()

        runBlocking { assertTrue(WebDavSyncService(h.context).restoreFromServer(RestoreMode.MERGE).isSuccess) }
        sync()

        assertNotesKept()
        assertBothIn("/archive/")
    }

    @Test fun `not taking the notes along leaves only the new folder's notes`() {
        switchTo("archive")
        sync()

        assertEquals("archive", folderInPrefs())
        assertNull(load(note))
        assertNotNull(load(foreign))
        assertFalse("in den neuen Ordner geladen", h.dav.exists("/archive/${note.id}.json"))
        assertBothIn("/notes/")
    }

    @Test fun `the warning before leaving notes behind counts an open conflict`() {
        save(note.copy(syncStatus = SyncStatus.CONFLICT))
        vm.server.updateSyncFolderName("archive")

        vm.server.requestRemoteChangeDecision()
        await { vm.server.folderChangePrompt.value != null }

        assertEquals(1, vm.server.folderChangePrompt.value!!.unsyncedCount)
    }

    @Test fun `a locked folder keeps the notes and the old target`() {
        h.dav.putFile("/archive-e2ee/e2ee.json", E2EE_MARKER)

        switchTo("archive")

        assertEquals("notes", folderInPrefs())
        assertEquals("notes", vm.server.syncFolderName.value)
        assertNotesKept()
    }

    @Test fun `replacing the local collection preserves only real deletions`() {
        runBlocking { h.storage.trackDeletionSafe("earlier", "test") }
        val before = h.storage.loadDeletionTracker()

        switchTo("archive")

        assertNull(load(note))
        assertTrue(h.storage.isNoteDeleted("earlier"))
        assertTrue(before == h.storage.loadDeletionTracker())
    }

    @Test fun `a note whose download failed while switching arrives with the next sync`() {
        h.dav.putFile("/archive/${note.id}.json", note.copy(syncStatus = SyncStatus.SYNCED).toJson())
        h.dav.respond("/archive/${note.id}.json", 500)
        switchTo("archive")
        assertNull(load(note))

        h.dav.respondNormally("/archive/${note.id}.json")
        sync()

        assertNotNull(load(note))
    }

    @Test fun `the target does not change while a sync is running`() = runBlocking {
        val syncRuns = CompletableDeferred<Unit>()
        val syncEnds = CompletableDeferred<Unit>()
        val running = launch(Dispatchers.IO) {
            WebDavSyncService.withSyncPaused {
                syncRuns.complete(Unit)
                syncEnds.await()
            }
        }
        syncRuns.await()
        vm.server.updateSyncFolderName("archive")
        vm.server.onFolderChangeConfirmedMigrate()
        assertTrue(vm.server.folderChangeInProgress.value)
        assertEquals("notes", folderInPrefs())

        syncEnds.complete(Unit)
        running.join()
        await { !vm.server.folderChangeInProgress.value }
        assertEquals("archive", folderInPrefs())
    }

    private companion object {
        const val E2EE_MARKER = """{"format":"simple-notes-e2ee"}"""
    }
}
