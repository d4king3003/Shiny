package app.shiny.desktop.ui

import app.aether.core.model.Artist
import app.aether.core.model.ArtistRef
import app.shiny.desktop.ForYouState
import app.aether.core.model.Outcome
import app.shiny.desktop.spotify.SpotifyHub
import app.shiny.desktop.spotify.SpotifyItem
import app.shiny.desktop.ui.deskDeck as deckOf
import kotlinx.coroutines.launch
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.aether.core.lyrics.Lyrics
import app.aether.core.lyrics.LyricsRequest
import app.aether.core.lyrics.LyricsResult
import app.aether.core.model.EqTunings
import app.aether.core.model.Track
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/*
 * Desktop mode: the window is put away and the screen belongs to the music: a clock, the queue, the
 * covers in a carousel, the words rising line by line, glass controls, and the light round the edges.
 */

/** The door to it, at the head of Listen. */
@Composable
fun DeskCard(modifier: Modifier = Modifier) {
    val nav = LocalNav.current
    val track = deck().playback.collectAsState().value.current
    val colours = rememberCoverColours(track)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp))
            .background(Brush.horizontalGradient(listOf(colours[0].copy(alpha = 0.26f), colours[1].copy(alpha = 0.10f), Color.White.copy(alpha = 0.04f))))
            .pressable({ nav.desk = true; nav.deskOnlyLight = false }, hover = 0.86f)
            .padding(horizontal = 30.dp, vertical = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt("Modo escritorio", Type.Display)
            Spacer(Modifier.height(6.dp))
            Txt("La ventana se oculta y tu pantalla se llena de luz, portadas y letra al ritmo de la música.", Type.Aside, color = Ink.Grey)
        }
        Spacer(Modifier.width(18.dp))
        Pill("Solo luz", { nav.desk = true; nav.deskOnlyLight = true })
        Spacer(Modifier.width(10.dp))
        Pill("Abrir", { nav.desk = true; nav.deskOnlyLight = false }, lit = true, icon = Glyph.Play)
    }
}

fun leaveDesk(nav: Nav) {
    SpotifyHub.stop()
    nav.desk = false
    nav.deskOnlyLight = false
}

/** The light's colour sets, one per dot: the first takes the cover's own. */
private val DeskStyles = listOf(
    null,
    listOf(Color(0xFFFF8A2B), Color(0xFFFFC04D), Color(0xFFFF5A1F)),
    listOf(Color(0xFFFF3D8B), Color(0xFFFF7AB8), Color(0xFFB14DFF)),
    listOf(Color(0xFF2BD9FF), Color(0xFF4D7CFF), Color(0xFF7AF0E0)),
    listOf(Color(0xFF42F08A), Color(0xFFC6FF4D), Color(0xFF1FD6B0)),
    listOf(Color(0xFFB14DFF), Color(0xFF5B5BFF), Color(0xFFFF4DE1)),
    listOf(Color(0xFFFFFFFF), Color(0xFFBFD0FF), Color(0xFFFFE9CF)),
)

@Composable
fun rememberDeskColours(nav: Nav, track: Track?): List<Color> {
    val cover = rememberCoverColours(track)
    return DeskStyles.getOrNull(nav.deskStyle) ?: cover
}

private enum class Pop { Source, More, Words, Sound, Volume, Light }

/**
 * The whole screen's picture, laid out as the reference is on a 1920 by 1080 screen and scaled to this one.
 * [light] draws the edge light inside it (for the snapshot; on screen it has a window of its own).
 */
@Composable
fun DeskStage(services: AppServices, nav: Nav, light: Boolean = false) {
    CompositionLocalProvider(LocalApp provides services, LocalNav provides nav) {
        val deck = deckOf(services, nav)
        val playback by deck.playback.collectAsState()
        val sound by deck.sound.collectAsState()
        val track = playback.current
        // Spotify takes over from Shiny's own player; Windows is watched only while it's chosen.
        LaunchedEffect(nav.deskSpotify) {
            if (nav.deskSpotify) { services.player.engine.setPlaying(false); SpotifyHub.watch() } else SpotifyHub.stop()
        }
        val colours = rememberDeskColours(nav, track)
        val pulse = rememberPulse()
        // The wall moves on to the next song's picture and film as their passage begins, so it crosses with the music.
        var arriving by remember { mutableStateOf<Track?>(null) }
        LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(100)
                val p = services.player.engine.passage
                val to = (p?.to as? Track)?.takeIf { p.ms >= 0 && p.ms < p.lengthMs }
                if (arriving?.id != to?.id) arriving = to
            }
        }
        val wallTrack = arriving ?: track
        val clips = rememberDeskClips(wallTrack)
        // Each song starts on its own video.
        LaunchedEffect(wallTrack?.id) { nav.deskClip = 0 }
        val behind = remember { Backdrop() }
        var searching by remember { mutableStateOf(nav.deskMenu == "Search") }
        var pop by remember { mutableStateOf(Pop.entries.firstOrNull { it.name == nav.deskMenu }) }
        // Automix on for what's playing: its playlist has transitions, and they're switched on (or being made now).
        val shelfNow by services.library.shelf.collectAsState()
        val mixing by services.autoMix.progress.collectAsState()
        val automixOn = playback.from?.let { id -> mixing.containsKey(id) || shelfNow.playlist(id)?.let { it.mixing && it.transitions.isNotEmpty() } == true } == true
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val density = LocalDensity.current
            val k = minOf(constraints.maxWidth / 1920f, constraints.maxHeight / 1080f)
            val screenW = constraints.maxWidth / k
            val screenH = constraints.maxHeight / k
            Box(Modifier.fillMaxSize().backdropSource(behind)) { Wall(wallTrack, clips.getOrNull(nav.deskClip), sound.playing && !sound.loading, pulse) }
            CompositionLocalProvider(LocalBackdrop provides behind, LocalDensity provides Density(k, 1f)) {
                Box(Modifier.size(screenW.dp, screenH.dp)) {
                    Clock(colours[0], Modifier.align(Alignment.TopCenter).padding(top = 62.dp))
                    // The one cover is drawn before the list, so it can slip away behind it.
                    val single by animateFloatAsState(if (nav.deskArtist == null && nav.deskLyrics && nav.deskCovers == 1) 1f else 0f, Motion.fluid(0.8f, 0.85f, 0.001f))
                    if (track != null && single > 0.002f) OneCover(track, Modifier.align(Alignment.TopStart).padding(start = (screenW / 2f - 430f).dp, top = 440.dp).slipping { single })
                    if (screenW >= 1700f) Queue(colours[0], pulse, Modifier.align(Alignment.TopStart).padding(start = 205.dp, top = 355.dp).width(315.dp).height(640.dp))
                    if (track == null) {
                        Suggestions(Modifier.align(Alignment.TopCenter))
                    } else {
                        // The covers in the middle with the words in a line below, or the covers away and the words there, large.
                        // Covers come up from the back to the front with a bounce, and fall back the way they came.
                        val cards by animateFloatAsState(if (nav.deskArtist == null && (nav.deskCovers == 0 || !nav.deskLyrics)) 1f else 0f, Motion.fluid(0.75f, 0.68f, 0.001f))
                        if (cards > 0.002f) Carousel(Modifier.align(Alignment.TopCenter).padding(top = 448.dp).arriving { cards }, playback.queue, playback.index) { at -> val p = services.player; if (at != playback.index) p.jumpTo(at) else p.toggle() }
                        // The words settle into their new place as the covers move.
                        val settle = remember { androidx.compose.animation.core.Animatable(1f) }
                        var laid by remember { mutableStateOf(nav.deskCovers) }
                        LaunchedEffect(nav.deskCovers) {
                            if (laid != nav.deskCovers) {
                                laid = nav.deskCovers
                                settle.snapTo(0f)
                                settle.animateTo(1f, Motion.fluid(0.7f, 0.8f, 0.001f))
                            }
                        }
                        Box(Modifier.fillMaxSize().graphicsLayer { val k = settle.value; alpha = if (nav.deskArtist != null && nav.deskCovers != 0) 0f else k.coerceIn(0f, 1f); scaleX = 0.88f + 0.12f * k; scaleY = 0.88f + 0.12f * k }) {
                        if (nav.deskLyrics) {
                            if (nav.deskCovers == 0) DeskLyrics(track, colours[0], nav.deskWords, false, pulse, Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp).width(1300.dp).height(96.dp))
                            // Beside the one cover the words are set in what's left, a little smaller.
                            else if (nav.deskCovers == 1) Box(Modifier.align(Alignment.TopStart).padding(start = (screenW / 2f - 110f).dp, top = 430.dp).width(940.dp).height(390.dp).graphicsLayer { scaleX = 0.82f; scaleY = 0.82f }) {
                                DeskLyrics(track, colours[0], nav.deskWords, true, pulse, Modifier.fillMaxSize())
                            }
                            else DeskLyrics(track, colours[0], nav.deskWords, true, pulse, Modifier.align(Alignment.TopCenter).padding(top = 430.dp).width(if (screenW >= 1700f) 900.dp else 1300.dp).height(390.dp))
                        }
                        }
                    }
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 836.dp).width(830.dp)) {
                        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                            // The eye: only the cover beside the words, shown or put away. The words stay.
                            DeskKey(if (nav.deskCovers == 2) DeskIcon.EyeOff else DeskIcon.Eye, {
                                nav.deskCovers = if (nav.deskCovers == 1) 2 else 1
                                nav.deskSide = nav.deskCovers
                                nav.deskLyrics = true
                                nav.deskArtist = null
                            }, mine = 22.dp, box = 46.dp, disc = true)
                            Dots(clips.size, Modifier.padding(start = 14.dp))
                        }
                        // Without its glass the player names the song up here, between the dots and the keys.
                        if (nav.deskClearBar && track != null) Column(Modifier.align(Alignment.Center).padding(end = 6.dp).width(300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            DeskText(track.title, 17.sp, weight = FontWeight.SemiBold)
                            Row {
                                track.artists.forEachIndexed { i, a ->
                                    if (i > 0) DeskText(", ", 14.sp, color = Color.White.copy(alpha = 0.6f))
                                    Box(Modifier.pressable({ if (!nav.deskSpotify) nav.deskArtist = a }, hover = 0.6f)) { DeskText(a.name, 14.sp, color = Color.White.copy(alpha = 0.75f)) }
                                }
                            }
                        }
                        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            // Only the carousel, on and off; off, the words go back to how the eye had them.
                            DeskKey(DeskIcon.Cards, {
                                if (nav.deskCovers == 0) nav.deskCovers = nav.deskSide else { nav.deskSide = nav.deskCovers; nav.deskCovers = 0 }
                                nav.deskLyrics = true
                                nav.deskArtist = null
                            }, mine = 22.dp, box = 46.dp, disc = true)
                            DeskKey(DeskIcon.Search, { searching = !searching; pop = null }, mine = 22.dp, box = 46.dp, disc = true)
                            DeskKey(DeskIcon.Ring, { pop = if (pop == Pop.Light) null else Pop.Light; searching = false }, mine = 22.dp, box = 46.dp, disc = true)
                            DeskKey(DeskIcon.Collapse, { nav.deskLight = true; nav.deskOnlyLight = true }, mine = 22.dp, box = 46.dp, disc = true)
                        }
                    }
                    // The artist rises over the covers; their name in the bar is what opens it.
                    val shown by animateFloatAsState(if (nav.deskArtist != null) 1f else 0f, Motion.fluid(0.55f, 0.75f, 0.001f))
                    var last by remember { mutableStateOf(nav.deskArtist) }
                    nav.deskArtist?.let { last = it }
                    if (shown > 0.002f) last?.let { who ->
                        DeskArtist(who, track?.artists.orEmpty().takeIf { all -> all.any { it.name == who.name } }.orEmpty(), Modifier.align(Alignment.TopCenter).padding(top = 405.dp).width(830.dp).height(480.dp).arriving { shown }, { nav.deskArtist = it }) { nav.deskArtist = null }
                    }
                    // Discord: a key at the right edge, its panel sliding in under it.
                    DeskKey(DeskIcon.Chat, { nav.deskDiscord = !nav.deskDiscord }, mine = 22.dp, box = 46.dp, disc = true, modifier = Modifier.align(Alignment.TopEnd).padding(top = 292.dp, end = 56.dp))
                    val chat by animateFloatAsState(if (nav.deskDiscord) 1f else 0f, Motion.fluid(0.6f, 0.8f, 0.001f))
                    if (chat > 0.002f) DeskDiscord(
                        Modifier.align(Alignment.TopEnd).padding(top = 350.dp, end = 56.dp).graphicsLayer {
                            alpha = chat.coerceIn(0f, 1f)
                            translationX = (1f - chat) * 380f * this.density
                            rotationY = -12f - (1f - chat) * 30f
                            cameraDistance = 12f
                        }.width(300.dp),
                    )
                    PlayerBar(Modifier.align(Alignment.TopCenter).padding(top = 896.dp), pop, automixOn) { pop = if (pop == it) null else it; searching = false }
                    pop?.let { open ->
                        // A press anywhere else puts it away.
                        Box(Modifier.size(screenW.dp, 825.dp).pointerInput(open) { detectTapGestures { pop = null } })
                        Popup(
                            open,
                            Modifier.align(Alignment.TopCenter).padding(top = 324.dp).offset(x = if (open == Pop.Source) (-265).dp else 265.dp).width(300.dp).height(500.dp),
                            { searching = true; pop = null },
                        )
                    }
                    if (searching) SearchPane(Modifier.align(Alignment.TopCenter).padding(top = 300.dp).width(830.dp).height(524.dp)) { searching = false }
                }
            }
            if (light && nav.deskLight) EdgeLight(pulse, colours, Modifier.fillMaxSize(), nav.deskGlow, nav.deskGlowPlace)
        }
    }
}

