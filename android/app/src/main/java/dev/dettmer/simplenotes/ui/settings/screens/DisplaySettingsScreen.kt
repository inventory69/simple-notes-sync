package dev.dettmer.simplenotes.ui.settings.screens

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.ShortText
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FormatColorFill
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Numbers
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoSizeSelectLarge
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.TextFormat
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.images.ImageCompressionMode
import dev.dettmer.simplenotes.ui.editor.components.WordCounterVisibility
import dev.dettmer.simplenotes.ui.main.components.NoteColorPickerSheet
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.EntryText
import dev.dettmer.simplenotes.ui.settings.components.GroupPosition
import dev.dettmer.simplenotes.ui.settings.components.GroupRow
import dev.dettmer.simplenotes.ui.settings.components.RadioOption
import dev.dettmer.simplenotes.ui.settings.components.SegmentLabel
import dev.dettmer.simplenotes.ui.settings.components.SettingsColorDots
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroupCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsHint
import dev.dettmer.simplenotes.ui.settings.components.SettingsPickerCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsRadioGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSegmentedRow
import dev.dettmer.simplenotes.ui.settings.components.SettingsSwitchCard
import dev.dettmer.simplenotes.ui.settings.components.splitParenthetical
import dev.dettmer.simplenotes.ui.theme.ColorTheme
import dev.dettmer.simplenotes.ui.theme.FontSizeScale
import dev.dettmer.simplenotes.ui.theme.NoteColorPalette
import dev.dettmer.simplenotes.ui.theme.NotePreviewLength
import dev.dettmer.simplenotes.ui.theme.ThemeMode
import dev.dettmer.simplenotes.utils.Constants

/**
 * 🎨 v1.7.0: Display Settings Screen
 * 🆕 v1.9.0 (F05): Added Custom App Title section
 * v2.0.0: Added Appearance (ThemeMode) + Color scheme (ColorTheme) sections
 *
 * Gruppen im Stil des Hauptmenüs; Seltenes steht je Gruppe hinter „Erweitert“, damit der Screen
 * nicht mehr mit gut zwanzig Einstellungen auf einmal aufmacht.
 */
