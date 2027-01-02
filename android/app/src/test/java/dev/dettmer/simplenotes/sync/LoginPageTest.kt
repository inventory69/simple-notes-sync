package dev.dettmer.simplenotes.sync

import android.webkit.MimeTypeMap
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.backup.RestoreMode
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.sync.webdav.NotWebDavException
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Eine Anmeldeseite vor dem Server, die ohne Umleitung auf alles mit 200 antwortet. */
class LoginPageTest {
    /** Die erste ist gültiges XML und sah aus wie ein leerer Ordner. */
    private val pages = listOf("<html><body>Login</body></html>", "<!DOCTYPE html><html><br>Login", "")
    private val message = "R:${R.string.sync_error_login_page}"

    /** Lässt [before] Anfragen durch, dann antwortet die Seite. Zählt, wie oft. */
    private class Page(
        private val h: SyncHarness,
        private val page: String,
        private var before: Int = 0,
        private val redirects: Boolean = false
    ) : Dispatcher() {
        var answers = 0

        @Synchronized override fun dispatch(request: RecordedRequest): MockResponse {
            if (before-- > 0) return h.dav.dispatch(request)
            answers++
            val toPage = redirects && request.path != "/login"
            return if (toPage) MockResponse().setResponseCode(302).setHeader("Location", "/login") else MockResponse().setBody(page)
        }
    }

    private suspend fun withDevice(block: suspend (SyncHarness) -> Unit) {
        val h = SyncHarness()
        try {
            block(h)
        } finally {
            h.close()
        }
    }

    private suspend fun SyncHarness.write(title: String) =
        Note(title = title, content = title, deviceId = "test", syncStatus = SyncStatus.PENDING).also { storage.saveNote(it) }

