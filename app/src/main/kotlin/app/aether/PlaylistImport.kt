package app.aether

import android.content.Context
import app.aether.core.data.Library
import app.aether.core.data.SourceManager
import app.aether.core.model.MediaId
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

/** Where an import stands, for the Library to show. */
sealed interface ImportState {
    /** [total] is 0 until the list has been read. */
    data class Working(val name: String?, val done: Int, val total: Int) : ImportState
    data class Done(val playlistId: Long, val name: String, val found: Int, val missing: Int) : ImportState
    data class Failed(val why: String) : ImportState
}

/**
 * Makes one of the listener's own playlists from a link to somebody else's: a YouTube or YouTube
 * Music playlist is read as it is; a Spotify playlist or album is read from its public page and each
 * of its songs looked for by name. Songs that weren't found are kept beside the playlist, on this
 * phone, for the listener to choose a version of.
 */
class PlaylistImporter(
    context: Context,
    private val scope: CoroutineScope,
    private val http: OkHttpClient,
    private val sources: SourceManager,
    private val library: Library,
) {
    private val prefs = context.getSharedPreferences("playlist_import", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow<ImportState?>(null)
    val state: StateFlow<ImportState?> = _state

    private val _missing = MutableStateFlow(readMissing())

    /** The songs each imported playlist is still without, by the playlist's id. */
    val missing: StateFlow<Map<Long, List<WantedSong>>> = _missing

    fun start(pasted: String) {
        if (_state.value is ImportState.Working) return
        _state.value = ImportState.Working(null, 0, 0)
        scope.launch {
            _state.value = try {
                import(pasted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportState.Failed("No se pudo importar. Revisa tu conexión y vuelve a intentarlo.")
            }
        }
    }

    /** Once the Library has said how it went. */
    fun seen() {
        if (_state.value !is ImportState.Working) _state.value = null
    }

    private suspend fun import(pasted: String): ImportState = when (val link = ImportMatch.link(pasted)) {
        null -> ImportState.Failed("Ese enlace no es una playlist de Spotify ni de YouTube.")
        is ImportLink.YouTube -> fromYouTube(link.listId)
        is ImportLink.Spotify -> fromSpotify(link.kind, link.id)
        is ImportLink.SpotifyShort -> {
            val there = withContext(Dispatchers.IO) {
                runCatching { http.newCall(page(link.url)).await().use { it.request.url.toString() } }.getOrNull()
            }
            when (val long = there?.let(ImportMatch::link)) {
                is ImportLink.Spotify -> fromSpotify(long.kind, long.id)
                else -> ImportState.Failed("Ese enlace corto de Spotify no lleva a una playlist.")
            }
        }
    }

    private suspend fun fromYouTube(listId: String): ImportState {
        val source = sources.primary
        val first = source.playlist(MediaId.of(source.id, listId))
        if (first !is Outcome.Ok) return ImportState.Failed("No se pudo abrir esa playlist de YouTube. Comprueba que sea pública.")
        val name = first.value.playlist.title.ifBlank { "Playlist de YouTube" }
        val tracks = first.value.tracks.toMutableList()
        var next = first.value.next
        _state.value = ImportState.Working(name, tracks.size, 0)
        while (next != null && tracks.size < MAX_SONGS) {
            val more = source.tracksMore(next)
            if (more !is Outcome.Ok) break
            tracks += more.value.items
            next = more.value.next
            _state.value = ImportState.Working(name, tracks.size, 0)
        }
        if (tracks.isEmpty()) return ImportState.Failed("Esa playlist de YouTube está vacía o no se puede leer.")
        val id = library.createPlaylist(name, "Importada de YouTube", tracks = tracks)
        return ImportState.Done(id, name, tracks.size, 0)
    }

    private suspend fun fromSpotify(kind: String, id: String): ImportState {
        val html = withContext(Dispatchers.IO) {
            runCatching { http.newCall(page("https://open.spotify.com/embed/$kind/$id")).await().use { r -> if (r.isSuccessful) r.body?.string() else null } }.getOrNull()
        } ?: return ImportState.Failed("No se pudo abrir esa playlist de Spotify. Comprueba que sea pública.")
        val read = SpotifyPage.read(html) ?: return ImportState.Failed("Spotify no mostró las canciones de esa playlist. Comprueba que sea pública.")
        val name = read.first ?: "Playlist de Spotify"
        val wanted = read.second.take(MAX_SONGS)
        if (wanted.isEmpty()) return ImportState.Failed("Esa playlist de Spotify está vacía o no se puede leer.")

        _state.value = ImportState.Working(name, 0, wanted.size)
        val found = arrayOfNulls<Track>(wanted.size)
        val done = AtomicInteger(0)
        val gate = Semaphore(4)
        coroutineScope {
            wanted.mapIndexed { i, song ->
                async {
                    gate.withPermit { found[i] = search.find(song) }
                    _state.value = ImportState.Working(name, done.incrementAndGet(), wanted.size)
                }
            }.awaitAll()
        }
        val tracks = found.filterNotNull()
        val lost = wanted.filterIndexed { i, _ -> found[i] == null }
        val playlist = library.createPlaylist(name, "Importada de Spotify", tracks = tracks)
        if (lost.isNotEmpty()) setMissing(playlist, lost)
        return ImportState.Done(playlist, name, tracks.size, lost.size)
    }

    private val search by lazy { SongSearch(sources.primary) }

    /** Versions of [song] to choose from, the likeliest first; [query] is what the listener typed, if anything. */
    suspend fun versions(song: WantedSong, query: String? = null): List<Track> = search.versions(song, query)

    /** The listener chose [track] for a song that wasn't found: it joins the playlist, and is missing no longer. */
    suspend fun resolve(playlistId: Long, song: WantedSong, track: Track) {
        library.add(playlistId, listOf(track))
        dismiss(playlistId, song)
    }

    /** Puts [track] where the entry [entryId] stood, at [index] in the playlist's own order. */
    suspend fun replace(playlistId: Long, entryId: Long, index: Int, track: Track) {
        library.add(playlistId, listOf(track))
        val added = library.entries(playlistId).first().lastOrNull()?.entryId ?: return
        library.remove(playlistId, entryId)
        library.move(playlistId, added, index)
    }

    fun dismiss(playlistId: Long, song: WantedSong) {
        val left = _missing.value[playlistId].orEmpty().toMutableList().apply { remove(song) }
        setMissing(playlistId, left)
    }

    fun forget(playlistId: Long) = setMissing(playlistId, emptyList())

    private fun setMissing(playlistId: Long, songs: List<WantedSong>) {
        val all = _missing.value.toMutableMap()
        if (songs.isEmpty()) all.remove(playlistId) else all[playlistId] = songs
        _missing.value = all
        val json = JSONObject()
        all.forEach { (id, list) ->
            json.put(id.toString(), JSONArray().apply {
                list.forEach { s -> put(JSONObject().put("title", s.title).put("artist", s.artist).apply { s.durationMs?.let { put("duration", it) } }) }
            })
        }
        prefs.edit().putString(MISSING, json.toString()).apply()
    }

    private fun readMissing(): Map<Long, List<WantedSong>> = runCatching {
        val json = JSONObject(prefs.getString(MISSING, null) ?: return emptyMap())
        buildMap {
            for (key in json.keys()) {
                val id = key.toLongOrNull() ?: continue
                val list = json.getJSONArray(key)
                put(id, (0 until list.length()).map { i ->
                    val o = list.getJSONObject(i)
                    WantedSong(o.getString("title"), o.optString("artist"), if (o.has("duration")) o.getLong("duration") else null)
                })
            }
        }
    }.getOrDefault(emptyMap())

    private fun page(url: String) = Request.Builder().url(url).header("User-Agent", BROWSER).header("Accept-Language", "es,en;q=0.8").build()

    private companion object {
        const val MISSING = "missing"
        const val MAX_SONGS = 2_000
        const val BROWSER = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Mobile Safari/537.36"
    }
}

/** A Spotify playlist's or album's public page, read for its name and the songs it lists. */
object SpotifyPage {
    private val NextData = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    /** The name (null when the page gives none) and the songs, or null when the page isn't what was expected. */
    fun read(html: String): Pair<String?, List<WantedSong>>? {
        val entity = runCatching {
            NextData.find(html)?.groupValues?.get(1)?.let { Json.parseToJsonElement(it) }.at("props", "pageProps", "state", "data", "entity")
        }.getOrNull() ?: return null
        val name = (entity.text("name") ?: entity.text("title"))?.ifBlank { null }
        val songs = (entity.at("trackList") as? JsonArray).orEmpty().mapNotNull { t ->
            val title = t.text("title")?.ifBlank { null } ?: return@mapNotNull null
            WantedSong(title, t.text("subtitle").orEmpty(), (t.at("duration") as? JsonPrimitive)?.content?.toLongOrNull()?.takeIf { it > 0 })
        }
        return name to songs
    }
}

private fun JsonElement?.at(vararg path: String): JsonElement? {
    var here = this
    for (key in path) here = (here as? JsonObject)?.get(key) ?: return null
    return here
}

private fun JsonElement?.text(key: String): String? = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
