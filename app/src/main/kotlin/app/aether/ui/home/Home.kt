@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.home

import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.aether.core.designsystem.art.DotMorphLayer
import app.aether.core.designsystem.art.DotMorph
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.annotation.RequiresApi
import android.util.Log
import android.os.Build
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import coil3.request.allowHardware
import coil3.toBitmap
import android.content.Context
import kotlinx.coroutines.delay
import app.aether.core.designsystem.art.Pictures
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import app.aether.core.designsystem.component.quietClick
import app.aether.ui.common.rememberPageListState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.art.edgeRefraction
import app.aether.core.designsystem.art.gentleEdgeRefraction
import app.aether.core.designsystem.component.FolderCard
import app.aether.core.designsystem.component.FolderFile
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.LightCross
import app.aether.core.designsystem.component.Loading
import app.aether.core.designsystem.component.Notice
import app.aether.core.designsystem.component.SectionHeading
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.songCount
import app.aether.core.model.Artwork
import app.aether.core.model.Feed
import app.aether.core.model.FeedFilter
import app.aether.core.model.FeedSection
import app.aether.core.model.Outcome
import app.aether.core.model.PageToken
import app.aether.core.model.SectionStyle
import app.aether.ui.LocalActions
import app.aether.ui.Route
import app.aether.ui.Tab
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.common.SectionBlock
import app.aether.ui.common.rememberLoad
import android.os.SystemClock
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import app.aether.core.model.Track
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import app.aether.ui.LocalArrival
import app.aether.ui.LocalRoomsHidden
import app.aether.ui.LocalPageSettled
import app.aether.core.designsystem.theme.FluidSpring
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.withTimeoutOrNull
import app.aether.ui.common.Colophon
import app.aether.ui.common.DockClearance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import app.aether.R
import app.aether.core.designsystem.theme.Motion
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.ui.platform.LocalWindowInfo
import app.aether.ui.DockHeight
import app.aether.ui.FolderLink
import app.aether.ui.FolderPreview
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.layout
import app.aether.core.designsystem.theme.retained
import app.aether.core.designsystem.theme.separate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.size

/** The figures behind Listen, each held a while before the next comes up. */
private val Statues = listOf(
    R.drawable.art_statue,
    R.drawable.art_god_zeus,
    R.drawable.art_god_hera,
    R.drawable.art_god_apollo,
    R.drawable.art_god_nike,
    R.drawable.art_god_smyrna,
    R.drawable.art_god_artemis,
    R.drawable.art_god_poseidon,
    R.drawable.art_god_athena,
    R.drawable.art_god_hermes,
    R.drawable.art_god_aphrodite,
    R.drawable.art_god_dionysus,
)
/** How long each figure is on show before the next may come: time Listen is seen, not time away. */
private const val StatueHoldMs = 9_000L

/** How long Listen must have been perfectly still before a figure changes: no touch, no scroll, no page moving. */
private const val StillBeforeChangeMs = 3_500L

/** How long it must be still again before a change that was interrupted carries on from where it stopped. */
private const val StillBeforeResumeMs = 1_200L

/** The dots have all landed by 0.94 of this; it has a long, slow end, in which one print becomes the other. */
private val Reassembles = FluidSpring(3.6f, 1f)
private val Crossfades = FluidSpring(1.7f, 1f)

/** 0 to 1 along [spring], [seconds] into it; null once it has come to rest. */
private fun FluidSpring.progressAt(seconds: Float, rest: Float): Float? {
    val (offset, velocity) = solve(-1f, 0f, seconds)
    if (kotlin.math.abs(offset) < rest && kotlin.math.abs(velocity) < rest * 8f) return null
    return (1f + offset).coerceIn(0f, 1f)
}

private fun ramp(x: Float, from: Float, to: Float) = ((x - from) / (to - from)).coerceIn(0f, 1f)

/** The morph from one statue to the next, or null if this phone can't make it (the masthead crossfades instead). */
@RequiresApi(34)
private suspend fun dotsBetween(context: Context, from: Figure, to: Figure, box: IntSize, density: Float, colour: Boolean): DotMorph? = withContext(Dispatchers.Default) {
    runCatching {
        val a = figureBitmap(context, from)
        val b = figureBitmap(context, to)
        DotMorph.build(a, b, box.width, box.height, StatuePrint.dotDp * density, StatuePrint.angle, StatuePrint.contrast, density, colour).also {
            a.recycle()
            b.recycle()
        }
    }.onFailure { Log.w("AETHER", "Dot morph unavailable", it) }.getOrNull()
}
/** What stands at the head of Listen: one of the statues the app brings, or a picture of an artist the listener plays. */
private data class Figure(val art: Artwork, val resource: Int? = null)

