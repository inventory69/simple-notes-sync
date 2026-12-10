package dev.dettmer.simplenotes.widget

import android.content.ComponentName
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.markdown.MarkdownEngine
import dev.dettmer.simplenotes.markdown.stripInlineFormatting
import dev.dettmer.simplenotes.models.Folder
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.ui.editor.ComposeNoteEditorActivity
import dev.dettmer.simplenotes.ui.main.ComposeMainActivity
import dev.dettmer.simplenotes.ui.main.components.checklistPreviewFooter
import dev.dettmer.simplenotes.ui.main.components.hideCheckedForPreview
import dev.dettmer.simplenotes.ui.main.components.sortChecklistItemsForPreview
import dev.dettmer.simplenotes.ui.theme.NoteColorPalette

/** Vorschauzeilen bzw. Checklisten-Einträge pro Karte — 1 bei aktivem „Nur Titel" (Discussion #110). */
internal const val NOTE_CARD_BODY_MAX_LINES = 4

private const val BG_FALLBACK_DAY_COLOR = 0xFFF5F5F5L
private const val BG_FALLBACK_NIGHT_COLOR = 0xFF1C1B1FL

private const val CARD_FALLBACK_DAY_COLOR = 0xFFE1E2ECL
private const val CARD_FALLBACK_NIGHT_COLOR = 0xFF45464FL

@Composable
private fun resolveWidgetBackgroundModifier(bgOpacity: Float): GlanceModifier {
    if (bgOpacity >= 1.0f) {
        return GlanceModifier.background(GlanceTheme.colors.widgetBackground)
    }

    val context = LocalContext.current
    val dayColor: Color
    val nightColor: Color

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dayColor = Color(context.getColor(android.R.color.system_accent1_100)).copy(alpha = bgOpacity)
        nightColor = Color(context.getColor(android.R.color.system_neutral1_800)).copy(alpha = bgOpacity)
    } else {
        dayColor = Color(BG_FALLBACK_DAY_COLOR.toInt()).copy(alpha = bgOpacity)
        nightColor = Color(BG_FALLBACK_NIGHT_COLOR.toInt()).copy(alpha = bgOpacity)
    }

    return GlanceModifier.background(ColorProvider(day = dayColor, night = nightColor))
}

// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongParameterList", "LongMethod") // 🆕 Issue #120: showTypeIcon neben bestehenden Widget-Optionen
@Composable
fun NotesListWidgetContent(
    notes: List<Note>,
    folders: List<Folder> = emptyList(),
    folderNoteCounts: Map<String, Int> = emptyMap(),
    bgOpacity: Float = 1.0f,
    cardBgOpacity: Float = 1.0f,
    fabExpanded: Boolean = false,
    hasPinnedNotes: Boolean = false,
    hideHeader: Boolean = false,
    hidePreview: Boolean = false,
    fontSizeScale: Float = 1.0f,
    showTypeIcon: Boolean = true,
    hideChecked: Boolean = false, // Issue #118
    newDesign: Boolean = false, // UI-Beta: gedämpfte Kartenfarben (U1)
    /**
     * Zeilenbudget für die ganze Liste, Ordner **und** Notizen zusammen (Issue #154). Eine Zeile
     * kostet rund 9 KB in der RemoteViews-Transaktion; wie viele davon hineinpassen, entscheidet
     * [WidgetPayloadBudget] anhand der Zahl der platzierten Widgets.
     */
    maxRows: Int = WidgetPayloadBudget.forWidgetCount(widgetCount = 3).listRows
) {
    val context = LocalContext.current
    val bgModifier = resolveWidgetBackgroundModifier(bgOpacity)

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(16.dp)
            .then(bgModifier)
    ) {
        Column(modifier = GlanceModifier.fillMaxSize()) {
            if (!hideHeader) {
                // 🆕 v2.16.0 (Issue #119): Kein Dauer-Zahnrad mehr in der Ecke — die
                // Einstellungen hängen jetzt im aufgeklappten FAB-Menü (siehe [CreateFab]).
                Text(
                    text = context.getString(R.string.notes_list_widget_name),
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = (16 * fontSizeScale).sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    ),
                    // ponytail: vertical padding ersetzt die Hoehe, die vorher der
                    // CircleIconButton (48dp) der Header-Row gegeben hat
                    modifier = GlanceModifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp)
                )
            }

            if (notes.isEmpty() && folders.isEmpty()) {
                EmptyNotesState(modifier = GlanceModifier.fillMaxWidth().defaultWeight(), fontSizeScale = fontSizeScale)
            } else {
                // Issue #154: ein Budget für die ganze Liste, nicht je Sorte. Ordner gehen vor,
                // Notizen füllen den Rest — sonst hängt die Transaktionsgröße an der Summe.
                val visibleFolders = folders.take(maxRows)
                val visibleNotes = notes.take(maxRows - visibleFolders.size)
                val pinned = visibleNotes.filter { it.isPinned == true }
                val others = visibleNotes.filter { it.isPinned != true }
                val showNotesHeader = others.isNotEmpty() && (pinned.isNotEmpty() || hasPinnedNotes)

                LazyColumn(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .defaultWeight()
                        .padding(horizontal = 8.dp)
                ) {
                    if (pinned.isNotEmpty()) {
                        item { SectionHeader(context.getString(R.string.notes_list_widget_section_pinned), fontSizeScale) }
                    }
                    items(pinned.size) { i ->
                        NoteCard(
                            note = pinned[i],
                            bgOpacity = cardBgOpacity,
                            fontSizeScale = fontSizeScale,
                            hidePreview = hidePreview,
                            showTypeIcon = showTypeIcon,
                            hideChecked = hideChecked,
                            newDesign = newDesign
                        )
                    }

                    if (visibleFolders.isNotEmpty()) {
                        item { SectionHeader(context.getString(R.string.notes_list_widget_section_folders), fontSizeScale) }
                    }
                    items(visibleFolders.size) { i ->
                        FolderCard(
                            folder = visibleFolders[i],
                            noteCount = folderNoteCounts[visibleFolders[i].name] ?: 0,
                            bgOpacity = cardBgOpacity,
                            fontSizeScale = fontSizeScale,
                            newDesign = newDesign
                        )
                    }

                    if (showNotesHeader) {
                        item { SectionHeader(context.getString(R.string.notes_list_widget_section_others), fontSizeScale) }
                    }
                    items(others.size) { i ->
                        NoteCard(
                            note = others[i],
                            bgOpacity = cardBgOpacity,
                            fontSizeScale = fontSizeScale,
                            hidePreview = hidePreview,
                            showTypeIcon = showTypeIcon,
                            hideChecked = hideChecked,
                            newDesign = newDesign
                        )
                    }

                    item { Spacer(GlanceModifier.height(72.dp)) }
                }
            }
        }

        if (fabExpanded) {
            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .clickable(actionRunCallback<ToggleFabExpandedAction>())
            ) {}
        }

        // Issue #167: Glance vergibt in Listeneinträgen dieselben View-IDs wie hier. Bis Android 14
        // hängen die Einträge ohne eigenen ID-Namensraum in der ListView, und beim Reapply eines
        // Updates trifft die Suche nach dieser Box zuerst die Kartenfläche des obersten Eintrags.
        // Deren padding(0.dp) in NoteCard/FolderCard setzt den Wert beim Neubinden zurück.
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(16.dp),
            contentAlignment = Alignment.BottomEnd
        ) {
            CreateFab(expanded = fabExpanded)
        }
    }
}

@Composable
private fun SectionHeader(title: String, fontSizeScale: Float = 1.0f) {
    Text(
        text = title,
        style = TextStyle(
            color = GlanceTheme.colors.onSurfaceVariant,
            fontSize = (11 * fontSizeScale).sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        ),
        modifier = GlanceModifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp)
    )
}

/** Kartenfläche wie in der App, gemischt wird mit der neutralen Kartenfarbe des Widgets. */
private fun GlanceModifier.cardBackground(hex: String?, opacity: Float, newDesign: Boolean): GlanceModifier {
    fun resolve(isDark: Boolean, neutral: Color) = NoteColorPalette
        .resolveCardContainer(hex, isDark, neutral, newDesign)
        .takeOrElse { neutral }
        .copy(alpha = opacity)
    return background(
        ColorProvider(
            day = resolve(isDark = false, neutral = Color(CARD_FALLBACK_DAY_COLOR.toInt())),
            night = resolve(isDark = true, neutral = Color(CARD_FALLBACK_NIGHT_COLOR.toInt()))
        )
    )
}

