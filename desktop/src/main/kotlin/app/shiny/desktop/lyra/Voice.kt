package app.shiny.desktop.lyra

import app.shiny.desktop.shinyFolder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem

/*
 * Lyra's voice. On this computer, Piper says her words with a Mexican Spanish voice (es_MX-claude-high), kept
 * running so a sentence comes in half a second. When the listener has chosen an ElevenLabs voice and given its
 * key, that one speaks instead, and Piper stands in whenever ElevenLabs can't (no connection, no characters left).
 * Only the sentence Lyra says goes to ElevenLabs, never what the listener said.
 */

/** Where Lyra's models live: Whisper, Piper and its voice. */
fun lyraFolder(): File = File(shinyFolder(), "lyra")

/** A sentence said: its samples, -1 to 1, at [rate] Hz, mono. */
class SpokenAudio(val samples: FloatArray, val rate: Int)

interface LyraVoice : AutoCloseable {
    val ready: Boolean
    fun speakToSamples(text: String): SpokenAudio?
    override fun close() {}
}

/** Piper, on this computer: a process kept open, a sentence at a time, each written to a file of its own. */
class PiperVoice(folder: File = lyraFolder(), voice: String = "es_MX-claude-high") : LyraVoice {
    private val exe = File(folder, "piper/piper/piper.exe")
    private val model = File(folder, "voice/$voice.onnx")
    private val work = File(folder, "spoken").apply { mkdirs() }
    private var process: Process? = null
    private var input: BufferedWriter? = null
    private var output: BufferedReader? = null

    val whyNot: String? = when {
        !exe.isFile -> "falta Piper en ${exe.parent}"
        !model.isFile -> "falta la voz ${model.name}"
        else -> null
    }
    override val ready get() = whyNot == null

    private fun start(): Boolean {
        if (process?.isAlive == true) return true
        if (!ready) return false
        return runCatching {
            val p = ProcessBuilder(exe.absolutePath, "--model", model.absolutePath, "--json-input", "--quiet")
                .directory(exe.parentFile).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process = p
            input = p.outputStream.bufferedWriter(Charsets.UTF_8)
            output = p.inputStream.bufferedReader(Charsets.UTF_8)
            true
        }.getOrDefault(false)
    }

    @Synchronized
    override fun speakToSamples(text: String): SpokenAudio? {
        if (text.isBlank() || !start()) return null
        val file = File(work, "lyra-${System.nanoTime()}.wav")
        return try {
            input!!.write(buildJsonObject { put("text", text); put("output_file", file.absolutePath) }.toString())
            input!!.newLine()
            input!!.flush()
            // Piper answers with the file's path once it's written.
            val said = output!!.readLine() ?: return null.also { close() }
            if (!File(said.trim()).isFile && !file.isFile) return null
            readWav(file)
        } catch (e: Exception) {
            close()
            null
        } finally {
            file.delete()
        }
    }

    override fun close() {
        runCatching { input?.close() }
        process?.destroy()
        process = null
    }
}

/** ElevenLabs' voice [voiceId], when the listener has an account; raw audio, 22.05 kHz. */
class ElevenLabsVoice(private val http: OkHttpClient, private val key: () -> String?, private val voiceId: () -> String?) : LyraVoice {
    private val quick = http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build()
    override val ready get() = !key().isNullOrBlank() && !voiceId().isNullOrBlank()

    /** What ElevenLabs answered the last time it couldn't speak. */
    @Volatile var lastTrouble: String? = null
        private set

    override fun speakToSamples(text: String): SpokenAudio? {
        val k = key()?.takeIf { it.isNotBlank() } ?: return null.also { lastTrouble = "no key" }
        val v = voiceId()?.takeIf { it.isNotBlank() } ?: return null.also { lastTrouble = "no voice chosen" }
        // Flash: the quickest of ElevenLabs' voices to answer, and half the characters of the others.
        val body = buildJsonObject { put("text", text); put("model_id", "eleven_flash_v2_5") }.toString()
        // Raw audio first; a plan that doesn't allow it gets MP3, which FFmpeg turns into samples.
        for (format in listOf("pcm_22050", "mp3_44100_128")) {
            val request = Request.Builder()
                .url("https://api.elevenlabs.io/v1/text-to-speech/$v?output_format=$format")
                .header("xi-api-key", k)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val audio = runCatching {
                quick.newCall(request).execute().use { r ->
                    if (!r.isSuccessful) {
                        lastTrouble = "HTTP ${r.code}: ${r.body?.string()?.take(300)}"
                        return@use null
                    }
                    val bytes = r.body?.bytes() ?: return@use null
                    if (format.startsWith("pcm")) SpokenAudio(pcm16(bytes, 0, bytes.size), 22_050) else decodeAudio(bytes)
                }
            }.onFailure { lastTrouble = "${it::class.simpleName}: ${it.message}" }.getOrNull()
            if (audio != null) { lastTrouble = null; return audio }
            // A wrong key or voice, or a voice the plan doesn't allow, won't be put right by another format.
            if (listOf("HTTP 401", "HTTP 402", "HTTP 404").any { lastTrouble?.startsWith(it) == true }) break
        }
        return null
    }
}