/** The wallpaper: the song's moving cover when it has one, else its cover, deeply blurred and slowly breathing. */
@Composable
private fun Wall(track: Track?, clip: Track?, playing: Boolean, pulse: State<Pulse>) {
    val nav = LocalNav.current
    if (track == null) return
    var filming by remember(clip?.id) { mutableStateOf(false) }
    // The film that was showing stays under the new one until that has its first picture, then thins away: they cross.
    var last by remember { mutableStateOf<Pair<Track, Track>?>(null) }
    var leaving by remember { mutableStateOf<Pair<Track, Track>?>(null) }
    LaunchedEffect(clip?.id) {
        val before = last
        if (clip == null) {
            if (before != null) leaving = before
        } else {
            if (before != null && before.first.id != clip.id) leaving = before
            last = clip to track
        }
    }
    val goes = remember(leaving) { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(leaving, filming) {
        if (leaving == null) return@LaunchedEffect
        if (!filming) kotlinx.coroutines.delay(8000)
        goes.animateTo(0f, Motion.fluid(0.9f, 1f, 0.002f))
        leaving = null
    }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val p = pulse.value
            val k = 1.08f + 0.025f * kotlin.math.sin(p.seconds * 0.25f) + 0.012f * p.beat
            scaleX = k
            scaleY = k
        },
    ) {
        Picture(track.artwork, 1200, Modifier.fillMaxSize().blur(50.dp), androidx.compose.ui.graphics.RectangleShape)
        if (nav.deskVideo && clip == null) {
            val film = rememberSongFilm(track)
            if (film != null) {
                var framed by remember(film) { mutableStateOf(false) }
                val up by animateFloatAsState(if (framed) 1f else 0f, Motion.fluid(0.9f, 1f, 0.002f))
                Film(film, playing = playing, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = up }, mono = false, widest = 1920) { framed = true }
            }
        }
    }
    val old = leaving
    if (nav.deskVideo && old != null && old.first.id != clip?.id) {
        androidx.compose.runtime.key(old.first.id) { DeskFilm(old.first, old.second, playing, Modifier.fillMaxSize().graphicsLayer { alpha = goes.value }, follow = false) {} }
    }
    if (nav.deskVideo && clip != null) {
        val up by animateFloatAsState(if (filming) 1f else 0f, Motion.fluid(0.9f, 1f, 0.002f))
        androidx.compose.runtime.key(clip.id) { DeskFilm(clip, track, playing, Modifier.fillMaxSize().graphicsLayer { alpha = up }) { filming = true } }
    }
    // A video is let through more than the blurred cover is.
    val shade = if ((filming || leaving != null) && nav.deskVideo) 0.55f else 1f
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.5f * shade), 0.5f to Color.Black.copy(alpha = 0.35f * shade), 1f to Color.Black.copy(alpha = 0.7f * shade))))
}

/** Stands in front at 1; at 0 it's gone, far back, low and tipped away. */
private fun Modifier.arriving(at: () -> Float): Modifier = graphicsLayer {
    val k = at()
    val away = 1f - k
    alpha = (k * 1.5f).coerceIn(0f, 1f)
    scaleX = 0.45f + 0.55f * k
    scaleY = 0.45f + 0.55f * k
    translationY = away * 210f * density
    rotationX = away * 48f
    cameraDistance = 12f
}

