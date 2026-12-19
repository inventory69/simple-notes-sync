package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import io.mockk.every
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
        val dav = h.service(Dispatchers.IO).getOrCreateWebDavClient()
        for (dir in listOf("", "-md", "-e2ee", "-e2ee-assets")) dav?.deleteIfPresent("$url$folder$dir/")
        h.close()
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

    /** Normale Runde (PUT 201/204, DELETE 204), Fremddateien, Uhr eines anderen Geräts, 4B bis SOURCE und Abbruch. */
    @Test fun syncThenMigrateToSourceAndAbort() = runBlocking {
        val service = h.service(Dispatchers.IO)
        val root = "$url$folder/"
        val skewed = note("skewed", updatedAt = System.currentTimeMillis() + 3_600_000)
        val kept = note("kept", folderName = "work")
        FolderStore(h.context).addFolder("work")
        h.storage.saveNote(skewed)
        h.storage.saveNote(kept)
        assertTrue(service.syncNotes(null).isSuccess)
        val edited = h.storage.loadNote(kept.id)!!.copy(content = "edited", updatedAt = System.currentTimeMillis())
        h.storage.saveNote(edited.copy(syncStatus = SyncStatus.PENDING))
        assertTrue(service.syncNotes(null).isSuccess)
        assertNotNull(ETagCache(h.prefs).getJsonETag(skewed.id))

        val dav = checkNotNull(service.getOrCreateWebDavClient())
        dav.put(root + "readme.txt", "x".toByteArray(), "text/plain")
        dav.put(root + "work/Thumbs.db", "x".toByteArray(), "application/octet-stream")
        h.storage.deleteNote(skewed.id)
        PendingServerDeletions(h.context).add(listOf(PendingDeletion(skewed.id)))

        val paused = MigrationStatus(MigrationPhase.SOURCE, MigrationStop.PAUSED)
        assertEquals(paused, service.startMigration("live passphrase", RecoveryCode.generate()))
        assertTrue(dav.exists("$url$folder-e2ee/e2ee.json"))
        assertFalse(dav.exists(root + "${skewed.id}.json"))
        assertTrue(dav.exists(root + "readme.txt") && dav.exists(root + "work/${kept.id}.json"))
        assertTrue(service.syncNotes(null).e2eeBlocked)
        assertEquals(paused, service.startMigration("ignored", RecoveryCode.generate()))

        assertEquals(MigrationStop.ABORTED, service.abortMigration().reason)
        assertFalse(dav.exists("$url$folder-e2ee/"))
        val ledgerJson = dav.get(root + DeletionSyncManager.DELETIONS_FILE_NAME).use { it.readBytes().decodeToString() }
        val ledger = DeletionTracker.fromJson(ledgerJson)
        assertTrue(checkNotNull(ledger).isDeleted(skewed.id))
        assertTrue(service.syncNotes(null).isSuccess)
        assertTrue(dav.exists(root + "readme.txt"))
    }

    /** 4A-Debug-Verschlüsselung: Danach liegen die Notizen nur verschlüsselt und entschlüsselbar im E2EE-Ordner. */
    @Test fun debugEncryptionUploadsDecryptableNotes() = runBlocking {
        val service = h.service(Dispatchers.IO)
        val notes = listOf(note("one"), note("two", folderName = "work"))
        FolderStore(h.context).addFolder("work")
        notes.forEach { h.storage.saveNote(it) }
        assertTrue(service.syncNotes(null).isSuccess)
        assertEquals(notes.size, service.encryptForTest("live passphrase"))
        assertTrue(service.syncNotes(null).isSuccess)

        val dav = checkNotNull(service.getOrCreateWebDavClient())
        val key = checkNotNull(E2eeKeyStore(h.context).load(checkNotNull(SyncUrlBuilder(h.prefs).getServerUrl()), folder))
        for (note in notes) {
            val bytes = dav.get("$url$folder-e2ee/${note.id}.json").use { it.readBytes() }
            val plain = Note.fromJson(E2eeCrypto.open(key, E2eeCrypto.noteContext(note.id), bytes).decodeToString())
            assertEquals(note.title to note.folderName, plain?.title to plain?.folderName)
        }
        assertTrue(service.syncNotes(null).isSuccess)
    }
}
