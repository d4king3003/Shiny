package app.shiny.desktop.ui

import androidx.compose.runtime.mutableStateMapOf
import app.aether.core.lyrics.LrcParser
import app.aether.core.lyrics.Lyrics
import app.aether.core.model.Track
import app.shiny.desktop.shinyFolder
import java.io.File
import java.security.MessageDigest
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/*
 * "Otras letras": the other timed words LRCLIB has for a song, gone through one press at a time.
 * The one chosen is kept in a file of its own and is there the next time.
 */
object DeskVersions {
    private class Words(val raw: String, val lyrics: Lyrics.Synced)

    private val found = mutableStateMapOf<String, List<Words>>()
    private val at = mutableStateMapOf<String, Int>()
    private val asking = mutableStateMapOf<String, Boolean>()
    /** What was chosen since Shiny opened; null there is "the ones that came by themselves". */
    private val live = mutableStateMapOf<String, Words?>()
    private val read = HashMap<String, Words?>()
    private val kept by lazy { LyricsChoices(File(shinyFolder(), "lyrics-chosen")) }

    private fun saved(id: String): Words? = if (id in live) live[id] else read.getOrPut(id) { kept.read(id)?.let { raw -> LrcParser.synced(raw)?.let { Words(raw, it) } } }

    /** The other words chosen for the song, or null for the ones that came by themselves. */
    fun chosen(id: String): Lyrics.Synced? = saved(id)?.lyrics

    fun label(id: String): String = when {
        asking[id] == true -> "Buscando…"
        found[id]?.isEmpty() == true -> "No hay otras"
        (at[id] ?: 0) > 0 -> "Letra ${at[id]} de ${found[id]?.size}"
        saved(id) != null -> "Letra guardada"
        else -> "Otras letras"
    }

    /** On to the next; after the last, back to the first one. */
    suspend fun next(track: Track, http: OkHttpClient) {
        val id = track.id.toString()
        if (asking[id] == true) return
        if (found[id] == null) {
            asking[id] = true
            // A search that failed leaves nothing kept, so the next press asks again.
            runCatching { search(track, http) }.onSuccess { found[id] = it }
            asking[id] = false
        }
        val all = found[id]?.takeIf { it.isNotEmpty() } ?: return
        // After a restart, on from the one that was kept.
        val from = at[id] ?: saved(id)?.let { s -> all.indexOfFirst { it.raw == s.raw } + 1 } ?: 0
        val to = (from + 1) % (all.size + 1)
        at[id] = to
        val words = all.getOrNull(to - 1)
        live[id] = words
        runCatching { kept.write(id, words?.raw) }
    }

    private suspend fun search(track: Track, http: OkHttpClient): List<Words> = withContext(Dispatchers.IO) {
        fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")
        val title = track.title.substringBefore(" (")
        val artist = track.artists.firstOrNull()?.name ?: track.artistLine
        val url = "https://lrclib.net/api/search?track_name=${enc(title)}&artist_name=${enc(artist)}"
        http.newCall(Request.Builder().url(url).header("User-Agent", "Shiny").build()).execute().use { reply ->
            check(reply.isSuccessful)
            val seconds = (track.durationMs ?: 0L) / 1000
            Json.parseToJsonElement(reply.body!!.string()).jsonArray.map { it.jsonObject }
                // The recordings closest in length first: their times fit best.
                .sortedBy { r -> r["duration"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.let { kotlin.math.abs(it - seconds) } ?: 1e9 }
                .mapNotNull { it["syncedLyrics"]?.jsonPrimitive?.contentOrNull }
                .distinct()
                .mapNotNull { raw -> LrcParser.synced(raw)?.let { Words(raw, it) } }
                .take(8)
        }
    }
}

/** One file for each song that has words of the listener's choosing. */
internal class LyricsChoices(private val folder: File) {
    private fun file(id: String) = File(folder, MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) } + ".lrc")

    fun read(id: String): String? = file(id).takeIf { it.isFile }?.readText()

    fun write(id: String, words: String?) {
        if (words == null) file(id).delete()
        else {
            folder.mkdirs()
            file(id).writeText(words)
        }
    }
}
