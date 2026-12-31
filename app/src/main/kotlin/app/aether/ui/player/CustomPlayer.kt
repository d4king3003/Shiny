@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.SoftArt
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.DragSheet
import app.aether.core.designsystem.component.DragState
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.Pull
import app.aether.core.designsystem.component.dragsOpen
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.component.rememberDragState
import app.aether.core.designsystem.component.rememberSheetScroll
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.PlaybackState
import app.aether.core.model.PlaybackStatus
import app.aether.core.model.RepeatMode
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.lyrics.LyricsStage
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/*
 * The made-to-measure Now Playing: every part of it chosen in an editor inside the player itself, with the player
 * shown live above while it's changed. The idea (a player whose backdrop, cover, buttons, seek bar and words are each
 * picked, and whose controls are held and dragged where they should sit) comes from Mochy Music's player editor
 * (github.com/realidkroo/Mochy-Music, GPL-3.0); this is written for Shiny's own parts.
 */

/** How the made-to-measure player is put together. Each choice is an index into its list in [LookChoices]. */
data class PlayerLook(
    /** 0 the cover blurred, 1 its colours drifting, 2 a dark gradient from its colour, 3 plain black. */
    val backdrop: Int = 0,
    /** 0 a rounded square, 1 edge to edge, 2 round, 3 a record with the cover for its label. */
    val cover: Int = 0,
    /** 0 small … 3 as wide as it goes. */
    val size: Int = 2,
    /** Whether a round cover or a record turns while the music plays. */
    val spin: Boolean = true,
    /** 0 play in a white circle, 1 light (no circle), 2 ten seconds back and forward around the circle. */
    val buttons: Int = 0,
    /** 0 a hairline, 1 a thick bar, 2 a wave. */
    val seek: Int = 0,
    /** 0 the time left at the right, 1 the song's length. */
    val time: Int = 0,
    /** The big line: 0 the song, 1 the artist, 2 the album. */
    val title: Int = 0,
    /** The line under it: 0 the artist, 1 the album, 2 the song, 3 none. */
    val subtitle: Int = 0,
    /** 0 to the left, 1 centred. */
    val align: Int = 0,
    /** How far the controls were lifted from the bottom in the editor, in dp. */
    val lift: Int = 0,
) {
    fun code(): String = listOf(backdrop, cover, size, if (spin) 1 else 0, buttons, seek, time, title, subtitle, align, lift).joinToString(",")

    companion object {
        const val MaxLift = 220

        fun of(code: String): PlayerLook {
            val n = code.split(',').map { it.trim().toIntOrNull() }
            fun at(i: Int, max: Int, default: Int) = n.getOrNull(i)?.takeIf { it in 0..max } ?: default
            return PlayerLook(
                backdrop = at(0, 3, 0), cover = at(1, 3, 0), size = at(2, 3, 2), spin = at(3, 1, 1) == 1,
                buttons = at(4, 2, 0), seek = at(5, 2, 0), time = at(6, 1, 0), title = at(7, 2, 0),
                subtitle = at(8, 3, 0), align = at(9, 1, 0), lift = at(10, MaxLift, 0),
            )
        }
    }
}

/** What each choice is called in the editor, in the order of its indices. */
private object LookChoices {
    val Backdrop = listOf("Portada difuminada", "Colores en movimiento", "Degradado oscuro", "Negro")
    val Cover = listOf("Cuadrada", "A todo el ancho", "Redonda", "Disco")
    val Size = listOf("Pequeña", "Mediana", "Grande", "Máxima")
    val Spin = listOf("Quieta", "Gira")
    val Buttons = listOf("Círculo", "Ligeros", "± 10 s")
    val Seek = listOf("Línea", "Barra", "Onda")
    val Time = listOf("Tiempo restante", "Duración")
    val Title = listOf("Canción", "Artista", "Álbum")
    val Subtitle = listOf("Artista", "Álbum", "Canción", "Nada")
    val Align = listOf("Izquierda", "Centro")
}

