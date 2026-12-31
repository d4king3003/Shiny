@file:OptIn(UnstableApi::class)

package app.aether.player.output

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import app.aether.core.model.OutputDriver
import app.aether.core.model.OutputFormat
import app.aether.core.model.OutputRates
import app.aether.core.model.OutputSettings
import app.aether.player.UsbNative
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Where the player's sound goes, song by song: Android's own AudioTrack (Normal), the same AudioTrack on
 * Android 14's bit-perfect route to a USB DAC (Resolución alta), or Shiny's own USB driver (USB exclusiva).
 * A direct output that can't be made for a song falls back to the normal one, and says why.
 */
internal class DirectOutputs(
    private val context: Context,
    private val settings: () -> OutputSettings,
    /** The DAC held for USB exclusiva, when it is. */
    private val usb: () -> UsbDac?,
    /** The software volume to apply, 0..1 (the phone's music volume when the DAC has none of its own). */
    private val softVolume: () -> Float,
    private val onUsbFailed: (String) -> Unit,
) : ForwardingAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(context).build()) {
    /** Keeps Android seeing Shiny play, and the processor awake, while USB exclusiva sounds. */
    private val keep = KeepAlive(context)

    init {
        // For the log: what the screen going off does to the DAC's stream (underruns: moments it ran dry).
        val screen = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) {
                val stream = usb()?.stream ?: return
                val dry = runCatching { UsbNative.underruns(stream.handle) }.getOrDefault(-1L)
                OutputStatus.log(if (i.action == android.content.Intent.ACTION_SCREEN_OFF) "Pantalla apagada (cortes hasta ahora: $dry)" else "Pantalla encendida (cortes hasta ahora: $dry)")
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            context.applicationContext, screen,
            android.content.IntentFilter().apply { addAction(android.content.Intent.ACTION_SCREEN_OFF); addAction(android.content.Intent.ACTION_SCREEN_ON) },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun pcm(e: Int) = e == C.ENCODING_PCM_16BIT || e == C.ENCODING_PCM_FLOAT || e == C.ENCODING_PCM_24BIT || e == C.ENCODING_PCM_32BIT

    override fun getAudioOutput(oc: AudioOutputProvider.OutputConfig): AudioOutput {
        val s = settings()
        val channels = Integer.bitCount(oc.channelMask).coerceAtLeast(1)
        if (s.driver == OutputDriver.UsbExclusive && pcm(oc.encoding) && channels <= 2) {
            val dac = usb()
            if (dac != null) {
                val rate = OutputRates.pick(oc.sampleRate, dac.rates, s)
                val stream = rate?.let { dac.start(it, s.format, s.bufferMs, s.settleMs) }
                if (stream != null) {
                    val out = UsbAudioOutput(dac, stream, PcmPath(oc.encoding, channels, oc.sampleRate, stream.rate, stream.pack, s.resample, s.dither), oc, s, softVolume, onUsbFailed, keep)
                    out.report(oc)
                    return out
                }
                OutputStatus.log("No se pudo iniciar USB exclusiva para ${oc.sampleRate} Hz: salida normal")
                OutputStatus.update { it.copy(using = OutputDriver.Normal, active = false, problem = "El DAC no aceptó esta canción por USB exclusiva") }
            }
        }
        if (s.driver == OutputDriver.HiRes && Build.VERSION.SDK_INT >= 34 && pcm(oc.encoding)) {
            HiRes.create(context, { super.getAudioOutput(it) }, oc, s, channels)?.let { return it }
        }
        if (s.driver != OutputDriver.UsbExclusive || usb() == null) normalStatus(oc, s)
        return super.getAudioOutput(oc)
    }

    private fun normalStatus(oc: AudioOutputProvider.OutputConfig, s: OutputSettings) {
        // A USB DAC behind Android's mixer: what it can take says what it gets, when there's only one way.
        val usb = context.getSystemService(AudioManager::class.java)?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
        val rates = usb?.sampleRates?.distinct().orEmpty()
        val encodings = usb?.encodings?.distinct().orEmpty().mapNotNull { e ->
            when (e) {
                AudioFormat.ENCODING_PCM_16BIT -> "16 bit"
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24 bit"
                AudioFormat.ENCODING_PCM_32BIT -> "32 bit"
                AudioFormat.ENCODING_PCM_FLOAT -> "32 bit flotante"
                else -> null
            }
        }
        OutputStatus.update {
            it.copy(
                viaAndroid = true, dacName = usb?.productName?.toString(),
                dacRate = rates.singleOrNull() ?: 0, dacFormat = encodings.singleOrNull(),
                driver = s.driver, using = OutputDriver.Normal, active = true, device = null, sourceRate = oc.sampleRate, rate = oc.sampleRate,
                format = encodingName(oc.encoding), resampled = false, bitPerfect = false, volume = "Del teléfono",
                problem = when (s.driver) {
                    OutputDriver.Normal -> null
                    OutputDriver.HiRes -> if (Build.VERSION.SDK_INT < 34) "Resolución alta necesita Android 14" else it.problem ?: "Conecta un DAC USB para usar Resolución alta"
                    OutputDriver.UsbExclusive -> it.problem ?: "Conecta un DAC USB para usar USB exclusiva"
                },
            )
        }
    }
}

internal fun encodingName(e: Int): String = when (e) {
    C.ENCODING_PCM_16BIT -> "16 bit"
    C.ENCODING_PCM_24BIT -> "24 bit"
    C.ENCODING_PCM_32BIT -> "32 bit"
    C.ENCODING_PCM_FLOAT -> "32 bit flotante"
    else -> "comprimido"
}

/** Listeners and the first-play note every direct output gives the sink. */
internal abstract class ListenedOutput : AudioOutput {
    protected val listeners = CopyOnWriteArraySet<AudioOutput.Listener>()
    private var advanced = false
    override fun addListener(listener: AudioOutput.Listener) { listeners += listener }
    override fun removeListener(listener: AudioOutput.Listener) { listeners -= listener }
    protected fun advancing() { if (!advanced) { advanced = true; listeners.forEach { it.onPositionAdvancing(System.currentTimeMillis()) } } }
    protected fun released() = listeners.forEach { it.onReleased() }
}

/**
 * USB exclusiva: the song to Shiny's own driver, converted only as far as the DAC needs (its rate, its
 * sample size). Its position is what the DAC has actually taken.
 */
internal class UsbAudioOutput(
    private val dac: UsbDac,
    private val stream: UsbDac.Stream,
    private val path: PcmPath,
    private val oc: AudioOutputProvider.OutputConfig,
    private val s: OutputSettings,
    private val softVolume: () -> Float,
    private val onFailed: (String) -> Unit,
    private val keep: KeepAlive,
) : ListenedOutput() {
    private var pending: ByteBuffer? = null
    private var flushWanted = 0
    private var volume = 1f
    private var failed = false
    private val software = s.volume == app.aether.core.model.OutputVolume.Software || !dac.hasVolume

    fun report(oc: AudioOutputProvider.OutputConfig) {
        val exact = !path.resampling && oc.encoding != C.ENCODING_PCM_32BIT
        OutputStatus.update {
            it.copy(
                viaAndroid = false, dacRate = 0, dacFormat = null, dacName = null,
                driver = s.driver, using = app.aether.core.model.OutputDriver.UsbExclusive, active = true, device = dac.name,
                sourceRate = oc.sampleRate, rate = stream.rate, format = "${stream.alt.bits} bit", resampled = path.resampling,
                bitPerfect = exact && !software && (stream.alt.bits >= 24 || oc.encoding == C.ENCODING_PCM_16BIT),
                volume = if (software) "Por software" else "Del DAC", problem = null, rates = dac.rates, formats = dac.formats,
            )
        }
        OutputStatus.log("Suena: ${oc.sampleRate} Hz ${encodingName(oc.encoding)} → ${stream.rate} Hz ${stream.alt.bits} bit${if (path.resampling) " (remuestreo)" else ""}")
        OutputStatus.log("Entrada: codificación ${oc.encoding}, canales ${Integer.bitCount(oc.channelMask)} (máscara ${oc.channelMask}), ${path.inFrameBytes} bytes por muestra, búfer ${oc.bufferSize}")
    }

    private fun gain(): Float = (if (software) softVolume() else 1f) * (if (s.noDucking) 1f else volume)

    /** Runs [call] on the stream while it's still this output's; otherwise [gone]. */
    private inline fun <T> live(gone: T, call: () -> T): T = synchronized(dac.lock) { if (dac.stream === stream) call() else gone }

    override fun play() { live(Unit) { UsbNative.setPlaying(stream.handle, true) }; keep.on(); heartbeat(); advancing() }

    private var beat: Thread? = null

    /** While it plays, a line every 10 s with the DAC's state: a gap in them is the process stopped. */
    private fun heartbeat() {
        if (beat?.isAlive == true) return
        beat = Thread {
            try {
                while (true) {
                    Thread.sleep(10_000)
                    val (err, dry, queued) = live(null) { Triple(UsbNative.error(stream.handle), UsbNative.underruns(stream.handle), UsbNative.queued(stream.handle)) } ?: break
                    val gap = maxGapNs / 1_000_000; val w = writes; val f = refused; val big = biggest
                    val o = odd; val seen = oddSeen.toList()
                    maxGapNs = 0; writes = 0; refused = 0; biggest = 0; odd = 0; oddSeen.clear()
                    if (o > 0) OutputStatus.log("Trozos que no cierran en una muestra: $o, tamaños $seen (muestra de ${path.inFrameBytes} bytes)")
                    OutputStatus.log("Latido: error $err, cortes $dry, en cola $queued bytes, volumen ${(softVolume() * 100).toInt()}%, entregas $w (rechazadas $f, mayor $big bytes, mayor espera $gap ms)")
                }
            } catch (_: InterruptedException) {}
        }.apply { isDaemon = true; name = "ShinyUsbBeat"; start() }
    }
    override fun pause() { live(Unit) { UsbNative.setPlaying(stream.handle, false) }; keep.off(); beat?.interrupt(); beat = null; OutputStatus.log("Pausa") }

    @Volatile private var maxGapNs = 0L
    @Volatile private var writes = 0
    @Volatile private var refused = 0
    @Volatile private var biggest = 0
    @Volatile private var odd = 0
    private val oddSeen = java.util.Collections.synchronizedList(ArrayList<Int>())
    private var lastWriteNs = 0L

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        val now = System.nanoTime()
        if (lastWriteNs != 0L) maxGapNs = maxOf(maxGapNs, now - lastWriteNs)
        lastWriteNs = now
        writes++
        biggest = maxOf(biggest, buffer.remaining())
        if (buffer.remaining() % path.inFrameBytes != 0) { odd++; if (oddSeen.size < 6) oddSeen += buffer.remaining() }
        return deliver(buffer).also { if (!it) refused++ }
    }

    private fun deliver(buffer: ByteBuffer): Boolean {
        val err = live(-1) { UsbNative.error(stream.handle) }
        if (err != 0 && !failed) {
            failed = true
            if (err > 0) {
                OutputStatus.log("El DAC dejó de recibir (error $err)")
                onFailed("El DAC dejó de recibir audio (error $err)")
            }
        }
        // Failed, or this stream already gave way to another: the sound goes nowhere until the player moves on.
        if (failed || err < 0) { buffer.position(buffer.limit()); return true }
        pending?.let { if (!push(it)) return false }
        if (!buffer.hasRemaining()) return true
        path.gain = gain()
        ended = false
        writtenFrames += buffer.remaining() / path.inFrameBytes
        val out = path.process(buffer)
        pending = out
        // All of the player's buffer is taken (what the DAC can't hold yet waits in pending): that's "taken". A
        // "not taken" here would have the player send this same buffer again, after its decoder may have reused it
        // for the next block (Shiny's FFmpeg does): the sound then came out repeated and broken.
        push(out)
        return true
    }

    private fun push(b: ByteBuffer): Boolean {
        if (b.hasRemaining()) {
            val n = live(-1) { UsbNative.write(stream.handle, b, b.position(), b.remaining()) }
            if (n > 0) b.position(b.position() + n)
        }
        if (b.hasRemaining()) return false
        pending = null
        return true
    }

    override fun flush() {
        pending = null
        path.reset()
        writtenFrames = 0
        ended = false
        flushWanted = live(0) { UsbNative.flush(stream.handle) }
    }

    private var writtenFrames = 0L
    private var ended = false

    /** The end of the song: what the resampler still holds goes out, and the position may reach the end. */
    override fun stop() {
        ended = true
        // What a taken buffer left waiting goes out first, so the tail stays in order.
        val until = System.currentTimeMillis() + 2_000
        while (pending?.hasRemaining() == true && !failed && System.currentTimeMillis() < until) { if (!push(pending!!)) Thread.sleep(5) }
        pending = null
        path.drain()?.let { tail -> live(0) { UsbNative.write(stream.handle, tail, tail.position(), tail.remaining()) } }
    }

    override fun release() {
        beat?.interrupt(); beat = null
        keep.off()
        dac.stop(stream)
        released()
    }

    override fun setVolume(volume: Float) { this.volume = volume }
    override fun isOffloadedPlayback() = false
    override fun getAudioSessionId() = oc.audioSessionId
    override fun getSampleRate() = oc.sampleRate
    override fun getBufferSizeInFrames(): Long = oc.sampleRate.toLong() * s.bufferMs.coerceAtLeast(20) * 2 / 1000
    override fun getPositionUs(): Long {
        return live(0L) {
            if (UsbNative.flushes(stream.handle) < flushWanted) 0L
            else {
                // The DAC's frames are at its rate; the player counts time.
                val played = UsbNative.frames(stream.handle) * 1_000_000L / stream.rate
                val all = writtenFrames * 1_000_000L / oc.sampleRate
                if (ended && UsbNative.queued(stream.handle) == 0) maxOf(played, all) else minOf(played, all)
            }
        }
    }
    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
    override fun isStalled() = false
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {}
    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) {}
    override fun setOffloadEndOfStream() {}
    override fun attachAuxEffect(effectId: Int) {}
    override fun setAuxEffectSendLevel(level: Float) {}
    override fun setPreferredDevice(device: AudioDeviceInfo?) {}
}

