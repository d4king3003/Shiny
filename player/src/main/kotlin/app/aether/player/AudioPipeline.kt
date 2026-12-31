package app.aether.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The audio chain as it really is, read from the player while it plays: what the decoder was handed
 * (codec, rate, depth, channels), which decoder took it, and what went to Android's output. Measured,
 * never claimed: what the stream doesn't say stays null and no label is made from it.
 */
data class AudioPipelineStats(
    /** The codec by its common name: FLAC, ALAC, WAV, OPUS, AAC, EAC3-JOC… */
    val codec: String,
    val mimeType: String?,
    val sampleRateHz: Int?,
    /** The samples' depth, for formats that carry PCM (FLAC, ALAC, WAV); null for lossy codecs. */
    val bitDepth: Int?,
    val channels: Int?,
    /** For lossy codecs, the bitrate the stream says it has. */
    val bitrateKbps: Int?,
    val lossless: Boolean,
    /** The decoder that took it (`c2.android.flac.decoder`), once it has started. */
    val decoder: String? = null,
    /** What reaches Android's output: its sample format, rate and channels. */
    val outputEncoding: String? = null,
    val outputSampleRateHz: Int? = null,
    val outputChannels: Int? = null,
    /** Sent to the output's own decoder untouched (offload or passthrough). */
    val offload: Boolean = false,
    /** The track itself is Dolby Atmos: EAC3-JOC or AC-4, or an E-AC-3/AC-4 stream with more than two channels. */
    val isAtmosTrack: Boolean = false,
) {
    /** Lossless, finer than CD: over 48 kHz or over 16 bits. */
    val hiRes: Boolean get() = lossless && ((sampleRateHz ?: 0) > 48_000 || (bitDepth ?: 0) > 16)

    /** More than two channels, or an object-based mix (Dolby Atmos in EAC3-JOC or AC-4): spatial in itself. */
    val multichannel: Boolean get() = (channels ?: 0) > 2 || isAtmosTrack

    /** The badge's words: HI-RES LOSSLESS, LOSSLESS, or the codec and its bitrate. */
    val label: String
        get() = when {
            hiRes -> "HI-RES LOSSLESS"
            lossless -> "LOSSLESS"
            bitrateKbps != null -> "$codec $bitrateKbps KBPS"
            else -> codec
        }

    companion object {
        /** Read from a format as the player was handed it. Null when it isn't audio. */
        @OptIn(UnstableApi::class)
        fun of(format: Format): AudioPipelineStats? {
            val mime = format.sampleMimeType ?: return null
            if (!MimeTypes.isAudio(mime)) return null
            val codec = codecName(mime, format)
            val lossless = mime in LosslessMimes
            return AudioPipelineStats(
                codec = codec,
                mimeType = mime,
                sampleRateHz = format.sampleRate.known(),
                bitDepth = if (lossless) depthOf(format) else null,
                channels = format.channelCount.known(),
                bitrateKbps = if (lossless) null else (format.averageBitrate.known() ?: format.bitrate.known())?.let { it / 1000 },
                lossless = lossless,
                isAtmosTrack = atmos(mime, format),
            )
        }

        /** Dolby Atmos by the track's own format: its codec, or its codecs string and its channels. */
        @OptIn(UnstableApi::class)
        fun atmos(mime: String?, format: Format): Boolean {
            if (mime == MimeTypes.AUDIO_E_AC3_JOC || mime == MimeTypes.AUDIO_AC4) return true
            val codecs = format.codecs?.lowercase() ?: return false
            return ("ec-3" in codecs || "ac-4" in codecs) && format.channelCount != Format.NO_VALUE && format.channelCount > 2
        }

        private val LosslessMimes = setOf(MimeTypes.AUDIO_FLAC, MimeTypes.AUDIO_ALAC, MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_WAV)

        private fun codecName(mime: String, format: Format): String = when (mime) {
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_ALAC -> "ALAC"
            MimeTypes.AUDIO_WAV -> "WAV"
            MimeTypes.AUDIO_RAW -> if (format.containerMimeType?.contains("wav") == true) "WAV" else "PCM"
            MimeTypes.AUDIO_OPUS -> "OPUS"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_E_AC3_JOC -> "EAC3-JOC"
            MimeTypes.AUDIO_E_AC3 -> "EAC3"
            MimeTypes.AUDIO_AC3 -> "AC3"
            MimeTypes.AUDIO_AC4 -> "AC4"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_VORBIS -> "VORBIS"
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_DTS_X -> "DTS"
            MimeTypes.AUDIO_TRUEHD -> "TRUEHD"
            else -> mime.substringAfter('/').uppercase()
        }

        /**
         * The depth of the samples: as the extractor set it, or else read from the codec's own header
         * (FLAC's STREAMINFO, ALAC's magic cookie). Null when neither says.
         */
        @OptIn(UnstableApi::class)
        private fun depthOf(format: Format): Int? {
            when (format.pcmEncoding) {
                C.ENCODING_PCM_8BIT -> return 8
                C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> return 16
                C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> return 24
                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> return 32
            }
            val header = format.initializationData.firstOrNull() ?: return null
            return when (format.sampleMimeType) {
                MimeTypes.AUDIO_FLAC -> flacDepth(header)
                MimeTypes.AUDIO_ALAC -> alacDepth(header)
                else -> null
            }
        }

        /** STREAMINFO after "fLaC" and its block header: 5 bits of (bits per sample − 1), 20 bytes in. */
        private fun flacDepth(b: ByteArray): Int? {
            val start = if (b.size >= 4 && b[0] == 'f'.code.toByte() && b[1] == 'L'.code.toByte() && b[2] == 'a'.code.toByte() && b[3] == 'C'.code.toByte()) 8 else 4
            if (b.size < start + 14) return null
            val bits = ((b[start + 12].toInt() and 0x01) shl 4) or ((b[start + 13].toInt() and 0xF0) ushr 4)
            return (bits + 1).takeIf { it in 4..32 }
        }

        /** ALACSpecificConfig: frame length (4), compatible version (1), bit depth (1); after the box's version and flags when they're there. */
        private fun alacDepth(b: ByteArray): Int? {
            val at = when {
                b.size >= 28 && b[4].toInt() == 0 && b[9].toInt() in 8..32 -> 9
                b.size >= 24 -> 5
                else -> return null
            }
            return b[at].toInt().takeIf { it in 8..32 }
        }

        private fun Int.known(): Int? = takeIf { it != Format.NO_VALUE && it > 0 }
    }
}