@Composable
private fun NoteCard(
    note: Note,
    bgOpacity: Float,
    fontSizeScale: Float = 1.0f,
    hidePreview: Boolean = false,
    showTypeIcon: Boolean = true,
    hideChecked: Boolean = false,
    newDesign: Boolean = false
) {
    val context = LocalContext.current

    Box(modifier = GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .cornerRadius(12.dp)
                .cardBackground(note.color, bgOpacity, newDesign)
                .padding(0.dp) // Issue #167: immer setzen, siehe Kommentar an der FAB-Box
                .clickable(
                    actionStartActivity(
                        ComponentName(context, ComposeNoteEditorActivity::class.java),
                        actionParametersOf(
                            ActionParameters.Key<String>(ComposeNoteEditorActivity.EXTRA_NOTE_ID) to note.id,
                            ActionParameters.Key<Boolean>(ComposeNoteEditorActivity.EXTRA_FROM_WIDGET) to true
                        )
                    )
                )
        ) {
            Column(modifier = GlanceModifier.fillMaxWidth().padding(10.dp)) {
                NoteCardTitle(note, fontSizeScale, hidePreview, showTypeIcon, hideChecked)
                if (!hidePreview) {
                    NoteCardBody(note = note, fontSizeScale = fontSizeScale, hideChecked = hideChecked)
                }
            }
        }
    }
}

@Composable
private fun FolderCard(
    folder: Folder,
    noteCount: Int,
    bgOpacity: Float,
    fontSizeScale: Float = 1.0f,
    newDesign: Boolean = false
) {
    val context = LocalContext.current

    Box(modifier = GlanceModifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .cornerRadius(12.dp)
                .cardBackground(folder.color, bgOpacity, newDesign)
                .padding(0.dp) // Issue #167: immer setzen, siehe Kommentar an der FAB-Box
                .clickable(
                    actionStartActivity(
                        ComponentName(context, ComposeMainActivity::class.java),
                        actionParametersOf(
                            ActionParameters.Key<String>(ComposeMainActivity.EXTRA_FOLDER) to folder.name
                        )
                    )
                )
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.Vertical.CenterVertically
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_folder),
                    contentDescription = null,
                    modifier = GlanceModifier.size(14.dp),
                    colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface)
                )
                Spacer(GlanceModifier.width(8.dp))
                Text(
                    text = folder.name,
                    style = TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = (13 * fontSizeScale).sp,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight()
                )
                Text(
                    text = "$noteCount",
                    style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = (12 * fontSizeScale).sp)
                )
            }
        }
    }
}

@Composable
private fun NoteTypeIcon(noteType: NoteType) {
    Image(
        provider = ImageProvider(
            if (noteType == NoteType.TEXT) R.drawable.ic_type_text else R.drawable.ic_type_checklist
        ),
        contentDescription = null,
        modifier = GlanceModifier.size(16.dp).padding(end = 4.dp),
        colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface)
    )
}

@Composable
private fun NoteCardTitle(
    note: Note,
    fontSizeScale: Float = 1.0f,
    hidePreview: Boolean = false,
    showTypeIcon: Boolean = true,
    hideChecked: Boolean = false
) {
    val context = LocalContext.current
    val hasTitle = note.title.isNotBlank()
    val isBlankNote = note.title.isBlank() &&
        when (note.noteType) {
            NoteType.TEXT -> note.content.isBlank()
            NoteType.CHECKLIST -> note.checklistItems.isNullOrEmpty()
        }

    when {
        hasTitle -> Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            // 🆕 Issue #120: Typ-Icon und Pin-Badge folgen der globalen Display-Setting —
            // spiegelt NoteCardTypeIcon(note, isPinned) in ui/main/components/NoteCard.kt.
            if (showTypeIcon) {
                NoteTypeIcon(note.noteType)
                if (note.isPinned == true) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_pin),
                        contentDescription = null,
                        modifier = GlanceModifier.size(12.dp).padding(end = 4.dp),
                        colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface)
                    )
                }
            }
            Text(
                text = note.title,
                style = TextStyle(
                    color = GlanceTheme.colors.onSurface,
                    fontSize = (13 * fontSizeScale).sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
        }
        isBlankNote -> Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            if (showTypeIcon) NoteTypeIcon(note.noteType)
            Text(
                text = context.getString(R.string.notes_list_widget_untitled),
                style = TextStyle(
                    color = GlanceTheme.colors.outline,
                    fontSize = (13 * fontSizeScale).sp
                ),
                maxLines = 1
            )
        }
        // 🆕 Discussion #110: bei „Nur Titel" ohne Titel trägt die erste Inhaltszeile den
        // Titel-Slot neben dem Icon (wie in der App) statt eine Zeile tiefer zu stehen.
        hidePreview -> Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.Vertical.CenterVertically
        ) {
            if (showTypeIcon) NoteTypeIcon(note.noteType)
            NoteCardBody(
                note = note,
                fontSizeScale = fontSizeScale,
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
                hideChecked = hideChecked
            )
        }
        showTypeIcon -> NoteTypeIcon(note.noteType)
    }
}