/** [figure] as a bitmap the dots are made from. */
private suspend fun figureBitmap(context: Context, figure: Figure): Bitmap {
    val resource = figure.resource
    if (resource != null) {
        val options = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return BitmapFactory.decodeResource(context.resources, resource, options)
    }
    val request = coil3.request.ImageRequest.Builder(context).data(figure.art.url(1080)).size(1080).allowHardware(false).build()
    val image = (coil3.SingletonImageLoader.get(context).execute(request) as coil3.request.SuccessResult).image
    return image.toBitmap().copy(Bitmap.Config.ARGB_8888, false)
}

private val StatuePrint = ArtTreatment.Halftone(dotDp = 2.3f, angle = 0.6f, contrast = 1.45f)

/** What Home has loaded past its first page, and the first page it continues ([anchor], its first section's name). */
private class HomeMore(val anchor: String?, val sections: List<FeedSection>, val next: PageToken?)

private fun sectionKey(section: FeedSection): String = "s:${section.title}:${section.items.firstOrNull()?.title}"

/** Listen: the day's music, as an editorial front page. */
@Composable
fun HomeScreen() {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val source = container.sources.primary
    var filterTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var filters by remember { mutableStateOf(container.catalog.peek<List<FeedFilter>>("home:filters").orEmpty()) }
    val filter = filters.firstOrNull { it.title == filterTitle }
    val key = "home:${filterTitle ?: ""}"
    val (load, retry) = rememberLoad(key) { if (filter == null) source.home() else source.filter(filter) }
    // The rest of the page, loaded further down: its sections and where to continue, kept with the
    // catalogue as one thing, so coming back to Home finds the page as long as it was. (They were
    // kept as three separate entries; when the catalogue let one go and not the others, Home came
    // back with only its first few sections and never asked for the rest.)
    var more by remember(key) { mutableStateOf(container.catalog.peek<HomeMore>("$key:more")) }
    val recent by container.library.recent(12).collectAsStateWithLifecycle(emptyList())
    val picksNow = rememberPicks()
    val picks = picksNow.songs
    val playlists by container.library.playlistsWithPreview().collectAsStateWithLifecycle(emptyList())

    val feed = (load as? Load.Ready<Feed>)?.value
    LaunchedEffect(feed) {
        if (feed == null) return@LaunchedEffect
        val anchor = feed.sections.firstOrNull()?.title
        // A fresh first page (or a different one) continues from its own token.
        if (more?.anchor != anchor) {
            more = HomeMore(anchor, emptyList(), feed.next).also { container.catalog.put("$key:more", it) }
        }
        if (feed.filters.isNotEmpty()) {
            filters = feed.filters
            container.catalog.put("home:filters", feed.filters)
        }
    }

    val list = rememberPageListState()
    // The day's capsule rides with the masthead: Home tells it how far the masthead has scrolled up,
    // and that the masthead is gone once it isn't the first row.
    val arrival = LocalArrival.current
    DisposableEffect(list) {
        arrival.homeScroll = { if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset else null }
        onDispose { arrival.homeScroll = null }
    }
    // A finger anywhere on the page, watched without being taken: the figures wait while one is down.
    var touching by remember { mutableStateOf(false) }
    // Left alone for a while, the page rests: what drifts by itself stops until the next touch.
    var lastTouch by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    LaunchedEffect(list) {
        snapshotFlow { touching || list.isScrollInProgress }.collect { lastTouch = SystemClock.uptimeMillis() }
    }
    val awake = remember { { SystemClock.uptimeMillis() - lastTouch < DriftRestMs } }
    // The rows' edge glass comes back only once the page has stood for a moment: between one flick and
    // the next it stays away, rather than being drawn back in and out again.
    var pageMoving by remember { mutableStateOf(false) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collectLatest { moving ->
            if (moving) pageMoving = true else { kotlinx.coroutines.delay(EdgeBackAfterMs); pageMoving = false }
        }
    }
    val pageScrolling = remember { { pageMoving } }
    androidx.compose.runtime.CompositionLocalProvider(
        app.aether.ui.common.LocalDriftAwake provides awake,
        app.aether.core.designsystem.art.LocalPageScrolling provides pageScrolling,
    ) {
    LazyColumn(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    touching = event.changes.any { it.pressed }
                }
            }
        },
        state = list,
        contentPadding = PaddingValues(bottom = 0.dp),
    ) {
        // A photograph, not the service's abstract backdrop: the first cover on the page.
        // The recommendations ride over the foot of the figure, where it falls into the dark: seen as soon as Home opens.
        item(key = "masthead") {
            Masthead(Modifier.separate(), onScreen = { list.firstVisibleItemIndex == 0 }, scrolling = { touching || list.isScrollInProgress }) {
                val shown = picks
                // Shown from the start: while the first ones come, their bones.
                if (load is Load.Ready && (shown == null || shown.isNotEmpty())) PicksBlock(picksNow)
            }
        }
        // Every row keeps its place in the list even while it's empty (the library's rows arrive a
        // frame after the page), so coming back restores the page exactly where it was left.
        when (load) {
            Load.Loading -> item(key = "loading") { Column { app.aether.core.designsystem.component.SkeletonShelf(topSpace = 40.dp); app.aether.core.designsystem.component.SkeletonShelf() } }
            is Load.Failed -> item(key = "failed") { Notice(load.title, load.body, action = "Reintentar", onAction = retry) }
            is Load.Ready -> {
                item(key = "recent") {
                    if (filterTitle == null && recent.isNotEmpty()) SectionBlock(FeedSection("Escuchado recientemente", recent, strapline = "De lo que escuchas", style = SectionStyle.CAROUSEL), drift = true, script = true)
                }
                item(key = "yours") {
                    if (filterTitle == null && playlists.isNotEmpty()) Column(Modifier.separate().fillMaxWidth().padding(top = 52.dp)) {
                        SectionHeading("Tus playlists", strapline = "Creadas por ti", onMore = { actions.nav.select(Tab.Library) }, script = true)
                        Spacer(Modifier.height(18.dp))
                        val rowState = rememberLazyListState()
                        LazyRow(
                            state = rowState,
                            modifier = Modifier.fillMaxWidth().gentleEdgeRefraction(rowState),
                            contentPadding = PaddingValues(horizontal = Space.edge, vertical = 22.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            items(playlists, key = { it.id }) { p ->
                                app.aether.core.designsystem.component.VinylCard(
                                    title = p.title,
                                    detail = songCount(p.count),
                                    covers = p.artworkUri?.let { listOf(Artwork.single(it)) } ?: p.preview.map { it.artwork },
                                    onOpen = { actions.nav.open(Route.LocalPlaylist(p.id)) },
                                )
                            }
                        }
                    }
                }
                // A section the continuation repeats is shown once (and can't break the list's keys).
                val sections = (load.value.sections + more?.sections.orEmpty()).distinctBy(::sectionKey)
                items(sections, key = ::sectionKey) { SectionBlock(it, drift = recent.isEmpty() && picks.isNullOrEmpty() && it === sections.firstOrNull(), script = true) }
                item(key = "tail") {
                    val m = more
                    val token = m?.next
                    if (m == null || token != null) {
                        if (m != null && token != null) LaunchedEffect(token) {
                            // A filtered page continues the same way as Home itself.
                            val r = source.homeMore(token)
                            val after = if (r is Outcome.Ok) HomeMore(m.anchor, m.sections + r.value.sections, r.value.next) else HomeMore(m.anchor, m.sections, null)
                            more = after
                            container.catalog.put("$key:more", after)
                        }
                        app.aether.core.designsystem.component.SkeletonShelf(Modifier.padding(bottom = DockClearance))
                    } else {
                        Colophon()
                    }
                }
            }
        }
    }
    }
}

