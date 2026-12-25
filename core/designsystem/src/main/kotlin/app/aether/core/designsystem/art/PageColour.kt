package app.aether.core.designsystem.art

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import app.aether.core.model.Artwork

/** True when the listener turned Color on: pictures and films in their own colour, pages tinted by theirs. */
val LocalInColour = staticCompositionLocalOf { false }

/**
 * A page's own colour, taken from its picture: [ground], dark enough for white words on it, is the
 * page's background, and [accent], bright, marks what's lit (the song playing, a lit key).
 */
data class PageColour(val ground: Color, val accent: Color, val line: Color)

/** The page colour in effect; null on a page in black and white. */
val LocalPageColour = compositionLocalOf<PageColour?> { null }

/** The page's ground: its colour when it has one, black otherwise. */
val pageGround: Color @Composable get() = LocalPageColour.current?.ground ?: Color.Black

/** The colour of [artwork], when Color is on; null otherwise or until the picture comes. Eased in as it arrives. */
@Composable
fun rememberPageColour(artwork: Artwork): PageColour? {
    if (!LocalInColour.current || artwork.isEmpty) return null
    val soft = rememberSoftArt(artwork, 40)
    val found = remember(soft) { soft?.let(::colourOf) } ?: return null
    val ground by animateColorAsState(found.ground, tween(500), label = "ground")
    val accent by animateColorAsState(found.accent, tween(500), label = "accent")
    val line by animateColorAsState(found.line, tween(500), label = "line")
    return PageColour(ground, accent, line)
}

/** The picture's main colour, weighted to its vivid parts, made into a page's ground and accent. */
fun colourOf(art: ImageBitmap): PageColour {
    val px = art.toPixelMap()
    var r = 0f; var g = 0f; var b = 0f; var w = 0f
    val hsv = FloatArray(3)
    for (y in 0 until px.height) for (x in 0 until px.width) {
        val c = px[x, y]
        android.graphics.Color.RGBToHSV((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), hsv)
        // Vivid, middling-bright pixels speak for the picture; greys and near-blacks barely count.
        val weight = 0.04f + hsv[1] * hsv[1] * (1f - kotlin.math.abs(hsv[2] - 0.6f))
        r += c.red * weight; g += c.green * weight; b += c.blue * weight; w += weight
    }
    if (w <= 0f) return PageColour(Color(0xFF101010), Color.White, Color.White.copy(alpha = 0.16f))
    android.graphics.Color.RGBToHSV((r / w * 255).toInt(), (g / w * 255).toInt(), (b / w * 255).toInt(), hsv)
    val hue = hsv[0]
    val sat = hsv[1]
    // A grey picture keeps a grey page; a colourful one a deep, quiet version of its colour.
    val ground = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, (sat * 0.85f).coerceAtMost(0.7f), 0.17f)))
    val accent = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, (sat * 0.9f).coerceIn(0f, 0.55f), 1f)))
    val line = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, (sat * 0.7f).coerceAtMost(0.5f), 0.42f))).copy(alpha = 0.7f)
    return PageColour(ground, accent, line)
}
