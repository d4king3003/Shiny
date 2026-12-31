package app.aether.player.output

import androidx.media3.common.C
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** How a sample is written for the device: 16, 24 (packed in 3 bytes), 32-bit integer, or float. */
internal enum class Pack(val bytes: Int, val label: String) {
    I16(2, "16 bit"), I24(3, "24 bit"), I32(4, "32 bit"), F32(4, "32 bit flotante");
}

/**
 * The samples on their way to a direct output: read in the player's encoding, raised to stereo, put at the
 * device's rate if it needs another, scaled if there's a volume to apply, and written in the device's form.
 *
 * With the same rate and no volume, a 16- or 24-bit song arrives as it was: float holds 24 bits exactly, so
 * the way through float changes no sample. Only a song going down to 16 bits that has more than 16 is dithered.
 */
internal class PcmPath(
    private val inEncoding: Int,
    private val inChannels: Int,
    val inRate: Int,
    val outRate: Int,
    val pack: Pack,
    quality: app.aether.core.model.ResampleQuality = app.aether.core.model.ResampleQuality.Good,
    private val dither: app.aether.core.model.Dither = app.aether.core.model.Dither.Triangular,
) {
    private val resampler = if (inRate != outRate) Resampler(inRate, outRate, quality) else null
    /** Each channel's last rounding error, fed back by the shaped dither. */
    private val err = FloatArray(2)
    private var channel = 0
    /** A volume to apply (1 is none). */
    @Volatile var gain = 1f
    /** Whether any sample had to be dithered or scaled: then it isn't bit-perfect. */
    @Volatile var altered = false
        private set
    val resampling: Boolean get() = resampler != null

    private var floats = FloatArray(0)
    private var out: ByteBuffer = ByteBuffer.allocateDirect(0)
    private var seed = 22222

    private val inBytes = when (inEncoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 2
    }

    fun reset() { resampler?.reset(); carried = 0 }

    /**
     * The bytes of a frame cut in two by the end of the last buffer: the player's buffers needn't end on a frame
     * (FFmpeg's, through Media3, can be 131 070 bytes), so they're kept and joined to the next one.
     */
    private val carry = ByteArray(32)
    private var carried = 0
    private var joined: ByteBuffer = ByteBuffer.allocate(0)

    val inFrameBytes: Int get() = inBytes * inChannels

    /** What the resampler still holds, pushed out with silence (null without one). */
    fun drain(): ByteBuffer? {
        resampler ?: return null
        val zeros = ByteBuffer.allocate(160 * inFrameBytes).order(ByteOrder.LITTLE_ENDIAN)
        return process(zeros)
    }

    /** Takes all of [src] and gives back the device's bytes for it, in a buffer of this path's own (ready to read). */
    fun process(src: ByteBuffer): ByteBuffer {
        val frameBytes = inBytes * inChannels
        val b: ByteBuffer
        if (carried == 0 && src.remaining() % frameBytes == 0) {
            b = src.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        } else {
            val total = carried + src.remaining()
            if (joined.capacity() < total) joined = ByteBuffer.allocate(total * 2)
            joined.clear()
            joined.put(carry, 0, carried)
            joined.put(src.duplicate())
            joined.flip()
            b = joined.order(ByteOrder.LITTLE_ENDIAN)
        }
        val frames = b.remaining() / frameBytes
        if (floats.size < frames * 2) floats = FloatArray(frames * 2)
        for (f in 0 until frames) {
            val l = read(b)
            val r = if (inChannels >= 2) read(b) else l
            for (extra in 2 until inChannels) read(b)
            floats[f * 2] = l
            floats[f * 2 + 1] = r
        }
        // All of src is taken: what's left of a frame waits for the next buffer.
        carried = b.remaining()
        b.get(carry, 0, carried)
        src.position(src.limit())
        var data = floats
        var count = frames
        resampler?.let { rs -> val (d, n) = rs.process(floats, frames); data = d; count = n }
        val g = gain
        if (g != 1f) altered = true
        val need = count * 2 * pack.bytes
        if (out.capacity() < need) out = ByteBuffer.allocateDirect(need * 2).order(ByteOrder.LITTLE_ENDIAN)
        out.clear()
        for (i in 0 until count * 2) { channel = i and 1; write(if (g == 1f) data[i] else data[i] * g) }
        out.flip()
        return out
    }

    private fun read(b: ByteBuffer): Float = when (inEncoding) {
        C.ENCODING_PCM_FLOAT -> b.float
        C.ENCODING_PCM_32BIT -> b.int / 2147483648f
        C.ENCODING_PCM_24BIT -> {
            val v = (b.get().toInt() and 0xFF) or ((b.get().toInt() and 0xFF) shl 8) or (b.get().toInt() shl 16)
            v / 8388608f
        }
        else -> b.short / 32768f
    }

    private fun write(x0: Float) {
        val x = if (x0.isFinite()) x0 else 0f
        when (pack) {
            Pack.F32 -> out.putFloat(x.coerceIn(-1f, 1f))
            Pack.I32 -> {
                val v = (x.toDouble() * 2147483648.0).coerceIn(-2147483648.0, 2147483647.0)
                out.putInt(v.toLong().toInt())
            }
            Pack.I24 -> {
                val v = (x * 8388608f).roundToInt().coerceIn(-8388608, 8388607)
                out.put(v.toByte()); out.put((v shr 8).toByte()); out.put((v shr 16).toByte())
            }
            Pack.I16 -> {
                val s = x * 32768f
                val v = if (s == floor(s)) { err[channel] = 0f; s.toInt() } else {
                    altered = true
                    when (dither) {
                        // The lost bits cut off.
                        app.aether.core.model.Dither.None -> s.roundToInt()
                        // Triangular noise of one step: the lost bits become noise, not distortion.
                        app.aether.core.model.Dither.Triangular -> (s + rand() - rand()).roundToInt()
                        // The same, with each rounding's error taken off the next sample: the noise moves up, away from
                        // the middle frequencies the ear hears best.
                        app.aether.core.model.Dither.Shaped -> {
                            val want = s - err[channel]
                            val r = (want + rand() - rand()).roundToInt()
                            err[channel] = (r - want).coerceIn(-2f, 2f)
                            r
                        }
                    }
                }
                out.putShort(v.coerceIn(-32768, 32767).toShort())
            }
        }
    }

    private fun rand(): Float {
        seed = seed * 1103515245 + 12345
        return ((seed ushr 9) and 0x7FFFFF) / 8388608f
    }
}

