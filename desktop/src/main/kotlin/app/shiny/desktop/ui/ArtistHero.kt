package app.shiny.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import app.aether.core.model.Album
import app.aether.core.model.ArtistArt
import app.aether.core.model.ArtistPage
import app.aether.core.model.Track
import app.shiny.desktop.FilmPlayer
import coil3.compose.AsyncImage
import org.jetbrains.skia.ColorMatrix
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import kotlin.math.max

/*
 * Apple's art on the desktop, as on the phone (app/.../ui/detail/ArtistHero.kt, AlbumHero.kt, SongFilm.kt):
 * an artist's portrait over the catalogue's picture, their own lettering in place of their name, and the
 * short films of artists, albums and songs. Each comes up over what's beneath only once it's really there.
 */

/** No colour, and the print's contrast about the middle: the films in black and white, as the phone prints them. */
private val FilmMono = org.jetbrains.skia.ColorFilter.makeMatrix(
    ColorMatrix(
        0.2126f * 1.2f, 0.7152f * 1.2f, 0.0722f * 1.2f, 0f, -0.1f,
        0.2126f * 1.2f, 0.7152f * 1.2f, 0.0722f * 1.2f, 0f, -0.1f,
        0.2126f * 1.2f, 0.7152f * 1.2f, 0.0722f * 1.2f, 0f, -0.1f,
        0f, 0f, 0f, 1f, 0f,
    ),
)

/**
 * A short film, looping and silent, filling its box (cropped about its centre), in black and white when
 * [mono]. It never touches the music, decodes nothing while [playing] is false, and is let go with the page.
 * [onFirstFrame] says when there's a picture to show, so it can come up over what was there.
 */
@Composable
fun Film(url: String, playing: Boolean, modifier: Modifier = Modifier, mono: Boolean = true, widest: Int = 1280, focusY: Float = 0.5f, onFirstFrame: () -> Unit = {}) {
    val http = LocalApp.current.http
    val player = remember(url, widest) { FilmPlayer(url, widest, http) }
    DisposableEffect(player) { onDispose { player.release() } }
    player.playing = playing
    val frame by player.frame.collectAsState()
    LaunchedEffect(frame != null) { if (frame != null) onFirstFrame() }
    val paint = remember(mono) { Paint().apply { if (mono) colorFilter = FilmMono } }
    Canvas(modifier.clipToBounds()) {
        val image = frame ?: return@Canvas
        val k = max(size.width / image.width, size.height / image.height)
        val w = size.width / k
        val h = size.height / k
        // Cropped about its centre across, and about [focusY] down: a wide head keeps the band where the subject is.
        val src = Rect.makeXYWH((image.width - w) / 2f, (image.height - h) * focusY, w, h)
        drawIntoCanvas { it.nativeCanvas.drawImageRect(image, src, Rect.makeWH(size.width, size.height), SamplingMode.LINEAR, paint, true) }
    }
}

/** A picture that comes up over what's beneath once it has loaded, never before. */
@Composable
fun RisingPicture(url: String, modifier: Modifier = Modifier, mono: Boolean = false, scale: ContentScale = ContentScale.Crop, tint: Color? = null, alignment: Alignment = Alignment.Center) {
    val up = remember(url) { Animatable(0f) }
    var loaded by androidx.compose.runtime.remember(url) { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(loaded) { if (loaded) up.animateTo(1f, Motion.fluid(0.7f, 1f, 0.002f)) }
    AsyncImage(
        model = pictureModel(url),
        contentDescription = null,
        modifier = modifier.graphicsLayer { alpha = up.value },
        contentScale = scale,
        alignment = alignment,
        colorFilter = tint?.let { ColorFilter.tint(it) } ?: if (mono) ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) }) else null,
        onSuccess = { loaded = true },
    )
}

/** Whether Apple's art may be asked for (Settings), and whether films may be loaded (not on the data saver). */
@Composable
private fun artAllowed(): Pair<Boolean, Boolean> {
    val prefs by LocalApp.current.settings.prefs.collectAsState()
    return prefs.artistArt to (prefs.artistArt && !prefs.dataSaver)
}

/** Whether the page is in sight: not under Now Playing or the words alone. A film out of sight rests. */
@Composable
fun pageInSight(): Boolean {
    val nav = LocalNav.current
    return !nav.nowPlaying && !nav.lyricsOnly && !nav.desk
}

