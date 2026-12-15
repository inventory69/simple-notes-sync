package dev.dettmer.simplenotes.widget

import android.content.Context
import androidx.compose.runtime.remember
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.provideContent
import androidx.glance.currentState
import androidx.glance.state.PreferencesGlanceStateDefinition
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteFilter
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SortDirection
import dev.dettmer.simplenotes.models.SortOption
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.ui.main.components.isHideCheckedInPreview
import dev.dettmer.simplenotes.ui.theme.ThemePreferences
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_APPLY_OPACITY_TO_CARDS
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_BACKGROUND_OPACITY
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_FAB_EXPANDED
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_FONT_SIZE_SCALE
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_HIDE_FOLDERS
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_HIDE_HEADER
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_HIDE_PINNED
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_HIDE_PREVIEW
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_LAST_UPDATED
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_NOTE_FILTER
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_SELECTED_FOLDER
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_SORT_DIRECTION
import dev.dettmer.simplenotes.widget.NotesListWidgetState.KEY_SORT_OPTION
import kotlinx.coroutines.runBlocking

class NotesListWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition = PreferencesGlanceStateDefinition

    // Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
    @Suppress("CyclomaticComplexMethod")
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Vor provideContent: die Zahl der platzierten Widgets steht nur im Suspend-Kontext fest.
        val maxRows = WidgetPayloadBudget.forCurrentWidgets(context).listRows

        provideContent {
            val prefs = currentState<Preferences>()
            // 🔧 Daten hier statt in provideGlance laden — update() rekomponiert nur diese Lambda,
            // außerhalb geladene Notizen blieben für die ganze Session eingefroren (siehe NoteWidget).
            // remember(lastUpdated): nur neu lesen, wenn WidgetUpdateHelper den Zeitstempel gebumpt
            // hat — nicht bei jedem FAB-Toggle. NotesStorage bewusst hier instanziiert: der 2s-TTL-
            // Cache ist instanzgebunden, eine frische Instanz liest garantiert von Platte.
            val lastUpdated = prefs[KEY_LAST_UPDATED] ?: 0L
            val (allNotes, folders, folderNoteCounts) = remember(lastUpdated) {
                runBlocking {
                    // 🆕 v2.9.0 (Trash): getrashte Notizen nie im Widget anzeigen.
                    // Text bis maxLines der Karte, Checklisten-Vorschau je eine Zeile
                    val notes = NotesStorage(context).loadActiveNotes().map {
                        it.clippedForWidget(
                            contentChars = NOTE_CARD_BODY_MAX_LINES * WidgetPayloadBudget.PREVIEW_LINE_CHARS,
                            itemChars = WidgetPayloadBudget.PREVIEW_LINE_CHARS
                        )
                    }
                    val loadedFolders = FolderStore(context).loadFolders(notes)
                    Triple(
                        notes,
                        loadedFolders,
                        loadedFolders.associate { f -> f.name to notes.count { it.folderName == f.name } }
                    )
                }
            }
            val sortOption = SortOption.fromPrefsValue(prefs[KEY_SORT_OPTION] ?: SortOption.UPDATED_AT.prefsValue)
            val sortDir = SortDirection.fromPrefsValue(prefs[KEY_SORT_DIRECTION] ?: SortDirection.DESCENDING.prefsValue)
            val noteFilter = NoteFilter.fromPrefsValue(prefs[KEY_NOTE_FILTER] ?: NoteFilter.ALL.prefsValue)
            val bgOpacity = prefs[KEY_BACKGROUND_OPACITY] ?: 1.0f
            val applyOpacityToCards = prefs[KEY_APPLY_OPACITY_TO_CARDS] ?: false
            val cardOpacity = if (applyOpacityToCards) bgOpacity else 1.0f
            val fabExpanded = prefs[KEY_FAB_EXPANDED] ?: false
            val hideHeader = prefs[KEY_HIDE_HEADER] ?: false
            val hidePinned = prefs[KEY_HIDE_PINNED] ?: false
            val hideFolders = prefs[KEY_HIDE_FOLDERS] ?: false
            val hidePreview = prefs[KEY_HIDE_PREVIEW] ?: false
            val selectedFolder = prefs[KEY_SELECTED_FOLDER]?.takeIf { it.isNotEmpty() }
            val fontSizeScale = prefs[KEY_FONT_SIZE_SCALE] ?: 1.0f
            // 🆕 Issue #120: globale Display-Setting (Constants.KEY_SHOW_NOTE_TYPE_ICON) statt
            // eigenem Widget-Config-Eintrag — kein remember nötig, provideContent läuft bei
            // jedem update() neu, WidgetUpdateHelper.refreshAllNotesListWidgets triggert das.
            val appPrefs = context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)
            val showTypeIcon = appPrefs
                .getBoolean(Constants.KEY_SHOW_NOTE_TYPE_ICON, Constants.DEFAULT_SHOW_NOTE_TYPE_ICON)
            val newDesign = ThemePreferences.isNewDesign(appPrefs)
            // Issue #118: aus demselben Grund hier oben gelesen
            val hideChecked = context.isHideCheckedInPreview()

            val sourceNotes = if (selectedFolder != null) {
                allNotes.filter { it.folderName == selectedFolder }
            } else {
                allNotes.filter { it.folderName == null }
            }
            val hasPinnedNotes = sourceNotes.any { it.isPinned == true }
            val filteredByPinned = if (hidePinned) sourceNotes.filter { it.isPinned != true } else sourceNotes
            val notes = applyFilterAndSort(filteredByPinned, noteFilter, sortOption, sortDir)
            val foldersToShow = if (selectedFolder != null || hideFolders) emptyList() else folders

            GlanceTheme {
                NotesListWidgetContent(
                    notes = notes,
                    folders = foldersToShow,
                    folderNoteCounts = folderNoteCounts,
                    bgOpacity = bgOpacity,
                    cardBgOpacity = cardOpacity,
                    fabExpanded = fabExpanded,
                    hasPinnedNotes = hasPinnedNotes,
                    hideHeader = hideHeader,
                    hidePreview = hidePreview,
                    fontSizeScale = fontSizeScale,
                    showTypeIcon = showTypeIcon,
                    hideChecked = hideChecked,
                    newDesign = newDesign,
                    maxRows = maxRows
                )
            }
        }
    }
}

