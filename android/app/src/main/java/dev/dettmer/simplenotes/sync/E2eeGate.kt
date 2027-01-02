package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.core.content.edit
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.sync.webdav.NotWebDavException
import dev.dettmer.simplenotes.sync.webdav.RedirectException
import dev.dettmer.simplenotes.sync.webdav.RedirectedStream
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import dev.dettmer.simplenotes.utils.NotificationHelper
import java.io.IOException
import java.io.InputStream

/**
 * 🆕 v2.20.0 (E2EE-Slice 1): Erkennt, dass ein anderes Gerät den Sync-Ordner Ende-zu-Ende
 * verschlüsselt hat, und hält dann jeden Server-Zugriff an. Ohne das Gate schriebe die App still in
 * einen Ordner, den niemand mehr liest, und meldete „synchronisiert".
 *
 * 🆕 v2.28.0 (Slice 4): Mit passendem Schlüssel läuft der Sync weiter, verschlüsselt ([state]).
 *
 * Vertrag (beide Clients, Testvektoren): `project-docs/simple-notes-sync/e2ee/slice-1.md`.
 * Bleibt in der Sync-Schicht: nicht in NotesStorage, Application.onCreate oder Widgets.
 */
internal object E2eeGate {
    enum class Probe { ACTIVE, INACTIVE, ERROR }

    private const val TAG = "E2eeGate"

    /** Mit Anführungszeichen: sonst sperrte eine Soft-404-Seite, die den Pfad `/simple-notes-e2ee/` zurückgibt. */
    private const val MARKER = "\"simple-notes-e2ee\""
    private const val MAX_BODY_BYTES = 64 * 1024
    private const val HTTP_OK = 200
    private val REDIRECTS = 300..399
    private val TRANSIENT_4XX = setOf(401, 407, 408, 425, 429)

    /** Vertragstabelle. [bodyPrefix] sind höchstens die ersten 64 KiB, siehe [readPrefix]. */
    @Suppress("MagicNumber") // HTTP-Statusklassen
    fun classify(code: Int, bodyPrefix: String?): Probe = when (code) {
        in 200..299 -> if (bodyPrefix?.contains(MARKER) == true) Probe.ACTIVE else Probe.INACTIVE
        in TRANSIENT_4XX -> Probe.ERROR
        in 400..499 -> Probe.INACTIVE
        else -> Probe.ERROR
    }

    /** Ohne `readNBytes` (erst API 33). Ein längerer Body wird nicht weitergelesen. */
    fun readPrefix(input: InputStream): String {
        val buf = ByteArray(MAX_BODY_BYTES)
        var n = 0
        while (n < buf.size) {
            val read = input.read(buf, n, buf.size - n)
            if (read < 0) break
            n += read
        }
        return String(buf, 0, n, Charsets.UTF_8)
    }

    /**
     * 🔒 Steckt hinter [error] eine Anmeldeseite vor dem Server? Mitten im Ein- oder Ausschalten liest sie sich sonst wie eine
     * kaputte Notiz, ein fremder Marker oder eine falsche Passphrase. Nach einem Netzfehler geht keine Anfrage hinaus.
     */
    fun isLoginPage(webdav: WebDavClient, folderUrl: String, error: Exception): Boolean {
        val answered = error !is IOException ||
            error is WebDavException ||
            error is NotWebDavException ||
            error is RedirectException ||
            error is E2eeException
        return answered &&
            try {
                webdav.isListed(folderUrl)
                false
            } catch (_: NotWebDavException) {
                true
            } catch (_: RedirectException) {
                true
            } catch (e: WebDavException) {
                // Die Migration folgt keiner Umleitung.
                e.statusCode in REDIRECTS
            } catch (_: IOException) {
                false
            }
    }