/** Slides off to the left, turning and fading as it goes; comes back the same way. */
private fun Modifier.slipping(at: () -> Float): Modifier = graphicsLayer {
    val k = at()
    val away = 1f - k
    alpha = k.coerceIn(0f, 1f)
    translationX = -away * 380f * density
    scaleX = 0.82f + 0.18f * k
    scaleY = 0.82f + 0.18f * k
    rotationY = away * 40f
    cameraDistance = 12f
}

/** Lifts and leans after the pointer while it's over. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.leaning(): Modifier {
    var over by remember { mutableStateOf(false) }
    var lean by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val lift by animateFloatAsState(if (over) 1f else 0f, Motion.fluid(0.35f, 0.6f, 0.002f))
    val x by animateFloatAsState(if (over) lean.x else 0f, Motion.fluid(0.3f, 0.75f, 0.002f))
    val y by animateFloatAsState(if (over) lean.y else 0f, Motion.fluid(0.3f, 0.75f, 0.002f))
    return onPointerEvent(PointerEventType.Enter) { over = true }
        .onPointerEvent(PointerEventType.Exit) { over = false }
        .onPointerEvent(PointerEventType.Move) { event ->
            val p = event.changes.first().position
            lean = androidx.compose.ui.geometry.Offset((p.x / size.width * 2f - 1f).coerceIn(-1f, 1f), (p.y / size.height * 2f - 1f).coerceIn(-1f, 1f))
        }
        .graphicsLayer {
            scaleX = 1f + 0.07f * lift
            scaleY = 1f + 0.07f * lift
            rotationY = x * 18f
            rotationX = -y * 12f
            cameraDistance = 14f
        }
}

/** The date over the hour, tall and narrow, in the light's colour. */
@Composable
private fun Clock(colour: Color, modifier: Modifier) {
    val now by produceState(LocalDateTime.now()) {
        while (true) { kotlinx.coroutines.delay(1_000); value = LocalDateTime.now() }
    }
    val spanish = remember { Locale.forLanguageTag("es") }
    val ink by androidx.compose.animation.animateColorAsState(colour, Motion.fluid(1.2f))
    Column(modifier.leaning(), horizontalAlignment = Alignment.CenterHorizontally) {
        DeskText(now.format(DateTimeFormatter.ofPattern("EEE d MMM", spanish)).replaceFirstChar { it.uppercase() }, DeskDateSize * 1.15f, color = androidx.compose.ui.graphics.lerp(ink, Color.White, 0.15f), weight = FontWeight.SemiBold)
        // Drawn by hand, thin and very tall: no Windows face is this narrow without being heavy.
        androidx.compose.foundation.layout.Row(Modifier.padding(top = 14.dp).height(306.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            for (c in now.format(DateTimeFormatter.ofPattern("h:mm"))) ClockDigit(c, ink)
        }
    }
}

/** One figure of the clock, its line [thick] wide inside a box of 54 by 270: a deep fill with a bright edge. */
@Composable
private fun ClockDigit(c: Char, ink: Color) {
    val wide = if (c == ':') 14f else 54f
    androidx.compose.foundation.Canvas(Modifier.size(wide.dp, 270.dp)) {
        val u = size.height / 270f
        val thick = 12f
        val l = thick / 2f
        val r = wide - l
        val t = l
        val b = 270f - l
        val mid = (r - l) / 2f
        val cx = wide / 2f
        val p = androidx.compose.ui.graphics.Path()
        fun move(x: Float, y: Float) = p.moveTo(x * u, y * u)
        fun line(x: Float, y: Float) = p.lineTo(x * u, y * u)
        /** Part of the oval [mid] round whose centre is at height [y]. */
        fun arc(y: Float, from: Float, sweep: Float, start: Boolean = false) =
            p.arcTo(androidx.compose.ui.geometry.Rect(l * u, (y - mid) * u, r * u, (y + mid) * u), from, sweep, start)
        val top = t + mid
        val low = b - mid
        when (c) {
            '0' -> { arc(top, 180f, 180f, true); arc(low, 0f, 180f); p.close() }
            '1' -> { move(cx - 15f, t + 26f); line(cx + 6f, t); line(cx + 6f, b) }
            '2' -> { arc(top, 180f, 180f, true); line(r, top + 28f); line(l, b); line(r, b) }
            '3' -> { arc(top, 190f, 170f, true); line(r, 105f); p.quadraticTo(r * u, 132f * u, cx * u - 6f * u, 132f * u); p.quadraticTo(r * u, 132f * u, r * u, 162f * u); arc(low, 0f, 170f) }
            '4' -> { move(r - 8f, b); line(r - 8f, t); line(l, 190f); line(r, 190f) }
            '5' -> { move(r, t); line(l, t); line(l, 125f); arc(125f + mid, 200f, 160f); arc(low, 0f, 170f) }
            '6' -> { arc(top, 350f, -170f, true); line(l, low); arc(low, 180f, -180f); line(r, 150f); arc(150f, 0f, -180f) }
            '7' -> { move(l, t); line(r, t); line(l + 10f, b) }
            '8' -> {
                p.addRoundRect(androidx.compose.ui.geometry.RoundRect((l + 2f) * u, t * u, (r - 2f) * u, 130f * u, androidx.compose.ui.geometry.CornerRadius((mid - 2f) * u)))
                p.addRoundRect(androidx.compose.ui.geometry.RoundRect(l * u, 130f * u, r * u, b * u, androidx.compose.ui.geometry.CornerRadius(mid * u)))
            }
            '9' -> { arc(low, 170f, -170f, true); line(r, top); arc(top, 0f, -180f); line(l, 120f); arc(120f, 180f, -180f) }
            else -> { for (y in listOf(95f, 185f)) drawCircle(androidx.compose.ui.graphics.lerp(ink, Color.White, 0.3f), 7f * u, androidx.compose.ui.geometry.Offset(cx * u, y * u)); return@Canvas }
        }
        fun trace(width: Float, colour: Color) = drawPath(p, colour, style = Stroke(width * u, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        trace(thick, androidx.compose.ui.graphics.lerp(ink, Color.White, 0.4f).copy(alpha = 0.95f))
        trace(thick - 4f, androidx.compose.ui.graphics.lerp(ink, Color.Black, 0.2f))
    }
}

private const val DriftMs = 2600

/** The covers on cards of glass, the one that's playing in front. The wheel goes through them without touching the music; a press plays. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Carousel(modifier: Modifier, queue: List<Track>, index: Int, auto: Boolean = false, press: (Int) -> Unit) {
    // A long enough queue goes round, so there are covers at both sides from its first song.
    val n = queue.size
    // The card in front: the song's, until the wheel moves on from it.
    var front by remember { mutableStateOf(index.coerceAtLeast(0)) }
    LaunchedEffect(index, n) {
        // The shorter way round to the new song.
        if (index >= 0) front = if (n >= 5) front + (index - front + n / 2).mod(n) - n / 2 else index
    }
    // With nothing chosen yet it drifts by itself, at an even pace, and leaves the wheel alone for a few seconds after the listener moves it.
    var touched by remember { mutableStateOf(0L) }
    LaunchedEffect(auto, n) {
        if (!auto || n < 5) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(DriftMs - 100L)
            if (System.currentTimeMillis() - touched > 3000) front += 1
        }
    }
    var turned by remember { mutableStateOf(0f) }
    val place by animateFloatAsState(front.toFloat(), if (auto) androidx.compose.animation.core.tween(DriftMs, easing = androidx.compose.animation.core.LinearEasing) else Motion.fluid(0.55f, 0.82f, 0.001f))
    Box(
        modifier.width(900.dp).height(360.dp)
            .onPointerEvent(PointerEventType.Scroll) { event ->
            touched = System.currentTimeMillis()
            // A notch of a wheel is one card; a touchpad's small steps add up to one.
            turned += event.changes.sumOf { (it.scrollDelta.y + it.scrollDelta.x).toDouble() }.toFloat()
            val steps = turned.toInt()
            if (steps != 0) {
                turned -= steps
                front = if (n >= 5) front + steps else (front + steps).coerceIn(0, (n - 1).coerceAtLeast(0))
            }
            event.changes.forEach { it.consume() }
        },
        contentAlignment = Alignment.Center,
    ) {
        for (i in (front - 3)..(front + 3)) {
            val at = if (n >= 5) i.mod(n) else i
            val track = queue.getOrNull(at) ?: continue
            androidx.compose.runtime.key(i) {
                val shape = RoundedCornerShape(24.dp)
                // Under the pointer a card lifts and leans after it; x and y run from -1 to 1 across it.
                var over by remember { mutableStateOf(false) }
                var lean by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                val lift by animateFloatAsState(if (over) 1f else 0f, Motion.fluid(0.35f, 0.6f, 0.002f))
                val leanX by animateFloatAsState(if (over) lean.x else 0f, Motion.fluid(0.3f, 0.75f, 0.002f))
                val leanY by animateFloatAsState(if (over) lean.y else 0f, Motion.fluid(0.3f, 0.75f, 0.002f))
                Column(
                    Modifier.zIndex(-abs(i - place))
                        .onPointerEvent(PointerEventType.Enter) { over = true }
                        .onPointerEvent(PointerEventType.Exit) { over = false }
                        .onPointerEvent(PointerEventType.Move) { event ->
                            touched = System.currentTimeMillis()
                            val p = event.changes.first().position
                            lean = androidx.compose.ui.geometry.Offset((p.x / size.width * 2f - 1f).coerceIn(-1f, 1f), (p.y / size.height * 2f - 1f).coerceIn(-1f, 1f))
                        }
                        .graphicsLayer {
                            val d = i - place
                            val far = abs(d)
                            val step = d.coerceIn(-1f, 1f)
                            translationX = (step * 228f + (d - step) * 138f) * density
                            rotationY = -step * 24f
                            val size = 1f - 0.17f * far.coerceAtMost(1f) - 0.08f * (far - 1f).coerceIn(0f, 1f)
                            scaleX = size * (1f + 0.07f * lift)
                            scaleY = size * (1f + 0.07f * lift)
                            rotationY += leanX * 14f
                            rotationX = -leanY * 10f
                            translationY = -10f * lift * density
                            alpha = (1f - (far - 2f).coerceAtLeast(0f)).coerceIn(0f, 1f)
                            cameraDistance = 16f
                        }
                        .width(276.dp).clip(shape)
                        .background(Brush.verticalGradient(listOf(Color(0xE6262B2E), Color(0xE63A4040))))
                        .border(1.5.dp, DeskRim, shape)
                        .pressable({ press(at) }, hover = 0.9f)
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Picture(track.artwork, 600, Modifier.size(252.dp), RoundedCornerShape(16.dp))
                    Spacer(Modifier.height(14.dp))
                    DeskText(track.title, 20.sp, weight = FontWeight.SemiBold)
                    DeskText(track.artistLine, 16.sp, color = Color.White.copy(alpha = 0.62f))
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}

/** Before anything is chosen: songs for the listener, turning by themselves on the same wheel; a press plays one. */
@Composable
private fun Suggestions(modifier: Modifier) {
    val app = LocalApp.current
    val made by app.forYou.state.collectAsState()
    LaunchedEffect(Unit) { app.forYou.ensure() }
    val mine = (made as? ForYouState.Ready)?.value
    // What's new to them and goes with their taste, with a few of their own among it; failing that, the catalogue's front page.
    val front by androidx.compose.runtime.produceState(emptyList<Track>(), mine) {
        val own = mine?.let { m ->
            val fresh = m.songs.take(10)
            val again = m.again.take(5)
            buildList { for (i in 0 until maxOf(fresh.size, again.size)) { fresh.getOrNull(i)?.let(::add); if (i % 2 == 1) again.getOrNull(i / 2)?.let(::add) } }.distinctBy { it.id.value }
        }.orEmpty()
        value = own.ifEmpty {
            val feed = (runCatching { app.source.home() }.getOrNull() as? Outcome.Ok)?.value
            feed?.sections?.flatMap { it.items }?.filterIsInstance<Track>()?.distinctBy { it.id.value }?.take(14).orEmpty()
        }
    }
    Box(modifier.fillMaxSize()) {
        if (front.size >= 5) {
            Carousel(Modifier.align(Alignment.TopCenter).padding(top = 448.dp), front, -1, auto = true) { at -> app.player.play(front, at) }
            DeskText(if (mine != null) "Para ti, según lo que escuchas · pulsa una para ponerla" else "Lo que suena ahora · pulsa una para ponerla", 18.sp, Modifier.align(Alignment.TopCenter).padding(top = 400.dp), Color.White.copy(alpha = 0.7f))
        } else {
            DeskText("Nada suena todavía. Pulsa la lupa y elige una canción.", 24.sp, Modifier.align(Alignment.Center), Color.White.copy(alpha = 0.8f))
        }
    }
}

/** "Me gusta" and the listener's playlists; a press opens one, and only a press on a song of it plays. */
@Composable
private fun MyLists() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val shelf by app.library.shelf.collectAsState()
    val all = listOf(Triple("Me gusta", shelf.liked, null as Long?)) + shelf.playlists.map { Triple(it.title, it.tracks, it.id as Long?) }
    val open = all.firstOrNull { (_, _, id) -> (id ?: -1L) == nav.deskOpenList }
    if (open != null) {
        val (title, tracks, id) = open
        androidx.compose.runtime.key(nav.deskOpenList) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                item { DeskText(title, 16.sp, Modifier.padding(8.dp), weight = FontWeight.Bold) }
                if (tracks.isEmpty()) item { DeskText("Esta lista está vacía.", 14.sp, Modifier.padding(8.dp), Color.White.copy(alpha = 0.6f)) }
                itemsIndexed(tracks) { i, t ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).pressable({ app.player.play(tracks, i, id); nav.deskLists = false; nav.deskOpenList = null }, hover = 0.7f).padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Picture(t.artwork, 120, Modifier.size(46.dp), RoundedCornerShape(9.dp))
                        Spacer(Modifier.width(12.dp))
                        Column {
                            DeskText(t.title, 16.sp, weight = FontWeight.SemiBold)
                            DeskText(t.artistLine, 13.5.sp, color = Color.White.copy(alpha = 0.55f))
                        }
                    }
                }
            }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
        item { DeskText("Tus listas", 16.sp, Modifier.padding(8.dp), weight = FontWeight.Bold) }
        itemsIndexed(all) { _, (title, tracks, id) ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).pressable({ nav.deskOpenList = id ?: -1L }, hover = 0.7f).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                    val cover = tracks.firstOrNull()
                    if (cover != null) Picture(cover.artwork, 120, Modifier.fillMaxSize(), RoundedCornerShape(9.dp)) else DeskMark(DeskIcon.Lists, 18.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    DeskText(title, 16.sp, weight = FontWeight.SemiBold)
                    DeskText(if (tracks.size == 1) "1 canción" else "${tracks.size} canciones", 13.5.sp, color = Color.White.copy(alpha = 0.55f))
                }
            }
        }
    }
}

