package app.shiny.desktop.audio

import app.aether.core.model.Outcome
import app.aether.mix.Analyzer
import kotlinx.coroutines.delay
import java.io.File

/*
 * A trial, heard (`./gradlew :desktop:bendListen -Plibrary=<library.json> -Pplaylist=Mix -Pfrom=Yoshi`): the listener's
 * transition with its beats matched the other way round. The incoming song bends to the outgoing one's tempo through
 * the transition and glides back to its own after it. First recorded, and each stretch's tempo measured from the sound;
 * then played on the sound card, from a little before it to a little after the glide. (-Phear=0 skips the playing.)
 */
fun main(args: Array<String>): Unit = kotlinx.coroutines.runBlocking {
    val options = args.associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = File(System.getProperty("java.io.tmpdir"), "shiny-bend-listen").apply { deleteRecursively(); mkdirs() }
    File(options["library"] ?: error("no library")).copyTo(File(folder, "library.json"), overwrite = true)
    val shiny = app.shiny.desktop.services(scope, folder, language = "es", volume = 0f, output = { RecordingOutput() }, keptIn = File(folder, "Music"))
    val list = shiny.library.shelf.value.playlists.first { it.title.trim().equals(options["playlist"] ?: "Mix", ignoreCase = true) }
    val i = list.tracks.indexOfFirst { it.title.contains(options["from"] ?: "Yoshi", ignoreCase = true) }
    val a = list.tracks[i]
    val b = list.tracks[i + 1]
    val t = list.transitions["${a.id.value}>${b.id.value}"] ?: error("no transition")
    val aa = shiny.analysis.now(a)
    val ab = shiny.analysis.now(b)
    println("BEND ${a.title} (${aa?.bpm} BPM) → ${b.title} (${ab?.bpm} BPM): ${t.style}, ${t.lengthMs} ms, speed ${t.speed}")
    val sa = (shiny.source.stream(a.id) as Outcome.Ok).value
    val sb = (shiny.source.stream(b.id) as Outcome.Ok).value
    val lead = 8_000L
    val glide = 8_000L
    val after = 6_000L

    suspend fun play(out: AudioOutput): AudioEngine {
        val engine = AudioEngine(out)
        engine.incomingFollows = true
        engine.glideMs = glide
        engine.load(sa, play = false, token = a)
        engine.preload(sb, b, mayFade = true, transition = t)
        repeat(600) { if (engine.openedDurationMs > 0 && engine.preloadReady) return@repeat; delay(50) }
        engine.seekTo(t.outStartMs - lead)
        delay(200)
        engine.setPlaying(true)
        return engine
    }

    // 1. Recorded, and each stretch's tempo measured.
    val rec = RecordingOutput()
    val e1 = play(rec)
    val total = lead + t.lengthMs + glide + after
    val waited = System.currentTimeMillis()
    while (rec.size / MixChannels < total * MixRate / 1000 && System.currentTimeMillis() - waited < 120_000) delay(50)
    e1.stop()
    val all = rec.samples()
    fun tempo(fromMs: Long, toMs: Long): Float? {
        val from = (fromMs * MixRate / 1000).toInt() * MixChannels
        val to = minOf(all.size, (toMs * MixRate / 1000).toInt() * MixChannels)
        val step = MixRate.toDouble() / Analyzer.Rate
        val frames = (to - from) / MixChannels
        val mono = FloatArray((frames / step).toInt()) { k -> val at = from + (k * step).toInt() * MixChannels; (all[at] + all[at + 1]) / 2 }
        return Analyzer.tempo(mono).first
    }
    println("BEND before the transition (${a.title} alone): ${tempo(0, lead)} BPM")
    println("BEND through the transition (both, at ${a.title}'s tempo): ${tempo(lead, lead + t.lengthMs)} BPM")
    println("BEND the glide back (${b.title}): ${tempo(lead + t.lengthMs, lead + t.lengthMs + glide)} BPM")
    println("BEND after it (${b.title} at its own tempo): ${tempo(lead + t.lengthMs + glide, total)} BPM")

    // 2. Heard, on the sound card.
    if (options["hear"] != "0") {
        println("BEND playing it now on the speakers (${total / 1000} s)…")
        val card = SoundCardOutput()
        val e2 = play(card)
        delay(total + 1_500)
        e2.stop()
        println("BEND done")
    }
    kotlin.system.exitProcess(0)
}
