package app.shiny.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.shiny.desktop.lyra.LyraPlace
import app.shiny.desktop.lyra.LyraState
import app.shiny.desktop.lyra.Phase
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * DJ Lyra's widget: a circle of dark glass centred on the very edge of the screen, so what shows of it is a quarter
 * in a corner, a half at the middle of an edge. At rest it's small; while she listens it opens and its waves follow
 * the voice, then it thinks, then shows the song she put on for a few seconds, and closes again. It floats over every
 * window without ever taking the focus or a click (the clicks go through to whatever is under it), and isn't in the
 * taskbar or Alt+Tab. With the widget turned off in Settings, the same circle shows inside Shiny's own window.
 */

private val RestRadius = 30.dp
private val OpenRadius = 168.dp

/** The widget's own window, over everything, on the screen and at the place chosen in Settings. */
@Composable
fun LyraWidgetWindow(app: AppServices) {
    val prefs by app.settings.prefs.collectAsState()
    if (!prefs.lyraOn || !prefs.lyraWidget || !app.lyra.ready) return
    val place = LyraPlace.of(prefs.lyraPlace)
    val devices = remember { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices }
    val bounds = (devices.getOrNull(prefs.lyraScreen) ?: devices.first()).defaultConfiguration.bounds
    // Room for the circle when it's open: as much of it as shows at this place.
    val w = if (place.corner || place.x != 0.5f) OpenRadius + 12.dp else OpenRadius * 2 + 24.dp
    val h = if (place.corner || place.y != 0.5f) OpenRadius + 12.dp else OpenRadius * 2 + 24.dp
    val x = bounds.x + ((bounds.width - w.value) * place.x)
    val y = bounds.y + ((bounds.height - h.value) * place.y)
    key(place, prefs.lyraScreen) {
        Window(
            onCloseRequest = {},
            title = "DJ Lyra",
            undecorated = true,
            transparent = true,
            resizable = false,
            focusable = false,
            alwaysOnTop = true,
            state = rememberWindowState(position = WindowPosition(x.dp, y.dp), size = DpSize(w, h)),
        ) {
            val state by app.lyra.state.collectAsState()
            LaunchedEffect(Unit) { overlay(window.windowHandle) }
            // Over a game that has made itself the top window since, she's put back on top when called.
            LaunchedEffect(state.phase) { if (state.phase == Phase.Listening) onTop(window.windowHandle) }
            LyraBubble(state, app.lyra.microphone.level.collectAsState().value, place, Modifier.fillMaxSize())
        }
    }
}

/** The circle, centred on [place]'s point of the box it's in (a corner, or the middle of an edge). */
@Composable
fun LyraBubble(state: LyraState, level: Float, place: LyraPlace, modifier: Modifier = Modifier) {
    // After she's done, the song she put on stays a few seconds before the circle closes.
    var lingering by remember { mutableStateOf(false) }
    LaunchedEffect(state.phase, state.said) {
        if (state.phase == Phase.Resting && state.said.isNotBlank()) { lingering = true; delay(4_500); lingering = false }
    }
    val open = state.phase != Phase.Resting || lingering
    val grow by animateFloatAsState(if (open) 1f else 0f, Motion.fluid(0.45f, 0.82f, 0.001f))
    val voice by animateFloatAsState(level, Motion.fluid(0.12f, 1f, 0.001f))
    var t by remember { mutableStateOf(0f) }
    LaunchedEffect(open) { if (open) { val start = withFrameNanos { it }; while (true) withFrameNanos { t = (it - start) / 1e9f } } }
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val anchor = Offset(constraints.maxWidth * place.x, constraints.maxHeight * place.y)
        val radius = with(density) { (RestRadius + (OpenRadius - RestRadius) * grow).toPx() }
        Canvas(Modifier.fillMaxSize()) {
            // Dark glass with nothing behind it to bend: the tint, and the lens's rim of light.
            drawCircle(Color.Black.copy(alpha = 0.78f), radius, anchor)
            drawCircle(Brush.radialGradient(0.82f to Color.Transparent, 1f to Color.White.copy(alpha = 0.10f), center = anchor, radius = radius), radius, anchor)
            drawCircle(LensRim, radius - 1.dp.toPx(), anchor, style = Stroke(1.5.dp.toPx()))
            // At rest, a small star of light: she's there.
            if (grow < 0.5f) {
                val inward = Offset(if (place.x == 0f) 1f else if (place.x == 1f) -1f else 0f, if (place.y == 0f) 1f else if (place.y == 1f) -1f else 0f)
                val at = anchor + inward * (RestRadius.toPx() * 0.42f)
                val a = 1f - grow * 2f
                drawCircle(Color.White.copy(alpha = 0.18f * a), 9.dp.toPx(), at)
                drawCircle(Color.White.copy(alpha = 0.9f * a), 2.6.dp.toPx(), at)
            }
        }
        if (grow > 0.35f) {
            // What she's doing, set in the part of the circle that's on the screen.
            val inside = Offset(if (place.x == 0f) 1f else if (place.x == 1f) -1f else 0f, if (place.y == 0f) 1f else if (place.y == 1f) -1f else 0f)
            val reach = radius * if (place.corner) 0.5f else 0.46f
            val centre = anchor + inside * reach
            val box = with(density) { (OpenRadius * 0.92f).toPx() }
            Box(
                Modifier.offset { IntOffset((centre.x - box / 2).roundToInt(), (centre.y - box / 2).roundToInt()) }
                    .size(with(density) { box.toDp() })
                    .graphicsLayer { alpha = ((grow - 0.35f) / 0.4f).coerceIn(0f, 1f) },
                contentAlignment = Alignment.Center,
            ) { BubbleContent(state, voice, t) }
        }
    }
}

