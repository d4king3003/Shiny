package app.shiny.desktop.audio

import app.aether.core.model.EqProfile
import app.aether.core.model.EqTunings
import app.aether.core.model.Outcome
import app.aether.core.model.Stream
import app.aether.core.model.Track
import app.aether.sources.youtube.YouTubeSource
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Listens to the engine's mix with real songs, recorded instead of heard (`audioProbe -Pplay=mix`):
 * the equaliser untouched when it should be and never clipping, a crossfade with no silence in it, and
 * a song following the last without a gap. Answers how many checks failed.
 */
suspend fun mixChecks(source: YouTubeSource): Int {
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String = "") { println("MIX ${if (ok) "ok  " else "FAIL"} $name${if (detail.isNotEmpty()) "  ($detail)" else ""}"); if (!ok) failed++ }

    val songs = (source.search("bad bunny") as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()
        ?.filter { (it.durationMs ?: 0) > 120_000 }.orEmpty()
    val streams = songs.take(4).mapNotNull { (source.stream(it.id) as? Outcome.Ok)?.value }
    check("two songs to mix", streams.size >= 2, "${streams.size}")
    if (streams.size < 2) return failed + 1
    val (a, b) = streams

    // --- The equaliser ---
    val dry = record(a, 6, null)
    val flat = record(a, 6, EqTunings.Flat)
    check("off and Flat sound the same, sample for sample", dry.size == flat.size && dry.contentEquals(flat), "${dry.size} samples")
    val bass = EqTunings.All.first { it.id == "tuning:bass" }
    val shaped = record(a, 6, bass)
    val differs = shaped.indices.count { abs(shaped[it] - dry[it]) > 1e-4f }
    check("a tuning changes the sound", differs > shaped.size / 4, "$differs of ${shaped.size} samples differ")
    val peak = shaped.maxOf { abs(it) }
    val dryPeak = dry.maxOf { abs(it) }
    // Some masters are louder than full scale on their own (their decoded peaks pass 1.0): the equaliser mustn't
    // add to that. Full scale, or the song's own peak if it's higher, is the bound.
    check("a +6 dB boost never goes above full scale or the song's own peak", peak <= maxOf(1.0001f, dryPeak + 0.0001f), "peak %.4f, unshaped peak %.4f".format(peak, dryPeak))

    // --- A crossfade ---
    val fade = transition(a, b, fadeMs = 6_000)
    check("the next song took over by itself", fade.advanced, fade.toString())
    check("…after fading in for the length of the crossfade", fade.nextAtMs in 4_500..7_500, "it was ${fade.nextAtMs} ms into the next song")
    // So that the two checks after this one can't pass by having looked at nothing.
    check("the overlap was really listened to", fade.measuredMs >= 5_500 && fade.peak > 0.05f, "${fade.measuredMs} ms measured")
    check("no silence while the two overlap", fade.silentWindows == 0, "${fade.silentWindows} silent 20 ms windows in the last 6 s")

    // --- No crossfade: the next song follows at once ---
    val cut = transition(a, b, fadeMs = 0)
    check("with no crossfade the next song follows by itself", cut.advanced, cut.toString())
    check("…from its start", cut.nextAtMs < 1_000, "it was ${cut.nextAtMs} ms into the next song")
    // The same end of the same song, without the overlap, is how loud the music itself is there.
    check("the overlap never goes above full scale or the songs' own peak", fade.peak <= maxOf(1.0001f, cut.peak + 0.0001f), "peak %.4f, the songs alone %.4f".format(fade.peak, cut.peak))

    // --- The whole app's way: the player asks for the next song by itself, ahead, and fades into it ---
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-mix-check").apply { deleteRecursively(); mkdirs() }
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val app = app.shiny.desktop.services(scope, folder, language = "es", output = { RecordingOutput(paced = true) })
    app.settings.change { it.copy(crossfade = 6, djAutomix = false) }
    delay(300)
    val queue = songs.take(2)
    app.player.play(queue, 0)
    repeat(400) { if (app.player.engine.sound.value.durationMs > 0) return@repeat; delay(50) }
    app.player.seekTo(app.player.engine.sound.value.durationMs - 36_000)
    var tookOverAt = -1L
    repeat(1_200) {
        if (app.player.playback.value.index == 1) { tookOverAt = app.player.engine.sound.value.positionMs; return@repeat }
        delay(50)
    }
    val history = app.library.shelf.value.history.map { it.track.id }
    app.player.engine.stop()
    check("the player went on to the next song by itself", tookOverAt >= 0, "index ${app.player.playback.value.index}")
    check("…by fading into it, asked for ahead (not loaded after the end)", tookOverAt in 4_000..8_000, "it was $tookOverAt ms into the next song as the queue moved on")
    check("…and it's in the history", history.firstOrNull() == queue[1].id, history.take(2).joinToString())
    folder.deleteRecursively()
    return failed
}

