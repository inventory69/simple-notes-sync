package dev.dettmer.simplenotes.sync

import com.google.gson.JsonParser
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NoteMutations
import dev.dettmer.simplenotes.storage.TrashManager
import dev.dettmer.simplenotes.utils.Constants
import kotlinx.coroutines.runBlocking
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
 * E2EE-Slice 3: ganze Sync-Zyklen im flachen Layout `<sf>-e2ee/`. Alter und neuer Pfad einer verschobenen Notiz sind
 * dort dieselbe Datei (Gefahr 5), der Ordner steht nur im Body.
 *
 * Seit Slice 4 verschlüsselt: Beide Geräte haben den Schlüssel ([SyncHarness.encrypt]), der Server sieht nur `SNC1`.
 */
class WebDavSyncServiceE2eeLayoutTest {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness

    private val loose = Note(title = "Lose", content = "x", deviceId = "test")
    private val filed = Note(title = "Abgelegt", content = "x", deviceId = "test", folderName = WORK)

    @Before fun setUp() {
        phone = SyncHarness().apply { encrypt() }
        tablet = SyncHarness().apply {
            useServerOf(phone)
            encrypt(markerOn = null)
        }
    }

    @After fun tearDown() {
        tablet.close()
        phone.close()
    }

    /** Zurück ins Klartext-Layout: kein Marker, kein Schlüssel, kein Flag. */
    private fun plain() {
        phone.dav.deleteFile("/notes-e2ee/e2ee.json")
        listOf(phone, tablet).forEach {
            it.prefs.edit().remove(Constants.KEY_E2EE_LAYOUT_MARKER).apply()
            E2eeKeyStore(it.context).clear()
        }
    }

