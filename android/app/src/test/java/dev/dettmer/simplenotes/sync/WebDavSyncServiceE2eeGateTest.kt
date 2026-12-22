package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.backup.RestoreMode
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.noteimport.NotesImportWizard
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.NotificationHelper
import dev.dettmer.simplenotes.utils.SyncException
import io.mockk.verify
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
 * E2EE-Slice 1: Der echte Sync gegen [FakeWebDav]. Vorbelegt ist alles, was sonst schriebe:
 * eine PENDING-Notiz, eine wartende Server-Löschung, geänderte Ordner-Metadaten.
 */
class WebDavSyncServiceE2eeGateTest {
    private lateinit var h: SyncHarness
    private val note = Note(title = "Lokal", content = "geändert", deviceId = "test", syncStatus = SyncStatus.PENDING)
    private val gone = Note(title = "Weg", content = "x", deviceId = "test", syncStatus = SyncStatus.SYNCED)

    @Before fun setUp() = runBlocking {
        h = SyncHarness()
        h.storage.saveNote(note)
        h.dav.putFile("/notes/${gone.id}.json", gone.toJson())
        PendingServerDeletions(h.context).add(listOf(PendingServerDeletions.PendingDeletion(gone.id)))
        h.prefs.edit().putBoolean(Constants.KEY_FOLDERS_DIRTY, true).apply()
    }

    @After fun tearDown() = h.close()

    private fun lockServer() = h.dav.putFile(MARKER, """{"format":"simple-notes-e2ee","version":1}""")

    private fun TestScope.service() = h.service(UnconfinedTestDispatcher(testScheduler))

    @Test fun activeMigrationBlocksDirectAccessEvenWithoutMarker() = runTest {
        h.enableMigration()
        h.holdMigrationInSource()
        val service = service()
        val status = service.startMigration("test", dev.dettmer.simplenotes.crypto.RecoveryCode.generate())
        assertEquals(MigrationPhase.SOURCE, status.phase)
        h.dav.deleteFile(MARKER)
        h.dav.clearRequests()
        assertTrue(service.isServerLocked())
        assertTrue(service.testConnection().e2eeBlocked)
        assertFalse(service.restoreFromServer(RestoreMode.REPLACE).isSuccess)
        assertTrue(runCatching { service.manualMarkdownSync() }.exceptionOrNull() is SyncException)
        assertEquals(0, service.deleteQueuedFromServer(listOf(PendingServerDeletions.PendingDeletion(gone.id)), "any"))
        assertFalse(service.deleteServerFolderIfEmpty("old"))
        val resolver = SyncConflictResolver(h.context, h.storage, UnconfinedTestDispatcher(testScheduler))
        assertNull(resolver.fetchServerVersion(note.id))
        assertFalse(resolver.useServer(note.id))
        assertFalse(resolver.keepLocal(note.id))
        assertTrue(h.dav.requests.isEmpty())
    }

    private fun ops() = h.activityLog().map { it.op }

    private fun storedMarker() = h.prefs.getString(Constants.KEY_E2EE_BLOCKED_MARKER, null)

    @Test fun `active marker - one GET, no write, state and log once`() = runTest {
        lockServer()
        val service = service()

        val result = service.syncNotes(trigger = null)

        assertTrue(result.e2eeBlocked)
        assertFalse(result.isSuccess)
        assertEquals(listOf("GET $MARKER"), h.dav.requests)
        assertEquals(h.server.url(MARKER).toString(), storedMarker())
        assertEquals(listOf(ActivityLog.Op.SYNC_BLOCKED), ops())
        assertEquals(SyncStatus.PENDING, h.storage.loadNote(note.id)?.syncStatus)

        // Zweiter gesperrter Lauf: wieder nur der GET, kein zweiter Protokolleintrag
        h.dav.clearRequests()
        assertTrue(service.syncNotes(trigger = null).e2eeBlocked)
        assertEquals(listOf("GET $MARKER"), h.dav.requests)
        assertEquals(listOf(ActivityLog.Op.SYNC_BLOCKED), ops())
        verify(exactly = 1) { NotificationHelper.showE2eeBlockedNotification(any(), any()) }
    }

    @Test fun `missing marker - GET first, then the normal sync`() = runTest {
        val result = service().syncNotes(trigger = null)

        assertTrue(result.isSuccess)
        assertEquals("GET $MARKER", h.dav.requests.first())
        assertTrue(h.dav.exists("/notes/${note.id}.json"))
        assertFalse(h.dav.exists("/notes/${gone.id}.json"))
        assertNull(storedMarker())
    }

