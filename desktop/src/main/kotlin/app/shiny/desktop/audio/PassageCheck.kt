package app.shiny.desktop.audio

import app.aether.core.model.Outcome
import kotlinx.coroutines.delay
import java.io.File

/*
 * One of the listener's own transitions, through the real engine with its real songs (`./gradlew :desktop:passageCheck
 * -Plibrary=<library.json> -Pplaylist=Mix -Pfrom=Yoshi`): from a few seconds before it, recorded in real time. What the
 * engine logs (SHINY_MIX_DEBUG) says when it began and when the incoming song was first heard against the audio clock;
 * the passage clock the editor's cursor reads is sampled all the way through, and must only ever move forward, at the
 * pace of the sound.
 */
fun main(args: Array<String>): Unit = kotlinx.coroutines.runBlocking {
    val options = args.associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = File(System.getProperty("java.io.tmpdir"), "shiny-passage-check").apply { deleteRecursively(); mkdirs() }
    File(options["library"] ?: error("no library")).copyTo(File(folder, "library.json"), overwrite = true)
    val shiny = app.shiny.desktop.services(scope, folder, language = "es", volume = 0f, output = { RecordingOutput() }, keptIn = File(folder, "Music"))
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String) { println("PASSAGE ${if (ok) "ok  " else "FAIL"} $name  ($detail)"); if (!ok) failed++ }
    val list = shiny.library.shelf.value.playlists.first { it.title.trim().equals(options["playlist"] ?: "Mix", ignoreCase = true) }
    val i = list.tracks.indexOfFirst { it.title.contains(options["from"] ?: "Yoshi", ignoreCase = true) }
    val a = list.tracks[i]
    val b = list.tracks[i + 1]
    val t = list.transitions["${a.id.value}>${b.id.value}"] ?: error("no transition")
    println("PASSAGE ${a.title} → ${b.title}: ${t.style}, out ${t.outStartMs} ms, in ${t.inStartMs} ms, ${t.lengthMs} ms, speed ${t.speed}, heard from ${t.heardFrom}")
    val sa = (shiny.source.stream(a.id) as Outcome.Ok).value
    val sb = (shiny.source.stream(b.id) as Outcome.Ok).value
    val out = RecordingOutput(paced = true)
    val engine = AudioEngine(out)
    var advanced = false
    engine.onAdvanced = { advanced = true }
    engine.load(sa, play = false, token = a)
    engine.preload(sb, b, mayFade = true, transition = t)
    repeat(600) { if (engine.openedDurationMs > 0 && engine.preloadReady) return@repeat; delay(50) }
    check("both songs open before playing", engine.openedDurationMs > 0 && engine.preloadReady, "")
    engine.seekTo(t.outStartMs - 3_000)
    delay(200)
    engine.setPlaying(true)
    // The passage clock, as the editor reads it, all the way through.
    val seen = ArrayList<Pair<Long, Long>>()
    val started = System.nanoTime()
    while (!advanced || seen.lastOrNull()?.second?.let { it < t.lengthMs + 1_000 } == true) {
        engine.passage?.let { p -> seen += (System.nanoTime() - started) / 1_000_000 to p.ms }
        delay(20)
        if ((System.nanoTime() - started) / 1_000_000 > t.lengthMs + 15_000) break
    }
    engine.stop()
    check("the next song took over", advanced, "")
    val backwards = seen.zipWithNext().count { (x, y) -> y.second < x.second - 30 }
    check("the cursor's clock never goes back", backwards == 0, "$backwards steps back in ${seen.size} readings")
    // At the pace of the sound: over the readings, the clock moved as much as the wall clock did (within a block or two).
    val first = seen.first()
    val last = seen.last()
    val drift = (last.second - first.second) - (last.first - first.first)
    check("the cursor's clock keeps the sound's pace", kotlin.math.abs(drift) < 120, "moved ${last.second - first.second} ms in ${last.first - first.first} ms")
    check("it ran from before the transition to after it", first.second < 0 && last.second >= t.lengthMs, "from ${first.second} to ${last.second} ms")
    println(if (failed == 0) "PASSAGE ALL PASSED" else "PASSAGE $failed FAILED")
    kotlin.system.exitProcess(if (failed == 0) 0 else 1)
}
