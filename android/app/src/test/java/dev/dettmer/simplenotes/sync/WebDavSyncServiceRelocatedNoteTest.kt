package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.backup.RestoreMode
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NoteMutations
import dev.dettmer.simplenotes.storage.TrashManager
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Ein Gerät löscht oder benennt einen Ordner um (oder verschiebt die Notiz), das andere weiß davon
 * nichts und bearbeitet oder erstellt darin eine Notiz. Kein Text darf still verschwinden, jede Notiz
 * muss in der Liste stehen, und auf dem Server darf nur eine Kopie bleiben.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass")
class WebDavSyncServiceRelocatedNoteTest {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness

    private val anchor = Note(title = "Anker", content = "x", deviceId = "test")
    private val filed = Note(title = "Abgelegt", content = "alt", deviceId = "test", folderName = FOLDER)

    // Uhr der Nutzeraktionen: jede liegt eine Sekunde nach der vorigen, die des Servers läuft mit.
    private var now = System.currentTimeMillis()

    private fun tick(): Long {
        now += 1000
        phone.dav.clockAheadMs += 1000
        return now
    }

    @Before fun setUp() {
        phone = SyncHarness()
        tablet = SyncHarness().apply { useServerOf(phone) }
    }

    @After fun tearDown() {
        tablet.close()
        phone.close()
    }