@Composable
fun DisplaySettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    // Nur der Farbwähler-State lebt hier — er wird von der Editor-Gruppe *und* vom Sheet gebraucht,
    // das außerhalb des Scroll-Columns gerendert wird. Alles andere sammelt seine Gruppe selbst.
    val defaultNoteColor by viewModel.editor.defaultNoteColor.collectAsState()
    var showDefaultColorPicker by remember { mutableStateOf(false) }

    SettingsScaffold(
        title = stringResource(R.string.display_settings_title),
        onBack = onBack
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            AppearanceSection(viewModel)

            NoteListSection(viewModel)

            EditorSection(
                viewModel = viewModel,
                defaultNoteColor = defaultNoteColor,
                onDefaultColorClick = { showDefaultColorPicker = true }
            )
        }
    }

    if (showDefaultColorPicker) {
        NoteColorPickerSheet(
            currentColor = defaultNoteColor,
            onColorSelected = { hex -> viewModel.editor.setDefaultNoteColor(hex) },
            onDismiss = { showDefaultColorPicker = false }
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Gruppen — jede mit eigenem collectAsState()-Scope, damit ein Toggle
// nicht den kompletten Screen rekomponiert (analog zu SyncSettingsScreen).
// ═══════════════════════════════════════════════════════════════════════════════

/** Gruppe 1: Design-Schalter, Modus, Farbschema, Schriftgröße; erweitert: App-Titel. */
@Composable
private fun AppearanceSection(viewModel: SettingsViewModel) {
    val themeMode by viewModel.appearance.themeMode.collectAsState()
    val colorTheme by viewModel.appearance.colorTheme.collectAsState()
    val fontSizeScale by viewModel.appearance.fontSizeScale.collectAsState()
    val newDesign by viewModel.appearance.newDesign.collectAsState()

    SettingsGroup(
        title = stringResource(R.string.theme_mode_title),
        rows = listOf<GroupRow>(
            { pos ->
                // Rückweg zum alten Design, entfällt zusammen mit ihm.
                SettingsSwitchCard(
                    icon = Icons.Default.AutoAwesome,
                    title = stringResource(R.string.settings_new_design_toggle),
                    subtitle = stringResource(R.string.settings_new_design_description),
                    checked = newDesign,
                    onCheckedChange = { viewModel.appearance.setNewDesign(it) },
                    groupPosition = pos
                )
            },
            { pos ->
                SettingsPickerCard(Icons.Default.Contrast, stringResource(R.string.theme_mode_subsection), pos) {
                    ThemeModeSelector(currentMode = themeMode, onModeSelected = { viewModel.appearance.setThemeMode(it) })
                }
            },
            { pos ->
                SettingsPickerCard(Icons.Default.Palette, stringResource(R.string.theme_color_title), pos) {
                    ColorThemeSelector(
                        currentTheme = colorTheme,
                        onThemeSelected = { viewModel.appearance.setColorTheme(it) }
                    )
                }
            },
            { pos ->
                SettingsPickerCard(Icons.Default.FormatSize, stringResource(R.string.font_size_title), pos) {
                    FontSizeSelector(
                        currentScale = fontSizeScale,
                        onScaleSelected = { viewModel.appearance.setFontSizeScale(it) }
                    )
                }
            }
        ),
        advanced = listOf<GroupRow>({ pos -> AppTitleCard(viewModel, pos) }),
        advancedSummary = stringResource(R.string.custom_app_title_section)
    )
}

@Composable
private fun AppTitleCard(viewModel: SettingsViewModel, position: GroupPosition) {
    val customAppTitle by viewModel.appearance.customAppTitle.collectAsState()
    SettingsPickerCard(
        icon = Icons.Default.TextFields,
        title = stringResource(R.string.custom_app_title_section),
        subtitle = stringResource(R.string.custom_app_title_info),
        groupPosition = position
    ) {
        OutlinedTextField(
            value = customAppTitle,
            onValueChange = { newValue ->
                if (newValue.length <= Constants.MAX_CUSTOM_APP_TITLE_LENGTH) {
                    viewModel.appearance.setCustomAppTitle(newValue)
                }
            },
            label = { Text(stringResource(R.string.custom_app_title_label)) },
            placeholder = { Text(stringResource(R.string.custom_app_title_placeholder)) },
            singleLine = true,
            supportingText = {
                Text(
                    text = stringResource(
                        R.string.custom_app_title_char_count,
                        customAppTitle.length,
                        Constants.MAX_CUSTOM_APP_TITLE_LENGTH
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (customAppTitle.length >= Constants.MAX_CUSTOM_APP_TITLE_LENGTH) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )
    }
}

/** Gruppe 2: Ansicht, Vorschaulänge; erweitert: Raster-Spalten, Kartenelemente. */
@Composable
private fun NoteListSection(viewModel: SettingsViewModel) {
    val displayMode by viewModel.appearance.displayMode.collectAsState()
    val notePreviewLength by viewModel.appearance.notePreviewLength.collectAsState()
    val showNoteTimestamp by viewModel.appearance.showNoteTimestamp.collectAsState()
    val showNoteTypeIcon by viewModel.appearance.showNoteTypeIcon.collectAsState()
    val hideCheckedInPreview by viewModel.appearance.hideCheckedInPreview.collectAsState()
    val isGrid = displayMode == "grid"

    SettingsGroup(
        title = stringResource(R.string.settings_section_note_list),
        rows = listOf<GroupRow>(
            { pos ->
                SettingsPickerCard(
                    icon = if (isGrid) Icons.Outlined.GridView else Icons.Default.ViewAgenda,
                    title = stringResource(R.string.display_mode_title),
                    subtitle = if (isGrid) stringResource(R.string.display_mode_info) else null,
                    groupPosition = pos
                ) {
                    DisplayModeSelector(currentMode = displayMode, onModeSelected = { viewModel.appearance.setDisplayMode(it) })
                }
            },
            { pos ->
                SettingsPickerCard(
                    icon = Icons.AutoMirrored.Filled.ShortText,
                    title = stringResource(R.string.note_preview_length_title),
                    subtitle = stringResource(R.string.note_preview_length_info),
                    groupPosition = pos
                ) {
                    NotePreviewLengthSelector(
                        currentLength = notePreviewLength,
                        onLengthSelected = { viewModel.appearance.setNotePreviewLength(it) }
                    )
                }
            }
        ),
        advanced = buildList {
            // 🆕 v2.1.0 (F46): Spaltensteuerung nur im Raster
            if (isGrid) add { pos -> GridColumnsCard(viewModel, pos) }
            // 🆕 Issue #100: Zeitstempel/Icon auf Notizkarten ausblendbar
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Schedule,
                    title = stringResource(R.string.note_card_show_timestamp_toggle),
                    subtitle = stringResource(R.string.note_card_show_timestamp_description),
                    checked = showNoteTimestamp,
                    onCheckedChange = { viewModel.appearance.setShowNoteTimestamp(it) },
                    groupPosition = pos
                )
            }
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.AutoMirrored.Filled.Notes,
                    title = stringResource(R.string.note_card_show_icon_toggle),
                    subtitle = stringResource(R.string.note_card_show_icon_description),
                    checked = showNoteTypeIcon,
                    onCheckedChange = { viewModel.appearance.setShowNoteTypeIcon(it) },
                    groupPosition = pos
                )
            }
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Checklist,
                    title = stringResource(R.string.note_card_hide_checked_toggle),
                    subtitle = stringResource(R.string.note_card_hide_checked_description),
                    checked = hideCheckedInPreview,
                    onCheckedChange = { viewModel.appearance.setHideCheckedInPreview(it) },
                    groupPosition = pos
                )
            }
            add { pos -> CardLinksCard(viewModel, pos) }
        },
        advancedSummary = listOfNotNull(
            if (isGrid) stringResource(R.string.grid_manual_columns_title) else null,
            stringResource(R.string.note_card_show_timestamp_toggle),
            stringResource(R.string.note_card_show_icon_toggle),
            stringResource(R.string.note_card_hide_checked_toggle),
            stringResource(R.string.note_card_links_clickable_toggle)
        ).joinToString()
    )
}