@Composable
fun NowPlayingCustom(player: DragState, onClose: () -> Unit, menu: (@Composable () -> Unit)? = null) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val state by container.playback.state.collectAsStateWithLifecycle()
    val track = state.current ?: return
    val position by container.playback.position.collectAsStateWithLifecycle()
    val liked by container.library.isLiked(track.id).collectAsStateWithLifecycle(false)
    val code by container.settings.playerLook.collectAsStateWithLifecycle()
    val look = remember(code) { PlayerLook.of(code) }
    fun change(next: PlayerLook) = container.settings.setPlayerLook(next.code())
    val lyrics = rememberLyrics(track)
    val queueSheet = rememberDragState()
    val outputSheet = rememberDragState()
    val lyricsPane = rememberDragState(give = Pull.Give, flick = Pull.Flick)
    val insets = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues()
    var editing by remember { mutableStateOf(false) }
    BackHandler(enabled = lyricsPane.visible) { lyricsPane.hide() }
    BackHandler(enabled = editing && !lyricsPane.visible) { editing = false }
    val screen = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    SideEffect { lyricsPane.travelPx = screen }
    val lyricsScroll = rememberSheetScroll(lyricsPane)
    val playing = state.isPlaying || state.status == PlaybackStatus.BUFFERING || state.status == PlaybackStatus.LOADING
    // While editing, the player sits small at the top, live, and the editor takes the bottom.
    val small by animateFloatAsState(if (editing) 1f else 0f, spring(dampingRatio = 0.85f, stiffness = 380f), label = "edit")
    // The lift while a finger drags the controls (saved when it lets go).
    var lifting by remember { mutableFloatStateOf(-1f) }
    val lift = if (lifting >= 0f) lifting else look.lift.toFloat()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val k = 1f - 0.42f * small
                scaleX = k; scaleY = k
                transformOrigin = TransformOrigin(0.5f, 0.04f)
                if (small > 0f) { clip = true; shape = RoundedCornerShape((28 * small).dp) }
            },
        ) {
            Backdrop(look.backdrop, track)
            Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding() + 8.dp, bottom = insets.calculateBottomPadding() + 20.dp, start = 24.dp, end = 24.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Key(Glyph.Down, "Cerrar", 24.dp, onClick = onClose)
                    Spacer(Modifier.weight(1f))
                    BasicText("REPRODUCIENDO", style = Type.Label.copy(color = Ink.White.copy(alpha = 0.7f), letterSpacing = 2.sp))
                    Spacer(Modifier.weight(1f))
                    Key(Glyph.Edit, "Personalizar el reproductor", 21.dp, on = editing) { editing = !editing }
                    Key(Glyph.More, "Más", 24.dp) { actions.openMenu(track) }
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Cover(look, track, playing, maxWidth, maxHeight)
                }
                Spacer(Modifier.height(18.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (editing) Modifier
                                .border(1.dp, Color.White.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                                .pointerInput(Unit) {
                                    detectVerticalDragGestures(
                                        onDragStart = { lifting = look.lift.toFloat() },
                                        onDragEnd = { change(look.copy(lift = lifting.toInt())); lifting = -1f },
                                        onDragCancel = { lifting = -1f },
                                    ) { event, dy -> event.consume(); lifting = (lifting - dy / density).coerceIn(0f, PlayerLook.MaxLift.toFloat()) }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                            else Modifier,
                        ),
                ) {
                    Words(look, track)
                    CustomFoot(look, state, track, position, liked, playing, lyrics is Load.Ready && lyrics.value != null, onLyrics = { lyricsPane.show() }, onQueue = { queueSheet.show() }, onOutputs = { outputSheet.show() })
                    if (editing) BasicText(
                        "↕ ARRASTRA PARA SUBIR O BAJAR",
                        style = Type.Label.copy(color = Ink.White.copy(alpha = 0.6f), letterSpacing = 1.5.sp, textAlign = TextAlign.Center),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
                Spacer(Modifier.height(lift.dp))
            }
        }
        if (small > 0f) Editor(
            look,
            onChange = ::change,
            onDone = { editing = false },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .fillMaxHeight(0.42f)
                .graphicsLayer { translationY = (1f - small) * size.height; alpha = small },
        )
        DragSheet(queueSheet) { QueueSheet(state) }
        DragSheet(outputSheet, OutputSheetHeight) { OutputSheet(onLeave = { outputSheet.hide() }) }
        menu?.invoke()
        if (lyricsPane.visible) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { translationY = (1f - lyricsPane.value.coerceIn(0f, 1f)) * screen }
                    .nestedScroll(lyricsScroll)
                    .dragsOpen(lyricsPane),
            ) { LyricsStage(track, lyricsPane) }
        }
    }
}

