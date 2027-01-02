package dev.dettmer.simplenotes.ui.settings.screens

import android.content.ClipData
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.unit.dp
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.sync.MigrationPhase
import dev.dettmer.simplenotes.sync.MigrationStop
import dev.dettmer.simplenotes.ui.settings.E2eeDialog
import dev.dettmer.simplenotes.ui.settings.E2eeSettings
import dev.dettmer.simplenotes.ui.settings.E2eeSettings.Status
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.GroupHeader
import dev.dettmer.simplenotes.ui.settings.components.GroupPosition
import dev.dettmer.simplenotes.ui.settings.components.SettingsActionCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import kotlinx.coroutines.launch

private const val MIN_PASSPHRASE_LENGTH = 10
private const val CODE_GROUPS_PER_LINE = 3
private const val OFFER_CLEANUP = false

/**
 * 🆕 v2.28.0 (E2EE-Slice 5): Ende-zu-Ende-Verschlüsselung des Sync-Ordners. Ein Zustand je Lage, nie eine Fehlermeldung für
 * „verschlüsselt, Schlüssel fehlt hier“: Das ist nach einem Gerätewechsel der Normalfall.
 * Abschnitt des Sicherheits-Screens. Prüft beim Öffnen den Server per Netz, deshalb nur mit Server und ohne Offline-Modus.
 */
@Composable
fun EncryptionSection(viewModel: SettingsViewModel) {
    val e2ee = viewModel.e2ee
    val status by e2ee.status.collectAsState()
    val busy by e2ee.busy.collectAsState()
    val dialog by e2ee.dialog.collectAsState()

    LaunchedEffect(Unit) { e2ee.refresh() }

    dialog?.let { E2eeDialogs(it, e2ee, onChange = e2ee::showDialog) }

    // Bündig mit GroupHeader und SettingsHint (34 dp links)
    val textPadding = Modifier.padding(start = 34.dp, end = 32.dp)
    GroupHeader(stringResource(R.string.e2ee_title))
    Text(
        text = stringResource(statusText(status)),
        style = MaterialTheme.typography.bodyMedium,
        modifier = textPadding.padding(bottom = 8.dp)
    )
    if (busy) {
        LinearProgressIndicator(modifier = textPadding.fillMaxWidth().padding(vertical = 8.dp))
        Text(text = stringResource(R.string.e2ee_busy), style = MaterialTheme.typography.bodySmall, modifier = textPadding)
    }
    val rows = actions(status, e2ee, open = e2ee::showDialog)
    if (rows.isNotEmpty()) {
        SettingsGroup(
            title = null,
            rows = rows.map { row -> { pos -> row(pos, !busy) } },
            footer = footer(status)
        )
    }
}

private fun statusText(status: Status): Int = when (status) {
    Status.Checking -> R.string.e2ee_status_checking
    Status.NoServer -> R.string.e2ee_status_no_server
    Status.Unreachable -> R.string.e2ee_status_unreachable
    Status.LoginPage -> R.string.sync_error_login_page
    Status.Off -> R.string.e2ee_status_off
    Status.On -> R.string.e2ee_status_on
    Status.NeedsSecret -> R.string.e2ee_status_needs_secret
    Status.MarkerGone -> R.string.e2ee_status_marker_gone
    Status.NewerVersion -> R.string.e2ee_status_newer
    is Status.Migrating -> R.string.e2ee_status_migrating
}

@Composable
private fun footer(status: Status): String? = when (status) {
    Status.Off -> stringResource(R.string.e2ee_turn_on_warning)
    Status.MarkerGone -> stringResource(R.string.e2ee_marker_gone_hint)
    is Status.Migrating -> stringResource(E2eeSettings.stopMessage(status.stop))
    else -> null
}

private typealias ActionRow = @Composable (pos: GroupPosition, enabled: Boolean) -> Unit

