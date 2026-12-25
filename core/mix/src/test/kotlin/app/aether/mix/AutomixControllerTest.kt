package app.aether.mix

import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AutomixControllerTest {
    private val step = 50

    /** A song at [bpm], its first downbeat at [first] ms, loud where [loud] says (one entry per bar). */
    private fun song(bpm: Float, loud: List<Boolean>, first: Long = 0): SongAnalysis {
        val barMs = 4 * 60_000.0 / bpm
        val ms = (first + loud.size * barMs).toLong()
        val env = FloatArray((ms / step).toInt()) { i ->
            val bar = ((i * step - first) / barMs).toInt()
            if (i * step >= first && loud.getOrElse(bar) { false }) 1f else 0.25f
        }
        return SongAnalysis(ms, bpm, first, null, null, step, env, env)
    }
    private fun bars(vararg runs: Pair<Int, Boolean>) = runs.flatMap { (n, l) -> List(n) { l } }

    @Test fun equalPowerHoldsTheLoudness() {
        for (i in 0..100) {
            val p = i / 100f
            val power = AutomixController.outGain(p).let { it * it } + AutomixController.inGain(p).let { it * it }
            assertTrue(abs(power - 1f) < 1e-5f, "power at $p is $power")
        }
    }

    @Test fun bassGoesDownInTheFirstHalfAndStays() {
        assertEquals(0f, AutomixController.outBassDb(0f))
        assertEquals(AutomixController.BassCutDb, AutomixController.outBassDb(0.5f))
        assertEquals(AutomixController.BassCutDb, AutomixController.outBassDb(0.9f))
    }

    @Test fun introAndOutroAreFoundOnTheBars() {
        // 120 BPM: a bar is 2 s. Intro 8 bars, body 40, outro 16.
        val s = AutomixController.shape(song(120f, bars(8 to false, 40 to true, 16 to false)))
        assertNotNull(s)
        assertEquals(16_000L, s.introEndMs)
        assertEquals(96_000L, s.outroStartMs)
    }

    @Test fun theCueLandsTheIntroOnTheTransitionsEnd() {
        val out = song(120f, bars(8 to false, 40 to true, 16 to false))
        // The incoming one: first downbeat at 300 ms, a 16-bar intro.
        val into = song(122f, bars(16 to false, 40 to true, 8 to false), first = 300)
        val t = AutomixController.plan(out, into, out.durationMs)
        assertNotNull(t)
        assertTrue(t.automix)
        // Lets go on a downbeat (its outro, or a bar earlier when 16 bars don't fit), less the ramp's correction.
        val ramp = AutomixController.rampMs(t)
        val downbeat = t.outStartMs + ramp * (1 - t.speed) / 2
        assertTrue(abs(downbeat / 2_000.0 - Math.round(downbeat / 2_000.0)) < 0.01, "out ${t.outStartMs} (downbeat $downbeat)")
        val inBar = 4 * 60_000.0 / 122
        // On a downbeat of the incoming song…
        val k = (t.inStartMs - 300) / inBar
        assertTrue(abs(k - Math.round(k)) < 0.01, "cue ${t.inStartMs} not on a bar")
        // …and its intro (16 bars) ends as the transition does.
        assertTrue(abs(t.inStartMs + t.lengthMs * t.inSpeed - (300 + 16 * inBar)) < 5, "intro end ${t.inStartMs + t.lengthMs * t.inSpeed}")
        // Tempi 2% apart: they meet halfway, each song moving the same ratio.
        assertTrue(abs(t.speed / t.inSpeed - 122f / 120f) < 0.001f)
        assertTrue(abs(t.speed * t.inSpeed - 1f) < 0.001f)
    }

    @Test fun theDownbeatsMeetAfterTheRamp() {
        val out = song(118f, bars(8 to false, 40 to true, 16 to false))
        val into = song(124f, bars(16 to false, 40 to true, 8 to false), first = 300)
        val t = AutomixController.plan(out, into, out.durationMs)!!
        val ramp = AutomixController.rampMs(t)
        assertTrue(ramp > 0)
        // Where each song is at a moment w after the ramp: the outgoing one by integrating its speed, the incoming one
        // from its cue at its own speed. Both on a downbeat at the same moments.
        val barA = 4 * 60_000.0 / 118
        val barB = 4 * 60_000.0 / 124
        var posA = t.outStartMs.toDouble()
        val dt = 1.0
        var w = 0.0
        while (w < t.lengthMs) {
            posA += AutomixController.outSpeed(t, w.toLong()) * dt
            w += dt
            if (w > ramp && (w.toLong() % 997L) == 0L) {
                val posB = t.inStartMs + w * t.inSpeed
                val phaseA = (posA / barA) % 1.0
                val phaseB = ((posB - 300) / barB) % 1.0
                val d = abs(phaseA - phaseB).let { minOf(it, 1 - it) } * barA
                assertTrue(d < 15, "at $w ms the downbeats are $d ms apart")
            }
        }
    }

    @Test fun theShelfTakesTheBassDown() {
        val rate = 44_100
        val v = AutomixVoice(rate)
        val frames = rate
        fun level(hz: Double): Double {
            val x = FloatArray(frames * 2) { i -> sin(2 * PI * hz * (i / 2) / rate).toFloat() }
            AutomixVoice(rate).process(x, frames, 1f, 1f, -30f)
            return x.drop(frames).maxOf { abs(it) }.toDouble()
        }
        v.clear()
        assertTrue(level(50.0) < 0.06, "50 Hz should be ~30 dB down")
        assertTrue(level(5_000.0) > 0.9, "5 kHz should pass")
    }
}
