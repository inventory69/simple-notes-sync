package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.utils.FakeSharedPreferences
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

/** E2EE-Slice 4B ab SWITCHING bis DONE, 4C (Beitritt) und 4D (Ausschalten) gegen [FakeWebDav]. */
class E2eeMigrationFinishTest {
    private lateinit var h: SyncHarness

    @Before fun setup() {
        h = SyncHarness()
        h.enableMigration()
    }

    @After fun close() = h.close()

    private fun TestScope.service() = h.service(UnconfinedTestDispatcher(testScheduler))

    private suspend fun TestScope.start() = service().startMigration(PASSPHRASE, RecoveryCode.generate())

    private val jobPrefs get() = h.context.getSharedPreferences("e2ee", 0) as FakeSharedPreferences

    private fun key() = checkNotNull(E2eeKeyStore(h.context).load(SyncUrlBuilder(h.prefs).getServerUrl()!!, "notes"))

    private fun open(path: String, context: String) = h.dav.bytes(path)?.let { E2eeCrypto.open(key(), context, it) }

    private fun target(id: String): Note? =
        open("/notes-e2ee/$id.json", E2eeCrypto.noteContext(id))?.let { Note.fromJson(it.decodeToString()) }

    private suspend fun local(id: String) = checkNotNull(h.storage.loadNote(id))

    private suspend fun TestScope.synced(vararg notes: Note): List<Note> {
        notes.forEach { h.storage.saveNote(it) }
        assertTrue(service().syncNotes(null).isSuccess)
        return notes.toList()
    }

    private fun note(title: String, folder: String? = null) =
        Note(title = title, content = "$title text", deviceId = "test", folderName = folder)

    @Test fun migrationCopiesVerifiesAndPublishesTheLedgerLast() = runTest {
        val asset = AssetStore(h.context, freeBytes = { Long.MAX_VALUE / 2 }).saveAsset("png bytes".toByteArray(), "png")
        val notes = synced(
            note("root"),
            note("work", "work").copy(content = "![](.assets/$asset)"),
            note("trash").copy(trashedAt = 5L),
            note("archive").copy(archivedAt = 6L)
        )
        val gone = DeletionRecord("gone", System.currentTimeMillis(), "other")
        // Bis v2.27.0 blieb der Eintrag einer Notiz stehen, die nach dem Löschen wieder hochging.
        val alive = DeletionRecord(notes[0].id, System.currentTimeMillis(), "other")
        h.dav.putFile("/notes/deletions.json", DeletionTracker().apply { listOf(gone, alive).forEach(::upsertIfNewer) }.toJson())
        h.dav.clearRequests()

        assertEquals(MigrationStatus(MigrationPhase.DONE, MigrationStop.FINISHED), start())

        assertEquals("PUT /notes-e2ee/deletions.json", h.dav.writes().last())
        for (expected in notes) {
            val copy = checkNotNull(target(expected.id))
            assertEquals(expected.copy(syncStatus = SyncStatus.SYNCED).toJson(), copy.toJson())
            assertEquals(SyncStatus.SYNCED, local(expected.id).syncStatus)
            assertTrue(h.dav.exists("/notes/${expected.folderName?.let { "$it/" }.orEmpty()}${expected.id}.json"))
        }
        assertEquals("png bytes", open("/notes-e2ee-assets/$asset", E2eeCrypto.assetContext(asset))?.decodeToString())
        val ledger = DeletionSyncManager.parseLedger(
            com.google.gson.JsonParser.parseString(open("/notes-e2ee/deletions.json", E2eeCrypto.DELETIONS)!!.decodeToString())
        )
        assertEquals(listOf(gone), ledger.deletedNotes)
        assertFalse(E2eeKeyStore(h.context).migrating)

        h.dav.clearRequests()
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals(emptyList<String>(), h.dav.writes())
        assertTrue(h.storage.loadAllNotes().all { it.syncStatus == SyncStatus.SYNCED })
        assertEquals(2, h.storage.loadAllNotes().count { it.isTrashed || it.archivedAt != null })
    }

