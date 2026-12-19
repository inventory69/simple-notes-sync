package dev.dettmer.simplenotes.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

/** Link im Inline-Text. Nicht antippbar (Kartenvorschau, Einstellung): gleicher Look, der Tipp geht an die Karte. */
internal fun AnnotatedString.Builder.appendLink(url: String, label: String, linkColor: Color, clickable: Boolean) {
    val style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
    if (clickable) {
        withLink(LinkAnnotation.Url(url = url, styles = TextLinkStyles(style = style))) { append(label) }
    } else {
        withStyle(style) { append(label) }
    }
}
