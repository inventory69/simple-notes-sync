package dev.dettmer.simplenotes.noteimport.keep

import android.content.Context
import android.net.Uri
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.noteimport.keep.conflict.ConflictResolver
import dev.dettmer.simplenotes.noteimport.keep.conflict.ConflictStrategy
import dev.dettmer.simplenotes.noteimport.keep.mapper.KeepToNoteMapper
import dev.dettmer.simplenotes.noteimport.keep.model.KeepLabel
import dev.dettmer.simplenotes.noteimport.keep.model.KeepNote
import dev.dettmer.simplenotes.noteimport.keep.model.KeepNoteState
import dev.dettmer.simplenotes.noteimport.keep.parser.KeepEntryParser
import dev.dettmer.simplenotes.noteimport.keep.zip.KeepPreScanResult
import dev.dettmer.simplenotes.noteimport.keep.zip.KeepZipEntry
import dev.dettmer.simplenotes.noteimport.keep.zip.KeepZipReader
import dev.dettmer.simplenotes.storage.NotesStorage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * v2.5.0 — Tests #36 bis #40 aus Analyseplan §5.1 + 1 Defensiv-Test.
 */
class KeepImportUseCaseTest {
    private lateinit var zipReader: KeepZipReader
    private lateinit var entryParser: KeepEntryParser
    private lateinit var mapper: KeepToNoteMapper
    private lateinit var resolver: ConflictResolver
    private lateinit var storage: NotesStorage
    private lateinit var useCase: KeepImportUseCase

    private val fakeUri: Uri = mockk()

    @Before
    fun setUp() {
        zipReader = mockk()
        entryParser = mockk()
        mapper = KeepToNoteMapper(deviceIdProvider = { "test-dev" }, idGenerator = { UUID.randomUUID().toString() })
        resolver = mockk(relaxUnitFun = true)
        storage = mockk(relaxed = true)
        useCase = KeepImportUseCase(
            zipReader = zipReader,
            entryParser = entryParser,
            mapper = mapper,
            storage = storage,
            newConflictResolver = { resolver },
            nowMsProvider = { 1_000L }
        )
    }

    private val existingNote = Note(id = "OLD", title = "T", content = "x", deviceId = "dev")

    private fun keepNoteOf(
        title: String = "T",
        state: KeepNoteState = KeepNoteState.ACTIVE,
        labels: List<String> = emptyList()
    ) = KeepNote(
        title = title, textContent = "x", checklist = emptyList(),
        labels = labels.map(::KeepLabel),
        attachments = emptyList(), annotations = emptyList(),
        color = "DEFAULT", isPinned = false, isShared = false,
        state = state, createdTimestampUsec = 0L, userEditedTimestampUsec = 0L,
        sourceJsonName = "$title.json"
    )

    private fun stubZipWith(jsonNames: List<String>) {
        val entries = jsonNames.map {
            KeepZipEntry(name = it, bytes = byteArrayOf(), sizeBytes = 0L)
        }
        coEvery { zipReader.readEntries(fakeUri) } returns flow { entries.forEach { emit(it) } }
    }

    private fun stubPreScan(active: Int = 0, archived: Int = 0, trashed: Int = 0) {
        coEvery { zipReader.preScan(fakeUri) } returns KeepPreScanResult(
            totalNotes = active + archived + trashed,
            activeCount = active,
            archivedCount = archived,
            trashedCount = trashed,
            labelCount = 0,
            sharedCount = 0,
            notesWithAttachments = 0,
            sizeBytes = 0L
        )
    }

    // ───── #36 ───────────────────────────────────────────────────────
    @Test
    fun `import_filterArchivedFalse_skipsArchivedEntries`() = runBlocking {
        stubZipWith(listOf("a.json", "b.json"))
        stubPreScan(active = 1, archived = 1)
        every { entryParser.parse(match { it.name == "a.json" }, any()) } returns
            keepNoteOf("A", KeepNoteState.ACTIVE)
        every { entryParser.parse(match { it.name == "b.json" }, any()) } returns
            keepNoteOf("B", KeepNoteState.ARCHIVED)
        coEvery { resolver.resolve(any(), any()) } returns ConflictResolver.Resolution.Create

        val s = useCase.import(fakeUri, KeepImportOptions(includeArchived = false))
        assertEquals(1, s.imported)
        assertEquals(1, s.skipped)
        assertEquals(0, s.failed)
    }

    // ───── #37 ───────────────────────────────────────────────────────
    @Test
    fun `import_filterTrashedFalse_skipsTrashedEntries`() = runBlocking {
        stubZipWith(listOf("a.json", "b.json"))
        stubPreScan(active = 1, trashed = 1)
        every { entryParser.parse(match { it.name == "a.json" }, any()) } returns
            keepNoteOf("A", KeepNoteState.ACTIVE)
        every { entryParser.parse(match { it.name == "b.json" }, any()) } returns
            keepNoteOf("B", KeepNoteState.TRASHED)
        coEvery { resolver.resolve(any(), any()) } returns ConflictResolver.Resolution.Create

        val s = useCase.import(fakeUri, KeepImportOptions(includeTrashed = false))
        assertEquals(1, s.imported)
        assertEquals(1, s.skipped)
    }

