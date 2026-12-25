package app.shiny.desktop.lyra

import app.shiny.desktop.shinyFolder
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.system.exitProcess

/**
 * Lyra's DJ mode choosing sets for real (`./gradlew :desktop:djCheck`): Claude with the key pasted in Settings (never
 * printed), the catalogue, and a copy of the listener's library for their taste (the library itself is only read).
 * A first set, then one asked for ("algo para relajarme"), then the one that would follow it. Each costs about a cent.
 */
fun main(): Unit = runBlocking {
    val secrets = Secrets(File(shinyFolder(), "secrets.json"))
    val key = secrets.get(Secrets.Claude) ?: run { println("DJ no Claude key"); exitProcess(2) }
    val data = File(System.getProperty("java.io.tmpdir"), "shiny-dj-check").apply { deleteRecursively(); mkdirs() }
    File(shinyFolder(), "library.json").takeIf { it.isFile }?.copyTo(File(data, "library.json"))
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val shiny = app.shiny.desktop.services(scope, data, language = "es", volume = 0f, output = { app.shiny.desktop.audio.RecordingOutput() }, keptIn = File(data, "Music"))
    val claude = ClaudeUnderstanding({ key }, { shiny.settings.prefs.value.lyraModel })
    val dj = DjMode(scope, shiny.source, shiny.player, shiny.library, shiny.settings, claude, { Phrases("paisa", "Ctrl izq. + F").forClaude }, { null }, { _, _ -> })
    println("DJ taste: ${app.shiny.desktop.tasteOf(shiny.library.shelf.value).artists.take(8).joinToString { it.what.name }}")
    for ((mood, first) in listOf(null to true, "algo para relajarme" to false, null to false)) {
        val t0 = System.nanoTime()
        val set = dj.plan(mood, first)
        val s = (System.nanoTime() - t0) / 1e9
        if (set == null) { println("DJ FAIL no set (${mood ?: "first"})"); continue }
        println("DJ set \"${set.theme}\" (${mood ?: if (first) "first" else "next"}) in %.1f s, ${set.tracks.size} songs".format(s))
        set.tracks.forEach { t -> println("DJ   ${t.title} — ${t.artistLine}${set.lines[t.id.value]?.let { "   «$it»" }.orEmpty()}") }
        dj.remember(set)
    }
    // The mode itself, silently: it starts, says its intro as the first song sounds, follows the songs, and puts the
    // next set after this one before it runs out.
    val said = java.util.Collections.synchronizedList(ArrayList<String>())
    val live = DjMode(scope, shiny.source, shiny.player, shiny.library, shiny.settings, claude, { Phrases("paisa", "Ctrl izq. + F").forClaude }, { null }, { text, _ -> said += text })
    shiny.settings.change { it.copy(lyraDjTalk = "mucho") }
    live.start()
    var waited = 0
    while ((shiny.player.playback.value.current == null || said.isEmpty()) && waited < 60_000) { kotlinx.coroutines.delay(250); waited += 250 }
    println("DJ live: on=${live.state.value.on} theme=\"${live.state.value.theme}\" queue=${shiny.player.playback.value.queue.size} said=${said.size} ${said.firstOrNull()?.let { "«$it»" }.orEmpty()}")
    val firstQueue = shiny.player.playback.value.queue.size
    repeat(firstQueue - 1) { shiny.player.next(); kotlinx.coroutines.delay(2_500) }
    waited = 0
    while (shiny.player.playback.value.queue.size <= firstQueue && waited < 30_000) { kotlinx.coroutines.delay(250); waited += 250 }
    println("DJ live: after ${firstQueue - 1} songs, queue=${shiny.player.playback.value.queue.size} (next set ${if (shiny.player.playback.value.queue.size > firstQueue) "added" else "MISSING"}), said=${said.size}, theme=\"${live.state.value.theme}\"")
    // Playing something else ends the mode.
    shiny.player.play(listOfNotNull((shiny.source.search("bad bunny") as? app.aether.core.model.Outcome.Ok)?.value?.items?.filterIsInstance<app.aether.core.model.Track>()?.firstOrNull()))
    kotlinx.coroutines.delay(1_000)
    println("DJ live: after the listener played something else, on=${live.state.value.on} ${if (!live.state.value.on) "ok" else "FAIL"}")
    data.deleteRecursively()
    exitProcess(0)
}
