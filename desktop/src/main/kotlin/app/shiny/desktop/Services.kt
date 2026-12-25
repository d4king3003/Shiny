package app.shiny.desktop

import app.aether.core.lyrics.BetterLyrics
import app.aether.core.lyrics.BiniLyrics
import app.aether.core.lyrics.FileLyricsCache
import app.aether.core.lyrics.KuGou
import app.aether.core.lyrics.LrcRed
import app.aether.core.lyrics.LrclibProvider
import app.aether.core.lyrics.LyricsChain
import app.aether.core.lyrics.LyricsHttp
import app.aether.core.lyrics.LyricsPlus
import app.aether.core.lyrics.LyricsRepository
import app.aether.core.lyrics.Unison
import app.aether.sources.youtube.YouTubeSource
import app.aether.sources.youtube.YouTubeStreamResolver
import app.aether.ytmusic.YouTubeMusic
import app.shiny.desktop.audio.AudioEngine
import app.shiny.desktop.ui.AppServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Where Shiny keeps what's the listener's own on this computer. */
fun shinyFolder(): File {
    val base = System.getenv("APPDATA")?.let(::File) ?: File(System.getProperty("user.home"), ".config")
    return File(base, "Shiny")
}

/**
 * Everything the window needs, made once: the catalogue as a guest in the computer's own language
 * and country, the player, the library in [folder], and the lyrics libraries the phone asks.
 */
