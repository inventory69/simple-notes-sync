package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.TrashManager
import dev.dettmer.simplenotes.utils.Constants
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Reißt der Upload von `deletions.json` oder `folders.json` ab, liegt nur ihr Anfang auf dem Server (hacdias/webdav bis
 * v6.0.0). Bis v2.28.0-beta3 blieb eine solche Datei für immer kaputt, oder ein Gerät schrieb sie ohne die Einträge der
 * anderen neu. Die Regel gilt genauso in der Desktop-App. Was nie überschrieben wird, steht auch in
 * [WebDavSyncServiceSharedFileReadErrorTest].
 */
class CutOffListTest {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness
    private var dir = "/notes"

    private val anchor = note("Anker")
    private val first = note("Erste")
    private val second = note("Zweite")
    private val third = note("Dritte")
    private val dav get() = phone.dav
    private val deletions get() = "$dir/deletions.json"
    private val folders get() = "$dir/folders.json"

    @Before fun setUp() {
        phone = SyncHarness()
        tablet = SyncHarness().apply { useServerOf(phone) }
    }

    @After fun tearDown() {
        tablet.close()
        phone.close()
    }

    /** Eine Stunde alt, damit ein späteres Löschen sicher danach liegt. */
    private fun note(title: String) = (System.currentTimeMillis() - 3_600_000).let {
        Note(title = title, content = "x", deviceId = "test", createdAt = it, updatedAt = it)
    }

    private fun encryptBoth() {
        phone.encrypt()
        tablet.encrypt(markerOn = null)
        dir = "/notes-e2ee"
    }

    private suspend fun TestScope.sync(vararg devices: SyncHarness) = devices.forEach {
        it.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
        dav.offline = false
    }

    private suspend fun purge(device: SyncHarness, vararg notes: Note) {
        val trash = TrashManager(device.storage, PendingServerDeletions(device.context), FolderStore(device.context))
        trash.moveToTrash(notes.map { device.storage.loadNote(it.id)!! })
        trash.purge(notes.map { device.storage.loadNote(it.id)!! })
    }

    private suspend fun openOrders(device: SyncHarness) = PendingServerDeletions(device.context).getAll().size

    private fun list(path: String): String {
        val state = if (dir == "/notes") E2eeState.Plain else E2eeState.Unlocked(TEST_KEY)
        val context = if (path == folders) E2eeCrypto.FOLDERS else E2eeCrypto.DELETIONS
        return state.open(context, dav.bytes(path)!!).decodeToString()
    }

    /** Wirft, wenn die Liste nicht lesbar ist. */
    private fun ledger() = checkNotNull(DeletionTracker.fromJson(list(deletions))).deletedNotes.map { it.id }.toSet()

    /** Beide Geräte kennen alle Notizen, [first] ist überall endgültig gelöscht. */
    private suspend fun TestScope.start() {
        listOf(anchor, first, second, third).forEach { phone.storage.saveNote(it) }
        sync(phone, tablet)
        purge(tablet, first)
        sync(tablet, phone)
        assertEquals(setOf(first.id), ledger())
    }

    private fun cutInHalf(path: String) = dav.putFile(path, dav.bytes(path)!!.let { it.copyOf(it.size / 2) })

    // ── deletions.json ──────────────────────────────────────────────────────────────────────────────────────────

    private suspend fun TestScope.ownCutOffListIsCompleted() {
        start()
        purge(phone, second)
        dav.cutPut(deletions, keep = 60)
        sync(phone)
        assertEquals(1, openOrders(phone))

        sync(phone)
        assertEquals("Könnte noch ein laufender Upload sein", 60, dav.bytes(deletions)!!.size)
        sync(phone)

        assertEquals(setOf(first.id, second.id), ledger())
        assertEquals(0, openOrders(phone))
    }

    @Test fun `the own cut off list is completed`() = runTest { ownCutOffListIsCompleted() }

    @Test fun `the own cut off list is completed in an encrypted folder`() = runTest {
        encryptBoth()
        ownCutOffListIsCompleted()
    }

    private suspend fun TestScope.anotherDeviceCompletesTheList() {
        start()
        purge(phone, second)
        dav.cutPut(deletions, keep = 60)
        sync(phone)

        sync(tablet, tablet)
        assertEquals(setOf(first.id), ledger())
        sync(phone)
        assertEquals(setOf(first.id, second.id), ledger())
    }

    @Test fun `another device completes the list`() = runTest { anotherDeviceCompletesTheList() }

    @Test fun `another device completes the list in an encrypted folder`() = runTest {
        encryptBoth()
        anotherDeviceCompletesTheList()
    }

    @Test fun `an empty file counts as cut off`() = runTest {
        start()
        dav.putFile(deletions, "")

        sync(tablet, tablet)

        assertEquals(setOf(first.id), ledger())
    }

    @Test fun `a rest that still grows is left alone`() = runTest {
        start()
        val complete = dav.bytes(deletions)!!
        for (size in listOf(20, 40, 60)) {
            dav.putFile(deletions, complete.copyOf(size))
            sync(tablet)
            assertEquals(size, dav.bytes(deletions)!!.size)
        }
    }

