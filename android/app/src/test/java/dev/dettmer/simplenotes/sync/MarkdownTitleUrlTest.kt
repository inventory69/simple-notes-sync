package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.TrashManager
import dev.dettmer.simplenotes.utils.Constants
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * #211: Der Titel stand unkodiert in der URL der Markdown-Kopie. Ab `#` ging alles verloren, aus `DELETE …/job/#test.md`
 * wurde `DELETE …/job/`, der ganze Ordner. Die Desktop-App prüft dieselben Titel.
 *
 * @param file Name der Kopie auf dem Server, kodiert.
 * @param sent Was der Server von einer Version ohne Kodierung bekam, kodiert. `null` = den Ordner.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(Parameterized::class)
class MarkdownTitleUrlTest(private val title: String, private val file: String, private val sent: String?) {
    private lateinit var h: SyncHarness
    private lateinit var note: Note
    private var now = System.currentTimeMillis() - 3_600_000

    @Before fun setUp() {
        h = SyncHarness()
        h.prefs.edit().putBoolean(Constants.KEY_MARKDOWN_EXPORT, true).putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, true).apply()
        note = Note(title = title, content = "Text", createdAt = now, updatedAt = now, deviceId = "test", folderName = "job")
    }

    @After fun tearDown() = h.close()

    private fun tick(): Long {
        now += 1000
        h.dav.clockAheadMs += 1000
        return now
    }

    private suspend fun TestScope.sync() {
        tick()
        assertTrue(h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null).isSuccess)
        assertNull(ExportProblems.load(h.prefs))
    }

    private suspend fun edit(change: (Note) -> Note) = h.storage.updateNote(note.id) {
        change(it).copy(updatedAt = tick(), syncStatus = SyncStatus.PENDING)
    }

    private fun trash() = TrashManager(h.storage, PendingServerDeletions(h.context), FolderStore(h.context), clock = ::tick)

    private fun assertCopies(vararg names: String, folder: String? = "job") {
        val dir = "/notes-md/" + folder?.let { "$it/" }.orEmpty()
        assertEquals(names.map { dir + it }.toSet(), h.dav.filesIn("/notes-md/"))
    }

    private fun lifecycle(folder: String?) = runTest {
        note = note.copy(folderName = folder)
        val neighbour = Note(title = "Nachbar", content = "bleibt", deviceId = "test", folderName = folder)
        h.storage.saveNote(note)
        h.storage.saveNote(neighbour)
        sync()
        assertCopies(file, "Nachbar.md", folder = folder)

        edit { it.copy(title = "Neu") }
        sync()
        assertCopies("Neu.md", "Nachbar.md", folder = folder)

        edit { it.copy(title = title) }
        sync()
        assertCopies(file, "Nachbar.md", folder = folder)

        trash().moveToTrash(listOf(note))
        sync()
        assertCopies("Nachbar.md", folder = folder)

        trash().purge(listOf(h.storage.loadNote(note.id)!!))
        sync()
        assertCopies("Nachbar.md", folder = folder)
        assertEquals(emptyList<Any>(), PendingServerDeletions(h.context).getAll())
        assertEquals("bleibt", h.storage.loadNote(neighbour.id)!!.content)
        assertNull(h.storage.loadNote(neighbour.id)!!.trashedAt)
    }

    @Test fun `only the note's own file is written, renamed and deleted`() = lifecycle("job")

    @Test fun `the same without a folder`() = lifecycle(null)

    // Der Papierkorb-Sync scheiterte oder lief auf einem anderen Gerät: Die Kopie liegt beim endgültigen Löschen noch da.
    @Test fun `purging finds the copy by its id`() = runTest {
        h.storage.saveNote(note)
        sync()
        ETagCache(h.prefs).clearMdPath(note.id)
        trash().purge(listOf(h.storage.loadNote(note.id)!!))
        sync()
        assertCopies()
    }

    @Test fun `a file written in another editor arrives, and so do its changes`() = runTest {
        sync()
        tick()
        val path = "/notes-md/job/$file"
        h.dav.putFile(path, note.toMarkdown())
        sync()
        assertEquals("Text", h.storage.loadNote(note.id)?.content)

        tick()
        h.dav.putFile(path, h.dav.text(path)!!.replace("Text", "Text vom PC"))
        sync()
        assertEquals("Text vom PC", h.storage.loadNote(note.id)!!.content)
        assertCopies(file)
    }

    // ── Stand einer Version, die nicht kodierte ──────────────────────────────

    /** Kam die Datei damals an? Ein Ordner lehnt das PUT ab, `a/b.md` und `../notes` auch. */
    private val arrived = sent != null && "%2F" !in sent

    private suspend fun TestScope.syncedByOldVersion() {
        h.storage.saveNote(note)
        sync()
        val key = "etag_md_path_${note.id}"
        val dir = h.prefs.getString(key, null)!!.substringBeforeLast('/')
        val copy = h.dav.text("/notes-md/job/$file")!!
        h.dav.deleteFile("/notes-md/job/$file")
        if (arrived) {
            h.dav.putFile("/notes-md/job/$sent", copy)
            h.prefs.edit().putString(key, "$dir/${title.replace('\t', ' ')}.md").apply()
        } else {
            h.prefs.edit().remove(key).remove("content_hash_md_${note.id}").remove("etag_md_${note.id}").apply()
            ExportProblems.save(h.prefs, ExportProblems(markdownFailedIds = setOf(note.id)))
        }
    }

    @Test fun `a remembered path points to the file the server got`() {
        val eTagCache = ETagCache(h.prefs)
        eTagCache.setMdPath("a1", "http://server/notes-md/job/${title.replace('\t', ' ')}.md")
        assertEquals(sent?.let { "http://server/notes-md/job/$it" }, eTagCache.getMdPath("a1"))

        eTagCache.setMdPath("a1", "http://server/notes-md/job/$file")
        assertEquals("http://server/notes-md/job/$file", eTagCache.getMdPath("a1"))
    }

    @Test fun `the next sync puts the copy right once`() = runTest {
        h.dav.clockAheadMs = -3_600_000 // Sonst liest der Import jede Datei, die jünger ist als der letzte Sync.
        syncedByOldVersion()
        sync()
        assertCopies(file)

        h.dav.clearRequests()
        sync()
        assertEquals(listOf("PROPFIND /notes-md/"), h.dav.requests.filter { "/notes-md/" in it })
        assertEquals(emptyList<String>(), h.dav.writes())
    }

    @Test fun `an edit after the update keeps the new copy`() = runTest {
        syncedByOldVersion()
        edit { it.copy(content = "geändert") }
        sync()
        assertCopies(file)
        assertTrue(h.dav.text("/notes-md/job/$file")!!.contains("geändert"))
    }

    @Test fun `trashing after the update takes the old copy along`() = runTest {
        syncedByOldVersion()
        trash().moveToTrash(listOf(note))
        sync()
        assertCopies()
    }

    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun titles() = listOf(
            arrayOf("#test", "%23test.md", null),
            arrayOf("#", "%23.md", null),
            arrayOf("abc #1", "abc%20%231.md", "abc%20"),
            arrayOf("50%41", "50%2541.md", "50A.md"),
            arrayOf("100%", "100%25.md", "100%25.md"),
            arrayOf("a%2Fb", "a%252Fb.md", "a%2Fb.md"),
            arrayOf("%2e%2e%2fnotes#x", "%252e%252e%252fnotes%23x.md", "..%2Fnotes"),
            arrayOf("a+b", "a%2Bb.md", "a%2Bb.md"),
            arrayOf("Foo (1)", "Foo%20%281%29.md", "Foo%20%281%29.md"),
            arrayOf("Müller", "M%C3%BCller.md", "M%C3%BCller.md"),
            arrayOf("Tab\tTitel", "Tab%20Titel.md", "Tab%20Titel.md")
        )
    }
}