    @Test fun cancelledCopyResumesInTheNextSyncWithoutLossOrTrash() = runTest {
        val notes = synced(*Array(6) { note("n$it") })
        val task = launch {
            val running = coroutineContext.job
            h.dav.afterWrite = { if (it.startsWith("PUT /notes-e2ee/") && !it.endsWith("e2ee.json")) running.cancel() }
            start()
        }
        task.join()
        h.dav.afterWrite = null
        assertTrue(E2eeKeyStore(h.context).migrating)
        jobPrefs.restart()

        val resumed = service()
        assertTrue(resumed.syncNotes(null).isSuccess)
        assertEquals(MigrationStop.FINISHED, resumed.migrationStatus?.reason)
        notes.forEach { assertEquals(it.content, target(it.id)?.content) }
        assertTrue(h.storage.loadAllNotes().none { it.isTrashed || it.syncStatus != SyncStatus.SYNCED })
    }

    @Test fun unreadableTargetFileIsUploadedAgain() = runTest {
        val (victim) = synced(note("victim"), note("other"))
        var tampered = false
        h.dav.afterWrite = {
            if (it == "PUT /notes-e2ee/folders.json" && !tampered) {
                tampered = true
                h.dav.putFile("/notes-e2ee/${victim.id}.json", "SNC1 garbage")
            }
        }
        assertEquals(MigrationStop.FINISHED, start().reason)
        assertTrue(tampered)
        assertEquals(victim.content, target(victim.id)?.content)
    }

    @Test fun lateSourceChangeIsAdoptedWhenThisDeviceDidNotEdit() = runTest {
        val (note) = synced(note("late"))
        var changed = false
        h.dav.afterWrite = {
            if (!changed && it == "PUT /notes-e2ee/${note.id}.json") {
                changed = true
                val late = note.copy(content = "written by an old client", updatedAt = note.updatedAt + 1_000)
                h.dav.putFile("/notes/${note.id}.json", late.toJson())
            }
        }
        assertEquals(MigrationStop.FINISHED, start().reason)
        assertEquals("written by an old client", target(note.id)?.content)
        assertEquals("written by an old client", local(note.id).content)
        assertEquals(SyncStatus.SYNCED, local(note.id).syncStatus)
    }

    @Test fun localEditDuringCopyStaysPendingAndUploadsWithoutConflict() = runTest {
        val (note) = synced(note("edited"))
        var edited = false
        h.dav.afterWrite = {
            if (!edited && it == "PUT /notes-e2ee/${note.id}.json") {
                edited = true
                val meanwhile = note.copy(content = "edited meanwhile", updatedAt = note.updatedAt + 1, syncStatus = SyncStatus.PENDING)
                runBlocking { h.storage.saveNote(meanwhile) }
            }
        }
        assertEquals(MigrationStop.FINISHED, start().reason)
        assertEquals(note.content, target(note.id)?.content)
        assertEquals(SyncStatus.PENDING, local(note.id).syncStatus)

        h.dav.afterWrite = null
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals("edited meanwhile", target(note.id)?.content)
        assertEquals(SyncStatus.SYNCED, local(note.id).syncStatus)
    }

    @Test fun lostLedgerResponseFinishesWithoutSecondPut() = runTest {
        synced(note("a"))
        h.dav.loseResponse = "PUT /notes-e2ee/deletions.json"
        assertEquals(MigrationStatus(MigrationPhase.PUBLISH, MigrationStop.NETWORK), start())
        h.dav.loseResponse = null
        jobPrefs.restart()
        h.dav.clearRequests()
        assertEquals(MigrationStop.FINISHED, start().reason)
        assertTrue(h.dav.writes().isEmpty())
    }

