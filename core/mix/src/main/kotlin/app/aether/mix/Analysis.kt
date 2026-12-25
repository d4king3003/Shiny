package app.aether.mix

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * What a song is made of, measured from its sound: its tempo (BPM) and where its beats fall, its key (as the Camelot
 * wheel names it, "8A", "12B", the way DJs match songs), and its loudness through time, for drawing its wave and for
 * finding where it begins and ends in earnest. Measured, never guessed: a tempo or key the sound doesn't show clearly
 * is left unknown, and then nothing is shown for it.
 */

/** A song's measurements. [envelope] and [bass] are its loudness and its bass's, 0 to 1, every [stepMs]. */
class SongAnalysis(
    val durationMs: Long,
    val bpm: Float?,
    /** Where the first beat falls, in ms; the others follow every 60 000 / bpm. */
    val beatMs: Long?,
    val camelot: String?,
    val keyName: String?,
    val stepMs: Int,
    val envelope: FloatArray,
    val bass: FloatArray,
) {
    /** The loudness at [ms] into the song, 0 to 1. */
    fun loudnessAt(ms: Long): Float = envelope.getOrElse((ms / stepMs).toInt()) { 0f }
    fun bassAt(ms: Long): Float = bass.getOrElse((ms / stepMs).toInt()) { 0f }
}

object Analyzer {
    /** The rate the sound is measured at: enough for the beat, the bass and the notes up to 2 kHz. */
    const val Rate = 11_025
    private const val StepMs = 50

    /** Measures mono samples at [Rate]. */
    fun measure(samples: FloatArray): SongAnalysis {
        val durationMs = samples.size * 1000L / Rate
        val (envelope, bass) = envelopes(samples)
        val (bpm, beat) = tempo(samples)
        val key = key(samples)
        return SongAnalysis(durationMs, bpm, beat, key?.first, key?.second, StepMs, envelope, bass)
    }

    /** Loudness and the bass's loudness (below ~150 Hz), every 50 ms, scaled so the loudest moment is 1. */
    private fun envelopes(x: FloatArray): Pair<FloatArray, FloatArray> {
        val step = Rate * StepMs / 1000
        val n = (x.size + step - 1) / step
        val all = FloatArray(n)
        val low = FloatArray(n)
        // A one-pole low-pass at ~150 Hz, twice, for the bass.
        val k = 1f - exp(-2.0 * PI * 150 / Rate).toFloat()
        var l1 = 0f
        var l2 = 0f
        for (i in 0 until n) {
            var e = 0.0
            var b = 0.0
            val end = minOf(x.size, (i + 1) * step)
            for (j in i * step until end) {
                l1 += k * (x[j] - l1); l2 += k * (l1 - l2)
                e += x[j] * x[j]; b += l2 * l2
            }
            val count = (end - i * step).coerceAtLeast(1)
            all[i] = sqrt(e / count).toFloat(); low[i] = sqrt(b / count).toFloat()
        }
        val top = all.maxOrNull()?.takeIf { it > 0f } ?: 1f
        return FloatArray(n) { all[it] / top } to FloatArray(n) { (low[it] / top).coerceAtMost(1f) }
    }

