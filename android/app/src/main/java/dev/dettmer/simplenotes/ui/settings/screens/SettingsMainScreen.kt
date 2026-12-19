package dev.dettmer.simplenotes.ui.settings.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.ui.settings.SettingsRoute
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.GroupHeader
import dev.dettmer.simplenotes.ui.settings.components.GroupPosition
import dev.dettmer.simplenotes.ui.settings.components.SettingsCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.theme.verticalScrollbar

/**
 * Main Settings overview screen with clickable group cards
 * v1.5.0: Jetpack Compose Settings Redesign
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("MagicNumber", "LongMethod", "CyclomaticComplexMethod") // Color hex values; pre-established large composable
@Composable
fun SettingsMainScreen(
    viewModel: SettingsViewModel,
    onNavigate: (SettingsRoute) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val appLockEnabled by viewModel.appLockEnabled.collectAsState()
    val serverUrl by viewModel.server.serverUrl.collectAsState()
    val syncFolderName by viewModel.server.syncFolderName.collectAsState()
    val serverStatus by viewModel.connection.serverStatus.collectAsState()
    val credentialsMissing by viewModel.server.credentialsMissing.collectAsState()
    val syncInterval by viewModel.sync.syncInterval.collectAsState()
    val fileLoggingEnabled by viewModel.debug.fileLoggingEnabled.collectAsState()
    val developerOptionsUnlocked by viewModel.debug.developerOptionsUnlocked.collectAsState() // 🔧 v1.11.0

    val isServerConfigured by viewModel.server.isServerConfigured.collectAsState()

    // 🌟 v1.6.0: Collect offline mode and trigger states
    val offlineMode by viewModel.server.offlineMode.collectAsState()
    val triggerOnSave by viewModel.sync.triggerOnSave.collectAsState()
    val triggerOnResume by viewModel.sync.triggerOnResume.collectAsState()
    val triggerWifiConnect by viewModel.sync.triggerWifiConnect.collectAsState()
    val triggerPeriodic by viewModel.sync.triggerPeriodic.collectAsState()
    val triggerBoot by viewModel.sync.triggerBoot.collectAsState()

    // 🆕 v1.12.0: Notification state for settings overview summary
    val notificationsEnabled by viewModel.sync.notificationsEnabled.collectAsState()
    val notificationsErrorsOnly by viewModel.sync.notificationsErrorsOnly.collectAsState()

    // Check server status on first load
    LaunchedEffect(Unit) {
        viewModel.connection.checkServerStatus()
    }

    // Get current language for display (no remember - always fresh value after activity recreate)
    val locales = AppCompatDelegate.getApplicationLocales()
    val currentLanguageName = if (locales.isEmpty) {
        null // System default
    } else {
        locales[0]?.displayLanguage?.replaceFirstChar { it.uppercase() }
    }
    val systemDefaultText = stringResource(R.string.language_system_default)
    val languageSubtitle = currentLanguageName ?: systemDefaultText

    SettingsScaffold(
        title = stringResource(R.string.settings_title),
        onBack = onBack
    ) { paddingValues ->
        val listState = rememberLazyListState()
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScrollbar(listState),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            item { GroupHeader(stringResource(R.string.settings_group_app)) }

            // Language Settings
            item {
                SettingsCard(
                    icon = Icons.Default.Language,
                    title = stringResource(R.string.settings_language),
                    subtitle = languageSubtitle,
                    groupPosition = GroupPosition.FIRST,
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_APP_LOCALE_SETTINGS).apply {
                                        data = "package:${context.packageName}".toUri()
                                    }
                                )
                            } catch (_: ActivityNotFoundException) {
                                onNavigate(SettingsRoute.Language)
                            }
                        } else {
                            onNavigate(SettingsRoute.Language)
                        }
                    }
                )
            }

            // 🎨 v1.7.0: Display Settings
            item {
                val displayMode by viewModel.appearance.displayMode.collectAsState()
                val autosaveEnabled by viewModel.editor.autosaveEnabled.collectAsState()
                val displayModeLabel = when (displayMode) {
                    "grid" -> stringResource(R.string.display_mode_grid)
                    else -> stringResource(R.string.display_mode_list)
                }
                val autosaveLabel = if (autosaveEnabled) {
                    stringResource(R.string.settings_subtitle_autosave_on)
                } else {
                    stringResource(R.string.settings_subtitle_autosave_off)
                }
                val displaySubtitle = "$displayModeLabel · $autosaveLabel"

                SettingsCard(
                    icon = Icons.Default.GridView,
                    title = stringResource(R.string.display_settings_title),
                    subtitle = displaySubtitle,
                    groupPosition = GroupPosition.MIDDLE,
                    onClick = { onNavigate(SettingsRoute.Display) }
                )
            }

            // v2.10.0: Security Settings
            item {
                SettingsCard(
                    icon = Icons.Default.Lock,
                    title = stringResource(R.string.settings_security),
                    subtitle = listOfNotNull(
                        stringResource(
                            if (appLockEnabled) R.string.settings_security_subtitle_on else R.string.settings_security_subtitle_off
                        ),
                        // 🆕 v2.28.0: Wie der Abschnitt im Sicherheits-Screen nur mit Server und ohne Offline-Modus
                        if (isServerConfigured && !offlineMode) {
                            val e2eeOn = viewModel.e2ee.isOnLocally()
                            stringResource(if (e2eeOn) R.string.e2ee_subtitle_on else R.string.e2ee_subtitle_off)
                        } else {
                            null
                        }
                    ).joinToString(" · "),
                    groupPosition = GroupPosition.LAST,
                    onClick = { onNavigate(SettingsRoute.Security) }
                )
            }

            item { GroupHeader(stringResource(R.string.settings_group_sync)) }

            // Server-Einstellungen
            item {
                // 🌟 v1.6.0: Check if server is configured (host is not empty)
                val isConfigured = serverUrl.isNotEmpty()

                SettingsCard(
                    icon = Icons.Default.Cloud,
                    title = stringResource(R.string.settings_server),
                    subtitle = if (!offlineMode && isConfigured) "${serverUrl.trimEnd('/')}/$syncFolderName" else null,
                    statusText = when {
                        offlineMode ->
                            stringResource(R.string.settings_server_status_offline_mode)
                        // Der Server antwortet dann trotzdem (401), „Erreichbar“ in Grün wäre irreführend
                        credentialsMissing ->
                            stringResource(R.string.notification_sync_warning_credentials_message)
                        serverStatus is SettingsViewModel.ServerStatus.OfflineMode ->
                            stringResource(R.string.settings_server_status_offline_mode)
                        serverStatus is SettingsViewModel.ServerStatus.Reachable ->
                            stringResource(R.string.settings_server_status_reachable)
                        serverStatus is SettingsViewModel.ServerStatus.Unreachable ->
                            stringResource(R.string.settings_server_status_unreachable)
                        serverStatus is SettingsViewModel.ServerStatus.CertificateProblem ->
                            stringResource(R.string.server_status_certificate)
                        serverStatus is SettingsViewModel.ServerStatus.Checking ->
                            stringResource(R.string.settings_server_status_checking)
                        serverStatus is SettingsViewModel.ServerStatus.NotConfigured ->
                            stringResource(R.string.settings_server_status_not_configured)
                        else -> null
                    },
                    statusColor = when {
                        offlineMode -> MaterialTheme.colorScheme.tertiary
                        credentialsMissing -> ServerUnreachableColor
                        serverStatus is SettingsViewModel.ServerStatus.OfflineMode ->
                            MaterialTheme.colorScheme.tertiary
                        serverStatus is SettingsViewModel.ServerStatus.Reachable ->
                            ServerReachableColor
                        serverStatus is SettingsViewModel.ServerStatus.Unreachable ->
                            ServerUnreachableColor
                        serverStatus is SettingsViewModel.ServerStatus.CertificateProblem ->
                            ServerUnreachableColor
                        serverStatus is SettingsViewModel.ServerStatus.NotConfigured ->
                            MaterialTheme.colorScheme.tertiary
                        else -> Color.Gray
                    },
                    groupPosition = GroupPosition.FIRST,
                    onClick = { onNavigate(SettingsRoute.Server) }
                )
            }

            // Sync-Einstellungen
            item {
                val activeTriggersCount = listOf(
                    triggerOnSave,
                    triggerOnResume,
                    triggerWifiConnect,
                    triggerPeriodic,
                    triggerBoot
                ).count { it }

                // 🆕 v1.12.0: Notification status text
                val notificationStatus = when {
                    !notificationsEnabled -> stringResource(R.string.settings_sync_notifications_disabled)
                    notificationsErrorsOnly -> stringResource(R.string.settings_sync_notifications_errors_only)
                    else -> stringResource(R.string.settings_sync_notifications_enabled)
                }

                // 🌟 v1.6.0 Fix: Use statusText for offline mode (consistent with Server card)
                // 🆕 v1.12.0: Append notification status to subtitle
                val syncSubtitle = if (isServerConfigured) {
                    val triggerText = if (activeTriggersCount == 0) {
                        stringResource(R.string.settings_sync_manual_only)
                    } else {
                        stringResource(R.string.settings_sync_triggers_active, activeTriggersCount)
                    }
                    "$triggerText · $notificationStatus"
                } else {
                    null
                }

                SettingsCard(
                    icon = Icons.Default.Sync,
                    title = stringResource(R.string.settings_sync),
                    subtitle = syncSubtitle,
                    statusText = if (!isServerConfigured) {
                        if (offlineMode) {
                            stringResource(R.string.settings_sync_offline_mode)
                        } else {
                            stringResource(R.string.settings_server_status_not_configured)
                        }
                    } else {
                        null
                    },
                    statusColor = if (!isServerConfigured) MaterialTheme.colorScheme.tertiary else Color.Gray,
                    groupPosition = GroupPosition.LAST,
                    onClick = { onNavigate(SettingsRoute.Sync) }
                )
            }

            item { GroupHeader(stringResource(R.string.settings_group_data)) }

            // Backup & Wiederherstellung
            item {
                SettingsCard(
                    icon = Icons.Default.Backup,
                    title = stringResource(R.string.settings_backup),
                    subtitle = stringResource(R.string.settings_backup_subtitle),
                    groupPosition = GroupPosition.FIRST,
                    onClick = { onNavigate(SettingsRoute.Backup) }
                )
            }

            // 🆕 Issue #21: Notizen importieren
            item {
                SettingsCard(
                    icon = Icons.Default.FileOpen,
                    title = stringResource(R.string.settings_import_title),
                    subtitle = stringResource(R.string.settings_import_subtitle),
                    groupPosition = GroupPosition.MIDDLE,
                    onClick = { onNavigate(SettingsRoute.Import) }
                )
            }

            // 🆕 v2.9.0 (Trash): Papierkorb — Untertitel direkt sichtbar für leichte Auffindbarkeit.
            item {
                SettingsCard(
                    icon = Icons.Default.DeleteOutline,
                    title = stringResource(R.string.trash_title),
                    subtitle = stringResource(R.string.settings_trash_subtitle),
                    groupPosition = GroupPosition.MIDDLE,
                    onClick = { onNavigate(SettingsRoute.Trash) }
                )
            }

            // 🆕 Issue #128 Teil 3: Aktivitätsprotokoll
            item {
                SettingsCard(
                    icon = Icons.Default.History,
                    title = stringResource(R.string.activity_log_title),
                    subtitle = stringResource(R.string.settings_activity_log_subtitle),
                    groupPosition = GroupPosition.LAST,
                    onClick = { onNavigate(SettingsRoute.ActivityLog) }
                )
            }

            item { GroupHeader(stringResource(R.string.settings_group_info)) }

            // Über diese App
            item {
                SettingsCard(
                    icon = Icons.Default.Info,
                    title = stringResource(R.string.settings_about),
                    subtitle = stringResource(
                        R.string.about_version,
                        BuildConfig.VERSION_NAME,
                        BuildConfig.VERSION_CODE
                    ),
                    groupPosition = if (developerOptionsUnlocked) GroupPosition.FIRST else GroupPosition.SINGLE,
                    onClick = { onNavigate(SettingsRoute.About) }
                )
            }

            // 🔧 v1.11.0: Debug & Diagnose — nur sichtbar nach Easter-Egg-Freischaltung
            if (developerOptionsUnlocked) {
                item {
                    SettingsCard(
                        icon = Icons.Default.BugReport,
                        title = stringResource(R.string.settings_debug),
                        subtitle = if (fileLoggingEnabled) {
                            stringResource(R.string.settings_debug_logging_on)
                        } else {
                            stringResource(R.string.settings_debug_logging_off)
                        },
                        groupPosition = GroupPosition.LAST,
                        onClick = { onNavigate(SettingsRoute.Debug) }
                    )
                }
            }
        }
    }
}
