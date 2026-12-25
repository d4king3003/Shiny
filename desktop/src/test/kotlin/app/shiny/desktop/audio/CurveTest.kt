package app.shiny.desktop.audio

import app.aether.mix.*

import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Hand-drawn curves: straight between points, starting from the curve they replace, kept as they were drawn. */
class CurveTest {
    private val base = Transition(100_000, 0, 10_000, VolumeCurve.Smooth, EqMove.BassSwapMiddle, FilterMove.LowPassIn)

    @Test fun straightBetweenPoints() {
        val c = listOf(CurvePoint(0f, 1f), CurvePoint(0.5f, 0.2f), CurvePoint(1f, 0f))
        assertEquals(0.6f, c.at(0.25f), 1e-5f)
        assertEquals(0.1f, c.at(0.75f), 1e-5f)
        assertEquals(1f, c.at(-1f)); assertEquals(0f, c.at(2f))
    }

    @Test fun ownCurvesStartAsTheyWere() {
        for (p in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val was = base.gains(p); val now = base.ownVolume().gains(p)
            assertTrue(abs(was.first - now.first) < 1e-4f && abs(was.second - now.second) < 1e-4f, "volume at $p")
            val wasBass = base.bassLevels(p); val nowBass = base.ownBass().bassLevels(p)
            assertTrue(abs(wasBass.first - nowBass.first) < 1e-3f && abs(wasBass.second - nowBass.second) < 1e-3f, "bass at $p")
            val wasOpen = base.openness(p); val nowOpen = base.ownFilter().openness(p)
            assertTrue(abs(wasOpen.second - nowOpen.second) < 0.02f, "filter at $p: $wasOpen vs $nowOpen")
        }
    }

    @Test fun bassAndFilterLevels() {
        assertEquals(0f, bassDb(1f)); assertEquals(-40f, bassDb(0f))
        assertNull(filterHz(1f))
        assertEquals(250f, filterHz(0f)!!, 1f)
    }

    @Test fun aDrawnVolumeIsWhatPlays() {
        val drawn = base.copy(volume = VolumeCurve.Custom, outVolume = listOf(CurvePoint(0f, 1f), CurvePoint(1f, 0f)), inVolume = listOf(CurvePoint(0f, 0f), CurvePoint(0.3f, 1f), CurvePoint(1f, 1f)))
        assertEquals(1f, drawn.gains(0.5f).second, 1e-5f)
        assertEquals(0.5f, drawn.gains(0.5f).first, 1e-5f)
    }

    @Test fun keptAsDrawn() {
        val drawn = base.ownVolume().ownBass().ownFilter().copy(inVolume = listOf(CurvePoint(0f, 0f), CurvePoint(0.4f, 0.9f), CurvePoint(1f, 1f)))
        val back = app.shiny.desktop.transitionOf(app.shiny.desktop.jsonOf(drawn))!!
        assertEquals(drawn.inVolume, back.inVolume)
        assertEquals(drawn.outBass, back.outBass)
        assertEquals(drawn.inFilter, back.inFilter)
        assertEquals(VolumeCurve.Custom, back.volume); assertEquals(EqMove.Custom, back.eq); assertEquals(FilterMove.Custom, back.filter)
    }
}
