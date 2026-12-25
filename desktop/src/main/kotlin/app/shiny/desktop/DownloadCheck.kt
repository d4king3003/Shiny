package app.shiny.desktop

import app.aether.core.model.Capability
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.shiny.desktop.audio.AudioEngine
import app.shiny.desktop.audio.RecordingOutput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/**
 * Keeping songs, end to end (`./gradlew :desktop:downloadCheck`, needs the network): a real song kept in a folder
 * of the check's own, its file whole and tagged, played back by a player whose catalogue can't be reached, and let
 * go of again. The listener's Music folder and library are never touched.
 */
fun main(): Unit = runBlocking {
    val base = File(System.getProperty("java.io.tmpdir"), "shiny-download-check").apply { deleteRecursively(); mkdirs() }
    val music = File(base, "Music")
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String = "") { println("KEEP ${if (ok) "ok  " else "FAIL"} $name${if (detail.isNotEmpty()) "  ($detail)" else ""}"); if (!ok) failed++ }

    val app = services(scope, File(base, "data"), language = "es", volume = 0f, output = { RecordingOutput() }, keptIn = music)
    val songs = (app.source.search("bad bunny dtmf") as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>().orEmpty().filter { it.available }
    check("the catalogue answers a search", songs.size >= 2, "${songs.size} songs")
    if (songs.size < 2) exitProcess(1)
    val song = songs.first()

    // Kept, as the menu's "Descargar" does.
    val started = System.currentTimeMillis()
    app.downloads.keep(listOf(song))
    var seenProgress = 0f
    while (System.currentTimeMillis() - started < 120_000) {
        val e = app.downloads.entries.value[song.id.value]
        if (e != null && e.status == Downloads.Status.Keeping) seenProgress = maxOf(seenProgress, e.progress)
        if (e?.status == Downloads.Status.Kept || e?.status == Downloads.Status.Failed) break
        delay(200)
    }
    val entry = app.downloads.entries.value[song.id.value]
    check("a song is kept", entry?.status == Downloads.Status.Kept, "${entry?.status} ${entry?.why.orEmpty()} in ${(System.currentTimeMillis() - started) / 1000} s, progress seen up to ${(seenProgress * 100).toInt()} %")
    val file = entry?.file
    check("its file is in the Music folder, named for the song", file != null && file.isFile && file.parentFile == music && file.name.contains(song.title.take(3)), file?.name.orEmpty())
    check("the file is a real, whole song", (file?.length() ?: 0) > 500_000, "${(file?.length() ?: 0) / 1024} KB")

    // Opened as any player would: its tags, and its sound.
    val grabber = org.bytedeco.javacv.FFmpegFrameGrabber(file)
    val opened = runCatching { grabber.start(); true }.getOrDefault(false)
    // An Ogg Opus file carries its tags on its audio stream; an M4A, on the file.
    fun tag(key: String) = grabber.getMetadata(key) ?: grabber.getAudioMetadata(key) ?: grabber.getAudioMetadata(key.uppercase())
    val title = tag("title")
    val artist = tag("artist")
    val hasCover = (grabber.getAudioMetadata("METADATA_BLOCK_PICTURE") ?: grabber.getAudioMetadata("metadata_block_picture")) != null || (grabber.formatContext?.nb_streams() ?: 0) > 1
    val hasLyrics = tag("lyrics") != null
    val seconds = grabber.lengthInTime / 1_000_000.0
    var samples = 0
    if (opened) repeat(200) { grabber.grabSamples()?.let { f -> samples += f.samples?.firstOrNull()?.limit() ?: 0 } }
    runCatching { grabber.stop(); grabber.release() }
    check("FFmpeg opens the file", opened, "${file?.extension}, %.0f s".format(seconds))
    check("its tags say which song it is", title == song.title && artist?.contains(song.artists.first().name) == true, "title=$title, artist=$artist")
    println("KEEP      cover in the file: $hasCover, words in the file: $hasLyrics")
    check("its length is the song's", song.durationMs == null || kotlin.math.abs(seconds * 1000 - song.durationMs!!) < 3_000, "%.0f s against %d s".format(seconds, (song.durationMs ?: 0) / 1000))
    check("its sound decodes", samples > 10_000, "$samples samples")

    // Played with no catalogue at all: the kept file is all there is.
    val nowhere = object : MusicSource {
        override val id = "nowhere"
        override val name = "Sin conexión"
        override val capabilities = emptySet<Capability>()
    }
    val engine = AudioEngine(RecordingOutput(paced = true)).apply { volume = 0f }
    val offline = Player(scope, nowhere, engine, kept = app.downloads::streamOf)
    offline.play(listOf(song))
    val from = System.currentTimeMillis()
    while (System.currentTimeMillis() - from < 15_000 && engine.sound.value.positionMs < 2_000) delay(100)
    check("a kept song plays with no connection", engine.sound.value.positionMs >= 2_000 && engine.sound.value.error == null, "position ${engine.sound.value.positionMs} ms, error ${engine.sound.value.error}")
    engine.stop()
    val notKept = songs[1]
    offline.play(listOf(notKept))
    delay(1_500)
    check("a song not kept says it can't play with no connection", offline.playback.value.error != null || engine.sound.value.positionMs == 0L, offline.playback.value.error.toString())
    engine.stop()

    // Remembered, and let go of.
    delay(500)
    val again = services(scope, File(base, "data"), language = "es", volume = 0f, output = { RecordingOutput() }, keptIn = music)
    check("kept songs are remembered after a restart", again.downloads.fileOf(song.id) == file)
    again.downloads.forget(song.id)
    check("letting a song go deletes its file", file?.exists() == false && again.downloads.fileOf(song.id) == null)
    delay(300)
    val third = services(scope, File(base, "data"), language = "es", volume = 0f, output = { RecordingOutput() }, keptIn = music)
    check("and it stays gone after a restart", third.downloads.entries.value.isEmpty())

    base.deleteRecursively()
    println(if (failed == 0) "KEEP ALL PASSED" else "KEEP $failed FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}
