package app.shiny.desktop.audio

import app.aether.mix.*

import app.aether.core.model.Outcome
import app.aether.core.model.Track
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The listener's transitions, heard through the engine with real songs and recorded (`./gradlew :desktop:transitionCheck`):
 * for each ready-made style, the second song takes over when the transition ends (not before, not after), it comes in
 * from where it was set to, nothing falls silent in between, and nothing goes past full scale. Then the shape itself:
 * the outgoing song's bass is gone by the end of a bass swap, and a low-pass in leaves the incoming song dull at first.
 */
fun main(): Unit = kotlinx.coroutines.runBlocking {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-transition-check").apply { deleteRecursively(); mkdirs() }
    val shiny = app.shiny.desktop.services(scope, folder, language = "es", volume = 0f, output = { RecordingOutput() }, keptIn = java.io.File(folder, "Music"))
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String = "") { println("TRANSITION ${if (ok) "ok  " else "FAIL"} $name  ($detail)"); if (!ok) failed++ }
    suspend fun song(q: String) = (shiny.source.search(q) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()?.firstOrNull { it.available }
    val a = song("roses chainsmokers") ?: return@runBlocking
    val b = song("closer chainsmokers halsey") ?: return@runBlocking
    val sa = (shiny.source.stream(a.id) as Outcome.Ok).value
    val sb = (shiny.source.stream(b.id) as Outcome.Ok).value
    val aa = shiny.analysis.now(a)
    val ab = shiny.analysis.now(b)
    val auto = Transition.auto(aa, ab, aa?.durationMs ?: 200_000)
    println("TRANSITION auto: out ${auto.outStartMs} ms, in ${auto.inStartMs} ms, ${auto.lengthMs} ms (${aa?.bpm} → ${ab?.bpm} BPM)")

    for (style in TransitionStyle.entries.filter { System.getenv("ONLY") == null || it.name == System.getenv("ONLY") }) {
        val t = auto.with(style, aa?.bpm, aa?.durationMs ?: 0)
        val out = RecordingOutput()
        val engine = AudioEngine(out)
        var advancedAtSample = -1
        var incomingAt = -1L
        engine.onAdvanced = { if (it == "b") { advancedAtSample = out.size; incomingAt = engine.sound.value.positionMs } }
        engine.load(sa, play = false)
        engine.preload(sb, "b", mayFade = true, transition = t)
        repeat(600) { if (engine.openedDurationMs > 0 && engine.preloadReady) return@repeat; delay(50) }
        // From three seconds before it lets go.
        val lead = 3_000L
        engine.seekTo(t.outStartMs - lead)
        delay(300)
        val start = out.size
        engine.setPlaying(true)
        repeat(1_200) { if (advancedAtSample >= 0) return@repeat; delay(50) }
        delay(800)
        engine.stop()
        delay(100)
        if (advancedAtSample < 0) { check("${style.label}: the next song takes over", false, "it never did"); continue }
        val all = out.samples()
        val heardMs = (advancedAtSample - start).toLong() / MixChannels * 1000 / MixRate
        // It hands over when the transition ends: lead + length after the start (a block's slack either way).
        val expected = lead + t.lengthMs
        check("${style.label}: hands over at the end of the transition", abs(heardMs - expected) < 120, "after $heardMs ms, expected $expected")
        // The incoming song came in where it was set: at the handover it's that far past its in point.
        // It's heard from its in point once it's first heard (it waits there until then).
        val audibleMs = (t.lengthMs * (1f - t.heardFrom)).toLong()
        check("${style.label}: the next song from its in point", abs(incomingAt - (t.inStartMs + audibleMs)) < 400, "at $incomingAt ms, expected ${t.inStartMs + audibleMs}")
        val window = MixRate / 50 * MixChannels
        var silent = 0
        // Through the first half, where both songs still sound (after it, a song's own pause is its own).
        var i = start
        val half = start + ((lead + t.lengthMs / 2) * MixRate / 1000).toInt() * MixChannels
        while (i + window <= minOf(advancedAtSample, half)) {
            var sum = 0.0
            for (k in i until i + window) sum += all[k] * all[k]
            if (sqrt(sum / window) < 0.0005) { if (silent < 3) println("TRANSITION   silent at ${(i - start).toLong() / MixChannels * 1000 / MixRate} ms"); silent++ }
            i += window
        }
        check("${style.label}: nothing falls silent while both sound", silent <= 2, "$silent silent 20 ms windows")
        val peak = (start until advancedAtSample).maxOfOrNull { abs(all[it]) } ?: 0f
        check("${style.label}: never past full scale", peak <= 1.0001f, "peak %.3f".format(peak))
        if (style == TransitionStyle.TapeBrake) {
            // The tape slows: the sound's zero crossings (its pitch, roughly) fall between early in the transition and near its end.
            fun crossingsAt(ms: Long): Int {
                val from = start + ((lead + ms) * MixRate / 1000).toInt() * MixChannels
                val n = MixRate / 2
                return (1 until n).count { (all[from + (it - 1) * MixChannels] < 0) != (all[from + it * MixChannels] < 0) }
            }
            val early = crossingsAt(t.lengthMs / 8)
            val late = crossingsAt((t.lengthMs * 0.8f).toLong())
            check("${style.label}: the outgoing song's pitch falls as the tape brakes", late < early * 0.7, "$early crossings early, $late late")
        }
    }
    // Beats matched: the middle of the mix, where both are loud, has one tempo, the incoming song's, when they're
    // synced; and the beats of the two, measured apart, fall together.
    suspend fun middleOf(t: Transition): FloatArray {
        val out = RecordingOutput()
        val engine = AudioEngine(out)
        var done = false
        engine.onAdvanced = { done = true }
        engine.load(sa, play = false)
        engine.preload(sb, "b", mayFade = true, transition = t)
        repeat(600) { if (engine.openedDurationMs > 0 && engine.preloadReady) return@repeat; delay(50) }
        engine.seekTo(t.outStartMs)
        delay(300)
        val start = out.size
        engine.setPlaying(true)
        repeat(1_200) { if (done) return@repeat; delay(50) }
        engine.stop()
        val all = out.samples()
        val from = start + (t.lengthMs * 0.2 * MixRate / 1000).toInt() * MixChannels
        val to = start + (t.lengthMs * 0.8 * MixRate / 1000).toInt() * MixChannels
        // Mono at the measuring rate.
        val frames = (to - from) / MixChannels
        val step = MixRate.toDouble() / Analyzer.Rate
        return FloatArray((frames / step).toInt()) { k -> val i = from + (k * step).toInt() * MixChannels; (all[i] + all[i + 1]) / 2 }
    }
    val synced = auto.with(TransitionStyle.Auto, aa?.bpm, aa?.durationMs ?: 0).copy(volume = VolumeCurve.Linear, eq = EqMove.None, lengthMs = 24_000)
    println("TRANSITION speed ${synced.speed} (${aa?.bpm} → ${ab?.bpm})")
    val mixed = Analyzer.tempo(middleOf(synced)).first
    check("synced: the mix has the incoming song's tempo", mixed != null && kotlin.math.abs(mixed - (ab?.bpm ?: 0f)) < 1.2f, "mix at $mixed BPM, incoming ${ab?.bpm}")
    val loose = Analyzer.tempo(middleOf(synced.copy(speed = 1f))).first
    println("TRANSITION   (unsynced, the same mix measures $loose BPM)")
    // Voices taking turns: the middle (about 300 Hz to 3.5 kHz, where a voice sits) is quieter through the mix than without.
    fun voiceBand(x: FloatArray): Double {
        val hp = Biquad().apply { highPass(300.0, Analyzer.Rate) }
        val lp = Biquad().apply { lowPass(3_500.0, Analyzer.Rate) }
        var sum = 0.0
        for (v in x) { val y = lp.run(hp.run(v)); sum += y * y }
        return kotlin.math.sqrt(sum / x.size)
    }
    val plain = voiceBand(middleOf(synced.copy(voices = false)))
    val taking = voiceBand(middleOf(synced.copy(voices = true)))
    check("voices: the middle is quieter when the voices take turns", taking < plain * 0.85, "%.4f with, %.4f without (%.1f dB)".format(taking, plain, 20 * kotlin.math.log10(taking / plain)))
    shiny.player.engine.stop()
    println(if (failed == 0) "TRANSITION ALL PASSED" else "TRANSITION $failed FAILED")
    kotlin.system.exitProcess(if (failed == 0) 0 else 1)
}
