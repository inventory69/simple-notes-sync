package dev.dettmer.simplenotes.sync.webdav

import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.net.URI
import java.text.Normalizer
import java.util.Date

/**
 * 🆕 v2.14.0: Ein Eintrag aus einer PROPFIND-Antwort.
 *
 * Ersetzt Sardines `DavResource` mit identischer Property-Semantik, damit die
 * bestehenden Aufrufer unverändert weiterlaufen:
 * - [href] ist der rohe Server-Wert (in der Regel ein absoluter Pfad, keine volle URL)
 * - [path] ist der dekodierte Pfad des href
 * - [name] ist das letzte Pfadsegment ohne Trailing-Slash
 *
 * @param contentLength `-1` wenn der Server keine `getcontentlength`-Property liefert
 *                      (gleiche Konvention wie Sardine).
 */
data class WebDavResource(
    val href: URI,
    val modified: Date?,
    val contentLength: Long,
    val isDirectory: Boolean,
    val etag: String?
) {
    /** Dekodierter Pfad — entspricht `DavResource.getPath()`. */
    val path: String
        get() = href.path.orEmpty()

    /**
     * Letztes Pfadsegment — entspricht `DavResource.getName()`.
     * Exakt ein Trailing-Slash wird entfernt (Verzeichnis-hrefs enden auf "/").
     */
    val name: String
        get() {
            val trimmed = path.removeSuffix("/")
            return trimmed.substringAfterLast('/')
        }
}

/**
 * Segmente eines dekodierten Pfads zum Vergleichen: Unicode NFC, leere Segmente aus doppelten oder
 * abschließenden Schrägstrichen fallen weg. Groß-/Kleinschreibung bleibt bedeutsam. Server schreiben
 * denselben Pfad unterschiedlich (absolute hrefs, `//`, zerlegte Umlaute), die Anzahl der Segmente bleibt.
 */
internal fun comparablePath(path: String): List<String> =
    Normalizer.normalize(path, Normalizer.Form.NFC).split('/').filter { it.isNotEmpty() }

/**
 * WebDAV-Fehler mit erhaltenem HTTP-Statuscode.
 *
 * Erbt von [IOException], damit bestehende `catch (e: IOException)`-Pfade greifen.
 * Der Statuscode wird **nicht** nur im Message-String transportiert
 * (Constraint: typisierte Exception statt String-Matching).
 */
class WebDavException(message: String, val statusCode: Int) : IOException(message)

/**
 * 🔒 Hier antwortet kein WebDAV-Server, meist eine Anmeldeseite davor: Sie schickt auf alles 200. Keine [WebDavException],
 * denn über die Dateien auf dem Server sagt das nichts.
 */
class NotWebDavException(message: String, cause: Throwable? = null) : IOException(message, cause)

private const val HTTP_NOT_FOUND = 404
private const val HTTP_NOT_IMPLEMENTED = 501
private val SERVER_ERRORS = 500..599

/** Anmeldung, Zeitüberschreitung, gesperrte Datei, zu viele Anfragen. */
private val TEMPORARY_CLIENT_ERRORS = setOf(401, 408, 423, 429)

/**
 * `true`, wenn der Fehler ein HTTP 404 des Servers ist.
 *
 * Für die 404-toleranten Löschpfade — spart das fragile `message.contains("404")`,
 * das auch auf eine 404 im Dateinamen anspringen würde.
 */
fun Throwable.isWebDavNotFound(): Boolean = this is WebDavException && statusCode == HTTP_NOT_FOUND

/**
 * Kann derselbe Request später gelingen? Netzfehler immer. 501 nicht, so antwortet sabre/dav auf ein GET für einen Ordner.
 * Bei den anderen 4xx bleibt es dabei, etwa bei fehlenden Rechten oder einem zu langen Namen.
 */
internal fun IOException.isTemporary(): Boolean = this !is WebDavException ||
    statusCode in TEMPORARY_CLIENT_ERRORS ||
    statusCode in SERVER_ERRORS &&
    statusCode != HTTP_NOT_IMPLEMENTED

/** Schon weg zählt als gelöscht. */
internal fun WebDavClient.deleteIfPresent(url: String) {
    try {
        delete(url)
    } catch (e: WebDavException) {
        if (!e.isWebDavNotFound()) throw e
    }
}

/**
 * 🔒 Ein unlesbarer Inhalt ist nur dann wirklich beschädigt, wenn er so lang ist, wie der Server die Datei nennt. Sonst kam
 * statt ihrer eine Fehlerseite mit 200 (AList), und die Datei selbst ist heil. Dieselbe Regel gilt in der Desktop-App.
 */
internal fun WebDavClient.requireWholeFile(url: String, received: Int) {
    val size = list(url, 0).firstOrNull()?.contentLength ?: return
    if (size >= 0 && size != received.toLong()) {
        throw IOException("${url.substringAfterLast('/')}: server lists $size bytes but sent $received")
    }
}

/** PUT und zurücklesen, `false` = dort steht nicht [data]. Auch nach 2xx kann eine Datei gekürzt sein. */
internal fun WebDavClient.putVerified(url: String, data: ByteArray, contentType: String): Boolean {
    put(url, data, contentType)
    val found = try {
        get(url).use { it.readBytes() }
    } catch (e: WebDavException) {
        if (!e.isWebDavNotFound()) throw e
        null
    }
    return data.contentEquals(found).also {
        if (!it) Logger.w("WebDavClient", "${url.substringAfterLast('/')}: sent ${data.size} bytes, read back ${found?.size}")
    }
}

/**
 * 🆕 v2.14.0: Vergleicht zwei ETags formattolerant.
 *
 * Derselbe Server liefert denselben ETag mal als `"abc"` (PUT-Header) und mal als
 * `W/"abc"` (PROPFIND-`getetag`). Ohne diesen Vergleich gälte die Notiz beim nächsten
 * Sync als geändert und würde unnötig neu geladen — genau der Request, den der
 * PUT-ETag einsparen soll. Gespeichert wird weiterhin der rohe Wert.
 */
fun etagsMatch(a: String?, b: String?): Boolean {
    if (a == null || b == null) return false
    return a.normalizeEtag() == b.normalizeEtag()
}

private fun String.normalizeEtag(): String =
    trim().removePrefix("W/").removePrefix("w/").trim('"')

/**
 * 🆕 v2.16.0: Formt einen gespeicherten ETag zu einem gültigen `If-Match`-Header-Wert.
 *
 * Gespeichert wird der rohe Server-Wert — je nach Quelle mit Quotes (`"abc"`), ohne
 * (Nextclouds `OC-ETag`) oder als schwacher Tag (`W/"abc"`). `If-Match` verlangt einen
 * starken, gequoteten Entity-Tag: das `W/`-Präfix muss weg, die Quotes müssen dran.
 */
fun String.toIfMatchValue(): String = "\"" + trim().removePrefix("W/").removePrefix("w/").trim('"') + "\""