@Composable
private fun NoteCardBody(
    note: Note,
    fontSizeScale: Float = 1.0f,
    maxLines: Int = NOTE_CARD_BODY_MAX_LINES,
    modifier: GlanceModifier = GlanceModifier.fillMaxWidth(),
    hideChecked: Boolean = false
) {
    when (note.noteType) {
        NoteType.TEXT -> {
            if (note.content.isNotBlank()) {
                WidgetInlineText(
                    // Bilder einer Reihe nebeneinander statt untereinander (s. joinImageRows),
                    // Tabellen als ` · `-Klartext statt roher Pipes (s. flattenTableRows).
                    text = MarkdownEngine.joinImageRows(MarkdownEngine.flattenTableRows(note.content)),
                    fontSize = 12f * fontSizeScale,
                    maxLines = maxLines,
                    modifier = modifier
                )
            }
        }
        NoteType.CHECKLIST -> ChecklistCardPreview(note, fontSizeScale, maxLines, modifier, hideChecked)
    }
}

@Composable
private fun ChecklistCardPreview(
    note: Note,
    fontSizeScale: Float = 1.0f,
    maxItems: Int = NOTE_CARD_BODY_MAX_LINES,
    modifier: GlanceModifier = GlanceModifier.fillMaxWidth(),
    hideChecked: Boolean = false
) {
    val context = LocalContext.current
    // Issue #118: bei aktivem Schalter nur offene Einträge, die erledigten als „+N erledigt“
    val (sorted, hiddenChecked) = hideCheckedForPreview(
        sortChecklistItemsForPreview(note.checklistItems.orEmpty(), note.checklistSortOption),
        hideChecked
    )
    val visibleItems = sorted.take(maxItems)
    // ponytail: bei „Nur Titel" (maxItems == 1) auch die Fußzeile weglassen — sonst wäre die
    // Karte doch wieder zweizeilig. Ausnahme: alles erledigt, dann ist die Fußzeile die einzige Zeile.
    val footer = if (maxItems > 1 || visibleItems.isEmpty()) {
        checklistPreviewFooter(context.resources, sorted.size - visibleItems.size, hiddenChecked)
    } else {
        null
    }

    Column(modifier = modifier) {
        visibleItems.forEach { item ->
            // Issue #118: Textglyph statt farbigem ☑️-Emoji, erledigte Einträge gedimmt und durchgestrichen
            val prefix = if (item.isChecked) "☑" else "☐"
            Text(
                text = "$prefix ${stripInlineFormatting(item.text)}",
                // Unterpunkte: Einzug als Padding (etwa eine Glyphbreite), nicht als Leerzeichen, sonst
                // liefe die Durchstreichung erledigter Unterpunkte über den Einzug. Auch Ebene 0 bekommt
                // das Padding: der Launcher wendet ein Update auf die vorhandenen Views an, und eine Zeile
                // ohne Padding-Aktion behielte den Einzug des Unterpunkts, der vorher an ihrer Stelle stand.
                modifier = GlanceModifier.padding(start = (LIST_PREVIEW_INDENT_SP * fontSizeScale * item.indentationLevel).dp),
                style = TextStyle(
                    color = if (item.isChecked) GlanceTheme.colors.outline else GlanceTheme.colors.onSurface,
                    fontSize = (12 * fontSizeScale).sp,
                    textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None
                ),
                maxLines = 1
            )
        }
        if (footer != null) {
            Text(
                text = footer,
                style = TextStyle(
                    color = GlanceTheme.colors.outline,
                    fontSize = (12 * fontSizeScale).sp
                )
            )
        }
    }
}

