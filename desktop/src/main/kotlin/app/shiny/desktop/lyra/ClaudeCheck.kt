package app.shiny.desktop.lyra

import app.shiny.desktop.shinyFolder
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/**
 * Lyra's understanding through Claude, with the key the listener pasted in Settings (`./gradlew :desktop:lyraClaudeCheck`):
 * the key is read from Shiny's sealed store and never printed. A few requests as Whisper might mishear them go to
 * Claude as text, and the catalogue is asked for what Claude made of them. Each request costs a fraction of a cent.
 */
fun main(): Unit = runBlocking {
    val secrets = Secrets(File(shinyFolder(), "secrets.json"))
    val key = secrets.get(Secrets.Claude)
    if (key.isNullOrBlank()) {
        println("CLAUDE no key yet: paste one in Shiny, Ajustes → DJ Lyra → Pegar clave")
        exitProcess(2)
    }
    println("CLAUDE using the key in Shiny's sealed store (${secrets.hint(Secrets.Claude)})")
    val model = System.getenv("LYRA_MODEL") ?: "claude-haiku-5-5"
    val claude = ClaudeUnderstanding({ key }, { model }, { Phrases(System.getenv("LYRA_STYLE") ?: "paisa", "Ctrl izq. + F").forClaude })
    val data = File(System.getProperty("java.io.tmpdir"), "shiny-claude-check").apply { deleteRecursively(); mkdirs() }
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val shiny = app.shiny.desktop.services(scope, data, language = "es", volume = 0f, output = { app.shiny.desktop.audio.RecordingOutput() }, keptIn = File(data, "Music"))
    var failed = 0
    // As Whisper wrote them in the checks, mistakes and all, and what each should come to.
    val heard = listOf(
        "Pon la canción llamada de emergencia" to "llamado de emergencia",
        "Pon Yamado de Emergencia de Dady Yankee" to "llamado de emergencia",
        "Pome algo de Rahu Alejandro" to "rauw alejandro",
        "ponme esa de carolce que se llama provenza" to "provenza",
        "siguente" to "Next",
        // The volume, as the listener asked for it on 16-nov-2026.
        "Baja el volumen a un 20%" to "VolumeSet 20",
        "Pom cambia el volumen de la canción un 20%" to "Volume",
        "súbele un poquito" to "VolumeUp",
        "pon el volumen a la mitad" to "VolumeSet 50",
        "Se Pedí Panamera" to "panamera",
        // English songs as Whisper wrote them on 16-nov-2026.
        "Scrip de Radiohead" to "creep",
        "Ponme la canción, We Can Game, The Chris Isaac," to "wicked game",
        "Con alguna canción de Bad Bunny?" to "bad bunny",
        "Pono la canción para que las pases bien de arcanjen." to "pases bien",
        // The song, not its music video (the words are timed to the song).
        "Soy Peor de Bad Bunny" to "soy peor",
        "Humo de Chencho Corleone" to "humo",
        // The DJ mode, asked for by voice.
        "ponme algo para relajarme" to "Dj",
        "Lyra, pon el modo DJ" to "Dj",
        "cámbiame el ambiente" to "Dj",
        // Answers to her question "¿qué querés escuchar hoy?" (marked with ?): the DJ mode with that mood.
        "?urbano" to "Dj urbano",
        "?Reggaetón." to "Dj reggaeton",
        "?algo en inglés" to "ingles",
        "?Una cumbia, mor" to "Dj cumbia",
        "?Lo que vos querás" to "Dj",
        "?Ponme Provenza de Karol G" to "provenza",
    )
    // As the app does when the keys go down: the connection opened while the listener speaks.
    claude.warm()
    kotlinx.coroutines.delay(1_500)
    for ((text, want) in heard) {
        val start = System.nanoTime()
        val asked = text.startsWith("?")
        val said = text.removePrefix("?")
        val wish = claude.understand(said, Situation(null, null, null, emptyList(), askedMood = asked))
        val ms = (System.nanoTime() - start) / 1_000_000
        if (wish == null) { println("CLAUDE FAIL \"$text\": no answer in $ms ms (key, connection or model refused)"); failed++; continue }
        val literal = Rules.understand(said, Situation(null, null, null, emptyList(), askedMood = asked))
        val found = when (wish.action) {
            Action.Play -> candidates(shiny.source, wish, null, alsoMeant = literal).firstOrNull()
            // As the app does: a song named with the artist is looked for before the artist alone.
            Action.PlayArtist -> songNamedWithArtist(shiny.source, wish, literal, null)
            else -> null
        }
        val result = found?.let { "${it.title} — ${it.artistLine} [${it.kind}]" } ?: "${wish.action} ${if (wish.action.name.startsWith("Volume")) wish.amount else if (wish.action == Action.Dj) wish.query else wish.artist}".trim()
        val ok = app.shiny.desktop.plain(result + " " + wish.action.name + " " + wish.artist).contains(app.shiny.desktop.plain(want))
        if (!ok) failed++
        println("CLAUDE ${if (ok) "ok  " else "FAIL"} \"$text\" → ${wish.action} title=\"${wish.title}\" artist=\"${wish.artist}\" → $result  ($ms ms; she'd say \"${wish.reply}\")")
    }
    data.deleteRecursively()
    println(if (failed == 0) "CLAUDE ALL PASSED" else "CLAUDE $failed FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}
