package app.aether.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AlbumQualityTest {
    private fun flac(depth: Int, rate: Int) = FileFormat("FLAC", rate, depth, 2, lossless = true, atmos = false)
    private val aac = FileFormat("AAC", 44_100, null, 2, lossless = false, atmos = false)
    private val atmos = FileFormat("EAC3-JOC", 48_000, null, 6, lossless = false, atmos = true)

    @Test fun `every song hi-res, the same depth and rate`() =
        assertEquals("Hi-Res Lossless   ·   24-bit  96 kHz   ·   FLAC", albumQuality(listOf(flac(24, 96_000), flac(24, 96_000))))

    @Test fun `cd quality is lossless`() =
        assertEquals("Lossless   ·   16-bit  44.1 kHz   ·   FLAC", albumQuality(listOf(flac(16, 44_100), flac(16, 44_100))))

    @Test fun `some hi-res and some cd is lossless without figures`() =
        assertEquals("Lossless   ·   FLAC", albumQuality(listOf(flac(24, 96_000), flac(16, 44_100))))

    @Test fun `one lossy song and the album isn't lossless`() = assertNull(albumQuality(listOf(flac(16, 44_100), aac)))

    @Test fun `atmos is said when any song is`() = assertEquals("Dolby Atmos", albumQuality(listOf(atmos, aac)))

    @Test fun `a song not read says nothing yet`() = assertNull(albumQuality(listOf(flac(24, 96_000), null)))
}
