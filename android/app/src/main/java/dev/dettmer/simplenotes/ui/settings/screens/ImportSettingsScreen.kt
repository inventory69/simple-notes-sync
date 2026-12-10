package dev.dettmer.simplenotes.ui.settings.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.noteimport.NotesImportWizard
import dev.dettmer.simplenotes.noteimport.keep.conflict.ConflictStrategy
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.BackupProgressCard
import dev.dettmer.simplenotes.ui.settings.components.GroupRow
import dev.dettmer.simplenotes.ui.settings.components.RadioOption
import dev.dettmer.simplenotes.ui.settings.components.SettingsActionCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroupCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsRadioGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import kotlinx.coroutines.launch

private const val BYTES_PER_KB = 1024L
private const val BYTES_PER_MB = 1024L * 1024L

/**
 * Import Notes Settings Screen
 *
 * Erlaubt das Importieren von .md, .json und .txt Dateien vom WebDAV-Server
 * oder dem lokalen Gerät-Speicher.
 *
 * v1.9.0: Issue #21
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongMethod")
@Composable
fun ImportSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToKeepImport: () -> Unit
) {
    val scope = rememberCoroutineScope()

    val isServerConfigured by viewModel.server.isServerConfigured.collectAsState()
    val noFilesFoundText = stringResource(R.string.import_no_files_found)

    var isScanning by remember { mutableStateOf(false) }
    var isImporting by remember { mutableStateOf(false) }
    var scanResults by remember { mutableStateOf<List<NotesImportWizard.ImportCandidate>>(emptyList()) }
    var importSummary by remember { mutableStateOf<NotesImportWizard.ImportSummary?>(null) }
    var showScanResults by remember { mutableStateOf(false) }
    var selectedCandidates by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var pendingLocalUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var webDavConflictStrategy by remember { mutableStateOf(ConflictStrategy.SKIP) }

    // File Picker für lokalen Import (mehrere Dateien) — zeigt nach Auswahl den Config-Dialog
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            pendingLocalUris = uris
        }
    }

    SettingsScaffold(
        title = stringResource(R.string.settings_import_title),
        onBack = onBack
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            // Fortschrittsanzeige während Import
            if (isImporting) {
                BackupProgressCard(
                    statusText = stringResource(R.string.import_dialog_scanning)
                )
            }

            WebDavImportSection(
                isServerConfigured = isServerConfigured,
                isScanning = isScanning,
                isImporting = isImporting,
                showScanResults = showScanResults,
                scanResults = scanResults,
                selectedCandidates = selectedCandidates,
                conflictStrategy = webDavConflictStrategy,
                onStrategyChange = { webDavConflictStrategy = it },
                onSelectAll = { selectedCandidates = scanResults.indices.toSet() },
                onDeselectAll = { selectedCandidates = emptySet() },
                onScanClick = {
                    scope.launch {
                        isScanning = true
                        scanResults = viewModel.scanWebDavForImport()
                        selectedCandidates = scanResults.indices.toSet()
                        showScanResults = scanResults.isNotEmpty()
                        isScanning = false
                        if (scanResults.isEmpty()) {
                            viewModel.showSnackbar(noFilesFoundText)
                        }
                    }
                },
                onSelectionChange = { index, checked ->
                    selectedCandidates = if (checked) selectedCandidates + index else selectedCandidates - index
                },
                onCancelScan = {
                    showScanResults = false
                    scanResults = emptyList()
                },
                onImportSelected = {
                    scope.launch {
                        isImporting = true
                        showScanResults = false
                        val selected = selectedCandidates.map { scanResults[it] }
                        importSummary = viewModel.importCandidates(selected, webDavConflictStrategy)
                        scanResults = emptyList()
                        isImporting = false
                    }
                }
            )

            LocalImportSection(
                isImporting = isImporting,
                onPickFiles = {
                    filePickerLauncher.launch(
                        arrayOf(
                            "text/markdown",
                            "text/plain",
                            "application/json",
                            "application/octet-stream"
                        )
                    )
                },
                onNavigateToKeepImport = onNavigateToKeepImport
            )

            importSummary?.let { summary ->
                ImportSummarySection(summary = summary)
            }
        }
    }

    // Config-Dialog erscheint nach Dateiauswahl
    if (pendingLocalUris.isNotEmpty()) {
        LocalImportConfigDialog(
            fileCount = pendingLocalUris.size,
            onConfirm = { strategy ->
                val uris = pendingLocalUris
                pendingLocalUris = emptyList()
                scope.launch {
                    isImporting = true
                    importSummary = viewModel.importLocalFiles(uris, strategy)
                    isImporting = false
                }
            },
            onDismiss = { pendingLocalUris = emptyList() }
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun WebDavImportSection(
    isServerConfigured: Boolean,
    isScanning: Boolean,
    isImporting: Boolean,
    showScanResults: Boolean,
    scanResults: List<NotesImportWizard.ImportCandidate>,
    selectedCandidates: Set<Int>,
    conflictStrategy: ConflictStrategy,
    onStrategyChange: (ConflictStrategy) -> Unit,
    onSelectAll: () -> Unit,
    onDeselectAll: () -> Unit,
    onScanClick: () -> Unit,
    onSelectionChange: (Int, Boolean) -> Unit,
    onCancelScan: () -> Unit,
    onImportSelected: () -> Unit
) {
    SettingsGroup(
        title = stringResource(R.string.import_section_server),
        rows = buildList {
            add { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.CloudSync,
                    title = stringResource(R.string.settings_import_from_server),
                    subtitle = if (isServerConfigured) {
                        stringResource(R.string.import_server_info)
                    } else {
                        stringResource(R.string.settings_sync_offline_mode)
                    },
                    groupPosition = pos,
                    enabled = !isScanning && !isImporting && isServerConfigured,
                    onClick = onScanClick,
                    trailing = {
                        if (isScanning) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                )
            }
            if (showScanResults && scanResults.isNotEmpty()) {
                add { pos ->
                    SettingsGroupCard(groupPosition = pos, contentPadding = PaddingValues(bottom = 12.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            ScanResultsContent(
                                scanResults = scanResults,
                                selectedCandidates = selectedCandidates,
                                conflictStrategy = conflictStrategy,
                                onStrategyChange = onStrategyChange,
                                onSelectAll = onSelectAll,
                                onDeselectAll = onDeselectAll,
                                onSelectionChange = onSelectionChange,
                                onCancelScan = onCancelScan,
                                onImportSelected = onImportSelected
                            )
                        }
                    }
                }
            }
        }
    )
}

// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongParameterList", "LongMethod")
@Composable
private fun ScanResultsContent(
    scanResults: List<NotesImportWizard.ImportCandidate>,
    selectedCandidates: Set<Int>,
    conflictStrategy: ConflictStrategy,
    onStrategyChange: (ConflictStrategy) -> Unit,
    onSelectAll: () -> Unit,
    onDeselectAll: () -> Unit,
    onSelectionChange: (Int, Boolean) -> Unit,
    onCancelScan: () -> Unit,
    onImportSelected: () -> Unit
) {
    Spacer(modifier = Modifier.height(8.dp))

    val allSelected = selectedCandidates.size == scanResults.size
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.import_dialog_found, scanResults.size),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        TextButton(onClick = if (allSelected) onDeselectAll else onSelectAll) {
            Text(
                text = if (allSelected) {
                    stringResource(R.string.import_deselect_all)
                } else {
                    stringResource(R.string.import_select_all)
                },
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
    Spacer(modifier = Modifier.height(8.dp))
    val density = LocalDensity.current
    val screenHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    LazyColumn(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .heightIn(max = screenHeight * 0.35f)
    ) {
        items(scanResults.indices.toList()) { index ->
            val candidate = scanResults[index]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
            ) {
                Checkbox(
                    checked = selectedCandidates.contains(index),
                    onCheckedChange = { checked -> onSelectionChange(index, checked) }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = candidate.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = "${candidate.fileType.name} · ${formatFileSize(candidate.size)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
    Spacer(modifier = Modifier.height(12.dp))
    ImportConflictStrategyPicker(
        selected = conflictStrategy,
        onSelectionChange = onStrategyChange
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        OutlinedButton(onClick = onCancelScan, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.import_cancel))
        }
        Button(onClick = onImportSelected, enabled = selectedCandidates.isNotEmpty(), modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.import_button_import, selectedCandidates.size))
        }
    }
}

@Composable
private fun LocalImportSection(
    isImporting: Boolean,
    onPickFiles: () -> Unit,
    onNavigateToKeepImport: () -> Unit
) {
    SettingsGroup(
        title = stringResource(R.string.import_section_local),
        rows = listOf<GroupRow>(
            { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.FolderOpen,
                    title = stringResource(R.string.settings_import_from_file),
                    subtitle = stringResource(R.string.import_local_info),
                    groupPosition = pos,
                    enabled = !isImporting,
                    onClick = onPickFiles
                )
            },
            // Während eines Imports gesperrt: Verlassen des Screens bräche ihn ab
            { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.FolderZip,
                    title = stringResource(R.string.keep_import_section_title),
                    subtitle = stringResource(R.string.keep_import_section_description),
                    groupPosition = pos,
                    enabled = !isImporting,
                    onClick = onNavigateToKeepImport,
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                )
            }
        ),
        footer = stringResource(R.string.import_info_text)
    )
}

@Composable
private fun LocalImportConfigDialog(
    fileCount: Int,
    onConfirm: (ConflictStrategy) -> Unit,
    onDismiss: () -> Unit
) {
    var conflictStrategy by remember { mutableStateOf(ConflictStrategy.SKIP) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_import_from_file)) },
        text = {
            ImportConflictStrategyPicker(
                selected = conflictStrategy,
                onSelectionChange = { conflictStrategy = it }
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(conflictStrategy) }) {
                Text(stringResource(R.string.import_button_import, fileCount))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.import_cancel))
            }
        }
    )
}

@Composable
private fun ImportConflictStrategyPicker(
    selected: ConflictStrategy,
    onSelectionChange: (ConflictStrategy) -> Unit
) {
    Column {
        Text(
            text = stringResource(R.string.import_conflict_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        SettingsRadioGroup(
            options = listOf(
                RadioOption(ConflictStrategy.SKIP, stringResource(R.string.import_conflict_skip)),
                RadioOption(ConflictStrategy.ALWAYS_CREATE, stringResource(R.string.import_conflict_always_create)),
                RadioOption(ConflictStrategy.REPLACE, stringResource(R.string.import_conflict_replace))
            ),
            selectedValue = selected,
            onValueSelected = onSelectionChange
        )
    }
}

@Composable
private fun ImportSummarySection(summary: NotesImportWizard.ImportSummary) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (summary.failed > 0) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.primaryContainer
            }
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(
                    R.string.import_dialog_complete,
                    summary.imported,
                    summary.skipped,
                    summary.failed
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (summary.failed > 0) {
                    MaterialTheme.colorScheme.onErrorContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                }
            )
            // Nur wenn kein konkreter Grund dabeisteht — sonst widerspricht das vage
            // "möglicherweise beschädigt" der genauen Meldung direkt darunter.
            if (summary.imported == 0 && summary.totalScanned > 0 && summary.failed == 0) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.import_zero_notes_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (summary.failed > 0) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            }
            if (summary.failed > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                summary.results.filterIsInstance<NotesImportWizard.ImportResult.Failed>().forEach { failed ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Error,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "${failed.sourceName}: ${failed.error}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes < BYTES_PER_KB -> "$bytes B"
        bytes < BYTES_PER_MB -> "${bytes / BYTES_PER_KB} KB"
        else -> "${"%.1f".format(bytes.toDouble() / BYTES_PER_MB.toDouble())} MB"
    }
}
