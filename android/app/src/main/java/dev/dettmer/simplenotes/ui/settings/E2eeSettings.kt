package dev.dettmer.simplenotes.ui.settings

import com.google.gson.JsonParser
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.E2eeGate
import dev.dettmer.simplenotes.sync.MigrationPhase
import dev.dettmer.simplenotes.sync.MigrationStatus
import dev.dettmer.simplenotes.sync.MigrationStop
import dev.dettmer.simplenotes.sync.NotesKeepChangingException
import dev.dettmer.simplenotes.sync.SyncUrlBuilder
import dev.dettmer.simplenotes.sync.WebDavSyncService
import dev.dettmer.simplenotes.sync.webdav.NotWebDavException
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Welcher Dialog gerade offen ist. Passphrase und Code nur im Speicher, nie im Saved State. */
internal sealed interface E2eeDialog {
    data object Passphrase : E2eeDialog

    data class ShowCode(val passphrase: String, val code: String) : E2eeDialog

    data class ConfirmCode(val passphrase: String, val code: String) : E2eeDialog

    /** Alter verschlüsselter Ordner ohne Marker auf dem Server, Einschalten erst nach Bestätigung ([MigrationStop.LEFTOVER]). */
    data class ReplaceLeftover(val passphrase: String, val code: String) : E2eeDialog

    /** Bilder fehlen hier und auf dem Server, Einschalten erst nach Bestätigung ([MigrationStop.IMAGE]). [notes]: Titel. */
    data class SkipImages(val passphrase: String, val code: String, val notes: List<String>) : E2eeDialog

    data object Unlock : E2eeDialog

    data object Verify : E2eeDialog

    data object TurnOff : E2eeDialog

    data object Cleanup : E2eeDialog
}

/**
 * 🆕 v2.28.0 (E2EE-Slice 5): Verschlüsselung des Sync-Ordners einrichten, entsperren, prüfen, ausschalten, bereinigen.
 * Plan: `project-docs/simple-notes-sync/e2ee/slice-5.md`. Die Arbeit selbst liegt in [WebDavSyncService].
 */
internal class E2eeSettings(private val ctx: SettingsContext) {
    sealed interface Status {
        data object Checking : Status

        /** Kein Server eingerichtet oder Offline-Modus. */
        data object NoServer : Status

        data object Unreachable : Status

        data object LoginPage : Status

        data object Off : Status

        data object On : Status

        /** Verschlüsselt, aber hier fehlt der passende Schlüssel: anderes Gerät, Gerätewechsel. Kein Fehler. */
        data object NeedsSecret : Status

        data object MarkerGone : Status

        data object NewerVersion : Status

        data class Migrating(val phase: MigrationPhase?, val stop: MigrationStop?) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Checking)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    // Hier statt im Screen: Die App-Sperre verwirft beim Sperren den ganzen Inhalt. Wer den Code gerade im
    // Passwortmanager ablegt, finge sonst nach dem Entsperren mit einem neuen Code von vorne an.
    private val _dialog = MutableStateFlow<E2eeDialog?>(null)
    val dialog: StateFlow<E2eeDialog?> = _dialog.asStateFlow()

    fun showDialog(dialog: E2eeDialog?) {
        _dialog.value = dialog
    }

    /** Für den Untertitel der Sicherheits-Karte, ohne Netz. Nur das aktuelle Ziel zählt. */
    fun isOnLocally(): Boolean = SyncUrlBuilder(ctx.prefs).e2eeLayout || E2eeGate.migrating(ctx.app)

    /** Nicht bei offenem Dialog: [work] verwirft dessen Bestätigung, solange die Prüfung noch läuft. */
    fun refresh() {
        if (_dialog.value == null) work { _status.value = load() }
    }

