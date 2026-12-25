package app.shiny.desktop

import app.aether.ImportLink
import app.aether.ImportMatch
import app.aether.SongSearch
import app.aether.WantedSong
import app.aether.core.model.AlbumRef
import app.aether.core.model.ArtistRef
import app.aether.core.model.Artwork
import app.aether.core.model.ArtworkSize
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * One of the listener's own playlists. [missing] are songs an import named and couldn't find; [photo]
 * is the picture the listener chose for it, a file of Shiny's own (see [Library.setPhoto]).
 */
data class LocalPlaylist(
    val id: Long,
    val title: String,
    val note: String? = null,
    val tracks: List<Track> = emptyList(),
    val missing: List<WantedSong> = emptyList(),
    val photo: String? = null,
    /** How its songs are shown: in the listener's own order, or sorted. Sorting never changes their own order. */
    val sort: PlaylistSort = PlaylistSort.Own,
    /** The transitions the listener shaped, from one song to the next, by "fromId>toId". */
    val transitions: Map<String, app.aether.mix.Transition> = emptyMap(),
    /** Whether its transitions are played ("Mixear"); off, its songs follow one another as any others do. */
    val mixing: Boolean = true,
) {
    /** The listener's photo as a picture to draw, if there is one. */
    val photoArtwork: Artwork? get() = photo?.let { Artwork.single(File(it).toURI().toString()) }
}

/** The ways a playlist of the listener's can be shown. */
enum class PlaylistSort(val label: String) { Own("Tu orden"), Title("Título"), Artist("Artista"), Album("Álbum") }

/** Letters as they're compared: without accents or case, so "cancion" finds "Canción". */
fun plain(text: String): String =
    java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim()

/**
 * The places, in [tracks], of the songs to show and in what order: those that [query] finds (in the title, the
 * artists or the album; every word must be found), sorted by [sort]. Ties keep the listener's own order.
 */
fun playlistView(tracks: List<Track>, sort: PlaylistSort, query: String): List<Int> {
    val words = plain(query).split(' ').filter { it.isNotEmpty() }
    val found = tracks.indices.filter { i ->
        if (words.isEmpty()) return@filter true
        val t = tracks[i]
        val text = plain(t.title + " " + t.artistLine + " " + t.album?.title.orEmpty())
        words.all { it in text }
    }
    fun key(t: Track) = when (sort) {
        PlaylistSort.Own -> ""
        PlaylistSort.Title -> plain(t.title)
        PlaylistSort.Artist -> plain(t.artistLine)
        PlaylistSort.Album -> plain(t.album?.title.orEmpty()).ifEmpty { "￿" }
    }
    return if (sort == PlaylistSort.Own) found else found.sortedWith(compareBy({ key(tracks[it]) }, { it }))
}

data class Played(val at: Long, val track: Track)

/** Everything the listener keeps, as one value: what the pages draw from. */
data class Shelf(val liked: List<Track> = emptyList(), val playlists: List<LocalPlaylist> = emptyList(), val history: List<Played> = emptyList()) {
    fun isLiked(track: Track?) = track != null && liked.any { it.id == track.id }
    fun playlist(id: Long) = playlists.firstOrNull { it.id == id }
}

/**
 * The listener's library on this computer: liked songs, their playlists and what they've played, in
 * one file in their own folder. Nothing here talks to anyone; every change is written a moment later.
 */
class Library(private val scope: CoroutineScope, private val file: File) {
    private val _shelf = MutableStateFlow(read())
    val shelf: StateFlow<Shelf> = _shelf
    private var writing: Job? = null

    private fun change(how: (Shelf) -> Shelf) {
        _shelf.update(how)
        writing?.cancel()
        writing = scope.launch(Dispatchers.IO) {
            delay(400)
            runCatching {
                file.parentFile?.mkdirs()
                val fresh = File(file.path + ".new")
                fresh.writeText(write(_shelf.value))
                if (!fresh.renameTo(file)) { file.delete(); fresh.renameTo(file) }
            }
        }
    }