    /**
     * Ein GET auf den Marker: sein Text, wenn es einer ist, sonst `null`. Bei [Probe.ERROR] fliegt die ursprüngliche
     * Exception weiter, damit der [SyncExceptionMapper] 401 weiter als Auth-Fehler meldet und der Lauf ohne
     * Schreibzugriff endet. Direktpfade außerhalb des Syncs werten das fail-closed aus.
     */
    fun fetchMarker(webdav: WebDavClient, markerUrl: String): String? {
        var body: String? = null
        val probe = try {
            // get() wirft bei jedem Nicht-2xx, welcher 2xx es war, ändert nichts.
            webdav.get(markerUrl).use { input ->
                classify(HTTP_OK, readPrefix(input).also { body = it }).also {
                    // 🔒 Die 200 einer Anmeldeseite sagt nicht, dass der Marker fehlt. Sonst schriebe ein Gerät ohne
                    // Schlüssel Klartext daneben, und eines mit Schlüssel böte an, die Verschlüsselung auszuschalten.
                    if (it != Probe.ACTIVE && input is RedirectedStream) throw input.redirect
                }
            }
        } catch (e: WebDavException) {
            classify(e.statusCode, null).also { if (it == Probe.ERROR) throw e }
        }
        // 🔒 Dasselbe ohne Umleitung: Ein WebDAV-Server mit einer Seite für fehlende Dateien beantwortet die Nachfrage, eine
        // Anmeldeseite nicht. Kostet nur dort eine Anfrage, sonst kommt für den fehlenden Marker eine 404.
        if (probe == Probe.INACTIVE && body != null) webdav.isListed(markerUrl)
        Logger.d(TAG, "e2ee marker probe: $probe")
        return body.takeIf { probe == Probe.ACTIVE }
    }

    fun migrating(context: Context) = E2eeKeyStore(context).migrating

    /**
     * 🆕 v2.28.0 (E2EE-Slice 4): Zustand des Ziels aus Marker, gespeichertem Schlüssel und Layout-Flag. Ein GET, keine
     * Schlüsselableitung. Prüffehler werfen wie bei [fetchMarker].
     */
    fun state(context: Context, webdav: WebDavClient, urlBuilder: SyncUrlBuilder, serverUrl: String): E2eeState {
        if (migrating(context)) return E2eeState.Locked
        val marker = fetchMarker(webdav, urlBuilder.getE2eeMarkerUrl(serverUrl))
        // Ohne gespeichertes Ziel kein KeyStore-Zugriff, nur ein Prefs-Lesen. Ziel immer kanonisch, wie beim Speichern.
        val key = E2eeKeyStore(context).load(urlBuilder.getServerUrl() ?: serverUrl, urlBuilder.folderName())
        return E2eeState.of(marker, key, urlBuilder.e2eeLayout).also { Logger.d(TAG, "e2ee state: $it") }
    }

    /**
     * Mitten im Lauf, nur wenn der Server etwas nicht (mehr) hat: Hat ein anderes Gerät seit der ersten Prüfung
     * ausgeschaltet und aufgeräumt? Im Klartext ohne Request. Prüffehler werfen wie bei [fetchMarker].
     */
    fun markerGone(webdav: WebDavClient, urlBuilder: SyncUrlBuilder, serverUrl: String): Boolean =
        urlBuilder.e2eeLayout && fetchMarker(webdav, urlBuilder.getE2eeMarkerUrl(serverUrl)) == null

    /**
     * Direktpfade außerhalb des Syncs: frisch prüfen, **fail-closed** (Prüffehler = gesperrt),
     * weil dort kein nächster Lauf nachfasst. Schreibt keinen Zustand.
     */
    fun isLocked(context: Context, webdav: WebDavClient, urlBuilder: SyncUrlBuilder, serverUrl: String): Boolean = try {
        !state(context, webdav, urlBuilder, serverUrl).canSync
    } catch (e: IOException) {
        Logger.w(TAG, "e2ee marker probe failed, treating server as locked: ${e.message}")
        true
    }

    fun undecryptableIds(prefs: SharedPreferences, urlBuilder: SyncUrlBuilder): Set<String> =
        if (urlBuilder.e2eeLayout) prefs.getStringSet(Constants.KEY_E2EE_UNDECRYPTABLE_IDS, null).orEmpty() else emptySet()

    private const val ACTIVE = "e2ee_active"
    private const val MARKER_GONE = "e2ee_marker_gone"
    private const val NEWER_VERSION = "e2ee_newer_version"

    /** 🆕 v2.28.0: Nur für den Status-Dialog, nie gespeichert. Die Migration hat ihren eigenen Auftrag im [E2eeKeyStore]. */
    const val MIGRATING = "e2ee_migrating"

