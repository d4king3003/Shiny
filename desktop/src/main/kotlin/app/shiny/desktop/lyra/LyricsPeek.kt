package app.shiny.desktop.lyra

import app.aether.core.lyrics.BetterLyrics
import app.aether.core.lyrics.BiniLyrics
import app.aether.core.lyrics.KuGou
import app.aether.core.lyrics.LrcRed
import app.aether.core.lyrics.LrclibProvider
import app.aether.core.lyrics.LyricsHttp
import app.aether.core.lyrics.LyricsPlus
import app.aether.core.lyrics.LyricsRequest
import app.aether.core.lyrics.Lyrics
import app.aether.core.lyrics.ProviderAnswer
import app.aether.core.lyrics.Unison
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * What every lyrics library answers for a song the catalogue finds (`./gradlew :desktop:lyricsPeek -Pq="soy peor bad bunny"`):
 * the song's length as the catalogue says, and each library's first lines and last line with their times, to see which
 * one is out of step and by how much.
 */
fun main(args: Array<String>): Unit = kotlinx.coroutines.runBlocking {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-lyrics-peek").apply { mkdirs() }
    val shiny = app.shiny.desktop.services(scope, folder, language = "es", volume = 0f, output = { app.shiny.desktop.audio.RecordingOutput() }, keptIn = java.io.File(folder, "Music"))
    val http = OkHttpClient()
    val lh = object : LyricsHttp {
        override suspend fun get(url: String): Pair<Int, String> = reply(url).let { it.code to it.body }
        override suspend fun reply(url: String): LyricsHttp.Reply = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            http.newCall(Request.Builder().url(url).header("User-Agent", "AETHER/2.3 (music player)").build()).execute().use { LyricsHttp.Reply(it.code, it.body?.string().orEmpty(), null) }
        }
    }
    val libraries = listOf(LrcRed(lh), BiniLyrics(lh), BetterLyrics(lh), LyricsPlus(lh), Unison(lh), LrclibProvider(lh), KuGou(lh))
    for (q in args.joinToString(" ").split('|')) {
        val t = (shiny.source.search(q.trim()) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()?.firstOrNull { it.available } ?: continue
        println("== ${t.title} — ${t.artistLine}, album ${t.album?.title}, ${t.durationMs?.let { "%d:%02d".format(it / 60000, it / 1000 % 60) }} kind=${t.kind}")
        val req = LyricsRequest(t.id.toString(), t.title, t.artistLine, t.album?.title, t.durationMs)
        for (lib in libraries) {
            val a = runCatching { lib.lookup(req) }.getOrNull()
            val lines = ((a as? ProviderAnswer.Found)?.lyrics as? Lyrics.Synced)?.lines
            if (lines == null) { println("   ${lib.id}: ${a?.let { it::class.simpleName }}"); continue }
            fun at(ms: Long) = "%d:%05.2f".format(ms / 60000, ms % 60000 / 1000.0)
            val sung = lines.filter { it.text.isNotBlank() }
            println("   ${lib.id}: ${sung.size} lines, first ${at(sung.first().startMs)} «${sung.first().text.take(40)}», last ${at(sung.last().startMs)}${if (sung.first().words.isNotEmpty()) ", word by word" else ""}")
        }
    }
    kotlin.system.exitProcess(0)
}
