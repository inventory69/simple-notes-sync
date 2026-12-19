package dev.dettmer.simplenotes.widget

import android.content.ComponentName
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.CheckBox
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.components.CircleIconButton
import androidx.glance.appwidget.components.TitleBar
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
import androidx.glance.text.Text
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.markdown.stripInlineFormatting
import dev.dettmer.simplenotes.models.ChecklistNesting
import dev.dettmer.simplenotes.models.ChecklistSortOption
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.ui.editor.ComposeNoteEditorActivity
import dev.dettmer.simplenotes.ui.main.components.checklistPreviewFooter
import dev.dettmer.simplenotes.ui.main.components.hideCheckedForPreview
import dev.dettmer.simplenotes.ui.main.components.sortChecklistItemsForPreview
import dev.dettmer.simplenotes.utils.Logger

private const val TAG = "NoteWidgetContent"

/**
 * 🆕 v1.8.0: Glance Composable Content für das Notiz-Widget
 *
 * Unterstützt fünf responsive Größenklassen (breit + schmal),
 * NoteType-Icons, permanenten Options-Button, und einstellbare Opacity.
 */

// ── Size Classification ──

private val WIDGET_HEIGHT_SMALL_THRESHOLD = 110.dp
private val WIDGET_HEIGHT_SCROLL_THRESHOLD = 150.dp // 🆕 v1.8.1: Scrollbare Ansicht
private val WIDGET_SIZE_MEDIUM_THRESHOLD = 250.dp

private fun DpSize.toSizeClass(): WidgetSizeClass = when {
    height < WIDGET_HEIGHT_SMALL_THRESHOLD -> WidgetSizeClass.SMALL

    // 🆕 v1.8.1: Neue ScrollView-Schwelle bei 150dp Höhe
    width < WIDGET_SIZE_MEDIUM_THRESHOLD && height < WIDGET_HEIGHT_SCROLL_THRESHOLD -> WidgetSizeClass.NARROW_MED
    width < WIDGET_SIZE_MEDIUM_THRESHOLD && height < WIDGET_SIZE_MEDIUM_THRESHOLD -> WidgetSizeClass.NARROW_SCROLL
    width < WIDGET_SIZE_MEDIUM_THRESHOLD -> WidgetSizeClass.NARROW_TALL

    height < WIDGET_HEIGHT_SCROLL_THRESHOLD -> WidgetSizeClass.WIDE_MED
    height < WIDGET_SIZE_MEDIUM_THRESHOLD -> WidgetSizeClass.WIDE_SCROLL
    else -> WidgetSizeClass.WIDE_TALL
}

/**
 * 🆕 v1.8.1 (IMPL_04): Separator zwischen erledigten und unerledigten Items im Widget.
 * Glance-kompatible Version von CheckedItemsSeparator.
 */
@Composable
private fun WidgetCheckedItemsSeparator(checkedCount: Int, fontSizeScale: Float = 1.0f) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "── $checkedCount ✔ ──",
            style = TextStyle(
                color = GlanceTheme.colors.outline,
                fontSize = (11 * fontSizeScale).sp
            )
        )
    }
}

// ── Background Color Helpers ──

// 🆕 v1.9.0 (F01): Fallback-Farben für Geräte ohne Dynamic Color (vor Android 12)
private const val BG_FALLBACK_DAY_COLOR = 0xFFF5F5F5L // Helles Material-Surface
private const val BG_FALLBACK_NIGHT_COLOR = 0xFF1C1B1FL // Dunkles Material-Surface

/**
 * 🆕 v1.9.0 (F01): Löst die Monet/Dynamic-Color widgetBackground auf und wendet
 * die konfigurierte Opacity an. Dadurch bleibt der Material-You-Tint bei jeder
 * Transparenzstufe erhalten — anstatt auf ein hartkodiertes Neutral zurückzufallen.
 *
 * Strategie: Da GlanceTheme.colors.widgetBackground keinen raw Color-Wert exponiert,
 * lesen wir die System-Dynamic-Color-Tokens direkt via Context.
 */
