package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore

/**
 * 🆕 v2.27.0: Server, Ordner und Benutzer, für die der Sync-Status der Notizen gilt. SYNCED heißt „liegt auf
 * *diesem* Ziel“. Ohne das Ziel dazu hielt die Löscherkennung nach einem Wechsel jede Notiz, die dort fehlt,
 * für gelöscht. Weicht es ab, gleicht der Sync vorher ab ([WebDavSyncService.adoptNewTarget]).
 */
internal object SyncTarget {
    /** Ohne Schema: http oder https ist derselbe Server. Den Hostnamen normalisiert [SyncUrlBuilder.getServerUrl]. */
    private fun current(context: Context, prefs: SharedPreferences): String? {
        val urls = SyncUrlBuilder(prefs)
        val notesUrl = urls.getServerUrl()?.takeIf { it.isNotBlank() }?.let(urls::getNotesUrl) ?: return null
        return of(context, notesUrl)
    }

    /** Für die Migration, die das Ziel zusammen mit dem Layout-Flag in einem Schreibvorgang umstellt. */
    fun of(context: Context, notesUrl: String) = notesUrl.substringAfter("://") + "|" + CredentialStore.getUsername(context).orEmpty()

    fun hasChanged(context: Context, prefs: SharedPreferences): Boolean {
        val known = prefs.getString(Constants.KEY_SYNC_STATE_TARGET, null) ?: return false
        val current = current(context, prefs) ?: return false
        return known != current
    }

    /** Ab jetzt gilt der Sync-Status für das eingestellte Ziel. */
    fun remember(context: Context, prefs: SharedPreferences) {
        val current = current(context, prefs) ?: return
        if (prefs.getString(Constants.KEY_SYNC_STATE_TARGET, null) != current) {
            prefs.edit { putString(Constants.KEY_SYNC_STATE_TARGET, current) }
        }
    }

    /** Beim App-Start, vor jeder Änderung am Ziel: Installationen von vor v2.27.0 kennen ihres noch nicht. */
    fun rememberIfUnknown(context: Context, prefs: SharedPreferences) {
        if (!prefs.contains(Constants.KEY_SYNC_STATE_TARGET)) remember(context, prefs)
    }
}

/** Ziel samt Zugangsdaten aus den Server-Einstellungen, solange es nicht bestätigt ist. */
class SyncTargetDraft(val serverUrl: String, val folderName: String, val username: String, val password: String)

/** Dieselben Prefs, nur mit anderem Server und Ordner. Geschrieben wird wie sonst. */
internal fun SharedPreferences.withTarget(serverUrl: String, folderName: String): SharedPreferences =
    object : SharedPreferences by this {
        override fun getString(key: String?, defValue: String?): String? = when (key) {
            Constants.KEY_SERVER_URL -> serverUrl
            Constants.KEY_SYNC_FOLDER_NAME -> folderName
            else -> this@withTarget.getString(key, defValue)
        }
    }
