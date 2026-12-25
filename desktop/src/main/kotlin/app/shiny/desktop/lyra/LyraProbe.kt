package app.shiny.desktop.lyra

import java.io.File
import kotlin.system.exitProcess

/**
 * Lyra's ears and voice, measured on this computer (`./gradlew :desktop:lyraProbe`): her voice says a few requests,
 * and Whisper is asked what it heard, with the names it should expect. Nothing here touches the network.
 */
fun main() {
    val folder = lyraFolder()
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String) { println("LYRA ${if (ok) "ok  " else "FAIL"} $name  ($detail)"); if (!ok) failed++ }

    val voice = PiperVoice(folder)
    check("her voice is on this computer", voice.ready, voice.whyNot ?: "Piper and es_MX-claude-high")
    val made = System.nanoTime()
    val ears = Ears(File(folder, "whisper/ggml-small-q5_1.bin"))
    println("LYRA      Whisper loaded in %.1f s".format((System.nanoTime() - made) / 1e9))

    val hints = listOf("Feid", "Karol G", "Bad Bunny", "Rauw Alejandro", "Daddy Yankee", "Mora")
    val said = listOf(
        "Lyra, pon la canción llamada de emergencia.",
        "Pon algo de Karol G.",
        "Siguiente canción.",
        "Ponme Rauw Alejandro.",
    )
    var understood = 0
    for (sentence in said) {
        val audio = voice.speakToSamples(sentence) ?: run { check("her voice says \"$sentence\"", false, "no audio"); continue }
        val start = System.nanoTime()
        val heard = ears.hear(toEarRate(audio.samples, audio.rate), hints)
        val seconds = (System.nanoTime() - start) / 1e9
        val words = plainWords(sentence).filter { it.length > 3 }
        val caught = words.count { it in plainWords(heard) }
        val ok = caught >= words.size - 1
        if (ok) understood++
        println("LYRA ${if (ok) "    " else "miss"} Whisper heard \"$sentence\" as \"$heard\" in %.1f s for %.1f s of speech".format(seconds, audio.samples.size.toDouble() / audio.rate))
    }
    // A synthetic voice says some names oddly (it reads "Rauw" and "Feid" as English): what matters is the whole way, below.
    check("Whisper hears most requests word for word", understood >= said.size - 1, "$understood of ${said.size}")
    ears.close()

    // The whole way, with no Claude key (the rules alone): her voice asks, Whisper hears, the catalogue answers.
    val data = File(System.getProperty("java.io.tmpdir"), "shiny-lyra-probe").apply { deleteRecursively(); mkdirs() }
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val shiny = app.shiny.desktop.services(scope, data, language = "es", volume = 0f, output = { app.shiny.desktop.audio.RecordingOutput(paced = true) }, keptIn = File(data, "Music"))
    // Silent: nothing is said aloud on this computer's speakers by a check.
    shiny.settings.change { it.copy(lyraSpeaks = false) }
    kotlinx.coroutines.runBlocking {
        // A history like a real one: the artists' own songs, each with who made it.
        for (who in listOf("feid", "rauw alejandro", "karol g")) {
            val artist = (shiny.source.search(who) as? app.aether.core.model.Outcome.Ok)?.value?.items?.filterIsInstance<app.aether.core.model.Artist>()?.firstOrNull() ?: continue
            (shiny.source.artist(artist.id) as? app.aether.core.model.Outcome.Ok)?.value?.topTracks?.take(3)?.forEach { shiny.library.played(it) }
        }
        suspend fun ask(sentence: String): String {
            val audio = voice.speakToSamples(sentence) ?: return "(no audio)"
            shiny.lyra.handle(toEarRate(audio.samples, audio.rate))
            kotlinx.coroutines.delay(400)
            return shiny.lyra.state.value.let { "heard \"${it.heard}\", said \"${it.said}\"" }
        }
        // The listener's own words, from the first time they spoke of Lyra: the song is Daddy Yankee's "Llamado de Emergencia".
        val s0 = ask("Pon la canción llamada de emergencia.")
        val now0 = shiny.player.playback.value.current
        check("\"pon la canción llamada de emergencia\" finds a song of that name (rules only: Daddy Yankee's or another \"Llamada de Emergencia\"; with Claude, Daddy Yankee)", now0 != null && app.shiny.desktop.plain(now0.title).let { t -> t.contains("llamad") && t.contains("emergencia") }, "$s0 → ${now0?.title} — ${now0?.artistLine}")
        val s1 = ask("Pon Llamado de Emergencia de Daddy Yankee.")
        val now1 = shiny.player.playback.value.current
        check("\"pon Llamado de Emergencia de Daddy Yankee\" puts it on", now1 != null && app.shiny.desktop.plain(now1.title).contains("emergencia") && now1.artistLine.contains("Yankee", ignoreCase = true), "$s1 → ${now1?.title} — ${now1?.artistLine}")
        val s2 = ask("Ponme algo de Rauw Alejandro.")
        val now2 = shiny.player.playback.value.current
        check("\"ponme algo de Rauw Alejandro\" puts him on (rules only)", now2?.artistLine?.contains("Rauw", ignoreCase = true) == true, "$s2 → ${now2?.title} — ${now2?.artistLine}")
        val s3 = ask("Siguiente.")
        val now3 = shiny.player.playback.value.current
        check("\"siguiente\" moves on", now3 != null && now3.id != now2?.id, "$s3 → ${now3?.title}")
    }
    shiny.player.engine.stop()
    voice.close()
    data.deleteRecursively()
    println(if (failed == 0) "LYRA ALL PASSED" else "LYRA $failed FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}

private fun plainWords(text: String) = app.shiny.desktop.plain(text).replace(Regex("""[^\p{L}\p{N} ]"""), " ").split(' ').filter { it.isNotBlank() }