@Composable
private fun CardLinksCard(viewModel: SettingsViewModel, position: GroupPosition) {
    val cardLinksClickable by viewModel.appearance.cardLinksClickable.collectAsState()
    SettingsSwitchCard(
        icon = Icons.Default.Link,
        title = stringResource(R.string.note_card_links_clickable_toggle),
        subtitle = stringResource(R.string.note_card_links_clickable_description),
        checked = cardLinksClickable,
        onCheckedChange = { viewModel.appearance.setCardLinksClickable(it) },
        groupPosition = position
    )
}

@Composable
private fun GridColumnsCard(viewModel: SettingsViewModel, position: GroupPosition) {
    val gridAdaptiveScaling by viewModel.appearance.gridAdaptiveScaling.collectAsState()
    val gridManualColumns by viewModel.appearance.gridManualColumns.collectAsState()
    SettingsPickerCard(
        icon = Icons.Default.ViewColumn,
        title = stringResource(R.string.grid_scaling_title),
        subtitle = stringResource(R.string.grid_scaling_info),
        groupPosition = position
    ) {
        // Schalter ohne eigene Karte: er gehört zur Spaltensteuerung dieser Karte
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { viewModel.appearance.setGridAdaptiveScaling(!gridAdaptiveScaling) }
                .padding(start = 18.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.grid_adaptive_scaling_title), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(R.string.grid_adaptive_scaling_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(checked = gridAdaptiveScaling, onCheckedChange = { viewModel.appearance.setGridAdaptiveScaling(it) })
        }
        AnimatedVisibility(visible = !gridAdaptiveScaling) {
            GridColumnSelector(
                currentColumns = gridManualColumns,
                onColumnsSelected = { viewModel.appearance.setGridManualColumns(it) }
            )
        }
    }
}

