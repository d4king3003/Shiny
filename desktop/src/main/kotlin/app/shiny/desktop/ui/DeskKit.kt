package app.shiny.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File

/*
 * Desktop mode's own look, apart from Shiny's: Windows' sans, soft glass, and its own set of marks.
 */

private fun windowsFace(file: String, weight: FontWeight) = File(System.getenv("WINDIR") ?: "C:\\Windows", "Fonts\\$file").takeIf { it.exists() }?.let { Font(it, weight) }

internal val DeskSans: FontFamily by lazy {
    val faces = listOfNotNull(
        windowsFace("segoeui.ttf", FontWeight.Normal),
        windowsFace("seguisb.ttf", FontWeight.SemiBold),
        windowsFace("segoeuib.ttf", FontWeight.Bold),
    )
    if (faces.isEmpty()) FontFamily.SansSerif else FontFamily(faces)
}

/** The clock's face: Bahnschrift, drawn narrow and tall. */
internal val DeskDigits: FontFamily by lazy { windowsFace("bahnschrift.ttf", FontWeight.Light)?.let { FontFamily(it) } ?: DeskSans }

@Composable
internal fun DeskText(
    text: String,
    size: TextUnit,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    align: TextAlign = TextAlign.Start,
) = BasicText(text, modifier, TextStyle(fontFamily = DeskSans, fontSize = size, fontWeight = weight, color = color, textAlign = align, lineHeight = size * 1.28f), maxLines = maxLines, overflow = TextOverflow.Ellipsis)

internal val DeskRim = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.26f), 0.45f to Color.White.copy(alpha = 0.07f), 1f to Color.White.copy(alpha = 0.12f))

internal enum class DeskIcon { Back, Play, Pause, Forward, Repeat, Heart, HeartFull, Dots, Quote, Sliders, Moon, Speaker, Search, Ring, Collapse, Source, Cards, Eye, EyeOff, Refresh, Lists, Up, Down, Close, Mic, MicOff, Head, HeadOff, Leave, Chat, Screen, Automix }

@Composable
internal fun DeskMark(mark: DeskIcon, size: Dp, color: Color = Color.White.copy(alpha = 0.88f), modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { val u = this.size.minDimension / 24f; scale(u, u, Offset.Zero) { draw(mark, color) } }
}

/** A mark that can be pressed. [disc] gives it a round of glass of its own. */
@Composable
internal fun DeskKey(mark: DeskIcon, onClick: () -> Unit, mine: Dp = 20.dp, box: Dp = 38.dp, lit: Boolean = false, disc: Boolean = false, modifier: Modifier = Modifier) {
    Box(
        modifier.size(box).clip(CircleShape)
            .then(if (disc) Modifier.background(Color(0x73101214)).border(1.dp, DeskRim, CircleShape) else if (lit) Modifier.background(Color.White.copy(alpha = 0.16f)) else Modifier)
            .pressable(onClick, hover = 0.7f),
        contentAlignment = Alignment.Center,
    ) { DeskMark(mark, mine) }
}

