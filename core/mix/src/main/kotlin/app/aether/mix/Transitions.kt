package app.aether.mix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * A transition the listener shaped between two songs of a playlist: where the first lets go ([Transition.outStartMs],
 * into it), where the second comes in ([Transition.inStartMs], into it), how long the two sound together, and how they
 * pass the sound between them — their volumes, their bass, mids and highs, and filters sweeping over them. Everything
 * here is arithmetic on the sound as it's mixed; nothing is added that the listener didn't ask for.
 */

/** How the two songs' volumes cross: [gains] at p (0 to 1 through the transition) is (outgoing, incoming). */
enum class VolumeCurve(val label: String) {
    Smooth("Crossfade suave"),
    Overlap("Superposición"),
    FadeInFadeOut("Fade in, fade out"),
    CutWithFadeOut("Corte con fade out"),
    CutWithFadeIn("Corte con fade in"),
    CutMiddle("Corte central"),
    Linear("Crossfade"),
    FadeInQuickOut("Fade in, salida rápida"),
    LateCut("Corte al final"),
    /** The outgoing song fades as its tape brakes (see [TapeBrake]); the incoming one drops in on the very last beat. */
    BrakeCut("Freno de cinta"),
    /** The listener's own, point by point ([Transition.outVolume], [Transition.inVolume]). */
    Custom("Personalizada");

    fun gains(p: Float): Pair<Float, Float> {
        val q = p.coerceIn(0f, 1f)
        fun down(from: Float, to: Float) = cos(((q - from) / (to - from)).coerceIn(0f, 1f) * PI.toFloat() / 2)
        fun up(from: Float, to: Float) = sin(((q - from) / (to - from)).coerceIn(0f, 1f) * PI.toFloat() / 2)
        return when (this) {
            Smooth -> down(0f, 1f) to up(0f, 1f)
            Overlap -> down(0.5f, 1f) to up(0f, 0.5f)
            FadeInFadeOut -> down(0f, 0.5f) to up(0.5f, 1f)
            CutWithFadeOut -> down(0f, 1f) to (if (q >= 0.5f) 1f else 0f)
            CutWithFadeIn -> (if (q < 0.5f) 1f else 0f) to up(0f, 1f)
            CutMiddle -> (if (q < 0.5f) 1f else 0f) to (if (q >= 0.5f) 1f else 0f)
            Linear, Custom -> (1f - q) to q
            FadeInQuickOut -> down(0.8f, 1f) to up(0f, 1f)
            // Both heard together: the incoming song rises under the outgoing one from a quarter of the way, its drop
            // landing at three quarters (a bar line, at 4 or 8 bars), where the outgoing one bows out.
            LateCut -> down(0.75f, 0.9f) to up(0.25f, 0.75f)
            BrakeCut -> down(0.8f, 0.97f) to up(0.985f, 1f)
        }
    }
}

/** How the bass, mids and highs pass between them: [bands] at p is each song's (low, mid, high) in dB, 0 untouched. */
enum class EqMove(val label: String) {
    BassSwapMiddle("Intercambio de graves central"),
    BassSwapEnd("Intercambio de graves final"),
    BassSwapStart("Intercambio de graves inicial"),
    ThreeBand("Desvanecimiento de 3 bandas"),
    QuickBassCut("Corte de bajo rápido"),
    LongBassCut("Corte de bajo largo"),
    BassFadeOut("Fade out del bajo"),
    /** The listener's own bass for each song, point by point ([Transition.outBass], [Transition.inBass]). */
    Custom("Personalizada"),
    None("Ninguna");

    class Bands(val outgoing: FloatArray, val incoming: FloatArray)