/** The first [seconds] of [stream] as the engine mixes it through [eq]. */
private suspend fun record(stream: Stream, seconds: Int, eq: EqProfile?): FloatArray {
    val out = RecordingOutput()
    val engine = AudioEngine(out)
    engine.setEqualiser(eq)
    engine.load(stream)
    val wanted = seconds * MixRate * MixChannels
    repeat(1_200) { if (out.size >= wanted) return@repeat; delay(50) }
    engine.stop()
    delay(150)
    return out.samples().copyOf(wanted)
}

private data class MixMeasure(val advanced: Boolean, val nextAtMs: Long, val silentWindows: Int, val peak: Float, val measuredMs: Long)

/** Plays the last 20 s of [first], with [next] preloaded, and listens to how one gives way to the other. */
private suspend fun transition(first: Stream, next: Stream, fadeMs: Long): MixMeasure {
    val out = RecordingOutput()
    val engine = AudioEngine(out)
    engine.crossfadeMs = fadeMs
    var advancedAt = -1
    var nextAt = -1L
    engine.onAdvanced = { if (it == "next") { advancedAt = out.size; nextAt = engine.sound.value.positionMs } }
    // Paused until both songs are open and the first is at its last 20 s: a recording takes the sound far faster
    // than it's heard, so a song left playing would be over before the check had looked.
    engine.load(first, play = false)
    engine.preload(next, "next", mayFade = true)
    repeat(600) { if (engine.openedDurationMs > 0 && engine.preloadReady) return@repeat; delay(50) }
    engine.seekTo(engine.openedDurationMs - 20_000)
    delay(300)
    val start = out.size
    engine.setPlaying(true)
    repeat(1_800) { if (advancedAt >= 0) return@repeat; delay(50) }
    delay(1_500)
    engine.stop()
    delay(150)
    if (advancedAt < 0) return MixMeasure(false, -1, -1, 0f, 0)
    val all = out.samples()
    // The six seconds before the next song took over: where the overlap is.
    val from = maxOf(start, advancedAt - 6 * MixRate * MixChannels)
    val window = MixRate / 50 * MixChannels
    var silent = 0
    var i = from
    while (i + window <= advancedAt) {
        var sum = 0.0
        for (k in i until i + window) sum += all[k] * all[k]
        if (sqrt(sum / window) < 0.001) silent++
        i += window
    }
    val peak = (from until advancedAt).maxOfOrNull { abs(all[it]) } ?: 0f
    return MixMeasure(true, nextAt, silent, peak, ((advancedAt - from) / MixChannels).toLong() * 1000 / MixRate)
}

/**
 * Automix DJ with real songs, recorded instead of heard (`audioProbe -Pplay=dj`): both measured, the change planned on
 * the bar (tempi meeting halfway), the outgoing song let go of where planned, the incoming one where planned when the
 * transition ends, no silence in it and never louder than full scale or the songs' own peak.
 */
