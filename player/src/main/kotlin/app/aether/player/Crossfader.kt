// Ported from PODIUM (player/service Crossfader.kt, D-77, D-92, D-96; GPL-3.0).
@file:OptIn(UnstableApi::class)

package app.aether.player

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Crossfade: the end of one song and the start of the next overlap by [seconds].
 *
 * The queue, the session and the notification stay with the engine's one player ([main]); a second,
 * silent player ([helper]) only ever carries the outgoing song's last seconds:
 *
 * 1. A few seconds before the overlap, the helper starts the same song, silent, just ahead, and is
 *    brought exactly level with [main] by playing a little slower or faster (silent, so the change in
 *    pitch is never heard).
 * 2. At the overlap, the same audio swaps from [main] to the helper in a few milliseconds, which nobody
 *    hears; [main] moves on to the next song, silent, and the queue moves with it.
 * 3. The helper fades the old song out while [main] fades the new one in from its start, on
 *    equal-power curves; then the helper stops.
 *
 * Anything the listener does meanwhile (pause, skip, seek, a call) ends it at once: the helper stops
 * and [main] plays at full volume. When it can't be done cleanly (the song is too short, the next song
 * is the album's next track, the second player can't keep up, a DAC is playing bit-perfect) the songs
 * simply follow each other as before.
 *
 * **Carrying a song over to a better copy.** The same second player lets a song that started from its
 * own source move to a copy of the same recording found for it mid-song (lossless from one of the
 * listener's sources, say), unheard but for a short crossfade ([carry]): the helper loads that copy a
 * few seconds ahead and waits there, starts as [main] reaches that point, is lined up with the song by
 * its sound ([SoundAlignment]) and brought level, and the sound crossfades over to it. [main] then
 * plays on, silent and kept level with the helper, so the queue, position, session and lyrics stay
 * where they are. At the next pause or seek, or when the song ends, the carry ends and the engine decides
 * what [main] does ([onCarryEnded]). Crossfade at the end of a carried song works as usual, with the
 * helper fading out the copy it carries.
 *
 * Main thread only, like the players.
 */
internal class Crossfader(
    private val main: ExoPlayer,
    /** Builds the second player: the same sound path, no audio focus, no notification. */
    private val newHelper: () -> ExoPlayer,
    /** What the rules need to know about the song at a queue position of [main]. */
    private val songAt: (Int) -> CrossfadeRules.Song?,
    private val scope: CoroutineScope,
    /** True while the end of this song mustn't overlap the next (a bit-perfect route). */
    private val blocked: () -> Boolean = { false },
    /** A carried copy is now what's heard: the song's media id. */
    private val onCarrying: (String) -> Unit = {},
    /** A carry ended, or never got going. */
    private val onCarryEnded: (CarryEnd) -> Unit = {},
    /** Lines a carried copy up with the song by their sound, when both players can be measured. */
    private val soundAlignment: () -> SoundAlignment? = { null },
    /** The transition the listener shaped from the song at one queue position to the next, if there is one. */
    private val shapeFor: (Int, Int) -> app.aether.mix.Transition? = { _, _ -> null },
    /** Whether any shaped transitions exist at all (the watch keeps going for them with crossfade off). */
    private val anyShapes: () -> Boolean = { false },
    /** The incoming song's sound path (in [main]) and the outgoing one's (in the helper). */
    private val mainShaper: TransitionProcessor? = null,
    private val helperShaper: () -> TransitionProcessor? = { null },
) {
    var seconds: Int = 0
        set(value) {
            field = value
            // Crossfade turned off leaves a carry under way alone; it needs the helper.
            // With the listener's transitions about, the watch goes on even with crossfade off.
            if (value <= 0 && !anyShapes()) {
                if (!carrying) release()
            } else {
                watch()
            }
        }

    /** Why a carry ended. */
    enum class CarryReason { PAUSED, SOUGHT, ENDED, MOVED_ON, GAVE_UP, COPY_FAILED, FAILED, CANCELLED }

    /** A carry that ended: the song's [uid], whether its copy was being [heard], and where the helper was in it. */
    data class CarryEnd(val uid: String, val reason: CarryReason, val heard: Boolean, val positionMs: Long)

    private var helper: ExoPlayer? = null
    private var watcher: Job? = null
    private var phase = Phase.IDLE

    /** Set while [main] moves to the next song itself, so the move isn't taken for the listener's. */
    private var movingOn = false

    private enum class Phase { IDLE, LEVELLING, LEVEL, FADING, SHAPING, CARRY_LOADING, CARRY_LEVELLING, CARRY_FADING, CARRYING }

    /** The listener's transition being prepared or played; where it goes to in the queue; whether that song is in yet. */
    private var shaping: app.aether.mix.Transition? = null
    private var shapingTo = C.INDEX_UNSET
    private var shapedIn = false

    /**
     * A player's place in its song, read steadily: what a player reports jumps about by a couple of hundred ms between
     * its own updates on some phones, and a transition timed on those jumps lands off the beat. Each reading pulls the
     * running estimate a little; a step (a seek) starts it again.
     */
    private class SteadyClock {
        private var pos = 0.0
        private var at = 0L
        fun reset() { at = 0L }
        fun read(reported: Long, now: Long, rate: Float): Long {
            if (at == 0L) { pos = reported.toDouble(); at = now; return reported }
            val guess = pos + (now - at) * rate
            val off = reported - guess
            pos = if (kotlin.math.abs(off) > 400) reported.toDouble() else guess + off * 0.08
            at = now
            return pos.toLong()
        }
    }
    private val helperClock = SteadyClock()
    private val mainClock = SteadyClock()

    val carrying: Boolean
        get() = phase == Phase.CARRY_LOADING || phase == Phase.CARRY_LEVELLING || phase == Phase.CARRY_FADING || phase == Phase.CARRYING

    /** Whether the carried copy is what's heard now. */
    val carriedAudible: Boolean get() = phase == Phase.CARRYING

    init {
        main.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) {
                    if (carrying) endCarry(CarryReason.PAUSED) else stop()
                } else {
                    watch()
                }
            }

            // A call or another app taking the sound: the second player has no focus of its own to lose.
            // Whenever music starts, or moves to another song, the watch is sure to be going.
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) watch() }
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) { watch() }

            override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) return
                if (carrying) endCarry(CarryReason.PAUSED) else stop()
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                when {
                    movingOn -> Unit
                    // The listener skipped or sought: whatever was under way ends.
                    reason == Player.DISCONTINUITY_REASON_SEEK -> if (carrying) endCarry(CarryReason.SOUGHT) else stop()
                    // The carried song came to its end without a crossfade: [main] has moved on.
                    reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && carrying -> endCarry(CarryReason.ENDED)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (carrying) endCarry(CarryReason.FAILED) else stop()
            }
        })
    }

    /** The second player, while one exists (the engine keeps its equaliser in step). */
    val helperPlayer: ExoPlayer? get() = helper

    /** Look, while music plays, for the moment to start. */
    private fun watch() {
        if (watcher?.isActive != true) mixLog("watch: seconds $seconds, shapes ${anyShapes()}")
        if ((seconds <= 0 && !carrying && !anyShapes()) || watcher?.isActive == true) return
        watcher = scope.launch {
            while (isActive && (seconds > 0 || carrying || anyShapes())) {
                tick()
                delay(if (phase == Phase.IDLE || phase == Phase.LEVEL || phase == Phase.CARRYING) TICK_MS else FAST_TICK_MS)
            }
        }
    }

    private var fadeStartedAt = 0L
    private var fadeLengthMs = 0L
    private var nextStartedAt = 0L
    private var levellingIndex = C.INDEX_UNSET

    private fun tick() {
        if (!main.playWhenReady) return
        if (phase == Phase.IDLE && glideFrom != 1f) glideTick()
        when (phase) {
            Phase.IDLE -> {
                // The listener's own transition: prepared a little before it begins, wherever in the song that is.
                val index = main.currentMediaItemIndex
                val next = main.nextMediaItemIndex
                val shaped = if (index != C.INDEX_UNSET && next != C.INDEX_UNSET && next != index && !blocked()) shapeFor(index, next) else null
                if (System.currentTimeMillis() % 5000 < 260) mixLog("idle: index $index next $next at ${main.currentPosition} shaped ${shaped?.outStartMs}")
                if (shaped != null) {
                    val at = main.currentPosition
                    if (at >= shaped.outStartMs - SHAPED_PREPARE_MS && at < shaped.outStartMs) {
                        mixLog("prepare ${shaped.style} at ${at}ms, out ${shaped.outStartMs}, in ${shaped.inStartMs}, length ${shaped.lengthMs}, speed ${shaped.speed}")
                        shaping = shaped
                        shapingTo = next
                        startLevelling()
                    }
                    return
                }
                if (seconds <= 0) return
                val remaining = remainingMs() ?: return
                val overlap = seconds * 1_000L
                if (remaining > overlap + PREPARE_AHEAD_MS || remaining < MIN_FADE_MS) return
                if (!applies()) return
                startLevelling()
            }
            Phase.LEVELLING, Phase.LEVEL -> {
                val h = helper ?: return stop()
                if (blocked() || h.playerError != null) return stop()
                // The listener's transition has its own moment: the song's length (unknown just after a seek) isn't needed.
                val remaining = remainingMs() ?: if (shaping != null) Long.MAX_VALUE else return stop()
                if (main.currentMediaItemIndex != levellingIndex) return stop()
                // Waiting ahead of [main], paused: it starts the moment [main] gets there.
                if (waitingAt >= 0) {
                    val position = main.currentPosition
                    if (position < waitingAt - START_EARLY_MS) return
                    when {
                        h.playbackState == Player.STATE_READY && position - waitingAt <= MISSED_MS -> { h.playWhenReady = true; waitingAt = -1 }
                        // [main] got there first: a jump inside what's loaded, or from further ahead.
                        h.bufferedPosition >= position + 1_500 -> { waitingAt = position + 300; h.seekTo(waitingAt) }
                        else -> { waitingAt = position + SHAPED_LEAD_MS; h.seekTo(waitingAt) }
                    }
                    return
                }
                if (h.isPlaying) {
                    val drift = h.currentPosition - main.currentPosition
                    // Level enough: the swap of the same sound is unheard within these few ms (a bit more room for the
                    // listener's transitions, which must be level in time).
                    if (abs(drift) <= (if (shaping != null) SHAPED_LEVEL_MS else CrossfadeRules.IN_STEP_MS)) {
                        if (h.playbackParameters.speed != 1f) h.playbackParameters = PlaybackParameters.DEFAULT
                        phase = Phase.LEVEL
                    } else {
                        // Silent while it catches up: for the listener's transitions, as fast as it takes to be level in time.
                        val speed = if (shaping != null) (1f - drift / 400f).coerceIn(0.5f, 2f) else CrossfadeRules.catchUpSpeed(drift)
                        h.playbackParameters = PlaybackParameters(speed)
                        phase = Phase.LEVELLING
                    }
                }
                val shaped = shaping
                if (shaped != null && System.currentTimeMillis() % 1000 < 40) mixLog("levelling: $phase helper ${h.playbackState}/${h.isPlaying} at ${h.currentPosition}, main at ${main.currentPosition}")
                when {
                    // On time when level; and never let it go by: a little off beats not mixing at all.
                    shaped != null -> {
                        val at = main.currentPosition
                        val drift = if (h.isPlaying) abs(h.currentPosition - at) else Long.MAX_VALUE
                        // Early only once truly level (the helper at its own speed: nothing changes in it once heard).
                        val swap = (phase == Phase.LEVEL && h.playbackParameters.speed == 1f && at >= shaped.outStartMs - EARLY_SWAP_MS) ||
                            (at >= shaped.outStartMs && drift <= CLOSE_ENOUGH_MS) || at >= shaped.outStartMs + GIVE_UP_LEVEL_MS
                        if (swap) beginShaped(shaped)
                    }
                    phase == Phase.LEVEL && remaining <= seconds * 1_000L -> beginFade(remaining)
                    // Couldn't get level in time: the songs just follow each other.
                    remaining < MIN_FADE_MS -> stop()
                }
            }
            Phase.FADING -> {
                val h = helper ?: return stop()
                val now = SystemClock.elapsedRealtime()
                // The old song fades out from the moment of the swap (and is silent once it ends)â€¦
                val p = ((now - fadeStartedAt).toFloat() / fadeLengthMs).coerceIn(0f, 1f)
                h.volume = if (h.playbackState == Player.STATE_ENDED) 0f else CrossfadeRules.fadeOut(p)
                // â€¦the new one fades in from when it really starts playing, not from the move.
                if (nextStartedAt == 0L && main.isPlaying) nextStartedAt = now
                val q = if (nextStartedAt == 0L) 0f else ((now - nextStartedAt).toFloat() / fadeLengthMs).coerceIn(0f, 1f)
                main.volume = CrossfadeRules.fadeIn(q)
                // Done once the new song is at full volume (by then the old one has faded: p â‰¥ q),
                // or if the new one still hasn't started long after the old one ended.
                if (q >= 1f || (nextStartedAt == 0L && now - fadeStartedAt > fadeLengthMs * 2)) finish()
            }
            Phase.SHAPING -> shapingTick()
            Phase.CARRY_LOADING, Phase.CARRY_LEVELLING, Phase.CARRY_FADING, Phase.CARRYING -> carryTick()
        }
    }

    /**
     * The listener's transition begins: the outgoing song goes over to the helper (level with [main], unheard), at the
     * incoming one's tempo when the beats are matched, through its own sound path; [main] stays on it, silent, until
     * the incoming song is first heard, and only then goes to it, from its in point â€” so it starts on its own first beat.
     */
    private fun beginShaped(t: app.aether.mix.Transition) {
        val h = helper ?: return stop()
        val now = SystemClock.elapsedRealtime()
        // The same audio, level in both players, goes over to the helper (unheard) a little before the transition, which
        // begins on the song's own clock where it was planned.
        val lead = (t.outStartMs - main.currentPosition).coerceAtLeast(0)
        mixLog("swap: main at ${main.currentPosition}, helper at ${h.currentPosition}, transition in $lead ms")
        h.volume = 1f
        main.volume = 0f
        // Heard now: at the song's own speed (it may have been catching up).
        h.playbackParameters = PlaybackParameters.DEFAULT
        fadeStartedAt = now + lead
        shapingStarted = false
        placings = 0; placedAt = 0L; placeLag = FIRST_LAG_MS
        helperClock.reset(); mainClock.reset()
        shapedIn = false
        // [main] goes to the incoming song now, silent, timed to reach its in point as it's first heard: by then it has loaded.
        val heardInMs = heardMsOf(t)
        stopGlide()
        movingOn = true
        try {
            if (shapingTo in 0 until main.mediaItemCount) main.seekTo(shapingTo, (t.inStartMs - heardInMs - lead - PRELOAD_LEAD_MS).coerceAtLeast(0)) else main.seekToNextMediaItem()
        } finally {
            movingOn = false
        }
        phase = Phase.SHAPING
        shapingTick()
    }

    private fun shapingTick() {
        val t = shaping ?: return stop()
        val h = helper ?: return stop()
        val now = SystemClock.elapsedRealtime()
        // The transition itself begins: the outgoing song's sound path and, beats matched, its tempo.
        // On the song's own clock: when the helper gets to the out point (the wall clock's estimate only if it doesn't).
        val hAt = if (h.isPlaying) helperClock.read(h.currentPosition, now, if (shapingStarted) (helperShaper()?.speed ?: t.speed) else 1f) else h.currentPosition
        val mAt = if (main.isPlaying && main.playbackState == Player.STATE_READY) mainClock.read(main.currentPosition, now, mainShaper?.speed ?: 1f) else main.currentPosition
        // Until it begins, when it begins is kept to the helper's steady clock (so the incoming song is timed to it).
        if (!shapingStarted && h.isPlaying) fadeStartedAt = now + (t.outStartMs - hAt)
        val there = hAt >= t.outStartMs - 10
        if (!shapingStarted && (there || now >= fadeStartedAt + 500)) {
            // Reached late (it couldn't be level in time): the whole transition from now, rather than half of it at once.
            if (there) fadeStartedAt = now - (hAt - t.outStartMs).coerceAtLeast(0).let { if (it > LATE_START_MS) 0 else it }
            shapingStarted = true
            // Beats matched: the outgoing song stretched in its own sound path (no speed change, nothing flushed).
            // Automix DJ ramps it to the meeting tempo over the first bar (its speed automation); otherwise all at once.
            helperShaper()?.speed = if (t.automix) app.aether.mix.AutomixController.outSpeed(t, now - fadeStartedAt) else t.speed
            helperShaper()?.active = TransitionProcessor.Active(t, fadeStartedAt)
            mixLog("begin: helper at ${h.currentPosition} (out ${t.outStartMs})")
            Log.d("AutomixDJ", (if (t.automix) "begin" else "begin (own ${t.style})") + ": outgoing at ${h.currentPosition} ms (planned ${t.outStartMs}), ${t.lengthMs} ms, speed ${t.speed}")
        }
        // Before it's heard, while it's still silent: the incoming song brought to its in point for that moment. One step
        // gets it close (a step takes a moment to sound again: that delay is measured and allowed for); then its own
        // tempo, through its sound path, closes the rest smoothly (never a step at the moment it's heard). An in point
        // near the song's start: the step is taken once there's room for it before the in point.
        val heardIn = heardMsOf(t)
        val heardTime = fadeStartedAt + heardIn
        val rem = heardTime - now
        if (!shapedIn && main.isPlaying && rem in 0..PREPLACE_MS) {
            val at = mAt
            val ready = main.playbackState == Player.STATE_READY
            val off = t.inStartMs - rem - at   // ahead < 0, behind > 0
            if (ready && now - placedAt > 300 && (placings == 0 && abs(off) > IN_POINT_MS || placings < 3 && abs(off) > FAR_OFF_MS && rem > 900)) {
                if (placedAt > 0) placeLag = (placeLag + off).coerceIn(0, 600)
                val to = t.inStartMs - rem + placeLag
                if (to >= 0) {
                    movingOn = true
                    try { main.seekTo(to.coerceAtLeast(0)) } finally { movingOn = false }
                    mainClock.reset()
                    placings++; placedAt = now
                    mainShaper?.speed = 1f
                    mixLog("incoming placed before it's heard: $at -> ${to.coerceAtLeast(0)} (off $off, allowing $placeLag ms)")
                }
            } else if (ready && placings > 0 && now - placedAt > 300) {
                // What's already on its way out plays at the tempo set before; the rest of the way, the tempo that lands it.
                val cur = mainShaper?.speed ?: 1f
                val left = rem - SINK_MS
                val s = if (left < 60) cur else ((t.inStartMs - at - cur * SINK_MS) / left.toFloat()).coerceIn(0.75f, 1.33f)
                if (abs(s - cur) > 0.01f) mainShaper?.speed = s
                if (System.currentTimeMillis() % 300 < 40) mixLog("incoming nearing: at $at off $off rem $rem tempo %.2f".format(s))
            }
        }
        if (!shapingStarted) return
        if (t.automix) helperShaper()?.let { sh -> val v = app.aether.mix.AutomixController.outSpeed(t, now - fadeStartedAt); if (sh.speed != v) sh.speed = v }
        val p = if (t.lengthMs <= 0) 1f else (now - fadeStartedAt).toFloat() / t.lengthMs
        // The incoming song, from its in point, the moment it's first heard.
        if (System.currentTimeMillis() % 500 < 40) mixLog("shaping p=%.2f helper %s/%s vol %.2f at %d Â· main idx %d %s/%s vol %.2f at %d".format(p, h.playbackState, h.isPlaying, h.volume, h.currentPosition, main.currentMediaItemIndex, main.playbackState, main.isPlaying, main.volume, main.currentPosition))
        if (!shapedIn && now - fadeStartedAt >= heardIn) {
            shapedIn = true
            heardAt = now
            inPlace = false
            mainShaper?.active = TransitionProcessor.Active(t, fadeStartedAt)
            // The incoming song at the tempo set for it through the transition (it glides back to its own after).
            mainShaper?.speed = t.inSpeed
            if (t.automix) Log.d("AutomixDJ", "incoming heard at p=%.2f: at %d ms (cue %d)".format(p, mAt, t.inStartMs))
            mixLog("incoming in at p=%.2f (heard from %.2f): it was at %d, in point %d, state %d".format(p, t.heardFrom, mAt, t.inStartMs, main.playbackState))
            main.volume = 1f
        }
        // Where the incoming song should be now (its in point as it was first heard): a step inside what's loaded puts it
        // there when it isn't (it loaded late, or started early), so its beats and its drop land where they were planned.
        if (shapedIn && !inPlace && main.playbackState == Player.STATE_READY && now - heardAt >= SETTLE_AFTER_HEARD_MS) {
            val want = t.inStartMs + ((now - heardAt) * t.inSpeed).toLong()
            val at = mAt
            val off = want - at
            if (abs(off) <= IN_POINT_MS) { inPlace = true; mainShaper?.speed = t.inSpeed }
            else if (abs(off) <= FAR_OFF_MS) {
                // A little ahead or behind: a touch slower or faster for a moment (its pitch kept), unheard as a change.
                mainShaper?.speed = t.inSpeed * (1f + (off / 2_000f).coerceIn(-0.1f, 0.1f))
            } else if (want in at - 30_000..main.bufferedPosition - 200) {
                movingOn = true
                try { main.seekTo(want + SEEK_SETTLE_MS) } finally { movingOn = false }
                mainClock.reset()
                mixLog("incoming put in place: $at -> ${want + SEEK_SETTLE_MS}")
                inPlace = true
                mainShaper?.speed = t.inSpeed
            }
        }
        // Over: the helper stops, both sound paths go back to passing the sound through.
        if (p >= 1f || h.playbackState == Player.STATE_ENDED && shapedIn) {
            if (!shapedIn) shapedIn = true
            val bent = t.inSpeed
            if (bent == 1f) mainShaper?.speed = 1f
            finish()
            if (bent != 1f) startGlide(bent)
        }
    }

    /** The transitions' development log (scheduled moment against the players' own): MixDebug. */
    private fun mixLog(text: String) { if (MixDebug) Log.w(MIX, text) }

    /** The moment the incoming song is first heard, in ms into the transition: beats matched, on a beat of the mix. */
    private fun heardMsOf(t: app.aether.mix.Transition): Long {
        val raw = (t.heardFrom * t.lengthMs).toLong()
        val beat = if (t.beatMs > 0f) t.beatMs / t.inSpeed else 0f
        return if (t.synced && beat > 0f) (kotlin.math.round(raw / beat) * beat).toLong().coerceAtLeast(0) else raw
    }

    // --- After a transition that brought the incoming song in at another tempo: its glide back to its own. ---
    private var glideFrom = 1f
    private var glideStartedAt = 0L

    private fun startGlide(from: Float) {
        glideFrom = from
        glideStartedAt = SystemClock.elapsedRealtime()
        mixLog("glide back to its own tempo from $from")
    }

    /** One step of the glide: from the transition's tempo to the song's own, over [GLIDE_MS], in small steps. */
    private fun glideTick() {
        val q = ((SystemClock.elapsedRealtime() - glideStartedAt).toFloat() / GLIDE_MS).coerceIn(0f, 1f)
        val speed = glideFrom + (1f - glideFrom) * q
        if (q >= 1f) { glideFrom = 1f; mainShaper?.speed = 1f; mixLog("glide over"); return }
        mainShaper?.speed = speed
    }

    private fun stopGlide() {
        if (glideFrom == 1f) return
        glideFrom = 1f
        mainShaper?.speed = 1f
    }

    private fun remainingMs(): Long? {
        val duration = main.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return null
        return duration - main.currentPosition
    }

    private fun applies(): Boolean {
        if (blocked()) return false
        val index = main.currentMediaItemIndex
        val next = main.nextMediaItemIndex
        if (index == C.INDEX_UNSET || next == C.INDEX_UNSET || next == index) return false
        val current = songAt(index) ?: return false
        return CrossfadeRules.applies(seconds, current, songAt(next), repeatOne = main.repeatMode == Player.REPEAT_MODE_ONE)
    }

    private fun startLevelling() {
        val item = main.currentMediaItem ?: return
        val h = helper ?: newHelper().also { helper = it }
        levellingIndex = main.currentMediaItemIndex
        h.volume = 0f
        h.playbackParameters = PlaybackParameters.DEFAULT
        if (shaping != null) {
            // Loaded a little ahead of [main] and held there, so it starts level instead of catching up for seconds.
            waitingAt = main.currentPosition + SHAPED_LEAD_MS
            h.playWhenReady = false
            h.setMediaItem(item, waitingAt)
            h.prepare()
        } else {
            waitingAt = -1
            // A little ahead of [main], to allow for its start; levelling takes care of the rest.
            h.setMediaItem(item, main.currentPosition + LEAD_MS)
            h.prepare()
            h.playWhenReady = true
        }
        phase = Phase.LEVELLING
    }

    /** Whether the transition has begun, the swap to the helper having come a little before. */
    private var shapingStarted = false

    /** When the incoming song was first heard, and whether it has been put where it should be since. */
    private var heardAt = 0L
    /** The incoming song put on its place before being heard: how many times, when last, and how late a step comes out. */
    private var placings = 0
    private var placedAt = 0L
    private var placeLag = 0L
    private var inPlace = true

    /** Where the helper waits, paused, for [main] to get to (-1: it isn't waiting). */
    private var waitingAt = -1L

    private fun beginFade(remaining: Long) {
        val h = helper ?: return stop()
        // The same audio, level in both players: swap it to the helper, unheard.
        h.volume = 1f
        main.volume = 0f
        fadeLengthMs = remaining.coerceAtLeast(MIN_FADE_MS)
        fadeStartedAt = SystemClock.elapsedRealtime()
        nextStartedAt = 0L
        phase = Phase.FADING
        movingOn = true
        try {
            main.seekToNextMediaItem()
        } finally {
            movingOn = false
        }
    }

    private fun finish() {
        if (phase != Phase.IDLE) mixLog("finish from $phase")
        if (shaping?.automix == true) Log.d("AutomixDJ", "end from $phase: incoming at ${main.currentPosition} ms")
        helper?.let {
            it.playWhenReady = false
            it.stop()
            it.clearMediaItems()
            if (it.playbackParameters.speed != 1f) it.playbackParameters = PlaybackParameters.DEFAULT
        }
        helperShaper()?.clear()
        helperShaper()?.speed = 1f
        mainShaper?.clear()
        shaping = null
        shapingTo = C.INDEX_UNSET
        phase = Phase.IDLE
        main.volume = 1f
    }

    /** End anything under way: the helper falls silent, [main] plays at full volume. */
    fun stop() {
        stopGlide()
        if (phase != Phase.IDLE) mixLog("stopped in $phase")
        if (carrying) return endCarry(CarryReason.CANCELLED)
        if (phase != Phase.IDLE || shaping != null) finish()
        main.volume = 1f
    }

    /** The shaped transitions changed: whatever's being prepared is looked at again. */
    fun shapesChanged() {
        if (phase == Phase.LEVELLING || phase == Phase.LEVEL) { if (shaping != null) stop() }
        watch()
    }

    fun release() {
        stop()
        watcher?.cancel()
        watcher = null
        helper?.release()
        helper = null
    }

    // --- Carrying a song over to a better copy ---------------------------------------------------------

    private var carryUid: String? = null
    private var carryIndex = C.INDEX_UNSET
    private var carryTargetMs = 0L
    private var carryTries = 0
    private var carryPhaseStartedAt = 0L

    /** Since when [main] has been past the copy's start without the copy able to join it (0: it isn't). */
    private var carryLateSince = 0L

    /** Where the copy's sound is, relative to [main]'s: at [main]'s position p the copy is at p + this. */
    private var carryOffsetMs = 0L
    private var alignment: SoundAlignment? = null
    private var alignListening: AutoCloseable? = null
    private var alignTries = 0
    private var alignSettled = true
    private var nextAlignAt = 0L

    /**
     * Start carrying the song [main] is playing over to [copy]: another copy of the same recording. False
     * when it can't start now (nothing else may be under way, the song must be playing, and enough of it
     * must be left); the engine then waits for a pause or a seek.
     *
     * Race-free: the copy loads [CARRY_AHEAD_MS] ahead of the song and waits there, paused and silent. It
     * joins only once it's ready where the song is; if the song gets there first, the copy keeps loading
     * and jumps forward inside what it has already loaded, rather than starting over.
     */
    fun carry(uid: String, copy: MediaSource): Boolean {
        if (phase != Phase.IDLE || !main.playWhenReady || blocked()) return false
        if (main.currentMediaItem?.mediaId != uid) return false
        val remaining = remainingMs() ?: return false
        if (remaining < CARRY_MIN_REMAINING_MS) return false
        val h = helper ?: newHelper().also { helper = it }
        carryUid = uid
        carryIndex = main.currentMediaItemIndex
        carryTries = 0
        carryLateSince = 0L
        carryTargetMs = main.currentPosition + CARRY_AHEAD_MS
        carryOffsetMs = 0L
        alignment = soundAlignment()
        alignListening = alignment?.listen()
        alignTries = 0
        alignSettled = alignment == null
        h.volume = 0f
        h.playbackParameters = PlaybackParameters.DEFAULT
        // Loaded ahead and held there: it starts only once [main] gets to that point.
        h.playWhenReady = false
        h.setMediaSource(copy, carryTargetMs)
        h.prepare()
        phase = Phase.CARRY_LOADING
        carryPhaseStartedAt = SystemClock.elapsedRealtime()
        watch()
        return true
    }

    private fun carryTick() {
        val h = helper ?: return endCarry(CarryReason.GAVE_UP)
        if (main.currentMediaItemIndex != carryIndex) return endCarry(CarryReason.MOVED_ON)
        // The copy itself wouldn't play: that's the copy's doing, not the moment's.
        if (h.playerError != null) return endCarry(CarryReason.COPY_FAILED)
        val now = SystemClock.elapsedRealtime()
        // Too near the end to finish getting there: the song plays out as it is (and crossfades as usual).
        if (phase == Phase.CARRY_LOADING || phase == Phase.CARRY_LEVELLING) {
            val remaining = remainingMs()
            if (remaining == null || remaining < maxOf(CARRY_END_MS, seconds * 1_000L + PREPARE_AHEAD_MS)) return endCarry(CarryReason.GAVE_UP)
        }
        when (phase) {
            Phase.CARRY_LOADING -> {
                val position = main.currentPosition
                if (position < carryTargetMs - CARRY_START_EARLY_MS) return // still ahead of the song
                when {
                    // Ready where the song is, or just behind it: off it goes, silent, to be brought level.
                    h.playbackState == Player.STATE_READY && position - h.currentPosition <= CARRY_MISSED_MS -> {
                        h.playWhenReady = true
                        phase = Phase.CARRY_LEVELLING
                        carryPhaseStartedAt = now
                        carryLateSince = 0L
                    }
                    // The song got past the copy's start first, but what the copy has loaded reaches
                    // beyond the song: it jumps there, inside what it has, and waits again.
                    h.bufferedPosition >= position + CARRY_JUMP_LEAD_MS + CARRY_READY_MS -> {
                        carryTargetMs = position + CARRY_JUMP_LEAD_MS
                        h.seekTo(carryTargetMs)
                        carryLateSince = 0L
                    }
                    // Still loading: it's given time to catch up before trying from further ahead.
                    else -> {
                        if (carryLateSince == 0L) carryLateSince = now
                        if (now - carryLateSince > CARRY_LATE_MS) retarget(h)
                    }
                }
            }
            Phase.CARRY_LEVELLING -> {
                if (h.isPlaying) {
                    if (!alignSettled) align(now)
                    val drift = h.currentPosition - main.currentPosition - carryOffsetMs
                    if (alignSettled && abs(drift) <= CrossfadeRules.IN_STEP_MS) {
                        h.playbackParameters = PlaybackParameters.DEFAULT
                        phase = Phase.CARRY_FADING
                        fadeStartedAt = now
                        return
                    }
                    // Still silent: the helper may play a little slower or faster to get level.
                    h.playbackParameters = PlaybackParameters(CrossfadeRules.catchUpSpeed(drift))
                }
                if (now - carryPhaseStartedAt > CARRY_LEVEL_TIMEOUT_MS) endCarry(CarryReason.GAVE_UP)
            }
            Phase.CARRY_FADING -> {
                // Two copies of one recording, lined up by their sound: a short equal-power crossfade.
                val p = ((now - fadeStartedAt).toFloat() / CARRY_FADE_MS).coerceIn(0f, 1f)
                main.volume = CrossfadeRules.fadeOut(p)
                h.volume = CrossfadeRules.fadeIn(p)
                if (p >= 1f) {
                    phase = Phase.CARRYING
                    carryUid?.let(onCarrying)
                }
            }
            Phase.CARRYING -> {
                // The copy ended first (they can differ by a second or two): [main] plays the rest.
                if (h.playbackState == Player.STATE_ENDED) main.volume = 1f
                // [main] follows the helper, silently, so the position everyone sees is what's heard.
                val drift = main.currentPosition - (h.currentPosition - carryOffsetMs)
                val speed = if (abs(drift) > CrossfadeRules.IN_STEP_MS * 2) CrossfadeRules.catchUpSpeed(drift) else 1f
                if (main.playbackParameters.speed != speed) main.playbackParameters = PlaybackParameters(speed)
                // Crossfade into the next song as usual, the helper fading out the copy it carries.
                val remaining = remainingMs()
                if (seconds > 0 && remaining != null && remaining <= seconds * 1_000L && applies()) {
                    val ended = CarryEnd(carryUid.orEmpty(), CarryReason.ENDED, heard = true, positionMs = h.currentPosition)
                    carryUid = null
                    main.playbackParameters = PlaybackParameters.DEFAULT
                    beginFade(remaining)
                    onCarryEnded(ended)
                }
            }
            else -> Unit
        }
    }

    /**
     * Where the copy's sound is, once it has played long enough to tell. With nothing clear to go by
     * after a few looks, equal positions it is, as copies of one recording usually are.
     */
    private fun align(now: Long) {
        val a = alignment ?: return settleAlignment(0L)
        if (main.currentPosition - carryTargetMs < SoundAlignment.NEEDS_MS || now < nextAlignAt) return
        when (val r = a.measure(main.currentPosition)) {
            is SoundAlignment.Result.Offset -> settleAlignment(r.ms)
            SoundAlignment.Result.NotYet, SoundAlignment.Result.Unsure ->
                if (++alignTries >= ALIGN_MAX_TRIES) settleAlignment(0L) else nextAlignAt = now + ALIGN_RETRY_MS
        }
    }

    private fun settleAlignment(offsetMs: Long) {
        carryOffsetMs = offsetMs
        alignSettled = true
        alignListening?.close()
        alignListening = null
        if (offsetMs != 0L) Log.d(TAG, "the copy's sound is $offsetMs ms from the song's")
    }

    /** The copy couldn't catch up with the song where it was: it starts again from further ahead. */
    private fun retarget(h: ExoPlayer) {
        carryTries++
        val remaining = remainingMs()
        if (carryTries > CARRY_MAX_TRIES || remaining == null || remaining < CARRY_MIN_REMAINING_MS) return endCarry(CarryReason.GAVE_UP)
        carryTargetMs = main.currentPosition + CARRY_AHEAD_MS * 2
        carryLateSince = 0L
        h.seekTo(carryTargetMs)
    }

    private fun endCarry(reason: CarryReason) {
        val uid = carryUid
        val heard = phase == Phase.CARRYING || phase == Phase.CARRY_FADING
        val position = helper?.currentPosition ?: 0L
        carryUid = null
        alignListening?.close()
        alignListening = null
        alignment = null
        finish()
        if (main.playbackParameters.speed != 1f) main.playbackParameters = PlaybackParameters.DEFAULT
        // With crossfade off, the second player was only for this.
        if (seconds <= 0) {
            helper?.release()
            helper = null
        }
        uid?.let { onCarryEnded(CarryEnd(it, reason, heard, position)) }
    }

    private companion object {
        const val TICK_MS = 250L
        const val FAST_TICK_MS = 30L

        /** The helper starts levelling this long before the overlap. */
        const val PREPARE_AHEAD_MS = 4_000L
        const val LEAD_MS = 150L

        /** A listener's transition is prepared this long before it begins (it has to be level by then). */
        const val SHAPED_PREPARE_MS = 12_000L
        /** How far ahead of [main] the helper waits, loaded, to start level. */
        const val SHAPED_LEAD_MS = 4_000L
        const val START_EARLY_MS = 40L
        const val MISSED_MS = 300L
        /** Close enough to begin on time though not quite level. */
        const val CLOSE_ENOUGH_MS = 60L
        /** Past its start this long and still not level: it begins anyway. */
        const val GIVE_UP_LEVEL_MS = 1_500L
        /** How far from its in point the incoming song may be when it's first heard. */
        const val IN_POINT_MS = 40L
        /** How long before it's heard the incoming song is put on its place (silent still). */
        const val PREPLACE_MS = 2_500L
        /** How late a step inside what's loaded usually comes out (measured on the phone); each one measures it again. */
        const val FIRST_LAG_MS = 230L
        /** How level the helper must be with [main] to take a listener's transition over. */
        const val SHAPED_LEVEL_MS = 40L
        /** Further off than this, the incoming song takes a step; nearer, its tempo closes the difference. */
        const val FAR_OFF_MS = 600L
        /** Its first moments heard: what it reports then still carries the tempo it had while silent. */
        const val SETTLE_AFTER_HEARD_MS = 400L
        /** A transition begun later than this (the player couldn't be ready) starts from its beginning, late. */
        const val LATE_START_MS = 300L
        /** About how much sound is already on its way out of a player when its tempo changes. */
        const val SINK_MS = 150L
        /** The incoming song starts loading this much earlier than it needs to, so it's ready when it's heard. */
        const val PRELOAD_LEAD_MS = 1_000L
        /** The outgoing song goes over to the helper this long before the transition, for the incoming one to load. */
        const val EARLY_SWAP_MS = 4_000L
        /** A step inside what's loaded takes about this long to sound. */
        const val SEEK_SETTLE_MS = 40L
        const val MIN_FADE_MS = 1_000L

        /** How far ahead of the song the copy loads and waits. */
        const val CARRY_AHEAD_MS = 6_000L

        /** Times it may start again from further ahead, when it can't catch up where it is. */
        const val CARRY_MAX_TRIES = 2

        /** How long the copy has to catch up, loading, once the song is past its start. */
        const val CARRY_LATE_MS = 12_000L

        /** A jump inside what's loaded lands this far ahead of the songâ€¦ */
        const val CARRY_JUMP_LEAD_MS = 300L

        /** â€¦and needs this much loaded beyond it to be ready at once (the player's own threshold, and some). */
        const val CARRY_READY_MS = 3_000L

        /** Not worth starting for a song's last secondsâ€¦ */
        const val CARRY_MIN_REMAINING_MS = 15_000L

        /** â€¦nor finishing getting there. */
        const val CARRY_END_MS = 8_000L
        const val CARRY_START_EARLY_MS = 40L
        const val CARRY_MISSED_MS = 400L

        /** Levelling, with time to measure where the copy's sound is. */
        const val CARRY_LEVEL_TIMEOUT_MS = 12_000L
        const val CARRY_FADE_MS = 400L
        const val ALIGN_MAX_TRIES = 4
        const val ALIGN_RETRY_MS = 300L
        const val TAG = "AetherCrossfade"
        const val MIX = "ShinyMix"
        /** The transitions' development log, in logcat under ShinyMix. */
        const val MixDebug = false
        /** How long the incoming song takes to glide back to its own tempo after a transition that changed it. */
        const val GLIDE_MS = 8_000L
    }
}
