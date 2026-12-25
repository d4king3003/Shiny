package app.shiny.desktop

import app.aether.core.model.MediaId
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Stream
import app.aether.core.model.Track
import app.shiny.desktop.kept.Mp4Tags
import app.shiny.desktop.kept.OggOpus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile

/*
 * Songs kept on the computer to play with no connection, as the phone keeps them (player/.../Downloads.kt and
 * KeptFiles.kt): each is a music file of its own in the listener's Music folder (Music\Shiny), the very audio that
 * streamed, never encoded again (YouTube's Opus moved from its WebM into an Ogg Opus file, its AAC kept as the M4A it
 * is), with the song's title, artist, album, cover and words in its tags. Any player opens them, and they can be
 * copied or deleted like any music. Which file is which song lives in Shiny's own list (kept.json), with the whole
 * track, so a kept song plays as itself with no network at all.
 */

/** Where the kept files go: the listener's own Music folder, in a folder for Shiny. */
fun keptFolder(): File = File(System.getProperty("user.home"), "Music${File.separator}Shiny")

class Downloads(
    private val scope: CoroutineScope,
    private val source: MusicSource,
    private val http: OkHttpClient,
    /** Shiny's list of what's kept and where. */
    private val index: File,
    /** Where the files go. */
    private val folder: File = keptFolder(),
    /** A song's words as LRC, for its file's tags, when they're known; null otherwise. */
    private val lyricsOf: suspend (Track) -> String? = { null },
) {
    enum class Status { Queued, Keeping, Kept, Failed }

    /** A song being kept or kept: how it stands, how far along (0..1), its file once whole, and why it failed. */
    data class Entry(val track: Track, val status: Status, val progress: Float = 0f, val file: File? = null, val why: String? = null)

    private val _entries = MutableStateFlow(read())
    /** By song id: everything kept, being kept, or that couldn't be. */
    val entries: StateFlow<Map<String, Entry>> = _entries
    private val jobs = HashMap<String, Job>()
    private val two = Semaphore(2)

    /** The file of [id] when it's kept whole, for the player. */
    fun fileOf(id: MediaId): File? = _entries.value[id.value]?.takeIf { it.status == Status.Kept }?.file?.takeIf { it.isFile }

    /** [id]'s kept file as a stream the audio engine opens like any other. */
    fun streamOf(id: MediaId): Stream? = fileOf(id)?.let { Stream(url = it.absolutePath, cacheKey = "kept:${id.value}", contentLength = it.length()) }

    /** Keeps [tracks] that aren't kept or being kept yet; ones that failed are tried again. */
    fun keep(tracks: List<Track>) {
        for (t in tracks.distinctBy { it.id }) {
            val now = _entries.value[t.id.value]
            if (now != null && now.status != Status.Failed) continue
            if (!t.available) continue
            set(t.id.value, Entry(t, Status.Queued))
            jobs[t.id.value] = scope.launch(Dispatchers.IO) {
                two.withPermit { keepOne(t) }
            }
        }
    }

    /** Lets a kept song go (its file deleted: it's Shiny's own), or stops one being kept. */
    fun forget(id: MediaId) {
        jobs.remove(id.value)?.cancel()
        val entry = _entries.value[id.value] ?: return
        entry.file?.takeIf { it.isFile && it.parentFile == folder }?.delete()
        _entries.update { it - id.value }
        write()
    }

    /** Kept songs whose files the listener deleted themselves are no longer kept. */
    fun prune() {
        val gone = _entries.value.filterValues { it.status == Status.Kept && it.file?.isFile != true }.keys
        if (gone.isEmpty()) return
        _entries.update { it - gone }
        write()
    }

    /** How much room the kept files take, in bytes. */
    fun size(): Long = _entries.value.values.sumOf { it.file?.takeIf { f -> f.isFile }?.length() ?: 0L }

    private fun set(id: String, entry: Entry) = _entries.update { it + (id to entry) }

    private suspend fun keepOne(track: Track) {
        val id = track.id.value
        val work = File(index.parentFile, "keeping").apply { mkdirs() }
        val raw = File(work, "${id.hashCode()}.part")
        try {
            set(id, Entry(track, Status.Keeping, 0f))
            val stream = when (val a = source.stream(track.id, efficient = false)) {
                is Outcome.Ok -> a.value
                is Outcome.Err -> return fail(track, words(a.error))
            }
            if (stream.manifest != Stream.Manifest.NONE) return fail(track, "Esta canción solo se transmite por partes y no se puede guardar.")
            fetch(stream, raw) { done -> set(id, Entry(track, Status.Keeping, done * 0.95f)) }
            val head = raw.inputStream().use { input -> ByteArray(12).also { input.read(it) } }
            val webm = head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() && head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
            val mp4 = String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
            if (!webm && !mp4) return fail(track, "El audio llegó en un formato que no se puede guardar.")
            val lyrics = runCatching { lyricsOf(track) }.getOrNull()
            val cover = runCatching { cover(track) }.getOrNull()
            folder.mkdirs()
            val target = freeName(track, if (webm) "opus" else "m4a")
            val half = File(folder, target.name + ".part")
            val written = runCatching {
                half.outputStream().buffered(256 * 1024).use { out ->
                    if (webm) OggOpus.remux(raw, out, OggOpus.Tags(track.title, track.artistLine.takeIf { it.isNotBlank() }, track.album?.title, track.year, track.trackNumber, lyrics, cover, aether = jsonOf(track).toString()))
                    else {
                        val tags = Mp4Tags.Tags(track.title, track.artistLine.takeIf { it.isNotBlank() }, track.album?.title, track.year, track.trackNumber, lyrics, cover, aether = jsonOf(track).toString())
                        // Tagged where it can be done safely; as it came otherwise.
                        if (!Mp4Tags.write(raw, out, tags)) raw.inputStream().use { it.copyTo(out, 256 * 1024) }
                        true
                    }
                }
            }.getOrDefault(false)
            if (!written || !half.renameTo(target)) {
                half.delete()
                return fail(track, "No se pudo escribir el archivo en ${folder.path}.")
            }
            set(id, Entry(track, Status.Kept, 1f, target))
            write()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(track, "Se cortó la conexión mientras se guardaba.")
        } finally {
            raw.delete()
            jobs.remove(id)
        }
    }

    private fun fail(track: Track, why: String) {
        if (_entries.value.containsKey(track.id.value)) set(track.id.value, Entry(track, Status.Failed, 0f, why = why))
    }

    /**
     * The stream's whole audio into [to], a piece at a time (YouTube slows a song asked for in one go, and a piece
     * that fails is asked for again), saying how far it's got.
     */
    private fun fetch(stream: Stream, to: File, progress: (Float) -> Unit) {
        RandomAccessFile(to, "rw").use { out ->
            out.setLength(0)
            var at = 0L
            var total = stream.contentLength ?: -1L
            var tries = 0
            while (total < 0 || at < total) {
                val end = at + Piece - 1
                val request = Request.Builder().url(stream.url).apply {
                    stream.headers.forEach { (k, v) -> header(k, v) }
                    header("Range", "bytes=$at-${if (total > 0) minOf(end, total - 1) else end}")
                }.build()
                val ok = runCatching {
                    http.newCall(request).execute().use { r ->
                        if (r.code == 416 && total < 0) { total = at; return@use true }
                        if (!r.isSuccessful) return@use false
                        if (total < 0) total = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: r.body?.contentLength()?.takeIf { r.code == 200 } ?: -1L
                        val body = r.body ?: return@use false
                        // A server that answers the whole file to a piece's question is read to the end.
                        if (r.code == 200) out.seek(0).also { at = 0 }
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                at += n
                                if (total > 0) progress((at.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                        if (r.code == 200) total = at
                        true
                    }
                }.getOrDefault(false)
                if (!ok) {
                    if (++tries > 4) throw IllegalStateException("piece failed")
                    Thread.sleep(800L * tries)
                } else tries = 0
                if (total < 0) throw IllegalStateException("no length")
            }
        }
    }

    /** The song's cover as a JPEG or PNG, the pictures every player opens from inside an audio file. */
    private fun cover(track: Track): ByteArray? {
        val url = track.artwork.url(1200) ?: return null
        val bytes = http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.bytes() else null } ?: return null
        val jpeg = bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val png = bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()
        if (jpeg || png) return bytes
        return runCatching { org.jetbrains.skia.Image.makeFromEncoded(bytes).encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 92)?.bytes }.getOrNull()
    }

    /** "Artist - Title.opus", and "(2)" when another song already has that name. */
    private fun freeName(track: Track, extension: String): File {
        fun clean(s: String) = s.replace(Illegal, " ").replace(Spaces, " ").trim().trim('.')
        val artist = clean(track.artists.firstOrNull()?.name.orEmpty())
        val title = clean(track.title)
        val stem = when {
            artist.isEmpty() -> title
            title.isEmpty() -> artist
            else -> "$artist - $title"
        }.ifEmpty { track.id.value }.take(120).trimEnd()
        var file = File(folder, "$stem.$extension")
        var n = 2
        while (file.exists()) file = File(folder, "$stem ($n).$extension").also { n++ }
        return file
    }

    private fun read(): Map<String, Entry> = runCatching {
        val array = Json.parseToJsonElement(index.readText()) as JsonArray
        array.mapNotNull { e ->
            val track = trackOf(e.at("track")) ?: return@mapNotNull null
            val file = e.text("file")?.let(::File) ?: return@mapNotNull null
            track.id.value to Entry(track, Status.Kept, 1f, file)
        }.toMap()
    }.getOrDefault(emptyMap())

    @Synchronized
    private fun write() {
        val kept = _entries.value.values.filter { it.status == Status.Kept && it.file != null }
        runCatching {
            index.parentFile?.mkdirs()
            val part = File(index.parentFile, index.name + ".part")
            part.writeText(buildJsonArray { kept.forEach { e -> add(buildJsonObject { put("track", jsonOf(e.track)); put("file", e.file!!.absolutePath) }) } }.toString())
            java.nio.file.Files.move(part.toPath(), index.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }

    private companion object {
        const val Piece = 4L * 1024 * 1024
        val Illegal = Regex("""[\\/:*?"<>|\x00-\x1F]""")
        val Spaces = Regex("""\s+""")
    }
}

/** A song's words as LRC, for a kept file's tags: timed lines when they're timed, plain lines otherwise. */
fun lrcOf(lyrics: app.aether.core.lyrics.Lyrics): String? = when (lyrics) {
    is app.aether.core.lyrics.Lyrics.Synced -> lyrics.lines.joinToString("\n") { l ->
        val ms = l.startMs.coerceAtLeast(0)
        "[%02d:%02d.%02d]%s".format(ms / 60_000, (ms / 1000) % 60, (ms % 1000) / 10, l.text)
    }
    is app.aether.core.lyrics.Lyrics.Plain -> lyrics.lines.joinToString("\n")
    else -> null
}?.takeIf { it.isNotBlank() }