private fun action(icon: ImageVector, title: Int, subtitle: Int? = null, danger: Boolean = false, onClick: () -> Unit): ActionRow =
    { pos, enabled ->
        SettingsActionCard(
            icon = icon,
            title = stringResource(title),
            subtitle = subtitle?.let { stringResource(it) },
            groupPosition = pos,
            enabled = enabled,
            danger = danger,
            onClick = onClick
        )
    }

private fun actions(status: Status, e2ee: E2eeSettings, open: (E2eeDialog) -> Unit): List<ActionRow> = when (status) {
    Status.Off -> listOf(action(Icons.Filled.Lock, R.string.e2ee_turn_on) { open(E2eeDialog.Passphrase) })
    Status.NeedsSecret -> listOf(action(Icons.Filled.LockOpen, R.string.e2ee_unlock) { open(E2eeDialog.Unlock) })
    Status.On -> listOfNotNull(
        action(Icons.Filled.Key, R.string.e2ee_verify, R.string.e2ee_verify_subtitle) { open(E2eeDialog.Verify) },
        // Erst ab v2.29.0 (gefahren.md): Bis dahin hat jedes Gerät eine Version, die beitreten kann. Dialog und Code bleiben.
        if (OFFER_CLEANUP) {
            action(Icons.Filled.CleaningServices, R.string.e2ee_cleanup, R.string.e2ee_cleanup_subtitle) { open(E2eeDialog.Cleanup) }
        } else {
            null
        },
        action(Icons.Filled.LockOpen, R.string.e2ee_turn_off, R.string.e2ee_turn_off_subtitle, danger = true) { open(E2eeDialog.TurnOff) }
    )
    // Gleiche Rückfrage wie beim Ausschalten: Danach liegt alles wieder lesbar auf dem Server.
    Status.MarkerGone -> listOf(action(Icons.Filled.LockOpen, R.string.e2ee_marker_gone_yes, danger = true) { open(E2eeDialog.TurnOff) })
    is Status.Migrating -> listOfNotNull(
        action(Icons.Filled.PlayArrow, R.string.e2ee_continue) { e2ee.resume() },
        // Nach dem Layoutwechsel gibt es kein Zurück mehr, nur noch Fertigstellen. Außer das geht nicht mehr.
        if (status.phase == null ||
            status.phase <= MigrationPhase.SOURCE ||
            status.stop == MigrationStop.TARGET ||
            status.stop == MigrationStop.MARKER_GONE
        ) {
            action(Icons.Filled.Stop, R.string.e2ee_cancel_migration, danger = true) { e2ee.abort() }
        } else {
            null
        }
    )
    Status.Unreachable, Status.LoginPage, Status.NewerVersion -> listOf(
        action(Icons.Filled.Refresh, R.string.sync_status_retry) { e2ee.refresh() }
    )
    Status.Checking, Status.NoServer -> emptyList()
}

@Composable
private fun ReplaceLeftoverDialog(dialog: E2eeDialog.ReplaceLeftover, e2ee: E2eeSettings, onDismiss: () -> Unit) = TextDialog(
    title = stringResource(R.string.e2ee_leftover_title),
    text = stringResource(R.string.e2ee_leftover_text),
    confirm = stringResource(R.string.e2ee_leftover_replace),
    onDismiss = onDismiss,
    onConfirm = { e2ee.enable(dialog.passphrase, dialog.code, replace = true) }
)

@Composable
private fun SkipImagesDialog(dialog: E2eeDialog.SkipImages, e2ee: E2eeSettings, onDismiss: () -> Unit) = TextDialog(
    title = stringResource(R.string.e2ee_images_title),
    text = stringResource(R.string.e2ee_stop_image, E2eeSettings.titles(dialog.notes, stringResource(R.string.untitled))),
    confirm = stringResource(R.string.e2ee_images_continue),
    onDismiss = onDismiss,
    onConfirm = { e2ee.enable(dialog.passphrase, dialog.code, skipImages = true) }
)

