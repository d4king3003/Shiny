package app.aether.player

import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.aether.core.model.EqProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import app.aether.core.model.HeardFormat
import app.aether.core.model.MediaId
import app.aether.core.model.Outcome
import app.aether.core.model.PlayRecorder
import app.aether.core.model.QueueStore
import app.aether.core.model.RepeatMode
import app.aether.core.model.SavedQueue
import app.aether.core.model.SourceError
import app.aether.core.model.Stream
import app.aether.core.model.StreamPurpose
import app.aether.core.model.Track
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import android.os.Build
import android.os.Bundle

/** What the service needs from the app: streams, a place for the queue, a record of plays. */
interface PlaybackEnvironment {
    /**
     * The audio for [id]. Listening, with the whole [track] in hand, an exact copy from one of the
     * listener's own sources may be chosen; read again without it, the same choice. Keeping is the
     * song's own source.
     */
    suspend fun stream(id: MediaId, purpose: StreamPurpose = StreamPurpose.LISTEN, track: Track? = null): Outcome<Stream>
    fun invalidate(id: MediaId)

    /** Where a kept song's file is on the phone (the listener's Music folder), when it's been kept there. */
    fun keptFile(id: MediaId): android.net.Uri? = null

    /** The listener's own lossless file of [track] on the phone, if there's one; asked before a kept copy. */
    suspend fun phoneCopy(id: MediaId, track: Track?): Stream? = null

    /** A kept song now plays from the listener's own lossless file: its kept copy is let go (it stays liked). */
    fun keptReplaced(id: MediaId) {}

    /** A song as AETHER knows it in full (kept on the phone, say), to mend a saved queue that lost its details. */
    fun knownTrack(id: MediaId): Track? = null
    val queueStore: QueueStore
    val recorder: PlayRecorder
    val http: OkHttpClient

    /** What the music should go through; null when nothing should touch it. */
    val equaliser: StateFlow<EqProfile?>
    /** Extra loudness and bass, for a phone that sounds too soft. */
    val soundBoost: StateFlow<app.aether.core.model.SoundBoost> get() = kotlinx.coroutines.flow.MutableStateFlow(app.aether.core.model.SoundBoost())

    /** Seconds the end of one song and the start of the next overlap; 0 is off. */
    val crossfadeSeconds: StateFlow<Int>

    /** A song's id, each time a copy of it from one of the listener's sources turns up after it began. */
    val lateCopies: Flow<MediaId> get() = emptyFlow()

    /** That copy, to carry the song over to; null once it's gone or been chosen. */
    fun lateCopy(id: MediaId): Stream? = null

    /** The song is heard from its late copy now, or from its own source again. */
    fun hearingCopy(id: MediaId, hearing: Boolean) {}

    /** The song goes over to its late copy for good: read again, it's the copy. False when there isn't one. */
    fun adoptCopy(id: MediaId): Boolean = false

    /** The late copy wouldn't play: it isn't offered again for a while. */
    fun dropLateCopy(id: MediaId) {}

    /** The transition the listener shaped from one song to the next (in a playlist with Mixear on), if there is one. */
    fun transitionBetween(from: MediaId, to: MediaId): app.aether.mix.Transition? = null

    /** Whether there are any shaped transitions at all. */
    fun anyTransitions(): Boolean = false

    /** Each time the shaped transitions change. */
    val transitionsChanged: Flow<Unit> get() = emptyFlow()

    /**
     * Automix DJ (AutomixController): every change of song planned live from the two songs' tempo and loudness. On, the
     * old engine (the fixed crossfade and the playlists' own transitions) is set aside, kept as it was for when it's off.
     */
    val djAutomix: StateFlow<Boolean> get() = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Whether these two songs follow each other in a playlist with Mixear off: Automix DJ leaves them unmixed. */
    fun unmixed(from: MediaId, to: MediaId): Boolean = false

    /** A song's measurements (tempo, beats, loudness through time), when they're known. */
    fun analysisOf(id: MediaId): app.aether.mix.SongAnalysis? = null

    /** Have these songs measured (those not measured yet). */
    fun wantAnalysis(tracks: List<Track>) {}

    /** Stereo widening, 0 (off, every sample as it came) to 1 (Ajustes → Sonido). */
    val stereoWidth: StateFlow<Float> get() = kotlinx.coroutines.flow.MutableStateFlow(0f)

    /** How the music leaves the phone: Android's path, its bit-perfect route, or Shiny's own USB driver. */
    val output: StateFlow<app.aether.core.model.OutputSettings> get() = kotlinx.coroutines.flow.MutableStateFlow(app.aether.core.model.OutputSettings())

    /** Each kind of output's own driver and switches. */
    val outputProfiles: StateFlow<Map<app.aether.core.model.OutputKind, app.aether.core.model.OutputProfile>>
        get() = kotlinx.coroutines.flow.MutableStateFlow(emptyMap())

    /** Replay Gain: every song at the same loudness, from its file's tags. */
    val replayGain: StateFlow<app.aether.core.model.ReplayGain> get() = kotlinx.coroutines.flow.MutableStateFlow(app.aether.core.model.ReplayGain())