    /** Ein beigetretenes Gerät hat eine hier gelöschte Notiz wieder hochgeladen und ihren Eintrag gestrichen. */
    @Test fun anEntryRemovedByAJoinedDeviceDoesNotBlockTheEnd() = runTest {
        synced(note("a"))
        val back = note("back")
        val gone = DeletionRecord(back.id, System.currentTimeMillis(), "other")
        h.dav.putFile("/notes/deletions.json", DeletionTracker().apply { upsertIfNewer(gone) }.toJson())
        h.dav.loseResponse = "PUT /notes-e2ee/deletions.json"
        assertEquals(MigrationStatus(MigrationPhase.PUBLISH, MigrationStop.NETWORK), start())
        h.dav.loseResponse = null

        fun put(name: String, context: String, json: String) =
            h.dav.putFile("/notes-e2ee/$name", E2eeCrypto.seal(key(), context, json.toByteArray()))
        put("deletions.json", E2eeCrypto.DELETIONS, DeletionTracker().toJson())
        assertEquals(MigrationStatus(MigrationPhase.PUBLISH, MigrationStop.OWNERSHIP), start())

        put("${back.id}.json", E2eeCrypto.noteContext(back.id), back.toJson())
        assertEquals(MigrationStop.FINISHED, start().reason)
    }

    @Test fun conflictInTheLastSourceDownloadStopsBeforeSwitchingAndCanBeAborted() = runTest {
        val (note) = synced(note("both"))
        h.dav.putFile("/notes/${note.id}.json", note.copy(content = "other device", updatedAt = note.updatedAt + 5).toJson())
        h.storage.saveNote(note.copy(content = "this device", updatedAt = note.updatedAt + 1, syncStatus = SyncStatus.PENDING))
        // Der Preflight sieht nur lokale Konflikte. Den Server-Stand kennt erst der letzte Download.
        assertEquals(MigrationStatus(MigrationPhase.SOURCE, MigrationStop.CONFLICT), start())
        assertFalse(SyncUrlBuilder(h.prefs).e2eeLayout)
        assertFalse(h.dav.exists("/notes-e2ee/${note.id}.json"))
        assertEquals(MigrationStop.ABORTED, service().abortMigration().reason)
        assertFalse(h.dav.exists("/notes-e2ee/"))
    }

    @Test fun joiningKeepsChangesOfBothDevicesAndTrashesNothing() = runTest {
        val tablet = SyncHarness()
        try {
            tablet.enableMigration()
            tablet.useServerOf(h)
            val (x, y) = synced(note("x"), note("y"))
            val other = tablet.service(UnconfinedTestDispatcher(testScheduler))
            assertTrue(other.syncNotes(null).isSuccess)
            tablet.storage.saveNote(x.copy(content = "tablet edit", updatedAt = x.updatedAt + 10, syncStatus = SyncStatus.PENDING))
            val z = note("z")
            tablet.storage.saveNote(z)

            assertEquals(MigrationStop.FINISHED, start().reason)
            h.storage.saveNote(y.copy(content = "phone edit", updatedAt = y.updatedAt + 10, syncStatus = SyncStatus.PENDING))
            assertTrue(service().syncNotes(null).isSuccess)
            assertTrue(other.syncNotes(null).e2eeBlocked)

            assertEquals(2, other.joinEncryption(PASSPHRASE))
            assertTrue(other.syncNotes(null).isSuccess)
            val notes = tablet.storage.loadAllNotes().associateBy { it.id }
            assertEquals("tablet edit", notes.getValue(x.id).content)
            assertEquals("phone edit", notes.getValue(y.id).content)
            assertTrue(notes.containsKey(z.id))
            assertTrue(notes.values.all { it.syncStatus == SyncStatus.SYNCED && !it.isTrashed })
            assertEquals("tablet edit", target(x.id)?.content)
            assertEquals(z.title, target(z.id)?.title)

            assertTrue(service().syncNotes(null).isSuccess)
            assertEquals("tablet edit", local(x.id).content)
            assertEquals(z.title, local(z.id).title)
        } finally {
            tablet.close()
        }
    }

