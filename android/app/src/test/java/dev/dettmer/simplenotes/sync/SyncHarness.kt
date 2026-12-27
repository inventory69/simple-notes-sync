package dev.dettmer.simplenotes.sync

import android.app.Application
import android.content.Context
import dev.dettmer.simplenotes.crypto.E2EE_KEY_ALIAS
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.E2eeMarker
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialKeyProvider
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.FakeSharedPreferences
import dev.dettmer.simplenotes.utils.NotificationHelper
import dev.dettmer.simplenotes.utils.keyStoreKeyProvider
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer

/**
 * Test-Fixture für ganze Sync-Zyklen: der echte [WebDavSyncService] gegen [FakeWebDav], einen
 * Mini-WebDAV im Speicher. Gebaut für E2EE-Slice 1, wiederverwendbar für Slice 3 und 4.
 *
 * Statt Android: ein relaxter [Context]-Mock mit Temp-`filesDir`, je Prefs-Name eine
 * [FakeSharedPreferences], `getString` liefert `R:<id>`. Zugangsdaten über `mockkObject`, die
 * E2EE-Benachrichtigung ist gestubbt (kein NotificationManager im JVM-Test, Aufrufe per `verify`).
 *
 * Aufrufer: `@After` muss [close] rufen (Server, Mocks, Auth-Cache, [SyncStateManager]).
 */
internal class SyncHarness {
    val dav = FakeWebDav()
    val server = MockWebServer().apply {
        dispatcher = dav
        start()
    }
    private val dir: File = Files.createTempDirectory("sync-harness").toFile()
    private val prefsByName = mutableMapOf<String, FakeSharedPreferences>()

    val context: Application = mockk(relaxed = true) {
        every { applicationContext } returns this@mockk
        every { filesDir } returns File(dir, "files").apply { mkdirs() }
        every { cacheDir } returns File(dir, "cache").apply { mkdirs() }
        every { noBackupFilesDir } returns File(dir, "no_backup").apply { mkdirs() }
        every { getSharedPreferences(any(), any()) } answers { prefsByName.getOrPut(firstArg()) { FakeSharedPreferences() } }
        every { getString(any()) } answers { "R:${firstArg<Int>()}" }
        every { getString(any(), *anyVararg()) } answers { "R:${firstArg<Int>()}" }
    }
    val prefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
    val storage = NotesStorage(context)

    init {
        ConnectionManager.clearSharedAuthCacheForTest()
        mockkObject(CredentialStore)
        every { CredentialStore.getUsername(any()) } returns "user"
        every { CredentialStore.getPassword(any()) } returns "pw"
        every { CredentialStore.hasCredentials(any()) } returns true
        mockkObject(NotificationHelper)
        justRun { NotificationHelper.showE2eeBlockedNotification(any(), any()) }
        justRun { NotificationHelper.dismissNotification(any(), any()) }
        ActivityLog.init(context)
        prefs.edit()
            .putString(Constants.KEY_SERVER_URL, server.url("/").toString())
            .putString(Constants.KEY_SYNC_FOLDER_NAME, "notes")
            .apply()
    }

    fun enableMigration() {
        E2eeKeyStore.defaultKeyProvider = CredentialKeyProvider { TEST_KEYSTORE_KEY }
        prefs.edit().putBoolean(Constants.KEY_OFFLINE_MODE, false).putBoolean(Constants.KEY_WIFI_ONLY_SYNC, false).apply()
    }

    /**
     * Seit 4B läuft die Migration bis DONE. Für Tests der Phasen bis SOURCE: eine Notiz nur auf dem Server, deren GET nach
     * dem Marker-PUT scheitert. Der letzte Klartext-Download zählt das als Fehler, die Migration bleibt in SOURCE. Ein
     * eigener [FakeWebDav.afterWrite] hebt das auf. @return Pfad der Notiz, für [FakeWebDav.respondNormally].
     */
    fun holdMigrationInSource(folder: String = "notes"): String {
        val held = Note(title = "held", content = "", deviceId = "test", syncStatus = SyncStatus.SYNCED)
        val path = "/$folder/${held.id}.json"
        dav.putFile(path, held.toJson())
        dav.afterWrite = { if (it == "PUT /$folder-e2ee/e2ee.json") dav.respond(path, 507, method = "GET") }
        return path
    }

