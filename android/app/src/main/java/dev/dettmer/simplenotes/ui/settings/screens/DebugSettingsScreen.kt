package dev.dettmer.simplenotes.ui.settings.screens

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cached
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.ui.settings.E2eeDebugAction
import dev.dettmer.simplenotes.ui.settings.SettingsRoute
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.GroupPosition
import dev.dettmer.simplenotes.ui.settings.components.GroupRow
import dev.dettmer.simplenotes.ui.settings.components.SettingsActionCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSwitchCard
import dev.dettmer.simplenotes.ui.theme.verticalScrollWithBar
import dev.dettmer.simplenotes.utils.Logger
import java.io.File
import kotlinx.coroutines.launch

private const val TAG = "DebugSettingsScreen"

/** Nur in Beta-Builds sichtbar. Steht ohnehin öffentlich in den F-Droid-Metadaten. */
private const val MAINTAINER_EMAIL = "admin@dettmer.dev"

/**
 * 🆕 v2.14.0: Teilen-Intent für die bereits anonymisierten Logdateien.
 *
 * [recipient] != null hängt nur die Empfängeradresse an. Die Einschränkung auf Mail-Apps
 * passiert nicht hier, sondern über [resolveMailTargets] — ein `mailto:`-Selector wäre der
 * naheliegende Weg, scheitert aber am MIME-Typ (siehe dort).
 */
