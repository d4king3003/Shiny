package app.shiny.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import app.aether.core.model.Album
import app.aether.core.model.Artist
import app.aether.core.model.Outcome
import app.aether.core.model.Playlist
import app.aether.core.model.Track
import app.aether.sources.youtube.YouTubeSource
import app.aether.sources.youtube.YouTubeStreamResolver
import app.aether.ytmusic.YouTubeMusic
import app.shiny.desktop.audio.AudioEngine
import app.shiny.desktop.ui.AppServices
import app.shiny.desktop.ui.Nav
import app.shiny.desktop.ui.Room
import app.shiny.desktop.ui.Route
import app.shiny.desktop.ui.Shell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.system.exitProcess

/**
 * Draws a page as the window would show it, with the catalogue's real answers, into a picture
 * (`./gradlew :desktop:snapshot -Ppage=home -Pout=home.png`): how a change is looked at without a
 * window. Pages: `home`, `search:<words>`, `artist:<words>`, `album:<words>`, `playlist:<words>`;
 * `-Pplaying=<words>` puts a song on the player first (silently).
 */
fun main(args: Array<String>) {
    val options = args.associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // A library of its own, so that drawing a page never touches the listener's.
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-snapshot").apply { deleteRecursively(); mkdirs() }
    // Kept songs go to a folder of the snapshot's own, never the listener's Music folder.
    val services = services(scope, folder, language = "es", volume = 0f, keptIn = File(folder, "Music"))
    val source = services.source
    val engine = services.player.engine
    val nav = Nav()

    suspend fun first(words: String) = (source.search(words) as? Outcome.Ok)?.value?.items.orEmpty()
    runBlocking {
        val page = options["page"]?.ifBlank { null } ?: "home"
        val words = page.substringAfter(':', "")
        when (page.substringBefore(':')) {
            "search" -> { nav.enter(Room.Discover); nav.query = words }
            // DJ Lyra's room (play a song with -Pplaying to see the ring move with it).
            "dj" -> { nav.enter(Room.Lyra); if (options["panel"] == "closed") app.shiny.desktop.ui.LyraPanelStartsOpen = false; if (options["comets"] != null) app.shiny.desktop.ui.CometsOneAfterAnother = true }
            "artist" -> first(words).filterIsInstance<Artist>().firstOrNull()?.let { nav.open(Route.Artist(it.id)) }
            "album" -> first(words).filterIsInstance<Album>().firstOrNull()?.let { nav.open(Route.Album(it.id)) }
            "playlist" -> first(words).filterIsInstance<Playlist>().firstOrNull()?.let { nav.open(Route.Playlist(it.id)) }
            // A playlist two of whose songs are kept and a third on its way (kept), or the Library's kept songs (keptlib).
            "kept", "keptlib" -> {
                val songs = first(words.ifBlank { "bad bunny" }).filterIsInstance<Track>().filter { it.available }
                val id = services.library.createPlaylist("Para el viaje", tracks = songs.take(6))
                services.downloads.keep(songs.take(2))
                val waited = System.currentTimeMillis()
                while (songs.take(2).any { services.downloads.fileOf(it.id) == null } && System.currentTimeMillis() - waited < 90_000) kotlinx.coroutines.delay(300)
                services.downloads.keep(songs.drop(2).take(1))
                if (page == "kept") nav.open(Route.LocalPlaylist(id)) else { nav.enter(Room.Library); nav.libraryTab = app.shiny.desktop.ui.LibraryTab.Kept }
            }
            // Listen, for a listener who has played a few artists' songs (foryou), or one of the mixes made for them (mix).
            "foryou", "mix" -> {
                val day = 86_400_000L
                listOf("karol g", "feid", "bad bunny", "rauw alejandro").forEachIndexed { n, who ->
                    val songs = first(who).filterIsInstance<Track>().take(4)
                    repeat(4 - n) { k -> songs.forEach { services.library.played(it) } }
                    songs.firstOrNull()?.let { services.library.setLiked(it, true) }
                }
                if (page == "mix" || options["artists"] != null) {
                    services.forYou.ensure()
                    val waited = System.currentTimeMillis()
                    while (services.forYou.state.value !is ForYouState.Ready && System.currentTimeMillis() - waited < 30_000) kotlinx.coroutines.delay(200)
                    if (page == "mix") services.forYou.mix(words.ifBlank { "daily" })?.let { nav.open(Route.Mix(it.id)) }
                }
            }
            // A library with something in it: liked songs, a playlist, and one that an import left songs out of.
            "library", "mine", "menu", "profile", "settings", "photo", "photolib", "named", "equaliser" -> {
                val songs = first(words.ifBlank { "bad bunny" }).filterIsInstance<Track>()
                songs.take(3).forEach { services.library.setLiked(it, true) }
                val id = services.library.createPlaylist("Para la noche", "Importada de Spotify", songs.take(6), listOf(app.aether.WantedSong("Una que no existe", "Alguien", 200_000)))
                services.library.createPlaylist("Viaje", tracks = songs.drop(2).take(4))
                nav.enter(Room.Library)
                if (page.startsWith("mine")) nav.open(Route.LocalPlaylist(id))
                // mine with -Pcustom=1: the first two songs with a transition of the listener's own.
                if (options["custom"] != null && songs.size > 1) services.library.setTransition(id, songs[0], songs[1], app.aether.mix.Transition(60_000, 0, 8_000))
                // mine with -Psuggest=1: its "Mezclan bien" searched, the page scrolled down to it.
                if (options["suggest"] != null) services.mixSuggestions.search(id, songs.take(6), wanted = 4, listen = 20)
                // mine with -Ptransition=N: the editor of the transition after its Nth song, open.
                options["transition"]?.toIntOrNull()?.let { app.shiny.desktop.ui.ShapingAtFirst = it }
                // A playlist with a photo of the listener's own (here the first song's cover, fetched), and one named for an artist.
                if (page.startsWith("photo")) {
                    val url = (songs.drop(6).lastOrNull() ?: songs.firstOrNull())?.artwork?.url(1200)
                    val picked = java.io.File(folder, "picked.jpg")
                    if (url != null) runCatching { OkHttpClient().newCall(okhttp3.Request.Builder().url(url).build()).execute().use { picked.writeBytes(it.body!!.bytes()) } }
                    services.library.setPhoto(id, picked)
                    // photolib: the playlist's card in the Library, with its photo; photo: its page.
                    if (!page.startsWith("photolib")) nav.open(Route.LocalPlaylist(id))
                }
                if (page.startsWith("named")) nav.open(Route.LocalPlaylist(services.library.createPlaylist("Lo mejor de Bad Bunny", tracks = songs.take(5))))
                if (page.startsWith("menu")) songs.firstOrNull()?.let { nav.menu = app.shiny.desktop.ui.TrackMenu(it) }
                // A little listening behind it, for the Profile to have something to say.
                if (page.startsWith("profile")) { repeat(3) { songs.take(8).forEachIndexed { i, s -> if (i % (it + 1) == 0) services.library.played(s) } }; nav.enter(Room.Profile) }
                if (page.startsWith("settings")) nav.enter(Room.Settings)
                // The equaliser with a pair of headphones chosen, to see the curve.
                if (page.startsWith("equaliser")) { nav.enter(Room.Settings); services.equaliser.headphones.firstOrNull()?.let { services.equaliser.choose(it.id) }; nav.open(Route.Equaliser) }
            }
        }
        if (page == "desk") {
            nav.desk = true
            options["glow"]?.toIntOrNull()?.let { nav.deskGlow = app.shiny.desktop.ui.DeskGlow.entries[it] }
                options["place"]?.toIntOrNull()?.let { nav.deskGlowPlace = app.shiny.desktop.ui.DeskGlowPlace.entries[it] }
                nav.deskMenu = options["menu"]
            if (options["menu"] == "Clear") nav.deskClearBar = true
            if (options["menu"]?.startsWith("Discord") == true) nav.deskDiscord = true
            nav.deskLists = options["menu"] == "Lists"
            if (options["menu"] == "Artist") nav.deskArtist = app.aether.core.model.ArtistRef("The Weeknd")
                // -Pstyle=N draws the Nth look of the words, large, with the covers away.
            options["style"]?.toIntOrNull()?.let { nav.deskWords = app.shiny.desktop.ui.DeskWords.entries[it]; nav.deskCovers = options["cover"]?.toIntOrNull() ?: 2 }
        }
        if (options["lyrics"] == "true") nav.nowPlaying = true
        if (options["lyrics"] == "only") { nav.nowPlaying = true; nav.lyricsOnly = true }
        if (options["lyrics"] == "drawer" || options["lyrics"] == "search") { nav.nowPlaying = true; nav.lyricsOnly = true; nav.drawerPinned = true; if (options["lyrics"] == "search") nav.query = "bad bunny" }
        options["cover"]?.toIntOrNull()?.let { c -> services.settings.change { it.copy(cover = c) } }
        options["style"]?.toIntOrNull()?.let { s -> services.settings.change { it.copy(lyricsStyle = s) } }
        options["playing"]?.ifBlank { null }?.let { w -> first(w).filterIsInstance<Track>().takeIf { it.isNotEmpty() }?.let { services.player.play(it.take(7)) } }
    }

    val width = options["width"]?.toIntOrNull() ?: 1400
    val height = options["height"]?.toIntOrNull() ?: 880
    // boot=<seconds> draws that moment of the opening film instead of the window.
    val boot = options["boot"]?.toFloatOrNull()
    // lyra=1: DJ Lyra's circle in its four moments, at four places, over a stand-in for a game (a grey gradient).
    val lyraTrack = if (options["lyra"] != null) runBlocking { first("llamado de emergencia daddy yankee").filterIsInstance<Track>().firstOrNull() } else null
    val scene = ImageComposeScene(width, height, Density(1f)) { if (options["switch"] != null) app.shiny.desktop.ui.SwitchGallery() else if (options["lyra"] != null) app.shiny.desktop.ui.LyraGallery(services, lyraTrack) else if (boot != null) app.shiny.desktop.ui.BootFrame(boot) else if (nav.desk) app.shiny.desktop.ui.DeskStage(services, nav, light = true) else if (nav.lyricsOnly) app.shiny.desktop.ui.LyricsWindow(services, nav) else Shell(services, nav) }
    val started = System.nanoTime()
    val seconds = options["seconds"]?.toIntOrNull() ?: 9
    // The page's answers and pictures arrive from other threads: it's drawn again and again until they're in.
    val frames = ArrayList<Long>()
    while (System.nanoTime() - started < seconds * 1_000_000_000L) {
        val one = System.nanoTime()
        scene.render(System.nanoTime() - started)
        frames += (System.nanoTime() - one) / 1_000
        Thread.sleep(40)
    }
    if (System.getenv("SHINY_FRAMES") != null && frames.size > 4) {
        val late = frames.drop(frames.size / 2).sorted()
        println("FRAMES n=${frames.size} median=${late[late.size / 2] / 1000.0}ms p95=${late[(late.size * 95) / 100] / 1000.0}ms max=${late.last() / 1000.0}ms")
    }
    val image = scene.render(System.nanoTime() - started)
    val out = File(options["out"]?.ifBlank { null } ?: "snapshot.png")
    out.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    println("SNAPSHOT ${out.absolutePath} ${width}x$height, sound ${engine.sound.value}")
    scene.close()
    engine.stop()
    exitProcess(0)
}