    /**
     * The tempo: how strongly the sound's onsets (sudden rises across the spectrum) repeat at each period between 70
     * and 180 BPM, leaning gently towards the usual 90 to 130; the beats' place is where the onsets line up best with it.
     * Unknown when no period stands out.
     */
    fun tempo(x: FloatArray): Pair<Float?, Long?> {
        val size = 1024
        val hop = 256
        val frames = (x.size - size) / hop
        if (frames < 200) return null to null
        val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / (size - 1))).toFloat() }
        val re = FloatArray(size)
        val im = FloatArray(size)
        var last = FloatArray(size / 2)
        val onset = FloatArray(frames)
        for (f in 0 until frames) {
            for (i in 0 until size) { re[i] = x[f * hop + i] * window[i]; im[i] = 0f }
            fft(re, im)
            val mag = FloatArray(size / 2) { ln(1f + 10f * sqrt(re[it] * re[it] + im[it] * im[it])) }
            var flux = 0f
            for (b in 1 until size / 2) { val d = mag[b] - last[b]; if (d > 0) flux += d }
            onset[f] = flux
            last = mag
        }
        // Less its running average (about half a second), and only what rises above it.
        val r = 11
        val clean = FloatArray(frames) { i ->
            var s = 0f; var c = 0
            for (j in maxOf(0, i - r)..minOf(frames - 1, i + r)) { s += onset[j]; c++ }
            (onset[i] - s / c).coerceAtLeast(0f)
        }
        val fps = Rate.toDouble() / hop
        val minLag = (60 * fps / 180).toInt()
        val maxLag = (60 * fps / 70).toInt() + 1
        // Out to four times the longest period: a tempo's true beat repeats at every multiple of itself.
        val far = minOf(frames - 1, maxLag * 4 + 2)
        val corr = DoubleArray(far + 2)
        for (lag in minLag..far) {
            var s = 0.0
            for (i in 0 until frames - lag) s += clean[i] * clean[i + lag]
            corr[lag] = s / (frames - lag)
        }
        /**
         * How strongly the sound repeats every two beats of a period, and (half as much) every beat. A rhythm's pattern
         * (reggaeton's 3+3+2 above all) also repeats at three quarters and one and a half of the beat, but music
         * repeats most strongly every two beats (half a bar): counting that, the true beat wins.
         */
        fun comb(lag: Int): Double = corr.getOrElse(lag * 2) { 0.0 } + 0.5 * corr[lag]
        var best = -1
        var bestScore = 0.0
        for (lag in minLag..maxLag) {
            val bpm = 60 * fps / lag
            // A gentle preference for the usual tempi, as a listener has.
            val prior = exp(-0.5 * (log2(bpm / 110.0) / 0.55).let { it * it })
            val score = comb(lag) * prior
            if (score > bestScore) { bestScore = score; best = lag }
        }
        if (best < 0) return null to null
        /**
         * Trap's own pull, the other way: its rolling hi-hats and 3-3-2 kicks repeat strongly every one and a half beats,
         * which sets the tempo at two thirds of itself (a 150 read as 100). The sign of it: a repeat at three quarters of
         * the tempo chosen as strong as the tempo's own, and a clear one at one and a half times it. (Measured on 27 songs of
         * known tempo: the ones read wrong had the first at 1.05 to 1.45 times, every one read right at 0.68 or less.)
         */
        val before = best
        run {
            // Looked at between frames (a frame is a few percent of a beat): the strongest repeat within 3% of a lag.
            fun corrAt(x: Double): Double { val i = x.toInt(); return if (i + 1 >= corr.size || i < 1) 0.0 else corr[i] * (1 - (x - i)) + corr[i + 1] * (x - i) }
            fun around(lag: Double): Double = (-6..6).maxOf { k -> val l = lag * (1 + k * 0.005); corrAt(2 * l) + 0.5 * corrAt(l) }
            val here = around(best.toDouble())
            val slower = around(best * 4.0 / 3)
            val quicker = around(best * 2.0 / 3)
            val tempo = 60 * fps / best
            when {
                tempo < 125 && tempo * 1.5 <= 180 && slower >= here * 0.9 && quicker >= here * 0.4 -> best = (best * 2.0 / 3).roundToInt()
                // Reggaeton's 3+3+2 the other way: its strongest repeat is every three eighths, at four thirds of the beat's tempo
                // (a 97 read as 129), with nothing at one and a half times.
                tempo in 118.0..140.0 && slower >= here * 1.1 && quicker < here * 0.6 -> best = (best * 4.0 / 3).roundToInt()
            }
        }
        // A triplet's pull: the beat at one and a half times the tempo chosen, clearly stronger on its own, is the beat
        // (the preference for middling tempi had pulled it down to two thirds of itself).
        val faster = (best * 2.0 / 3).roundToInt()
        val near = (faster - 2..faster + 2).filter { it >= minLag }.maxByOrNull { comb(it) }
        // (Not after the rule above has moved it: its window would put it straight back.)
        if (best == before && near != null && comb(near) > comb(best) * 1.1) best = near
        val mean = (minLag..maxLag).sumOf { comb(it) } / (maxLag - minLag + 1)
        // A period that barely stands out from the rest isn't a tempo.
        if (comb(best) < mean * 1.35) return null to null
        // The peak's exact place, between frames.
        val a = corr[best - 1]; val b = corr[best]; val c = corr[best + 1]
        val shift = if (a - 2 * b + c != 0.0) 0.5 * (a - c) / (a - 2 * b + c) else 0.0
        val period = best + shift.coerceIn(-0.5, 0.5)
        val bpm = (60 * fps / period).toFloat()
        // Where the beats fall: the phase whose every beat lands on the strongest onsets.
        var phase = 0
        var phaseScore = -1.0
        for (p in 0 until best) {
            var s = 0.0
            var t = p.toDouble()
            while (t < frames) { s += clean[t.roundToInt().coerceAtMost(frames - 1)]; t += period }
            if (s > phaseScore) { phaseScore = s; phase = p }
        }
        return (kotlin.math.round(bpm * 10f) / 10f) to refineBeat(x, phase * hop * 1000.0 / Rate, 60_000.0 / bpm)
    }

    /**
     * The beats' place to within a few milliseconds: the analysis window is a tenth of a second wide, so around each
     * beat found the loudness is looked at every 5 ms, and the beat put where it rises fastest (the middle of those
     * moments over the song, so a few odd ones don't move it).
     */
    private fun refineBeat(x: FloatArray, roughMs: Double, periodMs: Double): Long {
        val step = Rate / 200
        val fine = FloatArray(x.size / step) { i -> var s = 0f; for (j in i * step until (i + 1) * step) s += x[j] * x[j]; sqrt(s / step) }
        val offsets = ArrayList<Double>()
        var t = roughMs
        while (t < fine.size * 5.0 - periodMs) {
            var bestRise = 0f
            var at = Double.NaN
            val from = ((t - 40) / 5).toInt().coerceAtLeast(1)
            val to = ((t + 160) / 5).toInt().coerceAtMost(fine.size - 1)
            for (i in from..to) { val rise = fine[i] - fine[i - 1]; if (rise > bestRise) { bestRise = rise; at = i * 5.0 } }
            if (!at.isNaN()) offsets += at - t
            t += periodMs
        }
        val shift = offsets.sorted().getOrNull(offsets.size / 2) ?: 0.0
        return ((roughMs + shift) % periodMs).roundToInt().toLong()
    }

    /**
     * The key: how much of each of the twelve notes sounds through the song (from about 65 Hz to 2 kHz), compared
     * with how major and minor keys weigh their notes (Temperley's profiles, closer to pop than Krumhansl's); the best fit, as Camelot and by name.
     * Unknown when no key fits clearly.
     */
    fun key(x: FloatArray): Pair<String, String>? {
        val size = 4096
        val window = FloatArray(size) { (0.5 - 0.5 * cos(2 * PI * it / (size - 1))).toFloat() }
        val re = FloatArray(size)
        val im = FloatArray(size)
        val chroma = DoubleArray(12)
        val pcOf = IntArray(size / 2) { b ->
            val f = b.toDouble() * Rate / size
            if (f < 65 || f > 2000) -1 else (((12 * log2(f / 440.0)).roundToInt() + 9) % 12 + 12) % 12
        }
        var at = 0
        var frames = 0
        while (at + size <= x.size) {
            for (i in 0 until size) { re[i] = x[at + i] * window[i]; im[i] = 0f }
            fft(re, im)
            for (b in 1 until size / 2) { val pc = pcOf[b]; if (pc >= 0) chroma[pc] += sqrt(re[b] * re[b] + im[b] * im[b]).toDouble() }
            at += size
            frames++
        }
        if (frames < 20 || chroma.sum() <= 0.0) return null
        val major = doubleArrayOf(5.0, 2.0, 3.5, 2.0, 4.5, 4.0, 2.0, 4.5, 2.0, 3.5, 1.5, 4.0)
        val minor = doubleArrayOf(5.0, 2.0, 3.5, 4.5, 2.0, 4.0, 2.0, 4.5, 3.5, 2.0, 1.5, 4.0)
        var best = Triple(-2.0, 0, true)
        var second = -2.0
        for (tonic in 0 until 12) for ((profile, isMajor) in listOf(major to true, minor to false)) {
            val r = correlation(chroma) { profile[(it - tonic + 12) % 12] }
            if (r > best.first) { second = best.first; best = Triple(r, tonic, isMajor) } else if (r > second) second = r
        }
        val (r, tonic, isMajor) = best
        if (r < 0.45) return null
        return camelot(tonic, isMajor) to name(tonic, isMajor)
    }

    private fun correlation(a: DoubleArray, b: (Int) -> Double): Double {
        val ma = a.average(); val mb = (0 until 12).sumOf(b) / 12
        var num = 0.0; var da = 0.0; var db = 0.0
        for (i in 0 until 12) { val x = a[i] - ma; val y = b(i) - mb; num += x * y; da += x * x; db += y * y }
        return if (da <= 0 || db <= 0) 0.0 else num / sqrt(da * db)
    }

    /** The Camelot wheel: C major is 8B, A minor 8A; a fifth up is one step round. */
    fun camelot(tonic: Int, major: Boolean): String {
        val root = if (major) tonic else (tonic + 3) % 12
        val n = ((root * 7) % 12 + 7) % 12 + 1
        return "$n${if (major) "B" else "A"}"
    }

    private val notes = listOf("Do", "Do♯", "Re", "Mi♭", "Mi", "Fa", "Fa♯", "Sol", "La♭", "La", "Si♭", "Si")
    fun name(tonic: Int, major: Boolean) = "${notes[tonic]} ${if (major) "mayor" else "menor"}"

    /** An in-place radix-2 FFT; [re] and [im] of a power-of-two length. */
    fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            val wr = cos(ang).toFloat(); val wi = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f; var ci = 0f
                for (k in 0 until len / 2) {
                    val ar = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val ai = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k + len / 2] = re[i + k] - ar; im[i + k + len / 2] = im[i + k] - ai
                    re[i + k] += ar; im[i + k] += ai
                    val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr
                }
                i += len
            }
            len = len shl 1
        }
    }

}