/** Any compressed audio (MP3 here) as mono samples at 22.05 kHz, through FFmpeg. */
fun decodeAudio(bytes: ByteArray): SpokenAudio? {
    val file = File.createTempFile("lyra-", ".mp3")
    return try {
        file.writeBytes(bytes)
        val grabber = org.bytedeco.javacv.FFmpegFrameGrabber(file).apply {
            sampleFormat = org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_FLT
            sampleRate = 22_050
            audioChannels = 1
            start()
        }
        val out = ArrayList<Float>()
        while (true) {
            val frame = grabber.grabSamples() ?: break
            val buffer = frame.samples?.firstOrNull() as? java.nio.FloatBuffer ?: continue
            buffer.rewind()
            while (buffer.hasRemaining()) out += buffer.get()
        }
        grabber.stop(); grabber.release()
        SpokenAudio(out.toFloatArray(), 22_050)
    } catch (e: Exception) {
        null
    } finally {
        file.delete()
    }
}

/** The first voice that can speak; the next when it can't. */
class VoiceChain(private val voices: () -> List<LyraVoice>) : LyraVoice {
    override val ready get() = voices().any { it.ready }
    override fun speakToSamples(text: String): SpokenAudio? = voices().filter { it.ready }.firstNotNullOfOrNull { it.speakToSamples(text) }
    override fun close() = voices().forEach { it.close() }
}

/** Plays Lyra's words on the computer's speakers, beside the music (Windows mixes the two). */
object Speaker {
    /** Plays [audio], telling [level] how loud each moment of it is (0 to 1) as it's heard: for what moves with her voice. */
    fun play(audio: SpokenAudio, volume: Float = 1f, level: (Float) -> Unit = {}) {
        val format = AudioFormat(audio.rate.toFloat(), 16, 1, true, false)
        val line = AudioSystem.getSourceDataLine(format)
        line.open(format, audio.rate / 5 * 2)
        line.start()
        val chunk = audio.rate / 25
        val bytes = ByteArray(chunk * 2)
        var at = 0
        while (at < audio.samples.size) {
            val n = minOf(chunk, audio.samples.size - at)
            var energy = 0f
            for (i in 0 until n) {
                val x = audio.samples[at + i] * volume
                energy += x * x
                val s = (x * 32767f).toInt().coerceIn(-32768, 32767)
                bytes[i * 2] = s.toByte()
                bytes[i * 2 + 1] = (s shr 8).toByte()
            }
            // Written a twenty-fifth of a second at a time, so the level follows what's being heard.
            line.write(bytes, 0, n * 2)
            level((kotlin.math.sqrt(energy / n) * 4f).coerceIn(0f, 1f))
            at += n
        }
        line.drain()
        level(0f)
        line.close()
    }
}

/** A plain PCM WAV file (16-bit, mono or stereo) as samples. */
fun readWav(file: File): SpokenAudio? {
    val bytes = file.readBytes()
    if (bytes.size < 44 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return null
    val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    var at = 12
    var rate = 22_050
    var channels = 1
    while (at + 8 <= bytes.size) {
        val id = String(bytes, at, 4, Charsets.US_ASCII)
        val size = b.getInt(at + 4)
        if (id == "fmt ") { channels = b.getShort(at + 10).toInt(); rate = b.getInt(at + 12) }
        if (id == "data") {
            val mono = pcm16(bytes, at + 8, minOf(size, bytes.size - at - 8))
            return SpokenAudio(if (channels == 2) FloatArray(mono.size / 2) { (mono[it * 2] + mono[it * 2 + 1]) / 2 } else mono, rate)
        }
        at += 8 + size
    }
    return null
}

private fun pcm16(bytes: ByteArray, from: Int, length: Int): FloatArray =
    FloatArray(length / 2) { i -> ((bytes[from + i * 2].toInt() and 0xFF) or (bytes[from + i * 2 + 1].toInt() shl 8)).toShort() / 32768f }