    fun setLiked(track: Track, liked: Boolean) = change { s -> s.copy(liked = if (liked) listOf(track) + s.liked.filter { it.id != track.id } else s.liked.filter { it.id != track.id }) }

    fun played(track: Track) = change { s -> s.copy(history = (listOf(Played(System.currentTimeMillis(), track)) + s.history).take(400)) }

    fun clearHistory() = change { it.copy(history = emptyList()) }

    fun createPlaylist(title: String, note: String? = null, tracks: List<Track> = emptyList(), missing: List<WantedSong> = emptyList()): Long {
        // The time it was made, and never the same number twice: two made in the same instant are still two.
        val id = maxOf(System.currentTimeMillis(), (_shelf.value.playlists.maxOfOrNull { it.id } ?: 0L) + 1)
        change { it.copy(playlists = it.playlists + LocalPlaylist(id, title.trim().ifEmpty { "Sin título" }, note, tracks, missing)) }
        return id
    }

    private fun edit(id: Long, how: (LocalPlaylist) -> LocalPlaylist) = change { s -> s.copy(playlists = s.playlists.map { if (it.id == id) how(it) else it }) }

    fun rename(id: Long, title: String) = edit(id) { it.copy(title = title.trim().ifEmpty { "Sin título" }) }
    fun add(id: Long, tracks: List<Track>) = edit(id) { it.copy(tracks = it.tracks + tracks) }
    fun removeAt(id: Long, index: Int) = edit(id) { it.copy(tracks = it.tracks.filterIndexed { i, _ -> i != index }) }
    fun replaceAt(id: Long, index: Int, track: Track) = edit(id) { it.copy(tracks = it.tracks.mapIndexed { i, t -> if (i == index) track else t }) }
    /** Takes the song at [from] out and puts it in at [to] (both places in the playlist's own order). */
    fun move(id: Long, from: Int, to: Int) = edit(id) { p ->
        if (from !in p.tracks.indices || from == to) return@edit p
        val list = p.tracks.toMutableList()
        val song = list.removeAt(from)
        list.add(to.coerceIn(0, list.size), song)
        p.copy(tracks = list)
    }
    fun setSort(id: Long, sort: PlaylistSort) = edit(id) { it.copy(sort = sort) }

    /** The transition from [a] to [b] in the playlist [id]; null puts back the ordinary one. */
    fun setTransition(id: Long, a: Track, b: Track, transition: app.aether.mix.Transition?) = edit(id) { p ->
        val key = "${a.id.value}>${b.id.value}"
        p.copy(transitions = if (transition == null) p.transitions - key else p.transitions + (key to transition))
    }

    fun setMixing(id: Long, on: Boolean) = edit(id) { it.copy(mixing = on) }

    /** Takes away the transitions Automix made (the listener's own stay); answers how many. */
    fun clearAutomatic(id: Long): Int {
        val n = _shelf.value.playlist(id)?.transitions?.count { it.value.automatic } ?: 0
        edit(id) { p -> p.copy(transitions = p.transitions.filterValues { !it.automatic }) }
        return n
    }

    /** The transition the listener shaped from [a] to [b] in the playlist [id], if there is one. */
    fun transition(id: Long, a: Track, b: Track): app.aether.mix.Transition? =
        _shelf.value.playlist(id)?.transitions?.get("${a.id.value}>${b.id.value}")
    fun dismiss(id: Long, song: WantedSong) = edit(id) { it.copy(missing = it.missing - song) }
    fun resolve(id: Long, song: WantedSong, track: Track) = edit(id) { it.copy(tracks = it.tracks + track, missing = it.missing - song) }
    /**
     * A playlist as the phone's sync says it should be (made when [id] is null): its name, note, songs, transitions
     * and Mixear. Its photo, its order and the songs still being looked for stay as they were. Answers its id.
     */
    fun syncWrite(id: Long?, title: String, note: String?, tracks: List<Track>, transitions: Map<String, app.aether.mix.Transition>, mixing: Boolean): Long {
        val target = id?.takeIf { _shelf.value.playlist(it) != null } ?: createPlaylist(title, note)
        edit(target) { it.copy(title = title.trim().ifEmpty { "Sin título" }, note = note, tracks = tracks, transitions = transitions, mixing = mixing) }
        return target
    }