    @Test fun `probe errors fail the run without writing or changing state`() = runTest {
        for (code in listOf(500, 429, 401)) {
            h.dav.respond(MARKER, code)
            h.dav.clearRequests()

            val result = service().syncNotes(trigger = null)

            assertFalse("$code", result.isSuccess)
            assertFalse("$code", result.e2eeBlocked)
            assertEquals("$code", listOf("GET $MARKER"), h.dav.requests)
            assertNull("$code", storedMarker())
        }
        // 401 bleibt ein Auth-Fehler
        assertEquals(h.context.getString(R.string.sync_error_auth_failed), h.activityLog().last().err)
        assertFalse(ActivityLog.Op.SYNC_BLOCKED in ops())
    }

    @Test fun `marker removed - state cleared, unblocked logged, pending note uploaded`() = runTest {
        lockServer()
        val service = service()
        service.syncNotes(trigger = null)
        h.dav.respond(MARKER, 404)

        val result = service.syncNotes(trigger = null)

        assertTrue(result.isSuccess)
        assertNull(storedMarker())
        assertEquals(listOf(ActivityLog.Op.SYNC_BLOCKED, ActivityLog.Op.SYNC_UNBLOCKED), ops().take(2))
        assertTrue(h.dav.exists("/notes/${note.id}.json"))
        verify(exactly = 1) { NotificationHelper.dismissNotification(any(), NotificationHelper.E2EE_BLOCKED_NOTIFICATION_ID) }
    }

    @Test fun `switching away from a blocked folder clears the state without an unblocked entry`() = runTest {
        lockServer()
        val service = service()
        service.syncNotes(trigger = null)
        h.prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "other").apply()
        assertFalse(service.isE2eeBlocked())

        assertTrue(service.syncNotes(trigger = null).isSuccess)

