package app.shiny.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.aether.core.model.Destination
import app.aether.core.model.MediaId
import app.aether.core.model.MusicSource
import app.shiny.desktop.Player
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** What the pages need of the app: the catalogue, and the player. */
class AppServices(
    val source: MusicSource,
    val player: Player,
    val library: app.shiny.desktop.Library,
    val importer: app.shiny.desktop.Importer,
    /** Asks the lyrics libraries for a song's words. */
    val lyrics: suspend (app.aether.core.lyrics.LyricsRequest) -> app.aether.core.lyrics.LyricsResult,
    val settings: app.shiny.desktop.Settings,
    val equaliser: app.shiny.desktop.EqualiserStore,
    /** Apple's art: artists' portraits, lettering and films; albums' and songs' films. */
    val art: app.aether.sources.apple.AppleArt,
    /** For the films. */
    val http: okhttp3.OkHttpClient,
    /** Listen's own shelves, made from what the listener plays. */
    val forYou: app.shiny.desktop.ForYouStore,
    /** Songs kept on the computer, to play with no connection. */
    val downloads: app.shiny.desktop.Downloads,
    /** DJ Lyra: Tab and Q held, she listens. */
    val lyra: app.shiny.desktop.lyra.Lyra,
    /** Songs' tempo, key and wave, measured from their sound. */
    val analysis: app.shiny.desktop.audio.AnalysisStore,
    /** "Mezclar toda la playlist": a transition for every pair of songs. */
    val autoMix: app.shiny.desktop.AutoMix,
    /** Songs of a playlist's kind in a key and at a tempo that mix with its own. */
    val mixSuggestions: app.shiny.desktop.MixSuggestions,
    /** The phone paired over the home network: playlists and liked songs the same on both. */
    val phoneLink: app.shiny.desktop.PhoneLink? = null,
) {
    /** The song that's on, in the listener's Discord profile, when they've asked for it. */
    val presence: app.shiny.desktop.discord.DiscordPresence by lazy { app.shiny.desktop.discord.DiscordPresence(player, settings) }
}

val LocalApp = staticCompositionLocalOf<AppServices> { error("no app") }
val LocalNav = staticCompositionLocalOf<Nav> { error("no nav") }

sealed interface Route {
    data object Home : Route
    data object Search : Route
    data class Album(val id: MediaId) : Route
    data class Artist(val id: MediaId) : Route
    data class Playlist(val id: MediaId) : Route
    data class Browse(val destination: Destination, val title: String) : Route
    data object Library : Route
    data class LocalPlaylist(val id: Long) : Route
    data object Profile : Route
    data object Settings : Route
    data object Equaliser : Route
    /** One of the mixes Shiny made for the listener. */
    data class Mix(val id: String) : Route
    /** DJ Lyra's own room. */
    data object Lyra : Route
}

/** A room at the side, and what its key says. */
enum class Room(val label: String, val glyph: Glyph, val route: Route) {
    Listen("Escuchar", Glyph.Play, Route.Home),
    Discover("Descubrir", Glyph.Search, Route.Search),
    Library("Biblioteca", Glyph.Heart, Route.Library),
    Profile("Perfil", Glyph.Profile, Route.Profile),
    Lyra("DJ Lyra", Glyph.Mic, Route.Lyra),
    Settings("Ajustes", Glyph.Gear, Route.Settings),
}

/** Where the listener is: the room, and the pages opened from it, the last on top. */
@Stable
class Nav {
    val stack = mutableStateListOf<Route>(Route.Home)
    var room by mutableStateOf(Room.Listen)

    /** What's typed into Discover, kept while pages are opened from its results. */
    var query by mutableStateOf("")

    var libraryTab by mutableStateOf(LibraryTab.Playlists)

    /** Now Playing standing over the page. */
    var nowPlaying by mutableStateOf(false)

    /** Only the song's words, over the whole window. */
    var lyricsOnly by mutableStateOf(false)