    /** Offene Änderung hier, die Kopie wurde dort verschoben: Der Text bleibt, der Ordner folgt, außer hier wurde selbst verschoben. */
    @Test fun joiningFollowsAMoveOfTheOtherDeviceUnlessMovedHere() = runTest {
        val tablet = SyncHarness()
        try {
            tablet.enableMigration()
            tablet.useServerOf(h)
            val (x, y) = synced(note("x"), note("y"))
            val other = tablet.service(UnconfinedTestDispatcher(testScheduler))
            assertTrue(other.syncNotes(null).isSuccess)
            tablet.storage.saveNote(x.copy(content = "tablet edit", updatedAt = x.updatedAt + 10, syncStatus = SyncStatus.PENDING))
            tablet.storage.saveNote(y.copy(folderName = "home", updatedAt = y.updatedAt + 10, syncStatus = SyncStatus.PENDING))
            PendingServerDeletions(tablet.context).add(listOf(PendingServerDeletions.PendingDeletion(y.id, null, isMove = true)))

            assertEquals(MigrationStop.FINISHED, start().reason)
            for (n in listOf(x, y)) {
                h.storage.saveNote(local(n.id).copy(folderName = "work", updatedAt = n.updatedAt + 20, syncStatus = SyncStatus.PENDING))
            }
            assertTrue(service().syncNotes(null).isSuccess)

            assertEquals(2, other.joinEncryption(PASSPHRASE))
            assertTrue(other.syncNotes(null).isSuccess)
            val joinedX = checkNotNull(tablet.storage.loadNote(x.id))
            assertEquals("tablet edit" to "work", joinedX.content to joinedX.folderName)
            assertEquals("home", tablet.storage.loadNote(y.id)?.folderName)
            assertEquals("tablet edit" to "work", target(x.id)?.let { it.content to it.folderName })
            assertEquals("home", target(y.id)?.folderName)

            // Das andere Gerät hat zuletzt verschoben. Es muss die zusammengeführte Fassung trotzdem übernehmen.
            assertTrue(service().syncNotes(null).isSuccess)
            assertEquals("tablet edit" to "work", local(x.id).let { it.content to it.folderName })
            assertEquals("home", local(y.id).folderName)
            assertTrue(listOf(x, y).all { local(it.id).syncStatus == SyncStatus.SYNCED })
        } finally {
            tablet.close()
        }
    }

    /**
     * Die Migration hat eine ältere Fassung verschlüsselt, als dieses Gerät danach synchronisiert hat (neuer Schlüssel, späte
     * Klartext-Änderung). Der neuere Text bleibt als Konflikt, unverändert (x) wie hinter einer eigenen Verschiebung (y).
     */
    @Test fun joiningKeepsANewerLocalTextAgainstAnOlderCopy() = runTest {
        val tablet = SyncHarness()
        try {
            tablet.enableMigration()
            tablet.useServerOf(h)
            val (x, y) = synced(note("x"), note("y"))
            val other = tablet.service(UnconfinedTestDispatcher(testScheduler))
            assertTrue(other.syncNotes(null).isSuccess)
            assertEquals(MigrationStop.FINISHED, start().reason)
            val later = maxOf(x.updatedAt, y.updatedAt) + 10
            for (n in listOf(x, y)) {
                val newer = n.copy(content = "tablet newer", updatedAt = later, contentUpdatedAt = later, syncStatus = SyncStatus.SYNCED)
                tablet.storage.saveNote(if (n == y) newer.copy(folderName = "home", syncStatus = SyncStatus.PENDING) else newer)
                ETagCache(tablet.prefs).batchUpdate(mapOf(ETagCache.baseHashKey(n.id) to newer.textHash()))
            }

            assertEquals(0, other.joinEncryption(PASSPHRASE))
            for (n in listOf(x, y)) {
                val joined = checkNotNull(tablet.storage.loadNote(n.id))
                assertEquals("tablet newer" to SyncStatus.CONFLICT, joined.content to joined.syncStatus)
            }
            assertEquals("x text", target(x.id)?.content)
        } finally {
            tablet.close()
        }
    }

