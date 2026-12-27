package app.aether.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.Spatializer
import android.os.Build
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The words of the badge that lights while the music is spatial. */
const val SPATIAL_BADGE_LABEL = "SPATIAL AUDIO"

/** Whether what's heard is spatial, and why: as Android's Spatializer says, and as the stream is. */
data class SpatialState(
    /** The phone has a spatializer for the output in use (Android 12L and up, with headphones that take it). */
    val available: Boolean = false,
    /** The listener has it on, in Android's sound settings. */
    val enabled: Boolean = false,
    /** It follows the head, where the headphones can. */
    val headTracking: Boolean = false,
    /** Android would spatialize the format playing now. */
    val spatializesThis: Boolean = false,
    /** The stream itself is multichannel or object-based (Atmos). */
    val multichannel: Boolean = false,
) {
    /** Lit: the system spatializes this music, or the music is spatial in itself. */
    val active: Boolean get() = (available && enabled && spatializesThis) || multichannel
}

/**
 * Android's spatial audio, watched (`AudioManager.getSpatializer()`, Android 12L and up): whether it's
 * there and on, and whether it would take the format playing now. Older phones have none; only a
 * multichannel stream makes the music spatial there.
 */
object SpatialAudioManager {
    private val _state = MutableStateFlow(SpatialState())
    val state: StateFlow<SpatialState> = _state.asStateFlow()

    private var audio: AudioManager? = null
    private var started = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Starts watching, once; from then on [state] follows the spatializer and the chain heard. */
    fun init(context: Context) {
        if (started) return
        started = true
        audio = context.applicationContext.getSystemService(AudioManager::class.java)
        if (Build.VERSION.SDK_INT >= 32) watch()
        scope.launch { AudioPipeline.stats.collect { refresh() } }
    }

    @RequiresApi(32)
    private fun watch() {
        val spatializer = audio?.spatializer ?: return
        val executor = java.util.concurrent.Executor { scope.launch { it.run() } }
        runCatching {
            spatializer.addOnSpatializerStateChangedListener(executor, object : Spatializer.OnSpatializerStateChangedListener {
                override fun onSpatializerEnabledChanged(spatializer: Spatializer, enabled: Boolean) = refresh()
                override fun onSpatializerAvailableChanged(spatializer: Spatializer, available: Boolean) = refresh()
            })
        }
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            spatializer.addOnHeadTrackerAvailableListener(executor) { _, _ -> refresh() }
        }
    }

    /** Looked at again: the spatializer, and the format heard now. */
    fun refresh() {
        val stats = AudioPipeline.stats.value
        val multichannel = stats?.multichannel == true
        _state.value = if (Build.VERSION.SDK_INT >= 32) system(stats, multichannel) else SpatialState(multichannel = multichannel)
    }

    @RequiresApi(32)
    private fun system(stats: AudioPipelineStats?, multichannel: Boolean): SpatialState {
        val spatializer = audio?.spatializer ?: return SpatialState(multichannel = multichannel)
        return runCatching {
            val available = spatializer.isAvailable
            val enabled = spatializer.isEnabled
            val channels = stats?.outputChannels ?: stats?.channels ?: 2
            val mask = when {
                channels >= 8 -> AudioFormat.CHANNEL_OUT_7POINT1_SURROUND
                channels >= 6 -> AudioFormat.CHANNEL_OUT_5POINT1
                channels == 1 -> AudioFormat.CHANNEL_OUT_MONO
                else -> AudioFormat.CHANNEL_OUT_STEREO
            }
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(stats?.outputSampleRateHz ?: stats?.sampleRateHz ?: 48_000)
                .setChannelMask(mask)
                .build()
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
            SpatialState(
                available = available,
                enabled = enabled,
                headTracking = Build.VERSION.SDK_INT >= 33 && spatializer.isHeadTrackerAvailable,
                spatializesThis = available && enabled && stats != null && spatializer.canBeSpatialized(attributes, format),
                multichannel = multichannel,
            )
        }.getOrDefault(SpatialState(multichannel = multichannel))
    }
}

/**
 * Optional stereo widening (Ajustes → Sonido): the difference between the two channels raised, mid
 * and side apart, so the sound reaches further out. At 0 it's off and every sample passes as it came.
 * Only stereo 16-bit and float audio is touched; anything else passes by.
 */
@OptIn(UnstableApi::class)
internal class StereoWidener : BaseAudioProcessor() {
    /** How much wider, 0 (off) to 1 (side doubled). From any thread; it glides there within a buffer. */
    @Volatile var width: Float = 0f

    /** Whether the samples are being changed. */
    val shaping: Boolean get() = width > 0f

    private var encoding = C.ENCODING_INVALID
    private var applied = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount != 2) return AudioProcessor.AudioFormat.NOT_SET
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        encoding = inputAudioFormat.encoding
        applied = width
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val out = replaceOutputBuffer(bytes)
        val target = width.coerceIn(0f, 1f)
        if (target == 0f && applied == 0f) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val short = encoding == C.ENCODING_PCM_16BIT
        val frame = if (short) 4 else 8
        val frames = (input.remaining() / frame).coerceAtLeast(1)
        val start = applied
        var n = 0
        while (input.remaining() >= frame) {
            val w = start + (target - start) * (n++.toFloat() / frames)
            val l = if (short) input.getShort() / 32768f else input.getFloat()
            val r = if (short) input.getShort() / 32768f else input.getFloat()
            val mid = (l + r) * 0.5f
            val side = (l - r) * 0.5f * (1f + w)
            // Lowered as it widens, so the louder side can't clip.
            val gain = 1f / (1f + w * 0.5f)
            val left = (mid + side) * gain
            val right = (mid - side) * gain
            if (short) {
                out.putShort((left * 32767f).coerceIn(-32768f, 32767f).toInt().toShort())
                out.putShort((right * 32767f).coerceIn(-32768f, 32767f).toInt().toShort())
            } else {
                out.putFloat(left.coerceIn(-1f, 1f))
                out.putFloat(right.coerceIn(-1f, 1f))
            }
        }
        while (input.hasRemaining()) out.put(input.get())
        out.flip()
        applied = target
    }

    override fun onReset() {
        encoding = C.ENCODING_INVALID
        applied = 0f
    }
}
