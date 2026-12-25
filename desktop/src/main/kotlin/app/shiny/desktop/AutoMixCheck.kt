package app.shiny.desktop

import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.aether.mix.Transition
import kotlinx.coroutines.delay

/**
 * "Mezclar toda la playlist" with real songs (`./gradlew :desktop:autoMixCheck`): every pair gets a transition, the one
 * the listener shaped stays as it was, pairs whose tempi meet are beat-matched, and the others get a short fade.
 */
fun main(): Unit = kotlinx.coroutines.runBlocking {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-automix-check").apply { deleteRecursively(); mkdirs() }
    val shiny = services(scope, folder, language = "es", volume = 0f, output = { app.shiny.desktop.audio.RecordingOutput() }, keptIn = java.io.File(folder, "Music"))
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String) { println("AUTOMIX ${if (ok) "ok  " else "FAIL"} $name  ($detail)"); if (!ok) failed++ }
    suspend fun song(q: String) = (shiny.source.search(q) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()?.firstOrNull { it.available }!!
    // SONGS="a|b|c": only what Automix plans between these, printed (no checks).
    System.getenv("SONGS")?.let { list ->
        val own = list.split('|').map { song(it) }
        own.forEach { t -> shiny.analysis.now(t) }
        own.zipWithNext().forEach { (x, y) ->
            val t = app.aether.mix.DjMix.plan(shiny.analysis.known.value[x.id.value], shiny.analysis.known.value[y.id.value], x.durationMs ?: 0)
            println("AUTOMIX ${x.title} (${shiny.analysis.known.value[x.id.value]?.bpm}) → ${y.title} (${shiny.analysis.known.value[y.id.value]?.bpm}): ${t.style.label}, ${t.lengthMs / 1000.0} s, speed ${t.speed}")
            println("AUTOMIX     «${t.note}»")
        }
        kotlin.system.exitProcess(0)
    }
    val songs = listOf("roses chainsmokers", "closer chainsmokers halsey", "goosebumps travis scott", "mbappe eladio carrion", "dtmf bad bunny").map { song(it) }
    songs.forEach { t -> val a = shiny.analysis.now(t); println("AUTOMIX measured ${t.title}: ${a?.bpm} BPM ${a?.camelot}") }
    val id = shiny.library.createPlaylist("Mix", tracks = songs)
    val mine = Transition(30_000, 0, 5_000)
    shiny.library.setTransition(id, songs[1], songs[2], mine)
    var made = -1
    shiny.autoMix.mixAll(id) { made = it }
    var waited = 0
    while (made < 0 && waited < 240_000) { delay(250); waited += 250 }
    check("it finishes", made >= 0, "in ${waited / 1000} s")
    check("a transition for every other pair", made == 3, "$made made")
    val p = shiny.library.shelf.value.playlist(id)!!
    check("every pair has one", p.transitions.size == 4, "${p.transitions.size}")
    check("the listener's own stays as it was", shiny.library.transition(id, songs[1], songs[2]) == mine, "")
    songs.zipWithNext().forEach { (a, b) ->
        val t = shiny.library.transition(id, a, b)!!
        val ta = shiny.analysis.known.value[a.id.value]?.bpm; val tb = shiny.analysis.known.value[b.id.value]?.bpm
        val ka = shiny.analysis.known.value[a.id.value]?.camelot; val kb = shiny.analysis.known.value[b.id.value]?.camelot
        println("AUTOMIX   ${a.title} → ${b.title}: ${t.style.label}, ${t.lengthMs / 1000.0} s, sale ${t.outStartMs / 1000} s de ${(a.durationMs ?: 0) / 1000}, entra ${t.inStartMs / 1000} s, speed ${"%.3f".format(t.speed)} ($ta $ka → $tb $kb)")
        if (t.note.isNotEmpty()) println("AUTOMIX     «${t.note}»")
        if (t != mine) {
            check("${a.title} → ${b.title}: planned by Automix, with its reason", t.automatic && t.note.isNotEmpty(), t.style.label)
            check("${a.title} → ${b.title}: ends before the song does", t.outStartMs + (t.lengthMs * t.speed).toLong() <= (a.durationMs ?: shiny.analysis.known.value[a.id.value]!!.durationMs), "")
        }
    }
    check("Mixear is on", p.mixing, "")
    println(if (failed == 0) "AUTOMIX ALL PASSED" else "AUTOMIX $failed FAILED")
    kotlin.system.exitProcess(if (failed == 0) 0 else 1)
}