/**
 * The front page's head: a classical statue, printed as a fine halftone in white ink on black,
 * emerging slowly out of the dark; "Listen", oversized, over the fall of its drapery. Art first, as
 * a jeweller's catalogue opens on a photograph rather than a list.
 *
 * The figures change only when nothing else is happening. Each is held for [StatueHoldMs] of being
 * seen; the next comes only once Listen has been perfectly still for [StillBeforeChangeMs] (no finger,
 * no scroll, no room or page on the move, the app in front). A touch, a scroll or a switch mid-change
 * holds it exactly where it is, the dots stopped in the air, asking for no frames, and it carries on
 * along the same curve once the page is still again. So a change never shares the screen's time with
 * anything you're doing.
 */
@Composable
private fun Masthead(modifier: Modifier = Modifier, onScreen: () -> Boolean, scrolling: () -> Boolean, foot: @Composable () -> Unit = {}) {
    val reduce = LocalReduceMotion.current
    val context = LocalContext.current
    val statues = remember { Statues.map { Figure(Artwork.single("android.resource://${context.packageName}/$it", 493, 740), it) } }
    // The artists the listener plays, from the first figure on; the statues only while there are none with pictures.
    var pool by remember { mutableStateOf(statues) }
    var current by remember { mutableStateOf<Figure?>(null) }
    val container = app.aether.ui.common.LocalContainer.current
    LaunchedEffect(Unit) {
        val pictures = runCatching {
            val faces = app.aether.ui.profile.Faces(container)
            val history = container.library.history(app.aether.ui.profile.StatsWindow).first()
            val top = withContext(Dispatchers.Default) { app.aether.ui.profile.profileStats(app.aether.ui.profile.mended(history, container)).artists.take(10) }
            val played = top.mapNotNull { a -> faces.of(a).picture.takeIf { !it.isEmpty }?.let { a.name.lowercase() to Figure(it) } }
            // The artists chosen on the first visit: first while few of the listener's own have pictures,
            // then after them, until ten of their own leave no room.
            val chosen = container.settings.startingArtists.value.mapNotNull { (n, _, u) -> u.takeIf { it.isNotBlank() }?.let { n.lowercase() to Figure(Artwork.single(it)) } }
            (if (played.size < 5) chosen + played else played + chosen).distinctBy { it.first }.take(10).map { it.second }
        }.getOrDefault(emptyList())
        val face = container.settings.pictureFace
        if (face != null) pool = listOf(Figure(Artwork.single(face, 900, 900))) else if (pictures.isNotEmpty()) pool = pictures
        current = pool[0]
    }
    var coming by remember { mutableStateOf<Figure?>(null) }
    // A DotMorph, typed loosely so that phones before Android 14 never load it. They crossfade.
    var morph by remember { mutableStateOf<Any?>(null) }
    // Read as each morph is made, so turning Color on shows from the next change of artist.
    val inColour = androidx.compose.runtime.rememberUpdatedState(app.aether.core.designsystem.art.LocalInColour.current)
    var box by remember { mutableStateOf(IntSize.Zero) }
    val change = remember { mutableFloatStateOf(0f) }
    val roomsHidden = LocalRoomsHidden.current
    val settled = LocalPageSettled.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val resumed by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val density = LocalDensity.current.density
    // Seen: on show, the app in front. Still: seen, and nothing on the screen moving.
    val seen = { onScreen() && !roomsHidden() && resumed.isAtLeast(Lifecycle.State.RESUMED) && box != IntSize.Zero }
    val still = { seen() && settled() && !scrolling() }
    if (!reduce) LaunchedEffect(current == null) {
        if (current == null) return@LaunchedEffect
        while (true) {
            // Held: counted only while it can be seen.
            var held = 0L
            while (held < StatueHoldMs) {
                snapshotFlow { seen() }.first { it }
                val since = SystemClock.uptimeMillis()
                withTimeoutOrNull(StatueHoldMs - held) { snapshotFlow { seen() }.first { !it } }
                held += SystemClock.uptimeMillis() - since
            }
            stillFor(StillBeforeChangeMs, still)
            val choices = pool
            if (choices.size < 2) continue
            val now = current ?: continue
            val next = choices[((choices.indexOfFirst { it.art.url(1080) == now.art.url(1080) }) + 1) % choices.size]
            // Everything the change needs is ready before it starts, made off the main thread.
            Pictures.fetch(context, next.art.url(1080), 1080, software = true)
            val dots = if (Build.VERSION.SDK_INT >= 34) dotsBetween(context, now, next, box, density, inColour.value) else null
            // Making it took a moment: if the page moved meanwhile, it waits for stillness again.
            if (!still()) stillFor(StillBeforeChangeMs, still)
            val spring = if (dots != null) Reassembles else Crossfades
            val rest = if (dots != null) 0.0008f else 0.002f
            try {
                change.floatValue = 0f
                coming = next
                morph = dots
                // Its own clock, which runs only while the page is still: held, the change asks for nothing.
                var elapsed = 0f
                var last = -1L
                while (true) {
                    if (!still()) {
                        last = -1L
                        stillFor(StillBeforeResumeMs, still)
                        continue
                    }
                    val now = withFrameNanos { it }
                    if (last >= 0L) elapsed += ((now - last) / 1e9f).coerceAtMost(1f / 30f)
                    last = now
                    change.floatValue = spring.progressAt(elapsed, rest) ?: break
                }
                change.floatValue = 1f
                current = next
            } finally {
                coming = null
                morph = null
                change.floatValue = 0f
            }
        }
    }
    val emerge = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(current == null) { if (current != null) emerge.animateTo(1f, tween(if (reduce) 0 else 2400, easing = Motion.Editorial)) }

    // The first screen is one composition: the figure down to the ribbon, the ribbon just above the
    // dock, and nothing half hidden under it. So the figure is as tall as that leaves.
    val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val clear = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding() + DockHeight + 12.dp
    Box(modifier.fillMaxWidth().height((window - clear).coerceIn(480.dp, 760.dp)).onSizeChanged { box = it }) {
        Box(Modifier.matchParentSize()) {
            current?.let { shown -> key(shown) {
                TreatedArtwork(
                    shown.art,
                    StatuePrint,
                    Modifier.fillMaxSize().graphicsLayer {
                        alpha = emerge.value * 0.92f * when {
                            coming == null -> 1f
                            morph != null -> 1f - ramp(change.floatValue, 0f, 0.05f)
                            else -> 1f - change.floatValue
                        }
                    },
                    sizeHintPx = 1080,
                )
            } }
            coming?.let { next ->
                key(next) {
                    TreatedArtwork(
                        next.art,
                        StatuePrint,
                        Modifier.fillMaxSize().graphicsLayer {
                            alpha = emerge.value * 0.92f * (if (morph != null) ramp(change.floatValue, 0.94f, 1f) else change.floatValue)
                        },
                        sizeHintPx = 1080,
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= 34) morph?.let { dots ->
                DotMorphLayer(
                    dots as DotMorph,
                    { change.floatValue },
                    Modifier.fillMaxSize().graphicsLayer {
                        alpha = 0.92f * ramp(change.floatValue, 0f, 0.05f) * (1f - ramp(change.floatValue, 0.94f, 1f))
                    },
                )
            }
            // The room's darkness drawn in from the left and from below, so the figure stands out of it.
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.6f), 0.45f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.4f to Color.Transparent, 0.72f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black)))
        }

        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { foot() }
    }
}

