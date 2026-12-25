package app.aether.mix

import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.assertTrue

/** A song's sound through a transition's moves: what's taken away is taken away, and only that. */
class DeckTest {
    private val rate = 48_000

    /** How loud a stereo tone of [hz] is after the deck, set by [set], has shaped it (its last half second). */
    private fun through(hz: Double, set: Deck.() -> Unit): Double {
        val frames = rate
        val x = FloatArray(frames * 2) { val t = (it / 2).toDouble() / rate; (0.5 * sin(2 * PI * hz * t)).toFloat() }
        Deck(rate).apply(set).process(x, frames, 1f, 1f, 0f)
        var s = 0.0
        for (k in frames until frames * 2) s += x[k] * x[k]
        return sqrt(s / frames)
    }

    private val tone = 0.5 / sqrt(2.0)
    private fun none() = FilterMove.None.cutoffs(0f)

    @Test fun bassSwapTakesTheBassAway() {
        val gone = EqMove.BassSwapMiddle.bands(1f).outgoing
        assertTrue(through(60.0) { set(gone, null, null, null) } < tone * 0.05, "60 Hz left after the swap")
        assertTrue(through(2_000.0) { set(gone, null, null, null) } > tone * 0.9, "2 kHz kept through the swap")
    }

    @Test fun beforeTheSwapTheIncomingHasNoBass() {
        val incoming = EqMove.BassSwapMiddle.bands(0f).incoming
        assertTrue(through(60.0) { set(incoming, null, null, null) } < tone * 0.05)
    }

    @Test fun aClosedLowPassDullsTheHighs() {
        val c = FilterMove.LowPassOut.cutoffs(1f)
        assertTrue(through(5_000.0) { set(floatArrayOf(0f, 0f, 0f), c.outLow, c.outHigh, null) } < tone * 0.05)
        assertTrue(through(100.0) { set(floatArrayOf(0f, 0f, 0f), c.outLow, c.outHigh, null) } > tone * 0.8)
    }

    @Test fun untouchedIsUntouched() {
        assertTrue(kotlin.math.abs(through(440.0) { set(floatArrayOf(0f, 0f, 0f), none().outLow, none().outHigh, null) } - tone) < 1e-3)
    }

    @Test fun everyCurveStartsWithTheFirstSongAndEndsWithTheSecond() {
        for (c in VolumeCurve.entries) {
            val (a0, b0) = c.gains(0f); val (a1, b1) = c.gains(1f)
            assertTrue(a0 > 0.99f && b1 > 0.99f && a1 < 0.01f && b0 < 0.01f, "$c: ${c.gains(0f)} → ${c.gains(1f)}")
        }
    }
}