    // ───── #38 ───────────────────────────────────────────────────────
    @Test
    fun `import_emitsProgressForEachEntry`() = runBlocking {
        stubZipWith(listOf("a.json", "b.json", "c.json"))
        stubPreScan(active = 3)
        every { entryParser.parse(any(), any()) } answers {
            keepNoteOf(firstArg<KeepZipEntry>().name, KeepNoteState.ACTIVE)
        }
        coEvery { resolver.resolve(any(), any()) } returns ConflictResolver.Resolution.Create

        val seen = mutableListOf<KeepImportProgress>()
        useCase.import(fakeUri, KeepImportOptions()) { seen += it }

        assertEquals(3, seen.size)
        assertEquals(listOf(1, 2, 3), seen.map { it.processed })
        assertTrue(seen.all { it.total == 3 })
    }

    // ───── #39 ───────────────────────────────────────────────────────
    @Test
    fun `import_failureInOneEntry_continuesWithRest`() = runBlocking {
        stubZipWith(listOf("ok1.json", "broken.json", "ok2.json"))
        stubPreScan(active = 3)
        every { entryParser.parse(match { it.name == "broken.json" }, any()) } returns null
        every { entryParser.parse(match { it.name != "broken.json" }, any()) } answers {
            keepNoteOf(firstArg<KeepZipEntry>().name, KeepNoteState.ACTIVE)
        }
        coEvery { resolver.resolve(any(), any()) } returns ConflictResolver.Resolution.Create

        val s = useCase.import(fakeUri, KeepImportOptions())
        assertEquals(2, s.imported)
        assertEquals(1, s.failed)
        assertEquals(1, s.errors.size)
        assertEquals(KeepImportError("broken.json", R.string.keep_import_error_unreadable), s.errors[0])
    }

    // ───── #40 ───────────────────────────────────────────────────────
    @Test
    fun `import_summaryCountsCorrect`() = runBlocking {
        stubZipWith(listOf("a.json", "b.json", "c.json", "d.json"))
        stubPreScan(active = 4)
        every { entryParser.parse(any(), any()) } answers {
            keepNoteOf(firstArg<KeepZipEntry>().name, KeepNoteState.ACTIVE)
        }
        // 1× Create, 1× Replace, 1× Skip, 1× failed (parser-null) — letzteres erzwingen wir separat:
        coEvery { resolver.resolve(any(), any()) } returnsMany listOf(
            ConflictResolver.Resolution.Create,
            ConflictResolver.Resolution.Replace(existingNote),
            ConflictResolver.Resolution.Skip(reason = "dupe"),
            ConflictResolver.Resolution.Create
        )

        val s = useCase.import(fakeUri, KeepImportOptions())
        assertEquals(4, s.totalEntries)
        assertEquals(2, s.imported) // a + d
        assertEquals(1, s.replaced)
        assertEquals(1, s.skipped)
        assertEquals(0, s.failed)

        coVerify(atLeast = 3) { storage.saveNote(any()) }
    }

    // ───── Abbruch beendet den Lauf, statt jede restliche Notiz als Fehler zu zählen ─────
    @Test
    fun `import_cancelled_rethrowsInsteadOfCountingErrors`() {
        stubZipWith(listOf("a.json", "b.json", "c.json"))
        stubPreScan(active = 3)
        every { entryParser.parse(any(), any()) } answers {
            keepNoteOf(firstArg<KeepZipEntry>().name, KeepNoteState.ACTIVE)
        }
        coEvery { resolver.resolve(any(), any()) } returns ConflictResolver.Resolution.Create
        coEvery { storage.saveNote(any()) } throws CancellationException("cancelled")

        assertThrows(CancellationException::class.java) {
            runBlocking { useCase.import(fakeUri, KeepImportOptions()) }
        }
        coVerify(exactly = 1) { storage.saveNote(any()) }
    }

    // ───── Gesamtzahl zählt alle Einträge, auch die per Filter übersprungenen ─────
    @Test
    fun `import_filteredEntries_progressNeverExceedsTotal`() = runBlocking {
        stubZipWith(listOf("a.json", "b.json"))
        stubPreScan(active = 1, archived = 1)
        every { entryParser.parse(match { it.name == "a.json" }, any()) } returns
            keepNoteOf("A", KeepNoteState.ACTIVE)
        every { entryParser.parse(match { it.name == "b.json" }, any()) } returns
            keepNoteOf("B", KeepNoteState.ARCHIVED)
        coEvery { resolver.resolve(any(), any()) } returns ConflictResolver.Resolution.Create

        val seen = mutableListOf<KeepImportProgress>()
        useCase.import(fakeUri, KeepImportOptions()) { seen += it }

        assertEquals(listOf(1 to 2, 2 to 2), seen.map { it.processed to it.total })
    }

