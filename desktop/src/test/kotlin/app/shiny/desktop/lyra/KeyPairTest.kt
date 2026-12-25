package app.shiny.desktop.lyra

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeyPairTest {
    private val tab = Hotkey.Tab
    private val q = Hotkey.Q
    private val a = 0x41

    @Test
    fun `both held start listening, either let go stops`() {
        val p = KeyPair { setOf(tab, q) }
        val tabDown = p.key(tab, down = true)
        assertTrue(tabDown.passOn, "the first key still reaches the window in front")
        assertEquals(KeyPair.Says.Nothing, tabDown.says)
        val qDown = p.key(q, down = true)
        assertEquals(KeyPair.Says.Start, qDown.says)
        assertFalse(qDown.passOn, "the key that completes the pair is kept back")
        val qUp = p.key(q, down = false)
        assertEquals(KeyPair.Says.Stop, qUp.says)
        assertFalse(qUp.passOn, "its release is kept back too, as its press was")
        val tabUp = p.key(tab, down = false)
        assertEquals(KeyPair.Says.Nothing, tabUp.says)
        assertTrue(tabUp.passOn, "the first key's release goes on, as its press did")
    }

    @Test
    fun `either order works, and repeats while held are kept back`() {
        val p = KeyPair { setOf(tab, q) }
        p.key(q, true)
        assertEquals(KeyPair.Says.Start, p.key(tab, true).says)
        val repeat = p.key(q, true)
        assertFalse(repeat.passOn)
        assertEquals(KeyPair.Says.Nothing, repeat.says)
        assertEquals(KeyPair.Says.Stop, p.key(tab, false).says)
        // Q still held: pressing Tab again starts again.
        assertEquals(KeyPair.Says.Start, p.key(tab, true).says)
    }

    @Test
    fun `one key alone, or other keys, do nothing and pass on`() {
        val p = KeyPair { setOf(tab, q) }
        repeat(3) { assertTrue(p.key(tab, true).passOn) }
        assertTrue(p.key(tab, false).passOn)
        val other = p.key(a, true)
        assertTrue(other.passOn)
        assertEquals(KeyPair.Says.Nothing, other.says)
        assertEquals(KeyPair.Says.Nothing, p.key(q, true).says)
    }

    @Test
    fun `a request said over and over is kept once`() {
        assertEquals("Pon algo de Karol G", withoutRepeats("Pon algo de Karol G Pon algo de Karol G Pon algo de Karol G"))
        assertEquals("siguiente canción", withoutRepeats("siguiente siguiente canción"))
        assertEquals("pon De Emergencia de Feid", withoutRepeats("pon De Emergencia de Feid"))
    }

    @Test
    fun `names in capitals are written as names for Whisper`() {
        assertEquals("Feid", asName("FEID"))
        assertEquals("Si Tú Supieras (Bonus Track)", asName("SI TÚ SUPIERAS (Bonus Track)"))
        assertEquals("Karol G", asName("Karol G"))
        assertEquals("DJ Snake", asName("DJ Snake"))
    }

    @Test
    fun `names that sound alike are found alike`() {
        assertEquals(sounds("Feid"), sounds("fate"))
        assertTrue(likeness("rau alejandro", "rauw alejandro") > 0.8)
        assertTrue(likeness("karol g", "bad bunny") < 0.4)
    }

    @Test
    fun `names run together are still found`() {
        assertTrue(likeness("ragualejando", "rauwalejandro") >= 0.72)
        assertTrue(likeness("karolg", "rauwalejandro") < 0.72)
    }
}