    private suspend fun TestScope.sync(vararg devices: SyncHarness) = devices.forEach {
        assertTrue(it.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null).isSuccess)
    }

    private fun folders(device: SyncHarness) = FolderStore(device.context)

    private fun mutations(device: SyncHarness) =
        NoteMutations(device.storage, folders(device), PendingServerDeletions(device.context))

    /** Notiz-Dateien auf dem Server, egal wo. Im flachen Layout liegt jede genau einmal in der Wurzel. */
    private fun serverFiles(note: Note) =
        listOf("/notes-e2ee/", "/notes-e2ee/$WORK/", "/notes-e2ee/$JOB/", "/notes-e2ee/$PRIVATE/", "/notes/", "/notes/$WORK/")
            .filter { phone.dav.exists("$it${note.id}.json") }

    private fun assertOnServerOnce(note: Note) = assertEquals(listOf("/notes-e2ee/"), serverFiles(note))

    private suspend fun assertFolder(device: SyncHarness, note: Note, folder: String?) {
        val local = device.storage.loadNote(note.id)!!
        assertEquals(folder, local.folderName)
        assertNull("im Papierkorb", local.trashedAt)
        assertEquals(SyncStatus.SYNCED, local.syncStatus)
    }

    private suspend fun TestScope.everywhere() {
        folders(phone).addFolder(WORK)
        phone.storage.saveNote(loose)
        phone.storage.saveNote(filed)
        sync(phone, tablet)
        assertFolder(tablet, filed, WORK)
        assertFolder(tablet, loose, null)
    }

    @Test fun `notes of every folder land flat, without markdown and without folder directories`() = runTest {
        phone.prefs.edit()
            .putBoolean(Constants.KEY_MARKDOWN_EXPORT, true)
            .putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, true)
            .apply()

        everywhere()

        assertOnServerOnce(loose)
        assertOnServerOnce(filed)
        assertFalse(phone.dav.exists("/notes-e2ee/$WORK/"))
        assertTrue(phone.dav.exists("/notes-e2ee/folders.json"))
        assertEquals(listOf(WORK), folders(tablet).load())
        assertEquals(emptyList<String>(), phone.dav.requests.filter { "-md" in it || "/notes/" in it })
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it.startsWith("DELETE") })
        // Kein MKCOL je Notizordner, der träfe im flachen Layout wieder die Wurzel. Den Ordner selbst gibt es schon, der
        // Marker liegt darin.
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it.startsWith("MKCOL") })
    }

    // Die Ordner-URL wäre im flachen Layout die Wurzel `<sf>-e2ee/`. Stehen bliebe sie nur, weil dort noch etwas liegt.
    @Test fun `cleaning up a folder directory sends nothing in the flat layout`() = runTest {
        everywhere()
        phone.dav.clearRequests()

        assertTrue(phone.service(UnconfinedTestDispatcher(testScheduler)).deleteServerFolderIfEmpty(WORK))

        assertEquals(emptyList<String>(), phone.dav.requests)
    }

    // Flach hat jede Notiz nur einen Platz. Fehlt ihre Datei, ist sie nicht umgezogen, und die Suche kostete ein Listing.
    @Test fun `a note missing on the server is uploaded without searching other folders`() = runTest {
        everywhere()
        phone.dav.deleteFile("/notes-e2ee/${loose.id}.json")
        phone.storage.updateNote(loose.id) { it.copy(content = "y", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        phone.dav.clearRequests()

        sync(phone)

        assertOnServerOnce(loose)
        assertEquals(listOf("PROPFIND /notes-e2ee/", "PROPFIND /notes-e2ee/"), phone.dav.requests.filter { it.startsWith("PROPFIND") })
    }

    /** Ein PROPFIND für alle Ordner vor dem Upload, eines für den Download danach. */
    @Test fun `editing notes in two folders lists the server once before the upload`() = runTest {
        everywhere()
        listOf(loose, filed).forEach { note ->
            phone.storage.updateNote(note.id) { it.copy(content = "y", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        }
        phone.dav.clearRequests()

        sync(phone)

        assertEquals(listOf("PROPFIND /notes-e2ee/", "PROPFIND /notes-e2ee/"), phone.dav.requests.filter { it.startsWith("PROPFIND") })
    }

    // Der Snapshot muss die Notiz im Ordner unter der Wurzel finden, sonst gäbe es kein Urteil und der Upload überschriebe.
    @Test fun `the conflict guard still holds for a note in a folder`() = runTest {
        everywhere()
        tablet.storage.updateNote(filed.id) { it.copy(content = "Tablet", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        sync(tablet)
        phone.storage.updateNote(filed.id) { it.copy(content = "Phone", updatedAt = it.updatedAt + 2, syncStatus = SyncStatus.PENDING) }

        sync(phone)

        assertEquals(SyncStatus.CONFLICT, phone.storage.loadNote(filed.id)!!.syncStatus)
        assertTrue(phone.serverNote(filed.id).orEmpty().contains("Tablet"))
    }

    // Slice 4: Flach ändern Verschieben und Bearbeiten dieselbe Datei. Der Text der einen Seite und der Ordner der
    // anderen kommen zusammen, wie im Klartext-Layout seit v2.26.0, statt eines Konflikts.
    @Test fun `moving on one device and editing on the other merges instead of a conflict`() = runTest {
        everywhere()
        folders(tablet).addFolder(JOB)
        mutations(tablet).moveNotes(listOf(filed.id), JOB)
        sync(tablet)
        phone.storage.updateNote(filed.id) { it.copy(content = "Phone", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }

        sync(phone, tablet)

        for (device in listOf(phone, tablet)) {
            assertFolder(device, filed, JOB)
            assertEquals("Phone", device.storage.loadNote(filed.id)!!.content)
        }
        assertOnServerOnce(filed)
    }

    /** Beide Seiten ändern den Text, das Telefon verschiebt dazu. Alt und neu sind dieselbe Datei, aufzuräumen gibt es nichts. */
    private fun movedAndEditedOnBoth(tabletLast: Boolean) = runTest {
        suspend fun edit(device: SyncHarness, text: String, at: Long) = device.storage.updateNote(filed.id) {
            it.copy(content = text, updatedAt = at, contentUpdatedAt = at, syncStatus = SyncStatus.PENDING)
        }
        everywhere()
        val base = filed.updatedAt
        NoteMutations(phone.storage, folders(phone), PendingServerDeletions(phone.context), clock = { base + 1 })
            .moveNotes(listOf(filed.id), JOB)
        edit(phone, "Phone", base + 2)
        edit(tablet, "Tablet", if (tabletLast) base + 3 else base + 1)

        sync(phone)
        repeat(2) { sync(tablet, phone) }

        assertOnServerOnce(filed)
        assertTrue(phone.serverNote(filed.id).orEmpty().contains("Phone"))
        assertEquals(SyncStatus.CONFLICT, tablet.storage.loadNote(filed.id)!!.syncStatus)
        assertEquals("Tablet", tablet.storage.loadNote(filed.id)!!.content)

        val resolver = SyncConflictResolver(tablet.context, tablet.storage, UnconfinedTestDispatcher(testScheduler))
        assertEquals("Phone", resolver.fetchServerVersion(filed.id)!!.content)
        assertTrue(resolver.keepLocal(filed.id))
        repeat(2) { sync(tablet, phone) }
        for (device in listOf(phone, tablet)) {
            assertFolder(device, filed, JOB)
            assertEquals("Tablet", device.storage.loadNote(filed.id)!!.content)
        }
        assertOnServerOnce(filed)
    }

    @Test fun `the later edit of a note moved elsewhere is not lost`() = movedAndEditedOnBoth(tabletLast = true)

    @Test fun `the earlier edit of a note moved elsewhere is not lost`() = movedAndEditedOnBoth(tabletLast = false)

    @Test fun `a permanent deletion spares an edit this device has not seen`() = runTest {
        everywhere()
        val at = filed.updatedAt + 1
        tablet.storage.updateNote(filed.id) {
            it.copy(content = "Tablet", updatedAt = at, contentUpdatedAt = at, syncStatus = SyncStatus.PENDING)
        }
        sync(tablet)
        val queue = PendingServerDeletions(phone.context, nowMs = { at + 1 })
        TrashManager(phone.storage, queue, folders(phone)).purge(listOf(phone.storage.loadNote(filed.id)!!))

        repeat(2) { sync(phone, tablet) }

        for (device in listOf(phone, tablet)) assertEquals("Tablet", device.storage.loadNote(filed.id)!!.content)
        assertOnServerOnce(filed)
        assertTrue(queue.isEmpty())
    }

    private fun ledger(path: String): List<String> = phone.dav.bytes(path)!!.let { bytes ->
        val json = if ("-e2ee" in path) E2eeCrypto.open(TEST_KEY, E2eeCrypto.DELETIONS, bytes) else bytes
        DeletionSyncManager.parseLedger(JsonParser.parseString(json.decodeToString())).deletedNotes.map { it.id }
    }

    /** Auf dem Tablet geändert, danach auf dem Phone endgültig gelöscht. Die Änderung kommt erst nach der Löschung an. */
    private suspend fun TestScope.editedHerePurgedThere(folder: String) {
        val hourAgo = System.currentTimeMillis() - 3_600_000
        val edited = Note(title = "Geändert", content = "x", deviceId = "test", updatedAt = hourAgo)
        val gone = Note(title = "Weg", content = "x", deviceId = "test", updatedAt = hourAgo)
        listOf(edited, gone, loose).forEach { phone.storage.saveNote(it) }
        sync(phone, tablet)
        tablet.storage.updateNote(edited.id) { it.copy(content = "Tablet", updatedAt = hourAgo + 1, syncStatus = SyncStatus.PENDING) }
        val queue = PendingServerDeletions(phone.context, nowMs = { hourAgo + 60_000 })
        TrashManager(phone.storage, queue, folders(phone)).purge(listOf(edited, gone).map { phone.storage.loadNote(it.id)!! })
        sync(phone)
        assertEquals(setOf(edited.id, gone.id), ledger("$folder/deletions.json").toSet())

        // Die Serverzeit kennt nur Sekunden, ohne Abstand fiele der Upload in dieselbe wie die Löschung.
        phone.dav.clockAheadMs = 2_000
        sync(tablet)

        assertEquals(listOf(gone.id), ledger("$folder/deletions.json"))
        sync(phone)
        assertEquals("Tablet", phone.storage.loadNote(edited.id)!!.content)
        assertNull(tablet.storage.loadNote(gone.id))
        phone.dav.clearRequests()
        sync(tablet, phone)
        assertEquals(emptyList<String>(), phone.dav.writes())

        // Fehlt die Datei irgendwann doch, ist das keine endgültige Löschung mehr.
        phone.dav.deleteFile("$folder/${edited.id}.json")
        sync(tablet, phone)
        for (device in listOf(phone, tablet)) assertTrue(device.storage.loadNote(edited.id)!!.isTrashed)
    }

    @Test fun `a note edited here leaves the deletion list of another device`() = runTest { editedHerePurgedThere("/notes-e2ee") }

    @Test fun `the plain layout clears that entry the same way`() = runTest {
        plain()
        editedHerePurgedThere("/notes")
    }

    /** Hochgeladen und noch im selben Lauf endgültig gelöscht: Der Eintrag ist frisch und muss bleiben. */
    @Test fun `a note purged during its own upload stays on the deletion list`() = runTest {
        everywhere()
        val trash = TrashManager(phone.storage, PendingServerDeletions(phone.context), folders(phone))
        phone.storage.updateNote(loose.id) { it.copy(content = "Phone", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        phone.dav.afterWrite = {
            if (it == "PUT /notes-e2ee/${loose.id}.json") runBlocking { trash.purge(listOf(phone.storage.loadNote(loose.id)!!)) }
        }

        repeat(2) { sync(phone) }

        phone.dav.afterWrite = null
        assertNull(phone.storage.loadNote(loose.id))
        assertEquals(listOf(loose.id), ledger("/notes-e2ee/deletions.json"))
    }

    /** Scheitert der Abgleich einmal, bleibt der Verschiebe-Eintrag, sonst gewänne im nächsten Lauf der alte Ordner. */
    @Test fun `a move survives a failed first reconcile`() = runTest {
        everywhere()
        folders(tablet).addFolder(JOB)
        mutations(tablet).moveNotes(listOf(filed.id), JOB)
        phone.storage.updateNote(filed.id) { it.copy(content = "Phone", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        sync(phone)

        phone.dav.respond("/notes-e2ee/${filed.id}.json", 503, method = "GET")
        sync(tablet)
        phone.dav.respondNormally("/notes-e2ee/${filed.id}.json")
        sync(tablet, phone)

        for (device in listOf(phone, tablet)) {
            assertFolder(device, filed, JOB)
            assertEquals("Phone", device.storage.loadNote(filed.id)!!.content)
        }
    }

    /** Alles, was im E2EE-Ordner liegt, ist ein Container. Der alte Klartext bleibt, wo er war. */
    @Test fun `the server sees only encrypted notes, folders and deletions`() = runTest {
        everywhere()
        val trash = TrashManager(phone.storage, PendingServerDeletions(phone.context), folders(phone))
        trash.moveToTrash(listOf(loose))
        trash.purge(listOf(phone.storage.loadNote(loose.id)!!))
        sync(phone)

        val files = listOf("/notes-e2ee/${filed.id}.json", "/notes-e2ee/folders.json", "/notes-e2ee/deletions.json")
        for (path in files) {
            val bytes = phone.dav.bytes(path)!!
            assertEquals(path, "SNC1", bytes.copyOf(4).decodeToString())
            assertFalse(path, bytes.decodeToString().contains(WORK))
        }
        assertTrue(phone.serverNote(filed.id)!!.contains("Abgelegt"))
    }

    /** Die Migration (4B) über den Service: Marker zuerst, danach liegt alles verschlüsselt, ein Gerät ohne Schlüssel hält an. */
    @Test fun `the migration uploads every note encrypted`() = runTest {
        plain()
        phone.dav.deleteFile("/notes-e2ee/")
        phone.dav.deleteFile("/notes-e2ee-assets/")
        phone.enableMigration()
        folders(phone).addFolder(WORK)
        phone.storage.saveNote(loose)
        phone.storage.saveNote(filed)
        sync(phone)
        assertEquals(listOf("/notes/$WORK/"), serverFiles(filed))
        phone.dav.clearRequests()

        val status = phone.service(UnconfinedTestDispatcher(testScheduler)).startMigration("test passphrase", RecoveryCode.generate())

        assertEquals(MigrationStop.FINISHED, status.reason)
        assertEquals("PUT /notes-e2ee/e2ee.json", phone.dav.writes().first { it.startsWith("PUT") })
        listOf(loose, filed).forEach { note ->
            assertEquals(1, phone.dav.requests.count { it == "PUT /notes-e2ee/${note.id}.json" })
            assertEquals("SNC1", phone.dav.bytes("/notes-e2ee/${note.id}.json")!!.copyOf(4).decodeToString())
            assertFolder(phone, note, note.folderName)
        }
        phone.dav.clearRequests()
        sync(phone)
        assertEquals(emptyList<String>(), phone.dav.writes())
        // Ein Gerät ohne Schlüssel hält an und schreibt nichts
        val result = tablet.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
        assertTrue(result.e2eeBlocked)
        assertEquals(emptyList<String>(), phone.dav.writes())
    }

    @Test fun `an idle sync costs the same requests as in the plain layout`() = runTest {
        everywhere()
        phone.dav.clearRequests()

        sync(phone)

        assertEquals(
            listOf("GET /notes-e2ee/e2ee.json", "GET /notes-e2ee/deletions.json", "PROPFIND /notes-e2ee/", "GET /notes-e2ee/folders.json"),
            phone.dav.requests
        )
    }

    // Gefahr 5: Step 4.5 löschte den "alten" Pfad, der im flachen Layout die eben hochgeladene Datei ist.
    @Test fun `moving a note keeps it on the server`() = runTest {
        everywhere()

        mutations(phone).moveNotes(listOf(loose.id), WORK)
        sync(phone, tablet, phone)

        assertOnServerOnce(loose)
        assertFolder(phone, loose, WORK)
        assertFolder(tablet, loose, WORK)
    }

    @Test fun `renaming a folder keeps its notes on the server`() = runTest {
        everywhere()

        mutations(phone).renameFolder(WORK, JOB, localOnly = false)
        sync(phone, tablet, phone)

        assertOnServerOnce(filed)
        assertFolder(phone, filed, JOB)
        assertFolder(tablet, filed, JOB)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it.startsWith("DELETE") })
    }

    /** Wie MainFolders.deleteFolders mit „Notizen behalten“, danach restoreFolders. */
    @Test fun `deleting a folder and undoing it keeps its notes on the server`() = runTest {
        everywhere()

        mutations(phone).moveNotes(listOf(filed.id), target = null)
        folders(phone).deleteFolder(WORK)
        sync(phone, tablet)
        assertOnServerOnce(filed)
        assertFolder(tablet, filed, null)

        mutations(phone).moveBack(listOf(filed), localOnlyFolders = emptySet())
        folders(phone).addFolder(WORK)
        sync(phone, tablet, phone)

        assertOnServerOnce(filed)
        assertFolder(phone, filed, WORK)
        assertFolder(tablet, filed, WORK)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it == "DELETE /notes-e2ee/" })
    }

    @Test fun `a note moved into a local-only folder and back is on the server once`() = runTest {
        everywhere()
        folders(phone).addFolder(PRIVATE)
        folders(phone).setLocalOnly(PRIVATE, true)

        mutations(phone).moveNotes(listOf(loose.id), PRIVATE, targetLocalOnly = true)
        sync(phone, tablet)
        assertEquals(emptyList<String>(), serverFiles(loose))

        // Sekundenauflösung von getlastmodified: sonst gälte die Rückkehr als älter als die Löschung.
        phone.dav.clockAheadMs = 2_000
        mutations(phone).moveNotes(listOf(loose.id), target = null)
        sync(phone, tablet, phone)

        assertOnServerOnce(loose)
        assertFolder(phone, loose, null)
        assertFolder(tablet, loose, null)
    }

    // Im Klartext fällt das Verzeichnis eines nur-lokalen Ordners beim Listing weg, flach steht er erst im Body.
    @Test fun `a note in a folder that is local-only here is not downloaded`() = runTest {
        folders(phone).addFolder(PRIVATE)
        folders(phone).setLocalOnly(PRIVATE, true)
        val theirs = Note(title = "Fremd", content = "x", deviceId = "test", folderName = PRIVATE)
        folders(tablet).addFolder(PRIVATE)
        tablet.storage.saveNote(theirs)
        sync(tablet, phone)

        assertOnServerOnce(theirs)
        assertNull(phone.storage.loadNote(theirs.id))
    }

    // Flach steht der Ordner nur im Body. Ohne gemerkten ETag kostete so eine Notiz jeden Sync ein GET.
    @Test fun `a note in a local-only folder is fetched again only when it changes or the folder syncs`() = runTest {
        folders(phone).addFolder(PRIVATE)
        folders(phone).setLocalOnly(PRIVATE, true)
        val theirs = Note(title = "Fremd", content = "x", deviceId = "test", folderName = PRIVATE)
        val moving = Note(title = "Wandert", content = "x", deviceId = "test", folderName = PRIVATE)
        folders(tablet).addFolder(PRIVATE)
        tablet.storage.saveNote(theirs)
        tablet.storage.saveNote(moving)
        sync(tablet, phone)
        phone.dav.clearRequests()

        sync(phone)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { theirs.id in it || moving.id in it })

        tablet.dav.clockAheadMs = 2_000
        mutations(tablet).moveNotes(listOf(moving.id), target = null)
        sync(tablet, phone)
        assertFolder(phone, moving, null)
        assertNull(phone.storage.loadNote(theirs.id))

        folders(phone).setLocalOnly(PRIVATE, false)
        sync(phone)
        assertFolder(phone, theirs, PRIVATE)
    }

    /** Die Kopie hier verhält sich wie im Klartext-Layout: Sie geht in den Papierkorb und kommt mit dem Ordner zurück. */
    private suspend fun TestScope.movedIntoFolderThatIsLocalOnlyHere() {
        everywhere()
        folders(phone).addFolder(PRIVATE, dirty = false)
        folders(phone).setLocalOnly(PRIVATE, true)
        folders(tablet).addFolder(PRIVATE)
        mutations(tablet).moveNotes(listOf(loose.id), PRIVATE)
        sync(tablet, phone)
        phone.dav.clearRequests()

        sync(phone)

        assertEquals(SyncStatus.DELETED_ON_SERVER, phone.storage.loadNote(loose.id)!!.syncStatus)
        assertNotNull(phone.storage.loadNote(loose.id)!!.trashedAt)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { loose.id in it })
        assertFolder(phone, filed, WORK)
        assertFolder(tablet, loose, PRIVATE)

        folders(phone).setLocalOnly(PRIVATE, false)
        sync(phone)
        assertFolder(phone, loose, PRIVATE)
    }

    @Test fun `a note moved into a folder that is local-only here leaves this device`() = runTest {
        movedIntoFolderThatIsLocalOnlyHere()
        assertOnServerOnce(loose)
    }

    @Test fun `the plain layout treats that move the same way`() = runTest {
        plain()
        movedIntoFolderThatIsLocalOnlyHere()
    }

    // Im Klartext bestimmt der Pfad den Ordner, flach der Body. Mit dem alten Ordner lüde der nächste Sync noch einmal hoch.
    // Beide Seiten verschieben und ändern den Text, sonst führt der Sync zusammen (siehe oben).
    @Test fun `using the server version takes its folder too`() = runTest {
        everywhere()
        folders(tablet).addFolder(JOB)
        mutations(tablet).moveNotes(listOf(filed.id), JOB)
        tablet.storage.updateNote(filed.id) { it.copy(content = "Tablet", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        sync(tablet)
        mutations(phone).moveNotes(listOf(filed.id), target = null)
        phone.storage.updateNote(filed.id) { it.copy(content = "Phone", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        sync(phone)
        assertEquals(SyncStatus.CONFLICT, phone.storage.loadNote(filed.id)!!.syncStatus)
        phone.dav.clearRequests()

        assertTrue(SyncConflictResolver(phone.context, phone.storage, UnconfinedTestDispatcher(testScheduler)).useServer(filed.id))

        assertFolder(phone, filed, JOB)
        sync(phone)
        assertFolder(phone, filed, JOB)
        assertEquals(emptyList<String>(), phone.dav.requests.filter { it == "PUT /notes-e2ee/${filed.id}.json" })
    }

    private companion object {
        const val WORK = "work"
        const val JOB = "job"
        const val PRIVATE = "privat"
    }
}