/** What's behind everything. */
@Composable
private fun Backdrop(kind: Int, track: Track) {
    // Opaque underneath: only the blurred cover shows, never the page behind.
    Box(Modifier.fillMaxSize().background(Color.Black))
    when (kind) {
        0 -> {
            SoftArt(track.artwork, Modifier.fillMaxSize().alpha(0.7f), px = 48)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.3f), 0.5f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black.copy(alpha = 0.92f))))
        }
        1 -> {
            // A few pixels of the cover, stretched big and turning slowly: its colours drifting about.
            val drift = rememberInfiniteTransition(label = "drift")
            val turn by drift.animateFloat(0f, 360f, infiniteRepeatable(tween(48_000, easing = LinearEasing)), label = "turn")
            val breathe by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(9_000, easing = LinearEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "breathe")
            SoftArt(
                track.artwork,
                Modifier.fillMaxSize().graphicsLayer {
                    val s = 2.2f + 0.25f * breathe
                    scaleX = s; scaleY = s
                    rotationZ = turn
                }.alpha(0.95f),
                px = 6,
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.15f), 0.6f to Color.Black.copy(alpha = 0.35f), 1f to Color.Black.copy(alpha = 0.8f))))
        }
        2 -> {
            SoftArt(track.artwork, Modifier.fillMaxSize().graphicsLayer { scaleX = 3f; scaleY = 3f }, px = 4)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.25f), 0.45f to Color.Black.copy(alpha = 0.8f), 0.75f to Color.Black)))
        }
        else -> Unit
    }
}

/** The cover, as the look has it, as big as its size allows inside [w] by [h]. */
@Composable
private fun Cover(look: PlayerLook, track: Track, playing: Boolean, w: Dp, h: Dp) {
    val fraction = when (look.size) { 0 -> 0.62f; 1 -> 0.76f; 2 -> 0.88f; else -> 1f }
    val wide = look.cover == 1
    val side = min(if (wide) w + 48.dp else w * fraction, h)
    val scale by animateFloatAsState(if (playing || look.cover >= 2) 1f else 0.86f, spring(dampingRatio = 0.7f, stiffness = 300f), label = "cover")
    // The turn of a round cover or a record: about one revolution in seven seconds, only while it plays.
    var turn by remember { mutableFloatStateOf(0f) }
    val spins = look.spin && look.cover >= 2
    LaunchedEffect(playing, spins) {
        if (!playing || !spins) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            turn = (turn + (now - last) / 1_000_000_000f * 51f) % 360f
            last = now
        }
    }
    when (look.cover) {
        3 -> Box(Modifier.size(side).graphicsLayer { rotationZ = turn }, contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2
                drawCircle(Color(0xFF0B0B0D), r)
                var g = r * 0.97f
                var k = 0
                while (g > r * 0.42f) {
                    drawCircle(Color.White.copy(alpha = if (k % 7 == 0) 0.10f else 0.04f), g, style = Stroke(0.7.dp.toPx()))
                    g -= 2.6.dp.toPx(); k++
                }
                drawCircle(
                    Brush.sweepGradient(0f to Color.Transparent, 0.12f to Color.White.copy(alpha = 0.12f), 0.25f to Color.Transparent, 0.62f to Color.Transparent, 0.75f to Color.White.copy(alpha = 0.1f), 0.88f to Color.Transparent, 1f to Color.Transparent),
                    r,
                )
            }
            TreatedArtwork(track.artwork, ArtTreatment.Original, Modifier.size(side * 0.4f).clip(CircleShape), sizeHintPx = app.aether.ui.PrintPx)
            Box(Modifier.size(side * 0.035f).clip(CircleShape).background(Color(0xFF0B0B0D)))
        }
        else -> {
            val shape: Shape = when (look.cover) { 1 -> RoundedCornerShape(0.dp); 2 -> CircleShape; else -> RoundedCornerShape(14.dp) }
            TreatedArtwork(
                track.artwork,
                ArtTreatment.Original,
                Modifier
                    .then(if (wide) Modifier.requiredSize(side) else Modifier.size(side))
                    .graphicsLayer { scaleX = scale; scaleY = scale; rotationZ = if (look.cover == 2) turn else 0f }
                    .then(if (wide) Modifier else Modifier.shadow(24.dp, shape))
                    .clip(shape),
                sizeHintPx = app.aether.ui.PrintPx,
            )
        }
    }
}