    fun bands(p: Float): Bands {
        val q = p.coerceIn(0f, 1f)
        val off = -40f
        // A swap a twentieth of the transition long, so the bass changes hands without a click.
        fun swap(at: Float) = ((q - at) / 0.05f + 0.5f).coerceIn(0f, 1f)
        fun ramp(from: Float, to: Float) = ((q - from) / (to - from)).coerceIn(0f, 1f)
        return when (this) {
            BassSwapMiddle, BassSwapEnd, BassSwapStart -> {
                val s = swap(when (this) { BassSwapMiddle -> 0.5f; BassSwapEnd -> 0.85f; else -> 0.15f })
                Bands(floatArrayOf(off * s, 0f, 0f), floatArrayOf(off * (1 - s), 0f, 0f))
            }
            // The outgoing song lets go of its highs, then its mids, then its bass; the incoming takes them in that order.
            ThreeBand -> Bands(
                floatArrayOf(off * ramp(0.66f, 1f), off * ramp(0.33f, 0.66f), off * ramp(0f, 0.33f)),
                floatArrayOf(off * (1 - ramp(0.66f, 1f)), off * (1 - ramp(0.33f, 0.66f)), off * (1 - ramp(0f, 0.33f))),
            )
            QuickBassCut -> Bands(floatArrayOf(off * ramp(0f, 0.1f), 0f, 0f), floatArrayOf(off * (1 - ramp(0.9f, 1f)), 0f, 0f))
            LongBassCut -> Bands(floatArrayOf(off * ramp(0f, 1f), 0f, 0f), floatArrayOf(off * (1 - ramp(0.5f, 1f)), 0f, 0f))
            BassFadeOut -> Bands(floatArrayOf(-24f * ramp(0f, 1f), 0f, 0f), floatArrayOf(0f, 0f, 0f))
            None, Custom -> Bands(floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0f, 0f))
        }
    }
}

/**
 * Filters sweeping over the songs: [cutoffs] at p is each song's low-pass and high-pass corner in Hz (null: off).
 * [noise] is how loud the rising hiss over the outgoing song is, for the one that has it.
 */
enum class FilterMove(val label: String) {
    LowPassOut("Filtro de paso bajo en salida"),
    LowPassIn("Filtro de paso bajo en ingreso"),
    LowPassInHighPassOut("Paso bajo en ingreso, paso alto en salida"),
    LowPassInLowPassOut("Paso bajo en ingreso y en salida"),
    HighPassOut("Filtro de paso alto en salida"),
    HighPassIn("Filtro de paso alto en ingreso"),
    HighPassInHighPassOut("Paso alto en ingreso y en salida"),
    HighPassInLowPassOut("Paso alto en ingreso, paso bajo en salida"),
    HighPassMidOut("Filtro de paso alto a mitad de salida"),
    NoiseOut("Salida con ruido progresivo"),
    /** The listener's own: how open each song's low-pass is, point by point ([Transition.outFilter], [Transition.inFilter]). */
    Custom("Personalizada"),
    None("Ninguna");

    /** Corners for the outgoing (lp, hp) and incoming (lp, hp). */
    class Corners(val outLow: Float?, val outHigh: Float?, val inLow: Float?, val inHigh: Float?)

    fun cutoffs(p: Float): Corners {
        val q = p.coerceIn(0f, 1f)
        // Swept on a log scale, as the ear hears pitch.
        fun sweep(from: Float, to: Float, t: Float) = (from * (to / from).pow(t.coerceIn(0f, 1f)))
        val closingLow = sweep(20_000f, 250f, q)     // a low-pass closing down
        val openingLow = sweep(250f, 20_000f, q)     // a low-pass opening up
        val risingHigh = sweep(20f, 1_800f, q)       // a high-pass rising, thinning the song out
        val fallingHigh = sweep(1_800f, 20f, q)      // a high-pass falling, the song filling in
        return when (this) {
            LowPassOut -> Corners(closingLow, null, null, null)
            LowPassIn -> Corners(null, null, openingLow, null)
            LowPassInHighPassOut -> Corners(null, risingHigh, openingLow, null)
            LowPassInLowPassOut -> Corners(closingLow, null, openingLow, null)
            HighPassOut -> Corners(null, risingHigh, null, null)
            HighPassIn -> Corners(null, null, null, fallingHigh)
            HighPassInHighPassOut -> Corners(null, risingHigh, null, fallingHigh)
            HighPassInLowPassOut -> Corners(closingLow, null, null, fallingHigh)
            HighPassMidOut -> Corners(null, sweep(20f, 1_800f, (q - 0.5f) * 2f), null, null)
            NoiseOut -> Corners(null, risingHigh, null, null)
            None, Custom -> Corners(null, null, null, null)
        }
    }