fun services(
    scope: CoroutineScope,
    folder: File = shinyFolder(),
    language: String? = null,
    volume: Float = 1f,
    /** Where the sound goes: the sound card, or a recording for the checks. */
    output: () -> app.shiny.desktop.audio.AudioOutput = { app.shiny.desktop.audio.SoundCardOutput() },
    /** Where kept songs are written: the listener's Music folder, or a folder of the checks' own. */
    keptIn: File = keptFolder(),
): AppServices {
    val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    val tongue = { language ?: Locale.getDefault().language.ifBlank { "es" } }
    val region = { Locale.getDefault().country.takeIf { it.length == 2 } ?: "US" }
    val source = YouTubeSource(YouTubeMusic(language = tongue, region = region), YouTubeStreamResolver(http, region))
    val library = Library(scope, File(folder, "library.json"))
    val settings = Settings(scope, File(folder, "settings.json"))
    // Songs kept on the computer: their words go in their files' tags, from the lyrics libraries made below.
    var lyricsFor: (suspend (app.aether.core.lyrics.LyricsRequest) -> app.aether.core.lyrics.LyricsResult)? = null
    val downloads = Downloads(scope, source, http, File(folder, "kept.json"), keptIn, lyricsOf = { t ->
        val answer = lyricsFor?.invoke(app.aether.core.lyrics.LyricsRequest(t.id.toString(), t.title, t.artistLine, t.album?.title, t.durationMs))
        (answer as? app.aether.core.lyrics.LyricsResult.Found)?.lyrics?.let(::lrcOf)
    })
    scope.launch(Dispatchers.IO) { downloads.prune() }
    // The volume the listener left it at, unless one was asked for.
    val player = Player(
        scope, source,
        AudioEngine(output()).apply { this.volume = if (volume < 1f) volume else settings.prefs.value.volume },
        saver = { settings.prefs.value.dataSaver },
        crossfadeSeconds = { settings.prefs.value.crossfade },
        kept = downloads::streamOf,
    )
    player.onStarted = library::played
    // A playlist's own transitions, when the queue was played from it.
    player.transitionFor = { from, a, b -> from?.takeIf { library.shelf.value.playlist(it)?.mixing != false }?.let { library.transition(it, a, b) } }
    // Songs measured (tempo, key, wave): from the kept file, or the catalogue's smaller stream, which is enough to measure.
    val analysis = app.shiny.desktop.audio.AnalysisStore(
        scope, File(folder, "analysis"),
        streamOf = { id -> downloads.streamOf(id) ?: (source.stream(id, efficient = true) as? app.aether.core.model.Outcome.Ok)?.value },
        isKept = { downloads.fileOf(it) != null },
        saver = { settings.prefs.value.dataSaver },
    )
    // Automix DJ (AutomixController): every change of song planned live; on, the fixed crossfade is set aside.
    player.djOn = { from -> settings.prefs.value.djAutomix && from?.let { library.shelf.value.playlist(it)?.mixing } != false }
    player.djPlanFor = { a, b ->
        val gapless = app.shiny.desktop.audio.CrossfadeRules.gapless(
            app.shiny.desktop.audio.CrossfadeRules.Song(a.album?.id?.value ?: a.album?.title, a.trackNumber, a.durationMs),
            app.shiny.desktop.audio.CrossfadeRules.Song(b.album?.id?.value ?: b.album?.title, b.trackNumber, b.durationMs),
        )
        if (gapless) null else {
            val first = analysis.now(a)
            val second = analysis.now(b)
            val length = a.durationMs ?: first?.durationMs ?: 0L
            app.aether.mix.AutomixController.plan(first, second, length)?.also { System.err.println("AutomixDJ ${a.title} -> ${b.title}: ${it.note}") }
        }
    }
    // The crossfade and the equaliser follow Settings as they change, from the moment the app opens.
    scope.launch {
        settings.prefs.map { it.crossfade to it.djAutomix }.distinctUntilChanged().collect { (s, dj) -> player.setCrossfade(if (dj) 0 else s); player.transitionsChanged() }
    }
    val equaliser = EqualiserStore(scope, File(folder, "equaliser.json"))
    scope.launch { equaliser.shaping.collect { player.engine.setEqualiser(it) } }

    val quick = http.newBuilder().callTimeout(6, TimeUnit.SECONDS).connectTimeout(4, TimeUnit.SECONDS).build()
    val lyricsHttp = object : LyricsHttp {
        override suspend fun get(url: String): Pair<Int, String> = reply(url).let { it.code to it.body }
        override suspend fun reply(url: String): LyricsHttp.Reply = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("User-Agent", "AETHER/2.3 (music player)").header("Accept", "application/json, text/xml, */*").build()
            quick.newCall(request).execute().use { r -> LyricsHttp.Reply(r.code, r.body?.string().orEmpty(), r.header("Retry-After")?.toLongOrNull()) }
        }
    }
    val libraries = listOf(LrcRed(lyricsHttp), BiniLyrics(lyricsHttp), BetterLyrics(lyricsHttp), LyricsPlus(lyricsHttp), Unison(lyricsHttp), LrclibProvider(lyricsHttp), KuGou(lyricsHttp))
    val lyrics = LyricsRepository(provider = LyricsChain({ libraries }), cache = FileLyricsCache(File(folder, "lyrics")), consent = { settings.prefs.value.timedLyrics })
    lyricsFor = lyrics::lyrics

    // Apple's public pages, for artists' portraits, lettering and films and for albums' and songs' films: asked only
    // when Settings allow, sending only an artist's name and a title.
    val art = app.aether.sources.apple.AppleArt(
        app.aether.sources.apple.ArtHttp { url ->
            withContext(Dispatchers.IO) {
                runCatching { http.newCall(Request.Builder().url(url).header("User-Agent", "AETHER/2.3 (music player)").build()).execute().use { if (it.isSuccessful) it.body?.string() else null } }.getOrNull()
            }
        },
        File(folder, "apple_art"),
    )
    val forYou = ForYouStore(scope, source, library, File(folder, "for_you.json"))
    player.whenEmpty = {
        (forYou.state.value as? ForYouState.Ready)?.value?.let { (it.again.shuffled() + it.songs.shuffled()).distinctBy { t -> t.id } }.orEmpty()
    }
    // DJ Lyra: made here, listening only once the app calls start() (never in the checks or the snapshots).
    val lyra = app.shiny.desktop.lyra.Lyra(scope, source, player, library, forYou, settings, app.shiny.desktop.lyra.Secrets(File(folder, "secrets.json")), http)
    return AppServices(source, player, library, Importer(scope, http, source, library), lyrics::lyrics, settings, equaliser, art, http, forYou, downloads, lyra, analysis, AutoMix(scope, library, analysis), MixSuggestions(scope, source, analysis) { settings.prefs.value.dataSaver }, PhoneLink(library, lyra.secrets))
}