    /** Desktop mode: the window put away and the screen given to the music; and what it shows. */
    var desk by mutableStateOf(false)
    var deskOnlyLight by mutableStateOf(false)
    var deskLight by mutableStateOf(true)
    var deskVideo by mutableStateOf(true)
    var deskLyrics by mutableStateOf(true)
    /** The words' look, and whether the covers stand in the middle. */
    var deskWords by mutableStateOf(DeskWords.Stage)
    /** A menu of the bar to start open, by name; only the snapshots set it. */
    var deskMenu: String? = null
    /** What stands in the middle: 0 the covers in a row, 1 one cover beside the words, 2 the words alone. */
    var deskCovers by mutableStateOf(0)
    /** Which of the light's colour sets is on (0: the cover's own). */
    var deskStyle by mutableStateOf(0)
    var deskGlow by mutableStateOf(DeskGlow.Wave)
    var deskGlowPlace by mutableStateOf(DeskGlowPlace.All)
    /** The wallpaper video chosen with the dots: its place in the list, or -1 for the cover. */
    var deskClip by mutableStateOf(0)
    /** The monitor desktop mode takes, by its place in Windows' list; -1 the one Shiny's window is on. */
    var deskScreen by mutableStateOf(-1)
    /** Desktop mode following Spotify instead of Shiny's own player. */
    var deskSpotify by mutableStateOf(false)
    /** The player with no glass behind it: its keys straight on the picture. */
    var deskClearBar by mutableStateOf(false)
    /** The little Discord panel at the side, open or put away. */
    var deskDiscord by mutableStateOf(false)
    /** How the words last stood without the carousel: 1 with the cover beside them, 2 alone. */
    var deskSide = 1
    /** The list at the side showing the listener's playlists to choose from. */
    var deskLists by mutableStateOf(false)
    /** The playlist opened to look through: its id, -1 for "Me gusta", null for the list of them. */
    var deskOpenList by mutableStateOf<Long?>(null)
    /** The artist whose panel stands in desktop mode, if one is open. */
    var deskArtist by mutableStateOf<app.aether.core.model.ArtistRef?>(null)

    /** The drawer at the edge held out whatever the pointer does (for drawing a page; never set by the listener). */
    var drawerPinned by mutableStateOf(false)

    // The panes over the page: one at a time is ever open.
    var menu by mutableStateOf<TrackMenu?>(null)
    var prompt by mutableStateOf<Prompt?>(null)
    var confirm by mutableStateOf<Confirm?>(null)
    var picking by mutableStateOf<VersionPick?>(null)

    /** A few words said at the foot of the page for a moment ("Añadida a…"). */
    var said by mutableStateOf<String?>(null)
    fun say(words: String) { said = words }

    val current: Route get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    fun open(route: Route) {
        nowPlaying = false
        if (stack.last() != route) stack += route
    }

    fun back() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    fun enter(to: Room) {
        nowPlaying = false
        room = to
        stack.clear()
        stack += to.route
    }
}