@Composable
private fun BubbleContent(state: LyraState, voice: Float, t: Float) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        when (state.phase) {
            Phase.Listening -> {
                Waves(voice, t)
                Spacer(Modifier.height(10.dp))
                Strapline("Escuchando")
            }
            Phase.Thinking -> {
                Dots(t)
                Spacer(Modifier.height(10.dp))
                if (state.heard.isNotBlank()) Txt("«${state.heard}»", Type.Aside, Modifier.widthIn(max = 150.dp), color = Ink.Grey, maxLines = 3, align = TextAlign.Center)
                else Strapline("Pensando")
            }
            else -> {
                state.track?.let { track ->
                    Picture(track.artwork, 240, Modifier.size(64.dp), SmallShape)
                    Spacer(Modifier.height(10.dp))
                    Txt(track.title, Type.TitleSmall, Modifier.widthIn(max = 150.dp), maxLines = 2, align = TextAlign.Center)
                    Txt(track.artistLine, Type.Body, Modifier.widthIn(max = 150.dp), color = Ink.Grey, maxLines = 1, align = TextAlign.Center)
                } ?: Txt(state.said, Type.Aside, Modifier.widthIn(max = 150.dp), maxLines = 4, align = TextAlign.Center)
                state.trouble?.let { Txt(it, Type.Body, Modifier.widthIn(max = 150.dp), color = Ink.Grey, maxLines = 3, align = TextAlign.Center) }
            }
        }
    }
}

/** Five bars that rise with the voice, each a little out of step with the next. */
@Composable
private fun Waves(voice: Float, t: Float) {
    Canvas(Modifier.size(width = 74.dp, height = 40.dp)) {
        val n = 5
        val gap = size.width / n
        for (i in 0 until n) {
            val sway = 0.35f + 0.65f * ((sin(t * 7f + i * 1.3f) + 1f) / 2f)
            val h = size.height * (0.12f + 0.88f * (voice * sway).coerceIn(0f, 1f))
            val x = gap * i + gap / 2
            drawLine(Color.White, Offset(x, size.height / 2 - h / 2), Offset(x, size.height / 2 + h / 2), strokeWidth = 4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

/** Three dots lighting in turn: she's working it out. */
@Composable
private fun Dots(t: Float) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (i in 0 until 3) {
            val a = 0.25f + 0.75f * ((sin(t * 5f - i * 0.9f) + 1f) / 2f)
            Canvas(Modifier.size(7.dp)) { drawCircle(Color.White.copy(alpha = a)) }
        }
    }
}

private const val GWL_EXSTYLE = -20
private const val WS_EX_TRANSPARENT = 0x20
private const val WS_EX_TOOLWINDOW = 0x80
private const val WS_EX_LAYERED = 0x80000
private const val WS_EX_NOACTIVATE = 0x08000000

/** Windows only: the widget never takes the focus or a click, and isn't in the taskbar or Alt+Tab. */
private fun overlay(handle: Long) {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
    runCatching {
        val user = com.sun.jna.platform.win32.User32.INSTANCE
        val hwnd = com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer(handle))
        val style = user.GetWindowLong(hwnd, GWL_EXSTYLE)
        user.SetWindowLong(hwnd, GWL_EXSTYLE, style or WS_EX_TRANSPARENT or WS_EX_TOOLWINDOW or WS_EX_LAYERED or WS_EX_NOACTIVATE)
        onTop(handle)
    }
}

/** Puts the widget back at the very top, without taking the focus. */
private fun onTop(handle: Long) {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
    runCatching {
        val hwnd = com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer(handle))
        // HWND_TOPMOST; SWP_NOSIZE | SWP_NOMOVE | SWP_NOACTIVATE | SWP_SHOWWINDOW.
        com.sun.jna.platform.win32.User32.INSTANCE.SetWindowPos(hwnd, com.sun.jna.platform.win32.WinDef.HWND(com.sun.jna.Pointer(-1L)), 0, 0, 0, 0, 0x0001 or 0x0002 or 0x0010 or 0x0040)
    }
}

/** For the snapshots: the circle in each of its moments, at four places, over a grey stand-in for a game. */
@Composable
fun LyraGallery(app: AppServices, track: app.aether.core.model.Track?) {
    androidx.compose.runtime.CompositionLocalProvider(LocalApp provides app) {
        Box(Modifier.fillMaxSize().graphicsLayer { }.let { it }) {
            Canvas(Modifier.fillMaxSize()) { drawRect(Brush.linearGradient(listOf(Color(0xFF3A4048), Color(0xFF15181C)))) }
            val moments = listOf(
                LyraPlace.TopLeft to LyraState(Phase.Resting),
                LyraPlace.Top to LyraState(Phase.Listening),
                LyraPlace.Right to LyraState(Phase.Thinking, heard = "Pon la canción llamada de emergencia"),
                LyraPlace.BottomRight to LyraState(Phase.Speaking, said = "Va, aquí tienes Llamado de Emergencia de Daddy Yankee.", track = track),
            )
            for ((place, state) in moments) {
                Box(Modifier.fillMaxSize()) {
                    LyraBubble(state, if (state.phase == Phase.Listening) 0.7f else 0f, place, Modifier.fillMaxSize())
                }
            }
        }
    }
}
