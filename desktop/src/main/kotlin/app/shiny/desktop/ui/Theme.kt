package app.shiny.desktop.ui

import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.aether.core.model.withoutEmoji
import kotlin.math.PI

/*
 * The house style, as on the phone (core:designsystem's theme): black is the room, white is
 * precious, most type is grey, and the only colour comes from the music's own covers. The same four
 * faces, from the same files.
 */

object Ink {
    val Black = Color(0xFF000000)
    val White = Color(0xFFFFFFFF)
    val Grey = Color(0xFF9A9A9A)
    val Dim = Color(0xFF5E5E5E)
    val Faint = Color(0xFF3A3A3A)
    val Charcoal = Color(0xFF0D0D0D)
    val Coal = Color(0xFF161616)
    val Hairline = Color(0x1AFFFFFF)
    val Edge = Color(0x33FFFFFF)
}

private fun face(file: String, weight: Int, italic: Boolean = false) = Font(
    resource = "font/$file",
    weight = FontWeight(weight),
    style = if (italic) FontStyle.Italic else FontStyle.Normal,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Script = FontFamily(Font(resource = "font/pinyon_script.ttf", weight = FontWeight.W400))
val Serif = FontFamily(
    face("eb_garamond.ttf", 400), face("eb_garamond.ttf", 500), face("eb_garamond.ttf", 600),
    // The heaviest two only for words sung (Verse), where a lit word has to read at a glance; as on the phone.
    face("eb_garamond.ttf", 700), face("eb_garamond.ttf", 800),
    face("eb_garamond_italic.ttf", 400, italic = true), face("eb_garamond_italic.ttf", 500, italic = true),
)
val Sans = FontFamily(face("montserrat.ttf", 400), face("montserrat.ttf", 500), face("montserrat.ttf", 600))

private val Tight = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both)

object Type {
    /** A room's own name, dramatically large. */
    val Monument = TextStyle(fontFamily = Script, fontWeight = FontWeight.W400, fontSize = 74.sp, lineHeight = 80.sp, lineHeightStyle = Tight)
    val Display = TextStyle(fontFamily = Serif, fontWeight = FontWeight.W400, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.005).em, lineHeightStyle = Tight)
    val Headline = TextStyle(fontFamily = Script, fontWeight = FontWeight.W400, fontSize = 40.sp, lineHeight = 46.sp, lineHeightStyle = Tight)

    /** A page's name: the script, or the serif's spaced capitals for a name set all in capitals. */
    fun name(name: String, script: TextStyle = Monument): TextStyle {
        val letters = name.filter(Char::isLetter)
        val capitals = letters.any(Char::isUpperCase) && letters.none(Char::isLowerCase)
        if (!capitals) return script
        return script.copy(fontFamily = Serif, fontWeight = FontWeight.W400, fontSize = script.fontSize * 0.6f, lineHeight = script.lineHeight * 0.72f, letterSpacing = 0.1.em)
    }

    val Aside = TextStyle(fontFamily = Serif, fontStyle = FontStyle.Italic, fontWeight = FontWeight.W400, fontSize = 18.sp, lineHeight = 24.sp)
    val Title = TextStyle(fontFamily = Serif, fontWeight = FontWeight.W500, fontSize = 17.5.sp, lineHeight = 22.sp)

    /** A thing's name, in the grotesk's capitals (see [Txt]). */
    val TitleSmall = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W600, fontSize = 12.5.sp, lineHeight = 17.sp, letterSpacing = 0.05.em, fontFeatureSettings = "case")
    val Body = TextStyle(fontFamily = Serif, fontWeight = FontWeight.W400, fontSize = 15.5.sp, lineHeight = 20.sp)
    val Meta = TextStyle(fontFamily = Serif, fontWeight = FontWeight.W400, fontSize = 13.5.sp, lineHeight = 18.sp)
    val Label = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W500, fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 0.14.em)
    val LabelLarge = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W500, fontSize = 11.5.sp, lineHeight = 16.sp, letterSpacing = 0.12.em)
    val Inscription = TextStyle(fontFamily = Script, fontWeight = FontWeight.W400, fontSize = 50.sp, lineHeight = 56.sp)
}

