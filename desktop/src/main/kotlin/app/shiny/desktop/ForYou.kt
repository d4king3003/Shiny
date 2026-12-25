package app.shiny.desktop

import app.aether.core.model.Album
import app.aether.core.model.Artist
import app.aether.core.model.ArtistPage
import app.aether.core.model.ArtistRef
import app.aether.core.model.MediaKind
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import app.aether.core.model.Artwork
import app.aether.core.model.ArtworkSize
import app.aether.core.model.MediaId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.pow
import kotlin.random.Random

/*
 * Listen's own shelves: made from what the listener does here, never at random. What they play (the recent
 * more than the old), what they like and what they keep in their playlists says who they listen to; the
 * catalogue's own radios and artists' pages say what goes with it. Nothing leaves the computer but the
 * questions the catalogue is asked anyway (a song's radio, an artist's page).
 */

/** Something the listener likes, and how much. */
data class Liked<T>(val what: T, val weight: Double, val plays: Int = 0)

/** The listener's taste, read from their library. */
class Taste(
    /** Who they listen to, the most first. */
    val artists: List<Liked<ArtistRef>>,
    /** Their songs, the most first. */
    val songs: List<Liked<Track>>,
    /** Every song they've played, liked or kept: what isn't new to them. */
    val heard: Set<String>,
) {
    val isEmpty get() = songs.isEmpty()
}

/** Who an artist is, the same however a song names them. */
fun artistKey(a: ArtistRef): String = a.id?.value ?: ("name:" + a.name.lowercase().trim())

/** The same song in another upload: the same name by the same first artist. */
private fun sameSong(t: Track): String = t.title.lowercase().substringBefore(" (").substringBefore(" [").trim() + "|" + t.artists.firstOrNull()?.name?.lowercase()?.trim()

/** How much each kind of thing says: a play loses half its say every three weeks; a liked song or one kept counts on. */
private const val HALF_LIFE_DAYS = 21.0
private const val LIKED = 3.0
private const val KEPT = 0.5

fun tasteOf(shelf: Shelf, now: Long = System.currentTimeMillis()): Taste {
    val songs = LinkedHashMap<String, Liked<Track>>()
    val artists = LinkedHashMap<String, Liked<ArtistRef>>()
    fun add(t: Track, w: Double, played: Boolean) {
        if (t.kind != MediaKind.SONG && t.kind != MediaKind.VIDEO) return
        val s = songs[t.id.value]
        songs[t.id.value] = Liked(t, (s?.weight ?: 0.0) + w, (s?.plays ?: 0) + if (played) 1 else 0)
        // A song by several shares its weight among them, the first artist taking the most.
        t.artists.forEachIndexed { i, a ->
            val k = artistKey(a)
            val share = if (i == 0) 1.0 else 0.5
            val old = artists[k]
            artists[k] = Liked(old?.what?.takeIf { it.id != null } ?: a, (old?.weight ?: 0.0) + w * share, (old?.plays ?: 0) + if (played) 1 else 0)
        }
    }
    for (p in shelf.history) add(p.track, 0.5.pow((now - p.at).coerceAtLeast(0) / 86_400_000.0 / HALF_LIFE_DAYS), played = true)
    for (t in shelf.liked) add(t, LIKED, played = false)
    for (pl in shelf.playlists) for (t in pl.tracks) add(t, KEPT, played = false)
    val heard = songs.keys.toSet()
    return Taste(
        artists.values.filter { it.what.name.isNotBlank() }.sortedByDescending { it.weight },
        songs.values.sortedByDescending { it.weight },
        heard,
    )
}

/** A playlist Shiny made for the listener: shown on Listen, played or kept as it is. */
data class Mix(val id: String, val title: String, val note: String, val tracks: List<Track>)

/** Everything Listen shows that's the listener's own. */
data class ForYou(
    val mixes: List<Mix>,
    /** Songs new to them that go with what they listen to. */
    val songs: List<Track>,
    /** Their own most played, to go back to. */
    val again: List<Track>,
    /** The artists they listen to, with their pictures. */
    val yours: List<Artist>,
    /** Artists close to theirs that they don't listen to yet. */
    val similar: List<Artist>,
    /** The latest from their artists. */
    val releases: List<Album>,
    val day: LocalDate,
    val madeFrom: Int,
)

