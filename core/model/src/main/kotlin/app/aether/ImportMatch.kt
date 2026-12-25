package app.aether

import app.aether.core.model.MediaKind
import app.aether.core.model.Track
import java.text.Normalizer
import kotlin.math.abs

/** A song a playlist from elsewhere names: what it's called and who by, and how long it runs. */
data class WantedSong(val title: String, val artist: String, val durationMs: Long? = null)

/** What a pasted link points at. */
sealed interface ImportLink {
    data class YouTube(val listId: String) : ImportLink

    /** [kind] is "playlist" or "album". */
    data class Spotify(val kind: String, val id: String) : ImportLink

    /** A short Spotify link, which has to be followed to learn where it goes. */
    data class SpotifyShort(val url: String) : ImportLink
}

/** Reading links and matching songs by name: plain functions, with nothing of Android in them. */
object ImportMatch {
    private val Url = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val SpotifyPage = Regex("""open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(playlist|album)/([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
    private val SpotifyUri = Regex("""spotify:(playlist|album):([A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
    private val SpotifyShort = Regex("""https?://(?:spotify\.link|spotify\.app\.link)/[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val YouTubeHost = Regex("""(?:youtube\.com|youtu\.be|youtube-nocookie\.com)""", RegexOption.IGNORE_CASE)
    private val YouTubeList = Regex("""[?&]list=([A-Za-z0-9_-]{10,})""")
    private val YouTubeBrowse = Regex("""/browse/VL([A-Za-z0-9_-]{10,})""")

    /** The playlist a pasted text names, wherever in it the link stands; null when it names none. */
    fun link(pasted: String): ImportLink? {
        val text = pasted.trim()
        SpotifyUri.find(text)?.let { return ImportLink.Spotify(it.groupValues[1].lowercase(), it.groupValues[2]) }
        SpotifyPage.find(text)?.let { return ImportLink.Spotify(it.groupValues[1].lowercase(), it.groupValues[2]) }
        SpotifyShort.find(text)?.let { return ImportLink.SpotifyShort(it.value) }
        for (url in Url.findAll(text).map { it.value }.ifEmpty { sequenceOf(text) }) {
            if (!YouTubeHost.containsMatchIn(url)) continue
            (YouTubeList.find(url) ?: YouTubeBrowse.find(url))?.let { return ImportLink.YouTube(it.groupValues[1]) }
        }
        return null
    }

    private val Marks = Regex("""\p{M}+""")
    private val Brackets = Regex("""\([^)]*\)|\[[^\]]*]""")
    private val Featuring = Regex("""\b(feat|ft|featuring)\b\.?.*$""")
    private val Edition = Regex("""\s+-\s+.*$""")
    private val NotWord = Regex("""[^\p{L}\p{N}]+""")
    private val Variant = Regex("""\b(live|en vivo|en directo|cover|karaoke|remix|instrumental|sped up|slowed|acoustic|acústic[oa])\b""")
    private val SongsLabels = setOf("songs", "canciones", "cancoes", "musicas", "titres", "brani", "titel", "nummers")

    /** The catalogue's "Songs" filter among [filters], whatever language it's labelled in here; null when it isn't one of these. */
    fun songsFilter(filters: List<app.aether.core.model.SearchFilter>): app.aether.core.model.SearchFilter? = filters.firstOrNull { plain(it.label) in SongsLabels }

    /** A name as it's compared: small letters, no accents, no brackets, no "feat." and what follows. */
    fun plain(name: String, keepEdition: Boolean = false): String {
        var s = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD).replace(Marks, "")
        s = s.replace(Brackets, " ")
        if (!keepEdition) s = s.replace(Edition, " ")
        s = s.replace(Featuring, " ")
        return s.replace(NotWord, " ").trim()
    }

    /** Whether [title] holds [artist]'s name whole, as words of its own: "Love songs" doesn't name an artist called "Lo". */
    fun names(title: String, artist: String): Boolean {
        val who = plain(artist, keepEdition = true)
        if (who.length < 3) return false
        return " ${plain(title, keepEdition = true)} ".contains(" $who ")
    }

    /** How well [found] answers [wanted]: higher is better, and below 1 it isn't the song. */
    fun score(wanted: WantedSong, found: Track): Int {
        val want = plain(wanted.title)
        val have = plain(found.title)
        if (want.isEmpty() || have.isEmpty()) return 0
        val title = when {
            want == have -> 3
            have.contains(want) || want.contains(have) -> 2
            else -> 0
        }
        val artists = wanted.artist.split(',', '&').map { plain(it, keepEdition = true) }.filter { it.isNotEmpty() }
        val by = plain(found.artistLine, keepEdition = true) + " " + plain(found.title, keepEdition = true)
        val artist = if (artists.any { it in by }) 2 else 0
        val length = run {
            val a = wanted.durationMs
            val b = found.durationMs
            if (a == null || b == null) 0
            else when (abs(a - b)) {
                in 0..3_000 -> 2
                in 3_001..10_000 -> 1
                in 10_001..30_000 -> 0
                else -> -2
            }
        }
        if (title == 0) return 0
        // The name alone isn't enough: a thousand songs are called "Home".
        if (artist == 0 && length < 1) return 0
        // The recording itself before its video, and never a live take or a cover that wasn't asked for.
        val kind = if (found.kind == MediaKind.SONG) 3 else 0
        val other = if (Variant.containsMatchIn(found.title.lowercase()) && !Variant.containsMatchIn(wanted.title.lowercase())) -3 else 0
        return (title + artist + length + kind + other).coerceAtLeast(1)
    }

    /** The best answer among [found], or null when none of them is the song. */
    fun best(wanted: WantedSong, found: List<Track>): Track? =
        found.filter { it.available }.map { it to score(wanted, it) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first

    /** What to ask a catalogue for: the name without its edition, and the first artist. */
    fun query(wanted: WantedSong): String {
        val title = wanted.title.replace(Edition, "").replace(Brackets, " ").trim().ifEmpty { wanted.title }
        return "$title ${wanted.artist.substringBefore(',').trim()}".trim()
    }
}

/**
 * Looks a song up in a catalogue by its name: among its songs first (the recording, not its video),
 * then among everything it has when that finds nothing.
 */
class SongSearch(private val source: app.aether.core.model.MusicSource) {
    @Volatile private var songs: app.aether.core.model.SearchFilter? = null

    private suspend fun everything(query: String): app.aether.core.model.SearchResults? =
        (source.search(query) as? app.aether.core.model.Outcome.Ok)?.value

    /** Only songs, when the catalogue has a filter for them; empty when it hasn't. */
    private suspend fun songsOnly(query: String): List<Track> {
        val filter = songs ?: everything(query)?.filters?.let(ImportMatch::songsFilter)?.also { songs = it } ?: return emptyList()
        return (source.search(query, filter) as? app.aether.core.model.Outcome.Ok)?.value?.items?.filterIsInstance<Track>().orEmpty()
    }

    /** The song itself, or null when the catalogue doesn't seem to have it. */
    suspend fun find(song: WantedSong): Track? {
        val query = ImportMatch.query(song)
        return ImportMatch.best(song, songsOnly(query)) ?: ImportMatch.best(song, everything(query)?.items?.filterIsInstance<Track>().orEmpty())
    }

    /** Everything that could stand for [song], the likeliest first; [query] is what to ask instead, if given. */
    suspend fun versions(song: WantedSong, query: String? = null): List<Track> {
        val ask = query?.trim()?.ifEmpty { null } ?: ImportMatch.query(song)
        return (songsOnly(ask) + everything(ask)?.items?.filterIsInstance<Track>().orEmpty())
            .filter { it.available }.distinctBy { it.id }.sortedByDescending { ImportMatch.score(song, it) }
    }
}