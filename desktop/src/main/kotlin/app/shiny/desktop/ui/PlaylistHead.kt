package app.shiny.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.aether.ImportMatch
import app.aether.core.model.Artist
import app.aether.core.model.ArtistPage
import app.aether.core.model.Artwork
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import kotlinx.coroutines.delay
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/*
 * The head of one of the listener's own playlists when it has a picture to stand under its name: the
 * photo the listener chose (in its own colour), or, for a playlist named for an artist, that artist's
 * picture (in black and white, as every artist's is). The same head as an artist's page, with the
 * playlist's name in place of theirs. As on the phone (app/.../ui/library/PlaylistHead.kt).
 */

/** A picture across the page's width, the [title] over its foot and a line about it ([detail]) beneath. */
@Composable
fun PlaylistBanner(artwork: Artwork, mono: Boolean, title: String, detail: String) {
    Box(Modifier.fillMaxWidth().height(400.dp).clipToBounds()) {
        Picture(artwork, 1600, Modifier.fillMaxSize(), shape = RectangleShape, mono = mono)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.4f to Color.Transparent, 1f to Color.Black)))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.55f to Color.Transparent)))
        Column(Modifier.align(Alignment.BottomStart).padding(start = PageEdge, end = PageEdge, bottom = 22.dp)) {
            Txt(title, Type.name(title), maxLines = 2)
            Spacer(Modifier.height(10.dp))
            Strapline(detail, color = Color.White.copy(alpha = 0.78f))
        }
    }
}

/** An answer about who a playlist is named for: their page, or (null) that it names nobody. */
class Named(val page: ArtistPage?)

/**
 * Who the playlist [title] is named for, when its name holds an artist's whole name: looked for first
 * among the artists of its own [tracks], then in the catalogue. Null when the catalogue couldn't be
 * asked (no connection, a busy service): that's no answer, and nothing is to be remembered from it.
 */
suspend fun artistNamed(source: MusicSource, title: String, tracks: List<Track>): Named? {
    val own = tracks.flatMap { it.artists }.filter { it.id != null && ImportMatch.names(title, it.name) }
        .groupingBy { it.id!! }.eachCount().maxByOrNull { it.value }?.key
    val id = own ?: run {
        val found = source.search(title) as? Outcome.Ok ?: return null
        found.value.items.filterIsInstance<Artist>().firstOrNull { ImportMatch.names(title, it.name) }?.id ?: return Named(null)
    }
    val page = source.artist(id) as? Outcome.Ok ?: return null
    return Named(page.value)
}

/** What's been learned this run about who each playlist's name names, by the name as it's compared. */
private val KnownArtists = HashMap<String, ArtistPage?>()

/**
 * The artist the playlist [title] is named for, for its head; null while it's being looked for, when
 * the name names nobody, or with no connection. Known once, it's there at once every time the page
 * opens. A question that got no answer is asked again a few times, and never remembered as "nobody".
 */
@Composable
fun rememberPlaylistArtist(title: String, tracks: List<Track>, wanted: Boolean): ArtistPage? {
    val source = LocalApp.current.source
    val key = ImportMatch.plain(title, keepEdition = true)
    val page by produceState(synchronized(KnownArtists) { KnownArtists[key] }, key, wanted, tracks.isNotEmpty()) {
        if (!wanted || key.isEmpty()) return@produceState
        val known = synchronized(KnownArtists) { if (KnownArtists.containsKey(key)) Named(KnownArtists[key]) else null }
        // "Nobody" learned before the songs were there is asked again once they are: they're the surest place to look.
        if (known != null && (known.page != null || tracks.isEmpty())) { value = known.page; return@produceState }
        var tries = 0
        while (true) {
            val answer = runCatching { artistNamed(source, title, tracks) }.getOrNull()
            if (answer != null) {
                if (answer.page != null || tracks.isNotEmpty()) synchronized(KnownArtists) { KnownArtists[key] = answer.page }
                value = answer.page
                return@produceState
            }
            if (++tries >= 4) return@produceState
            delay(2_500L * tries)
        }
    }
    return page.takeIf { wanted }
}

/** Asks the listener for a picture with the system's own file dialog; null when they chose none. */
fun pickImage(): File? {
    val dialog = FileDialog(null as Frame?, "Elige una foto para la playlist", FileDialog.LOAD)
    // Windows' dialog filters by this pattern; elsewhere the filter below does.
    dialog.file = "*.jpg;*.jpeg;*.png;*.webp;*.bmp;*.gif"
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif") }
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory ?: "", name).takeIf { it.isFile }
}