    private suspend fun load(): Status {
        if (E2eeGate.migrating(ctx.app)) return Status.Migrating(storedPhase(), null)
        if (ctx.prefs.getBoolean(Constants.KEY_OFFLINE_MODE, false)) return Status.NoServer
        val service = WebDavSyncService(ctx.app)
        if (service.getServerUrl() == null) return Status.NoServer
        val state = try {
            service.e2eeState()
        } catch (e: NotWebDavException) {
            Logger.w(TAG, "E2EE state check failed: ${e.message}")
            return Status.LoginPage
        }
        return when (state) {
            null -> Status.Unreachable
            E2eeState.Plain -> Status.Off
            is E2eeState.Unlocked -> Status.On
            E2eeState.Locked -> Status.NeedsSecret
            E2eeState.MarkerGone -> Status.MarkerGone
            E2eeState.NewerVersion -> Status.NewerVersion
        }
    }

    private fun storedPhase(): MigrationPhase? = try {
        MigrationPhase.valueOf(JsonParser.parseString(E2eeKeyStore(ctx.app).readMigration()).asJsonObject["phase"].asString)
    } catch (e: Exception) {
        Logger.w(TAG, "Unreadable migration job: ${e.javaClass.simpleName}")
        null
    }

    /** Neuer Recovery-Code für die Einrichtung, wird erst mit [enable] gültig. */
    fun newRecoveryCode(): String = RecoveryCode.generate()

    /**
     * [replace]: Der Nutzer hat bestätigt, dass ein alter verschlüsselter Ordner ohne Marker gelöscht wird. [skipImages]: Es
     * darf ohne die fehlenden Bilder weitergehen.
     */
    fun enable(passphrase: String, recoveryCode: String, replace: Boolean = false, skipImages: Boolean = false) = work {
        _dialog.value = null
        val result = WebDavSyncService(ctx.app).startMigration(passphrase, recoveryCode, replace, skipImages)
        val question = when (result.reason) {
            MigrationStop.LEFTOVER -> E2eeDialog.ReplaceLeftover(passphrase, recoveryCode).takeIf { !replace }
            MigrationStop.IMAGE -> E2eeDialog.SkipImages(passphrase, recoveryCode, result.notes)
            else -> null
        }
        if (question == null) {
            show(result)
        } else {
            _status.value = load()
            _dialog.value = question
        }
    }

    fun resume() = work { show(WebDavSyncService(ctx.app).resumeMigration()) }

    fun abort() = work {
        val service = WebDavSyncService(ctx.app)
        val status = service.abortMigration()
        ctx.toast(ctx.string(stopMessage(status.reason)))
        // Wie nach dem Ausschalten: Bis zu diesem Sync lehnte ein sofortiges Wiedereinschalten mit TARGET ab.
        if (!E2eeGate.migrating(ctx.app)) service.syncNotes(ActivityLog.Trigger.SETTINGS)
        _status.value = load()
    }

    /** Beitreten, nach einem Gerätewechsel entsperren oder nach einem neuen Schlüssel neu abgleichen. */
    fun unlock(secret: String) = work {
        try {
            val service = WebDavSyncService(ctx.app)
            val joined = service.joinEncryption(secret)
            ctx.toast(ctx.string(if (joined == null) R.string.e2ee_join_not_ready else R.string.e2ee_unlocked))
            // Sonst stünde „Synchronisierung läuft weiter“ da, bis irgendein Auslöser kommt.
            if (joined != null) service.syncNotes(ActivityLog.Trigger.SETTINGS)
        } catch (_: E2eeException) {
            ctx.toast(ctx.string(R.string.e2ee_wrong_secret))
        }
        _status.value = load()
    }

    fun verify(secret: String) = work {
        val ok = WebDavSyncService(ctx.app).verifyEncryptionSecret(secret)
        ctx.toast(ctx.string(if (ok) R.string.e2ee_verify_ok else R.string.e2ee_wrong_secret))
    }