fun applyFilterAndSort(
    notes: List<Note>,
    filter: NoteFilter,
    sortOption: SortOption,
    sortDirection: SortDirection
): List<Note> {
    val filtered = when (filter) {
        NoteFilter.ALL -> notes
        NoteFilter.TEXT_ONLY -> notes.filter { it.noteType == NoteType.TEXT }
        NoteFilter.CHECKLIST_ONLY -> notes.filter { it.noteType == NoteType.CHECKLIST }
    }

    // SortOption.COLOR is skipped — no color palette reference in widget; falls back to UPDATED_AT.
    val comparator: Comparator<Note> = when (sortOption) {
        SortOption.UPDATED_AT, SortOption.COLOR -> compareBy { it.editedAt }
        SortOption.CREATED_AT -> compareBy { it.createdAt }
        SortOption.TITLE -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        SortOption.NOTE_TYPE -> compareBy<Note> { it.noteType.ordinal }.thenByDescending { it.editedAt }
    }

    val sorted = when (sortDirection) {
        SortDirection.ASCENDING -> filtered.sortedWith(comparator)
        SortDirection.DESCENDING -> filtered.sortedWith(comparator.reversed())
    }

    val result = sorted.filter { it.isPinned == true } + sorted.filter { it.isPinned != true }

    // Gedeckelt wird erst beim Rendern — der `maxRows`-Parameter von [NotesListWidgetContent]
    // teilt das Budget zwischen Ordnern und Notizen auf (Issue #154).
    return result
}
