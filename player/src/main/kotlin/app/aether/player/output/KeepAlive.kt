package app.aether.player.output

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.PowerManager

/**
 * While USB exclusiva sends the music itself, Android doesn't see Shiny playing anything: with the screen locked,
 * a phone's power saving freezes apps it takes for idle, and the DAC is left without sound.
 * So while it plays, Shiny keeps a silent track of Android's own going (nothing is heard: it's all zeros) and holds the processor awake.
 */
internal class KeepAlive(context: Context) {
    private val app = context.applicationContext
    private var track: AudioTrack? = null
    private var lock: PowerManager.WakeLock? = null

    @Synchronized
    fun on() {
        if (track == null) track = runCatching { silent() }.onFailure { OutputStatus.log("Pista silenciosa no disponible: ${it.message}") }.getOrNull()
        runCatching { track?.play() }
        OutputStatus.log("Pista de compañía: ${when (track?.playState) { AudioTrack.PLAYSTATE_PLAYING -> "sonando"; null -> "no hay"; else -> "detenida" }}")
        if (lock == null) {
            lock = app.getSystemService(PowerManager::class.java)?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Shiny:UsbExclusiva")?.apply { setReferenceCounted(false) }
        }
        runCatching { lock?.acquire(6 * 60 * 60 * 1000L) }
    }

    @Synchronized
    fun off() {
        runCatching { track?.pause() }
        runCatching { if (lock?.isHeld == true) lock?.release() }
    }

    @Synchronized
    fun close() {
        off()
        runCatching { track?.release() }
        track = null
    }

    /** A tenth of a second of silence, looped for ever. */
    private fun silent(): AudioTrack {
        val rate = 48_000
        val frames = rate / 10
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(frames * 2)
            .build()
        t.write(ShortArray(frames), 0, frames)
        t.setLoopPoints(0, frames, -1)
        // Not at volume 0: Android marks a track at 0 as muted, and a phone's power saving takes a muted track for
        // nothing playing. Its samples are all zeros, so nothing is heard at any volume.
        // And to the phone's own speaker: the DAC is Shiny's alone, so a track sent there would never start.
        app.getSystemService(android.media.AudioManager::class.java)
            ?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            ?.let { t.setPreferredDevice(it) }
        return t
    }
}