@Composable
private fun E2eeDialogs(dialog: E2eeDialog, e2ee: E2eeSettings, onChange: (E2eeDialog?) -> Unit) {
    val close = { onChange(null) }
    when (dialog) {
        E2eeDialog.Passphrase -> PassphraseDialog(onDismiss = close) { onChange(E2eeDialog.ShowCode(it, e2ee.newRecoveryCode())) }
        is E2eeDialog.ShowCode -> TextDialog(
            title = stringResource(R.string.e2ee_recovery_title),
            text = stringResource(R.string.e2ee_recovery_text),
            confirm = stringResource(R.string.e2ee_next),
            onDismiss = close,
            onConfirm = { onChange(E2eeDialog.ConfirmCode(dialog.passphrase, dialog.code)) }
        ) {
            SelectionContainer {
                Text(
                    // Drei Gruppen je Zeile, sonst bricht er auf schmalen Displays mitten in einer Gruppe um.
                    text = RecoveryCode.format(dialog.code).split('-').chunked(CODE_GROUPS_PER_LINE)
                        .joinToString("\n") { it.joinToString("-") },
                    style = MaterialTheme.typography.titleLarge,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 16.dp)
                )
            }
            CopyCodeButton(RecoveryCode.format(dialog.code))
        }
        is E2eeDialog.ConfirmCode -> SecretDialog(
            title = stringResource(R.string.e2ee_recovery_confirm_title),
            text = stringResource(R.string.e2ee_recovery_confirm_text),
            label = stringResource(R.string.e2ee_recovery_title),
            confirm = stringResource(R.string.e2ee_start),
            hidden = false,
            onDismiss = close,
            check = { if (RecoveryCode.normalize(it) == dialog.code) null else R.string.e2ee_recovery_mismatch }
        ) {
            close()
            e2ee.enable(dialog.passphrase, dialog.code)
        }
        is E2eeDialog.ReplaceLeftover -> ReplaceLeftoverDialog(dialog, e2ee, onDismiss = close)
        is E2eeDialog.SkipImages -> SkipImagesDialog(dialog, e2ee, onDismiss = close)
        E2eeDialog.Unlock -> SecretDialog(
            title = stringResource(R.string.e2ee_unlock),
            text = stringResource(R.string.e2ee_status_needs_secret),
            label = stringResource(R.string.e2ee_secret),
            confirm = stringResource(R.string.e2ee_unlock),
            onDismiss = close,
            contentType = ContentType.Password
        ) {
            close()
            e2ee.unlock(it)
        }
        E2eeDialog.Verify -> SecretDialog(
            title = stringResource(R.string.e2ee_verify),
            text = stringResource(R.string.e2ee_verify_subtitle),
            label = stringResource(R.string.e2ee_secret),
            confirm = stringResource(R.string.e2ee_verify),
            onDismiss = close,
            contentType = ContentType.Password
        ) {
            close()
            e2ee.verify(it)
        }
        E2eeDialog.TurnOff -> TextDialog(
            title = stringResource(R.string.e2ee_turn_off),
            text = stringResource(R.string.e2ee_turn_off_confirm),
            confirm = stringResource(R.string.e2ee_turn_off),
            onDismiss = close,
            onConfirm = {
                close()
                e2ee.disable()
            }
        )
        E2eeDialog.Cleanup -> CleanupDialog(onDismiss = close) {
            close()
            e2ee.removePlaintext()
        }
    }
}

@Composable
private fun TextDialog(
    title: String,
    text: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
    extra: @Composable () -> Unit = {}
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = LocalTextStyle.current.hyphenated()) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(text)
                extra()
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } }
    )
}

@Composable
private fun CleanupDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    var allDevices by remember { mutableStateOf(false) }
    TextDialog(
        title = stringResource(R.string.e2ee_cleanup),
        text = stringResource(R.string.e2ee_cleanup_confirm),
        confirm = stringResource(R.string.e2ee_cleanup),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        // Ohne diese Bestätigung nie (Slice 5): Ein Gerät ohne Schlüssel verlöre sonst seinen Abgleich.
        confirmEnabled = allDevices
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(top = 8.dp)
                .toggleable(value = allDevices, role = Role.Checkbox, onValueChange = { allDevices = it })
        ) {
            Checkbox(checked = allDevices, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
            Text(stringResource(R.string.e2ee_cleanup_check))
        }
    }
}