/**
 * Makes [ForYou] from [taste], asking [source] for the radios of the listener's own songs and the pages of
 * their artists (a dozen questions, all at once). The mixes are dealt with the day as their seed: the same
 * all day, new the next.
 */
suspend fun forYou(source: MusicSource, taste: Taste, day: LocalDate = LocalDate.now()): ForYou = coroutineScope {
    val mine = taste.artists.map { artistKey(it.what) }.toSet()
    val topArtists = taste.artists.take(6)
    val pages = topArtists.map { a -> async { a.what.id?.let { (source.artist(it) as? Outcome.Ok<ArtistPage>)?.value } } }
    // Each mix starts from the listener's own favourite by that artist; the daily one from their favourite songs.
    val mixSeeds = taste.artists.take(4).mapNotNull { a -> taste.songs.firstOrNull { s -> s.what.artists.firstOrNull()?.let(::artistKey) == artistKey(a.what) }?.what }
    val songSeeds = taste.songs.take(6).map { it.what }
    val seeds = (mixSeeds + songSeeds).distinctBy { it.id }
    val radios = seeds.map { s -> s to async { (source.upNext(s) as? Outcome.Ok)?.value?.tracks.orEmpty().filter { it.available && it.id != s.id } } }
        .associate { (s, r) -> s.id.value to r.await() }
    val artistPages = pages.awaitAll().filterNotNull()
    val dayRandom = { salt: String -> Random(day.toEpochDay() * 31 + salt.hashCode()) }

    /** [from] without repeats or a song twice, at most [perArtist] by any one artist. */
    fun pick(from: List<Track>, count: Int, perArtist: Int, already: Set<String> = emptySet()): List<Track> {
        val seen = HashSet(already)
        val byArtist = HashMap<String, Int>()
        val out = ArrayList<Track>()
        for (t in from) {
            if (out.size >= count) break
            if (!seen.add(t.id.value) || !seen.add(sameSong(t))) continue
            val k = t.artists.firstOrNull()?.let(::artistKey) ?: ""
            if ((byArtist[k] ?: 0) >= perArtist) continue
            byArtist[k] = (byArtist[k] ?: 0) + 1
            out += t
        }
        return out
    }

    // How many of the listener's radios each song turns up in: the more, the surer it goes with their taste.
    val count = HashMap<String, Int>()
    val anyCopy = HashMap<String, Track>()
    for (r in radios.values) for (t in r) { count[t.id.value] = (count[t.id.value] ?: 0) + 1; anyCopy.putIfAbsent(t.id.value, t) }
    val shuffled = anyCopy.values.shuffled(dayRandom("all"))
    val ranked = shuffled.sortedByDescending { count[it.id.value] ?: 0 }
    val new = ranked.filter { it.id.value !in taste.heard && it.kind == MediaKind.SONG }

    val mixes = ArrayList<Mix>()
    // The daily mix: their favourites, and between them what goes with them.
    if (songSeeds.isNotEmpty()) {
        val favourites = taste.songs.take(30).map { it.what }.shuffled(dayRandom("daily-own"))
        val around = songSeeds.flatMap { radios[it.id.value].orEmpty().take(25) }.shuffled(dayRandom("daily"))
        val dealt = ArrayList<Track>()
        var f = 0
        var a = 0
        while (dealt.size < 60 && (f < favourites.size || a < around.size)) {
            // One of theirs for every two that go with them.
            if (dealt.size % 3 == 0 && f < favourites.size) dealt += favourites[f++] else if (a < around.size) dealt += around[a++] else dealt += favourites[f++]
        }
        val tracks = pick(dealt, 30, perArtist = 4)
        if (tracks.size >= 8) mixes += Mix("daily", "Tu mezcla diaria", "Lo que más escuchas y lo que va con ello. Cambia cada día.", tracks)
    }
    // One mix for each of their artists: their song, and its radio.
    for (seed in mixSeeds) {
        val radio = radios[seed.id.value].orEmpty()
        if (radio.size < 8) continue
        val head = radio.take(6)
        val tail = radio.drop(6).shuffled(dayRandom(seed.id.value))
        val tracks = pick(listOf(seed) + head + tail, 25, perArtist = 4)
        val lead = seed.artists.first().name
        val others = tracks.mapNotNull { it.artists.firstOrNull()?.name }.filter { !it.equals(lead, ignoreCase = true) }.distinct().take(3)
        mixes += Mix("artist:${artistKey(seed.artists.first())}", "Mezcla de $lead", if (others.isEmpty()) "Para cuando quieres a $lead." else "Con ${others.joinToString(", ")} y más.", tracks)
    }
    // What's new to them: songs, and better still artists, they haven't played.
    val discoveries = pick(new.filter { t -> t.artists.none { artistKey(it) in mine } } + new, 30, perArtist = 2)
    if (discoveries.size >= 8) mixes += Mix("discover", "Descubrimientos", "Canciones que aún no has escuchado, cerca de tu gusto. Cambian cada día.", discoveries)

    // Their artists' neighbours, the ones near several of them first.
    val near = HashMap<String, Pair<Artist, Int>>()
    for (p in artistPages) for (s in p.sections) for (a in s.items.filterIsInstance<Artist>()) {
        val k = a.id.value
        if (k in mine || "name:" + a.name.lowercase().trim() in mine) continue
        near[k] = a to ((near[k]?.second ?: 0) + 1)
    }
    val similar = near.values.sortedByDescending { it.second }.map { it.first }.take(14)

    // The latest of their artists' albums and singles: of this year and the last, the newest first.
    val thisYear = day.year
    val releases = artistPages.flatMap { p -> p.sections.flatMap { it.items.filterIsInstance<Album>() } }
        .filter { (it.year ?: 0) >= thisYear - 1 }.distinctBy { it.id }
        // An album and its longer edition are one release.
        .distinctBy { it.title.lowercase().substringBefore(":").substringBefore(" (").trim() }
        .sortedByDescending { it.year ?: 0 }.take(14)

    val plays = taste.artists.associate { artistKey(it.what) to it.plays }
    val yours = artistPages.map { p -> p.artist.copy(subtitle = plays[p.artist.id.value]?.takeIf { it > 0 }?.let { if (it == 1) "1 reproducción" else "$it reproducciones" } ?: "En tu biblioteca") }

    ForYou(
        mixes = mixes,
        songs = pick(new, 12, perArtist = 2),
        again = taste.songs.filter { it.plays > 0 }.take(12).map { it.what },
        yours = yours,
        similar = similar,
        releases = releases,
        day = day,
        madeFrom = taste.heard.size,
    )
}

