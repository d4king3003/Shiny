package app.shiny.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import app.aether.core.model.MediaKind
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.aether.core.model.VideoStream
import app.shiny.desktop.FilmPlayer
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

/*
 * Desktop mode's wallpaper videos: the song's own on YouTube first, then others by the same artist.
 */

private val Track.moves get() = kind == MediaKind.MUSIC_VIDEO || kind == MediaKind.VIDEO

/** Up to six HD videos for [track]; empty until they're found, or when there are none. */
@Composable
internal fun rememberDeskClips(track: Track?): List<Track> {
    val source = LocalApp.current.source
    val clips by produceState(emptyList<Track>(), track?.id) {
        value = emptyList()
        if (track == null) return@produceState
        val artist = track.artists.firstOrNull()?.name.orEmpty()
        suspend fun videos(words: String): List<Track> = runCatching {
            val all = (source.search(words) as? Outcome.Ok)?.value ?: return emptyList()
            val only = all.filters.firstOrNull { "ideo" in it.label || "ídeo" in it.label }
            val found = if (only == null) all else (source.search(words, only) as? Outcome.Ok)?.value ?: all
            found.items.filterIsInstance<Track>().filter { it.moves }
        }.getOrDefault(emptyList())
        // Official videoclips before uploads, which are often one still picture.
        val official = compareBy<Track>({ it.kind != MediaKind.MUSIC_VIDEO }, { artist.isNotBlank() && !it.artistLine.contains(artist, true) })
        val own = listOfNotNull(track.takeIf { it.kind == MediaKind.MUSIC_VIDEO }) + (videos("$artist ${track.title} official video").filter { it.title.contains(track.title.substringBefore(" ("), true) } + listOfNotNull(track.takeIf { it.moves })).sortedWith(official).take(3)
        val sharp = mutableListOf<Track>()
        // In order, each shown as soon as it's known to be sharp enough. The answers are kept, so playing one asks nothing again.
        suspend fun take(found: List<Track>) {
            for (clip in found) {
                if (sharp.size >= 6) return
                if (sharp.any { it.id == clip.id }) continue
                val got = (runCatching { source.video(clip.id, 1080) }.getOrNull() as? Outcome.Ok)?.value ?: continue
                // By width too: a wide film at 720p is fewer than 720 lines tall.
                if (got.width < 1280 && got.height < 720) continue
                sharp += clip
                value = sharp.toList()
            }
        }
        take(own)
        val more = videos(artist).filter { artist.isBlank() || it.artistLine.contains(artist, true) || it.title.contains(artist, true) }
        take(more.sortedWith(official).take(10))
    }
    return clips
}

/** [clip]'s pictures filling the box. When it's the song that's playing, it keeps the song's place. */
@Composable
internal fun DeskFilm(clip: Track, song: Track, playing: Boolean, modifier: Modifier, follow: Boolean = true, onFirstFrame: () -> Unit) {
    val app = LocalApp.current
    val stream by produceState<VideoStream?>(null, clip.id) {
        value = null
        value = (runCatching { app.source.video(clip.id, 1080) }.getOrNull() as? Outcome.Ok)?.value
    }
    val found = stream ?: return
    val player = remember(found.url) {
        FilmPlayer(found.url, 1920, app.http, found.headers, if (follow && clip.id == song.id) ({ app.player.engine.sound.value.positionMs }) else null)
    }
    DisposableEffect(player) { onDispose { player.release() } }
    player.playing = playing
    val frame by player.frame.collectAsState()
    LaunchedEffect(frame != null) { if (frame != null) onFirstFrame() }
    val paint = remember { Paint() }
    Canvas(modifier.clipToBounds()) {
        val image = frame ?: return@Canvas
        val k = maxOf(size.width / image.width, size.height / image.height)
        val w = size.width / k
        val h = size.height / k
        val src = Rect.makeXYWH((image.width - w) / 2f, (image.height - h) / 2f, w, h)
        drawIntoCanvas { it.nativeCanvas.drawImageRect(image, src, Rect.makeWH(size.width, size.height), SamplingMode.LINEAR, paint, true) }
    }
}
