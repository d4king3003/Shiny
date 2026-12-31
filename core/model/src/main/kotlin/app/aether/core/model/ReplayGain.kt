package app.aether.core.model

import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow

enum class ReplayGainMode { Off, Track, Album }

/** Replay Gain (Ajustes → Sonido): every song at the same loudness, from the gain its file carries. */
data class ReplayGain(
    val mode: ReplayGainMode = ReplayGainMode.Off,
    /** The gain is held down so the song's loudest peak still fits (no clipping). */
    val avoidClipping: Boolean = true,
    /** Added to the file's gain. */
    val preampDb: Float = 0f,
    /** For songs whose file has no Replay Gain. */
    val untaggedDb: Float = 0f,
) {
    companion object {
        val PreampChoices = listOf(-6f, -3f, 0f, 3f, 6f)
    }
}

/** A file's Replay Gain, as its tags say (dB, and peaks as a fraction of full scale). */
data class ReplayGainTags(
    val trackGain: Float? = null,
    val trackPeak: Float? = null,
    val albumGain: Float? = null,
    val albumPeak: Float? = null,
) {
    val any: Boolean get() = trackGain != null || albumGain != null

    companion object {
        /**
         * From a file's tags, by name (Vorbis comments, ID3 TXXX, MP4 freeform: REPLAYGAIN_TRACK_GAIN and the rest;
         * Opus's R128_TRACK_GAIN / R128_ALBUM_GAIN too, which are 1/256 dB from −23 LUFS, so 5 dB below Replay Gain's).
         */
        fun from(tags: List<Pair<String, String>>): ReplayGainTags {
            var t = ReplayGainTags()
            for ((k0, v) in tags) {
                when (k0.substringAfterLast(':').trim().uppercase()) {
                    "REPLAYGAIN_TRACK_GAIN" -> db(v)?.let { t = t.copy(trackGain = it) }
                    "REPLAYGAIN_TRACK_PEAK" -> num(v)?.let { t = t.copy(trackPeak = it) }
                    "REPLAYGAIN_ALBUM_GAIN" -> db(v)?.let { t = t.copy(albumGain = it) }
                    "REPLAYGAIN_ALBUM_PEAK" -> num(v)?.let { t = t.copy(albumPeak = it) }
                    "R128_TRACK_GAIN" -> v.trim().toIntOrNull()?.let { if (t.trackGain == null) t = t.copy(trackGain = it / 256f + 5f) }
                    "R128_ALBUM_GAIN" -> v.trim().toIntOrNull()?.let { if (t.albumGain == null) t = t.copy(albumGain = it / 256f + 5f) }
                }
            }
            return t
        }

        private fun num(v: String): Float? = v.trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }
        private fun db(v: String): Float? = num(v.trim().removeSuffix("dB").removeSuffix("db").removeSuffix("DB").trim())?.takeIf { it in -60f..60f }
    }
}

object ReplayGainMath {
    /** The gain in dB for a song with [tags], or null for none (off). */
    fun gainDb(tags: ReplayGainTags, s: ReplayGain): Float? {
        if (s.mode == ReplayGainMode.Off) return null
        val album = s.mode == ReplayGainMode.Album
        val gain = (if (album) tags.albumGain ?: tags.trackGain else tags.trackGain ?: tags.albumGain)
        val peak = if (album) tags.albumPeak ?: tags.trackPeak else tags.trackPeak ?: tags.albumPeak
        val db = if (gain == null) s.untaggedDb else gain + s.preampDb
        if (!s.avoidClipping || peak == null || peak <= 0f || gain == null) return db
        return min(db, (-20 * log10(peak.toDouble())).toFloat())
    }

    fun linear(db: Float?): Float = if (db == null || db == 0f) 1f else 10f.pow(db / 20f)
}
