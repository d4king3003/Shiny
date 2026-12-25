package app.shiny.desktop.audio

import app.aether.mix.*

import app.aether.core.model.Outcome
import app.aether.core.model.Track
import kotlinx.coroutines.delay
import kotlin.math.sqrt

/**
 * The editor's preview, at the pace it's heard (`./gradlew :desktop:previewCheck`): the passage plays, the transition
 * is changed sixty times in two seconds as a drag would, and still the next song comes in on time and keeps sounding.
 * (Every change used to open the next song again: the player choked and fell silent.)
 */
fun main(): Unit = kotlinx.coroutines.runBlocking {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-preview-check").apply { deleteRecursively(); mkdirs() }
    val out = RecordingOutput(paced = true)
    val shiny = app.shiny.desktop.services(scope, folder, language = "es", volume = 0.5f, output = { out }, keptIn = java.io.File(folder, "Music"))
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String) { println("PREVIEW ${if (ok) "ok  " else "FAIL"} $name  ($detail)"); if (!ok) failed++ }
    suspend fun song(q: String) = (shiny.source.search(q) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()?.firstOrNull { it.available }!!
    val a = song("roses chainsmokers")
    val b = song("closer chainsmokers halsey")
    val t = Transition.auto(shiny.analysis.now(a), shiny.analysis.now(b), shiny.analysis.now(a)?.durationMs ?: 200_000).copy(lengthMs = 8_000)
    val player = shiny.player
    player.tryTransition(a, b, t, leadMs = 3_000)
    // Into the passage: a second before it begins.
    var waited = 0
    while (!(player.playback.value.current?.id == a.id && player.engine.sound.value.positionMs >= t.outStartMs - 1_000) && waited < 40_000) { delay(50); waited += 50 }
    check("the passage plays", player.engine.sound.value.positionMs >= t.outStartMs - 1_000, "at ${player.engine.sound.value.positionMs} ms of ${t.outStartMs}")
    // A drag: sixty changes, every 33 ms, through the transition's start.
    repeat(60) { k ->
        val changed = t.copy(eq = if (k % 2 == 0) EqMove.ThreeBand else EqMove.BassSwapMiddle, lengthMs = 8_000L + k * 20)
        player.trying = Triple(a.id.value, b.id.value, changed)
        player.transitionsChanged()
        delay(33)
    }
    // The next song comes in, about when the (last) transition ends.
    waited = 0
    while (player.playback.value.current?.id != b.id && waited < 20_000) { delay(50); waited += 50 }
    // The drag ended a second into the transition: about seven seconds of it are left (a second's slack).
    check("the next song comes in on time", player.playback.value.current?.id == b.id && waited < 8_500, "after ${waited} ms more, expected about 7 000")
    // And it sounds: the last two seconds recorded aren't silent.
    delay(2_500)
    val all = out.samples()
    val tail = all.copyOfRange((all.size - 2 * MixRate * MixChannels).coerceAtLeast(0), all.size)
    val rms = sqrt(tail.fold(0.0) { s, x -> s + x * x } / tail.size.coerceAtLeast(1))
    check("it keeps sounding", rms > 0.01, "rms %.3f".format(rms))
    check("it plays on", player.engine.sound.value.playing && player.engine.sound.value.positionMs > 1_000, "position ${player.engine.sound.value.positionMs} ms")
    // Again, and this time where the second song comes in is changed in the middle of the mix (it can't be opened
    // again then: the mix goes on as it began, and the change counts from the next time).
    player.tryTransition(a, b, t, leadMs = 2_000)
    waited = 0
    while (!(player.playback.value.current?.id == a.id && player.engine.sound.value.positionMs >= t.outStartMs + 2_000) && waited < 40_000) { delay(50); waited += 50 }
    repeat(20) { k ->
        player.trying = Triple(a.id.value, b.id.value, t.copy(inStartMs = t.inStartMs + 500L * (k + 1)))
        player.transitionsChanged()
        delay(50)
    }
    waited = 0
    while (player.playback.value.current?.id != b.id && waited < 20_000) { delay(50); waited += 50 }
    check("changed mid-mix, the next song still comes in", player.playback.value.current?.id == b.id && waited < 7_500, "after $waited ms more")
    delay(2_000)
    val again = out.samples()
    val end = again.copyOfRange((again.size - MixRate * MixChannels).coerceAtLeast(0), again.size)
    check("and keeps sounding", sqrt(end.fold(0.0) { s, x -> s + x * x } / end.size.coerceAtLeast(1)) > 0.01, "")
    // From the list: the playlist's own transition, played from a little before it; the playlist goes on after it.
    val c = song("bad bunny dtmf")
    val list = shiny.library.createPlaylist("Para mezclar", tracks = listOf(a, b, c))
    shiny.library.setTransition(list, a, b, t)
    player.playAcross(listOf(a, b, c), 0, list, t, leadMs = 3_000)
    waited = 0
    while (player.playback.value.current?.id != b.id && waited < 25_000) { delay(50); waited += 50 }
    check("its ▶ plays across into the next song", player.playback.value.current?.id == b.id && waited in 9_000..14_000, "after $waited ms (3 s before + 8 s of transition + opening)")
    check("and the playlist goes on after it", player.playback.value.queue.map { it.id } == listOf(a.id, b.id, c.id) && player.playback.value.from == list, "queue of ${player.playback.value.queue.size}")
    // Mixear off: the same playlist, its transition left out.
    shiny.library.setMixing(list, false)
    check("with Mixear off, no transition", player.transitionFor(list, a, b) == null, "")
    shiny.library.setMixing(list, true)
    check("with Mixear on, its transition", player.transitionFor(list, a, b) == t, "")
    player.engine.stop()
    println(if (failed == 0) "PREVIEW ALL PASSED" else "PREVIEW $failed FAILED")
    kotlin.system.exitProcess(if (failed == 0) 0 else 1)
}
