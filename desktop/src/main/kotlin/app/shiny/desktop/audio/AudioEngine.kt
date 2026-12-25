package app.shiny.desktop.audio

import app.aether.mix.*

import app.aether.core.model.EqProfile
import app.aether.core.model.Stream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.bytedeco.ffmpeg.global.avutil
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.tanh

/** What the engine is doing with the song it holds. */
data class Sound(
    val loading: Boolean = false,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** In the listener's words, when the song couldn't be opened or broke off. */
    val error: String? = null,
)

/**
 * Plays songs. Each song is decoded on a thread of its own ([Decoder]); one thread of the engine's own
 * mixes what's playing and sends it to one [AudioOutput], the sound card. In between the sound is float,
 * and it's there that the equaliser shapes it and that two songs overlap in a crossfade.
 *
 * The song after the current one can be handed over ahead of time ([preload]): it then follows without a
 * gap, or, with [crossfadeMs] set, fades in over the end of the current one. Nothing here blocks the caller.
 */
class AudioEngine(private val output: AudioOutput = SoundCardOutput()) {
    private val _sound = MutableStateFlow(Sound())
    val sound: StateFlow<Sound> = _sound

    private val _level = MutableStateFlow(0f)
    /** How loud what's playing is now (the mixed sound, about 20 ms at a time), 0 to 1: for things that move with the music. */
    val level: StateFlow<Float> = _level

    /** Called from the engine's thread when the song plays to its end with nothing to follow it. */
    @Volatile var onEnded: () -> Unit = {}

    /** Called from the engine's thread when the preloaded song has taken over, with the token it was given. */
    @Volatile var onAdvanced: (Any?) -> Unit = {}

    /**
     * Where the passage across a shaped transition is, as it's heard: [ms] from the transition's start (negative before
     * it, past its length after it), for the songs [from] → [to] (their tokens). Read by the editor's cursor, which
     * then follows exactly what's sounding; null when no transition is near.
     */
    class Passage(val from: Any?, val to: Any?, val ms: Long, val lengthMs: Long = 0)
    @Volatile var passage: Passage? = null
        private set

    /** The audio clock: every frame sent to the card, counted (the one timeline the mixing goes by). */
    @Volatile var framesOut = 0L
        private set

    /** 0 to 1, applied to the samples themselves. */
    @Volatile var volume: Float = 1f

    /**
     * Beats matched the other way round (a trial): through a transition the incoming song bends to the outgoing one's
     * tempo, the outgoing one playing as it is; once the transition is over it glides back to its own over [glideMs].
     */
    @Volatile var incomingFollows = false
    @Volatile var glideMs = 8_000L

    /** How long songs overlap when one follows another; 0 for no crossfade (they still follow without a gap). */
    @Volatile var crossfadeMs: Long = 0

    private val equaliser = Equaliser()

    /** What the sound goes through; null for nothing. From any thread. */
    fun setEqualiser(profile: EqProfile?) = equaliser.update(profile)

    // What the engine's thread is asked to do. Set from any thread, read by it.
    private val lock = Object()
    private var current: Decoder? = null
    private var next: Decoder? = null
    private var nextMayFade = false
    /** The transition the listener shaped into the preloaded song, if there is one; and where that song was opened from. */
    private var nextTransition: Transition? = null
    private var nextInStartMs = 0L
    /** The song being mixed in, while a shaped transition is under way: never cancelled out from under the mix. */
    @Volatile private var mixingIn: Decoder? = null
    /** The two songs' own sound through a shaped transition: the outgoing's and the incoming's. */
    private val deckOut = Deck(MixRate)
    private val deckIn = Deck(MixRate)
    private val brakeOut = app.aether.mix.TapeBrake(MixRate)
    // Automix DJ's own: equal-power gains, the outgoing song's bass under a low shelf.
    private val voiceOut = app.aether.mix.AutomixVoice(MixRate)
    private val voiceIn = app.aether.mix.AutomixVoice(MixRate)
    @Volatile private var wantPlaying = false
    @Volatile private var seekRequest = -1L
    @Volatile private var flushNow = false

    private val worker = thread(name = "shiny-mixer", isDaemon = true) { mix() }

    /** Plays [stream] now, in place of whatever was playing or waiting. */
    fun load(stream: Stream, play: Boolean = true, token: Any? = null) {
        val fresh = Decoder(stream, token)
        mixingIn = null
        synchronized(lock) {
            current?.cancel(); next?.cancel()
            current = fresh
            next = null
            wantPlaying = play
            seekRequest = -1
            flushNow = true
        }
        _sound.value = Sound(loading = true, playing = play)
    }

