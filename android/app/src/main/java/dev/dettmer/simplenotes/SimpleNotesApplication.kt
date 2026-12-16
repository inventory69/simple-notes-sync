package dev.dettmer.simplenotes

import android.app.Application
import android.content.Context
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.size.Precision
import dev.dettmer.simplenotes.security.AppLock
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.ConnectionManager
import dev.dettmer.simplenotes.sync.NetworkMonitor
import dev.dettmer.simplenotes.sync.SyncStateManager
import dev.dettmer.simplenotes.sync.SyncTarget
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.Logger
import dev.dettmer.simplenotes.utils.NoteCorruptionRepair
import dev.dettmer.simplenotes.utils.NotificationHelper
import dev.dettmer.simplenotes.utils.SyncDebugLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SimpleNotesApplication : Application(), SingletonImageLoader.Factory {
    companion object {
        private const val TAG = "SimpleNotesApp"
    }

    lateinit var networkMonitor: NetworkMonitor // Public access für SettingsActivity

    // Application-scoped coroutine scope for non-UI background work
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Precision.EXACT verhindert, dass ein klein gecachtes Bitmap (z.B. Inline-Vorschau) bei
    // einem größeren Request (z.B. Block-Bild) hochskaliert statt neu dekodiert wird.
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).precision(Precision.EXACT).build()

    /**
     * 🌍 v1.7.1: Apply app locale to Application Context
     *
     * This ensures ViewModels and other components using Application Context
     * get the correct locale-specific strings.
     */
    override fun attachBaseContext(base: Context) {
        // Apply the app locale before calling super
        // This is handled by AppCompatDelegate which reads from system storage
        super.attachBaseContext(base)
    }

    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate() {
        super.onCreate()

        // 🔧 v2.7.0: Compose Foundation 1.11 (BOM 2026.05.01) unterdrückt während
        // animateScrollToItem() sämtliche Modifier.animateItem-Placement-Animationen
        // (LazyListState.skipItemPlacementAnimation → measureLazyList überspringt
        // LazyLayoutItemAnimator.onMeasured). Das verschluckt die Uncheck-Reorder-
        // Animation der Checkliste (Uncheck → ScrollToTop läuft im selben Fenster)
        // und hinterlässt veraltete Animator-Baselines → Reorder-Artefakte beim
        // nächsten User-Scroll. Flag aus → exaktes Foundation-1.10-Verhalten.
        // Upstream-Rollout-Flag, wird in einer künftigen Version entfernt
        // (b/493183465) → beim nächsten Compose-Bump prüfen; Details siehe
        // project-docs/simple-notes-sync/FIX-checklist-reorder-animation-compose-1.11.md
        // Geprüft v2.19.0 (BOM 2026.09.00, Foundation 1.12.1): Flag existiert und wird in
        // LazyListMeasureKt weiter gelesen, obwohl die Release-Notes es ab 1.12.0-alpha01
        // als entfernt führen — Bytecode prüfen, nicht den Notes glauben.
        ComposeFoundationFlags.isSkipItemPlacementAnimationFixEnabled = false

        AppLock.init(this)

        // 🆕 v2.20.1: App im Hintergrund → Leerlauf-Verbindungen schließen (siehe ConnectionManager.sharedPool)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                applicationScope.launch(Dispatchers.IO) { ConnectionManager.closeIdleConnections() }
            }
        })

        val prefs = getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

        // 🔧 Hotfix v1.6.2: Migrate offline mode setting BEFORE any ViewModel initialization
        // This prevents the offline mode bug where users updating from v1.5.0 incorrectly
        // appear as offline even though they have a configured server
        migrateOfflineModeSetting(prefs)

        // File-Logging ZUERST aktivieren (damit alle Logs geschrieben werden!)
        if (prefs.getBoolean("file_logging_enabled", false)) {
            Logger.enableFileLogging(this)
            Logger.d(TAG, "📝 File logging enabled at Application startup")
        }

        // 🔐 v2.17.0 (WP-3): Credentials in den AndroidKeyStore-verschlüsselten Store holen —
        // aus dem alten Tink-Store, aus den regulären Prefs (dort landeten sie bei defektem
        // Keyset im Klartext) oder aus der Fallback-Datei (Zurückbeförderung).
        // Läuft NACH dem File-Logging: Wenn der KeyStore hier repariert wird, ist das der
        // einzige Ort, an dem man das je zu sehen bekommt — vorher fiel die Meldung raus.
        CredentialStore.migrateIfNeeded(this)

        // 🆕 v2.27.0: vor jedem Sync und jeder Einstellung, sonst wäre ein Wechsel direkt nach dem Update unsichtbar
        SyncTarget.rememberIfUnknown(this, prefs)

        // 🆕 v2.2.0: Persistent sync debug logger
        SyncDebugLogger.init(this)

        // 🆕 Issue #128 Teil 3: Aktivitätsprotokoll — immer aktiv, kein Opt-in
        ActivityLog.init(this)

        // 🆕 v2.19.0: letzter Sync-Fehler für den Sync-Status-Dialog
        SyncStateManager.init(prefs)

        Logger.d(TAG, "🚀 Application onCreate()")

        // Initialize notification channel
        NotificationHelper.createNotificationChannel(this)
        Logger.d(TAG, "✅ Notification channel created")

        // Initialize NetworkMonitor (WorkManager-based)
        // VORTEIL: WorkManager läuft auch ohne aktive App!
        networkMonitor = NetworkMonitor(applicationContext)

        // Start WorkManager periodic sync
        // Dies läuft im Hintergrund auch wenn App geschlossen ist
        networkMonitor.startMonitoring()

        // 🔒 v2.3.0 (FIX-013): Timestamp-based stale sync state cleanup.
        // Replaces unconditional reset with checkAndResetStaleState() which
        // also handles stuck states from configuration changes without process kill.
        SyncStateManager.checkAndResetStaleState()
        Logger.d(TAG, "✅ WorkManager-based auto-sync initialized")

        // 🔧 v2.2.0: Einmalige Reparatur korrupter Checklist-Titel (Bug #07)
        applicationScope.launch {
            try {
                val storage = NotesStorage(this@SimpleNotesApplication)
                NoteCorruptionRepair.repairIfNeeded(storage, prefs)
            } catch (e: Exception) {
                Logger.e(TAG, "⚠️ Corruption repair failed (non-fatal)", e)
            }
        }
    }

    override fun onTerminate() {
        super.onTerminate()

        Logger.d(TAG, "🛑 Application onTerminate()")

        // WorkManager läuft weiter auch nach onTerminate!
        // Nur bei deaktiviertem Auto-Sync stoppen wir es
    }

    /**
     * �🔧 Hotfix v1.6.2: Migrate offline mode setting for updates from v1.5.0
     *
     * Problem: KEY_OFFLINE_MODE didn't exist in v1.5.0, but MainViewModel
     * and NoteEditorViewModel use `true` as default, causing existing users
     * with configured servers to appear in offline mode after update.
     *
     * Fix: Set the key BEFORE any ViewModel is initialized based on whether
     * a server was already configured.
     */
    private fun migrateOfflineModeSetting(prefs: android.content.SharedPreferences) {
        if (!prefs.contains(Constants.KEY_OFFLINE_MODE)) {
            val serverUrl = prefs.getString(Constants.KEY_SERVER_URL, null)
            val hasServerConfig = !serverUrl.isNullOrEmpty() &&
                serverUrl != "http://" &&
                serverUrl != "https://"

            // If server was configured → offlineMode = false (continue syncing)
            // If no server → offlineMode = true (new users / offline users)
            val offlineModeValue = !hasServerConfig
            prefs.edit { putBoolean(Constants.KEY_OFFLINE_MODE, offlineModeValue) }

            Logger.i(
                TAG,
                "🔄 Migrated offline_mode_enabled: hasServer=$hasServerConfig → offlineMode=$offlineModeValue"
            )
        }
    }
}
