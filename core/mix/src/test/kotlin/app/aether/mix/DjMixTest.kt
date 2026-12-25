package app.aether.mix

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Automix's plans for songs whose shape is known, bar by bar. */
class DjMixTest {
    private val step = 50

    /** A song at [bpm] whose bars are loud where [loud] says (one entry per bar), its first beat at 0. */
    private fun song(bpm: Float, loud: List<Boolean>, key: String = "8A"): SongAnalysis {
        val barMs = 4 * 60_000.0 / bpm
        val ms = (loud.size * barMs).toLong()
        val env = FloatArray((ms / step).toInt()) { i -> if (loud.getOrElse((i * step / barMs).toInt()) { false }) 1f else 0.3f }
        return SongAnalysis(ms, bpm, 0, key, null, step, env, env)
    }
    private fun bars(vararg runs: Pair<Int, Boolean>) = runs.flatMap { (n, l) -> List(n) { l } }

    // A song of 64 bars: intro 8, chorus 16, verse 8, chorus 16, outro 16.
    private val a = song(120f, bars(8 to false, 16 to true, 8 to false, 16 to true, 16 to false))

    @Test fun leavesAfterAChorusPastHalfway() {
        val b = song(120f, bars(16 to false, 32 to true, 16 to false))
        val t = DjMix.plan(a, b, a.durationMs)
        // The second chorus ends at bar 48: 96 s at two seconds a bar.
        assertEquals(96_000L, t.outStartMs)
    }

    @Test fun theDropLandsAsTheTransitionEnds() {
        val b = song(120f, bars(16 to false, 32 to true, 16 to false))
        val t = DjMix.plan(a, b, a.durationMs)
        // Sixteen bars of intro: in from bar 0, sixteen bars long, so the drop (bar 16) comes as it ends.
        assertEquals(0L, t.inStartMs)
        assertEquals(32_000L, t.lengthMs)
        assertEquals(TransitionStyle.Shiny, t.style)
        assertTrue(t.automatic && t.note.isNotEmpty())
    }

    @Test fun aShortIntroMakesAShorterMix() {
        val b = song(120f, bars(8 to false, 40 to true, 16 to false))
        val t = DjMix.plan(a, b, a.durationMs)
        assertEquals(16_000L, t.lengthMs)
        assertEquals(0L, t.inStartMs)
    }

    @Test fun aStrongStartIsAnImpulse() {
        val b = song(120f, bars(48 to true, 16 to false))
        val t = DjMix.plan(a, b, a.durationMs)
        assertEquals(TransitionStyle.Impulse, t.style)
        assertEquals(8_000L, t.lengthMs)
    }

    @Test fun aCutLandsOnTheBarWhereTheLoudPartEnds() {
        val b = song(120f, bars(48 to true, 16 to false))
        val t = DjMix.plan(a, b, a.durationMs)
        // The second chorus ends at bar 48 (96 s): the outgoing song bows out there, the next one heard under it before, from its start.
        val cutAt = t.outStartMs + (t.lengthMs * 0.75f).toLong()
        assertTrue(kotlin.math.abs(cutAt - 96_000L) < 20, "cut at $cutAt")
        assertTrue(t.heardFrom < 0.5f, "heard together from ${t.heardFrom}")
        assertEquals(0L, t.inStartMs)
    }

    @Test fun aSweepDropsTheNextSongInOnItsDrop() {
        val b = song(90f, bars(16 to false, 32 to true, 16 to false))
        val t = DjMix.plan(a, b, a.durationMs)
        // At 90 BPM a bar is 2 667 ms; the drop is bar 16, and the song rises under the other from half the mix's bars before it.
        val half = Transition.barsMs(t.style.bars / 2, 120f)
        assertTrue(t.inStartMs < (16 * 4 * 60_000.0 / 90).toLong(), "in at ${t.inStartMs}")
        assertTrue(half > 0)
    }

    @Test fun keysThatClashAreKeptShortAndFiltered() {
        val b = song(120f, bars(16 to false, 32 to true, 16 to false), key = "3B")
        val t = DjMix.plan(a, b, a.durationMs)
        assertEquals(TransitionStyle.BassWave, t.style)
        assertTrue(t.lengthMs <= 16_000L)
    }

    @Test fun farTempiAreSweptNotEchoed() {
        val b = song(90f, bars(16 to false, 32 to true, 16 to false))
        val t = DjMix.plan(a, b, a.durationMs)
        assertEquals(TransitionStyle.Sweep, t.style)
        assertTrue(!t.synced)
    }

    @Test fun neverTheSameStyleTwiceInARow() {
        val b = song(120f, bars(16 to false, 32 to true, 16 to false))
        val first = DjMix.plan(a, b, a.durationMs)
        val second = DjMix.plan(a, b, a.durationMs, previous = first.style)
        assertTrue(first.style != second.style, "${first.style} then ${second.style}")
    }

    @Test fun automixNeverEchoes() {
        val shapes = listOf(
            bars(16 to false, 32 to true, 16 to false), bars(48 to true, 16 to false), bars(8 to false, 40 to true, 16 to false),
        )
        for (tempo in listOf(120f, 90f, 118f)) for (key in listOf("8A", "3B")) for (shape in shapes) for (prev in TransitionStyle.entries + listOf(null)) {
            val t = DjMix.plan(a, song(tempo, shape, key), a.durationMs, prev)
            assertTrue(t.style != TransitionStyle.WarmEcho && !t.echo, "$tempo $key $prev: ${t.style}")
        }
    }

    @Test fun neverPastTheEnd() {
        val b = song(120f, bars(16 to false, 32 to true, 16 to false))
        val t = DjMix.plan(a, b, a.durationMs)
        assertTrue(t.outStartMs + (t.lengthMs * t.speed).toLong() <= a.durationMs)
    }
}