    /**
     * The song to follow the current one, decoded ahead so it starts at once. [mayFade] says whether the
     * two may overlap (not when they run into each other on an album). [token] comes back in [onAdvanced].
     */
    fun preload(stream: Stream, token: Any?, mayFade: Boolean, transition: Transition? = null) {
        // A song already mixing in stays; what comes after it is asked for again once it's the song.
        if (synchronized(lock) { next != null && next === mixingIn }) return
        val fresh = Decoder(stream, token)
        // Decoded from where the transition brings it in (nothing has been read from it yet).
        if (transition != null && transition.inStartMs > 0) fresh.seek(transition.inStartMs)
        synchronized(lock) {
            next?.cancel()
            next = fresh
            nextMayFade = mayFade
            nextTransition = transition
            nextInStartMs = transition?.inStartMs ?: 0
        }
    }

    /**
     * The preloaded song's transition changed in everything but where it comes in: taken as it is, with nothing
     * opened again (even in the middle of the mix, where its volumes, bands, filters and length take at once).
     * Answers false when the song would have to be opened again (it's another song, or it comes in elsewhere).
     */
    fun retune(token: Any?, transition: Transition): Boolean = synchronized(lock) {
        val n = next ?: return@synchronized false
        if (n.token != token || nextInStartMs != transition.inStartMs) return@synchronized false
        nextTransition = transition
        true
    }

    /** The preloaded song is no longer wanted (the queue changed). */
    fun cancelPreload() {
        synchronized(lock) {
            if (next != null && next === mixingIn) return
            next?.cancel()
            next = null
            nextTransition = null
        }
    }

    /** What the preloaded song was given as its token, if one is waiting. */
    val preloaded: Any? get() = synchronized(lock) { next?.token }

    /** Whether the preloaded song is open and has sound decoded, ready to follow. */
    val preloadReady: Boolean get() = synchronized(lock) { next?.let { it.opened && it.hasSound } == true }

    /** The current song's length as its file says, once it's open; 0 before. */
    val openedDurationMs: Long get() = synchronized(lock) { current?.takeIf { it.opened }?.durationMs } ?: 0

    fun setPlaying(playing: Boolean) {
        wantPlaying = playing
        _sound.update { it.copy(playing = playing) }
    }

    fun seekTo(positionMs: Long) {
        seekRequest = positionMs.coerceAtLeast(0)
        _sound.update { it.copy(positionMs = positionMs.coerceAtLeast(0)) }
    }

    fun stop() {
        mixingIn = null
        synchronized(lock) {
            current?.cancel(); next?.cancel()
            current = null; next = null
            flushNow = true
        }
        wantPlaying = false
        _sound.value = Sound()
    }

    // --- The engine's thread ---

    /** Sends [frames] of [a] on: the equaliser, the level, the listener's volume, the card; and the clock moves. */
    private fun send(a: FloatArray, frames: Int) {
        if (frames <= 0) return
        equaliser.process(a, frames)
        // How loud the music itself is, before the listener's volume: what moves with it moves the same at any volume.
        var energy = 0f
        for (i in 0 until frames * MixChannels) energy += a[i] * a[i]
        _level.value = kotlin.math.sqrt(energy / (frames * MixChannels).coerceAtLeast(1))
        val gain = volume.coerceIn(0f, 1f)
        if (gain != 1f) for (i in 0 until frames * MixChannels) a[i] *= gain
        output.resume()
        output.write(a, frames * MixChannels)
        framesOut += frames
    }

    /** The moment, in the transition's own output time, the incoming song is first heard: beats matched, on a beat. */
    private fun heardMs(t: Transition, inSpeed: Float = 1f): Long {
        val raw = (t.heardFrom * t.lengthMs).toLong()
        // The mix's beat: the incoming song's, at the speed it plays through the transition.
        val beat = if (t.beatMs > 0f) t.beatMs / inSpeed else 0f
        return if (t.synced && beat > 0f) (kotlin.math.round(raw / beat) * beat).toLong().coerceAtLeast(0) else raw
    }

    private fun debug(text: String) { if (Debug) System.err.println("SHINY-MIX %.3f s (heard %.3f s) %s".format(framesOut / MixRate.toDouble(), (framesOut / MixRate.toDouble()) - output.pendingMs / 1000.0, text)) }

