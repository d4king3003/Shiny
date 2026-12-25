package app.shiny.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.skiaPaint
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import app.aether.core.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import kotlin.math.PI
import kotlin.math.sin

/*
 * Desktop mode's light: what the music's loudness does (the pulse), what colour it is (the cover's own),
 * and the glow round the screen's edges drawn from the two.
 */

/** The light's movement now: [beat] jumps with the kicks, [body] follows the passage's loudness, [seconds] runs while it plays. */
class Pulse(val beat: Float = 0f, val body: Float = 0f, val seconds: Float = 0f)

/** The sound card's buffer: the engine measures a block this long before it's heard. */
private const val HeardLateNanos = 180_000_000L

@Composable
fun rememberPulse(): State<Pulse> {
    val engine = LocalApp.current.player.engine
    val pulse = remember { mutableStateOf(Pulse()) }
    LaunchedEffect(engine) {
        val waiting = ArrayDeque<Pair<Long, Float>>()
        var heard = 0f
        var usual = 0f
        var peak = 0.12f
        var beat = 0f
        var body = 0f
        var seconds = 0f
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0.001f, 0.1f)
                last = now
                // Spotify's sound can't be heard from here: its light keeps a steady pulse of its own while it plays.
                val spotify = app.shiny.desktop.spotify.SpotifyHub.active
                val sound = if (spotify) app.shiny.desktop.spotify.SpotifyHub.sound.value else engine.sound.value
                val playing = sound.playing && !sound.loading
                val steady = 0.22f + 0.5f * (1f - ((now / 1e9) % 0.52 / 0.16).toFloat()).coerceAtLeast(0f)
                waiting.addLast(now to if (!playing) 0f else if (spotify) steady else engine.level.value)
                while (waiting.isNotEmpty() && now - waiting.first().first >= HeardLateNanos) heard = waiting.removeFirst().second
                // Measured against the song's own usual level and recent peak, so quiet and loud masters move alike.
                usual += (heard - usual) * (dt / 0.6f).coerceAtMost(1f)
                peak = maxOf(heard, peak - peak * dt * 0.25f, 0.05f)
                val kick = ((heard - usual) / (peak - usual).coerceAtLeast(0.02f)).coerceIn(0f, 1f)
                beat = if (kick > beat) beat + (kick - beat) * (dt / 0.03f).coerceAtMost(1f) else beat * (1f - dt / 0.22f).coerceAtLeast(0f)
                body += ((heard / peak).coerceIn(0f, 1f) - body) * (dt / 0.35f).coerceAtMost(1f)
                // Paused, it eases to a stop and then nothing is redrawn.
                if (playing) seconds += dt * (0.4f + body)
                if (playing || beat > 0.002f || body > 0.002f) pulse.value = Pulse(beat, body, seconds)
            }
        }
    }
    return pulse
}

/** Shiny is black and white where there's no music's colour to take. */
private val NoColour = listOf(Color(0xFFFFFFFF), Color(0xFFBFC6D6), Color(0xFFE8E2D8))

/** The three strongest colours of the song's cover, brightened enough to glow. */
@Composable
fun rememberCoverColours(track: Track?): List<Color> {
    val http = LocalApp.current.http
    var colours by remember { mutableStateOf(NoColour) }
    LaunchedEffect(track?.id) {
        val url = track?.artwork?.url(120)
        colours = if (url == null) NoColour else withContext(Dispatchers.IO) {
            runCatching {
                val bytes = if (url.startsWith("file:")) java.io.File(java.net.URI(url)).readBytes()
                else http.newCall(Request.Builder().url(url).build()).execute().use { it.body!!.bytes() }
                coloursOf(bytes)
            }.getOrNull() ?: NoColour
        }
    }
    return colours
}

internal fun coloursOf(bytes: ByteArray): List<Color> {
    val map = org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap().toPixelMap()
    val weight = FloatArray(24)
    val sum = Array(24) { FloatArray(3) }
    val hsb = FloatArray(3)
    val step = (map.width / 48).coerceAtLeast(1)
    for (y in 0 until map.height step step) for (x in 0 until map.width step step) {
        val c = map[x, y]
        java.awt.Color.RGBtoHSB((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), hsb)
        val w = hsb[1] * hsb[1] * hsb[2]
        if (hsb[1] < 0.22f || hsb[2] < 0.18f) continue
        val bin = (hsb[0] * 24).toInt().coerceIn(0, 23)
        weight[bin] += w
        for (i in 0..2) sum[bin][i] += hsb[i] * w
    }
    val picked = mutableListOf<Int>()
    for (bin in weight.indices.sortedByDescending { weight[it] }) {
        if (weight[bin] < 0.5f || picked.size == 3) break
        if (picked.none { val d = kotlin.math.abs(it - bin); minOf(d, 24 - d) < 3 }) picked += bin
    }
    if (picked.isEmpty()) return NoColour
    val found = picked.map { bin ->
        val (h, s, v) = sum[bin].map { it / weight[bin] }
        Color(java.awt.Color.HSBtoRGB(h, s.coerceIn(0.6f, 0.95f), v.coerceAtLeast(0.92f)))
    }
    return List(3) { found[it % found.size] }
}

