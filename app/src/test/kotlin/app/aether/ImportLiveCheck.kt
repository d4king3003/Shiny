package app.aether

import app.aether.core.model.MediaId
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.aether.sources.youtube.YouTubeSource
import app.aether.sources.youtube.YouTubeStreamResolver
import app.aether.ytmusic.YouTubeMusic
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.test.assertTrue

/**
 * Reads a public Spotify playlist and a YouTube playlist live and matches the songs by name, as an
 * import does. Needs the network, so it runs only when asked: set IMPORT_LIVE=1.
 */
class ImportLiveCheck {
    private val http = OkHttpClient()
    private val source = YouTubeSource(YouTubeMusic(language = { "es" }, region = { "US" }), YouTubeStreamResolver(http, region = { "US" }))

    @Test
    fun `a Spotify playlist's songs are found on YouTube Music`() = runBlocking {
        assumeTrue(System.getenv("IMPORT_LIVE") == "1")
        val link = ImportMatch.link(System.getenv("IMPORT_SPOTIFY") ?: "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M") as ImportLink.Spotify
        val html = http.newCall(Request.Builder().url("https://open.spotify.com/embed/${link.kind}/${link.id}").header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Mobile Safari/537.36").build()).execute().use { it.body!!.string() }
        val (name, songs) = SpotifyPage.read(html)!!
        println("SPOTIFY \"$name\": ${songs.size} songs")
        var found = 0
        val search = SongSearch(source)
        println("FILTERS " + (source.search("creep radiohead") as? Outcome.Ok)?.value?.filters?.joinToString { it.label })
        for (song in songs.take(20)) {
            val best = search.find(song)
            if (best != null) found++
            println((if (best != null) "  ok   " else "  MISS ") + "${song.title} / ${song.artist}  ->  ${best?.let { "${it.title} / ${it.artistLine} [${it.kind}] ${it.id.key}" } ?: "(versions: ${search.versions(song).take(3).joinToString { it.title + " / " + it.artistLine }})"}")
        }
        println("FOUND $found of ${songs.take(20).size}")
        assertTrue(songs.isNotEmpty() && found >= songs.take(20).size * 7 / 10)
    }

    @Test
    fun `a YouTube playlist is read whole`() = runBlocking {
        assumeTrue(System.getenv("IMPORT_LIVE") == "1")
        // Any playlist the catalogue itself lists, unless one was named.
        val listed = (source.search("top hits playlist") as? Outcome.Ok)?.value?.items?.filterIsInstance<app.aether.core.model.Playlist>()?.firstOrNull()
        val link = ImportMatch.link(System.getenv("IMPORT_YOUTUBE") ?: "https://music.youtube.com/playlist?list=${listed!!.id.key}") as ImportLink.YouTube
        println("YOUTUBE LIST ${link.listId}")
        val first = source.playlist(MediaId.of(source.id, link.listId))
        assertTrue(first is Outcome.Ok, "playlist didn't open: $first")
        val tracks = first.value.tracks.toMutableList()
        var next = first.value.next
        while (next != null) {
            val more = source.tracksMore(next) as? Outcome.Ok ?: break
            tracks += more.value.items
            next = more.value.next
        }
        println("YOUTUBE \"${first.value.playlist.title}\": ${tracks.size} songs, first: ${tracks.take(3).joinToString { it.title + " / " + it.artistLine }}")
        assertTrue(tracks.isNotEmpty())
    }
}
