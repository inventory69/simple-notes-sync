package dev.dettmer.simplenotes.sync

import android.os.StatFs
import android.webkit.MimeTypeMap
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NoteMutations
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * Bricht ein Upload ab, kann auf dem Server eine halbe Datei mit neuem ETag liegen bleiben. Das Gerät, das sie hinterlassen
 * hat, erkennt sie an den gesendeten Bytes ([SentUploads]) und lädt neu hoch. Alles, was es nicht sicher selbst geschickt
 * hat, bleibt ein Konflikt und wird nicht überschrieben.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(Parameterized::class)
class AbortedUploadTest(private val encrypted: Boolean) {
    private lateinit var phone: SyncHarness
    private lateinit var tablet: SyncHarness

    private val note = Note(title = "Einkauf", content = "alt ".repeat(200), deviceId = "phone", syncStatus = SyncStatus.PENDING)
    private val root get() = if (encrypted) "/notes-e2ee/" else "/notes/"
    private val path get() = "$root${note.id}.json"
    private var now = System.currentTimeMillis()

    @Before fun setUp() {
        phone = SyncHarness()
        tablet = SyncHarness().apply { useServerOf(phone) }
        if (encrypted) {
            phone.encrypt()
            tablet.encrypt(markerOn = null)
        }
        mockkStatic(MimeTypeMap::class)
        every { MimeTypeMap.getSingleton() } returns mockk { every { getMimeTypeFromExtension(any()) } returns "image/png" }
        mockkConstructor(StatFs::class)
        every { anyConstructed<StatFs>().availableBytes } returns Long.MAX_VALUE / 2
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

    private suspend fun TestScope.sync(device: SyncHarness): SyncResult {
        tick()
        return device.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
    }

    private suspend fun edit(device: SyncHarness, text: String) = device.storage.updateNote(note.id) {
        it.copy(content = text, updatedAt = tick(), syncStatus = SyncStatus.PENDING)
    }

    private suspend fun SyncHarness.text() = storage.loadNote(note.id)!!.content

    private suspend fun SyncHarness.status() = storage.loadNote(note.id)!!.syncStatus

    private fun serverText(at: String = path) = phone.dav.bytes(at)!!
        .let { if (encrypted) E2eeCrypto.open(TEST_KEY, E2eeCrypto.noteContext(note.id), it) else it }
        .let { Note.fromJson(it.decodeToString())!!.content }

    /** Beide Geräte haben die Notiz, das Handy ändert sie, und sein Upload bricht nach [keep] Bytes ab. */
    private suspend fun TestScope.abortedUpload(keep: Int, blip: Boolean = false): SyncResult {
        phone.storage.saveNote(note)
        sync(phone)
        sync(tablet)
        edit(phone, NEW)
        phone.dav.cutPut(path, keep, blip)
        return sync(phone).also { phone.dav.offline = false }
    }

    private suspend fun TestScope.assertHealed(text: String = NEW) {
        assertEquals(SyncStatus.SYNCED, phone.status())
        assertEquals(text, serverText())
        assertEquals(0, sync(tablet).conflictCount)
        assertEquals(text, tablet.text())
    }

    /** Nichts geschrieben, der Nutzer entscheidet, und „Meine behalten“ führt heraus. */
    private suspend fun TestScope.assertStaysConflict() {
        val before = phone.dav.bytes(path)!!
        val result = sync(phone)
        assertEquals(SyncStatus.CONFLICT, phone.status())
        assertEquals(1, result.conflictCount)
        assertArrayEquals(before, phone.dav.bytes(path))
        assertEquals(NEW, phone.text())

        assertTrue(SyncConflictResolver(phone.context, phone.storage).keepLocal(note.id))
        sync(phone)
        assertEquals(SyncStatus.SYNCED, phone.status())
        assertEquals(NEW, serverText())
    }

    // ── Eigener abgebrochener Upload: neu hochladen ──────────────────────────

    @Test fun `the rest of an own upload is replaced by the next sync`() = runTest {
        for (keep in listOf(0, 4, 20, 700)) {
            tearDown()
            setUp()
            abortedUpload(keep)
            assertEquals("Rest von $keep Bytes", keep, phone.dav.bytes(path)!!.size)
            assertEquals(SyncStatus.PENDING, phone.status())

            assertEquals(0, sync(phone).conflictCount)
            assertHealed()
        }
    }

    @Test fun `a retry within the same sync is no conflict`() = runTest {
        val result = abortedUpload(keep = 700, blip = true)
        assertEquals(0, result.conflictCount)
        assertHealed()
    }

    @Test fun `an upload that arrived without its response is no conflict`() = runTest {
        for (blip in listOf(false, true)) {
            tearDown()
            setUp()
            abortedUpload(keep = Int.MAX_VALUE, blip = blip)
            assertEquals(0, sync(phone).conflictCount)
            assertHealed()
        }
    }

    @Test fun `a note edited again after the abort goes up in its new version`() = runTest {
        abortedUpload(keep = 700)
        edit(phone, "noch neuer")
        sync(phone)
        assertHealed("noch neuer")
    }

    @Test fun `a second abort in a row heals as well`() = runTest {
        abortedUpload(keep = 700)
        edit(phone, "noch neuer ".repeat(50))
        phone.dav.cutPut(path, 90)
        sync(phone)
        phone.dav.offline = false
        assertEquals(90, phone.dav.bytes(path)!!.size)
        sync(phone)
        assertHealed("noch neuer ".repeat(50))
    }

    /** Solange offen ist, was dort liegt, kein neuer PUT: Er überschriebe den Beweis für den Rest. */
    @Test fun `a file that cannot be read right now is neither a conflict nor overwritten`() = runTest {
        abortedUpload(keep = 700)
        edit(phone, "noch neuer")
        val rest = phone.dav.bytes(path)!!
        phone.dav.respond(path, 503, method = "GET")

        assertEquals(1, sync(phone).uploadFailedCount)
        assertEquals(SyncStatus.PENDING, phone.status())
        assertArrayEquals(rest, phone.dav.bytes(path))

        phone.dav.respondNormally(path)
        sync(phone)
        assertHealed("noch neuer")
    }

    @Test fun `an upload aborted at the new place of a moved note is no conflict`() = runTest {
        assumeTrue(!encrypted)
        phone.storage.saveNote(note)
        sync(phone)
        FolderStore(phone.context).addFolder("Work")
        mutations().moveNotes(listOf(note.id), "Work")
        edit(phone, NEW)
        phone.dav.cutPut("/notes/Work/${note.id}.json", 700)
        sync(phone)
        phone.dav.offline = false

        assertEquals(0, sync(phone).conflictCount)
        assertEquals(NEW, serverText("/notes/Work/${note.id}.json"))
        assertFalse(phone.dav.exists(path))
    }

    @Test fun `a note moved after its upload aborted leaves nothing behind`() = runTest {
        assumeTrue(!encrypted)
        abortedUpload(keep = 700)
        FolderStore(phone.context).addFolder("Work")
        mutations().moveNotes(listOf(note.id), "Work")

        assertEquals(0, sync(phone).conflictCount)
        assertEquals(NEW, serverText("/notes/Work/${note.id}.json"))
        assertFalse(phone.dav.exists(path))
    }

    @Test fun `a note deleted for good after its upload aborted is deleted everywhere`() = runTest {
        // Sonst wäre der Server danach leer, und das Tablet löschte zum Schutz nichts.
        phone.storage.saveNote(Note(title = "Anker", content = "x", deviceId = "phone", syncStatus = SyncStatus.PENDING))
        abortedUpload(keep = 700)
        phone.storage.deleteNote(note.id)
        PendingServerDeletions(phone.context).add(listOf(PendingServerDeletions.PendingDeletion(note.id)))

        sync(phone)
        assertFalse(phone.dav.exists(path))
        assertTrue(PendingServerDeletions(phone.context).isEmpty())
        sync(tablet)
        assertNull(tablet.storage.loadNote(note.id))
    }

    private fun mutations() =
        NoteMutations(phone.storage, FolderStore(phone.context), PendingServerDeletions(phone.context), clock = ::tick)

    // ── Nicht überschreiben ──────────────────────────────────────────────────

    @Test fun `a readable version of another device stays a conflict`() = runTest {
        abortedUpload(keep = 700)
        val foreign = note.copy(content = "vom Tablet", updatedAt = tick(), syncStatus = SyncStatus.SYNCED).toJson().toByteArray()
        phone.dav.putFile(path, if (encrypted) E2eeCrypto.seal(TEST_KEY, E2eeCrypto.noteContext(note.id), foreign) else foreign)
        assertStaysConflict()
    }

    @Test fun `the rest of another device's upload stays a conflict`() = runTest {
        abortedUpload(keep = 700)
        val foreign = note.copy(content = "vom Tablet ".repeat(90), updatedAt = tick()).toJson().toByteArray()
        val sent = if (encrypted) E2eeCrypto.seal(TEST_KEY, E2eeCrypto.noteContext(note.id), foreign) else foreign
        phone.dav.putFile(path, sent.copyOf(700))
        assertStaysConflict()
    }

    /** Stammt der Rest von einer älteren App-Version, fehlt der Beweis. */
    @Test fun `without the sent bytes it stays a conflict`() = runTest {
        abortedUpload(keep = 700)
        phone.context.noBackupFilesDir.deleteRecursively()
        assertStaysConflict()
    }

    @Test fun `a file under another key stays a conflict`() = runTest {
        assumeTrue(encrypted)
        abortedUpload(keep = 700)
        val foreign = note.copy(content = "x").toJson().toByteArray()
        phone.dav.putFile(path, E2eeCrypto.seal(ByteArray(E2eeCrypto.KEY_BYTES) { 9 }, E2eeCrypto.noteContext(note.id), foreign))
        assertStaysConflict()
    }

    @Test fun `a file in a newer format stays a conflict`() = runTest {
        assumeTrue(encrypted)
        abortedUpload(keep = 700)
        phone.dav.putFile(path, "SNC1".toByteArray() + byteArrayOf(2) + ByteArray(400) { it.toByte() })
        assertStaysConflict()
    }

    /** Ein Proxy liefert von der heilen fremden Fassung nur den Anfang. Das Listing nennt die ganze Länge. */
    @Test fun `an incomplete download proves nothing`() = runTest {
        abortedUpload(keep = 20)
        phone.dav.listedSize[path] = 900
        assertStaysConflict()
    }

    @Test fun `without a listed size nothing is proven`() = runTest {
        abortedUpload(keep = 700)
        phone.dav.listedSize[path] = null
        assertStaysConflict()
    }

    /** Zwischen Nachsehen und PUT schreibt ein anderes Gerät: Das If-Match trägt den ETag des Rests. */
    @Test fun `a version that arrives after the check is not overwritten`() = runTest {
        abortedUpload(keep = 700)
        val json = note.copy(content = "vom Tablet", updatedAt = tick(), syncStatus = SyncStatus.SYNCED).toJson().toByteArray()
        val foreign = if (encrypted) E2eeCrypto.seal(TEST_KEY, E2eeCrypto.noteContext(note.id), json) else json
        phone.dav.beforeRequest = {
            if (it == "PUT $path") {
                phone.dav.beforeRequest = null
                phone.dav.putFile(path, foreign)
            }
        }
        sync(phone)
        assertEquals(SyncStatus.CONFLICT, phone.status())
        assertArrayEquals(foreign, phone.dav.bytes(path))
    }

    /** Eine Kopie des alten Texts machte aus der offenen Änderung des Handys wieder einen Konflikt. */
    @Test fun `a device without an open edit leaves the rest alone`() = runTest {
        abortedUpload(keep = 700)
        val rest = phone.dav.bytes(path)!!
        sync(tablet)
        assertArrayEquals(rest, phone.dav.bytes(path))
        assertEquals(note.content, tablet.text())
        assertEquals(SyncStatus.SYNCED, tablet.status())
    }

    @Test fun `a device with an open edit of its own does not write over the rest`() = runTest {
        abortedUpload(keep = 700)
        val rest = phone.dav.bytes(path)!!
        edit(tablet, "vom Tablet")
        sync(tablet)
        assertArrayEquals(rest, phone.dav.bytes(path))
        assertEquals(SyncStatus.CONFLICT, tablet.status())
        sync(phone)
        assertEquals(NEW, serverText())
    }

    // ── Bilder ───────────────────────────────────────────────────────────────

    private val image = ByteArray(5000) { (it * 31).toByte() }

    private fun assets(device: SyncHarness) = AssetStore(device.context, freeBytes = { Long.MAX_VALUE / 2 })

    private fun assetPath(name: String) = "${root.trimEnd('/')}-assets/$name"

    private suspend fun TestScope.abortedImage(keep: Int): String {
        phone.storage.saveNote(note)
        sync(phone)
        val name = assets(phone).saveAsset(image, "png")
        phone.storage.saveNote(Note(title = "Bild", content = "![](.assets/$name)", deviceId = "phone", syncStatus = SyncStatus.PENDING))
        phone.dav.cutPut(assetPath(name), keep)
        sync(phone)
        phone.dav.offline = false
        assertEquals(keep, phone.dav.bytes(assetPath(name))!!.size)
        return name
    }

    private fun serverImage(name: String) = phone.dav.bytes(assetPath(name))!!
        .let { if (encrypted) E2eeCrypto.open(TEST_KEY, E2eeCrypto.assetContext(name), it) else it }

    @Test fun `the rest of an image is uploaded again`() = runTest {
        for (keep in listOf(0, 4, 700, 4999)) {
            tearDown()
            setUp()
            val name = abortedImage(keep)
            assertEquals(0, sync(phone).assetFailedCount)
            assertArrayEquals("Rest von $keep Bytes", image, serverImage(name))
            sync(tablet)
            assertArrayEquals(image, assets(tablet).getAssetFile(name).readBytes())
        }
    }

    /** Verschlüsselt wäre eine Mischung aus zwei Uploads gleich groß wie ein heiles Bild und fiele nie mehr auf. */
    @Test fun `an image another device uploads after the check is not overwritten`() = runTest {
        val name = abortedImage(keep = 700)
        val foreign = if (encrypted) E2eeCrypto.seal(TEST_KEY, E2eeCrypto.assetContext(name), image) else image
        phone.dav.beforeRequest = {
            if (it == "PUT ${assetPath(name)}") {
                phone.dav.beforeRequest = null
                phone.dav.putFile(assetPath(name), foreign)
            }
        }
        sync(phone)
        assertArrayEquals(foreign, phone.dav.bytes(assetPath(name)))
        assertEquals(0, sync(phone).assetFailedCount)
        assertArrayEquals(foreign, phone.dav.bytes(assetPath(name)))
    }

    @Test fun `half an image is never stored`() = runTest {
        val name = abortedImage(keep = 700)
        phone.dav.respond(assetPath(name), 507, method = "PUT")
        sync(phone)

        assertEquals(1, sync(tablet).assetFailedCount)
        assertFalse(assets(tablet).getAssetFile(name).exists())

        phone.dav.respondNormally(assetPath(name))
        sync(phone)
        assertEquals(0, sync(tablet).assetFailedCount)
        assertArrayEquals(image, assets(tablet).getAssetFile(name).readBytes())
    }

    /** Bis v2.28.0 speicherte ein anderes Gerät das halbe Bild und hielt es für fertig. */
    @Test fun `half an image stored by an older version is replaced`() = runTest {
        val name = abortedImage(keep = 700)
        assets(tablet).saveAssetAs(image.copyOf(700), name)
        sync(phone)
        sync(tablet)
        assertArrayEquals(image, assets(tablet).getAssetFile(name).readBytes())
    }

    /** Das Tablet hat selbst nur ein halbes Bild, größer als der Rest auf dem Server. */
    @Test fun `a damaged local image is not uploaded`() = runTest {
        val name = abortedImage(keep = 400)
        assets(tablet).saveAssetAs(image.copyOf(700), name)
        tablet.storage.saveNote(Note(title = "Bild", content = "![](.assets/$name)", deviceId = "tablet", syncStatus = SyncStatus.PENDING))
        val rest = phone.dav.bytes(assetPath(name))!!
        sync(tablet)
        assertArrayEquals(rest, phone.dav.bytes(assetPath(name)))
    }

    @Test fun `an image in a newer format is not overwritten`() = runTest {
        assumeTrue(encrypted)
        val name = abortedImage(keep = 700)
        val newer = "SNC1".toByteArray() + byteArrayOf(2) + ByteArray(400)
        phone.dav.putFile(assetPath(name), newer)
        sync(phone)
        assertArrayEquals(newer, phone.dav.bytes(assetPath(name)))
    }

    /** Kürzer als das eigene, aber kein Anfang davon. */
    @Test fun `a different file under the name of an image is not overwritten`() = runTest {
        assumeTrue(!encrypted)
        val name = abortedImage(keep = 700)
        phone.dav.putFile(assetPath(name), ByteArray(700) { 1 })
        sync(phone)
        assertArrayEquals(ByteArray(700) { 1 }, phone.dav.bytes(assetPath(name)))
    }

    @Test fun `intact images cost no request`() = runTest {
        val name = abortedImage(keep = 700)
        sync(phone)
        sync(phone)
        phone.dav.clearRequests()
        sync(phone)
        assertTrue(phone.dav.requests.none { it.endsWith(name) })
        assertNull(phone.dav.writes().firstOrNull())
    }

    companion object {
        private val NEW = "neu ".repeat(300)

        @JvmStatic
        @Parameterized.Parameters(name = "encrypted={0}")
        fun modes() = listOf(false, true)
    }
}