    fun noise(p: Float): Float = if (this == NoiseOut) (p.coerceIn(0f, 1f).let { it * it } * 0.12f) else 0f
}

/** A ready-made transition, as offered at the top of the editor: its three moves and how it echoes. */
enum class TransitionStyle(val label: String, val volume: VolumeCurve, val eq: EqMove, val filter: FilterMove, val echo: Boolean = false, val bars: Int = 8, val voices: Boolean = false) {
    /**
     * Shiny's own, as a DJ blends: both songs at full volume the whole way, the incoming one without its bass and the
     * outgoing one with half of it; at the end the bass changes hands and the outgoing song bows out. Hand-drawn
     * curves ([Transition.with] draws them), so every point can be moved after.
     */
    Shiny("Shiny", VolumeCurve.Custom, EqMove.Custom, FilterMove.None, voices = true),
    Auto("Automática", VolumeCurve.Smooth, EqMove.BassSwapMiddle, FilterMove.None, voices = true),
    Fade("Fade", VolumeCurve.Linear, EqMove.None, FilterMove.None),
    Fusion("Fusión", VolumeCurve.Overlap, EqMove.ThreeBand, FilterMove.None, bars = 16),
    BassWave("Onda grave", VolumeCurve.Smooth, EqMove.BassSwapMiddle, FilterMove.LowPassIn, voices = true),
    Crescendo("Crescendo", VolumeCurve.FadeInQuickOut, EqMove.QuickBassCut, FilterMove.LowPassInHighPassOut, bars = 16, voices = true),
    Cut("Corte", VolumeCurve.CutMiddle, EqMove.None, FilterMove.None, bars = 2),
    Impulse("Impulso", VolumeCurve.LateCut, EqMove.QuickBassCut, FilterMove.NoiseOut, bars = 4),
    WarmEcho("Eco cálido", VolumeCurve.CutWithFadeIn, EqMove.BassFadeOut, FilterMove.LowPassOut, echo = true, bars = 8),
    /** The outgoing song thinned out by a rising high-pass while the incoming one rises under it to its drop. */
    Sweep("Barrido", VolumeCurve.LateCut, EqMove.QuickBassCut, FilterMove.HighPassOut, bars = 8),
    /** Two bars, the bass changing hands: too short for two beats to fight. */
    QuickBlend("Mezcla rápida", VolumeCurve.Smooth, EqMove.BassSwapMiddle, FilterMove.None, bars = 2, voices = true),
    /** The outgoing song slows to a stop like a turntable switched off, and the incoming one drops in on the beat. For songs whose tempi don't meet. */
    TapeBrake("Freno de cinta", VolumeCurve.BrakeCut, EqMove.None, FilterMove.None, bars = 2),
    None("Sin transición", VolumeCurve.CutMiddle, EqMove.None, FilterMove.None, bars = 0),
}

/** How far a voice is pulled back when two songs take turns (dB): enough to clear the way, not so much that the song is hollow. */
const val VoiceDipDb = 9f

/** A point of a hand-drawn curve: [p] how far through the transition (0 to 1), [v] the level there (0 to 1). */
data class CurvePoint(val p: Float, val v: Float)

/** A hand-drawn curve's level at [p]: straight lines between its points, level beyond the first and last. */
fun List<CurvePoint>.at(p: Float): Float {
    if (isEmpty()) return 1f
    val sorted = sortedBy { it.p }
    if (p <= sorted.first().p) return sorted.first().v
    if (p >= sorted.last().p) return sorted.last().v
    val i = sorted.indexOfLast { it.p <= p }
    val a = sorted[i]; val b = sorted[i + 1]
    return if (b.p - a.p < 1e-6f) b.v else a.v + (b.v - a.v) * (p - a.p) / (b.p - a.p)
}

/** How open a hand-drawn filter curve's low-pass is as its corner: 1 wide open (off), 0 at 250 Hz, on a log scale. */
fun filterHz(v: Float): Float? = if (v >= 0.99f) null else (250f * (20_000f / 250f).let { Math.pow(it.toDouble(), v.coerceIn(0f, 1f).toDouble()).toFloat() })

