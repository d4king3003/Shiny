// After PODIUM's TrackMatcher (sources/api matching, GPL-3.0), its EXACT tier, for AETHER's addons.
package app.aether.sources.addon

import app.aether.core.lyrics.matching.MatchSide
import app.aether.core.lyrics.matching.TrackMatcher
import app.aether.core.model.Track
import kotlin.math.abs

/**
 * Whether a song on an addon is an exact copy of a song from YouTube Music (architecture.md §4): the
 * same recording, so that it can play in its place. The strict rules are [TrackMatcher]'s, shared with
 * the files on the phone: the same normalised title and version, the song's main artist, the same
 * edition, and lengths within ±3 s.
 *
 * Several copies: the same album first, then the best the addon says it has, then the closest length.
 */
internal object ExactCopy {
    const val DURATION_TOLERANCE_MS = TrackMatcher.DURATION_TOLERANCE_MS

    /** What to search the addon for: the song's name with its version, and its first artist; then the name alone. */
    fun queries(track: Track): List<String> = TrackMatcher.queries(side(track))

    fun matches(track: Track, candidate: AddonTrack): Boolean = TrackMatcher.matches(side(track), side(candidate))

    /** The copy to play: an exact one, the same album first, then the best the addon has, then the closest length. */
    fun best(track: Track, candidates: List<AddonTrack>): AddonTrack? {
        val want = side(track)
        return candidates
            .filter { TrackMatcher.matches(want, side(it)) }
            .sortedWith(
                compareBy<AddonTrack> { if (TrackMatcher.sameAlbum(want, side(it))) 0 else 1 }
                    .thenByDescending { rank(it.quality) }
                    .thenBy { abs((it.durationMs ?: 0L) - (track.durationMs ?: 0L)) },
            )
            .firstOrNull()
    }

    /** YouTube Music marks every explicit song, so its "not explicit" is an answer, not a blank. */
    private fun side(track: Track) = MatchSide(
        title = track.title,
        artists = track.artists.map { it.name },
        artistLine = track.artistLine,
        album = track.album?.title,
        durationMs = track.durationMs,
        explicit = track.explicit,
    )

    private fun side(row: AddonTrack) = MatchSide(
        title = row.title,
        artists = listOfNotNull(row.artist),
        album = row.album,
        durationMs = row.durationMs,
        explicit = row.explicit,
        immersive = row.immersive,
    )

    /** How good a row says it is, only to choose between exact copies; the decoder has the last word. */
    private fun rank(quality: String?): Int {
        val q = quality?.lowercase() ?: return 0
        return when {
            "hi_res" in q || "hi-res" in q || "hires" in q || "24" in q && "bit" in q -> 3
            "lossless" in q || "flac" in q || "alac" in q || "wav" in q -> 2
            "high" in q || "320" in q -> 1
            else -> 0
        }
    }
}
