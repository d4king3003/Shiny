package app.aether.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BandsTest {
    @Test fun everyLayoutHasItsCount() {
        ManualBands.Counts.forEach { assertEquals(it, ManualBands.centres(it).size) }
    }

    @Test fun flatBandsDontShape() {
        assertFalse(ManualBands().profile().shaping)
    }

    @Test fun aMovedBandShapesAndIsClamped() {
        val b = ManualBands().with(3, 20f)
        assertEquals(12f, b.gains[3], 0f)
        assertTrue(b.profile().shaping)
    }

    @Test fun flatStaysFlatWhenResized() {
        val r = ManualBands().resized(31)
        assertEquals(31, r.gains.size)
        assertTrue(r.gains.all { it == 0f })
    }

    @Test fun aBoostKeepsItsPlaceWhenResized() {
        // +6 at 1 kHz on 10 bands: on 31, the 1 kHz band has it too.
        val b = ManualBands().with(5, 6f).resized(31)
        assertEquals(6f, b.gains[ManualBands.centres(31).indexOf(1_000f)], 0f)
    }

    @Test fun labels() {
        assertEquals("31", ManualBands.label(31f))
        assertEquals("1k", ManualBands.label(1000f))
        assertEquals("2,5k", ManualBands.label(2500f))
    }
}
