package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.utils.Constants
import java.io.File
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MigrationQueueTest {
    private lateinit var h: SyncHarness
    private lateinit var queue: PendingServerDeletions
    private val now = System.currentTimeMillis()
    private val note = Note(title = "", content = "", deviceId = "test", updatedAt = now - 100, syncStatus = SyncStatus.SYNCED)
    private val file = "${note.id}.json"
    private val source = "/notes/$file"
    private val ledger = "/notes/deletions.json"
    private val folders = "/notes/folders.json"

    @Before fun setup() {
        h = SyncHarness()
        h.enableMigration()
        queue = PendingServerDeletions(h.context) { now }
        h.dav.putFile(source, note.toJson())
        h.holdMigrationInSource()
    }

    @After fun close() = h.close()

    private fun TestScope.service() = h.service(UnconfinedTestDispatcher(testScheduler))

    private suspend fun TestScope.start() = service().startMigration("test", RecoveryCode.generate())

    private fun metadata() = MigrationSource(
        h.context,
        h.prefs,
        h.storage,
        checkNotNull(h.service(kotlinx.coroutines.Dispatchers.Unconfined).getOrCreateWebDavClient())
    )

    @Test fun emptyAndMissingAreDistinctAndNeitherPublishes() = runTest {
        val manager = DeletionSyncManager(SyncUrlBuilder(h.prefs))
        val dav = checkNotNull(service().getOrCreateWebDavClient())
        val url = h.server.url(ledger).toString()
        assertTrue(manager.downloadRemote(dav, url) == null)
        h.dav.putFile(ledger, DeletionTracker().toJson())
        h.dav.putFile(folders, "[]")
        assertTrue(checkNotNull(manager.downloadRemote(dav, url)).deletedNotes.isEmpty())
        assertEquals(MigrationPhase.SOURCE, start().phase)
        assertTrue(metadata().metadata(DeletionTracker()).deletions.deletedNotes.isEmpty())
        assertFalse(h.dav.writes().any { it.contains("deletions.json") })
    }

    @Test fun removalBuildsTombstoneWithoutConsumingQueueAndUndoCancelsIt() = runTest {
        val store = FolderStore(h.context)
        val folder = "work"
        store.setLocalOnly(folder, true)
        store.setServerRemovalQueue(setOf(folder))
        h.dav.putFile(folders, """[{"name":"work","updatedAt":1,"deleted":false}]""")
        assertEquals(MigrationPhase.SOURCE, start().phase)
        assertTrue(metadata().metadata(DeletionTracker()).folders.single().deleted)
        assertEquals(setOf(folder), store.getServerRemovalQueue())
        store.setLocalOnly(folder, false)
        assertTrue(store.getServerRemovalQueue().isEmpty())
        assertFalse(metadata().metadata(DeletionTracker()).folders.single().deleted)
        assertFalse(h.dav.writes().any { it.contains("folders.json") })
    }

    @Test fun ledgerMergeKeepsLatestTimeAndDeviceAndExcludesLocalOnly() = runTest {
        val remote = DeletionTracker().apply {
            upsertIfNewer(DeletionRecord("old", now - 1, "other"))
            upsertIfNewer(DeletionRecord("new", now + 1, "other"))
            upsertIfNewer(DeletionRecord("expired", now - Constants.TRASH_RETENTION_MS - 1, "other"))
        }
        h.dav.putFile(ledger, remote.toJson())
        h.storage.trackDeletionSafe("local", "test")
        val confirmed = DeletionTracker().apply {
            upsertIfNewer(DeletionRecord("old", now, "here"))
            upsertIfNewer(DeletionRecord("new", now, "here"))
        }
        val expected = setOf(DeletionRecord("old", now, "here"), DeletionRecord("new", now + 1, "other"))
        repeat(2) {
            assertEquals(expected, metadata().metadata(confirmed).deletions.deletedNotes.toSet())
        }
        assertTrue(h.storage.isNoteDeleted("local"))
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun changedQueueDuringDeleteDoesNotAcknowledgeUndo() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        h.dav.afterWrite = {
            if (it == "DELETE $source") kotlinx.coroutines.runBlocking { queue.keepNotes(listOf(note.id)) }
        }
        assertEquals(MigrationStop.CONFLICT, start().reason)
        assertTrue(queue.getForCurrentTarget().single().isMove)
        assertFalse(h.dav.writes().any { it.contains("deletions.json") })
    }

    @Test fun lostDeleteResponseAndRestartKeepOriginalRecord() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        h.prefs.edit().putString("device_id", "original").apply()
        h.dav.loseResponse = "DELETE $source"
        start()
        assertFalse(h.dav.exists(source))
        assertFalse(queue.isEmpty())
        h.prefs.edit().putString("device_id", "later").apply()
        h.dav.clearRequests()
        service().syncNotes(null)
        val job = dev.dettmer.simplenotes.crypto.E2eeKeyStore(h.context).readMigration()
        val confirmed = DeletionSyncManager.parseLedger(com.google.gson.JsonParser.parseString(job).asJsonObject["confirmed"])
        assertEquals(DeletionRecord(note.id, now, "original"), confirmed.deletedNotes.single())
        assertTrue(queue.isEmpty())
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun directDeleteIsBoundToQueueUntilLedgerConfirmation() = runTest {
        val second = note.copy(id = "second")
        h.dav.putFile("/notes/second.json", second.toJson())
        val orders = listOf(PendingDeletion(note.id), PendingDeletion(second.id))
        queue.add(orders)
        val target = checkNotNull(queue.getAll().first().target)
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "other").apply()
        assertEquals(0, service().deleteQueuedFromServer(orders, target))
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "notes").apply()
        assertTrue(h.dav.writes().isEmpty())
        h.dav.clearRequests()
        assertEquals(2, service().deleteQueuedFromServer(orders, target))
        // Eine Markerprüfung für den ganzen Auftrag, nicht eine je Notiz.
        assertEquals(1, h.dav.requests.count { it == "GET /notes-e2ee/e2ee.json" })
        assertTrue(queue.getAll().all { it.confirmed })
        service().syncNotes(null)
        assertTrue(queue.isEmpty())
        assertEquals(1, h.dav.requests.count { it == "DELETE $source" })
    }

    @Test fun folderOrdersSurviveChangesToAnotherTarget() = runTest {
        val store = FolderStore(h.context)
        store.setServerRemovalQueue(setOf("old"))
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "other").apply()
        store.setServerRemovalQueue(setOf("new"))
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "notes").apply()
        assertEquals(setOf("old"), store.getServerRemovalQueue())
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun acceptedDeleteDoesNotConfirmRemoval() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        h.dav.respond(source, 202, method = "DELETE")
        start()
        assertTrue(h.dav.exists(source))
        assertTrue(queue.getForCurrentTarget().singleOrNull()?.confirmed == false)
        h.dav.respondNormally(source)
        service().syncNotes(null)
        assertFalse(h.dav.exists(source))
        assertTrue(queue.isEmpty())
    }

    @Test fun multiStatusDoesNotAcknowledgeADeletion() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        h.dav.respond(source, 207, method = "DELETE")
        service().syncNotes(null)
        assertTrue(h.dav.exists(source))
        assertFalse(h.dav.writes().contains("PUT $ledger"))
        assertTrue(queue.getForCurrentTarget().singleOrNull()?.confirmed == false)
    }

    @Test fun acceptedLedgerPutDoesNotConsumeOrder() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        h.dav.respond(ledger, 202, method = "PUT")
        service().syncNotes(null)
        assertFalse(h.dav.exists(ledger))
        assertTrue(queue.getForCurrentTarget().singleOrNull()?.confirmed == true)
        h.dav.respondNormally(ledger)
        service().syncNotes(null)
        assertTrue(h.dav.exists(ledger))
        assertTrue(queue.isEmpty())
        assertEquals(1, h.dav.requests.count { it == "DELETE $source" })
    }

    @Test fun failedLedgerUploadKeepsOriginalOrder() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        h.dav.respond(ledger, 507, method = "PUT")
        service().syncNotes(null)
        assertFalse(h.dav.exists(source))
        assertEquals(now, queue.getForCurrentTarget().single().queuedAt)
        h.dav.respondNormally(ledger)
        h.dav.clearRequests()
        service().syncNotes(null)
        assertTrue(queue.isEmpty())
        assertFalse(h.dav.writes().any { it.startsWith("DELETE") })
        assertEquals(now, DeletionTracker.fromJson(h.dav.text(ledger)!!)!!.getDeletionTimestamp(note.id))
    }

    @Test fun exactPathOnlyEvenWhenAbsent() = runTest {
        h.dav.deleteFile(source)
        h.dav.putFile("/$file", note.toJson())
        h.dav.putFile("/notes/other/$file", note.toJson())
        queue.add(listOf(PendingDeletion(note.id)))
        service().syncNotes(null)
        assertTrue(h.dav.exists("/$file"))
        assertTrue(h.dav.exists("/notes/other/$file"))
        assertFalse(h.dav.requests.contains("DELETE /$file"))
    }

    @Test fun malformedLedgerIsNeverOverwrittenButFolderListHeals() = runTest {
        h.dav.putFile(ledger, "{}")
        h.dav.putFile(folders, "[{}]")
        queue.add(listOf(PendingDeletion(note.id)))
        FolderStore(h.context).addFolder("work")
        service().syncNotes(null)
        assertFalse("PUT $ledger" in h.dav.writes())
        assertTrue("PUT $folders" in h.dav.writes())
        assertFalse(queue.isEmpty())
    }

    /** „Vom Server entfernen“: Die Notiz lebt hier weiter. Andere Geräte legen sie in den Papierkorb statt sie zu tilgen. */
    private suspend fun keepOnlyLocally(): String {
        val kept = note.copy(folderName = "work", syncStatus = SyncStatus.LOCAL_ONLY)
        val path = "/notes/work/$file"
        h.dav.deleteFile(source)
        h.dav.putFile(path, kept.toJson())
        FolderStore(h.context).setLocalOnly("work", true)
        h.storage.saveNote(kept)
        return path
    }

    @Test fun removalOfLocalOnlyNoteStaysOutOfTheLedger() = runTest {
        val path = keepOnlyLocally()
        queue.add(listOf(PendingDeletion(note.id, "work")))
        service().syncNotes(null)
        assertFalse(h.dav.exists(path))
        assertTrue(queue.isEmpty())
        assertFalse(h.dav.writes().any { it.contains("deletions.json") })
    }

    @Test fun migrationKeepsLocalOnlyRemovalOutOfThePublishedList() = runTest {
        val path = keepOnlyLocally()
        queue.add(listOf(PendingDeletion(note.id, "work")))
        assertEquals(MigrationPhase.SOURCE, start().phase)
        assertFalse(h.dav.exists(path))
        assertTrue(queue.isEmpty())
        val job = com.google.gson.JsonParser.parseString(dev.dettmer.simplenotes.crypto.E2eeKeyStore(h.context).readMigration())
        assertFalse(job.asJsonObject.has("confirmed"))
    }

    /** Lokal getilgt ohne eigenen Löschauftrag (Ledger eines anderen Geräts): Der alte Pfad ist nur noch ein Rest. */
    @Test fun moveOfDeletedNoteClearsOldPathOnlyWithDeletionRecord() = runTest {
        queue.add(listOf(PendingDeletion(note.id, isMove = true)))
        service().syncNotes(null)
        assertTrue(h.dav.exists(source))
        h.storage.deleteNote(note.id)
        service().syncNotes(null)
        assertFalse(h.dav.exists(source))
        assertTrue(queue.isEmpty())
        assertFalse(h.dav.writes().any { it.contains("deletions.json") })
    }

    @Test fun abortReturnsConfirmedDeletionsToTheSharedList() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        assertEquals(MigrationPhase.SOURCE, start().phase)
        h.dav.clearRequests()
        assertEquals(MigrationStop.ABORTED, service().abortMigration().reason)
        assertEquals(listOf("PUT $ledger", "DELETE /notes-e2ee/"), h.dav.writes())
        assertEquals(now, DeletionTracker.fromJson(h.dav.text(ledger)!!)!!.getDeletionTimestamp(note.id))
    }

    @Test fun badQueueOrMetadataStopsBeforeClaim() = runTest {
        val pending = File(h.context.filesDir, PendingServerDeletions.FILENAME)
        for (invalid in listOf("{", "{}", "[null]", """[{"id":"../x"}]""")) {
            pending.writeText(invalid)
            assertEquals(MigrationStop.SOURCE, start().reason)
            assertTrue(h.dav.writes().isEmpty())
        }
        pending.writeText("[]")
        for (path in listOf(folders, ledger)) {
            h.dav.putFile(path, "null")
            assertEquals(MigrationStop.SOURCE, start().reason)
            assertTrue(h.dav.writes().isEmpty())
            h.dav.deleteFile(path)
        }
    }

    @Test fun deletionIsConfirmedOnlyAtSourceWithoutLedgerPut() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        h.dav.putFile("/$file", note.toJson())
        assertEquals(MigrationPhase.SOURCE, start().phase)
        assertFalse(h.dav.exists(source))
        assertTrue(h.dav.exists("/$file"))
        assertTrue(queue.isEmpty())
        assertEquals(listOf("MKCOL /notes-e2ee/", "PUT /notes-e2ee/e2ee.json", "DELETE $source"), h.dav.writes())
        h.dav.clearRequests()
        service().syncNotes(null)
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun malformedSourceAndIncompleteListingNeverClaim() = runTest {
        h.dav.putFile(source, note.copy(id = "different").toJson())
        assertEquals(MigrationStop.SOURCE, start().reason)
        h.dav.putFile(source, note.toJson())
        h.dav.respond("/notes/", 207, "<html/>", "PROPFIND")
        assertEquals(MigrationStop.LOGIN_PAGE, start().reason)
        assertTrue(h.dav.writes().isEmpty())
    }

    @Test fun failedSourceDeleteRetainsOrderForRestart() = runTest {
        queue.add(listOf(PendingDeletion(note.id)))
        h.dav.respond(source, 403, method = "DELETE")
        start()
        assertTrue(h.dav.exists(source))
        assertFalse(queue.isEmpty())
        h.dav.respondNormally(source)
        service().syncNotes(null)
        assertFalse(h.dav.exists(source))
        assertTrue(queue.isEmpty())
    }

    /** Bearbeiten schlägt Löschen: Ohne ETag entscheidet die Uhr. Die neuere Fassung bleibt, ihr Auftrag entfällt. */
    @Test fun newerSourceVersionIsKeptAndForeignOrderPreserved() = runTest {
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "other").apply()
        queue.add(listOf(PendingDeletion(note.id)))
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "notes").apply()
        queue.add(listOf(PendingDeletion(note.id)))
        h.dav.putFile(source, note.copy(updatedAt = now + 1).toJson())
        assertEquals(MigrationStatus(MigrationPhase.SOURCE, MigrationStop.SOURCE), start())
        assertTrue(h.dav.exists(source))
        assertTrue(queue.getForCurrentTarget().isEmpty())
        assertEquals(1, queue.getAll().size)
        assertFalse(h.dav.writes().any { it.startsWith("DELETE") })
    }

    /** Die Uhr eines anderen Geräts ging vor. Der gecachte ETag belegt, dass hier genau diese Fassung gelöscht wurde. */
    @Test fun knownVersionWithFutureTimestampIsDeleted() = runTest {
        h.dav.putFile(source, note.copy(updatedAt = now + 3_600_000).toJson())
        h.prefs.edit().putString(ETagCache.jsonETagKey(note.id), h.dav.etag(source)).apply()
        queue.add(listOf(PendingDeletion(note.id)))
        assertEquals(MigrationStatus(MigrationPhase.SOURCE, MigrationStop.SOURCE), start())
        assertFalse(h.dav.exists(source))
        assertTrue(queue.isEmpty())
    }

    /** Eine Fassung, die hier nie ankam, gewinnt auch bei passender Uhr. Kein Eintrag für die Löschliste. */
    @Test fun unknownVersionIsKeptAndItsOrderDropped() = runTest {
        h.prefs.edit().putString(ETagCache.jsonETagKey(note.id), "\"stale\"").apply()
        queue.add(listOf(PendingDeletion(note.id)))
        assertEquals(MigrationStatus(MigrationPhase.SOURCE, MigrationStop.SOURCE), start())
        assertTrue(h.dav.exists(source))
        assertTrue(queue.isEmpty())
        val job = com.google.gson.JsonParser.parseString(dev.dettmer.simplenotes.crypto.E2eeKeyStore(h.context).readMigration())
        assertFalse(job.asJsonObject.has("confirmed"))
        assertFalse(h.dav.writes().any { it.startsWith("DELETE") })
    }

    @Test fun moveWaitsForProofAndUndoKeepsOriginal() = runTest {
        val moved = note.copy(folderName = "new")
        h.storage.saveNote(moved)
        queue.add(listOf(PendingDeletion(note.id, isMove = true)))
        start()
        assertTrue(h.dav.exists(source))
        assertFalse(queue.isEmpty())
        h.storage.saveNote(note)
        service().syncNotes(null)
        assertTrue(h.dav.exists(source))
        assertTrue(queue.isEmpty())
        assertFalse(h.dav.writes().any { it.contains("deletions.json") })
    }

    @Test fun provenMoveOnlyClearsOldPath() = runTest {
        val moved = note.copy(folderName = "new")
        h.storage.saveNote(moved)
        h.dav.putFile("/notes/new/$file", moved.toJson())
        queue.add(listOf(PendingDeletion(note.id, isMove = true)))
        start()
        assertFalse(h.dav.exists(source))
        assertTrue(h.dav.exists("/notes/new/$file"))
        assertTrue(queue.isEmpty())
        assertFalse(h.dav.writes().any { it.contains("deletions.json") })
    }
}