suspend fun djChecks(source: YouTubeSource, query: String): Int {
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String = "") { println("DJ ${if (ok) "ok  " else "FAIL"} $name${if (detail.isNotEmpty()) "  ($detail)" else ""}"); if (!ok) failed++ }
    val songs = (source.search(query) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()
        ?.filter { (it.durationMs ?: 0) > 120_000 }.orEmpty().take(2)
    check("two songs", songs.size == 2, songs.joinToString { it.title })
    if (songs.size < 2) return failed
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-dj-check").apply { deleteRecursively(); mkdirs() }
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val store = AnalysisStore(scope, folder, streamOf = { id -> (source.stream(id, efficient = true) as? Outcome.Ok)?.value }, isKept = { false }, saver = { false })
    val (sa, sb) = songs
    val first = store.now(sa)
    val second = store.now(sb)
    check("both measured", first != null && second != null, "bpm ${first?.bpm} -> ${second?.bpm}")
    val plan = app.aether.mix.AutomixController.plan(first, second, sa.durationMs ?: first?.durationMs ?: 0L)
    check("a plan", plan != null && plan.automix, plan?.note.orEmpty())
    if (plan == null) return failed
    println("DJ plan: out ${plan.outStartMs} ms, in ${plan.inStartMs} ms, ${plan.lengthMs} ms, speeds %.4f / %.4f, ramp %d ms".format(plan.speed, plan.inSpeed, app.aether.mix.AutomixController.rampMs(plan)))
    val a = (source.stream(sa.id) as? Outcome.Ok)?.value
    val b = (source.stream(sb.id) as? Outcome.Ok)?.value
    if (a == null || b == null) { check("streams", false); return failed }

    val out = RecordingOutput()
    val engine = AudioEngine(out)
    var advancedAt = -1
    var nextAt = -1L
    engine.onAdvanced = { if (it == "next") { advancedAt = out.size; nextAt = engine.sound.value.positionMs } }
    engine.load(a, play = false)
    engine.preload(b, "next", mayFade = true, transition = plan)
    repeat(600) { if (engine.openedDurationMs > 0 && engine.preloadReady) return@repeat; delay(50) }
    engine.seekTo((plan.outStartMs - 6_000).coerceAtLeast(0))
    delay(300)
    val start = out.size
    engine.setPlaying(true)
    repeat(2_400) { if (advancedAt >= 0) return@repeat; delay(50) }
    delay(1_000)
    engine.stop()
    delay(150)
    check("the next song took over by itself", advancedAt >= 0)
    if (advancedAt < 0) return failed
    // The incoming song as the transition ends: its cue plus the transition's length at its own speed.
    val expected = plan.inStartMs + (plan.lengthMs * plan.inSpeed).toLong()
    check("the incoming song is where planned as the transition ends", abs(nextAt - expected) < 250, "at $nextAt ms, planned $expected ms")
    val heardMs = ((advancedAt - start) / MixChannels).toLong() * 1000 / MixRate
    // Six seconds before the out point, then the transition: the incoming song takes over that long after the start.
    check("…after the outgoing song played to its out point and through the transition", abs(heardMs - (6_000 + plan.lengthMs)) < 400, "$heardMs ms, planned ${6_000 + plan.lengthMs} ms")
    val all = out.samples()
    val from = start + 6 * MixRate * MixChannels
    val window = MixRate / 50 * MixChannels
    var silent = 0
    var i = from
    while (i + window <= advancedAt) {
        var sum = 0.0
        for (k in i until i + window) sum += all[k] * all[k]
        if (sqrt(sum / window) < 0.001) silent++
        i += window
    }
    check("no silence through the transition", silent == 0, "$silent silent 20 ms windows")
    val peak = (from until advancedAt).maxOfOrNull { abs(all[it]) } ?: 0f
    check("never above full scale", peak <= 1.0001f, "peak %.4f".format(peak))
    folder.deleteRecursively()
    return failed
}