@Composable
private fun CreateFab(expanded: Boolean) {
    val context = LocalContext.current
    if (expanded) {
        Column(
            horizontalAlignment = Alignment.Horizontal.End
        ) {
            // 🆕 v2.16.0 (Issue #119): Einstellungen, vorher das Zahnrad oben rechts.
            // Issue #167: nur das Zahnrad, der Text steht als contentDescription bereit.
            FabSubAction(
                iconRes = R.drawable.ic_settings,
                label = context.getString(R.string.notes_list_widget_config_title),
                onClick = actionRunCallback<OpenNotesListConfigAction>(),
                showLabel = false
            )
            Spacer(GlanceModifier.height(8.dp))
            FabSubAction(
                iconRes = R.drawable.ic_type_text,
                label = context.getString(R.string.fab_text_note),
                onClick = createNoteAction(NoteType.TEXT)
            )
            Spacer(GlanceModifier.height(8.dp))
            FabSubAction(
                iconRes = R.drawable.ic_type_checklist,
                label = context.getString(R.string.fab_checklist),
                onClick = createNoteAction(NoteType.CHECKLIST)
            )
            Spacer(GlanceModifier.height(8.dp))
            FabMainButton(
                iconRes = R.drawable.ic_fab_close,
                contentDescription = context.getString(R.string.fab_close)
            )
        }
    } else {
        FabMainButton(
            iconRes = R.drawable.ic_fab_add,
            contentDescription = context.getString(R.string.fab_new_note)
        )
    }
}

@Composable
private fun FabMainButton(iconRes: Int, contentDescription: String) {
    Box(
        modifier = GlanceModifier
            .size(48.dp)
            .cornerRadius(24.dp)
            .background(GlanceTheme.colors.primaryContainer)
            .padding(4.dp)
            .clickable(actionRunCallback<ToggleFabExpandedAction>()),
        contentAlignment = Alignment.Center
    ) {
        Image(
            provider = ImageProvider(iconRes),
            contentDescription = contentDescription,
            modifier = GlanceModifier.size(24.dp),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer)
        )
    }
}

private fun createNoteAction(noteType: NoteType): Action = actionRunCallback<CreateNoteAndCollapseAction>(
    actionParametersOf(CreateNoteAndCollapseAction.KEY_NOTE_TYPE to noteType.name)
)

@Composable
private fun FabSubAction(iconRes: Int, label: String, onClick: Action, showLabel: Boolean = true) {
    Row(
        modifier = GlanceModifier
            .cornerRadius(24.dp)
            .background(GlanceTheme.colors.primaryContainer)
            .padding(horizontal = if (showLabel) 12.dp else 10.dp, vertical = 10.dp)
            .clickable(onClick),
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Image(
            provider = ImageProvider(iconRes),
            contentDescription = if (showLabel) null else label,
            modifier = GlanceModifier.size(18.dp),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onPrimaryContainer)
        )
        if (showLabel) {
            Spacer(GlanceModifier.width(8.dp))
            Text(
                text = label,
                style = TextStyle(
                    color = GlanceTheme.colors.onPrimaryContainer,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            )
        }
    }
}

@Composable
private fun EmptyNotesState(modifier: GlanceModifier = GlanceModifier, fontSizeScale: Float = 1.0f) {
    val context = LocalContext.current

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.Horizontal.CenterHorizontally,
        verticalAlignment = Alignment.Vertical.CenterVertically
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_note),
            contentDescription = null,
            modifier = GlanceModifier.size(32.dp),
            colorFilter = ColorFilter.tint(GlanceTheme.colors.outline)
        )
        Spacer(GlanceModifier.height(8.dp))
        Text(
            text = context.getString(R.string.notes_list_widget_empty),
            style = TextStyle(
                color = GlanceTheme.colors.outline,
                fontSize = (13 * fontSizeScale).sp
            )
        )
    }
}

/** Einzug je Ebene in der Checklisten-Vorschau, gleich der Schriftgröße (eine Geviertbreite). */
private const val LIST_PREVIEW_INDENT_SP = 12