/** The glow round the edges. Transparent everywhere else, so it can stand over anything. */
@Composable
fun EdgeLight(pulse: State<Pulse>, colours: List<Color>, modifier: Modifier = Modifier, kind: DeskGlow = DeskGlow.Wave, place: DeskGlowPlace = DeskGlowPlace.All) {
    val first by androidx.compose.animation.animateColorAsState(colours[0], Motion.fluid(1.4f))
    val second by androidx.compose.animation.animateColorAsState(colours[1], Motion.fluid(1.4f))
    val third by androidx.compose.animation.animateColorAsState(colours[2], Motion.fluid(1.4f))
    val palette by rememberUpdatedState(listOf(first, second, third))
    Canvas(modifier.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {
        val p = pulse.value
        val inks = palette
        val w = size.width
        val h = size.height
        val round = 2f * (w + h)
        val short = minOf(w, h)
        val depth = short * (0.018f + 0.022f * p.body + 0.05f * p.beat)
        val strength = (0.42f + 0.25f * p.body + 0.33f * p.beat).coerceAtMost(1f)

        fun colourAt(turn: Float): Color {
            val t = ((turn % 1f) + 1f) % 1f * inks.size
            val i = t.toInt() % inks.size
            return androidx.compose.ui.graphics.lerp(inks[i], inks[(i + 1) % inks.size], t - t.toInt())
        }
        /** The point [turn] of the way round the edge, clockwise from the top left. */
        fun at(turn: Float): Offset {
            var d = (((turn % 1f) + 1f) % 1f) * round
            if (d < w) return Offset(d, 0f)
            d -= w
            if (d < h) return Offset(w, d)
            d -= h
            if (d < w) return Offset(w - d, h)
            return Offset(0f, h - (d - w))
        }

        if (kind != DeskGlow.Wave) {
            glowKind(kind, p, ::colourAt, strength)
            keepTo(place)
            return@Canvas
        }

        // The steady rim: strokes along the screen's edge, blurred, so the light dies away with no border anywhere
        // (bands cut as rectangles showed their inner sides as lines that moved with the music).
        val drift = p.seconds * 0.05f
        val around = List(13) { colourAt(it / 12f + drift) }
        val sweep = androidx.compose.ui.graphics.SweepGradientShader(Offset(w / 2f, h / 2f), around, List(13) { it / 12f })
        fun glow(width: Float, blur: Float, alpha: Float) {
            val paint = androidx.compose.ui.graphics.Paint().apply {
                shader = sweep
                style = androidx.compose.ui.graphics.PaintingStyle.Stroke
                strokeWidth = width
                this.alpha = alpha.coerceIn(0f, 1f)
            }
            paint.skiaPaint.maskFilter = org.jetbrains.skia.MaskFilter.makeBlur(org.jetbrains.skia.FilterBlurMode.NORMAL, blur)
            drawContext.canvas.drawRect(0f, 0f, w, h, paint)
        }
        glow(depth * 1.3f, depth * 0.55f, strength * 0.6f)
        glow(depth * 0.55f, depth * 0.2f, strength)

        // Travelling swells of light, pushed on by the music.
        for (i in 0 until 9) {
            val turn = i / 9f + p.seconds * (0.025f + 0.006f * (i % 3)) * if (i % 2 == 0) 1f else -0.6f
            val centre = at(turn)
            val radius = depth * (1.7f + 0.7f * sin(p.seconds * 1.3f + i * 2f * PI.toFloat() / 9f))
            val ink = colourAt(turn + drift)
            drawCircle(Brush.radialGradient(0f to ink.copy(alpha = 0.55f * strength), 1f to ink.copy(alpha = 0f), center = centre, radius = radius), radius, centre, blendMode = BlendMode.Plus)
        }

        // Sparks that lift off the edge and fade.
        for (i in 0 until 60) {
            val life = (p.seconds * (0.12f + (i % 7) * 0.018f) + i * 0.618f) % 1f
            val from = at(i * 0.381966f + p.seconds * 0.008f)
            val inward = Offset(w / 2f - from.x, h / 2f - from.y).let { v -> v / v.getDistance().coerceAtLeast(1f) }
            val alpha = (1f - life) * strength * (0.35f + 0.65f * p.beat)
            drawCircle(colourAt(i * 0.2f).copy(alpha = alpha), 1.2f + (i % 3) * 0.7f, from + inward * (depth * 2.2f * life))
        }

        // A brighter heart on the very edge, soft as the rest.
        val heart = org.jetbrains.skia.Paint().apply {
            color = Color.White.copy(alpha = 0.18f + 0.45f * p.beat).toArgb()
            mode = org.jetbrains.skia.PaintMode.STROKE
            strokeWidth = 3f + 4f * p.beat
            maskFilter = org.jetbrains.skia.MaskFilter.makeBlur(org.jetbrains.skia.FilterBlurMode.NORMAL, 2f + 2f * p.beat)
        }
        drawContext.canvas.nativeCanvas.drawRect(org.jetbrains.skia.Rect.makeWH(w, h), heart)
        keepTo(place)
    }
}