/** Gruppe 3: Autospeichern, Formatierleiste, Notizfarbe; erweitert: Editor-Details und Bilder. */
@Composable
private fun EditorSection(viewModel: SettingsViewModel, defaultNoteColor: String?, onDefaultColorClick: () -> Unit) {
    val autosaveEnabled by viewModel.editor.autosaveEnabled.collectAsState()
    val formattingBarEnabled by viewModel.editor.formattingBarEnabled.collectAsState()

    SettingsGroup(
        title = stringResource(R.string.autosave_section),
        rows = listOf<GroupRow>(
            { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Save,
                    title = stringResource(R.string.autosave_toggle),
                    subtitle = stringResource(R.string.autosave_description),
                    checked = autosaveEnabled,
                    onCheckedChange = { viewModel.editor.setAutosaveEnabled(it) },
                    groupPosition = pos
                )
            },
            // #131 (E11)
            { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.TextFormat,
                    title = stringResource(R.string.editor_formatting_bar_toggle),
                    subtitle = stringResource(R.string.editor_formatting_bar_description),
                    checked = formattingBarEnabled,
                    onCheckedChange = { viewModel.editor.setFormattingBarEnabled(it) },
                    groupPosition = pos
                )
            },
            // 🆕 v2.11.0: Standard-Notizfarbe für neue Notizen
            { pos -> DefaultNoteColorRow(currentColor = defaultNoteColor, position = pos, onClick = onDefaultColorClick) }
        ),
        advanced = editorAdvancedRows(viewModel),
        // Gefragtestes zuerst: der Untertitel bricht nach zwei Zeilen ab
        advancedSummary = listOf(
            stringResource(R.string.word_counter_toggle),
            stringResource(R.string.settings_image_compression_title),
            stringResource(R.string.editor_default_preview_mode_toggle),
            stringResource(R.string.editor_checklist_read_mode_toggle),
            stringResource(R.string.editor_new_note_focus_content_toggle),
            stringResource(R.string.checklist_scroll_top_on_uncheck_toggle)
        ).joinToString(),
        footer = stringResource(R.string.autosave_info)
    )
}