/** "A continuación": loose on the picture, turned a little towards the middle, the song that's on in a frame of its colour. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun Queue(colour: Color, pulse: State<Pulse>, modifier: Modifier) {
    val player = deck()
    val own = LocalApp.current.player
    val sound by player.sound.collectAsState()
    val playback by player.playback.collectAsState()
    val nav = LocalNav.current
    // The listener's own playlists; Spotify's aren't here.
    val choosing = nav.deskLists && !player.spotify
    val first = playback.current
    if (first == null) {
        // Nothing on yet: a playlist is a way to begin.
        if (!player.spotify) Column(modifier.graphicsLayer { rotationY = 21f; cameraDistance = 9f }) {
            if (nav.deskOpenList != null) DeskKey(DeskIcon.Lists, { nav.deskOpenList = null }, mine = 18.dp, box = 36.dp, disc = true)
            MyLists()
        }
        return
    }
    val list = rememberLazyListState()
    LaunchedEffect(playback.index, playback.queue.size) { if (playback.index >= 0) list.animateScrollToItem(playback.index) }
    val source = LocalApp.current.source
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var asking by remember { mutableStateOf(false) }
    // Other songs to follow this one: from its radio, those not already in the list first.
    fun refresh() {
        if (asking) return
        asking = true
        val first = first ?: return
        scope.launch {
            val found = (runCatching { source.upNext(first) }.getOrNull() as? app.aether.core.model.Outcome.Ok)?.value?.tracks.orEmpty()
            // Not if the song has changed while it was being asked.
            if (player.playback.value.current?.id == first.id) {
                val had = player.playback.value.queue.map { it.id }.toSet()
                val (old, new) = found.filter { it.id != first.id }.distinctBy { it.id }.partition { it.id in had }
                own.replaceUpcoming(new.shuffled() + old.shuffled())
            }
            asking = false
        }
    }
    Column(modifier.graphicsLayer { rotationY = 21f; cameraDistance = 9f }) {
        Row(Modifier.padding(start = 6.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp)) {
                playback.queue.drop(playback.index).take(4).forEachIndexed { i, t ->
                    Picture(t.artwork, 120, Modifier.padding(start = (26 * (i % 2)).dp, top = (26 * (i / 2)).dp).size(25.dp), RoundedCornerShape(6.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                DeskText("A continuación", 19.sp, weight = FontWeight.Bold)
                DeskText(if (asking) "Buscando otras…" else "Después de ${first.title}", 14.sp, color = Color.White.copy(alpha = 0.6f))
            }
            // Spotify's own list isn't Shiny's to change.
            if (!player.spotify) {
                DeskKey(DeskIcon.Lists, { if (nav.deskLists && nav.deskOpenList != null) nav.deskOpenList = null else { nav.deskLists = !nav.deskLists; nav.deskOpenList = null } }, mine = 18.dp, box = 36.dp, disc = true, lit = choosing)
                Spacer(Modifier.width(6.dp))
                DeskKey(DeskIcon.Refresh, ::refresh, mine = 18.dp, box = 36.dp, disc = true)
            }
        }
        if (choosing) {
            MyLists()
            return@Column
        }
        // Room at the sides for the card that stands out.
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
            itemsIndexed(playback.queue) { i, t ->
                val on = i == playback.index
                val shape = RoundedCornerShape(14.dp)
                // The song that's on comes out of the list: a slab of glass with its own thickness and shadow.
                val out by animateFloatAsState(if (on) 1f else 0f, Motion.fluid(0.5f, 0.62f, 0.002f))
                val lit = androidx.compose.ui.graphics.lerp(colour, Color.White, 0.2f)
                // Under the pointer, a song to come can be moved or taken out.
                var over by remember { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().zIndex(out)
                        .onPointerEvent(PointerEventType.Enter) { over = true }
                        .onPointerEvent(PointerEventType.Exit) { over = false }
                        .graphicsLayer {
                            scaleX = 1f + 0.05f * out
                            scaleY = 1f + 0.12f * out
                            rotationY = -9f * out
                            rotationX = 5f * out
                            cameraDistance = 10f
                        }
                        .padding(vertical = (5f * out.coerceAtLeast(0f)).dp)
                        .then(
                            if (!on) Modifier.clip(shape) else Modifier
                                .shadow((18f * out.coerceAtLeast(0f)).dp, shape, ambientColor = colour, spotColor = colour)
                                // The slab's side, showing below and to the left of its face.
                                .drawBehind { drawRoundRect(androidx.compose.ui.graphics.lerp(colour, Color.Black, 0.45f), androidx.compose.ui.geometry.Offset(-5.dp.toPx() * out, 5.dp.toPx() * out), size, androidx.compose.ui.geometry.CornerRadius(14.dp.toPx())) }
                                .clip(shape)
                                .background(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(Color(0xFF5A6462), colour, 0.18f), Color(0xFF2A302F))))
                                .border(1.5.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.75f), colour)), shape),
                        )
                        .pressable({ player.jumpTo(i) }, hover = 0.7f).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Picture(t.artwork, 120, Modifier.size(46.dp), RoundedCornerShape(9.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        DeskText(t.title, 16.sp, color = if (on) androidx.compose.ui.graphics.lerp(colour, Color.White, 0.2f) else Color.White.copy(alpha = 0.9f), weight = FontWeight.SemiBold)
                        DeskText(t.artistLine, 13.5.sp, color = Color.White.copy(alpha = 0.55f))
                    }
                    if (over && !on && !player.spotify) {
                        if (i > playback.index + 1) DeskKey(DeskIcon.Up, { own.moveInQueue(i, i - 1) }, mine = 16.dp, box = 26.dp)
                        if (i > playback.index && i < playback.queue.lastIndex) DeskKey(DeskIcon.Down, { own.moveInQueue(i, i + 1) }, mine = 16.dp, box = 26.dp)
                        DeskKey(DeskIcon.Close, { own.removeFromQueue(i) }, mine = 14.dp, box = 26.dp)
                    }
                    if (on) {
                        Spacer(Modifier.width(8.dp))
                        // Little waves while it sounds; they rest as dots when it's paused.
                        Canvas(Modifier.size(22.dp, 20.dp)) {
                            val p = pulse.value
                            val bar = size.width / 7f
                            for (n in 0 until 4) {
                                val swing = kotlin.math.abs(kotlin.math.sin(p.seconds * (5.2f + n * 1.7f) + n * 1.9f))
                                val tall = if (sound.playing) size.height * (0.2f + 0.8f * swing * (0.55f + 0.45f * maxOf(p.beat, p.body).coerceIn(0f, 1f))) else bar
                                val x = bar / 2f + n * bar * 2f
                                drawLine(lit, androidx.compose.ui.geometry.Offset(x, size.height - bar / 2f), androidx.compose.ui.geometry.Offset(x, size.height - tall.coerceAtLeast(bar) + bar / 2f), bar, androidx.compose.ui.graphics.StrokeCap.Round)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Round the three ways: the row of covers, one beside the words, the words alone. Choosing either of the last two turns the words on. */
