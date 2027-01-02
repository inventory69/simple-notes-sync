package dev.dettmer.simplenotes.sync

import com.google.gson.JsonParser
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.ui.settings.E2eeSettings
import dev.dettmer.simplenotes.ui.settings.SettingsContext
import dev.dettmer.simplenotes.utils.Constants
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Ausschalten (4D) nach einem Abbruch, neben einem schreibenden Gerät und auf eigenwilligen Servern. Sonst [E2eeMigrationFinishTest]. */
class E2eeSwitchTest {
    private lateinit var h: SyncHarness

    @Before fun setup() {
        h = SyncHarness()
        h.enableMigration()
    }

    @After fun close() = h.close()

    private fun TestScope.service() = h.service(UnconfinedTestDispatcher(testScheduler))

    private suspend fun TestScope.start() = service().startMigration("test passphrase", RecoveryCode.generate())

    private fun key() = checkNotNull(E2eeKeyStore(h.context).load(SyncUrlBuilder(h.prefs).getServerUrl()!!, "notes"))

    private suspend fun local(id: String) = checkNotNull(h.storage.loadNote(id))

    private suspend fun TestScope.synced(vararg notes: Note): List<Note> {
        notes.forEach { h.storage.saveNote(it) }
        assertTrue(service().syncNotes(null).isSuccess)
        return notes.toList()
    }

    private fun note(title: String, folder: String? = null) =
        Note(title = title, content = "$title text", deviceId = "test", folderName = folder)

    private fun assetStore() = AssetStore(h.context, freeBytes = { Long.MAX_VALUE / 2 })

    /** Ein anderes Gerät schreibt in den verschlüsselten Ordner. */
    private fun writeElsewhere(note: Note) {
        val json = note.copy(syncStatus = SyncStatus.SYNCED).toJson().toByteArray()
        h.dav.putFile("/notes-e2ee/${note.id}.json", E2eeCrypto.seal(key(), E2eeCrypto.noteContext(note.id), json))
    }

    private fun plain(path: String) = h.dav.text(path)?.let { Note.fromJson(it) }

