package app.aether.mix

import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The tempo and key of sound made to measure: a kick drum on every beat over a held chord. */
class AnalysisTest {
    private val rate = Analyzer.Rate

    /** [seconds] of a chord of [notes] (Hz) with a kick every beat at [bpm]. */
    private fun song(bpm: Double, notes: List<Double>, seconds: Int = 40, kickOffsetMs: Int = 120): FloatArray {
        val n = rate * seconds
        val beat = 60.0 / bpm
        return FloatArray(n) { i ->
            val t = i.toDouble() / rate
            var x = notes.sumOf { f -> 0.12 * sin(2 * PI * f * t) + 0.04 * sin(4 * PI * f * t) }
            val since = ((t - kickOffsetMs / 1000.0) % beat + beat) % beat
            x += 0.8 * exp(-since * 18) * sin(2 * PI * 60 * since)
            x.toFloat()
        }
    }

    private val cMajor = listOf(130.81, 164.81, 196.0, 261.63)
    private val aMinor = listOf(110.0, 130.81, 164.81, 220.0)

    @Test fun tempoOf100() {
        val a = Analyzer.measure(song(100.0, cMajor))
        assertNotNull(a.bpm)
        assertTrue(abs(a.bpm!! - 100f) < 1.5f, "bpm ${a.bpm}")
    }

    @Test fun tempoOf128() {
        val a = Analyzer.measure(song(128.0, cMajor))
        assertTrue(abs(a.bpm!! - 128f) < 1.5f, "bpm ${a.bpm}")
    }

    @Test fun beatsFallOnTheKicks() {
        val a = Analyzer.measure(song(100.0, cMajor, kickOffsetMs = 300))
        val period = 600.0
        val off = ((a.beatMs!! - 300) % period + period) % period
        assertTrue(off < 60 || off > period - 60, "beat at ${a.beatMs}")
    }

    @Test fun cMajorIs8B() = assertEquals("8B", Analyzer.measure(song(100.0, cMajor)).camelot)

    @Test fun aMinorIs8A() = assertEquals("8A", Analyzer.measure(song(100.0, aMinor)).camelot)

    @Test fun camelotWheel() {
        assertEquals("8B", Analyzer.camelot(0, true))   // C
        assertEquals("9B", Analyzer.camelot(7, true))   // G
        assertEquals("12B", Analyzer.camelot(4, true))  // E
        assertEquals("8A", Analyzer.camelot(9, false))  // Am
        assertEquals("5A", Analyzer.camelot(0, false))  // Cm
    }

    @Test fun silenceHasNoTempoOrKey() {
        val a = Analyzer.measure(FloatArray(rate * 30))
        assertEquals(null, a.bpm); assertEquals(null, a.camelot)
    }
}
