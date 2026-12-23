package dev.dettmer.simplenotes.ui.settings.screens

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.backup.RestoreMode
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.BackupPasswordDialog
import dev.dettmer.simplenotes.ui.settings.components.BackupProgressCard
import dev.dettmer.simplenotes.ui.settings.components.BackupResultCard
import dev.dettmer.simplenotes.ui.settings.components.GroupRow
import dev.dettmer.simplenotes.ui.settings.components.RadioOption
import dev.dettmer.simplenotes.ui.settings.components.SettingsActionCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsRadioGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSwitchCard
import dev.dettmer.simplenotes.ui.theme.verticalScrollWithBar
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

// v1.8.0: Delay for dialog close animation before starting restore
private const val DIALOG_CLOSE_DELAY_MS = 200L

/**
 * Backup and restore settings screen
 * v1.5.0: Jetpack Compose Settings Redesign
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("CyclomaticComplexMethod", "LongMethod")
@Composable
fun BackupSettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val isBackupInProgress by viewModel.backup.isBackupInProgress.collectAsState()
    val backupOutcome by viewModel.backup.backupOutcome.collectAsState()

    // Das Ergebnis bleibt stehen, solange der Screen offen ist, und wird erst beim Verlassen
    // verworfen — bei Backup/Restore ist die Rückmeldung zu wichtig für eine Snackbar.
    //
    // `isChangingConfigurations` ist nicht optional: ComposeSettingsActivity fängt nur
    // `locale|layoutDirection` ab, jede Drehung (und jeder Dark-Mode-/Schriftgrößen-Wechsel)
    // recreated die Activity und disposed damit genau diesen Screen. Ohne die Abfrage wäre die
    // Ergebniskarte nach einer Drehung weg — also genau der Fall, gegen den sie gebaut ist.
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        onDispose {
            if (activity?.isChangingConfigurations != true) viewModel.backup.clearBackupOutcome()
        }
    }

    val isServerConfigured by viewModel.server.isServerConfigured.collectAsState()

    // Restore dialog state
    var showRestoreDialog by remember { mutableStateOf(false) }
    var restoreSource by remember { mutableStateOf<RestoreSource>(RestoreSource.LocalFile) }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }
    var selectedRestoreMode by remember { mutableStateOf(RestoreMode.MERGE) }

    // v1.8.0: Trigger for delayed restore execution (after dialog closes)
    var triggerRestore by remember { mutableIntStateOf(0) }
    var pendingRestoreAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    // 🔐 v1.7.0: Encryption state. Saveable, weil die Activity hinter dem Speichern-Dialog neu
    // entstehen kann (Drehen, Dark Mode, Prozess-Tod). Mit remember kam danach ohne Nachfrage ein
    // unverschlüsseltes Backup heraus bzw. blieb die angelegte Datei leer liegen.
    var encryptBackup by rememberSaveable { mutableStateOf(false) }
    var showEncryptionPasswordDialog by rememberSaveable { mutableStateOf(false) }
    var showDecryptionPasswordDialog by remember { mutableStateOf(false) }
    var pendingBackupUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    // v1.9.0: Include server settings in backup
    var includeServerSettings by rememberSaveable { mutableStateOf(false) }
    var pendingIncludeServerSettings by rememberSaveable { mutableStateOf(false) }
    // Whether the restore target (file) contains server settings
    var backupHasServerSettings by remember { mutableStateOf(false) }
    var restoreServerSettings by remember { mutableStateOf(false) }

    // File picker launchers
    val createBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let {
            // 🔐 v1.7.0: If encryption enabled, show password dialog first
            if (encryptBackup) {
                pendingBackupUri = it
                showEncryptionPasswordDialog = true
            } else {
                viewModel.backup.createBackup(it, password = null, includeServerSettings = pendingIncludeServerSettings)
            }
        }
    }

    val restoreFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            pendingRestoreUri = it
            restoreSource = RestoreSource.LocalFile
            backupHasServerSettings = false
            restoreServerSettings = false
            // v1.9.0: Check if the backup contains server settings (plaintext only; encrypted checked after password)
            viewModel.backup.checkBackupContainsAppSettings(it) { hasSettings ->
                backupHasServerSettings = hasSettings
            }
            showRestoreDialog = true
        }
    }

    // v1.8.0: Delayed restore execution after dialog closes
    LaunchedEffect(triggerRestore) {
        if (triggerRestore > 0) {
            delay(DIALOG_CLOSE_DELAY_MS) // Wait for dialog close animation
            pendingRestoreAction?.invoke()
            pendingRestoreAction = null
        }
    }

    SettingsScaffold(
        title = stringResource(R.string.backup_settings_title),
        onBack = onBack
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScrollWithBar()
                .padding(vertical = 8.dp)
        ) {
            // v1.8.0: Progress indicator (visible during backup/restore)
            if (isBackupInProgress) {
                val backupStatus by viewModel.backup.backupStatusText.collectAsState()
                BackupProgressCard(
                    statusText = backupStatus.ifEmpty {
                        stringResource(R.string.backup_progress_creating)
                    }
                )
            }

            backupOutcome?.let { outcome ->
                BackupResultCard(
                    isSuccess = outcome.isSuccess,
                    title = outcome.title,
                    detail = outcome.detail
                )
            }

            SettingsGroup(
                title = stringResource(R.string.backup_local_section),
                rows = listOf<GroupRow>(
                    // 🔐 v1.7.0: Encryption toggle
                    { pos ->
                        SettingsSwitchCard(
                            icon = Icons.Filled.Lock,
                            title = stringResource(R.string.backup_encryption_title),
                            subtitle = stringResource(R.string.backup_encryption_subtitle),
                            checked = encryptBackup,
                            onCheckedChange = { encryptBackup = it },
                            groupPosition = pos
                        )
                    },
                    // v1.9.0: Include server settings option
                    { pos ->
                        SettingsSwitchCard(
                            icon = Icons.Filled.Dns,
                            title = stringResource(R.string.backup_include_server_settings_title),
                            subtitle = stringResource(R.string.backup_include_server_settings_subtitle),
                            checked = includeServerSettings,
                            onCheckedChange = { includeServerSettings = it },
                            groupPosition = pos
                        )
                    },
                    { pos ->
                        SettingsActionCard(
                            icon = Icons.Outlined.Save,
                            title = stringResource(R.string.backup_create),
                            groupPosition = pos,
                            enabled = !isBackupInProgress,
                            onClick = {
                                val timestamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US)
                                    .format(Date())
                                val filename = "simplenotes_backup_$timestamp.json"
                                // v1.9.0: Snapshot state before launching file picker
                                // to prevent Activity lifecycle from causing a stale read
                                pendingIncludeServerSettings = includeServerSettings
                                createBackupLauncher.launch(filename)
                            }
                        )
                    },
                    { pos ->
                        SettingsActionCard(
                            icon = Icons.Outlined.FolderOpen,
                            title = stringResource(R.string.backup_restore_file),
                            groupPosition = pos,
                            enabled = !isBackupInProgress,
                            onClick = {
                                // Nicht jeder Provider meldet für .json "application/json" (Downloads,
                                // Cloud-Provider, manche Dateimanager liefern octet-stream oder text/plain)
                                // — mit dem engen Filter ist die eigene Backup-Datei dann ausgegraut.
                                // Gleiche Liste wie im Import-Screen.
                                restoreFileLauncher.launch(
                                    arrayOf("application/json", "application/octet-stream", "text/plain")
                                )
                            }
                        )
                    }
                ),
                footer = if (includeServerSettings && !encryptBackup) {
                    stringResource(R.string.backup_server_settings_encryption_hint)
                } else {
                    stringResource(R.string.backup_auto_info)
                }
            )

            SettingsGroup(
                title = stringResource(R.string.backup_server_section),
                rows = listOf<GroupRow>(
                    // 🌟 v1.6.0: Disabled when offline mode active
                    { pos ->
                        SettingsActionCard(
                            icon = Icons.Outlined.CloudDownload,
                            title = stringResource(R.string.backup_restore_server),
                            subtitle = if (isServerConfigured) null else stringResource(R.string.settings_sync_offline_mode),
                            groupPosition = pos,
                            enabled = isServerConfigured && !isBackupInProgress,
                            onClick = {
                                restoreSource = RestoreSource.Server
                                showRestoreDialog = true
                            }
                        )
                    }
                )
            )
        }
    }

    // 🔐 v1.7.0: Encryption password dialog (for backup creation)
    if (showEncryptionPasswordDialog) {
        BackupPasswordDialog(
            title = stringResource(R.string.backup_encryption_title),
            onDismiss = {
                showEncryptionPasswordDialog = false
                // Die Datei hat der Speichern-Dialog schon angelegt, ohne Passwort bliebe sie leer liegen.
                pendingBackupUri?.let(viewModel.backup::discardBackupFile)
                pendingBackupUri = null
            },
            onConfirm = { password ->
                showEncryptionPasswordDialog = false
                pendingBackupUri?.let { uri ->
                    viewModel.backup.createBackup(uri, password, pendingIncludeServerSettings)
                }
                pendingBackupUri = null
            },
            requireConfirmation = true
        )
    }

    // 🔐 v1.7.0: Decryption password dialog (for restore)
    if (showDecryptionPasswordDialog) {
        BackupPasswordDialog(
            title = stringResource(R.string.backup_decryption_required),
            onDismiss = {
                showDecryptionPasswordDialog = false
                pendingRestoreUri = null
            },
            onConfirm = { password ->
                showDecryptionPasswordDialog = false
                pendingRestoreUri?.let { uri ->
                    when (restoreSource) {
                        RestoreSource.LocalFile -> viewModel.backup.restoreFromFile(
                            uri,
                            selectedRestoreMode,
                            password,
                            restoreServerSettings
                        )
                        RestoreSource.Server -> { /* Server restore doesn't support encryption */ }
                    }
                }
                pendingRestoreUri = null
            },
            requireConfirmation = false
        )
    }

    // Restore Mode Dialog
    if (showRestoreDialog) {
        RestoreModeDialog(
            source = restoreSource,
            selectedMode = selectedRestoreMode,
            onModeSelected = { selectedRestoreMode = it },
            showServerSettingsOption = restoreSource == RestoreSource.LocalFile,
            restoreServerSettings = restoreServerSettings,
            onRestoreServerSettingsChanged = { restoreServerSettings = it },
            onConfirm = {
                showRestoreDialog = false
                when (restoreSource) {
                    RestoreSource.LocalFile -> {
                        pendingRestoreUri?.let { uri ->
                            // v1.8.0: Schedule restore with delay for dialog close
                            pendingRestoreAction = {
                                // 🔐 v1.7.0: Check if backup is encrypted
                                viewModel.backup.checkBackupEncryption(
                                    uri = uri,
                                    onEncrypted = {
                                        showDecryptionPasswordDialog = true
                                    },
                                    onPlaintext = {
                                        viewModel.backup.restoreFromFile(
                                            uri,
                                            selectedRestoreMode,
                                            password = null,
                                            restoreServerSettings = restoreServerSettings
                                        )
                                        pendingRestoreUri = null
                                    }
                                )
                            }
                            triggerRestore++
                        }
                    }
                    RestoreSource.Server -> {
                        // v1.8.0: Schedule restore with delay for dialog close
                        pendingRestoreAction = {
                            viewModel.backup.restoreFromServer(selectedRestoreMode)
                        }
                        triggerRestore++
                    }
                }
            },
            onDismiss = {
                showRestoreDialog = false
                pendingRestoreUri = null
            }
        )
    }
}

