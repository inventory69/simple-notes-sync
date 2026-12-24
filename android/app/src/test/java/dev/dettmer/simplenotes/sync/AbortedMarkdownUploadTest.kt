package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.models.ChecklistItem
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.utils.Constants
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Bricht der Upload einer Markdown-Kopie ab, liegt auf dem Server ein Anfang davon. Der Import darf ihn nicht für eine
 * Bearbeitung halten: Der Rest der Notiz wäre auf allen Geräten weg.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AbortedMarkdownUploadTest {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness

    private val json get() = "/notes/${note.id}.json"

    // In der Vergangenheit: Der Import stempelt mit der echten Uhr, die Bearbeitungen davor müssen älter sein.
    private var now = System.currentTimeMillis() - 3_600_000

    private val note =
        Note(title = "Einkauf", content = lines(100), createdAt = now, updatedAt = now, deviceId = "phone", syncStatus = SyncStatus.PENDING)

    private fun lines(n: Int) = (1..n).joinToString("\n") { "Zeile $it" }

    @Before fun setUp() {
        phone = SyncHarness()
        tablet = SyncHarness().apply { useServerOf(phone) }
        listOf(phone, tablet).forEach {
            it.prefs.edit().putBoolean(Constants.KEY_MARKDOWN_EXPORT, true).putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, true).apply()
        }
    }

    @After fun tearDown() {
        tablet.close()
        phone.close()
    }

    private fun tick(): Long {
        now += 1000
        phone.dav.clockAheadMs += 1000
        return now
    }

    private suspend fun TestScope.sync(vararg devices: SyncHarness) = devices.forEach {
        tick()
        it.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
    }

    private suspend fun edit(device: SyncHarness, change: (Note) -> Note) = device.storage.updateNote(note.id) {
        change(it).copy(updatedAt = tick(), syncStatus = SyncStatus.PENDING)
    }

    private suspend fun SyncHarness.note() = storage.loadNote(note.id)!!

    private fun serverJson() = Note.fromJson(phone.dav.text(json)!!)!!

    private fun copy() = Note.fromMarkdown(phone.dav.text(MD)!!)!!.content

    private suspend fun assertEverywhere(content: String) {
        val lines = content.lines().size
        assertEquals(
            "Zeilen in JSON, Markdown, Tablet, Handy",
            listOf(lines, lines, lines, lines),
            listOf(serverJson().content, copy(), tablet.note().content, phone.note().content).map { it.lines().size }
        )
        assertEquals(setOf(content), setOf(serverJson().content, copy(), tablet.note().content, phone.note().content))
        assertEquals(listOf(SyncStatus.SYNCED, SyncStatus.SYNCED), listOf(tablet, phone).map { it.note().syncStatus })
    }

    /** Nichts übernommen und nichts hochgeladen, der Nutzer entscheidet. */
    private suspend fun assertAsks(device: SyncHarness, content: String) {
        assertEquals(SyncStatus.CONFLICT, device.note().syncStatus)
        assertEquals(content, device.note().content)
        assertEquals(content, serverJson().content)
    }

    private fun resolver(device: SyncHarness) = SyncConflictResolver(device.context, device.storage)

    /** Das Handy ändert die Notiz, ihre Kopie scheitert, das Tablet holt die JSON. Beim Nachholen reißt die Kopie ab. */
    private suspend fun TestScope.halfCopyFromPhone(content: String = lines(200), keep: (ByteArray) -> Int = { it.size / 2 }) {
        phone.storage.saveNote(note)
        sync(phone, tablet)
        edit(phone) { it.copy(content = content) }
        phone.dav.respond(MD, 507, method = "PUT")
        sync(phone, tablet)
        assertEquals(content, tablet.note().content)
        phone.dav.respondNormally(MD)

        val whole = phone.note().toMarkdown().toByteArray()
        phone.dav.cutPut(MD, keep(whole))
        sync(phone)
        phone.dav.offline = false
        assertEquals(keep(whole), phone.dav.bytes(MD)!!.size)
    }

    // ── Abgerissene Kopie: nichts geht verloren ──────────────────────────────

    @Test fun `half a copy does not shorten the note on other devices`() = runTest {
        halfCopyFromPhone()
        sync(tablet)
        assertAsks(tablet, lines(200))
    }

    @Test fun `the conflict goes away once the copy is complete`() = runTest {
        halfCopyFromPhone()
        sync(tablet, phone, tablet)
        assertEverywhere(lines(200))
    }

    @Test fun `a copy cut inside a character is recognized`() = runTest {
        val text = "ä".repeat(500)
        halfCopyFromPhone(text) { it.size - 101 }
        sync(tablet)
        assertAsks(tablet, text)
    }

    @Test fun `half a copy does not shorten the note on the device that sent it`() = runTest {
        phone.storage.saveNote(note)
        sync(phone)
        edit(phone) { it.copy(content = lines(200)) }
        // Der Server hat die Datei geleert und nur den Anfang geschrieben, etwa weil sein Speicher voll ist.
        phone.dav.respond(MD, 507, method = "PUT")
        phone.dav.beforeRequest = { if (it == "PUT $MD") phone.dav.putFile(MD, phone.dav.text(MD)!!.take(700)) }

        sync(phone)

        assertEquals(lines(200), phone.note().content)
        assertEquals(lines(200), serverJson().content)
        assertEquals(SyncStatus.SYNCED, phone.note().syncStatus)
        phone.dav.beforeRequest = null
        phone.dav.respondNormally(MD)
        sync(phone, tablet)
        assertEverywhere(lines(200))
    }

    @Test fun `the device that sent it repairs the copy after the network dropped`() = runTest {
        phone.storage.saveNote(note)
        sync(phone)
        edit(phone) { it.copy(content = lines(200)) }
        phone.dav.cutPut(MD, keep = 700)
        tick()
        val dropped = phone.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
        assertFalse(dropped.isSuccess) // Ohne Netz scheitert auch der Rest des Syncs
        assertEquals(700, phone.dav.text(MD)!!.length)
        phone.dav.offline = false

        sync(phone)

        assertEquals(SyncStatus.SYNCED, phone.note().syncStatus)
        assertEquals(lines(200), copy())
        sync(tablet)
        assertEverywhere(lines(200))
    }

    @Test fun `half a copy does not empty a checklist`() = runTest {
        val items = (1..50).map { ChecklistItem(id = "i$it", text = "Punkt $it", order = it - 1) }
        for (end in listOf("# ", "# Ein", "- [ ] Punkt 9")) {
            tearDown()
            setUp()
            phone.storage.saveNote(note.copy(noteType = NoteType.CHECKLIST, content = "", checklistItems = items))
            sync(phone, tablet)
            tick()
            val whole = phone.dav.text(MD)!!
            phone.dav.putFile(MD, whole.take(whole.indexOf(end) + end.length))

            sync(tablet)

            assertEquals(end, items.map { it.text }, tablet.note().checklistItems?.map { it.text })
            assertEquals(end, "Einkauf", tablet.note().title)
            assertEquals(end, SyncStatus.CONFLICT, tablet.note().syncStatus)
            assertEquals(end, "Einkauf".takeIf { end != "# Ein" } ?: "Ein", resolver(tablet).fetchServerVersion(note.id)!!.title)
        }
    }

    // Der Pfad zum Bild steht in der Kopie anders als in der Notiz, und die Datei endet mitten darin.
    @Test fun `a copy cut inside an image link is recognized`() = runTest {
        val text = lines(20) + "\n![](.assets/bild.png)\n" + lines(20)
        phone.storage.saveNote(note.copy(content = text, folderName = "Haus"))
        sync(phone, tablet)
        tick()
        val path = "/notes-md/Haus/Einkauf.md"
        phone.dav.putFile(path, phone.dav.text(path)!!.substringBefore("sets/bild.png"))

        sync(tablet)

        assertEquals(SyncStatus.CONFLICT, tablet.note().syncStatus)
        assertEquals(text, tablet.note().content)
    }

    @Test fun `nothing is taken over without a sync base`() = runTest {
        halfCopyFromPhone()
        tablet.prefs.edit().remove("last_sync_timestamp").apply()
        sync(tablet)
        assertEquals(lines(200), tablet.note().content)
        assertEquals(lines(200), serverJson().content)
    }

    // ── Der Nutzer entscheidet ───────────────────────────────────────────────

    @Test fun `keeping mine writes the whole copy again`() = runTest {
        halfCopyFromPhone()
        sync(tablet)

        assertTrue(resolver(tablet).keepLocal(note.id))
        sync(tablet, phone, tablet)

        assertEverywhere(lines(200))
    }

    @Test fun `keeping mine is final even if this device does not export`() = runTest {
        tablet.prefs.edit().putBoolean(Constants.KEY_MARKDOWN_EXPORT, false).apply()
        editedOutside { it.substringBefore("\nZeile 81") }
        assertAsks(tablet, lines(100))

        assertTrue(resolver(tablet).keepLocal(note.id))
        sync(tablet, tablet, tablet)

        assertEquals(SyncStatus.SYNCED, tablet.note().syncStatus)
        assertEquals(lines(100), tablet.note().content)
        assertEquals(lines(100), serverJson().content)
    }

    @Test fun `keeping mine does not overwrite a newer version of the note`() = runTest {
        halfCopyFromPhone()
        sync(tablet)
        edit(phone) { it.copy(content = "neu vom Handy") }
        sync(phone)

        assertTrue(resolver(tablet).keepLocal(note.id))
        sync(tablet)

        assertEquals("neu vom Handy", serverJson().content)
        assertEquals(SyncStatus.CONFLICT, tablet.note().syncStatus)
        assertEquals("neu vom Handy", resolver(tablet).fetchServerVersion(note.id)!!.content)
    }

    @Test fun `the end removed in another editor arrives after the decision`() = runTest {
        editedOutside { it.substringBefore("\nZeile 81") }
        assertAsks(tablet, lines(100))
        assertEquals(lines(80), resolver(tablet).fetchServerVersion(note.id)!!.content)

        assertTrue(resolver(tablet).useServer(note.id))
        assertEquals(lines(80), tablet.note().content)
        // Auf dem Handy steht dieselbe Frage offen, die Entscheidung am Tablet beantwortet sie mit.
        sync(tablet, phone)

        assertEverywhere(lines(80))
    }

    @Test fun `keeping mine answers the question on the other device too`() = runTest {
        editedOutside { it.substringBefore("\nZeile 81") }
        listOf(tablet, phone).forEach { assertAsks(it, lines(100)) }

        assertTrue(resolver(tablet).keepLocal(note.id))
        sync(tablet, phone)

        assertEverywhere(lines(100))
    }

    @Test fun `an edit made during the conflict is kept`() = runTest {
        halfCopyFromPhone()
        sync(tablet)
        tablet.storage.updateNote(note.id) { it.copy(content = "am Tablet", updatedAt = tick()) }

        sync(phone, tablet)
        assertEquals("am Tablet", tablet.note().content)
        assertTrue(resolver(tablet).keepLocal(note.id))
        sync(tablet, phone)

        assertEverywhere("am Tablet")
    }

    // ── Die Notiz ändert sich, während die Frage offen ist ───────────────────

    @Test fun `a new version of the note replaces the held one`() = runTest {
        halfCopyFromPhone()
        sync(tablet)
        edit(phone) { it.copy(content = "neu vom Handy") }
        sync(phone, tablet)
        assertEverywhere("neu vom Handy")
    }

    @Test fun `pinning the note elsewhere does not answer the question`() = runTest {
        phone.prefs.edit().putBoolean(Constants.KEY_MARKDOWN_EXPORT, false).putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, false).apply()
        phone.storage.saveNote(note)
        sync(phone, tablet)
        phone.dav.putFile(MD, phone.note().toMarkdown().substringBefore("\nZeile 81"))
        sync(tablet)
        edit(phone) { it.copy(isPinned = true) }
        sync(phone, tablet)

        assertAsks(tablet, lines(100))
        assertEquals(true, tablet.note().isPinned)
    }

    @Test fun `trashing the note elsewhere ends the conflict`() = runTest {
        halfCopyFromPhone()
        sync(tablet)
        edit(phone) { it.copy(trashedAt = now) }
        sync(phone, tablet)
        assertTrue(tablet.note().isTrashed)
        assertEquals(SyncStatus.SYNCED, tablet.note().syncStatus)
    }

    /** Die Serveruhr geht nach: Die vollständige Kopie sieht älter aus als der letzte Sync. */
    @Test fun `the conflict goes away even if the server clock is behind`() = runTest {
        halfCopyFromPhone()
        sync(tablet)
        assertAsks(tablet, lines(200))

        phone.dav.clockAheadMs = -7_200_000
        sync(phone, tablet)

        assertEverywhere(lines(200))
    }

    @Test fun `an open question costs no request per sync`() = runTest {
        halfCopyFromPhone()
        sync(tablet)
        phone.dav.clearRequests()
        phone.dav.clockAheadMs = 0
        sync(tablet)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it.startsWith("GET /notes-md/") } + phone.dav.writes())
    }

    // ── Echte Bearbeitungen in einem anderen Editor kommen weiter an ─────────

    private suspend fun TestScope.editedOutside(change: (String) -> String) {
        phone.storage.saveNote(note)
        sync(phone, tablet)
        tick()
        phone.dav.putFile(MD, change(phone.dav.text(MD)!!))
        sync(tablet, phone)
    }

    @Test fun `a changed line arrives`() = runTest {
        editedOutside { it.replace("Zeile 50\n", "neu\n") }
        assertEverywhere(lines(100).replace("Zeile 50\n", "neu\n"))
    }

    @Test fun `lines removed in the middle arrive`() = runTest {
        editedOutside { it.replace("Zeile 50\nZeile 51\n", "") }
        assertEverywhere(lines(100).replace("Zeile 50\nZeile 51\n", ""))
    }

    @Test fun `lines added at the end arrive`() = runTest {
        editedOutside { "$it\nmehr" }
        assertEverywhere(lines(100) + "\nmehr")
    }

    @Test fun `a changed line and a removed end arrive`() = runTest {
        editedOutside { it.replace("Zeile 50\n", "neu\n").substringBefore("\nZeile 81") }
        assertEverywhere(lines(80).replace("Zeile 50\n", "neu\n"))
    }

    @Test fun `the end removed by an editor that updates the time arrives`() = runTest {
        editedOutside { copy ->
            val time = Regex("updated: .*").find(copy)!!.value
            copy.substringBefore("\nZeile 81").replace(time, "updated: 2099-01-01T00:00:00Z")
        }
        assertEverywhere(lines(80))
    }

    private companion object {
        const val MD = "/notes-md/Einkauf.md"
    }
}