private fun nextCovers(nav: Nav) {
    nav.deskCovers = (nav.deskCovers + 1) % 3
    if (nav.deskCovers != 0) nav.deskLyrics = true
}

/** The song's cover alone on its card, beside the words. */
@Composable
private fun OneCover(track: Track, modifier: Modifier) {
    val shape = RoundedCornerShape(26.dp)
    val app = LocalApp.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // A new song's card (cover, title, artists) is burned away by fire, and the new one is there behind it. In an Automix
    // passage the fire goes with the music: it burns as far as the passage has got, and the next song's card is under it.
    var shown by remember { mutableStateOf(track) }
    var into by remember { mutableStateOf<Track?>(null) }
    var along by remember { mutableStateOf(0f) }
    val current = androidx.compose.runtime.rememberUpdatedState(track)
    LaunchedEffect(Unit) {
        var waited = 0
        while (true) {
            kotlinx.coroutines.delay(40)
            val p = app.player.engine.passage
            val to = p?.to as? Track
            if (p != null && to != null && p.lengthMs > 0 && p.ms >= 0 && p.ms < p.lengthMs && to.id != shown.id) {
                into = to
                along = p.ms.toFloat() / p.lengthMs
                waited = 0
            } else if (into != null) {
                // The passage is over: once the song itself has changed the card that was coming is the one on show (a
                // passage that was stopped leaves the old one, after a moment).
                waited++
                if (current.value.id == into!!.id) { shown = into!!; into = null; waited = 0 }
                else if (waited > 50) { into = null; waited = 0 }
            }
        }
    }
    val bottom = into ?: track
    val burn = remember(track.id) { androidx.compose.animation.core.Animatable(if (shown.id == track.id || into != null) 1f else 0f) }
    LaunchedEffect(track.id) {
        if (shown.id != track.id && into == null) {
            burn.animateTo(1f, androidx.compose.animation.core.tween(1800, easing = androidx.compose.animation.core.LinearEasing))
            shown = track
        }
    }
    Column(modifier.width(292.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box {
        CoverCard(bottom, shape)
        if (shown.id != bottom.id) Box(Modifier.burning { if (into != null) along else burn.value }) { CoverCard(shown, shape) }
    }
    Spacer(Modifier.height(10.dp))
    Row(
        Modifier.clip(CircleShape).background(Color(0x8C25282B)).border(1.dp, DeskRim, CircleShape)
            .pressable({ scope.launch { DeskVersions.next(track, app.http) } }, hover = 0.8f).padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DeskMark(DeskIcon.Search, 15.dp)
        Spacer(Modifier.width(8.dp))
        DeskText(DeskVersions.label(track.id.toString()), 14.sp, weight = FontWeight.SemiBold)
    }
    }
}

/** The card the one cover stands on: its picture, the title and the artists. */
@Composable
private fun CoverCard(track: Track, shape: androidx.compose.ui.graphics.Shape) {
    val nav = LocalNav.current
    // Stood a little sideways, like the list beside it.
    Column(
        Modifier.leaning().graphicsLayer { rotationY = 16f; cameraDistance = 10f }.width(292.dp).clip(shape).background(Brush.verticalGradient(listOf(Color(0xE6262B2E), Color(0xE63A4040)))).border(1.5.dp, DeskRim, shape).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Picture(track.artwork, 600, Modifier.size(268.dp), RoundedCornerShape(17.dp))
        Spacer(Modifier.height(14.dp))
        DeskText(track.title, 20.sp, weight = FontWeight.SemiBold)
        Row {
            track.artists.forEachIndexed { i, a ->
                if (i > 0) DeskText(", ", 16.sp, color = Color.White.copy(alpha = 0.62f))
                Box(Modifier.pressable({ if (!nav.deskSpotify) nav.deskArtist = a }, hover = 0.6f)) { DeskText(a.name, 16.sp, color = Color.White.copy(alpha = 0.75f)) }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** The wallpaper's dots: each video found for the song, the last the cover alone. */
@Composable
private fun Dots(videos: Int, modifier: Modifier) {
    val nav = LocalNav.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        for (i in (0 until videos) + -1) {
            val on = nav.deskVideo && (nav.deskClip == i || (i == -1 && nav.deskClip !in 0 until videos))
            Box(Modifier.size(18.dp).pressable({ nav.deskClip = i; nav.deskVideo = true }, hover = 0.7f), contentAlignment = Alignment.Center) {
                Box(Modifier.size(if (on) 12.dp else 9.dp).background(Color.White.copy(alpha = if (on) 1f else 0.4f), CircleShape))
            }
        }
    }
}

/** The reference's bar: source, back, pause, forward, repeat, the song, heart, more, words, equaliser, moon, volume. */
@Composable
private fun PlayerBar(modifier: Modifier, open: Pop?, automix: Boolean, show: (Pop) -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val player = deck()
    val playback by player.playback.collectAsState()
    val sound by player.sound.collectAsState()
    val repeat by app.player.repeatOne.collectAsState()
    val shelf by app.library.shelf.collectAsState()
    val track = playback.current
    var dragged by remember { mutableStateOf<Float?>(null) }
    val pill = RoundedCornerShape(36.dp)
    if (nav.deskClearBar) {
        // See-through: the song's place across, and the keys under it.
        Column(modifier.width(830.dp).height(72.dp)) {
            val duration = sound.durationMs.coerceAtLeast(1)
            val at = dragged ?: (sound.positionMs.toFloat() / duration).coerceIn(0f, 1f)
            fun clock(ms: Long) = "%02d:%02d".format(ms / 60_000, ms / 1000 % 60)
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                DeskText(clock((at * sound.durationMs).toLong()), 13.sp, color = Color.White.copy(alpha = 0.75f))
                Line(at, { dragged = it }, Modifier.weight(1f).padding(horizontal = 14.dp), height = 22.dp) { player.seekTo((it * sound.durationMs).toLong()); dragged = null }
                DeskText(clock(sound.durationMs), 13.sp, color = Color.White.copy(alpha = 0.75f))
            }
            Box(Modifier.fillMaxWidth().height(50.dp).padding(horizontal = 16.dp)) {
                Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                    DeskKey(DeskIcon.Source, { show(Pop.Source) }, mine = 28.dp, box = 42.dp)
                    DeskKey(DeskIcon.Dots, { show(Pop.More) }, mine = 18.dp, box = 34.dp, lit = open == Pop.More)
                }
                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    val liked = shelf.isLiked(track)
                    DeskKey(if (liked) DeskIcon.HeartFull else DeskIcon.Heart, { if (!player.spotify) track?.let { app.library.setLiked(it, !liked) } }, mine = 20.dp, box = 38.dp)
                    DeskKey(DeskIcon.Back, { player.previous() }, mine = 30.dp, box = 44.dp)
                    DeskKey(if (sound.playing) DeskIcon.Pause else DeskIcon.Play, { player.toggle() }, mine = 30.dp, box = 46.dp)
                    DeskKey(DeskIcon.Forward, { player.next() }, mine = 30.dp, box = 44.dp)
                    DeskKey(DeskIcon.Repeat, { if (!player.spotify) app.player.toggleRepeat() }, mine = 20.dp, box = 38.dp, lit = repeat && !player.spotify)
                }
                Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    DeskKey(DeskIcon.Quote, { show(Pop.Words) }, mine = 22.dp, lit = nav.deskLyrics)
                    DeskKey(DeskIcon.Sliders, { show(Pop.Sound) }, mine = 20.dp, lit = open == Pop.Sound)
                    DeskKey(DeskIcon.Automix, { toggleAutomix(app, nav, scope, player.spotify) }, mine = 22.dp, lit = automix)
                    DeskKey(DeskIcon.Speaker, { show(Pop.Volume) }, mine = 22.dp, lit = open == Pop.Volume)
                }
            }
        }
        return
    }
    Row(
        modifier.width(830.dp).height(72.dp).glass(pill, blur = 40.dp, tint = Color(0x8C25282B)).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DeskKey(DeskIcon.Source, { show(Pop.Source) }, mine = 30.dp, box = 42.dp)
        Spacer(Modifier.width(14.dp))
        DeskKey(DeskIcon.Back, { player.previous() }, mine = 30.dp, box = 44.dp)
        Spacer(Modifier.width(6.dp))
        DeskKey(if (sound.playing) DeskIcon.Pause else DeskIcon.Play, { player.toggle() }, mine = 30.dp, box = 46.dp)
        Spacer(Modifier.width(6.dp))
        DeskKey(DeskIcon.Forward, { player.next() }, mine = 30.dp, box = 44.dp)
        DeskKey(DeskIcon.Repeat, { if (!player.spotify) app.player.toggleRepeat() }, mine = 20.dp, box = 36.dp, lit = repeat && !player.spotify)
        Spacer(Modifier.width(18.dp))
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(9.dp)).background(Color.White.copy(alpha = 0.08f))) {
            if (track != null) Picture(track.artwork, 120, Modifier.fillMaxSize().pressable({ if (!player.spotify) nav.deskArtist = track.artists.firstOrNull() }, hover = 0.7f), RoundedCornerShape(9.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    DeskText(track?.title ?: "Nada suena", 17.sp, weight = FontWeight.SemiBold)
                    // Each artist's name opens them; Spotify's songs have no page here.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        track?.artists.orEmpty().forEachIndexed { i, a ->
                            if (i > 0) DeskText(", ", 14.sp, color = Color.White.copy(alpha = 0.6f))
                            Box(Modifier.pressable({ if (!player.spotify) nav.deskArtist = a }, hover = 0.6f)) { DeskText(a.name, 14.sp, color = Color.White.copy(alpha = 0.75f)) }
                        }
                        track?.album?.title?.takeIf { it.isNotBlank() }?.let { DeskText(" — $it", 14.sp, Modifier.weight(1f, fill = false), Color.White.copy(alpha = 0.6f)) }
                    }
                }
                val liked = shelf.isLiked(track)
                DeskKey(if (liked) DeskIcon.HeartFull else DeskIcon.Heart, { if (!player.spotify) track?.let { app.library.setLiked(it, !liked) } }, mine = 19.dp, box = 34.dp)
                DeskKey(DeskIcon.Dots, { show(Pop.More) }, mine = 18.dp, box = 34.dp, lit = open == Pop.More)
            }
            // The song's place, a hairline under its name.
            val duration = sound.durationMs.coerceAtLeast(1)
            val at = dragged ?: (sound.positionMs.toFloat() / duration).coerceIn(0f, 1f)
            Line(at, { dragged = it }, Modifier.fillMaxWidth(), height = 10.dp) { player.seekTo((it * sound.durationMs).toLong()); dragged = null }
        }
        Spacer(Modifier.width(18.dp))
        DeskKey(DeskIcon.Quote, { show(Pop.Words) }, mine = 22.dp, lit = nav.deskLyrics)
        DeskKey(DeskIcon.Sliders, { show(Pop.Sound) }, mine = 20.dp, lit = open == Pop.Sound)
        DeskKey(DeskIcon.Automix, { toggleAutomix(app, nav, scope, player.spotify) }, mine = 22.dp, lit = automix)
        DeskKey(DeskIcon.Speaker, { show(Pop.Volume) }, mine = 22.dp, lit = open == Pop.Volume)
    }
}

