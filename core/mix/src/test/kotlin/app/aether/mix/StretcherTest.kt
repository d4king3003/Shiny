package app.aether.mix

import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.assertTrue

/** Sound played faster or slower keeps its pitch, goes at the speed asked, and joins without clicks. */
class StretcherTest {
    private val MixRate = 48_000
    private val rate = MixRate

    private fun tone(hz: Double, seconds: Double) = FloatArray((rate * seconds).toInt() * 2) { val t = (it / 2).toDouble() / rate; (0.5 * sin(2 * PI * hz * t)).toFloat() }

    /** Runs [x] through at [speed], fed and pulled a block at a time as the engine does; answers what came out. */
    private fun run(x: FloatArray, speed: Double): Pair<FloatArray, Int> {
        val s = Stretcher(speed)
        val block = 1024
        val out = ArrayList<Float>()
        var fed = 0
        val buf = FloatArray(block * 2)
        val got = FloatArray(block * 2)
        while (fed + block <= x.size / 2) {
            x.copyInto(buf, 0, fed * 2, (fed + block) * 2)
            s.feed(buf, block); fed += block
            val n = s.pull(got, block)
            for (k in 0 until n * 2) out += got[k]
        }
        return out.toFloatArray() to fed
    }

    /** The tone's pitch, by counting where it crosses zero going up, on the left channel. */
    private fun pitch(x: FloatArray): Double {
        var ups = 0
        for (i in 1 until x.size / 2) if (x[(i - 1) * 2] < 0 && x[i * 2] >= 0) ups++
        return ups * rate.toDouble() / (x.size / 2)
    }

    @Test fun fasterKeepsThePitch() {
        val (y, _) = run(tone(440.0, 4.0), 1.08)
        assertTrue(abs(pitch(y) - 440) < 4, "pitch ${pitch(y)}")
    }

    @Test fun slowerKeepsThePitch() {
        val (y, _) = run(tone(440.0, 4.0), 0.92)
        assertTrue(abs(pitch(y) - 440) < 4, "pitch ${pitch(y)}")
    }

    @Test fun goesAtTheSpeedAsked() {
        // Fed and pulled a block at a time, it gives out a block for each block heard, while taking `speed` blocks in.
        val s = Stretcher(1.1)
        val x = tone(220.0, 6.0)
        val block = 1024
        var fed = 0; var given = 0
        val buf = FloatArray(block * 2); val got = FloatArray(block * 2)
        // Fed only as much as it needs to give out a block each time, as the engine does.
        while (given < rate * 4) {
            while (s.available < block) { x.copyInto(buf, 0, fed * 2, (fed + block) * 2); s.feed(buf, block); fed += block }
            given += s.pull(got, block)
        }
        val ratio = fed.toDouble() / given
        assertTrue(abs(ratio - 1.1) < 0.03, "took $fed for $given: ${"%.3f".format(ratio)}")
    }

    @Test fun noClicks() {
        // A pure tone stays as loud from one 5 ms stretch to the next: no seams.
        val (y, _) = run(tone(330.0, 3.0), 1.06)
        val w = rate / 200
        var worst = 0.0
        var prev = -1.0
        var i = 0
        while ((i + w) * 2 <= y.size) {
            var s = 0.0
            for (k in i until i + w) s += y[k * 2] * y[k * 2]
            val rms = sqrt(s / w)
            if (prev > 0) worst = maxOf(worst, abs(rms - prev) / prev)
            prev = rms
            i += w
        }
        assertTrue(worst < 0.12, "loudness jumps by ${"%.2f".format(worst)}")
    }

    @Test fun theFirstFramesComeOutUntouched() {
        val x = tone(500.0, 1.0)
        val (y, _) = run(x, 1.05)
        for (k in 0 until 1024 * 2) assertTrue(abs(y[k] - x[k]) < 1e-6f, "frame ${k / 2}")
    }
}
