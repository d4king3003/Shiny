package app.shiny.desktop.audio

import app.aether.core.model.Stream
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameGrabber
import java.nio.FloatBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Some of a song's sound: interleaved stereo floats, from [atMs] into the song, after the seek numbered [generation]. */
internal class Chunk(val samples: FloatArray, val atMs: Long, val generation: Int)

/**
 * One song being decoded, on a thread of its own, a few seconds ahead of what's heard. FFmpeg opens the
 * address and turns whatever it holds (Opus, AAC, FLAC) into float stereo at [MixRate]; the engine's
 * thread takes it from here at its own pace. A slow connection makes this thread wait, never the sound.
 *
 * [token] is whatever the engine was told the song is (the player's song), handed back when it plays.
 */
internal class Decoder(private val stream: Stream, val token: Any?) {
    private val queue = LinkedBlockingQueue<Chunk>(Ahead)

    @Volatile var opened = false
        private set
    @Volatile var durationMs = 0L
        private set
    /** The whole song has been decoded and queued. */
    @Volatile var finished = false
        private set
    @Volatile var error: Throwable? = null
        private set
    @Volatile private var cancelled = false
    @Volatile private var seekTo = -1L
    @Volatile private var seekGeneration = 0

    // What the engine's thread is in the middle of reading. Only that thread touches these.
    private var chunk: Chunk? = null
    private var at = 0

    /** Where in the song the next sample to be read is, in milliseconds. Engine thread only. */
    var positionMs = 0L
        private set

    private val worker = thread(name = "shiny-decoder", isDaemon = true) { run() }

    fun cancel() {
        cancelled = true
        worker.interrupt()
    }

    /** Asks for [ms] into the song; what was decoded before it is let go. Engine thread only. */
    fun seek(ms: Long) {
        seekGeneration++
        seekTo = ms.coerceAtLeast(0)
        trimTo = seekTo
        chunk = null
        positionMs = seekTo
        queue.clear()
    }

    /** Where the latest seek asked to be: sound decoded from before it (FFmpeg lands a little early) is skipped. */
    private var trimTo = -1L

    /** Whether there's sound waiting to be read. */
    val hasSound: Boolean get() = chunk != null || queue.isNotEmpty()

    /** All of the song has been read. */
    val ended: Boolean get() = finished && chunk == null && queue.isEmpty()

    /**
     * Reads up to [frames] stereo frames into [into] from [offset] (in samples), waiting up to [waitMs]
     * for sound that hasn't been decoded yet. Answers how many frames it read.
     */
    fun read(into: FloatArray, offset: Int, frames: Int, waitMs: Long): Int {
        var done = 0
        val until = System.nanoTime() + waitMs * 1_000_000
        while (done < frames) {
            val c = chunk ?: run {
                val left = (until - System.nanoTime()) / 1_000_000
                val next = if (left > 0) queue.poll(minOf(left, 10L), TimeUnit.MILLISECONDS) else queue.poll()
                when {
                    next == null -> if (finished && queue.isEmpty() || left <= 0) return done else null
                    // Sound from before the latest seek is left behind.
                    next.generation != seekGeneration -> null
                    else -> next.also {
                        chunk = it
                        at = 0
                        positionMs = it.atMs
                        // The first sound after a seek: from the sample asked for, not the frame before it.
                        if (trimTo >= 0) {
                            val skip = ((trimTo - it.atMs) * MixRate / 1000).toInt().coerceIn(0, it.samples.size / MixChannels)
                            at = skip * MixChannels
                            positionMs = it.atMs + skip * 1000L / MixRate
                            if (at >= it.samples.size) chunk = null else trimTo = -1
                        }
                    }
                }
            } ?: continue
            val take = minOf((c.samples.size - at) / MixChannels, frames - done)
            c.samples.copyInto(into, offset + done * MixChannels, at, at + take * MixChannels)
            at += take * MixChannels
            done += take
            positionMs = c.atMs + (at / MixChannels) * 1000L / MixRate
            if (at >= c.samples.size) chunk = null
        }
        return done
    }

    private fun run() {
        var grabber: FFmpegFrameGrabber? = null
        try {
            grabber = FFmpegFrameGrabber(stream.url).apply {
                stream.headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.let { setOption("user_agent", it.value) }
                val others = stream.headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
                if (others.isNotEmpty()) setOption("headers", others.entries.joinToString("") { "${it.key}: ${it.value}\r\n" })
                // A dropped connection is picked up where it left off, as a phone's player would.
                setOption("reconnect", "1")
                setOption("reconnect_streamed", "1")
                setOption("reconnect_delay_max", "4")
                setOption("rw_timeout", "15000000")
                // Float stereo at the mixing rate, whatever the song is: FFmpeg converts as it decodes.
                sampleFormat = avutil.AV_SAMPLE_FMT_FLT
                sampleRate = MixRate
                audioChannels = MixChannels
                start()
            }
            durationMs = (grabber.lengthInTime / 1000).coerceAtLeast(0)
            opened = true
            var generation = seekGeneration
            while (!cancelled) {
                val wanted = seekTo
                if (wanted >= 0) {
                    seekTo = -1
                    generation = seekGeneration
                    queue.clear()
                    grabber.setAudioTimestamp(wanted * 1000)
                }
                val frame = grabber.grabSamples() ?: break
                val buffer = frame.samples?.firstOrNull() as? FloatBuffer ?: continue
                val samples = FloatArray(buffer.remaining()).also { buffer.get(it) }
                if (samples.isEmpty()) continue
                val piece = Chunk(samples, frame.timestamp / 1000, generation)
                // Waits while enough is decoded ahead; a seek or a cancel stops the waiting.
                while (!cancelled && seekTo < 0 && !queue.offer(piece, 50, TimeUnit.MILLISECONDS)) Unit
            }
            finished = true
        } catch (_: InterruptedException) {
            // Cancelled: another song was asked for. It's over, so nothing waits on it for sound that won't come.
            finished = true
        } catch (e: Throwable) {
            if (!cancelled) error = e
            finished = true
        } finally {
            runCatching { grabber?.stop(); grabber?.release() }
        }
    }

    private companion object {
        /** Pieces decoded ahead of what's heard: a few seconds of Opus, enough to ride out a slow moment. */
        const val Ahead = 250
    }
}