/**
 * Restore source enum
 */
private enum class RestoreSource {
    LocalFile,
    Server
}

/**
 * Dialog for selecting restore mode
 */
@Composable
private fun RestoreModeDialog(
    source: RestoreSource,
    selectedMode: RestoreMode,
    onModeSelected: (RestoreMode) -> Unit,
    showServerSettingsOption: Boolean,
    restoreServerSettings: Boolean,
    onRestoreServerSettingsChanged: (Boolean) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val sourceText = when (source) {
        RestoreSource.LocalFile -> stringResource(R.string.backup_restore_source_file)
        RestoreSource.Server -> stringResource(R.string.backup_restore_source_server)
    }

    val modeOptions = listOf(
        RadioOption(
            value = RestoreMode.MERGE,
            title = stringResource(R.string.backup_mode_merge_title),
            subtitle = stringResource(R.string.backup_mode_merge_subtitle)
        ),
        RadioOption(
            value = RestoreMode.REPLACE,
            title = stringResource(R.string.backup_mode_replace_title),
            subtitle = stringResource(R.string.backup_mode_replace_subtitle)
        ),
        RadioOption(
            value = RestoreMode.OVERWRITE_DUPLICATES,
            title = stringResource(R.string.backup_mode_overwrite_title),
            subtitle = stringResource(R.string.backup_mode_overwrite_subtitle)
        )
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_restore_dialog_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.backup_restore_source, sourceText),
                    style = MaterialTheme.typography.bodyMedium
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.backup_restore_mode_label),
                    style = MaterialTheme.typography.labelLarge
                )

                Spacer(modifier = Modifier.height(8.dp))

                SettingsRadioGroup(
                    options = modeOptions,
                    selectedValue = selectedMode,
                    onValueSelected = onModeSelected
                )

                // Vor dem Wiederherstellen vom Server legt die App kein Backup an.
                if (source == RestoreSource.LocalFile) {
                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = stringResource(R.string.backup_restore_info),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // v1.9.0: Option to restore server settings if backup contains them
                if (showServerSettingsOption) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = restoreServerSettings,
                            onCheckedChange = onRestoreServerSettingsChanged
                        )
                        Text(
                            text = stringResource(R.string.backup_restore_server_settings_label),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.backup_restore_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        }
    )
}