    /** Der andere Upload wird zwischen dem Nachsehen und dem Ersetzen fertig. */
    @Test fun `a list completed in the meantime is not overwritten`() = runTest {
        start()
        // Mit einem Eintrag, den das Tablet noch nicht kennt.
        val complete = DeletionTracker.fromJson(dav.text(deletions)!!)!!.apply { addDeletion(third.id, "desktop") }.toJson()
        cutInHalf(deletions)
        sync(tablet)
        dav.beforeRequest = { if (it == "PUT $deletions") dav.putFile(deletions, complete) }

        sync(tablet)

        assertEquals(complete, dav.text(deletions))
    }

    @Test fun `without a listed size nothing proves a cut off list`() = runTest {
        start()
        cutInHalf(deletions)
        val rest = dav.bytes(deletions)
        dav.listedSize[deletions] = null

        sync(tablet, tablet, tablet)

        assertArrayEquals(rest, dav.bytes(deletions))
    }

    @Test fun `a cut off list of a newer format is never replaced`() = runTest {
        start()
        val newer = """{"version": 2,"deletedNotes":[{"id":"""
        dav.putFile(deletions, newer)

        sync(tablet, tablet, tablet)

        assertEquals(newer, dav.text(deletions))
    }

    /** Neueres Containerformat und Klartext im verschlüsselten Ordner, beide abgeschnitten. */
    @Test fun `in an encrypted folder only a container of this version counts as cut off`() = runTest {
        encryptBoth()
        start()
        for (foreign in listOf("SNC1".toByteArray() + ByteArray(40) { 2 }, """{"version": 1,"deletedNotes":[""".toByteArray())) {
            dav.putFile(deletions, foreign)
            sync(tablet, tablet, tablet)
            assertArrayEquals(foreign, dav.bytes(deletions))
        }
    }

    @Test fun `a device that never saw the list waits until every entry has expired`() = runTest {
        start()
        cutInHalf(deletions)
        val rest = dav.bytes(deletions)!!
        val newcomer = SyncHarness().apply { useServerOf(phone) }
        try {
            sync(newcomer, newcomer, newcomer)
            assertArrayEquals(rest, dav.bytes(deletions))

            dav.clockAheadMs = -Constants.TRASH_RETENTION_MS - 60_000
            dav.putFile(deletions, rest)
            sync(newcomer)
            assertEquals(emptySet<String>(), ledger())
        } finally {
            newcomer.close()
        }
    }

    /**
     * Das Handy las [first] und [second], sein PUT riss ab. Das Tablet kannte [second] nicht und schrieb die Liste ohne sie neu.
     * Das Handy ergänzt deshalb alles, was es kannte, nicht nur den eigenen Auftrag.
     */
    @Test fun `entries lost in a repair come back from the device that knew them`() = runTest {
        start()
        val before = dav.bytes(deletions)!!
        purge(tablet, second)
        sync(tablet, phone)
        purge(phone, third)
        dav.cutPut(deletions, keep = 60)
        sync(phone)
        dav.putFile(deletions, before)

        sync(phone)

        assertEquals(setOf(first.id, second.id, third.id), ledger())
    }

    /** Fehlt die Datei einer Notiz im Papierkorb, gilt sie nur hier als gelöscht. In der Liste tilgten andere Geräte sie ganz. */
    @Test fun `a note missing on the server does not get into the shared list`() = runTest {
        start()
        TrashManager(tablet.storage, PendingServerDeletions(tablet.context), FolderStore(tablet.context)).moveToTrash(listOf(second))
        sync(tablet)
        dav.deleteFile("$dir/${second.id}.json")
        sync(tablet)
        assertTrue(tablet.storage.isNoteDeleted(second.id))
        cutInHalf(deletions)

        sync(tablet, tablet)

        assertEquals(setOf(first.id), ledger())
    }

    /** Das Tablet hat vor dem Löschen bearbeitet, aber erst danach hochgeladen. Die Notiz lebt, ihr Eintrag wäre falsch. */
    @Test fun `a note uploaded again after its deletion gets no entry`() = runTest {
        start()
        tablet.storage.saveNote(
            tablet.storage.loadNote(second.id)!!.copy(
                content = "bearbeitet",
                updatedAt = System.currentTimeMillis() - 60_000,
                syncStatus = SyncStatus.PENDING
            )
        )
        purge(phone, second)
        dav.respond(deletions, 503, method = "PUT")
        sync(phone)
        assertFalse(dav.exists("$dir/${second.id}.json"))
        dav.respondNormally(deletions)
        // Änderungszeiten haben nur Sekunden, sonst läge der Upload nicht nach dem Löschen.
        dav.clockAheadMs = 5_000
        sync(tablet)
        assertTrue(dav.exists("$dir/${second.id}.json"))

        sync(phone)

        assertEquals(setOf(first.id), ledger())
        assertEquals(0, openOrders(phone))
        assertEquals("bearbeitet", phone.storage.loadNote(second.id)?.content)
    }

