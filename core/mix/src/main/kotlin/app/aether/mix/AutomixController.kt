package app.aether.mix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Automix DJ: the queue's next song brought in as a DJ would, live, for any two songs that follow each other (not
 * only a playlist's, planned beforehand). Three steps:
 *
 * 1. Each song is read: its tempo and beat grid, and its loudness through time (RMS, in dB, smoothed over a bar).
 *    From that, where the intro ends (the first moment it holds its full loudness for four bars) and where the outro
 *    begins (the last moment it did).
 * 2. The transition is placed on the bar lines: the outgoing song lets go on the downbeat where its outro begins; the
 *    incoming one starts on one of its own downbeats, chosen so that its intro ends exactly as the transition does.
 *    Tempi within 12% are brought together (the outgoing song stretched, its pitch kept), so the beats fall together.
 * 3. Through the transition, equal-power gains (cos and sin of a quarter turn: their powers always add up to one, so
 *    the loudness holds steady) and, on the outgoing song, a low-shelf biquad that takes its bass away during the
 *    first half, so the two bass lines never sound together.
 *
 * The old engine (fixed-length crossfade and the playlists' own transitions) stays as it was, chosen in Settings.
 */
object AutomixController {
    /** What the reading found in one song. All times in ms into the song. */
    data class Shape(
        val bpm: Float?,
        /** The first downbeat (bar 1, beat 1). */
        val firstBeatMs: Long,
        val beatLengthMs: Double,
        /** Where the intro ends: the first bar at full loudness, held. */
        val introEndMs: Long,
        /** Where the outro begins: the bar after the last one at full loudness. */
        val outroStartMs: Long,
        /** The song's reference loudness (its loud parts), in dB below its loudest moment. */
        val referenceDb: Float,
    ) {
        val barMs: Double get() = beatLengthMs * 4

        /** [ms] moved to the nearest downbeat (a bar line). */
        fun onBar(ms: Long): Long = (firstBeatMs + round((ms - firstBeatMs) / barMs) * barMs).toLong().coerceAtLeast(0)

        /** [ms] moved to the nearest beat. */
        fun onBeat(ms: Long): Long = (firstBeatMs + round((ms - firstBeatMs) / beatLengthMs) * beatLengthMs).toLong().coerceAtLeast(0)
    }

    /** Below its reference loudness by more than this, a bar is a quiet one (intro, outro, a break). */
    const val QuietDb = 4.5f
    /** How many bars at full loudness make a song's body (not a passing hit). */
    const val HoldBars = 4
    /** How far the outgoing song's bass goes down at the shelf's deepest. */
    const val BassCutDb = -30f
    /** Where the low shelf sits: under it, the kick and the bass line. */
    const val ShelfHz = 180.0

    /** Without a tempo, a "bar" for the plan is two seconds. */
    private const val PlainBarMs = 2_000.0

    /** Reads a song. Null when there's nothing to read. */
    fun shape(a: SongAnalysis): Shape? {
        if (a.envelope.isEmpty() || a.durationMs <= 0) return null
        val beat = a.bpm?.takeIf { it > 40f }?.let { 60_000.0 / it }
        val first = if (beat != null) (a.beatMs ?: 0L) else 0L
        val bar = beat?.times(4) ?: PlainBarMs
        // RMS (the analysis's envelope is the RMS of each 50 ms, 1 at the loudest) to dB, smoothed over half a bar.
        val db = FloatArray(a.envelope.size) { 20f * log10(a.envelope[it].coerceAtLeast(1e-4f)) }
        val win = (bar / 2 / a.stepMs).toInt().coerceAtLeast(1)
        val smooth = movingAverage(db, win)
        // The reference: how loud its loud parts are (the 80th percentile), so "full loudness" is the song's own.
        val sorted = smooth.sorted()
        val ref = sorted[(sorted.size * 0.8).toInt().coerceAtMost(sorted.lastIndex)]
        val loud = BooleanArray(smooth.size) { smooth[it] >= ref - QuietDb }
        val hold = (HoldBars * bar / a.stepMs).toInt().coerceAtLeast(1)
        // Steps whose next [hold] steps are all (or nearly all) loud.
        fun heldFrom(i: Int): Boolean {
            if (i + hold > loud.size) return false
            var n = 0
            for (j in i until i + hold) if (loud[j]) n++
            return n >= hold * 0.9
        }
        val introStep = (0 until loud.size).firstOrNull { heldFrom(it) } ?: 0
        // The outro begins where the last held stretch of loudness runs out.
        val outroStep = (loud.size - hold downTo 0).firstOrNull { heldFrom(it) }?.let { i ->
            var j = i
            while (j < loud.size && loud[j]) j++
            j
        } ?: loud.size
        val shape0 = Shape(a.bpm, first, beat ?: (PlainBarMs / 4), 0, 0, ref)
        val intro = if (beat != null) shape0.onBar(introStep.toLong() * a.stepMs) else introStep.toLong() * a.stepMs
        val outro = if (beat != null) shape0.onBar(outroStep.toLong() * a.stepMs) else outroStep.toLong() * a.stepMs
        return shape0.copy(introEndMs = intro.coerceAtMost(a.durationMs), outroStartMs = outro.coerceIn(intro, a.durationMs))
    }

    /** The plan for one change of song, as the player carries it out ([Transition], marked [Transition.automix]). */
    fun plan(outgoing: SongAnalysis?, incoming: SongAnalysis?, outgoingMs: Long): Transition? {
        if (outgoingMs < 20_000) return null
        val a = outgoing?.let(::shape)
        val b = incoming?.let(::shape)
        if (a == null || b == null) return plain(outgoingMs, b)
        // Beatmatching, as the big players' automix does it: the two tempi meet halfway (each song moves the same ratio,
        // the outgoing one up or down to the meeting tempo and the incoming one the other way), so neither is bent far.
        val ratio = Transition.matchSpeed(outgoing, incoming)
        val speed = ratio?.let { sqrt(it.toDouble()).toFloat() }
        val inSpeed = ratio?.let { 1f / sqrt(it.toDouble()).toFloat() } ?: 1f
        // The mix's bar, as heard: the incoming song's at the meeting tempo (the outgoing one's, unmatched).
        val mixBar = if (ratio != null) b.barMs / inSpeed else a.barMs
        // How many bars there's room for: what's left of the outgoing song from its outro, and the incoming one's intro.
        val outroBars = ((outgoingMs - a.outroStartMs) / a.barMs).toInt()
        val introBars = (b.introEndMs / b.barMs).toInt()
        val bars = listOf(16, 8, 4).firstOrNull { it <= maxOf(outroBars, 4) && (it <= introBars || introBars < 4 && it <= 8) } ?: 4
        val length = (bars * mixBar).toLong()
        // Of the outgoing song, the overlap takes the transition's length at its meeting speed (whole bars of its own;
        // twice as many when its tempo is double the other's).
        val used = (length * (speed ?: 1f)).toLong()
        // The outgoing song lets go on the downbeat where its outro begins; earlier, a bar at a time, if that runs past its end.
        var out = a.onBar(a.outroStartMs)
        while (out + used > outgoingMs - 500 && out > a.barMs) out = (out - a.barMs).toLong()
        if (out + used > outgoingMs) out = (outgoingMs - used).coerceAtLeast(0)
        // The beat-aligned cue: the incoming song's downbeat [bars] bars before its intro ends (its first downbeat when
        // the intro is shorter), so the intro's end, its drop, lands on the transition's last bar line.
        val cue = if (introBars >= bars) b.onBar((b.introEndMs - bars * b.barMs).toLong()) else b.firstBeatMs
        val made = Transition(
            outStartMs = out,
            inStartMs = cue.coerceAtLeast(0),
            lengthMs = length,
            volume = VolumeCurve.Smooth,
            eq = EqMove.None,
            filter = FilterMove.None,
            speed = speed ?: 1f,
            inSpeed = inSpeed,
            beatMs = if (ratio != null || b.bpm != null) b.beatLengthMs.toFloat() else 0f,
            automatic = true,
            automix = true,
            note = "Automix DJ · $bars barras" + (if (speed != null && speed != 1f) " · ritmos sincronizados" else "") +
                " · sale en ${out / 1000}s, entra desde ${cue / 1000}s",
        )
        // The outgoing song's tempo ramps to the meeting one over the first bar ([outSpeed]); a ramp takes in more (or
        // less) of the song than the meeting tempo would, so it lets go that much earlier (or later) and its downbeats
        // land on the incoming one's from the ramp's end on: out' = out − R·(1 − s)/2, R the ramp, s its speed.
        val ramp = rampMs(made)
        return if (ramp <= 0) made else made.copy(outStartMs = (out - ramp * (1 - made.speed) / 2).toLong().coerceAtLeast(0))
    }

    /** How long the outgoing song's tempo takes to reach the meeting tempo, from the transition's start (0: no ramp). */
    fun rampMs(t: Transition): Long {
        if (!t.automix || t.speed == 1f || t.beatMs <= 0f) return 0
        return minOf(t.beatMs * 4 / t.inSpeed, t.lengthMs / 4f).toLong()
    }

    /**
     * The outgoing song's speed [intoMs] into the transition: rising (or falling) in a straight line from its own to the
     * meeting tempo over [rampMs], then held — its speed automation, so the tempo never jumps.
     */
    fun outSpeed(t: Transition, intoMs: Long): Float {
        val r = rampMs(t)
        if (r <= 0) return t.speed
        val q = (intoMs.toFloat() / r).coerceIn(0f, 1f)
        return 1f + (t.speed - 1f) * q
    }

    /** Without the outgoing song's reading: eight seconds before its end, the incoming one from its first beat. */
    private fun plain(outgoingMs: Long, b: Shape?): Transition {
        val length = 8_000L
        return Transition(
            outStartMs = (outgoingMs - length - 1_000).coerceAtLeast(0),
            inStartMs = b?.firstBeatMs ?: 0L,
            lengthMs = length,
            volume = VolumeCurve.Smooth,
            eq = EqMove.None,
            filter = FilterMove.None,
            automatic = true,
            automix = true,
            note = "Automix DJ · sin medir: 8 s",
        )
    }

    // --- The curves ---------------------------------------------------------------------------------

    /** The outgoing song's gain at [p] (0 to 1 through the transition): cos(p·π/2). */
    fun outGain(p: Float): Float = cos(p.coerceIn(0f, 1f) * (PI.toFloat() / 2))

    /** The incoming song's: sin(p·π/2). outGain² + inGain² = 1 at every p: the power holds steady. */
    fun inGain(p: Float): Float = sin(p.coerceIn(0f, 1f) * (PI.toFloat() / 2))

    /**
     * How far the outgoing song's low shelf is down at [p], in dB: from 0 to [BassCutDb] over the first half, on a
     * smoothstep (no corner where it starts or where it lands), and held there to the end.
     */
    fun outBassDb(p: Float): Float {
        val t = (p / 0.5f).coerceIn(0f, 1f)
        return BassCutDb * (t * t * (3 - 2 * t)) + 0f // + 0: never minus zero
    }

    private fun movingAverage(x: FloatArray, win: Int): FloatArray {
        val out = FloatArray(x.size)
        var sum = 0.0
        val half = win / 2
        // Centered window, its sum carried along.
        for (i in 0 until minOf(half, x.size)) sum += x[i]
        var lo = 0
        var hi = minOf(half, x.size)
        for (i in x.indices) {
            while (hi < x.size && hi <= i + half) { sum += x[hi]; hi++ }
            while (lo < i - half) { sum -= x[lo]; lo++ }
            out[i] = (sum / (hi - lo)).toFloat()
        }
        return out
    }
}

/**
 * One song's sound through an Automix DJ transition: its gain on the equal-power curve and, for the outgoing song,
 * a low-shelf biquad (RBJ cookbook, S = 1) per channel that takes its bass down. The gain moves sample by sample from
 * one buffer's start to its end; the shelf's coefficients each buffer (a few ms: no steps heard). Stereo, interleaved.
 */
class AutomixVoice(private val rate: Int) {
    private val shelf = Array(2) { Biquad() }
    private var shelfDb = 0f

    fun clear() { shelf.forEach { it.clear() }; shelfDb = 0f }

    /** [frames] stereo frames of [x], in place: the gain from [g0] to [g1], the shelf at [bassDb] (0: not touched). */
    fun process(x: FloatArray, frames: Int, g0: Float, g1: Float, bassDb: Float) {
        val shelving = bassDb < -0.05f
        if (shelving && kotlin.math.abs(bassDb - shelfDb) > 0.05f) {
            shelf.forEach { it.lowShelf(AutomixController.ShelfHz, bassDb.toDouble(), rate) }
            shelfDb = bassDb
        }
        for (i in 0 until frames) {
            val g = g0 + (g1 - g0) * i / frames
            for (ch in 0..1) {
                val k = i * 2 + ch
                val y = if (shelving) shelf[ch].run(x[k]) else x[k]
                x[k] = y * g
            }
        }
    }
}

/** The RBJ low shelf: [db] (negative takes the lows down) below [f] Hz, shelf slope 1. */
fun Biquad.lowShelf(f: Double, db: Double, rate: Int) {
    val a = 10.0.pow(db / 40)
    val w = 2 * PI * f.coerceIn(10.0, rate * 0.45) / rate
    val c = cos(w)
    // alpha = sin(w)/2 · sqrt((A + 1/A)(1/S − 1) + 2), with S = 1.
    val al = sin(w) / 2 * sqrt(2.0)
    val sa = 2 * sqrt(a) * al
    coefficients(
        a * ((a + 1) - (a - 1) * c + sa),
        2 * a * ((a - 1) - (a + 1) * c),
        a * ((a + 1) - (a - 1) * c - sa),
        (a + 1) + (a - 1) * c + sa,
        -2 * ((a - 1) + (a + 1) * c),
        (a + 1) + (a - 1) * c - sa,
    )
}
