package app.shiny.desktop.audio

import app.aether.mix.*

import app.aether.core.model.MediaId
import app.aether.core.model.Stream
import app.aether.core.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameGrabber
import java.io.File
import java.nio.FloatBuffer
import java.util.Base64
import java.util.concurrent.LinkedBlockingDeque

/**
 * Songs measured ([SongAnalysis]), one at a time on a thread of their own, from their kept file when there is one and
 * their stream otherwise, and kept in a folder of the listener's (a song is measured once). The pages ask for the songs
 * they show ([want]); the latest asked for are measured first. With the data saver on, only kept songs are measured,
 * since measuring a song means fetching all of it.
 */
class AnalysisStore(
    private val scope: CoroutineScope,
    private val folder: File,
    private val streamOf: suspend (MediaId) -> Stream?,
    private val isKept: (MediaId) -> Boolean,
    private val saver: () -> Boolean,
) {
    private val _known = MutableStateFlow<Map<String, SongAnalysis>>(emptyMap())
    /** What's been measured, by the song's id. */
    val known: StateFlow<Map<String, SongAnalysis>> = _known
    private val waiting = LinkedBlockingDeque<Track>()
    private val tried = HashSet<String>()
    private var worker: Job? = null

    /** Measures these songs (those not yet measured), the first of them first. */
    fun want(tracks: List<Track>) {
        val fresh = tracks.filter { it.available && it.id.value !in _known.value }
        if (fresh.isEmpty()) return
        synchronized(tried) {
            fresh.asReversed().forEach { t ->
                if (t.id.value in tried) return@forEach
                // Kept from an earlier run: read at once, nothing fetched.
                read(t.id.value)?.let { a -> _known.update { it + (t.id.value to a) }; tried += t.id.value; return@forEach }
                waiting.remove(t)
                waiting.addFirst(t)
            }
        }
        if (worker?.isActive != true) worker = scope.launch(Dispatchers.IO) { work() }
    }

    /** One song's measurements now, from what's kept or by measuring it here (for the editor's two songs). */
    suspend fun now(track: Track): SongAnalysis? {
        _known.value[track.id.value]?.let { return it }
        read(track.id.value)?.let { a -> _known.update { it + (track.id.value to a) }; return a }
        return measure(track)
    }

    private suspend fun work() {
        while (true) {
            val t = synchronized(tried) { waiting.pollFirst()?.also { tried += it.id.value } } ?: return
            if (t.id.value in _known.value) continue
            if (saver() && !isKept(t.id)) continue
            measure(t)
        }
    }

    /** For the checks: told each song's samples as it's measured. */
    @Volatile internal var onSamples: ((Track, FloatArray) -> Unit)? = null

    private suspend fun measure(t: Track): SongAnalysis? {
        // Twice: the catalogue now and then refuses a stream for a moment.
        val samples = (0 until 2).firstNotNullOfOrNull { attempt ->
            if (attempt > 0) kotlinx.coroutines.delay(1_500)
            streamOf(t.id)?.let { stream -> runCatching { decode(stream) }.getOrNull()?.takeIf { it.size > Analyzer.Rate * 10 } }
        } ?: return null
        onSamples?.invoke(t, samples)
        val a = runCatching { Analyzer.measure(samples) }.getOrNull() ?: return null
        _known.update { it + (t.id.value to a) }
        runCatching { folder.mkdirs(); File(folder, file(t.id.value)).writeText(write(a)) }
        return a
    }

    /** The whole song as mono samples at the measuring rate. */
    private fun decode(stream: Stream): FloatArray {
        val out = FloatArrayList()
        val grabber = FFmpegFrameGrabber(stream.url).apply {
            stream.headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.let { setOption("user_agent", it.value) }
            val others = stream.headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            if (others.isNotEmpty()) setOption("headers", others.entries.joinToString("") { "${it.key}: ${it.value}\r\n" })
            setOption("rw_timeout", "15000000")
            sampleFormat = avutil.AV_SAMPLE_FMT_FLT
            sampleRate = Analyzer.Rate
            audioChannels = 1
            start()
        }
        try {
            while (true) {
                val frame = grabber.grabSamples() ?: break
                val buffer = frame.samples?.firstOrNull() as? FloatBuffer ?: continue
                while (buffer.hasRemaining()) out.add(buffer.get())
                // Nothing longer than 15 minutes is a song to mix.
                if (out.size > Analyzer.Rate * 900) break
            }
        } finally {
            runCatching { grabber.stop(); grabber.release() }
        }
        return out.toArray()
    }

    private fun file(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"

    private fun read(id: String): SongAnalysis? = runCatching {
        val f = File(folder, file(id)).takeIf { it.isFile } ?: return null
        val o = Json.parseToJsonElement(f.readText()) as JsonObject
        fun s(k: String) = (o[k] as? JsonPrimitive)?.content
        // Measured by an earlier way of measuring: measured again.
        if (s("v")?.toIntOrNull() != Version) return null
        fun bytes(k: String) = Base64.getDecoder().decode(s(k).orEmpty()).let { b -> FloatArray(b.size) { (b[it].toInt() and 0xFF) / 255f } }
        SongAnalysis(
            s("duration")!!.toLong(), s("bpm")?.toFloatOrNull(), s("beat")?.toLongOrNull(), s("camelot"), s("key"),
            s("step")!!.toInt(), bytes("envelope"), bytes("bass"),
        )
    }.getOrNull()

    private fun write(a: SongAnalysis): String = buildJsonObject {
        fun pack(x: FloatArray) = Base64.getEncoder().encodeToString(ByteArray(x.size) { (x[it].coerceIn(0f, 1f) * 255).toInt().toByte() })
        put("v", Version); put("duration", a.durationMs); a.bpm?.let { put("bpm", it) }; a.beatMs?.let { put("beat", it) }
        a.camelot?.let { put("camelot", it) }; a.keyName?.let { put("key", it) }
        put("step", a.stepMs); put("envelope", pack(a.envelope)); put("bass", pack(a.bass))
    }.toString()
}

/**
 * How songs are measured now: raised whenever the measuring changes, so what was measured the old way is measured
 * again (2: the tempo counts the two-beat echo, and reggaeton's 3+3+2 no longer reads as 4/3 of its beat).
 */
private const val Version = 3

/** A growing list of floats without boxing each one. */
private class FloatArrayList {
    private var data = FloatArray(1 shl 16)
    var size = 0
        private set
    fun add(x: Float) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = x }
    fun toArray(): FloatArray = data.copyOf(size)
}