/** Apple's art for the artist of [page]; null until it's known, or when Settings say not to ask. */
@Composable
fun rememberArtistArt(page: ArtistPage): ArtistArt? {
    val app = LocalApp.current
    val (allowed, _) = artAllowed()
    val id = page.artist.id.value
    val art by produceState(app.art.cached(id).takeIf { allowed }, id, allowed) {
        if (!allowed) { value = null; return@produceState }
        val own = page.sections.flatMap { it.items }.filter { it is Album || it is Track }.map { it.title }
        value = runCatching { app.art.find(id, page.artist.name, page.topTracks.map { it.title } + own) }.getOrNull()
    }
    return art
}

/**
 * The head of an artist's page, across the page's width, in black and white: the catalogue's picture, the
 * portrait over it, the film over that, each from the moment it's really there. Their own lettering stands
 * in for their name. With [title], it's the head of a playlist named for them: the playlist's name, and no lettering.
 */
@Composable
fun ArtistBanner(page: ArtistPage, title: String? = null, detail: String? = null) {
    val art = rememberArtistArt(page)
    val (_, films) = artAllowed()
    val film = art?.film?.takeIf { films }
    val logo = art?.logo?.takeIf { title == null }
    val filmUp = remember(film) { Animatable(0f) }
    var framed by remember(film) { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(framed) { if (framed) filmUp.animateTo(1f, Motion.fluid(0.7f, 1f, 0.002f)) }
    Box(Modifier.fillMaxWidth().height(400.dp).clipToBounds()) {
        Picture(page.artist.artwork, 1600, Modifier.fillMaxSize(), shape = RectangleShape, mono = true)
        art?.picture?.url(1600)?.let { RisingPicture(it, Modifier.fillMaxSize(), mono = true, alignment = androidx.compose.ui.BiasAlignment(0f, -0.4f)) }
        if (film != null) Film(film, playing = pageInSight(), modifier = Modifier.fillMaxSize().graphicsLayer { alpha = filmUp.value }, mono = true, focusY = 0.3f) { framed = true }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.45f), 0.4f to Color.Transparent, 1f to Color.Black)))
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.7f), 0.55f to Color.Transparent)))
        Column(Modifier.align(Alignment.BottomStart).padding(start = PageEdge, end = PageEdge, bottom = 22.dp)) {
            val name = title ?: page.artist.name
            if (logo != null) {
                // Their own lettering, in white, where Apple Music has it, at a size worked out from its shape.
                val aspect = art.logoAspect.coerceIn(0.3f, 8f)
                val high = minOf(104f, 540f / aspect)
                RisingPicture(logo, Modifier.size(width = (high * aspect).dp, height = high.dp), scale = ContentScale.Fit, tint = Color.White)
            } else Txt(name, Type.name(name), maxLines = 2)
            val line = if (title != null) detail else page.monthlyAudience
            if (line != null) {
                Spacer(Modifier.height(10.dp))
                Strapline(line, color = Color.White.copy(alpha = 0.78f))
            }
        }
    }
}

/** An album's film, for its page's head; null until it's known, when it has none, or when Settings say not to. */
@Composable
fun rememberAlbumFilm(album: Album): String? {
    val app = LocalApp.current
    val (_, films) = artAllowed()
    val id = album.id.value
    val artist = album.artists.firstOrNull()
    val film by produceState(app.art.cachedAlbum(id)?.film?.takeIf { films }, id, films) {
        if (!films || artist == null) { value = null; return@produceState }
        value = runCatching { app.art.findAlbum(id, album.title, artist.name, artist.id?.value) }.getOrNull()?.film
    }
    return film
}

/** A song's own film (its album's cover, moving), for Now Playing; null when it has none or Settings say not to. */
@Composable
fun rememberSongFilm(track: Track): String? {
    val app = LocalApp.current
    val prefs by app.settings.prefs.collectAsState()
    val wanted = prefs.songVideo && prefs.artistArt && !prefs.dataSaver
    val id = track.id.value
    val film by produceState(app.art.cachedSongFilm(id)?.takeIf { wanted }, id, wanted, track.artistLine) {
        if (!wanted || track.artistLine.isBlank()) { value = null; return@produceState }
        value = runCatching { app.art.findSongFilm(id, track.title, track.artists.first().name, track.album?.title) }.getOrNull()
    }
    return film
}
