package app.aether.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToneTest {
    @Test fun noToneLeavesTheProfileAlone() {
        assertNull(SoundBoost().withBass(null))
    }

    @Test fun trebleAddsAHighShelf() {
        val p = SoundBoost(trebleDb = 6).withBass(null)!!
        val shelf = p.filters.single()
        assertEquals(EqShape.HighShelf, shelf.shape)
        assertEquals(6f, shelf.gainDb, 0f)
        assertTrue(p.shaping)
    }

    @Test fun bassAndTrebleBoth() {
        val b = SoundBoost(bassDb = 3, trebleDb = 9)
        assertEquals(2, b.withBass(null)!!.filters.size)
        assertEquals(9, b.toneDb)
    }

    @Test fun softShareIsWholeUntilSeventyPercentAndHalfAtTheTop() {
        assertEquals(1f, SoundBoost.softShare(0.5f), 1e-4f)
        assertEquals(1f, SoundBoost.softShare(0.7f), 1e-4f)
        assertEquals(0.75f, SoundBoost.softShare(0.85f), 1e-4f)
        assertEquals(0.5f, SoundBoost.softShare(1f), 1e-4f)
    }

    @Test fun easedHalvesEveryGain() {
        val p = SoundBoost(bassDb = 6, trebleDb = 4).withBass(null)!!
        assertEquals(listOf(3f, 2f), eased(p, 0.5f).filters.map { it.gainDb })
    }
}
