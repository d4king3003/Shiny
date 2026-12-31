package app.aether.player

import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.aether.core.model.ReplayGainTags
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Replay Gain: the song's samples scaled by its file's gain, first in the chain. At 1 (off, or a song asked to stay
 * untouched) every byte passes as it came. A new gain is reached over a few milliseconds, so it never clicks.
 */
@UnstableApi
internal class ReplayGainProcessor : BaseAudioProcessor() {
    /** The gain wanted now (linear). From any thread. */
    @Volatile var gain = 1f
    private var now = 1f
    private var encoding = C.ENCODING_INVALID
    private var step = 0f

    /** Whether the samples are being changed. */
    val shaping: Boolean get() = gain != 1f || now != 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        encoding = inputAudioFormat.encoding
        // About 20 ms from one gain to the next.
        step = 1f / (inputAudioFormat.sampleRate * inputAudioFormat.channelCount * 0.02f).coerceAtLeast(1f)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val want = gain
        if (want == 1f && now == 1f) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val short = encoding == C.ENCODING_PCM_16BIT
        val size = if (short) 2 else 4
        while (input.remaining() >= size) {
            if (now != want) now = if (now < want) minOf(want, now + step * maxOf(1f, want - now)) else maxOf(want, now - step * maxOf(1f, now - want))
            val x = if (short) input.getShort() / 32768f else input.getFloat()
            val y = (x * now).coerceIn(-1f, 1f)
            if (short) out.putShort((y * 32767f).toInt().toShort()) else out.putFloat(y)
        }
        while (input.hasRemaining()) out.put(input.get())
        out.flip()
    }

    override fun onFlush() { now = gain }

    override fun onReset() { encoding = C.ENCODING_INVALID; now = gain }

    companion object {
        /** The playing song's Replay Gain, from the tags its file carries (Vorbis comments, ID3, MP4). */
        fun tagsOf(tracks: Tracks): ReplayGainTags {
            val pairs = ArrayList<Pair<String, String>>()
            for (group in tracks.groups) {
                if (group.type != C.TRACK_TYPE_AUDIO) continue
                for (i in 0 until group.length) {
                    if (!group.isTrackSelected(i)) continue
                    val meta = group.getTrackFormat(i).metadata ?: continue
                    for (k in 0 until meta.length()) {
                        when (val e = meta.get(k)) {
                            is androidx.media3.extractor.metadata.vorbis.VorbisComment -> pairs += e.key to e.value
                            is androidx.media3.extractor.metadata.id3.TextInformationFrame ->
                                if (e.id == "TXXX" && e.description != null) e.values.firstOrNull()?.let { pairs += e.description!! to it }
                            is androidx.media3.extractor.metadata.id3.InternalFrame -> pairs += e.description to e.text
                            is androidx.media3.container.MdtaMetadataEntry -> runCatching { pairs += e.key to String(e.value, Charsets.UTF_8) }
                        }
                    }
                }
            }
            return ReplayGainTags.from(pairs)
        }
    }
}