    private fun mix() {
        val a = FloatArray(Block * MixChannels)
        val b = FloatArray(Block * MixChannels)
        var fading: Decoder? = null   // the song fading in, while a crossfade is under way
        var fadeAt = 0L               // frames into the crossfade
        var fadeFrames = 1L
        var told = -1L
        var startedFor: Decoder? = null
        var shaping: Transition? = null   // the listener's transition under way, if the crossfade is one
        var stretch: Stretcher? = null    // the outgoing song played at the incoming one's tempo, through it
        val more = FloatArray(Block * MixChannels)
        var heardFrame = 0L               // frames into the transition at which the incoming song is first heard
        var incomingOn = false            // whether the incoming song is being read
        var lastIn: Decoder? = null       // the song the last transition brought in, and where from (for the passage clock)
        var lastFrom: Any? = null
        var lastInStart = 0L
        var lastHeard = 0L
        var lastEndPos = -1L              // where the incoming song was as its transition ended, and how long that was
        var lastLength = 0L
        var follows = false               // the transition under way bends the incoming song (not the outgoing one)
        var inStretch: Stretcher? = null  // the incoming song at the outgoing one's tempo, through the transition
        var curStretch: Stretcher? = null // the song now, gliding back to its own tempo after such a transition
        var curStretchFor: Decoder? = null
        var glideFrom = 1.0
        var glideAt = 0L
        var glideFrames = 1L
        val scratch = FloatArray(Block * MixChannels)
        val pulled = FloatArray(Block * MixChannels * 4)
        // [frames] of [dec] through [st], into [into] from [offset] (in samples): as much as it gives out.
        fun pullStretched(dec: Decoder, st: Stretcher, into: FloatArray, offset: Int, frames: Int): Int {
            while (st.available < frames) {
                val r = dec.read(scratch, 0, Block, if (output.realtime) 20 else 5_000)
                if (r == 0) break
                st.feed(scratch, r)
            }
            val got = st.pull(pulled, frames)
            pulled.copyInto(into, offset, 0, got * MixChannels)
            return got
        }
        while (true) {
            try {
                val (cur, nxt, mayFade) = synchronized(lock) { Triple(current, next, nextMayFade) }
                val shaped = synchronized(lock) { nextTransition }
                if (flushNow) {
                    flushNow = false
                    output.flush()
                    equaliser.clear()
                    if (fading != null && fading !== cur) fading = null
                }
                if (cur == null) { output.pause(); Thread.sleep(20); continue }
                cur.error?.let { failed(cur, it); continue }

                val seek = seekRequest
                if (seek >= 0) {
                    seekRequest = -1
                    val shapedNow = synchronized(lock) { nextTransition }
                    if (shaping != null && fading != null && fading === nxt && shapedNow != null) {
                        // In the middle of the listener's transition: the incoming song goes back to its in point and the
                        // transition is worked out again from where the seek lands (before it, in it, or past it).
                        fading!!.seek(nextInStartMs)
                        debug("seek to $seek during the transition: worked out again")
                    } else {
                        // A plain crossfade ends: the song asked for is the one that stays.
                        fading?.let { f -> if (f !== cur) { f.cancel(); synchronized(lock) { if (next === f) next = null } } }
                    }
                    fading = null
                    shaping = null
                    stretch = null
                    mixingIn = null
                    incomingOn = false
                    inStretch = null
                    curStretch = null
                    cur.seek(seek)
                    output.flush()
                    equaliser.clear()
                }
                if (!wantPlaying) { output.pause(); Thread.sleep(20); continue }

                var got = cur.read(a, 0, Block, if (output.realtime) 50 else 5_000)
                if (curStretchFor !== cur) curStretch = null
                val cs = curStretch
                if (cs != null && got > 0) {
                    cs.speed = if (glideAt >= glideFrames) 1.0 else glideFrom + (1.0 - glideFrom) * glideAt.toDouble() / glideFrames
                    cs.feed(a, got)
                    while (cs.available < Block) {
                        val extra = cur.read(more, 0, Block, if (output.realtime) 50 else 5_000)
                        if (extra == 0) break
                        cs.feed(more, extra)
                    }
                    got = cs.pull(a, Block)
                    if (glideAt < glideFrames && glideAt + got >= glideFrames) debug("glide over: the song at its own tempo")
                    glideAt += got
                }
                if (got > 0 && startedFor !== cur) {
                    startedFor = cur
                    _sound.update { it.copy(loading = false, durationMs = cur.durationMs, error = null) }
                }

                // The end of the song: the next one takes over at once (no gap), or the song is over.
                if (got == 0 && cur.ended) {
                    val taker = fading ?: nxt?.takeIf { it.error == null }
                    if (taker != null) { fading = null; shaping = null; stretch = null; mixingIn = null; advance(cur, taker); continue }
                    output.drain()
                    synchronized(lock) { if (current === cur) current = null }
                    _sound.update { it.copy(playing = false, positionMs = it.durationMs) }
                    onEnded()
                    continue
                }
                if (got == 0) continue

                // The listener's own transition: from where they set it, for as long as they set it (none: a cut).
                if (fading == null && nxt != null && shaped != null && nxt.opened && cur.positionMs >= shaped.outStartMs) {
                    val blockStart = cur.positionMs - got * 1000L / MixRate
                    if (shaped.lengthMs <= 0) {
                        // A cut: what's before the out point is heard, then the next song.
                        send(a, ((shaped.outStartMs - blockStart) * MixRate / 1000).toInt().coerceIn(0, got))
                        advance(cur, nxt); continue
                    }
                    // Each song's speed through the transition: as set (the trial bends the incoming one instead).
                    val trial = incomingFollows && shaped.inSpeed == 1f && shaped.speed != 1f
                    val outSpeed = if (trial) 1f else shaped.speed
                    val inSpeed = if (trial) 1f / shaped.speed else shaped.inSpeed
                    val bend = inSpeed != 1f
                    val heard = heardMs(shaped, inSpeed)
                    // How far into the transition this block's first frame is, in the transition's own (output) time.
                    val intoMs = ((blockStart - shaped.outStartMs) / outSpeed).toLong()
                    if (intoMs >= shaped.lengthMs) {
                        // Landed past the whole transition: the outgoing song is over; the incoming one where it is by now.
                        nxt.seek(nextInStartMs + ((intoMs - heard).coerceAtLeast(0) * inSpeed).toLong())
                        debug("past the transition by ${intoMs - shaped.lengthMs} ms: straight to the next song at ${nextInStartMs + intoMs - heard} ms")
                        advance(cur, nxt); continue
                    }
                    // The frames before the out point are heard as they are; the transition begins on the next one.
                    val before = if (intoMs < 0) ((shaped.outStartMs - blockStart) * MixRate / 1000).toInt().coerceIn(0, got) else 0
                    if (before > 0) {
                        send(a, before)
                        a.copyInto(a, 0, before * MixChannels, got * MixChannels)
                    }
                    val left = got - before
                    fading = nxt
                    fadeAt = (intoMs.coerceAtLeast(0) * MixRate / 1000)
                    fadeFrames = (shaped.lengthMs * MixRate / 1000).coerceAtLeast(1)
                    heardFrame = heard * MixRate / 1000
                    incomingOn = false
                    if (fadeAt > heardFrame) {
                        // Already heard by now (a seek into the middle): the incoming song from where it would be.
                        nxt.seek(nextInStartMs + ((fadeAt - heardFrame) * 1000 / MixRate * inSpeed).toLong())
                        incomingOn = true
                    }
                    shaping = shaped
                    mixingIn = nxt
                    follows = bend
                    // Automix DJ starts at the song's own tempo and ramps to the meeting one (its speed automation).
                    stretch = if (outSpeed != 1f) Stretcher(if (shaped.automix) 1.0 else outSpeed.toDouble()) else null
                    inStretch = if (bend) Stretcher(inSpeed.toDouble()) else null
                    deckOut.clear(); deckIn.clear(); brakeOut.clear(); voiceOut.clear(); voiceIn.clear()
                    lastIn = nxt; lastFrom = cur.token; lastInStart = nextInStartMs; lastHeard = heard; lastEndPos = -1
                    debug("transition ${shaped.style}: out ${shaped.outStartMs} ms (block from $blockStart, ${before} frames before it), ${fadeAt * 1000 / MixRate} ms in, incoming heard at $heard ms from ${nextInStartMs} ms, speed ${shaped.speed}")
                    if (left == 0) continue
                    got = left
                }

                // Whether to begin a crossfade: near enough the end, with the next song decoded and ready.
                val fadeMs = crossfadeMs
                if (fading == null && nxt != null && shaped == null && mayFade && fadeMs > 0 && cur.durationMs > 0 && nxt.opened && nxt.hasSound &&
                    cur.durationMs - cur.positionMs <= fadeMs &&
                    cur.durationMs >= fadeMs * 3 && nxt.durationMs >= fadeMs * 3
                ) {
                    fading = nxt
                    fadeAt = 0
                    // As long as what's left of this song: the fade ends as it does.
                    fadeFrames = ((cur.durationMs - cur.positionMs).coerceAtLeast(500) * MixRate / 1000)
                }

                // How many frames this block sends on: as read, or as many as the stretcher gave out.
                var frames = got
                val f = fading
                // Changed while it plays (from the editor): the new shape, and its new length, from this block on.
                if (shaping != null && f != null && f === nxt && shaped != null && shaped !== shaping) {
                    shaping = shaped
                    fadeFrames = (shaped.lengthMs * MixRate / 1000).coerceAtLeast(1)
                }
                val sh = shaping
                if (f != null && sh != null) {
                    // The outgoing song at the incoming one's tempo: what was read goes through the stretcher, and as
                    // much more as it needs to give out a block (more than a block when it's faster).
                    var n = got
                    val st = stretch
                    if (st != null) {
                        if (sh.automix) st.speed = app.aether.mix.AutomixController.outSpeed(sh, fadeAt * 1000 / MixRate).toDouble()
                        st.feed(a, got)
                        while (st.available < Block) {
                            val extra = cur.read(more, 0, Block, if (output.realtime) 50 else 5_000)
                            if (extra == 0) break
                            st.feed(more, extra)
                        }
                        n = st.pull(a, Block)
                        if (n == 0) { fading = null; shaping = null; stretch = null; mixingIn = null; advance(cur, f); continue }
                    }
                    // A shaped transition: each song through its own bands and filters, at its own volume, then together.
                    val p0 = fadeAt.toFloat() / fadeFrames
                    val p1 = (fadeAt + n).toFloat() / fadeFrames
                    val (out0, in0) = sh.gains(p0)
                    val (out1, in1) = sh.gains(p1)
                    // The incoming song waits at its in point until it's first heard, then starts on that very frame.
                    b.fill(0f)
                    val from = if (incomingOn) 0 else (heardFrame - fadeAt).coerceAtLeast(0).toInt()
                    if (from < n) {
                        if (!incomingOn) debug("incoming heard: ${(fadeAt + from) * 1000 / MixRate} ms into the transition (planned $heardFrame frames = ${heardFrame * 1000 / MixRate} ms)")
                        incomingOn = true
                        val ist = inStretch
                        if (ist != null) pullStretched(f, ist, b, from * MixChannels, n - from)
                        else f.read(b, from * MixChannels, n - from, if (output.realtime) 20 else 5_000)
                    }
                    if (sh.automix) {
                        // Automix DJ: cos/sin gains (equal power) and, going out, the bass under a low shelf.
                        val ac = app.aether.mix.AutomixController
                        voiceOut.process(a, n, ac.outGain(p0), ac.outGain(p1), ac.outBassDb(p0))
                        voiceIn.process(b, n, ac.inGain(p0), ac.inGain(p1), 0f)
                    } else {
                        val bands = sh.bands(p0)
                        val corners = sh.corners(p0)
                        deckOut.set(bands.outgoing, corners.outLow, corners.outHigh, if (sh.echo) sh.echoMs else null)
                        deckIn.set(bands.incoming, corners.inLow, corners.inHigh, null)
                        if (sh.brake) brakeOut.process(a, n, sh.brakeRate(p0), sh.brakeRate(p1))
                        deckOut.process(a, n, out0, out1, sh.filter.noise(p0))
                        deckIn.process(b, n, in0, in1, 0f)
                    }
                    for (k in 0 until n * MixChannels) a[k] = soft(a[k] + b[k])
                    fadeAt += n
                    if (fadeAt >= fadeFrames) {
                        debug("transition over")
                        // The incoming song bent to the outgoing one's tempo: from here it glides back to its own.
                        inStretch?.let { curStretch = it; curStretchFor = f; glideFrom = it.speed; glideAt = 0; glideFrames = (glideMs * MixRate / 1000).coerceAtLeast(1); debug("glide back to its own tempo from ${it.speed}") }
                        inStretch = null
                        lastEndPos = f.positionMs; lastLength = sh.lengthMs
                        fading = null; shaping = null; stretch = null; mixingIn = null; advance(cur, f)
                    }
                    frames = n
                } else if (f != null) {
                    b.fill(0f)
                    f.read(b, 0, got, if (output.realtime) 20 else 5_000)
                    for (i in 0 until got) {
                        val p = ((fadeAt + i).toFloat() / fadeFrames).coerceIn(0f, 1f)
                        val out = CrossfadeRules.fadeOut(p)
                        val into = CrossfadeRules.fadeIn(p)
                        for (ch in 0 until MixChannels) {
                            val k = i * MixChannels + ch
                            // Two full songs at once can pass full scale: only while they overlap, the peaks are
                            // rounded off instead of cut.
                            a[k] = soft(a[k] * out + b[k] * into)
                        }
                    }
                    fadeAt += got
                    if (fadeAt >= fadeFrames) { fading = null; advance(cur, f) }
                }

                send(a, frames)

                // The passage's clock, as heard: in the transition, its own frames; before it, the outgoing song's place;
                // after it, the incoming song's (which came in at its in point as it was first heard).
                val pending = output.pendingMs
                val nowCur = synchronized(lock) { current }
                val shapedNext = synchronized(lock) { nextTransition }
                passage = when {
                    shaping != null && fading != null -> Passage(nowCur?.token, fading?.token, fadeAt * 1000 / MixRate - pending, shaping?.lengthMs ?: 0L)
                    nowCur != null && nowCur === lastIn && lastEndPos >= 0 -> Passage(lastFrom, nowCur.token, lastLength + (nowCur.positionMs - pending - lastEndPos), lastLength)
                    nowCur != null && nowCur === lastIn -> Passage(lastFrom, nowCur.token, lastHeard + (nowCur.positionMs - pending - lastInStart), lastLength)
                    nowCur != null && shapedNext != null -> Passage(nowCur.token, synchronized(lock) { next }?.token, nowCur.positionMs - pending - shapedNext.outStartMs, shapedNext.lengthMs)
                    else -> null
                }

                // Where the song is as it's heard: where it's been read to, less what's still waiting in the card.
                val heard = synchronized(lock) { current }?.let { (it.positionMs - output.pendingMs).coerceAtLeast(0) } ?: 0
                if (heard / 250 != told && seekRequest < 0) {
                    told = heard / 250
                    _sound.update { it.copy(positionMs = heard) }
                }
            } catch (_: InterruptedException) {
                return
            } catch (e: Throwable) {
                // Nothing in one song may stop the engine for the next.
                synchronized(lock) { current }?.let { failed(it, e) }
            }
        }
    }

