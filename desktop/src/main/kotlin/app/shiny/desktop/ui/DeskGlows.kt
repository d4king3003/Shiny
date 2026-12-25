package app.shiny.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * The kinds of light besides the plain wave, and the places it can be kept to.
 */

enum class DeskGlow(val label: String) {
    Wave("Onda"), Line("Línea"), Snow("Nieve"), Hearts("Corazones"), Fire("Fuego"),
    Snakes("Serpientes"), Fireworks("Cohetes"), Bubbles("Burbujas"), Stars("Estrellas"),
}

enum class DeskGlowPlace(val label: String) { All("Todo"), Bottom("Abajo"), Top("Arriba"), Corners("Esquinas") }

/** A number from 0 to 1 that's always the same for [i] and [salt]. */
private fun chance(i: Int, salt: Int): Float {
    val v = sin(i * 127.1f + salt * 311.7f) * 43758.547f
    return v - kotlin.math.floor(v)
}

internal fun DrawScope.glowKind(kind: DeskGlow, p: Pulse, ink: (Float) -> Color, strength: Float) {
    val w = size.width
    val h = size.height
    val unit = minOf(w, h) / 1080f
    val t = p.seconds
    val round = 2f * (w + h)
    /** The point [turn] of the way round, [inset] in from the edge. */
    fun at(turn: Float, inset: Float): Offset {
        var d = (((turn % 1f) + 1f) % 1f) * round
        if (d < w) return Offset(d, inset)
        d -= w
        if (d < h) return Offset(w - inset, d)
        d -= h
        if (d < w) return Offset(w - d, h - inset)
        return Offset(inset, h - (d - w))
    }
    /** A place near one of the sides: [i]'s own, [deep] at most from it. */
    fun sideX(i: Int, deep: Float) = if (i % 2 == 0) chance(i, 1) * deep else w - chance(i, 1) * deep
    fun orb(c: Offset, r: Float, color: Color, alpha: Float) =
        drawCircle(Brush.radialGradient(0f to color.copy(alpha = alpha.coerceIn(0f, 1f)), 1f to color.copy(alpha = 0f), center = c, radius = r), r, c, blendMode = BlendMode.Plus)

    when (kind) {
        DeskGlow.Wave -> Unit
        DeskGlow.Line -> {
            val round13 = Brush.sweepGradient(List(13) { ink(it / 12f + t * 0.08f) })
            val inset = 6f * unit
            for ((width, alpha) in listOf(24f to 0.18f, 11f to 0.4f, 4f to 1f)) {
                drawRect(round13, Offset(inset, inset), androidx.compose.ui.geometry.Size(w - 2 * inset, h - 2 * inset), alpha = (alpha * strength).coerceAtMost(1f), style = Stroke(width * (1f + p.beat) * unit))
            }
        }
        DeskGlow.Snow -> for (i in 0 until 220) {
            val fall = (chance(i, 2) + t * (0.03f + 0.05f * chance(i, 3))) % 1f
            // Thickest at the sides; a few cross the middle.
            val x = (if (i % 6 == 0) chance(i, 1) * w else sideX(i, 190f * unit)) + sin(t + i) * 18f * unit
            val r = (2f + 4f * chance(i, 4)) * unit * (1f + 0.6f * p.beat)
            orb(Offset(x, fall * h), r * 2.2f, Color.White, strength)
            drawCircle(Color.White.copy(alpha = 0.8f * strength), r * 0.6f, Offset(x, fall * h))
        }
        DeskGlow.Hearts -> for (i in 0 until 56) {
            val life = (chance(i, 2) + t * (0.05f + 0.05f * chance(i, 3))) % 1f
            val c = Offset(sideX(i, 170f * unit) + sin(t * 1.4f + i) * 14f * unit, h * (1.05f - 1.1f * life))
            val r = (9f + 17f * chance(i, 4)) * unit * (1f + 0.45f * p.beat)
            val heart = Path().apply {
                moveTo(c.x, c.y + r)
                cubicTo(c.x - r * 1.6f, c.y, c.x - r * 0.9f, c.y - r * 1.2f, c.x, c.y - r * 0.4f)
                cubicTo(c.x + r * 0.9f, c.y - r * 1.2f, c.x + r * 1.6f, c.y, c.x, c.y + r)
                close()
            }
            drawPath(heart, ink(chance(i, 5)).copy(alpha = (sin(life * PI.toFloat()) * (0.5f + 0.5f * strength)).coerceIn(0f, 1f)))
        }
        DeskGlow.Fire -> {
            for (i in 0 until 150) {
                val life = (chance(i, 2) + t * (0.25f + 0.25f * chance(i, 3))) % 1f
                val x = chance(i, 1) * w + sin(t * 3f + i) * 12f * unit
                val rise = (110f + 190f * chance(i, 4)) * unit * (0.6f + p.body * 0.5f + p.beat)
                val flame = androidx.compose.ui.graphics.lerp(Color(0xFFFFD23B), Color(0xFFFF2A00), life)
                orb(Offset(x, h - life * rise), (55f - 40f * life) * unit, flame, (1f - life) * strength * 0.75f)
            }
            for (i in 0 until 70) {
                val life = (chance(i, 6) + t * 0.2f) % 1f
                orb(Offset(sideX(i, 90f * unit), h * (1f - life)), 7f * unit, Color(0xFFFF8A1F), (1f - life) * strength)
            }
        }
        DeskGlow.Snakes -> for (s in 0 until 6) {
            val head = s / 6f + t * 0.06f * (1f + 0.15f * (s % 3))
            fun body(j: Int): Offset {
                val turn = head - j * 0.0009f
                return at(turn, (30f + 20f * sin(turn * 150f - t * 3f)) * unit)
            }
            // Solid, thinning to the tail.
            for (j in 140 downTo 1) {
                val k = 1f - j / 150f
                drawLine(ink(s / 6f), body(j), body(j - 1), (3f + 17f * k) * unit * (1f + 0.35f * p.beat), StrokeCap.Round)
            }
            drawCircle(Color.White, 3f * unit, body(0))
        }
        DeskGlow.Fireworks -> for (i in 0 until 9) {
            val clock = t * 0.35f + i * 0.37f
            val life = clock % 1f
            val n = clock.toInt() * 9 + i
            val c = Offset(if (i % 2 == 0) (0.03f + 0.2f * chance(n, 1)) * w else (0.97f - 0.2f * chance(n, 1)) * w, (0.08f + 0.8f * chance(n, 2)) * h)
            val reach = (60f + 130f * chance(n, 3)) * unit * (1f - (1f - life) * (1f - life))
            val color = ink(chance(n, 4))
            for (j in 0 until 28) {
                val a = j / 28f * 2f * PI.toFloat()
                val dir = Offset(cos(a), sin(a))
                val drop = Offset(0f, life * life * 45f * unit)
                drawLine(color.copy(alpha = ((1f - life) * (0.4f + strength)).coerceIn(0f, 1f)), c + dir * (reach * 0.7f) + drop, c + dir * reach + drop, 3.5f * unit, StrokeCap.Round)
            }
        }
        DeskGlow.Bubbles -> for (i in 0 until 48) {
            val life = (chance(i, 2) + t * (0.04f + 0.04f * chance(i, 3))) % 1f
            val c = Offset(sideX(i, 200f * unit) + sin(t + i) * 20f * unit, h * (1.1f - 1.2f * life))
            val r = (10f + 34f * chance(i, 4)) * unit * (1f + 0.3f * p.beat)
            val color = ink(chance(i, 5))
            drawCircle(color.copy(alpha = 0.16f * strength), r, c)
            drawCircle(color.copy(alpha = 0.85f * strength), r, c, style = Stroke(2.2f * unit))
            drawCircle(Color.White.copy(alpha = 0.7f * strength), r * 0.16f, c + Offset(-r * 0.4f, -r * 0.4f))
        }
        DeskGlow.Stars -> for (i in 0 until 130) {
            val twinkle = 0.5f + 0.5f * sin(t * (2f + 3f * chance(i, 2)) + i)
            val c = at(chance(i, 1), chance(i, 3) * chance(i, 3) * 190f * unit)
            val r = (4f + 14f * chance(i, 4)) * unit * (0.5f + twinkle * 0.6f + p.beat * 0.6f)
            val color = androidx.compose.ui.graphics.lerp(ink(chance(i, 5)), Color.White, 0.45f).copy(alpha = (twinkle * (0.4f + strength)).coerceIn(0f, 1f))
            drawLine(color, c - Offset(r, 0f), c + Offset(r, 0f), 2f * unit, StrokeCap.Round)
            drawLine(color, c - Offset(0f, r), c + Offset(0f, r), 2f * unit, StrokeCap.Round)
            orb(c, r * 0.8f, color, twinkle * strength)
        }
    }
}

/** Keeps what's drawn to [place]. Needs a layer of its own, or it would cut what's beneath too. */
internal fun DrawScope.keepTo(place: DeskGlowPlace) {
    val seen = Color.Black
    val gone = Color.Transparent
    fun mask(brush: Brush) = drawRect(brush, blendMode = BlendMode.DstIn)
    when (place) {
        DeskGlowPlace.All -> Unit
        DeskGlowPlace.Bottom -> mask(Brush.verticalGradient(0.55f to gone, 0.9f to seen))
        DeskGlowPlace.Top -> mask(Brush.verticalGradient(0.1f to seen, 0.45f to gone))
        DeskGlowPlace.Corners -> {
            mask(Brush.horizontalGradient(0.1f to seen, 0.32f to gone, 0.68f to gone, 0.9f to seen))
            mask(Brush.verticalGradient(0.14f to seen, 0.4f to gone, 0.6f to gone, 0.86f to seen))
        }
    }
}
