package dev.dettmer.simplenotes.ui.theme

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.nonInteractiveScrollbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Einheitlicher Scrollbalken (Material3, nur Anzeige, blendet nach dem Scrollen aus). Bei Lazy-Listen
 * an den Container hängen; bei `verticalScroll` davor, sonst scrollt der Balken mit dem Inhalt.
 */
@Composable
fun Modifier.verticalScrollbar(state: ScrollableState): Modifier =
    state.scrollIndicatorState?.let { then(Modifier.nonInteractiveScrollbar(it, Orientation.Vertical)) } ?: this

/** `verticalScroll` mit Scrollbalken, Ersatz für `.verticalScroll(rememberScrollState())`. */
@Composable
fun Modifier.verticalScrollWithBar(state: ScrollState = rememberScrollState()): Modifier =
    verticalScrollbar(state).verticalScroll(state)
