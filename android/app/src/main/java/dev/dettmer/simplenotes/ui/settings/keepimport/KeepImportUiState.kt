package dev.dettmer.simplenotes.ui.settings.keepimport

import android.net.Uri
import androidx.annotation.StringRes
import dev.dettmer.simplenotes.noteimport.keep.KeepImportProgress
import dev.dettmer.simplenotes.noteimport.keep.KeepImportSummary
import dev.dettmer.simplenotes.noteimport.keep.zip.KeepPreScanResult

/**
 * v2.5.0: Sealed UI-State für den Keep-Import, ein Zustand je Schritt auf [KeepImportScreen].
 *
 *   Idle ──onZipPicked──► Configuring(preScan = null) ──► Configuring(preScan = …)
 *                              │ Analyse gescheitert / keine Notizen ─► Error
 *                              │ onConfigConfirmed
 *                              ▼
 *                         Running ──► Done
 *                              │ onCancel ─► Idle (+ Snackbar „abgebrochen“)
 *                              │ Exception ─► Error
 */
sealed class KeepImportUiState {
    object Idle : KeepImportUiState()

    /** [preScan] ist null, solange das Archiv noch analysiert wird. */
    data class Configuring(val zipUri: Uri, val preScan: KeepPreScanResult? = null) : KeepImportUiState()

    data class Running(val progress: KeepImportProgress) : KeepImportUiState()

    data class Done(val summary: KeepImportSummary) : KeepImportUiState()

    /** [retryUri] null = ein neuer Versuch mit derselben Datei hilft nicht. */
    data class Error(
        @param:StringRes val title: Int,
        @param:StringRes val detail: Int? = null,
        val retryUri: Uri? = null
    ) : KeepImportUiState()
}
