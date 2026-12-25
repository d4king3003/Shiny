package app.aether.mix

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TapeBrakeTest {
    private val rate = 44_100

    private fun tone(frames: Int, hz: Double, from: Int = 0) = FloatArray(frames * 2) { sin(2 * PI * hz * (from + it / 2) / rate).toFloat() }

    private fun crossings(x: FloatArray, frames: Int) = (1 until frames).count { (x[(it - 1) * 2] < 0) != (x[it * 2] < 0) }

    @Test fun atFullSpeedTheSoundIsUntouched() {
        val brake = TapeBrake(rate)
        val x = tone(1024, 440.0)
        val copy = x.copyOf()
        brake.process(x, 1024, 1f, 1f)
        assertTrue(x.contentEquals(copy))
    }

    @Test fun slowedItsPitchFalls() {
        val brake = TapeBrake(rate)
        var from = 0
        var whole = 0
        var out = FloatArray(0)
        // A tone through half a second at half speed: it sounds an octave lower.
        repeat(22) { out = tone(1024, 1000.0, from).also { x -> brake.process(x, 1024, 0.5f, 0.5f); whole += crossings(x, 1024) }; from += 1024 }
        val seconds = 22 * 1024.0 / rate
        val hz = whole / 2.0 / seconds
        assertTrue(hz in 450.0..550.0, "$hz Hz")
    }

    @Test fun neverReadsBeyondWhatCameIn() {
        val brake = TapeBrake(rate)
        repeat(200) { val x = tone(1024, 300.0, it * 1024); brake.process(x, 1024, 1f, 0.02f); assertTrue(x.all { v -> v.isFinite() && kotlin.math.abs(v) <= 1.001f }) }
    }

    @Test fun theBrakeRateFallsToAlmostNothingWhereTheIncomingDrops() {
        val t = Transition(0, 0, 5_000, volume = VolumeCurve.BrakeCut)
        assertEquals(1f, t.brakeRate(0f))
        assertTrue(t.brakeRate(0.7f) < 1f)
        assertTrue(t.brakeRate(0.97f) <= 0.05f)
        val (out, into) = t.gains(1f)
        assertEquals(0f, out, 1e-4f)
        assertEquals(1f, into, 1e-4f)
        assertEquals(0f, t.gains(0.9f).second)
    }

    @Test fun otherTransitionsDoNotBrake() = assertEquals(1f, Transition(0, 0, 5_000).brakeRate(0.9f))
}