/** A thin track that can be pressed or dragged. */
@Composable
private fun Line(fraction: Float, onSet: (Float) -> Unit, modifier: Modifier, height: androidx.compose.ui.unit.Dp, onDone: (Float) -> Unit) {
    val set by rememberUpdatedState(onSet)
    val done by rememberUpdatedState(onDone)
    var last by remember { mutableStateOf(0f) }
    Canvas(
        modifier.height(height)
            .pointerInput(Unit) { detectTapGestures { p -> val f = (p.x / size.width).coerceIn(0f, 1f); set(f); done(f) } }
            .pointerInput(Unit) { detectDragGestures(onDragEnd = { done(last) }) { change, _ -> last = (change.position.x / size.width).coerceIn(0f, 1f); set(last) } },
    ) {
        val y = size.height / 2f
        val thick = 3.dp.toPx()
        drawLine(Color.White.copy(alpha = 0.2f), Offset(0f, y), Offset(size.width, y), thick, StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.92f), Offset(0f, y), Offset(size.width * fraction.coerceIn(0f, 1f), y), thick, StrokeCap.Round)
    }
}

@Composable
private fun Choice(text: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).pressable(onClick, hover = 0.7f).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DeskText(text, 16.sp, Modifier.weight(1f), weight = if (on) FontWeight.SemiBold else FontWeight.Normal)
        if (on) Box(Modifier.size(8.dp).background(Color.White, CircleShape))
    }
}

