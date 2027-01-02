package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import com.burgstaller.okhttp.AuthenticationCacheInterceptor
import com.burgstaller.okhttp.CachingAuthenticatorDecorator
import com.burgstaller.okhttp.DispatchingAuthenticator
import com.burgstaller.okhttp.basic.BasicAuthenticator
import com.burgstaller.okhttp.digest.CachingAuthenticator
import com.burgstaller.okhttp.digest.Credentials
import com.burgstaller.okhttp.digest.DigestAuthenticator
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.sync.webdav.HttpsUpgrade
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.redirectGuard
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.Logger
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient

/**
 * 🆕 v2.0.0: Extracted from WebDavSyncService (Commit 18).
 * Manages the WebDAV client lifecycle:
 * - Client creation (credentials, timeout, OkHttp config)
 * - Session caching (one client per sync operation)
 * - Session cleanup (close client + reset caches)
 */
class ConnectionManager(
    private val context: Context,
    private val prefs: SharedPreferences,
    // 🆕 v2.27.0: noch nicht bestätigtes Ziel, seine Zugangsdaten stehen noch nicht im CredentialStore
    private val draft: SyncTargetDraft? = null
) {
    companion object {
        private const val TAG = "ConnectionManager"
        private const val FALLBACK_TIMEOUT_MS = 8000L

        /** Alles, was über [dirsFingerprint] an der Server-Config hängt. Neue Flags hier eintragen. */
        private val FINGERPRINTED_FLAGS = listOf(
            Constants.KEY_NOTES_DIR_ENSURED,
            Constants.KEY_MD_DIR_ENSURED,
            Constants.KEY_ASSETS_DIR_ENSURED,
            Constants.KEY_PRECONDITIONS_UNSUPPORTED,
            Constants.KEY_STALE_ROOT_CLEANED,
            Constants.KEY_MD_MIRRORS_HEALED,
            Constants.KEY_DEEP_PROPFIND_REFUSED
        )

        /**
         * Reads the configured connection timeout from SharedPreferences.
         * Converts seconds to milliseconds, clamped to MIN..MAX range.
         * Single source of truth — also used by SyncGateChecker.
         */
        fun getTimeoutMs(prefs: SharedPreferences): Long {
            return try {
                val seconds = prefs.getInt(
                    Constants.KEY_CONNECTION_TIMEOUT_SECONDS,
                    Constants.DEFAULT_CONNECTION_TIMEOUT_SECONDS
                ).coerceIn(
                    Constants.MIN_CONNECTION_TIMEOUT_SECONDS,
                    Constants.MAX_CONNECTION_TIMEOUT_SECONDS
                )
                seconds * 1000L
            } catch (e: Exception) {
                Logger.d(TAG, "Timeout parsing failed, using fallback ${FALLBACK_TIMEOUT_MS}ms: ${e.message}")
                FALLBACK_TIMEOUT_MS
            }
        }

        /**
         * Prozessweiter Auth-Cache. okhttp-digest cached per `scheme:host:port` (ohne
         * Credentials im Key) — deshalb wird der Cache bei Credential-Wechsel komplett
         * verworfen. Stale Einträge heilen sich sonst via 401 → Decorator selbst.
         */
        private val sharedAuthCache = ConcurrentHashMap<String, CachingAuthenticator>()

        @Volatile
        private var sharedAuthCacheKey: String? = null

        /**
         * 🆕 v2.20.1: Ein Pool für alle Clients der App, damit [closeIdleConnections] jede
         * Leerlauf-Verbindung erreicht. OkHttp räumt sie selbst erst nach 5 min auf der
         * monotonen Uhr ab, und die steht im Tiefschlaf still. Sendet der Server TCP-Keepalives
         * (hacdias/webdav: alle 15 s), weckt jede davon das Gerät. Mit Akku-Ausnahme hält sich
         * eine einzige liegengebliebene Verbindung so stundenlang am Leben.
         */
        internal val sharedPool = ConnectionPool()

        /**
         * Schließt nur Leerlauf-Verbindungen, laufende Requests bleiben unberührt. Aufrufer: Ende
         * jedes [SyncWorker]-Laufs und App im Hintergrund, über den gemeinsamen Pool auch
         * [WebDavClient.close]. Nicht auf dem Main-Thread (TLS-Close).
         */
        fun closeIdleConnections() = sharedPool.evictAll()

        /**
         * 🆕 v2.14.0: Baut den OkHttpClient für WebDAV-Requests.
         *
         * Auth läuft über `okhttp-digest`: [DispatchingAuthenticator] wählt anhand der
         * `WWW-Authenticate`-Challenge zwischen Digest und Basic. Der Auth-Cache
         * (Decorator + Interceptor) sorgt dafür, dass nur der erste Request einen
         * 401-Round-Trip kostet — alle Folge-Requests authentifizieren preemptiv.
         * Der Cache ist prozessweit, überlebt also [clearSession] und kostet damit
         * nur einen 401 pro App-Start statt einen pro Sync.
         *
         * Single source of truth für Timeouts: [getTimeoutMs].
         * 🆕 v2.21.0: [pinSha256] aus [TrustedCertificate.pin], null lässt TLS unverändert.
         */
        fun buildHttpClient(timeoutMs: Long, username: String, password: String, pinSha256: String?): OkHttpClient {
            val credentials = Credentials(username, password)
            val authenticator = DispatchingAuthenticator.Builder()
                .with("digest", DigestAuthenticator(credentials))
                .with("basic", BasicAuthenticator(credentials))
                .build()
            val authCache = sharedAuthCache.also { cache ->
                val key = credentialFingerprint(username, password)
                synchronized(this) {
                    if (sharedAuthCacheKey != key) {
                        cache.clear()
                        sharedAuthCacheKey = key
                    }
                }
            }

            val builder = OkHttpClient.Builder()
                .connectionPool(sharedPool)
                .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .authenticator(CachingAuthenticatorDecorator(authenticator, authCache))
                .addInterceptor(HttpsUpgrade())
                .addInterceptor(AuthenticationCacheInterceptor(authCache))
                .addNetworkInterceptor(closeAfterHead)
                .addNetworkInterceptor(redirectGuard)
            return TrustedCertificate.apply(builder, pinSha256).build()
        }

        /**
         * 🔧 v2.20.2: HEAD-Verbindungen nie in den Pool. Manche Server hängen an die Antwort
         * (meist die 401) trotzdem einen Body. OkHttp liest ihn nicht, der nächste Request auf der
         * Verbindung bekommt ihn als Statuszeile (`ProtocolException`, kein Retry). Seit dem
         * geteilten Pool (v2.20.1) traf das jeden Sync. Netzwerk-Interceptor, damit auch der
         * Auth-Folge-HEAD den Header trägt.
         */
        internal val closeAfterHead = Interceptor { chain ->
            val request = chain.request()
            chain.proceed(
                if (request.method == "HEAD") request.newBuilder().header("Connection", "close").build() else request
            )
        }

        /** SHA-256 über `user:pass` — der Klartext darf nirgends gehalten oder geloggt werden. */
        private fun credentialFingerprint(username: String, password: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest("$username:$password".toByteArray())
                .joinToString("") { "%02x".format(it) }

        @VisibleForTesting
        internal fun clearSharedAuthCacheForTest() {
            synchronized(this) {
                sharedAuthCache.clear()
                sharedAuthCacheKey = null
            }
        }
    }

    // ⚡ v1.3.1 Performance: Session-cached WebDAV client
    private var sessionClient: WebDavClient? = null

    /**
     * 🆕 v2.14.0: Die drei Dir-Flags liegen in den Prefs statt im Session-Speicher — sonst zahlt
     * jeder Sync die Verifikationsrequests erneut. Gültig sind sie nur, solange der
     * [dirsFingerprint] passt; jede Änderung an Server-URL, Sync-Ordner oder Benutzername
     * invalidiert sie also von selbst.
     *
     * Ergänzend heilen sich die Flags bei 404/409 vom Server (siehe Aufrufer).
     */
    private val dirsFingerprint: String
        get() = listOfNotNull(
            prefs.getString(Constants.KEY_SERVER_URL, "").orEmpty(),
            prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME).orEmpty(),
            CredentialStore.getUsername(context).orEmpty(),
            // 🆕 v2.27.0 (E2EE-Slice 3): sonst gälte <sf>-e2ee/ nach dem Umschalten als schon angelegt.
            // Im Klartext-Layout fehlt das Element, der Fingerprint bleibt wie bisher.
            "e2ee".takeIf { SyncUrlBuilder(prefs).e2eeLayout }
        ).joinToString("|")

    private fun dirEnsured(key: String): Boolean =
        prefs.getBoolean(key, false) &&
            prefs.getString(Constants.KEY_DIRS_ENSURED_FINGERPRINT, null) == dirsFingerprint

    private fun setDirEnsured(key: String, value: Boolean) = prefs.edit {
        // Alle Flags teilen sich den Fingerprint. Gehören sie noch zum alten, machte der neue sie wieder gültig.
        if (value && prefs.getString(Constants.KEY_DIRS_ENSURED_FINGERPRINT, null) != dirsFingerprint) {
            FINGERPRINTED_FLAGS.forEach { remove(it) }
        }
        putBoolean(key, value)
        if (value) putString(Constants.KEY_DIRS_ENSURED_FINGERPRINT, dirsFingerprint)
    }

    /** Tracks whether the notes/ directory has been verified for the current server config. */
    var notesDirEnsured: Boolean
        get() = dirEnsured(Constants.KEY_NOTES_DIR_ENSURED)
        set(value) = setDirEnsured(Constants.KEY_NOTES_DIR_ENSURED, value)

    /** Tracks whether the notes-md/ directory has been verified for the current server config. */
    var markdownDirEnsured: Boolean
        get() = dirEnsured(Constants.KEY_MD_DIR_ENSURED)
        set(value) = setDirEnsured(Constants.KEY_MD_DIR_ENSURED, value)

    /** 🆕 Bild-Attachments: same, for notes-assets/. */
    var assetsDirEnsured: Boolean
        get() = dirEnsured(Constants.KEY_ASSETS_DIR_ENSURED)
        set(value) = setDirEnsured(Constants.KEY_ASSETS_DIR_ENSURED, value)

    /**
     * 🆕 v2.16.0: `true`, sobald der Server das `If-Match` beim PUT nicht verarbeiten kann
     * (400/501). Der Upload läuft dann wieder ohne Precondition — lieber kein Konfliktschutz
     * als ein Server, auf den nichts mehr hochgeladen werden kann.
     *
     * Teilt sich Speicherung und [dirsFingerprint] mit den Dir-Flags: Ein Wechsel von Server,
     * Ordner oder Benutzer probiert die Precondition von selbst wieder aus.
     */
    var preconditionsUnsupported: Boolean
        get() = dirEnsured(Constants.KEY_PRECONDITIONS_UNSUPPORTED)
        set(value) = setDirEnsured(Constants.KEY_PRECONDITIONS_UNSUPPORTED, value)

    /**
     * 🆕 v2.14.0: Der Scan nach dem stale `/`-Verzeichnis (Artefakt eines behobenen
     * Double-Slash-Bugs) läuft einmal pro Server-Config statt bei jedem Import.
     * Trade-off: schreibt ein alter Client das Artefakt erneut, wird es erst beim nächsten
     * Config-Wechsel geräumt — vertretbar, weil der verursachende Bug behoben ist.
     */
    var staleRootCleaned: Boolean
        get() = dirEnsured(Constants.KEY_STALE_ROOT_CLEANED)
        set(value) = setDirEnsured(Constants.KEY_STALE_ROOT_CLEANED, value)

    /**
     * 🆕 v2.19.0: Der Aufräumlauf für doppelte MD-Kopien ([MarkdownSyncManager.healStaleMirrors])
     * lief für diese Server-Config. Ein Wechsel von Server, Ordner oder Benutzer lässt ihn erneut zu.
     */
    var mdMirrorsHealed: Boolean
        get() = dirEnsured(Constants.KEY_MD_MIRRORS_HEALED)
        set(value) = setDirEnsured(Constants.KEY_MD_MIRRORS_HEALED, value)

    /**
     * 🆕 v2.14.0: `true`, sobald der Server ein `Depth: infinity`-PROPFIND abgelehnt hat
     * (403/400/507). Ohne dieses Flag zahlte jeder Sync gegen so einen Server einen
     * Fehlversuch. Ein Server-/Config-Wechsel lässt es über den Fingerprint verfallen,
     * der Deep-Scan wird dort also erneut versucht.
     */
    var deepPropfindRefused: Boolean
        get() = dirEnsured(Constants.KEY_DEEP_PROPFIND_REFUSED)
        set(value) = setDirEnsured(Constants.KEY_DEEP_PROPFIND_REFUSED, value)

    /**
     * Returns the cached WebDAV client or creates a new one.
     * Saves ~100ms per call by reusing the existing client.
     * internal for NotesImportWizard access (Issue #21).
     */
    internal fun getOrCreateClient(): WebDavClient? {
        sessionClient?.let {
            Logger.d(TAG, "⚡ Reusing cached WebDAV client")
            return it
        }
        val client = createClient()
        sessionClient = client
        return client
    }

    /**
     * Creates a new WebDavClient with credentials and timeout from SharedPreferences.
     *
     * v1.8.2: readTimeout added — prevents indefinite wait on hanging servers.
     * v1.10.0: Configurable timeout from SharedPreferences.
     * v2.14.0: Eigener Client statt WebDavClient; Basic + Digest via okhttp-digest.
     */
    private fun createClient(): WebDavClient? {
        val username = (if (draft != null) draft.username.ifEmpty { null } else CredentialStore.getUsername(context)) ?: return null
        val password = (if (draft != null) draft.password else CredentialStore.getPassword(context)) ?: return null

        Logger.d(TAG, "🔧 Creating WebDavClient")

        val pin = TrustedCertificate.pin(prefs, prefs.getString(Constants.KEY_SERVER_URL, null))
        return WebDavClient(buildHttpClient(getTimeoutMs(), username, password, pin))
    }

    /**
     * Clears the session cache and closes the WebDAV client.
     * Called at the end of each syncNotes() invocation.
     */
    fun clearSession() {
        sessionClient?.let { client ->
            try {
                client.close()
                Logger.d(TAG, "🧹 WebDAV client closed")
            } catch (e: Exception) {
                Logger.w(TAG, "Failed to close WebDAV client: ${e.message}")
            }
        }
        sessionClient = null
        // Dir-Flags bleiben bewusst stehen — sie hängen am Server-Fingerprint, nicht an der Session.
        if (BuildConfig.DEBUG) {
            Logger.d(TAG, "🧹 Session caches cleared")
        }
    }

    /** Delegates to the Companion implementation — preserves existing call sites. */
    fun getTimeoutMs(): Long = Companion.getTimeoutMs(prefs)
}
