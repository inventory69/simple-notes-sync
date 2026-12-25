package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.utils.Constants
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Lagen, aus denen das Einschalten früher weder vor noch zurück kam. Sonst [E2eeMigrationTest], [E2eeMigrationFinishTest]. */
class E2eeMigrationDeadEndTest {
    private lateinit var h: SyncHarness
    private val marker = "/notes-e2ee/e2ee.json"

    @Before fun setup() {
        h = SyncHarness()
        h.enableMigration()
    }

    @After fun close() = h.close()

    private fun TestScope.service() = h.service(UnconfinedTestDispatcher(testScheduler))

    private suspend fun TestScope.start() = service().startMigration("test passphrase", RecoveryCode.generate())

    private suspend fun local(id: String) = checkNotNull(h.storage.loadNote(id))

    private val migrating get() = E2eeKeyStore(h.context).migrating

    private suspend fun TestScope.synced(vararg titles: String): List<Note> {
        val notes = titles.map { Note(title = it, content = "$it text", deviceId = "test") }
        notes.forEach { h.storage.saveNote(it) }
        assertTrue(service().syncNotes(null).isSuccess)
        return notes
    }

    /** Der Server behält von [file] nur die ersten [bytes] Bytes, einmal. */
    private fun cutOff(file: String, bytes: Int) {
        h.dav.afterWrite = {
            if (it == "PUT $file") {
                h.dav.afterWrite = null
                h.dav.putFile(file, checkNotNull(h.dav.bytes(file)).copyOf(bytes))
            }
        }
    }

    /** Hält in COPY an, die Notiz [id] ließ sich nicht hochladen. */
    private suspend fun TestScope.stopInCopy(id: String) {
        h.dav.respond("/notes-e2ee/$id.json", 507, method = "PUT")
        assertEquals(MigrationStatus(MigrationPhase.COPY, MigrationStop.NETWORK), start())
        h.dav.respondNormally("/notes-e2ee/$id.json")
    }

    @Test fun halfWrittenMarkerIsWrittenAgain() = runTest {
        for (bytes in listOf(0, 20)) {
            cutOff(marker, bytes)
            assertEquals(MigrationPhase.CLAIMED, start().phase)
            assertEquals(MigrationStop.FINISHED, start().reason)
            h.dav.wipe()
            service().disableEncryption()
            assertTrue(service().syncNotes(null).isSuccess)
        }
    }

    @Test fun halfWrittenMarkerCanBeAborted() = runTest {
        cutOff(marker, 20)
        assertEquals(MigrationPhase.CLAIMED, start().phase)
        assertEquals(MigrationStop.ABORTED, service().abortMigration().reason)
        assertFalse(migrating || h.dav.exists("/notes-e2ee/"))
    }

    @Test fun halfWrittenFolderListIsWrittenAgain() = runTest {
        synced("a")
        cutOff("/notes-e2ee/folders.json", 10)
        assertEquals(MigrationStop.FINISHED, start().reason)
    }

    @Test fun halfWrittenDeletionListIsWrittenAgain() = runTest {
        val (note) = synced("a")
        cutOff("/notes-e2ee/deletions.json", 10)
        assertEquals(MigrationPhase.PUBLISH, start().phase)
        assertEquals(MigrationStop.FINISHED, start().reason)
        assertTrue(service().syncNotes(null).isSuccess)
        assertFalse(local(note.id).isTrashed)
    }