    /** Wo die Seite auch auftaucht: Ist sie wieder weg, ist jede Änderung angekommen. */
    @Test fun `a login page costs nothing, whenever it appears`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        for (page in pages) {
            var before = 0
            do {
                var reached = false
                withDevice { h ->
                    val case = "${page.take(9)} after $before"
                    val edited = h.write("Edited")
                    val purged = h.write("Purged")
                    assertTrue(h.service(dispatcher).syncNotes(trigger = null).isSuccess)
                    h.storage.saveNote(edited.copy(content = "neu", updatedAt = edited.updatedAt + 1, syncStatus = SyncStatus.PENDING))
                    val new = h.write("New").copy(folderName = "Work").also { h.storage.saveNote(it) }
                    h.storage.deleteNote(purged.id)
                    PendingServerDeletions(h.context).add(listOf(PendingDeletion(purged.id)))

                    val inFront = Page(h, page, before)
                    h.server.dispatcher = inFront
                    val blocked = h.service(dispatcher).syncNotes(trigger = null)
                    reached = inFront.answers > 0
                    if (before == 0) assertEquals(case, message, blocked.errorMessage)

                    h.server.dispatcher = h.dav
                    repeat(2) { assertTrue(case, h.service(dispatcher).syncNotes(trigger = null).isSuccess) }
                    for ((id, path, content) in listOf(
                        Triple(edited.id, "/notes/${edited.id}.json", "neu"),
                        Triple(new.id, "/notes/Work/${new.id}.json", "New")
                    )) {
                        val note = h.storage.loadNote(id)
                        assertEquals(case, content, note?.content)
                        assertNull(case, note?.trashedAt)
                        assertEquals(case, SyncStatus.SYNCED, note?.syncStatus)
                        assertTrue(case, h.dav.text(path).orEmpty().contains("\"$content\""))
                    }
                    assertFalse(case, h.dav.exists("/notes/${purged.id}.json"))
                    assertTrue(case, h.dav.text("/notes/deletions.json").orEmpty().contains(purged.id))
                }
                before++
            } while (reached)
            assertTrue("$before", before > MIN_REQUESTS)
        }
    }

    @Test fun `a login page cannot say that the folder is not encrypted`() = runTest {
        for (page in pages) {
            for (hasKey in listOf(false, true)) {
                withDevice { h ->
                    h.write("Geheim")
                    if (hasKey) h.encrypt() else h.dav.putFile("/notes-e2ee/e2ee.json", TEST_MARKER)
                    // Nur die Prüfung trifft noch auf die Seite, danach ist der Server wieder da.
                    h.server.dispatcher = object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest) =
                            if (request.path!!.endsWith("e2ee.json")) MockResponse().setBody(page) else h.dav.dispatch(request)
                    }
                    val result = h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
                    assertEquals("$page $hasKey", message, result.errorMessage)
                    assertFalse("$page $hasKey", result.e2eeBlocked)
                    assertEquals("$page $hasKey", emptyList<String>(), h.dav.writes())
                }
            }
        }
    }

    /** Die Einstellungen sagten sonst dauerhaft, der Server sei nicht erreichbar und man solle online gehen. */
    @Test fun `the settings recognise a login page`() = runTest {
        for (redirects in listOf(false, true)) {
            withDevice { h ->
                h.encrypt()
                h.server.dispatcher = Page(h, pages.first(), redirects = redirects)
                val state = runCatching { h.service(UnconfinedTestDispatcher(testScheduler)).e2eeState() }
                assertTrue("$redirects $state", state.exceptionOrNull() is NotWebDavException)

                h.server.dispatcher = h.dav
                h.dav.offline = true
                assertNull(h.service(UnconfinedTestDispatcher(testScheduler)).e2eeState())
            }
        }
    }

    /** Manche Server haben auch für fehlende Dateien eine Seite mit 200. Die Nachfrage beantworten sie richtig. */
    @Test fun `a server with a page for missing files still syncs`() = runTest {
        withDevice { h ->
            val note = h.write("Notiz")
            h.server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = h.dav.dispatch(request).let {
                    if (request.method == "GET" && request.path!!.endsWith("e2ee.json")) MockResponse().setBody("<html>Not found") else it
                }
            }
            assertTrue(h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null).isSuccess)
            assertEquals(SyncStatus.SYNCED, h.storage.loadNote(note.id)?.syncStatus)
        }
    }

    @Test fun `replacing and switching delete nothing behind a login page`() = runTest {
        for (page in pages) {
            for (emptyIsSuccess in listOf(false, true)) {
                withDevice { h ->
                    val note = h.write("Hier")
                    h.server.dispatcher = Page(h, page)
                    val service = h.service(UnconfinedTestDispatcher(testScheduler))
                    val result = service.restoreFromServer(RestoreMode.REPLACE, emptyIsSuccess)
                    assertFalse(result.isSuccess)
                    assertEquals(message, result.errorMessage)
                    assertEquals(note, h.storage.loadNote(note.id))
                    assertFalse(service.testConnection().isSuccess)
                }
            }
        }
    }

    private enum class Change(val encrypts: Boolean) { ON(true), ABORT(false), OFF(false), JOIN(true), BACK(false) }

    /** Diese fünf fassen den ganzen Bestand an. Gemeldet wird die Seite, nicht kaputte Notizen oder eine falsche Passphrase. */
    @Test fun `a login page costs nothing while encryption is turned on`() = changes(Change.ON)

    @Test fun `a login page costs nothing while turning on is aborted`() = changes(Change.ABORT)

    @Test fun `a login page costs nothing while encryption is turned off`() = changes(Change.OFF)

    @Test fun `a login page costs nothing while a device joins`() = changes(Change.JOIN)

    /** Der erste Sync nach dem Ausschalten gleicht alles neu mit dem Klartext ab. */
    @Test fun `a login page causes no conflicts in the first sync after turning off`() = changes(Change.BACK)

    private fun changes(change: Change) = runTest(timeout = 5.minutes) {
        var before = 0
        do {
            var reached = false
            // Abwechselnd mit und ohne Umleitung, jede Stelle kostet eine ganze Umstellung.
            withDevice { h -> reached = interrupted(h, change, before, redirects = before % 2 == 1) }
            before++
        } while (reached)
        assertTrue("$change $before", before > 2)
    }

    /** @return ob die Seite nach [before] Anfragen noch zu sehen war. */
    private suspend fun TestScope.interrupted(h: SyncHarness, change: Change, before: Int, redirects: Boolean): Boolean {
        val case = "$change after $before, redirects $redirects"
        fun service() = h.service(UnconfinedTestDispatcher(testScheduler))
        stubSlowAndMissing(h)
        val image = AssetStore(h.context, freeBytes = { Long.MAX_VALUE / 2 }).saveAsset("png".toByteArray(), "png")
        val notes = listOf(h.write("Eins"), h.write("Zwei ![](.assets/$image)"))
        assertTrue(case, service().syncNotes(trigger = null).isSuccess)
        val held = if (change == Change.ABORT) h.holdMigrationInSource() else null
        if (change != Change.ON) act(h, Change.ON, service())
        if (change == Change.JOIN) E2eeKeyStore(h.context).clear()
        if (change == Change.BACK) act(h, Change.OFF, service())

        val inFront = Page(h, pages.first(), before, redirects)
        h.server.dispatcher = inFront
        val reason = try {
            act(h, change, service())
        } catch (_: NotWebDavException) {
            MigrationStop.LOGIN_PAGE
        }
        // Unit: Ausschalten gelingt auch, wenn nur das Löschen der verschlüsselten Bilder scheitert. Der Sync meldet selbst.
        if (inFront.answers > 0 && reason != Unit) assertEquals(case, MigrationStop.LOGIN_PAGE, reason)
        // Ist der verschlüsselte Ordner schon gelöscht, hat auch das Gerät umgestellt und meldet keinen Fehler.
        if (change == Change.OFF && !h.dav.exists("/notes-e2ee/")) assertTrue(case, reason == Unit && h.isDone(change))

        // Die Seite ist weg: noch einmal, falls es nicht durchlief, und alles ist da.
        h.server.dispatcher = h.dav
        held?.let(h.dav::respondNormally)
        if (!h.isDone(change)) act(h, change, service())
        assertTrue(case, h.isDone(change))
        assertTrue(case, service().syncNotes(trigger = null).isSuccess)
        h.assertComplete(case, notes, image, encrypted = change.encrypts)
        return inFront.answers > 0
    }

    private fun stubSlowAndMissing(h: SyncHarness) {
        h.enableMigration()
        mockkStatic(MimeTypeMap::class)
        every { MimeTypeMap.getSingleton() } returns mockk { every { getMimeTypeFromExtension(any()) } returns "image/png" }
        // Die echte Ableitung dauert je Aufruf eine halbe Sekunde.
        mockkObject(E2eeCrypto)
        every { E2eeCrypto.kek(any(), any(), any()) } returns ByteArray(32)
    }

    private suspend fun act(h: SyncHarness, change: Change, service: WebDavSyncService): Any = when (change) {
        Change.ON ->
            if (E2eeGate.migrating(h.context)) {
                service.resumeMigration().reason
            } else {
                service.startMigration(PASSPHRASE, RecoveryCode.generate()).reason
            }
        Change.ABORT -> service.abortMigration().reason
        Change.OFF -> service.disableEncryption()
        Change.JOIN -> checkNotNull(service.joinEncryption(PASSPHRASE))
        Change.BACK -> service.syncNotes(trigger = null).let { }
    }

    private fun SyncHarness.isDone(change: Change): Boolean {
        val urls = SyncUrlBuilder(prefs)
        val hasKey = E2eeKeyStore(context).load(urls.getServerUrl()!!, "notes") != null
        return !E2eeGate.migrating(context) && urls.e2eeLayout == change.encrypts && hasKey == change.encrypts
    }

    private suspend fun SyncHarness.assertComplete(case: String, notes: List<Note>, image: String, encrypted: Boolean) {
        val folder = if (encrypted) "/notes-e2ee" else "/notes"
        for (note in notes) {
            val local = storage.loadNote(note.id)
            assertEquals(case, note.content, local?.content)
            assertNull(case, local?.trashedAt)
            assertEquals(case, SyncStatus.SYNCED, local?.syncStatus)
            assertTrue(case, dav.exists("$folder/${note.id}.json"))
        }
        assertTrue(case, dav.exists("$folder-assets/$image"))
        assertEquals(case, encrypted, dav.exists("/notes-e2ee/e2ee.json"))
    }

    private companion object {
        const val PASSPHRASE = "test passphrase"

        /** So viele Anfragen hat ein Sync mit Änderungen mindestens, sonst prüft die Schleife nichts. */
        const val MIN_REQUESTS = 6
    }
}
