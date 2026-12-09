package dev.dettmer.simplenotes.ui.settings.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R

private val GROUP_OUTER_RADIUS = 18.dp
private val GROUP_INNER_RADIUS = 4.dp
private val ROW_PADDING = PaddingValues(start = 18.dp, end = 14.dp, top = 12.dp, bottom = 12.dp)
private const val DISABLED_ALPHA = 0.38f
private const val SUMMARY_MAX_LINES = 2

/**
 * Clickable Settings entry with icon, title, subtitle and optional status
 * v1.5.0: Jetpack Compose Settings Redesign
 * S1: Einträge einer Gruppe stehen als eine Karte untereinander, getrennt durch eine Linie in
 * Hintergrundfarbe; Symbole ohne Kreis in Akzentfarbe.
 * [external] = öffnet den Browser: OpenInNew statt Pfeil (Pfeil heißt Navigation in der App).
 */
@Composable
fun SettingsCard(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    statusText: String? = null,
    statusColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    groupPosition: GroupPosition = GroupPosition.SINGLE,
    external: Boolean = false,
    onClick: () -> Unit
) {
    SettingsGroupCard(groupPosition = groupPosition, modifier = modifier, onClick = onClick) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )

        Spacer(modifier = Modifier.width(18.dp))

        // Content
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.withoutLeadingEmoji(),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Text(
                    text = subtitle.withoutLeadingEmoji(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (statusText != null) {
                Text(
                    text = statusText.withoutLeadingEmoji(),
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor
                )
            }
        }

        if (external) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        } else {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Eine Karte innerhalb einer Einstellungsgruppe: Ecken und Fugen nach [groupPosition] wie im
 * Hauptmenü. [onClick] null = nicht anklickbar; [enabled] false = anklickbar gemeldet, aber gesperrt
 * (TalkBack sagt „deaktiviert“).
 */
@Composable
fun SettingsGroupCard(
    groupPosition: GroupPosition,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ROW_PADDING,
    content: @Composable RowScope.() -> Unit
) {
    val outerTop = groupPosition == GroupPosition.SINGLE || groupPosition == GroupPosition.FIRST
    val outerBottom = groupPosition == GroupPosition.SINGLE || groupPosition == GroupPosition.LAST
    // Ecken und Fugen gleiten, wenn sich die Lage ändert (Zeile kommt dazu, „Erweitert“ klappt zu),
    // statt für einen Frame eckig stehen zu bleiben
    val top by animateDpAsState(if (outerTop) GROUP_OUTER_RADIUS else GROUP_INNER_RADIUS, label = "groupTop")
    val bottom by animateDpAsState(if (outerBottom) GROUP_OUTER_RADIUS else GROUP_INNER_RADIUS, label = "groupBottom")
    val gapTop by animateDpAsState(if (outerTop) 4.dp else 2.dp, label = "groupGapTop")
    val gapBottom by animateDpAsState(if (outerBottom) 4.dp else 0.dp, label = "groupGapBottom")
    val shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
    Card(
        modifier = modifier
            .fillMaxWidth()
            // 2 dp Fuge in Hintergrundfarbe = Trennlinie innerhalb der Gruppe
            .padding(start = 16.dp, end = 16.dp, top = gapTop, bottom = gapBottom)
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}

/** Lage des [index]-ten von [size] Einträgen einer Gruppe. */
fun positionOf(index: Int, size: Int) = when {
    size == 1 -> GroupPosition.SINGLE
    index == 0 -> GroupPosition.FIRST
    index == size - 1 -> GroupPosition.LAST
    else -> GroupPosition.MIDDLE
}

/** Zeile einer [SettingsGroup]; bekommt ihre Lage in der Gruppe, weil Zeilen bedingt erscheinen. */
typealias GroupRow = @Composable (GroupPosition) -> Unit

/**
 * Gruppe im Stil des Hauptmenüs: Name außen, Zeilen als verbundene Karten, [footer] als Hinweis darunter.
 * [advanced] steht hinter einer Zeile „Erweitert“ (zugeklappt mit [advancedSummary] als Untertitel), die
 * auf- und wieder zuklappt. Beim nächsten Öffnen des Screens ist sie wieder zu.
 */
@Composable
fun SettingsGroup(
    title: String?,
    rows: List<GroupRow>,
    advanced: List<GroupRow> = emptyList(),
    advancedSummary: String? = null,
    footer: String? = null
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val collapsedCount = rows.size + if (advanced.isEmpty()) 0 else 1
    val expandedCount = collapsedCount + advanced.size
    // „Erweitert“ wird beim Zuklappen sofort wieder letzte Zeile; ihre Ecken runden sich, während die
    // Zeilen darunter einfahren. Die einfahrenden Zeilen behalten ihre Lage, bis sie weg sind.
    val total = if (expanded) expandedCount else collapsedCount

    if (title != null) GroupHeader(title)
    rows.forEachIndexed { index, row -> row(positionOf(index, total)) }
    if (advanced.isEmpty()) {
        footer?.let { SettingsHint(text = it, modifier = Modifier.padding(start = 18.dp)) }
        return
    }
    SettingsGroupCard(groupPosition = positionOf(rows.size, total), onClick = { expanded = !expanded }) {
        EntryText(
            icon = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            title = stringResource(R.string.server_advanced_settings),
            subtitle = if (expanded) null else advancedSummary
        )
    }
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut()
    ) {
        Column {
            advanced.forEachIndexed { index, row -> row(positionOf(rows.size + 1 + index, expandedCount)) }
        }
    }
    footer?.let { SettingsHint(text = it, modifier = Modifier.padding(start = 18.dp)) }
}

/** Schalter als Gruppenzeile: Symbol in Akzentfarbe wie im Hauptmenü, die ganze Zeile schaltet. */
@Composable
fun SettingsSwitchCard(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    groupPosition: GroupPosition,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    SettingsGroupCard(
        groupPosition = groupPosition,
        onClick = if (enabled) ({ onCheckedChange(!checked) }) else null
    ) {
        EntryText(icon, title, subtitle, enabled, subtitleMaxLines = Int.MAX_VALUE)
        Spacer(modifier = Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/**
 * Gruppenzeile mit Kopf (Symbol, Titel) und darunter einer Auswahl in voller Kartenbreite.
 * [enabled] dimmt nur den Kopf; die Auswahl in [content] muss der Aufrufer selbst sperren.
 */
@Composable
fun SettingsPickerCard(
    icon: ImageVector,
    title: String,
    groupPosition: GroupPosition,
    subtitle: String? = null,
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    // Auswahl-Bausteine bringen ihren Seitenrand selbst mit, daher hier nur oben und unten
    SettingsGroupCard(groupPosition = groupPosition, contentPadding = PaddingValues(vertical = 12.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.padding(start = 18.dp, end = 14.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                EntryText(icon, title, subtitle, enabled, subtitleMaxLines = Int.MAX_VALUE)
            }
            content()
        }
    }
}

/**
 * Aktion als Gruppenzeile (Backup erstellen, Logs teilen, …): ohne Pfeil, weil sie nichts öffnet.
 * [danger] färbt Symbol und Titel rot, [trailing] steht rechts (Spinner, Status).
 */
@Composable
fun SettingsActionCard(
    icon: ImageVector,
    title: String,
    groupPosition: GroupPosition,
    onClick: () -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
    danger: Boolean = false,
    trailing: @Composable RowScope.() -> Unit = {}
) {
    SettingsGroupCard(groupPosition = groupPosition, onClick = onClick, enabled = enabled) {
        EntryText(icon, title, subtitle, enabled, subtitleMaxLines = Int.MAX_VALUE, danger = danger)
        trailing()
    }
}

/** Symbol + Titel/Untertitel einer Gruppenzeile, nimmt die Restbreite. */
@Composable
fun RowScope.EntryText(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    subtitleMaxLines: Int = SUMMARY_MAX_LINES,
    titleMaxLines: Int = Int.MAX_VALUE,
    danger: Boolean = false
) {
    val alpha = if (enabled) 1f else DISABLED_ALPHA
    val accent = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = accent.copy(alpha = alpha),
        modifier = Modifier.size(24.dp)
    )
    Spacer(modifier = Modifier.width(18.dp))
    Column(modifier = Modifier.weight(1f)) {
        // S4: Emoji, die Weblate-Übersetzungen noch vorn tragen, zentral hier statt an jedem Aufruf
        Text(
            text = title.withoutLeadingEmoji(),
            style = MaterialTheme.typography.titleMedium,
            color = (if (danger) accent else MaterialTheme.colorScheme.onSurface).copy(alpha = alpha),
            maxLines = titleMaxLines,
            overflow = TextOverflow.Ellipsis
        )
        if (subtitle != null) {
            Text(
                text = subtitle.withoutLeadingEmoji(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