    /** The volume at 0 pauses the music, and raised plays it on. */
    val pauseAtZero: StateFlow<Boolean> get() = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Shiny's own decoder (FFmpeg) instead of the phone's, from the next song. */
    val shinyDecoder: StateFlow<Boolean> get() = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** How the music shares the sound with calls and other apps. */
    val focus: StateFlow<app.aether.core.model.FocusRules> get() = kotlinx.coroutines.flow.MutableStateFlow(app.aether.core.model.FocusRules())
    fun sessionActivity(): PendingIntent?
}

/**
 * The engine. It owns the player, runs in the foreground while music plays, survives the screens
 * going away, and is the only place that touches ExoPlayer: screens send commands through a
 * [PlaybackConnection] and read its state.
 *
 * - Streams resolve when the player first reads an item (`aether://track/<id>`), never earlier, so
 *   an address can't expire waiting in the queue. A stream refused mid-song is resolved afresh
 *   once and picks up where it stopped.
 * - Audio leaves the decoder as float where the device takes it: nothing above 16 bits is cut,
 *   nothing is resampled here. With no tuning chosen, the equaliser passes every sample through.
 * - The queue is written on every change and restored on a cold start, paused where it was.
 * - A song counts as played after 30 s, or half of it if shorter. Nothing else is recorded.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private val scope = MainScope()
    private lateinit var env: PlaybackEnvironment
    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null
    private var saveJob: Job? = null
    /** The song last recovered, how many times in a row, and when last. */
    private var retried: Triple<String, Int, Long>? = null
    private var counted: String? = null

    /** The bit-perfect route watcher (Android 14 and later); typed loosely so older phones never load it. */
    private var bitPerfect: Any? = null
    private var route = Route(null, false)
    private val equaliser = EqualiserProcessor()

    /** Crossfade's second player hears through an equaliser of its own, kept in step with the first's. */
    private val helperEqualiser = EqualiserProcessor()
    private val widener = StereoWidener()
    private val helperWidener = StereoWidener()

    /** The real audio chain of each player; what's heard is the main one's, or the copy's while it carries the song. */
    private val mainChain = PipelineWatch { if (carried == null) AudioPipeline.publish(it) }
    private val helperChain = PipelineWatch { if (carried != null) AudioPipeline.publish(it) }

    /** Each player's loudness, measured only while a copy is being lined up with its song by its sound. */
    private val meter = AudioMeter()
    private val helperMeter = AudioMeter()
    private lateinit var audio: CacheDataSource.Factory
    private lateinit var chosen: ChosenSources
    private lateinit var crossfader: Crossfader

    /** A copy found mid-song that couldn't be carried over to then: the song goes over at its next pause or seek. */
    private var pendingCopy: MediaId? = null

    /** What's heard while a song is carried by its copy: the copy's format, not the first player's. */
    private var carried: HeardFormat? = null

    override fun onCreate() {
        app.aether.player.output.OutputStatus.file = getExternalFilesDir(null)?.let { java.io.File(it, "salida.txt") }
        super.onCreate()
        env = application as PlaybackEnvironment
        // Kept songs play from the phone; everything else streams (and is never written to the keep).
        audio = CacheDataSource.Factory()
            .setCache(AudioStore.cache(this))
            .setCacheKeyFactory(AudioStore::keyOf)
            .setUpstreamDataSourceFactory(AudioStore.upstream(this, StreamPurpose.LISTEN))
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        chosen = ChosenSources(this, env, DefaultMediaSourceFactory(audio))
        val main = android.os.Handler(mainLooper)
        usb = app.aether.player.output.UsbExclusive(
            this,
            hardwareVolume = { effective.value.volume == app.aether.core.model.OutputVolume.Hardware },
            onChanged = { main.post { refreshKind(); rerouteSoon() } },
            onLost = { main.post { player.pause() } },
        ).also { it.start() }
        refreshKind()
        effective.value = app.aether.core.model.OutputProfiles.effective(
            env.output.value, kind.value, env.outputProfiles.value[kind.value] ?: app.aether.core.model.OutputProfiles.default(kind.value),
        )
        val outputs = app.aether.player.output.DirectOutputs(
            this, settings = { effective.value }, usb = { usb.dac }, softVolume = { usb.softGain() },
            onUsbFailed = { why -> main.post { usb.failed(why); rerouteSoon() } },
        )
        player = ExoPlayer.Builder(this, ShapedRenderers(this, equaliser, meter, mainShaper, widener, outputs, rgMain).setEnableAudioFloatOutput(true))
            // Each song's way of playing is chosen as the player reaches it (ChosenSources); a song is
            // prepared only then, never the whole queue at once.
            .setMediaSourceFactory(chosen)
            // What was just heard stays loaded a while: a step back (an incoming song put on its in point) is instant.
            .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder().setBackBuffer(15_000, true).build())
            .setUseLazyPreparation(true)
            // The sound is shared by Shiny's own rules (FocusKeeper), not Media3's.
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
            // Claiming the DAC for USB exclusiva looks to Android like headphones pulled out: then Shiny pauses on unplug itself.
            .setHandleAudioBecomingNoisy(effective.value.driver != app.aether.core.model.OutputDriver.UsbExclusive)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(Watcher())
        focusKeeper = FocusKeeper(this, player, rules = { env.focus.value }, noDucking = { effective.value.noDucking }).also { it.start() }
        mainChain.attach(player)
        DolbyAtmosDetector.init(this)
        scope.launch {
            kotlinx.coroutines.flow.combine(env.stereoWidth, effective) { w, o -> if (o.noEqualiser) 0f else w }.collect { w ->
                widener.width = w
                helperWidener.width = w
                reportRoute()
            }
        }
        crossfader = Crossfader(
            main = player,
            newHelper = ::buildHelper,
            songAt = ::crossfadeSong,
            scope = scope,
            // Bit-perfect, the mixer takes one stream through untouched: two songs at once aren't that.
            // A direct output (Resolución alta, USB exclusiva) carries one stream to the DAC, too.
            blocked = { route.bitPerfect || effective.value.direct },
            onCarrying = ::onCarrying,
            onCarryEnded = ::onCarryEnded,
            soundAlignment = { SoundAlignment(meter, helperMeter) },
            // The listener's own transitions, between the songs at two places in the queue.
            // The listener's own transition first (one they shaped in the editor); Automix DJ plans the rest.
            shapeFor = { from, to ->
                val a = player.getMediaItemAt(from).toTrack()?.id
                val b = player.getMediaItemAt(to).toTrack()?.id
                val own = if (a != null && b != null) env.transitionBetween(a, b) else null
                own ?: if (env.djAutomix.value) djPlan(from, to) else null
            },
            anyShapes = { env.djAutomix.value || env.anyTransitions() },
            mainShaper = mainShaper,
            helperShaper = { helperShaper },
        )
        scope.launch { env.transitionsChanged.collect { crossfader.shapesChanged() } }
        // The player's notification wears AETHER's mark in the status bar, not Media3's play symbol.
        setMediaNotificationProvider(
            androidx.media3.session.DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.aether_mark) },
        )
        session = MediaLibrarySession.Builder(this, player, Callback())
            .apply { env.sessionActivity()?.let { setSessionActivity(it) } }
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            bitPerfect = BitPerfect(this, player, active = { !effective.value.direct }) { now ->
                route = now
                reportRoute()
            }.also { it.start() }
        }
        watchVolume()
        scope.launch {
            kotlinx.coroutines.flow.combine(env.equaliser, env.soundBoost, effective, volumeLevel) { profile, boost, out, level ->
                // «Sin ecualizador» on a direct output: the song reaches the DAC as it is.
                if (out.noEqualiser) Triple(null, app.aether.core.model.SoundBoost(), 1f)
                // The soft equaliser: near the top of the volume, the shaping eased off.
                else Triple(profile, boost, if (boost.soft) app.aether.core.model.SoundBoost.softShare(level) else 1f)
            }.collect { (profile, boost, share) ->
                // The tone's shelves are lowered with the rest by the equaliser's headroom: the loudness makes up for it.
                val shaped = boost.withBass(profile)?.let { app.aether.core.model.eased(it, share) }
                equaliser.update(shaped)
                helperEqualiser.update(shaped)
                this@PlaybackService.boost = boost
                this@PlaybackService.toneShare = share
                loudness(player, boost)
                helperPlayer?.let { loudness(it, boost) }
                reportRoute()
            }
        }
        // With Automix DJ on, the old fixed crossfade is set aside (0), its setting kept.
        scope.launch {
            kotlinx.coroutines.flow.combine(env.crossfadeSeconds, env.djAutomix) { s, dj -> if (dj) 0 else s }.collect { crossfader.seconds = it }
        }
        scope.launch { env.djAutomix.collect { djPlans.clear(); crossfader.shapesChanged() } }
        scope.launch { env.lateCopies.collect(::carryOver) }
        // «Dónde suena»: the output the listener picked, for both players; gone, it's the phone's own choice again.
        scope.launch { OutputChoice.chosen.collect { id -> sendTo(player, id); helperPlayer?.let { sendTo(it, id) } } }
        getSystemService(android.media.AudioManager::class.java)?.registerAudioDeviceCallback(outputsWatch, android.os.Handler(mainLooper))
        scope.launch {
            var last: app.aether.core.model.OutputSettings? = null
            effective.collect { o ->
                player.setHandleAudioBecomingNoisy(o.driver != app.aether.core.model.OutputDriver.UsbExclusive)
                app.aether.player.output.OutputStatus.update { it.copy(driver = o.driver) }
                if (o.driver != app.aether.core.model.OutputDriver.HiRes && Build.VERSION.SDK_INT >= 34) app.aether.player.output.HiRes.clear(this@PlaybackService)
                if (Build.VERSION.SDK_INT >= 34) (bitPerfect as? BitPerfect)?.reconsider()
                val before = last
                last = o
                usb.want(o.driver == app.aether.core.model.OutputDriver.UsbExclusive)
                // A change to how the sound leaves takes effect now, from where the song is.
                if (before != null && before.copy(releaseOnPause = o.releaseOnPause, noDucking = o.noDucking) != o) rerouteSoon()
            }
        }
        // Each output's own way out: the shared DAC choices with the driver and switches of the output in use.
        scope.launch {
            kotlinx.coroutines.flow.combine(env.output, env.outputProfiles, kind) { shared, profiles, k ->
                app.aether.core.model.OutputProfiles.effective(shared, k, profiles[k] ?: app.aether.core.model.OutputProfiles.default(k))
            }.collect { effective.value = it }
        }
        scope.launch {
            kotlinx.coroutines.flow.combine(kind, effective) { k, o -> k to o }.collect { (k, o) -> app.aether.player.output.OutputStatus.update { it.copy(kind = k, applied = o) } }
        }
        scope.launch { env.replayGain.collect { applyReplayGain() } }
        // Shiny's decoder, or the phone's: each song chooses its decoder as it starts.
        androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer.enabled = env.shinyDecoder.value
        scope.launch { env.shinyDecoder.collect { androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer.enabled = it } }
        scope.launch { kotlinx.coroutines.flow.combine(env.focus, effective) { f, o -> f to o.noDucking }.collect { focusKeeper?.reconsider() } }
        scope.launch { effective.collect { applyReplayGain() } }
        scope.launch { OutputChoice.chosen.collect { refreshKind() } }
        scope.launch { restore() }
        scope.launch { countPlays() }
    }

    /** The settings that apply now, on the output in use. */
    private val effective = kotlinx.coroutines.flow.MutableStateFlow(app.aether.core.model.OutputSettings())
    private val kind = kotlinx.coroutines.flow.MutableStateFlow(app.aether.core.model.OutputKind.Speaker)

    private var focusKeeper: FocusKeeper? = null

    private val rgMain = ReplayGainProcessor()
    private val rgHelper = ReplayGainProcessor()

    /** Each player's gain from its song's tags; none where the song is to reach a direct output untouched. */
    private fun applyReplayGain() {
        val o = effective.value
        val rg = env.replayGain.value
        val untouched = o.noEqualiser
        fun gainOf(p: Player): Float? = if (untouched) null else app.aether.core.model.ReplayGainMath.gainDb(ReplayGainProcessor.tagsOf(p.currentTracks), rg)
        val db = gainOf(player)
        rgMain.gain = app.aether.core.model.ReplayGainMath.linear(db)
        helperPlayer?.let { rgHelper.gain = app.aether.core.model.ReplayGainMath.linear(gainOf(it)) }
        app.aether.player.output.OutputStatus.update { it.copy(replayGainDb = db?.takeIf { d -> d != 0f }) }
        reportRoute()
    }

    /**
     * The kind of output the music goes to. A USB DAC counts as plugged in whoever holds it (Shiny's own driver takes it
     * away from Android's list); a place picked in «Dónde suena» comes first.
     */
    private fun refreshKind() {
        val am = getSystemService(android.media.AudioManager::class.java)
        val outs = am?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).orEmpty().toList()
        fun of(d: android.media.AudioDeviceInfo): app.aether.core.model.OutputKind = when (d.type) {
            android.media.AudioDeviceInfo.TYPE_USB_DEVICE, android.media.AudioDeviceInfo.TYPE_USB_HEADSET -> app.aether.core.model.OutputKind.UsbDac
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            android.media.AudioDeviceInfo.TYPE_LINE_ANALOG, android.media.AudioDeviceInfo.TYPE_AUX_LINE -> app.aether.core.model.OutputKind.Wired
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            android.media.AudioDeviceInfo.TYPE_BLE_HEADSET, android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER -> app.aether.core.model.OutputKind.Bluetooth
            else -> app.aether.core.model.OutputKind.Speaker
        }
        val chosen = OutputChoice.chosen.value?.let { id -> outs.firstOrNull { it.id == id } }
        val usbHeld = ::usb.isInitialized && (usb.dac != null || usb.resting)
        val usbPlugged = getSystemService(android.hardware.usb.UsbManager::class.java)?.deviceList?.values?.any(app.aether.player.output.UsbDac::isAudio) == true
        kind.value = when {
            chosen != null -> of(chosen)
            usbHeld || usbPlugged -> app.aether.core.model.OutputKind.UsbDac
            else -> outs.map(::of).minByOrNull { it.priority } ?: app.aether.core.model.OutputKind.Speaker
        }
    }

    private val app.aether.core.model.OutputKind.priority: Int
        get() = when (this) {
            app.aether.core.model.OutputKind.UsbDac -> 0
            app.aether.core.model.OutputKind.Wired -> 1
            app.aether.core.model.OutputKind.Bluetooth -> 2
            app.aether.core.model.OutputKind.Speaker -> 3
        }

    private lateinit var usb: app.aether.player.output.UsbExclusive

    private val rerouteNow = Runnable { reroute() }
    private val rerouteHandler by lazy { android.os.Handler(mainLooper) }

    /**
     * [reroute], once, a moment from now (several changes at once make one). A DAC just given back with a reset
     * is waited for until Android has it again (a few seconds at most), or the sound would go to its old, mute stream.
     */
    private fun rerouteSoon() {
        rerouteHandler.removeCallbacks(rerouteNow)
        val since = android.os.SystemClock.elapsedRealtime() - usb.resetAt
        val am = getSystemService(android.media.AudioManager::class.java)
        val back = am?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)?.any {
            it.type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE || it.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET
        } ?: true
        if (since in 0..6_000 && (!back || since < 1_500)) {
            if (since < 1_500) app.aether.player.output.OutputStatus.log("Esperando a que Android vuelva a ver el DAC")
            rerouteHandler.postDelayed({ rerouteSoon() }, 500)
            return
        }
        rerouteHandler.postDelayed(rerouteNow, 150)
    }

    /** The song's sound path made again (a new output for the same song), from where it is, playing if it was. */
    private fun reroute() {
        if (player.mediaItemCount == 0 || player.playbackState == Player.STATE_IDLE) return
        val playing = player.playWhenReady
        val index = player.currentMediaItemIndex
        val at = player.currentPosition
        app.aether.player.output.OutputStatus.log("Rehaciendo la salida en ${at / 1000} s")
        player.stop()
        player.prepare()
        player.seekTo(index, at)
        player.playWhenReady = playing
    }

    /** «Liberar el DAC en pausa»: let go a little after a pause that stays. */
    private var restJob: kotlinx.coroutines.Job? = null

    /** The crossfade's second player, once made (it gets the loudness too). */
    private var helperPlayer: ExoPlayer? = null

    /** The boost as set now. */
    private var boost = app.aether.core.model.SoundBoost()
    /** How much of the tone the soft equaliser leaves at this volume (1: all). */
    private var toneShare = 1f

    /** The music volume, 0 to 1, for the soft equaliser. */
    private val volumeLevel = kotlinx.coroutines.flow.MutableStateFlow(1f)
    private var volumeWatch: android.database.ContentObserver? = null

    private fun readVolume() {
        val am = getSystemService(android.media.AudioManager::class.java) ?: return
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val level = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max
        volumeLevel.value = level
        // «Pausar con el volumen en 0»: down to nothing pauses; raised again, the music Shiny paused plays on.
        if (!::player.isInitialized) return
        if (player.playWhenReady && level > 0f) pausedAtZero = false
        if (!env.pauseAtZero.value) { pausedAtZero = false; return }
        if (level == 0f && player.playWhenReady) { pausedAtZero = true; player.pause() }
        else if (level > 0f && pausedAtZero) { pausedAtZero = false; player.play() }
    }

    /** The music was paused by the volume reaching 0, not by the listener. */
    private var pausedAtZero = false

    /** The phone's volume settings change with every press of the volume keys. */
    private fun watchVolume() {
        readVolume()
        val watch = object : android.database.ContentObserver(android.os.Handler(mainLooper)) {
            override fun onChange(selfChange: Boolean) = readVolume()
        }
        volumeWatch = watch
        contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, watch)
        // Some phones keep the volume out of their settings: Android's own word of a volume change is heard too.
        val heard = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) = readVolume()
        }
        volumeHeard = heard
        androidx.core.content.ContextCompat.registerReceiver(this, heard, android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    private var volumeHeard: android.content.BroadcastReceiver? = null
    /** Each player's loudness, by its audio session. */
    private val enhancers = HashMap<Int, android.media.audiofx.LoudnessEnhancer>()

    /**
     * Android's own loudness: a gain with a limiter, on [p]'s audio session (the volume extra, plus what the bass shelf
     * took off through the equaliser's headroom). Off at 0. Some phones lack it: then nothing happens.
     */
    private fun loudness(p: ExoPlayer, b: app.aether.core.model.SoundBoost) {
        val session = p.audioSessionId
        if (session == androidx.media3.common.C.AUDIO_SESSION_ID_UNSET || session == 0) return
        val gainMb = ((b.volumeDb + b.toneDb * toneShare) * 100).toInt()
        runCatching {
            val e = enhancers.getOrPut(session) { android.media.audiofx.LoudnessEnhancer(session) }
            e.setTargetGain(gainMb)
            e.enabled = gainMb > 0
        }
    }

    /** Samples an equaliser has changed aren't the file's, whatever the path does with them afterwards. */
    private fun reportRoute() {
        session?.setSessionExtras(Bundle().apply {
            putString(EXTRA_OUTPUT, route.device)
            putBoolean(EXTRA_BIT_PERFECT, route.bitPerfect && !equaliser.shaping && !boost.any && !widener.shaping && !rgMain.shaping)
            carried?.let { putBundle(EXTRA_CARRIED, it.toBundle()) }
        })
    }

    // --- A better copy found mid-song (PODIUM's D-92) ------------------------------------------------

    /**
     * A copy of a song from one of the listener's sources turned up after the song had begun from its
     * own source. If that song is playing, it's carried over to the copy now, unheard but for a short
     * crossfade; paused, it simply goes over; when neither can be done (a DAC playing bit-perfect,
     * a crossfade under way, too little left), it goes over at the next pause or seek.
     */
    private fun carryOver(id: MediaId) {
        val item = player.currentMediaItem ?: return
        // The song it's for has gone by: it's that song's copy from its next play.
        if (item.mediaId != id.value) return
        val copy = env.lateCopy(id) ?: return
        when {
            !player.playWhenReady -> switchToCopy(id, player.currentPosition)
            !crossfader.carry(id.value, chosen.copySource(copy, item)) -> pendingCopy = id
        }
    }

    private fun onCarrying(uid: String) {
        // What's heard is the copy now: its format, measured by its own player, and where it's from.
        carried = crossfader.helperPlayer?.currentTracks?.heardFormat()
        AudioPipeline.publish(helperChain.stats ?: mainChain.stats)
        env.hearingCopy(MediaId(uid), true)
        reportRoute()
    }

    private fun onCarryEnded(end: Crossfader.CarryEnd) {
        val id = MediaId(end.uid)
        carried = null
        AudioPipeline.publish(mainChain.stats)
        reportRoute()
        when (end.reason) {
            // Paused, or sought: [player] goes over to the copy, unheard, where the music is.
            Crossfader.CarryReason.PAUSED -> switchToCopy(id, if (end.heard) end.positionMs else player.currentPosition)
            Crossfader.CarryReason.SOUGHT -> switchToCopy(id, player.currentPosition)
            // The song is over: the copy is its own from its next play.
            Crossfader.CarryReason.ENDED, Crossfader.CarryReason.MOVED_ON -> env.hearingCopy(id, false)
            // The copy wouldn't play: it isn't offered again for a while.
            Crossfader.CarryReason.COPY_FAILED -> env.dropLateCopy(id)
            // It couldn't be got level in time, or the moment went: over at the next pause or seek.
            Crossfader.CarryReason.GAVE_UP, Crossfader.CarryReason.FAILED, Crossfader.CarryReason.CANCELLED -> later(id, end.heard)
        }
    }

    private fun later(id: MediaId, heard: Boolean) {
        if (heard) env.hearingCopy(id, false)
        pendingCopy = id
    }

    /**
     * [player] goes over to [id]'s copy for good, at [positionMs]: the same song in the queue, played
     * the new way (ChosenSources chooses it afresh, and the copy is now the one chosen).
     */
    private fun switchToCopy(id: MediaId, positionMs: Long) {
        val index = player.currentMediaItemIndex
        val item = player.currentMediaItem ?: return
        if (item.mediaId != id.value) return
        pendingCopy = null
        if (!env.adoptCopy(id)) return
        player.replaceMediaItem(index, item)
        player.seekTo(index, positionMs)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Closing the app while music plays keeps it playing; with nothing playing, the service goes.
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            saveNow()
            stopSelf()
        }
    }

    override fun onDestroy() {
        volumeWatch?.let(contentResolver::unregisterContentObserver)
        volumeHeard?.let { runCatching { unregisterReceiver(it) } }
        focusKeeper?.stop()
        getSystemService(android.media.AudioManager::class.java)?.unregisterAudioDeviceCallback(outputsWatch)
        if (Build.VERSION.SDK_INT >= 34) (bitPerfect as? BitPerfect)?.stop()
        if (Build.VERSION.SDK_INT >= 34) app.aether.player.output.HiRes.clear(this)
        usb.stop()
        saveNow()
        AudioPipeline.publish(null)
        crossfader.release()
        session?.release()
        session = null
        player.release()
        scope.cancel()
        super.onDestroy()
    }

    /**
     * Crossfade's second player: the same sound path and the same way of choosing each song's audio,
     * silent until it carries a song's end. It never takes the audio focus or the session; [player]
     * keeps both.
     */
    /** The incoming song's sound path through a shaped transition (in the main player), and the outgoing one's (the helper). */
    private val mainShaper = TransitionProcessor(incoming = true)
    private val helperShaper = TransitionProcessor(incoming = false)

    private fun buildHelper(): ExoPlayer = (ExoPlayer.Builder(this, ShapedRenderers(this, helperEqualiser, helperMeter, helperShaper, helperWidener, gain = rgHelper).setEnableAudioFloatOutput(true))
        .setMediaSourceFactory(ChosenSources(this, env, DefaultMediaSourceFactory(audio)))
        .setLoadControl(androidx.media3.exoplayer.DefaultLoadControl.Builder().setBackBuffer(15_000, true).build())
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
        .build()).also { helperPlayer = it; helperChain.attach(it); it.addListener(object : Player.Listener { override fun onTracksChanged(tracks: androidx.media3.common.Tracks) = applyReplayGain() }); loudness(it, boost); sendTo(it, OutputChoice.chosen.value) }

    /** The music to the output with this id (null: wherever the phone sends it). One that isn't there is let go. */
    private fun sendTo(to: ExoPlayer, id: Int?) {
        val device = id?.let { want ->
            getSystemService(android.media.AudioManager::class.java)?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { it.id == want }
        }
        if (id != null && device == null) { OutputChoice.choose(null); return }
        runCatching { to.setPreferredAudioDevice(device) }
    }

    /** The chosen output unplugged or out of reach: the music goes where the phone sends it. */
    private val outputsWatch = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out android.media.AudioDeviceInfo>) = refreshKind()
        override fun onAudioDevicesRemoved(removedDevices: Array<out android.media.AudioDeviceInfo>) {
            refreshKind()
            val chosen = OutputChoice.chosen.value ?: return
            if (removedDevices.any { it.id == chosen }) OutputChoice.choose(null)
        }
    }

    /** Automix DJ's plans, by "from>to", once both songs are measured. */
    private val djPlans = HashMap<String, app.aether.mix.Transition>()
    private val djAsked = HashSet<String>()

    /**
     * Automix DJ's plan from the song at [from] in the queue to the one at [to]: none between an album's linked songs or
     * with one song on repeat. Until both are measured, a plain one (they're asked for, once).
     */
    private fun djPlan(from: Int, to: Int): app.aether.mix.Transition? {
        if (player.repeatMode == Player.REPEAT_MODE_ONE) return null
        val a = player.getMediaItemAt(from).toTrack() ?: return null
        val b = player.getMediaItemAt(to).toTrack() ?: return null
        val sa = crossfadeSong(from)
        val sb = crossfadeSong(to)
        if (sa != null && sb != null && CrossfadeRules.gapless(sa, sb)) return null
        if (env.unmixed(a.id, b.id)) return null
        val key = "${a.id.value}>${b.id.value}"
        djPlans[key]?.let { return it }
        val duration = sa?.durationMs ?: return null
        val first = env.analysisOf(a.id)
        val second = env.analysisOf(b.id)
        if ((first == null || second == null) && djAsked.add(key)) env.wantAnalysis(listOf(a, b))
        val plan = app.aether.mix.AutomixController.plan(first, second, duration) ?: return null
        if (first != null && second != null) {
            // Measured too late to be in time for its moment: the plain one this once (planned again next time).
            if (from == player.currentMediaItemIndex && plan.outStartMs < player.currentPosition) {
                return app.aether.mix.AutomixController.plan(null, second, duration)
            }
            djPlans[key] = plan
            Log.d("AutomixDJ", plan.note)
        }
        return plan
    }

    /** What crossfade's rules need of the song at a place in the queue. */
    private fun crossfadeSong(index: Int): CrossfadeRules.Song? {
        if (index !in 0 until player.mediaItemCount) return null
        val track = player.getMediaItemAt(index).toTrack() ?: return null
        val duration = track.durationMs ?: player.duration.takeIf { index == player.currentMediaItemIndex && it != C.TIME_UNSET && it > 0 }
        // The album by its id where the source gives one; on the phone, by its name and its maker.
        val album = track.album?.let { it.id?.value ?: "${it.title}|${track.artists.firstOrNull()?.name.orEmpty()}" }
        return CrossfadeRules.Song(album, track.trackNumber, duration)
    }

    private suspend fun restore() {
        if (player.mediaItemCount > 0) return
        val saved = withContext(Dispatchers.IO) { runCatching { env.queueStore.load() }.getOrNull() } ?: return
        if (player.mediaItemCount > 0) return
        // A queue saved while a kept song played from its file could lose that song's details (1.x and
        // 2.0): mended from what's known of it.
        val tracks = saved.tracks.map { t -> if (t.title.isBlank()) env.knownTrack(t.id) ?: t else t }
        player.setMediaItems(tracks.map { it.toMediaItem() }, saved.index, saved.positionMs)
        player.shuffleModeEnabled = saved.shuffle
        player.repeatMode = when (saved.repeat) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        player.prepare()
    }

    private fun snapshot(): SavedQueue = SavedQueue(
        tracks = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).toTrack() },
        index = player.currentMediaItemIndex.coerceAtLeast(0),
        positionMs = player.currentPosition.coerceAtLeast(0),
        shuffle = player.shuffleModeEnabled,
        repeat = when (player.repeatMode) {
            Player.REPEAT_MODE_ALL -> RepeatMode.ALL
            Player.REPEAT_MODE_ONE -> RepeatMode.ONE
            else -> RepeatMode.OFF
        },
    )

    private fun saveSoon() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(600)
            val q = snapshot()
            withContext(Dispatchers.IO + NonCancellable) { runCatching { env.queueStore.save(q) } }
        }
    }

    private fun saveNow() {
        val q = snapshot()
        runBlocking(Dispatchers.IO) { runCatching { env.queueStore.save(q) } }
    }

    /** Every few seconds while playing: the position for a restart, and whether this song now counts as played. */
    private suspend fun countPlays() {
        var ticks = 0
        while (scope.isActive) {
            delay(2_000)
            if (!player.isPlaying) continue
            val item = player.currentMediaItem ?: continue
            // A copy waiting for its moment: tried again while the music plays, once no mix is under way.
            pendingCopy?.takeIf { it.value == item.mediaId }?.let { waiting ->
                pendingCopy = null
                carryOver(waiting)
            }
            val key = "${player.currentMediaItemIndex}|${item.mediaId}"
            val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
            if (counted != key && player.currentPosition >= minOf(30_000L, duration / 2)) {
                counted = key
                item.toTrack()?.let { t -> scope.launch(Dispatchers.IO) { runCatching { env.recorder.played(t) } } }
            }
            if (++ticks % 5 == 0) saveSoon()
        }
    }

    private inner class Watcher : Player.Listener {
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = saveSoon()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            retried = null
            if (pendingCopy?.value != mediaItem?.mediaId) pendingCopy = null
            // A better copy found while this song was being made ready ahead of its turn: it's carried
            // over as soon as the change of song (and any Automix mix) is through.
            mediaItem?.mediaId?.let(::MediaId)?.takeIf { env.lateCopy(it) != null }?.let { pendingCopy = it }
            // Automix DJ: this song and the next measured early, so the change is planned well before it comes.
            if (env.djAutomix.value) {
                val next = player.nextMediaItemIndex
                val tracks = listOfNotNull(mediaItem?.toTrack(), next.takeIf { it != C.INDEX_UNSET }?.let { player.getMediaItemAt(it).toTrack() })
                if (tracks.isNotEmpty()) env.wantAnalysis(tracks)
            }
            saveSoon()
        }

        // A copy waiting for its moment: a pause, or a seek (which is a wait for the music anyway).
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) pendingCopy?.let { switchToCopy(it, player.currentPosition) }
            restJob?.cancel()
            if (!playWhenReady && effective.value.releaseOnPause && usb.dac != null) {
                restJob = scope.launch { kotlinx.coroutines.delay(3_000); if (!player.playWhenReady) usb.rest() }
            }
            // Taken again after a rest: its onChanged makes the new way out.
            if (playWhenReady) usb.wake()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) pendingCopy?.let { switchToCopy(it, player.currentPosition) }
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            // A new song may be a new format: the route is looked at again.
            if (Build.VERSION.SDK_INT >= 34) (bitPerfect as? BitPerfect)?.reconsider()
            applyReplayGain()
        }
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = saveSoon()
        override fun onRepeatModeChanged(repeatMode: Int) = saveSoon()
        override fun onIsPlayingChanged(isPlaying: Boolean) { if (!isPlaying) saveSoon() }

        override fun onPlayerError(error: PlaybackException) {
            val item = player.currentMediaItem ?: return
            // A song that fails, however it fails, is asked for afresh from where it stopped, twice at
            // most in a row: a copy from one of the listener's sources gives way to the song's own
            // stream, and a stream of its own that stopped being served (or never was) is resolved
            // again, from another of YouTube's apps or formats. Only then is the failure the listener's
            // to see. A song that plays a while before failing again starts over.
            val now = SystemClock.elapsedRealtime()
            val last = retried?.takeIf { it.first == item.mediaId && now - it.third < RecoveryWindowMs }
            val attempts = last?.second ?: 0
            if (attempts >= MaxRecoveries) return
            retried = Triple(item.mediaId, attempts + 1, now)
            Log.w("AETHER", "playback failed (${error.errorCodeName}); recovering ${item.mediaId}, attempt ${attempts + 1}", error)
            env.invalidate(MediaId(item.mediaId))
            val at = player.currentPosition
            player.seekTo(player.currentMediaItemIndex, at)
            // The listener's play or pause is kept as it was.
            player.prepare()
        }
    }

    private inner class Callback : MediaLibrarySession.Callback {
        /**
         * Media3 gives an app it can't recognise as trusted no more than a look at what's playing. Nocturno, the
         * listener's own launcher, has a player on its home screen: it may play, pause, skip and seek as well.
         */
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
            if (controller.packageName == NOCTURNO)
                MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                    .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS).build()
            else super.onConnect(session, controller)

        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.map { it.playable() }.toMutableList())

        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, isForPlayback: Boolean): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            scope.future {
                val saved = withContext(Dispatchers.IO) { runCatching { env.queueStore.load() }.getOrNull() }
                    ?: throw UnsupportedOperationException("Nothing to resume")
                MediaSession.MediaItemsWithStartPosition(saved.tracks.map { it.toMediaItem() }, saved.index, saved.positionMs)
            }

        override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(
                LibraryResult.ofItem(
                    MediaItem.Builder().setMediaId("root").setMediaMetadata(
                        androidx.media3.common.MediaMetadata.Builder().setIsBrowsable(true).setIsPlayable(false).setTitle("Shiny").build(),
                    ).build(),
                    params,
                ),
            )

        override fun onGetChildren(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf((0 until player.mediaItemCount).map { player.getMediaItemAt(it) }), params))
    }
}

