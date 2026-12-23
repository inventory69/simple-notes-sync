package dev.dettmer.simplenotes.sync

import com.google.gson.JsonParser
import dev.dettmer.simplenotes.models.DeletionRecord
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import io.mockk.every
import io.mockk.mockk
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Request-Budget des Lösch-Ledgers: downloadRemote macht genau einen GET (kein HEAD davor),
 * appendAllAndUpload genau einen GET + einen PUT für beliebig viele IDs.
 */
class DeletionSyncManagerTest {
    private lateinit var server: MockWebServer
    private lateinit var webdav: WebDavClient
    private lateinit var manager: DeletionSyncManager

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        webdav = WebDavClient(OkHttpClient())
        val urlBuilder = mockk<SyncUrlBuilder>()
        every { urlBuilder.getNotesUrl(any()) } returns "https://s/notes/"
        manager = DeletionSyncManager(urlBuilder)
    }

    @After fun tearDown() {
        webdav.close()
        server.shutdown()
    }

    private fun url() = server.url("/notes/deletions.json").toString()

    /** deletedAt = jetzt, sonst prunet [DeletionTracker.pruneOlderThan] die Einträge weg. */
    private fun ledgerJson(vararg ids: String): String {
        val now = System.currentTimeMillis()
        val notes = ids.joinToString(",") { """{"id":"$it","deletedAt":$now,"deviceId":"dev"}""" }
        return """{"version":1,"deletedNotes":[$notes]}"""
    }

    @Test fun `downloadRemote issues a single GET without an exists probe`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(ledgerJson("n1")))

        val tracker = manager.downloadRemote(webdav, url())

        assertTrue(tracker!!.isDeleted("n1"))
        assertEquals(1, server.requestCount)
        assertEquals("GET", server.takeRequest().method)
    }

    @Test fun `downloadRemote distinguishes a missing file on 404`() {
        server.enqueue(MockResponse().setResponseCode(404))

        assertNull(manager.downloadRemote(webdav, url()))
        assertEquals(1, server.requestCount)
    }

    @Test fun `appendAllAndUpload writes every id with one GET and one PUT`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(ledgerJson("existing")))
        server.enqueue(MockResponse().setResponseCode(204))

        val records = listOf("a", "b", "c").map { DeletionRecord(it, System.currentTimeMillis(), "dev-1") }
        val upload = manager.appendAllAndUpload(webdav, url(), records)
        assertTrue(upload.confirmed)
        val tracker = upload.tracker

        assertEquals(2, server.requestCount)
        assertEquals("GET", server.takeRequest().method)
        val put = server.takeRequest()
        assertEquals("PUT", put.method)

        val uploadedIds = JSONObject(put.body.readUtf8()).getJSONArray("deletedNotes")
            .let { array -> (0 until array.length()).map { array.getJSONObject(it).getString("id") } }
        assertEquals(setOf("existing", "a", "b", "c"), uploadedIds.toSet())
        assertTrue(listOf("a", "b", "c").all { tracker.isDeleted(it) })
    }

    /** Desktop bis v0.17.0 legte die Datei mit Version 0 an. Sie wird gelesen und als 1 zurückgeschrieben, 2 nicht. */
    @Test fun `appendAllAndUpload accepts version 0 and writes version 1`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(ledgerJson("old").replace("\"version\":1", "\"version\":0")))
        server.enqueue(MockResponse().setResponseCode(204))

        val upload = manager.appendAllAndUpload(webdav, url(), listOf(DeletionRecord("a", System.currentTimeMillis(), "dev-1")))

        assertTrue(upload.confirmed)
        assertTrue(upload.tracker.isDeleted("old"))
        server.takeRequest()
        assertEquals(1, JSONObject(server.takeRequest().body.readUtf8()).getInt("version"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(ledgerJson("x").replace("\"version\":1", "\"version\":2")))
        assertTrue(runCatching { manager.downloadRemote(webdav, url()) }.isFailure)
    }

    /** PUT-Fehler sind non-fatal — der gemergte Tracker wird trotzdem zurückgegeben. */
    @Test fun `appendAllAndUpload returns the merged tracker when the PUT fails`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(ledgerJson()))
        server.enqueue(MockResponse().setResponseCode(507))

        val records = listOf(DeletionRecord("a", System.currentTimeMillis(), "dev-1"))
        val upload = manager.appendAllAndUpload(webdav, url(), records)
        assertFalse(upload.confirmed)
        val tracker = upload.tracker

        assertTrue(tracker.isDeleted("a"))
    }

    @Test fun `removeAndUpload drops only the given ids with one GET and one PUT`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody(ledgerJson("alive", "gone")))
        server.enqueue(MockResponse().setResponseCode(204))

        manager.removeAndUpload(webdav, url(), setOf("alive", "unlisted"))

        assertEquals("GET", server.takeRequest().method)
        val written = DeletionSyncManager.parseLedger(JsonParser.parseString(server.takeRequest().body.readUtf8()))
        assertEquals(listOf("gone"), written.deletedNotes.map { it.id })
        assertEquals(2, server.requestCount)
    }

    /** Aus einer unlesbaren Liste darf nie eine leere werden. Fehlt der Eintrag oder die Datei, gibt es nichts zu schreiben. */
    @Test fun `removeAndUpload writes nothing without a readable entry`() {
        val answers = listOf(
            MockResponse().setResponseCode(503),
            MockResponse().setResponseCode(200).setBody("{\"version\":1,\"dele"),
            MockResponse().setResponseCode(200).setBody(ledgerJson("gone")),
            MockResponse().setResponseCode(404)
        )
        for (answer in answers) {
            server.enqueue(answer)
            manager.removeAndUpload(webdav, url(), setOf("alive"))
            assertEquals("GET", server.takeRequest().method)
        }
        assertEquals(answers.size, server.requestCount)
    }
}