@Composable
private fun PassphraseDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val tooShort = stringResource(R.string.e2ee_passphrase_too_short, MIN_PASSPHRASE_LENGTH)
    val mismatch = stringResource(R.string.e2ee_passphrase_mismatch)
    val autofill = LocalAutofillManager.current
    TextDialog(
        title = stringResource(R.string.e2ee_turn_on),
        text = stringResource(R.string.e2ee_passphrase_hint),
        confirm = stringResource(R.string.e2ee_next),
        onDismiss = onDismiss,
        onConfirm = {
            error = when {
                first.length < MIN_PASSPHRASE_LENGTH -> tooShort
                first != second -> mismatch
                else -> null
            }
            if (error == null) {
                // Bietet das Speichern im Passwortmanager jetzt an, solange die Felder noch da sind.
                autofill?.commit()
                onConfirm(first)
            }
        }
    ) {
        Spacer(Modifier.height(8.dp))
        SecretField(first, {
            first = it
            error = null
        }, stringResource(R.string.e2ee_passphrase), error != null, contentType = ContentType.NewPassword)
        Spacer(Modifier.height(8.dp))
        SecretField(second, {
            second = it
            error = null
        }, stringResource(R.string.e2ee_passphrase_repeat), error != null, contentType = ContentType.NewPassword)
        error?.let { ErrorLine(it) }
    }
}

@Composable
private fun SecretDialog(
    title: String,
    text: String,
    label: String,
    confirm: String,
    onDismiss: () -> Unit,
    hidden: Boolean = true,
    contentType: ContentType? = null,
    check: (String) -> Int? = { null },
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    TextDialog(
        title = title,
        text = text,
        confirm = confirm,
        onDismiss = onDismiss,
        confirmEnabled = value.isNotEmpty(),
        onConfirm = {
            error = check(value)
            if (error == null) onConfirm(value)
        }
    ) {
        Spacer(Modifier.height(8.dp))
        SecretField(value, {
            value = it
            error = null
        }, label, error != null, hidden, contentType)
        error?.let { ErrorLine(stringResource(it)) }
    }
}

@Composable
private fun SecretField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    isError: Boolean,
    hidden: Boolean = true,
    contentType: ContentType? = null
) {
    var visible by remember { mutableStateOf(!hidden) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, style = LocalTextStyle.current.hyphenated()) },
        // Der Code steht davor auf zwei Zeilen und darf hier genauso umbrechen.
        singleLine = hidden,
        textStyle = if (hidden) LocalTextStyle.current else LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
        isError = isError,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = if (hidden) KeyboardType.Password else KeyboardType.Ascii,
            autoCorrectEnabled = false
        ),
        trailingIcon = if (hidden) {
            {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
                        contentDescription = stringResource(if (visible) R.string.server_password_hide else R.string.server_password_show)
                    )
                }
            }
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .then(if (contentType != null) Modifier.semantics { this.contentType = contentType } else Modifier)
    )
}

/** Zum Ablegen im Passwortmanager. Als sensibel markiert: Android 13+ zeigt ihn dann nicht in der Kopiervorschau. */
@Composable
private fun CopyCodeButton(code: String) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    TextButton(
        onClick = {
            scope.launch {
                val clip = ClipData.newPlainText("", code)
                // Literal statt ClipDescription.EXTRA_IS_SENSITIVE (erst API 33), so empfiehlt es Android für ältere Versionen.
                clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                clipboard.setClipEntry(ClipEntry(clip))
                copied = true
            }
        },
        modifier = Modifier.padding(top = 8.dp)
    ) {
        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
        Text(stringResource(if (copied) R.string.e2ee_recovery_copied else R.string.e2ee_recovery_copy))
    }
}

@Composable
private fun ErrorLine(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 4.dp)
    )
}

/** Lange Komposita wie „Wiederherstellungscode“ brechen bei großer Schrift sonst mitten im Wort um. */
private fun TextStyle.hyphenated() = copy(hyphens = Hyphens.Auto)