/** The small panes the bar's keys open, over their end of it. */
@Composable
private fun Popup(which: Pop, modifier: Modifier, onSearch: () -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().glass(RoundedCornerShape(20.dp), blur = 40.dp, tint = Color(0xB31C1F22))
                .pointerInput(Unit) { detectTapGestures { } }.padding(8.dp),
        ) {
            when (which) {
                Pop.Light -> {
                    Choice("Luz encendida", nav.deskLight) { nav.deskLight = !nav.deskLight }
                    // Two to a row, so all of it fits over the bar.
                    DeskGlow.entries.chunked(2).forEach { pair ->
                        Row { pair.forEach { g -> Box(Modifier.weight(1f)) { Choice(g.label, nav.deskGlow == g) { nav.deskGlow = g; nav.deskLight = true } } } }
                    }
                    DeskText("Dónde", 13.sp, Modifier.padding(start = 12.dp, top = 6.dp), Color.White.copy(alpha = 0.6f))
                    DeskGlowPlace.entries.chunked(2).forEach { pair ->
                        Row { pair.forEach { g -> Box(Modifier.weight(1f)) { Choice(g.label, nav.deskGlowPlace == g) { nav.deskGlowPlace = g; nav.deskLight = true } } } }
                    }
                    // The colours; the first is the cover's own.
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        DeskStyles.forEachIndexed { i, set ->
                            Box(
                                Modifier.size(24.dp).clip(CircleShape).background(Brush.linearGradient(set ?: listOf(Color(0xFFFF5A5A), Color(0xFF5AFF8C), Color(0xFF5A8CFF))))
                                    .border(2.dp, if (i == nav.deskStyle) Color.White else Color.Transparent, CircleShape)
                                    .pressable({ nav.deskStyle = i }, hover = 0.7f),
                            )
                        }
                    }
                }
                Pop.Source -> SourceChoices(onSearch)
                Pop.More -> {
                    Choice("Portadas: " + listOf("carrusel", "una al lado", "ocultas")[nav.deskCovers], false) { nextCovers(nav) }
                    Choice("Reproductor transparente", nav.deskClearBar) { nav.deskClearBar = !nav.deskClearBar }
                    Choice("Video de fondo", nav.deskVideo) { nav.deskVideo = !nav.deskVideo }
                    Choice("Luz en los bordes", nav.deskLight) { nav.deskLight = !nav.deskLight }
                    val screens = remember { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration } }
                    if (screens.size > 1) {
                        DeskText("Pantalla", 13.sp, Modifier.padding(start = 12.dp, top = 6.dp), Color.White.copy(alpha = 0.6f))
                        screens.forEachIndexed { i, s ->
                            // Real pixels, not the scaled ones.
                            val wide = (s.bounds.width * s.defaultTransform.scaleX).toInt()
                            val tall = (s.bounds.height * s.defaultTransform.scaleY).toInt()
                            val here = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.getOrNull(nav.deskScreen) != null && nav.deskScreen == i
                            Choice("Monitor ${i + 1} · ${wide}×${tall}", here) { nav.deskScreen = i }
                        }
                    }
                    Choice("Salir del modo escritorio", false) { leaveDesk(nav) }
                }
                Pop.Words -> {
                    // Two to a row, so all of it fits over the bar.
                    DeskWords.entries.chunked(2).forEach { pair ->
                        Row { pair.forEach { look -> Box(Modifier.weight(1f)) { Choice(look.label, nav.deskLyrics && nav.deskWords == look) { nav.deskWords = look; nav.deskLyrics = true } } } }
                    }
                    Choice("Sin letra", !nav.deskLyrics) { nav.deskLyrics = false }
                    Choice("Portadas: " + listOf("carrusel", "una al lado", "ocultas")[nav.deskCovers], false) { nextCovers(nav) }
                    val queue by app.player.playback.collectAsState()
                    queue.current?.id?.toString()?.let { song ->
                        val by = DeskShift.of(song)
                        val said = if (by == 0L) "sin ajuste" else "%.2f s %s".format(kotlin.math.abs(by) / 1000f, if (by > 0) "antes" else "después")
                        DeskText("Tiempo de la letra: $said", 13.sp, Modifier.padding(start = 12.dp, top = 6.dp), Color.White.copy(alpha = 0.6f))
                        Row {
                            Box(Modifier.weight(1f)) { Choice("Antes", false) { DeskShift.move(song, 250) } }
                            Box(Modifier.weight(1f)) { Choice("Después", false) { DeskShift.move(song, -250) } }
                        }
                        if (by != 0L) Choice("Quitar ajuste", false) { DeskShift.move(song, -by) }
                    }
                }
                Pop.Sound -> {
                    val on by app.equaliser.on.collectAsState()
                    val chosen by app.equaliser.chosen.collectAsState()
                    Choice("Sin ecualizador", !on) { app.equaliser.setOn(false) }
                    EqTunings.All.take(6).forEach { p -> Choice(p.name, on && chosen.id == p.id) { app.equaliser.choose(p.id); app.equaliser.setOn(true) } }
                }
                Pop.Volume -> {
                    var volume by remember { mutableStateOf(app.player.engine.volume) }
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        DeskMark(DeskIcon.Speaker, 20.dp)
                        Spacer(Modifier.width(12.dp))
                        Line(volume, { volume = it; app.player.engine.volume = it }, Modifier.weight(1f), height = 22.dp) { v -> app.settings.change { it.copy(volume = v) } }
                    }
                }
            }
        }
    }
}

/** Where the music comes from, and, for Spotify, the way in. */
@Composable
private fun SourceChoices(onSearch: () -> Unit) {
    val nav = LocalNav.current
    val said by SpotifyHub.said.collectAsState()
    var client by remember { mutableStateOf(SpotifyHub.api.clientId.orEmpty()) }
    Choice("YouTube Music", !nav.deskSpotify) { nav.deskSpotify = false }
    Choice("Spotify", nav.deskSpotify) { nav.deskSpotify = true }
    Choice("Buscar", false, onSearch)
    if (!nav.deskSpotify) return
    // Read again whenever something is said, so connecting shows at once.
    val connected = remember(said) { SpotifyHub.api.connected }
    DeskText(if (connected) "Conectado" else "Pega tu Client ID", 13.sp, Modifier.padding(start = 12.dp, top = 8.dp), Color.White.copy(alpha = 0.6f))
    if (!connected) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).background(Color.White.copy(alpha = 0.1f), RoundedCornerShape(8.dp)).padding(8.dp)) {
            BasicTextField(client, { client = it.trim() }, singleLine = true, textStyle = TextStyle(fontFamily = DeskSans, fontSize = 13.sp, color = Color.White), cursorBrush = SolidColor(Color.White), modifier = Modifier.fillMaxWidth())
        }
        Choice("Conectar Spotify", false) { SpotifyHub.connect(client) }
    } else Choice("Desconectar", false) { SpotifyHub.api.forget(); SpotifyHub.said.value = "Desconectado." }
    said?.let { Text(it) }
}

@Composable
private fun Text(words: String) = androidx.compose.foundation.text.BasicText(words, Modifier.padding(12.dp, 4.dp), TextStyle(fontFamily = DeskSans, fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f)))

/** Spotify's songs, albums and artists; a press sends one to Spotify. */
@Composable
private fun SpotifyResults(asked: String, onClose: () -> Unit) {
    var found by remember { mutableStateOf<List<SpotifyItem>?>(null) }
    var wrong by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(asked) {
        found = null
        wrong = null
        kotlinx.coroutines.delay(450)
        try { found = SpotifyHub.api.search(asked) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { wrong = e.message ?: "No se pudo buscar." }
    }
    val items = found
    if (items.isNullOrEmpty()) DeskText(wrong ?: if (items == null) "Buscando en Spotify…" else "Nada con ese nombre.", 16.sp, Modifier.padding(10.dp), Color.White.copy(alpha = 0.6f))
    else LazyColumn {
        itemsIndexed(items) { _, item ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).pressable({ SpotifyHub.play(item); onClose() }, hover = 0.7f).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Picture(item.art?.let { app.aether.core.model.Artwork.single(it, 640, 640) } ?: app.aether.core.model.Artwork.None, 120, Modifier.size(44.dp), RoundedCornerShape(if (item.kind == SpotifyItem.Kind.Artist) 22.dp else 8.dp))
                Spacer(Modifier.width(12.dp))
                Column { DeskText(item.title, 16.sp, weight = FontWeight.SemiBold); DeskText(if (item.kind == SpotifyItem.Kind.Artist) "Artista" else "${item.kind.label} · ${item.by}", 13.5.sp, color = Color.White.copy(alpha = 0.6f)) }
            }
        }
    }
}

