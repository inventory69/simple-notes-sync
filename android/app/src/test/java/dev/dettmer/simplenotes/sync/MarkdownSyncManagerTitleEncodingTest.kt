package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.utils.Constants
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * Note titles must be percent-encoded in the markdown mirror URL, `#` would otherwise start a fragment.
 * Test aus #211 (philipp-volgger). GET liefert die Kopie, ohne ihre ID wird nichts mehr gelöscht. Mehr Titel:
 * [MarkdownTitleUrlTest].
 */
class MarkdownSyncManagerTitleEncodingTest {
    private lateinit var server: MockWebServer
    private lateinit var manager: MarkdownSyncManager
    private lateinit var webdav: WebDavClient
    private lateinit var base: String

    @Before fun setUp() {
        server = MockWebServer()
        // Like a real server: PUT on a collection is refused, everything else succeeds, nothing exists yet.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(
                when (request.method) {
                    "GET" -> return MockResponse().setBody("---\nid: a1\n---\n")
                    "PUT" -> if (request.path!!.endsWith("/")) 404 else 201
                    "MKCOL" -> 201
                    "DELETE" -> 204
                    else -> 404
                }
            )
        }
        server.start()
        base = server.url("/").toString().trimEnd('/')
        webdav = WebDavClient(OkHttpClient())
        val prefs = mapPrefs(mutableMapOf(Constants.KEY_SYNC_FOLDER_NAME to "notes"))
        manager = MarkdownSyncManager(
            prefs = prefs,
            storage = mockk(relaxed = true),
            eTagCache = ETagCache(prefs),
            urlBuilder = SyncUrlBuilder(prefs),
            connectionManager = mockk(relaxed = true) { every { markdownDirEnsured } returns true },
            timestampManager = mockk(relaxed = true),
            ioDispatcher = Dispatchers.Unconfined,
            folderStore = mockk(relaxed = true)
        )
    }

    @After fun tearDown() = server.shutdown()

    private fun note(title: String) = Note(id = "a1", title = title, content = "body", deviceId = "dev", folderName = "job")

    private fun paths(method: String): List<String?> =
        generateSequence { server.takeRequest(200, TimeUnit.MILLISECONDS) }.filter { it.method == method }.map { it.path }.toList()

    @Test fun `export of a title with a hash inside keeps the full file name`() {
        manager.exportSingle(webdav, base, note("abc #1"))
        assertEquals(listOf("/notes-md/job/abc%20%231.md"), paths("PUT"))
    }

    @Test fun `export of a title starting with a hash does not target the folder`() {
        runCatching { manager.exportSingle(webdav, base, note("#test")) }
        assertEquals(listOf("/notes-md/job/%23test.md"), paths("PUT"))
    }

    @Test fun `trashing a note whose title starts with a hash does not delete the folder`() {
        runCatching { manager.exportSingle(webdav, base, note("#test")) }
        manager.deleteSingle(webdav, base, note("#test"))
        assertEquals(listOf("/notes-md/job/%23test.md"), paths("DELETE"))
    }

    @Test fun `control - a plain title works`() {
        manager.exportSingle(webdav, base, note("plain"))
        assertEquals(listOf("/notes-md/job/plain.md"), paths("PUT"))
    }
}
