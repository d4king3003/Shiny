// After PODIUM's TrackMatcher (sources/api matching, GPL-3.0), its EXACT tier, shared by every copy source.
package app.aether.core.lyrics.matching

import kotlin.math.abs

/**
 * One side of a comparison: what a song says about itself. Plain words only, so that any source (an
 * addon's row, a file on the phone, YouTube Music's song) can be put side by side with any other.
 */
data class MatchSide(
    val title: String,
    /** Its artists as credited, the main one first. */
    val artists: List<String>,
    /** The artists as one line, as the source shows them. */
    val artistLine: String = artists.filter { it.isNotBlank() }.joinToString(", "),
    val album: String? = null,
    val durationMs: Long? = null,
    /** Explicit or clean, only where the source says. */
    val explicit: Boolean? = null,
    /** An immersive mix (Atmos, 360) rather than the stereo one. */
    val immersive: Boolean = false,
)

/**
 * Whether two songs are the very same recording, so that one may play in the other's place (a lossless
 * copy for a YouTube Music song, architecture.md §4). Strict on purpose: a near miss is no copy.
 *
 * - The titles, normalised, name the same song (packaging like "Official Audio" or "Remastered" set
 *   aside), and their version markers agree both ways: "Song (Live)" is never "Song".
 * - The song's main artist is among the copy's; featured artists named on either side are the other's.
 * - Explicit and clean editions are different releases: where both say, they agree.
 * - Both lengths are known and within [DURATION_TOLERANCE_MS] (±3 s): length is evidence, never proof,
 *   and no copy is taken on length alone.
 * - A remaster said on one side only is taken only from the same album.
 * - An immersive mix is never the stereo song.
 */
object TrackMatcher {
    const val DURATION_TOLERANCE_MS = 3_000L

    /** What to search a source for: the song's name with its version and its main artist; then the name alone. */
    fun queries(want: MatchSide): List<String> {
        val analysis = TrackNormalizer.analyze(want.title, want.artistLine)
        val versionWords = analysis.version.versionDetail.replace(" | ", " ")
        val title = listOf(analysis.baseTitle, versionWords).filter { it.isNotBlank() }.joinToString(" ")
        val primary = primaryArtist(want)
        return listOfNotNull(
            "$title $primary".trim().takeIf { primary.isNotBlank() && title.isNotBlank() },
            title.takeIf { it.isNotBlank() },
        ).distinct()
    }

    fun matches(want: MatchSide, have: MatchSide): Boolean {
        if (have.immersive != want.immersive) return false
        val a = TrackNormalizer.analyze(want.title, want.artistLine)
        val b = TrackNormalizer.analyze(have.title, have.artistLine)

        // Explicit and clean: where both say which they are, they're the same edition.
        if (want.explicit != null && have.explicit != null && want.explicit != have.explicit) return false
        val wantHint = a.explicitnessHint ?: Explicitness.UNKNOWN
        val haveHint = b.explicitnessHint ?: Explicitness.UNKNOWN
        if (wantHint.conflictsWith(haveHint)) return false

        // The same song, the same version of it.
        val va = a.version
        val vb = b.version
        if (va.identityKey.isEmpty() || va.identityKey != vb.identityKey) return false
        if (va.tags != vb.tags) return false
        if (va.tags.isNotEmpty() && va.versionDetail != vb.versionDetail) return false

        // The same people: the main artist above all.
        val wantNames = names(want.artists + want.artistLine, a.featuredArtists)
        val haveNames = names(have.artists + have.artistLine, b.featuredArtists)
        if (wantNames.isEmpty() || haveNames.isEmpty()) return false
        val primary = ArtistNames.comparableForms(primaryArtist(want))
        if (primary.isEmpty() || (primary intersect haveNames).isEmpty()) return false
        val featuredHere = b.featuredArtists.flatMap { ArtistNames.comparableForms(it) }.toSet()
        if (featuredHere.isNotEmpty() && (featuredHere intersect wantNames).isEmpty()) return false
        val featuredThere = a.featuredArtists.flatMap { ArtistNames.comparableForms(it) }.toSet()
        if (featuredThere.isNotEmpty() && (featuredThere intersect haveNames).isEmpty()) return false

        // The same length.
        val da = want.durationMs ?: return false
        val db = have.durationMs ?: return false
        if (abs(da - db) > DURATION_TOLERANCE_MS) return false

        // A remaster said on one side only: the same master only if it's the same album.
        val remasterA = VariantNote.REMASTER in va.variants
        val remasterB = VariantNote.REMASTER in vb.variants
        if (remasterA != remasterB && !sameAlbum(want, have)) return false
        return true
    }

    /** Both name their album, and it's the same one. */
    fun sameAlbum(want: MatchSide, have: MatchSide): Boolean {
        val a = want.album?.let { TrackNormalizer.analyze(it).version.identityKey }?.takeIf { it.isNotEmpty() } ?: return false
        val b = have.album?.let { TrackNormalizer.analyze(it).version.identityKey }?.takeIf { it.isNotEmpty() } ?: return false
        return a == b
    }

    private fun primaryArtist(side: MatchSide): String =
        side.artists.firstOrNull { it.isNotBlank() } ?: side.artistLine

    private fun names(credits: List<String>, featured: List<String>): Set<String> =
        (credits + featured).filter { it.isNotBlank() }.flatMap { ArtistNames.comparableForms(it) }.toSet()
}