    /** Erst ein Sync, damit keine offene Änderung im Klartext fehlt. Auch die Antwort auf „Marker fehlt“. */
    fun disable() = work {
        val service = WebDavSyncService(ctx.app)
        if (_status.value != Status.MarkerGone) {
            if (!service.syncNotes(null).isSuccess) {
                ctx.toast(ctx.string(R.string.e2ee_sync_first))
                return@work
            }
            // Ein offener Konflikt fehlte im Klartext, E2eeSwitch.disable lehnt dann ab. Hier mit Grund statt „im Log“.
            if (NotesStorage(ctx.app).loadAllNotes().any { it.syncStatus == SyncStatus.CONFLICT }) {
                ctx.toast(ctx.string(R.string.e2ee_turn_off_conflicts))
                return@work
            }
        }
        try {
            service.disableEncryption()
        } catch (e: NotesKeepChangingException) {
            Logger.w(TAG, "Encryption stays on: ${e.message}")
            ctx.toast(ctx.string(R.string.e2ee_turn_off_busy))
            return@work
        }
        ctx.toast(ctx.string(R.string.e2ee_turned_off))
        // Gleicht den Zielwechsel gleich ab. Sonst lehnte ein sofortiges Wiedereinschalten mit TARGET ab.
        service.syncNotes(ActivityLog.Trigger.SETTINGS)
        _status.value = load()
    }

    fun removePlaintext() = work {
        WebDavSyncService(ctx.app).removePlaintextCopy()
        ctx.toast(ctx.string(R.string.e2ee_cleanup_done))
    }

    private suspend fun show(result: MigrationStatus) {
        if (result.reason == MigrationStop.FINISHED) {
            ctx.toast(ctx.string(R.string.e2ee_enabled_done))
        } else {
            ctx.toast(ctx.string(stopMessage(result.reason)))
        }
        _status.value = load().let { if (it is Status.Migrating) it.copy(stop = result.reason) else it }
    }

    /** Eine Aktion zur Zeit. Fehler landen als Snackbar, der Zustand wird neu gelesen. */
    private fun work(block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        ctx.scope.launch {
            try {
                block()
            } catch (e: NotWebDavException) {
                failed(e, R.string.sync_error_login_page)
            } catch (e: Exception) {
                failed(e, R.string.e2ee_action_failed)
            } finally {
                _busy.value = false
            }
        }
    }

    private suspend fun failed(e: Exception, message: Int) {
        Logger.e(TAG, "E2EE action failed: ${e.javaClass.simpleName}: ${e.message}")
        ctx.toast(ctx.string(message))
        _status.value = load()
    }

    companion object {
        private const val TAG = "E2eeSettings"

        private const val MAX_TITLES = 3

        /** Die Notizen für `e2ee_stop_image`, in einer Zeile. */
        fun titles(notes: List<String>, untitled: String): String =
            notes.joinToString(limit = MAX_TITLES, truncated = "…") { it.ifBlank { untitled } }

        /** Was der Nutzer zu einem Halt der Migration wissen muss. `e2ee_stop_image` braucht dazu [titles]. */
        fun stopMessage(stop: MigrationStop?): Int = when (stop) {
            MigrationStop.NETWORK -> R.string.e2ee_stop_network
            MigrationStop.LOGIN_PAGE -> R.string.sync_error_login_page
            MigrationStop.CONFLICT -> R.string.e2ee_stop_conflict
            MigrationStop.TARGET -> R.string.e2ee_stop_target
            MigrationStop.MARKER -> R.string.e2ee_stop_marker
            MigrationStop.MARKER_GONE -> R.string.e2ee_stop_marker_gone
            MigrationStop.IMAGE -> R.string.e2ee_stop_image
            MigrationStop.OWNERSHIP -> R.string.e2ee_stop_ownership
            MigrationStop.LEFTOVER -> R.string.e2ee_stop_leftover
            MigrationStop.SOURCE -> R.string.e2ee_stop_source
            MigrationStop.STORAGE -> R.string.e2ee_stop_storage
            MigrationStop.ABORTED -> R.string.e2ee_aborted
            MigrationStop.ABORTED_ELSEWHERE -> R.string.e2ee_aborted_elsewhere
            MigrationStop.FINISHED -> R.string.e2ee_enabled_done
            MigrationStop.PAUSED, null -> R.string.e2ee_stop_paused
        }
    }
}