/**
 * Turns `aether://track/<id>` into the source's stream as the player reads it: address, the
 * headers the source requires, and a cache key that survives the address changing. For listening
 * it's the stream chosen when the song was prepared (an exact copy, when one was chosen); for
 * keeping, always the song's own.
 */
@OptIn(UnstableApi::class)
internal class Resolver(private val env: PlaybackEnvironment, private val purpose: StreamPurpose) : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val id = dataSpec.uri.trackId() ?: return dataSpec
        val outcome = runBlocking { env.stream(id, purpose) }
        val stream = when (outcome) {
            is Outcome.Ok -> outcome.value
            is Outcome.Err -> throw IOException(describe(outcome.error))
        }
        return dataSpec.buildUpon()
            .setUri(stream.url)
            .setHttpRequestHeaders(dataSpec.httpRequestHeaders + stream.headers)
            .setKey(stream.cacheKey)
            .build()
    }

    private fun describe(error: SourceError): String = when (error) {
        SourceError.Offline -> "Estás sin conexión"
        SourceError.Network -> "Se perdió la conexión"
        is SourceError.RateLimited -> "El servicio de música está ocupado"
        is SourceError.NotFound -> "Esta canción ya no está disponible"
        is SourceError.NotPlayable -> "Esta canción no se puede reproducir ahora"
        else -> "No se pudo cargar esta canción"
    }
}

/** A failing song is recovered at most this many times in a row, a run ending once it has played this long. */
private const val MaxRecoveries = 2
private const val RecoveryWindowMs = 60_000L
/** The listener's own launcher (see Callback.onConnect). */
private const val NOCTURNO = "dev.nocturno.launcher"

internal const val EXTRA_OUTPUT = "aether.output"
internal const val EXTRA_CARRIED = "aether.carried"
internal const val EXTRA_BIT_PERFECT = "aether.bitPerfect"
