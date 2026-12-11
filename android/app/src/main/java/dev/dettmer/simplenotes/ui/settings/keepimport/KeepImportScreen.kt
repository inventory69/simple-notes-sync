package dev.dettmer.simplenotes.ui.settings.keepimport

import android.app.Application
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.noteimport.keep.KeepImportOptions
import dev.dettmer.simplenotes.noteimport.keep.KeepImportProgress
import dev.dettmer.simplenotes.noteimport.keep.KeepImportSummary
import dev.dettmer.simplenotes.noteimport.keep.conflict.ConflictStrategy
import dev.dettmer.simplenotes.noteimport.keep.zip.KeepPreScanResult
import dev.dettmer.simplenotes.ui.settings.components.BackupResultCard
import dev.dettmer.simplenotes.ui.settings.components.EntryText
import dev.dettmer.simplenotes.ui.settings.components.GroupPosition
import dev.dettmer.simplenotes.ui.settings.components.GroupRow
import dev.dettmer.simplenotes.ui.settings.components.RadioOption
import dev.dettmer.simplenotes.ui.settings.components.SettingsActionCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroupCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsRadioGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSwitchCard
import dev.dettmer.simplenotes.ui.settings.components.withoutLeadingEmoji
import dev.dettmer.simplenotes.ui.theme.Dimensions

private const val BYTES_PER_MB = 1024L * 1024L

/** Ab hier fragt der Screen vor dem Start nach (Analyseplan §7.2). */
private const val LARGE_ZIP_MB = 200L

// Nicht jeder Provider meldet ZIPs als application/zip, sonst ist die Datei ausgegraut
private val ZIP_MIME_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

/**
 * Google-Keep-Import auf einer Seite: ZIP wählen, Optionen, Fortschritt, Ergebnis. Der Schritt folgt aus
 * [KeepImportUiState]. Während des Imports ist Zurück gesperrt, weil Verlassen ihn abbräche.
 */
@Composable
fun KeepImportScreen(onBack: () -> Unit, onShowSnackbar: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as Application
    val vm: KeepImportViewModel = viewModel(factory = KeepImportViewModelFactory(app))
    val state by vm.state.collectAsState()

    LaunchedEffect(vm) {
        vm.showSnackbar.collect { onShowSnackbar(it) }
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::onZipPicked)
    }
    val pickZip = { zipPicker.launch(ZIP_MIME_TYPES) }

    val running = state is KeepImportUiState.Running
    BackHandler(enabled = running) {}

    SettingsScaffold(
        title = stringResource(R.string.keep_import_config_title),
        onBack = onBack,
        backEnabled = !running
    ) { paddingValues ->
        AnimatedContent(
            targetState = state,
            // Nur beim Schrittwechsel überblenden, nicht bei jedem Fortschritt
            contentKey = { it::class },
            modifier = Modifier.fillMaxSize().padding(paddingValues),
            label = "keepImportStep"
        ) { step ->
            when (step) {
                is KeepImportUiState.Idle -> StepLayout { PickZipGroup(pickZip, showInfo = true) }
                is KeepImportUiState.Configuring ->
                    OptionsStep(step.preScan, onStart = vm::onConfigConfirmed, onCancel = vm::onReset)
                is KeepImportUiState.Running -> RunningStep(step.progress, onCancel = vm::onCancel)
                is KeepImportUiState.Done -> DoneStep(step.summary, onClose = onBack)
                is KeepImportUiState.Error ->
                    ErrorStep(step, onPickZip = pickZip, onRetry = vm::onZipPicked)
            }
        }
    }
}

/** Scrollbarer Inhalt, [buttons] stehen fest am unteren Rand. */
@Composable
private fun StepLayout(buttons: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(vertical = Dimensions.SpacingMedium),
            content = content
        )
        if (buttons != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimensions.SpacingLarge, vertical = Dimensions.SpacingMedium),
                horizontalArrangement = Arrangement.spacedBy(Dimensions.SpacingMedium),
                verticalAlignment = Alignment.CenterVertically,
                content = buttons
            )
        }
    }
}

@Composable
private fun PickZipGroup(onPickZip: () -> Unit, showInfo: Boolean) {
    SettingsGroup(
        title = null,
        rows = listOf<GroupRow>(
            { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.FolderZip,
                    title = stringResource(R.string.keep_import_section_button_pick_zip),
                    subtitle = stringResource(R.string.keep_import_section_description),
                    groupPosition = pos,
                    onClick = onPickZip
                )
            }
        ),
        footer = if (showInfo) {
            listOf(
                R.string.keep_import_config_info_color_pin,
                R.string.keep_import_config_info_labels,
                R.string.keep_import_config_info_attachments
            ).map { stringResource(it).withoutListMarks() }.joinToString("\n\n")
        } else {
            null
        }
    )
}

