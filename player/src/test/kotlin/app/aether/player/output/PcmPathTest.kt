package app.aether.player.output

import androidx.media3.common.C
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PcmPathTest {
    private fun shorts(vararg v: Int): ByteBuffer = ByteBuffer.allocate(v.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putShort(it.toShort()) }; flip() }

    @Test fun sixteenBitsThroughFloatArriveAsTheyWere() {
        val samples = intArrayOf(0, 1, -1, 32767, -32768, 12345, -54, 7)
        val floats = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { samples.forEach { putFloat(it / 32768f) }; flip() }
        val path = PcmPath(C.ENCODING_PCM_FLOAT, 2, 44_100, 44_100, Pack.I16)
        val out = path.process(floats)
        val back = IntArray(samples.size) { out.short.toInt() }
        assertEquals(samples.toList(), back.toList())
        assertFalse(path.altered)
    }

    @Test fun twentyFourBitsArriveAsTheyWere() {
        val v = intArrayOf(8388607, -8388608, 1, -1, 4242424, 0)
        val path = PcmPath(C.ENCODING_PCM_FLOAT, 2, 96_000, 96_000, Pack.I24)
        val floats = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { v.forEach { putFloat(it / 8388608f) }; flip() }
        val out = path.process(floats)
        val back = IntArray(v.size) { (out.get().toInt() and 0xFF) or ((out.get().toInt() and 0xFF) shl 8) or (out.get().toInt() shl 16) }
        assertEquals(v.toList(), back.toList())
    }

    @Test fun monoBecomesStereo() {
        val out = PcmPath(C.ENCODING_PCM_16BIT, 1, 48_000, 48_000, Pack.I16).process(shorts(100, -200))
        assertEquals(listOf(100, 100, -200, -200), List(4) { out.short.toInt() })
    }

    @Test fun resamplingKeepsTheToneAndTheLength() {
        val n = 44_100
        val buf = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) { val x = (0.5 * sin(2 * PI * 1000 * i / 44_100.0)).toFloat(); buf.putFloat(x); buf.putFloat(x) }
        buf.flip()
        val path = PcmPath(C.ENCODING_PCM_FLOAT, 2, 44_100, 48_000, Pack.F32)
        val out = path.process(buf)
        val frames = out.remaining() / 8
        assertTrue(abs(frames - 48_000) < 100, "frames $frames")
        var peak = 0f
        var err = 0.0
        for (k in 0 until frames) {
            val l = out.float; out.float
            if (k > 1000 && k < frames - 1000) {
                peak = maxOf(peak, abs(l))
                // The same tone at the new rate (the filter is centred: no delay).
                val t = k * 44_100.0 / 48_000.0
                err = maxOf(err, abs(l - 0.5 * sin(2 * PI * 1000 * t / 44_100.0)))
            }
        }
        assertTrue(abs(peak - 0.5f) < 0.01f, "peak $peak")
        assertTrue(err < 0.01, "error $err")
    }

    @Test fun everyQualityKeepsTheTone() {
        for (q in app.aether.core.model.ResampleQuality.entries) {
            val n = 22_050
            val buf = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until n) { val x = (0.5 * sin(2 * PI * 1000 * i / 44_100.0)).toFloat(); buf.putFloat(x); buf.putFloat(x) }
            buf.flip()
            val out = PcmPath(C.ENCODING_PCM_FLOAT, 2, 44_100, 48_000, Pack.F32, q).process(buf)
            val frames = out.remaining() / 8
            var err = 0.0
            for (k in 0 until frames) {
                val l = out.float; out.float
                if (k > 1000 && k < frames - 1000) err = maxOf(err, abs(l - 0.5 * sin(2 * PI * 1000 * (k * 44_100.0 / 48_000.0) / 44_100.0)))
            }
            assertTrue(err < 0.02, "$q error $err")
        }
    }

    @Test fun ditherStaysWithinAStepOrTwo() {
        for (d in app.aether.core.model.Dither.entries) {
            val n = 4_000
            val buf = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until n) { val x = (0.3 * sin(2 * PI * 440 * i / 48_000.0)).toFloat(); buf.putFloat(x); buf.putFloat(x) }
            buf.flip()
            val out = PcmPath(C.ENCODING_PCM_FLOAT, 2, 48_000, 48_000, Pack.I16, dither = d).process(buf)
            var worst = 0.0
            for (i in 0 until n) {
                val l = out.short; out.short
                worst = maxOf(worst, abs(l - 0.3 * sin(2 * PI * 440 * i / 48_000.0) * 32768))
            }
            assertTrue(worst <= 4.0, "$d worst $worst")
        }
    }

    @Test fun aFrameCutBetweenBuffersIsJoined() {
        val n = 3_000
        val whole = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) { whole.putFloat((0.4 * sin(i / 7.0)).toFloat()); whole.putFloat((-0.3 * sin(i / 5.0)).toFloat()) }
        whole.flip()
        val expected = PcmPath(C.ENCODING_PCM_FLOAT, 2, 48_000, 48_000, Pack.F32).process(whole.duplicate().order(ByteOrder.LITTLE_ENDIAN))
        val want = ByteArray(expected.remaining()).also { expected.get(it) }
        // The same, in buffers that end in the middle of frames.
        val path = PcmPath(C.ENCODING_PCM_FLOAT, 2, 48_000, 48_000, Pack.F32)
        val got = java.io.ByteArrayOutputStream()
        var at = 0
        for (size in generateSequence(13) { it + 1006 }) {
            if (at >= whole.limit()) break
            val end = minOf(whole.limit(), at + size)
            val part = whole.duplicate().order(ByteOrder.LITTLE_ENDIAN).apply { position(at); limit(end) }.slice().order(ByteOrder.LITTLE_ENDIAN)
            val out = path.process(part)
            assertTrue(!part.hasRemaining(), "all of each buffer is taken")
            got.write(ByteArray(out.remaining()).also { out.get(it) })
            at = end
        }
        assertTrue(want.contentEquals(got.toByteArray()), "joined output differs")
    }
}
