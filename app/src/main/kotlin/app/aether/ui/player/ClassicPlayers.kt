package app.aether.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.ui.zIndex
import androidx.compose.foundation.gestures.draggable
import kotlinx.coroutines.launch
import app.aether.core.designsystem.component.quietClick
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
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
import app.aether.core.designsystem.component.rememberDragState
import app.aether.core.designsystem.component.rememberSheetScroll
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.lyrics.LyricsStage
import kotlin.math.abs

/** What the two classic layouts share: the blurred backdrop, the header, the sheets, the lyrics. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ClassicFrame(
    player: DragState,
    onClose: () -> Unit,
    menu: (@Composable () -> Unit)?,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.(track: Track, state: app.aether.core.model.PlaybackState, position: Long) -> Unit,
) {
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
    BackHandler(enabled = lyricsPane.visible) { lyricsPane.hide() }
    val screen = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    SideEffect { lyricsPane.travelPx = screen }
    val lyricsScroll = rememberSheetScroll(lyricsPane)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        SoftArt(track.artwork, Modifier.fillMaxSize().alpha(0.7f), px = 48)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.3f), 0.5f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black.copy(alpha = 0.92f))))
        Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding() + 8.dp, bottom = insets.calculateBottomPadding() + 20.dp, start = 24.dp, end = 24.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Key(Glyph.Down, "Cerrar", 24.dp, onClick = onClose)
                Spacer(Modifier.weight(1f))
                BasicText("REPRODUCIENDO", style = Type.Label.copy(color = Ink.White.copy(alpha = 0.7f), letterSpacing = 2.sp))
                Spacer(Modifier.weight(1f))
                Key(Glyph.More, "Más", 24.dp) { actions.openMenu(track) }
            }
            content(track, state, position)
            Spacer(Modifier.height(14.dp))
            PlayerFoot(state, track, position, liked, lyrics is Load.Ready && lyrics.value != null, onLyrics = { lyricsPane.show() }, onQueue = { queueSheet.show() }, onOutputs = { outputSheet.show() })
        }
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

/**
 * The familiar layout: a big square cover that sits back a little while the music is paused and
 * comes forward when it plays, the name and artist to the left under it, then the foot.
 */
