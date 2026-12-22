package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import io.mockk.every
import io.mockk.mockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Nur von Hand gegen eine echte Nextcloud, nie in CI: Ohne `SNS_NC_URL`, `SNS_NC_USER` und `SNS_NC_PASS`
 * wird er übersprungen. Jeder Test arbeitet in einem neuen Wegwerf-Ordner und räumt ihn am Ende ab.
 *
 * ```
 * SNS_NC_URL=http://192.168.0.6:8100/remote.php/dav/files/<user>/ SNS_NC_USER=… SNS_NC_PASS=… \
 *   ./gradlew --no-daemon testFdroidDebugUnitTest --tests '*NextcloudLiveTest'
 * ```
 */
class NextcloudLiveTest {
    private val url: String? = System.getenv("SNS_NC_URL")?.trimEnd('/')?.plus("/")
    private val folder = "e2ee-live-${System.currentTimeMillis()}"
    private lateinit var h: SyncHarness

    @Before fun setup() {
        assumeTrue("SNS_NC_URL not set", url != null)
        h = SyncHarness()
        h.enableMigration()
        every { CredentialStore.getUsername(any()) } returns System.getenv("SNS_NC_USER")
        every { CredentialStore.getPassword(any()) } returns System.getenv("SNS_NC_PASS")
        h.prefs.edit().putString(Constants.KEY_SERVER_URL, url).putString(Constants.KEY_SYNC_FOLDER_NAME, folder).apply()
    }

    @After fun close() {
        if (!::h.isInitialized) return
        try {
            // Ein zweiter SyncHarness hebt beim Schließen alle Mocks auf. Ohne Zugangsdaten gäbe es keinen Client, und der
            // Ordner bliebe still auf dem Server liegen.
            mockkObject(CredentialStore)
            every { CredentialStore.getUsername(any()) } returns System.getenv("SNS_NC_USER")
            every { CredentialStore.getPassword(any()) } returns System.getenv("SNS_NC_PASS")
            val dav = checkNotNull(h.service(Dispatchers.IO).getOrCreateWebDavClient())
            for (dir in listOf("", "-md", "-assets", "-e2ee", "-e2ee-assets")) dav.deleteIfPresent("$url$folder$dir/")
        } finally {
            h.close()
        }
    }

    private fun WebDavClient.deleteIfPresent(target: String) {
        try {
            delete(target)
        } catch (e: WebDavException) {
            if (!e.isWebDavNotFound()) throw e
        }
    }

    private fun note(title: String, folderName: String? = null, updatedAt: Long = System.currentTimeMillis()) =
        Note(title = title, content = "live test", deviceId = "live", folderName = folderName, updatedAt = updatedAt)

    private fun WebDavClient.text(target: String) = get(target).use { it.readBytes() }