/** The marks, drawn on a 24 by 24 square. */
private fun DrawScope.draw(mark: DeskIcon, c: Color) {
    val line = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun path(build: Path.() -> Unit) = Path().apply(build)
    fun triangle(x: Float, y: Float, w: Float, h: Float) = path { moveTo(x, y); lineTo(x + w, y + h / 2); lineTo(x, y + h); close() }
    /** Filled with its corners rounded. */
    fun solid(p: Path) { drawPath(p, c); drawPath(p, c, style = Stroke(1.4f, join = StrokeJoin.Round)) }
    when (mark) {
        DeskIcon.Play -> solid(triangle(6f, 3.5f, 15f, 17f))
        DeskIcon.Pause -> {
            drawRoundRect(c, Offset(5.5f, 3.5f), Size(4.6f, 17f), CornerRadius(1.4f))
            drawRoundRect(c, Offset(13.9f, 3.5f), Size(4.6f, 17f), CornerRadius(1.4f))
        }
        DeskIcon.Forward -> { solid(triangle(1.5f, 6f, 10.5f, 12f)); solid(triangle(12.2f, 6f, 10.5f, 12f)) }
        DeskIcon.Back -> scale(-1f, 1f, Offset(12f, 12f)) { solid(triangle(1.5f, 6f, 10.5f, 12f)); solid(triangle(12.2f, 6f, 10.5f, 12f)) }
        DeskIcon.Repeat -> {
            drawPath(path { moveTo(4f, 12f); lineTo(4f, 10f); quadraticTo(4f, 7f, 7f, 7f); lineTo(19f, 7f) }, c, style = line)
            drawPath(path { moveTo(16f, 4f); lineTo(19f, 7f); lineTo(16f, 10f) }, c, style = line)
            drawPath(path { moveTo(20f, 12f); lineTo(20f, 14f); quadraticTo(20f, 17f, 17f, 17f); lineTo(5f, 17f) }, c, style = line)
            drawPath(path { moveTo(8f, 14f); lineTo(5f, 17f); lineTo(8f, 20f) }, c, style = line)
        }
        DeskIcon.Heart, DeskIcon.HeartFull -> {
            val heart = path {
                moveTo(12f, 20f)
                cubicTo(5f, 15.5f, 3f, 12f, 3f, 8.8f); cubicTo(3f, 6f, 5f, 4.2f, 7.5f, 4.2f); cubicTo(9.5f, 4.2f, 11.2f, 5.4f, 12f, 7f)
                cubicTo(12.8f, 5.4f, 14.5f, 4.2f, 16.5f, 4.2f); cubicTo(19f, 4.2f, 21f, 6f, 21f, 8.8f); cubicTo(21f, 12f, 19f, 15.5f, 12f, 20f)
                close()
            }
            if (mark == DeskIcon.HeartFull) drawPath(heart, c)
            drawPath(heart, c, style = line)
        }
        DeskIcon.Dots -> for (x in listOf(5f, 12f, 19f)) drawCircle(c, 1.7f, Offset(x, 12f))
        DeskIcon.Quote -> {
            drawPath(path {
                moveTo(7f, 4f); lineTo(17f, 4f); quadraticTo(21f, 4f, 21f, 8f); lineTo(21f, 13f); quadraticTo(21f, 17f, 17f, 17f)
                lineTo(13f, 17f); lineTo(8.5f, 20.5f); lineTo(8.5f, 17f); lineTo(7f, 17f); quadraticTo(3f, 17f, 3f, 13f); lineTo(3f, 8f); quadraticTo(3f, 4f, 7f, 4f); close()
            }, c, style = line)
            for (x in listOf(9.3f, 14.3f)) { drawCircle(c, 1.5f, Offset(x, 9.6f)); drawLine(c, Offset(x + 1.2f, 9.8f), Offset(x - 0.4f, 13.2f), 1.4f, StrokeCap.Round) }
        }
        DeskIcon.Sliders -> listOf(6f to 15f, 12f to 8f, 18f to 13f).forEach { (x, y) ->
            drawLine(c, Offset(x, 4f), Offset(x, 20f), 1.8f, StrokeCap.Round)
            drawLine(c, Offset(x - 2.6f, y), Offset(x + 2.6f, y), 3.4f, StrokeCap.Round)
        }
        DeskIcon.Moon -> drawPath(path {
            moveTo(14.5f, 3.5f); cubicTo(9f, 5f, 7.5f, 12f, 11f, 15.5f); cubicTo(13.5f, 18f, 17.5f, 18f, 20.5f, 15.5f)
            cubicTo(19.5f, 19f, 16f, 21f, 12.5f, 21f); cubicTo(7.5f, 21f, 3.5f, 17f, 3.5f, 12f); cubicTo(3.5f, 7.5f, 7.5f, 3.5f, 14.5f, 3.5f); close()
        }, c)
        DeskIcon.Speaker -> {
            solid(path { moveTo(3.5f, 9f); lineTo(7f, 9f); lineTo(12f, 4.8f); lineTo(12f, 19.2f); lineTo(7f, 15f); lineTo(3.5f, 15f); close() })
            drawArc(c, -45f, 90f, false, Offset(9.5f, 7.5f), Size(9f, 9f), style = line)
            drawArc(c, -48f, 96f, false, Offset(7f, 4.5f), Size(15f, 15f), style = line)
        }
        DeskIcon.Search -> { drawCircle(c, 6.3f, Offset(10.5f, 10.5f), style = Stroke(2.2f)); drawLine(c, Offset(15.2f, 15.2f), Offset(20f, 20f), 2.4f, StrokeCap.Round) }
        DeskIcon.Ring -> { drawCircle(c, 9f, Offset(12f, 12f), style = line); drawCircle(c, 4.8f, Offset(12f, 12f), style = line); drawCircle(c, 1.6f, Offset(12f, 12f)) }
        DeskIcon.Collapse -> {
            drawLine(c, Offset(4.5f, 4.5f), Offset(10f, 10f), 2f, StrokeCap.Round)
            drawPath(path { moveTo(10.2f, 5f); lineTo(10.2f, 10.2f); lineTo(5f, 10.2f) }, c, style = line)
            drawLine(c, Offset(19.5f, 19.5f), Offset(14f, 14f), 2f, StrokeCap.Round)
            drawPath(path { moveTo(13.8f, 19f); lineTo(13.8f, 13.8f); lineTo(19f, 13.8f) }, c, style = line)
        }
        DeskIcon.Cards -> {
            drawRoundRect(c, Offset(7f, 4.5f), Size(10f, 15f), CornerRadius(2f), style = line)
            drawLine(c, Offset(3.5f, 7f), Offset(3.5f, 17f), 1.8f, StrokeCap.Round)
            drawLine(c, Offset(20.5f, 7f), Offset(20.5f, 17f), 1.8f, StrokeCap.Round)
        }
        DeskIcon.Eye, DeskIcon.EyeOff -> {
            drawPath(path { moveTo(2.5f, 12f); quadraticTo(12f, 1.5f, 21.5f, 12f); quadraticTo(12f, 22.5f, 2.5f, 12f); close() }, c, style = line)
            drawCircle(c, 3.2f, Offset(12f, 12f), style = line)
            if (mark == DeskIcon.EyeOff) drawLine(c, Offset(4f, 3.5f), Offset(20f, 20.5f), 2f, StrokeCap.Round)
        }
        DeskIcon.Refresh -> {
            drawArc(c, -40f, 290f, false, Offset(4.5f, 4.5f), Size(15f, 15f), style = line)
            drawPath(path { moveTo(19.5f, 3.5f); lineTo(18f, 7.5f); lineTo(14f, 6.5f) }, c, style = line)
        }
        DeskIcon.Lists -> for (y in listOf(6f, 12f, 18f)) { drawCircle(c, 1.5f, Offset(4.5f, y)); drawLine(c, Offset(9f, y), Offset(20f, y), 2f, StrokeCap.Round) }
        DeskIcon.Up -> drawPath(path { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) }, c, style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        DeskIcon.Down -> drawPath(path { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) }, c, style = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        DeskIcon.Close -> { drawLine(c, Offset(6.5f, 6.5f), Offset(17.5f, 17.5f), 2.4f, StrokeCap.Round); drawLine(c, Offset(17.5f, 6.5f), Offset(6.5f, 17.5f), 2.4f, StrokeCap.Round) }
        DeskIcon.Mic, DeskIcon.MicOff -> {
            drawRoundRect(c, Offset(9f, 2.5f), Size(6f, 12f), CornerRadius(3f))
            drawArc(c, 0f, 180f, false, Offset(5.5f, 5f), Size(13f, 13f), style = line)
            drawLine(c, Offset(12f, 18f), Offset(12f, 21.5f), 2f, StrokeCap.Round)
            if (mark == DeskIcon.MicOff) drawLine(c, Offset(4f, 3.5f), Offset(20f, 20.5f), 2.2f, StrokeCap.Round)
        }
        DeskIcon.Head, DeskIcon.HeadOff, DeskIcon.Chat -> {
            drawArc(c, 180f, 180f, false, Offset(4f, 4f), Size(16f, 16f), style = line)
            drawRoundRect(c, Offset(3f, 12f), Size(5f, 8f), CornerRadius(2f))
            drawRoundRect(c, Offset(16f, 12f), Size(5f, 8f), CornerRadius(2f))
            if (mark == DeskIcon.HeadOff) drawLine(c, Offset(4f, 3.5f), Offset(20f, 20.5f), 2.2f, StrokeCap.Round)
            // The panel's own key: a headset with a voice in it.
            if (mark == DeskIcon.Chat) drawCircle(c, 2f, Offset(12f, 14f))
        }
        DeskIcon.Leave -> solid(path {
            moveTo(2.5f, 14.5f); quadraticTo(12f, 5.5f, 21.5f, 14.5f); lineTo(19f, 17.5f); lineTo(15.5f, 15.5f); lineTo(15.5f, 12.5f)
            quadraticTo(12f, 11.3f, 8.5f, 12.5f); lineTo(8.5f, 15.5f); lineTo(5f, 17.5f); close()
        })
        // Two rings, one over the other: two songs mixed.
        DeskIcon.Automix -> {
            drawCircle(c, 5.8f, Offset(8.6f, 12f), style = line)
            drawCircle(c, 5.8f, Offset(15.4f, 12f), style = line)
        }
        DeskIcon.Screen -> {
            drawRoundRect(c, Offset(2.5f, 4.5f), Size(19f, 12.5f), CornerRadius(2f), style = line)
            drawLine(c, Offset(8f, 20.5f), Offset(16f, 20.5f), 1.8f, StrokeCap.Round)
            drawPath(path { moveTo(8.8f, 11.2f); lineTo(12f, 8f); lineTo(15.2f, 11.2f) }, c, style = line)
            drawLine(c, Offset(12f, 8.4f), Offset(12f, 14f), 1.8f, StrokeCap.Round)
        }
        DeskIcon.Source -> {
            drawCircle(Color(0xFFFF0A3C), 11.5f, Offset(12f, 12f))
            drawCircle(Color.White, 6.2f, Offset(12f, 12f), style = Stroke(1.3f))
            drawPath(triangle(10.2f, 8.8f, 5.4f, 6.4f), Color.White)
        }
    }
}

/** The clock's date line and digits are set with these. */
internal val DeskDateSize = 17.sp
