package app.shiny.desktop.audio

import app.aether.core.model.Stream
import app.aether.mix.CurvePoint
import app.aether.mix.EqMove
import app.aether.mix.FilterMove
import app.aether.mix.SongAnalysis
import app.aether.mix.Transition
import app.aether.mix.TransitionStyle
import app.aether.mix.VolumeCurve
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/*
 * Transitions measured to the sample (`./gradlew :desktop:beatSyncCheck`). Two made-up songs, a low click on every beat of
 * one and a high click on every beat of the other, go through the real engine into a recording; every click is then found
 * in what came out. So it's known exactly when the incoming song was first heard, whether its beats fell with the
 * outgoing one's, and what pausing and seeking in the middle of a transition did. Nothing is heard; nothing is guessed.
 */

private const val Low = 1_000.0
private const val High = 4_000.0

/** A song of [seconds] with a click of [hz] on every beat at [bpm], from 0, as a WAV file. */
private fun clickSong(file: File, bpm: Double, hz: Double, seconds: Int): File {
    val frames = MixRate * seconds
    val pcm = ShortArray(frames * 2)
    val beat = 60.0 / bpm
    var k = 0
    while (k * beat < seconds) {
        val start = (k * beat * MixRate).toInt()
        val len = (0.015 * MixRate).toInt()
        for (i in 0 until len) {
            val at = start + i
            if (at >= frames) break
            val env = minOf(1.0, i / (0.001 * MixRate)) * (1.0 - i.toDouble() / len)
            val v = (0.45 * env * sin(2 * PI * hz * i / MixRate) * 32767).toInt().toShort()
            pcm[at * 2] = v; pcm[at * 2 + 1] = v
        }
        k++
    }
    val data = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    data.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVE".toByteArray())
    data.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(MixRate).putInt(MixRate * 4).putShort(4).putShort(16)
    data.put("data".toByteArray()).putInt(pcm.size * 2)
    pcm.forEach { data.putShort(it) }
    file.writeBytes(data.array())
    return file
}

/** How strong a click of [hz] is at full scale: what an onset is measured against (never the quiet around it). */
private val clickPower = HashMap<Double, Double>()

/** The onsets of clicks of [hz] in [samples] (interleaved stereo) from frame [from], as frame numbers. */
private fun onsets(samples: FloatArray, from: Int, hz: Double): List<Int> {
    val frames = samples.size / 2
    val win = 96
    val hop = 12
    val coeff = 2 * cos(2 * PI * hz / MixRate)
    val power = ArrayList<Pair<Int, Double>>()
    var f = 0
    while (f + win < frames) {
        var s1 = 0.0; var s2 = 0.0
        for (i in 0 until win) {
            val x = (samples[(f + i) * 2] + samples[(f + i) * 2 + 1]) / 2.0
            val s0 = x + coeff * s1 - s2
            s2 = s1; s1 = s0
        }
        power += f to (s1 * s1 + s2 * s2 - coeff * s1 * s2)
        f += hop
    }
    // Against the loudest click in the whole recording (a stretch with none in it finds none).
    val peak = maxOf(power.maxOfOrNull { it.second } ?: return emptyList(), clickPower[hz] ?: 0.0)
    clickPower[hz] = peak
    val out = ArrayList<Int>()
    var on = false
    for ((at, p) in power) {
        if (!on && p > peak * 0.25) { on = true; if (at >= from) out += at + win / 2 }
        if (on && p < peak * 0.05) on = false
    }
    return out
}

private fun ms(frames: Int) = frames * 1000.0 / MixRate

