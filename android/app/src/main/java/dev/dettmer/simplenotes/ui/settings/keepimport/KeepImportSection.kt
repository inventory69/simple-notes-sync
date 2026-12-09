package dev.dettmer.simplenotes.ui.settings.keepimport

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.ui.settings.components.GroupRow
import dev.dettmer.simplenotes.ui.settings.components.SettingsActionCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.utils.Logger

private const val TAG = "KeepImportSection"

/**
 * v2.5.0 — Einstiegs-Section für den Keep-Import (Analyseplan §4.1).
 * Wird in Commit #13 in `ImportSettingsScreen` eingebettet.
 *
 * SAF-Launcher öffnet `application/zip`-Picker; bei Auswahl → [onZipPicked].
 */
@Composable
fun KeepImportSection(onZipPicked: (android.net.Uri) -> Unit) {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) onZipPicked(uri)
    }

    SettingsGroup(
        title = stringResource(R.string.keep_import_section_title),
        rows = listOf<GroupRow>(
            { pos ->
                SettingsActionCard(
                    icon = Icons.Outlined.FolderZip,
                    title = stringResource(R.string.keep_import_section_button_pick_zip),
                    subtitle = stringResource(R.string.keep_import_section_description),
                    groupPosition = pos,
                    onClick = {
                        // MIME-Type "application/zip" mit Fallback "*/*" — manche
                        // SAF-Provider liefern keinen ZIP-MIME, daher liberal:
                        try {
                            launcher.launch("application/zip")
                        } catch (e: Exception) {
                            Logger.d(TAG, "ZIP MIME launch failed, retrying with */*: ${e.message}")
                            launcher.launch("*/*")
                        }
                    }
                )
            }
        )
    )
}