/** The whole window: the rooms at the left, the page, and the player along the foot. */
@Composable
fun Shell(app: AppServices, nav: Nav) {
    val backdrop = remember { Backdrop() }
    CompositionLocalProvider(LocalApp provides app, LocalNav provides nav, LocalBackdrop provides backdrop) {
      // The window, and over all of it the panes that ask something.
      Box(Modifier.fillMaxSize()) {
            // The page runs under the player, which floats over it as a capsule of glass.
            Row(Modifier.fillMaxSize().background(Ink.Black).backdropSource(backdrop)) {
                Side(nav)
                Box(Modifier.fillMaxHeight().width(1.dp).background(Ink.Hairline))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    AnimatedContent(
                        targetState = nav.current,
                        transitionSpec = {
                            (fadeIn(Motion.fluid(0.45f, 1f)) + slideInVertically(Motion.fluid(0.5f, 1f, IntOffset(1, 1))) { it / 28 }) togetherWith fadeOut(Motion.fluid(0.25f, 1f))
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) { route ->
                        when (route) {
                            Route.Home -> HomePage()
                            Route.Search -> SearchPage()
                            is Route.Album -> AlbumPage(route.id)
                            is Route.Artist -> ArtistPage(route.id)
                            is Route.Playlist -> PlaylistPage(route.id)
                            is Route.Browse -> BrowsePage(route.destination, route.title)
                            Route.Library -> LibraryPage()
                            is Route.LocalPlaylist -> LocalPlaylistPage(route.id)
                            is Route.Mix -> MixPage(route.id)
                            Route.Profile -> ProfilePage()
                            Route.Lyra -> LyraPage()
                            Route.Settings -> SettingsPage()
                            Route.Equaliser -> EqualiserPage()
                        }
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        nav.nowPlaying,
                        enter = fadeIn(Motion.fluid(0.4f, 1f)) + slideInVertically(Motion.fluid(0.5f, 1f, IntOffset(1, 1))) { it / 10 },
                        exit = fadeOut(Motion.fluid(0.3f, 1f)),
                    ) { NowPlayingPanel(onClose = { nav.nowPlaying = false }) }
                    nav.said?.let { words ->
                        androidx.compose.runtime.LaunchedEffect(words) { kotlinx.coroutines.delay(3200); if (nav.said == words) nav.said = null }
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp).clip(CircleShape).background(Ink.Coal).padding(horizontal = 22.dp, vertical = 12.dp)) { Txt(words, Type.LabelLarge, upper = true, maxLines = 1) }
                    }
                    if (nav.canGoBack && !nav.nowPlaying) RoundKey(Glyph.Back, { nav.back() }, Modifier.align(Alignment.TopStart).padding(start = 18.dp, top = 16.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape), size = 40.dp, mark = 15.dp)
                }
            }
            PlayerBar(Modifier.align(Alignment.BottomStart))
        nav.menu?.let { TrackPane(it) { nav.menu = null } }
        nav.picking?.let { VersionPane(it) { nav.picking = null } }
        nav.prompt?.let { PromptPane(it) { nav.prompt = null } }
        nav.confirm?.let { ConfirmPane(it) { nav.confirm = null } }
      }
    }
}

/** The window the words have to themselves: the sky over all of it, and the panes a song's menu may ask for. */
@Composable
fun LyricsWindow(app: AppServices, nav: Nav) {
    CompositionLocalProvider(LocalApp provides app, LocalNav provides nav) {
        Box(Modifier.fillMaxSize().background(Ink.Black)) {
            LyricsOnly()
            nav.menu?.let { TrackPane(it) { nav.menu = null } }
            nav.prompt?.let { PromptPane(it) { nav.prompt = null } }
        }
    }
}

@Composable
private fun Side(nav: Nav) {
    Column(Modifier.width(236.dp).fillMaxHeight().padding(horizontal = 22.dp, vertical = 26.dp)) {
        Txt("Shiny", Type.Inscription, Modifier.padding(start = 6.dp))
        Spacer(Modifier.height(34.dp))
        Room.entries.forEach { room ->
            val here = nav.room == room
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(CircleShape)
                    .background(if (here) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                    .pressable({ nav.enter(room) }, rest = if (here) 1f else 0.62f, hover = 1f)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(room.glyph, size = 15.dp)
                Txt(room.label, Type.LabelLarge, upper = true, maxLines = 1)
            }
        }
        Spacer(Modifier.weight(1f))
        Strapline(dayLine(LocalDate.now()), Modifier.padding(start = 6.dp), color = Ink.Dim)
    }
}

/** "Nº 318 · sáb 14 nov": the day of the year, as an issue of a magazine is numbered. */
private fun dayLine(today: LocalDate): String {
    val es = Locale.forLanguageTag("es")
    val weekday = today.dayOfWeek.getDisplayName(TextStyle.SHORT, es).trimEnd('.')
    val month = today.month.getDisplayName(TextStyle.SHORT, es).trimEnd('.')
    return "Nº ${today.dayOfYear}  ·  $weekday ${today.dayOfMonth} $month"
}

