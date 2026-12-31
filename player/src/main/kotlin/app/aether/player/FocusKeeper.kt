package app.aether.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import app.aether.core.model.FocusRules
import app.aether.core.model.ShortInterruption

/**
 * Shiny's own share of the sound, in place of Media3's, so each way of sharing is the listener's to choose: whether a
 * notification lowers the music, pauses it or is let pass; whether the music comes back after a call; whether another
 * app's music pauses it. Android lowers the music itself where it's let to (Lower).
 */
internal class FocusKeeper(
    context: Context,
    private val player: Player,
    private val rules: () -> FocusRules,
    /** The output in use is set to «Sin atenuación»: nothing short touches the music. */
    private val noDucking: () -> Boolean,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var request: AudioFocusRequest? = null
    private var held = false
    /** Paused by an interruption, not by the listener: to come back when it's over. */
    private var pausedForInterruption = false
    /** A pause or play Shiny made itself, not to be taken for the listener's. */
    private var selfChange = false

    private val listener = AudioManager.OnAudioFocusChangeListener { change -> main.post { onChange(change) } }

    private val watcher = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (selfChange) return
            if (playWhenReady) {
                pausedForInterruption = false
                ask()
            } else if (!pausedForInterruption) {
                // The listener paused: the sound is given back to others.
                give()
            }
        }
    }

    fun start() {
        player.addListener(watcher)
        if (player.playWhenReady) ask()
    }

    fun stop() {
        player.removeListener(watcher)
        give()
    }

    /** The rules changed: the request is made again with them, if one is held. */
    fun reconsider() {
        if (!held) return
        give()
        ask()
    }

    private fun build(): AudioFocusRequest {
        // Lower: Android lowers the music itself. Pause or let pass: Shiny hears of it and decides.
        val androidLowers = !noDucking() && rules().short == ShortInterruption.Lower
        return AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setWillPauseWhenDucked(!androidLowers)
            .setAcceptsDelayedFocusGain(true)
            .setOnAudioFocusChangeListener(listener, main)
            .build()
    }

    private fun ask() {
        val am = audio ?: return
        if (held) return
        val r = build()
        request = r
        when (am.requestAudioFocus(r)) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> held = true
            // During a call: it plays once the call is over.
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> { held = true; pausedForInterruption = true; quietly { player.pause() } }
            else -> quietly { player.pause() }
        }
    }

    private fun give() {
        val r = request ?: return
        audio?.abandonAudioFocusRequest(r)
        request = null
        held = false
        pausedForInterruption = false
    }

    private fun onChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (pausedForInterruption && rules().resume) quietly { player.play() }
                pausedForInterruption = false
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                // Another app's music: paused (and the sound given up), or both keep sounding.
                if (rules().pauseOnTakeover) {
                    quietly { player.pause() }
                    give()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // A call, a voice assistant: always a pause.
                if (player.playWhenReady) { pausedForInterruption = true; quietly { player.pause() } }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Heard only where Android doesn't lower it itself.
                if (!noDucking() && rules().short == ShortInterruption.Pause && player.playWhenReady) {
                    pausedForInterruption = true
                    quietly { player.pause() }
                }
            }
        }
    }

    private inline fun quietly(block: () -> Unit) {
        selfChange = true
        try { block() } finally { selfChange = false }
    }
}