/** The bass level of a hand-drawn bass curve as the shelf's gain: 1 untouched, 0 the bass gone (-40 dB). */
fun bassDb(v: Float): Float = -40f * (1f - v.coerceIn(0f, 1f)) + 0f // + 0: never minus zero

/**
 * One transition: the outgoing song lets go from [outStartMs] into it, the incoming one starts from [inStartMs] into
 * it, and the two sound together for [lengthMs] (0: the second simply follows from there). [style] is the ready-made
 * one it began from; the three moves may have been changed since.
 */
data class Transition(
    val outStartMs: Long,
    val inStartMs: Long,
    val lengthMs: Long,
    val volume: VolumeCurve = VolumeCurve.Smooth,
    val eq: EqMove = EqMove.BassSwapMiddle,
    val filter: FilterMove = FilterMove.None,
    val echo: Boolean = false,
    val style: TransitionStyle = TransitionStyle.Auto,
    /**
     * How fast the outgoing song plays through the transition (its pitch kept), so its beats fall with the incoming
     * one's: their tempi's ratio. 1 when the beats aren't matched.
     */
    val speed: Float = 1f,
    /**
     * How fast the incoming song plays through the transition (its pitch kept): the listener's to set, to bring it to
     * the outgoing one's tempo. After the transition it glides back to its own. 1 when it plays as it is.
     */
    val inSpeed: Float = 1f,
    /** The listener's own volume curves, when [volume] is [VolumeCurve.Custom]: the outgoing song's and the incoming's. */
    val outVolume: List<CurvePoint> = emptyList(),
    val inVolume: List<CurvePoint> = emptyList(),
    /** The listener's own bass curves, when [eq] is [EqMove.Custom]. */
    val outBass: List<CurvePoint> = emptyList(),
    val inBass: List<CurvePoint> = emptyList(),
    /** The listener's own filter curves (how open each song's low-pass is), when [filter] is [FilterMove.Custom]. */
    val outFilter: List<CurvePoint> = emptyList(),
    val inFilter: List<CurvePoint> = emptyList(),
    /** Why Automix planned it so, in the listener's words; empty for one they shaped. */
    val note: String = "",
    /** Made by Automix and not touched since: Automix may plan it again. */
    val automatic: Boolean = false,
    /** A beat of the mix, in ms (0 when unknown): the echo repeats on it. */
    val beatMs: Float = 0f,
    /** The two songs' voices take turns: the outgoing one's middle is pulled back early, the incoming one's held back until the outgoing one has gone. */
    val voices: Boolean = false,
    /** Planned live by Automix DJ ([AutomixController]): heard through its own curves and shelf, never saved. */
    val automix: Boolean = false,
) {
    /** The echo's delay: three quarters of a beat (a dotted eighth, as a DJ's echo is set), or 375 ms without a tempo. */
    val echoMs: Float get() = if (beatMs > 0f) beatMs * 0.75f else 375f
    /** The filters' corners at [p]: the listener's own curves, or the chosen move's. */
    fun corners(p: Float): FilterMove.Corners =
        if (filter == FilterMove.Custom) FilterMove.Corners(filterHz(outFilter.at(p)), null, filterHz(inFilter.at(p)), null) else filter.cutoffs(p)

    /** How open each song's sound is at [p], 0 to 1, as drawn: 1 untouched, 0 a low-pass at 250 Hz (a high-pass counts as closing too). */
    fun openness(p: Float): Pair<Float, Float> {
        val c = corners(p)
        fun open(low: Float?, high: Float?): Float {
            val lowOpen = low?.let { (kotlin.math.ln(it / 250f) / kotlin.math.ln(20_000f / 250f)).coerceIn(0f, 1f) } ?: 1f
            val highOpen = high?.let { 1f - (kotlin.math.ln(it / 20f) / kotlin.math.ln(1_800f / 20f)).coerceIn(0f, 1f) } ?: 1f
            return minOf(lowOpen, highOpen)
        }
        return open(c.outLow, c.outHigh) to open(c.inLow, c.inHigh)
    }

    /** This transition with its filter made the listener's own, starting from how open the songs were. */
    fun ownFilter(): Transition = if (filter == FilterMove.Custom) this else {
        val ps = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        copy(filter = FilterMove.Custom, outFilter = ps.map { CurvePoint(it, openness(it).first) }, inFilter = ps.map { CurvePoint(it, openness(it).second) })
    }

    /** Whether the outgoing song's tape brakes as it goes. */
    val brake: Boolean get() = volume == VolumeCurve.BrakeCut

    /**
     * How fast the outgoing song's tape turns at [p] (0 to 1 through the transition): 1 until the last three seconds
     * or so, then slowing, and its pitch with it, almost to a stop where the incoming song drops in. 1 when it doesn't brake.
     */
    fun brakeRate(p: Float): Float {
        if (!brake || lengthMs <= 0) return 1f
        val span = minOf(3_000f, lengthMs * 0.65f).coerceAtLeast(500f) / lengthMs
        val end = 0.97f
        val start = end - span
        if (p <= start) return 1f
        val t = ((p - start) / span).coerceIn(0f, 1f)
        return (1f - t).pow(1.6f).coerceAtLeast(0.02f)
    }

    /** Whether the beats are matched. */
    val synced: Boolean get() = speed != 1f || inSpeed != 1f

    /**
     * How far into the transition the incoming song is first heard (0 to 1): until then it waits at its in point, so it
     * starts on its own first beat when it comes in, whatever the curve.
     */
    val heardFrom: Float get() = (0..1000).firstOrNull { gains(it / 1000f).second > 0f }?.let { it / 1000f } ?: 0f

    /** The two songs' volumes at [p]: the listener's own curves, or the chosen curve's. */
    fun gains(p: Float): Pair<Float, Float> =
        if (volume == VolumeCurve.Custom) outVolume.at(p).coerceIn(0f, 1f) to inVolume.at(p).coerceIn(0f, 1f) else volume.gains(p)

    /** The two songs' bands at [p]: the listener's own bass curves, or the chosen move's; with [voices], their middles taking turns. */
    fun bands(p: Float): EqMove.Bands {
        val b = if (eq == EqMove.Custom) EqMove.Bands(floatArrayOf(bassDb(outBass.at(p)), 0f, 0f), floatArrayOf(bassDb(inBass.at(p)), 0f, 0f)) else eq.bands(p)
        if (!voices) return b
        val (out, into) = voiceDips(p)
        // Where the move already takes the middle down, that is kept.
        b.outgoing[1] = minOf(b.outgoing[1], out)
        b.incoming[1] = minOf(b.incoming[1], into)
        return b
    }

    /**
     * How far each song's middle (where the voice sits: about 300 Hz to 3.5 kHz) is pulled back at [p], in dB. The
     * outgoing song's goes first, early in the transition, as the incoming one comes up; the incoming one's is held
     * back until the outgoing one's voice is out of the way, and then opens.
     */
    fun voiceDips(p: Float): Pair<Float, Float> {
        fun ramp(from: Float, to: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)
        return (-VoiceDipDb * ramp(0.1f, 0.4f) + 0f) to (-VoiceDipDb * (1f - ramp(0.4f, 0.75f)) + 0f) // + 0: never minus zero
    }

    /** The two songs' bass levels at [p], 0 to 1, as drawn: 1 untouched, 0 gone. */
    fun bassLevels(p: Float): Pair<Float, Float> = bands(p).let { (1f + it.outgoing[0] / 40f).coerceIn(0f, 1f) to (1f + it.incoming[0] / 40f).coerceIn(0f, 1f) }

    /** This transition with its volume made the listener's own, starting from the curve it had (five points each). */
    fun ownVolume(): Transition = if (volume == VolumeCurve.Custom) this else {
        val ps = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        copy(volume = VolumeCurve.Custom, outVolume = ps.map { CurvePoint(it, gains(it).first) }, inVolume = ps.map { CurvePoint(it, gains(it).second) })
    }

    /** This transition with its bass made the listener's own, starting from the move it had. */
    fun ownBass(): Transition = if (eq == EqMove.Custom) this else {
        val ps = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        copy(eq = EqMove.Custom, outBass = ps.map { CurvePoint(it, bassLevels(it).first) }, inBass = ps.map { CurvePoint(it, bassLevels(it).second) })
    }
    /**
     * This transition in another ready-made [style]: its moves, and its length at the outgoing song's tempo. A longer
     * one lets go earlier, so it's over before the outgoing song ([outgoingMs] long) is.
     */
    fun with(style: TransitionStyle, bpm: Float?, outgoingMs: Long): Transition {
        val length = if (style.bars == 0) 0 else barsMs(style.bars, bpm)
        val end = outStartMs + lengthMs
        val out = if (outgoingMs > 0 && outStartMs + length > outgoingMs) (end - length).coerceAtLeast(0) else outStartMs
        val made = copy(style = style, volume = style.volume, eq = style.eq, filter = style.filter, echo = style.echo, voices = style.voices, lengthMs = length, outStartMs = out,
            beatMs = if (bpm != null && bpm > 40f) 60_000f / bpm else beatMs)
        return if (style != TransitionStyle.Shiny) made else made.copy(
            // Volumes: the outgoing song up until the last stretch, then out; the incoming one up at once (a breath of a
            // fade). While both sound, each at 75% (two songs together sound as loud as one), so they don't press against full scale.
            outVolume = listOf(CurvePoint(0f, 1f), CurvePoint(0.1f, 0.75f), CurvePoint(0.9f, 0.75f), CurvePoint(1f, 0f)),
            inVolume = listOf(CurvePoint(0f, 0f), CurvePoint(0.05f, 0.75f), CurvePoint(0.9f, 0.75f), CurvePoint(1f, 1f)),
            // Bass: the outgoing song's halved, then gone at the end; the incoming one's held back, then all of it at the end.
            outBass = listOf(CurvePoint(0f, 1f), CurvePoint(0.1f, 0.5f), CurvePoint(0.88f, 0.5f), CurvePoint(0.96f, 0f), CurvePoint(1f, 0f)),
            inBass = listOf(CurvePoint(0f, 0f), CurvePoint(0.88f, 0f), CurvePoint(0.96f, 1f), CurvePoint(1f, 1f)),
        )
    }

    companion object {
        /**
         * The speed that brings the outgoing song's beats onto the incoming one's: the ratio of their tempi, or of one
         * to twice or half the other (85 and 170 are the same beat), whichever is nearest to 1. Null when the tempi
         * aren't both known or are too far apart to bring together unheard (more than 12%).
         */
        fun matchSpeed(outgoing: SongAnalysis?, incoming: SongAnalysis?): Float? {
            val a = outgoing?.bpm ?: return null
            val b = incoming?.bpm ?: return null
            // Beats can only be lined up where both songs' beats were found: a tempo alone isn't a grid.
            if (outgoing.beatMs == null || incoming.beatMs == null) return null
            val r = listOf(b / a, 2 * b / a, b / (2 * a)).minByOrNull { kotlin.math.abs(it - 1f) } ?: return null
            return r.takeIf { kotlin.math.abs(it - 1f) <= 0.12f }
        }

        /** [bars] of four beats at [bpm] (eight seconds a bar's worth when the tempo isn't known). */
        fun barsMs(bars: Int, bpm: Float?): Long = if (bpm != null && bpm > 40f) (bars * 4 * 60_000.0 / bpm).toLong() else bars * 1_000L

        /**
         * The automatic transition between two measured songs: the incoming one from where its sound really begins
         * (past any silence), the outgoing letting go where its own sound starts to fall away near its end, over
         * eight bars at its tempo, landed on its beats.
         */
        fun auto(outgoing: SongAnalysis?, incoming: SongAnalysis?, outgoingMs: Long): Transition {
            // Eight bars of the tempo it's mixed at: the incoming song's when the beats are matched.
            val speed = matchSpeed(outgoing, incoming)
            val length = barsMs(8, (if (speed != null) incoming?.bpm else null) ?: outgoing?.bpm ?: incoming?.bpm).coerceIn(4_000, 24_000)
            val inStart = incoming?.let { a -> firstSound(a) } ?: 0L
            var outStart = (outgoingMs - length - 2_000).coerceAtLeast(0)
            if (outgoing != null) {
                // Where it falls away for good near the end: the last moment it's still at a third of its loudness.
                val loud = outgoing.envelope.indices.lastOrNull { outgoing.envelope[it] > 0.33f }?.let { it.toLong() * outgoing.stepMs }
                if (loud != null) outStart = (loud - length).coerceIn(0, (outgoingMs - length).coerceAtLeast(0))
                outStart = onBeat(outStart, outgoing)
            }
            return Transition(outStart, onBeat(inStart, incoming), length, speed = speed ?: 1f, voices = true)
        }

        /** Where a song's sound begins in earnest: the first moment at a tenth of its loudness. */
        private fun firstSound(a: SongAnalysis): Long = (a.envelope.indexOfFirst { it > 0.1f }.coerceAtLeast(0)).toLong() * a.stepMs

        /** [ms] moved to the nearest beat of [a] (as it is, when its beats aren't known). */
        fun onBeat(ms: Long, a: SongAnalysis?): Long {
            val bpm = a?.bpm ?: return ms
            val first = a.beatMs ?: return ms
            val period = 60_000.0 / bpm
            val n = kotlin.math.round((ms - first) / period)
            return (first + n * period).toLong().coerceAtLeast(0)
        }
    }
}