/** Motion is springs, named as Apple names them: the seconds one swing takes, and the damping. */
object Motion {
    fun <T> fluid(response: Float = 0.5f, damping: Float = 1f, threshold: T? = null) =
        spring(dampingRatio = damping, stiffness = (2f * PI.toFloat() / response).let { it * it }, visibilityThreshold = threshold)

    fun <T> snappy(threshold: T? = null) = fluid(0.38f, 0.82f, threshold)
}

/** The one way words are set. A style asking for capitals' forms (`case`) is set in capitals; emoji are left out. */
@Composable
fun Txt(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Ink.White,
    align: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    upper: Boolean = false,
) {
    val caps = upper || style.fontFeatureSettings?.contains("case") == true
    BasicText(
        text = text.withoutEmoji().let { if (caps) it.uppercase() else it },
        modifier = modifier,
        style = style.copy(color = color, textAlign = align ?: TextAlign.Unspecified),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Spaced capitals: a label, never a button. */
@Composable
fun Strapline(text: String, modifier: Modifier = Modifier, color: Color = Ink.Grey) = Txt(text, Type.Label, modifier, color = color, upper = true)

enum class Glyph { Play, Pause, Next, Previous, Shuffle, Repeat, RepeatOne, Heart, HeartFilled, Queue, Lyrics, More, Down, Back, Search, Close, Plus, Check, Download, Listen, Discover, Library, Profile, Gear, Share, Video, Forward, Edit, Trash, Mic }

private val parsed = HashMap<Glyph, Path>()

/** One of Phosphor's marks, as on the phone. */
@Composable
fun Icon(glyph: Glyph, modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = Ink.White) {
    Canvas(modifier.size(size)) {
        // The two marks Phosphor's set here has no outline for are drawn by hand, in the same hairline.
        val u = this.size.minDimension / 24f
        val hair = androidx.compose.ui.graphics.drawscope.Stroke(1.4f * u)
        if (glyph == Glyph.Profile) {
            drawCircle(color, 4.2f * u, Offset(12f * u, 8.4f * u), style = hair)
            drawArc(color, 180f, 180f, false, Offset(4.2f * u, 14.6f * u), androidx.compose.ui.geometry.Size(15.6f * u, 12f * u), style = hair)
            return@Canvas
        }
        if (glyph == Glyph.Mic) {
            // A microphone: its head, the cradle round it, and the stand.
            drawRoundRect(color, Offset(9f * u, 3f * u), androidx.compose.ui.geometry.Size(6f * u, 11f * u), androidx.compose.ui.geometry.CornerRadius(3f * u), style = hair)
            drawArc(color, 0f, 180f, false, Offset(5.5f * u, 6.5f * u), androidx.compose.ui.geometry.Size(13f * u, 11f * u), style = hair)
            drawLine(color, Offset(12f * u, 17.5f * u), Offset(12f * u, 21f * u), 1.4f * u)
            drawLine(color, Offset(8.5f * u, 21f * u), Offset(15.5f * u, 21f * u), 1.4f * u)
            return@Canvas
        }
        if (glyph == Glyph.Gear) {
            drawCircle(color, 3.2f * u, Offset(12f * u, 12f * u), style = hair)
            drawCircle(color, 7.6f * u, Offset(12f * u, 12f * u), style = hair)
            for (i in 0 until 8) {
                val a = (i * Math.PI / 4).toFloat()
                drawLine(color, Offset(12f * u + kotlin.math.cos(a) * 7.6f * u, 12f * u + kotlin.math.sin(a) * 7.6f * u), Offset(12f * u + kotlin.math.cos(a) * 10.4f * u, 12f * u + kotlin.math.sin(a) * 10.4f * u), 1.6f * u)
            }
            return@Canvas
        }
        val d = PhosphorPaths[glyph] ?: return@Canvas
        val path = parsed.getOrPut(glyph) { PathParser().parsePathString(d).toPath() }
        val k = this.size.minDimension / 256f
        scale(k, k, pivot = Offset.Zero) { drawPath(path, color) }
    }
}