/**
 * Moods and activities as glass capsules, the chosen one lit, on a ribbon that drifts by itself,
 * round and round (the list repeats), slowly enough to read as it passes. A touch stops it at once,
 * and it can be pushed by hand; a moment after you let go, and after any flick has run out, it eases
 * back into its drift, and keeps going for as long as you can see it. It holds still when reduced
 * motion is asked for; scrolled out of sight, under Now Playing or in another room, it asks for no
 * frames at all.
 */
@Composable
private fun Filters(filters: List<FeedFilter>, selected: String?, onScreen: () -> Boolean, onSelect: (String) -> Unit) {
    val count = filters.size
    val state = rememberLazyListState(initialFirstVisibleItemIndex = count * Laps / 2)
    val reduce = LocalReduceMotion.current
    val density = LocalDensity.current
    var touching by remember { mutableStateOf(false) }
    val roomsHidden = LocalRoomsHidden.current
    val awake = app.aether.ui.common.LocalDriftAwake.current
    // Between the list's own steps the ribbon slides as one picture, by fractions of a pixel: the list
    // can only stand on whole pixels, which at this pace came unevenly and read as a stutter. The list
    // is laid out a little wider than the screen and moved only every so often, in step.
    val slide = remember { mutableFloatStateOf(0f) }
    val slack = with(density) { 56.dp.toPx() }
    if (!reduce && count > 1) LaunchedEffect(count) {
        val speed = with(density) { 18.dp.toPx() }
        while (true) {
            // Out of sight it isn't running: not a frame until it can be seen again.
            snapshotFlow { !roomsHidden() && onScreen() && awake() }.first { it }
            // Its pace follows a critically damped spring up to speed; a touch stops it outright.
            var pace = 0f
            var slideBy = 0f
            var resumeAt = 0L
            var then = withFrameNanos { it }
            var shown = then
            while (!roomsHidden() && onScreen() && awake()) {
                val now = withFrameNanos { it }
                val dt = ((now - then) / 1e9f).coerceIn(0f, 0.05f)
                then = now
                if (touching || state.isScrollInProgress) {
                    pace = 0f
                    resumeAt = now + DriftPauseNanos
                } else if (now >= resumeAt) {
                    pace += (1f - pace) * (1f - kotlin.math.exp(-dt / 0.45f))
                    // The ribbon moves in steps of at most thirty a second: each one redraws its glass and
                    // the glass over the page, and at this slow pace no eye tells it from sixty.
                    slideBy += speed * dt * pace
                    if (now - shown < app.aether.ui.common.DriftStepNanos) continue
                    shown = now
                    slide.floatValue += slideBy
                    slideBy = 0f
                    if (slide.floatValue >= slack) {
                        // A delta, not a scroll: it never competes with a finger for the list. (A scroll
                        // here lost to the finger with a cancellation, which ended this loop for good:
                        // the ribbon that never moved again once it had been touched.)
                        val whole = slide.floatValue.toInt()
                        state.dispatchRawDelta(whole.toFloat())
                        slide.floatValue -= whole
                    }
                }
            }
        }
    }
    LazyRow(
        state = state,
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                // Seen before the row itself takes the touch: any finger on the ribbon holds it.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touching = true
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                    touching = false
                }
            }
            .edgeRefraction(state, liftFraction = 0.1f)
            .layout { measurable, constraints ->
                val wide = constraints.maxWidth + slack.toInt() + 1
                val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
                layout(constraints.maxWidth, placeable.height) {
                    placeable.placeWithLayer(0, 0) { translationX = -slide.floatValue }
                }
            },
        contentPadding = PaddingValues(horizontal = Space.edge, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(count * Laps, key = { it }) { i ->
            val f = filters[i % count]
            // Each capsule a picture, so the ribbon's every step is a few quads, and its words slide
            // with it instead of snapping from pixel to pixel against their glass.
            GlassPill(f.title, onClick = { onSelect(f.title) }, lit = f.title == selected, modifier = Modifier.retained())
        }
    }
}