/**
 * A turntable switched off: the sound that comes in is played back again at a speed that falls from 1 towards 0 (its
 * pitch with it), always from what was heard a moment ago, so it trails behind the song as the tape drags. One for the
 * outgoing song; [clear] at the start of each transition.
 */
class TapeBrake(rate: Int) {
    private val size = rate * 8
    private val buf = FloatArray(size * 2)
    private var written = 0L
    private var at = 0.0

    fun clear() { buf.fill(0f); written = 0; at = 0.0 }

    /** [x] (stereo, [frames] frames) replaced by itself played at speeds going from [from] to [to] across it. */
    fun process(x: FloatArray, frames: Int, from: Float, to: Float) {
        for (i in 0 until frames) {
            val w = ((written + i) % size).toInt()
            buf[w * 2] = x[i * 2]; buf[w * 2 + 1] = x[i * 2 + 1]
        }
        val end = written + frames
        // Not slowed yet, and not behind: the sound goes through as it is.
        if (from >= 1f && to >= 1f && at >= written) { written = end; at = end.toDouble(); return }
        if (at < written) at = written.toDouble()
        for (i in 0 until frames) {
            val r = from + (to - from) * i / frames
            val i0 = at.toLong().coerceAtMost(end - 1)
            val i1 = (i0 + 1).coerceAtMost(end - 1)
            val f = (at - i0).toFloat().coerceIn(0f, 1f)
            for (ch in 0 until 2) {
                val a = buf[(i0 % size).toInt() * 2 + ch]
                val b = buf[(i1 % size).toInt() * 2 + ch]
                x[i * 2 + ch] = a + (b - a) * f
            }
            at += r
        }
        written = end
    }
}