    /** In `runTest` mit `UnconfinedTestDispatcher(testScheduler)` bauen, sonst zwei Scheduler. */
    fun service(ioDispatcher: CoroutineDispatcher) = WebDavSyncService(context, ioDispatcher)

    /** Zweites Gerät: eigener Speicher, aber der Server von [other]. */
    fun useServerOf(other: SyncHarness) =
        prefs.edit().putString(Constants.KEY_SERVER_URL, other.server.url("/").toString()).apply()

    fun activityLog(): List<ActivityLog.Entry> = ActivityLog.readTail(context, maxLines = 100)

    /**
     * E2EE wie nach der Migration (Slice 4): [TEST_MARKER] auf [markerOn], [TEST_KEY] hier gespeichert, Layout-Flag an.
     * Ohne Schlüsselableitung pro Test. Für ein zweites Gerät am selben Server `markerOn = null`.
     */
    fun encrypt(markerOn: FakeWebDav? = dav, key: ByteArray = TEST_KEY) {
        E2eeKeyStore.defaultKeyProvider = CredentialKeyProvider { TEST_KEYSTORE_KEY }
        val urls = SyncUrlBuilder(prefs)
        val serverUrl = urls.getServerUrl()!!
        markerOn?.putFile("/notes-e2ee/e2ee.json", TEST_MARKER)
        E2eeKeyStore(context).save(key, serverUrl, urls.folderName())
        prefs.edit().putString(Constants.KEY_E2EE_LAYOUT_MARKER, urls.getE2eeMarkerUrl(serverUrl)).apply()
    }

    /** Klartext einer Notiz im E2EE-Ordner, `null` wenn sie fehlt. Wirft, wenn sie nicht mit [TEST_KEY] verschlüsselt ist. */
    fun serverNote(id: String, server: FakeWebDav = dav): String? =
        server.bytes("/notes-e2ee/$id.json")?.let { E2eeCrypto.open(TEST_KEY, E2eeCrypto.noteContext(id), it).decodeToString() }

    fun close() {
        E2eeKeyStore.defaultKeyProvider = keyStoreKeyProvider(E2EE_KEY_ALIAS)
        unmockkAll()
        SyncStateManager.reset()
        ConnectionManager.clearSharedAuthCacheForTest()
        server.shutdown()
        dir.deleteRecursively()
    }
}

/** Masterkey und Marker für [SyncHarness.encrypt]. Der Marker kostet einmal pro JVM zwei Schlüsselableitungen. */
internal val TEST_KEY = ByteArray(E2eeCrypto.KEY_BYTES) { (it * 7).toByte() }
internal val TEST_MARKER: String by lazy { E2eeMarker.create(TEST_KEY, "test passphrase", RecoveryCode.generate()) }
private val TEST_KEYSTORE_KEY = SecretKeySpec(ByteArray(E2eeCrypto.KEY_BYTES) { it.toByte() }, "AES")

/**
 * WebDAV im Speicher: GET/PUT/DELETE/MKCOL/HEAD/PROPFIND (Depth 0, 1, infinity), 404 für
 * Fehlendes, 409 bei fehlendem Elternordner, 412 bei falschem `If-Match` (wie Apache, Nextcloud und
 * hacdias/webdav ab v6). Pfade sind die kodierten Request-Pfade, Ordner
 * enden auf `/`. `%41` und `A` oder `(` und `%28` sind wie bei echten Servern derselbe Name ([key]).
 *
 * Verlangt bewusst **keine** Auth: sonst zählte die 401-Challenge des Authenticators als eigener
 * Request in [requests].
 */
internal class FakeWebDav : Dispatcher() {
    private class Entry(val bytes: ByteArray, val etag: String, val modified: Long)

    private val files = mutableMapOf<String, Entry>()
    private val dirs = mutableSetOf("/")
    private val forced = mutableMapOf<String, Triple<Int, String, String?>>()
    var loseResponse: String? = null
    var afterWrite: ((String) -> Unit)? = null
    private val cuts = mutableMapOf<String, Int>()

    /** Kein Netz: Jede Verbindung bricht ohne Antwort ab. */
    @Volatile var offline = false

    /** Länge in Listings statt der echten, `null` = der Server nennt keine. */
    val listedSize = mutableMapOf<String, Int?>()

    /** Läuft, bevor der Request bearbeitet wird: Was hier passiert, kam ihm zuvor. */
    var beforeRequest: ((String) -> Unit)? = null
    private var etagCounter = 0