        assertNull(storedMarker())
        assertFalse(ActivityLog.Op.SYNC_UNBLOCKED in ops())
        // Die Benachrichtigung des alten Ordners stimmt nicht mehr, sie geht still weg.
        verify(exactly = 1) { NotificationHelper.dismissNotification(any(), NotificationHelper.E2EE_BLOCKED_NOTIFICATION_ID) }
    }

    /** Der Debug-Schalter aus Slice 3: Die Notizen lagen in `<sf>-e2ee/`, in `<sf>/` fehlen sie. */
    @Test fun `the old slice 3 debug switch is turned off once and everything uploads again`() = runTest {
        val service = service()
        service.syncNotes(trigger = null)
        h.dav.deleteFile("/notes/${note.id}.json")
        val other = Note(title = "Andere", content = "x", deviceId = "test")
        h.dav.putFile("/notes/${other.id}.json", other.toJson())
        h.prefs.edit().putBoolean("debug_e2ee_layout", true).apply()

        assertTrue(service.syncNotes(trigger = null).isSuccess)

        assertTrue(h.dav.exists("/notes/${note.id}.json"))
        assertNull(h.storage.loadNote(note.id)!!.trashedAt)
        assertFalse(h.prefs.contains("debug_e2ee_layout"))
    }

    @Test fun `blocked counts as unsynced change even without server check`() = runTest {
        val service = service()
        service.syncNotes(trigger = null)
        h.prefs.edit().putBoolean(Constants.KEY_ALWAYS_CHECK_SERVER, false).apply()
        assertFalse(service.hasUnsyncedChanges())

        lockServer()
        service.syncNotes(trigger = null)

        assertTrue(service.hasUnsyncedChanges())
    }

    @Test fun `restore refuses before deleting anything and records nothing`() = runTest {
        lockServer()

        val result = service().restoreFromServer(RestoreMode.REPLACE)

        assertFalse(result.isSuccess)
        assertEquals(h.context.getString(R.string.restore_e2ee_blocked), result.errorMessage)
        assertEquals(listOf("GET $MARKER"), h.dav.requests)
        assertEquals(note, h.storage.loadNote(note.id))
        assertNull(storedMarker())
        assertTrue(ops().isEmpty())
        verify(exactly = 0) { NotificationHelper.showE2eeBlockedNotification(any(), any()) }
    }

    // ── Direktpfade außerhalb des Syncs: frisch, ein GET pro Aktion, fail-closed, kein Zustand ──

    @Test fun `isServerLocked fails closed`() = runTest {
        val service = service()
        assertFalse(service.isServerLocked())
        h.dav.respond(MARKER, 500)
        assertTrue(service.isServerLocked())
        h.dav.respond(MARKER, 200, """{"format":"simple-notes-e2ee"}""")
        assertTrue(service.isServerLocked())
        assertEquals(List(3) { "GET $MARKER" }, h.dav.requests)
        assertNull(storedMarker())
    }

    @Test fun `markdown export and manual markdown sync refuse before writing`() = runTest {
        lockServer()
        val service = service()

        val export = runCatching { service.exportAllNotesToMarkdown(h.server.url("/").toString(), "user", "pw") }
        val manual = runCatching { service.manualMarkdownSync() }

        assertTrue(export.exceptionOrNull() is SyncException)
        assertTrue(manual.exceptionOrNull() is SyncException)
        assertEquals(List(2) { "GET $MARKER" }, h.dav.requests)
    }

    @Test fun `connection test reports the block without writing`() = runTest {
        lockServer()

        val result = service().testConnection()

        assertTrue(result.isSuccess)
        assertEquals(h.context.getString(R.string.test_connection_e2ee_blocked), result.infoMessage)
        assertTrue(h.dav.writes().isEmpty())
        assertNull(storedMarker())
    }

    @Test fun `conflict resolver does not hand out the stale plaintext version`() = runTest {
        h.dav.putFile("/notes/${note.id}.json", note.copy(content = "Server").toJson())
        val resolver = SyncConflictResolver(h.context, h.storage, UnconfinedTestDispatcher(testScheduler))
        assertNotNull(resolver.fetchServerVersion(note.id))

        lockServer()

        assertNull(resolver.fetchServerVersion(note.id))
        assertFalse(resolver.useServer(note.id))
        assertEquals("geändert", h.storage.loadNote(note.id)?.content)
    }

    @Test fun `import wizard never offers the e2ee folder`() = runTest {
        lockServer()
        h.dav.putFile("/other/a.json", """{"title":"Fremd","content":"x"}""")
        val webdav = service().getOrCreateWebDavClient()!!

        val names = NotesImportWizard(h.storage, h.context).scanWebDavFolder(webdav, h.server.url("/").toString()).map { it.name }

        assertTrue("other/a.json" in names)
        assertTrue(names.none { it.startsWith("notes-e2ee/") })
    }

    // ── E2EE-Slice 4: mit Schlüssel weiter, sonst anhalten mit eigenem Grund ──

    @Test fun `with the key the sync runs encrypted and lifts an earlier block`() = runTest {
        h.dav.putFile(MARKER, TEST_MARKER)
        val service = service()
        assertTrue(service.syncNotes(trigger = null).e2eeBlocked)

        h.encrypt(markerOn = null)
        val result = service.syncNotes(trigger = null)

        assertTrue(result.isSuccess)
        assertNull(storedMarker())
        assertEquals(listOf(ActivityLog.Op.SYNC_BLOCKED, ActivityLog.Op.SYNC_UNBLOCKED), ops().take(2))
        assertEquals("e2ee_active", h.activityLog()[1].why)
        assertEquals(R.string.activity_op_sync_access_restored, E2eeGate.unblockedMessage(h.activityLog()[1].why))
        assertEquals("geändert", Note.fromJson(h.serverNote(note.id)!!)!!.content)
        assertEquals(emptyList<String>(), h.dav.writes().filter { it.contains(" /notes/") })
    }

    @Test fun `a key that does not fit the marker unlocks nothing`() = runTest {
        h.encrypt(key = ByteArray(TEST_KEY.size) { 1 })

        val result = service().syncNotes(trigger = null)

        assertTrue(result.e2eeBlocked)
        assertEquals(h.context.getString(R.string.sync_e2ee_locked_short), result.errorMessage)
        assertEquals(listOf("GET $MARKER"), h.dav.requests)
    }

    /** Sonst reichte dem Serverbetreiber ein DELETE, und das Gerät schriebe wieder Klartext. */
    @Test fun `marker removed by hand - the device with the key writes nothing and says why`() = runTest {
        h.encrypt()
        val service = service()
        assertTrue(service.syncNotes(trigger = null).isSuccess)
        h.storage.updateNote(note.id) { it.copy(content = "neu", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        h.dav.deleteFile(MARKER)
        h.dav.clearRequests()

        val result = service.syncNotes(trigger = null)

        assertTrue(result.e2eeBlocked)
        assertEquals(h.context.getString(R.string.sync_e2ee_marker_gone_short), result.errorMessage)
        assertEquals(listOf("GET $MARKER"), h.dav.requests)
        val why = E2eeGate.blockedWhy(h.prefs, SyncUrlBuilder(h.prefs))
        assertEquals("e2ee_marker_gone", why)
        assertEquals(why, h.activityLog().last().why)
        assertEquals(R.string.sync_e2ee_marker_gone_long, E2eeGate.blockedMessage(why, long = true))
        assertEquals(listOf("GET $MARKER"), h.dav.requests)
        assertTrue(service.isServerLocked())
        verify { NotificationHelper.showE2eeBlockedNotification(any(), R.string.sync_e2ee_marker_gone_long) }
        assertEquals(
            h.context.getString(R.string.test_connection_e2ee_marker_gone),
            service().testConnection().infoMessage
        )

        h.dav.putFile(MARKER, TEST_MARKER)
        assertTrue(service.syncNotes(trigger = null).isSuccess)
        val resumed = h.activityLog().single { it.op == ActivityLog.Op.SYNC_UNBLOCKED }
        assertEquals(why, resumed.why)
        assertEquals(R.string.activity_op_sync_marker_restored, E2eeGate.unblockedMessage(resumed.why))
        assertNull(h.prefs.getString(Constants.KEY_E2EE_BLOCKED_WHY, null))
    }

    @Test fun `a marker of a newer version halts`() = runTest {
        h.encrypt()
        h.dav.putFile(MARKER, TEST_MARKER.replace("\"version\":1", "\"version\":2"))

        assertTrue(service().syncNotes(trigger = null).e2eeBlocked)
        assertEquals(listOf("GET $MARKER"), h.dav.requests)
    }

    @Test fun `a change of reason updates a blocked folder without duplicate entries`() = runTest {
        lockServer()
        val service = service()
        service.syncNotes(trigger = null)
        h.dav.putFile(MARKER, """{"format":"simple-notes-e2ee","version":2}""")
        repeat(2) { assertTrue(service.syncNotes(trigger = null).e2eeBlocked) }
        assertEquals(listOf("e2ee_active", "e2ee_newer_version"), h.activityLog().map { it.why })
        val why = E2eeGate.blockedWhy(h.prefs, SyncUrlBuilder(h.prefs))
        assertEquals(R.string.sync_e2ee_newer_version_short, E2eeGate.blockedMessage(why))
        h.encrypt()
        assertTrue(service.syncNotes(trigger = null).isSuccess)
        val resumed = h.activityLog().single { it.op == ActivityLog.Op.SYNC_UNBLOCKED }
        assertEquals(R.string.activity_op_sync_version_supported, E2eeGate.unblockedMessage(resumed.why))
    }

    @Test fun `restore refuses even with the key`() = runTest {
        h.encrypt()

        val result = service().restoreFromServer(RestoreMode.REPLACE)

        assertFalse(result.isSuccess)
        assertEquals(note, h.storage.loadNote(note.id))
    }

    // ── Der Lauf ist schon durchs Gate, wenn ein anderes Gerät ausschaltet und aufräumt ──

    /** Nur beim ersten Mal und unmittelbar bevor [request] bearbeitet wird. */
    private fun justBefore(request: String, action: () -> Unit) {
        h.dav.beforeRequest = {
            if (it == request) {
                h.dav.beforeRequest = null
                action()
            }
        }
    }

    /** Wie `E2eeSwitch.disable()` auf dem anderen Gerät. */
    private fun turnOffElsewhere() {
        h.dav.deleteFile("/notes-e2ee/")
        h.dav.deleteFile(ASSETS)
    }

    private suspend fun assertStoppedWithoutTrace(result: SyncResult, open: Note) {
        assertEquals(emptyList<String>(), h.dav.requests.filter { it.startsWith("MKCOL") })
        // Schon ein leerer Rest löst beim nächsten Einschalten die Frage nach alten verschlüsselten Notizen aus.
        assertFalse(h.dav.exists("/notes-e2ee/"))
        assertFalse(h.dav.exists(ASSETS))
        assertEquals(open, h.storage.loadNote(open.id))
        assertFalse(ActivityLog.Op.CONFLICT in ops())
        assertTrue(result.e2eeBlocked)
        assertEquals(h.context.getString(R.string.sync_e2ee_marker_gone_short), result.errorMessage)
        assertEquals("e2ee_marker_gone", E2eeGate.blockedWhy(h.prefs, SyncUrlBuilder(h.prefs)))
    }

    @Test fun `turned off elsewhere during a sync - a new note does not bring the folders back`() = runTest {
        h.encrypt()
        h.dav.putFile("${ASSETS}old.png", "x")
        assertTrue(service().syncNotes(trigger = null).isSuccess)
        val fresh = Note(title = "Neu", content = "x", deviceId = "test", syncStatus = SyncStatus.PENDING)
        h.storage.saveNote(fresh)
        justBefore("PUT /notes-e2ee/${fresh.id}.json", ::turnOffElsewhere)

        val result = service().syncNotes(trigger = null)

        assertStoppedWithoutTrace(result, open = fresh)
        assertEquals(SyncStatus.SYNCED, h.storage.loadNote(note.id)?.syncStatus)
    }

    /** Mit `If-Match` antwortet Nextcloud 412 statt 404. Geändert hat die Notiz dort niemand. */
    @Test fun `turned off elsewhere during a sync - an edited note is no conflict`() = runTest {
        h.encrypt()
        assertTrue(service().syncNotes(trigger = null).isSuccess)
        val edited = note.copy(content = "neu", updatedAt = note.updatedAt + 1)
        h.storage.saveNote(edited)
        justBefore("PUT /notes-e2ee/${note.id}.json", ::turnOffElsewhere)

        val result = service().syncNotes(trigger = null)

        assertStoppedWithoutTrace(result, open = edited)
    }

    @Test fun `turned off elsewhere during a sync - the image folder is not created again`() = runTest {
        h.encrypt()
        assertTrue(service().syncNotes(trigger = null).isSuccess)
        AssetStore(h.context, freeBytes = { Long.MAX_VALUE / 2 }).saveAssetAs("png".toByteArray(), IMAGE)
        val fresh = Note(title = "Bild", content = "![](.assets/$IMAGE)", deviceId = "test", syncStatus = SyncStatus.PENDING)
        h.storage.saveNote(fresh)
        justBefore("HEAD $ASSETS", ::turnOffElsewhere)

        val result = service().syncNotes(trigger = null)

        assertStoppedWithoutTrace(result, open = fresh)
    }

    @Test fun `edited elsewhere during a sync stays a conflict while the marker is there`() = runTest {
        h.encrypt()
        assertTrue(service().syncNotes(trigger = null).isSuccess)
        h.storage.updateNote(note.id) { it.copy(content = "neu", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        val path = "/notes-e2ee/${note.id}.json"
        val theirs = note.copy(content = "anderswo", updatedAt = note.updatedAt + 2, syncStatus = SyncStatus.SYNCED)
        justBefore("PUT $path") {
            h.dav.putFile(path, E2eeCrypto.seal(TEST_KEY, E2eeCrypto.noteContext(note.id), theirs.toJson().toByteArray()))
        }

        val result = service().syncNotes(trigger = null)

        assertTrue(result.isSuccess)
        assertEquals(SyncStatus.CONFLICT, h.storage.loadNote(note.id)?.syncStatus)
        assertEquals("anderswo", Note.fromJson(h.serverNote(note.id)!!)!!.content)
    }

    /** Dort wird der fehlende Ordner im selben Lauf neu angelegt, und die Prüfung bleibt bei einem Request. */
    @Test fun `in the plain layout a lost folder and a 412 cost no second marker check`() = runTest {
        assertTrue(service().syncNotes(trigger = null).isSuccess)
        h.storage.updateNote(note.id) { it.copy(content = "neu", updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING) }
        val fresh = Note(title = "Neu", content = "x", deviceId = "test", syncStatus = SyncStatus.PENDING)
        h.storage.saveNote(fresh)
        h.dav.clearRequests()
        // Nur ein Upload zur selben Zeit, sonst wäre offen, welcher PUT zuerst ankommt.
        h.prefs.edit().putInt(Constants.KEY_MAX_PARALLEL_CONNECTIONS, 1).apply()
        h.dav.beforeRequest = {
            if (it.startsWith("PUT /notes/")) {
                h.dav.beforeRequest = null
                h.dav.deleteFile("/notes/")
            }
        }

        assertTrue(service().syncNotes(trigger = null).isSuccess)

        assertTrue(h.dav.exists("/notes/${fresh.id}.json"))
        assertEquals(1, h.dav.requests.count { it == "GET $MARKER" })
    }

    private companion object {
        const val MARKER = "/notes-e2ee/e2ee.json"
        const val ASSETS = "/notes-e2ee-assets/"
        const val IMAGE = "0123456789abcdef.png"
    }
}