    /** Gerätewechsel mit offenem Konflikt: Der zweite Beitritt darf ihn nicht still zugunsten dieses Geräts auflösen. */
    @Test fun joiningAgainKeepsAnOpenConflict() = runTest {
        val tablet = SyncHarness()
        try {
            tablet.enableMigration()
            tablet.useServerOf(h)
            val (x) = synced(note("x"))
            val other = tablet.service(UnconfinedTestDispatcher(testScheduler))
            assertTrue(other.syncNotes(null).isSuccess)
            tablet.storage.saveNote(x.copy(content = "tablet edit", updatedAt = x.updatedAt + 10, syncStatus = SyncStatus.PENDING))

            assertEquals(MigrationStop.FINISHED, start().reason)
            h.storage.saveNote(x.copy(content = "phone edit", updatedAt = x.updatedAt + 20, syncStatus = SyncStatus.PENDING))
            assertTrue(service().syncNotes(null).isSuccess)

            assertEquals(0, other.joinEncryption(PASSPHRASE))
            assertEquals(SyncStatus.CONFLICT, checkNotNull(tablet.storage.loadNote(x.id)).syncStatus)
            assertEquals(0, other.joinEncryption(PASSPHRASE))
            assertTrue(other.syncNotes(null).isSuccess)
            assertEquals(SyncStatus.CONFLICT, checkNotNull(tablet.storage.loadNote(x.id)).syncStatus)
            assertEquals("phone edit", target(x.id)?.content)
        } finally {
            tablet.close()
        }
    }

    @Test fun joiningWaitsForThePublishedLedger() = runTest {
        val tablet = SyncHarness()
        try {
            tablet.enableMigration()
            tablet.useServerOf(h)
            synced(note("a"))
            h.dav.respond("/notes-e2ee/deletions.json", 507, method = "PUT")
            assertEquals(MigrationPhase.PUBLISH, start().phase)
            h.dav.clearRequests()
            val other = tablet.service(UnconfinedTestDispatcher(testScheduler))
            assertNull(other.joinEncryption(PASSPHRASE))
            assertTrue(h.dav.writes().isEmpty())
            assertFalse(SyncUrlBuilder(tablet.prefs).e2eeLayout)
            assertTrue(runCatching { other.joinEncryption("wrong passphrase") }.isFailure)
        } finally {
            tablet.close()
        }
    }