    /** Vorsprung der Serveruhr für neue Änderungszeiten, ersetzt Warten im Test. */
    @Volatile var clockAheadMs = 0L

    /** Wie Apache mit `DavDepthInfinity off`. */
    @Volatile var refuseDepthInfinity = false

    /** `Work` und `work` sind derselbe Ordner, es gilt die zuerst angelegte Schreibweise. Wie unter Windows und macOS. */
    @Volatile var ignoreCase = false

    /** Schreibweise der `href` im PROPFIND, etwa absolut oder mit doppelten Schrägstrichen wie bei manchen Servern. */
    @Volatile var hrefOf: (String) -> String = { it }

    /** Jeder Request als `"METHOD /pfad"`, in Eingangsreihenfolge. */
    val requests: MutableList<String> = mutableListOf()

    @Synchronized fun writes(): List<String> = requests.filter { it.substringBefore(' ') in WRITE_METHODS }

    @Synchronized fun clearRequests() = requests.clear()

    @Synchronized fun text(path: String): String? = files[key(path)]?.bytes?.decodeToString()

    @Synchronized fun bytes(path: String): ByteArray? = files[key(path)]?.bytes

    @Synchronized fun etag(path: String): String? = files[key(path)]?.etag

    @Synchronized fun exists(path: String): Boolean = key(path) in files || dirKey(key(path)) in dirs

    /** Alle Dateien unter [dir], auch in Unterordnern. */
    @Synchronized fun filesIn(dir: String): Set<String> = files.keys.filterTo(mutableSetOf()) { it.startsWith(dir) }

    /** Legt eine Datei samt fehlender Elternordner an, ohne Request. */
    fun putFile(path: String, body: String) = putFile(path, body.toByteArray())

    @Synchronized fun putFile(path: String, body: ByteArray) {
        var parent = parentOf(key(path))
        while (dirs.add(parent)) parent = parentOf(parent)
        files[key(path)] = Entry(body, nextEtag(), System.currentTimeMillis() + clockAheadMs)
    }

    /** Auf einem anderen Gerät gelöscht, ohne Request. Mit `/` am Ende der ganze Ordner. */
    @Synchronized fun deleteFile(path: String) {
        files.remove(path)
        if (path.endsWith("/")) {
            files.keys.removeAll { it.startsWith(path) }
            dirs.removeAll { it.startsWith(path) }
        }
    }

    /** Server neu aufgesetzt: alles weg bis auf die Wurzel, ohne Request. */
    @Synchronized fun wipe() {
        files.clear()
        dirs.retainAll(setOf("/"))
    }

    /** Erzwingt für [path] diese Antwort, nur für [method] oder, ohne, für jede Methode. */
    @Synchronized fun respond(path: String, code: Int, body: String = "", method: String? = null) {
        forced[path] = Triple(code, body, method)
    }

    /**
     * Vom nächsten PUT auf [path] kommen nur [keep] Bytes an, dann ist das Netz weg, bis [offline] zurückgesetzt wird, oder
     * nur kurz ([blip]). Wie hacdias/webdav bis v6.0.0: Die alte Datei ist da schon geleert, der Rest hat einen neuen ETag.
     */
    @Synchronized fun cutPut(path: String, keep: Int, blip: Boolean = false) {
        cuts[path] = keep
        offlineAfterCut = !blip
    }

    private var offlineAfterCut = false

    /** Nimmt [respond] für [path] zurück. */
    @Synchronized fun respondNormally(path: String) {
        forced.remove(path)
    }

    @Synchronized override fun dispatch(request: RecordedRequest): MockResponse {
        val method = request.method.orEmpty()
        val path = stored(key(request.requestUrl?.encodedPath ?: "/"))
        if (offline) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        requests += "$method $path"
        beforeRequest?.invoke("$method $path")
        forcedResponse(path, method)?.let { return it }
        return response(request, method, path).also { response ->
            if (method in WRITE_METHODS) afterWrite?.invoke("$method $path")
            if ("$method $path" == loseResponse) {
                response.setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
            }
        }
    }

    private fun stored(path: String): String {
        if (!ignoreCase || path in files || path in dirs) return path
        val known = (files.keys + dirs).firstOrNull { it.equals(path, ignoreCase = true) }
        return known ?: (stored(parentOf(path)) + path.removePrefix(parentOf(path)))
    }

