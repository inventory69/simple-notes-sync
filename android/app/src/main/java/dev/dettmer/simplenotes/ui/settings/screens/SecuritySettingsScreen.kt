package dev.dettmer.simplenotes.ui.settings.screens

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.biometric.BiometricManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.security.AppLock
import dev.dettmer.simplenotes.security.showAppLockPrompt
import dev.dettmer.simplenotes.ui.settings.SettingsViewModel
import dev.dettmer.simplenotes.ui.settings.components.SegmentLabel
import dev.dettmer.simplenotes.ui.settings.components.SettingsGroup
import dev.dettmer.simplenotes.ui.settings.components.SettingsPickerCard
import dev.dettmer.simplenotes.ui.settings.components.SettingsScaffold
import dev.dettmer.simplenotes.ui.settings.components.SettingsSegmentedRow
import dev.dettmer.simplenotes.ui.settings.components.SettingsSwitchCard

// Abbau: TECH_DEBT_ROADMAP.md §4 (Bestand, keinem Refactoring-Slice zugeordnet)
@Suppress("LongMethod")
@Composable
fun SecuritySettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    val appLockEnabled by viewModel.appLockEnabled.collectAsState()
    val appLockGraceMs by viewModel.appLockGraceMs.collectAsState()
    val isServerConfigured by viewModel.server.isServerConfigured.collectAsState()
    val offlineMode by viewModel.server.offlineMode.collectAsState()
    var showNoBiometricDialog by remember { mutableStateOf(false) }

    if (showNoBiometricDialog) {
        AlertDialog(
            onDismissRequest = { showNoBiometricDialog = false },
            title = { Text(stringResource(R.string.app_lock_no_biometric_title)) },
            text = { Text(stringResource(R.string.app_lock_no_biometric_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showNoBiometricDialog = false
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        @Suppress("InlinedApi")
                        Intent(Settings.ACTION_BIOMETRIC_ENROLL).apply {
                            putExtra(
                                Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
                                AppLock.allowedAuthenticators()
                            )
                        }
                    } else {
                        Intent(Settings.ACTION_SECURITY_SETTINGS)
                    }
                    runCatching { context.startActivity(intent) }
                }) { Text(stringResource(R.string.app_lock_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = { showNoBiometricDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    val onToggle: (Boolean) -> Unit = { checked ->
        if (!checked) {
            // Settings is already behind the lock — no re-auth needed
            viewModel.setAppLockEnabled(false)
            activity?.let { AppLock.applySecureFlag(it) }
        } else if (activity != null) {
            when (AppLock.canAuthenticate(context)) {
                BiometricManager.BIOMETRIC_SUCCESS -> showAppLockPrompt(
                    activity = activity,
                    onSuccess = {
                        viewModel.setAppLockEnabled(true)
                        AppLock.applySecureFlag(activity)
                    },
                    onCancelled = { /* toggle stays off */ },
                    onUnrecoverable = { showNoBiometricDialog = true }
                )
                else -> showNoBiometricDialog = true
            }
        }
    }

    SettingsScaffold(
        title = stringResource(R.string.settings_security),
        onBack = onBack
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
        ) {
            SettingsGroup(
                title = stringResource(R.string.app_lock_section),
                rows = buildList {
                    add { pos ->
                        SettingsSwitchCard(
                            icon = Icons.Filled.Lock,
                            title = stringResource(R.string.app_lock_toggle),
                            subtitle = stringResource(R.string.app_lock_toggle_subtitle),
                            checked = appLockEnabled,
                            onCheckedChange = onToggle,
                            groupPosition = pos
                        )
                    }
                    if (appLockEnabled) {
                        add { pos ->
                            SettingsPickerCard(
                                icon = Icons.Filled.Timer,
                                title = stringResource(R.string.app_lock_timeout_title),
                                groupPosition = pos
                            ) {
                                GraceTimeSelector(currentMs = appLockGraceMs, onSelected = { viewModel.setAppLockGraceMs(it) })
                            }
                        }
                    }
                },
                footer = stringResource(R.string.app_lock_info)
            )
            // 🆕 v2.28.0 (E2EE-Slice 5): Verschlüsselung braucht einen Server und prüft ihn beim Öffnen per Netz.
            if (isServerConfigured && !offlineMode) EncryptionSection(viewModel)
        }
    }
}

@Composable
private fun GraceTimeSelector(currentMs: Long, onSelected: (Long) -> Unit) {
    val options = listOf(
        0L to R.string.app_lock_timeout_immediately,
        30_000L to R.string.app_lock_timeout_30s,
        60_000L to R.string.app_lock_timeout_1min,
        300_000L to R.string.app_lock_timeout_5min
    )
    SettingsSegmentedRow(options = options.map { it.first }, selected = currentMs, onSelect = onSelected) { ms ->
        SegmentLabel(stringResource(options.first { it.first == ms }.second))
    }
}