@Composable
private fun OptionsStep(scan: KeepPreScanResult?, onStart: (KeepImportOptions) -> Unit, onCancel: () -> Unit) {
    var includeArchived by rememberSaveable { mutableStateOf(false) }
    var includeTrashed by rememberSaveable { mutableStateOf(false) }
    var conflictStrategy by rememberSaveable { mutableStateOf(ConflictStrategy.ALWAYS_CREATE) }
    var confirmLargeZip by rememberSaveable { mutableStateOf(false) }
    val start = { onStart(KeepImportOptions(includeArchived, includeTrashed, conflictStrategy)) }
    val sizeMb = (scan?.sizeBytes ?: 0L) / BYTES_PER_MB

    StepLayout(
        buttons = {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.keep_import_config_button_cancel))
            }
            Button(
                onClick = { if (sizeMb >= LARGE_ZIP_MB) confirmLargeZip = true else start() },
                enabled = scan != null && scan.matchingCount(includeArchived, includeTrashed) > 0,
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.keep_import_config_button_start))
            }
        }
    ) {
        if (scan == null) {
            ProgressCard(stringResource(R.string.keep_import_config_scanning))
            return@StepLayout
        }
        ArchiveGroup(
            scan = scan,
            includeArchived = includeArchived,
            onIncludeArchivedChange = { includeArchived = it },
            includeTrashed = includeTrashed,
            onIncludeTrashedChange = { includeTrashed = it }
        )
        SettingsGroup(
            title = stringResource(R.string.keep_import_config_conflict_label).withoutListMarks(),
            rows = listOf<GroupRow>(
                { pos ->
                    SettingsGroupCard(groupPosition = pos, contentPadding = PaddingValues(vertical = Dimensions.SpacingSmall)) {
                        SettingsRadioGroup(
                            options = listOf(
                                ConflictStrategy.ALWAYS_CREATE to R.string.keep_import_config_conflict_always_create,
                                ConflictStrategy.SKIP to R.string.keep_import_config_conflict_skip,
                                ConflictStrategy.REPLACE to R.string.keep_import_config_conflict_replace
                            ).map { (value, title) -> RadioOption(value, stringResource(title)) },
                            selectedValue = conflictStrategy,
                            onValueSelected = { conflictStrategy = it },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            )
        )
    }

    if (confirmLargeZip) {
        LargeZipDialog(
            sizeMb = sizeMb,
            onConfirm = {
                confirmLargeZip = false
                start()
            },
            onDismiss = { confirmLargeZip = false }
        )
    }
}

@Composable
private fun ArchiveGroup(
    scan: KeepPreScanResult,
    includeArchived: Boolean,
    onIncludeArchivedChange: (Boolean) -> Unit,
    includeTrashed: Boolean,
    onIncludeTrashedChange: (Boolean) -> Unit
) {
    SettingsGroup(
        title = stringResource(R.string.keep_import_prescan_header).withoutListMarks(),
        rows = buildList {
            add(infoRow(Icons.AutoMirrored.Outlined.Notes, R.string.keep_import_prescan_active, scan.activeCount))
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Outlined.Archive,
                    title = stringResource(R.string.keep_import_config_include_archived),
                    subtitle = stringResource(R.string.keep_import_prescan_archived, scan.archivedCount).withoutListMarks(),
                    checked = includeArchived,
                    onCheckedChange = onIncludeArchivedChange,
                    groupPosition = pos,
                    enabled = scan.archivedCount > 0
                )
            }
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Outlined.DeleteOutline,
                    title = stringResource(R.string.keep_import_config_include_trashed),
                    subtitle = stringResource(R.string.keep_import_prescan_trashed, scan.trashedCount).withoutListMarks(),
                    checked = includeTrashed,
                    onCheckedChange = onIncludeTrashedChange,
                    groupPosition = pos,
                    enabled = scan.trashedCount > 0
                )
            }
            if (scan.labelCount > 0) {
                add(infoRow(Icons.AutoMirrored.Outlined.Label, R.string.keep_import_prescan_labels, scan.labelCount))
            }
            if (scan.sharedCount > 0) {
                add(infoRow(Icons.Outlined.Group, R.string.keep_import_prescan_shared, scan.sharedCount))
            }
            if (scan.notesWithAttachments > 0) {
                add(infoRow(Icons.Outlined.AttachFile, R.string.keep_import_prescan_attachments, scan.notesWithAttachments))
            }
        }
    )
}

@Composable
private fun LargeZipDialog(sizeMb: Long, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.keep_import_large_zip_title)) },
        text = { Text(stringResource(R.string.keep_import_large_zip_body, sizeMb)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.keep_import_large_zip_button_continue))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.keep_import_large_zip_button_cancel))
            }
        }
    )
}

@Composable
private fun RunningStep(progress: KeepImportProgress, onCancel: () -> Unit) {
    StepLayout(
        buttons = {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.keep_import_progress_button_cancel))
            }
        }
    ) {
        ProgressCard(stringResource(R.string.keep_import_progress_title), progress)
    }
}