    private suspend fun TestScope.sync(vararg devices: SyncHarness) = devices.forEach {
        tick()
        assertTrue(it.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null).isSuccess)
    }

    private fun folders(device: SyncHarness) = FolderStore(device.context)

    private fun queue(device: SyncHarness) = PendingServerDeletions(device.context)

    private fun trash(device: SyncHarness) = TrashManager(device.storage, queue(device), folders(device), clock = ::tick)

    private fun mutations(device: SyncHarness) = NoteMutations(device.storage, folders(device), queue(device), clock = ::tick)

    private suspend fun SyncHarness.note(note: Note = filed) = storage.loadNote(note.id)

    /** Was Liste und Widget als Ordner zeigen. */
    private suspend fun SyncHarness.shownFolders() =
        folders(this).loadFolders(storage.loadNonTrashedNotes(forceReload = true)).map { it.name }

    private fun path(folder: String?, note: Note = filed) = "/notes/${folder?.let { "$it/" }.orEmpty()}${note.id}.json"

    private fun serverCopies(note: Note = filed) =
        listOf(null, FOLDER, RENAMED, OTHER).filter { phone.dav.exists(path(it, note)) }

    private suspend fun edit(device: SyncHarness, text: String) = device.storage.updateNote(filed.id) {
        val at = tick()
        it.copy(content = text, updatedAt = at, contentUpdatedAt = at, syncStatus = SyncStatus.PENDING)
    }

    private suspend fun create(device: SyncHarness) =
        device.storage.saveNote(filed.copy(updatedAt = tick(), syncStatus = SyncStatus.PENDING))

    private suspend fun TestScope.everywhere() {
        folders(phone).addFolder(FOLDER)
        phone.storage.saveNote(anchor)
        phone.storage.saveNote(filed)
        sync(phone, tablet)
        assertEquals(FOLDER, tablet.note()!!.folderName)
    }

    private suspend fun TestScope.folderEverywhere() {
        folders(phone).addFolder(FOLDER)
        phone.storage.saveNote(anchor)
        sync(phone, tablet)
        assertEquals(listOf(FOLDER), folders(tablet).load())
    }

    /** Wie MainTrash.deleteSelection ohne "Notizen behalten", nach Ablauf des Undo-Fensters. */
    private suspend fun deleteFolder(device: SyncHarness) {
        val inside = device.storage.loadNonTrashedNotes(forceReload = true).filter { it.folderName == FOLDER }
        val before = trash(device).moveToTrash(inside, toRootFrom = setOf(FOLDER))
        folders(device).deleteFolder(FOLDER)
        trash(device).queueOldPathDeletions(before, setOf(FOLDER))
    }

    private suspend fun rename(device: SyncHarness) = mutations(device).renameFolder(FOLDER, RENAMED, localOnly = false)

    private suspend fun assertActive(folder: String?, text: String, shown: List<String>) {
        listOf(phone, tablet).forEach {
            val note = it.note()!!
            assertNull("im Papierkorb", note.trashedAt)
            assertEquals(folder, note.folderName)
            assertEquals(text, note.content)
            assertEquals(SyncStatus.SYNCED, note.syncStatus)
            assertEquals(shown, it.shownFolders())
            assertTrue("offene Aufträge", queue(it).isEmpty())
        }
        assertEquals("Kopien auf dem Server", listOf(folder), serverCopies())
        assertEquals(text, Note.fromJson(phone.dav.text(path(folder))!!)!!.content)
    }

    private suspend fun TestScope.assertIdleSyncIsQuiet() = listOf(phone, tablet).forEach { device ->
        sync(device) // nach einem PUT auf folders.json ist dessen ETag erst ab hier wieder bekannt
        phone.dav.clearRequests()
        sync(device)
        assertEquals(IDLE_REQUESTS, phone.dav.requests)
    }

    // ── Bearbeitet, während der Ordner gelöscht wird ─────────────────────────

    @Test fun `a note edited after its folder was deleted elsewhere keeps the folder visible`() = runTest {
        everywhere()
        deleteFolder(phone)
        sync(phone)
        edit(tablet, "neu")

        repeat(2) { sync(tablet, phone) }

        assertActive(FOLDER, "neu", shown = listOf(FOLDER))
        assertEquals("der Ordner bleibt gelöscht", emptyList<String>(), folders(phone).load())
        assertIdleSyncIsQuiet()
    }

    @Test fun `an edit made before the folder was deleted elsewhere is not lost`() = runTest {
        everywhere()
        edit(tablet, "neu")
        deleteFolder(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(FOLDER, "neu", shown = listOf(FOLDER))
    }

    @Test fun `deleting a folder without knowing the latest edit puts that edit into the trash`() = runTest {
        everywhere()
        edit(tablet, "neu")
        sync(tablet)
        deleteFolder(phone)

        repeat(2) { sync(phone, tablet) }

        listOf(phone, tablet).forEach {
            assertNotNull(it.note()!!.trashedAt)
            assertEquals("neu", it.note()!!.content)
            assertEquals(SyncStatus.SYNCED, it.note()!!.syncStatus)
            assertEquals(emptyList<String>(), it.shownFolders())
        }
        assertEquals(listOf<String?>(null), serverCopies())
    }

    // ── Neu angelegt ─────────────────────────────────────────────────────────

    @Test fun `a new note in a folder deleted elsewhere keeps the folder visible`() = runTest {
        folderEverywhere()
        deleteFolder(phone)
        sync(phone)
        create(tablet)

        repeat(2) { sync(tablet, phone) }

        assertActive(FOLDER, "alt", shown = listOf(FOLDER))
        assertIdleSyncIsQuiet()
    }

    @Test fun `a new note the deleting device did not know keeps the folder visible`() = runTest {
        folderEverywhere()
        create(tablet)
        sync(tablet)
        deleteFolder(phone)

        repeat(2) { sync(phone, tablet) }

        assertActive(FOLDER, "alt", shown = listOf(FOLDER))
    }

    @Test fun `a new note in a folder renamed elsewhere shows both folders`() = runTest {
        folderEverywhere()
        rename(phone)
        sync(phone)
        create(tablet)

        repeat(2) { sync(tablet, phone) }

        assertActive(FOLDER, "alt", shown = listOf(RENAMED, FOLDER))
        mutations(tablet).moveNotes(listOf(filed.id), RENAMED)
        repeat(2) { sync(tablet, phone) }
        assertActive(RENAMED, "alt", shown = listOf(RENAMED))
    }

    // ── Bearbeitet, während die Notiz umzieht ────────────────────────────────

    @Test fun `a note edited after its folder was renamed elsewhere follows into the new folder`() = runTest {
        everywhere()
        rename(phone)
        sync(phone)
        edit(tablet, "neu")

        repeat(2) { sync(tablet, phone) }

        assertActive(RENAMED, "neu", shown = listOf(RENAMED))
        assertIdleSyncIsQuiet()
    }

    @Test fun `an edit made before the folder was renamed elsewhere follows into the new folder`() = runTest {
        everywhere()
        edit(tablet, "neu")
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(RENAMED, "neu", shown = listOf(RENAMED))
    }

    @Test fun `an edit made before the note was moved elsewhere follows into the new folder`() = runTest {
        everywhere()
        edit(tablet, "neu")
        mutations(phone).moveNotes(listOf(filed.id), OTHER)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(OTHER, "neu", shown = listOf(FOLDER, OTHER))
    }

    @Test fun `renaming a folder without knowing the latest edit keeps that edit`() = runTest {
        everywhere()
        edit(tablet, "neu")
        sync(tablet)
        rename(phone)

        repeat(2) { sync(phone, tablet) }

        assertActive(RENAMED, "neu", shown = listOf(RENAMED))
    }

    @Test fun `a new title counts as an edit too`() = runTest {
        everywhere()
        tablet.storage.updateNote(filed.id) { it.copy(title = "Neuer Titel", updatedAt = tick(), syncStatus = SyncStatus.PENDING) }
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(RENAMED, "alt", shown = listOf(RENAMED))
        assertEquals("Neuer Titel", phone.note()!!.title)
    }

    @Test fun `a note trashed while its folder was renamed elsewhere leaves one copy in the trash`() = runTest {
        everywhere()
        trash(tablet).moveToTrash(listOf(filed))
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        listOf(phone, tablet).forEach {
            assertNotNull(it.note()!!.trashedAt)
            assertEquals(SyncStatus.SYNCED, it.note()!!.syncStatus)
            assertEquals(listOf(RENAMED), it.shownFolders())
        }
        assertEquals(listOf(RENAMED), serverCopies())
    }

    @Test fun `a note moved on both devices ends up in one folder`() = runTest {
        everywhere()
        mutations(phone).moveNotes(listOf(filed.id), RENAMED)
        sync(phone)
        mutations(tablet).moveNotes(listOf(filed.id), OTHER)

        repeat(2) { sync(tablet, phone) }

        assertActive(OTHER, "alt", shown = listOf(RENAMED, FOLDER, OTHER))
    }

    @Test fun `a note does not follow into a folder that is local only here`() = runTest {
        everywhere()
        folders(tablet).addFolder(RENAMED, dirty = false)
        folders(tablet).setLocalOnly(RENAMED, true)
        edit(tablet, "neu")
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertEquals(SyncStatus.SYNCED, tablet.note()!!.syncStatus)
        assertEquals(FOLDER, tablet.note()!!.folderName)
        assertEquals("neu", phone.note()!!.content)
        assertEquals(listOf(FOLDER), serverCopies())
    }

    // Der Server nimmt kein Depth: infinity an, jeder Ordner wird einzeln gelistet.
    @Test fun `it also finds the note when folders have to be listed one by one`() = runTest {
        phone.dav.refuseDepthInfinity = true
        everywhere()
        edit(tablet, "neu")
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(RENAMED, "neu", shown = listOf(RENAMED))
    }

    // ── Beide Texte geändert: Konflikt statt stillem Überschreiben ───────────

    private suspend fun TestScope.bothEditedAndRenamed(phoneFirst: Boolean) {
        everywhere()
        edit(phone, "vom Telefon")
        edit(tablet, "vom Tablet")
        rename(phone)
        if (phoneFirst) sync(phone, tablet) else sync(tablet, phone)
    }

    private fun TestScope.resolver(device: SyncHarness) =
        SyncConflictResolver(device.context, device.storage, UnconfinedTestDispatcher(testScheduler), clock = ::tick)

    @Test fun `text changed on both devices is a conflict on the one that syncs second`() = runTest {
        bothEditedAndRenamed(phoneFirst = true)

        assertEquals(SyncStatus.CONFLICT, tablet.note()!!.syncStatus)
        assertEquals("vom Tablet", tablet.note()!!.content)
        assertEquals("vom Telefon", phone.note()!!.content)
        assertEquals("vom Telefon", resolver(tablet).fetchServerVersion(filed.id)!!.content)

        assertTrue(resolver(tablet).keepLocal(filed.id))
        repeat(2) { sync(tablet, phone) }
        assertActive(RENAMED, "vom Tablet", shown = listOf(RENAMED))
    }

    @Test fun `a conflict on the renaming device can take the server version`() = runTest {
        bothEditedAndRenamed(phoneFirst = false)

        assertEquals(SyncStatus.CONFLICT, phone.note()!!.syncStatus)
        assertEquals("vom Telefon", phone.note()!!.content)
        assertEquals("vom Tablet", resolver(phone).fetchServerVersion(filed.id)!!.content)

        assertTrue(resolver(phone).useServer(filed.id))
        repeat(2) { sync(phone, tablet) }
        assertActive(RENAMED, "vom Tablet", shown = listOf(RENAMED))
    }

    @Test fun `a conflict on the renaming device can keep its own version`() = runTest {
        bothEditedAndRenamed(phoneFirst = false)

        assertTrue(resolver(phone).keepLocal(filed.id))
        repeat(2) { sync(phone, tablet) }

        assertActive(RENAMED, "vom Telefon", shown = listOf(RENAMED))
    }

    // Ohne neuen Zeitstempel hielte das Telefon seine jüngere Fassung für die gültige und meldete den Konflikt erneut.
    @Test fun `keeping the older edit settles the conflict on the other device too`() = runTest {
        everywhere()
        edit(tablet, "vom Tablet")
        val editedAt = tablet.note()!!.editedAt
        edit(phone, "vom Telefon")
        sync(phone, tablet)
        assertEquals(SyncStatus.CONFLICT, tablet.note()!!.syncStatus)

        assertTrue(resolver(tablet).keepLocal(filed.id))
        repeat(2) { sync(tablet, phone) }

        assertActive(FOLDER, "vom Tablet", shown = listOf(FOLDER))
        assertEquals("Auflösen ist keine Bearbeitung", editedAt, phone.note()!!.editedAt)
    }

    // ── Verschoben und bearbeitet, die alte Datei liegt noch auf dem Server ───

    /** Das Telefon bearbeitet und verschiebt, das Tablet bearbeitet am alten Platz. Das Aufräumen des Telefons scheitert. */
    private suspend fun TestScope.bothEditedAndOldFileLeft(tabletLast: Boolean) {
        everywhere()
        if (!tabletLast) edit(tablet, "vom Tablet")
        edit(phone, "vom Telefon")
        mutations(phone).moveNotes(listOf(filed.id), OTHER)
        if (tabletLast) edit(tablet, "vom Tablet")
        phone.dav.respond(path(FOLDER), 503, method = "DELETE")
        sync(phone)
        phone.dav.respondNormally(path(FOLDER))
        assertEquals(listOf(FOLDER, OTHER), serverCopies())
    }

    private fun editedInTheOldPlace(tabletLast: Boolean, tabletSyncsFirst: Boolean = true, keepLocal: Boolean = true) = runTest {
        bothEditedAndOldFileLeft(tabletLast)

        repeat(2) { if (tabletSyncsFirst) sync(tablet, phone) else sync(phone, tablet) }

        assertEquals(SyncStatus.CONFLICT, tablet.note()!!.syncStatus)
        assertEquals("vom Tablet", tablet.note()!!.content)
        assertEquals(SyncStatus.SYNCED, phone.note()!!.syncStatus)
        assertEquals("vom Telefon", phone.note()!!.content)
        assertEquals(listOf(OTHER), serverCopies())
        assertEquals("vom Telefon", resolver(tablet).fetchServerVersion(filed.id)!!.content)

        assertTrue(resolver(tablet).run { if (keepLocal) keepLocal(filed.id) else useServer(filed.id) })
        repeat(2) { sync(tablet, phone) }
        assertActive(OTHER, if (keepLocal) "vom Tablet" else "vom Telefon", shown = listOf(FOLDER, OTHER))
    }

    @Test fun `the later edit in the old place survives a move that did not clean up`() = editedInTheOldPlace(tabletLast = true)

    @Test fun `the earlier edit in the old place survives a move that did not clean up`() = editedInTheOldPlace(tabletLast = false)

    @Test fun `both edits also survive when the mover syncs again first`() =
        editedInTheOldPlace(tabletLast = true, tabletSyncsFirst = false)

    @Test fun `the moved version can win over the edit in the old place`() = editedInTheOldPlace(tabletLast = true, keepLocal = false)

    // Der Server nimmt kein Depth: infinity an, jeder Ordner wird einzeln gelistet.
    @Test fun `the moved file is also found when folders have to be listed one by one`() {
        phone.dav.refuseDepthInfinity = true
        editedInTheOldPlace(tabletLast = true)
    }

    @Test fun `an edit follows a note that was only moved although its old file is still there`() = runTest {
        everywhere()
        mutations(phone).moveNotes(listOf(filed.id), OTHER)
        edit(tablet, "neu")
        phone.dav.respond(path(FOLDER), 503, method = "DELETE")
        sync(phone)
        phone.dav.respondNormally(path(FOLDER))

        repeat(2) { sync(tablet, phone) }

        assertActive(OTHER, "neu", shown = listOf(FOLDER, OTHER))
        assertIdleSyncIsQuiet()
    }

    /** Das Tablet schreibt an den alten Platz, nachdem das Telefon dort nachgesehen hat, etwa mit einer älteren Version. */
    private suspend fun TestScope.editArrivesDuringTheMove(tabletLast: Boolean) {
        everywhere()
        if (!tabletLast) edit(tablet, "vom Tablet")
        edit(phone, "vom Telefon")
        mutations(phone).moveNotes(listOf(filed.id), OTHER)
        if (tabletLast) edit(tablet, "vom Tablet")
        val foreign = tablet.note()!!.copy(syncStatus = SyncStatus.SYNCED)
        ActivityLog.init(phone.context) // ein Objekt für den ganzen Prozess, zuletzt hat es das Tablet übernommen
        phone.dav.afterWrite = { if (it == "PUT ${path(OTHER)}") phone.dav.putFile(path(FOLDER), foreign.toJson()) }
        sync(phone)
        phone.dav.afterWrite = null
        tablet.storage.saveNote(foreign)
        tablet.prefs.edit()
            .putString(ETagCache.jsonETagKey(filed.id), phone.dav.etag(path(FOLDER)))
            .putString(ETagCache.baseHashKey(filed.id), foreign.textHash())
            .apply()

        assertEquals("vom Tablet", Note.fromJson(phone.dav.text(path(FOLDER)).orEmpty())?.content)
        assertEquals(SyncStatus.CONFLICT, phone.note()!!.syncStatus)
        assertEquals("vom Telefon", phone.note()!!.content)
        assertEquals("moved_and_edited", phone.activityLog().last { it.op == ActivityLog.Op.CONFLICT }.why)
        assertEquals("vom Tablet", resolver(phone).fetchServerVersion(filed.id)!!.content)
    }

    private fun editDuringTheMove(tabletLast: Boolean, keepLocal: Boolean) = runTest {
        editArrivesDuringTheMove(tabletLast)

        assertTrue(resolver(phone).run { if (keepLocal) keepLocal(filed.id) else useServer(filed.id) })
        repeat(2) { sync(phone, tablet) }

        assertActive(OTHER, if (keepLocal) "vom Telefon" else "vom Tablet", shown = listOf(FOLDER, OTHER))
        assertIdleSyncIsQuiet()
    }

    @Test fun `a later edit arriving in the old place during the move can be replaced`() =
        editDuringTheMove(tabletLast = true, keepLocal = true)

    @Test fun `a later edit arriving in the old place during the move can win`() = editDuringTheMove(tabletLast = true, keepLocal = false)

    @Test fun `an earlier edit arriving in the old place during the move can be replaced`() =
        editDuringTheMove(tabletLast = false, keepLocal = true)

    @Test fun `an earlier edit arriving in the old place during the move can win`() =
        editDuringTheMove(tabletLast = false, keepLocal = false)

    @Test fun `no device tidies up a version it never had`() = runTest {
        editArrivesDuringTheMove(tabletLast = true)

        repeat(2) { sync(tablet, phone) }

        assertEquals(listOf(FOLDER, OTHER), serverCopies())
        assertEquals("vom Telefon", Note.fromJson(phone.dav.text(path(OTHER))!!)!!.content)
        assertTrue(resolver(phone).keepLocal(filed.id))
        repeat(2) { sync(phone, tablet) }
        assertActive(OTHER, "vom Telefon", shown = listOf(FOLDER, OTHER))
    }

    // Das Tablet hat seinen Text schon oben und ändert danach nur noch etwas anderes. Er ist trotzdem nicht der ältere Stand.
    @Test fun `an uploaded edit is not replaced by a version that does not know it`() = runTest {
        editArrivesDuringTheMove(tabletLast = false)
        tick()
        phone.dav.putFile(path(OTHER), phone.dav.text(path(OTHER))!!) // jetzt die neueste Datei
        mutations(tablet).setPinned(listOf(filed.id), true)

        sync(tablet)

        assertEquals(SyncStatus.CONFLICT, tablet.note()!!.syncStatus)
        assertEquals("vom Tablet", tablet.note()!!.content)
        assertEquals(listOf(FOLDER, OTHER), serverCopies())
    }

    // Das dritte Gerät hat die jüngere Fassung schon. Die Entscheidung für die ältere muss dort trotzdem ankommen.
    @Test fun `taking the older version also reaches a device that has the newer one`() = runTest {
        editArrivesDuringTheMove(tabletLast = false)
        val third = SyncHarness().apply { useServerOf(phone) }
        try {
            third.storage.saveNote(phone.note()!!.copy(syncStatus = SyncStatus.SYNCED))
            third.prefs.edit()
                .putString(ETagCache.jsonETagKey(filed.id), phone.dav.etag(path(OTHER)))
                .putString(ETagCache.baseHashKey(filed.id), phone.note()!!.textHash())
                .apply()

            assertTrue(resolver(phone).useServer(filed.id))
            repeat(2) { sync(phone, third, tablet) }

            assertEquals("vom Tablet", third.note()!!.content)
            assertActive(OTHER, "vom Tablet", shown = listOf(FOLDER, OTHER))
        } finally {
            third.close()
        }
    }

    /** Hin, zurück, wieder hin, und nach dem Zurück räumt der Sync nichts mehr auf: Am alten Platz liegt dann eine jüngere eigene Fassung. */
    @Test fun `moving back and forth is no conflict with the own files`() = runTest {
        everywhere()
        phone.dav.respond(path(FOLDER), 503, method = "DELETE")
        phone.dav.respond(path(OTHER), 503, method = "DELETE")
        for (folder in listOf(OTHER, FOLDER, RENAMED)) {
            mutations(phone).moveNotes(listOf(filed.id), folder)
            edit(phone, "in $folder")
            sync(phone)
            assertEquals(SyncStatus.SYNCED, phone.note()!!.syncStatus)
        }
        phone.dav.respondNormally(path(FOLDER))
        phone.dav.respondNormally(path(OTHER))

        repeat(2) { sync(phone, tablet) }

        assertActive(RENAMED, "in $RENAMED", shown = phone.shownFolders())
    }

    // Einträge aus älteren Versionen kennen die ersetzte Fassung nicht.
    @Test fun `a queued move without a known version is cleaned up as before`() = runTest {
        everywhere()
        mutations(phone).moveNotes(listOf(filed.id), OTHER)
        phone.dav.respond(path(FOLDER), 503, method = "DELETE")
        sync(phone)
        phone.dav.respondNormally(path(FOLDER))
        queue(phone).forgetReplaced(filed.id)
        assertEquals(listOf(null), queue(phone).getForCurrentTarget().map { it.etag })

        sync(phone)

        assertEquals(listOf(OTHER), serverCopies())
        assertTrue(queue(phone).isEmpty())
    }

    private suspend fun TestScope.bothEditedAndDeleted() {
        everywhere()
        edit(phone, "vom Telefon")
        deleteFolder(phone)
        sync(phone)
        edit(tablet, "vom Tablet")
        sync(tablet)
        assertEquals(SyncStatus.CONFLICT, tablet.note()!!.syncStatus)
        assertEquals(listOf(FOLDER), tablet.shownFolders())
        assertEquals("vom Telefon", resolver(tablet).fetchServerVersion(filed.id)!!.content)
    }

    @Test fun `a conflict with a copy in the trash can keep the active note`() = runTest {
        bothEditedAndDeleted()

        assertTrue(resolver(tablet).keepLocal(filed.id))
        repeat(2) { sync(tablet, phone) }

        assertActive(FOLDER, "vom Tablet", shown = listOf(FOLDER))
    }

    @Test fun `a conflict with a copy in the trash can take the trashed note`() = runTest {
        bothEditedAndDeleted()

        assertTrue(resolver(tablet).useServer(filed.id))
        repeat(2) { sync(tablet, phone) }

        listOf(phone, tablet).forEach {
            assertNotNull(it.note()!!.trashedAt)
            assertEquals("vom Telefon", it.note()!!.content)
            assertEquals(emptyList<String>(), it.shownFolders())
        }
        assertEquals(1, serverCopies().size)
    }

    @Test fun `the same text on both sides is no conflict even without a known base`() = runTest {
        everywhere()
        tablet.prefs.edit().remove(ETagCache.baseHashKey(filed.id)).apply()
        mutations(tablet).setPinned(listOf(filed.id), true)
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(RENAMED, "alt", shown = listOf(RENAMED))
        assertEquals(true, phone.note()!!.isPinned)
    }

    // Der gemeinsame Text ist der zuletzt hochgeladene, nicht der erste.
    @Test fun `a second edit after a synced one follows into the new folder too`() = runTest {
        everywhere()
        edit(tablet, "eins")
        sync(tablet, phone)
        edit(tablet, "zwei")
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(RENAMED, "zwei", shown = listOf(RENAMED))
    }

    // Direkt nach dem Update kennt das Gerät den gemeinsamen Ausgangstext noch nicht.
    @Test fun `without a known base text it asks instead of overwriting`() = runTest {
        everywhere()
        tablet.prefs.edit().remove(ETagCache.baseHashKey(filed.id)).apply()
        edit(tablet, "neu")
        rename(phone)
        sync(phone, tablet)

        assertEquals(SyncStatus.CONFLICT, tablet.note()!!.syncStatus)
        assertEquals("neu", tablet.note()!!.content)
    }

    @Test fun `the base text of notes synced before the update is learned by an idle sync`() = runTest {
        everywhere()
        tablet.prefs.edit().remove(ETagCache.baseHashKey(filed.id)).apply()
        sync(tablet)
        edit(tablet, "neu")
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(RENAMED, "neu", shown = listOf(RENAMED))
    }

    // ── Normales Löschen und Umbenennen ──────────────────────────────────────

    private fun withThirdDevice(block: suspend TestScope.(SyncHarness) -> Unit) = runTest {
        val third = SyncHarness().apply { useServerOf(phone) }
        try {
            everywhere()
            sync(third)
            block(third)
        } finally {
            third.close()
        }
    }

    @Test fun `a deleted folder stays away on three devices`() = withThirdDevice { third ->
        deleteFolder(phone)

        repeat(2) {
            sync(phone, tablet, third)
            listOf(phone, tablet, third).forEach { assertEquals(emptyList<String>(), it.shownFolders()) }
        }
        assertEquals(listOf<String?>(null), serverCopies())
    }

    @Test fun `a renamed folder leaves no trace on three devices`() = withThirdDevice { third ->
        rename(phone)

        repeat(2) {
            sync(phone, tablet, third)
            listOf(phone, tablet, third).forEach { assertEquals(listOf(RENAMED), it.shownFolders()) }
        }
        assertEquals(listOf(RENAMED), serverCopies())
    }

    @Test fun `a note that failed to download keeps its folder visible only until the next sync`() = withThirdDevice { third ->
        deleteFolder(phone)
        sync(phone)
        phone.dav.respond(path(null), 500)
        sync(third)
        assertEquals("die Notiz wäre sonst unsichtbar", listOf(FOLDER), third.shownFolders())
        assertEquals("der Ordner bleibt gelöscht", emptyList<String>(), folders(third).load())

        phone.dav.respondNormally(path(null))
        sync(third, tablet)

        listOf(phone, tablet, third).forEach { assertEquals(emptyList<String>(), it.shownFolders()) }
        assertNotNull(third.note()!!.trashedAt)
    }

    @Test fun `trashed and archived notes do not bring a deleted folder back`() = runTest {
        everywhere()
        mutations(phone).setArchived(listOf(filed.id), archived = true)
        folders(phone).deleteFolder(FOLDER)
        assertEquals(emptyList<String>(), phone.shownFolders())
        mutations(phone).setArchived(listOf(filed.id), archived = false)
        assertEquals(listOf(FOLDER), phone.shownFolders())
        trash(phone).moveToTrash(listOf(filed))
        assertEquals(emptyList<String>(), phone.shownFolders())
    }

    // ── Zweite Kopien, die ältere Versionen hinterlassen haben ───────────────

    private fun putOldCopy(folder: String?, text: String, updatedAt: Long, editedAt: Long = updatedAt, trashedAt: Long? = null) {
        val copy = filed.copy(
            content = text,
            updatedAt = updatedAt,
            contentUpdatedAt = editedAt,
            trashedAt = trashedAt,
            syncStatus = SyncStatus.SYNCED
        )
        phone.dav.putFile(path(folder), copy.toJson())
        phone.dav.clockAheadMs += 1000
    }

    /** Server, wie ihn v2.25.0 nach "umbenannt, anderswo bearbeitet" hinterlässt, Geräte frisch aufgesetzt. */
    private suspend fun TestScope.leftover(stale: String?, current: String, trashed: Boolean = false, staleText: String = "aktuell") {
        folders(phone).addFolder(FOLDER)
        if (current == RENAMED || stale == RENAMED) folders(phone).rename(FOLDER, RENAMED) else folders(phone).deleteFolder(FOLDER)
        phone.storage.saveNote(anchor)
        sync(phone)
        putOldCopy(stale, staleText, tick(), editedAt = filed.editedAt, trashedAt = now.takeIf { trashed })
        putOldCopy(current, "aktuell", tick())
        sync(phone, tablet)
    }

    /** v2.25.0: hier bearbeitet, dort danach umbenannt. Die Bearbeitung liegt nur noch im alten Ordner. */
    private suspend fun TestScope.lostEdit() {
        folders(phone).addFolder(FOLDER)
        folders(phone).rename(FOLDER, RENAMED)
        phone.storage.saveNote(anchor)
        sync(phone)
        putOldCopy(FOLDER, "verlorene Bearbeitung", tick())
        putOldCopy(RENAMED, "aktuell", tick(), editedAt = filed.editedAt)
        sync(phone, tablet)
    }

    @Test fun `the outdated copy in the renamed folder is cleaned up`() = runTest {
        leftover(stale = RENAMED, current = FOLDER)

        assertActive(FOLDER, "aktuell", shown = listOf(RENAMED, FOLDER))
        assertIdleSyncIsQuiet()
        mutations(phone).moveNotes(listOf(filed.id), RENAMED)
        repeat(2) { sync(phone, tablet) }
        assertActive(RENAMED, "aktuell", shown = listOf(RENAMED))
    }

    @Test fun `the outdated copy in the trash is cleaned up`() = runTest {
        leftover(stale = null, current = FOLDER, trashed = true)

        assertActive(FOLDER, "aktuell", shown = listOf(FOLDER))
        assertIdleSyncIsQuiet()
    }

    // Auch der ältere Text kann eine Bearbeitung sein, die sonst nirgends mehr steht. Hier hat ihn kein Gerät je gehabt.
    @Test fun `an older copy with another text is left alone without extra requests`() = runTest {
        leftover(stale = RENAMED, current = FOLDER, staleText = "alt")

        assertEquals(listOf(FOLDER, RENAMED), serverCopies())
        listOf(phone, tablet).forEach { assertEquals("aktuell", it.note()!!.content) }
        assertIdleSyncIsQuiet()
    }

    @Test fun `a copy with a newer text is left alone without extra requests`() = runTest {
        lostEdit()

        assertEquals(listOf(FOLDER, RENAMED), serverCopies())
        listOf(phone, tablet).forEach {
            assertEquals("aktuell", it.note()!!.content)
            assertEquals(listOf(RENAMED), it.shownFolders())
        }
        assertIdleSyncIsQuiet()
    }

    private fun newerVersionInTheOlderFile(editedAt: Long?) = runTest {
        folderEverywhere()
        folders(phone).addFolder(RENAMED)
        sync(phone, tablet)
        putOldCopy(RENAMED, "spätere Fassung", now + 50_000, editedAt = editedAt ?: (now + 50_000))
        putOldCopy(FOLDER, "zuletzt hochgeladen", now)

        sync(phone)

        assertEquals(listOf(FOLDER, RENAMED), serverCopies())
    }

    @Test fun `a newer edit in the older file is never deleted`() = newerVersionInTheOlderFile(editedAt = null)

    @Test fun `a newer version with an older text in the older file is never deleted`() = newerVersionInTheOlderFile(
        editedAt = filed.editedAt
    )

    @Test fun `a purged note does not come back from an old copy`() = runTest {
        phone.dav.clockAheadMs = -100_000 // das Löschen trägt die echte Uhrzeit: alles hier liegt davor
        lostEdit()
        assertEquals(listOf(FOLDER, RENAMED), serverCopies())
        trash(tablet).moveToTrash(listOf(tablet.note()!!))
        repeat(2) { sync(tablet, phone) }
        trash(tablet).purge(listOf(tablet.note()!!))

        repeat(3) { sync(tablet, phone) }

        assertEquals(emptyList<String?>(), serverCopies())
        assertNull(phone.note())
        assertNull(tablet.note())
    }

    // Endgültig gelöscht ist sie nur mit Löschvermerk. Sonst fehlt hier bloß die Datei, und die Kopie kann der letzte Rest sein.
    @Test fun `a copy is kept when the note is missing here but was never deleted`() = runTest {
        lostEdit()
        tablet.storage.deleteNote(filed.id)
        tablet.storage.untrackDeletions(listOf(filed.id))
        assertFalse(tablet.storage.isNoteDeleted(filed.id))
        tick()
        phone.dav.putFile(path(RENAMED), "{") // die gültige Datei ist gerade nicht lesbar

        sync(tablet)

        assertNull(tablet.note())
        assertEquals("verlorene Bearbeitung", Note.fromJson(phone.dav.text(path(FOLDER)).orEmpty())?.content)
    }

    // ── Endgültig gelöscht, ohne die letzte Bearbeitung eines anderen Geräts zu kennen ───

    /** Papierkorb und endgültig löschen ohne Sync dazwischen. Auch der Löschauftrag trägt die Uhr des Tests. */
    private suspend fun purgeOffline(device: SyncHarness) {
        val bin = TrashManager(device.storage, PendingServerDeletions(device.context, nowMs = ::tick), folders(device), clock = ::tick)
        bin.moveToTrash(listOf(device.note()!!))
        bin.purge(listOf(device.note()!!))
    }

    private suspend fun assertGone() {
        assertEquals(emptyList<String?>(), serverCopies())
        listOf(phone, tablet).forEach {
            assertNull(it.note())
            assertTrue("offene Aufträge", queue(it).isEmpty())
        }
    }

    private fun purgeBeforeSeeingTheEdit(serverClockAheadMs: Long) = runTest {
        phone.dav.clockAheadMs = serverClockAheadMs
        everywhere()
        edit(tablet, "vom Tablet")
        sync(tablet)
        purgeOffline(phone)

        repeat(2) { sync(phone, tablet) }

        assertActive(FOLDER, "vom Tablet", shown = listOf(FOLDER))
        assertIdleSyncIsQuiet()
    }

    @Test fun `a permanent deletion spares an edit this device has not seen`() = purgeBeforeSeeingTheEdit(0)

    // Der Normalfall: Die Bearbeitung kam vor dem Löschen auf den Server. Dann hält nur der Löschvermerk den Download auf.
    @Test fun `it also spares an edit that reached the server before the deletion`() = purgeBeforeSeeingTheEdit(-100_000)

    // Der Auftrag für den alten Ordner kennt keine Fassung, und die Datei im Papierkorb ist die neuere.
    @Test fun `an unseen edit in a deleted folder is spared as well`() = runTest {
        everywhere()
        val before = trash(phone).moveToTrash(listOf(phone.note()!!), toRootFrom = setOf(FOLDER))
        folders(phone).deleteFolder(FOLDER)
        sync(phone)
        trash(phone).queueOldPathDeletions(before, setOf(FOLDER))
        phone.dav.putFile(path(FOLDER), filed.copy(content = "vom Tablet", syncStatus = SyncStatus.SYNCED).toJson())
        tick()
        phone.dav.putFile(path(null), phone.dav.text(path(null))!!)
        trash(phone).purge(listOf(phone.note()!!))

        repeat(2) { sync(phone) }

        assertEquals("vom Tablet", Note.fromJson(phone.dav.text(path(FOLDER)).orEmpty())?.content)
        assertEquals(SyncStatus.CONFLICT, phone.note()!!.syncStatus)
        assertEquals("vom Tablet", resolver(phone).fetchServerVersion(filed.id)!!.content)
    }

    @Test fun `a permanent deletion spares an unseen edit in the old folder`() = runTest {
        editArrivesDuringTheMove(tabletLast = true)
        purgeOffline(phone)

        repeat(2) { sync(phone, tablet) }

        assertActive(FOLDER, "vom Tablet", shown = listOf(FOLDER, OTHER))
    }

    // Die eigene Datei ist die neuere: Sie kommt zurück, die fremde bleibt, und der Nutzer entscheidet.
    @Test fun `nor is the unseen edit lost when the own file is the newer one`() = runTest {
        editArrivesDuringTheMove(tabletLast = true)
        purgeOffline(phone)
        tick()
        phone.dav.putFile(path(OTHER), phone.dav.text(path(OTHER))!!)

        repeat(2) { sync(phone) }

        assertEquals(listOf(FOLDER, OTHER), serverCopies())
        assertEquals(SyncStatus.CONFLICT, phone.note()!!.syncStatus)
        assertEquals("vom Tablet", resolver(phone).fetchServerVersion(filed.id)!!.content)
        assertTrue(resolver(phone).useServer(filed.id))
        repeat(2) { sync(phone, tablet) }
        assertActive(OTHER, "vom Tablet", shown = listOf(FOLDER, OTHER))
    }

    // Beim ersten Nachsehen fehlt das Netz, und der Download hat die Datei danach schon als Zweitkopie vermerkt.
    @Test fun `the edit in the old folder is offered even after a failed check`() = runTest {
        everywhere()
        edit(phone, "vom Telefon")
        mutations(phone).moveNotes(listOf(filed.id), OTHER)
        phone.dav.respond(path(FOLDER), 503, method = "DELETE")
        sync(phone)
        phone.dav.respondNormally(path(FOLDER))
        phone.dav.putFile(path(FOLDER), filed.copy(content = "vom Tablet", syncStatus = SyncStatus.SYNCED).toJson())
        tick()
        phone.dav.putFile(path(OTHER), phone.dav.text(path(OTHER))!!)
        phone.dav.respond(path(FOLDER), 503, method = "PROPFIND")
        sync(phone)
        assertEquals(SyncStatus.SYNCED, phone.note()!!.syncStatus)
        phone.dav.respondNormally(path(FOLDER))

        sync(phone)

        assertEquals(SyncStatus.CONFLICT, phone.note()!!.syncStatus)
        assertEquals("vom Tablet", resolver(phone).fetchServerVersion(filed.id)!!.content)
    }

    @Test fun `a permanent deletion waits while the unseen version cannot be read`() = runTest {
        everywhere()
        edit(tablet, "vom Tablet")
        sync(tablet)
        purgeOffline(phone)
        phone.dav.respond(path(FOLDER), 503, method = "GET")

        sync(phone)

        assertEquals(listOf(FOLDER), serverCopies())
        assertFalse(queue(phone).isEmpty())
        phone.dav.respondNormally(path(FOLDER))
        repeat(2) { sync(phone, tablet) }
        assertActive(FOLDER, "vom Tablet", shown = listOf(FOLDER))
    }

    /** Nur der erste GET der Datei scheitert: das Nachsehen vor dem Löschen, nicht mehr der Download kurz danach. */
    private fun failTheCheckOnce() {
        var gets = 0
        phone.dav.beforeRequest = { if (it == "GET ${path(FOLDER)}" && gets++ == 1) phone.dav.respondNormally(path(FOLDER)) }
        phone.dav.respond(path(FOLDER), 503, method = "GET")
    }

    @Test fun `an unchecked permanent deletion does not hit the edit once it was downloaded`() = runTest {
        everywhere()
        purgeOffline(phone)
        edit(tablet, "vom Tablet")
        sync(tablet)
        failTheCheckOnce()

        sync(phone)
        repeat(2) { sync(phone, tablet) }

        assertActive(FOLDER, "vom Tablet", shown = listOf(FOLDER))
    }

    @Test fun `an unchecked permanent deletion still removes a note without a new text`() = runTest {
        everywhere()
        purgeOffline(phone)
        mutations(tablet).setPinned(listOf(filed.id), true)
        sync(tablet)
        failTheCheckOnce()

        sync(phone)
        assertNull("wieder da, obwohl gelöscht", phone.note())
        repeat(2) { sync(phone, tablet) }

        assertEquals(emptyList<String?>(), serverCopies())
        assertNull(phone.note())
        assertTrue("offene Aufträge", queue(phone).isEmpty())
        // Das Anheften war jünger als die Löschung, dort landet sie deshalb im Papierkorb.
        assertTrue(tablet.note()!!.isTrashed)
    }

    @Test fun `a note restored from the server is not deleted by an order from before`() = runTest {
        everywhere()
        purgeOffline(phone)
        assertTrue(phone.service(UnconfinedTestDispatcher(testScheduler)).restoreFromServer(RestoreMode.MERGE).isSuccess)
        assertEquals("alt", phone.note()!!.content)

        repeat(2) { sync(phone, tablet) }

        assertActive(FOLDER, "alt", shown = listOf(FOLDER))
    }

    @Test fun `a permanent deletion still wins over a change without a new text`() = runTest {
        everywhere()
        mutations(tablet).setPinned(listOf(filed.id), true)
        sync(tablet)
        purgeOffline(phone)

        repeat(2) { sync(phone, tablet) }

        assertGone()
    }

    // Am alten Platz liegt noch die eigene Fassung von vor der Bearbeitung.
    @Test fun `a permanent deletion takes the own older version in the old folder along`() = runTest {
        everywhere()
        edit(phone, "vom Telefon")
        mutations(phone).moveNotes(listOf(filed.id), OTHER)
        phone.dav.respond(path(FOLDER), 503, method = "DELETE")
        sync(phone)
        phone.dav.respondNormally(path(FOLDER))
        purgeOffline(phone)

        repeat(2) { sync(phone, tablet) }

        assertGone()
    }

    // Der Sync läuft, solange „Rückgängig“ noch steht: Der alte Platz wird erst danach vorgemerkt, ohne bekannte Fassung.
    @Test fun `a note purged right after its folder does not come back`() = runTest {
        everywhere()
        val inside = listOf(phone.note()!!)
        val before = trash(phone).moveToTrash(inside, toRootFrom = setOf(FOLDER))
        folders(phone).deleteFolder(FOLDER)
        sync(phone)
        trash(phone).queueOldPathDeletions(before, setOf(FOLDER))
        PendingServerDeletions(phone.context, nowMs = ::tick).let {
            TrashManager(phone.storage, it, folders(phone), clock = ::tick).purge(listOf(phone.note()!!))
        }

        repeat(2) { sync(phone, tablet) }

        assertGone()
    }

    private fun purgeWhileEditedElsewhere(serverClockAheadMs: Long) = runTest {
        phone.dav.clockAheadMs = serverClockAheadMs
        everywhere()
        deleteFolder(phone)
        sync(phone)
        edit(tablet, "neu")
        sync(tablet)
        trash(phone).purge(listOf(phone.note()!!))

        repeat(2) { sync(phone, tablet) }

        assertEquals("neu", tablet.note()!!.content)
        assertNull(tablet.note()!!.trashedAt)
        assertEquals(listOf(FOLDER), serverCopies())
    }

    @Test fun `purging a note does not delete an edit made elsewhere since the last sync`() = purgeWhileEditedElsewhere(0)

    @Test fun `nor does it when the server clock is behind`() = purgeWhileEditedElsewhere(-100_000)

    @Test fun `a plain rename needs no extra download`() = runTest {
        everywhere()
        rename(phone)
        phone.dav.clearRequests()

        sync(phone)

        assertFalse(phone.dav.requests.any { it.startsWith("GET ") && it.endsWith("${filed.id}.json") })
    }

    // ── Markdown-Kopien ──────────────────────────────────────────────────────

    private fun markdownOn() = listOf(phone, tablet).forEach {
        it.prefs.edit().putBoolean(Constants.KEY_MARKDOWN_EXPORT, true).putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, true).apply()
    }

    private fun markdownCopies() =
        listOf(null, FOLDER, RENAMED, OTHER).filter { phone.dav.exists("/notes-md/${it?.let { f -> "$f/" }.orEmpty()}${filed.title}.md") }

    @Test fun `the markdown copy follows into the renamed folder`() = runTest {
        markdownOn()
        everywhere()
        edit(tablet, "neu")
        rename(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(RENAMED, "neu", shown = listOf(RENAMED))
        assertEquals(listOf(RENAMED), markdownCopies())
    }

    @Test fun `the markdown copy is there again when the note leaves the trash`() = runTest {
        markdownOn()
        everywhere()
        edit(tablet, "neu")
        deleteFolder(phone)
        sync(phone)

        repeat(2) { sync(tablet, phone) }

        assertActive(FOLDER, "neu", shown = listOf(FOLDER))
        assertEquals(listOf(FOLDER), markdownCopies())
    }

    @Test fun `a note moved on both devices keeps one markdown copy`() = runTest {
        markdownOn()
        everywhere()
        mutations(phone).moveNotes(listOf(filed.id), RENAMED)
        sync(phone)
        mutations(tablet).moveNotes(listOf(filed.id), OTHER)

        repeat(2) { sync(tablet, phone) }

        assertActive(OTHER, "alt", shown = listOf(RENAMED, FOLDER, OTHER))
        assertEquals(listOf(OTHER), markdownCopies())
    }

    @Test fun `cleaning up a copy takes its markdown file along`() = runTest {
        markdownOn()
        phone.dav.putFile("/notes-md/$RENAMED/${filed.title}.md", filed.toMarkdown())
        leftover(stale = RENAMED, current = FOLDER)

        assertEquals(listOf(FOLDER), serverCopies())
        assertFalse(RENAMED in markdownCopies())
    }

    // Im Ordner der Zweitkopie liegt unter demselben Titel die Markdown-Datei einer anderen Notiz.
    @Test fun `cleaning up a copy spares the markdown file of another note`() = runTest {
        markdownOn()
        val twin = Note(title = filed.title, content = "andere", deviceId = "test", folderName = RENAMED)
        phone.storage.saveNote(twin)
        leftover(stale = RENAMED, current = FOLDER)

        assertEquals(listOf(FOLDER), serverCopies())
        assertTrue(phone.dav.text("/notes-md/$RENAMED/${filed.title}.md")!!.contains("andere"))
        assertEquals("andere", tablet.note(twin)!!.content)
    }

    private companion object {
        const val FOLDER = "Ordner"
        const val RENAMED = "Neu"
        const val OTHER = "Zweiter"
        val IDLE_REQUESTS = listOf("GET /notes-e2ee/e2ee.json", "GET /notes/deletions.json", "PROPFIND /notes/")
    }
}
