package dev.dettmer.simplenotes.ui.settings.keepimport

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.dettmer.simplenotes.R
import dev.dettmer.simplenotes.noteimport.keep.KeepImportOptions
import dev.dettmer.simplenotes.noteimport.keep.KeepImportProgress
import dev.dettmer.simplenotes.noteimport.keep.KeepImportUseCase
import dev.dettmer.simplenotes.noteimport.keep.zip.KeepZipReader
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * v2.5.0: Treiber für den Keep-Import (Analyseplan §3.4 + §4.2).
 *
 *  - Zustandsmaschine via [KeepImportUiState]; [KeepImportScreen] zeigt je Zustand einen Schritt.
 *  - PreScan beim [onZipPicked], Import in `viewModelScope` auf [ioDispatcher].
 *  - Nach einem Import mit neuen oder ersetzten Notizen einmal Sync anstoßen.
 */
class KeepImportViewModel internal constructor(
    application: Application,
    private val useCase: KeepImportUseCase,
    private val zipReader: KeepZipReader,
    private val syncScheduler: dev.dettmer.simplenotes.sync.SyncScheduler =
        dev.dettmer.simplenotes.sync.SyncScheduler(application),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : AndroidViewModel(application) {
    private val _state = MutableStateFlow<KeepImportUiState>(KeepImportUiState.Idle)
    val state: StateFlow<KeepImportUiState> = _state.asStateFlow()

    /** Nur Hinweise ohne eigenen Schritt; Ergebnis und Fehler stehen auf dem Screen. */
    private val _showSnackbar = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val showSnackbar: SharedFlow<String> = _showSnackbar.asSharedFlow()

    /** Aktiver Import-Job — für Cancel benötigt. */
    private var importJob: Job? = null

    // ───────────────────── User-Eingangspunkte ─────────────────────

    /** Ergebnis der Dateiauswahl (oder erneuter Versuch): Archiv analysieren, dann Optionen zeigen. */
    fun onZipPicked(uri: Uri) {
        _state.value = KeepImportUiState.Configuring(zipUri = uri)
        viewModelScope.launch(ioDispatcher) {
            val next = try {
                val scan = zipReader.preScan(uri)
                if (scan.totalNotes == 0) {
                    KeepImportUiState.Error(title = R.string.import_no_files_found)
                } else {
                    KeepImportUiState.Configuring(zipUri = uri, preScan = scan)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "preScan failed for $uri: ${e.message}")
                failure(uri)
            }
            // Nur wenn noch auf genau diese Analyse gewartet wird (nicht abgebrochen oder neu gewählt)
            _state.update { if (it == KeepImportUiState.Configuring(zipUri = uri)) next else it }
        }
    }

    fun onConfigConfirmed(options: KeepImportOptions) {
        val current = _state.value as? KeepImportUiState.Configuring ?: return
        val scan = current.preScan ?: return // Sollte UI bereits verhindern
        startImport(current.zipUri, scan.totalNotes, options)
    }

    // Beim Überblenden bleiben die Knöpfe des alten Schritts kurz antippbar, daher prüfen onCancel und
    // onReset den Zustand: kein „abgebrochen“ nach dem Ergebnis, kein unsichtbar weiterlaufender Import.

    fun onCancel() {
        if (_state.value !is KeepImportUiState.Running) return
        importJob?.cancel()
        importJob = null
        _state.value = KeepImportUiState.Idle
        _showSnackbar.tryEmit(getApplication<Application>().getString(R.string.keep_import_snackbar_cancelled))
    }

    /** Zurück zur Dateiauswahl. */
    fun onReset() {
        _state.update { if (it is KeepImportUiState.Running) it else KeepImportUiState.Idle }
    }

    // ───────────────────── Interner Pipeline-Aufruf ─────────────────────

    private fun startImport(uri: Uri, totalNotes: Int, options: KeepImportOptions) {
        // Sofort umschalten, der erste Fortschritt kommt erst nach dem Lesen des Archivs.
        _state.value = KeepImportUiState.Running(KeepImportProgress(processed = 0, total = totalNotes, currentName = ""))

        importJob = viewModelScope.launch(ioDispatcher) {
            try {
                val summary = useCase.import(
                    zipUri = uri,
                    options = options,
                    onProgress = { p ->
                        // update statt value: ein Fortschritt, der onCancel() überholt, darf nicht
                        // zurück auf Running stellen
                        _state.update { if (it is KeepImportUiState.Running) KeepImportUiState.Running(p) else it }
                    }
                )
                _state.value = KeepImportUiState.Done(summary = summary)
                // 🆕 v2.5.0: einmaliger Sync-Trigger am Ende (Analyseplan §7.1 Annahme #4).
                // Nur wenn tatsächlich neue/ersetzte Notizen anstehen — sonst ist der
                // Sync ein No-op und wir vermeiden unnötige Network-Requests.
                if (summary.imported > 0 || summary.replaced > 0) {
                    try {
                        syncScheduler.triggerOnSaveSync(reason = "keepImport")
                    } catch (e: Exception) {
                        Logger.w(TAG, "post-import sync trigger failed: ${e.message}")
                    }
                }
            } catch (e: CancellationException) {
                // Sauber durchreichen — onCancel() hat den State bereits gesetzt.
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Keep import failed: ${e.message}")
                _state.value = failure(uri)
            } finally {
                importJob = null
            }
        }
    }

    // ───────────────────── Helpers ─────────────────────

    /** Die technische Ursache steht im Log, der Screen bekommt einen verständlichen Satz. */
    private fun failure(uri: Uri) = KeepImportUiState.Error(
        title = R.string.keep_import_snackbar_error,
        detail = R.string.import_zero_notes_hint,
        retryUri = uri
    )

    companion object {
        private const val TAG = "KeepImportViewModel"
    }
}