/**
 * From one rate to another: a band-limited (Kaiser-windowed sinc) interpolator, 16, 32 or 64 zero-crossings each side (by quality),
 * its filter read from a table of 512 phases with linear interpolation between them. Stereo, interleaved.
 */
internal class Resampler(inRate: Int, outRate: Int, quality: app.aether.core.model.ResampleQuality = app.aether.core.model.ResampleQuality.Good) {
    private val step = inRate.toDouble() / outRate
    private val zeros = quality.zeros
    private val phases = 512
    private val taps = zeros * 2
    // Below the lower of the two Nyquists, with a little room for the filter's slope.
    private val cutoff = min(1.0, outRate.toDouble() / inRate) * quality.cutoff
    private val table = FloatArray((phases + 1) * taps).also { t ->
        val beta = quality.beta
        val i0b = bessel0(beta)
        for (p in 0..phases) for (j in 0 until taps) {
            val d = p.toDouble() / phases + (zeros - 1) - j
            val x = d / zeros
            val w = if (abs(x) >= 1) 0.0 else bessel0(beta * sqrt(1 - x * x)) / i0b
            val s = if (d == 0.0) 1.0 else sin(PI * cutoff * d) / (PI * cutoff * d)
            t[p * taps + j] = (cutoff * s * w).toFloat()
        }
    }
    private var buf = FloatArray(4096 * 2)
    private var frames = 0
    private var pos = 0.0
    private var out = FloatArray(0)

    init { reset() }

    fun reset() {
        java.util.Arrays.fill(buf, 0f)
        frames = zeros
        pos = zeros.toDouble()
    }

    /** Resamples [n] frames of [input]; the result is valid only until the next call. */
    fun process(input: FloatArray, n: Int): Pair<FloatArray, Int> {
        if (buf.size < (frames + n) * 2) buf = buf.copyOf(((frames + n) * 2) * 2)
        System.arraycopy(input, 0, buf, frames * 2, n * 2)
        frames += n
        val maxOut = ((frames - pos) / step).toInt() + 2
        if (out.size < maxOut * 2) out = FloatArray(maxOut * 2)
        var made = 0
        while (true) {
            val base = floor(pos).toInt()
            if (base + zeros >= frames) break
            val frac = pos - base
            val ph = frac * phases
            val p0 = ph.toInt().coerceAtMost(phases - 1)
            val mix = (ph - p0).toFloat()
            var l = 0f
            var r = 0f
            val first = base - zeros + 1
            val t0 = p0 * taps
            val t1 = t0 + taps
            for (j in 0 until taps) {
                val h = table[t0 + j] + (table[t1 + j] - table[t0 + j]) * mix
                val k = (first + j) * 2
                l += buf[k] * h
                r += buf[k + 1] * h
            }
            out[made * 2] = l
            out[made * 2 + 1] = r
            made++
            pos += step
        }
        // What the filter can no longer reach goes.
        val drop = (floor(pos).toInt() - zeros + 1).coerceAtLeast(0)
        if (drop > 0) {
            System.arraycopy(buf, drop * 2, buf, 0, (frames - drop) * 2)
            frames -= drop
            pos -= drop
        }
        return out to made
    }

    private fun bessel0(x: Double): Double {
        var sum = 1.0
        var term = 1.0
        var k = 1
        while (term > 1e-12 * sum) {
            term *= (x / (2 * k)) * (x / (2 * k))
            sum += term
            k++
        }
        return sum
    }
}
