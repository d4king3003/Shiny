package androidx.media3.decoder.ffmpeg

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Decodes the same file with FFmpeg and with Android's decoder, and compares what each hands the sink. */
class DecoderCompareTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private class Capture(sink: AudioSink) : ForwardingAudioSink(sink) {
        val bytes = ByteArrayOutputStream()
        var encoding = C.ENCODING_INVALID
        var channels = 0
        var lastPts = C.TIME_UNSET
        var frames = 0L
        var rate = 0
        var gaps = 0
        override fun configure(config: AudioSink.AudioSinkConfig) {
            encoding = config.format.pcmEncoding; channels = config.format.channelCount; rate = config.format.sampleRate
            super.configure(config)
        }
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            val start = buffer.position()
            val fresh = presentationTimeUs != lastPts
            val done = super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            val used = buffer.position() - start
            if (fresh && rate > 0 && channels > 0) {
                // Each new buffer should start where the frames so far end.
                val expect = frames * 1_000_000L / rate
                if (frames > 0 && abs(presentationTimeUs - firstPts - expect) > 5_000) { gaps++; if (gaps < 6) Log.i("ShinyTest", "gap at frame $frames: pts ${presentationTimeUs - firstPts} expected $expect, buffer ${buffer.remaining()} bytes") }
                sizes.add(buffer.limit() - start)
                if (firstPts == C.TIME_UNSET) firstPts = presentationTimeUs
                lastPts = presentationTimeUs
            }
            if (used > 0 && bytes.size() < 12_000_000) {
                val copy = ByteArray(used); val d = buffer.duplicate(); d.position(start); d.get(copy); bytes.write(copy)
                frames += used / (channels * when (encoding) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; else -> 4 })
            }
            return done
        }
        var firstPts = C.TIME_UNSET
        val sizes = ArrayList<Int>()
    }

    private fun bytesPer(e: Int) = when (e) { C.ENCODING_PCM_16BIT -> 2; C.ENCODING_PCM_24BIT -> 3; else -> 4 }

    private fun samples(c: Capture): FloatArray {
        val b = ByteBuffer.wrap(c.bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN)
        return when (c.encoding) {
            C.ENCODING_PCM_16BIT -> FloatArray(b.remaining() / 2) { b.short / 32768f }
            C.ENCODING_PCM_FLOAT -> FloatArray(b.remaining() / 4) { b.float }
            C.ENCODING_PCM_32BIT -> FloatArray(b.remaining() / 4) { b.int / 2147483648f }
            else -> FloatArray(b.remaining() / 3) { val x = (b.get().toInt() and 0xff) or ((b.get().toInt() and 0xff) shl 8) or (b.get().toInt() shl 16); x / 8388608f }
        }
    }

    private fun decode(file: File, ffmpeg: Boolean): Capture {
        val thread = HandlerThread("t").apply { start() }
        val handler = Handler(thread.looper)
        var cap: Capture? = null
        val done = CountDownLatch(1)
        lateinit var player: ExoPlayer
        handler.post {
            val factory = RenderersFactory { h, _, audio, _, _ ->
                val sink = Capture(DefaultAudioSink.Builder(context).setEnableFloatOutput(true).setAudioOutputProvider(app.aether.player.output.SilentOutputs(context)).build()).also { cap = it }
                arrayOf<Renderer>(
                    if (ffmpeg) FfmpegAudioRenderer(h, audio, sink)
                    else MediaCodecAudioRenderer(context, MediaCodecSelector.DEFAULT, h, audio, sink),
                )
            }
            player = ExoPlayer.Builder(context, factory).setLooper(thread.looper).build()
            player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            player.volume = 0f
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED) done.countDown() }
                override fun onEvents(p: Player, events: Player.Events) {}
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { Log.e("ShinyTest", "error", error); done.countDown() }
            })
            player.prepare(); player.play()
        }
        // Enough to compare: about 15 s of the song (or its end).
        val until = System.currentTimeMillis() + 120_000
        while (done.count > 0 && System.currentTimeMillis() < until && (cap?.bytes?.size() ?: 0) < 12_000_000) Thread.sleep(100)
        handler.post { player.release() }
        Thread.sleep(300)
        thread.quitSafely()
        return cap!!
    }

    @Test fun ffmpegMatchesAndroid() {
        FfmpegAudioRenderer.enabled = true
        assertTrue("FFmpeg not loaded", FfmpegLibrary.isAvailable())
        val dir = context.getExternalFilesDir(null)!!
        val files = dir.listFiles()!!.filter { it.isFile && it.extension in setOf("flac") }.sortedBy { it.name }
        assertTrue("no test files in $dir", files.isNotEmpty())
        val report = StringBuilder()
        var bad = false
        for (f in files) {
            val a = decode(f, ffmpeg = false)
            val b = decode(f, ffmpeg = true)
            val sa = samples(a); val sb = samples(b)
            val ch = maxOf(1, b.channels)
            // The two may start a few frames apart (an MP3's decoder delay): the best lag first.
            var lag = 0; var best = Double.MAX_VALUE
            val probe = minOf(sa.size, sb.size) / ch / 2
            for (l in -3000..3000) {
                var e = 0.0; var k = 0
                var i = probe / 2; while (i < probe / 2 + 4_000 && i < probe) { val j = i + l; if (j in 0 until probe) { e += abs(sa[i * ch] - sb[j * ch]); k++ }; i++ }
                if (k > 0 && e / k < best) { best = e / k; lag = l }
            }
            var worst = 0f; var worstAt = -1; var differing = 0; var n = 0
            for (i in 0 until minOf(sa.size, sb.size)) {
                val j = i + lag * ch
                if (j !in sb.indices) continue
                n++
                val d = abs(sa[i] - sb[j]); if (d > 0.01f) differing++; if (d > worst) { worst = d; worstAt = i }
            }
            // Dropouts: stretches of silence in one that the other doesn't have.
            fun silences(x: FloatArray): Int { var runs = 0; var run = 0; for (i in 0 until x.size / ch) { if (abs(x[i * ch]) < 1e-6f) run++ else { if (run in 64..100_000) runs++; run = 0 } }; return runs }
            val line = "${f.name}: android ${a.encoding}/${a.rate}/${a.channels} ${sa.size} gaps ${a.gaps} | ffmpeg ${b.encoding}/${b.rate}/${b.channels} ${sb.size} gaps ${b.gaps} | lag $lag, worst $worst at ${worstAt / ch} frames, differing $differing of $n, silences android ${silences(sa)} ffmpeg ${silences(sb)}"
            Log.i("ShinyTest", line); report.appendLine(line)
            run {
                val block = 4410
                val blocks = (minOf(sa.size, sb.size) / ch) / block
                val bad = ArrayList<String>()
                var badCount = 0
                for (k in 0 until blocks) {
                    var m = 0f; var e = 0f
                    for (f in k * block until (k + 1) * block) { val j = f + lag; if (j < 0 || j * ch >= sb.size) continue; m = maxOf(m, abs(sa[f * ch] - sb[j * ch])); e = maxOf(e, abs(sa[f * ch])) }
                    if (m > 0.05f) { badCount++; if (bad.size < 12) bad.add("${k / 10.0}s:${"%.2f".format(m)}/${"%.2f".format(e)}") }
                }
                report.appendLine("  blocks bad $badCount of $blocks: $bad")
            }
            report.appendLine("  buffers android ${a.sizes.take(8)} max ${a.sizes.maxOrNull()} … ffmpeg ${b.sizes.take(8)} max ${b.sizes.maxOrNull()} sizes ${b.sizes.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5)}")
            if (differing > n / 1000 || abs(sa.size - sb.size) > sa.size / 100 || b.gaps > 0) bad = true
        }
        File(dir, "report.txt").writeText(report.toString())
        assertTrue(report.toString(), !bad)
    }
}