@Composable
fun NowPlayingClassic(player: DragState, onClose: () -> Unit, menu: (@Composable () -> Unit)? = null) {
    ClassicFrame(player, onClose, menu) { track, state, _ ->
        val scale by animateFloatAsState(if (state.isPlaying) 1f else 0.84f, spring(dampingRatio = 0.7f, stiffness = 300f), label = "cover")
        val (name, aside) = remember(track.title) { splitTitle(track.title) }
        Spacer(Modifier.weight(0.6f))
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            TreatedArtwork(
                track.artwork,
                ArtTreatment.Original,
                Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale }.shadow(24.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)),
                sizeHintPx = app.aether.ui.PrintPx,
            )
        }
        Spacer(Modifier.weight(0.5f))
        BasicText(name, style = Type.TitleSmall.copy(fontSize = 24.sp, lineHeight = 28.sp, color = Ink.White), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
        if (aside != null) BasicText(aside, style = Type.Meta.copy(color = Ink.White.copy(alpha = 0.6f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        BasicText(track.artistLine, style = Type.Body.copy(fontSize = 17.sp, color = Ink.White.copy(alpha = 0.75f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
    }
}

/**
 * The queue as the desktop's wheel of cards: framed panels of the cover, the name and the artist, the
 * one in front square on and the ones at its sides smaller, turned away and tucked behind it. The
 * finger turns the wheel and plays nothing: a song starts when its card is touched, and the card of
 * the song that's playing wears a brighter frame. When the song changes by itself the wheel follows it.
 */
@Composable
fun NowPlayingCarousel(player: DragState, onClose: () -> Unit, menu: (@Composable () -> Unit)? = null) {
    val actions = LocalActions.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    ClassicFrame(player, onClose, menu) { track, state, _ ->
        val queue = state.queue
        val n = queue.size
        val place = remember { androidx.compose.animation.core.Animatable(state.index.coerceAtLeast(0).toFloat()) }
        fun turnTo(target: Int) {
            scope.launch { place.animateTo(target.coerceIn(0, (n - 1).coerceAtLeast(0)).toFloat(), spring(dampingRatio = 0.85f, stiffness = 420f)) }
        }
        // The drop: a touched card squashes and wobbles back, its face ripples like water, rings spread behind.
        val drop = remember { androidx.compose.animation.core.Animatable(1f) }
        val wobble = remember { androidx.compose.animation.core.Animatable(1f) }
        var dropOn by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
        val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
        fun splash(i: Int) {
            dropOn = i
            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            scope.launch { drop.snapTo(0f); drop.animateTo(1f, androidx.compose.animation.core.tween(620, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
            scope.launch { wobble.snapTo(0.9f); wobble.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 900f)) }
        }
        // The song changed by itself (next, the end of a song): the wheel goes to it.
        LaunchedEffect(state.index) {
            if (state.index in queue.indices && !place.isRunning && abs(place.value - state.index) > 0.01f) turnTo(state.index)
        }
        Spacer(Modifier.weight(0.5f))
        androidx.compose.foundation.layout.BoxWithConstraints(
            // Out to the screen's edges, past the page's own margins.
            Modifier
                .layout { measurable, constraints ->
                    val extra = 24.dp.roundToPx()
                    val w = constraints.maxWidth + extra * 2
                    val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
                }
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val cardW = maxWidth * 0.56f
            val k = cardW.value / 276f
            val stepPx = with(androidx.compose.ui.platform.LocalDensity.current) { (228f * k).dp.toPx() }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(cardW + 76.dp)
                    .draggable(
                        orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                        state = androidx.compose.foundation.gestures.rememberDraggableState { d ->
                            scope.launch { place.snapTo((place.value - d / stepPx).coerceIn(0f, (n - 1).coerceAtLeast(0).toFloat())) }
                        },
                        onDragStopped = { v -> turnTo((place.value - v / stepPx * 0.18f).let { Math.round(it) }) },
                    )
                    .drawBehind {
                        // A soft splash of light behind the cards, from the middle, where the touched card comes to.
                        val t = drop.value
                        if (t <= 0f || t >= 1f) return@drawBehind
                        val r = cardW.toPx() * 0.4f + t * size.maxDimension * 0.7f
                        drawCircle(
                            Brush.radialGradient(
                                0f to Color.Transparent,
                                0.55f to Color.White.copy(alpha = 0.10f * (1f - t)),
                                0.85f to Color.White.copy(alpha = 0.22f * (1f - t)),
                                1f to Color.Transparent,
                                center = center,
                                radius = r,
                            ),
                            radius = r,
                            center = center,
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                val front = Math.round(place.value)
                for (i in (front - 3)..(front + 3)) {
                    val item = queue.getOrNull(i) ?: continue
                    androidx.compose.runtime.key(i) {
                        val now = i == state.index
                        val shape = RoundedCornerShape(22.dp)
                        Column(
                            Modifier
                                .zIndex(-abs(i - place.value))
                                .width(cardW)
                                .graphicsLayer {
                                    val d = i - place.value
                                    val far = abs(d)
                                    val step = d.coerceIn(-1f, 1f)
                                    translationX = (step * 228f + (d - step) * 138f) * k * density
                                    rotationY = -step * 24f
                                    val sz = 1f - 0.17f * far.coerceAtMost(1f) - 0.08f * (far - 1f).coerceIn(0f, 1f)
                                    // Squashed wide and low, then wobbling back like a falling drop.
                                    val w = if (i == dropOn) wobble.value else 1f
                                    scaleX = sz * (2f - w); scaleY = sz * w
                                    alpha = (1f - (far - 2f).coerceAtLeast(0f)).coerceIn(0f, 1f)
                                    cameraDistance = 14f * density
                                    renderEffect = if (i == dropOn) rippleEffect(drop.value, size.width, size.height) else null
                                }
                                .clip(shape)
                                .background(Brush.verticalGradient(listOf(Color(0xE6262B2E), Color(0xE63A4040))))
                                .border(1.5.dp, Color.White.copy(alpha = if (now) 0.8f else 0.22f), shape)
                                .quietClick {
                                    if (now) actions.playback.toggle() else actions.playback.skipTo(i)
                                    turnTo(i)
                                    splash(i)
                                }
                                .padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            TreatedArtwork(
                                item.artwork,
                                ArtTreatment.Original,
                                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)),
                                sizeHintPx = app.aether.ui.PrintPx,
                            )
                            Spacer(Modifier.height(10.dp))
                            BasicText(splitTitle(item.title).first, style = Type.TitleSmall.copy(fontSize = 15.sp, lineHeight = 18.sp, color = Ink.White, textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(2.dp))
                            BasicText(item.artistLine, style = Type.Body.copy(fontSize = 12.sp, color = Ink.White.copy(alpha = 0.65f), textAlign = TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        BasicText(
            if (Math.round(place.value) == state.index) "SONANDO" else "TOCA UNA TARJETA PARA REPRODUCIRLA",
            style = Type.Label.copy(color = Ink.White.copy(alpha = 0.6f), letterSpacing = 2.sp, textAlign = TextAlign.Center),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.weight(0.5f))
    }
}

/** A wave running out from the cover's middle, bending what's under it and catching a little light. */
private const val RippleSksl = """
uniform shader content;
uniform float2 origin;
uniform float progress;
uniform float reach;
half4 main(float2 p) {
    float2 d = p - origin;
    float dist = length(d);
    float x = dist - progress * reach;
    float band = 70.0;
    float fade = 1.0 - progress;
    float wave = exp(-(x * x) / (band * band)) * sin(x * 0.07) * 14.0 * fade * fade;
    float2 dir = dist > 0.001 ? d / dist : float2(0.0, 0.0);
    half4 c = content.eval(p - dir * wave);
    c.rgb += half3(wave * 0.006);
    return c;
}
"""

private val rippleShader by lazy {
    if (android.os.Build.VERSION.SDK_INT >= 33) android.graphics.RuntimeShader(RippleSksl) else null
}

/** The ripple over a card [w] by [h] at [progress] (0 to 1), or null when it's done or the phone can't draw it. */
private fun rippleEffect(progress: Float, w: Float, h: Float): androidx.compose.ui.graphics.RenderEffect? {
    if (progress >= 1f || android.os.Build.VERSION.SDK_INT < 33) return null
    val shader = rippleShader ?: return null
    shader.setFloatUniform("origin", w / 2f, w / 2f)
    shader.setFloatUniform("progress", progress)
    shader.setFloatUniform("reach", kotlin.math.hypot(w, h))
    return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
}
