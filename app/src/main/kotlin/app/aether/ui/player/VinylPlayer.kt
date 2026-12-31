package app.aether.ui.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.SoftArt
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.DragSheet
import app.aether.core.designsystem.component.DragState
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Pull
import app.aether.core.designsystem.component.dragsOpen
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.component.rememberDragState
import app.aether.core.designsystem.component.rememberSheetScroll
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.PlaybackStatus
import app.aether.ui.LocalActions
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.lyrics.LyricsStage
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The player as a turntable: the cover is the record's label, the record turns while the music
 * plays, and the tonearm lies on it, travelling from the outer groove inward as the song goes; it
 * lifts away when paused. The foot is the same as the poster's.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NowPlayingVinyl(player: DragState, onClose: () -> Unit, menu: (@Composable () -> Unit)? = null) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val state by container.playback.state.collectAsStateWithLifecycle()
    val track = state.current ?: return
    val position by container.playback.position.collectAsStateWithLifecycle()
    val liked by container.library.isLiked(track.id).collectAsStateWithLifecycle(false)
    val lyrics = rememberLyrics(track)
    val queueSheet = rememberDragState()
    val outputSheet = rememberDragState()
    val lyricsPane = rememberDragState(give = Pull.Give, flick = Pull.Flick)
    val insets = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues()
    val (name, _) = remember(track.title) { splitTitle(track.title) }
    val playing = state.isPlaying
    val duration = state.durationMs.coerceAtLeast(1L)
    val progress = (position.toFloat() / duration).coerceIn(0f, 1f)

    BackHandler(enabled = lyricsPane.visible) { lyricsPane.hide() }
    val screen = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    SideEffect { lyricsPane.travelPx = screen }
    val lyricsScroll = rememberSheetScroll(lyricsPane)

    // The record's turn: about one revolution in seven seconds, only while it plays.
    var turn by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            turn = (turn + (now - last) / 1_000_000_000f * 51f) % 360f
            last = now
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        SoftArt(track.artwork, Modifier.fillMaxSize().alpha(0.55f), px = 48)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.5f to Color.Black.copy(alpha = 0.6f), 1f to Color.Black.copy(alpha = 0.95f))))
        Column(
            Modifier.fillMaxSize().padding(top = insets.calculateTopPadding() + 8.dp, bottom = insets.calculateBottomPadding() + 20.dp, start = 24.dp, end = 24.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Key(Glyph.Down, "Cerrar", 24.dp, onClick = onClose)
                Spacer(Modifier.weight(1f))
                BasicText("REPRODUCIENDO", style = Type.Label.copy(color = Ink.White.copy(alpha = 0.7f), letterSpacing = 2.sp))
                Spacer(Modifier.weight(1f))
                Key(Glyph.More, "Más", 24.dp) { actions.openMenu(track) }
            }
            Spacer(Modifier.weight(0.5f))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val disc = maxWidth * 0.8f
                val area = disc + 44.dp
                Box(Modifier.fillMaxWidth().height(area)) {
                    // The record: black, with its grooves, turning; the cover is its label.
                    Box(
                        Modifier.align(Alignment.BottomCenter).size(disc).graphicsLayer { rotationZ = turn },
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            val r = size.minDimension / 2
                            drawCircle(Color(0xFF0B0B0D), r)
                            var g = r * 0.97f
                            var k = 0
                            while (g > r * 0.42f) {
                                drawCircle(Color.White.copy(alpha = if (k % 7 == 0) 0.10f else 0.04f), g, style = androidx.compose.ui.graphics.drawscope.Stroke(0.7.dp.toPx()))
                                g -= 2.6.dp.toPx(); k++
                            }
                            // A sheen that turns with the record.
                            drawCircle(
                                Brush.sweepGradient(0f to Color.Transparent, 0.12f to Color.White.copy(alpha = 0.12f), 0.25f to Color.Transparent, 0.62f to Color.Transparent, 0.75f to Color.White.copy(alpha = 0.1f), 0.88f to Color.Transparent, 1f to Color.Transparent),
                                r,
                            )
                        }
                        Box(Modifier.size(disc * 0.4f).clip(CircleShape)) {
                            TreatedArtwork(track.artwork, ArtTreatment.Original, Modifier.fillMaxSize(), sizeHintPx = app.aether.ui.PrintPx)
                        }
                        Box(Modifier.size(9.dp).clip(CircleShape).background(Color(0xFF050505)))
                    }
                    // The tonearm: pivot at the top right, head on the groove that the song has reached.
                    val lift by animateFloatAsState(if (playing) 1f else 0f, tween(600), label = "arm")
                    Canvas(Modifier.fillMaxSize()) {
                        val pivot = Offset(size.width - 6.dp.toPx(), 8.dp.toPx())
                        val c = Offset(size.width / 2, size.height - disc.toPx() / 2)
                        val rr = disc.toPx() / 2
                        val arm = rr * 1.25f
                        fun head(theta: Float) = Offset(pivot.x - arm * sin(theta), pivot.y + arm * cos(theta))
                        val want = rr * (0.94f - 0.5f * progress)
                        var best = 0f
                        var bestErr = Float.MAX_VALUE
                        var t = 0f
                        while (t < 1.4f) {
                            val err = abs(hypot(head(t).x - c.x, head(t).y - c.y) - want)
                            if (err < bestErr) { bestErr = err; best = t }
                            t += 0.005f
                        }
                        val rest = best - 0.42f
                        val theta = rest + (best - rest) * lift
                        val h = head(theta)
                        drawLine(Color.White.copy(alpha = 0.85f), pivot, h, strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                        drawCircle(Color.White.copy(alpha = 0.9f), 9.dp.toPx(), pivot)
                        drawCircle(Color(0xFF1A1A1A), 4.dp.toPx(), pivot)
                        drawCircle(Color.White, 5.dp.toPx(), h)
                    }
                }
            }
            Spacer(Modifier.weight(0.4f))
            BasicText(
                name,
                style = Type.TitleSmall.copy(fontSize = 24.sp, lineHeight = 28.sp, color = Ink.White, textAlign = TextAlign.Center),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            BasicText(
                track.artistLine,
                style = Type.Body.copy(fontSize = 16.sp, color = Ink.White.copy(alpha = 0.75f), textAlign = TextAlign.Center),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(18.dp))
            PlayerFoot(state, track, position, liked, lyrics is Load.Ready && lyrics.value != null, onLyrics = { lyricsPane.show() }, onQueue = { queueSheet.show() }, onOutputs = { outputSheet.show() })
        }
        DragSheet(queueSheet) { QueueSheet(state) }
        DragSheet(outputSheet, OutputSheetHeight) { OutputSheet(onLeave = { outputSheet.hide() }) }
        menu?.invoke()
        if (lyricsPane.visible) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationY = (1f - lyricsPane.value.coerceIn(0f, 1f)) * screen }
                    .nestedScroll(lyricsScroll)
                    .dragsOpen(lyricsPane),
            ) { LyricsStage(track, lyricsPane) }
        }
    }
}