/**
 * Resolución alta: Android 14's bit-perfect route. The DAC's mixer is asked for the song's own rate and a
 * sample size that holds it, and an AudioTrack in exactly that form carries it there untouched.
 */
@RequiresApi(34)
internal object HiRes {
    private val media = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private var applied: AudioDeviceInfo? = null

    fun dac(am: AudioManager): AudioDeviceInfo? = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }

    fun clear(context: Context) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        applied?.let { runCatching { am.clearPreferredMixerAttributes(media, it) } }
        applied = null
    }

    fun create(context: Context, make: (AudioOutputProvider.OutputConfig) -> AudioOutput, oc: AudioOutputProvider.OutputConfig, s: OutputSettings, channels: Int): AudioOutput? {
        val am = context.getSystemService(AudioManager::class.java) ?: return null
        val dac = dac(am) ?: run {
            OutputStatus.update { it.copy(problem = "Conecta un DAC USB para usar Resolución alta") }
            return null
        }
        val offered = am.getSupportedMixerAttributes(dac)
        OutputStatus.log("Mezclador de ${dac.productName}: " + offered.joinToString { "${it.format.sampleRate} ${encodingName(it.format.encoding.toMediaEncoding())} ${if (it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT) "bit-perfect" else "normal"}" }.ifEmpty { "nada" })
        val perfect = offered.filter {
            it.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT && it.format.channelCount == 2
        }
        val rates = perfect.map { it.format.sampleRate }.distinct().sorted()
        val encodings = { r: Int -> perfect.filter { it.format.sampleRate == r }.map { it.format.encoding }.distinct() }
        val rate = OutputRates.pick(oc.sampleRate, rates, s) ?: run {
            OutputStatus.log("Android no ofrece bit-perfect para este DAC: suena por la salida normal")
            OutputStatus.update { it.copy(problem = "Android no ofrece el modo bit-perfect para ${dac.productName}: suena por la salida normal. USB exclusiva sí puede usarlo directo.") }
            return null
        }
        val enc = chooseEncoding(s.format, oc.encoding, encodings(rate)) ?: return null
        val mixer = perfect.first { it.format.sampleRate == rate && it.format.encoding == enc }
        val held = am.setPreferredMixerAttributes(media, dac, mixer)
        if (held) applied = dac
        val pack = when (enc) { AudioFormat.ENCODING_PCM_16BIT -> Pack.I16; AudioFormat.ENCODING_PCM_24BIT_PACKED -> Pack.I24; AudioFormat.ENCODING_PCM_FLOAT -> Pack.F32; else -> Pack.I32 }
        val frames = rate.toLong() * s.bufferMs.coerceAtLeast(20) * 2 / 1000
        val inner = runCatching {
            make(oc.buildUpon().setEncoding(enc).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setBufferSize((frames * 2 * pack.bytes).toInt()).build())
        }.onFailure { OutputStatus.log("AudioTrack Hi-Res falló: ${it.message}") }.getOrNull() ?: return null
        inner.setPreferredDevice(dac)
        val path = PcmPath(oc.encoding, channels, oc.sampleRate, rate, pack, s.resample, s.dither)
        val verified = am.getPreferredMixerAttributes(media, dac)?.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
        OutputStatus.update {
            it.copy(
                viaAndroid = false, dacRate = 0, dacFormat = null, dacName = null,
                driver = s.driver, using = OutputDriver.HiRes, active = true, device = dac.productName?.toString(),
                sourceRate = oc.sampleRate, rate = rate, format = pack.label, resampled = path.resampling,
                bitPerfect = verified && !path.resampling,
                volume = "Del sistema",
                problem = if (!held) "Android no aceptó el modo bit-perfect" else null, rates = rates,
                formats = perfect.map { encodingName(it.format.encoding.toMediaEncoding()) }.distinct(),
            )
        }
        OutputStatus.log("Suena: ${oc.sampleRate} Hz ${encodingName(oc.encoding)} → ${rate} Hz ${pack.label}, bit-perfect ${if (verified) "confirmado" else "no confirmado"}")
        return HiResOutput(inner, path, oc, rate, s)
    }

    private fun Int.toMediaEncoding(): Int = when (this) {
        AudioFormat.ENCODING_PCM_16BIT -> C.ENCODING_PCM_16BIT
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> C.ENCODING_PCM_24BIT
        AudioFormat.ENCODING_PCM_32BIT -> C.ENCODING_PCM_32BIT
        AudioFormat.ENCODING_PCM_FLOAT -> C.ENCODING_PCM_FLOAT
        else -> C.ENCODING_INVALID
    }

    /** The mixer's sample size for the song: what's asked, or (Auto) the one that holds it without loss. */
    private fun chooseEncoding(f: OutputFormat, source: Int, have: List<Int>): Int? {
        val order = when (f) {
            OutputFormat.Bit16 -> listOf(AudioFormat.ENCODING_PCM_16BIT)
            OutputFormat.Bit24 -> listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_32BIT)
            OutputFormat.Bit32 -> listOf(AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_24BIT_PACKED)
            OutputFormat.Float32 -> listOf(AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT)
            OutputFormat.Auto -> if (source == C.ENCODING_PCM_16BIT) listOf(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_32BIT)
                else listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_16BIT)
        }
        return order.firstOrNull { it in have } ?: have.firstOrNull()
    }
}

