package dev.dettmer.simplenotes.ui.editor

import android.app.Application
import android.content.SharedPreferences
import androidx.lifecycle.SavedStateHandle
import dev.dettmer.simplenotes.models.ChecklistItem
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.DeviceIdGenerator
import dev.dettmer.simplenotes.utils.OpenViewModels
import dev.dettmer.simplenotes.widget.WidgetUpdateHelper
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Android beendet die App im Hintergrund, der Nutzer kehrt über „Zuletzt verwendet“ zurück: Das ViewModel
 * entsteht neu aus dem gespeicherten Zustand und dem ursprünglichen Intent.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NoteEditorViewModelProcessDeathTest {
    private lateinit var tmpDir: File
    private val viewModels = OpenViewModels()
    private lateinit var app: Application
    private lateinit var storage: NotesStorage
    private var autosave = true

    private val id = "c3d4e5f6-0718-4a29-8b3c-4d5e6f708192"
    private val stored = Note(id = id, title = "T", content = "base", updatedAt = 1_000L, deviceId = "d", syncStatus = SyncStatus.SYNCED)
    private val openStored = mapOf(NoteEditorViewModel.ARG_NOTE_ID to id)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkObject(WidgetUpdateHelper, DeviceIdGenerator)
        coEvery { WidgetUpdateHelper.refreshAllWidgets(any()) } just runs
        every { DeviceIdGenerator.getDeviceId(any()) } returns "device"
        tmpDir = Files.createTempDirectory("editor-process-death").toFile()
        val prefs = mockk<SharedPreferences>(relaxed = true) {
            every { getBoolean(Constants.KEY_AUTOSAVE_ENABLED, any()) } answers { autosave }
            every { getString(any(), any()) } answers { secondArg() }
        }
        app = mockk(relaxed = true) {
            every { filesDir } returns tmpDir
            every { noBackupFilesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns prefs
            every { applicationContext } returns this
        }
        storage = NotesStorage(app)
    }

    @After
    fun tearDown() {
        viewModels.stop()
        Dispatchers.resetMain()
        unmockkObject(WidgetUpdateHelper, DeviceIdGenerator)
        tmpDir.deleteRecursively()
    }

    private suspend fun open(handle: SavedStateHandle) =
        viewModels.add(NoteEditorViewModel(app, handle)).also { vm -> vm.uiState.first { !it.isLoading } }

    /** Verlassen, Prozessende, Rückkehr. [intent] setzt die Activity beim Neuaufbau wieder in den Handle. */
    private suspend fun leaveAndReturn(vm: NoteEditorViewModel, handle: SavedStateHandle, intent: Map<String, Any?>): NoteEditorViewModel {
        vm.saveOnBack()
        return open(SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) } + intent))
    }

    @Test
    fun `a new note is not created a second time`() = runTest {
        val handle = SavedStateHandle()
        val vm = open(handle)
        vm.updateContent("first")

        val back = leaveAndReturn(vm, handle, mapOf(NoteEditorViewModel.ARG_NOTE_ID to null))
        assertEquals("first", back.uiState.value.content)
        back.updateContent("first and more")
        back.saveOnBack()

        assertEquals(listOf("first and more"), storage.loadAllNotes().map { it.content })
    }

    @Test
    fun `a shared text is neither saved twice nor kept in the saved state`() = runTest {
        val intent = mapOf(NoteEditorViewModel.ARG_SHARED_TEXT to "Title\nBody", NoteEditorViewModel.ARG_NOTE_ID to null)
        val handle = SavedStateHandle(intent)
        val vm = open(handle)
        assertFalse(NoteEditorViewModel.ARG_SHARED_TEXT in handle)

        leaveAndReturn(vm, handle, intent).saveOnBack()

        assertEquals(listOf("Title" to "Body"), storage.loadAllNotes().map { it.title to it.content })
    }

    @Test
    fun `a shared text is appended only once`() = runTest {
        storage.saveNote(stored)
        val intent = mapOf(NoteEditorViewModel.ARG_SHARED_TEXT to "shared", NoteEditorViewModel.ARG_NOTE_ID to null)
        val handle = SavedStateHandle(intent + (NoteEditorViewModel.ARG_APPEND_TO_NOTE_ID to id))
        val vm = open(handle)
        vm.hasUnsavedChanges.first { it } // angehängt wird erst nach dem Laden

        leaveAndReturn(vm, handle, intent).saveOnBack()

        assertEquals("base\n\nshared", storage.loadNote(id)!!.content)
    }

    @Test
    fun `with autosave a version downloaded meanwhile is shown, not overwritten`() = runTest {
        storage.saveNote(stored)
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.saveOnBack()
        storage.saveNote(stored.copy(content = "from the other device", updatedAt = 5_000L))

        val back = leaveAndReturn(vm, handle, openStored)
        assertEquals("from the other device", back.uiState.value.content)
    }

    @Test
    fun `without autosave unsaved text and title come back and the file stays untouched`() = runTest {
        autosave = false
        storage.saveNote(stored)
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.updateTitle("New title")
        vm.contentProvider = { "base, unsaved" }

        val back = leaveAndReturn(vm, handle, openStored)

        assertEquals("New title" to "base, unsaved", back.uiState.value.let { it.title to it.content })
        assertFalse(back.uiState.value.isNewNote)
        assertTrue(back.hasUnsavedChanges.value)
        assertEquals("base", storage.loadNote(id)!!.content)

        back.saveNote()
        val saved = storage.awaitContent("base, unsaved")
        assertEquals(SyncStatus.PENDING, saved.syncStatus)
    }

    @Test
    fun `with autosave a failed save comes back as a draft`() = runTest {
        storage.saveNote(stored)
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.updateContent("unsaved")
        val notesDir = File(tmpDir, "notes")
        notesDir.setWritable(false)
        try {
            assertFalse(vm.saveOnBack())
        } finally {
            notesDir.setWritable(true)
        }

        val back = open(SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) } + openStored))

        assertEquals("unsaved", back.uiState.value.content)
        assertTrue(back.hasUnsavedChanges.value)
        assertEquals("base", storage.loadNote(id)!!.content)
    }

    @Test
    fun `without autosave a version downloaded meanwhile still raises a conflict`() = runTest {
        autosave = false
        storage.saveNote(stored)
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.updateContent("base, unsaved")
        vm.saveOnBack()
        storage.saveNote(stored.copy(content = "from the other device", updatedAt = 5_000L))

        val back = leaveAndReturn(vm, handle, openStored)
        back.saveNote()

        assertEquals(SyncStatus.CONFLICT, storage.awaitContent("base, unsaved").syncStatus)
    }

    @Test
    fun `without autosave an unsaved new checklist comes back as new`() = runTest {
        autosave = false
        val intent = mapOf(NoteEditorViewModel.ARG_NOTE_TYPE to NoteType.CHECKLIST.name)
        val handle = SavedStateHandle(intent)
        val vm = open(handle)
        vm.updateChecklistItemText(vm.checklistItems.value.single().id, "milk")

        val back = leaveAndReturn(vm, handle, intent)
        back.reloadFromStorage()

        assertEquals(listOf("milk"), back.checklistItems.value.map { it.text })
        assertTrue(back.uiState.value.isNewNote)
        assertEquals(ToolbarTitle.NEW_CHECKLIST, back.uiState.value.toolbarTitle)
        assertTrue(storage.loadAllNotes().isEmpty())
    }

    @Test
    fun `resuming does not replace unsaved checklist items with the stored ones`() = runTest {
        autosave = false
        storage.saveNote(
            stored.copy(noteType = NoteType.CHECKLIST, content = "", checklistItems = listOf(ChecklistItem(id = "a", text = "milk")))
        )
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.checklistItems.first { it.isNotEmpty() } // kommen erst nach isLoading, hier auf einem anderen Thread
        vm.updateChecklistItemText("a", "oat milk")

        val back = leaveAndReturn(vm, handle, openStored)
        back.reloadFromStorage()

        assertEquals(listOf("oat milk"), back.checklistItems.value.map { it.text })
    }

    @Test
    fun `without autosave a huge draft comes back and the saved state stays small`() = runTest {
        autosave = false
        val long = "äx\n\u0000".repeat(125_000)
        storage.saveNote(stored.copy(content = long))
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.updateContent(long + "unsaved")

        val back = leaveAndReturn(vm, handle, openStored)

        assertEquals(long + "unsaved", back.uiState.value.content)
        assertTrue(handle.keys().all { (handle.get<Any?>(it) as? String).orEmpty().length < 100 })
    }

    @Test
    fun `a draft survives a second process death without further edits`() = runTest {
        autosave = false
        storage.saveNote(stored)
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.updateContent("unsaved")
        vm.saveOnBack()

        // Android beendet die App zweimal, dazwischen kam der Editor nicht bis onPause
        open(SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) }))
        val back = open(SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) }))

        assertEquals("unsaved", back.uiState.value.content)
    }

    @Test
    fun `saving removes the draft`() = runTest {
        autosave = false
        storage.saveNote(stored)
        val vm = open(SavedStateHandle(openStored))
        vm.updateContent("unsaved")
        vm.saveOnBack()
        assertEquals(1, drafts().size)

        vm.saveNote()
        vm.hasUnsavedChanges.first { !it }

        assertEquals(emptyList<File>(), drafts())
    }

    @Test
    fun `leaving for good removes the draft`() = runTest {
        autosave = false
        storage.saveNote(stored)
        val vm = open(SavedStateHandle(openStored))
        vm.updateContent("unsaved")
        vm.saveOnBack()
        assertEquals(1, drafts().size)

        vm.saveOnBack(finishing = true)

        assertEquals(emptyList<File>(), drafts())
        assertEquals("base", storage.loadNote(id)!!.content)
    }

    @Test
    fun `only old drafts of other editors are cleaned up`() = runTest {
        autosave = false
        storage.saveNote(stored)
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.updateContent("unsaved")
        vm.saveOnBack()
        val tooOld = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(NoteEditorViewModel.DRAFT_MAX_AGE_DAYS + 1)
        drafts().single().setLastModified(tooOld)
        val orphan = File(draftDir, "orphan").apply { writeText("x") }.also { it.setLastModified(tooOld) }
        val recent = File(draftDir, "recent").apply { writeText("x") }

        val back = open(SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) }))
        withContext(Dispatchers.IO) { repeat(500) { if (orphan.exists()) delay(10) } }

        assertFalse(orphan.exists())
        assertTrue(recent.exists())
        assertEquals("unsaved", back.uiState.value.content)
        assertEquals(2, drafts().size)
    }

    @Test
    fun `a draft that cannot be written does not crash the app`() = runTest {
        autosave = false
        storage.saveNote(stored)
        draftDir.writeText("not a directory")
        val handle = SavedStateHandle(openStored)
        val vm = open(handle)
        vm.updateContent("unsaved")

        val back = leaveAndReturn(vm, handle, openStored)

        assertEquals("base", back.uiState.value.content)
    }

    private val draftDir get() = File(tmpDir, NoteEditorViewModel.DRAFT_DIR)

    private fun drafts(): List<File> = draftDir.listFiles().orEmpty().toList()

    /** saveNote() kehrt sofort zurück und schreibt auf Dispatchers.IO. */
    private suspend fun NotesStorage.awaitContent(content: String): Note {
        repeat(500) {
            loadNote(id)?.takeIf { it.content == content }?.let { return it }
            withContext(Dispatchers.IO) { delay(10) }
        }
        error("note was not saved")
    }
}
