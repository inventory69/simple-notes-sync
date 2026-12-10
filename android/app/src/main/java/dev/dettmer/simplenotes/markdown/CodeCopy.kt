package dev.dettmer.simplenotes.markdown

import android.content.ClipData
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import dev.dettmer.simplenotes.R
import kotlinx.coroutines.launch

/** Markiert Inline-Code im [AnnotatedString]; der Wert ist der Code ohne Backticks und ohne [LAYOUT_BREAK]. */
internal const val INLINE_CODE_TAG = "code"

internal class CodeCopier(val hasSelection: () -> Boolean, val copy: (String) -> Unit)

/** `null` (Changelog): Code ist nicht antippbar. */
internal val LocalCodeCopier = staticCompositionLocalOf<CodeCopier?> { null }

/** Stellt [LocalCodeCopier] bereit, wenn der Aufrufer [onCodeCopied] setzt (läuft nach dem Kopieren). */
@Composable
internal fun SelectionContainerWithCodeCopy(
    modifier: Modifier,
    hasSelection: () -> Boolean,
    onCodeCopied: (() -> Unit)?,
    content: @Composable () -> Unit
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val currentOnCodeCopied by rememberUpdatedState(onCodeCopied)
    val copier = remember(clipboard, scope) {
        CodeCopier(hasSelection) { code ->
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", code)))
                currentOnCodeCopied?.invoke()
            }
        }
    }
    CompositionLocalProvider(LocalCodeCopier provides copier.takeIf { onCodeCopied != null }) {
        SelectionContainerWithoutLayoutBreaks(modifier, content)
    }
}

/**
 * Text der Vorschau, in dem ein Tipp auf Inline-Code ihn kopiert.
 *
 * Bewusst kein `LinkAnnotation.Clickable`: ein Link verhindert die Textauswahl per langem Drücken und löst
 * stattdessen beim Loslassen aus.
 */
@Composable
internal fun MarkdownText(
    text: AnnotatedString,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    inlineContent: Map<String, InlineTextContent> = emptyMap()
) {
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val copier = LocalCodeCopier.current
    val codes = remember(text) { text.getStringAnnotations(INLINE_CODE_TAG, 0, text.length).map { it.item }.distinct() }
    val label = stringResource(R.string.markdown_code_copy_cd)
    val copyOnTap = if (copier != null && codes.isNotEmpty()) {
        Modifier.copyCodeOnTap(copier, codes, label) { layout }
    } else {
        Modifier
    }
    Text(
        text = text,
        style = style,
        color = color,
        fontWeight = fontWeight,
        textDecoration = textDecoration,
        textAlign = textAlign,
        inlineContent = inlineContent,
        onTextLayout = { layout = it },
        // Zuletzt, also innen: Tipp-Koordinaten zählen ab Textanfang, ohne das Padding des Aufrufers.
        modifier = modifier.then(copyOnTap)
    )
}

private fun Modifier.copyCodeOnTap(copier: CodeCopier, codes: List<String>, label: String, layout: () -> TextLayoutResult?) =
    // TalkBack tippt nicht auf einzelne Wörter, dort steht das Kopieren im Aktionsmenü.
    semantics {
        customActions = codes.map { code ->
            CustomAccessibilityAction("$label: $code") {
                copier.copy(code)
                true
            }
        }
    }.pointerInput(copier) {
        awaitEachGesture {
            val code = layout()?.codeAt(awaitFirstDown().position)
            // Bei bestehender Auswahl hebt der Tipp nur sie auf, wie beim Tipp auf Text (#131).
            if (code == null || copier.hasSelection()) return@awaitEachGesture
            // Länger gehalten gehört der Tipp der Textauswahl.
            val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
            if (up != null) {
                up.consume() // sonst öffnete derselbe Tipp das Bearbeiten
                copier.copy(code)
            }
        }
    }

private fun TextLayoutResult.codeAt(position: Offset): String? {
    val text = layoutInput.text
    // getOffsetForPosition liefert die nächste Zeichengrenze, getippt ist das Zeichen davor oder danach.
    val offset = getOffsetForPosition(position)
    val char = (offset - 1..offset).firstOrNull { it in text.indices && getBoundingBox(it).contains(position) } ?: return null
    return text.getStringAnnotations(INLINE_CODE_TAG, char, char + 1).firstOrNull()?.item
}
