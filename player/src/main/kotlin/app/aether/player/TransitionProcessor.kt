@file:OptIn(UnstableApi::class)

package app.aether.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.aether.mix.Deck
import app.aether.mix.Stretcher
import app.aether.mix.Transition
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * One song's sound through a transition the listener shaped (`core:mix`, the same as on the computer): its bass,
 * mids and highs, its filters, its echo and its volume, as the transition has them at each moment. The outgoing
 * song's player has one ([incoming] false), the incoming song's another. With no transition under way the audio
 * passes through untouched, byte for byte.
 *
 * Where in the transition each buffer is comes from the clock: [Active.startedAt] is when the transition began,
 * on [SystemClock.elapsedRealtime]. 16-bit and float stereo; anything else passes by.
 */
internal class TransitionProcessor(private val incoming: Boolean) : BaseAudioProcessor() {
    /** A transition under way: what it is, and when it began. */
    class Active(val transition: Transition, val startedAt: Long)

    @Volatile var active: Active? = null

    /**
     * How fast the song plays through here, its pitch kept (the same stretcher as on the computer): set while it sounds,
     * from the next piece on, with nothing flushed. The player is told how much was stretched ([mediaDuration]), so its
     * position stays the song's.
     */
    @Volatile var speed: Float = 1f

    private var stretcher: Stretcher? = null
    private var stretched = FloatArray(0)
    // Frames in and out since the last flush, and checkpoints (out, in) since the stretch began: out time to song time.
    private var inFrames = 0L
    private var outFrames = 0L
    private val marksOut = ArrayList<Long>()
    private val marksIn = ArrayList<Long>()
    private val lock = Any()

    /** How much of the song [outputUs] of this processor's output covered (what the player's clock goes by). */
    fun mediaDuration(outputUs: Long): Long = synchronized(lock) {
        if (marksOut.isEmpty() || rate == 0) return outputUs
        val o = outputUs * rate / 1_000_000
        val inF = when {
            o <= marksOut[0] -> o + (marksIn[0] - marksOut[0])
            o >= marksOut.last() -> marksIn.last() + ((o - marksOut.last()) * (stretcher?.speed ?: 1.0)).toLong()
            else -> {
                var hi = marksOut.binarySearch(o).let { if (it >= 0) it else -it - 1 }.coerceIn(1, marksOut.lastIndex)
                val lo = hi - 1
                val span = (marksOut[hi] - marksOut[lo]).coerceAtLeast(1)
                marksIn[lo] + (marksIn[hi] - marksIn[lo]) * (o - marksOut[lo]) / span
            }
        }
        inF * 1_000_000 / rate
    }

