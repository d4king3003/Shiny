package app.aether.player

import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.test.platform.app.InstrumentationRegistry
import app.aether.player.output.SilentOutputs
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import kotlin.math.abs

/** Shiny's whole sound chain after each decoder: what reaches the output. */
class ShinyChainTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun run(file: File, ffmpeg: Boolean, mode: Int = 0): SilentOutputs {
        val outputs = SilentOutputs(context).also { it.mode = mode }
        val thread = HandlerThread("t").apply { start() }
        val handler = Handler(thread.looper)
        val done = CountDownLatch(1)
        lateinit var player: ExoPlayer
        handler.post {
            val shaper = TransitionProcessor(incoming = true)
            val sink = DefaultAudioSink.Builder(context).setEnableFloatOutput(true)
                .setAudioProcessorChain(ShapedChain(arrayOf(ReplayGainProcessor(), EqualiserProcessor(), StereoWidener(), shaper, AudioMeter()), shaper))
                .setAudioOutputProvider(outputs).build()
            val factory = RenderersFactory { h, _, audio, _, _ ->
                FfmpegAudioRenderer.enabled = true
                arrayOf<Renderer>(if (ffmpeg) FfmpegAudioRenderer(h, audio, sink) else MediaCodecAudioRenderer(context, MediaCodecSelector.DEFAULT, h, audio, sink))
            }
            player = ExoPlayer.Builder(context, factory).setLooper(thread.looper).build()
            player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED) done.countDown() }
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { done.countDown() }
            })
            player.prepare(); player.play()
        }
        val until = System.currentTimeMillis() + 120_000
        while (done.count > 0 && System.currentTimeMillis() < until && outputs.bytes.size() < 12_000_000) Thread.sleep(100)
        handler.post { player.release() }
        Thread.sleep(300); thread.quitSafely()
        return outputs
    }

    private fun floats(o: SilentOutputs): FloatArray { val b = ByteBuffer.wrap(synchronized(o.bytes) { o.bytes.toByteArray() }).order(ByteOrder.LITTLE_ENDIAN); return FloatArray(b.remaining() / 4) { b.float } }

    @Test fun chain() {
        val dir = context.getExternalFilesDir(null)!!
        val report = StringBuilder()
        for (f in dir.listFiles()!!.filter { it.extension == "flac" }) {
            val a = run(f, false)
            for (mode in listOf(1, 2)) {
            val b = run(f, true, mode)
            val sa = floats(a); val sb = floats(b)
            val n = minOf(sa.size, sb.size)
            var differing = 0; var worst = 0f; var first = -1
            for (i in 0 until n) { val d = abs(sa[i] - sb[i]); if (d > 0.001f) { differing++; if (first < 0) first = i }; if (d > worst) worst = d }
            fun sizes(o: SilentOutputs) = o.sizes.toList().groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(4)
            report.appendLine("${f.name} mode $mode: android ${sa.size} sizes ${sizes(a)} | ffmpeg ${sb.size} sizes ${sizes(b)} odd ${b.sizes.count { it % 8 != 0 }} | differing $differing of $n, worst $worst, first at ${first / 2}")
            }
        }
        File(dir, "chain.txt").writeText(report.toString())
    }
}