fun main(): Unit = kotlinx.coroutines.runBlocking {
    val dir = File(System.getProperty("java.io.tmpdir"), "shiny-beatsync").apply { mkdirs() }
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String) { println("BEATSYNC ${if (ok) "ok  " else "FAIL"} $name  ($detail)"); if (!ok) failed++ }

    fun analysis(bpm: Float) = SongAnalysis(60_000, bpm, 0L, null, null, 50, FloatArray(0), FloatArray(0))
    val full = listOf(CurvePoint(0f, 1f), CurvePoint(1f, 1f))

    /** A transition from [a] (at [bpmA]) to [b] (at [bpmB]), both heard whole (so every click can be found). */
    fun shape(bpmA: Double, bpmB: Double, synced: Boolean, heardFrom: Float = 0f): Transition {
        val beatA = 60_000.0 / bpmA
        val out = Math.round(32 * beatA)          // on a beat of the outgoing song
        val match = Transition.matchSpeed(analysis(bpmA.toFloat()), analysis(bpmB.toFloat()))
        val speed = if (synced) (match ?: 1f) else 1f
        val mixBpm = if (synced) bpmB.toFloat() else bpmA.toFloat()
        val length = Transition.barsMs(8, mixBpm)
        val inCurve = if (heardFrom <= 0f) full else listOf(CurvePoint(0f, 0f), CurvePoint(heardFrom - 0.001f, 0f), CurvePoint(heardFrom, 1f), CurvePoint(1f, 1f))
        return Transition(
            out, 0L, length,
            volume = VolumeCurve.Custom, eq = EqMove.None, filter = FilterMove.None, style = TransitionStyle.Auto, speed = speed,
            outVolume = full, inVolume = inCurve,
            beatMs = if (synced) (60_000.0 / mixBpm).toFloat() else 0f,
        )
    }

    class Run(val samples: FloatArray, val startFrame: Int, val seekFrame: Int, val advanced: Boolean)

    /**
     * Plays [t] from [leadMs] before it into a recording. [during]: what's done once the recording is [afterMs] past the
     * transition's start (pause/seek), with the engine paused while it's done so the recording knows where it happened.
     */
    suspend fun run(a: File, b: File, t: Transition, leadMs: Long = 3_000, afterMs: Long = -1, during: (suspend (AudioEngine) -> Unit)? = null, totalMs: Long = 0): Run {
        val out = RecordingOutput(paced = true)
        val engine = AudioEngine(out)
        var advanced = false
        engine.onAdvanced = { advanced = true }
        engine.load(Stream(a.absolutePath, cacheKey = a.name), play = false, token = "a")
        engine.preload(Stream(b.absolutePath, cacheKey = b.name), "b", mayFade = true, transition = t)
        repeat(400) { if (engine.openedDurationMs > 0 && engine.preloadReady) return@repeat; delay(25) }
        engine.seekTo(t.outStartMs - leadMs)
        delay(200)
        engine.setPlaying(true)
        val startFrame = (leadMs * MixRate / 1000).toInt()
        var seekFrame = -1
        if (during != null) {
            while (out.size / 2 < startFrame + afterMs * MixRate / 1000) delay(5)
            engine.setPlaying(false)
            delay(250)
            seekFrame = out.size / 2
            during(engine)
        }
        val until = (if (totalMs > 0) totalMs else leadMs + t.lengthMs + 1_000) * MixRate / 1000
        val waited = System.currentTimeMillis()
        while (out.size / 2 < until + (if (seekFrame >= 0) seekFrame else 0) && System.currentTimeMillis() - waited < 60_000) delay(20)
        engine.stop()
        return Run(out.samples(), startFrame, seekFrame, advanced)
    }

    // 1. 95 → 102 BPM, beats matched.
    val a95 = clickSong(File(dir, "a95.wav"), 95.0, Low, 60)
    val b102 = clickSong(File(dir, "b102.wav"), 102.0, High, 60)
    val synced = shape(95.0, 102.0, synced = true)
    println("BEATSYNC 95 → 102: speed ${synced.speed}, out ${synced.outStartMs} ms, length ${synced.lengthMs} ms, beat ${synced.beatMs} ms")
    check("95 → 102 can be synced", synced.synced, "speed ${synced.speed}")
    run(a95, b102, synced).let { r ->
        val highs = onsets(r.samples, 0, High)
        val lows = onsets(r.samples, 0, Low)
        val first = highs.firstOrNull() ?: -1
        check("95 → 102 synced: the incoming song is first heard at the scheduled sample", first >= 0 && abs(ms(first - r.startFrame)) < 3.0, "at %.2f ms from the scheduled start".format(ms(first - r.startFrame)))
        // In the transition, every low click (the outgoing song, at 102 now) has a high one within a few ms.
        val inMix = lows.filter { it > r.startFrame + MixRate / 10 && it < r.startFrame + (synced.lengthMs * MixRate / 1000).toInt() - MixRate / 10 }
        val gaps = inMix.map { l -> highs.minOf { abs(it - l) } }.map(::ms)
        check("95 → 102 synced: the two songs' beats fall together", gaps.isNotEmpty() && gaps.max() < 12.0, "${gaps.size} beats, worst %.1f ms apart".format(gaps.maxOrNull() ?: -1.0))
        val spacing = inMix.zipWithNext { x, y -> ms(y - x) }
        check("95 → 102 synced: the outgoing song is at 102 BPM through the mix", spacing.isNotEmpty() && spacing.all { abs(it - 60_000.0 / 102) < 8 }, "beats %.1f–%.1f ms apart (102 BPM: %.1f)".format(spacing.minOrNull() ?: 0.0, spacing.maxOrNull() ?: 0.0, 60_000.0 / 102))
        check("95 → 102 synced: the next song takes over", r.advanced, "")
    }

    // 2. The same pair, not synced: each at its own tempo, the incoming song still on time.
    val loose = shape(95.0, 102.0, synced = false)
    run(a95, b102, loose).let { r ->
        val first = onsets(r.samples, 0, High).firstOrNull() ?: -1
        check("95 → 102 unsynced: the incoming song is first heard at the scheduled sample", first >= 0 && abs(ms(first - r.startFrame)) < 3.0, "at %.2f ms".format(ms(first - r.startFrame)))
    }

    // 3. Heard from a quarter of the way: on the beat the transition puts it.
    val late = shape(95.0, 102.0, synced = true, heardFrom = 0.25f)
    run(a95, b102, late).let { r ->
        val first = onsets(r.samples, 0, High).firstOrNull() ?: -1
        val expected = Math.round(late.heardFrom * late.lengthMs / late.beatMs) * late.beatMs
        check("heard from 25 %: first heard on the beat it's planned for", first >= 0 && abs(ms(first - r.startFrame) - expected) < 3.0, "at %.2f ms, planned %.2f".format(ms(first - r.startFrame), expected))
    }

    // 4. Paused and resumed in the middle: nothing missing, nothing twice.
    run(a95, b102, synced, afterMs = 5_000, during = { e -> delay(400); e.setPlaying(true) }).let { r ->
        val highs = onsets(r.samples, r.startFrame, High)
        val spacing = highs.zipWithNext { x, y -> ms(y - x) }.filter { it > 100 }
        val beat = 60_000.0 / 102
        check("paused and resumed mid-transition: the incoming song's beats go on evenly", spacing.size > 10 && spacing.all { abs(it - beat) < 3.0 }, "${spacing.size} intervals, %.2f–%.2f ms (beat %.2f)".format(spacing.minOrNull() ?: 0.0, spacing.maxOrNull() ?: 0.0, beat))
        val lows = onsets(r.samples, r.startFrame, Low).filter { it < r.startFrame + (synced.lengthMs * MixRate / 1000).toInt() - MixRate / 10 }
        val lowPairs = lows.zipWithNext().filter { (x, y) -> ms(y - x) > 100 }
        val lowSpacing = lowPairs.map { (x, y) -> ms(y - x) }
        val worst = lowPairs.maxByOrNull { (x, y) -> abs(ms(y - x) - beat) }
        // The tempo stretcher (WSOLA) places each click within a few ms of its beat, paused or not (as in the plain run).
        check("paused and resumed mid-transition: the outgoing song's beats go on evenly", lowSpacing.all { abs(it - beat) < 12.0 },
            "%.2f–%.2f ms; the most uneven %.2f ms after the pause".format(lowSpacing.minOrNull() ?: 0.0, lowSpacing.maxOrNull() ?: 0.0, worst?.let { ms(it.first - r.seekFrame) } ?: 0.0))
    }

    // 5. A seek back, to before the transition, from the middle of it: it's heard again, on time.
    run(a95, b102, synced, afterMs = 4_000, during = { e -> e.seekTo(synced.outStartMs - 2_000); e.setPlaying(true) }).let { r ->
        val first = onsets(r.samples, r.seekFrame + MixRate / 20, High).firstOrNull() ?: -1
        check("seek back before the transition: it begins again on time", first >= 0 && abs(ms(first - r.seekFrame) - 2_000) < 3.0, "first heard %.2f ms after the seek, planned 2000".format(ms(first - r.seekFrame)))
    }

    // 6. A seek into the middle of the transition: both songs where they'd be by then.
    val into = 6_000L   // into the outgoing song past its out point
    run(a95, b102, synced, afterMs = 1_000, during = { e -> e.seekTo(synced.outStartMs + into); e.setPlaying(true) }).let { r ->
        val elapsed = into / synced.speed                      // the transition's own time there
        val beat = synced.beatMs.toDouble()
        val nextBeat = (Math.ceil(elapsed / beat) * beat - elapsed)
        val first = onsets(r.samples, r.seekFrame + 48, High).firstOrNull() ?: -1
        check("seek into the transition: the incoming song is where it would be", first >= 0 && abs(ms(first - r.seekFrame) - nextBeat) < 4.0, "next beat %.2f ms after the seek, expected %.2f".format(ms(first - r.seekFrame), nextBeat))
        val low = onsets(r.samples, r.seekFrame + 48, Low).firstOrNull() ?: -1
        check("seek into the transition: the outgoing song's beat with it", low >= 0 && abs(low - first) < MixRate * 12 / 1000, "low %.2f ms, high %.2f ms after the seek".format(ms(low - r.seekFrame), ms(first - r.seekFrame)))
    }

    // 7. A seek past the whole transition: the incoming song, where it would be, and the outgoing one gone.
    val past = 22_000L
    run(a95, b102, synced, afterMs = 1_000, during = { e -> e.seekTo(synced.outStartMs + past); e.setPlaying(true) }, totalMs = 3_000).let { r ->
        val elapsed = past / synced.speed
        val beat = synced.beatMs.toDouble()
        val nextBeat = Math.ceil(elapsed / beat) * beat - elapsed
        val first = onsets(r.samples, r.seekFrame + 48, High).firstOrNull() ?: -1
        check("seek past the transition: straight to the incoming song, where it would be", r.advanced && first >= 0 && abs(ms(first - r.seekFrame) - nextBeat) < 4.0, "advanced ${r.advanced}, next beat %.2f ms, expected %.2f".format(ms(first - r.seekFrame), nextBeat))
        val lows = onsets(r.samples, r.seekFrame + 48, Low)
        check("seek past the transition: nothing of the outgoing song after it", lows.isEmpty(), "${lows.size} low clicks")
    }

    // 8. Tempos already close (120 → 121): synced, beats together.
    val a120 = clickSong(File(dir, "a120.wav"), 120.0, Low, 60)
    val b121 = clickSong(File(dir, "b121.wav"), 121.0, High, 60)
    val close = shape(120.0, 121.0, synced = true)
    run(a120, b121, close).let { r ->
        val highs = onsets(r.samples, 0, High)
        val lows = onsets(r.samples, 0, Low).filter { it > r.startFrame + MixRate / 10 && it < r.startFrame + (close.lengthMs * MixRate / 1000).toInt() - MixRate / 10 }
        val gaps = lows.map { l -> highs.minOf { abs(it - l) } }.map(::ms)
        check("120 → 121 synced: beats together", gaps.isNotEmpty() && gaps.max() < 12.0, "${gaps.size} beats, worst %.1f ms".format(gaps.maxOrNull() ?: -1.0))
    }

    // 9. Unsyncable: no beat grid, or tempos too far apart.
    val noGrid = SongAnalysis(60_000, 95f, null, null, null, 50, FloatArray(0), FloatArray(0))
    check("no beat grid: not synced", Transition.matchSpeed(noGrid, analysis(102f)) == null, "")
    check("95 → 130: too far apart, not synced", Transition.matchSpeed(analysis(95f), analysis(130f)) == null, "")
    check("bars: 8 bars at 102 BPM are 18.82 s", Transition.barsMs(8, 102f) == 18_823L, "${Transition.barsMs(8, 102f)} ms")

    println(if (failed == 0) "BEATSYNC ALL PASSED" else "BEATSYNC $failed FAILED")
    kotlin.system.exitProcess(if (failed == 0) 0 else 1)
}
