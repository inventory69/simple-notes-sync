package dev.dettmer.simplenotes.ui.settings.screens

import android.icu.util.ULocale
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.gson.Gson
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.models.Contributor
import dev.dettmer.simplenotes.models.ContributorsFile
import dev.dettmer.simplenotes.ui.settings.components.GroupPosition
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroupCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSectionHeader
import java.util.Locale

private val ROLES = listOf(
    "code" to R.string.contributors_role_code,
    "translation" to R.string.contributors_role_translation,
    "testing" to R.string.contributors_role_testing,
    "ideas" to R.string.contributors_role_ideas
)

private class Entry(val name: String, val subtitle: String?, val url: String?)

@Composable
fun ContributorsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    // ponytail: sync load, contributors.json is a small local asset (~3 KB), no perceptible block
    val contributors = remember {
        val json = context.assets.open("contributors.json").bufferedReader().use { it.readText() }
        Gson().fromJson(json, ContributorsFile::class.java).contributors
    }
    val groups = remember(locale) {
        ROLES.mapNotNull { (role, titleRes) ->
            val entries = contributors.filter { it.role == role }.map { it.toEntry(locale) }
            // Übersetzer nach Sprache, damit Teams beisammen stehen; sonst Reihenfolge der Datei
            val sorted = if (role == "translation") entries.sortedBy { it.subtitle?.lowercase(locale) } else entries
            if (sorted.isEmpty()) null else titleRes to sorted
        }
    }

    SettingsScaffold(title = stringResource(R.string.contributors_title), onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            groups.forEach { (titleRes, entries) ->
                item {
                    // wie GroupHeader im Hauptmenü
                    SettingsSectionHeader(
                        modifier = Modifier.padding(start = 18.dp, top = 8.dp),
                        text = stringResource(titleRes)
                    )
                }
                itemsIndexed(entries) { index, entry ->
                    ContributorRow(entry, positionOf(index, entries.size))
                }
            }
        }
    }
}

private fun Contributor.toEntry(locale: Locale) = Entry(
    name = name ?: github ?: weblate.orEmpty(),
    // ICU mit Dialekt: "Simplified Chinese" statt java.util "Chinese (Simplified Han)"
    subtitle = languages?.joinToString { tag ->
        ULocale.forLanguageTag(tag).getDisplayNameWithDialect(ULocale.forLocale(locale))
            .replaceFirstChar { it.titlecase(locale) }
    } ?: note,
    url = github?.let { "https://github.com/$it" } ?: weblate?.let { "https://hosted.weblate.org/user/$it/" }
)

private fun positionOf(index: Int, size: Int) = when {
    size == 1 -> GroupPosition.SINGLE
    index == 0 -> GroupPosition.FIRST
    index == size - 1 -> GroupPosition.LAST
    else -> GroupPosition.MIDDLE
}

@Composable
private fun ContributorRow(entry: Entry, position: GroupPosition) {
    val uriHandler = LocalUriHandler.current
    SettingsGroupCard(
        groupPosition = position,
        onClick = entry.url?.let { url -> { uriHandler.openUri(url) } }
    ) {
        Monogram(entry.name)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (entry.subtitle != null) {
                Text(
                    text = entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (entry.url != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/** Initialen im Kreis statt Profilbild: die App lädt nichts außer vom eigenen Server. */
@Composable
private fun Monogram(name: String) {
    val colors = MaterialTheme.colorScheme
    val palette = listOf(
        colors.primaryContainer to colors.onPrimaryContainer,
        colors.secondaryContainer to colors.onSecondaryContainer,
        colors.tertiaryContainer to colors.onTertiaryContainer
    )
    val (background, foreground) = palette[name.hashCode().mod(palette.size)]
    Box(
        modifier = Modifier.size(40.dp).background(background, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() },
            style = MaterialTheme.typography.titleMedium,
            color = foreground
        )
    }
}
