package app.aether.mix

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which keys and tempi mix, as DJs reckon them. */
class MixRulesTest {
    @Test fun sameKey() = assertEquals(0, keyDistance("9A", "9A"))
    @Test fun relativeKey() = assertEquals(1, keyDistance("9A", "9B"))
    @Test fun oneStepRound() { assertEquals(1, keyDistance("9A", "10A")); assertEquals(1, keyDistance("9A", "8A")) }
    @Test fun roundThe12() { assertEquals(1, keyDistance("12B", "1B")); assertEquals(1, keyDistance("1A", "12A")) }
    @Test fun farKeys() { assertNull(keyDistance("9A", "11A")); assertNull(keyDistance("9A", "10B")); assertNull(keyDistance("9A", null)) }

    @Test fun tempiNearby() = assertTrue(tempoDistance(128f, 125f)!! < 0.03f)
    @Test fun halfAndDoubleAreTheSameBeat() { assertTrue(tempoDistance(65f, 130f)!! < 0.001f); assertTrue(tempoDistance(170f, 85f)!! < 0.001f) }
    @Test fun farTempi() = assertTrue(tempoDistance(95f, 128f)!! > TempoReach)
    @Test fun unknownTempo() = assertNull(tempoDistance(null, 120f))
}