/** The small grey "E" of a song with explicit words. */
@Composable
private fun DeskExplicit() {
    Box(Modifier.size(15.dp).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
        DeskText("E", 10.sp, color = Color.Black, weight = FontWeight.Bold)
    }
}

/** The search over the bar: what's found above the field, a song pressed plays. */
@Composable
private fun SearchPane(modifier: Modifier, onClose: () -> Unit) {
    val app = LocalApp.current
    val nav = LocalNav.current
    var typed by remember { mutableStateOf(if (nav.deskMenu == "Search") "the weeknd" else "") }
    var found by remember { mutableStateOf<List<Track>?>(null) }
    var singers by remember { mutableStateOf(emptyList<Artist>()) }
    // The tabs: "Todo" is what's above; the others are the catalogue's own answer for one kind.
    var tab by remember { mutableStateOf(SearchTab.All) }
    var whole by remember { mutableStateOf<app.aether.core.model.SearchResults?>(null) }
    var kind by remember { mutableStateOf<List<app.aether.core.model.MediaEntity>?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(tab, whole) {
        val all = whole
        kind = null
        if (tab == SearchTab.All || all == null) return@LaunchedEffect
        kind = searchTab(app.source, typed.trim(), tab, all).items
    }
    LaunchedEffect(typed) {
        val asked = typed.trim()
        found = null
        singers = emptyList()
        whole = null
        if (asked.isEmpty() || nav.deskSpotify) return@LaunchedEffect
        kotlinx.coroutines.delay(380)
        val all = (app.source.search(asked) as? app.aether.core.model.Outcome.Ok)?.value
        var people = all?.items?.filterIsInstance<Artist>().orEmpty()
        // The mixed answer doesn't always carry the singer: then they're asked for by themselves.
        val only = all?.filters?.firstOrNull { "rtist" in it.label }
        if (people.isEmpty() && only != null) people = (app.source.search(asked, only) as? app.aether.core.model.Outcome.Ok)?.value?.items?.filterIsInstance<Artist>().orEmpty()
        singers = people.distinctBy { it.id }.take(2)
        found = all?.items?.filterIsInstance<Track>().orEmpty()
        whole = all
    }
    Column(modifier, verticalArrangement = Arrangement.Bottom) {
        if (typed.isNotBlank()) {
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).glass(RoundedCornerShape(24.dp), blur = 40.dp, tint = Color(0xCC1C1F22)).padding(10.dp)) {
                val songs = found
                if (nav.deskSpotify) SpotifyResults(typed.trim(), onClose)
                else if (songs == null || (songs.isEmpty() && singers.isEmpty())) DeskText(if (songs == null) "Buscando…" else "Nada con ese nombre.", 16.sp, Modifier.padding(10.dp), Color.White.copy(alpha = 0.6f))
                else if (tab != SearchTab.All) {
                    val list = kind
                    if (list == null) DeskText("Buscando…", 16.sp, Modifier.padding(10.dp), Color.White.copy(alpha = 0.6f))
                    else if (list.isEmpty()) DeskText("Nada de esto con ese nombre.", 16.sp, Modifier.padding(10.dp), Color.White.copy(alpha = 0.6f))
                    else {
                        val scope = androidx.compose.runtime.rememberCoroutineScope()
                        val tracks = list.filterIsInstance<Track>()
                        LazyColumn {
                            itemsIndexed(list) { i, e ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).pressable({
                                        when (e) {
                                            is Track -> { app.player.play(tracks, tracks.indexOf(e).coerceAtLeast(0)); onClose() }
                                            is Artist -> { nav.deskArtist = ArtistRef(e.name, e.id); onClose() }
                                            is app.aether.core.model.Album -> scope.launch { (app.source.album(e.id) as? app.aether.core.model.Outcome.Ok)?.value?.tracks?.takeIf { it.isNotEmpty() }?.let { app.player.play(it, 0); onClose() } }
                                            is app.aether.core.model.Playlist -> scope.launch { (app.source.playlist(e.id) as? app.aether.core.model.Outcome.Ok)?.value?.tracks?.takeIf { it.isNotEmpty() }?.let { app.player.play(it, 0); onClose() } }
                                            else -> {}
                                        }
                                    }, hover = 0.7f).padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Picture(e.artwork, 120, Modifier.size(44.dp), if (e is Artist) CircleShape else RoundedCornerShape(8.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Column {
                                        DeskText(e.title, 16.sp, weight = FontWeight.SemiBold)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (e is Track && e.explicit) { DeskExplicit(); Spacer(Modifier.width(6.dp)) }
                                            val sub = when (e) {
                                                is Track -> e.artistLine
                                                is app.aether.core.model.Album -> listOfNotNull(e.type, e.artists.joinToString(", ") { it.name }.ifBlank { null }, e.year?.toString()).joinToString(" · ")
                                                is app.aether.core.model.Playlist -> e.author ?: e.subtitle.orEmpty()
                                                else -> "Artista"
                                            }
                                            DeskText(sub, 13.5.sp, color = Color.White.copy(alpha = 0.6f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                else LazyColumn {
                    if (singers.isNotEmpty()) item {
                        Column {
                            DeskText("Artista", 14.sp, Modifier.padding(start = 8.dp, top = 4.dp, bottom = 2.dp), Color.White.copy(alpha = 0.6f), FontWeight.Bold)
                            singers.forEach { a ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).pressable({ nav.deskArtist = ArtistRef(a.name, a.id); onClose() }, hover = 0.7f).padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Picture(a.artwork, 120, Modifier.size(52.dp), CircleShape)
                                    Spacer(Modifier.width(12.dp))
                                    Column { DeskText(a.name, 17.sp, weight = FontWeight.SemiBold); DeskText("Ver canciones y álbumes", 13.5.sp, color = Color.White.copy(alpha = 0.6f)) }
                                }
                            }
                            DeskText("Canciones", 14.sp, Modifier.padding(start = 8.dp, top = 8.dp, bottom = 2.dp), Color.White.copy(alpha = 0.6f), FontWeight.Bold)
                        }
                    }
                    itemsIndexed(songs) { i, t ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).pressable({ app.player.play(songs, i); onClose() }, hover = 0.7f).padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Picture(t.artwork, 120, Modifier.size(44.dp), RoundedCornerShape(8.dp))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                DeskText(t.title, 16.sp, weight = FontWeight.SemiBold)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (t.explicit) { DeskExplicit(); Spacer(Modifier.width(6.dp)) }
                                    DeskText(t.artistLine, 13.5.sp, color = Color.White.copy(alpha = 0.6f))
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (!nav.deskSpotify) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    SearchTab.entries.forEach { t ->
                        Box(
                            (if (tab == t) Modifier.clip(CircleShape).background(Color.White) else Modifier.glass(CircleShape, blur = 40.dp, tint = Color(0xE61C1F22))).border(1.dp, DeskRim, CircleShape)
                                .pressable({ tab = t }, hover = 0.8f).padding(horizontal = 16.dp, vertical = 7.dp),
                        ) { DeskText(t.label, 14.sp, color = if (tab == t) Color.Black else Color.White, weight = FontWeight.SemiBold) }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        Row(
            Modifier.fillMaxWidth().height(56.dp).glass(RoundedCornerShape(28.dp), blur = 40.dp, tint = Color(0xB31C1F22)).padding(horizontal = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeskMark(DeskIcon.Search, 20.dp)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (typed.isEmpty()) DeskText(if (nav.deskSpotify) "Buscar en Spotify" else "Buscar en YouTube Music", 18.sp, color = Color.White.copy(alpha = 0.5f))
                BasicTextField(
                    typed, { typed = it.replace("\n", "") }, singleLine = true,
                    textStyle = TextStyle(fontFamily = DeskSans, fontSize = 18.sp, color = Color.White),
                    cursorBrush = SolidColor(Color.White), modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        }
    }
}

/** With only the light on the screen: the few keys that stay, in a corner. */
@Composable
fun DeskKeys(services: AppServices, nav: Nav) {
    CompositionLocalProvider(LocalApp provides services, LocalNav provides nav) {
        val deck = deckOf(services, nav)
        val sound by deck.sound.collectAsState()
        Row(
            Modifier.fillMaxSize().background(Color(0xFF1C1F22)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            DeskKey(DeskIcon.Back, { deck.previous() })
            DeskKey(if (sound.playing) DeskIcon.Pause else DeskIcon.Play, { deck.toggle() })
            DeskKey(DeskIcon.Forward, { deck.next() })
            DeskKey(DeskIcon.Ring, { nav.deskOnlyLight = false })
            Box(Modifier.clip(CircleShape).pressable({ leaveDesk(nav) }).padding(horizontal = 12.dp, vertical = 8.dp)) { DeskText("Salir", 14.sp, weight = FontWeight.SemiBold) }
        }
    }
}
