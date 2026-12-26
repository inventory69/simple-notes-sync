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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * #211: Eine Markdown-Kopie wird nur gelöscht, wenn die ID der Notiz darin steht. Alles andere bleibt liegen. Was ältere
 * Versionen verloren oder falsch benannt haben, kommt einmal wieder.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MarkdownCopyDeletionTest {
    private lateinit var h: SyncHarness
    private var now = System.currentTimeMillis() - 3_600_000

    @Before fun setUp() {
        h = SyncHarness()
        h.prefs.edit().putBoolean(Constants.KEY_MARKDOWN_EXPORT, true).putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, true).apply()
    }

    @After fun tearDown() = h.close()

    private fun tick(): Long {
        now += 1000
        h.dav.clockAheadMs += 1000
        return now
    }

    private suspend fun TestScope.sync(): SyncResult {
        tick()
        return h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null).also { assertTrue(it.isSuccess) }
    }

    private suspend fun saved(title: String, folder: String? = null) =
        Note(title = title, content = title, createdAt = now, updatedAt = now, deviceId = "test", folderName = folder)
            .also { h.storage.saveNote(it) }

    private fun trash() = TrashManager(h.storage, PendingServerDeletions(h.context), FolderStore(h.context), clock = ::tick)

    private suspend fun pending() = PendingServerDeletions(h.context).getAll().map { it.id }

    private fun failedCopies() = ExportProblems.load(h.prefs)?.markdownFailedIds.orEmpty()

    private fun copies() = h.dav.filesIn("/notes-md/")

    // ── Fremdes bleibt ───────────────────────────────────────────────────────

    private fun folderNamedLikeTheFile(answerToGet: Int?) = runTest {
        val inFolder = saved("Innen", folder = "foo.md")
        sync()
        val note = saved("foo")
        answerToGet?.let { h.dav.respond("/notes-md/foo.md", it, "<d:multistatus xmlns:d=\"DAV:\"/>", method = "GET") }
        sync()
        // Der Name ist belegt, also derselbe Ausweg wie bei doppelten Titeln.
        assertEquals(setOf("/notes-md/foo.md/Innen.md", "/notes-md/foo_${note.id.take(8)}.md"), copies())

        ETagCache(h.prefs).clearMdPath(note.id) // Dann kommt auch der Ordner als Kopie in Frage.
        trash().moveToTrash(listOf(note))
        sync()
        trash().purge(listOf(h.storage.loadNote(note.id)!!))
        sync()

        assertEquals(setOf("/notes-md/foo.md/Innen.md"), copies())
        assertEquals("Innen", h.storage.loadNote(inFolder.id)!!.content)
        assertEquals(emptyList<String>(), pending())
        assertEquals(emptySet<String>(), failedCopies())
    }

    @Test fun `a folder named like the file stays`() = folderNamedLikeTheFile(answerToGet = null)

    // hacdias/webdav listet den Ordner, sabre/dav kann damit nichts anfangen.
    @Test fun `a folder named like the file stays if the server lists it on GET`() = folderNamedLikeTheFile(answerToGet = 207)

    @Test fun `a folder named like the file stays if the server cannot GET folders`() = folderNamedLikeTheFile(answerToGet = 501)

    @Test fun `a folder named like the part before the hash stays`() = runTest {
        saved("Innen", folder = "job")
        val note = saved("job#1")
        sync()
        assertEquals(setOf("/notes-md/job/Innen.md", "/notes-md/job%231.md"), copies())

        trash().moveToTrash(listOf(note))
        sync()

        assertEquals(setOf("/notes-md/job/Innen.md"), copies())
    }

    @Test fun `trashing one of two notes with the same title takes the right file`() = runTest {
        val first = saved("Doppelt")
        sync()
        val second = saved("Doppelt")
        sync()
        val suffixed = "/notes-md/Doppelt_${second.id.take(8)}.md"
        assertEquals(setOf("/notes-md/Doppelt.md", suffixed), copies())

        // Auf einem Gerät, das die Kopie nicht selbst geschrieben hat, ist kein Pfad gemerkt.
        ETagCache(h.prefs).clearMdPath(second.id)
        trash().moveToTrash(listOf(second))
        sync()

        assertEquals(setOf("/notes-md/Doppelt.md"), copies())
        assertTrue(h.dav.text("/notes-md/Doppelt.md")!!.contains(first.id))
    }

    @Test fun `an id in the text or a longer id is not the id of the note`() = runTest {
        // Der Import machte aus der fremden Datei eine eigene Notiz und schriebe sie neu.
        h.prefs.edit().putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, false).apply()
        val note = saved("Titel")
        sync()
        for (foreign in listOf("---\ntitle: x\n---\n\nid: ${note.id}\n", "---\nid: ${note.id}-kopie\n---\n\n# Titel\n")) {
            h.dav.putFile("/notes-md/Titel.md", foreign)
            ETagCache(h.prefs).setMdPath(note.id, h.server.url("/notes-md/Titel.md").toString())
            trash().moveToTrash(listOf(note))
            sync()
            assertEquals(foreign, h.dav.text("/notes-md/Titel.md"))
        }
    }

    // ── Fehler beim Löschen ──────────────────────────────────────────────────

    private fun retried(method: String, code: Int) = runTest {
        val note = saved("Titel")
        sync()
        h.dav.respond("/notes-md/Titel.md", code, method = method)
        trash().moveToTrash(listOf(note))
        sync()
        assertEquals(setOf(note.id), failedCopies())
        assertTrue(ETagCache(h.prefs).getMdPath(note.id)!!.endsWith("/notes-md/Titel.md"))

        h.dav.respondNormally("/notes-md/Titel.md")
        sync()
        assertEquals(emptySet<String>(), copies())
        assertEquals(emptySet<String>(), failedCopies())
    }

    @Test fun `trashing is retried after a server error while reading`() = retried("GET", 503)

    @Test fun `trashing is retried after a server error while deleting`() = retried("DELETE", 503)

    @Test fun `trashing is retried after too many requests`() = retried("GET", 429)

    @Test fun `trashing is retried while the file is locked`() = retried("DELETE", 423)

    private fun givenUp(method: String, code: Int) = runTest {
        h.dav.clockAheadMs = -3_600_000 // Sonst liest der Import die liegen gebliebene Datei als neue Notiz ein.
        val note = saved("Titel")
        sync()
        h.dav.respond("/notes-md/Titel.md", code, method = method)
        trash().moveToTrash(listOf(note))
        sync()
        assertEquals(emptySet<String>(), failedCopies())

        trash().purge(listOf(h.storage.loadNote(note.id)!!))
        sync()
        assertEquals(emptyList<String>(), pending())
        assertEquals(setOf("/notes-md/Titel.md"), copies())
        assertNull(h.storage.loadNote(note.id))
    }

    @Test fun `a copy that may not be read does not hold up the deletion`() = givenUp("GET", 403)

    @Test fun `a copy that may not be deleted does not hold up the deletion`() = givenUp("DELETE", 403)

    @Test fun `a name the server rejects does not hold up the deletion`() = givenUp("GET", 414)

    private fun purgeWaits(path: String, method: String) = runTest {
        val note = saved("Titel")
        sync()
        trash().purge(listOf(h.storage.loadNote(note.id)!!))
        h.dav.respond(path, 503, method = method)
        // Der Pfad ist gemerkt, oder die Notiz kam von einem anderen Gerät.
        if (method == "PROPFIND") ETagCache(h.prefs).clearMdPath(note.id)
        sync()
        assertEquals(listOf(note.id), pending())
        assertEquals(setOf("/notes-md/Titel.md"), copies())

        h.dav.respondNormally(path)
        sync()
        assertEquals(emptyList<String>(), pending())
        assertEquals(emptySet<String>(), copies())
    }

    @Test fun `purging waits until the copy can be read`() = purgeWaits("/notes-md/Titel.md", "GET")

    @Test fun `purging waits until the copies can be listed`() = purgeWaits("/notes-md/", "PROPFIND")

    @Test fun `the old copy of a renamed note is removed later if the server fails`() = runTest {
        val note = saved("Alt")
        sync()
        h.dav.respond("/notes-md/Alt.md", 503, method = "GET")
        h.storage.updateNote(note.id) { it.copy(title = "Neu", updatedAt = tick(), syncStatus = SyncStatus.PENDING) }
        sync()
        assertEquals(setOf("/notes-md/Alt.md", "/notes-md/Neu.md"), copies())

        h.dav.respondNormally("/notes-md/Alt.md")
        sync()
        assertEquals(setOf("/notes-md/Neu.md"), copies())
        assertEquals("Neu", h.storage.loadNote(note.id)!!.title)
        assertEquals(emptySet<String>(), failedCopies())
    }

    // Die Notiz und ihre Kopie kamen von der Desktop-App. Umbenannt wird mal dort, mal hier.
    @Test fun `the copy written by another device follows a rename`() = runTest {
        val note = Note(title = "Titel #1", content = "Text", createdAt = now, updatedAt = now, deviceId = "desktop")

        fun fromDesktop(version: Note, old: String? = null) {
            tick()
            h.dav.putFile("/notes/${version.id}.json", version.toJson())
            h.dav.putFile("/notes-md/${version.title.replace("#", "%23")}.md", version.toMarkdown())
            old?.let { h.dav.deleteFile("/notes-md/${it.replace("#", "%23")}.md") }
        }

        suspend fun renameHere(title: String) =
            h.storage.updateNote(note.id) { it.copy(title = title, updatedAt = tick(), syncStatus = SyncStatus.PENDING) }

        sync() // Der einmalige Aufräumlauf merkte sich den Pfad sonst selbst.
        fromDesktop(note)
        sync()
        renameHere("Hier")
        sync()
        assertEquals(setOf("/notes-md/Hier.md"), copies())

        fromDesktop(h.storage.loadNote(note.id)!!.copy(title = "Dort #2", updatedAt = tick()), old = "Hier")
        sync()
        assertEquals("Dort #2", h.storage.loadNote(note.id)!!.title)
        renameHere("Wieder hier")
        sync()
        assertEquals(setOf("/notes-md/Wieder hier.md".replace(" ", "%20")), copies())
    }

    // ── Verlorene Kopien ─────────────────────────────────────────────────────

    private fun beforeUpdate() = h.prefs.edit().remove(Constants.KEY_MD_MIRRORS_HEALED).apply()

    // Ein `DELETE …/job/` nahm die Kopien aller Notizen im Ordner mit. Für den Export galten sie weiter als aktuell.
    @Test fun `copies lost with their folder are written once more`() = runTest {
        val lost = listOf(saved("Erste", folder = "job"), saved("Zweite", folder = "job"))
        saved("Andere")
        sync()
        val before = copies()
        lost.forEach { h.dav.deleteFile("/notes-md/job/${it.title}.md") }
        beforeUpdate()

        sync()
        assertEquals(before, copies())
        lost.forEach { assertTrue(h.dav.text("/notes-md/job/${it.title}.md")!!.contains(it.id)) }

        h.dav.deleteFile("/notes-md/job/Erste.md")
        sync()
        assertEquals(before - "/notes-md/job/Erste.md", copies())
    }

    @Test fun `a lost copy that cannot be written yet is an export problem`() = runTest {
        val note = saved("Titel")
        sync()
        h.dav.deleteFile("/notes-md/Titel.md")
        beforeUpdate()
        h.dav.respond("/notes-md/Titel.md", 503, method = "PUT")
        sync()
        assertEquals(setOf(note.id), failedCopies())

        h.dav.respondNormally("/notes-md/Titel.md")
        sync()
        assertEquals(setOf("/notes-md/Titel.md"), copies())
        assertEquals(emptySet<String>(), failedCopies())
    }

    // Hat dieses Gerät die Notiz nie exportiert, fehlt auch nichts. Und eine Datei, die nur im Listing fehlt, ist nicht weg.
    @Test fun `only a copy that this device wrote and that is gone counts as lost`() = runTest {
        val never = saved("Nie exportiert")
        val hidden = saved("Da", folder = "job")
        sync()
        h.dav.deleteFile("/notes-md/Nie%20exportiert.md")
        ETagCache(h.prefs).clearMdPath(never.id)
        h.prefs.edit().remove("etag_md_${never.id}").remove("content_hash_md_${never.id}").apply()
        val edited = h.dav.text("/notes-md/job/Da.md")!!.replace("\nDa", "\nAm PC geändert")
        h.dav.putFile("/notes-md/job/Da.md", edited)
        h.dav.respond("/notes-md/job/", 503, method = "PROPFIND")
        h.dav.refuseDepthInfinity = true
        beforeUpdate()

        sync()

        assertEquals(setOf("/notes-md/job/Da.md"), copies())
        assertEquals(edited, h.dav.text("/notes-md/job/Da.md"))
        assertEquals("Da", h.storage.loadNote(hidden.id)!!.content)
    }

    // ── Reparatur falsch benannter Kopien ────────────────────────────────────

    private fun rememberUnencoded(note: Note) {
        val url = h.server.url("/notes-md/").toString() + note.title + ".md"
        h.prefs.edit().putString("etag_md_path_${note.id}", url).apply()
    }

    // `abc #1` und `abc #2` landeten beide in `abc `, die zweite überschrieb die erste.
    @Test fun `two notes that shared a cut off name each get their own copy`() = runTest {
        val notes = listOf(saved("abc #1"), saved("abc #2"))
        sync()
        h.dav.putFile("/notes-md/abc%20", h.dav.text("/notes-md/abc%20%232.md")!!)
        notes.forEach {
            h.dav.deleteFile("/notes-md/abc%20%23${it.title.last()}.md")
            rememberUnencoded(it)
        }
        assertEquals(setOf("/notes-md/abc%20"), copies())

        sync()

        assertEquals(setOf("/notes-md/abc%20%231.md", "/notes-md/abc%20%232.md"), copies())
        notes.forEach { assertTrue(h.dav.text("/notes-md/abc%20%23${it.title.last()}.md")!!.contains(it.id)) }
    }

    @Test fun `a misnamed copy of a note in conflict is no export problem`() = runTest {
        val note = saved("abc #1")
        sync()
        rememberUnencoded(note)
        h.storage.updateNote(note.id) { it.copy(syncStatus = SyncStatus.CONFLICT) }

        val result = sync()

        assertFalse(result.hasExportProblems)
        assertEquals(emptySet<String>(), failedCopies())
    }
}
