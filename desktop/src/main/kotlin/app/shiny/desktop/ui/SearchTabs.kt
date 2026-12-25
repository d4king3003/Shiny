package app.shiny.desktop.ui

import app.aether.core.model.Album
import app.aether.core.model.Artist
import app.aether.core.model.MediaEntity
import app.aether.core.model.MediaKind
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Playlist
import app.aether.core.model.SearchFilter
import app.aether.core.model.SearchResults
import app.aether.core.model.Track

/*
 * The tabs over a search's answer: all of it, or only songs, videos, albums, artists or playlists. Each is the
 * catalogue's own filter, asked for by itself, so a tab has the whole of its kind and not what the mixed answer spared.
 */
enum class SearchTab(val label: String, private val hints: List<String>) {
    All("Todo", emptyList()),
    Songs("Canciones", listOf("song", "canc")),
    Videos("Videos", listOf("video", "vídeo")),
    Albums("Álbumes", listOf("lbum")),
    Artists("Artistas", listOf("artist")),
    Playlists("Playlists", listOf("playlist", "lista"));

    /** Whether [e] belongs under this tab. */
    fun holds(e: MediaEntity): Boolean = when (this) {
        All -> true
        Songs -> e is Track && e.kind == MediaKind.SONG
        Videos -> e is Track && e.kind != MediaKind.SONG
        Albums -> e is Album
        Artists -> e is Artist
        Playlists -> e is Playlist
    }

    /** The catalogue's filter for this tab among [filters], if it offers one. */
    fun filterIn(filters: List<SearchFilter>): SearchFilter? = filters.firstOrNull { f -> hints.any { f.label.contains(it, ignoreCase = true) } }
}

/** What this tab shows for [asked]: the catalogue's filtered answer, or failing that what the mixed [all] has of its kind. */
suspend fun searchTab(source: MusicSource, asked: String, tab: SearchTab, all: SearchResults): SearchResults {
    val filter = tab.filterIn(all.filters)
    if (filter != null) {
        val answer = (source.search(asked, filter) as? Outcome.Ok)?.value
        if (answer != null) return SearchResults(answer.items.filter { tab.holds(it) }, all.filters, answer.next)
    }
    return SearchResults(all.items.filter { tab.holds(it) }, all.filters, null)
}
