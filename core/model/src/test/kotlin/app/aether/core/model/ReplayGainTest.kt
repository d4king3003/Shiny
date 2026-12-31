package app.aether.core.model

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReplayGainTest {
    private val tags = ReplayGainTags.from(listOf(
        "REPLAYGAIN_TRACK_GAIN" to "-7.43 dB", "REPLAYGAIN_TRACK_PEAK" to "0.988",
        "replaygain_album_gain" to "-8,10 dB", "com.apple.iTunes:REPLAYGAIN_ALBUM_PEAK" to "1.000000",
    ))

    @Test fun readsTheTags() {
        assertEquals(-7.43f, tags.trackGain); assertEquals(0.988f, tags.trackPeak)
        assertEquals(-8.10f, tags.albumGain); assertEquals(1f, tags.albumPeak)
    }

    @Test fun offIsNothing() = assertNull(ReplayGainMath.gainDb(tags, ReplayGain()))

    @Test fun trackAndAlbum() {
        assertEquals(-7.43f, ReplayGainMath.gainDb(tags, ReplayGain(ReplayGainMode.Track)))
        assertEquals(-8.10f, ReplayGainMath.gainDb(tags, ReplayGain(ReplayGainMode.Album)))
    }

    @Test fun preampIsAdded() = assertEquals(-4.43f, ReplayGainMath.gainDb(tags, ReplayGain(ReplayGainMode.Track, preampDb = 3f))!!, 0.001f)

    @Test fun aBoostStopsAtThePeak() {
        val quiet = ReplayGainTags(trackGain = 6f, trackPeak = 0.5f)
        assertEquals(6.02f, ReplayGainMath.gainDb(quiet, ReplayGain(ReplayGainMode.Track, preampDb = 3f))!!, 0.01f)
        assertEquals(9f, ReplayGainMath.gainDb(quiet, ReplayGain(ReplayGainMode.Track, avoidClipping = false, preampDb = 3f))!!, 0.01f)
    }

    @Test fun untaggedGetsItsOwn() = assertEquals(-3f, ReplayGainMath.gainDb(ReplayGainTags(), ReplayGain(ReplayGainMode.Track, untaggedDb = -3f)))

    @Test fun opus() = assertEquals(5f - 2f, ReplayGainTags.from(listOf("R128_TRACK_GAIN" to "-512")).trackGain)

    @Test fun eachOutputKeepsItsDriver() {
        val shared = OutputSettings()
        assertEquals(OutputDriver.Normal, OutputProfiles.effective(shared, OutputKind.Speaker, OutputProfile(OutputDriver.UsbExclusive)).driver)
        assertEquals(OutputDriver.UsbExclusive, OutputProfiles.effective(shared, OutputKind.UsbDac, OutputProfile(OutputDriver.UsbExclusive)).driver)
    }
}
