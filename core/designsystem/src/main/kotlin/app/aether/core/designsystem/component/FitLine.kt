package app.aether.core.designsystem.component

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import app.aether.core.designsystem.theme.Ink

/**
 * A name on one line: [style]'s size, or smaller until it fits the width it's given (down to [least] of it), so a
 * long name never takes two or three lines over the picture behind it.
 */
@Composable
fun FitLine(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Ink.White, least: Float = 0.45f) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val measurer = rememberTextMeasurer()
        val room = constraints.maxWidth
        val scale = remember(text, style, room) {
            var s = 1f
            while (s > least && measurer.measure(text, style.copy(fontSize = style.fontSize * s), maxLines = 1, softWrap = false).size.width > room) s -= 0.04f
            s.coerceAtLeast(least)
        }
        Txt(text, style.copy(fontSize = style.fontSize * scale, lineHeight = style.lineHeight * scale), color = color, align = TextAlign.Center, maxLines = 1)
    }
}