    /** hacdias v6 lässt nach einem abgerissenen PUT eine gekürzte Datei liegen. */
    @Test fun turningOffAgainReplacesAnImageLeftHalfWrittenByAnEarlierAttempt() = runTest {
        val asset = assetStore().saveAsset("png bytes".toByteArray(), "png")
        synced(note("a").copy(content = "![](.assets/$asset)"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        // Das Bild gibt es nur noch verschlüsselt auf dem Server.
        assetStore().deleteAsset(asset)
        h.dav.putFile("/notes-assets/$asset", "png")

        service().disableEncryption()

        assertEquals("png bytes", h.dav.text("/notes-assets/$asset"))
        assertFalse(h.dav.exists("/notes-e2ee/") || h.dav.exists("/notes-e2ee-assets/"))
    }

    @Test fun turningOffAgainReplacesADeletionListLeftHalfWrittenByAnEarlierAttempt() = runTest {
        synced(note("a"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        h.dav.putFile("/notes/deletions.json", """{"version":1,"dele""")

        service().disableEncryption()

        assertTrue(service().syncNotes(null).isSuccess)
    }

    @Test fun turningOffLeavesACompleteImageAloneAndSkipsALostOne() = runTest {
        val images = listOf("one", "two").map { assetStore().saveAsset(it.toByteArray(), "png") }
        synced(note("a").copy(content = images.joinToString(" ") { "![](.assets/$it)" }))
        assertEquals(MigrationStop.FINISHED, start().reason)
        val (kept, lost) = images
        assetStore().deleteAsset(lost)
        h.dav.putFile("/notes-assets/$kept", "one")
        h.dav.deleteFile("/notes-e2ee-assets/$lost")
        h.dav.clearRequests()

        service().disableEncryption()

        assertEquals(emptyList<String>(), h.dav.writes().filter { it.startsWith("PUT /notes-assets/") })
        assertEquals("one", h.dav.text("/notes-assets/$kept"))
        assertFalse(SyncUrlBuilder(h.prefs).e2eeLayout)
    }

    /** AList antwortet mit 200 und einem Fehlertext, wenn es die Datei gerade nicht holen kann. Das Bild ist heil. */
    @Test fun anErrorPageInsteadOfAnImageStopsTurningOnAndOff() = runTest {
        val image = assetStore().saveAsset("png bytes".toByteArray(), "png")
        synced(note("a").copy(content = "![](.assets/$image)"))
        assetStore().deleteAsset(image)
        // Nur ein anderes Gerät hat es hochgeladen.
        h.dav.putFile("/notes-assets/$image", "png bytes")

        h.dav.respond("/notes-assets/$image", 200, "failed to get link", "GET")
        assertEquals(MigrationStop.NETWORK, start().reason)
        h.dav.respondNormally("/notes-assets/$image")
        assertEquals(MigrationStop.FINISHED, service().resumeMigration().reason)
        h.dav.deleteFile("/notes-assets/")

        h.dav.respond("/notes-e2ee-assets/$image", 200, "failed to get link", "GET")
        assertTrue(runCatching { service().disableEncryption() }.exceptionOrNull() is IOException)
        assertTrue(h.dav.exists("/notes-e2ee-assets/$image") && h.dav.exists("/notes-e2ee/e2ee.json"))
        h.dav.respondNormally("/notes-e2ee-assets/$image")
        service().disableEncryption()

        assertEquals("png bytes", h.dav.text("/notes-assets/$image"))
        assertFalse(h.dav.exists("/notes-e2ee/"))
    }

    @Test fun anImageDamagedOnTheServerDoesNotStopTurningOff() = runTest {
        val image = assetStore().saveAsset("png bytes".toByteArray(), "png")
        synced(note("a").copy(content = "![](.assets/$image)"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        assetStore().deleteAsset(image)
        h.dav.putFile("/notes-e2ee-assets/$image", "damaged")

        service().disableEncryption()

        assertFalse(h.dav.exists("/notes-e2ee/") || h.dav.exists("/notes-assets/$image"))
    }

    @Test fun turningOffPicksUpWhatAnotherDeviceWritesMeanwhile() = runTest {
        val (edited, moved, same) = synced(note("edited"), note("moved", "work"), note("same"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        val fresh = note("fresh", "new")
        h.dav.afterWrite = {
            // Alles ist gelesen und geschrieben, es fehlen nur noch das Aufräumen und das DELETE.
            if (it == "PUT /notes/deletions.json") {
                h.dav.afterWrite = null
                writeElsewhere(edited.copy(content = "tablet edit", updatedAt = edited.updatedAt + 1))
                writeElsewhere(moved.copy(folderName = "home", updatedAt = moved.updatedAt + 1))
                writeElsewhere(fresh)
            }
        }
        h.dav.clearRequests()

        service().disableEncryption()

        assertFalse(h.dav.exists("/notes-e2ee/"))
        assertEquals("tablet edit", plain("/notes/${edited.id}.json")?.content)
        assertEquals("home", plain("/notes/home/${moved.id}.json")?.folderName)
        assertFalse(h.dav.exists("/notes/work/${moved.id}.json"))
        assertEquals(fresh.content, plain("/notes/new/${fresh.id}.json")?.content)
        assertEquals(1, h.dav.writes().count { it == "PUT /notes/${same.id}.json" })
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals(setOf(edited.id, moved.id, same.id, fresh.id), h.storage.loadAllNotes().map { it.id }.toSet())
        assertEquals("tablet edit", local(edited.id).content)
    }

    @Test fun turningOffGivesUpWhileAnotherDeviceKeepsWriting() = runTest {
        val (note) = synced(note("busy"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        var edits = 0L
        h.dav.afterWrite = {
            if (it == "PUT /notes/deletions.json") {
                edits++
                writeElsewhere(note.copy(content = "edit $edits", updatedAt = note.updatedAt + edits))
            }
        }

        val messages = MutableSharedFlow<String>(replay = 1)
        val settings = E2eeSettings(
            SettingsContext(h.context, CoroutineScope(Dispatchers.Unconfined), h.prefs, messages, MutableSharedFlow())
        )
        settings.disable()
        settings.busy.first { !it }

        assertEquals("R:${R.string.e2ee_turn_off_busy}", messages.first())
        h.dav.afterWrite = null
        assertTrue(SyncUrlBuilder(h.prefs).e2eeLayout)
        assertTrue(h.dav.exists("/notes-e2ee/e2ee.json"))
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals("edit $edits", local(note.id).content)
    }

    @Test fun turningOffKeepsANoteWhoseFolderOnlyChangedItsCase() = runTest {
        h.dav.ignoreCase = true
        val (note) = synced(note("a", "work"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        h.storage.saveNote(note.copy(folderName = "Work", updatedAt = note.updatedAt + 1, syncStatus = SyncStatus.PENDING))
        assertTrue(service().syncNotes(null).isSuccess)

        service().disableEncryption()

        assertEquals("Work", plain("/notes/work/${note.id}.json")?.folderName)
        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals(listOf(note.id), h.storage.loadAllNotes().filter { !it.isTrashed }.map { it.id })
    }

    /**
     * Ein Proxy bricht das große DELETE ab, der Server hat schon angefangen. Bliebe der Marker, hielte jedes Gerät die
     * fehlenden Notizen für gelöscht.
     */
    @Test fun turningOffLosesNothingWhenTheDeleteStopsHalfway() = runTest {
        val notes = synced(note("a"), note("b", "work"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        h.dav.respond("/notes-e2ee/", 504, method = "DELETE")
        h.dav.beforeRequest = { if (it == "DELETE /notes-e2ee/") h.dav.deleteFile("/notes-e2ee/${notes[0].id}.json") }

        runCatching { service().disableEncryption() }

        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals(notes.map { it.id }.toSet(), h.storage.loadAllNotes().filterNot { it.isTrashed }.map { it.id }.toSet())
        assertFalse(h.dav.exists("/notes-e2ee/e2ee.json") || SyncUrlBuilder(h.prefs).e2eeLayout)
    }

    @Test fun turningOffFinishesWhenTheAnswerGetsLostOrTheImagesStay() = runTest {
        synced(note("a"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        h.dav.loseResponse = "DELETE /notes-e2ee/"
        h.dav.respond("/notes-e2ee-assets/", 504, method = "DELETE")

        service().disableEncryption()

        assertFalse(h.dav.exists("/notes-e2ee/") || SyncUrlBuilder(h.prefs).e2eeLayout)
        assertTrue(service().syncNotes(null).isSuccess)
    }

    /** Der Server meldet Erfolg, behält aber etwas anderes. [times]: wie oft je Datei. */
    private fun damageAfterPut(vararg paths: String, times: Int = 1, damage: (ByteArray) -> ByteArray = { it.copyOf(it.size / 2) }) {
        val left = paths.associateWith { times }.toMutableMap()
        h.dav.afterWrite = {
            val path = it.removePrefix("PUT ")
            val remaining = left[path] ?: 0
            if (remaining > 0) {
                left[path] = remaining - 1
                h.dav.putFile(path, damage(checkNotNull(h.dav.bytes(path))))
            }
        }
    }

    private fun puts(path: String) = h.dav.writes().count { it == "PUT $path" }

    @Test fun turningOffWritesANoteAgainThatArrivedDamaged() = runTest {
        val (damaged, fine) = synced(note("damaged", "work"), note("fine"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        damageAfterPut("/notes/work/${damaged.id}.json")
        h.dav.clearRequests()

        service().disableEncryption()

        assertEquals(damaged.content, plain("/notes/work/${damaged.id}.json")?.content)
        assertEquals(2 to 1, puts("/notes/work/${damaged.id}.json") to puts("/notes/${fine.id}.json"))
        assertFalse(h.dav.exists("/notes-e2ee/") || SyncUrlBuilder(h.prefs).e2eeLayout)
    }

    @Test fun turningOffWritesTheListsAgainThatArrivedDamaged() = runTest {
        synced(note("a", "work"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        val lists = arrayOf("/notes/folders.json", "/notes/deletions.json")
        damageAfterPut(*lists)
        h.dav.clearRequests()

        service().disableEncryption()

        assertEquals(listOf(2, 2), lists.map(::puts))
        lists.forEach { JsonParser.parseString(h.dav.text(it)) }
        assertFalse(h.dav.exists("/notes-e2ee/"))
    }

    /** Einmal gekürzt, einmal in richtiger Länge: Die Größe allein darf es in der nächsten Runde nicht bestätigen. */
    @Test fun turningOffWritesAnImageAgainThatArrivedDamaged() = runTest {
        for (damage in listOf<(ByteArray) -> ByteArray>({ it.copyOf(3) }, { ByteArray(it.size) })) {
            val asset = assetStore().saveAsset("png bytes".toByteArray(), "png")
            synced(note("a").copy(content = "![](.assets/$asset)"))
            assertEquals(MigrationStop.FINISHED, start().reason)
            h.dav.deleteFile("/notes-assets/$asset")
            damageAfterPut("/notes-assets/$asset", damage = damage)

            service().disableEncryption()

            assertEquals("png bytes", h.dav.text("/notes-assets/$asset"))
            assertFalse(h.dav.exists("/notes-e2ee/") || h.dav.exists("/notes-e2ee-assets/"))
            h.dav.afterWrite = null
            assertTrue(service().syncNotes(null).isSuccess)
        }
    }

    @Test fun turningOffKeepsTheEncryptedFolderWhileANoteNeverArrivesIntact() = runTest {
        val notes = synced(note("damaged"), note("moved", "work"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        h.storage.saveNote(notes[1].copy(folderName = "home", updatedAt = notes[1].updatedAt + 1, syncStatus = SyncStatus.PENDING))
        assertTrue(service().syncNotes(null).isSuccess)
        damageAfterPut("/notes/${notes[0].id}.json", times = Int.MAX_VALUE)
        h.dav.clearRequests()

        val error = runCatching { service().disableEncryption() }.exceptionOrNull()

        assertTrue("$error", error?.message.orEmpty().contains("incomplete"))
        assertEquals(3, puts("/notes/${notes[0].id}.json"))
        assertEquals(emptyList<String>(), h.dav.writes().filter { it.startsWith("DELETE") })
        assertTrue((notes.map { it.id } + "e2ee").all { h.dav.exists("/notes-e2ee/$it.json") })
        assertTrue(SyncUrlBuilder(h.prefs).e2eeLayout)
        assertEquals(32, key().size)

        // Sobald der Server wieder richtig schreibt, klappt es.
        h.dav.afterWrite = null
        service().disableEncryption()
        assertEquals(notes[0].content, plain("/notes/${notes[0].id}.json")?.content)
        assertFalse(h.dav.exists("/notes-e2ee/") || h.dav.exists("/notes/work/${notes[1].id}.json"))
    }

    /**
     * Nur `e2ee.json` ist weg, in `/notes/` liegt noch der Klartext von vor der Verschlüsselung. Der erste Sync erkennt, was
     * hier neuer ist, der zweite lädt es hoch.
     */
    @Test fun leavingWithoutTheMarkerBringsTheNewestStateToEveryDevice() = runTest {
        val tablet = SyncHarness()
        try {
            tablet.enableMigration()
            tablet.useServerOf(h)
            val (edited, moved, trashed) = synced(note("edited"), note("moved", "work"), note("trashed"))
            assertEquals(MigrationStop.FINISHED, start().reason)
            val other = tablet.service(UnconfinedTestDispatcher(testScheduler))
            other.joinEncryption("test passphrase")
            assertTrue(other.syncNotes(null).isSuccess)
            val now = edited.updatedAt + 1000
            val changed = listOf(edited.copy(content = "newest"), moved.copy(folderName = "home"), trashed.copy(trashedAt = now))
            for (note in changed) h.storage.saveNote(note.copy(updatedAt = now, syncStatus = SyncStatus.PENDING))
            assertTrue(service().syncNotes(null).isSuccess)
            assertTrue(other.syncNotes(null).isSuccess)
            h.dav.deleteFile("/notes-e2ee/e2ee.json")
            assertTrue(service().syncNotes(null).e2eeBlocked && other.syncNotes(null).e2eeBlocked)

            service().disableEncryption()
            other.disableEncryption()
            repeat(2) { assertTrue(service().syncNotes(null).isSuccess && other.syncNotes(null).isSuccess) }

            assertEquals("newest", plain("/notes/${edited.id}.json")?.content)
            assertEquals(true, plain("/notes/${trashed.id}.json")?.isTrashed)
            assertTrue(h.dav.exists("/notes/home/${moved.id}.json"))
            assertFalse(h.dav.exists("/notes/work/${moved.id}.json"))

            fun state(note: Note) = listOf(note.id, note.content, note.folderName, note.isTrashed, note.syncStatus)
            val expected = changed.map { state(it.copy(syncStatus = SyncStatus.SYNCED)) }.toSet()
            for (storage in listOf(h.storage, tablet.storage)) assertEquals(expected, storage.loadAllNotes().map(::state).toSet())
        } finally {
            tablet.close()
        }
    }

    /** Endgültig gelöscht wie im Papierkorb. */
    private suspend fun purge(id: String) {
        h.storage.deleteNote(id)
        h.storage.trackDeletionSafe(id, "test")
        PendingServerDeletions(h.context).add(listOf(PendingServerDeletions.PendingDeletion(id)))
    }

    /** Ein neues Gerät kennt nur, was auf dem Server steht. */
    private suspend fun TestScope.onANewDevice(): Map<String, String> {
        val fresh = SyncHarness()
        try {
            fresh.enableMigration()
            fresh.useServerOf(h)
            assertTrue(fresh.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(null).isSuccess)
            return fresh.storage.loadAllNotes().associate { it.id to it.content }
        } finally {
            fresh.close()
        }
    }

    /** In `/notes/` liegen sie noch von vor der Verschlüsselung. */
    @Test fun leavingWithoutTheMarkerNeverBringsBackWhatWasPurged() = runTest {
        val (purged, whilePaused, kept) = synced(note("a", "work"), note("b"), note("c"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        purge(purged.id)
        assertTrue(service().syncNotes(null).isSuccess)
        h.dav.deleteFile("/notes-e2ee/e2ee.json")
        assertTrue(service().syncNotes(null).e2eeBlocked)
        purge(whilePaused.id)

        service().disableEncryption()
        assertTrue(service().syncNotes(null).isSuccess)

        assertFalse(h.dav.exists("/notes/work/${purged.id}.json") || h.dav.exists("/notes/${whilePaused.id}.json"))
        assertEquals(listOf(kept.id), h.storage.loadAllNotes().map { it.id })
        assertEquals(setOf(kept.id), onANewDevice().keys)
    }

    @Test fun anErrorPageInsteadOfTheDeletionListStopsLeavingWithoutTheMarker() = runTest {
        val (purged, kept) = synced(note("a"), note("b"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        purge(purged.id)
        assertTrue(service().syncNotes(null).isSuccess)
        h.dav.deleteFile("/notes-e2ee/e2ee.json")

        h.dav.respond("/notes-e2ee/deletions.json", 200, "failed to get link", "GET")
        assertTrue(runCatching { service().disableEncryption() }.exceptionOrNull() is IOException)
        h.dav.respondNormally("/notes-e2ee/deletions.json")
        service().disableEncryption()
        assertTrue(service().syncNotes(null).isSuccess)

        assertEquals(setOf(kept.id), onANewDevice().keys)
    }

    /** Bearbeiten schlägt Löschen, auch wenn dieses Gerät die Änderung nicht kennt. */
    @Test fun leavingWithoutTheMarkerKeepsWhatWasWrittenAfterwards() = runTest {
        h.dav.clockAheadMs = -120_000
        val (purged, whilePaused) = synced(note("a"), note("b"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        purge(purged.id)
        assertTrue(service().syncNotes(null).isSuccess)
        h.dav.deleteFile("/notes-e2ee/e2ee.json")
        h.prefs.edit().putLong(Constants.KEY_LAST_SUCCESSFUL_SYNC, System.currentTimeMillis() - 60_000).apply()
        // Nach dem letzten Sync hier und vor dem Löschen, von einem Gerät, das schon umgestellt hat.
        h.dav.clockAheadMs = -30_000
        h.dav.putFile("/notes/${whilePaused.id}.json", whilePaused.copy(content = "later", updatedAt = whilePaused.updatedAt + 1).toJson())
        purge(whilePaused.id)
        h.dav.clockAheadMs = 60_000
        h.dav.putFile("/notes/${purged.id}.json", purged.copy(content = "later", updatedAt = purged.updatedAt + 60_000).toJson())

        service().disableEncryption()
        assertTrue(service().syncNotes(null).isSuccess)

        assertEquals(mapOf(purged.id to "later", whilePaused.id to "later"), onANewDevice())
    }

    @Test fun aDamagedDeletionListDoesNotBlockLeavingWithoutTheMarker() = runTest {
        val (kept) = synced(note("a"))
        assertEquals(MigrationStop.FINISHED, start().reason)
        h.dav.deleteFile("/notes-e2ee/e2ee.json")
        h.dav.putFile("/notes-e2ee/deletions.json", "damaged")

        service().disableEncryption()

        assertTrue(service().syncNotes(null).isSuccess)
        assertEquals(listOf(kept.id), h.storage.loadAllNotes().map { it.id })
    }

    /** Das Tablet hat seit dem endgültigen Löschen nicht mehr synchronisiert und stellt als Letztes um. */
    @Test fun aDeviceThatLeavesLateDoesNotUploadWhatWasPurged() = runTest {
        for (markerDeleted in listOf(false, true)) {
            val tablet = SyncHarness()
            tablet.enableMigration()
            tablet.useServerOf(h)
            val (purged, edited) = synced(note("a"), note("b"))
            assertEquals(MigrationStop.FINISHED, start().reason)
            val other = tablet.service(UnconfinedTestDispatcher(testScheduler))
            other.joinEncryption("test passphrase")
            assertTrue(other.syncNotes(null).isSuccess)
            purge(purged.id)
            purge(edited.id)
            assertTrue(service().syncNotes(null).isSuccess)
            // Auf dem Tablet noch nicht hochgeladen: Das darf nicht verschwinden.
            tablet.storage.updateNote(edited.id) { it.copy(content = "tablet edit", syncStatus = SyncStatus.PENDING) }
            if (markerDeleted) h.dav.deleteFile("/notes-e2ee/e2ee.json")
            service().disableEncryption()
            assertTrue(service().syncNotes(null).isSuccess)

            assertTrue(other.syncNotes(null).e2eeBlocked)
            other.disableEncryption()
            assertTrue(other.syncNotes(null).isSuccess)

            assertFalse("marker deleted: $markerDeleted", h.dav.exists("/notes/${purged.id}.json"))
            assertEquals(null, tablet.storage.loadNote(purged.id))
            assertEquals("tablet edit", tablet.storage.loadNote(edited.id)?.content)
            h.dav.deleteFile("/notes-e2ee/")
            h.dav.deleteFile("/notes-e2ee-assets/")
        }
    }
}
