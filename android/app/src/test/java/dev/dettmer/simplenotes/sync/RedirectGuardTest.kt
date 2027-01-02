package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.sync.webdav.RedirectException
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zugangsdaten und Notizen gehen nur an den eingestellten Server, und ein umgeleiteter Upload kommt an. */
class RedirectGuardTest : RedirectTestBase() {
    private val requests: Map<String, (WebDavClient, String) -> Unit> = mapOf(
        "PROPFIND" to { c, url -> c.list(url) },
        "HEAD" to { c, url -> c.exists(url) },
        "GET" to { c, url -> c.get(url).close() },
        "PUT" to { c, url -> c.put(url, "secret".toByteArray(), "application/json") },
        "DELETE" to { c, url -> c.delete(url) },
        "MKCOL" to { c, url -> c.createDirectory(url) }
    )

    private fun startRedirect(code: Int, https: Boolean = false, to: (RecordedRequest) -> String) =
        start(https) { redirect(to(it), code) }

    @Test fun `notes and credentials never reach another server`() {
        val other = startWebDav()
        for (code in listOf(301, 302, 303, 307, 308)) {
            val sources = listOf(
                startRedirect(code) { other.at(it.path!!) },
                startRedirect(code) { other.at(it.path!!, host = "127.0.0.1") },
                startRedirect(code, https = true) { other.at(it.path!!) }
            )
            for (source in sources) {
                for ((method, send) in requests) {
                    val refused = assertThrows(method, RedirectException::class.java) { send(client, source.at("/notes/a.json")) }
                    val downgrade = source.at("/").startsWith("https")
                    assertEquals(if (downgrade) RedirectException.Kind.UNENCRYPTED else RedirectException.Kind.MOVED, refused.kind)
                    assertTrue(refused.address(source.at("/")).contains(":${other.port}/"))
                }
            }
        }
        // Nur GET und HEAD fragen dort an, ohne Anmeldung, und von https auf http auch die nicht.
        val arrived = List(other.requestCount) { other.takeRequest() }
        assertEquals(5 * 2 * reads.size, arrived.size)
        assertEquals(reads, arrived.map { it.method }.toSet())
        assertTrue(arrived.all { it.getHeader("Authorization") == null })
    }

    @Test fun `a download may come from another server without a login`() {
        val storage = start { MockResponse().setBody(it.getHeader("Authorization") ?: "file") }
        val source = startRedirect(302) { storage.at("/blob/42?sign=abc") }
        assertEquals("file", client.get(source.at("/notes/a.json")).use { it.readBytes().decodeToString() })
    }

    @Test fun `every request follows the same host from http to https`() {
        for (code in listOf(301, 302, 307, 308)) {
            for ((method, send) in requests) {
                val secure = startWebDav(https = true)
                send(client, startRedirect(code) { secure.at(it.path!!) }.at("/notes/a.json"))

                val sent = List(secure.requestCount) { secure.takeRequest() }.last()
                assertEquals("$code", method, sent.method)
                assertEquals("$code $method", Credentials.basic("user", "pw"), sent.getHeader("Authorization"))
                if (method == "PUT") assertEquals("$code", "secret", sent.body.readUtf8())
            }
        }
    }

    @Test fun `every request follows a moved folder on the same server`() {
        for (code in listOf(301, 302, 307, 308)) {
            for ((method, send) in requests) {
                val arrived = mutableListOf<String?>()
                val server = start {
                    when {
                        !it.path!!.startsWith("/dav/") ->
                            MockResponse().setResponseCode(code).addHeader("Location", "/dav${it.path}")
                        else -> {
                            arrived += it.method
                            MockResponse().setResponseCode(done(it.method)).setBody(if (it.method == "DELETE") "" else MULTISTATUS)
                        }
                    }
                }
                send(client, server.at("/notes/a.json"))
                assertEquals("$code", listOf<String?>(method), arrived)
            }
        }
    }

    @Test fun `a login page is no success`() {
        for (code in listOf(301, 302, 303, 307, 308)) {
            for (page in listOf("/login", "/a.json?next=/notes/a.json")) {
                val server = start {
                    if (it.path == page) MockResponse() else MockResponse().setResponseCode(code).addHeader("Location", page)
                }
                for ((method, send) in requests - reads) {
                    val e = assertThrows("$code $method", RedirectException::class.java) { send(client, server.at("/notes/a.json")) }
                    assertEquals(server.at(page.substringBefore('?')), e.address(server.at("/")))
                    assertEquals(RedirectException.Kind.OTHER_PAGE, e.kind)
                }
            }
        }
    }