/**
 * One song's sound through a transition: its three bands (low shelf at 180 Hz, a bell at 1 kHz, a high shelf at
 * 5 kHz), a low-pass and a high-pass, and an echo; each set afresh for every block mixed (a fiftieth of a second).
 */
class Deck(private val rate: Int) {
    private val low = Array(2) { Biquad() }
    private val mid = Array(2) { Biquad() }
    private val high = Array(2) { Biquad() }
    private val lp = Array(2) { Biquad() }
    private val hp = Array(2) { Biquad() }
    private var lowOn = false; private var midOn = false; private var highOn = false; private var lpOn = false; private var hpOn = false
    private val delay = FloatArray(rate * 2 * 2)
    private var delayAt = 0
    private var echoFrames = 0
    private val random = java.util.Random(7)

    fun set(bands: FloatArray, lowPass: Float?, highPass: Float?, echoMs: Float?) {
        lowOn = bands[0] < -0.1f; midOn = bands[1] < -0.1f; highOn = bands[2] < -0.1f
        if (lowOn) low.forEach { it.lowShelf(180.0, bands[0].toDouble(), rate) }
        if (midOn) mid.forEach { it.peaking(1_000.0, 0.8, bands[1].toDouble(), rate) }
        if (highOn) high.forEach { it.highShelf(5_000.0, bands[2].toDouble(), rate) }
        lpOn = lowPass != null && lowPass < 19_000f
        hpOn = highPass != null && highPass > 25f
        if (lpOn) lp.forEach { it.lowPass(lowPass!!.toDouble(), rate) }
        if (hpOn) hp.forEach { it.highPass(highPass!!.toDouble(), rate) }
        echoFrames = echoMs?.let { (it * rate / 1000).toInt().coerceIn(1, delay.size / 2 - 1) } ?: 0
    }