/** Editor-Details hinter „Erweitert“, samt Bildern (beim Einfügen in den Editor wirksam). */
@Composable
private fun editorAdvancedRows(viewModel: SettingsViewModel): List<GroupRow> {
    val defaultStartInPreviewMode by viewModel.editor.defaultStartInPreviewMode.collectAsState()
    val checklistStartInReadMode by viewModel.editor.checklistStartInReadMode.collectAsState()
    val newNoteFocusContent by viewModel.editor.newNoteFocusContent.collectAsState()
    val checklistScrollTopOnUncheck by viewModel.editor.checklistScrollTopOnUncheck.collectAsState()
    // UI-Beta: nur das neue Blatt kann ohne Titelfeld, im alten Design bleibt der Schalter verborgen.
    val newDesign by viewModel.appearance.newDesign.collectAsState()
    val titleFieldEnabled by viewModel.editor.titleFieldEnabled.collectAsState()

    return buildList {
        add { pos ->
            SettingsSwitchCard(
                icon = Icons.Default.Visibility,
                title = stringResource(R.string.editor_default_preview_mode_toggle),
                subtitle = stringResource(R.string.editor_default_preview_mode_description),
                checked = defaultStartInPreviewMode,
                onCheckedChange = { viewModel.editor.setDefaultStartInPreviewMode(it) },
                groupPosition = pos
            )
        }
        if (newDesign) {
            add { pos ->
                SettingsSwitchCard(
                    icon = Icons.Default.Title,
                    title = stringResource(R.string.editor_title_field_toggle),
                    subtitle = stringResource(R.string.editor_title_field_description),
                    checked = titleFieldEnabled,
                    onCheckedChange = { viewModel.editor.setTitleFieldEnabled(it) },
                    groupPosition = pos
                )
            }
        }
        // 🆕 Issue #156
        add { pos ->
            SettingsSwitchCard(
                icon = Icons.Default.TouchApp,
                title = stringResource(R.string.editor_checklist_read_mode_toggle),
                subtitle = stringResource(R.string.editor_checklist_read_mode_description),
                checked = checklistStartInReadMode,
                onCheckedChange = { viewModel.editor.setChecklistStartInReadMode(it) },
                groupPosition = pos
            )
        }
        // 🆕 v2.11.0: Cursor-Start für neue Notizen
        add { pos ->
            SettingsSwitchCard(
                icon = Icons.Default.EditNote,
                title = stringResource(R.string.editor_new_note_focus_content_toggle),
                subtitle = stringResource(R.string.editor_new_note_focus_content_description),
                checked = newNoteFocusContent,
                onCheckedChange = { viewModel.editor.setNewNoteFocusContent(it) },
                groupPosition = pos
            )
        }
        // 🆕 Issue #112: Un-Check scrollt optional nicht mehr an den Listenanfang
        add { pos ->
            SettingsSwitchCard(
                icon = Icons.Default.Checklist,
                title = stringResource(R.string.checklist_scroll_top_on_uncheck_toggle),
                subtitle = stringResource(R.string.checklist_scroll_top_on_uncheck_description),
                checked = checklistScrollTopOnUncheck,
                onCheckedChange = { viewModel.editor.setChecklistScrollTopOnUncheck(it) },
                groupPosition = pos
            )
        }
        add { pos -> WordCounterCard(viewModel, pos) }
        add { pos -> ImageCompressionCard(viewModel, pos) }
        add { pos -> DefaultImageSizeCard(viewModel, pos) }
    }
}

/** 🆕 (#126-Nachgang): Wortzähler immer, nur im Lesemodus oder gar nicht. */
@Composable
private fun WordCounterCard(viewModel: SettingsViewModel, position: GroupPosition) {
    val wordCounterVisibility by viewModel.editor.wordCounterVisibility.collectAsState()
    SettingsPickerCard(
        icon = Icons.Default.Numbers,
        title = stringResource(R.string.word_counter_toggle),
        subtitle = stringResource(R.string.word_counter_description),
        groupPosition = position
    ) {
        SettingsRadioGroup(
            options = listOf(
                RadioOption(WordCounterVisibility.ALWAYS, stringResource(R.string.word_counter_always)),
                RadioOption(WordCounterVisibility.PREVIEW_ONLY, stringResource(R.string.word_counter_preview_only)),
                RadioOption(WordCounterVisibility.OFF, stringResource(R.string.word_counter_off))
            ),
            selectedValue = wordCounterVisibility,
            onValueSelected = { viewModel.editor.setWordCounterVisibility(it) }
        )
    }
}

/** Kompressionsmodus für Bild-Anhänge. */
@Composable
private fun ImageCompressionCard(viewModel: SettingsViewModel, position: GroupPosition) {
    val imageCompressionMode by viewModel.editor.imageCompressionMode.collectAsState()
    SettingsPickerCard(
        icon = Icons.Default.Image,
        title = stringResource(R.string.settings_image_compression_title),
        subtitle = stringResource(R.string.settings_image_compression_info),
        groupPosition = position
    ) {
        SettingsRadioGroup(
            options = listOf(
                RadioOption(
                    ImageCompressionMode.COMPRESSED,
                    stringResource(R.string.image_compression_mode_compressed),
                    stringResource(R.string.image_compression_mode_compressed_subtitle)
                ),
                RadioOption(
                    ImageCompressionMode.LOSSLESS,
                    stringResource(R.string.image_compression_mode_lossless),
                    stringResource(R.string.image_compression_mode_lossless_subtitle)
                ),
                RadioOption(
                    ImageCompressionMode.ORIGINAL,
                    stringResource(R.string.image_compression_mode_original),
                    stringResource(R.string.image_compression_mode_original_subtitle)
                )
            ),
            selectedValue = imageCompressionMode,
            onValueSelected = { viewModel.editor.setImageCompressionMode(it) }
        )
    }
}

