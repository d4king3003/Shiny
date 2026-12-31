package app.aether.core.model

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OutputRatesTest {
    private val dac = listOf(44_100, 48_000, 96_000, 192_000)

    @Test fun followsTheSongWhenTheDacTakesIt() = assertEquals(44_100, OutputRates.pick(44_100, dac, OutputSettings()))

    @Test fun keepsToTheSongsFamily() {
        val s = OutputSettings(allowed = setOf(48_000, 88_200, 96_000))
        assertEquals(88_200, OutputRates.pick(44_100, dac + 88_200, s))
    }

    @Test fun nextUpWithoutSync() {
        val s = OutputSettings(allowed = setOf(48_000, 96_000), baseRateSync = false)
        assertEquals(48_000, OutputRates.pick(44_100, dac, s))
    }

    @Test fun fixedIsTheNearestTheDacHas() =
        assertEquals(48_000, OutputRates.pick(44_100, listOf(48_000, 96_000), OutputSettings(rate = OutputRate.Fixed, fixedHz = 44_100)))

    @Test fun aDacThatSaysNothing() = assertNull(OutputRates.pick(44_100, emptyList(), OutputSettings()))

    @Test fun onlyFortyEight() = assertEquals(48_000, OutputRates.pick(44_100, listOf(48_000), OutputSettings()))
}
