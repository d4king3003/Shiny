package app.aether.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.core.spring
import androidx.compose.animation.togetherWith
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.SoftArt
import app.aether.core.designsystem.art.TreatedArtwork
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.draw.drawWithContent
import app.aether.core.designsystem.component.DragState
import app.aether.core.designsystem.component.DragSheet
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.dragsOpen
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.component.rememberDragState
import app.aether.core.designsystem.component.rememberSheetScroll
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.PlaybackStatus
import app.aether.core.model.RepeatMode
import app.aether.ui.LocalActions
import app.aether.ui.Route
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.lyrics.LyricsStage
import kotlinx.coroutines.launch

/**
 * The player as a poster: the cover across the whole top of the glass, melting into its own colours
 * blurred below; the name and artist at the left with a round "more" beside them, the line being
 * sung, a rounded progress bar, big bare transport marks, the phone's volume, and the small keys.
 * Pull down to leave, like the other players.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NowPlayingMinimal(player: DragState, onClose: () -> Unit, menu: (@Composable () -> Unit)? = null) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val haptics = LocalHaptics.current
    val state by container.playback.state.collectAsStateWithLifecycle()
    val track = state.current ?: return
    val position by container.playback.position.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val liked by container.library.isLiked(track.id).collectAsStateWithLifecycle(false)
    val lyrics = rememberLyrics(track)
    val queueSheet = rememberDragState()
    val outputSheet = rememberDragState()
    val lyricsPane = rememberDragState(give = app.aether.core.designsystem.component.Pull.Give, flick = app.aether.core.designsystem.component.Pull.Flick)
    val insets = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues()
    val (name, aside) = remember(track.title) { splitTitle(track.title) }

    BackHandler(enabled = lyricsPane.visible) { lyricsPane.hide() }
    val screen = with(LocalDensity.current) { androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp.toPx() }
    androidx.compose.runtime.SideEffect { lyricsPane.travelPx = screen }
    val lyricsScroll = rememberSheetScroll(lyricsPane)

    val playing = state.isPlaying || state.status == PlaybackStatus.BUFFERING || state.status == PlaybackStatus.LOADING
    val duration = state.durationMs.coerceAtLeast(1L)
    var drag by remember { mutableFloatStateOf(-1f) }
    val shown = if (drag >= 0f) drag else (position.toFloat() / duration).coerceIn(0f, 1f)
    // What the middle shows: the cover (0), the words (1) or what's next (2), as BitChord's keys open them.
    var pane by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    BackHandler(enabled = pane != 0) { pane = 0 }
    // How far the cover has gone into the corner: a spring, so it flies there and settles.
    val opened by androidx.compose.animation.core.animateFloatAsState(
        if (pane == 0) 0f else 1f,
        spring(dampingRatio = 0.86f, stiffness = 260f),
        label = "pane",
    )
    val autoplay by container.settings.autoplay.collectAsStateWithLifecycle()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        SoftArt(track.artwork, Modifier.fillMaxSize(), px = 48)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)))
        // A little shade at the top so the status bar and the handle read over any cover.
        Box(Modifier.fillMaxWidth().height(insets.calculateTopPadding() + 90.dp).graphicsLayer { alpha = 1f - opened }.background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent))))
        // The cover, sharp, from the very top of the glass at its full width, melting into the colour
        // below. When the words or the list open it flies into the corner of the song's small head,
        // shrinking and rounding as it goes (its place there is kept empty for it), and back again.
        val density = LocalDensity.current
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val full = constraints.maxWidth.toFloat()
            val thumb = with(density) { 56.dp.toPx() }
            val toX = with(density) { 28.dp.toPx() }
            val toY = with(density) { insets.calculateTopPadding().toPx() + 44.dp.toPx() }
            val round = with(density) { 10.dp.toPx() }
            TreatedArtwork(
                track.artwork,
                ArtTreatment.Original,
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .graphicsLayer {
                        val t = opened
                        val s = 1f + (thumb / full - 1f) * t
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                        scaleX = s; scaleY = s
                        translationX = toX * t
                        translationY = toY * t
                        // Measured in the cover's own size, so a corner that reads 10 dp once it is small.
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(((round * t) / s).coerceAtLeast(0f))
                        clip = true
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        // The melt at its foot goes as it flies: small, the cover is whole.
                        drawRect(Brush.verticalGradient(0f to Color.Black, 0.62f to Color.Black, 1f to Color.Black.copy(alpha = opened)), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    }
                    .then(if (pane != 0) Modifier.quietClick { pane = 0 } else Modifier),
                sizeHintPx = app.aether.ui.PrintPx,
            )
        }
        Column(
            Modifier.fillMaxSize().padding(top = insets.calculateTopPadding() + 4.dp, bottom = insets.calculateBottomPadding() + 12.dp, start = 28.dp, end = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The handle: touch it to close (or pull the page down).
            Box(Modifier.size(width = 64.dp, height = 28.dp).quietClick(onClose), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 40.dp, height = 5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.85f)))
            }
            val more: @Composable () -> Unit = {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))
                        .semantics { role = Role.Button; contentDescription = "Más" }
                        .quietClick { actions.openMenu(track) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Glyph.More, size = 20.dp, color = Color.White) }
            }
            val toAlbum = if (track.album?.id != null) Modifier.quietClick { track.album?.id?.let { actions.go(Route.Album(it)) } } else Modifier
            val toArtist = Modifier.quietClick { track.artists.firstOrNull { it.id != null }?.id?.let { actions.go(Route.Artist(it)) } }
            androidx.compose.animation.AnimatedContent(
                pane,
                Modifier.weight(1f),
                transitionSpec = {
                    // What comes rises a little into place as it appears; what goes just fades, quickly.
                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(320, delayMillis = 90)) +
                        androidx.compose.animation.slideInVertically(spring(dampingRatio = 0.85f, stiffness = 300f)) { it / 7 })
                        .togetherWith(androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
                },
                label = "middle",
            ) { shownPane ->
                Column(Modifier.fillMaxSize()) {
                    if (shownPane == 0) {
                        BasicText(
                            track.album?.title?.let { "Reproduciendo de $it" } ?: "Reproduciendo",
                            style = Sans.copy(fontSize = 14.sp, color = Color.White.copy(alpha = 0.9f), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            // The album's name opens the album.
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).then(toAlbum),
                        )
                        Spacer(Modifier.weight(1f))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                BasicText(name, style = Sans.copy(fontSize = 24.sp, lineHeight = 28.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = toAlbum)
                                BasicText(track.artistLine, style = Sans.copy(fontSize = 24.sp, lineHeight = 28.sp, color = Color.White.copy(alpha = 0.72f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = toArtist)
                            }
                            Spacer(Modifier.size(12.dp))
                            // "More", and under it the analysis of the file when the song is one on the phone.
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                more()
                                AnalysisKey(track)
                            }
                        }
                        Spacer(Modifier.height(22.dp))
                        // The line being sung, and a chevron: touch it for all the words.
                        app.aether.ui.lyrics.SungLine(track, onOpen = { pane = 1 })
                    } else {
                        // The song's head made small: the cover in a corner, the name beside it, "more" at the right.
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            // The flying cover lands here.
                            Spacer(Modifier.size(56.dp))
                            Spacer(Modifier.size(14.dp))
                            Column(Modifier.weight(1f)) {
                                BasicText(name, style = Sans.copy(fontSize = 16.sp, lineHeight = 20.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = toAlbum)
                                BasicText(track.artistLine, style = Sans.copy(fontSize = 16.sp, lineHeight = 20.sp, color = Color.White.copy(alpha = 0.72f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = toArtist)
                            }
                            Spacer(Modifier.size(12.dp))
                            more()
                        }
                        Box(Modifier.weight(1f).fillMaxWidth().layout { measurable, constraints ->
                            // The page reaches the screen's sides, past the player's margins, as the words set their own.
                            val extra = 28.dp.roundToPx()
                            val w = constraints.maxWidth + extra * 2
                            val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                            layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
                        }) {
                            if (shownPane == 1) app.aether.ui.lyrics.InlineLyrics(track, Modifier.fillMaxSize())
                            else QueueList(state, autoplay, onAutoplay = { container.settings.setAutoplay(!autoplay) })
                        }
                        if (shownPane == 2) {
                            Spacer(Modifier.height(6.dp))
                            app.aether.ui.lyrics.SungLine(track, onOpen = { pane = 1 })
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            // The progress: a rounded bar that swells while the finger is on it.
            val thick by androidx.compose.animation.core.animateDpAsState(if (drag >= 0f) 12.dp else 7.dp, label = "bar")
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
            ) {
                Canvas(Modifier.fillMaxWidth().height(thick)) {
                    val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                    drawRoundRect(Color.White.copy(alpha = 0.3f), cornerRadius = r)
                    drawRoundRect(Color.White.copy(alpha = 0.85f), size = size.copy(width = (size.width * shown).coerceAtLeast(size.height)), cornerRadius = r)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                BasicText(clockOf((shown * duration).toLong()), style = Sans.copy(fontSize = 14.sp, color = Color.White.copy(alpha = 0.75f)))
                QualityUnderBar(state.status, position)
                BasicText("-" + clockOf((duration - (shown * duration).toLong()).coerceAtLeast(0L)), style = Sans.copy(fontSize = 14.sp, color = Color.White.copy(alpha = 0.75f)))
            }
            state.error?.let { RetryLine(it) { actions.playback.retry() } }
            Spacer(Modifier.height(26.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                Transport(TransportMark.Back, "Anterior") { haptics.strong(); actions.playback.previous() }
                Transport(if (playing) TransportMark.Pause else TransportMark.Play, if (playing) "Pausar" else "Reproducir") { actions.playback.toggle() }
                Transport(TransportMark.Ahead, "Siguiente") { haptics.strong(); actions.playback.next() }
            }
            Spacer(Modifier.height(26.dp))
            VolumeBar()
            Spacer(Modifier.height(22.dp))
            if (pane == 2) {
                // With the list open, the keys that shape it sit between the two pane keys, as one pill.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    LitKey(Glyph.Lyrics, "Letra", lit = false) { pane = 1 }
                    Row(Modifier.weight(1f).padding(horizontal = 10.dp).height(56.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f))) {
                        Segment(Modifier.weight(1f), "Aleatorio", lit = state.shuffle, { actions.playback.setShuffle(!state.shuffle) }) { Icon(Glyph.Shuffle, size = 24.dp, color = Color.White) }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.18f)))
                        Segment(Modifier.weight(1f), "Repetir", lit = state.repeat != RepeatMode.OFF, { actions.playback.cycleRepeat() }) {
                            Icon(if (state.repeat == RepeatMode.ONE) Glyph.RepeatOne else Glyph.Repeat, size = 24.dp, color = Color.White)
                        }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.18f)))
                        Segment(Modifier.weight(1f), "Reproducción automática", lit = autoplay, { container.settings.setAutoplay(!autoplay) }) {
                            BasicText("∞", style = Sans.copy(fontSize = 30.sp, lineHeight = 30.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                        }
                    }
                    LitKey(Glyph.Queue, "A continuación", lit = true) { pane = 0 }
                }
            } else Row(Modifier.fillMaxWidth().padding(horizontal = 36.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                // Shuffle and repeat live in the list's own keys (opened from A continuación): not here twice.
                LitKey(Glyph.Lyrics, "Letra", lit = pane == 1) { pane = if (pane == 1) 0 else 1 }
                Key(if (liked) Glyph.HeartFilled else Glyph.Heart, "Me gusta", 26.dp, on = liked) { scope.launch { container.library.setLiked(track, !liked) } }
                LitKey(Glyph.Queue, "A continuación", lit = pane == 2) { pane = if (pane == 2) 0 else 2 }
            }
            Spacer(Modifier.height(6.dp))
            HeardLine({ outputSheet.show() }, quality = false)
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

/** The foot every player shares: the progress line with its times, the transport, and the row of small keys. */
@Composable
internal fun PlayerFoot(
    state: app.aether.core.model.PlaybackState,
    track: app.aether.core.model.Track,
    position: Long,
    liked: Boolean,
    hasLyrics: Boolean,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onOutputs: () -> Unit,
) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val haptics = LocalHaptics.current
    val scope = rememberCoroutineScope()
    val playing = state.isPlaying || state.status == PlaybackStatus.BUFFERING || state.status == PlaybackStatus.LOADING
    val duration = state.durationMs.coerceAtLeast(1L)
    var drag by remember { mutableFloatStateOf(-1f) }
    val shown = if (drag >= 0f) drag else (position.toFloat() / duration).coerceIn(0f, 1f)
    Column {
    Spacer(Modifier.height(28.dp))
    // The progress: one hairline, a point on it. Touch or drag anywhere along it.
    Box(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(duration) {
                detectTapGestures { at -> actions.playback.seekTo((at.x / size.width * duration).toLong()) }
            }
            .pointerInput(duration) {
                detectHorizontalDragGestures(
                    onDragStart = { at -> drag = (at.x / size.width).coerceIn(0f, 1f) },
                    onDragEnd = { actions.playback.seekTo((drag * duration).toLong()); drag = -1f },
                    onDragCancel = { drag = -1f },
                ) { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val y = size.height / 2
            drawLine(Color.White.copy(alpha = 0.25f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx())
            drawLine(Color.White, Offset(0f, y), Offset(size.width * shown, y), strokeWidth = 1.5.dp.toPx())
            drawCircle(Color.White, radius = 4.dp.toPx(), center = Offset(size.width * shown, y))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        BasicText(clockOf((shown * duration).toLong()), style = Type.Label.copy(color = Ink.White.copy(alpha = 0.7f)))
        QualityUnderBar(state.status, position)
        BasicText("−" + clockOf((duration - (shown * duration).toLong()).coerceAtLeast(0L)), style = Type.Label.copy(color = Ink.White.copy(alpha = 0.7f)))
    }
    state.error?.let { RetryLine(it) { actions.playback.retry() } }
    Spacer(Modifier.height(18.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        Key(Glyph.Previous, "Anterior", 26.dp) { haptics.strong(); actions.playback.previous() }
        Box(
            Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(Color.White)
                .semantics { role = Role.Button; contentDescription = if (playing) "Pausar" else "Reproducir" }
                .quietClick { actions.playback.toggle() },
            contentAlignment = Alignment.Center,
        ) { Icon(if (playing) Glyph.Pause else Glyph.Play, size = 28.dp, color = Color.Black) }
        Key(Glyph.Next, "Siguiente", 26.dp) { haptics.strong(); actions.playback.next() }
    }
    Spacer(Modifier.height(18.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        Key(Glyph.Shuffle, "Aleatorio", 20.dp, on = state.shuffle) { actions.playback.setShuffle(!state.shuffle) }
        Key(if (liked) Glyph.HeartFilled else Glyph.Heart, "Me gusta", 20.dp, on = liked) { scope.launch { container.library.setLiked(track, !liked) } }
        Key(Glyph.Lyrics, "Letra", 20.dp, dim = !hasLyrics) { onLyrics() }
        Key(Glyph.Queue, "A continuación", 20.dp) { onQueue() }
        Key(if (state.repeat == RepeatMode.ONE) Glyph.RepeatOne else Glyph.Repeat, "Repetir", 20.dp, on = state.repeat != RepeatMode.OFF) { actions.playback.cycleRepeat() }
    }
    HeardLine(onOutputs, Modifier.padding(top = 2.dp), quality = false)
    }
}

@Composable
internal fun Key(glyph: Glyph, label: String, size: androidx.compose.ui.unit.Dp, on: Boolean = false, dim: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .semantics { role = Role.Button; contentDescription = label }
            .clip(CircleShape)
            .quietClick(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(glyph, size = size, color = when { on -> Ink.White; dim -> Ink.Dim; else -> Ink.White.copy(alpha = 0.8f) })
    }
}

/** The poster's own letter: the phone's plain sans, as on the players it takes after. */
private val Sans = Type.Body.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif)

/** One part of the pill of keys under the list: lit, a lighter ground; dim marks when it's off. */
@Composable
private fun Segment(modifier: Modifier, label: String, lit: Boolean, onClick: () -> Unit, mark: @Composable () -> Unit) {
    val ground by androidx.compose.animation.animateColorAsState(if (lit) Color.White.copy(alpha = 0.24f) else Color.Transparent, label = "seg")
    Box(
        modifier.fillMaxHeight().background(ground)
            .semantics { role = Role.Button; contentDescription = label }
            .quietClick(onClick)
            .graphicsLayer { alpha = if (lit) 1f else 0.62f },
        contentAlignment = Alignment.Center,
    ) { mark() }
}

/**
 * What's next, as BitChord lists it: "Cola", the autoplay row (∞, touch to turn it on or off), then
 * each song to come with its cover, name and artist, and a grip at the right to carry it up or down.
 * Touch a song to play it. The list melts away at its top and foot.
 */
@Composable
private fun QueueList(state: app.aether.core.model.PlaybackState, autoplay: Boolean, onAutoplay: () -> Unit) {
    val actions = LocalActions.current
    val haptics = LocalHaptics.current
    val density = LocalDensity.current
    val first = state.index + 1
    val songs = state.queue.drop(first.coerceAtLeast(0))
    val keys = remember(songs) {
        val seen = HashMap<String, Int>()
        songs.map { t -> val n = seen.merge(t.id.value, 1, Int::plus)!!; "${t.id.value}#$n" }
    }
    val rowPx = with(density) { 64.dp.toPx() }
    val keysNow by androidx.compose.runtime.rememberUpdatedState(keys)
    val scope = rememberCoroutineScope()
    val queueNow by androidx.compose.runtime.rememberUpdatedState(state.queue)
    androidx.compose.foundation.lazy.LazyColumn(
        Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.06f to Color.Black, 0.88f to Color.Black, 1f to Color.Transparent), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
            },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 28.dp, end = 20.dp, top = 14.dp, bottom = 24.dp),
    ) {
        item("head") {
            Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText("Cola", style = Sans.copy(fontSize = 21.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), modifier = Modifier.weight(1f))
                if (songs.isNotEmpty()) BasicText(
                    "Borrar",
                    style = Sans.copy(fontSize = 16.sp, color = Color.White.copy(alpha = 0.6f)),
                    modifier = Modifier.padding(end = 8.dp).quietClick { actions.playback.clearUpcoming() },
                )
            }
        }
        item("autoplay") {
            Row(Modifier.fillMaxWidth().quietClick(onAutoplay).padding(bottom = 18.dp).graphicsLayer { alpha = if (autoplay) 1f else 0.5f }, verticalAlignment = Alignment.CenterVertically) {
                BasicText("∞", style = Sans.copy(fontSize = 22.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
                Spacer(Modifier.size(16.dp))
                Column(Modifier.weight(1f)) {
                    BasicText("Reproducción automática", style = Sans.copy(fontSize = 16.sp, lineHeight = 20.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold))
                    BasicText(
                        if (autoplay) "Música similar elegida para reproducirse a continuación" else "Desactivada: la música se detiene al final de la cola",
                        style = Sans.copy(fontSize = 13.sp, lineHeight = 17.sp, color = Color.White.copy(alpha = 0.6f)),
                    )
                }
            }
        }
        items(songs.size, key = { keys[it] }) { i ->
            val t = songs[i]
            val (title, _) = remember(t.title) { splitTitle(t.title) }
            val key = keys[i]
            var carry by remember { mutableFloatStateOf(0f) }
            val lifted by androidx.compose.animation.core.animateFloatAsState(if (carry != 0f) 1f else 0f, label = "lift")
            // Slid aside: past a third of the width it leaves the queue; short of that it springs back.
            val slide = remember { androidx.compose.animation.core.Animatable(0f) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .animateItem()
                    .zIndex(if (carry != 0f) 1f else 0f),
            ) {
                // Under the song, revealed as it slides: where it goes.
                Box(
                    Modifier.fillMaxSize().padding(vertical = 4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                        .graphicsLayer { alpha = (kotlin.math.abs(slide.value) / (size.width * 0.35f)).coerceIn(0f, 1f) }
                        .background(Color(0xFFE5484D)),
                    contentAlignment = if (slide.value < 0f) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    BasicText("Quitar", style = Sans.copy(fontSize = 15.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), modifier = Modifier.padding(horizontal = 20.dp))
                }
            Row(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationX = slide.value; translationY = carry; scaleX = 1f + 0.03f * lifted; scaleY = scaleX; shadowElevation = 12f * lifted }
                    .pointerInput(key) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                val w = size.width.toFloat()
                                scope.launch {
                                    if (kotlin.math.abs(slide.value) > w * 0.35f) {
                                        haptics.strong()
                                        slide.animateTo(if (slide.value < 0f) -w else w, androidx.compose.animation.core.tween(180))
                                        keysNow.indexOf(key).takeIf { it >= 0 }?.let { actions.playback.remove(first + it) }
                                    } else slide.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 500f))
                                }
                            },
                            onDragCancel = { scope.launch { slide.animateTo(0f) } },
                        ) { change, dx ->
                            change.consume()
                            scope.launch { slide.snapTo(slide.value + dx) }
                        }
                    }
                    .quietClick { actions.playback.skipTo(first + i) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TreatedArtwork(t.artwork, ArtTreatment.Original, Modifier.size(50.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)), sizeHintPx = 200)
                Spacer(Modifier.size(16.dp))
                Column(Modifier.weight(1f)) {
                    BasicText(title, style = Sans.copy(fontSize = 16.sp, lineHeight = 20.sp, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(t.artistLine, style = Sans.copy(fontSize = 14.sp, lineHeight = 18.sp, color = Color.White.copy(alpha = 0.6f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // The grip: carried up or down, the song changes places a row at a time.
                Box(
                    Modifier
                        .size(48.dp)
                        .semantics { contentDescription = "Mover" }
                        .pointerInput(key) {
                            detectVerticalDragGestures(
                                onDragStart = { haptics.strong() },
                                onDragEnd = { carry = 0f },
                                onDragCancel = { carry = 0f },
                            ) { change, dy ->
                                change.consume()
                                carry += dy
                                val now = keysNow.indexOf(key).let { if (it < 0) return@detectVerticalDragGestures else first + it }
                                when {
                                    carry > rowPx * 0.6f && now < queueNow.lastIndex -> { actions.playback.move(now, now + 1); carry -= rowPx; haptics.tick() }
                                    carry < -rowPx * 0.6f && now > first -> { actions.playback.move(now, now - 1); carry += rowPx; haptics.tick() }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(width = 22.dp, height = 10.dp)) {
                        val w = 2.5.dp.toPx()
                        drawLine(Color.White.copy(alpha = 0.55f), Offset(0f, w / 2), Offset(size.width, w / 2), w, androidx.compose.ui.graphics.StrokeCap.Round)
                        drawLine(Color.White.copy(alpha = 0.55f), Offset(0f, size.height - w / 2), Offset(size.width, size.height - w / 2), w, androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                }
            }
            }
        }
    }
}

/** A key that opens a pane in the player: lit, it stands on a white rounded square, its mark dark. */
@Composable
private fun LitKey(glyph: Glyph, label: String, lit: Boolean, onClick: () -> Unit) {
    val ground by androidx.compose.animation.animateColorAsState(if (lit) Color.White else Color.Transparent, label = "lit")
    Box(
        Modifier
            .size(52.dp)
            .semantics { role = Role.Button; contentDescription = label }
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(ground)
            .quietClick(onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(glyph, size = 26.dp, color = if (lit) Color(0xFF3A3A3A) else Color.White.copy(alpha = 0.9f)) }
}

internal enum class TransportMark { Back, Play, Pause, Ahead }

/** A big bare mark, drawn with softened corners: two arrows back or ahead, the play arrow, the two bars. */
@Composable
internal fun Transport(mark: TransportMark, label: String, onClick: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    val scale by androidx.compose.animation.core.animateFloatAsState(if (pressed) 0.86f else 1f, label = "press")
    Box(
        Modifier
            .size(width = 96.dp, height = 72.dp)
            .semantics { role = Role.Button; contentDescription = label }
            .pointerInput(onClick) {
                detectTapGestures(onPress = { pressed = true; tryAwaitRelease(); pressed = false }, onTap = { onClick() })
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(if (mark == TransportMark.Play || mark == TransportMark.Pause) 52.dp else 50.dp).graphicsLayer { scaleX = scale; scaleY = scale }) {
            val w = size.width
            val h = size.height
            val soft = androidx.compose.ui.graphics.drawscope.Fill
            val round = androidx.compose.ui.graphics.PathEffect.cornerPathEffect(4.dp.toPx())
            fun arrow(x0: Float, x1: Float, top: Float, bottom: Float) = androidx.compose.ui.graphics.Path().apply {
                moveTo(x0, top); lineTo(x1, (top + bottom) / 2); lineTo(x0, bottom); close()
            }
            fun paint(p: androidx.compose.ui.graphics.Path) {
                // The fill with a stroke of the same colour around it: the corners come out round.
                drawPath(p, Color.White, style = soft)
                drawPath(p, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round, pathEffect = round))
            }
            when (mark) {
                TransportMark.Play -> paint(arrow(w * 0.2f, w * 0.88f, h * 0.08f, h * 0.92f))
                TransportMark.Pause -> {
                    val bar = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx())
                    drawRoundRect(Color.White, androidx.compose.ui.geometry.Offset(w * 0.2f, h * 0.1f), androidx.compose.ui.geometry.Size(w * 0.2f, h * 0.8f), bar)
                    drawRoundRect(Color.White, androidx.compose.ui.geometry.Offset(w * 0.6f, h * 0.1f), androidx.compose.ui.geometry.Size(w * 0.2f, h * 0.8f), bar)
                }
                TransportMark.Ahead -> { paint(arrow(w * 0.04f, w * 0.5f, h * 0.22f, h * 0.78f)); paint(arrow(w * 0.5f, w * 0.96f, h * 0.22f, h * 0.78f)) }
                TransportMark.Back -> { paint(arrow(w * 0.96f, w * 0.5f, h * 0.22f, h * 0.78f)); paint(arrow(w * 0.5f, w * 0.04f, h * 0.22f, h * 0.78f)) }
            }
        }
    }
}

/** The phone's own music volume, as a bar between a small speaker and a loud one. */
@Composable
internal fun VolumeBar() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val audio = remember { context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }
    val max = remember { audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember { mutableFloatStateOf(audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max) }
    var touching by remember { mutableStateOf(false) }
    // The buttons on the side move it too: look again now and then while nobody is dragging it.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(400)
            if (!touching) level = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max
        }
    }
    fun set(f: Float) {
        level = f.coerceIn(0f, 1f)
        audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, Math.round(level * max), 0)
    }
    val thick by androidx.compose.animation.core.animateDpAsState(if (touching) 12.dp else 7.dp, label = "vol")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Speaker(loud = false)
        Box(
            Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
                .height(28.dp)
                .pointerInput(Unit) { detectTapGestures { at -> set(at.x / size.width) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { at -> touching = true; set(at.x / size.width) },
                        onDragEnd = { touching = false },
                        onDragCancel = { touching = false },
                    ) { change, _ -> set(change.position.x / size.width) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxWidth().height(thick)) {
                val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                drawRoundRect(Color.White.copy(alpha = 0.3f), cornerRadius = r)
                drawRoundRect(Color.White.copy(alpha = 0.9f), size = size.copy(width = (size.width * level).coerceAtLeast(size.height)), cornerRadius = r)
            }
        }
        Speaker(loud = true)
    }
}

@Composable
private fun Speaker(loud: Boolean) {
    Canvas(Modifier.size(22.dp)) {
        val u = size.minDimension / 24f
        val body = androidx.compose.ui.graphics.Path().apply {
            moveTo(3f * u, 9f * u); lineTo(7f * u, 9f * u); lineTo(12f * u, 4.5f * u); lineTo(12f * u, 19.5f * u); lineTo(7f * u, 15f * u); lineTo(3f * u, 15f * u); close()
        }
        drawPath(body, Color.White.copy(alpha = 0.85f))
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawArc(Color.White.copy(alpha = 0.85f), -45f, 90f, false, Offset(9f * u, 8f * u), androidx.compose.ui.geometry.Size(8f * u, 8f * u), style = stroke)
        if (loud) drawArc(Color.White.copy(alpha = 0.85f), -50f, 100f, false, Offset(7f * u, 4.5f * u), androidx.compose.ui.geometry.Size(15f * u, 15f * u), style = stroke)
    }
}

private fun clockOf(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** Under the time, when the song couldn't play: why, and a key to ask for it again. */
@Composable
private fun RetryLine(why: String, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(why, style = Sans.copy(fontSize = 13.sp, color = Color.White.copy(alpha = 0.7f)), maxLines = 1, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.18f)).clickable(onClick = onRetry).padding(horizontal = 16.dp, vertical = 8.dp),
        ) { BasicText("Reintentar", style = Sans.copy(fontSize = 14.sp, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.W600)) }
    }
}
