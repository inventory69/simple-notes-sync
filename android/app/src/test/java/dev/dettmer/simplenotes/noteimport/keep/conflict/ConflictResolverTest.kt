package dev.dettmer.simplenotes.noteimport.keep.conflict

import dev.dettmer.simplenotes.models.ChecklistItem
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.NotesStorage
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2.5.0 — Tests #27 bis #32 aus Analyseplan §5.1.
 *
 * Wir mocken `NotesStorage` mit MockK (bereits Pflicht-Test-Lib im Projekt).
 */
class ConflictResolverTest {
    private fun textNote(
        id: String = "n1",
        title: String = "T",
        content: String = "Hello"
    ) = Note(
        id = id,
        title = title,
        content = content,
        createdAt = 1L,
        updatedAt = 2L,
        deviceId = "dev",
        syncStatus = SyncStatus.LOCAL_ONLY,
        noteType = NoteType.TEXT
    )

    private fun checklistNote(
        id: String = "c1",
        title: String = "L",
        items: List<ChecklistItem>
    ) = Note(
        id = id, title = title, content = "",
        createdAt = 1L, updatedAt = 2L, deviceId = "dev",
        syncStatus = SyncStatus.LOCAL_ONLY, noteType = NoteType.CHECKLIST,
        checklistItems = items
    )

    /** Bestand beim Import-Start; [loadNote] liefert denselben Stand, bis ein Test ihn überschreibt. */
    private fun storageWith(vararg notes: Note) = mockk<NotesStorage> {
        coEvery { loadAllNotes() } returns notes.toList()
        coEvery { loadNote(any()) } answers { notes.firstOrNull { it.id == firstArg<String>() } }
    }

    private fun item(text: String, checked: Boolean, order: Int) = ChecklistItem(
        id = "i$order",
        text = text,
        isChecked = checked,
        order = order,
        originalOrder = order
    )

    // ───── #27 ───────────────────────────────────────────────────────
    @Test
    fun `resolve_alwaysCreate_returnsCreate`() = runBlocking {
        val storage = mockk<NotesStorage>()
        // ALWAYS_CREATE darf storage.loadAllNotes() gar nicht erst aufrufen → kein coEvery nötig.
        val resolver = ConflictResolver(storage)
        val r = resolver.resolve(textNote(), ConflictStrategy.ALWAYS_CREATE)
        assertEquals(ConflictResolver.Resolution.Create, r)
    }

    // ───── #28 ───────────────────────────────────────────────────────
    @Test
    fun `resolve_skip_existingHashMatch_returnsSkip`() = runBlocking {
        val candidate = textNote(id = "new", title = "T", content = "Hello")
        val existing = textNote(id = "old", title = "T", content = "Hello")
        val storage = storageWith(existing)
        val resolver = ConflictResolver(storage)
        val r = resolver.resolve(candidate, ConflictStrategy.SKIP)
        assertTrue(r is ConflictResolver.Resolution.Skip)
    }

    // ───── #29 ───────────────────────────────────────────────────────
    @Test
    fun `resolve_skip_noMatch_returnsCreate`() = runBlocking {
        val candidate = textNote(title = "T", content = "Hello")
        val existing = textNote(id = "old", title = "T", content = "Different")
        val storage = storageWith(existing)
        val resolver = ConflictResolver(storage)
        val r = resolver.resolve(candidate, ConflictStrategy.SKIP)
        assertEquals(ConflictResolver.Resolution.Create, r)
    }

    // ───── #30 ───────────────────────────────────────────────────────
    @Test
    fun `resolve_replace_existingMatch_returnsReplaceWithExistingId`() = runBlocking {
        val candidate = textNote(id = "new", title = "T", content = "Hello")
        val existing = textNote(id = "OLD-ID", title = "T", content = "Hello")
        val storage = storageWith(existing)
        val resolver = ConflictResolver(storage)
        val r = resolver.resolve(candidate, ConflictStrategy.REPLACE)
        assertEquals(ConflictResolver.Resolution.Replace(existing), r)
    }

    // ───── #31 ───────────────────────────────────────────────────────
    @Test
    fun `computeContentHash_emptyTitleSameContent_consistent`() {
        val storage = mockk<NotesStorage>()
        val resolver = ConflictResolver(storage)
        val a = textNote(title = "", content = "abc")
        val b = textNote(id = "other", title = "", content = "abc")
        assertEquals(resolver.computeContentHash(a), resolver.computeContentHash(b))
    }

    // ───── #32 ───────────────────────────────────────────────────────
    @Test
    fun `computeContentHash_checklistOrderMatters`() {
        val storage = mockk<NotesStorage>()
        val resolver = ConflictResolver(storage)
        val a = checklistNote(
            items = listOf(
                item("Milch", false, 0),
                item("Brot", false, 1)
            )
        )
        val b = checklistNote(
            items = listOf(
                item("Brot", false, 0),
                item("Milch", false, 1)
            )
        )
        assertNotEquals(resolver.computeContentHash(a), resolver.computeContentHash(b))
    }

    // ───── Defensiv: storage.loadAllNotes wirft → Create ────────────
    @Test
    fun `resolve_storageThrows_returnsCreate`() = runBlocking {
        val storage = mockk<NotesStorage> {
            coEvery { loadAllNotes() } throws RuntimeException("disk full")
        }
        val resolver = ConflictResolver(storage)
        val r = resolver.resolve(textNote(), ConflictStrategy.SKIP)
        assertEquals(ConflictResolver.Resolution.Create, r)
    }

