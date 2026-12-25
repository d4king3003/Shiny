package app.aether.ui.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.aether.ImportMatch
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.designsystem.theme.separate
import app.aether.core.model.Artist
import app.aether.core.model.ArtistPage
import app.aether.core.model.Artwork
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.aether.ui.common.LocalContainer
import app.aether.ui.detail.HeroAspect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A playlist's head when it has a picture or a film to stand under its name: that, then the page's keys. */
@Composable
fun HeroHead(hero: @Composable () -> Unit, actions: @Composable () -> Unit) {
    Column(Modifier.separate().fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        hero()
        Spacer(Modifier.height(18.dp))
        actions()
        Spacer(Modifier.height(34.dp))
    }
}

/** The listener's own photo at the head of a playlist, in its own colour, the playlist's name over it. */
@Composable
fun PhotoHero(uri: String, title: String, detail: String?) {
    Box(Modifier.fillMaxWidth().aspectRatio(HeroAspect).clipToBounds()) {
        TreatedArtwork(Artwork.single(uri), ArtTreatment.Original, Modifier.fillMaxSize(), sizeHintPx = 1400)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.5f), 0.35f to Color.Transparent, 1f to app.aether.core.designsystem.art.pageGround)))
        Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            app.aether.core.designsystem.component.FitLine(title, Type.name(title).let { it.copy(fontSize = it.fontSize * 0.62f, lineHeight = it.lineHeight * 0.62f) }, Modifier.fillMaxWidth().padding(horizontal = Space.edge))
            if (detail != null) {
                Spacer(Modifier.height(12.dp))
                Strapline(detail, color = Color.White.copy(alpha = 0.78f))
            }
        }
    }
}

/** What's been learned this run about who each playlist's name names: a page, or that it names nobody. */
private val KnownArtists = HashMap<String, ArtistPage?>()

/**
 * The artist a playlist is named for, when its name holds one: looked for first among the artists
 * of its own songs, then in the catalogue. Null while it's being looked for, when the name names
 * nobody, and with no connection.
 */
@Composable
fun rememberPlaylistArtist(title: String?, tracks: List<Track>, wanted: Boolean): ArtistPage? {
    val source = LocalContainer.current.sources.primary
    val key = title?.let { ImportMatch.plain(it, keepEdition = true) }.orEmpty()
    // Asked again once the songs are there: they're the surest place to find who it's named for.
    val page by produceState<ArtistPage?>(null, key, wanted, tracks.isNotEmpty()) {
        if (!wanted || title == null || key.isEmpty()) return@produceState
        // What's known already is shown at once, every time the page is opened: the page's name
        // arrives a moment after the page does, so there was nothing to show when this began.
        val known = synchronized(KnownArtists) { if (KnownArtists.containsKey(key)) Named(KnownArtists[key]) else null }
        if (known != null && (known.page != null || tracks.isEmpty())) {
            value = known.page
            return@produceState
        }
        // A question that got no answer (no connection, a busy service, the phone busy keeping
        // songs) is no answer: what's shown stays, nothing is remembered, and it's asked again.
        var tries = 0
        while (true) {
            val answer = runCatching { artistNamed(source, title, tracks) }.getOrNull()
            if (answer != null) {
                // Nobody found is only remembered once the songs have had their say.
                if (answer.page != null || tracks.isNotEmpty()) synchronized(KnownArtists) { KnownArtists[key] = answer.page }
                value = answer.page
                return@produceState
            }
            if (++tries >= 4) return@produceState
            kotlinx.coroutines.delay(2_500L * tries)
        }
    }
    // Known from before, it's there from the first frame the name is.
    return (page ?: synchronized(KnownArtists) { KnownArtists[key] }).takeIf { wanted }
}

/** An answer about who a playlist is named for: their page, or (null) that it names nobody. */
private class Named(val page: ArtistPage?)

/** Null when the catalogue couldn't be asked; otherwise the answer, which may be that it names nobody. */
private suspend fun artistNamed(source: MusicSource, title: String, tracks: List<Track>): Named? {
    val own = tracks.flatMap { it.artists }.filter { it.id != null && ImportMatch.names(title, it.name) }
        .groupingBy { it.id!! }.eachCount().maxByOrNull { it.value }?.key
    val id = own ?: run {
        val found = source.search(title) as? Outcome.Ok ?: return null
        found.value.items.filterIsInstance<Artist>().firstOrNull { ImportMatch.names(title, it.name) }?.id ?: return Named(null)
    }
    val page = source.artist(id) as? Outcome.Ok ?: return null
    return Named(page.value)
}

private fun photoFolder(context: Context) = File(context.filesDir, "playlist_art")

/**
 * Keeps a copy of the photo the listener chose, no larger than a screen needs, in the app's own
 * files. Answers the address to show it by, or null when it couldn't be read.
 */
suspend fun savePlaylistPhoto(context: Context, playlistId: Long, picked: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, picked)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            var sample = 1
            while (longest / (sample * 2) >= 1600) sample *= 2
            decoder.setTargetSampleSize(sample)
        }
        val folder = photoFolder(context).apply { mkdirs() }
        // A new name each time, so the picture that was shown before isn't mistaken for this one.
        folder.listFiles { f -> f.name.startsWith("$playlistId-") }?.forEach { it.delete() }
        val file = File(folder, "$playlistId-${System.currentTimeMillis()}.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        Uri.fromFile(file).toString()
    }.getOrNull()
}

/** Lets go of a playlist's photo: when it's taken off, and when the playlist goes. */
fun deletePlaylistPhoto(context: Context, playlistId: Long) {
    runCatching { photoFolder(context).listFiles { f -> f.name.startsWith("$playlistId-") }?.forEach { it.delete() } }
}