@Composable
private fun resolveWidgetBackgroundModifier(bgOpacity: Float): GlanceModifier {
    if (bgOpacity >= 1.0f) {
        // Volle Deckkraft → Standard-GlanceTheme-Hintergrund (keine Berechnung nötig)
        return GlanceModifier.background(GlanceTheme.colors.widgetBackground)
    }

    val context = LocalContext.current
    val dayColor: Color
    val nightColor: Color

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // Android 12+: echte Dynamic Color Tokens (gleiche die Glance intern nutzt)
        dayColor = Color(context.getColor(android.R.color.system_accent1_100)).copy(alpha = bgOpacity)
        nightColor = Color(context.getColor(android.R.color.system_neutral1_800)).copy(alpha = bgOpacity)
    } else {
        // Vor Android 12: Fallback auf Material-Standardwerte mit Alpha
        dayColor = Color(BG_FALLBACK_DAY_COLOR.toInt()).copy(alpha = bgOpacity)
        nightColor = Color(BG_FALLBACK_NIGHT_COLOR.toInt()).copy(alpha = bgOpacity)
    }

    return GlanceModifier.background(ColorProvider(day = dayColor, night = nightColor))
}

/**
 * Quick-Edit-Overlay öffnen (zwei Einstiegspunkte: "+" auf Checklisten, Tap auf eine Textnotiz).
 */
private fun quickEditAction(context: Context, noteId: String): Action =
    actionStartActivity(
        ComponentName(context, WidgetQuickEditActivity::class.java),
        actionParametersOf(
            ActionParameters.Key<String>(WidgetQuickEditActivity.EXTRA_NOTE_ID) to noteId
        )
    )

// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("CyclomaticComplexMethod", "LongMethod")
@Composable
fun NoteWidgetContent(
    note: Note?,
    isLocked: Boolean,
    showOptions: Boolean,
    bgOpacity: Float,
    fontSizeScale: Float = 1.0f,
    glanceId: GlanceId,
    hideChecked: Boolean = false // Issue #118, nur die kompakte Ansicht
) {
    val size = LocalSize.current
    val context = LocalContext.current
    val sizeClass = size.toSizeClass()

    if (note == null) {
        EmptyWidgetContent(bgOpacity, fontSizeScale)
        return
    }

    // 🆕 v1.9.0 (F01): Translucenter Hintergrund mit Monet-Tint bei beliebiger Opacity
    val bgModifier = resolveWidgetBackgroundModifier(bgOpacity)

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(16.dp)
            .then(bgModifier)
    ) {
        Column(modifier = GlanceModifier.fillMaxSize()) {
            // 🆕 v1.8.0 (IMPL_025): Offizielle TitleBar mit CircleIconButton (48dp Hit Area)
            TitleBar(
                startIcon = ImageProvider(
                    when {
                        isLocked -> R.drawable.ic_lock
                        note.noteType == NoteType.CHECKLIST -> R.drawable.ic_widget_checklist
                        else -> R.drawable.ic_note
                    }
                ),
                title = note.title.ifEmpty { "Untitled" },
                iconColor = GlanceTheme.colors.onSurface,
                textColor = GlanceTheme.colors.onSurface,
                actions = {
                    // Checkliste: Item direkt vom Homescreen anlegen (RemoteViews kennt kein
                    // EditText — deshalb über das Quick-Edit-Overlay, s. WidgetQuickEditActivity).
                    if (note.noteType == NoteType.CHECKLIST && !isLocked) {
                        CircleIconButton(
                            imageProvider = ImageProvider(R.drawable.ic_fab_add),
                            contentDescription = context.getString(R.string.widget_quick_edit_add_item_title),
                            backgroundColor = null,
                            contentColor = GlanceTheme.colors.onSurface,
                            onClick = quickEditAction(context, note.id)
                        )
                    }
                    CircleIconButton(
                        imageProvider = ImageProvider(R.drawable.ic_more_vert),
                        contentDescription = "Options",
                        backgroundColor = null, // Transparent → nur Icon + 48x48dp Hit Area
                        contentColor = GlanceTheme.colors.onSurface,
                        onClick = actionRunCallback<ShowOptionsAction>(
                            actionParametersOf(
                                NoteWidgetActionKeys.KEY_GLANCE_ID to glanceId.toString()
                            )
                        )
                    )
                }
            )

            // Optionsleiste (ein-/ausblendbar)
            // 🆕 v1.9.0 (F02): bgOpacity weitergeben für farblich passende Leiste
            if (showOptions) {
                OptionsBar(
                    isLocked = isLocked,
                    noteId = note.id,
                    glanceId = glanceId
                )
            }

            // Content-Bereich — Click öffnet Quick-Edit/Editor (unlocked) oder Options (locked)
            val contentAction = if (!isLocked) {
                if (note.noteType == NoteType.TEXT) {
                    // Text direkt über dem Homescreen ändern. Der volle Editor bleibt
                    // über "Open in App" in der Optionsleiste erreichbar.
                    quickEditAction(context, note.id)
                } else {
                    actionStartActivity(
                        ComponentName(context, ComposeNoteEditorActivity::class.java),
                        actionParametersOf(
                            ActionParameters.Key<String>(ComposeNoteEditorActivity.EXTRA_NOTE_ID) to note.id,
                            ActionParameters.Key<Boolean>(ComposeNoteEditorActivity.EXTRA_FROM_WIDGET) to true
                        )
                    )
                }
            } else {
                actionRunCallback<ShowOptionsAction>(
                    actionParametersOf(
                        NoteWidgetActionKeys.KEY_GLANCE_ID to glanceId.toString()
                    )
                )
            }

            // Der Klick am Box hier greift nur auf der freien Fläche unter dem Inhalt: sobald
            // Glance eine LazyColumn rendert, wird daraus eine ListView, die Taps schluckt,
            // bevor der Box-onClick feuert. Die Textzeilen bekommen die Aktion deshalb
            // zusätzlich einzeln (onItemClick, s. WidgetMarkdownView).
            val contentClickModifier = GlanceModifier
                .fillMaxSize()
                .clickable(onClick = contentAction)

            // Content — abhängig von SizeClass
            when (sizeClass) {
                WidgetSizeClass.SMALL -> {
                    // Nur TitleBar, leerer Body als Click-Target
                    Box(modifier = contentClickModifier) {}
                }

                // 🆕 v1.8.2: Text-Notizen scrollbar auch in NARROW_MED (2x1 Widgets)
                WidgetSizeClass.NARROW_MED -> {
                    when (note.noteType) {
                        NoteType.TEXT -> Box(modifier = contentClickModifier) {
                            WidgetMarkdownView(note.content, fontSizeScale, onItemClick = contentAction)
                        }
                        NoteType.CHECKLIST -> Box(modifier = contentClickModifier) {
                            ChecklistCompactView(
                                note = note,
                                maxItems = 2,
                                isLocked = isLocked,
                                glanceId = glanceId,
                                fontSizeScale = fontSizeScale,
                                hideChecked = hideChecked
                            )
                        }
                    }
                }

                // 🆕 v1.8.1 (IMPL_09): Scrollbare Größe (150dp+ Höhe)
                WidgetSizeClass.NARROW_SCROLL,
                WidgetSizeClass.NARROW_TALL -> {
                    when (note.noteType) {
                        NoteType.TEXT -> Box(modifier = contentClickModifier) {
                            WidgetMarkdownView(note.content, fontSizeScale, onItemClick = contentAction)
                        }
                        NoteType.CHECKLIST -> {
                            // 🆕 v1.8.1: Locked: Click -> Options | Unlocked: kein Click -> Scroll frei
                            val checklistBoxModifier = if (isLocked) {
                                contentClickModifier
                            } else {
                                GlanceModifier.fillMaxSize()
                            }
                            Box(modifier = checklistBoxModifier) {
                                ChecklistFullView(
                                    note = note,
                                    isLocked = isLocked,
                                    glanceId = glanceId,
                                    fontSizeScale = fontSizeScale
                                )
                            }
                        }
                    }
                }

                // 🆕 v1.8.2: Text-Notizen scrollbar auch in WIDE_MED
                WidgetSizeClass.WIDE_MED -> {
                    when (note.noteType) {
                        NoteType.TEXT -> Box(modifier = contentClickModifier) {
                            WidgetMarkdownView(note.content, fontSizeScale, onItemClick = contentAction)
                        }
                        NoteType.CHECKLIST -> Box(modifier = contentClickModifier) {
                            ChecklistCompactView(
                                note = note,
                                maxItems = 3,
                                isLocked = isLocked,
                                glanceId = glanceId,
                                fontSizeScale = fontSizeScale,
                                hideChecked = hideChecked
                            )
                        }
                    }
                }

                // 🆕 v1.8.1 (IMPL_09): Scrollbare Größe (150dp+ Höhe)
                WidgetSizeClass.WIDE_SCROLL,
                WidgetSizeClass.WIDE_TALL -> {
                    when (note.noteType) {
                        NoteType.TEXT -> Box(modifier = contentClickModifier) {
                            WidgetMarkdownView(note.content, fontSizeScale, onItemClick = contentAction)
                        }
                        NoteType.CHECKLIST -> {
                            // 🆕 v1.8.1: Locked: Click -> Options | Unlocked: kein Click -> Scroll frei
                            val checklistBoxModifier = if (isLocked) {
                                contentClickModifier
                            } else {
                                GlanceModifier.fillMaxSize()
                            }
                            Box(modifier = checklistBoxModifier) {
                                ChecklistFullView(
                                    note = note,
                                    isLocked = isLocked,
                                    glanceId = glanceId,
                                    fontSizeScale = fontSizeScale
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Optionsleiste — Lock/Unlock + Refresh + Open in App
 * 🆕 v1.9.0 (F02): Kein eigener Hintergrund, nahtlos in Widget-Surface integriert.
 */
@Composable
private fun OptionsBar(isLocked: Boolean, noteId: String, glanceId: GlanceId) {
    val context = LocalContext.current

    Row(
        // 🆕 v1.9.0 (F02): Kein eigener Hintergrund — nahtlos im Widget integriert
        modifier = GlanceModifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.End,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Lock/Unlock Toggle
        Image(
            provider = ImageProvider(
                if (isLocked) R.drawable.ic_lock_open else R.drawable.ic_lock
            ),
            contentDescription = if (isLocked) "Unlock" else "Lock",
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface),
            modifier = GlanceModifier
                .size(36.dp)
                .padding(6.dp)
                .clickable(
                    onClick = actionRunCallback<ToggleLockAction>(
                        actionParametersOf(
                            NoteWidgetActionKeys.KEY_GLANCE_ID to glanceId.toString()
                        )
                    )
                )
        )

        Spacer(modifier = GlanceModifier.width(4.dp))

        // Refresh
        Image(
            provider = ImageProvider(R.drawable.ic_refresh),
            contentDescription = "Refresh",
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface),
            modifier = GlanceModifier
                .size(36.dp)
                .padding(6.dp)
                .clickable(
                    onClick = actionRunCallback<RefreshAction>(
                        actionParametersOf(
                            NoteWidgetActionKeys.KEY_GLANCE_ID to glanceId.toString()
                        )
                    )
                )
        )

        Spacer(modifier = GlanceModifier.width(4.dp))

        // Settings (Reconfigure)
        Image(
            provider = ImageProvider(R.drawable.ic_settings),
            contentDescription = "Settings",
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface),
            modifier = GlanceModifier
                .size(36.dp)
                .padding(6.dp)
                .clickable(
                    onClick = actionRunCallback<OpenConfigAction>(
                        actionParametersOf(
                            NoteWidgetActionKeys.KEY_GLANCE_ID to glanceId.toString()
                        )
                    )
                )
        )

        Spacer(modifier = GlanceModifier.width(4.dp))

        // Open in App
        Image(
            provider = ImageProvider(R.drawable.ic_open_in_new),
            contentDescription = "Open",
            colorFilter = ColorFilter.tint(GlanceTheme.colors.onSurface),
            modifier = GlanceModifier
                .size(36.dp)
                .padding(6.dp)
                .clickable(
                    onClick = actionStartActivity(
                        ComponentName(context, ComposeNoteEditorActivity::class.java),
                        actionParametersOf(
                            ActionParameters.Key<String>(ComposeNoteEditorActivity.EXTRA_NOTE_ID) to noteId,
                            ActionParameters.Key<Boolean>(ComposeNoteEditorActivity.EXTRA_FROM_WIDGET) to true
                        )
                    )
                )
        )
    }
}

// ── Checklist Views ──

/**
 * Kompakte Checklist-Ansicht für MEDIUM-Größen.
 * Zeigt maxItems interaktive Checkboxen + Zusammenfassung.
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("CyclomaticComplexMethod", "LongMethod")
@Composable
private fun ChecklistCompactView(
    note: Note,
    maxItems: Int,
    isLocked: Boolean,
    glanceId: GlanceId,
    fontSizeScale: Float = 1.0f,
    hideChecked: Boolean = false
) {
    val context = LocalContext.current
    // 🆕 v1.8.1 (IMPL_04): Sortierung aus Editor übernehmen
    // Issue #118: bei aktivem Schalter nur offene Einträge (dann gibt es auch keinen Separator)
    val (items, hiddenChecked) = note.checklistItems?.let { rawItems ->
        hideCheckedForPreview(sortChecklistItemsForPreview(rawItems, note.checklistSortOption), hideChecked)
    } ?: return

    // 🆕 v1.8.1 (IMPL_04): Separator-Logik
    // Unterpunkte: Trenner nach den offenen Gruppen, abgehakte Unterpunkte offener Oberpunkte stehen darüber
    val uncheckedCount = ChecklistNesting.openRowCount(items)
    val checkedCount = items.count { it.isChecked }
    val sortOption = try {
        note.checklistSortOption?.let { ChecklistSortOption.valueOf(it) }
    } catch (e: IllegalArgumentException) {
        Logger.d(TAG, "Unknown checklistSortOption '${note.checklistSortOption}': ${e.message}")
        null
    }
        ?: ChecklistSortOption.MANUAL

    val showSeparator = (
        sortOption == ChecklistSortOption.MANUAL ||
            sortOption == ChecklistSortOption.UNCHECKED_FIRST ||
            sortOption == ChecklistSortOption.UNCHECKED_FIRST_ALPHABETICAL
        ) &&
        uncheckedCount > 0 &&
        uncheckedCount < items.size

    val visibleItems = items.take(maxItems)
    val remainingCount = items.size - visibleItems.size

    // 🆕 v1.8.2 (IMPL_08): Konsistente Randabstände
    Column(modifier = GlanceModifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp)) {
        var separatorShown = false
        visibleItems.forEach { item ->
            // 🆕 v1.8.1: Separator vor dem ersten checked Item anzeigen
            if (showSeparator && !separatorShown && item.isChecked && item.indentationLevel == 0) {
                WidgetCheckedItemsSeparator(checkedCount = items.size - uncheckedCount, fontSizeScale = fontSizeScale)
                separatorShown = true
            }

            if (isLocked) {
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp) // 🆕 v1.8.2 (IMPL_08): 2dp → 4dp
                        .widgetIndent(item.indentationLevel),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        // Issue #118: Textglyph statt farbigem ☑️-Emoji, erledigt gedimmt wie der Text
                        text = if (item.isChecked) "☑" else "☐",
                        style = TextStyle(
                            color = if (item.isChecked) GlanceTheme.colors.outline else GlanceTheme.colors.onSurface,
                            fontSize = (14 * fontSizeScale).sp
                        )
                    )
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    WidgetInlineText(
                        text = item.text,
                        fontSize = 14f * fontSizeScale,
                        maxLines = 2,
                        dimmed = item.isChecked,
                        addStrikethrough = item.isChecked,
                        modifier = GlanceModifier.defaultWeight()
                    )
                }
            } else {
                CheckBox(
                    checked = item.isChecked,
                    onCheckedChange = actionRunCallback<ToggleChecklistItemAction>(
                        actionParametersOf(
                            NoteWidgetActionKeys.KEY_NOTE_ID to note.id,
                            NoteWidgetActionKeys.KEY_ITEM_ID to item.id,
                            NoteWidgetActionKeys.KEY_GLANCE_ID to glanceId.toString()
                        )
                    ),
                    text = stripInlineFormatting(item.text),
                    // 🆕 v1.9.0 (F03): Strikethrough + dimmed color for completed items
                    style = TextStyle(
                        color = if (item.isChecked) {
                            GlanceTheme.colors.outline
                        } else {
                            GlanceTheme.colors.onSurface
                        },
                        fontSize = (13 * fontSizeScale).sp,
                        textDecoration = if (item.isChecked) {
                            TextDecoration.LineThrough
                        } else {
                            TextDecoration.None
                        }
                    ),
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp) // 🆕 v1.8.2 (IMPL_08): 1dp → 3dp
                        .widgetIndent(item.indentationLevel)
                )
            }
        }

        // Tap auf die Fußzeile öffnet wie die übrige Fläche den Editor, dort lässt sich zurücksetzen
        val footer = when {
            hiddenChecked > 0 -> checklistPreviewFooter(context.resources, remainingCount, hiddenChecked)
            remainingCount > 0 ->
                "${context.getString(R.string.checklist_items_more, remainingCount)} · ✔ $checkedCount/${items.size}"
            else -> null
        }
        if (footer != null) {
            Text(
                text = footer,
                style = TextStyle(
                    color = GlanceTheme.colors.outline,
                    fontSize = (12 * fontSizeScale).sp
                ),
                modifier = GlanceModifier.padding(top = 2.dp, start = 4.dp)
            )
        }
    }
}

/**
 * Vollständige Checklist-Ansicht für LARGE-Größen.
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("CyclomaticComplexMethod", "LongMethod")
@Composable
private fun ChecklistFullView(note: Note, isLocked: Boolean, glanceId: GlanceId, fontSizeScale: Float = 1.0f) {
    // Zeilenbudget aus [WidgetPayloadBudget]: eine interaktive Checkbox-Zeile kostet rund 4,6 KB
    // in der RemoteViews-Transaktion (Issue #154).
    val maxItems = LocalWidgetItemCaps.current.checklistItems
    // 🆕 v1.8.1 (IMPL_04): Sortierung aus Editor übernehmen
    val sorted = note.checklistItems?.let { sortChecklistItemsForPreview(it, note.checklistSortOption) } ?: return
    val items = if (sorted.size > maxItems) {
        Logger.d(TAG, "Truncating checklist from ${sorted.size} to $maxItems items")
        sorted.take(maxItems)
    } else {
        sorted
    }

    // 🆕 v1.8.1 (IMPL_04): Separator-Logik
    // Unterpunkte: Trenner nach den offenen Gruppen (Position im abgeschnittenen Ausschnitt)
    val uncheckedCount = ChecklistNesting.openRowCount(items)
    // Separator-Label zählt alle Zeilen unter dem Trenner, auch die hinter dem Zeilenbudget abgeschnittenen
    val checkedCount = sorted.size - ChecklistNesting.openRowCount(sorted)
    val sortOption = try {
        note.checklistSortOption?.let { ChecklistSortOption.valueOf(it) }
    } catch (e: IllegalArgumentException) {
        Logger.d(TAG, "Unknown checklistSortOption '${note.checklistSortOption}': ${e.message}")
        null
    }
        ?: ChecklistSortOption.MANUAL

    val showSeparator = (
        sortOption == ChecklistSortOption.MANUAL ||
            sortOption == ChecklistSortOption.UNCHECKED_FIRST ||
            sortOption == ChecklistSortOption.UNCHECKED_FIRST_ALPHABETICAL
        ) &&
        uncheckedCount > 0 &&
        uncheckedCount < items.size

    // 🆕 v1.8.1: Berechne die Gesamtanzahl der Elemente inklusive Separator
    val totalItems = items.size + if (showSeparator) 1 else 0

    // 🆕 v1.8.2 (IMPL_08): Konsistente Randabstände
    LazyColumn(
        modifier = GlanceModifier
            .fillMaxSize()
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp)
    ) {
        items(totalItems) { index ->
            // 🆕 v1.8.1: Separator an Position uncheckedCount einfügen
            if (showSeparator && index == uncheckedCount) {
                WidgetCheckedItemsSeparator(checkedCount = checkedCount, fontSizeScale = fontSizeScale)
                return@items
            }

            // Tatsächlichen Item-Index berechnen (nach Separator um 1 verschoben)
            val itemIndex = if (showSeparator && index > uncheckedCount) index - 1 else index
            val item = items.getOrNull(itemIndex) ?: return@items

            if (isLocked) {
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp) // 🆕 v1.8.2 (IMPL_12): 2dp → 4dp
                        .widgetIndent(item.indentationLevel),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        // Issue #118: Textglyph statt farbigem ☑️-Emoji, erledigt gedimmt wie der Text
                        text = if (item.isChecked) "☑" else "☐",
                        style = TextStyle(
                            color = if (item.isChecked) GlanceTheme.colors.outline else GlanceTheme.colors.onSurface,
                            fontSize = (16 * fontSizeScale).sp
                        )
                    )
                    Spacer(modifier = GlanceModifier.width(8.dp))
                    WidgetInlineText(
                        text = item.text,
                        fontSize = 14f * fontSizeScale,
                        maxLines = 2,
                        dimmed = item.isChecked,
                        addStrikethrough = item.isChecked,
                        modifier = GlanceModifier.defaultWeight()
                    )
                }
            } else {
                CheckBox(
                    checked = item.isChecked,
                    onCheckedChange = actionRunCallback<ToggleChecklistItemAction>(
                        actionParametersOf(
                            NoteWidgetActionKeys.KEY_NOTE_ID to note.id,
                            NoteWidgetActionKeys.KEY_ITEM_ID to item.id,
                            NoteWidgetActionKeys.KEY_GLANCE_ID to glanceId.toString()
                        )
                    ),
                    text = stripInlineFormatting(item.text),
                    // 🆕 v1.9.0 (F03): Strikethrough + dimmed color for completed items
                    style = TextStyle(
                        color = if (item.isChecked) {
                            GlanceTheme.colors.outline
                        } else {
                            GlanceTheme.colors.onSurface
                        },
                        fontSize = (14 * fontSizeScale).sp,
                        textDecoration = if (item.isChecked) {
                            TextDecoration.LineThrough
                        } else {
                            TextDecoration.None
                        }
                    ),
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp) // 🆕 v1.8.2 (IMPL_12): 1dp → 3dp
                        .widgetIndent(item.indentationLevel)
                )
            }
        }
    }
}

/**
 * Unterpunkte: Einzug je Ebene. Nur bei Ebene > 0 ein zusätzliches Modifier-Glied, damit flache
 * Listen keine Bytes im Binder-Budget kosten (Issue #154).
 *
 * Nur hinter einem anderen `padding(...)` verwenden: Glance fasst alle Paddings zu einer Aktion
 * zusammen, Ebene 0 schickt dann `start = 0` mit. Ohne Grund-Padding fehlte bei Ebene 0 jede
 * Padding-Aktion, und eine wiederverwendete Zeile behielte den Einzug ihres Vorgängers.
 */
internal fun GlanceModifier.widgetIndent(level: Int): GlanceModifier =
    if (level > 0) padding(start = (WIDGET_INDENT_DP * level).dp) else this

private const val WIDGET_INDENT_DP = 20

// ── Empty State ──

@Composable
private fun EmptyWidgetContent(bgOpacity: Float, fontSizeScale: Float = 1.0f) {
    // 🆕 v1.9.0 (F01): Translucenter Hintergrund mit Monet-Tint bei beliebiger Opacity
    val bgModifier = resolveWidgetBackgroundModifier(bgOpacity)
    val context = LocalContext.current

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(16.dp)
            .then(bgModifier)
            .padding(16.dp)
            .clickable(
                onClick = actionRunCallback<OpenConfigAction>()
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.Horizontal.CenterHorizontally) {
            Text(
                text = context.getString(R.string.widget_note_not_found),
                style = TextStyle(
                    color = GlanceTheme.colors.outline,
                    fontSize = (14 * fontSizeScale).sp
                )
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = context.getString(R.string.widget_tap_to_reconfigure),
                style = TextStyle(
                    color = GlanceTheme.colors.outline,
                    fontSize = (12 * fontSizeScale).sp
                )
            )
        }
    }
}