/** The chain being heard now, for every screen. Null while nothing plays. */
object AudioPipeline {
    private val _stats = MutableStateFlow<AudioPipelineStats?>(null)
    val stats: StateFlow<AudioPipelineStats?> = _stats.asStateFlow()

    internal fun publish(stats: AudioPipelineStats?) {
        _stats.value = stats
    }
}

/**
 * Watches one player's audio as it changes (its tracks, the format handed to the decoder, the decoder
 * and the output it opened) and keeps what it has found. [onChange] hears each change.
 */
@OptIn(UnstableApi::class)
internal class PipelineWatch(private val onChange: (AudioPipelineStats?) -> Unit) : AnalyticsListener, Player.Listener {
    var stats: AudioPipelineStats? = null
        private set

    fun attach(player: ExoPlayer) {
        player.addListener(this)
        player.addAnalyticsListener(this)
    }

    private fun set(next: AudioPipelineStats?) {
        if (next == stats) return
        stats = next
        onChange(next)
    }

    override fun onTracksChanged(tracks: Tracks) {
        val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
        val format = group?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let(g::getTrackFormat) }
        if (format == null) {
            if (tracks.groups.isEmpty()) set(null)
            return
        }
        val read = AudioPipelineStats.of(format) ?: return
        // The same codec as before: the decoder and output already found still hold.
        set(stats?.takeIf { it.mimeType == read.mimeType }?.let { read.copy(decoder = it.decoder, outputEncoding = it.outputEncoding, outputSampleRateHz = it.outputSampleRateHz, outputChannels = it.outputChannels, offload = it.offload) } ?: read)
    }

    override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
        val read = AudioPipelineStats.of(format) ?: return
        val was = stats
        set(read.copy(decoder = was?.decoder, outputEncoding = was?.outputEncoding, outputSampleRateHz = was?.outputSampleRateHz, outputChannels = was?.outputChannels, offload = was?.offload ?: false))
    }

    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
        stats?.let { set(it.copy(decoder = decoderName)) }
        app.aether.player.output.OutputStatus.log("Decodificador: $decoderName (${stats?.mimeType ?: "?"})")
    }

    override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        val s = stats ?: return
        set(
            s.copy(
                outputEncoding = encodingName(audioTrackConfig.encoding),
                outputSampleRateHz = audioTrackConfig.sampleRate.takeIf { it > 0 },
                outputChannels = Integer.bitCount(audioTrackConfig.channelConfig).takeIf { it > 0 },
                offload = audioTrackConfig.offload,
            ),
        )
    }

    private fun encodingName(encoding: Int): String = when (encoding) {
        C.ENCODING_PCM_8BIT -> "PCM 8-bit"
        C.ENCODING_PCM_16BIT -> "PCM 16-bit"
        C.ENCODING_PCM_24BIT -> "PCM 24-bit"
        C.ENCODING_PCM_32BIT -> "PCM 32-bit"
        C.ENCODING_PCM_FLOAT -> "PCM 32-bit float"
        C.ENCODING_AC3 -> "AC3"
        C.ENCODING_E_AC3 -> "EAC3"
        C.ENCODING_E_AC3_JOC -> "EAC3-JOC"
        C.ENCODING_AC4 -> "AC4"
        C.ENCODING_OPUS -> "OPUS"
        C.ENCODING_AAC_LC -> "AAC"
        else -> "Codificación $encoding"
    }
}