/** The big line and the one under it, as the look says. */
@Composable
private fun Words(look: PlayerLook, track: Track) {
    val (name, _) = remember(track.title) { splitTitle(track.title) }
    fun line(which: Int): String? = when (which) {
        0 -> name
        1 -> track.artistLine.ifBlank { null }
        2 -> track.album?.title?.ifBlank { null }
        else -> null
    }
    val big = line(look.title) ?: name
    val small = when (look.subtitle) { 0 -> line(1); 1 -> line(2); 2 -> line(0); else -> null }?.takeIf { it != big }
    val align = if (look.align == 1) TextAlign.Center else TextAlign.Start
    BasicText(big, style = Type.TitleSmall.copy(fontSize = 24.sp, lineHeight = 28.sp, color = Ink.White, textAlign = align), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
    if (small != null) {
        Spacer(Modifier.height(4.dp))
        BasicText(small, style = Type.Body.copy(fontSize = 17.sp, color = Ink.White.copy(alpha = 0.75f), textAlign = align), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
    }
}

/** The seek bar, the play buttons and the row of keys under them, each as the look has it. */
@Composable
private fun CustomFoot(
    look: PlayerLook,
    state: PlaybackState,
    track: Track,
    position: Long,
    liked: Boolean,
    playing: Boolean,
    hasLyrics: Boolean,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onOutputs: () -> Unit,
) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val duration = state.durationMs.coerceAtLeast(1L)
    var drag by remember { mutableFloatStateOf(-1f) }
    val shown = if (drag >= 0f) drag else (position.toFloat() / duration).coerceIn(0f, 1f)
    Spacer(Modifier.height(22.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(duration) { detectTapGestures { at -> actions.playback.seekTo((at.x / size.width * duration).toLong()) } }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { at -> drag = (at.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { actions.playback.seekTo((drag * duration).toLong()); drag = -1f },
                    onDragCancel = { drag = -1f },
                ) { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
        contentAlignment = Alignment.CenterStart,
    ) { SeekBar(look.seek, shown, playing, drag >= 0f) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        BasicText(clock((shown * duration).toLong()), style = Type.Label.copy(color = Ink.White.copy(alpha = 0.7f)))
        QualityUnderBar(state.status, position)
        val right = if (look.time == 1) clock(duration) else "−" + clock((duration - (shown * duration).toLong()).coerceAtLeast(0L))
        BasicText(right, style = Type.Label.copy(color = Ink.White.copy(alpha = 0.7f)))
    }
    Spacer(Modifier.height(16.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        if (look.buttons == 2) {
            TenKey(back = true) { actions.playback.seekTo((position - 10_000).coerceAtLeast(0L)) }
            Key(Glyph.Previous, "Anterior", 22.dp) { haptics.strong(); actions.playback.previous() }
        } else Key(Glyph.Previous, "Anterior", if (look.buttons == 1) 32.dp else 26.dp) { haptics.strong(); actions.playback.previous() }
        if (look.buttons == 1) {
            Box(
                Modifier.size(72.dp).semantics { role = Role.Button; contentDescription = if (playing) "Pausar" else "Reproducir" }.clip(CircleShape).quietClick { actions.playback.toggle() },
                contentAlignment = Alignment.Center,
            ) { Icon(if (playing) Glyph.Pause else Glyph.Play, size = 40.dp, color = Color.White) }
        } else {
            Box(
                Modifier.size(64.dp).clip(CircleShape).background(Color.White)
                    .semantics { role = Role.Button; contentDescription = if (playing) "Pausar" else "Reproducir" }
                    .quietClick { actions.playback.toggle() },
                contentAlignment = Alignment.Center,
            ) { Icon(if (playing) Glyph.Pause else Glyph.Play, size = 28.dp, color = Color.Black) }
        }
        if (look.buttons == 2) {
            Key(Glyph.Next, "Siguiente", 22.dp) { haptics.strong(); actions.playback.next() }
            TenKey(back = false) { actions.playback.seekTo((position + 10_000).coerceAtMost(duration)) }
        } else Key(Glyph.Next, "Siguiente", if (look.buttons == 1) 32.dp else 26.dp) { haptics.strong(); actions.playback.next() }
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        Key(Glyph.Shuffle, "Aleatorio", 20.dp, on = state.shuffle) { actions.playback.setShuffle(!state.shuffle) }
        Key(if (liked) Glyph.HeartFilled else Glyph.Heart, "Me gusta", 20.dp, on = liked) { scope.launch { container.library.setLiked(track, !liked) } }
        Key(Glyph.Lyrics, "Letra", 20.dp, dim = !hasLyrics) { onLyrics() }
        Key(Glyph.Queue, "A continuación", 20.dp) { onQueue() }
        Key(if (state.repeat == RepeatMode.ONE) Glyph.RepeatOne else Glyph.Repeat, "Repetir", 20.dp, on = state.repeat != RepeatMode.OFF) { actions.playback.cycleRepeat() }
    }
    HeardLine(onOutputs, Modifier.padding(top = 2.dp), quality = false)
}

/** The progress line: a hairline, a thick rounded bar, or a wave that moves while the music plays. */
@Composable
private fun SeekBar(kind: Int, shown: Float, playing: Boolean, held: Boolean) {
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(kind, playing) {
        if (kind != 2 || !playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            phase = (phase + (now - last) / 1_000_000_000f * 2.4f) % (2f * PI.toFloat())
            last = now
        }
    }
    val amp by animateFloatAsState(if (kind == 2 && playing) 1f else 0f, tween(400), label = "amp")
    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
        val y = size.height / 2
        val x = size.width * shown
        when (kind) {
            1 -> {
                val t = (if (held) 10 else 7).dp.toPx()
                drawLine(Color.White.copy(alpha = 0.22f), Offset(t / 2, y), Offset(size.width - t / 2, y), strokeWidth = t, cap = StrokeCap.Round)
                if (x > 0f) drawLine(Color.White, Offset(t / 2, y), Offset(x.coerceAtLeast(t / 2), y), strokeWidth = t, cap = StrokeCap.Round)
            }
            2 -> {
                val stroke = 3.dp.toPx()
                val wave = Path()
                val a = 3.5.dp.toPx() * amp
                val len = 22.dp.toPx()
                var px = 0f
                wave.moveTo(0f, y)
                while (px <= x) {
                    wave.lineTo(px, y + a * sin(px / len * 2f * PI.toFloat() - phase))
                    px += 2f
                }
                drawPath(wave, Color.White, style = Stroke(stroke, cap = StrokeCap.Round))
                drawLine(Color.White.copy(alpha = 0.25f), Offset(x, y), Offset(size.width, y), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(Color.White, Offset(x, y - 8.dp.toPx()), Offset(x, y + 8.dp.toPx()), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            }
            else -> {
                drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx())
                drawLine(Color.White, Offset(0f, y), Offset(x, y), strokeWidth = 1.5.dp.toPx())
                drawCircle(Color.White, radius = (if (held) 6 else 4).dp.toPx(), center = Offset(x, y))
            }
        }
    }
}

/** Ten seconds back or forward: a round arrow with a 10 in it. */
@Composable
private fun TenKey(back: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).semantics { role = Role.Button; contentDescription = if (back) "Retroceder 10 segundos" else "Avanzar 10 segundos" }.clip(CircleShape).quietClick(onClick),
        contentAlignment = Alignment.Center,
    ) {
        // Drawn turning back; forward is its mirror.
        Canvas(Modifier.size(28.dp).graphicsLayer { scaleX = if (back) 1f else -1f }) {
            val s = 1.6.dp.toPx()
            val r = size.minDimension / 2 - s
            val start = -60f
            drawArc(Color.White.copy(alpha = 0.85f), start, -300f, false, Offset(s, s), androidx.compose.ui.geometry.Size(r * 2, r * 2), style = Stroke(s, cap = StrokeCap.Round))
            // The arrow's head at the open end.
            val angle = Math.toRadians(start.toDouble()).toFloat()
            val tip = Offset(center.x + r * kotlin.math.cos(angle), center.y + r * sin(angle))
            val d = 4.dp.toPx()
            drawLine(Color.White.copy(alpha = 0.85f), tip, Offset(tip.x - d, tip.y - d * 0.2f), strokeWidth = s, cap = StrokeCap.Round)
            drawLine(Color.White.copy(alpha = 0.85f), tip, Offset(tip.x - d * 0.2f, tip.y + d), strokeWidth = s, cap = StrokeCap.Round)
        }
        BasicText("10", style = Type.Label.copy(color = Color.White, fontSize = 9.sp, letterSpacing = 0.sp))
    }
}

/** The editor: four tabs of choices, each applied to the player above the moment it's touched. */
@Composable
private fun Editor(look: PlayerLook, onChange: (PlayerLook) -> Unit, onDone: () -> Unit, modifier: Modifier) {
    var tab by remember { mutableIntStateOf(0) }
    val insets = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues()
    Column(
        modifier
            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .background(Color(0xF2141416))
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(top = 14.dp, bottom = insets.calculateBottomPadding() + 10.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicText("Personalizar", style = Type.TitleSmall.copy(fontSize = 18.sp, lineHeight = 22.sp, color = Ink.White))
            Spacer(Modifier.weight(1f))
            Chip("Restablecer", false) { onChange(PlayerLook()) }
            Spacer(Modifier.width(8.dp))
            Chip("Listo", true, onDone)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.07f)).padding(3.dp)) {
            listOf("Fondo", "Portada", "Controles", "Texto").forEachIndexed { i, name ->
                val lit = i == tab
                Box(
                    Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(50)).background(if (lit) Color.White.copy(alpha = 0.2f) else Color.Transparent).quietClick { tab = i },
                    contentAlignment = Alignment.Center,
                ) { BasicText(name.uppercase(), style = Type.Label.copy(color = if (lit) Ink.White else Ink.White.copy(alpha = 0.6f), letterSpacing = 1.2.sp)) }
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            when (tab) {
                0 -> Group("Fondo", LookChoices.Backdrop, look.backdrop) { onChange(look.copy(backdrop = it)) }
                1 -> {
                    Group("Forma", LookChoices.Cover, look.cover) { onChange(look.copy(cover = it)) }
                    Group("Tamaño", LookChoices.Size, look.size) { onChange(look.copy(size = it)) }
                    if (look.cover >= 2) Group("Mientras suena", LookChoices.Spin, if (look.spin) 1 else 0) { onChange(look.copy(spin = it == 1)) }
                }
                2 -> {
                    Group("Botones", LookChoices.Buttons, look.buttons) { onChange(look.copy(buttons = it)) }
                    Group("Barra de progreso", LookChoices.Seek, look.seek) { onChange(look.copy(seek = it)) }
                    Group("A la derecha de la barra", LookChoices.Time, look.time) { onChange(look.copy(time = it)) }
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        BasicText(
                            "Arrastra los controles en la vista previa para subirlos o bajarlos.",
                            style = Type.Meta.copy(color = Ink.White.copy(alpha = 0.6f)),
                            modifier = Modifier.weight(1f),
                        )
                        if (look.lift > 0) Chip("Abajo del todo", false) { onChange(look.copy(lift = 0)) }
                    }
                }
                else -> {
                    Group("Línea grande", LookChoices.Title, look.title) { onChange(look.copy(title = it)) }
                    Group("Debajo", LookChoices.Subtitle, look.subtitle) { onChange(look.copy(subtitle = it)) }
                    Group("Alineación", LookChoices.Align, look.align) { onChange(look.copy(align = it)) }
                }
            }
        }
    }
}

/** One choice: its name, then its options in a row that scrolls sideways. */
@Composable
private fun Group(name: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    BasicText(name.uppercase(), style = Type.Label.copy(color = Ink.White.copy(alpha = 0.55f), letterSpacing = 1.5.sp), modifier = Modifier.padding(top = 12.dp, bottom = 8.dp))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, label -> Chip(label, i == selected) { onSelect(i) } }
    }
}

@Composable
private fun Chip(label: String, lit: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (lit) Color.White else Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = if (lit) 0f else 0.14f), RoundedCornerShape(50))
            .semantics { role = Role.Button }
            .quietClick(onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) { BasicText(label, style = Type.Body.copy(fontSize = 14.sp, lineHeight = 17.sp, color = if (lit) Color.Black else Ink.White)) }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
