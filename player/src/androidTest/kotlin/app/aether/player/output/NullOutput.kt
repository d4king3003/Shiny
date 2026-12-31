package app.aether.player.output

import android.content.Context
import android.media.AudioDeviceInfo
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import java.nio.ByteBuffer

/** An output that plays nothing: it takes every byte at once, and its position is what it was given. */
class SilentOutputs(context: Context) : ForwardingAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build()) {
    /** What reached the output: each buffer's size, and the bytes (up to a limit). */
    val sizes = java.util.Collections.synchronizedList(ArrayList<Int>())
    val bytes = java.io.ByteArrayOutputStream()
    /** 0 takes everything; 1 like USB exclusiva before the fix; 2 like it now. */
    var mode = 0
    override fun getAudioOutput(oc: AudioOutputProvider.OutputConfig): AudioOutput = NullOutput(oc, this)
}

internal class NullOutput(private val oc: AudioOutputProvider.OutputConfig, private val seen: SilentOutputs? = null) : ListenedOutput() {
    private val frameBytes = 8
    private var bytes = 0L
    private var flip = false
    override fun play() { advancing() }
    override fun pause() {}
    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        val mode = seen?.mode ?: 0
        // 1: the old USB exclusiva (takes the buffer, says "not taken" every other time).
        // 2: the fixed one (every other call refuses the buffer untouched, as when the DAC is full).
        if (mode == 2) { flip = !flip; if (flip) return false }
        seen?.let { s ->
            s.sizes += buffer.remaining()
            synchronized(s.bytes) { if (s.bytes.size() < 12_000_000) { val c = ByteArray(buffer.remaining()); buffer.duplicate().get(c); s.bytes.write(c) } }
        }
        bytes += buffer.remaining(); buffer.position(buffer.limit())
        if (mode == 1) { flip = !flip; if (flip) return false }
        return true
    }
    override fun flush() { bytes = 0 }
    override fun stop() {}
    override fun release() { released() }
    override fun setVolume(volume: Float) {}
    override fun isOffloadedPlayback() = false
    override fun getAudioSessionId() = oc.audioSessionId
    override fun getSampleRate() = oc.sampleRate
    override fun getBufferSizeInFrames(): Long = oc.sampleRate.toLong() / 10
    override fun getPositionUs(): Long = bytes / frameBytes * 1_000_000L / oc.sampleRate
    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
    override fun isStalled() = false
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {}
    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) {}
    override fun setOffloadEndOfStream() {}
    override fun attachAuxEffect(effectId: Int) {}
    override fun setAuxEffectSendLevel(level: Float) {}
    override fun setPreferredDevice(device: AudioDeviceInfo?) {}
}
