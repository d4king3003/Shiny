package app.shiny.desktop

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.net.URI
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * A short film (Apple's artist and cover films: video only, unencrypted HLS), looping and silent, decoded
 * by FFmpeg on a thread of its own and handed over a picture at a time ([frame]). It never touches the
 * music. Of the copies the playlist offers it takes the richest that's no wider than [widest] (and no taller
 * than twice that), so nothing larger than the screen needs is ever decoded.
 */
class FilmPlayer(
    private val url: String,
    private val widest: Int,
    private val http: OkHttpClient,
    /** For a video served directly (not a playlist), what its server wants to be asked with. */
    private val headers: Map<String, String> = emptyMap(),
    /** Where the music is, in ms, for pictures that belong to it; null to loop on their own. */
    private val follow: (() -> Long)? = null,
) {
    private val _frame = MutableStateFlow<Image?>(null)

    /** The picture to show now; null until the first one is decoded. */
    val frame: StateFlow<Image?> = _frame

    /** Whether it moves; at rest it keeps its picture and decodes nothing. */
    @Volatile var playing = true

    /** Set when the film couldn't be played at all; the page then keeps what it showed before. */
    @Volatile var failed = false
        private set

    /** The copy that was chosen, "1280x720", once known. */
    @Volatile var chosen: String? = null
        private set

    @Volatile private var released = false

    /**
     * The last few pictures handed over, newest last. Each holds a whole frame outside Java's heap (8 MB at 1080p),
     * which Java would free only when its collector happened by, and the wrappers are too small to make it come: at
     * 30 a second that piled up into gigabytes. So a picture is closed once [Kept] newer ones have replaced it, long
     * after the screen stopped drawing it.
     */
    private val shown = ArrayDeque<Image>()

    private fun show(image: Image) {
        _frame.value = image
        shown.addLast(image)
        while (shown.size > Kept) runCatching { shown.removeFirst().close() }
    }

    private val worker = thread(name = "shiny-film", isDaemon = true) { run() }

    fun release() {
        released = true
        worker.interrupt()
    }

    private fun run() {
        var grabber: FFmpegFrameGrabber? = null
        try {
            val address = if (headers.isNotEmpty()) url else copyToPlay() ?: run { failed = true; return }
            grabber = FFmpegFrameGrabber(address).apply {
                setOption("reconnect", "1")
                headers["User-Agent"]?.let { setOption("user_agent", it) }
                setOption("rw_timeout", "15000000")
                pixelFormat = avutil.AV_PIX_FMT_RGBA
                // Only the pictures: the films carry no sound worth decoding.
                audioStream = -1
                start()
            }
            var bytes = ByteArray(0)
            var clockStart = System.nanoTime()
            var firstStamp = -1L
            while (!released) {
                if (!playing) {
                    Thread.sleep(50)
                    clockStart = System.nanoTime()
                    firstStamp = -1L
                    continue
                }
                follow?.let { at ->
                    val target = at() * 1_000
                    val length = grabber.lengthInTime
                    // Far from the music (it was moved, or this has just opened): go to where it is.
                    if ((length <= 0 || target < length - 1_000_000) && kotlin.math.abs(grabber.timestamp - target) > 1_500_000) {
                        grabber.setTimestamp(target)
                        firstStamp = -1L
                        clockStart = System.nanoTime()
                    }
                }
                val picture = grabber.grabImage()
                if (picture == null) {
                    // The end of the loop: back to its start, on the same clock.
                    grabber.setTimestamp(0L)
                    clockStart = System.nanoTime()
                    firstStamp = -1L
                    continue
                }
                val buffer = picture.image?.firstOrNull() as? ByteBuffer ?: continue
                val w = picture.imageWidth
                val h = picture.imageHeight
                val stride = picture.imageStride
                val need = stride * h
                if (bytes.size < need) bytes = ByteArray(need)
                buffer.position(0)
                buffer.get(bytes, 0, minOf(need, buffer.remaining()))
                val image = Image.makeRaster(ImageInfo(w, h, ColorType.RGBA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB), bytes, stride)
                // Shown when its time comes, by the film's own clock.
                if (firstStamp < 0) firstStamp = picture.timestamp
                val due = clockStart + (picture.timestamp - firstStamp) * 1_000
                val wait = (due - System.nanoTime()) / 1_000_000
                if (wait > 0) Thread.sleep(minOf(wait, 200))
                show(image)
            }
        } catch (_: InterruptedException) {
            // Released.
        } catch (_: Throwable) {
            failed = true
        } finally {
            runCatching { grabber?.stop(); grabber?.release() }
            // The page has let go of this player: its pictures are no longer drawn.
            _frame.value = null
            while (shown.isNotEmpty()) runCatching { shown.removeFirst().close() }
        }
    }

    /**
     * The address of the copy to play. A master playlist lists copies of the film at several sizes;
     * the richest that fits is taken. Trick-play copies (I-frame only) are never taken.
     */
    private fun copyToPlay(): String? {
        val text = runCatching {
            http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.string() else null }
        }.getOrNull() ?: return null
        if (!text.contains("#EXT-X-STREAM-INF")) return url
        val lines = text.lines()
        class Copy(val uri: String, val width: Int, val height: Int, val bandwidth: Long)
        val copies = lines.indices.mapNotNull { i ->
            val head = lines[i]
            if (!head.startsWith("#EXT-X-STREAM-INF")) return@mapNotNull null
            val uri = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return@mapNotNull null
            val res = Regex("""RESOLUTION=(\d+)x(\d+)""").find(head)
            val bandwidth = Regex("""(?<!-)BANDWIDTH=(\d+)""").find(head)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            Copy(URI(url).resolve(uri.trim()).toString(), res?.groupValues?.get(1)?.toIntOrNull() ?: 0, res?.groupValues?.get(2)?.toIntOrNull() ?: 0, bandwidth)
        }
        val fitting = copies.filter { it.width in 1..widest && it.height <= widest * 2 }
        val pick = fitting.maxByOrNull { it.bandwidth } ?: copies.minByOrNull { it.width.takeIf { w -> w > 0 } ?: Int.MAX_VALUE } ?: return null
        chosen = "${pick.width}x${pick.height}"
        return pick.uri
    }
}

/** How many of its latest pictures a film keeps open: the one on screen and a few the screen may still be drawing. */
private const val Kept = 4
