package app.shiny.desktop

import app.aether.core.model.Outcome
import app.aether.mix.keyDistance
import app.aether.mix.tempoDistance
import app.aether.core.model.Track
import kotlinx.coroutines.delay

/**
 * Suggestions for a real playlist (`./gradlew :desktop:mixSuggestCheck`): goosebumps and Mbappe, as the listener's own
 * "Mix". Each one found must really go with one of them in key and tempo, be new to the playlist, and say so.
 */
fun main(): Unit = kotlinx.coroutines.runBlocking {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-suggest-check").apply { deleteRecursively(); mkdirs() }
    val shiny = services(scope, folder, language = "es", volume = 0f, output = { app.shiny.desktop.audio.RecordingOutput() }, keptIn = java.io.File(folder, "Music"))
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String) { println("SUGGEST ${if (ok) "ok  " else "FAIL"} $name  ($detail)"); if (!ok) failed++ }
    suspend fun song(q: String) = (shiny.source.search(q) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()?.firstOrNull { it.available }!!
    val mine = listOf(song("goosebumps travis scott"), song("mbappe eladio carrion"))
    val id = shiny.library.createPlaylist("Mix", tracks = mine)
    val t0 = System.currentTimeMillis()
    shiny.mixSuggestions.search(id, mine, wanted = 8, listen = 30)
    var waited = 0
    while (waited < 300_000) {
        delay(500); waited += 500
        val s = shiny.mixSuggestions.states.value[id]
        if (s != null && !s.searching && (s.total > 0 || s.note != null)) break
    }
    val s = shiny.mixSuggestions.states.value[id]!!
    println("SUGGEST listened to ${s.listened} of ${s.total} in ${(System.currentTimeMillis() - t0) / 1000} s; found ${s.found.size}${s.note?.let { "; $it" }.orEmpty()}")
    mine.forEach { t -> val a = shiny.analysis.known.value[t.id.value]; println("SUGGEST   playlist: ${t.title} ${a?.bpm} BPM ${a?.camelot}") }
    check("some found", s.found.isNotEmpty(), "${s.found.size}")
    s.found.forEach { f ->
        val w = shiny.analysis.known.value[f.with.id.value]!!
        val key = keyDistance(f.measured.camelot, w.camelot)
        val tempo = tempoDistance(f.measured.bpm, w.bpm)
        println("SUGGEST   ${f.track.title} — ${f.track.artistLine}: ${f.measured.bpm} BPM ${f.measured.camelot} · ${f.reason}")
        check("${f.track.title}: fits ${f.with.title}", key != null && tempo != null && tempo <= app.aether.mix.TempoReach, "key $key, tempo ${"%.3f".format(tempo ?: -1f)}")
        check("${f.track.title}: new to the playlist", mine.none { it.id == f.track.id }, "")
    }
    // "Buscar más": new candidates, what was found kept, nothing twice.
    val first = s.found.map { it.track.id }
    shiny.mixSuggestions.search(id, mine, wanted = 8, listen = 30)
    waited = 0
    while (waited < 300_000) {
        delay(500); waited += 500
        val m = shiny.mixSuggestions.states.value[id]
        if (m != null && !m.searching) break
    }
    val more = shiny.mixSuggestions.states.value[id]!!
    println("SUGGEST more: listened to ${more.listened} new ones; found ${more.found.size} in all${more.note?.let { "; $it" }.orEmpty()}")
    check("what was found is kept", more.found.map { it.track.id }.containsAll(first), "")
    check("nothing twice", more.found.map { it.track.id }.distinct().size == more.found.size, "")
    more.found.filter { it.track.id !in first }.forEach { f -> println("SUGGEST   new: ${f.track.title} — ${f.track.artistLine}: ${f.measured.bpm} BPM ${f.measured.camelot} · ${f.reason}") }
    println(if (failed == 0) "SUGGEST ALL PASSED" else "SUGGEST $failed FAILED")
    kotlin.system.exitProcess(if (failed == 0) 0 else 1)
}