    private var rate = 0
    private var channels = 0
    private var encoding = C.ENCODING_INVALID
    private var deck: Deck? = null
    // The outgoing song's tape brake (a transition that brakes), made for the rate of what's playing.
    private var brakeOut: app.aether.mix.TapeBrake? = null
    private var samples = FloatArray(0)
    // Automix DJ's own: equal-power gain and the outgoing song's low shelf.
    private var voice: app.aether.mix.AutomixVoice? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        rate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding
        deck = if (channels == 2) Deck(rate) else null
        brakeOut = if (channels == 2) app.aether.mix.TapeBrake(rate) else null
        voice = if (channels == 2) app.aether.mix.AutomixVoice(rate) else null
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val a = active
        val d = deck
        val sp = speed
        if (stretcher == null && kotlin.math.abs(sp - 1f) > 0.0001f && d != null) synchronized(lock) {
            // The stretch begins here: what came before went through as it was.
            stretcher = Stretcher(sp.toDouble(), 2)
            marksOut += outFrames; marksIn += inFrames
        }
        val st = stretcher
        if ((a == null || d == null) && st == null) {
            val out = replaceOutputBuffer(bytes)
            out.put(inputBuffer); out.flip()
            val frameBytes = (if (encoding == C.ENCODING_PCM_16BIT) 2 else 4) * channels.coerceAtLeast(1)
            inFrames += bytes / frameBytes; outFrames += bytes / frameBytes
            return
        }
        val short = encoding == C.ENCODING_PCM_16BIT
        val frameBytes = (if (short) 2 else 4) * channels
        val inCount = bytes / frameBytes
        if (samples.size < inCount * 2) samples = FloatArray(inCount * 2)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        for (i in 0 until inCount * 2) samples[i] = if (short) input.getShort() / 32768f else input.getFloat()
        // Through the stretcher, at the speed set now: as many frames come out as it gives.
        var frames = inCount
        var buf = samples
        if (st != null) {
            st.speed = sp.toDouble()
            st.feed(samples, inCount)
            frames = st.available
            if (stretched.size < frames * 2) stretched = FloatArray(frames * 2)
            st.pull(stretched, frames)
            buf = stretched
        }
        synchronized(lock) {
            inFrames += inCount; outFrames += frames
            if (st != null) {
                marksOut += outFrames; marksIn += inFrames
                // A long stretch: every other checkpoint let go, the line they draw kept.
                if (marksOut.size > 4_000) { val keep = marksOut.indices.filter { it % 2 == 0 || it == marksOut.lastIndex }; val o = keep.map { marksOut[it] }; val n = keep.map { marksIn[it] }; marksOut.clear(); marksOut += o; marksIn.clear(); marksIn += n }
            }
        }
        val out = replaceOutputBuffer(frames * frameBytes)
        if (a == null || d == null) {
            for (i in 0 until frames * 2) { val y = buf[i].coerceIn(-1f, 1f); if (short) out.putShort((y * 32767f).toInt().toShort()) else out.putFloat(y) }
            input.position(input.limit())
            out.flip(); return
        }
        val samples = buf
        val t = a.transition
        // Where in the transition this buffer starts and ends.
        val length = t.lengthMs.coerceAtLeast(1)
        val p0 = (SystemClock.elapsedRealtime() - a.startedAt).toFloat() / length
        val p1 = p0 + frames * 1000f / rate / length
        val v = voice
        if (t.automix && v != null) {
            // Automix DJ: cos/sin gains (equal power) and, going out, the bass under a low shelf.
            val g0 = if (incoming) app.aether.mix.AutomixController.inGain(p0) else app.aether.mix.AutomixController.outGain(p0)
            val g1 = if (incoming) app.aether.mix.AutomixController.inGain(p1) else app.aether.mix.AutomixController.outGain(p1)
            v.process(samples, frames, g0, g1, if (incoming) 0f else app.aether.mix.AutomixController.outBassDb(p0))
            for (i in 0 until frames * 2) {
                val y = samples[i].coerceIn(-1f, 1f)
                if (short) out.putShort((y * 32767f).toInt().toShort()) else out.putFloat(y)
            }
            input.position(input.limit())
            out.flip()
            return
        }
        val (g0, g1) = if (incoming) t.gains(p0).second to t.gains(p1).second else t.gains(p0).first to t.gains(p1).first
        val bands = t.bands(p0)
        val corners = t.corners(p0)
        if (!incoming && t.brake) brakeOut?.process(samples, frames, t.brakeRate(p0), t.brakeRate(p1))
        if (incoming) d.set(bands.incoming, corners.inLow, corners.inHigh, null)
        else d.set(bands.outgoing, corners.outLow, corners.outHigh, if (t.echo) t.echoMs else null)
        d.process(samples, frames, g0, g1, if (incoming) 0f else t.filter.noise(p0))
        for (i in 0 until frames * 2) {
            val y = samples[i].coerceIn(-1f, 1f)
            if (short) out.putShort((y * 32767f).toInt().toShort()) else out.putFloat(y)
        }
        input.position(input.limit())
        out.flip()
    }

    /** Ends what's under way: the sound passes untouched again. */
    fun clear() {
        active = null
        deck?.clear()
        brakeOut?.clear()
        voice?.clear()
    }

    override fun onFlush() {
        deck?.clear()
        voice?.clear()
        brakeOut?.clear()
        // A seek or another song: the stretch starts afresh (at the speed set) from what comes next.
        synchronized(lock) { stretcher = null; inFrames = 0; outFrames = 0; marksOut.clear(); marksIn.clear() }
    }

    override fun onReset() {
        active = null
        speed = 1f
        synchronized(lock) { stretcher = null; inFrames = 0; outFrames = 0; marksOut.clear(); marksIn.clear() }
        deck = null
        brakeOut = null
        voice = null
        rate = 0; channels = 0; encoding = C.ENCODING_INVALID
    }
}