    /** Nur die Sperre des aktuellen Ziels anzeigen. Vor Slice 4 gab es nur [ACTIVE]. */
    fun blockedWhy(prefs: SharedPreferences, urlBuilder: SyncUrlBuilder): String? {
        val stored = prefs.getString(Constants.KEY_E2EE_BLOCKED_MARKER, null) ?: return null
        val serverUrl = urlBuilder.getServerUrl() ?: return null
        if (stored != urlBuilder.getE2eeMarkerUrl(serverUrl)) return null
        return prefs.getString(Constants.KEY_E2EE_BLOCKED_WHY, null) ?: ACTIVE
    }

    fun isBlocked(prefs: SharedPreferences, urlBuilder: SyncUrlBuilder) = blockedWhy(prefs, urlBuilder) != null

    /**
     * Zustand nach einer Prüfung. **Nur** der Sync ruft das: Restore und Direktpfade prüfen
     * Konfigurationen, die gleich wieder verworfen werden können. Protokoll nur beim Übergang,
     * sonst füllte jeder periodische Lauf das Aktivitätsprotokoll.
     */
    fun record(context: Context, prefs: SharedPreferences, markerUrl: String, state: E2eeState) {
        val stored = prefs.getString(Constants.KEY_E2EE_BLOCKED_MARKER, null)
        val previous = prefs.getString(Constants.KEY_E2EE_BLOCKED_WHY, null) ?: ACTIVE
        if (!state.canSync) {
            val why = blockedWhy(state)
            if (stored == markerUrl && previous == why) return
            prefs.edit {
                putString(Constants.KEY_E2EE_BLOCKED_MARKER, markerUrl)
                putString(Constants.KEY_E2EE_BLOCKED_WHY, why)
            }
            Logger.w(TAG, "🔒 Sync paused ($state)")
            ActivityLog.log(ActivityLog.Op.SYNC_BLOCKED, ActivityLog.Src.LOCAL, why = why)
            NotificationHelper.showE2eeBlockedNotification(context, blockedMessage(why, long = true))
        } else if (stored != null) {
            prefs.edit {
                remove(Constants.KEY_E2EE_BLOCKED_MARKER)
                remove(Constants.KEY_E2EE_BLOCKED_WHY)
            }
            Logger.i(TAG, "🔓 Sync resumed ($state)")
            // Nach einem Ordnerwechsel weg vom gesperrten Ordner ist nichts „aufgehoben" worden.
            if (stored == markerUrl) {
                ActivityLog.log(ActivityLog.Op.SYNC_UNBLOCKED, ActivityLog.Src.LOCAL, why = previous)
            }
            NotificationHelper.dismissNotification(context, NotificationHelper.E2EE_BLOCKED_NOTIFICATION_ID)
        }
    }

    @StringRes
    fun blockedMessage(state: E2eeState): Int = blockedMessage(blockedWhy(state))

    @StringRes
    fun blockedMessage(why: String?, long: Boolean = false): Int = when (why) {
        MARKER_GONE -> if (long) R.string.sync_e2ee_marker_gone_long else R.string.sync_e2ee_marker_gone_short
        NEWER_VERSION -> if (long) R.string.sync_e2ee_newer_version_long else R.string.sync_e2ee_newer_version_short
        MIGRATING -> if (long) R.string.sync_e2ee_migrating_long else R.string.sync_e2ee_migrating_short
        // 🆕 v2.28.0 (E2EE-Slice 5): Diese Version kann entsperren, die alten Texte rieten zum Update.
        else -> if (long) R.string.sync_e2ee_locked_long else R.string.sync_e2ee_locked_short
    }

    @StringRes
    fun unblockedMessage(why: String?): Int = when (why) {
        MARKER_GONE -> R.string.activity_op_sync_marker_restored
        NEWER_VERSION -> R.string.activity_op_sync_version_supported
        ACTIVE -> R.string.activity_op_sync_access_restored
        else -> R.string.activity_op_sync_unblocked
    }

    private fun blockedWhy(state: E2eeState) = when (state) {
        E2eeState.MarkerGone -> MARKER_GONE
        E2eeState.NewerVersion -> NEWER_VERSION
        else -> ACTIVE
    }
}
