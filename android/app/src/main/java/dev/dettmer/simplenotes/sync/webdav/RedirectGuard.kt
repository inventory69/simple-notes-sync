package dev.dettmer.simplenotes.sync.webdav

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

private const val HTTP_FORBIDDEN = 403
private const val HTTP_METHOD_NOT_ALLOWED = 405
private const val PERMANENT_REDIRECT = 308
private val CLIENT_ERRORS = 400..499
private val READS = setOf("GET", "HEAD")

/** Ohne 300 und 303: Die meinen eine andere Seite, kein Umzug. */
private val MOVES = setOf(301, 302, 307, PERMANENT_REDIRECT)

/** Diese beiden wertet [WebDavClient.exists] selbst aus: 403 zählt als vorhanden, bei 405 fragt es den eigenen Server. */
private val HEAD_ANSWERS = setOf(HTTP_FORBIDDEN, HTTP_METHOD_NOT_ALLOWED)

/**
 * 🔒 Prüft eine Umleitung, bevor OkHttp ihr folgt, also noch vor der Verbindung zum Ziel. Zugangsdaten und Notizen gehen
 * nur an den eingestellten Server: OkHttp lässt den `Authorization`-Header anderswo zwar weg, der Authenticator beantwortet
 * die 401 des Ziels aber mit den Zugangsdaten, und ein PUT nimmt bei 307/308 die Notiz mit.
 *
 * - **GET und HEAD** folgen auch auf andere Server, aber ohne Anmeldung (AList liefert Dateien so aus). Nie von `https` auf
 *   `http`. Ein 4xx von dort ist ein Fehler der Umleitung: Ob eine Datei fehlt, weiß nur der eigene Server, und was als
 *   fehlend gilt, schreibt die App neu (Ordnerliste, Löschliste, Klartext neben verschlüsselten Notizen).
 * - **Alles andere** folgt nur auf denselben Server und denselben Namen. Sonst sähe die 200 einer Anmeldeseite wie ein
 *   gelungener Upload aus, und die Notiz gälte danach als auf dem Server gelöscht. Die Methode bleibt dabei erhalten, bei
 *   301/302 machte OkHttp aus PUT, DELETE und MKCOL ein GET.
 *
 * Ohne `followRedirects` (Migration) bleibt die Antwort, wie sie ist. Muss als Netzwerk-Interceptor laufen, nur der
 * sieht jede Station einzeln.
 */
internal val redirectGuard = Interceptor { chain ->
    val configured = chain.call().request().url
    val request = chain.request()
    val response = chain.proceed(request)
    val target = response.header("Location")?.let(request.url::resolve)
        ?.takeIf { response.isRedirect && chain.followRedirects }
    val follow = when {
        target == null ->
            isSameServer(configured, request.url) ||
                response.code !in CLIENT_ERRORS ||
                request.method == "HEAD" &&
                response.code in HEAD_ANSWERS
        request.url.isHttps && !target.isHttps -> false
        request.method in READS -> true
        else -> response.code in MOVES && isSameServer(configured, target) && hasSameName(configured, target)
    }
    if (!follow) {
        response.close()
        throw RedirectException(configured, target ?: request.url, leavesHttps = request.url.isHttps && target?.isHttps == false)
    }
    if (target == null || request.method in READS) response else response.newBuilder().code(PERMANENT_REDIRECT).build()
}

/**
 * 🔒 Leitet der Server von `http` auf `https` um, gehen die weiteren Requests dieses Clients gleich dorthin. Sonst ginge
 * jede Notiz beim Upload erst unverschlüsselt hinaus, die Umleitung kommt ja erst als Antwort. Der erste Request eines
 * Syncs ist ein GET, es merkt sich die Umleitung also, bevor eine Notiz an der Reihe ist.
 *
 * Gehört vor den Auth-Cache, der sucht die Anmeldung nach der Adresse.
 */
internal class HttpsUpgrade : Interceptor {
    private val ports = ConcurrentHashMap<String, Int>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request()
        if (asked.url.isHttps) return chain.proceed(asked)
        val server = "${asked.url.host}:${asked.url.port}"
        val request = ports[server]?.let { asked.newBuilder().url(asked.url.onHttps(it)).build() } ?: asked
        return chain.proceed(request).also {
            val reached = it.request.url
            if (reached == asked.url.onHttps(reached.port)) ports[server] = reached.port
        }
    }

    private fun HttpUrl.onHttps(port: Int) = newBuilder().scheme("https").port(port).build()
}

/**
 * Umleitung, der die App nicht folgt ([redirectGuard]), oder deren Ziel keine Auskunft geben kann. Was in Meldung und Log
 * steht, enthält weder Zugangsdaten noch Query.
 */
class RedirectException(private val asked: HttpUrl, private val target: HttpUrl, leavesHttps: Boolean = false) :
    IOException("Redirect to ${target.page()} refused") {
    enum class Kind {
        /** Derselbe Name auf einem anderen Server, vermutlich ein Umzug. */
        MOVED,

        /** Meist eine Anmeldung. */
        OTHER_PAGE,

        /** Von `https` auf `http`. Diese Adresse nie zum Eintragen empfehlen. */
        UNENCRYPTED
    }

    val kind = when {
        leavesHttps -> Kind.UNENCRYPTED
        !isSameServer(asked, target) && hasSameName(asked, target) -> Kind.MOVED
        else -> Kind.OTHER_PAGE
    }

    /**
     * Die Adresse für die Meldung. Bei [Kind.MOVED] so, wie sie in die Einstellungen gehört: das Ziel ohne den Teil, den die
     * App an [serverUrl] angehängt hat. Sonst die ganze Adresse der Seite.
     */
    fun address(serverUrl: String?): String {
        val base = serverUrl?.toHttpUrlOrNull()?.names().orEmpty()
        val shared = base.zip(asked.names()).takeWhile { (a, b) -> a == b }.size
        val added = asked.names().drop(shared)
        val reached = target.names()
        if (kind != Kind.MOVED || reached.takeLast(added.size) != added) return target.page().toString()
        val server = target.page().newBuilder().encodedPath("/")
        (reached.dropLast(added.size) + base.drop(shared)).forEach(server::addPathSegment)
        return server.build().toString()
    }
}

/**
 * Inhalt von einer anderen Seite als der angefragten. Als Datei willkommen, aber kein Beleg dafür, dass die gesuchte fehlt:
 * Eine Anmeldeseite antwortet auf jede Adresse mit 200.
 */
internal class RedirectedStream(content: InputStream, val redirect: RedirectException) : FilterInputStream(content)

/** `null`, wenn [reached] noch die Datei ist, nach der gefragt wurde. */
internal fun strayedTo(asked: HttpUrl, reached: HttpUrl): RedirectException? =
    if (asked == reached || isSameServer(asked, reached) && hasSameName(asked, reached)) null else RedirectException(asked, reached)

private fun HttpUrl.page() = newBuilder().username("").password("").query(null).fragment(null).build()

/** Gleicher Host mit gleichem Schema und Port, oder der Wechsel von `http` auf `https`. */
private fun isSameServer(configured: HttpUrl, target: HttpUrl): Boolean = configured.host == target.host &&
    (configured.isHttps == target.isHttps && configured.port == target.port || !configured.isHttps && target.isHttps)

/** `/notes/a.json` und `/dav/notes/a.json`, aber nicht `/login` oder `/a.json?next=…`. */
private fun hasSameName(from: HttpUrl, to: HttpUrl): Boolean =
    to.encodedQuery == null && from.names().lastOrNull() == to.names().lastOrNull()

private fun HttpUrl.names() = pathSegments.filter { it.isNotEmpty() }