    /** The liked songs as the phone's sync says they should be, in its order. */
    fun syncLiked(tracks: List<Track>) = change { it.copy(liked = tracks) }

    fun delete(id: Long) {
        change { s -> s.copy(playlists = s.playlists.filter { it.id != id }) }
        forgetPhotos(id)
    }

    /** Where the photos the listener chose are kept: beside the library, in a folder of their own. */
    private val photos = File(file.parentFile, "playlist_art")

    private fun forgetPhotos(id: Long, keep: File? = null) {
        runCatching { photos.listFiles { f -> f.name.startsWith("$id-") && f != keep }?.forEach { it.delete() } }
    }

    /**
     * Gives the playlist [id] the picture in [picked] (any image Skia reads: JPEG, PNG, WebP…), or takes its
     * picture away when [picked] is null. A copy is kept, no larger than a screen needs, so the original can be
     * moved or deleted. False when the file couldn't be read as a picture; nothing changes then.
     */
    suspend fun setPhoto(id: Long, picked: File?): Boolean = withContext(Dispatchers.IO) {
        if (picked == null) {
            edit(id) { it.copy(photo = null) }
            forgetPhotos(id)
            return@withContext true
        }
        val kept = runCatching {
            val image = org.jetbrains.skia.Image.makeFromEncoded(picked.readBytes())
            val k = minOf(1f, 1600f / maxOf(image.width, image.height))
            val w = maxOf(1, (image.width * k).toInt())
            val h = maxOf(1, (image.height * k).toInt())
            val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(w, h)
            surface.canvas.drawImageRect(image, org.jetbrains.skia.Rect.makeWH(image.width.toFloat(), image.height.toFloat()), org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()), org.jetbrains.skia.SamplingMode.LINEAR, null, true)
            val jpeg = surface.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 90) ?: error("not encoded")
            photos.mkdirs()
            // A new name every time, so the picture shown before is never mistaken for this one.
            File(photos, "$id-${System.currentTimeMillis()}.jpg").apply { writeBytes(jpeg.bytes) }
        }.getOrNull() ?: return@withContext false
        edit(id) { it.copy(photo = kept.absolutePath) }
        forgetPhotos(id, keep = kept)
        true
    }

    private fun read(): Shelf = runCatching {
        val root = Json.parseToJsonElement(file.readText()) as JsonObject
        Shelf(
            liked = root.list("liked").mapNotNull(::trackOf),
            playlists = root.list("playlists").mapNotNull { p ->
                val id = p.long("id") ?: return@mapNotNull null
                LocalPlaylist(
                    id, p.text("title") ?: "Sin título", p.text("note"), p.list("tracks").mapNotNull(::trackOf),
                    p.list("missing").mapNotNull { m -> m.text("title")?.let { WantedSong(it, m.text("artist").orEmpty(), m.long("duration")) } },
                    // A library written before photos existed has none; one whose file has gone is as if it had none.
                    photo = p.text("photo")?.takeIf { File(it).isFile },
                    // A library written before sorting existed shows its songs in their own order.
                    sort = PlaylistSort.entries.firstOrNull { it.name == p.text("sort") } ?: PlaylistSort.Own,
                    transitions = (p.at("transitions") as? JsonObject).orEmpty().mapNotNull { (k, v) -> transitionOf(v)?.let { k to it } }.toMap(),
                    mixing = (p.at("mixing") as? JsonPrimitive)?.content != "false",
                )
            },
            history = root.list("history").mapNotNull { h -> trackOf(h.at("track"))?.let { Played(h.long("at") ?: 0, it) } },
        )
    }.getOrDefault(Shelf())

    private fun write(s: Shelf): String = buildJsonObject {
        put("liked", JsonArray(s.liked.map(::jsonOf)))
        putJsonArray("playlists") {
            s.playlists.forEach { p ->
                add(buildJsonObject {
                    put("id", p.id); put("title", p.title); p.note?.let { put("note", it) }; p.photo?.let { put("photo", it) }
                    if (p.sort != PlaylistSort.Own) put("sort", p.sort.name)
                    put("tracks", JsonArray(p.tracks.map(::jsonOf)))
                    if (!p.mixing) put("mixing", false)
                    if (p.transitions.isNotEmpty()) putJsonObject("transitions") { p.transitions.forEach { (k, t) -> put(k, jsonOf(t)) } }
                    put("missing", buildJsonArray { p.missing.forEach { m -> add(buildJsonObject { put("title", m.title); put("artist", m.artist); m.durationMs?.let { put("duration", it) } }) } })
                })
            }
        }
        putJsonArray("history") { s.history.forEach { h -> add(buildJsonObject { put("at", h.at); put("track", jsonOf(h.track)) }) } }
    }.toString()
}

