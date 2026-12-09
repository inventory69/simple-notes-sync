package dev.dettmer.simplenotes.ui.settings.screens

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PhonelinkRing
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SettingsInputAntenna
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.EntryText
import dev.dettmer.simplenotes.ui.settings.components.GroupPosition
import dev.dettmer.simplenotes.ui.settings.components.GroupRow
import dev.dettmer.simplenotes.ui.settings.components.RadioOption
import dev.dettmer.simplenotes.ui.settings.components.SettingsCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroupCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsPickerCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsRadioGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSwitchCard
import dev.dettmer.simplenotes.ui.settings.components.withoutLeadingEmoji
import kotlinx.coroutines.launch

/**
 * Sync & Notification settings screen — Restructured for v1.11.0
 *
 * Four section cards, each as a separate Composable for recomposition isolation:
 * 1. Sync Triggers (5 triggers + interval selector)
 * 2. Network (WiFi-only + Parallel Connections)
 * 3. Notifications (global toggle + sub-options + permission linking)
 * 4. Markdown (folder path + auto-sync toggle + manual sync)
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongMethod")
@Composable
fun SyncSettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit, onNavigateToServerSettings: () -> Unit) {
    val isServerConfigured by viewModel.server.isServerConfigured.collectAsState()
    val offlineMode by viewModel.server.offlineMode.collectAsState()
    val exportProgress by viewModel.markdown.markdownExportProgress.collectAsState()

    // Progress dialog for the initial markdown export (moved here from MarkdownSettingsScreen)
    exportProgress?.let { progress ->
        AlertDialog(
            onDismissRequest = { /* Not dismissable */ },
            title = { Text(stringResource(R.string.markdown_dialog_title)) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = when {
                            progress.isChecking -> stringResource(R.string.markdown_checking_server)
                            progress.isComplete -> stringResource(R.string.markdown_export_complete)
                            else -> stringResource(R.string.markdown_export_progress, progress.current, progress.total)
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )

                    // 🆕 v1.10.0: Indeterminate während Server-Check, determinate beim Export
                    if (progress.isChecking) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(
                            progress = {
                                if (progress.total > 0) {
                                    progress.current.toFloat() / progress.total.toFloat()
                                } else {
                                    0f
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = { /* No button - auto dismiss */ }
        )
    }

    SettingsScaffold(
        title = stringResource(R.string.sync_settings_title),
        onBack = onBack
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            // ── Server not configured / Offline mode ──
            if (!isServerConfigured) {
                SettingsGroupCard(groupPosition = GroupPosition.FIRST) {
                    Text(
                        text = if (offlineMode) {
                            stringResource(R.string.sync_offline_mode_message)
                        } else {
                            stringResource(R.string.sync_no_server_message)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                SettingsCard(
                    icon = Icons.Default.Cloud,
                    title = stringResource(R.string.sync_offline_mode_button),
                    groupPosition = GroupPosition.LAST,
                    onClick = onNavigateToServerSettings
                )
            }

            SyncTriggersSection(viewModel = viewModel, isServerConfigured = isServerConfigured)

            // v1.11.0
            NotificationSettingsSection(viewModel = viewModel, isServerConfigured = isServerConfigured)

            NetworkSection(viewModel = viewModel, isServerConfigured = isServerConfigured)

            // gefaltet aus dem früheren MarkdownSettingsScreen
            MarkdownSection(viewModel = viewModel, isServerConfigured = isServerConfigured)
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Section Composables — each has its own collectAsState() scope
// ═══════════════════════════════════════════════════════════════════════════════

/**
 * Section 1: Sync Triggers
 * Contains all 5 trigger toggles and the periodic interval selector.
 * Own recomposition scope: changes to trigger states only recompose this section.
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongMethod")
@Composable
private fun SyncTriggersSection(viewModel: SettingsViewModel, isServerConfigured: Boolean) {
    val triggerOnSave by viewModel.sync.triggerOnSave.collectAsState()
    val triggerOnResume by viewModel.sync.triggerOnResume.collectAsState()
    val triggerWifiConnect by viewModel.sync.triggerWifiConnect.collectAsState()
    val triggerPeriodic by viewModel.sync.triggerPeriodic.collectAsState()
    val triggerBoot by viewModel.sync.triggerBoot.collectAsState()
    val syncInterval by viewModel.sync.syncInterval.collectAsState()

    SettingsGroup(
        title = stringResource(R.string.sync_section_triggers),
        rows = buildList {
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Save,
                    title = stringResource(R.string.sync_trigger_on_save_title),
                    subtitle = stringResource(R.string.sync_trigger_on_save_subtitle),
                    checked = triggerOnSave,
                    onCheckedChange = { viewModel.sync.setTriggerOnSave(it) },
                    groupPosition = pos,
                    enabled = isServerConfigured
                )
            }
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.PhonelinkRing,
                    title = stringResource(R.string.sync_trigger_on_resume_title),
                    subtitle = stringResource(R.string.sync_trigger_on_resume_subtitle),
                    checked = triggerOnResume,
                    onCheckedChange = { viewModel.sync.setTriggerOnResume(it) },
                    groupPosition = pos,
                    enabled = isServerConfigured
                )
            }
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Wifi,
                    title = stringResource(R.string.sync_trigger_wifi_connect_title),
                    subtitle = stringResource(R.string.sync_trigger_wifi_connect_subtitle),
                    checked = triggerWifiConnect,
                    onCheckedChange = { viewModel.sync.setTriggerWifiConnect(it) },
                    groupPosition = pos,
                    enabled = isServerConfigured
                )
            }
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Schedule,
                    title = stringResource(R.string.sync_trigger_periodic_title),
                    subtitle = stringResource(R.string.sync_trigger_periodic_subtitle),
                    checked = triggerPeriodic,
                    onCheckedChange = { viewModel.sync.setTriggerPeriodic(it) },
                    groupPosition = pos,
                    enabled = isServerConfigured
                )
            }
            // Intervall direkt unter seinem Schalter, nur wenn er an ist
            if (triggerPeriodic && isServerConfigured) {
                add { pos ->
                    SettingsGroupCard(groupPosition = pos, contentPadding = PaddingValues(vertical = 4.dp)) {
                        SettingsRadioGroup(
                            options = listOf(
                                RadioOption(value = 15L, title = stringResource(R.string.sync_interval_15min_title)),
                                RadioOption(value = 30L, title = stringResource(R.string.sync_interval_30min_title)),
                                RadioOption(value = 60L, title = stringResource(R.string.sync_interval_60min_title))
                            ),
                            selectedValue = syncInterval,
                            onValueSelected = { viewModel.sync.setSyncInterval(it) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.SettingsInputAntenna,
                    title = stringResource(R.string.sync_trigger_boot_title),
                    subtitle = stringResource(R.string.sync_trigger_boot_subtitle),
                    checked = triggerBoot,
                    onCheckedChange = { viewModel.sync.setTriggerBoot(it) },
                    groupPosition = pos,
                    enabled = isServerConfigured
                )
            }
        },
        footer = if (isServerConfigured) {
            stringResource(R.string.sync_manual_hint)
        } else {
            stringResource(R.string.sync_manual_hint_disabled)
        }
    )
}

/**
 * Section 2: Network
 * WiFi-only toggle and parallel connections setting.
 * Own recomposition scope: changes to network states only recompose this section.
 */
@Composable
private fun NetworkSection(viewModel: SettingsViewModel, isServerConfigured: Boolean) {
    val wifiOnlySync by viewModel.sync.wifiOnlySync.collectAsState()
    val maxParallelConnections by viewModel.sync.maxParallelConnections.collectAsState()

    val parallelTitle = stringResource(R.string.sync_parallel_connections_title)
    val unit = stringResource(R.string.sync_parallel_connections_unit)

    SettingsGroup(
        title = stringResource(R.string.sync_section_network_performance),
        rows = listOf<GroupRow>(
            { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Wifi,
                    title = stringResource(R.string.sync_wifi_only_title),
                    subtitle = stringResource(R.string.sync_wifi_only_subtitle),
                    checked = wifiOnlySync,
                    onCheckedChange = { viewModel.sync.setWifiOnlySync(it) },
                    groupPosition = pos,
                    enabled = isServerConfigured
                )
            }
        ),
        // 🔧 v1.9.0: Unified parallel connections (downloads + uploads)
        advanced = listOf<GroupRow>(
            { pos ->
                SettingsPickerCard(
                    icon = Icons.Default.Speed,
                    title = parallelTitle,
                    groupPosition = pos,
                    enabled = isServerConfigured
                ) {
                    SettingsRadioGroup(
                        options = listOf(
                            RadioOption(value = 1, title = "1 $unit", subtitle = stringResource(R.string.sync_parallel_connections_desc_1)),
                            RadioOption(value = 3, title = "3 $unit", subtitle = stringResource(R.string.sync_parallel_connections_desc_3)),
                            RadioOption(value = 5, title = "5 $unit", subtitle = stringResource(R.string.sync_parallel_connections_desc_5))
                        ),
                        selectedValue = maxParallelConnections,
                        onValueSelected = { viewModel.sync.setMaxParallelConnections(it) },
                        enabled = isServerConfigured
                    )
                }
            }
        ),
        advancedSummary = parallelTitle,
        footer = if (wifiOnlySync && isServerConfigured) stringResource(R.string.sync_wifi_only_hint) else null
    )
}

// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("CyclomaticComplexMethod", "LongMethod")
@Composable
private fun NotificationSettingsSection(viewModel: SettingsViewModel, isServerConfigured: Boolean) {
    val notificationsEnabled by viewModel.sync.notificationsEnabled.collectAsState()
    val notificationsErrorsOnly by viewModel.sync.notificationsErrorsOnly.collectAsState()
    val notificationsServerWarning by viewModel.sync.notificationsServerWarning.collectAsState()

    // 🆕 v1.11.0-B: Permission-aware notification toggle
    val context = LocalContext.current
    val activity = context as? Activity

    // Live permission check — re-evaluated on each recomposition (screen open/resume)
    val hasNotificationPermission = remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true // Pre-Android 13: no runtime permission needed
            }
        )
    }

    // Re-check permission on every ON_RESUME (incl. returning from system settings)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotificationPermission.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                } else {
                    true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Dialog states
    var showPermissionRationale by remember { mutableStateOf(false) }
    var showPermissionSettingsDialog by remember { mutableStateOf(false) }
    // Set to true when user intentionally navigates to system settings to grant permission
    var pendingNotificationEnable by remember { mutableStateOf(false) }

    // Sync toggle with actual permission status:
    // - Permission revoked externally → disable toggle
    // - Permission granted after user intentionally went to system settings → enable toggle
    LaunchedEffect(hasNotificationPermission.value) {
        if (!hasNotificationPermission.value && notificationsEnabled) {
            viewModel.sync.setNotificationsEnabled(false)
        } else if (hasNotificationPermission.value && pendingNotificationEnable) {
            pendingNotificationEnable = false
            viewModel.sync.setNotificationsEnabled(true)
        }
    }

    // Permission launcher (Compose-idiomatic)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission.value = granted
        viewModel.sync.setNotificationsEnabled(granted)
    }

    // ── Permission Rationale Dialog ──
    if (showPermissionRationale) {
        AlertDialog(
            onDismissRequest = { showPermissionRationale = false },
            title = { Text(stringResource(R.string.notifications_permission_rationale_title)) },
            text = { Text(stringResource(R.string.notifications_permission_rationale_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showPermissionRationale = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPermissionRationale = false
                    viewModel.sync.setNotificationsEnabled(false)
                }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    // ── Permission permanently denied → Open App Settings Dialog ──
    if (showPermissionSettingsDialog) {
        AlertDialog(
            onDismissRequest = { showPermissionSettingsDialog = false },
            title = { Text(stringResource(R.string.notifications_permission_settings_title)) },
            text = { Text(stringResource(R.string.notifications_permission_settings_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showPermissionSettingsDialog = false
                    pendingNotificationEnable = true
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                        context.startActivity(intent)
                    } else {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = "package:${context.packageName}".toUri()
                        }
                        context.startActivity(intent)
                    }
                }) {
                    Text(stringResource(R.string.notifications_permission_open_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPermissionSettingsDialog = false
                    viewModel.sync.setNotificationsEnabled(false)
                }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }

    val onNotificationsToggle: (Boolean) -> Unit = { enabled ->
        if (enabled) {
            // User wants to enable notifications — check permission first
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (hasNotificationPermission.value) {
                    // Permission already granted — just enable
                    viewModel.sync.setNotificationsEnabled(true)
                } else if (activity != null &&
                    ActivityCompat.shouldShowRequestPermissionRationale(
                        activity,
                        Manifest.permission.POST_NOTIFICATIONS
                    )
                ) {
                    // Permission denied once — show rationale, then re-ask
                    showPermissionRationale = true
                } else {
                    // Either never asked OR permanently denied
                    val prefs = context.getSharedPreferences(
                        dev.dettmer.simplenotes.utils.Constants.PREFS_NAME,
                        Context.MODE_PRIVATE
                    )
                    val wasPermissionRequested = prefs.getBoolean(
                        "notification_permission_requested",
                        false
                    )
                    if (wasPermissionRequested) {
                        // Permanently denied — redirect to system settings
                        showPermissionSettingsDialog = true
                    } else {
                        // First time asking from settings screen
                        prefs.edit { putBoolean("notification_permission_requested", true) }
                        notificationPermissionLauncher.launch(
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    }
                }
            } else {
                // Pre-Android 13 — no runtime permission needed
                viewModel.sync.setNotificationsEnabled(true)
            }
        } else {
            // User wants to disable — always allowed
            viewModel.sync.setNotificationsEnabled(false)
        }
    }

    SettingsGroup(
        title = stringResource(R.string.sync_section_notifications),
        rows = buildList {
            add { pos ->
                SettingsSwitchCard(
                    icon = if (notificationsEnabled) Icons.Default.Notifications else Icons.Default.NotificationsOff,
                    title = stringResource(R.string.notifications_enabled_title),
                    subtitle = stringResource(R.string.notifications_enabled_subtitle),
                    checked = notificationsEnabled,
                    onCheckedChange = onNotificationsToggle,
                    groupPosition = pos,
                    enabled = isServerConfigured
                )
            }
            if (notificationsEnabled && isServerConfigured) {
                add { pos ->
                    SettingsSwitchCard(
                        icon = Icons.Default.ErrorOutline,
                        title = stringResource(R.string.notifications_errors_only_title),
                        subtitle = stringResource(R.string.notifications_errors_only_subtitle),
                        checked = notificationsErrorsOnly,
                        onCheckedChange = { viewModel.sync.setNotificationsErrorsOnly(it) },
                        groupPosition = pos
                    )
                }
                add { pos ->
                    SettingsSwitchCard(
                        icon = Icons.Default.Warning,
                        title = stringResource(R.string.notifications_server_warning_title),
                        subtitle = stringResource(R.string.notifications_server_warning_subtitle),
                        checked = notificationsServerWarning,
                        onCheckedChange = { viewModel.sync.setNotificationsServerWarning(it) },
                        groupPosition = pos
                    )
                }
            }
        }
    )
}

/**
 * Section 4: Markdown desktop integration.
 * Portiert aus dem früheren MarkdownSettingsScreen — der Export-Progress-Dialog
 * liegt im Screen-Composable, weil er außerhalb des Scroll-Columns gehört.
 */
@Composable
private fun MarkdownSection(viewModel: SettingsViewModel, isServerConfigured: Boolean) {
    val markdownAutoSync by viewModel.markdown.markdownAutoSync.collectAsState()
    val folderPath by viewModel.server.markdownFolderUrl.collectAsState()

    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    SettingsGroup(
        title = stringResource(R.string.settings_markdown),
        rows = buildList {
            // 🌟 v1.6.0: Disabled when offline mode active
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Description,
                    title = stringResource(R.string.markdown_auto_sync_title),
                    subtitle = if (!isServerConfigured) {
                        stringResource(R.string.settings_sync_offline_mode)
                    } else {
                        stringResource(R.string.markdown_auto_sync_subtitle)
                    },
                    checked = markdownAutoSync,
                    onCheckedChange = { viewModel.markdown.setMarkdownAutoSync(it) },
                    groupPosition = pos,
                    enabled = isServerConfigured
                )
            }
            // Used MD folder (only meaningful once a server is connected)
            if (isServerConfigured) {
                add { pos ->
                    SettingsGroupCard(groupPosition = pos) {
                        EntryText(
                            icon = Icons.Default.FolderOpen,
                            title = stringResource(R.string.markdown_folder_label),
                            subtitle = folderPath,
                            subtitleMaxLines = Int.MAX_VALUE
                        )
                        IconButton(onClick = {
                            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", folderPath))) }
                        }) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.markdown_folder_copy_cd)
                            )
                        }
                    }
                }
            }
            // Manual sync (only when auto-sync is off)
            if (!markdownAutoSync) {
                add { pos ->
                    SettingsGroupCard(
                        groupPosition = pos,
                        onClick = if (isServerConfigured) ({ viewModel.markdown.performManualMarkdownSync() }) else null
                    ) {
                        EntryText(
                            icon = Icons.Outlined.Sync,
                            title = stringResource(R.string.markdown_manual_sync_button).withoutLeadingEmoji(),
                            subtitle = stringResource(R.string.markdown_manual_sync_info),
                            enabled = isServerConfigured,
                            subtitleMaxLines = Int.MAX_VALUE
                        )
                    }
                }
            }
        },
        footer = stringResource(R.string.markdown_info)
    )
}