// Gleiche Presets wie das Long-Press-Bildmenü (ImageActionsMenu.SIZE_PRESETS) — bewusst dupliziert
// statt geteilt, da dort private und UI-Kontext (Popup) ein anderer ist.
private val DEFAULT_IMAGE_SIZE_PRESETS = listOf(
    R.string.image_menu_size_small to 25,
    R.string.image_menu_size_medium to 50,
    R.string.image_menu_size_large to 75,
    R.string.image_menu_size_full to 100
)

@Composable
private fun DefaultImageSizeCard(viewModel: SettingsViewModel, position: GroupPosition) {
    val defaultImageSizePercent by viewModel.editor.defaultImageSizePercent.collectAsState()
    SettingsPickerCard(
        icon = Icons.Default.PhotoSizeSelectLarge,
        title = stringResource(R.string.settings_default_image_size_title),
        subtitle = stringResource(R.string.settings_default_image_size_info),
        groupPosition = position
    ) {
        SettingsSegmentedRow(
            options = DEFAULT_IMAGE_SIZE_PRESETS.map { it.second },
            selected = defaultImageSizePercent,
            onSelect = { viewModel.editor.setDefaultImageSizePercent(it) }
        ) { percent ->
            SegmentLabel(stringResource(DEFAULT_IMAGE_SIZE_PRESETS.first { it.second == percent }.first))
        }
    }
}