    @Test fun `no later stop on another server sees the login`() {
        lateinit var own: MockWebServer
        val other = start { redirect(if (it.path == "/1") "/2" else own.at("/back")) }
        own = start {
            when {
                it.getHeader("Authorization") == null ->
                    MockResponse().setResponseCode(401).addHeader("WWW-Authenticate", "Basic realm=\"dav\"")
                it.path == "/back" -> MockResponse().setBody("file")
                else -> redirect(other.at("/1"))
            }
        }
        // Beim zweiten Mal hängt die Anmeldung schon am ersten Request.
        repeat(2) { assertEquals("file", client.get(own.at("/notes/a.json")).use { it.readBytes().decodeToString() }) }
        val arrived = List(other.requestCount) { other.takeRequest() }
        assertEquals(listOf("/1", "/2", "/1", "/2"), arrived.map { it.path })
        assertTrue(arrived.all { it.getHeader("Authorization") == null })
    }

    @Test fun `no stop leads from https back to http`() {
        val plain = start { MockResponse().setBody("file") }
        val secure = start(https = true) { redirect(plain.at(it.path!!), 301) }
        val source = start { redirect(secure.at(it.path!!), 301) }
        for ((method, send) in requests) {
            val e = assertThrows(method, RedirectException::class.java) { send(client, source.at("/notes/a.json")) }
            assertEquals(RedirectException.Kind.UNENCRYPTED, e.kind)
        }
        assertEquals(0, plain.requestCount)
    }

    @Test fun `another server cannot say that a file is missing`() {
        for (code in listOf(400, 401, 403, 404, 405, 410, 429)) {
            val storage = start { MockResponse().setResponseCode(code) }
            val own = start {
                when (it.method) {
                    "PROPFIND" -> MockResponse().setResponseCode(207).setBody(MULTISTATUS)
                    else -> redirect(storage.at("/blob/42?sign=abc"))
                }
            }
            assertThrows("GET $code", RedirectException::class.java) { client.get(own.at("/notes/folders.json")).close() }
            // Wie beim eigenen Server: 403 auf HEAD zählt als vorhanden, bei 405 entscheidet dessen PROPFIND.
            val exists = { client.exists(own.at("/notes-md/a.md")) }
            if (code == 403 || code == 405) assertTrue(exists()) else assertThrows("HEAD $code", RedirectException::class.java) { exists() }
        }
    }

    @Test fun `after the first redirect to https no note goes out unencrypted`() {
        val secure = startWebDav(https = true)
        val source = startRedirect(301) { secure.at(it.path!!) }
        client.get(source.at("/notes-e2ee/e2ee.json")).close()
        client.put(source.at("/notes/a.json"), "secret".toByteArray(), "application/json")
        client.delete(source.at("/notes/b.json"))

        assertEquals(listOf("GET"), List(source.requestCount) { source.takeRequest().method })
        val sent = List(secure.requestCount) { secure.takeRequest() }.map { "${it.method} ${it.path}" }
        assertTrue(sent.containsAll(listOf("PUT /notes/a.json", "DELETE /notes/b.json")))
    }

    @Test fun `the message names the address to enter with its path`() {
        fun address(server: String, asked: String, target: String) =
            RedirectException(asked.toHttpUrl(), target.toHttpUrl()).address(server)

        val dav = "https://old.example/remote.php/dav/files/me"
        assertEquals(
            "https://new.example/remote.php/dav/files/me",
            address(dav, "$dav/notes/", "https://new.example/remote.php/dav/files/me/notes/")
        )
        assertEquals("https://new.example/dav%20x", address(dav, "$dav/notes/Work/a.json", "https://new.example/dav%20x/notes/Work/a.json"))
        assertEquals("https://new.example/dav/me", address(dav, "$dav/", "https://new.example/dav/me/"))
        assertEquals("https://new.example/", address("https://old.example/", "https://old.example/notes/", "https://new.example/notes/"))
        // Der Sync-Ordner steht schon in der Adresse, die App fragt daneben.
        assertEquals(
            "https://new.example/notes",
            address("https://old.example/notes/", "https://old.example/notes-md/a.md", "https://new.example/notes-md/a.md")
        )
        // Ganz anderer Pfad oder nur eine andere Seite desselben Servers: die ganze Adresse.
        assertEquals("https://new.example/x/a.json", address(dav, "$dav/notes/a.json", "https://new.example/x/a.json"))
        assertEquals("$dav/notes/", address(dav, "$dav/notes/", "$dav/notes/"))
        assertEquals(RedirectException.Kind.OTHER_PAGE, RedirectException("$dav/notes/".toHttpUrl(), "$dav/notes/".toHttpUrl()).kind)
    }

    @Test fun `the migration still sees the status code`() {
        val other = startWebDav()
        val source = startRedirect(301) { other.at(it.path!!) }
        val e = assertThrows(WebDavException::class.java) { client.forMigration().list(source.at("/notes/")) }
        assertEquals(301, e.statusCode)
        assertEquals(0, other.requestCount)
    }

    @Test fun `login data in the redirect address stays out of the message`() {
        for (path in listOf("/notes/", "/login")) {
            val source = startRedirect(302) { "https://me:secret@evil.example$path?token=secret" }
            val e = assertThrows(RedirectException::class.java) { client.list(source.at("/notes/")) }
            assertFalse((e.message.orEmpty() + e.address(source.at("/"))).contains("secret"))
        }
    }
}