/** The song now, its keys and its place, along the foot of the window. */
@Composable
private fun PlayerBar(modifier: Modifier = Modifier) {
    val player = LocalApp.current.player
    val nav = LocalNav.current
    val playback by player.playback.collectAsState()
    val sound by player.engine.sound.collectAsState()
    val track = playback.current
    val library = LocalApp.current.library
    val shelf by library.shelf.collectAsState()
    // While the line is being dragged it follows the hand, not the song.
    var dragging by remember { mutableStateOf<Float?>(null) }
    val settings = LocalApp.current.settings
    var volume by remember { mutableStateOf(player.engine.volume) }
    // When the volume is changed elsewhere (DJ Lyra), the bar follows it.
    val keptVolume = settings.prefs.collectAsState().value.volume
    androidx.compose.runtime.LaunchedEffect(keptVolume) { volume = keptVolume }
    Row(
        modifier.padding(start = 236.dp + 15.dp, end = 14.dp, bottom = 14.dp).fillMaxWidth().height(88.dp)
            .glass(androidx.compose.foundation.shape.RoundedCornerShape(30.dp)).padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (track != null) {
                // The cover opens Now Playing, and its words.
                Picture(track.artwork, 240, Modifier.size(58.dp).pressable({ nav.nowPlaying = !nav.nowPlaying }), SmallShape)
                Spacer(Modifier.width(16.dp))
                Column {
                    Txt(track.title, Type.TitleSmall, maxLines = 1)
                    Spacer(Modifier.height(3.dp))
                    val artist = track.artists.firstOrNull()?.id
                    Txt(
                        playback.error ?: sound.error ?: track.artistLine,
                        Type.Body,
                        if (artist != null && playback.error == null && sound.error == null) Modifier.pressable({ nav.open(Route.Artist(artist)) }) else Modifier,
                        color = Ink.Grey,
                        maxLines = 1,
                    )
                }
            } else Txt("Elige algo que escuchar", Type.Aside, color = Ink.Dim)
        }
        Column(Modifier.weight(1.4f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MarkKey(Glyph.Previous, { player.previous() }, size = 20.dp, enabled = track != null)
                val busy = playback.resolving || sound.loading
                RoundKey(if (sound.playing && !busy || busy) Glyph.Pause else Glyph.Play, { player.toggle() }, size = 46.dp, mark = 18.dp, enabled = track != null, lit = track != null)
                MarkKey(Glyph.Next, { player.next() }, size = 20.dp, enabled = playback.hasNext)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val length = sound.durationMs.takeIf { it > 0 } ?: track?.durationMs ?: 0L
                val at = dragging?.let { (it * length).toLong() } ?: sound.positionMs
                Txt(clock(at), Type.Meta, Modifier.width(52.dp), color = Ink.Dim)
                Bar(
                    fraction = if (length > 0) at.toFloat() / length else 0f,
                    onSet = { if (length > 0) dragging = it },
                    modifier = Modifier.weight(1f),
                    onDone = { f -> if (length > 0) player.seekTo((f * length).toLong()); dragging = null },
                )
                Txt(clock(length), Type.Meta, Modifier.width(52.dp).padding(start = 12.dp), color = Ink.Dim)
            }
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
            if (track != null) {
                val liked = shelf.isLiked(track)
                MarkKey(if (liked) Glyph.HeartFilled else Glyph.Heart, { library.setLiked(track, !liked) }, size = 18.dp)
                MarkKey(Glyph.Lyrics, { nav.nowPlaying = !nav.nowPlaying }, size = 18.dp)
                MarkKey(Glyph.Queue, { nav.nowPlaying = true }, size = 18.dp)
                Spacer(Modifier.width(18.dp))
            }
            Strapline("Volumen", color = Ink.Dim)
            Spacer(Modifier.width(14.dp))
            Bar(volume, { volume = it; player.engine.volume = it }, Modifier.width(130.dp), onDone = { v -> settings.change { it.copy(volume = v) } })
        }
    }
}
