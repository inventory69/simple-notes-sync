package dev.dettmer.simplenotes.ui.settings.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private val LEADING_EMOJI = Regex("^(?:[\\x{1F000}-\\x{1FFFF}\\u2600-\\u27BF\\u2B00-\\u2BFF]\\uFE0F?\\s*)+")

/** S4: entfernt Emoji am Textanfang (Übergang, bis alle Übersetzungen ohne Emoji sind). */
fun String.withoutLeadingEmoji(): String = replace(LEADING_EMOJI, "")

/** Hinweistext ohne Karte, z. B. als footer unter einer [SettingsGroup]. */
@Composable
fun SettingsHint(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.withoutLeadingEmoji(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        lineHeight = MaterialTheme.typography.bodySmall.lineHeight * 1.3f
    )
}

/** S1/S3: Gruppenname links über der Gruppen-Karte, auf Höhe der Symbole. */
@Composable
fun GroupHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 34.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)
    )
}

/**
 * v1.8.0: Backup progress indicator shown above buttons
 * Replaces the ugly in-button spinner with a clear status display
 */
@Composable
fun BackupProgressCard(statusText: String, modifier: Modifier = Modifier) {
    androidx.compose.material3.Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            androidx.compose.material3.LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.primaryContainer
            )
        }
    }
}

/**
 * Ergebnis einer Backup-/Restore-Aktion.
 *
 * Bleibt stehen, bis der Screen verlassen wird — anders als der frühere Statustext, der nach
 * 2–3 Sekunden verschwand. Bei Backup/Restore steht zu viel auf dem Spiel, um die Rückmeldung
 * zu verpassen: wie viele Notizen zurückkamen, oder warum die Datei nicht gelesen werden konnte.
 */
@Composable
fun BackupResultCard(isSuccess: Boolean, title: String, detail: String?, modifier: Modifier = Modifier) {
    val container = if (isSuccess) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val onContainer = if (isSuccess) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = container)
    ) {
        Row(modifier = Modifier.padding(16.dp)) {
            Icon(
                imageVector = if (isSuccess) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = onContainer,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = onContainer
                )
                if (!detail.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = onContainer
                    )
                }
            }
        }
    }
}

/** S1: Lage einer [SettingsCard] in ihrer Gruppe. Die Gruppe wirkt als eine Karte mit Trennlinien. */
enum class GroupPosition { SINGLE, FIRST, MIDDLE, LAST }
