package app.aether.mix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Plays sound faster or slower without changing its pitch (WSOLA: waveform-similarity overlap-add). The sound is cut
 * into pieces 2048 frames long (43 ms at 48 kHz) laid down every 1024 frames, each one cross-faded into the last;
 * to go [speed] times as fast, the pieces are taken from the input [speed] × 1024 frames apart, each nudged (within
 * 8 ms) to where it best continues the piece before, so the waves join without a seam.
 *
 * The first 1024 frames come out exactly as they went in, so starting to stretch mid-song makes no click.
 * Interleaved stereo (or [channels]) in and out; one instance per stretch.
 */
class Stretcher(speed: Double, private val channels: Int = 2) {
    /** How fast now: it may change between feeds (a glide back to the song's own tempo), from the next piece on. */
    @Volatile var speed: Double = speed
    private val n = 2048
    private val hop = n / 2
    private val tolerance = 384
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }

    // The input, from frame [base] on (frames before it are let go once no piece can reach back to them).
    private var input = FloatArray(n * channels * 8)
    private var base = 0L
    private var inFrames = 0L          // frames fed so far, counted from the start
    // Where the last piece was taken from, and where the next one is aimed, in input frames.
    private var last = 0L
    private var pieces = 0L
    // What's been laid down and not yet given out: [ready] frames complete, then the tail of the last piece.
    private val acc = FloatArray(n * channels * 2)
    private var ready = 0
    private var started = false
    private val out = ArrayDeque<Float>()

    /** Frames that can be given out now. */
    val available: Int get() = out.size / channels

    fun feed(x: FloatArray, frames: Int) {
        val need = ((inFrames + frames - base) * channels).toInt()
        if (need > input.size) {
            // Let go of what no piece can reach any more, then grow if still short.
            val keepFrom = (minOf(last, aim()) - tolerance - 1).coerceAtLeast(base)
            val drop = ((keepFrom - base) * channels).toInt()
            if (drop > 0) {
                input.copyInto(input, 0, drop, ((inFrames - base) * channels).toInt())
                base = keepFrom
            }
            val still = ((inFrames + frames - base) * channels).toInt()
            if (still > input.size) input = input.copyOf(maxOf(still, input.size * 2))
        }
        x.copyInto(input, ((inFrames - base) * channels).toInt(), 0, frames * channels)
        inFrames += frames
        make()
    }

    /** Where the next piece is aimed: [speed] × hop past the previous aim (the speed of each piece as it was then). */
    private var aimAt = 0.0
    private fun aim(): Long = aimAt.roundToInt().toLong()

    private fun sample(frame: Long, ch: Int) = input[((frame - base) * channels).toInt() + ch]

    /** Lays down every piece the input now reaches. */
    private fun make() {
        if (!started) {
            if (inFrames < n) return
            // The first piece: its first half as it is, its second half fading out, for the next to fade into.
            for (i in 0 until hop) for (ch in 0 until channels) out.addLast(sample(i.toLong(), ch))
            for (i in 0 until hop) for (ch in 0 until channels) acc[i * channels + ch] = sample((hop + i).toLong(), ch) * window[hop + i]
            last = 0; pieces = 1; started = true
            aimAt = hop * speed
        }
        while (true) {
            val target = aim()
            val natural = last + hop
            // Enough input for the farthest piece that might be chosen.
            if (target + tolerance + n > inFrames || natural + hop > inFrames) return
            // The piece that best continues the last: compare its first half with what naturally followed the last piece.
            var best = target
            var bestScore = Double.NEGATIVE_INFINITY
            val from = (target - tolerance).coerceAtLeast(base + 0)
            var s = from
            while (s <= target + tolerance) {
                var score = 0.0
                var i = 0
                while (i < hop) {
                    var m = 0f; var c = 0f
                    for (ch in 0 until channels) { m += sample(s + i, ch); c += sample(natural + i, ch) }
                    score += m * c
                    i += 4
                }
                if (score > bestScore) { bestScore = score; best = s }
                s += 2
            }
            // Its first half joins the tail of the last; its second half is the next tail.
            for (i in 0 until hop) for (ch in 0 until channels) {
                val v = acc[i * channels + ch] + sample(best + i, ch) * window[i]
                out.addLast(v)
            }
            for (i in 0 until hop) for (ch in 0 until channels) acc[i * channels + ch] = sample(best + hop + i, ch) * window[hop + i]
            last = best
            pieces++
            aimAt += hop * speed
        }
    }

    /** Gives out up to [frames] frames into [into]; answers how many. */
    fun pull(into: FloatArray, frames: Int): Int {
        val take = minOf(frames, available)
        for (k in 0 until take * channels) into[k] = out.removeFirst()
        return take
    }
}
