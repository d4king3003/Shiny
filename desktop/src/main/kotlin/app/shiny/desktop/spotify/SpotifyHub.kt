package app.shiny.desktop.spotify

import app.aether.core.model.AlbumRef
import app.aether.core.model.ArtistRef
import app.aether.core.model.Artwork
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import app.shiny.desktop.Playback
import app.shiny.desktop.audio.Sound
import app.shiny.desktop.shinyFolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import java.io.File

/**
 * Spotify as desktop mode sees it: what's on comes from Windows (no calls to Spotify for it), the controls go
 * through Windows too; the Web API is asked only to search, to start something chosen, and, once a song, what follows.
 */
object SpotifyHub {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient()
    val api by lazy { SpotifyApi(http, File(shinyFolder(), "spotify.json")) }

    val playback = MutableStateFlow(Playback())
    val sound = MutableStateFlow(Sound())
    /** A few words about how things stand, for the menu and the search. */
    val said = MutableStateFlow<String?>(null)

    @Volatile private var process: Process? = null
    /** Whether desktop mode is on Spotify now. */
    val active: Boolean get() = process != null

    @Synchronized
    fun watch() {
        if (process?.isAlive == true) return
        runCatching {
            val folder = File(System.getProperty("java.io.tmpdir"), "shiny-spotify").apply { mkdirs() }
            folder.listFiles()?.forEach { it.delete() }
            val script = File(folder, "watch.ps1")
            javaClass.getResourceAsStream("/spotify-watch.ps1")!!.use { from -> script.outputStream().use { from.copyTo(it) } }
            val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script.path, "-Art", folder.path)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process = p
            scope.launch { runCatching { p.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { if (process === p) read(it) } } }
        }.onFailure { it.printStackTrace(); said.value = "No se pudo leer lo que suena en Windows." }
    }

    @Synchronized
    fun stop() {
        process?.destroy()
        process = null
        playback.value = Playback()
        sound.value = Sound()
    }

    private fun read(line: String) {
        val o = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
        fun text(name: String) = o[name]?.jsonPrimitive?.contentOrNull.orEmpty()
        val title = text("title")
        if (title.isBlank()) {
            playback.value = Playback()
            sound.value = Sound()
            return
        }
        val duration = o["duration"]?.jsonPrimitive?.longOrNull ?: 0
        val track = Track(
            MediaId.of("spotify", "$title|${text("artist")}"), title, listOf(ArtistRef(text("artist"))),
            text("album").takeIf { it.isNotBlank() }?.let { AlbumRef(it) }, duration.takeIf { it > 0 },
            text("art").takeIf { it.isNotBlank() }?.let { Artwork.single(File(it).toURI().toString(), 300, 300) } ?: Artwork.None,
        )
        val now = playback.value
        val changed = now.current?.id != track.id
        playback.value = Playback(listOf(track) + if (changed) emptyList() else now.queue.drop(1), 0)
        sound.value = Sound(playing = o["playing"]?.jsonPrimitive?.booleanOrNull == true, positionMs = o["position"]?.jsonPrimitive?.longOrNull ?: 0, durationMs = duration)
        if (changed && api.connected) scope.launch {
            kotlinx.coroutines.delay(1_500)
            val after = runCatching { api.upcoming() }.getOrDefault(emptyList()).map { it.asTrack() }
            val current = playback.value.current
            if (current?.id == track.id) playback.value = Playback(listOf(current) + after, 0)
        }
    }

    private fun SpotifyItem.asTrack() = Track(MediaId(uri), title, listOf(ArtistRef(by)), album?.let { AlbumRef(it) }, durationMs, art?.let { Artwork.single(it, 640, 640) } ?: Artwork.None)

    private fun tell(command: String) {
        runCatching { process?.outputStream?.let { it.write("$command\n".toByteArray()); it.flush() } }
    }

    fun toggle() = tell("toggle")
    fun next() = tell("next")
    fun previous() = tell("previous")
    fun seekTo(ms: Long) = tell("seek $ms")

    /** The song at [index] of what's lined up, and those after it. */
    fun jumpTo(index: Int) {
        val uris = playback.value.queue.drop(index.coerceAtLeast(1)).map { it.id.value }.filter { it.startsWith("spotify:track:") }
        if (index > 0 && uris.isNotEmpty()) start(uris, false)
    }

    fun play(item: SpotifyItem) = start(listOf(item.uri), item.kind != SpotifyItem.Kind.Track)

    private fun start(uris: List<String>, context: Boolean) {
        scope.launch {
            val wrong = runCatching { api.play(uris, context) }.getOrElse { it.message }
            said.value = wrong
            // Without the API's leave, Spotify is at least opened on what was chosen.
            if (wrong != null) runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(uris.first())) }
        }
    }

    fun connect(clientId: String) {
        said.value = "Esperando tu permiso en el navegador…"
        scope.launch {
            said.value = runCatching { api.connect(clientId); "Spotify conectado." }.getOrElse { it.message ?: "No se pudo conectar." }
        }
    }
}