    @Test fun turningOffRestoresTheCurrentPlaintextAndRemovesTheMarkerLast() = runTest {
        val (a, b, c) = synced(note("a"), note("b", "work"), note("c"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        h.storage.saveNote(a.copy(content = "changed under e2ee", updatedAt = a.updatedAt + 1, syncStatus = SyncStatus.PENDING))
        h.storage.saveNote(b.copy(folderName = "home", updatedAt = b.updatedAt + 1, syncStatus = SyncStatus.PENDING))
        h.storage.deleteNote(c.id)
        h.storage.trackDeletionSafe(c.id, "test")
        PendingServerDeletions(h.context).add(listOf(PendingServerDeletions.PendingDeletion(c.id)))
        assertTrue(service().syncNotes(null).isSuccess)
        assertNull(target(c.id))

        // Von vor dem Einschalten: die Löschung einer Notiz, die inzwischen wieder lebt.
        val old = DeletionRecord(a.id, System.currentTimeMillis(), "other")
        h.dav.putFile("/notes/deletions.json", DeletionTracker().apply { upsertIfNewer(old) }.toJson())
        h.dav.clearRequests()
        service().disableEncryption()
        assertEquals(listOf(c.id), DeletionTracker.fromJson(h.dav.text("/notes/deletions.json")!!)!!.deletedNotes.map { it.id })
        assertEquals("DELETE /notes-e2ee/", h.dav.writes().last { !it.contains("-assets") })
        assertFalse(h.dav.exists("/notes-e2ee/"))
        assertFalse(SyncUrlBuilder(h.prefs).e2eeLayout)
        assertTrue(h.dav.text("/notes/${a.id}.json")!!.contains("changed under e2ee"))
        assertTrue(h.dav.exists("/notes/home/${b.id}.json"))
        assertFalse(h.dav.exists("/notes/work/${b.id}.json"))
        assertFalse(h.dav.exists("/notes/${c.id}.json"))

        assertTrue(service().syncNotes(null).isSuccess)
        val notes = h.storage.loadAllNotes()
        assertEquals(setOf(a.id, b.id), notes.map { it.id }.toSet())
        assertTrue(notes.none { it.isTrashed })
    }

    /** Die Klartext-Dateien schreibt das ausschaltende Gerät neu, ihr ETag passt also bei keiner Notiz. */
    @Test fun turningOffElsewhereKeepsAnOpenEditAndOnlyAsksWhenBothChangedTheText() = runTest {
        val tablet = SyncHarness()
        try {
            tablet.enableMigration()
            tablet.useServerOf(h)
            val (x, y) = synced(note("x"), note("y", "work"))
            assertEquals(MigrationStop.FINISHED, start().reason)
            val other = tablet.service(UnconfinedTestDispatcher(testScheduler))
            other.joinEncryption(PASSPHRASE)
            assertTrue(other.syncNotes(null).isSuccess)
            for (n in listOf(x, y)) {
                tablet.storage.updateNote(n.id) {
                    it.copy(content = "tablet edit", updatedAt = it.updatedAt + 10, syncStatus = SyncStatus.PENDING)
                }
            }
            h.storage.updateNote(y.id) { it.copy(content = "phone edit", updatedAt = it.updatedAt + 5, syncStatus = SyncStatus.PENDING) }
            assertTrue(service().syncNotes(null).isSuccess)
            service().disableEncryption()

            assertTrue(other.syncNotes(null).e2eeBlocked)
            other.disableEncryption()
            assertTrue(other.syncNotes(null).isSuccess)

            assertEquals(SyncStatus.SYNCED, tablet.storage.loadNote(x.id)?.syncStatus)
            assertEquals("tablet edit", Note.fromJson(h.dav.text("/notes/${x.id}.json")!!)?.content)
            assertEquals(SyncStatus.CONFLICT, tablet.storage.loadNote(y.id)?.syncStatus)
            assertEquals("tablet edit", tablet.storage.loadNote(y.id)?.content)
            assertEquals("phone edit", Note.fromJson(h.dav.text("/notes/work/${y.id}.json")!!)?.content)
            assertTrue(service().syncNotes(null).isSuccess)
            assertEquals("tablet edit", local(x.id).content)
        } finally {
            tablet.close()
        }
    }

    /** Gerätewechsel: Prefs samt Layout-Flag zurückgespielt, Schlüssel nicht (Backup-Ausschluss). Der Code reicht. */
    @Test fun restoredDeviceUnlocksWithTheRecoveryCodeAndKeepsItsEdit() = runTest {
        val (note) = synced(note("kept"))
        val code = RecoveryCode.generate()
        assertEquals(MigrationStop.FINISHED, service().startMigration(PASSPHRASE, code).reason)
        E2eeKeyStore(h.context).clear()
        h.storage.saveNote(local(note.id).copy(content = "offline edit", updatedAt = note.updatedAt + 10, syncStatus = SyncStatus.PENDING))
        assertTrue(service().syncNotes(null).e2eeBlocked)

        assertEquals(1, service().joinEncryption(RecoveryCode.format(code).lowercase()))
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals("offline edit", target(note.id)?.content)
        assertEquals(SyncStatus.SYNCED, local(note.id).syncStatus)
    }

    @Test fun verifyChecksTheSecretAndCleanupOnlyTouchesPlaintext() = runTest {
        synced(note("a"), note("b", "work"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        h.dav.putFile("/notes-md/a.md", "# a")
        val service = service()
        assertTrue(service.verifyEncryptionSecret(PASSPHRASE))
        assertFalse(service.verifyEncryptionSecret("wrong passphrase"))

        h.dav.clearRequests()
        service.removePlaintextCopy()
        assertEquals(setOf("DELETE /notes/", "DELETE /notes-assets/", "DELETE /notes-md/"), h.dav.writes().toSet())
        assertFalse(h.dav.exists("/notes/") || h.dav.exists("/notes-md/"))
        assertTrue(h.dav.exists("/notes-e2ee/e2ee.json"))
        h.dav.clearRequests()
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals(emptyList<String>(), h.dav.writes())
        assertEquals(2, h.storage.loadAllNotes().count { !it.isTrashed })
    }

    private companion object {
        const val PASSPHRASE = "test passphrase"
    }
}