/** Ohne [progress] läuft der Balken unbestimmt. */
@Composable
private fun ProgressCard(title: String, progress: KeepImportProgress? = null) {
    SettingsGroupCard(groupPosition = GroupPosition.SINGLE, contentPadding = PaddingValues(Dimensions.SpacingLarge)) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(Dimensions.SpacingMediumLarge)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            if (progress == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(
                    progress = { if (progress.total > 0) progress.processed.toFloat() / progress.total else 0f },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    // currentName ist der Pfad im ZIP, hier reicht der Dateiname
                    text = stringResource(
                        R.string.keep_import_progress_status,
                        progress.processed,
                        progress.total,
                        progress.currentName.substringAfterLast('/').substringBeforeLast('.')
                    ).withoutListMarks(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun DoneStep(summary: KeepImportSummary, onClose: () -> Unit) {
    StepLayout(
        buttons = {
            Button(onClick = onClose, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.keep_import_result_button_close))
            }
        }
    ) {
        BackupResultCard(
            // Rot nur, wenn gar nichts lesbar war; einzelne Fehler zeigt ErrorsGroup
            isSuccess = summary.failed == 0 || summary.failed < summary.totalEntries,
            title = stringResource(R.string.keep_import_result_title),
            detail = listOfNotNull(
                R.string.keep_import_result_imported to summary.imported,
                (R.string.keep_import_result_replaced to summary.replaced).takeIf { summary.replaced > 0 },
                (R.string.keep_import_result_skipped to summary.skipped).takeIf { summary.skipped > 0 }
            ).map { (text, count) -> stringResource(text, count).withoutListMarks() }.joinToString("\n"),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        SettingsGroup(
            title = null,
            rows = buildList {
                if (summary.notesWithColor > 0) {
                    add(infoRow(Icons.Outlined.Palette, R.string.keep_import_result_color, summary.notesWithColor))
                }
                if (summary.notesWithPin > 0) {
                    add(infoRow(Icons.Outlined.PushPin, R.string.keep_import_result_pinned, summary.notesWithPin))
                }
                if (summary.labelsImported > 0) {
                    add(infoRow(Icons.AutoMirrored.Outlined.Label, R.string.keep_import_result_labels, summary.labelsImported))
                }
                if (summary.sharedNotesImported > 0) {
                    add(infoRow(Icons.Outlined.Group, R.string.keep_import_result_shared, summary.sharedNotesImported))
                }
            },
            footer = summary.notesWithDroppedAttachments.takeIf { it > 0 }?.let {
                stringResource(R.string.keep_import_result_attachments_dropped, it).withoutListMarks()
            }
        )
        if (summary.failed > 0) ErrorsGroup(summary)
    }
}

@Composable
private fun ErrorsGroup(summary: KeepImportSummary) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(
        title = null,
        rows = buildList {
            add { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.ErrorOutline,
                    title = stringResource(R.string.keep_import_result_failed, summary.failed).withoutListMarks(),
                    subtitle = stringResource(
                        if (expanded) R.string.keep_import_result_hide_errors else R.string.keep_import_result_show_errors
                    ),
                    groupPosition = pos,
                    danger = true,
                    onClick = { expanded = !expanded }
                )
            }
            if (expanded) {
                add { pos ->
                    SettingsGroupCard(groupPosition = pos) {
                        Text(
                            text = summary.errors.map { "${it.sourceName}: ${stringResource(it.reason)}" }.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    )
}

@Composable
private fun ErrorStep(
    error: KeepImportUiState.Error,
    onPickZip: () -> Unit,
    onRetry: (Uri) -> Unit
) {
    StepLayout(
        buttons = error.retryUri?.let { uri ->
            {
                Button(onClick = { onRetry(uri) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.keep_import_snackbar_retry_action))
                }
            }
        }
    ) {
        BackupResultCard(
            isSuccess = false,
            title = stringResource(error.title),
            detail = error.detail?.let { stringResource(it) },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        PickZipGroup(onPickZip, showInfo = false)
    }
}

/** Nicht anklickbare Gruppenzeile mit einer Anzahl. */
private fun infoRow(icon: ImageVector, text: Int, count: Int): GroupRow = { pos ->
    SettingsGroupCard(groupPosition = pos) {
        EntryText(icon = icon, title = stringResource(text, count).withoutListMarks())
    }
}

/**
 * Die Texte stammen aus dem früheren Dialog, der sie als Liste untereinander setzte („• 3 …“, „⊘ 2 …“,
 * „Archiv enthält:“, chinesisch mit U+FF1A). Hier statt in den Strings entfernt, damit alle Übersetzungen
 * gültig bleiben.
 */
private fun String.withoutListMarks() = withoutLeadingEmoji().trim { it in "•⊘:\uFF1A" || it.isWhitespace() }
