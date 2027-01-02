package dev.dettmer.simplenotes.sync

import android.content.Context
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.backup.RestoreMode
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.sync.webdav.RedirectException
import dev.dettmer.simplenotes.utils.Constants
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Was eine Umleitung im ganzen Sync, beim Restore und im Konflikt anrichten darf: nichts geht verloren. */
class RedirectSyncTest : RedirectTestBase() {
    private suspend fun SyncHarness.edit(id: String, content: String) = storage.loadNote(id)!!.let {
        storage.saveNote(it.copy(content = content, updatedAt = it.updatedAt + 1, syncStatus = SyncStatus.PENDING))
    }

    private suspend fun withSyncedNote(block: suspend (SyncHarness, Note) -> Unit) {
        val h = SyncHarness()
        try {
            val note = Note(title = "Titel", content = "alt", deviceId = "test", syncStatus = SyncStatus.PENDING)
            h.storage.saveNote(note)
            block(h, note)
        } finally {
            h.close()
        }
    }

    @Test fun `an edit arrives when the server redirects to https`() = runTest {
        withSyncedNote { h, note ->
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            assertTrue(h.service(dispatcher).syncNotes(trigger = null).isSuccess)
            val secure = start(https = true) { h.dav.dispatch(it) }
            h.server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse().setResponseCode(301).addHeader("Location", secure.at(request.path!!))
            }
            TrustedCertificate.trust(h.prefs, h.server.url("/").toString(), pin)

            h.edit(note.id, "neu")
            val result = h.service(dispatcher).syncNotes(trigger = null)

            assertTrue(result.isSuccess)
            assertEquals(0, result.uploadFailedCount)
            assertEquals(SyncStatus.SYNCED, h.storage.loadNote(note.id)?.syncStatus)
            assertTrue(h.dav.text("/notes/${note.id}.json").orEmpty().contains("\"neu\""))
        }
    }

    @Test fun `a redirect to another server stops the sync and keeps the edit`() = runTest {
        withSyncedNote { h, note ->
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            h.service(dispatcher).syncNotes(trigger = null)
            val other = startWebDav()
            h.server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse().setResponseCode(308).addHeader("Location", other.at(request.path!!))
            }

            h.edit(note.id, "neu")
            val result = h.service(dispatcher).syncNotes(trigger = null)
            val test = h.service(dispatcher).testConnection()

            assertEquals("R:${R.string.sync_error_redirect}", result.errorMessage)
            assertEquals("R:${R.string.sync_error_redirect}", test.errorMessage)
            assertEquals(SyncStatus.PENDING, h.storage.loadNote(note.id)?.syncStatus)
            assertEquals("neu", h.storage.loadNote(note.id)?.content)
            val arrived = List(other.requestCount) { other.takeRequest() }
            assertTrue(arrived.all { it.method in reads && it.getHeader("Authorization") == null })
        }
    }

    @Test fun `a login page stops the sync and no note is lost`() = runTest {
        for (code in listOf(302, 307)) {
            withSyncedNote { h, note ->
                val dispatcher = UnconfinedTestDispatcher(testScheduler)
                h.service(dispatcher).syncNotes(trigger = null)
                h.server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = if (request.path == "/login") {
                        MockResponse().setBody("<html><body>Login</body></html>")
                    } else {
                        MockResponse().setResponseCode(code).addHeader("Location", "/login")
                    }
                }
                h.edit(note.id, "neu")
                val fresh = Note(title = "Frisch", content = "frisch", deviceId = "test", syncStatus = SyncStatus.PENDING)
                h.storage.saveNote(fresh)

                val blocked = h.service(dispatcher).syncNotes(trigger = null)
                val test = h.service(dispatcher).testConnection()
                assertEquals("R:${R.string.sync_error_redirect_page}", blocked.errorMessage)
                assertEquals("R:${R.string.sync_error_redirect_page}", test.errorMessage)

                h.server.dispatcher = h.dav
                assertTrue(h.service(dispatcher).syncNotes(trigger = null).isSuccess)
                for ((id, content) in listOf(note.id to "neu", fresh.id to "frisch")) {
                    assertEquals(content, h.storage.loadNote(id)?.content)
                    assertEquals(SyncStatus.SYNCED, h.storage.loadNote(id)?.syncStatus)
                    assertTrue(h.dav.text("/notes/$id.json").orEmpty().contains("\"$content\""))
                }
            }
        }
    }

    /** Der Server von [h] leitet um, was [to] nennt, sonst antwortet er normal. */
    private fun redirectSome(h: SyncHarness, to: (RecordedRequest) -> String?) {
        h.server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = to(request)?.let { redirect(it, 307) } ?: h.dav.dispatch(request)
        }
    }

    private val redirectPage = "R:${R.string.sync_error_redirect_page}"

    @Test fun `folders on the server survive when another server cannot find their list`() = runTest {
        withSyncedNote { h, _ ->
            val list = """[{"name":"Work","updatedAt":5}]"""
            h.dav.putFile("/notes/folders.json", list)
            h.prefs.edit().putBoolean(Constants.KEY_FOLDERS_DIRTY, true).apply()
            val storage = start { MockResponse().setResponseCode(404) }
            redirectSome(h) { storage.at("/blob").takeIf { _ -> it.method == "GET" && it.path!!.endsWith("folders.json") } }

            h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
            assertEquals(list, h.dav.text("/notes/folders.json"))
        }
    }

    @Test fun `only the own server can say that the folder is not encrypted`() = runTest {
        val storage = start {
            when (it.path) {
                "/login" -> MockResponse().setBody("<html>Login</html>")
                "/marker" -> MockResponse().setBody(TEST_MARKER)
                else -> MockResponse().setResponseCode(404)
            }
        }
        for (page in listOf("/gone", "/login")) {
            for (hasKey in listOf(false, true)) {
                withSyncedNote { h, _ ->
                    if (hasKey) h.encrypt() else h.dav.putFile("/notes-e2ee/e2ee.json", TEST_MARKER)
                    redirectSome(h) { storage.at(page).takeIf { _ -> it.path!!.endsWith("e2ee.json") } }

                    val result = h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
                    assertEquals("$page $hasKey", redirectPage, result.errorMessage)
                    assertFalse("$page $hasKey", result.e2eeBlocked)
                    assertEquals("$page $hasKey", emptyList<String>(), h.dav.writes())
                }
            }
        }
        // Gefunden zählt er auch von dort.
        withSyncedNote { h, _ ->
            redirectSome(h) { storage.at("/marker").takeIf { _ -> it.path!!.endsWith("e2ee.json") } }
            assertTrue(h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null).e2eeBlocked)
        }
    }

    @Test fun `a sync whose files are all refused is no success`() = runTest {
        withSyncedNote { h, note ->
            val storage = start { MockResponse().setResponseCode(401) }
            val fresh = Note(title = "Neu", content = "neu", deviceId = "other", syncStatus = SyncStatus.SYNCED)
            h.dav.putFile("/notes/${fresh.id}.json", fresh.toJson())
            redirectSome(h) { storage.at("/blob").takeIf { _ -> it.method == "GET" && it.path!!.endsWith("${fresh.id}.json") } }

            val result = h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(trigger = null)
            assertFalse(result.isSuccess)
            assertEquals(redirectPage, result.errorMessage)
            assertEquals(SyncStatus.SYNCED, h.storage.loadNote(note.id)?.syncStatus)
        }
    }

    @Test fun `switching to a server that redirects keeps the notes`() = runTest {
        withSyncedNote { h, note ->
            val other = startWebDav()
            redirectSome(h) { other.at(it.path!!).takeIf { _ -> it.method == "PROPFIND" } }
            var confirmed = false
            val result = h.service(UnconfinedTestDispatcher(testScheduler))
                .restoreFromServer(RestoreMode.REPLACE, emptyIsSuccess = true) { confirmed = true }

            assertFalse(result.isSuccess)
            assertEquals("R:${R.string.sync_error_redirect}", result.errorMessage)
            assertFalse(confirmed)
            assertEquals("alt", h.storage.loadNote(note.id)?.content)

            // Ein leerer Ordner auf dem neuen Server bleibt erlaubt.
            h.server.dispatcher = h.dav
            val empty = h.service(UnconfinedTestDispatcher(testScheduler)).restoreFromServer(RestoreMode.REPLACE, emptyIsSuccess = true)
            assertTrue(empty.isSuccess)
        }
    }

    @Test fun `a redirect after the switch is reported`() = runTest {
        withSyncedNote { h, _ ->
            val other = startWebDav()
            var confirmed = false
            redirectSome(h) { other.at(it.path!!).takeIf { _ -> confirmed && it.method == "PROPFIND" } }
            val result = h.service(UnconfinedTestDispatcher(testScheduler))
                .restoreFromServer(RestoreMode.REPLACE, emptyIsSuccess = true) { confirmed = true }
            assertFalse(result.isSuccess)
            assertEquals("R:${R.string.sync_error_redirect}", result.errorMessage)
        }
    }

    @Test fun `a restore deletes nothing when the server sends its files elsewhere`() = runTest {
        withSyncedNote { h, note ->
            val storage = start { MockResponse().setResponseCode(401) }
            val remote = Note(title = "Server", content = "server", deviceId = "other", syncStatus = SyncStatus.SYNCED)
            h.dav.putFile("/notes/${remote.id}.json", remote.toJson())
            redirectSome(h) { storage.at("/blob").takeIf { _ -> it.method == "GET" && it.path!!.endsWith("${remote.id}.json") } }

            val result = h.service(UnconfinedTestDispatcher(testScheduler)).restoreFromServer(RestoreMode.REPLACE)
            assertFalse(result.isSuccess)
            assertEquals(redirectPage, result.errorMessage)
            assertEquals("alt", h.storage.loadNote(note.id)?.content)
        }
    }

    @Test fun `a restore deletes nothing when another page answers for the notes`() = runTest {
        val pages = listOf("<html>Login</html>", """{"code":500,"message":"failed","data":null}""", "")
        for (page in pages) {
            for (emptyIsSuccess in listOf(false, true)) {
                for (folder in listOf("/notes/", "/notes/Work/", "/")) {
                    withSyncedNote { h, note ->
                        val case = "$page $emptyIsSuccess $folder"
                        val storage = start { MockResponse().setBody(page) }
                        val remote = Note(title = "Server", content = "server", deviceId = "other", syncStatus = SyncStatus.SYNCED)
                        h.dav.putFile("$folder${remote.id}.json", remote.toJson())
                        redirectSome(h) {
                            storage.at("/blob").takeIf { _ -> it.method == "GET" && it.path!!.endsWith("${remote.id}.json") }
                        }

                        val service = h.service(UnconfinedTestDispatcher(testScheduler))
                        val result = service.restoreFromServer(RestoreMode.REPLACE, emptyIsSuccess)
                        assertFalse(case, result.isSuccess)
                        assertEquals(case, redirectPage, result.errorMessage)
                        assertEquals(case, "alt", h.storage.loadNote(note.id)?.content)
                    }
                }
            }
        }
    }

    @Test fun `the server version of a conflict never comes from another page`() = runTest {
        withSyncedNote { h, note ->
            h.storage.saveNote(note.copy(content = "hier", syncStatus = SyncStatus.CONFLICT))
            h.dav.putFile("/notes/${note.id}.json", note.copy(content = "dort", updatedAt = note.updatedAt + 1).toJson())
            val storage = start { MockResponse().setBody("""{"code":500,"message":"failed","data":null}""") }
            redirectSome(h) { storage.at("/blob").takeIf { _ -> it.method == "GET" && it.path!!.endsWith("${note.id}.json") } }
            val resolver = SyncConflictResolver(h.context, h.storage, UnconfinedTestDispatcher(testScheduler))

            assertNull(resolver.fetchServerVersion(note.id))
            assertFalse(resolver.useServer(note.id))
            assertEquals(listOf("hier"), h.storage.loadAllNotes().map { it.content })

            h.server.dispatcher = h.dav
            assertEquals("dort", resolver.fetchServerVersion(note.id)?.content)
        }
    }

    @Test fun `turning on markdown names the redirect, not a passphrase`() = runTest {
        withSyncedNote { h, _ ->
            val other = startWebDav()
            redirectSome(h) { other.at(it.path!!) }
            val service = h.service(UnconfinedTestDispatcher(testScheduler))
            val e = runCatching { service.exportAllNotesToMarkdown(h.server.url("/").toString(), "user", "pw") }.exceptionOrNull()
            assertEquals("R:${R.string.sync_error_redirect}", service.mapSyncExceptionToMessage(e as Exception))
        }
    }

    @Test fun `the connection test offers no certificate of another server`() = runTest {
        withSyncedNote { h, _ ->
            val other = startWebDav(https = true)
            redirectSome(h) { other.at("/login") }
            val result = h.service(UnconfinedTestDispatcher(testScheduler)).testConnection()
            assertEquals(redirectPage, result.errorMessage)
            assertNull(result.untrustedCertificate)
        }
    }

    @Test fun `a redirect to http gets its own message`() {
        val context = mockk<Context> { every { getString(any(), *anyVararg()) } answers { "R:${firstArg<Int>()}" } }
        val e = RedirectException("https://nas/notes/".toHttpUrl(), "http://nas/notes/".toHttpUrl(), leavesHttps = true)
        assertEquals("R:${R.string.sync_error_redirect_unencrypted}", SyncExceptionMapper(context).mapToUserMessage(e, "https://nas/"))
    }
}