    private fun response(request: RecordedRequest, method: String, path: String): MockResponse =
        when (method) {
            "GET" -> files[path]?.let { status(200).setBody(Buffer().write(it.bytes)).setHeader("ETag", it.etag) }
                ?: status(404)
            "HEAD" -> status(if (exists(path)) 200 else 404)
            "PUT" -> put(path, request.body.readByteArray(), request.getHeader("If-Match"))
            "DELETE" -> delete(path)
            "MKCOL" -> mkcol(dirKey(path))
            "PROPFIND" -> propfind(path, request.getHeader("Depth") ?: "infinity")
            else -> status(405)
        }

    private fun forcedResponse(path: String, method: String): MockResponse? {
        val (code, body, only) = forced[path] ?: return null
        return if (only == null || only == method) status(code).setBody(body) else null
    }

    private fun put(path: String, bytes: ByteArray, ifMatch: String?): MockResponse {
        if (ifMatch != null && files[path]?.etag != ifMatch) return status(412)
        if (parentOf(path) !in dirs) return status(409)
        if (dirKey(path) in dirs) return status(405)
        cuts.remove(path)?.let { keep ->
            files[path] = Entry(bytes.copyOf(minOf(keep, bytes.size)), nextEtag(), System.currentTimeMillis() + clockAheadMs)
            offline = offlineAfterCut
            return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        }
        val isNew = path !in files
        val entry = Entry(bytes, nextEtag(), System.currentTimeMillis() + clockAheadMs)
        files[path] = entry
        return status(if (isNew) 201 else 204).setHeader("ETag", entry.etag)
    }

    private fun delete(path: String): MockResponse {
        if (files.remove(path) != null) return status(204)
        val dir = dirKey(path)
        if (dir == "/" || dir !in dirs) return status(404)
        files.keys.removeAll { it.startsWith(dir) }
        dirs.removeAll { it.startsWith(dir) }
        return status(204)
    }

    private fun mkcol(dir: String): MockResponse = when {
        dir in dirs -> status(405)
        parentOf(dir) !in dirs -> status(409)
        else -> status(201).also { dirs += dir }
    }

    private fun propfind(path: String, depth: String): MockResponse {
        if (refuseDepthInfinity && depth == "infinity") return status(403)
        val entries = when {
            path in files -> listOf(path)
            dirKey(path) in dirs -> {
                val dir = dirKey(path)
                val below = (files.keys + dirs).filter { it != dir && it.startsWith(dir) }
                listOf(dir) + when (depth) {
                    "0" -> emptyList()
                    "1" -> below.filter { parentOf(it) == dir }
                    else -> below
                }.sorted()
            }
            else -> return status(404)
        }
        val xml = entries.joinToString("", PROPFIND_HEAD, PROPFIND_TAIL) { responseXml(it) }
        return status(207).setHeader("Content-Type", "application/xml; charset=utf-8").setBody(xml)
    }

    private fun responseXml(path: String): String {
        val file = files[path]
        val props = if (file == null) {
            "<d:resourcetype><d:collection/></d:resourcetype>"
        } else {
            val size = if (path in listedSize) listedSize[path] else file.bytes.size
            "<d:resourcetype/>" + size?.let { "<d:getcontentlength>$it</d:getcontentlength>" }.orEmpty() +
                "<d:getetag>${file.etag}</d:getetag>" +
                "<d:getlastmodified>${httpDate.format(Date(file.modified))}</d:getlastmodified>"
        }
        return "<d:response><d:href>${hrefOf(path)}</d:href><d:propstat><d:prop>$props</d:prop>" +
            "<d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    }

    private fun nextEtag() = "\"e${++etagCounter}\""

    private fun status(code: Int) = MockResponse().setResponseCode(code)

    private companion object {
        val WRITE_METHODS = setOf("PUT", "DELETE", "MKCOL", "MOVE", "COPY", "PROPPATCH")
        const val PROPFIND_HEAD = """<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:">"""
        const val PROPFIND_TAIL = "</d:multistatus>"
        val httpDate = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }

        fun key(path: String) = path.split("/").joinToString("/") {
            URLEncoder.encode(URLDecoder.decode(it.replace("+", "%2B"), "UTF-8"), "UTF-8").replace("+", "%20")
        }

        fun dirKey(path: String) = if (path.endsWith("/")) path else "$path/"

        fun parentOf(path: String) = path.trimEnd('/').substringBeforeLast('/') + "/"
    }
}