    /**
     * Shapes [frames] stereo frames of [x] in place, then scales them by a gain going from [from] to [to] across them
     * (so a fade has no steps in it); [noise] adds that much hiss.
     */
    fun process(x: FloatArray, frames: Int, from: Float, to: Float, noise: Float) {
        for (i in 0 until frames) {
            val gain = from + (to - from) * i / frames
            for (ch in 0 until 2) {
                val k = i * 2 + ch
                var s = x[k]
                if (lowOn) s = low[ch].run(s)
                if (midOn) s = mid[ch].run(s)
                if (highOn) s = high[ch].run(s)
                if (lpOn) s = lp[ch].run(s)
                if (hpOn) s = hp[ch].run(s)
                if (noise > 0f) s += (random.nextFloat() * 2 - 1) * noise
                s *= gain
                // The echo: what was heard three-eighths of a beat ago, softer each time round, carrying on as the song goes.
                if (echoFrames > 0) {
                    val at = ((delayAt - echoFrames + delay.size / 2) % (delay.size / 2)) * 2 + ch
                    val back = delay[at]
                    delay[delayAt * 2 + ch] = s + back * 0.45f
                    s += back * 0.6f
                }
                x[k] = s
            }
            if (echoFrames > 0) delayAt = (delayAt + 1) % (delay.size / 2)
        }
    }

