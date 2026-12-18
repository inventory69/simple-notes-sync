package dev.dettmer.simplenotes.crypto

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import dev.dettmer.simplenotes.utils.CredentialKeyProvider
import dev.dettmer.simplenotes.utils.Logger
import dev.dettmer.simplenotes.utils.decryptCredential
import dev.dettmer.simplenotes.utils.deleteCredentialKey
import dev.dettmer.simplenotes.utils.encryptCredential
import dev.dettmer.simplenotes.utils.keyStoreKeyProvider

private const val TAG = "E2eeKeyStore"
private const val PREFS_NAME = "e2ee"
private const val KEY_MASTER = "master_key"
private const val KEY_TARGET = "target"
internal const val E2EE_KEY_ALIAS = "e2ee_master_key"

/**
 * 🔐 Hält den E2EE-Masterkey auf dem Gerät: unter einem eigenen AndroidKeyStore-Schlüssel ohne
 * User-Auth-Bindung (wie die Zugangsdaten, der Hintergrund-Sync läuft auch gesperrt), hex in einer
 * eigenen Prefs-Datei. Was auf dem Server liegt, regelt [E2eeMarker].
 *
 * Der Schlüssel gilt nur für das Ziel, für das er gespeichert wurde (Server-URL und Sync-Ordner). Nach einem
 * Wechsel liefert [load] null, sonst sähe ein Klartext-Ordner aus wie einer, dessen Marker gelöscht wurde.
 * ponytail: ein Platz pro Gerät, wer zwischen zwei E2EE-Zielen wechselt, gibt die Passphrase neu ein.
 */
internal class E2eeKeyStore(
    context: Context,
    private val keyProvider: CredentialKeyProvider = defaultKeyProvider
) {
    companion object {
        /** Test-Seam wie [dev.dettmer.simplenotes.utils.CredentialStore.keyProvider]: Sync-Tests haben keinen AndroidKeyStore. */
        @VisibleForTesting
        internal var defaultKeyProvider: CredentialKeyProvider = keyStoreKeyProvider(E2EE_KEY_ALIAS)
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(masterKey: ByteArray, serverUrl: String, syncFolder: String) {
        val key = checkNotNull(keyProvider.secretKey(create = true)) { "No keystore key" }
        prefs.edit {
            putString(KEY_MASTER, encryptCredential(key, masterKey.toHexString()))
            putString(KEY_TARGET, target(serverUrl, syncFolder))
        }
    }

    /**
     * Masterkey oder null: nie gespeichert, für ein anderes Ziel gespeichert, KeyStore-Schlüssel weg (App-Daten
     * gelöscht und Prefs zurückgespielt) oder unlesbar. Null heißt für den Sync „kein Schlüssel für dieses Ziel“,
     * nie ein harter Fehler.
     */
    fun load(serverUrl: String, syncFolder: String): ByteArray? {
        if (prefs.getString(KEY_TARGET, null) != target(serverUrl, syncFolder)) return null
        val stored = prefs.getString(KEY_MASTER, null) ?: return null
        return try {
            val key = keyProvider.secretKey(create = false) ?: return null
            decryptCredential(key, stored).hexToByteArray()
        } catch (e: Exception) {
            Logger.w(TAG, "Stored E2EE key unreadable (${e.javaClass.simpleName})")
            null
        }
    }

    fun clear() {
        prefs.edit {
            remove(KEY_MASTER)
            remove(KEY_TARGET)
        }
        deleteCredentialKey(E2EE_KEY_ALIAS)
    }

    private fun target(serverUrl: String, syncFolder: String) = "${serverUrl.trimEnd('/')}/$syncFolder"
}
