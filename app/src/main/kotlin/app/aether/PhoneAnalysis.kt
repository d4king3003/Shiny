package app.aether

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.ConnectivityManager
import app.aether.core.model.MediaId
import app.aether.core.model.Outcome
import app.aether.core.model.Stream
import app.aether.core.model.Track
import app.aether.mix.Analyzer
import app.aether.mix.SongAnalysis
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
import java.io.File
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.LinkedBlockingDeque

/**
 * Songs measured on the phone (their tempo, key and wave, by the same measuring as on the computer, `core:mix`), one
 * at a time in the background, and kept in the app's own folder (a song is measured once). Measuring a song means
 * reading all of it: kept songs are measured any time, the others only on Wi-Fi with the data saver off, so it never
 * costs the listener's mobile data.
 */
class PhoneAnalysis(
    private val context: Context,
    private val scope: CoroutineScope,
    private val streamOf: suspend (MediaId) -> Stream?,
    private val keptUri: (MediaId) -> android.net.Uri?,
    private val saver: () -> Boolean,
    private val http: okhttp3.OkHttpClient,
) {
    private val folder = File(context.filesDir, "analysis")
    private val _known = MutableStateFlow<Map<String, SongAnalysis>>(emptyMap())
    /** What's been measured, by the song's id. */
    val known: StateFlow<Map<String, SongAnalysis>> = _known
    private val waiting = LinkedBlockingDeque<Track>()
    private val tried = HashSet<String>()
    private var worker: Job? = null

    /** Measures these songs (those not yet measured), the first of them first. */
    fun want(tracks: List<Track>) {
        synchronized(tried) {
            tracks.filter { it.available && it.id.value !in _known.value }.asReversed().forEach { t ->
                if (t.id.value in tried) return@forEach
                read(t.id.value)?.let { a -> _known.update { it + (t.id.value to a) }; tried += t.id.value; return@forEach }
                waiting.remove(t); waiting.addFirst(t)
            }
        }
        if (worker?.isActive != true) worker = scope.launch(Dispatchers.IO) { work() }
    }

    /** One song's measurements now, from what's kept or by measuring it here (the editor's two songs, Automix). */
    suspend fun now(track: Track): SongAnalysis? {
        _known.value[track.id.value]?.let { return it }
        read(track.id.value)?.let { a -> _known.update { it + (track.id.value to a) }; return a }
        if (!mayFetch(track.id)) return null
        return measure(track)
    }

    /** Whether a song may be read whole now: kept on the phone, or on Wi-Fi with the data saver off. */
    fun mayFetch(id: MediaId): Boolean {
        if (keptUri(id) != null) return true
        if (saver()) return false
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return !cm.isActiveNetworkMetered
    }

    private suspend fun work() {
        while (true) {
            val t = synchronized(tried) { waiting.pollFirst()?.also { tried += it.id.value } } ?: return
            if (t.id.value in _known.value || !mayFetch(t.id)) { android.util.Log.i("ShinyMix", "not now: ${t.title} (may fetch: ${mayFetch(t.id)})"); synchronized(tried) { tried -= t.id.value }; continue }
            measure(t)
        }
    }

    private suspend fun measure(t: Track): SongAnalysis? {
        val t0 = System.currentTimeMillis()
        android.util.Log.i("ShinyMix", "measuring ${t.title}")
        val samples = (0 until 2).firstNotNullOfOrNull { attempt ->
            if (attempt > 0) kotlinx.coroutines.delay(1_500)
            runCatching {
                val kept = keptUri(t.id)
                if (kept != null) decode { it.setDataSource(context, kept, null) }
                else streamOf(t.id)?.let { s -> fetched(s)?.let { file -> try { decode { it.setDataSource(file.path) } } finally { file.delete() } } }
            }.onFailure { android.util.Log.w("ShinyMix", "couldn't read ${t.title}: $it") }.getOrNull()?.takeIf { it.size > Analyzer.Rate * 10 }
        } ?: return null.also { android.util.Log.w("ShinyMix", "nothing to measure for ${t.title}") }
        val a = runCatching { Analyzer.measure(samples) }.onFailure { android.util.Log.w("ShinyMix", "measuring failed: $it") }.getOrNull() ?: return null
        android.util.Log.i("ShinyMix", "${t.title}: ${a.bpm} BPM ${a.camelot} in ${System.currentTimeMillis() - t0} ms")
        _known.update { it + (t.id.value to a) }
        runCatching { folder.mkdirs(); File(folder, file(t.id.value)).writeText(write(a)) }
        return a
    }

    /**
     * The song's file fetched whole into the app's cache, half a megabyte at a time: asked for in one go, the catalogue
     * hands it out no faster than it plays; asked for in pieces, at once. Null if it can't be fetched.
     */
    private fun fetched(s: Stream): File? {
        val file = File.createTempFile("measure-", ".audio", context.cacheDir)
        val piece = 512 * 1024L
        var at = 0L
        var total = Long.MAX_VALUE
        try {
            file.outputStream().use { out ->
                while (at < total) {
                    val request = okhttp3.Request.Builder().url(s.url).apply { s.headers.forEach { (k, v) -> header(k, v) } }
                        .header("Range", "bytes=$at-${at + piece - 1}").build()
                    http.newCall(request).execute().use { r ->
                        if (!r.isSuccessful) return null.also { file.delete(); android.util.Log.w("ShinyMix", "fetch: HTTP ${r.code}") }
                        // The whole length, from "bytes a-b/total" (or the body, when the server sent it all at once).
                        total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: Long.MIN_VALUE
                        val bytes = r.body?.bytes() ?: return null.also { file.delete() }
                        out.write(bytes)
                        at += bytes.size
                        if (total == Long.MIN_VALUE || bytes.isEmpty()) total = at
                    }
                    // Nothing larger than 40 MB is a song to measure.
                    if (at > 40L * 1024 * 1024) break
                }
            }
            return file
        } catch (e: Exception) {
            android.util.Log.w("ShinyMix", "fetch failed: $e")
            file.delete()
            return null
        }
    }

    /**
     * A whole song as mono samples at the measuring rate: decoded by the phone's own decoders, its channels averaged,
     * and brought to the rate by taking the samples nearest each point (enough for tempo, key and loudness).
     */
    private fun decode(open: (MediaExtractor) -> Unit): FloatArray? {
        val extractor = MediaExtractor()
        try {
            open(extractor)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()
            val out = FloatList()
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var pcmFloat = false
            var phase = 0.0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            try {
                outer@ while (true) {
                    // Every input buffer the decoder has free is filled at once, without waiting; then every output
                    // ready is taken; only when neither moved does the loop pause a moment (a millisecond).
                    var moved = false
                    while (!inputDone) {
                        val i = codec.dequeueInputBuffer(0)
                        if (i < 0) break
                        moved = true
                        val buf = codec.getInputBuffer(i)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
                    }
                    val o = codec.dequeueOutputBuffer(info, if (moved) 0 else 1_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = codec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        pcmFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    } else if (o >= 0) {
                        val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.LITTLE_ENDIAN)
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        val step = rate.toDouble() / Analyzer.Rate
                        val frameBytes = channels * (if (pcmFloat) 4 else 2)
                        val frames = info.size / frameBytes
                        var f = 0
                        while (f < frames) {
                            if (phase <= 0.0) {
                                var sum = 0f
                                for (c in 0 until channels) {
                                    val at = info.offset + f * frameBytes + c * (if (pcmFloat) 4 else 2)
                                    sum += if (pcmFloat) buf.getFloat(at) else buf.getShort(at) / 32768f
                                }
                                out.add(sum / channels)
                                phase += step
                            }
                            phase -= 1.0
                            f++
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break@outer
                        // Nothing longer than fifteen minutes is a song to mix.
                        if (out.size > Analyzer.Rate * 900) break@outer
                    }
                }
            } finally {
                runCatching { codec.stop() }; codec.release()
            }
            return out.toArray()
        } finally {
            extractor.release()
        }
    }

    private fun file(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json"

    private fun read(id: String): SongAnalysis? = runCatching {
        val f = File(folder, file(id)).takeIf { it.isFile } ?: return null
        val o = Json.parseToJsonElement(f.readText()) as JsonObject
        fun s(k: String) = (o[k] as? JsonPrimitive)?.content
        if (s("v")?.toIntOrNull() != Version) return null
        fun bytes(k: String) = Base64.getDecoder().decode(s(k).orEmpty()).let { b -> FloatArray(b.size) { (b[it].toInt() and 0xFF) / 255f } }
        SongAnalysis(s("duration")!!.toLong(), s("bpm")?.toFloatOrNull(), s("beat")?.toLongOrNull(), s("camelot"), s("key"), s("step")!!.toInt(), bytes("envelope"), bytes("bass"))
    }.getOrNull()

    private fun write(a: SongAnalysis): String = buildJsonObject {
        fun pack(x: FloatArray) = Base64.getEncoder().encodeToString(ByteArray(x.size) { (x[it].coerceIn(0f, 1f) * 255).toInt().toByte() })
        put("v", Version); put("duration", a.durationMs); a.bpm?.let { put("bpm", it) }; a.beatMs?.let { put("beat", it) }
        a.camelot?.let { put("camelot", it) }; a.keyName?.let { put("key", it) }
        put("step", a.stepMs); put("envelope", pack(a.envelope)); put("bass", pack(a.bass))
    }.toString()

    private companion object {
        /** The measuring's version, as on the computer: what was measured an older way is measured again. */
        const val Version = 3
    }
}

/** A growing list of floats without boxing each one. */
private class FloatList {
    private var data = FloatArray(1 shl 16)
    var size = 0
        private set
    fun add(x: Float) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = x }
    fun toArray(): FloatArray = data.copyOf(size)
}

/** The stream to measure a song from: the catalogue's smaller one, which is enough to measure. */
suspend fun Container.measuringStream(id: MediaId): Stream? =
    (sources.stream(id, efficient = true) as? Outcome.Ok)?.value