    fun clear() {
        listOf(low, mid, high, lp, hp).forEach { a -> a.forEach { it.clear() } }
        delay.fill(0f); delayAt = 0
    }
}

/** One second-order filter (Robert Bristow-Johnson's cookbook), in transposed direct form II. */
class Biquad {
    private var b0 = 1.0; private var b1 = 0.0; private var b2 = 0.0; private var a1 = 0.0; private var a2 = 0.0
    private var z1 = 0.0; private var z2 = 0.0

    fun run(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y.toFloat()
    }

    fun clear() { z1 = 0.0; z2 = 0.0 }

    private fun set(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        this.b0 = b0 / a0; this.b1 = b1 / a0; this.b2 = b2 / a0; this.a1 = a1 / a0; this.a2 = a2 / a0
    }

    /** Its coefficients as the cookbook gives them (normalised by a0 here). */
    fun coefficients(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) = set(b0, b1, b2, a0, a1, a2)

    fun lowPass(f: Double, rate: Int, q: Double = 0.707) {
        val w = 2 * PI * f.coerceIn(10.0, rate * 0.45) / rate; val al = sin(w) / (2 * q); val c = cos(w)
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun highPass(f: Double, rate: Int, q: Double = 0.707) {
        val w = 2 * PI * f.coerceIn(10.0, rate * 0.45) / rate; val al = sin(w) / (2 * q); val c = cos(w)
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + al, -2 * c, 1 - al)
    }

    fun peaking(f: Double, q: Double, db: Double, rate: Int) {
        val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val al = sin(w) / (2 * q); val c = cos(w)
        set(1 + al * a, -2 * c, 1 - al * a, 1 + al / a, -2 * c, 1 - al / a)
    }

    fun lowShelf(f: Double, db: Double, rate: Int) {
        val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val c = cos(w); val al = sin(w) / 2 * sqrt(2.0); val s = 2 * sqrt(a) * al
        set(a * ((a + 1) - (a - 1) * c + s), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - s),
            (a + 1) + (a - 1) * c + s, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - s)
    }

    fun highShelf(f: Double, db: Double, rate: Int) {
        val a = 10.0.pow(db / 40); val w = 2 * PI * f / rate; val c = cos(w); val al = sin(w) / 2 * sqrt(2.0); val s = 2 * sqrt(a) * al
        set(a * ((a + 1) + (a - 1) * c + s), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - s),
            (a + 1) - (a - 1) * c + s, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - s)
    }
}