// 🆕 v2.11.0: DefaultNoteColorRow — Zeile mit aktueller Standard-Notizfarbe,
// öffnet den NoteColorPickerSheet (wiederverwendet aus ui/main/components).
@Composable
private fun DefaultNoteColorRow(currentColor: String?, position: GroupPosition, onClick: () -> Unit) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val swatchColor = if (currentColor != null) {
        NoteColorPalette.resolveContainer(currentColor, isDark)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    SettingsGroupCard(groupPosition = position, onClick = onClick) {
        EntryText(
            icon = Icons.Default.FormatColorFill,
            title = stringResource(R.string.settings_default_note_color_title),
            subtitle = if (currentColor != null) {
                stringResource(R.string.settings_default_note_color_subtitle)
            } else {
                stringResource(R.string.note_color_none)
            }
        )
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(swatchColor)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// DisplayModeSelector — FlowRow grid matching ThemeModeSelector / ColorThemeSelector
// Two items with preview icons (list lines vs grid squares).
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun DisplayModeSelector(currentMode: String, onModeSelected: (String) -> Unit) {
    SettingsSegmentedRow(options = listOf("list", "grid"), selected = currentMode, onSelect = onModeSelected) { mode ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (mode == "list") Icons.AutoMirrored.Outlined.List else Icons.Outlined.GridView,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            SegmentLabel(stringResource(if (mode == "list") R.string.display_mode_list else R.string.display_mode_grid))
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// GridColumnSelector + GridColumnChip — Schritt 7 (F46)
// Chip-Row for manual grid column count (1–5). Only shown when adaptive scaling
// is disabled. Visually consistent with DisplayModeChip.
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun GridColumnSelector(currentColumns: Int, onColumnsSelected: (Int) -> Unit) {
    SettingsSegmentedRow(
        options = (Constants.GRID_MIN_COLUMNS..Constants.GRID_MAX_COLUMNS).toList(),
        selected = currentColumns,
        onSelect = onColumnsSelected
    ) { count -> SegmentLabel("$count") }
}

// ─────────────────────────────────────────────────────────────────────────────
// ThemeModeSelector — FlowRow grid with selectable chips (matches ColorThemeSelector)
// 4 static items — FlowRow renders all at once without recycling overhead.
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun ThemeModeSelector(currentMode: ThemeMode, onModeSelected: (ThemeMode) -> Unit) {
    // S2: Zusatz in Klammern („System (follow device)“) wandert unter die Zeile, das Segment trägt nur den Namen.
    SettingsSegmentedRow(options = ThemeMode.entries, selected = currentMode, onSelect = onModeSelected) { mode ->
        SegmentLabel(splitParenthetical(stringResource(mode.displayNameResId)).first)
    }
    splitParenthetical(stringResource(currentMode.displayNameResId)).second
        ?.let { SettingsHint(text = it.replaceFirstChar { c -> c.uppercase() }, modifier = Modifier.padding(top = 0.dp)) }
}

// ─────────────────────────────────────────────────────────────────────────────
// ColorThemeSelector — FlowRow with color preview chips
// FlowRow (not LazyRow/LazyGrid): 7 static items — no recycling overhead,
// all chips visible at once without horizontal scrolling.
// ─────────────────────────────────────────────────────────────────────────────

// Regenbogen-Sweep wie im UI-Artifact: die Farben kommen erst vom Hintergrundbild.
private val DynamicSwatch = Brush.sweepGradient(
    listOf(
        ColorTheme.DEFAULT.previewColor,
        Color(0xFF1565C0),
        Color(0xFF2E7D32),
        Color(0xFFB45309),
        Color(0xFFC62828),
        ColorTheme.DEFAULT.previewColor
    )
)

@Composable
private fun ColorThemeSelector(currentTheme: ColorTheme, onThemeSelected: (ColorTheme) -> Unit) {
    val dynamicUnavailable = Build.VERSION.SDK_INT < Build.VERSION_CODES.S

    // S2: sieben Farbpunkte mit Namen statt Kacheln
    SettingsColorDots(
        options = ColorTheme.entries,
        selected = currentTheme,
        onSelect = onThemeSelected,
        color = { it.previewColor },
        name = { stringResource(it.displayNameResId) },
        enabled = { !(it == ColorTheme.DYNAMIC && dynamicUnavailable) },
        brush = { if (it == ColorTheme.DYNAMIC) DynamicSwatch else SolidColor(it.previewColor) }
    )

    if (dynamicUnavailable) {
        Text(
            text = stringResource(R.string.theme_color_dynamic_unavailable),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// NotePreviewLengthSelector + NotePreviewLengthChip — chip row for the note preview
// length preset (List + Grid). 4 static options: Compact / Standard / Long / Extra long.
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun NotePreviewLengthSelector(currentLength: NotePreviewLength, onLengthSelected: (NotePreviewLength) -> Unit) {
    SettingsSegmentedRow(options = NotePreviewLength.entries, selected = currentLength, onSelect = onLengthSelected) {
        SegmentLabel(stringResource(it.displayNameResId))
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// FontSizeSelector + FontSizeChip — chip row for text size preference
// 5 static options: System / Small / Normal / Large / Extra large.
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun FontSizeSelector(currentScale: FontSizeScale, onScaleSelected: (FontSizeScale) -> Unit) {
    // S2: „System“ als Wort, die festen Stufen als „Aa“ in ihrer Größe; der Name der Wahl steht darunter.
    SettingsSegmentedRow(options = FontSizeScale.entries, selected = currentScale, onSelect = onScaleSelected) { scale ->
        val multiplier = scale.multiplier
        if (multiplier == null) {
            SegmentLabel(stringResource(scale.displayNameResId))
        } else {
            val name = stringResource(scale.displayNameResId)
            Text(
                text = "Aa",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = MaterialTheme.typography.labelLarge.fontSize * multiplier
                ),
                maxLines = 1,
                // TalkBack liest sonst fünfmal „Aa“.
                modifier = Modifier.semantics { contentDescription = name }
            )
        }
    }
    // „System“ steht schon im Segment; die festen Stufen zeigen nur „Aa“, ihr Name steht darunter.
    if (currentScale.multiplier != null) SettingsHint(text = stringResource(currentScale.displayNameResId))
}
