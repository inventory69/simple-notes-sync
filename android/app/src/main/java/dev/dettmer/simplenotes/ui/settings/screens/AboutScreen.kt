package dev.dettmer.simplenotes.ui.settings.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import dev.dettmer.simplenotes.BuildConfig
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.ui.settings.SettingsRoute
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.GroupHeader
import dev.dettmer.simplenotes.ui.settings.components.GroupPosition
import dev.dettmer.simplenotes.ui.settings.components.SettingsCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroupCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold

private const val GITHUB_REPO_URL = "https://github.com/inventory69/simple-notes-sync"
private const val GITHUB_PROFILE_URL = "https://github.com/inventory69"
private const val LICENSE_URL = "https://github.com/inventory69/simple-notes-sync/blob/main/LICENSE"
private const val DONATE_URL = "https://liberapay.com/inventory/"
private const val REQUIRED_TAPS = 5
private val APP_ICON_SIZE = 72.dp

/** Über diese App, im Stil des Hauptmenüs: Gruppenname außen, Einträge als Gruppen-Karten. */
@Composable
fun AboutScreen(viewModel: SettingsViewModel, onNavigate: (SettingsRoute) -> Unit, onBack: () -> Unit) {
    val uriHandler = LocalUriHandler.current

    SettingsScaffold(
        title = stringResource(R.string.about_settings_title),
        onBack = onBack
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            AppHeaderCard(viewModel)

            GroupHeader(stringResource(R.string.about_app_section))
            SettingsCard(
                icon = Icons.Default.History,
                title = stringResource(R.string.about_changelog_title),
                subtitle = stringResource(R.string.about_changelog_subtitle),
                groupPosition = GroupPosition.FIRST,
                onClick = { onNavigate(SettingsRoute.Changelog) }
            )
            SettingsCard(
                icon = Icons.Default.Groups,
                title = stringResource(R.string.contributors_title),
                subtitle = stringResource(R.string.contributors_subtitle),
                groupPosition = GroupPosition.LAST,
                onClick = { onNavigate(SettingsRoute.Contributors) }
            )

            GroupHeader(stringResource(R.string.about_links_section))
            SettingsCard(
                icon = Icons.Default.Code,
                title = stringResource(R.string.about_github_title),
                subtitle = stringResource(R.string.about_github_subtitle),
                groupPosition = GroupPosition.FIRST,
                external = true,
                onClick = { uriHandler.openUri(GITHUB_REPO_URL) }
            )
            SettingsCard(
                icon = Icons.Default.Person,
                title = stringResource(R.string.about_developer_title),
                subtitle = stringResource(R.string.about_developer_subtitle),
                groupPosition = GroupPosition.MIDDLE,
                external = true,
                onClick = { uriHandler.openUri(GITHUB_PROFILE_URL) }
            )
            // Nicht bei Google Play: dessen Zahlungsrichtlinie lässt externe Spendenlinks an Entwickler nicht sicher zu.
            if (BuildConfig.FLAVOR != "play") {
                SettingsCard(
                    icon = Icons.Default.Favorite,
                    title = stringResource(R.string.about_donate_title),
                    subtitle = stringResource(R.string.about_donate_subtitle),
                    groupPosition = GroupPosition.MIDDLE,
                    external = true,
                    onClick = { uriHandler.openUri(DONATE_URL) }
                )
            }
            SettingsCard(
                icon = Icons.Default.Policy,
                title = stringResource(R.string.about_license_title),
                subtitle = stringResource(R.string.about_license_subtitle),
                groupPosition = GroupPosition.LAST,
                external = true,
                onClick = { uriHandler.openUri(LICENSE_URL) }
            )

            GroupHeader(stringResource(R.string.about_privacy_title))
            SettingsGroupCard(groupPosition = GroupPosition.SINGLE) {
                Text(
                    text = stringResource(R.string.about_privacy_text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * App-Icon, Name, Version; bei DEBUG/BETA zusätzlich Build-Info und Beta-Hinweis.
 * 🔧 v1.11.0: Easter-Egg-Target (5× tippen → Entwickleroptionen)
 */
@Composable
private fun AppHeaderCard(viewModel: SettingsViewModel) {
    val context = LocalContext.current
    val developerOptionsUnlocked by viewModel.debug.developerOptionsUnlocked.collectAsState()

    var tapCount by remember { mutableIntStateOf(0) }
    // Strings bei Composable-Scope laden (nicht innerhalb von Lambdas per context.getString)
    val msgAlreadyUnlocked = stringResource(R.string.developer_options_already_unlocked)
    val msgUnlocked = stringResource(R.string.developer_options_unlocked)
    val msgCountdownFormat = stringResource(R.string.developer_options_countdown)
    val onHeaderTap = {
        if (developerOptionsUnlocked) {
            viewModel.showSnackbar(msgAlreadyUnlocked)
        } else {
            tapCount++
            val remaining = REQUIRED_TAPS - tapCount
            when {
                remaining == 0 -> {
                    viewModel.debug.unlockDeveloperOptions()
                    viewModel.showSnackbar(msgUnlocked)
                }
                remaining in 1..2 -> viewModel.showSnackbar(String.format(msgCountdownFormat, remaining))
                // Taps 1-2: kein Feedback (wie Android-Entwickleroptionen)
            }
        }
    }
    // Ganzes Launcher-Icon (Hintergrund + Vordergrund in Gerätemaske); painterResource kann kein adaptive-icon
    // in echter Pixelgröße, sonst verzerren dp-Insets (Debug-Badge) und es wird unscharf
    val iconPx = with(LocalDensity.current) { APP_ICON_SIZE.roundToPx() }
    val appIcon = remember(iconPx) {
        ContextCompat.getDrawable(context, R.mipmap.ic_launcher_round)?.toBitmap(iconPx, iconPx)?.asImageBitmap()
    }
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    SettingsGroupCard(groupPosition = GroupPosition.SINGLE, onClick = onHeaderTap) {
        Column(
            modifier = Modifier.weight(1f).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            appIcon?.let {
                Image(bitmap = it, contentDescription = null, modifier = Modifier.size(APP_ICON_SIZE))
                Spacer(modifier = Modifier.height(12.dp))
            }
            Text(
                text = stringResource(R.string.about_app_name),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                style = MaterialTheme.typography.bodyMedium,
                color = secondary
            )
            // 🆕 v2.14.0: Auch in Beta-Builds — bei Tester-Meldungen muss erkennbar sein,
            // welcher Build lief. Die Versionszeile darüber trägt bereits das
            // "-beta"-Suffix und den versionCode.
            if (BuildConfig.DEBUG || BuildConfig.BETA_BUILD) {
                Text(
                    text = stringResource(R.string.about_build_info, BuildConfig.BUILD_TIME, BuildConfig.GIT_HASH),
                    style = MaterialTheme.typography.bodySmall,
                    color = secondary
                )
            }
            // Erklärt dem Tester, warum Logging läuft und wo er es findet.
            if (BuildConfig.BETA_BUILD) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.about_beta_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