/** How tall the ribbon stands, its capsules and the room left around them. */
private val RibbonHeight = 58.dp

/** How many times the ribbon's list repeats: enough that no one reaches either end. */
private const val Laps = 2000

/** How long the page stands still before its rows' edge glass comes back. */
private const val EdgeBackAfterMs = 600L

/** A page left untouched this long rests: nothing on it drifts until the next touch. */
private const val DriftRestMs = 20_000L

/** The ribbon waits this long after a touch, or a flick's end, before drifting on. */
private const val DriftPauseNanos = 1_600_000_000L


/** Returns once [still] has held, without a break, for [ms]; a break starts the wait again. */
private suspend fun stillFor(ms: Long, still: () -> Boolean) {
    while (true) {
        snapshotFlow { still() }.first { it }
        val broken = withTimeoutOrNull(ms) { snapshotFlow { still() }.first { !it } }
        if (broken == null) return
    }
}


/**
 * «Recomendaciones»: songs you haven't played, of the kind you play most. From the catalogue's radios of your
 * most played songs (and the last few), leaving out everything in your history and keeping to two per artist.
 * Made once per launch and kept with the catalogue, so coming back to Listen doesn't ask again.
 */
/** «Recomendaciones» as shown now; [busy] while «Buscar otras canciones» looks for the next ones. */
@androidx.compose.runtime.Stable
internal class Picks {
    var songs by mutableStateOf<List<Track>?>(null)
    var busy by mutableStateOf(false)
    var note by mutableStateOf<String?>(null)
    var round by mutableIntStateOf(0)
    var again: () -> Unit = {}
}

