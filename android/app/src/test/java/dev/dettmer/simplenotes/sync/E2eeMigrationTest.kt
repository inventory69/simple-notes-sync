package dev.dettmer.simplenotes.sync

import com.google.gson.JsonParser
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.FakeSharedPreferences
import dev.dettmer.simplenotes.utils.Logger
import io.mockk.every
import java.io.File
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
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

class E2eeMigrationTest {
    private lateinit var h: SyncHarness
    private val marker = "/notes-e2ee/e2ee.json"

    private lateinit var held: String

    @Before fun setup() {
        h = SyncHarness()
        h.enableMigration()
        held = h.holdMigrationInSource()
    }

    private fun hold() = h.dav.respond(held, 507, method = "GET")

    @After fun close() = h.close()

    private fun TestScope.service() = h.service(UnconfinedTestDispatcher(testScheduler))

    private suspend fun TestScope.start() = service().startMigration("test passphrase", RecoveryCode.generate())

    private val jobPrefs get() = h.context.getSharedPreferences("e2ee", 0) as FakeSharedPreferences

    @Test fun cancellationAfterMarkerReleasesLockAndResumes() = runTest {
        val task = launch {
            val running = coroutineContext.job
            h.dav.afterWrite = { if (it == "PUT $marker") running.cancel() }
            start()
        }
        task.join()
        assertTrue(task.isCancelled)
        assertTrue(h.dav.exists(marker))
        h.dav.afterWrite = null
        hold()
        h.dav.clearRequests()
        jobPrefs.restart()
        assertEquals(MigrationPhase.SOURCE, start().phase)
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun failedPrepareMustPersistBeforeAnotherRequest() = runTest {
        jobPrefs.failCommitFrom = 1
        assertEquals(MigrationStop.STORAGE, start().reason)
        assertTrue(h.dav.writes().isEmpty())
        val keys = E2eeKeyStore(h.context)
        val expected = keys.readMigration()
        h.dav.clearRequests()
        val retry = service()
        retry.syncNotes(null)
        assertTrue(h.dav.requests.isEmpty())
        jobPrefs.failCommitFrom = null
        assertEquals(MigrationPhase.SOURCE, start().phase)
        assertTrue(h.dav.text(marker) == JsonParser.parseString(expected).asJsonObject["marker"].asString)
    }

    @Test fun failedClaimMustPersistBeforeMarkerPut() = runTest {
        jobPrefs.failCommitFrom = 2
        assertEquals(MigrationStop.STORAGE, start().reason)
        assertFalse(h.dav.exists(marker))
        h.dav.clearRequests()
        service().syncNotes(null)
        assertTrue(h.dav.requests.isEmpty())
        jobPrefs.restart()
        jobPrefs.failCommitFrom = null
        assertEquals(MigrationStop.OWNERSHIP, start().reason)
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun failureAfterMarkerDoesNotAdvanceOnDisk() = runTest {
        jobPrefs.failCommitFrom = 3
        assertEquals(MigrationStop.STORAGE, start().reason)
        assertTrue(h.dav.exists(marker))
        jobPrefs.restart()
        jobPrefs.failCommitFrom = null
        val job = E2eeKeyStore(h.context).readMigration()
        assertTrue(JsonParser.parseString(job).asJsonObject["phase"].asString == "CLAIMED")
        h.dav.clearRequests()
        assertEquals(MigrationPhase.SOURCE, start().phase)
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun lostMarkerPutResumesWithIdenticalKeyAndNoReplay() = runTest {
        h.dav.loseResponse = "PUT $marker"
        assertEquals(MigrationPhase.CLAIMED, start().phase)
        val keys = E2eeKeyStore(h.context)
        val server = SyncUrlBuilder(h.prefs).getServerUrl()!!
        val original = checkNotNull(keys.load(server, "notes"))
        assertTrue(h.dav.exists(marker))
        jobPrefs.restart()
        h.dav.clearRequests()
        val resumed = service()
        assertFalse(resumed.syncNotes(null).isSuccess)
        assertEquals(MigrationPhase.SOURCE, resumed.migrationStatus?.phase)
        assertTrue(original.contentEquals(keys.load(server, "notes")))
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun rejectedMarkerPutOnlyRetriesInClaimed() = runTest {
        h.dav.respond(marker, 507, method = "PUT")
        assertEquals(MigrationPhase.CLAIMED, start().phase)
        h.dav.respondNormally(marker)
        h.dav.clearRequests()
        jobPrefs.restart()
        assertEquals(MigrationPhase.SOURCE, start().phase)
        assertEquals(listOf("PUT $marker"), h.dav.writes())
    }

    @Test fun damagedCheckpointBlocksEveryAccess() = runTest {
        assertEquals(MigrationPhase.SOURCE, start().phase)
        jobPrefs.edit().putString("migration", "broken").apply()
        h.dav.clearRequests()
        val resumed = service()
        assertFalse(resumed.syncNotes(null).isSuccess)
        assertEquals(MigrationStop.STORAGE, resumed.migrationStatus?.reason)
        assertTrue(resumed.isServerLocked())
        assertTrue(h.dav.requests.isEmpty())
    }

    @Test fun laterPhasesCannotFallThroughOrFinish() = runTest {
        assertEquals(MigrationPhase.SOURCE, start().phase)
        val keys = E2eeKeyStore(h.context)
        val job = JsonParser.parseString(keys.readMigration()).asJsonObject
        for (phase in listOf("SWITCHING", "COPY", "VERIFY", "PUBLISH", "DONE")) {
            for (layout in listOf(null, h.server.url(marker).toString())) {
                job.addProperty("phase", phase)
                keys.checkpoint(job.toString())
                jobPrefs.restart()
                h.prefs.edit().putString(Constants.KEY_E2EE_LAYOUT_MARKER, layout).apply()
                h.dav.clearRequests()
                val resumed = service()
                assertFalse(resumed.syncNotes(null).isSuccess)
                assertEquals(MigrationStop.STORAGE, resumed.migrationStatus?.reason)
                assertEquals(MigrationStop.STORAGE, resumed.abortMigration().reason)
                assertTrue(h.dav.writes().isEmpty())
                assertTrue(keys.migrating)
            }
        }
    }

    @Test fun onlyOneDeviceCanStart() = runTest {
        val other = SyncHarness()
        try {
            other.enableMigration()
            other.useServerOf(h)
            assertEquals(MigrationPhase.SOURCE, start().phase)
            assertEquals("GET $marker", h.dav.requests.first())
            val tablet = other.service(UnconfinedTestDispatcher(testScheduler))
            assertEquals(MigrationStop.MARKER, tablet.startMigration("test", RecoveryCode.generate()).reason)
            assertTrue(tablet.syncNotes(null).e2eeBlocked)
            assertEquals(listOf("MKCOL /notes-e2ee/", "PUT $marker"), h.dav.writes())
        } finally {
            other.close()
        }
    }

    @Test fun targetChangeAndOfflinePauseUntilReturn() = runTest {
        assertEquals(MigrationPhase.SOURCE, start().phase)
        h.dav.clearRequests()
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "other").apply()
        assertEquals(MigrationStop.TARGET, start().reason)
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "notes").putBoolean(Constants.KEY_OFFLINE_MODE, true).apply()
        assertFalse(service().syncNotes(null).isSuccess)
        assertTrue(h.dav.requests.isEmpty())
        h.prefs.edit().putBoolean(Constants.KEY_OFFLINE_MODE, false).putBoolean(Constants.KEY_ALWAYS_CHECK_SERVER, false)
            .putLong(Constants.KEY_LAST_SYNC, System.currentTimeMillis()).apply()
        val resumed = service()
        assertTrue(resumed.hasUnsyncedChanges())
        assertFalse(resumed.syncNotes(null).isSuccess)
        assertEquals(MigrationPhase.SOURCE, resumed.migrationStatus?.phase)
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun unavailableSubfolderPreventsClaim() = runTest {
        h.dav.refuseDepthInfinity = true
        h.dav.putFile("/notes/sub/file.json", "{}")
        h.dav.respond("/notes/sub/", 403)
        assertEquals(MigrationStop.SOURCE, start().reason)
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun ambiguousMarkerNeverClaims() = runTest {
        for (code in listOf(403, 200)) {
            h.dav.respond(marker, code, "<html/>", "GET")
            start()
            assertTrue(h.dav.writes().isEmpty())
        }
    }

    @Test fun existingDirectoryOrForeignAssetsBlockClaim() = runTest {
        for (path in listOf("/notes-e2ee/temp", "/notes-e2ee-assets/other/image")) {
            h.dav.putFile(path, "")
            if (path.endsWith("temp")) h.dav.deleteFile(path)
            start()
            assertTrue(h.dav.writes().isEmpty())
            h.dav.wipe()
        }
    }

    @Test fun losingTheClaimNeverPublishes() = runTest {
        h.dav.respond("/notes-e2ee/", 405, method = "MKCOL")
        start()
        assertFalse(h.dav.writes().contains("PUT $marker"))
        assertTrue(service().isServerLocked())
    }

    @Test fun lostMkcolIsNotOwnership() = runTest {
        h.dav.loseResponse = "MKCOL /notes-e2ee/"
        start()
        assertTrue(h.dav.exists("/notes-e2ee/"))
        h.dav.clearRequests()
        service().syncNotes(null)
        assertTrue(h.dav.writes().isEmpty())
        assertTrue(service().isServerLocked())
    }

    @Test fun interveningMarkerIsNeverOverwritten() = runTest {
        h.dav.afterWrite = { if (it.startsWith("MKCOL")) h.dav.putFile(marker, TEST_MARKER) }
        start()
        assertFalse(h.dav.writes().contains("PUT $marker"))
    }

    @Test fun wrongUserAndMissingKeyStopBeforeAccess() = runTest {
        start()
        h.dav.clearRequests()
        every { CredentialStore.getUsername(any()) } returns "other"
        service().syncNotes(null)
        assertTrue(h.dav.requests.isEmpty())
        every { CredentialStore.getUsername(any()) } returns "user"
        E2eeKeyStore.defaultKeyProvider = dev.dettmer.simplenotes.utils.CredentialKeyProvider { null }
        service().syncNotes(null)
        assertTrue(h.dav.requests.isEmpty())
    }

    @Test fun missingOrReplacedMarkerStopsAtGet() = runTest {
        start()
        assertTrue(h.dav.exists(marker))
        h.dav.deleteFile(marker)
        repeat(2) {
            h.dav.clearRequests()
            assertFalse(service().syncNotes(null).isSuccess)
            assertEquals(listOf("GET $marker"), h.dav.requests)
            h.dav.putFile(marker, TEST_MARKER)
        }
    }

    @Test fun preflightRejectsConflictAndMismatchedFiles() = runTest {
        val note = Note(title = "", content = "", deviceId = "test", syncStatus = SyncStatus.CONFLICT)
        h.storage.saveNote(note)
        start()
        assertTrue(h.dav.writes().isEmpty())
        h.storage.deleteNote(note.id)
        val file = File(h.storage.getNotesDir(), "other.json")
        for (invalid in listOf("{", "{}", note.copy(syncStatus = SyncStatus.SYNCED).toJson())) {
            file.writeText(invalid)
            start()
            assertTrue(h.dav.writes().isEmpty())
        }
    }

    @Test fun pendingTargetOrMissingAssetBlocksStart() = runTest {
        SyncTarget.remember(h.context, h.prefs)
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "new").apply()
        start()
        assertTrue(h.dav.writes().isEmpty())
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "notes").apply()
        h.storage.saveNote(Note(title = "", content = "![](.assets/a.png)", deviceId = "test"))
        start()
        assertTrue(h.dav.writes().isEmpty())
    }

    private suspend fun TestScope.abort() = service().abortMigration().also { h.dav.respondNormally(held) }

    @Test fun abortWithoutOwnershipLeavesTheServerAlone() = runTest {
        h.dav.loseResponse = "MKCOL /notes-e2ee/"
        start()
        h.dav.clearRequests()
        assertEquals(MigrationStop.ABORTED, abort().reason)
        assertTrue(h.dav.writes().isEmpty())
        assertTrue(h.dav.exists("/notes-e2ee/"))
        jobPrefs.restart()
        assertFalse(E2eeKeyStore(h.context).migrating)
    }

    @Test fun abortRemovesOwnMarkerAndFolderThenAllowsRestart() = runTest {
        assertEquals(MigrationPhase.SOURCE, start().phase)
        h.dav.clearRequests()
        assertEquals(MigrationStop.ABORTED, abort().reason)
        assertEquals(listOf("DELETE /notes-e2ee/"), h.dav.writes())
        assertFalse(h.dav.exists("/notes-e2ee/"))
        jobPrefs.restart()
        val keys = E2eeKeyStore(h.context)
        assertFalse(keys.migrating)
        assertNull(keys.load(SyncUrlBuilder(h.prefs).getServerUrl()!!, "notes"))
        assertFalse(service().syncNotes(null).e2eeBlocked)
        // Die gehaltene Notiz kennt der Sync jetzt, der Neustart läuft durch.
        assertEquals(MigrationStop.FINISHED, start().reason)
    }

    @Test fun abortOnlyRemovesProvenOwnTraces() = runTest {
        assertEquals(MigrationPhase.SOURCE, start().phase)
        h.dav.putFile("/notes-e2ee/other.json", "{}")
        h.dav.clearRequests()
        assertEquals(MigrationStop.OWNERSHIP, abort().reason)
        h.dav.deleteFile("/notes-e2ee/other.json")
        h.dav.putFile("/notes-e2ee-assets/a.png", "")
        assertEquals(MigrationStop.OWNERSHIP, abort().reason)
        h.dav.wipe()
        h.dav.putFile(marker, TEST_MARKER)
        assertEquals(MigrationStop.MARKER, abort().reason)
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "other").apply()
        assertEquals(MigrationStop.TARGET, abort().reason)
        assertTrue(h.dav.writes().isEmpty())
        assertTrue(E2eeKeyStore(h.context).migrating)
    }

    @Test fun lostAbortResponseIsCompletedOnRetry() = runTest {
        h.dav.loseResponse = "PUT $marker"
        assertEquals(MigrationPhase.CLAIMED, start().phase)
        h.dav.loseResponse = "DELETE /notes-e2ee/"
        assertEquals(MigrationStop.NETWORK, abort().reason)
        assertFalse(h.dav.exists("/notes-e2ee/"))
        assertTrue(E2eeKeyStore(h.context).migrating)
        h.dav.clearRequests()
        assertEquals(MigrationStop.ABORTED, abort().reason)
        assertTrue(h.dav.writes().isEmpty())
        assertFalse(E2eeKeyStore(h.context).migrating)
    }

    /**
     * Ein alter `<sf>-e2ee/` ohne Marker hält vor jedem Schreiben an, und das Log nennt den Schritt statt `null`. Gelöscht wird
     * er nur nach Bestätigung, und nie, wenn inzwischen ein Marker da ist.
     */
    @Test fun leftoverEncryptedFolderIsReplacedOnlyWhenConfirmed() = runTest {
        val old = "/notes-e2ee/${java.util.UUID.randomUUID()}.json"
        h.dav.putFile(old, "old ciphertext")
        h.dav.putFile("/notes-e2ee-assets/a.png", "old image")
        Logger.enableFileLogging(h.context)
        try {
            assertEquals(MigrationStatus(null, MigrationStop.LEFTOVER), start())
        } finally {
            Logger.setFileLoggingEnabled(false)
        }
        assertTrue(h.dav.writes().isEmpty())
        assertTrue(File(h.context.filesDir, "simplenotes_debug.log").readText().contains("Stopped at preflight (LEFTOVER)"))

        suspend fun replace() = service().startMigration("test passphrase", RecoveryCode.generate(), replaceLeftover = true)
        h.dav.putFile(marker, TEST_MARKER)
        assertEquals(MigrationStop.MARKER, replace().reason)
        assertTrue(h.dav.writes().none { it.startsWith("DELETE") })
        h.dav.deleteFile(marker)
        assertEquals(MigrationPhase.SOURCE, replace().phase)
        assertFalse(h.dav.exists(old) || h.dav.exists("/notes-e2ee-assets/"))
        assertTrue(h.dav.exists(marker))
    }

    /** Wie der normale Sync: Nur `<uuid>.json` ist eine Notiz. Fremdes bleibt im Klartextordner. */
    @Test fun foreignFilesAreSkippedButUnreadableNotesStillBlock() = runTest {
        val note = Note(title = "", content = "", deviceId = "test", syncStatus = SyncStatus.SYNCED)
        h.dav.putFile("/notes/${note.id}.json", note.toJson())
        for (path in listOf("/notes/.DS_Store", "/notes/google-services.json", "/notes/work/Thumbs.db", "/notes/work/readme.txt")) {
            h.dav.putFile(path, "x")
        }
        for (deep in listOf(true, false)) {
            h.dav.refuseDepthInfinity = !deep
            assertEquals(MigrationStatus(MigrationPhase.SOURCE, MigrationStop.SOURCE), start())
            assertEquals(MigrationStop.ABORTED, abort().reason)
        }
        h.dav.putFile("/notes/work/${java.util.UUID.randomUUID()}.json", "{")
        h.dav.clearRequests()
        assertEquals(MigrationStop.SOURCE, start().reason)
        assertTrue(h.dav.writes().isEmpty())
    }

    /** Absolut, fremder Host, doppelte Schrägstriche, Ordner ohne abschließenden Schrägstrich. */
    @Test fun hrefSpellingDoesNotBlockStartDeletionOrAbort() = runTest {
        h.dav.hrefOf = { "http://elsewhere" + it.replace("/notes", "//notes").removeSuffix("/") }
        val kept = Note(title = "", content = "", deviceId = "test", folderName = "work", syncStatus = SyncStatus.SYNCED)
        val gone = Note(title = "", content = "", deviceId = "test", syncStatus = SyncStatus.SYNCED)
        h.dav.putFile("/notes/work/${kept.id}.json", kept.toJson())
        h.dav.putFile("/notes/${gone.id}.json", gone.toJson())
        PendingServerDeletions(h.context).add(listOf(PendingServerDeletions.PendingDeletion(gone.id)))
        assertEquals(MigrationStatus(MigrationPhase.SOURCE, MigrationStop.SOURCE), start())
        assertFalse(h.dav.exists("/notes/${gone.id}.json"))
        assertEquals(MigrationStop.ABORTED, abort().reason)
        assertFalse(h.dav.exists("/notes-e2ee/"))
        h.dav.refuseDepthInfinity = true
        assertEquals(MigrationStatus(MigrationPhase.SOURCE, MigrationStop.SOURCE), start())
        assertTrue(h.dav.exists("/notes/work/${kept.id}.json"))
    }
}