    /** Ein anderes Gerät hat den Ordner neu verschlüsselt, etwa nachdem jemand den halben Ordner von Hand gelöscht hat. */
    private suspend fun TestScope.joinsTheOtherDevice(note: Note) {
        h.dav.deleteFile("/notes-e2ee/")
        h.dav.putFile(marker, TEST_MARKER)
        h.dav.putFile(
            "/notes-e2ee/deletions.json",
            E2eeCrypto.seal(TEST_KEY, E2eeCrypto.DELETIONS, DeletionTracker().toJson().toByteArray())
        )
        h.storage.updateNote(note.id) { it.copy(content = "edited", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        h.dav.clearRequests()

        assertTrue(service().syncNotes(null).e2eeBlocked)
        assertFalse(migrating)
        assertTrue(h.dav.writes().isEmpty())
        assertEquals(TEST_MARKER, h.dav.text(marker))

        checkNotNull(service().joinEncryption("test passphrase"))
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals("edited", Note.fromJson(h.serverNote(note.id)!!)?.content)
        assertEquals(SyncStatus.SYNCED, local(note.id).syncStatus)
    }

    @Test fun foreignMarkerInTheSourcePhaseLeadsToJoining() = runTest {
        val (note) = synced("a")
        h.holdMigrationInSource().let { held ->
            assertEquals(MigrationPhase.SOURCE, start().phase)
            h.dav.respondNormally(held)
        }
        joinsTheOtherDevice(note)
    }

    @Test fun foreignMarkerWhileCopyingLeadsToJoining() = runTest {
        val (note) = synced("a")
        stopInCopy(note.id)
        joinsTheOtherDevice(note)
    }

    /** Zurück zum Klartext, ohne zu überschreiben, was ein anderes Gerät dort inzwischen geändert hat. */
    @Test fun missingMarkerWhileCopyingCanBeAborted() = runTest {
        val (mine, theirs) = synced("mine", "theirs")
        val (both, same) = synced("both", "same")
        stopInCopy(same.id)
        h.dav.deleteFile(marker)
        for (n in listOf(mine, both)) {
            h.storage.updateNote(n.id) { it.copy(content = "phone edit", updatedAt = it.updatedAt + 5, syncStatus = SyncStatus.PENDING) }
        }
        for (n in listOf(theirs, both)) {
            h.dav.putFile("/notes/${n.id}.json", n.copy(content = "tablet edit", updatedAt = n.updatedAt + 9).toJson())
        }
        assertEquals(MigrationStatus(MigrationPhase.COPY, MigrationStop.MARKER_GONE), start())

        assertEquals(MigrationStop.ABORTED, service().abortMigration().reason)

        assertFalse(migrating || SyncUrlBuilder(h.prefs).e2eeLayout)
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals("phone edit", Note.fromJson(h.dav.text("/notes/${mine.id}.json")!!)?.content)
        for ((note, here) in listOf(theirs to "theirs text", both to "phone edit")) {
            assertEquals(here to SyncStatus.CONFLICT, local(note.id).let { it.content to it.syncStatus })
            assertEquals("tablet edit", Note.fromJson(h.dav.text("/notes/${note.id}.json")!!)?.content)
        }
        assertEquals("same text" to SyncStatus.SYNCED, local(same.id).let { it.content to it.syncStatus })
    }

    @Test fun abortingAfterAChangeOfTheFolderOnlyForgetsTheJob() = runTest {
        val (note) = synced("a")
        for (phase in listOf(MigrationPhase.SOURCE, MigrationPhase.COPY)) {
            if (phase == MigrationPhase.COPY) {
                stopInCopy(note.id)
            } else {
                val held = h.holdMigrationInSource()
                assertEquals(phase, start().phase)
                h.dav.respondNormally(held)
            }
            h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "other").apply()
            assertEquals(MigrationStop.TARGET, start().reason)
            h.dav.clearRequests()
            assertEquals(MigrationStop.ABORTED_ELSEWHERE, service().abortMigration().reason)
            assertTrue(h.dav.requests.isEmpty())
            assertFalse(migrating)

            assertTrue(service().syncNotes(null).isSuccess)
            assertTrue(h.dav.exists("/other/${note.id}.json"))
            assertTrue(h.dav.exists(marker))
            // Aufräumen, wie es die Meldung sagt, und zurück für die nächste Phase.
            h.dav.deleteFile("/notes-e2ee/")
            h.dav.deleteFile("/notes-e2ee-assets/")
            h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "notes").apply()
            assertTrue(service().syncNotes(null).isSuccess)
        }
    }

    private fun assetStore() = AssetStore(h.context, freeBytes = { Long.MAX_VALUE / 2 })

    /** Eine Notiz, deren Bild es hier nicht gibt. @return Notiz und Pfad des Bildes auf dem Server. */
    private suspend fun noteWithoutImage(): Pair<Note, String> {
        val image = assetStore().saveAsset("png".toByteArray(), "png")
        assetStore().deleteAsset(image)
        val note = Note(title = "Trip", content = "![](.assets/$image)", deviceId = "test")
        h.storage.saveNote(note)
        return note to "/notes-assets/$image"
    }

    @Test fun missingImageNamesTheNoteFirstAndTheUserMayGoOn() = runTest {
        val (note) = noteWithoutImage()
        assertEquals(MigrationStatus(null, MigrationStop.IMAGE, listOf("Trip")), start())
        assertTrue(h.dav.writes().isEmpty())

        val status = service().startMigration("test passphrase", RecoveryCode.generate(), skipMissingImages = true)
        assertEquals(MigrationStop.FINISHED, status.reason)
        assertTrue(h.dav.exists("/notes-e2ee/${note.id}.json"))
        assertTrue(service().syncNotes(null).isSuccess)
    }

    /** Ein Plan mit Markdown-Beispielen, wie er das Einschalten auf dem Pixel anhielt. */
    @Test fun imageLinkInACodeExampleIsNotAMissingImage() = runTest {
        val plan = "- Engine: `1. ![](.assets/x.jpg)` zählt weiter\n\n```md\n![](.assets/y.png)\n```"
        h.storage.saveNote(Note(title = "Plan", content = plan, deviceId = "test"))
        assertEquals(MigrationStop.FINISHED, start().reason)
    }

    @Test fun imageLostWhileCopyingDoesNotStopIt() = runTest {
        val (note, image) = noteWithoutImage()
        h.dav.putFile(image, "png")
        // Der Server listet das Bild noch, liefert es aber nicht: ein Fehler des Servers, kein verlorenes Bild.
        for (error in listOf(503, 404)) {
            h.dav.respond(image, error, method = "GET")
            assertEquals(MigrationStatus(MigrationPhase.COPY, MigrationStop.NETWORK), start())
        }
        h.dav.respondNormally(image)
        h.dav.deleteFile(image)
        assertEquals(MigrationStop.FINISHED, start().reason)
        assertTrue(h.dav.exists("/notes-e2ee/${note.id}.json"))
    }

    /** „Auf Server behalten“: Die Notiz lässt sich hier nicht öffnen, also darf ihr fehlendes Bild nichts aufhalten. */
    @Test fun missingImageOfANoteKeptOnlyOnTheServerDoesNotBlock() = runTest {
        FolderStore(h.context).setLocalOnly("private", true)
        val kept = Note(title = "kept", content = "![](.assets/lost.png)", deviceId = "tablet", syncStatus = SyncStatus.SYNCED)
        h.dav.putFile("/notes/private/${kept.id}.json", kept.toJson())
        assertEquals(MigrationStop.FINISHED, start().reason)
        assertTrue(h.dav.exists("/notes-e2ee/${kept.id}.json"))
    }
}