@Composable
private fun rememberPicks(): Picks {
    val container = app.aether.ui.common.LocalContainer.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val picks = remember { Picks().apply { songs = container.catalog.peek<List<Track>>(PicksKey) } }
    // Every song offered so far in this run: «Buscar otras canciones» never brings one back.
    fun shown(): Set<String> = container.catalog.peek<Set<String>>(PicksShownKey).orEmpty()
    fun keep(found: List<Track>) {
        container.catalog.put(PicksKey, found)
        container.catalog.put(PicksShownKey, (shown() + found.map { it.id.value }).toList().takeLast(400).toSet())
    }
    suspend fun find(wider: Boolean): List<Track> = withContext(Dispatchers.IO) {
        runCatching {
            val history = container.library.history(500).first()
            val heard = history.map { it.track.id.value }.toSet()
            val avoid = heard + shown()
            val most = history.groupingBy { it.track.id.value }.eachCount().entries.sortedByDescending { it.value }
                .mapNotNull { e -> history.firstOrNull { it.track.id.value == e.key }?.track }
            // The artists chosen on the first visit: their best songs are seeds from the start, before anything is played.
            val starting = container.settings.startingArtists.value.take(5).mapNotNull { (_, id, _) ->
                val artistId = app.aether.core.model.MediaId(id)
                val source = container.sources.of(artistId) ?: container.sources.primary
                (source.artist(artistId) as? app.aether.core.model.Outcome.Ok)?.value?.topTracks?.filter { it.available }?.takeIf { it.isNotEmpty() }
            }
            val fromStart = starting.flatMap { it.shuffled().take(if (history.size < 30) 2 else 1) }
            if (history.isEmpty() && fromStart.isEmpty()) return@runCatching emptyList<Track>()
            // Asked again, the seeds come from further down what you play, so the radios differ: still your kind.
            val own = if (wider) most.take(40).shuffled().take(6) + history.shuffled().take(2).map { it.track }
            else most.take(12).shuffled().take(5) + history.take(3).map { it.track }
            val seeds = (own + fromStart).distinctBy { it.id.value }.shuffled().take(10)
            val out = LinkedHashMap<String, Track>()
            val perArtist = HashMap<String, Int>()
            fun offer(t: Track) {
                val artist = t.artists.firstOrNull()?.name.orEmpty().lowercase()
                if (t.available && t.id.value !in avoid && out.size < 30 && (perArtist[artist] ?: 0) < 2 && out.putIfAbsent(t.id.value, t) == null) perArtist[artist] = (perArtist[artist] ?: 0) + 1
            }
            for (seed in seeds) {
                val source = container.sources.of(seed.id) ?: container.sources.primary
                val radio = (source.upNext(seed) as? app.aether.core.model.Outcome.Ok)?.value?.tracks.orEmpty()
                radio.shuffled().forEach(::offer)
            }
            // Someone new, with few radios to go on: the chosen artists' own songs fill what's left.
            if (out.size < 15) starting.flatMap { it.shuffled() }.shuffled().forEach(::offer)
            out.values.shuffled().take(15)
        }.getOrDefault(emptyList())
    }
    // Asked as soon as Home opens (the bones show meanwhile), and again once the first visit's artists are chosen.
    val starting by container.settings.startingArtists.collectAsStateWithLifecycle()
    LaunchedEffect(starting) {
        if (!picks.songs.isNullOrEmpty()) return@LaunchedEffect
        picks.songs = null
        val found = find(wider = false)
        if (found.isNotEmpty()) keep(found)
        picks.songs = found
    }
    picks.again = again@{
        if (picks.busy) return@again
        picks.busy = true
        picks.note = null
        scope.launch {
            // The bones stay a moment even when the songs come at once, so the change is seen.
            val found = kotlinx.coroutines.coroutineScope {
                val wait = async { kotlinx.coroutines.delay(900) }
                find(wider = true).also { wait.await() }
            }
            if (found.size >= 6) {
                keep(found)
                picks.songs = found
                picks.round++
            } else picks.note = "No encontré otras ahora; prueba en un rato"
            picks.busy = false
        }
    }
    return picks
}

