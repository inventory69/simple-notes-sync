package dev.dettmer.simplenotes.ui.settings.screens

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.CertificateTrustDialog
import dev.dettmer.simplenotes.ui.settings.components.GroupRow
import dev.dettmer.simplenotes.ui.settings.components.RemoteChangeDialog
import dev.dettmer.simplenotes.ui.settings.components.SegmentLabel
import dev.dettmer.simplenotes.ui.settings.components.SettingsActionCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroupCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsPickerCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSegmentedRow
import dev.dettmer.simplenotes.ui.settings.components.SettingsSwitchCard
import dev.dettmer.simplenotes.ui.settings.components.withoutLeadingEmoji
import dev.dettmer.simplenotes.ui.theme.Dimensions
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.CredentialStore

/**
 * Server configuration settings screen
 * v1.5.0: Jetpack Compose Settings Redesign
 * v1.6.0: Offline Mode Toggle
 * v2.12.0: Settings save immediately on input; folder/server switches gate via
 *   remoteTargetChangePending + RemoteChangeDialog (no save-on-exit anymore)
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun ServerSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val offlineMode by viewModel.server.offlineMode.collectAsState()
    val serverHost by viewModel.server.serverHost.collectAsState() // 🌟 v1.6.0: Only host part
    val serverUrl by viewModel.server.serverUrl.collectAsState() // Full URL for display
    val username by viewModel.server.username.collectAsState()
    val password by viewModel.server.password.collectAsState()
    val isHttps by viewModel.server.isHttps.collectAsState()
    val serverStatus by viewModel.connection.serverStatus.collectAsState()
    val isSyncing by viewModel.connection.isSyncing.collectAsState()
    val syncFolderName by viewModel.server.syncFolderName.collectAsState() // 🆕 v1.9.0
    val connectionTimeoutSeconds by viewModel.connection.connectionTimeoutSeconds.collectAsState() // 🆕 v1.10.0
    val remoteTargetChangePending by viewModel.server.remoteTargetChangePending.collectAsState() // 🆕 v2.12.0
    val folderChangePrompt by viewModel.server.folderChangePrompt.collectAsState() // 🆕 v2.11.0
    val folderChangeInProgress by viewModel.server.folderChangeInProgress.collectAsState() // 🆕 v2.11.0
    val credentialsUnencrypted by viewModel.server.credentialsUnencrypted.collectAsState() // 🆕 v2.17.0
    val isServerConfigured by viewModel.server.isServerConfigured.collectAsState()
    val certificatePrompt by viewModel.connection.certificatePrompt.collectAsState() // 🆕 v2.21.0

    var passwordVisible by remember { mutableStateOf(false) }

    // 🆕 Reveal-Button nur bei Erst-Eingabe aktiv; bereits gespeichertes Passwort bleibt maskiert
    val context = LocalContext.current
    val hadSavedPasswordAtOpen = remember { CredentialStore.hasCredentials(context) }
    var passwordFullyCleared by remember { mutableStateOf(false) }
    val canRevealPassword = !hadSavedPasswordAtOpen || (passwordFullyCleared && password.isNotEmpty())

    // Check server status on load (only if not in offline mode)
    LaunchedEffect(offlineMode) {
        if (!offlineMode) {
            viewModel.connection.checkServerStatus()
        }
    }

    // 🆕 v2.12.0: System-/Predictive-Back abfangen solange Ordner- oder Server-Wechsel unbestätigt ist
    BackHandler(enabled = remoteTargetChangePending) {
        viewModel.server.requestRemoteChangeDecision()
    }

    // 🔧 v2.11.0: onBack() feuert erst über dieses Completion-Signal aus dem ViewModel —
    // nie mehr synchron direkt nach dem Button-Klick (Race Condition: Restore lief noch,
    // Notizenliste beim Zurücknavigieren leer).
    LaunchedEffect(Unit) {
        viewModel.server.folderChangeCompleted.collect { onBack() }
    }

    folderChangePrompt?.let { prompt ->
        RemoteChangeDialog(
            prompt = prompt,
            inProgress = folderChangeInProgress,
            onMigrate = { viewModel.server.onFolderChangeConfirmedMigrate() },
            onSwitch = { viewModel.server.onFolderChangeConfirmedSwitch() },
            onCancel = { viewModel.server.onFolderChangeCancelled() }
        )
    }

    certificatePrompt?.let { prompt ->
        CertificateTrustDialog(
            prompt = prompt,
            onTrust = { viewModel.connection.trustCertificate() },
            onCancel = { viewModel.connection.dismissCertificatePrompt() }
        )
    }

    SettingsScaffold(
        title = stringResource(R.string.server_settings_title),
        onBack = { if (remoteTargetChangePending) viewModel.server.requestRemoteChangeDecision() else onBack() }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            val fieldsEnabled = !offlineMode

            // Kein Gruppenname: der Screen-Titel sagt schon, worum es geht. Offline-Modus zuerst,
            // weil er alles darunter sperrt.
            SettingsGroup(
                title = null,
                rows = listOf<GroupRow>(
                    // 🌟 v1.6.0: Offline-Modus Toggle (TOP)
                    { pos ->
                        SettingsSwitchCard(
                            icon = Icons.Default.CloudOff,
                            title = stringResource(R.string.server_offline_mode_title),
                            subtitle = stringResource(R.string.server_offline_mode_subtitle),
                            checked = offlineMode,
                            onCheckedChange = { viewModel.server.setOfflineMode(it) },
                            groupPosition = pos
                        )
                    },
                    { pos ->
                        SettingsPickerCard(
                            icon = if (isHttps) Icons.Outlined.Public else Icons.Outlined.Home,
                            title = stringResource(R.string.server_connection_type),
                            subtitle = if (isHttps) {
                                stringResource(R.string.server_connection_https_hint)
                            } else {
                                stringResource(R.string.server_connection_http_hint)
                            },
                            groupPosition = pos,
                            enabled = fieldsEnabled
                        ) {
                            SettingsSegmentedRow(
                                options = listOf(false, true),
                                selected = isHttps,
                                onSelect = { viewModel.server.updateProtocol(it) },
                                enabled = { fieldsEnabled }
                            ) { https ->
                                val label = if (https) R.string.server_connection_https else R.string.server_connection_http
                                SegmentLabel(stringResource(label).withoutLeadingEmoji())
                            }
                        }
                    },
                    // 🌟 v1.6.0: Server-Adresse with non-editable prefix
                    { pos ->
                        SettingsGroupCard(groupPosition = pos) {
                            OutlinedTextField(
                                value = serverHost, // Only host part is editable
                                onValueChange = { viewModel.server.updateServerHost(it) },
                                label = { Text(stringResource(R.string.server_address)) },
                                supportingText = { Text(stringResource(R.string.server_address_hint)) },
                                prefix = {
                                    // Protocol prefix is displayed but not editable
                                    Text(
                                        text = if (isHttps) "https://" else "http://",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = affixColor(fieldsEnabled)
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.Language, null) },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                enabled = fieldsEnabled,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                            )
                        }
                    },
                    { pos ->
                        SettingsGroupCard(groupPosition = pos) {
                            OutlinedTextField(
                                value = username,
                                onValueChange = { viewModel.server.updateUsername(it) },
                                label = { Text(stringResource(R.string.username)) },
                                leadingIcon = { Icon(Icons.Default.Person, null) },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                enabled = fieldsEnabled
                            )
                        }
                    },
                    { pos ->
                        SettingsGroupCard(groupPosition = pos) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = {
                                    viewModel.server.updatePassword(it)
                                    if (it.isEmpty()) passwordFullyCleared = true
                                },
                                label = { Text(stringResource(R.string.password)) },
                                leadingIcon = { Icon(Icons.Default.Lock, null) },
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }, enabled = canRevealPassword) {
                                        Icon(
                                            imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (passwordVisible) {
                                                stringResource(R.string.server_password_hide)
                                            } else {
                                                stringResource(R.string.server_password_show)
                                            }
                                        )
                                    }
                                },
                                visualTransformation = if (passwordVisible) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                enabled = fieldsEnabled,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                            )
                        }
                    }
                ),
                // 🆕 v1.9.0: Ordnername und Timeout bleiben hinter „Erweitert“: der Ordner gehört nur
                // in kundige Hände (siehe Hinweis am Feld)
                advanced = serverAdvancedRows(viewModel, syncFolderName, connectionTimeoutSeconds, fieldsEnabled),
                advancedSummary = listOf(
                    stringResource(R.string.sync_folder_name),
                    stringResource(R.string.server_timeout_label, connectionTimeoutSeconds)
                ).joinToString()
            )

            // 🆕 v2.17.0: Dauerhafte Hinweise unter der Gruppe mit den Feldern, in denen man sie behebt.
            // Unverschlüsselt: der KeyStore konnte die Zugangsdaten nicht verschlüsseln — die
            // Snackbar beim Tippen ist zu flüchtig für einen Zustand, der das Passwort im Klartext
            // auf der Platte liegen lässt. Fehlend: Server eingerichtet, aber nichts gespeichert,
            // typisch nach einem Gerätewechsel, weil Zugangsdaten nicht mitkommen.
            val credentialsWarning = when {
                credentialsUnencrypted -> R.string.server_credentials_unencrypted_warning
                isServerConfigured && (username.isBlank() || password.isBlank()) ->
                    R.string.server_credentials_missing_warning
                else -> null
            }
            if (credentialsWarning != null) CredentialsWarningCard(credentialsWarning)

            ServerStatusGroup(
                serverStatus = serverStatus,
                fieldsEnabled = fieldsEnabled,
                isSyncing = isSyncing,
                onTest = { viewModel.connection.testConnection() },
                onSync = {
                    if (remoteTargetChangePending) viewModel.server.requestRemoteChangeDecision() else viewModel.connection.syncNow()
                }
            )
        }
    }
}

/** Sync-Ordner und Verbindungs-Timeout, hinter „Erweitert“. */
private fun serverAdvancedRows(
    viewModel: SettingsViewModel,
    syncFolderName: String,
    connectionTimeoutSeconds: Int,
    fieldsEnabled: Boolean
): List<GroupRow> = listOf(
    { pos ->
        SettingsGroupCard(groupPosition = pos) {
            OutlinedTextField(
                value = syncFolderName,
                onValueChange = { viewModel.server.updateSyncFolderName(it) },
                label = { Text(stringResource(R.string.sync_folder_name)) },
                supportingText = { Text(stringResource(R.string.sync_folder_name_hint)) },
                prefix = { Text("/", style = MaterialTheme.typography.bodyLarge, color = affixColor(fieldsEnabled)) },
                suffix = { Text("/", style = MaterialTheme.typography.bodyLarge, color = affixColor(fieldsEnabled)) },
                leadingIcon = { Icon(Icons.Default.Folder, null) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = fieldsEnabled,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )
        }
    },
    // 🆕 v1.10.0: Connection Timeout Slider
    { pos ->
        SettingsPickerCard(
            icon = Icons.Default.Timer,
            title = stringResource(R.string.server_timeout_label, connectionTimeoutSeconds),
            subtitle = stringResource(R.string.server_timeout_description),
            groupPosition = pos,
            enabled = fieldsEnabled
        ) {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Slider(
                    value = connectionTimeoutSeconds.toFloat(),
                    onValueChange = { viewModel.connection.setConnectionTimeoutSeconds(it.toInt()) },
                    valueRange =
                    Constants.MIN_CONNECTION_TIMEOUT_SECONDS.toFloat()..Constants.MAX_CONNECTION_TIMEOUT_SECONDS.toFloat(),
                    steps = Constants.MAX_CONNECTION_TIMEOUT_SECONDS - Constants.MIN_CONNECTION_TIMEOUT_SECONDS - 1,
                    enabled = fieldsEnabled,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "${Constants.MIN_CONNECTION_TIMEOUT_SECONDS}s",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${Constants.MAX_CONNECTION_TIMEOUT_SECONDS}s",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
)

@Composable
private fun CredentialsWarningCard(@StringRes text: Int) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimensions.SpacingLarge, vertical = Dimensions.SpacingMedium),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Row(
            modifier = Modifier.padding(Dimensions.SpacingMediumLarge),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer
            )
            Spacer(modifier = Modifier.width(Dimensions.SpacingMediumLarge))
            Text(
                text = stringResource(text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

/** Status rechts in der Test-Zeile; Testen und Synchronisieren sind im Offline-Modus gesperrt. */
@Composable
private fun ServerStatusGroup(
    serverStatus: SettingsViewModel.ServerStatus,
    fieldsEnabled: Boolean,
    isSyncing: Boolean,
    onTest: () -> Unit,
    onSync: () -> Unit
) {
    val (statusRes, statusColor) = when (serverStatus) {
        is SettingsViewModel.ServerStatus.OfflineMode -> R.string.server_status_offline_mode to MaterialTheme.colorScheme.tertiary
        is SettingsViewModel.ServerStatus.Reachable -> R.string.server_status_reachable to ServerReachableColor
        is SettingsViewModel.ServerStatus.Unreachable -> R.string.server_status_unreachable to ServerUnreachableColor
        is SettingsViewModel.ServerStatus.CertificateProblem -> R.string.server_status_certificate to ServerUnreachableColor
        is SettingsViewModel.ServerStatus.Checking -> R.string.server_status_checking to MaterialTheme.colorScheme.onSurfaceVariant
        is SettingsViewModel.ServerStatus.NotConfigured -> R.string.server_status_not_configured to MaterialTheme.colorScheme.tertiary
        else -> R.string.server_status_unknown to MaterialTheme.colorScheme.onSurfaceVariant
    }
    SettingsGroup(
        // „Server-Status:“ ohne Doppelpunkt (auch „ :“ und „：“ der Übersetzungen)
        title = stringResource(R.string.server_status_label).trimEnd(':', '：', ' ', '\u00A0'),
        rows = listOf<GroupRow>(
            { pos ->
                SettingsActionCard(
                    icon = Icons.Default.NetworkCheck,
                    title = stringResource(R.string.test_connection),
                    groupPosition = pos,
                    enabled = fieldsEnabled,
                    onClick = onTest,
                    trailing = {
                        Text(
                            text = stringResource(statusRes).withoutLeadingEmoji(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = statusColor,
                            textAlign = TextAlign.End,
                            // Lange Meldungen („Zertifikat nicht vertrauenswürdig“) brechen rechts um,
                            // statt den Titel zu verdrängen; kurze lassen dem Titel die Restbreite
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .widthIn(max = STATUS_MAX_WIDTH)
                        )
                    }
                )
            },
            { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.Sync,
                    title = stringResource(R.string.sync_now),
                    groupPosition = pos,
                    enabled = fieldsEnabled && !isSyncing,
                    onClick = onSync,
                    trailing = {
                        if (isSyncing) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                )
            }
        )
    )
}

private val STATUS_MAX_WIDTH = 140.dp
private const val DISABLED_AFFIX_ALPHA = 0.38f

/** Fester Präfix/Suffix im Textfeld; gesperrt wie der Feldinhalt ausgegraut. */
@Composable
private fun affixColor(enabled: Boolean) =
    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else DISABLED_AFFIX_ALPHA)
