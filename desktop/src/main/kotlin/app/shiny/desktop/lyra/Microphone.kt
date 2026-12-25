package app.shiny.desktop.lyra

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.sqrt

/*
 * The microphone, open only while the keys are held: 16 kHz mono, as Whisper hears. What it records stays in memory
 * for the one request and is let go of after; nothing is written to disk or sent anywhere.
 */
class Microphone {
    private val format = AudioFormat(EarRate.toFloat(), 16, 1, true, false)
    private var line: TargetDataLine? = null
    private var recorder: Thread? = null
    private val recorded = java.io.ByteArrayOutputStream()
    private val _level = MutableStateFlow(0f)

    /** How loud the voice is now, 0 to 1: for the widget's waves. */
    val level: StateFlow<Float> = _level

    /** Why the microphone couldn't be opened, if it couldn't. */
    @Volatile var trouble: String? = null
        private set

    @Synchronized
    fun start(): Boolean {
        stop()
        recorded.reset()
        val l = runCatching { AudioSystem.getTargetDataLine(format).apply { open(format, EarRate / 10 * 2); start() } }
            .onFailure { trouble = "No se pudo abrir el micrófono: ${it.message ?: "está en uso o no hay ninguno"}" }
            .getOrNull() ?: return false
        trouble = null
        line = l
        recorder = thread(name = "lyra-mic", isDaemon = true) {
            val buffer = ByteArray(EarRate / 20 * 2)
            while (line === l && l.isOpen) {
                val n = l.read(buffer, 0, buffer.size)
                if (n <= 0) break
                synchronized(recorded) { recorded.write(buffer, 0, n) }
                var sum = 0.0
                for (i in 0 until n / 2) {
                    val s = ((buffer[i * 2].toInt() and 0xFF) or (buffer[i * 2 + 1].toInt() shl 8)).toShort() / 32768.0
                    sum += s * s
                }
                _level.value = (sqrt(sum / (n / 2).coerceAtLeast(1)) * 6).toFloat().coerceIn(0f, 1f)
            }
        }
        return true
    }

    /** Closes the microphone and gives what it heard, 16 kHz mono. */
    @Synchronized
    fun stop(): FloatArray {
        val l = line ?: return FloatArray(0)
        line = null
        runCatching { l.stop(); l.close() }
        recorder?.join(300)
        _level.value = 0f
        val bytes = synchronized(recorded) { recorded.toByteArray().also { recorded.reset() } }
        return FloatArray(bytes.size / 2) { i -> ((bytes[i * 2].toInt() and 0xFF) or (bytes[i * 2 + 1].toInt() shl 8)).toShort() / 32768f }
    }
}