internal fun jsonOf(t: app.aether.mix.Transition): JsonObject = buildJsonObject {
    put("out", t.outStartMs); put("in", t.inStartMs); put("length", t.lengthMs)
    put("volume", t.volume.name); put("eq", t.eq.name); put("filter", t.filter.name); put("echo", t.echo); put("style", t.style.name); put("speed", t.speed)
    fun curve(name: String, c: List<app.aether.mix.CurvePoint>) { if (c.isNotEmpty()) putJsonArray(name) { c.forEach { pt -> add(buildJsonArray { add(JsonPrimitive(pt.p)); add(JsonPrimitive(pt.v)) }) } } }
    curve("outVolume", t.outVolume); curve("inVolume", t.inVolume); curve("outBass", t.outBass); curve("inBass", t.inBass)
    curve("outFilter", t.outFilter); curve("inFilter", t.inFilter)
    if (t.note.isNotEmpty()) put("note", t.note)
    if (t.automatic) put("automatic", true)
    if (t.beatMs > 0f) put("beat", t.beatMs)
    if (t.inSpeed != 1f) put("inSpeed", t.inSpeed)
    if (t.voices) put("voices", true)
}

/** A transition as written; one with a move this version doesn't know takes the ordinary one for it. */
internal fun transitionOf(e: JsonElement?): app.aether.mix.Transition? {
    val out = e.long("out") ?: return null
    val `in` = e.long("in") ?: return null
    val length = e.long("length") ?: return null
    return app.aether.mix.Transition(
        out, `in`, length,
        volume = app.aether.mix.VolumeCurve.entries.firstOrNull { it.name == e.text("volume") } ?: app.aether.mix.VolumeCurve.Smooth,
        eq = app.aether.mix.EqMove.entries.firstOrNull { it.name == e.text("eq") } ?: app.aether.mix.EqMove.None,
        filter = app.aether.mix.FilterMove.entries.firstOrNull { it.name == e.text("filter") } ?: app.aether.mix.FilterMove.None,
        echo = (e.at("echo") as? JsonPrimitive)?.content == "true",
        style = app.aether.mix.TransitionStyle.entries.firstOrNull { it.name == e.text("style") } ?: app.aether.mix.TransitionStyle.Auto,
        // Between half and twice: anything else isn't a speed this version wrote.
        speed = (e.at("speed") as? JsonPrimitive)?.content?.toFloatOrNull()?.takeIf { it in 0.5f..2f } ?: 1f,
        outVolume = curveOf(e.at("outVolume")), inVolume = curveOf(e.at("inVolume")),
        outBass = curveOf(e.at("outBass")), inBass = curveOf(e.at("inBass")),
        outFilter = curveOf(e.at("outFilter")), inFilter = curveOf(e.at("inFilter")),
        note = e.text("note").orEmpty(),
        automatic = (e.at("automatic") as? JsonPrimitive)?.content == "true",
        beatMs = (e.at("beat") as? JsonPrimitive)?.content?.toFloatOrNull()?.takeIf { it in 200f..2_000f } ?: 0f,
        inSpeed = (e.at("inSpeed") as? JsonPrimitive)?.content?.toFloatOrNull()?.takeIf { it in 0.5f..2f } ?: 1f,
        voices = (e.at("voices") as? JsonPrimitive)?.content == "true",
    )
}