    // ───── Etiketten zählen einmal und nur aus Notizen, die der Import schreibt ─────
    @Test
    fun `import_countsDistinctLabelsOfWrittenNotes`() = runBlocking {
        stubZipWith(listOf("a.json", "b.json", "c.json"))
        val labels = mapOf("a.json" to listOf("Work", "Home"), "b.json" to listOf("Work"), "c.json" to listOf("Skipped"))
        every { entryParser.parse(any(), any()) } answers {
            val name = firstArg<KeepZipEntry>().name
            keepNoteOf(name, labels = labels.getValue(name))
        }
        coEvery { resolver.resolve(any(), any()) } returnsMany listOf(
            ConflictResolver.Resolution.Create,
            ConflictResolver.Resolution.Replace(existingNote),
            ConflictResolver.Resolution.Skip(reason = "dupe")
        )
        assertEquals(2, useCase.import(fakeUri, KeepImportOptions()).labelsImported)
    }

    // ───── Echter Speicher und echter Resolver: Duplikate im Archiv, dann erneute Importe ─────
    @Test
    fun `import_repeatedOnSameUseCase_resolvesAgainstCurrentNotes`() = runBlocking {
        val tmpDir = createTempDirectory("keep-import-test").toFile()
        try {
            val context = mockk<Context>(relaxed = true) { every { filesDir } returns tmpDir }
            val realStorage = NotesStorage(context)
            val realUseCase = KeepImportUseCase(zipReader, entryParser, mapper, realStorage)
            // "a" und "a2" haben denselben Inhalt
            stubZipWith(listOf("a.json", "b.json", "a2.json"))
            every { entryParser.parse(any(), any()) } answers {
                val name = firstArg<KeepZipEntry>().name
                keepNoteOf(name.take(1), KeepNoteState.ACTIVE).copy(color = if (name == "a.json") "YELLOW" else "DEFAULT")
            }

            suspend fun run(strategy: ConflictStrategy) =
                realUseCase.import(fakeUri, KeepImportOptions(conflictStrategy = strategy))
                    .let { Triple(it.imported, it.replaced, it.skipped) }

            assertEquals(Triple(2, 0, 1), run(ConflictStrategy.SKIP))
            assertEquals(Triple(0, 0, 3), run(ConflictStrategy.SKIP))

            // Zwischen zwei Importen bearbeitet: zählt nicht mehr als Duplikat und bleibt unangetastet
            val edited = realStorage.loadAllNotes().single { it.title == "b" }.copy(content = "edited")
            realStorage.saveNote(edited)
            // "a2" überschreibt "a" nicht, sonst ginge dessen Farbe verloren
            assertEquals(Triple(1, 1, 1), run(ConflictStrategy.REPLACE))
            assertEquals("#FFF475", realStorage.loadAllNotes().single { it.title == "a" }.color)
            assertEquals("edited", realStorage.loadNote(edited.id)?.content)
            assertEquals(3, realStorage.loadAllNotes().size)

            assertEquals(Triple(3, 0, 0), run(ConflictStrategy.ALWAYS_CREATE))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `import_archivedAndTrashed_landInPlaceAndAreNotDuplicated`() = runBlocking {
        val tmpDir = createTempDirectory("keep-import-test").toFile()
        try {
            val context = mockk<Context>(relaxed = true) { every { filesDir } returns tmpDir }
            val realStorage = NotesStorage(context)
            val realUseCase = KeepImportUseCase(zipReader, entryParser, mapper, realStorage, nowMsProvider = { 5_000L })
            stubZipWith(listOf("ACTIVE.json", "ARCHIVED.json", "TRASHED.json"))
            every { entryParser.parse(any(), any()) } answers {
                val name = firstArg<KeepZipEntry>().name.removeSuffix(".json")
                keepNoteOf(name, KeepNoteState.valueOf(name)).copy(isPinned = true)
            }

            fun options(strategy: ConflictStrategy) =
                KeepImportOptions(includeArchived = true, includeTrashed = true, conflictStrategy = strategy)

            val first = realUseCase.import(fakeUri, options(ConflictStrategy.SKIP))
            assertEquals(3 to 1, first.imported to first.notesWithPin) // nur die aktive steht unter „Angeheftet“
            assertEquals(listOf("ACTIVE"), realStorage.loadActiveNotes().map { it.title })
            assertEquals(listOf("TRASHED" to 5_000L), realStorage.loadTrashedNotes().map { it.title to it.trashedAt })

            assertEquals(3, realUseCase.import(fakeUri, options(ConflictStrategy.SKIP)).skipped)
            val replaced = realUseCase.import(fakeUri, options(ConflictStrategy.REPLACE))
            assertEquals(2 to 1, replaced.replaced to replaced.skipped)
            assertEquals(3, realStorage.loadAllNotes().size)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    // ───── Defensiv: leeres ZIP → leere Summary, kein Crash ─────────
    @Test
    fun `import_emptyZip_returnsZeroSummary`() = runBlocking {
        stubZipWith(emptyList())
        stubPreScan()
        val s = useCase.import(fakeUri, KeepImportOptions())
        assertEquals(0, s.totalEntries)
        assertEquals(0, s.imported)
        assertEquals(KeepImportSummary.EMPTY.copy(labelsImported = 0), s)
    }
}
