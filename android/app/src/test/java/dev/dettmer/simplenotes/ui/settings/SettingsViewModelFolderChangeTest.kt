package dev.dettmer.simplenotes.ui.settings

import android.app.Application
import androidx.lifecycle.viewModelScope
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FakeSharedPreferences
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.nio.file.Files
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 🆕 v2.11.0 — Tests für den Ordnerwechsel-Bestätigungsdialog in [SettingsViewModel].
 *
 * `WebDavSyncService` und `NotesStorage` werden im ViewModel inline `new`-t (kein DI-Seam)
 * und nutzen intern echtes `Dispatchers.IO` — analog zu `syncNow()`/`testConnection()` bleibt
 * der Online-Switch-Pfad daher untested. Da echte Hintergrund-Threads nicht von
 * `TestCoroutineScheduler`/`advanceUntilIdle()` erfasst werden, wird auf einen Main-Dispatcher
 * mit Test-affinem, aber unconfined Verhalten gesetzt und asynchron gesetzter State per
 * kurzem, real wartendem Poll abgewartet (kein `Thread.sleep`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelFolderChangeTest {
    private lateinit var tmpDir: File
    private lateinit var fakePrefs: FakeSharedPreferences
    private lateinit var app: Application
    private lateinit var vm: SettingsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        tmpDir = Files.createTempDirectory("settings-vm-folder-test").toFile()
        fakePrefs = FakeSharedPreferences()
        // Baseline: bestehende Verbindung, sonst gated remoteTargetChangePending den
        // Ordnerwechsel nicht mehr (Erstsetup-Guard, siehe SettingsViewModel).
        fakePrefs.edit().putString(Constants.KEY_SERVER_URL, "https://example.com").apply()
        app = mockk(relaxed = true) {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns fakePrefs
            every { applicationContext } returns this
            every { getString(any()) } returns "msg"
            every { getString(any(), *anyVararg()) } returns "msg"
        }
        vm = SettingsViewModel(app)
    }

    @After
    fun tearDown() {
        // Das Zählen nach dem Wechsel läuft auf IO weiter und käme sonst ohne Main zurück, in einem fremden Test
        runBlocking { vm.viewModelScope.coroutineContext.job.cancelAndJoin() }
        Dispatchers.resetMain()
        tmpDir.deleteRecursively()
    }

    private fun seedNote(id: String, status: SyncStatus) = runBlocking {
        NotesStorage(app).saveNote(
            Note(id = id, title = "t-$id", content = "c", deviceId = "dev", syncStatus = status)
        )
    }

    /** Real (non-virtual) bounded wait for state set on a background thread (no DI seam to mock it away). */
    private fun awaitCondition(timeoutMs: Long = 2000, condition: () -> Boolean) = runBlocking {
        withTimeout(timeoutMs) {
            while (!condition()) delay(5)
        }
    }

    // ───── remoteTargetChangePending flow: false → true → false after revert ─────
    @Test
    fun `remoteTargetChangePending flips on change and back on revert`() {
        assertFalse(vm.server.remoteTargetChangePending.value)

        vm.server.updateSyncFolderName("archive")
        awaitCondition { vm.server.remoteTargetChangePending.value }
        assertTrue(vm.server.remoteTargetChangePending.value)

        vm.server.onFolderChangeCancelled()
        awaitCondition { !vm.server.remoteTargetChangePending.value }
        assertEquals(Constants.DEFAULT_SYNC_FOLDER_NAME, vm.server.syncFolderName.value)
    }

    // ───── requestRemoteChangeDecision(): unsyncedCount counts only PENDING + LOCAL_ONLY ─────
    @Test
    fun `requestRemoteChangeDecision counts only PENDING and LOCAL_ONLY notes`() {
        seedNote("synced", SyncStatus.SYNCED)
        seedNote("pending", SyncStatus.PENDING)
        seedNote("local-only", SyncStatus.LOCAL_ONLY)

        vm.server.updateSyncFolderName("archive")
        vm.server.requestRemoteChangeDecision()
        awaitCondition { vm.server.folderChangePrompt.value != null }

        val prompt = vm.server.folderChangePrompt.value
        assertEquals(2, prompt?.unsyncedCount)
        assertEquals(1, prompt?.localOnlyCount)
        assertEquals(Constants.DEFAULT_SYNC_FOLDER_NAME, prompt?.oldLabel)
        assertEquals("archive", prompt?.newLabel)
    }

    // ───── Cancel: syncFolderName reverted in state AND in prefs ─────
    @Test
    fun `onFolderChangeCancelled reverts state and prefs`() {
        val confirmed = vm.server.syncFolderName.value
        vm.server.updateSyncFolderName("archive")

        vm.server.onFolderChangeCancelled()

        assertEquals(confirmed, vm.server.syncFolderName.value)
        assertEquals(confirmed, fakePrefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME))
        assertFalse(vm.server.remoteTargetChangePending.value)
    }

    // ───── Migrate: nur das Ziel, die Notizen gleicht der nächste Sync ab (ServerSettingsTargetSwitchTest) ─────
    @Test
    fun `onFolderChangeConfirmedMigrate stores the target only then`() {
        vm.server.updateSyncFolderName("archive")
        assertFalse("not before the decision", fakePrefs.contains(Constants.KEY_SYNC_FOLDER_NAME))

        vm.server.onFolderChangeConfirmedMigrate()
        awaitCondition { !vm.server.remoteTargetChangePending.value }

        assertEquals("archive", fakePrefs.getString(Constants.KEY_SYNC_FOLDER_NAME, null))
    }

    // ───── Switch while offline: guard reverts without touching the network layer ─────
    @Test
    fun `onFolderChangeConfirmedSwitch reverts folder when offline`() {
        val confirmed = vm.server.syncFolderName.value
        vm.server.setOfflineMode(true)
        vm.server.updateSyncFolderName("archive")

        vm.server.onFolderChangeConfirmedSwitch()

        assertEquals(confirmed, vm.server.syncFolderName.value)
        assertEquals(confirmed, fakePrefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME))
        assertFalse(vm.server.remoteTargetChangePending.value)
    }

    // ───── Completion event: Race-Fix (warm-plotting-thompson) — Navigation darf erst nach
    // diesem Signal erfolgen, auch im synchronen Offline-Zweig ─────
    @Test
    fun `onFolderChangeConfirmedSwitch emits completion event when offline`() = runBlocking {
        val confirmed = vm.server.syncFolderName.value
        vm.server.setOfflineMode(true)
        vm.server.updateSyncFolderName("archive")

        // Dispatchers.Main (UnconfinedTestDispatcher) statt runBlocking's Default-Dispatcher:
        // sonst startet der Collector erst beim nächsten Suspend-Point des Testkörpers, also
        // NACH dem synchronen tryEmit() unten — das Signal ginge am Subscriber vorbei.
        var completed = false
        val job = launch(Dispatchers.Main) { vm.server.folderChangeCompleted.collect { completed = true } }
        vm.server.onFolderChangeConfirmedSwitch()
        awaitCondition { completed }
        job.cancel()

        assertEquals(confirmed, vm.server.syncFolderName.value)
        assertFalse(vm.server.folderChangeInProgress.value)
    }

    // ───── Erstkonfiguration: ohne je bestätigte Verbindung kein Gate auf Ordnerwechsel ─────
    @Test
    fun `folder change does not gate during first-time setup (no confirmed server)`() {
        val freshPrefs = FakeSharedPreferences()
        val freshApp = mockk<Application>(relaxed = true) {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns freshPrefs
            every { applicationContext } returns this
            every { getString(any()) } returns "msg"
            every { getString(any(), *anyVararg()) } returns "msg"
        }
        val freshVm = SettingsViewModel(freshApp)
        freshVm.server.updateSyncFolderName("archive")
        assertFalse(freshVm.server.remoteTargetChangePending.value)
    }
}