/** A hand-drawn curve as written, [[p, v], …]; points out of range are left out. */
private fun curveOf(e: JsonElement?): List<app.aether.mix.CurvePoint> = (e as? JsonArray).orEmpty().mapNotNull { pt ->
    val a = pt as? JsonArray ?: return@mapNotNull null
    val p = (a.getOrNull(0) as? JsonPrimitive)?.content?.toFloatOrNull() ?: return@mapNotNull null
    val v = (a.getOrNull(1) as? JsonPrimitive)?.content?.toFloatOrNull() ?: return@mapNotNull null
    app.aether.mix.CurvePoint(p.coerceIn(0f, 1f), v.coerceIn(0f, 1f))
}

internal fun JsonElement?.at(key: String): JsonElement? = (this as? JsonObject)?.get(key)
internal fun JsonElement?.text(key: String): String? = (at(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonElement?.long(key: String): Long? = (at(key) as? JsonPrimitive)?.content?.toLongOrNull()
internal fun JsonElement?.list(key: String): List<JsonElement> = (at(key) as? JsonArray).orEmpty()

internal fun jsonOf(t: Track): JsonObject = buildJsonObject {
    put("id", t.id.value); put("title", t.title)
    putJsonArray("artists") { t.artists.forEach { a -> add(buildJsonObject { put("name", a.name); a.id?.let { put("id", it.value) } }) } }
    t.album?.let { a -> putJsonObject("album") { put("title", a.title); a.id?.let { put("id", it.value) } } }
    t.durationMs?.let { put("duration", it) }
    putJsonArray("art") { t.artwork.sizes.forEach { s -> add(buildJsonObject { put("url", s.url); put("w", s.width); put("h", s.height) }) } }
    put("kind", t.kind.name); put("explicit", t.explicit)
}

internal fun trackOf(e: JsonElement?): Track? {
    val id = e.text("id") ?: return null
    return Track(
        id = MediaId(id),
        title = e.text("title") ?: return null,
        artists = e.list("artists").mapNotNull { a -> a.text("name")?.let { ArtistRef(it, a.text("id")?.let(::MediaId)) } },
        album = e.at("album")?.let { a -> a.text("title")?.let { AlbumRef(it, a.text("id")?.let(::MediaId)) } },
        durationMs = e.long("duration"),
        artwork = Artwork(e.list("art").mapNotNull { s -> s.text("url")?.let { ArtworkSize(it, s.long("w")?.toInt() ?: 0, s.long("h")?.toInt() ?: 0) } }),
        kind = runCatching { MediaKind.valueOf(e.text("kind") ?: "SONG") }.getOrDefault(MediaKind.SONG),
        explicit = (e.at("explicit") as? JsonPrimitive)?.content == "true",
    )
}

/** Where an import stands. */
sealed interface ImportState {
    data class Working(val name: String?, val done: Int, val total: Int) : ImportState
    data class Done(val playlistId: Long, val name: String, val found: Int, val missing: Int) : ImportState
    data class Failed(val why: String) : ImportState
}

/**
 * Makes one of the listener's playlists from a link, as the phone does: a YouTube playlist is read as
 * it is; a Spotify playlist or album is read from its public page and each song looked for by name.
 */
class Importer(private val scope: CoroutineScope, private val http: OkHttpClient, private val source: MusicSource, private val library: Library) {
    private val _state = MutableStateFlow<ImportState?>(null)
    val state: StateFlow<ImportState?> = _state
    private val search = SongSearch(source)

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

    fun seen() { if (_state.value !is ImportState.Working) _state.value = null }

    suspend fun versions(song: WantedSong, query: String? = null): List<Track> = search.versions(song, query)

    private suspend fun import(pasted: String): ImportState = when (val link = ImportMatch.link(pasted)) {
        null -> ImportState.Failed("Ese enlace no es una playlist de Spotify ni de YouTube.")
        is ImportLink.YouTube -> fromYouTube(link.listId)
        is ImportLink.Spotify -> fromSpotify(link.kind, link.id)
        is ImportLink.SpotifyShort -> {
            val there = withContext(Dispatchers.IO) { runCatching { http.newCall(page(link.url)).execute().use { it.request.url.toString() } }.getOrNull() }
            when (val long = there?.let(ImportMatch::link)) {
                is ImportLink.Spotify -> fromSpotify(long.kind, long.id)
                else -> ImportState.Failed("Ese enlace corto de Spotify no lleva a una playlist.")
            }
        }
    }

    private suspend fun fromYouTube(listId: String): ImportState {
        val first = source.playlist(MediaId.of(source.id, listId)) as? Outcome.Ok ?: return ImportState.Failed("No se pudo abrir esa playlist de YouTube. Comprueba que sea pública.")
        val name = first.value.playlist.title.ifBlank { "Playlist de YouTube" }
        val tracks = first.value.tracks.toMutableList()
        var next = first.value.next
        _state.value = ImportState.Working(name, tracks.size, 0)
        while (next != null && tracks.size < 2_000) {
            val more = source.tracksMore(next) as? Outcome.Ok ?: break
            tracks += more.value.items
            next = more.value.next
            _state.value = ImportState.Working(name, tracks.size, 0)
        }
        if (tracks.isEmpty()) return ImportState.Failed("Esa playlist de YouTube está vacía o no se puede leer.")
        return ImportState.Done(library.createPlaylist(name, "Importada de YouTube", tracks), name, tracks.size, 0)
    }

    private suspend fun fromSpotify(kind: String, id: String): ImportState {
        val html = withContext(Dispatchers.IO) { runCatching { http.newCall(page("https://open.spotify.com/embed/$kind/$id")).execute().use { r -> if (r.isSuccessful) r.body?.string() else null } }.getOrNull() }
            ?: return ImportState.Failed("No se pudo abrir esa playlist de Spotify. Comprueba que sea pública.")
        val entity = runCatching {
            var here: JsonElement? = NextData.find(html)?.groupValues?.get(1)?.let { Json.parseToJsonElement(it) }
            for (key in listOf("props", "pageProps", "state", "data", "entity")) here = here.at(key)
            here
        }.getOrNull() ?: return ImportState.Failed("Spotify no mostró las canciones de esa playlist. Comprueba que sea pública.")
        val name = (entity.text("name") ?: entity.text("title"))?.ifBlank { null } ?: "Playlist de Spotify"
        val wanted = entity.list("trackList").mapNotNull { t -> t.text("title")?.ifBlank { null }?.let { WantedSong(it, t.text("subtitle").orEmpty(), t.long("duration")?.takeIf { d -> d > 0 }) } }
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
        return ImportState.Done(library.createPlaylist(name, "Importada de Spotify", tracks, lost), name, tracks.size, lost.size)
    }

    private fun page(url: String) = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36").header("Accept-Language", "es,en;q=0.8").build()

    private companion object {
        val NextData = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
    }
}