/**
 * «Recomendaciones», then its songs (or their bones while they come). The title itself looks for other songs when
 * touched: «Buscar otras canciones» comes up under it as it's pressed, turns while they come, and goes again a few
 * seconds after.
 */
@Composable
private fun PicksBlock(picks: Picks) {
    val haptics = app.aether.core.designsystem.component.LocalHaptics.current
    val songs = picks.songs
    var hint by remember { mutableStateOf(false) }
    var pressedAt by remember { mutableLongStateOf(0L) }
    // Seen for three and a half seconds from the touch, and for as long as the search takes.
    LaunchedEffect(pressedAt, picks.busy) {
        if (pressedAt == 0L || picks.busy) return@LaunchedEffect
        val left = 3_500L - (android.os.SystemClock.uptimeMillis() - pressedAt)
        if (left > 0) kotlinx.coroutines.delay(left)
        hint = false
    }
    fun ask() {
        haptics.tick()
        hint = true
        pressedAt = android.os.SystemClock.uptimeMillis()
        picks.again()
    }
    Column(Modifier.separate().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        val held by press.collectIsPressedAsState()
        val sink by androidx.compose.animation.core.animateFloatAsState(if (held) 0.96f else 1f, tween(160), label = "sink")
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.edge)
                .graphicsLayer { scaleX = sink; scaleY = sink }
                .semantics { role = androidx.compose.ui.semantics.Role.Button; contentDescription = "Recomendaciones. Toca para buscar otras canciones" }
                .clickable(interactionSource = press, indication = null) { ask() },
            contentAlignment = Alignment.Center,
        ) { Txt("Recomendaciones", Type.Headline, align = androidx.compose.ui.text.style.TextAlign.Center) }
        androidx.compose.animation.AnimatedVisibility(
            visible = hint || picks.busy,
            enter = androidx.compose.animation.fadeIn(tween(260)) + androidx.compose.animation.expandVertically(tween(300)) + androidx.compose.animation.slideInVertically(tween(300)) { -it / 2 },
            exit = androidx.compose.animation.fadeOut(tween(260)) + androidx.compose.animation.shrinkVertically(tween(320)),
        ) {
            val spin = remember { Animatable(0f) }
            LaunchedEffect(picks.busy) {
                if (!picks.busy) { spin.animateTo(kotlin.math.ceil(spin.value / 360f) * 360f, tween(300)); return@LaunchedEffect }
                while (true) spin.animateTo(spin.value + 360f, tween(800, easing = androidx.compose.animation.core.LinearEasing))
            }
            Row(
                Modifier
                    .padding(top = 8.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                    .quietClick { ask() }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                app.aether.core.designsystem.component.Icon(
                    app.aether.core.designsystem.component.Glyph.Refresh,
                    Modifier.graphicsLayer { rotationZ = spin.value },
                    size = 13.dp,
                    color = Ink.White.copy(alpha = 0.75f),
                    weight = 1.8f,
                )
                Spacer(Modifier.width(6.dp))
                Txt("Buscar otras canciones", Type.LabelLarge, upper = true, color = Ink.White.copy(alpha = 0.75f))
            }
        }
        Spacer(Modifier.height(18.dp))
        androidx.compose.animation.Crossfade(picks.busy || songs == null, animationSpec = tween(320), label = "picks") { waiting ->
            if (waiting) PicksBones()
            else key(picks.round) {
                // The new ones come in rising a little, as they do on the computer.
                val rise = remember { Animatable(if (picks.round == 0) 0f else 1f) }
                LaunchedEffect(Unit) { rise.animateTo(0f, tween(520, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
                Box(Modifier.graphicsLayer { translationY = rise.value * 24.dp.toPx(); alpha = 1f - rise.value }) {
                    app.aether.ui.common.CardRow(songs.orEmpty(), drift = true, even = true)
                }
            }
        }
        picks.note?.let {
            Txt(it, Type.Meta, color = Ink.Grey, align = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
        }
    }
}

/** The carousel's covers while the next songs come: the same glass cards, swept by one light. */
@Composable
private fun PicksBones() {
    app.aether.core.designsystem.component.Skeleton(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = Space.edge, top = 22.dp, bottom = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            repeat(3) {
                Column {
                    app.aether.core.designsystem.component.Bone(Modifier.size(150.dp), corner = 18.dp)
                    Spacer(Modifier.height(12.dp))
                    app.aether.core.designsystem.component.Bone(Modifier.width(112.dp).height(13.dp), corner = 4.dp)
                    Spacer(Modifier.height(8.dp))
                    app.aether.core.designsystem.component.Bone(Modifier.width(78.dp).height(11.dp), corner = 4.dp)
                }
            }
        }
    }
}

private const val PicksShownKey = "home:picks:shown"
private const val PicksKey = "home:picks"
