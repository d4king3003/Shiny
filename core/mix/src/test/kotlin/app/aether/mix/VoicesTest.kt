package app.aether.mix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoicesTest {
    private val t = Transition(0, 0, 10_000, voices = true)

    @Test fun theOutgoingMiddleGoesFirst() {
        assertEquals(0f, t.bands(0f).outgoing[1])
        assertEquals(-VoiceDipDb, t.bands(0.45f).outgoing[1])
        // While the incoming one's is still held back.
        assertEquals(-VoiceDipDb, t.bands(0.4f).incoming[1])
    }

    @Test fun theIncomingMiddleOpensOnceTheOutgoingOneIsOutOfTheWay() {
        assertTrue(t.bands(0.6f).incoming[1] > -VoiceDipDb)
        assertEquals(0f, t.bands(0.8f).incoming[1])
        assertEquals(0f, t.bands(1f).incoming[1])
    }

    @Test fun neverBothVoicesFullAtOnce() {
        for (i in 0..100) {
            val (out, into) = t.voiceDips(i / 100f)
            assertTrue(out < -1f || into < -1f || i / 100f < 0.1f || i / 100f > 0.75f, "at $i %: $out, $into")
        }
    }

    @Test fun offIsLeftAlone() {
        val plain = t.copy(voices = false)
        assertEquals(0f, plain.bands(0.5f).outgoing[1])
        assertEquals(0f, plain.bands(0.5f).incoming[1])
    }

    @Test fun theReadyMadeOverlapsHaveItAndTheCutsDoNot() {
        assertTrue(TransitionStyle.Auto.voices && TransitionStyle.Shiny.voices && TransitionStyle.Crescendo.voices)
        assertTrue(!TransitionStyle.Cut.voices && !TransitionStyle.TapeBrake.voices && !TransitionStyle.Impulse.voices)
        assertTrue(Transition(0, 0, 8_000).with(TransitionStyle.Auto, 100f, 0).voices)
        assertTrue(!Transition(0, 0, 8_000, voices = true).with(TransitionStyle.Cut, 100f, 0).voices)
    }
}
