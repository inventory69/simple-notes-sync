package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Before

internal const val MULTISTATUS = """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:"><d:response><d:href>/notes/</d:href>
<d:propstat><d:prop/><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""

/** Server, die umleiten, und solche, die danach gefragt werden. */
abstract class RedirectTestBase {
    private val certificate = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
    protected val pin = TrustedCertificate.fingerprint(certificate.certificate)
    private val servers = mutableListOf<MockWebServer>()
    protected val client = WebDavClient(ConnectionManager.buildHttpClient(5_000L, "user", "pw", pin))

    @Before fun setUp() = ConnectionManager.clearSharedAuthCacheForTest()

    @After fun tearDown() {
        client.close()
        servers.forEach { it.shutdown() }
        ConnectionManager.clearSharedAuthCacheForTest()
    }

    protected fun start(https: Boolean = false, answer: (RecordedRequest) -> MockResponse) = MockWebServer().apply {
        servers += this
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer(request)
        }
        if (https) {
            useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
        }
        start()
    }

    /** Verlangt eine Anmeldung und nimmt danach alles an. */
    protected fun startWebDav(https: Boolean = false) = start(https) { request ->
        when {
            request.getHeader("Authorization") == null ->
                MockResponse().setResponseCode(401).addHeader("WWW-Authenticate", "Basic realm=\"dav\"")
            request.method == "PROPFIND" -> MockResponse().setResponseCode(207).setBody(MULTISTATUS)
            else -> MockResponse().setResponseCode(done(request.method))
        }
    }

    /** So melden WebDAV-Server Erfolg. */
    protected fun done(method: String?) = when (method) {
        "PUT", "MKCOL" -> 201
        "DELETE" -> 204
        "PROPFIND" -> 207
        else -> 200
    }

    protected fun redirect(to: String, code: Int = 302) = MockResponse().setResponseCode(code).addHeader("Location", to)

    protected fun MockWebServer.at(path: String, host: String = "localhost") =
        url(path).newBuilder().host(host).build().toString()

    protected val reads = setOf("GET", "HEAD")
}
