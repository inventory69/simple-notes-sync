package dev.dettmer.simplenotes.ui.theme

import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * Slider, dessen Wert der Aufrufer hält. Ersatz für die seit Material3 1.5.0 veraltete
 * `Slider(value, onValueChange, …)`-Überladung, mit deren Verhalten: Der State folgt [value].
 * Der vorgeschlagene Ersatz `rememberSliderState(value)` übernimmt [value] nur beim ersten Mal.
 */
@Composable
fun ValueSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0
) {
    val state = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    state.value = value
    Slider(state = state, onValueChange = onValueChange, modifier = modifier, enabled = enabled)
}