/** Where Listen's own shelves stand. */
sealed interface ForYouState {
    /** Nothing played, liked or kept yet: nothing to go on. */
    data object Unknown : ForYouState
    data object Making : ForYouState
    data class Ready(val value: ForYou) : ForYouState
    data object Failed : ForYouState
}

/**
 * Keeps Listen's shelves: made when Listen is first opened, made again the next day or once the listener
 * has heard a good few new things, and never while it's already being made.
 */
class ForYouStore(private val scope: CoroutineScope, private val source: MusicSource, private val library: Library, private val file: File? = null) {
    // What was made last time is shown at once, even from another day: the new one replaces it when it's ready.
    private val _state = MutableStateFlow<ForYouState>(file?.let(::readForYou)?.let { ForYouState.Ready(it) } ?: ForYouState.Making)
    val state: StateFlow<ForYouState> = _state
    private var job: Job? = null

    private fun keep(made: ForYou) {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val temp = File(f.parentFile, f.name + ".tmp")
            temp.writeText(forYouJson(made).toString())
            // Whole or not at all: a half-written file is never what's read next time.
            java.nio.file.Files.move(temp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }

    /** Makes the shelves if they're missing or stale; [force] makes them again regardless. */
    fun ensure(force: Boolean = false) {
        if (job?.isActive == true) return
        val taste = tasteOf(library.shelf.value)
        // Nothing to go on (the history was cleared, say): nothing of before is kept either.
        if (taste.isEmpty) { _state.value = ForYouState.Unknown; file?.delete(); return }
        val now = (_state.value as? ForYouState.Ready)?.value
        val today = LocalDate.now(ZoneId.systemDefault())
        if (!force && now != null && now.day == today && taste.heard.size - now.madeFrom < 10) return
        job = scope.launch(Dispatchers.IO) {
            if (now == null) _state.value = ForYouState.Making
            val made = runCatching { forYou(source, taste, today) }.getOrNull()
            _state.value = when {
                made != null && (made.mixes.isNotEmpty() || made.songs.isNotEmpty() || made.yours.isNotEmpty()) -> ForYouState.Ready(made).also { keep(made) }
                now != null -> ForYouState.Ready(now)
                else -> ForYouState.Failed
            }
        }
    }

    fun mix(id: String): Mix? = (_state.value as? ForYouState.Ready)?.value?.mixes?.firstOrNull { it.id == id }
}

// --- On disk, beside the library (for_you.json): read soft, as everything else Shiny keeps ---

private fun artworkJson(a: Artwork) = buildJsonArray { a.sizes.forEach { s -> add(buildJsonObject { put("url", s.url); put("w", s.width); put("h", s.height) }) } }
private fun artworkOf(e: JsonElement?): Artwork = Artwork(((e as? JsonArray).orEmpty()).mapNotNull { s -> s.text("url")?.let { ArtworkSize(it, s.long("w")?.toInt() ?: 0, s.long("h")?.toInt() ?: 0) } })

private fun artistJson(a: Artist) = buildJsonObject { put("id", a.id.value); put("name", a.name); put("art", artworkJson(a.artwork)); a.subtitle?.let { put("subtitle", it) } }
private fun artistOf(e: JsonElement?): Artist? = Artist(MediaId(e.text("id") ?: return null), e.text("name") ?: return null, artworkOf(e.at("art")), e.text("subtitle"))

private fun albumJson(a: Album) = buildJsonObject {
    put("id", a.id.value); put("title", a.title)
    putJsonArray("artists") { a.artists.forEach { r -> add(buildJsonObject { put("name", r.name); r.id?.let { put("id", it.value) } }) } }
    a.year?.let { put("year", it) }; a.type?.let { put("type", it) }; put("explicit", a.explicit); put("art", artworkJson(a.artwork))
}
private fun albumOf(e: JsonElement?): Album? = Album(
    MediaId(e.text("id") ?: return null), e.text("title") ?: return null,
    e.list("artists").mapNotNull { r -> r.text("name")?.let { ArtistRef(it, r.text("id")?.let(::MediaId)) } },
    year = e.long("year")?.toInt(), artwork = artworkOf(e.at("art")), type = e.text("type"),
    explicit = (e.at("explicit") as? JsonPrimitive)?.content == "true",
)

private fun tracksJson(ts: List<Track>) = buildJsonArray { ts.forEach { add(jsonOf(it)) } }
private fun tracksOf(e: JsonElement?): List<Track> = ((e as? JsonArray).orEmpty()).mapNotNull(::trackOf)

internal fun forYouJson(f: ForYou): JsonObject = buildJsonObject {
    put("version", 1)
    put("day", f.day.toString())
    put("madeFrom", f.madeFrom)
    putJsonArray("mixes") { f.mixes.forEach { m -> add(buildJsonObject { put("id", m.id); put("title", m.title); put("note", m.note); put("tracks", tracksJson(m.tracks)) }) } }
    put("songs", tracksJson(f.songs))
    put("again", tracksJson(f.again))
    putJsonArray("yours") { f.yours.forEach { add(artistJson(it)) } }
    putJsonArray("similar") { f.similar.forEach { add(artistJson(it)) } }
    putJsonArray("releases") { f.releases.forEach { add(albumJson(it)) } }
}

/** What was made last time, or null when there's none or it can't be read. */
internal fun readForYou(file: File): ForYou? = runCatching {
    if (!file.isFile) return null
    val root = Json.parseToJsonElement(file.readText())
    if (root.long("version") != 1L) return null
    ForYou(
        mixes = root.list("mixes").mapNotNull { m -> Mix(m.text("id") ?: return@mapNotNull null, m.text("title") ?: "", m.text("note") ?: "", tracksOf(m.at("tracks"))).takeIf { it.tracks.isNotEmpty() } },
        songs = tracksOf(root.at("songs")),
        again = tracksOf(root.at("again")),
        yours = root.list("yours").mapNotNull(::artistOf),
        similar = root.list("similar").mapNotNull(::artistOf),
        releases = root.list("releases").mapNotNull(::albumOf),
        day = LocalDate.parse(root.text("day")),
        madeFrom = root.long("madeFrom")?.toInt() ?: 0,
    )
}.getOrNull()
