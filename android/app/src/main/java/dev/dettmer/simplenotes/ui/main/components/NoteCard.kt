package dev.dettmer.simplenotes.ui.main.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.markdown.noteCardMarkdownPreview
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.ui.theme.Dimensions
import dev.dettmer.simplenotes.ui.theme.LocalNewDesign
import dev.dettmer.simplenotes.ui.theme.NoteColorPalette
import dev.dettmer.simplenotes.ui.theme.NotePreviewLength
import dev.dettmer.simplenotes.utils.toReadableTime

/** Größe des Sync-Icons, wenn es (ohne Zeitstempel) inline ans Ende des Vorschautexts rutscht. */
private val CORNER_SYNC_ICON_SIZE = 16.dp

/**
 * Note card - v1.5.0 with Multi-Select Support
 *
 * ULTRA SIMPLE + SELECTION:
 * - NO remember() anywhere
 * - Direct MaterialTheme access
 * - Selection indicator via border + checkbox overlay
 * - Long-press starts selection mode
 * - Tap in selection mode toggles selection
 */
// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongParameterList", "LongMethod") // 🆕 Issue #100: zwei weitere Display-Toggles neben bestehendem State
@Composable
fun NoteCard(
    note: Note,
    showSyncStatus: Boolean,
    modifier: Modifier = Modifier,
    isSelected: Boolean = false,
    isSelectionMode: Boolean = false,
    timestampTicker: Long = 0L,
    previewLength: NotePreviewLength = NotePreviewLength.STANDARD,
    showTimestamp: Boolean = true,
    showTypeIcon: Boolean = true,
    hideCheckedInPreview: Boolean = false, // 🆕 Issue #118
    showFolderLabel: Boolean = false, // 🆕 v2.16.0 (#141): nur während der ordnerübergreifenden Suche
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val folderLabel = note.folderName.takeIf { showFolderLabel } // null im Root und außerhalb der Suche

    // ⏱️ Reading timestampTicker triggers recomposition only for visible cards
    @Suppress("UNUSED_VARIABLE")
    val ticker = timestampTicker

    // 🆕 Issue #100: Ohne Zeitstempel entfällt die Footer-Row — das Sync-Icon rutscht stattdessen
    // inline ans Ende des Vorschautexts (siehe NoteCardPreviewContent/-IconLeadingPreview).
    val syncIconVisible = cardSyncIconVisible(showSyncStatus, note.syncStatus)
    val showCornerSyncIcon = !showTimestamp && syncIconVisible

    // v2.5.0: Resolve note colour, fall back to theme default
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val newDesign = LocalNewDesign.current
    val leadingTypeIcon = showTypeIcon && !newDesign
    val noteContainerColor = NoteColorPalette
        .resolveCardContainer(note.color, isDark, MaterialTheme.colorScheme.surfaceContainerHigh, newDesign) // U1
        .takeOrElse { MaterialTheme.colorScheme.surfaceContainerHigh }

    Card(
        modifier = modifier
            .fillMaxWidth()
            // 🎨 v1.7.0: Externes Padding entfernt - Grid/Liste steuert Abstände
            .then(
                if (isSelected) {
                    Modifier.border(
                        width = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(16.dp)
                    )
                } else {
                    Modifier
                }
            )
            .pointerInput(note.id, isSelectionMode) {
                detectTapGestures(
                    onTap = { onClick() },
                    onLongPress = { onLongClick() }
                )
            },
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
            } else {
                noteContainerColor
            }
        )
    ) {
        Box {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                // Title — 🆕 v2.11.0: bei leerem Titel komplett weglassen (kein "Untitled"-Platzhalter);
                // die erste Preview-Zeile rückt dann in den Titel-Slot nach, der Rest
                // erscheint darunter über die volle Kartenbreite (wie beim Titel-Fall)
                if (note.title.isNotBlank()) {
                    // Header row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // UI-Beta (U2): kein Typ-Kreis vor dem Titel, der Pin sitzt rechts oben.
                        if (leadingTypeIcon) {
                            NoteCardTypeIcon(note = note, isPinned = note.isPinned == true)
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        Text(
                            text = note.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        NewDesignPinMark(isPinned = note.isPinned == true)
                        // 🆕 Discussion #110: ohne Vorschauzeilen hat das Sync-Icon keinen Text
                        // mehr zum Anhängen — es rückt neben den Titel statt zu verschwinden.
                        if (showCornerSyncIcon && previewLength.listLines == 0) {
                            Spacer(modifier = Modifier.width(8.dp))
                            NoteCardSyncIcon(note = note, modifier = Modifier.size(CORNER_SYNC_ICON_SIZE))
                        }
                    }

                    // ponytail: 0 Zeilen = NotePreviewLength.TITLE_ONLY
                    if (previewLength.listLines > 0) {
                        Spacer(modifier = Modifier.height(8.dp))
                        NoteCardPreviewContent(
                            note = note,
                            maxLines = previewLength.listLines,
                            itemMaxLines = previewLength.itemMaxLines,
                            showSyncIcon = showCornerSyncIcon,
                            hideChecked = hideCheckedInPreview
                        )
                    }
                } else {
                    NoteCardIconLeadingPreview(
                        note = note,
                        isPinned = note.isPinned == true,
                        maxLines = previewLength.listLines,
                        showTypeIcon = leadingTypeIcon,
                        showSyncIcon = showCornerSyncIcon,
                        hideChecked = hideCheckedInPreview
                    )
                }

                NoteCardMeta(
                    note = note,
                    folderLabel = folderLabel,
                    showTimestamp = showTimestamp,
                    showSyncStatus = syncIconVisible,
                    showTypeIcon = showTypeIcon // Entscheidung 7: im neuen Design Typ klein in der Fußzeile
                )
            }

            // Selection indicator checkbox (top-right)
            androidx.compose.animation.AnimatedVisibility(
                visible = isSelectionMode,
                enter = fadeIn() + scaleIn(),
                exit = fadeOut() + scaleOut(),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            }
                        )
                        .border(
                            width = 2.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outline
                            },
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = stringResource(R.string.selection_count, 1),
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Fußzeile der Karte: Ordner-Label (nur während der Suche) und Zeitstempel-Row.
 *
 * Ausgelagert, weil beide Blöcke zusammen `NoteCard` über die Cyclomatic-Complexity-Schwelle
 * gehoben haben — die Alternative wäre ein weiteres `@Suppress` gewesen, und die Liste davon
 * soll kürzer werden, nicht länger (TECH_DEBT_ROADMAP.md §4).
 */
@Composable
private fun NoteCardMeta(
    note: Note,
    folderLabel: String?,
    showTimestamp: Boolean,
    showSyncStatus: Boolean,
    showTypeIcon: Boolean = false
) {
    val context = LocalContext.current

    // 🆕 v2.16.0 (#141): eigene Zeile statt in die Footer-Row gehängt — die Footer-Row gibt es
    // ohne Zeitstempel gar nicht (Issue #100), das Label muss aber auch dann sichtbar sein.
    if (folderLabel != null) {
        Spacer(modifier = Modifier.height(8.dp))
        NoteCardFolderLabel(folderName = folderLabel, iconSize = 14.dp)
    }

    // 🆕 Issue #100: Ohne Zeitstempel entfällt die Footer-Row komplett — das Sync-Icon hängt
    // stattdessen inline am Ende der letzten Vorschauzeile (siehe NoteCardPreviewContent).
    // Neues Design: das Typ-Symbol steht in der Fußzeile, die es dafür auch ohne Zeitstempel gibt.
    val footerTypeIcon = showTypeIcon && LocalNewDesign.current
    if (showTimestamp || footerTypeIcon) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (footerTypeIcon) {
                NoteTypeMark(note.noteType, tint = MaterialTheme.colorScheme.outline, size = 14.dp)
            }
            if (showTimestamp) {
                Text(
                    text = note.cardTimestamp(LocalCardOptions.current).toReadableTime(context),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.weight(1f)
                )

                if (showSyncStatus) {
                    NoteCardSyncIcon(note = note, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/**
 * Kartenoptionen aus der Übersicht: Links in der Vorschau antippbar (Einstellung) und Erstellungs-
 * statt Bearbeitungsdatum, wenn nach „Erstellt“ sortiert wird. Als Local statt als Parameter, damit
 * sie nicht durch NotesPane, NotesList und NotesStaggeredGrid gereicht werden müssen.
 */
@Immutable
internal data class CardOptions(val linksClickable: Boolean = true, val showCreatedAt: Boolean = false)

internal val LocalCardOptions = staticCompositionLocalOf { CardOptions() }

/** Datum in der Fußzeile: das, wonach die Liste sortiert ist. */
internal fun Note.cardTimestamp(options: CardOptions): Long = if (options.showCreatedAt) createdAt else editedAt

/** UI-Beta: die Wolke oben meldet den Gesamtstand, auf der Karte steht nur noch, was abweicht. */
@Composable
internal fun cardSyncIconVisible(showSyncStatus: Boolean, status: SyncStatus): Boolean =
    showSyncStatus && !(LocalNewDesign.current && status == SyncStatus.SYNCED)

/** Entscheidung 7: „Show note icon“ zeigt im neuen Design den Typ klein in der Fußzeile (Liste und Raster). */
@Composable
internal fun NoteTypeMark(type: NoteType, tint: Color, size: Dp) {
    Icon(
        imageVector = if (type == NoteType.TEXT) Icons.Outlined.Description else Icons.AutoMirrored.Outlined.List,
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .padding(end = 4.dp)
            .size(size)
    )
}

/**
 * 🆕 v2.16.0 (#141): Ordnername auf der Karte. Wird nur während einer Suche gezeigt — die läuft
 * über alle Ordner, und ohne diese Zeile stünde ein Treffer ohne jede Herkunft in der Liste.
 * Außerhalb der Suche wäre sie redundant: dort zeigt jede Ansicht ohnehin genau einen Ordner.
 *
 * Geteilt mit [NoteCardGrid] — deshalb `internal` statt `private`.
 */
@Composable
internal fun NoteCardFolderLabel(
    folderName: String,
    iconSize: Dp,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.Folder,
            contentDescription = stringResource(R.string.note_card_in_folder),
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(iconSize)
        )
        Spacer(modifier = Modifier.width(Dimensions.SpacingSmall))
        Text(
            text = folderName,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Sync-Status-Icon, gemeinsam genutzt von der Footer-Row und dem TrailingIconText ohne Zeitstempel.
 *
 * `showDescription = false` beim Inline-Einsatz im TrailingIconText: die echte, lokalisierte
 * Beschreibung würde dort als eigener Screenreader-Knoten direkt hinter dem Vorschautext gelesen
 * (kein mergeDescendants) — ohne Einordnung klingt das wie Notizinhalt statt App-Status.
 */
@Composable
private fun NoteCardSyncIcon(note: Note, modifier: Modifier = Modifier, showDescription: Boolean = true) {
    Icon(
        imageVector = syncStatusIcon(note.syncStatus),
        contentDescription = if (showDescription) syncStatusDescription(note.syncStatus) else null,
        tint = syncStatusTint(note.syncStatus),
        modifier = modifier
    )
}

/** Typ-Icon (+ optionaler Pin), gemeinsam genutzt vom Titel- und vom Icon-Leading-Preview-Fall. */
@Composable
private fun NoteCardTypeIcon(note: Note, isPinned: Boolean) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (note.noteType == NoteType.TEXT) {
                Icons.Outlined.Description
            } else {
                Icons.AutoMirrored.Outlined.List
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(16.dp)
        )
    }

    if (isPinned) {
        Icon(
            imageVector = Icons.Filled.PushPin,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(start = 6.dp)
                .size(14.dp)
        )
    }
}

@Composable
private fun NoteCardPreviewContent(
    note: Note,
    maxLines: Int,
    itemMaxLines: Int,
    showSyncIcon: Boolean,
    hideChecked: Boolean,
    modifier: Modifier = Modifier
) {
    val cornerSyncIcon: (@Composable () -> Unit)? = if (showSyncIcon) {
        { NoteCardSyncIcon(note = note, modifier = Modifier.size(CORNER_SYNC_ICON_SIZE), showDescription = false) }
    } else {
        null
    }
    if (note.noteType == NoteType.TEXT) {
        TrailingIconText(
            text = noteCardMarkdownPreview(note.content, LocalCardOptions.current.linksClickable),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = maxLines,
            iconSize = CORNER_SYNC_ICON_SIZE,
            icon = cornerSyncIcon,
            modifier = modifier
        )
    } else {
        ChecklistItemsPreview(
            items = note.checklistItems.orEmpty(),
            sortOptionName = note.checklistSortOption,
            maxItems = maxLines,
            style = MaterialTheme.typography.bodyMedium,
            itemMaxLines = itemMaxLines,
            hideChecked = hideChecked,
            modifier = modifier,
            trailingIcon = cornerSyncIcon,
            trailingIconSize = CORNER_SYNC_ICON_SIZE
        )
    }
}

/**
 * Preview-Text als AnnotatedString, unabhängig vom NoteType — Grundlage, um die erste Zeile
 * in den Titel-Slot zu heben und den Rest separat darunter anzuzeigen. AnnotatedString statt
 * String, damit die Markdown-Formatierung aus noteCardMarkdownPreview beim Splitten erhalten
 * bleibt (subSequence bewahrt Spans, ein reiner String-Split würde sie verlieren).
 */
@Composable
private fun notePreviewFullText(note: Note, hideChecked: Boolean): AnnotatedString {
    return if (note.noteType == NoteType.TEXT) {
        noteCardMarkdownPreview(note.content, LocalCardOptions.current.linksClickable)
    } else {
        val items = note.checklistItems.orEmpty()
        val checkedColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = CHECKED_ITEM_ALPHA)
        val res = LocalResources.current
        remember(items, note.checklistSortOption, checkedColor, hideChecked, res) {
            generateChecklistPreview(items, note.checklistSortOption, checkedColor, hideChecked, res)
        }
    }
}

/** Trennt an der ersten Zeile, Formatierung bleibt dank subSequence erhalten. */
private fun AnnotatedString.splitFirstLine(): Pair<AnnotatedString, AnnotatedString> {
    val newlineIndex = text.indexOf('\n')
    return if (newlineIndex == -1) {
        this to AnnotatedString("")
    } else {
        subSequence(0, newlineIndex) to subSequence(newlineIndex + 1, length)
    }
}

/**
 * Bei leerem Titel: erste Preview-Zeile im Titel-Slot neben dem Icon (einzeilig, wie zuvor
 * der Titel), der Rest der Preview folgt unverändert als eigener Block über die volle
 * Kartenbreite — dieselbe Row/Spacer-Mechanik wie im Titel-Fall, keine Sonderlogik nötig.
 */
@Composable
private fun NoteCardIconLeadingPreview(
    note: Note,
    isPinned: Boolean,
    maxLines: Int,
    showTypeIcon: Boolean,
    showSyncIcon: Boolean,
    hideChecked: Boolean
) {
    val (firstLine, remainingLines) = notePreviewFullText(note, hideChecked).splitFirstLine()
    // ponytail: maxLines <= 1 = TITLE_ONLY (bzw. kein Platz mehr) — nur die Titel-Slot-Zeile bleibt
    val hasRemainingLines = remainingLines.isNotBlank() && maxLines > 1
    val cornerSyncIcon: (@Composable () -> Unit)? = if (showSyncIcon) {
        { NoteCardSyncIcon(note = note, modifier = Modifier.size(CORNER_SYNC_ICON_SIZE), showDescription = false) }
    } else {
        null
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showTypeIcon) {
            NoteCardTypeIcon(note = note, isPinned = isPinned)
            Spacer(modifier = Modifier.width(12.dp))
        }
        // Icon hängt an dieser Zeile nur, wenn sie auch die letzte sichtbare ist
        TrailingIconText(
            text = firstLine,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            iconSize = CORNER_SYNC_ICON_SIZE,
            icon = if (hasRemainingLines) null else cornerSyncIcon,
            modifier = Modifier.weight(1f)
        )
        NewDesignPinMark(isPinned = isPinned)
    }

    if (hasRemainingLines) {
        Spacer(modifier = Modifier.height(8.dp))
        TrailingIconText(
            text = remainingLines,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = maxLines - 1,
            iconSize = CORNER_SYNC_ICON_SIZE,
            icon = cornerSyncIcon
        )
    }
}

/** UI-Beta (U2): Pin rechts oben neben dem Titel statt neben dem Typ-Kreis. */
@Composable
internal fun NewDesignPinMark(isPinned: Boolean) {
    if (!isPinned || !LocalNewDesign.current) return
    Icon(
        imageVector = Icons.Filled.PushPin,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(start = 4.dp)
            .size(14.dp)
    )
}
