package dev.dettmer.simplenotes.noteimport.keep

import androidx.annotation.StringRes

/**
 * v2.5.0 — Per-Entry-Fehler. `sourceName` ist der ZIP-Entry-Name, damit der
 * User die Notiz im ZIP wiederfinden kann. Die technische Ursache steht im Log.
 */
data class KeepImportError(
    val sourceName: String,
    @param:StringRes val reason: Int
)