private fun buildLogShareIntent(
    context: Context,
    files: List<File>,
    subject: String,
    body: String?,
    recipient: String?
): Intent {
    val uris = ArrayList(
        files.map {
            FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", it)
        }
    )
    val single = uris.size == 1
    return Intent(if (single) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
        type = "text/plain"
        if (single) {
            putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        // Ohne ClipData hängt das Leserecht auf die content://-URIs daran, dass der
        // System-Chooser sie aus EXTRA_STREAM nachträgt. Beim Direktstart in eine Mail-App
        // gibt es keinen Chooser, die Anhänge kämen ohne Leserecht an.
        clipData = ClipData.newRawUri(null, uris[0]).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        putExtra(Intent.EXTRA_SUBJECT, subject)
        body?.let { putExtra(Intent.EXTRA_TEXT, it) }
        recipient?.let { putExtra(Intent.EXTRA_EMAIL, arrayOf(it)) }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/**
 * 🆕 v2.14.0: Packages, die sowohl `mailto:` beantworten als auch [share] samt Anhang annehmen.
 *
 * Der offensichtliche Weg wäre ein `mailto:`-Selector auf [share]. Der scheitert daran, dass
 * das Framework zwar den Selector auflöst, den resolvedType aber aus dem Basis-Intent zieht:
 * Mail-Apps registrieren `SENDTO`/`mailto` ohne mimeType, und ein Filter ohne Typ matcht nicht
 * gegen `text/plain`. Ohne Typ wiederum verwirft die Mail-App die Anhänge. Beides zusammen geht
 * nur über einen expliziten Package-Start.
 *
 * Der Schnitt beider Abfragen ist nötig, weil `mailto:` auch von Nicht-Mail-Apps beansprucht
 * wird (PayPal etwa) — die würden am Anhang scheitern.
 */
private fun resolveMailTargets(context: Context, share: Intent): List<String> {
    val pm = context.packageManager
    val mailtoPackages = pm
        .queryIntentActivities(Intent(Intent.ACTION_SENDTO, "mailto:".toUri()), 0)
        .mapTo(mutableSetOf()) { it.activityInfo.packageName }
    return pm.queryIntentActivities(share, 0)
        .map { it.activityInfo.packageName }
        .filter { it in mailtoPackages }
        .distinct()
}

/**
 * Debug and diagnostics settings screen
 * v1.5.0: Jetpack Compose Settings Redesign
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongMethod")
@Composable
fun DebugSettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit, onNavigate: (SettingsRoute) -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val fileLoggingEnabled by viewModel.debug.fileLoggingEnabled.collectAsState()
    val syncDebugLoggingEnabled by viewModel.debug.syncDebugLoggingEnabled.collectAsState()

    var showClearLogsDialog by remember { mutableStateOf(false) }
    var showDisableAfterExportDialog by remember { mutableStateOf(false) }
    // True after export while waiting for the share sheet to be dismissed
    var pendingDisableDialog by remember { mutableStateOf(false) }
    var showClearETagCacheDialog by remember { mutableStateOf(false) }

    // Show the disable-after-export dialog only once the screen resumes (share sheet closed)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingDisableDialog) {
                pendingDisableDialog = false
                showDisableAfterExportDialog = true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SettingsScaffold(
        title = stringResource(R.string.debug_settings_title),
        onBack = onBack
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScrollWithBar()
                .padding(vertical = 8.dp)
        ) {
            SettingsGroup(
                title = stringResource(R.string.debug_logging_section),
                rows = listOf<GroupRow>(
                    { pos ->
                        SettingsSwitchCard(
                            icon = Icons.AutoMirrored.Filled.Notes,
                            title = stringResource(R.string.debug_file_logging_title),
                            subtitle = stringResource(R.string.debug_file_logging_subtitle),
                            checked = fileLoggingEnabled,
                            onCheckedChange = { viewModel.debug.setFileLogging(it) },
                            groupPosition = pos
                        )
                    },
                    // 🆕 v2.2.0: Persistent sync debug log toggle
                    { pos ->
                        SettingsSwitchCard(
                            icon = Icons.Filled.BugReport,
                            title = stringResource(R.string.debug_sync_debug_logging_title),
                            subtitle = stringResource(R.string.debug_sync_debug_logging_subtitle),
                            checked = syncDebugLoggingEnabled,
                            onCheckedChange = { viewModel.debug.setSyncDebugLogging(it) },
                            groupPosition = pos
                        )
                    }
                ),
                footer = stringResource(R.string.debug_privacy_info)
            )

            LogActionsGroup(
                viewModel = viewModel,
                onExported = { if (fileLoggingEnabled) pendingDisableDialog = true },
                onDeleteClick = { showClearLogsDialog = true }
            )

            // v1.8.0: Test Mode Section
            val changelogResetToast = stringResource(R.string.debug_changelog_reset)
            SettingsGroup(
                title = stringResource(R.string.debug_test_section),
                rows = listOf<GroupRow>(
                    { pos ->
                        SettingsActionCard(
                            icon = Icons.Filled.RestartAlt,
                            title = stringResource(R.string.debug_reset_changelog),
                            subtitle = stringResource(R.string.debug_reset_changelog_desc),
                            groupPosition = pos,
                            onClick = {
                                viewModel.debug.resetChangelogVersion()
                                viewModel.showSnackbar(changelogResetToast)
                            }
                        )
                    }
                )
            )

            SettingsGroup(
                title = stringResource(R.string.debug_sync_section),
                rows = listOf<GroupRow>(
                    { pos ->
                        SettingsActionCard(
                            icon = Icons.Filled.Cached,
                            title = stringResource(R.string.debug_clear_etag_cache_title),
                            subtitle = stringResource(R.string.debug_clear_etag_cache_subtitle),
                            groupPosition = pos,
                            onClick = { showClearETagCacheDialog = true }
                        )
                    }
                ) + if (BuildConfig.DEBUG) {
                    // 🧪 v2.28.0 (E2EE-Slice 4): nur Debug-Builds, Text bewusst fest (kein Weblate), bis Slice 5.
                    listOf(
                        E2eeDebugAction.ENCRYPT to (
                            "Encrypt or join (test passphrase)" to
                                "Starts or resumes the migration into <folder>-e2ee/, or joins one another device finished. " +
                                "Passphrase: simple-notes-test, the recovery code goes to the log."
                            ),
                        E2eeDebugAction.ABORT to ("Abort the migration" to "Only before the layout switch."),
                        E2eeDebugAction.DISABLE to (
                            "Turn encryption off" to
                                "Writes the current notes back as plaintext and deletes <folder>-e2ee/. Sync first."
                            )
                    ).map { (action, text) ->
                        { pos ->
                            SettingsActionCard(
                                icon = Icons.Filled.Lock,
                                title = text.first,
                                subtitle = text.second,
                                groupPosition = pos,
                                onClick = { viewModel.debug.e2ee(action) }
                            )
                        }
                    }
                } else {
                    emptyList()
                }
            )

            SettingsGroup(
                title = stringResource(R.string.debug_calendar_experiment_section),
                rows = listOf<GroupRow>(
                    { pos ->
                        SettingsCard(
                            icon = Icons.Outlined.Event,
                            title = stringResource(R.string.calendar_experiment_open),
                            groupPosition = pos,
                            onClick = { onNavigate(SettingsRoute.CalendarParsingExperiment) }
                        )
                    }
                )
            )
        }
    }

    // Clear Logs Confirmation Dialog
    if (showClearLogsDialog) {
        AlertDialog(
            onDismissRequest = { showClearLogsDialog = false },
            title = { Text(stringResource(R.string.debug_delete_logs_title)) },
            text = {
                Text(stringResource(R.string.debug_delete_logs_message))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearLogsDialog = false
                        viewModel.debug.clearLogs()
                    }
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearLogsDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    // Disable Logging After Export Dialog
    if (showDisableAfterExportDialog) {
        AlertDialog(
            onDismissRequest = { showDisableAfterExportDialog = false },
            title = { Text(stringResource(R.string.debug_after_export_title)) },
            text = { Text(stringResource(R.string.debug_after_export_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDisableAfterExportDialog = false
                        viewModel.debug.setFileLogging(false)
                    }
                ) {
                    Text(stringResource(R.string.debug_after_export_disable))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisableAfterExportDialog = false }) {
                    Text(stringResource(R.string.debug_after_export_keep))
                }
            }
        )
    }

    if (showClearETagCacheDialog) {
        AlertDialog(
            onDismissRequest = { showClearETagCacheDialog = false },
            title = { Text(stringResource(R.string.debug_clear_etag_cache_dialog_title)) },
            text = { Text(stringResource(R.string.debug_clear_etag_cache_dialog_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearETagCacheDialog = false
                        viewModel.debug.clearETagCache()
                    }
                ) {
                    Text(stringResource(R.string.debug_clear_etag_cache_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearETagCacheDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

/** Log-Aktionen: teilen, an den Entwickler senden (nur Beta), löschen. [onExported] nach dem Teilen. */
@Composable
private fun LogActionsGroup(viewModel: SettingsViewModel, onExported: () -> Unit, onDeleteClick: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logsSubject = stringResource(R.string.debug_logs_subject)
    val logsShareVia = stringResource(R.string.debug_logs_share_via)
    val exportEmptyMsg = stringResource(R.string.debug_export_empty_message)
    val exportFailedMsg = stringResource(R.string.debug_export_failed_toast)
    val exportPreparingMsg = stringResource(R.string.debug_export_preparing)

    val exportLogs: () -> Unit = {
        // 🆕 v2.14.0: Geteilt werden anonymisierte Kopien, nie die Originale —
        // das Lesen/Schreiben läuft im ViewModel auf Dispatchers.IO.
        scope.launch {
            viewModel.showSnackbar(exportPreparingMsg)
            val logFiles = viewModel.debug.prepareLogsForSharing()
            if (logFiles.isEmpty()) {
                viewModel.showSnackbar(exportEmptyMsg)
                return@launch
            }
            val shareIntent = buildLogShareIntent(context, logFiles, logsSubject, body = null, recipient = null)
            try {
                context.startActivity(Intent.createChooser(shareIntent, logsShareVia))
                onExported()
            } catch (e: ActivityNotFoundException) {
                Logger.w(TAG, "No app available to handle share intent for logs: ${e.message}")
                viewModel.showSnackbar(exportFailedMsg)
            }
        }
    }

    SettingsGroup(
        title = stringResource(R.string.debug_log_actions_section),
        rows = buildList {
            add { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.Share,
                    title = stringResource(R.string.debug_export_logs),
                    groupPosition = pos,
                    onClick = exportLogs
                )
            }
            // 🆕 v2.14.0: Direktweg für Beta-Tester. In Release-Builds bewusst nicht sichtbar
            // — dort führt der Weg über ein Issue, sonst kommen Logs ohne Kontext an.
            if (BuildConfig.BETA_BUILD) add { pos -> SendLogsToDeveloperCard(viewModel, pos) }
            add { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.Delete,
                    title = stringResource(R.string.debug_delete_logs),
                    groupPosition = pos,
                    danger = true,
                    onClick = onDeleteClick
                )
            }
        }
    )
}

/** Nur Beta: Logs per Mail an den Entwickler, Auswahl auf Mail-Apps beschränkt. */
@Composable
private fun SendLogsToDeveloperCard(viewModel: SettingsViewModel, position: GroupPosition) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val logsShareVia = stringResource(R.string.debug_logs_share_via)
    val exportEmptyMsg = stringResource(R.string.debug_export_empty_message)
    val exportPreparingMsg = stringResource(R.string.debug_export_preparing)
    val mailSubject = stringResource(
        R.string.debug_logs_mail_subject,
        BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE,
        BuildConfig.GIT_HASH
    )
    val mailBody = stringResource(
        R.string.debug_logs_mail_body,
        "${Build.MANUFACTURER} ${Build.MODEL}",
        Build.VERSION.RELEASE,
        Build.VERSION.SDK_INT
    )
    val noMailAppMsg = stringResource(R.string.debug_send_no_mail_app)
    SettingsActionCard(
        icon = Icons.Outlined.Email,
        title = stringResource(R.string.debug_send_to_developer),
        groupPosition = position,
        onClick = {
            scope.launch {
                viewModel.showSnackbar(exportPreparingMsg)
                val logFiles = viewModel.debug.prepareLogsForSharing()
                if (logFiles.isEmpty()) {
                    viewModel.showSnackbar(exportEmptyMsg)
                    return@launch
                }
                // Bewusst ohne onExported — wer gerade einen Fehler meldet, soll
                // das Logging anlassen.
                val share = buildLogShareIntent(context, logFiles, mailSubject, mailBody, MAINTAINER_EMAIL)
                val targets = resolveMailTargets(context, share)
                    .map { Intent(share).setPackage(it) }
                if (targets.isEmpty()) {
                    Logger.w(TAG, "No mail app available for log hand-off")
                    viewModel.showSnackbar(noMailAppMsg)
                    return@launch
                }
                // Chooser über das erste Ziel, der Rest als initial intents —
                // so bleibt die Liste auf Mail-Apps beschränkt.
                val picker = Intent.createChooser(targets.first(), logsShareVia)
                if (targets.size > 1) {
                    picker.putExtra(Intent.EXTRA_INITIAL_INTENTS, targets.drop(1).toTypedArray())
                }
                try {
                    context.startActivity(picker)
                } catch (e: ActivityNotFoundException) {
                    Logger.w(TAG, "Mail app vanished before hand-off: ${e.message}")
                    viewModel.showSnackbar(noMailAppMsg)
                }
            }
        }
    )
}