    /**
     * Normale Runde (PUT 201/204, DELETE 204), Fremddateien, Uhr eines anderen Geräts, dann 4B bis DONE, 4C (zweites Gerät
     * tritt bei, beide haben geändert) und 4D (aus, Klartext wieder aktuell).
     */
    @Test fun syncMigrateJoinAndTurnOff() = runBlocking {
        val service = h.service(Dispatchers.IO)
        val root = "$url$folder/"
        val e2ee = "$url$folder-e2ee/"
        val skewed = note("skewed", updatedAt = System.currentTimeMillis() + 3_600_000)
        val kept = note("kept", folderName = "work")
        FolderStore(h.context).addFolder("work")
        h.storage.saveNote(skewed)
        h.storage.saveNote(kept)
        val images = AssetStore(h.context, freeBytes = { Long.MAX_VALUE / 2 })
        val image = images.saveAsset("png bytes".toByteArray(), "png")
        h.storage.saveNote(note("picture").copy(content = "![](.assets/$image)"))
        assertTrue(service.syncNotes(null).isSuccess)
        val edited = h.storage.loadNote(kept.id)!!.copy(content = "edited", updatedAt = System.currentTimeMillis())
        h.storage.saveNote(edited.copy(syncStatus = SyncStatus.PENDING))
        assertTrue(service.syncNotes(null).isSuccess)
        assertNotNull(ETagCache(h.prefs).getJsonETag(skewed.id))

        val tablet = SyncHarness()
        try {
            tablet.prefs.edit().putString(Constants.KEY_SERVER_URL, url).putString(Constants.KEY_SYNC_FOLDER_NAME, folder).apply()
            every { CredentialStore.getUsername(any()) } returns System.getenv("SNS_NC_USER")
            every { CredentialStore.getPassword(any()) } returns System.getenv("SNS_NC_PASS")
            val other = tablet.service(Dispatchers.IO)
            assertTrue(other.syncNotes(null).isSuccess)

            val dav = checkNotNull(service.getOrCreateWebDavClient())
            dav.put(root + "readme.txt", "x".toByteArray(), "text/plain")
            dav.put(root + "work/Thumbs.db", "x".toByteArray(), "application/octet-stream")
            h.storage.deleteNote(skewed.id)
            PendingServerDeletions(h.context).add(listOf(PendingDeletion(skewed.id)))

            assertEquals(MigrationStop.FINISHED, service.startMigration("live passphrase", RecoveryCode.generate()).reason)
            assertFalse(dav.exists(root + "${skewed.id}.json"))
            assertTrue(dav.exists(root + "readme.txt") && dav.exists(root + "work/${kept.id}.json"))
            val key = checkNotNull(E2eeKeyStore(h.context).load(checkNotNull(SyncUrlBuilder(h.prefs).getServerUrl()), folder))

            fun open(name: String, aad: String) = E2eeCrypto.open(key, aad, dav.text(e2ee + name)).decodeToString()
            val copy = Note.fromJson(open("${kept.id}.json", E2eeCrypto.noteContext(kept.id)))
            assertEquals("edited" to "work", copy?.content to copy?.folderName)
            val ledger = DeletionTracker.fromJson(open("deletions.json", E2eeCrypto.DELETIONS))
            assertTrue(checkNotNull(ledger).isDeleted(skewed.id))
            assertTrue(service.syncNotes(null).isSuccess)

            // Das zweite Gerät hat offline geändert und eine Notiz angelegt. Es hält an, tritt bei, nichts geht verloren.
            val onTablet = tablet.storage.loadNote(kept.id)!!
            val retitled = onTablet.copy(title = "tablet title", updatedAt = System.currentTimeMillis(), syncStatus = SyncStatus.PENDING)
            tablet.storage.saveNote(retitled)
            val fresh = note("fresh")
            tablet.storage.saveNote(fresh)
            assertTrue(other.syncNotes(null).e2eeBlocked)
            other.joinEncryption("live passphrase")
            assertTrue(other.syncNotes(null).isSuccess)
            assertTrue(tablet.storage.loadNote(skewed.id)?.isTrashed != false)
            assertTrue(service.syncNotes(null).isSuccess)
            assertEquals("tablet title", h.storage.loadNote(kept.id)?.title)
            assertEquals(fresh.title, h.storage.loadNote(fresh.id)?.title)

            // Rest eines abgebrochenen Ausschaltens. Ganz liegt das Bild nur noch verschlüsselt auf dem Server.
            images.deleteAsset(image)
            dav.put("$url$folder-assets/$image", "png".toByteArray(), "image/png")
            service.disableEncryption()
            assertEquals("png bytes", dav.text("$url$folder-assets/$image").decodeToString())
            assertFalse(dav.exists(e2ee))
            assertTrue(dav.text(root + "work/${kept.id}.json").decodeToString().contains("tablet title"))
            assertTrue(dav.exists(root + "${fresh.id}.json") && dav.exists(root + "readme.txt"))
            assertTrue(service.syncNotes(null).isSuccess)
            assertTrue(other.syncNotes(null).e2eeBlocked)
        } finally {
            tablet.close()
        }
    }
}