    /** [from] gives way to [to], which was preloaded: [to] is now the song. */
    private fun advance(from: Decoder, to: Decoder) {
        synchronized(lock) {
            if (current !== from) return
            from.cancel()
            current = to
            if (next === to) { next = null; nextTransition = null }
        }
        _sound.update { it.copy(loading = false, playing = true, durationMs = to.durationMs, positionMs = to.positionMs, error = null) }
        onAdvanced(to.token)
    }

    private fun failed(decoder: Decoder, e: Throwable) {
        synchronized(lock) { if (current === decoder) { decoder.cancel(); current = null } }
        _sound.update { it.copy(loading = false, playing = false, error = "Esta canción no se pudo reproducir") }
    }

    private fun soft(x: Float): Float = if (abs(x) <= Knee) x else (if (x > 0) 1f else -1f) * (Knee + (1f - Knee) * tanh((abs(x) - Knee) / (1f - Knee)))

    companion object {
        /** Frames mixed at a time: about 21 ms. */
        private const val Block = 1024

        /** Where the rounding of peaks begins, during a crossfade only. */
        private const val Knee = 0.9f

        /** Development log of the transitions (scheduled moment and audio clock): SHINY_MIX_DEBUG=1. */
        private val Debug = System.getenv("SHINY_MIX_DEBUG") == "1" || System.getProperty("shiny.mixDebug") == "1"


        init {
            // FFmpeg's native libraries take a second or two to load: on a thread of their own, never the window's,
            // while the window opens. A song that's asked for sooner waits for them there, as any first use would.
            // FFmpeg talks a great deal on its own; only what went wrong is of interest.
            thread(name = "shiny-ffmpeg-load", isDaemon = true) {
                runCatching {
                    avutil.av_log_set_level(avutil.AV_LOG_ERROR)
                    Class.forName("org.bytedeco.javacv.FFmpegFrameGrabber")
                }
            }
        }
    }
}
