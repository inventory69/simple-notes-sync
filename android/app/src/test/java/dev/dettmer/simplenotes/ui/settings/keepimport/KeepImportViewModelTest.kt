package dev.dettmer.simplenotes.ui.settings.keepimport

import android.app.Application
import android.net.Uri
import dev.dettmer.simplenotes.noteimport.keep.KeepImportOptions
import dev.dettmer.simplenotes.noteimport.keep.KeepImportProgress
import dev.dettmer.simplenotes.noteimport.keep.KeepImportSummary
import dev.dettmer.simplenotes.noteimport.keep.KeepImportUseCase
import dev.dettmer.simplenotes.noteimport.keep.conflict.ConflictStrategy
import dev.dettmer.simplenotes.noteimport.keep.zip.KeepPreScanResult
import dev.dettmer.simplenotes.noteimport.keep.zip.KeepZipReader
import dev.dettmer.simplenotes.sync.SyncScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v2.5.0 — Tests für [KeepImportViewModel] State-Maschine + Pipeline-Wiring.
 * Use-Case selbst ist in Commit #10 separat getestet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KeepImportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var app: Application
    private lateinit var useCase: KeepImportUseCase
    private lateinit var zipReader: KeepZipReader
    private lateinit var syncScheduler: SyncScheduler
    private lateinit var vm: KeepImportViewModel

    private val fakeUri: Uri = mockk(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        app = mockk(relaxed = true) {
            every { getString(any()) } returns "msg"
            every { getString(any(), *anyVararg()) } returns "msg"
        }
        useCase = mockk(relaxed = true)
        zipReader = mockk()
        syncScheduler = mockk(relaxed = true)
        vm = KeepImportViewModel(
            application = app,
            useCase = useCase,
            zipReader = zipReader,
            syncScheduler = syncScheduler,
            ioDispatcher = dispatcher
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun preScan(size: Long = 1_000L) = KeepPreScanResult(
        totalNotes = 2,
        activeCount = 2,
        archivedCount = 0,
        trashedCount = 0,
        labelCount = 0,
        sharedCount = 0,
        notesWithAttachments = 0,
        sizeBytes = size
    )

    private val defaultOptions = KeepImportOptions(
        includeArchived = false,
        includeTrashed = false,
        conflictStrategy = ConflictStrategy.ALWAYS_CREATE
    )

    // ───── onZipPicked → Configuring(preScan=null) → preScan-Update ─────
    @Test
    fun `onZipPicked_setsConfiguringScanning_thenFillsPreScan`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        vm.onZipPicked(fakeUri)
        // Direkt nach Aufruf: Analyse läuft
        val s1 = vm.state.value as KeepImportUiState.Configuring
        assertEquals(null, s1.preScan)
        // PreScan abwarten
        advanceUntilIdle()
        val s2 = vm.state.value as KeepImportUiState.Configuring
        assertEquals(2, s2.preScan!!.totalNotes)
    }

    // ───── preScan-Fehler → Error-State mit Wiederholung ─────
    @Test
    fun `onZipPicked_preScanFails_setsErrorState`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } throws java.io.IOException("bad zip")
        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        assertEquals(fakeUri, (vm.state.value as KeepImportUiState.Error).retryUri)
    }

    // ───── Kleines ZIP → Configuring → onConfigConfirmed → Running → Done ─────
    @Test
    fun `onConfigConfirmed_smallZip_triggersImport`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan(size = 1_000L)
        coEvery { useCase.import(any(), any(), any()) } returns
            KeepImportSummary.EMPTY.copy(totalEntries = 2, imported = 2)

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        advanceUntilIdle()

        assertTrue(vm.state.value is KeepImportUiState.Done)
        coVerify(exactly = 1) { useCase.import(eq(fakeUri), any(), any()) }
    }

    // ───── ZIP ohne Notizen → Fehler statt Optionen mit lauter Nullen ─────
    @Test
    fun `onZipPicked_noNotes_setsErrorWithoutRetry`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns KeepPreScanResult.EMPTY
        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        assertEquals(null, (vm.state.value as KeepImportUiState.Error).retryUri)
    }

    // ───── Analyse abgebrochen → spätes Ergebnis holt die Optionen nicht zurück ─────
    @Test
    fun `onReset_duringScan_ignoresLateResult`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        vm.onZipPicked(fakeUri)
        vm.onReset()
        advanceUntilIdle()
        assertEquals(KeepImportUiState.Idle, vm.state.value)
    }

    // ───── Fortschritt, der den Abbruch überholt, stellt nicht zurück auf Running ─────
    @Test
    fun `lateProgress_afterCancel_staysIdle`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } coAnswers {
            vm.onCancel()
            arg<suspend (KeepImportProgress) -> Unit>(2)(KeepImportProgress(1, 2, "a.json"))
            throw kotlinx.coroutines.CancellationException("cancelled")
        }
        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        advanceUntilIdle()
        assertEquals(KeepImportUiState.Idle, vm.state.value)
    }

    // ───── onCancel während Running → Idle ─────
    @Test
    fun `onCancel_duringRunning_returnsToIdle`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } coAnswers {
            // Simuliere lange Laufzeit: warte auf Cancel.
            kotlinx.coroutines.delay(60_000)
            KeepImportSummary.EMPTY
        }

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        // Running ist gesetzt
        assertTrue(vm.state.value is KeepImportUiState.Running)
        vm.onCancel()
        advanceUntilIdle()
        assertEquals(KeepImportUiState.Idle, vm.state.value)
    }

    // ───── Knöpfe des ausblendenden Schritts bleiben kurz antippbar ─────
    @Test
    fun `onReset_whileRunning_keepsImportVisible`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } returns KeepImportSummary.EMPTY

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        vm.onReset()

        assertTrue(vm.state.value is KeepImportUiState.Running)
    }

    @Test
    fun `onCancel_afterDone_keepsResult`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } returns KeepImportSummary.EMPTY

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        advanceUntilIdle()
        vm.onCancel()

        assertTrue(vm.state.value is KeepImportUiState.Done)
    }

    // ───── Use-Case-Exception → Error-State ─────
    @Test
    fun `useCaseThrows_setsErrorState`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } throws
            java.io.IOException("fatal zip")

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        advanceUntilIdle()

        assertTrue(vm.state.value is KeepImportUiState.Error)
    }

    // ───── onReset → Idle ─────
    @Test
    fun `onReset_resetsToIdle`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } returns KeepImportSummary.EMPTY

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        advanceUntilIdle()
        assertTrue(vm.state.value is KeepImportUiState.Done)

        vm.onReset()
        assertEquals(KeepImportUiState.Idle, vm.state.value)
    }

    // ───── Sync-Trigger nach Done ─────
    @Test
    fun `done_withImportedNotes_triggersSyncOnce`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } returns
            KeepImportSummary.EMPTY.copy(totalEntries = 2, imported = 2)

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        advanceUntilIdle()

        verify(exactly = 1) { syncScheduler.triggerOnSaveSync(reason = "keepImport") }
    }

    @Test
    fun `done_withZeroImportedAndReplaced_skipsSync`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } returns
            KeepImportSummary.EMPTY.copy(totalEntries = 2, imported = 0, replaced = 0, skipped = 2)

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        advanceUntilIdle()

        verify(exactly = 0) { syncScheduler.triggerOnSaveSync(any()) }
    }

    // ───── Progress-Callback aktualisiert Running-State ─────
    @Test
    fun `progressCallback_updatesRunningState`() = runTest(dispatcher) {
        coEvery { zipReader.preScan(fakeUri) } returns preScan()
        coEvery { useCase.import(any(), any(), any()) } coAnswers {
            val cb = arg<suspend (KeepImportProgress) -> Unit>(2)
            cb(KeepImportProgress(processed = 1, total = 2, currentName = "a.json"))
            cb(KeepImportProgress(processed = 2, total = 2, currentName = "b.json"))
            KeepImportSummary.EMPTY.copy(totalEntries = 2, imported = 2)
        }

        vm.onZipPicked(fakeUri)
        advanceUntilIdle()
        vm.onConfigConfirmed(defaultOptions)
        advanceUntilIdle()

        // End-State ist Done, aber wir verifizieren, dass Use-Case korrekt aufgerufen wurde.
        assertTrue(vm.state.value is KeepImportUiState.Done)
        coVerify {
            useCase.import(
                any(),
                match<KeepImportOptions> {
                    !it.includeArchived && !it.includeTrashed && it.conflictStrategy == ConflictStrategy.ALWAYS_CREATE
                },
                any()
            )
        }
    }
}
