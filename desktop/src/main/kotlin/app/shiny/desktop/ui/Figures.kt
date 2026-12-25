package app.shiny.desktop.ui

import app.aether.core.model.Artist
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import java.awt.image.BufferedImage

/*
 * What stands at the right of every page's head, in dots. The listener's own artists when their pictures are known
 * (the ones they hear the most, first); the statues the app brings otherwise.
 */

/** A figure to print: one of the bundled [Statues], or an artist's picture at [url]. */
class Portrait(val key: String, val url: String? = null, val stretch: Boolean = false, val artist: String? = null)

/** The listener's artists with a picture of their own, then nothing else: below three the statues are better company. */
fun figuresOf(artists: List<Artist>): List<Portrait> {
    val own = artists.filter { it.name.isNotBlank() }.map { Portrait("artist:" + it.id.value, it.artwork.url(1200), stretch = true, artist = it.name) }.distinctBy { it.key }.take(10)
    return if (own.size >= 3) own else Statues.map { Portrait(it) }
}

/** The picture of [figure], or null if it can't be had. Artists' pictures come over the network, once. */
suspend fun figureImage(figure: Portrait, source: app.aether.core.model.MusicSource): BufferedImage? {
    if (figure.artist == null && figure.url == null) return statueImage(figure.key)
    // The artist's page has a wide banner, often a logo; their search card has the portrait, which is asked for large.
    val url = (figure.artist?.let { avatars.getOrPut(it) { avatarOf(source, it) } } ?: figure.url) ?: return null
    return runCatching {
        val context = PlatformContext.INSTANCE
        val result = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(pictureModel(url)).build())
        val bitmap = (result as? SuccessResult)?.image?.toBitmap() ?: return@runCatching null
        val png = org.jetbrains.skia.Image.makeFromBitmap(bitmap).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes ?: return@runCatching null
        javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(png))
    }.getOrNull()
}

private val avatars = java.util.concurrent.ConcurrentHashMap<String, String>()

private suspend fun avatarOf(source: app.aether.core.model.MusicSource, name: String): String? = runCatching {
    val found = (source.search(name) as? app.aether.core.model.Outcome.Ok)?.value ?: return null
    val artist = found.items.filterIsInstance<Artist>().firstOrNull { it.name.equals(name, true) } ?: return null
    val url = artist.artwork.url(544) ?: return null
    // The picture's address carries its size; a larger square is asked for.
    url.replace(Regex("=[wsh][0-9]+.*$"), "=w1200-h1200-p-l90-rj")
}.getOrNull()
