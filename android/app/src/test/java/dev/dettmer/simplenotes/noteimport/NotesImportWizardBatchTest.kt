package dev.dettmer.simplenotes.noteimport

import android.content.Context
import android.net.Uri
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.noteimport.keep.conflict.ConflictStrategy
import dev.dettmer.simplenotes.storage.NotesStorage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/** [NotesImportWizard.importFiles] mit lokalen Dateien gegen einen echten [NotesStorage]. */
class NotesImportWizardBatchTest {
    private lateinit var tmpDir: File
    private lateinit var context: Context
    private lateinit var storage: NotesStorage
    private lateinit var wizard: NotesImportWizard

    @Before fun setUp() {
        tmpDir = Files.createTempDirectory("import-batch-test").toFile()
        context = mockk(relaxed = true) { every { filesDir } returns tmpDir }
        every { context.getSharedPreferences(any(), any()).getString(any(), any()) } returns "dev"
        storage = spyk(NotesStorage(context))
        wizard = NotesImportWizard(storage, context)
    }

    @After fun tearDown() {
        tmpDir.deleteRecursively()
    }

    private fun localFile(name: String, content: String): NotesImportWizard.ImportCandidate {
        val uri = mockk<Uri>()
        every { context.contentResolver.openInputStream(uri) } answers { content.byteInputStream() }
        return NotesImportWizard.ImportCandidate(
            name = name,
            source = NotesImportWizard.ImportSource.LocalFile(uri),
            size = content.length.toLong(),
            modified = 1_000L,
            fileType = NotesImportWizard.FileType.MARKDOWN
        )
    }

    @Test fun `duplicates are found across files and runs`() = runTest {
        val files = listOf(localFile("a.md", "# A\nText"), localFile("b.md", "# B\nText"), localFile("c.md", "# A\nText"))

        val first = wizard.importFiles(files, ConflictStrategy.SKIP)
        assertEquals(2 to 1, first.imported to first.skipped)

        val second = wizard.importFiles(files, ConflictStrategy.SKIP)
        assertEquals(0 to 3, second.imported to second.skipped)

        val replaced = wizard.importFiles(files, ConflictStrategy.REPLACE)
        assertEquals(3 to 0, replaced.imported to replaced.skipped)
        assertEquals(2, storage.loadAllNotes().size)
    }

    @Test fun `replace keeps the folder of the existing note`() = runTest {
        val file = listOf(localFile("a.md", "# A\nText"))
        wizard.importFiles(file)
        val existing = storage.loadAllNotes().single()
        storage.saveNote(existing.copy(folderName = "Private", syncStatus = SyncStatus.LOCAL_ONLY))

        wizard.importFiles(file, ConflictStrategy.REPLACE)
        val replaced = storage.loadAllNotes().single()
        assertEquals("Private" to SyncStatus.LOCAL_ONLY, replaced.folderName to replaced.syncStatus)
        assertEquals(existing.id, replaced.id)
    }

    @Test fun `cancellation ends the run instead of counting failures`() {
        val files = listOf(localFile("a.md", "# A\nText"), localFile("b.md", "# B\nText"))
        coEvery { storage.saveNote(any()) } throws CancellationException("cancelled")

        assertThrows(CancellationException::class.java) { runBlocking { wizard.importFiles(files) } }
        coVerify(exactly = 1) { storage.saveNote(any()) }
    }
}