/** The song in the mixer's own form, written to the AudioTrack that carries it. */
internal class HiResOutput(
    private val inner: AudioOutput,
    private val path: PcmPath,
    private val oc: AudioOutputProvider.OutputConfig,
    private val rate: Int,
    private val s: OutputSettings,
) : AudioOutput by inner {
    private var pending: ByteBuffer? = null
    private var volume = 1f

    override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
        pending?.let { p ->
            inner.write(p, 1, presentationTimeUs)
            if (p.hasRemaining()) return false
            pending = null
        }
        if (!buffer.hasRemaining()) return true
        path.gain = if (s.noDucking) 1f else volume
        val out = path.process(buffer)
        inner.write(out, 1, presentationTimeUs)
        // The player's buffer is all taken either way (see USB exclusiva): what's left waits in pending.
        if (out.hasRemaining()) pending = out
        return true
    }

    override fun flush() { pending = null; path.reset(); inner.flush() }

    /** The end of the song: the resampler's last few frames out before the track drains. */
    override fun stop() {
        val until = System.currentTimeMillis() + 2_000
        pending?.let { p -> while (p.hasRemaining() && System.currentTimeMillis() < until) { inner.write(p, 1, 0); if (p.hasRemaining()) Thread.sleep(5) } }
        pending = null
        path.drain()?.let { inner.write(it, 1, 0) }
        inner.stop()
    }
    override fun setVolume(volume: Float) { this.volume = volume }
    override fun getSampleRate() = oc.sampleRate
    override fun getBufferSizeInFrames(): Long = inner.bufferSizeInFrames * oc.sampleRate / rate
}