    // ───── Bestand nur einmal je Import laden ───────────────────────
    @Test
    fun `resolve_manyCandidates_loadsNotesOnlyOnce`() = runBlocking {
        val storage = storageWith(textNote(id = "old", content = "Hello"))
        val resolver = ConflictResolver(storage)
        repeat(50) { resolver.resolve(textNote(id = "new$it", content = "Text $it"), ConflictStrategy.SKIP) }
        coVerify(exactly = 1) { storage.loadAllNotes() }
    }

    @Test
    fun `resolve_duplicateOfNoteSavedInSameImport_isSkippedEvenOnReplace`() = runBlocking {
        val first = textNote(id = "first", content = "Same")
        val storage = storageWith()
        val resolver = ConflictResolver(storage)
        assertEquals(ConflictResolver.Resolution.Create, resolver.resolve(first, ConflictStrategy.REPLACE))

        coEvery { storage.loadNote("first") } returns first
        resolver.noteSaved(first)

        val r = resolver.resolve(textNote(id = "second", content = "Same"), ConflictStrategy.REPLACE)
        assertTrue("$r", r is ConflictResolver.Resolution.Skip)
    }

    // ───── Treffer wird frisch geprüft, bevor „Ersetzen“ überschreibt ─────
    @Test
    fun `resolve_matchChangedTrashedOrDeletedSinceStart_returnsCreate`() = runBlocking {
        val existing = textNote(id = "old", content = "Hello")
        listOf(existing.copy(content = "Edited"), existing.copy(trashedAt = 5L), null).forEach { current ->
            val storage = storageWith(existing)
            val resolver = ConflictResolver(storage)
            coEvery { storage.loadNote("old") } returns current
            val r = resolver.resolve(textNote(id = "new", content = "Hello"), ConflictStrategy.REPLACE)
            assertEquals("current=$current", ConflictResolver.Resolution.Create, r)
        }
    }

    @Test
    fun `resolve_firstOfTwoMatchesChanged_usesTheOther`() = runBlocking {
        val a = textNote(id = "a", content = "Hello")
        val b = textNote(id = "b", content = "Hello")
        val storage = storageWith(a, b)
        coEvery { storage.loadNote("a") } returns a.copy(content = "Edited")
        val r = ConflictResolver(storage).resolve(textNote(id = "new", content = "Hello"), ConflictStrategy.REPLACE)
        assertEquals(ConflictResolver.Resolution.Replace(b), r)
    }

    // ───── Gelöschte Keep-Notizen: Papierkorb zählt mit, ersetzt wird nie ─────
    @Test
    fun `resolve_trashedCandidate_skipsAnyMatchEvenOnReplace`() = runBlocking {
        val candidate = textNote(id = "new").copy(trashedAt = 9L)
        listOf(textNote(id = "active"), textNote(id = "trashed").copy(trashedAt = 5L)).forEach { existing ->
            listOf(ConflictStrategy.SKIP, ConflictStrategy.REPLACE).forEach { strategy ->
                val r = ConflictResolver(storageWith(existing)).resolve(candidate, strategy)
                assertTrue("${existing.id} $strategy: $r", r is ConflictResolver.Resolution.Skip)
            }
        }
    }

    @Test
    fun `resolve_activeCandidate_ignoresTrash`() = runBlocking {
        val storage = storageWith(textNote(id = "trashed").copy(trashedAt = 5L))
        val r = ConflictResolver(storage).resolve(textNote(id = "new"), ConflictStrategy.REPLACE)
        assertEquals(ConflictResolver.Resolution.Create, r)
    }

    // ───── Ersetzen: Platz in der App bleibt, die Änderung gilt auf allen Geräten als neu ─────
    @Test
    fun `replaceApplyTo_keepsFolderAndLocalOnly_bumpsUpdatedAt`() {
        val imported = textNote(id = "new").copy(color = "#FFFFFF", archivedAt = 7L)
        val existing = textNote(id = "old").copy(folderName = "Private")

        val local = ConflictResolver.Resolution.Replace(existing).applyTo(imported, nowMs = 99L)
        assertEquals(
            imported.copy(id = "old", folderName = "Private", updatedAt = 99L, syncStatus = SyncStatus.LOCAL_ONLY),
            local
        )
        assertEquals(imported.contentUpdatedAt, local.contentUpdatedAt)

        val synced = ConflictResolver.Resolution.Replace(existing.copy(syncStatus = SyncStatus.SYNCED)).applyTo(imported, nowMs = 99L)
        assertEquals(SyncStatus.PENDING, synced.syncStatus)
    }

    @Test
    fun `resolve_cancelledWhileLoading_rethrows`() {
        val storage = mockk<NotesStorage> {
            coEvery { loadAllNotes() } throws CancellationException("cancelled")
        }
        assertThrows(CancellationException::class.java) {
            runBlocking { ConflictResolver(storage).resolve(textNote(), ConflictStrategy.SKIP) }
        }
    }

    // ───── Defensiv: Whitespace-Toleranz für TEXT ───────────────────
    @Test
    fun `computeContentHash_textTrimsTrailingWhitespace`() {
        val storage = mockk<NotesStorage>()
        val resolver = ConflictResolver(storage)
        val a = textNote(content = "Hello")
        val b = textNote(content = "Hello   \n")
        assertEquals(resolver.computeContentHash(a), resolver.computeContentHash(b))
    }
}