    /** Ohne Listing ist offen, ob die Notiz wieder lebt. Dann bleibt der Auftrag stehen. */
    @Test fun `without a listing an older deletion waits`() = runTest {
        start()
        purge(phone, second)
        dav.respond(deletions, 503, method = "PUT")
        sync(phone)
        dav.respondNormally(deletions)
        dav.respond("$dir/", 503, method = "PROPFIND")
        sync(phone)
        assertEquals(setOf(first.id), ledger())
        assertEquals(1, openOrders(phone))

        dav.respondNormally("$dir/")
        sync(phone)
        assertEquals(setOf(first.id, second.id), ledger())
        assertEquals(0, openOrders(phone))
    }

    @Test fun `an intact list costs an idle sync no extra request`() = runTest {
        start()
        sync(tablet)
        dav.clearRequests()

        sync(tablet)

        assertEquals(listOf("GET $deletions"), dav.requests.filter { "deletions.json" in it })
        assertTrue(dav.writes().isEmpty())
    }

    // ── folders.json ────────────────────────────────────────────────────────────────────────────────────────────

    private suspend fun TestScope.foldersComeBack() {
        phone.storage.saveNote(anchor)
        FolderStore(phone.context).addFolder("Arbeit")
        sync(phone, tablet)
        FolderStore(tablet.context).addFolder("Zuhause")
        dav.cutPut(folders, keep = 30)
        sync(tablet)
        assertEquals(30, dav.bytes(folders)!!.size)

        sync(phone)
        assertEquals("Könnte noch ein laufender Upload sein", 30, dav.bytes(folders)!!.size)
        sync(phone, tablet, phone)

        for (device in listOf(phone, tablet)) assertEquals(setOf("Arbeit", "Zuhause"), FolderStore(device.context).load().toSet())
        assertTrue("Zuhause" in list(folders) && "Arbeit" in list(folders))
    }

    @Test fun `a cut off folder list is replaced and completed by every device`() = runTest { foldersComeBack() }

    @Test fun `a cut off folder list is replaced and completed in an encrypted folder`() = runTest {
        encryptBoth()
        foldersComeBack()
    }

    /** „Vom Server entfernen“ trifft auf den Rest: Der Auftrag gilt erst mit dem Tombstone in der neuen Liste als erledigt. */
    @Test fun `removing a folder from the server survives a cut off list`() = runTest {
        phone.storage.saveNote(anchor)
        FolderStore(phone.context).addFolder("Arbeit")
        sync(phone, tablet)
        cutInHalf(folders)
        FolderStore(phone.context).setServerRemovalQueue(setOf("Arbeit"))

        sync(phone)
        assertEquals(setOf("Arbeit"), FolderStore(phone.context).getServerRemovalQueue())
        sync(phone)
        assertTrue(FolderStore(phone.context).getServerRemovalQueue().isEmpty())
        sync(tablet)

        assertFalse("Arbeit" in FolderStore(tablet.context).load())
    }

    /** Vollständiges JSON, aber keine Liste: Das kann ein neueres Format sein. */
    @Test fun `a folder file that is no list is not overwritten`() = runTest {
        phone.storage.saveNote(anchor)
        sync(phone)
        val newer = """{"version":2,"folders":[]}"""
        dav.putFile(folders, newer)
        FolderStore(phone.context).addFolder("Arbeit")

        sync(phone, phone, phone)

        assertEquals(newer, dav.text(folders))
    }

    // ── Der Nachweis selbst ─────────────────────────────────────────────────────────────────────────────────────

    @Test fun `every beginning of a list counts as cut off, the whole list does not`() {
        val json = """[{"name":"A \"[{\" ü","color":null},{"name":"B"}]""".toByteArray()
        val sealed = E2eeState.Unlocked(TEST_KEY).seal(E2eeCrypto.FOLDERS, json)
        for ((state, whole) in listOf(E2eeState.Plain to json, E2eeState.Unlocked(TEST_KEY) to sealed)) {
            for (size in whole.indices) assertTrue("$size", state.isCutOffJson(E2eeCrypto.FOLDERS, whole.copyOf(size)))
            assertFalse(state.isCutOffJson(E2eeCrypto.FOLDERS, whole))
        }
        // So schreibt der Desktop seine Löschliste.
        val desktop = "{\n  \"version\": 1,\n  \"deletedNotes\": [\n    {\n      \"id\": \"a\",\n      \"deletedAt\": 1\n    }\n  ]\n}"
        for (size in desktop.indices) {
            assertTrue("$size", E2eeState.Plain.isCutOffJson(E2eeCrypto.DELETIONS, desktop.take(size).toByteArray()))
        }
        assertFalse(E2eeState.Plain.isCutOffJson(E2eeCrypto.DELETIONS, desktop.toByteArray()))
        for (other in listOf("<html>[", "SNC1", "null")) {
            assertFalse(other, E2eeState.Plain.isCutOffJson(E2eeCrypto.FOLDERS, other.toByteArray()))
        }
        assertFalse(E2eeState.Locked.isCutOffJson(E2eeCrypto.FOLDERS, sealed.copyOf(20)))
    }
}
