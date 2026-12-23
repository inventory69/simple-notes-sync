package dev.dettmer.simplenotes.sync

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore
import dev.dettmer.simplenotes.utils.Logger
import dev.dettmer.simplenotes.utils.NotificationHelper
import dev.dettmer.simplenotes.utils.SyncDebugLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LargeClass")
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private const val TAG = "SyncWorker"

        // WorkManager stop reason codes (mirrors WorkInfo.STOP_REASON_* constants, API 31+)
        private const val STOP_REASON_QUOTA = 10
        private const val STOP_REASON_BACKGROUND_RESTRICTION = 11
        private const val STOP_REASON_APP_STANDBY = 12

        /** `getTags()` ist ein ungeordnetes Set — anders als [tagOrUnknown] hier keine Set-Reihenfolge-Annahme. */
        internal fun triggerFromTags(tags: Set<String>): ActivityLog.Trigger? = when {
            Constants.SYNC_ONSAVE_TAG in tags -> ActivityLog.Trigger.ONSAVE
            Constants.SYNC_WIFI_CONNECT_TAG in tags -> ActivityLog.Trigger.WIFI_CONNECT
            Constants.SYNC_WIFI_FALLBACK_TAG in tags -> ActivityLog.Trigger.WIFI_FALLBACK
            Constants.SYNC_PERIODIC_TAG in tags -> ActivityLog.Trigger.PERIODIC
            else -> null
        }
    }

    /** Returns the first worker tag or "unknown" — used as triggerType for SyncDebugLogger. */
    private fun tagOrUnknown(): String = tags.firstOrNull() ?: "unknown"

    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    /**
     * 🔧 v1.7.2: Required for expedited work on Android 9-11
     *
     * WorkManager ruft diese Methode auf um die Foreground-Notification zu erstellen
     * wenn der Worker als Expedited Work gestartet wird.
     *
     * Ab Android 12+ wird diese Methode NICHT aufgerufen (neue Expedited API).
     * Auf Android 9-11 MUSS diese Methode implementiert sein!
     *
     * @see https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work#foregroundinfo
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = NotificationHelper.createSyncProgressNotification(applicationContext)

        // Android 10+ benötigt foregroundServiceType
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NotificationHelper.SYNC_PROGRESS_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(
                NotificationHelper.SYNC_PROGRESS_NOTIFICATION_ID,
                notification
            )
        }
    }

    /**
     * Prüft ob die App im Vordergrund ist.
     * Wenn ja, brauchen wir keine Benachrichtigung - die UI zeigt die Änderungen direkt.
     */
    private fun isAppInForeground(): Boolean {
        val activityManager = applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val appProcesses = activityManager.runningAppProcesses ?: return false
        val packageName = applicationContext.packageName

        return appProcesses.any { process ->
            process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND &&
                process.processName == packageName
        }
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod") // Linear sync flow with debug logging — splitting would hurt readability
    override suspend fun doWork(): Result = withContext(ioDispatcher) {
        if (BuildConfig.DEBUG) {
            Logger.d(TAG, "═══════════════════════════════════════")
            Logger.d(TAG, "🔄 SyncWorker.doWork() ENTRY")
            Logger.d(TAG, "Context: ${applicationContext.javaClass.simpleName}")
            Logger.d(TAG, "Thread: ${Thread.currentThread().name}")
            Logger.d(TAG, "RunAttempt: $runAttemptCount")
        }

        return@withContext try {
            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "📍 Step 1: Before WebDavSyncService creation")
            }

            // Try-catch um Service-Creation
            val syncService = try {
                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "    Creating WebDavSyncService with applicationContext...")
                }
                WebDavSyncService(applicationContext).also {
                    if (BuildConfig.DEBUG) {
                        Logger.d(TAG, "    ✅ WebDavSyncService created successfully")
                    }
                }
            } catch (e: Exception) {
                Logger.e(TAG, "💥 CRASH in WebDavSyncService constructor!", e)
                Logger.e(TAG, "Exception: ${e.javaClass.name}: ${e.message}")
                throw e
            }

            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "📍 Step 2: SyncStateManager coordination & global cooldown (v1.8.1)")
            }

            // 🆕 v1.8.1 (IMPL_08): SyncStateManager-Koordination
            // Verhindert dass Foreground und Background gleichzeitig syncing-State haben
            val prefs = applicationContext.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

            // 🆕 v1.8.1 (IMPL_08B): onSave-Syncs bypassen den globalen Cooldown
            // Grund: User hat explizit gespeichert → erwartet zeitnahen Sync
            // Der eigene 5s-Throttle + isSyncing-Mutex reichen als Schutz
            // 🆕 v2.2.0: WiFi-connect bypasses cooldown too — it fires at most once per
            // physical WiFi attach event, so the 30 s global guard is redundant and would
            // swallow the very sync we care most about.
            val bypassesGlobalCooldown = tags.contains(Constants.SYNC_ONSAVE_TAG) ||
                tags.contains("wifi-connect")

            // Globaler Cooldown-Check (nicht für Bypass-Syncs)
            if (!bypassesGlobalCooldown && !SyncStateManager.canSyncGlobally(prefs)) {
                Logger.d(TAG, "⏭️ SyncWorker: Global sync cooldown active - skipping")
                SyncDebugLogger.logTrigger(
                    triggerType = tagOrUnknown(),
                    outcome = SyncDebugLogger.Outcome.SKIPPED,
                    reason = "global cooldown active",
                    networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                    runAttempt = runAttemptCount
                )
                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "✅ SyncWorker.doWork() SUCCESS (cooldown)")
                    Logger.d(TAG, "═══════════════════════════════════════")
                }
                return@withContext Result.success()
            }

            if (!SyncStateManager.tryStartSync("worker-${tags.firstOrNull() ?: "unknown"}", silent = true)) {
                Logger.d(TAG, "⏭️ SyncWorker: Another sync already in progress - skipping")
                SyncDebugLogger.logTrigger(
                    triggerType = tagOrUnknown(),
                    outcome = SyncDebugLogger.Outcome.SKIPPED,
                    reason = "another sync in progress",
                    networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                    runAttempt = runAttemptCount,
                    holder = SyncStateManager.currentSyncOwner()
                )
                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "✅ SyncWorker.doWork() SUCCESS (already syncing)")
                    Logger.d(TAG, "═══════════════════════════════════════")
                }
                return@withContext Result.success()
            }

            // Globalen Cooldown markieren
            SyncStateManager.markGlobalSyncStarted(prefs)

            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "📍 Step 3: Checking sync gate (canSync)")
            }

            // 🆕 v1.7.0: Zentrale Sync-Gate Prüfung (WiFi-Only, Offline Mode, Server Config)
            val gateResult = syncService.canSync()
            if (!gateResult.canSync) {
                if (gateResult.isBlockedByWifiOnly) {
                    Logger.d(TAG, "⏭️ WiFi-only mode enabled, but not on WiFi - skipping sync")
                } else {
                    Logger.d(TAG, "⏭️ Sync blocked by gate: ${gateResult.blockReason ?: "offline/no server"}")
                }
                SyncDebugLogger.logTrigger(
                    triggerType = tagOrUnknown(),
                    outcome = SyncDebugLogger.Outcome.SKIPPED,
                    reason = "gate: " + when {
                        gateResult.isBlockedByWifiOnly -> "wifi-only, not on wifi"
                        else -> gateResult.blockReason ?: "offline/no server"
                    },
                    networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                    runAttempt = runAttemptCount
                )

                // 🆕 v2.4.0 (FIX-SSBE-006): Visibility-aware Termination
                // Zeigt Fehler im Banner wenn der Sync promoted wurde (silent=false)
                val gateErrorMessage = if (gateResult.isBlockedByWifiOnly) {
                    applicationContext.getString(R.string.sync_wifi_only_error)
                } else {
                    gateResult.blockReason
                }
                SyncStateManager.errorIfVisible(gateErrorMessage)

                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "✅ SyncWorker.doWork() SUCCESS (gate blocked)")
                    Logger.d(TAG, "═══════════════════════════════════════")
                }

                return@withContext Result.success()
            }

            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "📍 Step 4: Checking server reachability (HTTP HEAD pre-check)")
            }

            // ⭐ KRITISCH: Server-Erreichbarkeits-Check VOR Sync
            // Verhindert Fehler-Notifications in fremden WiFi-Netzen.
            // Wartet bis Netzwerk bereit ist (DHCP, Routing, Gateway).
            val reachability = syncService.reachability()
            val tlsError = reachability as? Reachability.TlsError
            if (reachability != Reachability.Reachable) {
                Logger.d(TAG, "⏭️ Server not reachable - skipping sync (no error)")
                Logger.d(TAG, "   Reason: Server offline/wrong network/network not ready/not configured")
                Logger.d(TAG, "   This is normal in foreign WiFi or during network initialization")

                // 🔥 v1.1.2: Check if we should show warning (server unreachable for >24h)
                checkAndShowSyncWarning(syncService, certificateProblem = tlsError != null)

                // 🆕 v2.2.0: Retry for WiFi-connect and WiFi-fallback triggers on transient
                // unreachability (e.g. DHCP still settling, DNS not yet resolved).
                val isWifiConnectTrigger = tags.contains("wifi-connect")
                val isFallbackTrigger = tags.contains("wifi-fallback")
                val canRetry = (isWifiConnectTrigger || isFallbackTrigger) &&
                    runAttemptCount < Constants.MAX_WIFI_CONNECT_RETRY_COUNT
                // 🆕 v2.4.0: EXHAUSTED when this IS a retried worker-job but has run out of attempts
                val isLastAttempt = (runAttemptCount + 1) >= Constants.MAX_WIFI_CONNECT_RETRY_COUNT
                // MAX_WIFI_CONNECT_RETRY_COUNT zählt Retries, der erste Lauf ist keiner. Ohne das
                // +1 meldete der letzte Versuch "attempt=4/3" — Zähler in Läufen, Nenner in Retries.
                val totalRuns = Constants.MAX_WIFI_CONNECT_RETRY_COUNT + 1
                val outcome = when {
                    canRetry -> SyncDebugLogger.Outcome.RETRY
                    (isWifiConnectTrigger || isFallbackTrigger) && isLastAttempt ->
                        SyncDebugLogger.Outcome.EXHAUSTED
                    else -> SyncDebugLogger.Outcome.SKIPPED
                }
                SyncDebugLogger.logTrigger(
                    triggerType = tagOrUnknown(),
                    outcome = outcome,
                    reason = "${tlsError?.let { "tls ${it.kind}" } ?: "server unreachable"} " +
                        "(attempt=${runAttemptCount + 1}/$totalRuns)",
                    networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                    runAttempt = runAttemptCount
                )
                // 🆕 v2.21.0: Zertifikatsfehler mit eigener Meldung, persistiert auch still im Sync-Status
                val skipMessage = applicationContext.getString(
                    tlsError?.let { SyncExceptionMapper.sslMessage(it.kind) } ?: R.string.snackbar_server_unreachable
                )
                if (canRetry) {
                    Logger.d(
                        TAG,
                        "🔁 Server unreachable — scheduling retry " +
                            "(attempt ${runAttemptCount + 1}/$totalRuns)"
                    )
                    // Ein TLS-Fehler ist eine echte Diagnose (Netz steht, etwas antwortet): sofort in den
                    // Sync-Status statt erst nach dem letzten Retry. Der Retry bleibt für Captive Portals.
                    if (tlsError != null) SyncStateManager.persistError(skipMessage)
                    SyncStateManager.reset()
                    return@withContext Result.retry()
                }

                // 🆕 v2.4.0 (FIX-SSBE-004): Visibility-aware Termination
                // Wenn der Sync promoted wurde (User hat Pull-to-Refresh gemacht),
                // zeige den Fehler im Banner. Sonst: silent reset.
                SyncStateManager.errorIfVisible(skipMessage)

                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "✅ SyncWorker.doWork() SUCCESS (silent skip)")
                    Logger.d(TAG, "═══════════════════════════════════════")
                }

                // Success zurückgeben (kein Fehler, Server ist halt nicht erreichbar)
                return@withContext Result.success()
            }

            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "📍 Step 5: Checking for unsynced changes (Performance Pre-Check)")
            }

            // 🔥 v1.1.2: Performance-Optimierung - Skip Sync wenn keine lokalen Änderungen
            // Spart Batterie + Netzwerk-Traffic + Server-Last.
            if (!syncService.hasUnsyncedChanges()) {
                Logger.d(TAG, "⏭️ No local changes - skipping sync (performance optimization)")
                Logger.d(TAG, "   Saves battery, network traffic, and server load")
                SyncDebugLogger.logTrigger(
                    triggerType = tagOrUnknown(),
                    outcome = SyncDebugLogger.Outcome.NO_CHANGES,
                    networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                    runAttempt = runAttemptCount
                )

                // 🆕 v2.4.0 (FIX-SSBE-005): Visibility-aware Termination
                // markCompleted() prüft silent-Flag: silent=true → IDLE, promoted → COMPLETED
                SyncStateManager.markCompleted(
                    applicationContext.getString(R.string.toast_already_synced)
                )

                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "✅ SyncWorker.doWork() SUCCESS (no changes to sync)")
                    Logger.d(TAG, "═══════════════════════════════════════")
                }

                return@withContext Result.success()
            }

            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "📍 Step 6: Server reachable - proceeding with sync")
                Logger.d(TAG, "    SyncService: $syncService")
            }
            // 🆕 v2.2.0: Sync wird jetzt wirklich ausgeführt — STARTED-Outcome
            SyncDebugLogger.logTrigger(
                triggerType = tagOrUnknown(),
                outcome = SyncDebugLogger.Outcome.STARTED,
                networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                runAttempt = runAttemptCount
            )
            // 🆕 v2.19.0: Stand VOR dem Sync — benachrichtigt wird nur beim Übergang zu Problemen.
            val hadExportProblems = ExportProblems.load(prefs) != null
            // Try-catch um syncNotes
            val result = try {
                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "    Calling syncService.syncNotes()...")
                }
                syncService.syncNotes(triggerFromTags(tags)).also {
                    if (BuildConfig.DEBUG) {
                        Logger.d(TAG, "    ✅ syncNotes() returned")
                    }
                }
            } catch (e: Exception) {
                Logger.e(TAG, "💥 CRASH in syncNotes()!", e)
                Logger.e(TAG, "Exception: ${e.javaClass.name}: ${e.message}")
                throw e
            }

            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "📍 Step 7: Processing result")
                Logger.d(
                    TAG,
                    "📦 Sync result: success=${result.isSuccess}, " +
                        "count=${result.syncedCount}, error=${result.errorMessage}"
                )
            }

            // 🆕 v2.20.0 (E2EE-Slice 1): Ordner verschlüsselt. Kein markError, keine Fehler-
            // Benachrichtigung, kein Backoff: Die Sperre meldet sich beim Übergang selbst, und
            // der nächste Lauf prüft ohnehin neu. Still → IDLE, sichtbar → Warn-Banner.
            if (result.e2eeBlocked) {
                SyncDebugLogger.logTrigger(
                    triggerType = tagOrUnknown(),
                    outcome = SyncDebugLogger.Outcome.SKIPPED,
                    reason = "e2ee blocked",
                    networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                    runAttempt = runAttemptCount
                )
                SyncStateManager.markCompleted(result.errorMessage, isWarning = true)
                SyncEventBus.emit(SyncEvent.SyncCompleted(success = false, count = 0))
                return@withContext Result.success()
            }

            if (result.isSuccess) {
                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "📍 Step 8: Success path")
                }
                Logger.i(TAG, "✅ Sync successful: ${result.syncedCount} notes")
                SyncDebugLogger.logTrigger(
                    triggerType = tagOrUnknown(),
                    outcome = SyncDebugLogger.Outcome.SUCCESS,
                    reason = "synced=${result.syncedCount}",
                    networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                    runAttempt = runAttemptCount
                )
                // 🆕 v1.8.1 (IMPL_08): SyncStateManager aktualisieren
                if (result.purgedFromServerCount > 0) {
                    SyncStateManager.promoteToVisible()
                    SyncStateManager.markCompleted(buildSyncResultBanner(applicationContext, result), result.isWarning)
                } else {
                    // 🆕 v2.19.0: Nur ein promoteter Sync zeigt das — sonst geht es still auf IDLE.
                    SyncStateManager.markCompleted(
                        buildSyncResultBanner(applicationContext, result).takeIf { result.isWarning },
                        result.isWarning
                    )
                }

                // 🆕 v2.19.0: Leiser Hinweis nur im Hintergrund und nur beim ersten Auftreten —
                // ein bestehender Fehler meldet sich nicht bei jedem periodischen Sync neu.
                // Er ERSETZT die Erfolgsmeldung: zwei Meldungen, die sich widersprechen, halfen niemandem.
                val appInForeground = isAppInForeground()
                val showExportWarning = result.hasExportProblems && !hadExportProblems && !appInForeground
                if (showExportWarning) {
                    NotificationHelper.showExportProblemNotification(applicationContext, result)
                }

                // Nur Notification zeigen wenn tatsächlich etwas gesynct wurde
                // UND die App nicht im Vordergrund ist (sonst sieht User die Änderungen direkt)
                if (result.syncedCount > 0) {
                    if (appInForeground) {
                        Logger.d(TAG, "ℹ️ App in foreground - skipping notification (UI shows changes)")
                    } else if (showExportWarning) {
                        Logger.d(TAG, "ℹ️ Export warning shown instead of success notification")
                    } else {
                        if (BuildConfig.DEBUG) {
                            Logger.d(TAG, "    Showing success notification...")
                        }
                        NotificationHelper.showSyncSuccess(
                            applicationContext,
                            result.syncedCount
                        )
                    }
                } else {
                    Logger.d(TAG, "ℹ️ No changes to sync - no notification")
                }

                // 🆕 v2.16.0: Konflikte sichtbar machen. `SyncResult.hasConflicts` gab es seit
                // v1.4.0, ausgewertet hat es nur ein Test — der einzige Hinweis auf einen
                // Konflikt war bis hierher das Warn-Icon in der Liste. Unabhängig davon, ob die
                // App im Vordergrund ist: eine markierte Notiz synchronisiert nicht mehr, bis
                // jemand sie auflöst.
                if (result.hasConflicts) {
                    Logger.w(TAG, "⚠️ ${result.conflictCount} conflict(s) detected — notifying")
                    NotificationHelper.showConflictNotification(applicationContext, result.conflictCount)
                }

                // **UI REFRESH**: SyncEventBus für ComposeMainActivity
                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "    Broadcasting sync completed...")
                }
                SyncEventBus.emit(SyncEvent.SyncCompleted(success = true, count = result.syncedCount))

                // 🆕 v1.8.0: Alle Widgets aktualisieren nach Sync
                dev.dettmer.simplenotes.widget.WidgetUpdateHelper.refreshAllWidgets(applicationContext)

                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "✅ SyncWorker.doWork() SUCCESS")
                    Logger.d(TAG, "═══════════════════════════════════════")
                }
                Result.success()
            } else {
                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "📍 Step 8: Failure path")
                }
                Logger.e(TAG, "❌ Sync failed: ${result.errorMessage}")
                SyncDebugLogger.logTrigger(
                    triggerType = tagOrUnknown(),
                    outcome = SyncDebugLogger.Outcome.FAILED,
                    reason = result.errorMessage ?: "unknown",
                    networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                    runAttempt = runAttemptCount
                )
                // 🆕 v1.8.1 (IMPL_08): SyncStateManager aktualisieren
                SyncStateManager.markError(result.errorMessage)

                NotificationHelper.showSyncError(
                    applicationContext,
                    result.errorMessage ?: applicationContext.getString(R.string.sync_error_unknown)
                )

                // Notify UI auch bei Fehler
                SyncEventBus.emit(SyncEvent.SyncCompleted(success = false, count = 0))

                if (BuildConfig.DEBUG) {
                    Logger.d(TAG, "❌ SyncWorker.doWork() FAILURE")
                    Logger.d(TAG, "═══════════════════════════════════════")
                }
                Result.failure()
            }
        } catch (e: CancellationException) {
            // 🛡️ v1.8.2 (IMPL_14): State reset — verhindert "Sync already in progress" Deadlock
            SyncStateManager.reset()
            SyncDebugLogger.logTrigger(
                triggerType = tagOrUnknown(),
                outcome = SyncDebugLogger.Outcome.CANCELLED,
                reason = e.message,
                networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                runAttempt = runAttemptCount
            )

            // 🆕 v1.10.0-P2: Detailed stop reason logging + quota/standby tracking
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                logCancellationStopReason(stopReason)
            } else {
                Logger.d(TAG, "⏹️ Job was cancelled (normal - update/doze/constraints)")
            }
            Logger.d(TAG, "   This is expected Android behavior - not an error!")

            try {
                // UI-Refresh trotzdem triggern (falls ComposeMainActivity geöffnet)
                SyncEventBus.emit(SyncEvent.SyncCompleted(success = false, count = 0))
            } catch (broadcastError: Exception) {
                Logger.e(TAG, "Failed to emit SyncEvent after cancellation", broadcastError)
            }

            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "✅ SyncWorker.doWork() SUCCESS (cancelled, no error)")
                Logger.d(TAG, "═══════════════════════════════════════")
            }

            // ⚠️ Cancellation ist KEIN Fehler → kein markError(), kein Error-Banner
            // Result.success() damit WorkManager kein exponentielles Backoff auslöst
            Result.success()
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "═══════════════════════════════════════")
            }
            Logger.e(TAG, "💥💥💥 FATAL EXCEPTION in doWork() 💥💥💥")
            Logger.e(TAG, "Exception type: ${e.javaClass.name}")
            Logger.e(TAG, "Exception message: ${e.message}")
            Logger.e(TAG, "Stack trace:", e)
            SyncDebugLogger.logTrigger(
                triggerType = tagOrUnknown(),
                outcome = SyncDebugLogger.Outcome.FAILED,
                reason = "exception: ${e.javaClass.simpleName}: ${e.message}",
                networkState = SyncDebugLogger.snapshotNetwork(applicationContext),
                runAttempt = runAttemptCount
            )

            // 🆕 v1.8.2: State cleanup — verhindert "Sync already in progress" Deadlock
            SyncStateManager.markError(e.message)

            try {
                NotificationHelper.showSyncError(
                    applicationContext,
                    e.message ?: "Unknown error"
                )
            } catch (notifError: Exception) {
                Logger.e(TAG, "Failed to show error notification", notifError)
            }

            try {
                SyncEventBus.emit(SyncEvent.SyncCompleted(success = false, count = 0))
            } catch (broadcastError: Exception) {
                Logger.e(TAG, "Failed to emit SyncEvent", broadcastError)
            }

            if (BuildConfig.DEBUG) {
                Logger.d(TAG, "═══════════════════════════════════════")
            }
            Result.failure()
        } finally {
            // 🆕 v2.20.1: Keine Leerlauf-Verbindung in den Tiefschlaf mitnehmen (siehe ConnectionManager.sharedPool)
            ConnectionManager.closeIdleConnections()
        }
    }

    /**
     * 🆕 v1.10.0-P2: Maps WorkManager stopReason code to a human-readable name and tracks
     * quota/standby stops for user-facing notification on next app resume.
     *
     * Extracted to keep doWork() within cyclomatic complexity limits.
     */
    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    @Suppress("CyclomaticComplexMethod")
    @androidx.annotation.RequiresApi(31)
    private fun logCancellationStopReason(reason: Int) {
        val reasonName = when (reason) {
            0 -> "NOT_STOPPED"
            1 -> "CANCELLED_BY_APP"
            2 -> "PREEMPTED"
            3 -> "TIMEOUT"
            4 -> "DEVICE_STATE"
            5 -> "CONSTRAINT_BATTERY_NOT_LOW"
            6 -> "CONSTRAINT_CHARGING"
            7 -> "CONSTRAINT_CONNECTIVITY"
            8 -> "CONSTRAINT_DEVICE_IDLE"
            9 -> "CONSTRAINT_STORAGE_NOT_LOW"
            STOP_REASON_QUOTA -> "QUOTA"
            STOP_REASON_BACKGROUND_RESTRICTION -> "BACKGROUND_RESTRICTION"
            STOP_REASON_APP_STANDBY -> "APP_STANDBY"
            13 -> "ESTIMATED_APP_LAUNCH_TIME_CHANGED"
            14 -> "SYSTEM_PROCESSING"
            15 -> "FOREGROUND_SERVICE_TIMEOUT"
            else -> "UNKNOWN($reason)"
        }
        Logger.d(TAG, "⏹️ Job was cancelled — stop reason: $reasonName (code: $reason)")

        if (reason == STOP_REASON_QUOTA ||
            reason == STOP_REASON_BACKGROUND_RESTRICTION ||
            reason == STOP_REASON_APP_STANDBY
        ) {
            SyncStateManager.recordQuotaStop(reasonName)
        }
    }

    /**
     * Prüft ob Server längere Zeit unreachable und zeigt ggf. Warnung (v1.1.2)
     * - Nur wenn Auto-Sync aktiviert
     * - Nur wenn schon mal erfolgreich gesynct
     * - Nur wenn >24h seit letztem erfolgreichen Sync
     * - Throttling: Max. 1 Warnung pro 24h
     */
    private fun checkAndShowSyncWarning(syncService: WebDavSyncService, certificateProblem: Boolean) {
        try {
            val prefs = applicationContext.getSharedPreferences(
                dev.dettmer.simplenotes.utils.Constants.PREFS_NAME,
                android.content.Context.MODE_PRIVATE
            )

            // 🆕 v2.17.0: Kein Gate mehr auf auto_sync_enabled. Der Schalter hat seit v1.6.0 keine
            // Oberfläche, die Warnung kam deshalb auf keiner neueren Installation. Läuft dieser
            // Worker, hat ihn ohnehin ein aktiver Trigger gestartet.

            // 🆕 v2.20.0: Gesperrt heißt erreichbar, nur verschlüsselt. „Seit 24 h nicht erreichbar" wäre falsch.
            if (syncService.isE2eeBlocked()) {
                Logger.d(TAG, "⏭️ Sync paused by encryption marker - no unreachable warning")
                return
            }

            // Check 1: Schon mal erfolgreich gesynct?
            val lastSuccessfulSync = syncService.getLastSuccessfulSyncTimestamp()
            if (lastSuccessfulSync == 0L) {
                Logger.d(TAG, "⏭️ Never synced successfully - no warning needed")
                return
            }

            // Check 2: >24h seit letztem erfolgreichen Sync?
            val now = System.currentTimeMillis()
            val timeSinceLastSync = now - lastSuccessfulSync
            if (timeSinceLastSync < dev.dettmer.simplenotes.utils.Constants.SYNC_WARNING_THRESHOLD_MS) {
                Logger.d(TAG, "⏭️ Last successful sync <24h ago - no warning needed")
                return
            }

            // Check 3: Throttling - schon Warnung in letzten 24h gezeigt?
            val lastWarningShown = prefs.getLong(
                dev.dettmer.simplenotes.utils.Constants.KEY_LAST_SYNC_WARNING_SHOWN,
                0L
            )
            if (now - lastWarningShown < dev.dettmer.simplenotes.utils.Constants.SYNC_WARNING_THRESHOLD_MS) {
                Logger.d(TAG, "⏭️ Warning already shown in last 24h - throttling")
                return
            }

            // Zeige Warnung
            // 🆕 v2.17.0: Ursache unterscheiden. „Server seit %dh nicht erreichbar" war bei
            // fehlenden Zugangsdaten die falsche Diagnose — und genau dieser Fall tritt nach
            // einem Gerätewechsel auf, weil die Credentials dort nicht mitkommen.
            val credentialsMissing = !CredentialStore.hasCredentials(applicationContext)
            val hoursSinceLastSync = timeSinceLastSync / (1000 * 60 * 60)
            NotificationHelper.showSyncWarning(
                applicationContext,
                hoursSinceLastSync,
                credentialsMissing,
                certificateProblem
            )

            // Speichere Zeitpunkt der Warnung
            prefs.edit { putLong(dev.dettmer.simplenotes.utils.Constants.KEY_LAST_SYNC_WARNING_SHOWN, now) }

            val cause = when {
                credentialsMissing -> "credentials missing"
                certificateProblem -> "certificate"
                else -> "server unreachable"
            }
            Logger.d(TAG, "⚠️ Sync warning shown after ${hoursSinceLastSync}h ($cause)")
        } catch (e: Exception) {
            Logger.e(TAG, "Failed to check/show sync warning", e)
        }
    }
}
