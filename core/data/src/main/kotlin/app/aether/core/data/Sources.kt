package app.aether.core.data

import android.content.Context
import android.content.SharedPreferences
import app.aether.core.model.MediaId
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.SourceError
import app.aether.core.model.Stream
import app.aether.core.model.StreamPurpose
import app.aether.core.model.Track
import app.aether.core.model.CopySource
import app.aether.core.model.QualityCap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The sources AETHER knows, routed by id: `ytm:…` goes to YouTube Music, `local:…` to the phone.
 * [primary] fills Home, Explore and search. Screens never hold a source themselves.
 *
 * For listening, the listener's own sources ([CopySource]) are asked for an exact copy of a song from
 * another source (architecture.md §4, PODIUM's preferred sources), in order of [CopySource.priority]:
 * the files on the phone first, then the addons they added, in the order they added them.
 *
 * Play starts at once (the quality upgrade, PODIUM's D-92): a lossless file on the phone answers before
 * a note plays and is played from the start; the network sources are asked together in the background
 * while the song begins from its own source (YouTube Music, or its cache). A copy that turns up is
 * offered to the player ([lateCopies]), which carries the song over to it where the music is, and it is
 * the song's copy from its next play. A copy, once chosen, stays chosen while the song plays, so its
 * every read is the same file. How far the network may go is the [cap] of the network the phone is on
 * (Wi-Fi or mobile data, Ajustes → Sonido). A song kept on the phone is always its own source's audio.
 */
class SourceManager(sources: List<MusicSource>, primaryId: String, private val now: () -> Long = System::currentTimeMillis) {
    private val byId = java.util.concurrent.ConcurrentHashMap(sources.associateBy { it.id })
    val primary: MusicSource = byId.getValue(primaryId)
    private val _all = MutableStateFlow(sources)

    /** Every source, the listener's added ones included, as they come and go. */
    val added: StateFlow<List<MusicSource>> = _all.asStateFlow()
    val all: List<MusicSource> get() = _all.value

    /** The copy each song is playing from, by the song's id, once one has been chosen. */
    private val copies = java.util.concurrent.ConcurrentHashMap<MediaId, Stream>()

    /** Songs none of the listener's sources had, and when they may be asked again. */
    private val misses = java.util.concurrent.ConcurrentHashMap<MediaId, Long>()

    /**
     * Copies that turned up after their song had begun from its own source. Kept apart from [copies]:
     * the song is still reading its own source's file, and every read of a play must be the same file.
     */
    private val late = java.util.concurrent.ConcurrentHashMap<MediaId, Stream>()

    /** Searches still going on past the budget, so a song asked for twice is searched for once. */
    private val searching = java.util.concurrent.ConcurrentHashMap<MediaId, Deferred<Stream?>>()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _lateCopies = MutableSharedFlow<MediaId>(extraBufferCapacity = 16)

    /** A song's id, each time a copy of it turns up after the song had already begun from its own source. */
    val lateCopies: SharedFlow<MediaId> = _lateCopies.asSharedFlow()

    private val _served = MutableStateFlow<Map<MediaId, String>>(emptyMap())

    /** Which of the listener's own sources a song is playing from, when it isn't the song's own source. */
    val served: StateFlow<Map<MediaId, String>> = _served.asStateFlow()

    /** The most the current network may carry: the listener's cap for Wi-Fi or for mobile data. */
    @Volatile var cap: () -> QualityCap = { QualityCap.HI_RES }

    /** A source the listener added (by its address) joins the others. */
    fun register(source: MusicSource) {
        byId[source.id] = source
        _all.value = _all.value.filter { it.id != source.id } + source
        // Something new to ask: what no one had may be there now.
        misses.clear()
    }

    fun unregister(id: String) {
        byId.remove(id)
        _all.value = _all.value.filter { it.id != id }
    }

    fun of(id: MediaId): MusicSource? = byId[id.source]
    fun of(sourceId: String): MusicSource? = byId[sourceId]

    /**
     * The audio for [id]. For [StreamPurpose.LISTEN] with the whole [track] known, a lossless file on
     * the phone that is the very recording plays from the start; otherwise the song's own source plays at
     * once and the network sources are asked in the background (not on the saver, nor past the [cap]).
     * Without the track, the copy already chosen for it, if any. Keeping is always the song's own source.
     */
    suspend fun stream(id: MediaId, efficient: Boolean, purpose: StreamPurpose = StreamPurpose.LISTEN, track: Track? = null): Outcome<Stream> {
        val own = of(id) ?: return Outcome.Err(SourceError.NotFound("source"))
        val cap = cap()
        val light = efficient || cap == QualityCap.SAVER
        if (purpose == StreamPurpose.LISTEN && own !is CopySource) {
            copies[id]?.let { chosen ->
                // Read again mid-song, it's the same copy; asked afresh for a new play, one that expired or
                // no longer fits the network the phone is on is let go.
                if (track == null) return Outcome.Ok(chosen)
                val fresh = (chosen.expiresAtMs ?: Long.MAX_VALUE) > now() + 60_000
                if (fresh && (fromPhone(chosen) || (!light && cap.fits(chosen)))) return Outcome.Ok(chosen)
                forgetCopy(id)
            }
            if (track != null) copyOf(track, cap, light)?.let { return Outcome.Ok(it) }
        }
        return own.stream(id, light)
    }

    /** Only the phone's own files: a lossless file of [track] that is its very recording, chosen for it. */
    suspend fun phoneCopy(id: MediaId, track: Track?): Stream? {
        copies[id]?.takeIf { fromPhone(it) }?.let { return it }
        if (track == null) return null
        val phone = all.filterIsInstance<CopySource>().filter { it.ready && it.onPhone }.sortedBy { it.priority }
        val found = find(track, phone, cap()) ?: return null
        choose(id, found)
        return found
    }

    /** The copy sources that may be asked now, in their order: the phone's always, the network's within [cap]. */
    private fun askable(cap: QualityCap, light: Boolean): List<CopySource> =
        all.filterIsInstance<CopySource>()
            .filter { it.ready && (it.onPhone || (!light && cap.networkCopies)) }
            .sortedBy { it.priority }

    private suspend fun copyOf(track: Track, cap: QualityCap, light: Boolean): Stream? {
        val askable = askable(cap, light)
        if (askable.isEmpty()) return null
        // One that turned up too late for an earlier play is this play's from its start, if it still fits.
        late.remove(track.id)?.let { found ->
            if ((found.expiresAtMs ?: Long.MAX_VALUE) > now() + 60_000 && (fromPhone(found) || (!light && cap.fits(found)))) {
                choose(track.id, found)
                return found
            }
        }
        misses[track.id]?.let { until -> if (now() < until) return null else misses.remove(track.id) }

        // The phone's own files answer before a note plays: the song is played from one from its start.
        val (phone, network) = askable.partition { it.onPhone }
        find(track, phone, cap)?.let { found ->
            choose(track.id, found)
            return found
        }
        if (network.isEmpty()) {
            misses[track.id] = now() + MISS_MS
            return null
        }

        // The network's are asked in the background: the song begins from its own source at once.
        val search = searching.computeIfAbsent(track.id) { background.async { find(track, network, cap) } }
        if (search.isCompleted) {
            // Asked earlier (the song was made ready ahead of its turn) and answered: that answer, now.
            searching.remove(track.id)
            val found = runCatching { search.await() }.getOrNull()
            if (found != null) {
                choose(track.id, found)
                return found
            }
            // Only "none of them has it" is remembered.
            misses[track.id] = now() + MISS_MS
            return null
        }
        background.launch {
            val copy = runCatching { search.await() }.getOrNull()
            searching.remove(track.id)
            if (copy == null) {
                misses[track.id] = now() + MISS_MS
            } else {
                late[track.id] = copy
                _lateCopies.emit(track.id)
            }
        }
        return null
    }

    /** The given sources in their order, until one has the very recording within [cap]. */
    private suspend fun find(track: Track, askable: List<CopySource>, cap: QualityCap): Stream? {
        for (source in askable) {
            val copy = runCatching { source.exactCopy(track) }.getOrNull() ?: continue
            if (!source.onPhone && !cap.fits(copy)) continue
            return copy.copy(servedBy = copy.servedBy ?: source.name)
        }
        return null
    }

    /** Whether [copy] is a file on the phone (it costs no data, so no cap holds it back). */
    private fun fromPhone(copy: Stream): Boolean = copy.url.startsWith("content:") || copy.url.startsWith("file:")

    private fun choose(id: MediaId, copy: Stream) {
        copies[id] = copy
        _served.value = _served.value + (id to copy.servedBy.orEmpty())
    }

    /** The copy that turned up late for [id], if one did and it still plays, to carry the song over to. */
    fun lateCopy(id: MediaId): Stream? = late[id]?.takeIf { (it.expiresAtMs ?: Long.MAX_VALUE) > now() + 60_000 }

    /** [id] is heard from its late copy now (carried over to it): Now Playing names where it came from. */
    fun hearing(id: MediaId) {
        late[id]?.let { _served.value = _served.value + (id to it.servedBy.orEmpty()) }
    }

    /** [id] is heard from its own source again, unless its copy has been chosen for it. */
    fun notHearing(id: MediaId) {
        if (!copies.containsKey(id)) _served.value = _served.value - id
    }

    /** The player goes over to [id]'s late copy for good: from now on, read again, it's the copy. */
    fun adopt(id: MediaId): Boolean {
        val copy = late.remove(id) ?: return false
        choose(id, copy)
        return true
    }

    /** A late copy that wouldn't play isn't offered again for a while. */
    fun dropLate(id: MediaId) {
        if (late.remove(id) != null) misses[id] = now() + REFUSED_MS
        notHearing(id)
    }

    private fun forgetCopy(id: MediaId) {
        copies.remove(id)
        _served.value = _served.value - id
    }

    /**
     * Forget a stream the player was refused. A copy that was refused isn't asked for again for a
     * while: the song's own source plays it.
     */
    fun invalidate(id: MediaId) {
        if (copies.containsKey(id)) {
            forgetCopy(id)
            misses[id] = now() + REFUSED_MS
            return
        }
        of(id)?.invalidate(id)
    }

    companion object {
        /** A song none of them had is looked for again after this. */
        const val MISS_MS = 30 * 60_000L

        /** A copy that stopped being served isn't asked for again for this long. */
        const val REFUSED_MS = 10 * 60_000L
    }
}

/** The listener's choices, kept on the phone. */
class Settings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("aether", Context.MODE_PRIVATE)

    private val _songOrders = MutableStateFlow(
        prefs.getStringSet(SONG_ORDERS, emptySet()).orEmpty().mapNotNull { e -> e.substringBeforeLast('=', "").takeIf { it.isNotEmpty() }?.let { it to e.substringAfterLast('=') } }.toMap(),
    )
    /** How each playlist's songs stand, by the playlist's key; a playlist not here is in its own order. */
    val songOrders: StateFlow<Map<String, String>> = _songOrders.asStateFlow()
    fun setSongOrder(playlist: String, order: String?) {
        val next = if (order == null) _songOrders.value - playlist else _songOrders.value + (playlist to order)
        prefs.edit().putStringSet(SONG_ORDERS, next.map { (k, v) -> "$k=$v" }.toSet()).apply()
        _songOrders.value = next
    }

    private fun flag(key: String, default: Boolean) = MutableStateFlow(prefs.getBoolean(key, default))

    private val _onboarded = flag(ONBOARDED, false)
    val onboarded: StateFlow<Boolean> = _onboarded.asStateFlow()

    private val _haptics = flag(HAPTICS, true)
    val haptics: StateFlow<Boolean> = _haptics.asStateFlow()

    /** The Shiny film when the app opens; off, it opens straight to the rooms. */
    private val _bootAnimation = flag("boot_animation", true)
    val bootAnimation: StateFlow<Boolean> = _bootAnimation.asStateFlow()
    fun setBootAnimation(on: Boolean) = set("boot_animation", on, _bootAnimation)

    /** The volume keys show Shiny's own volume bar while the app is open, in place of Android's. */
    private val _volumePanel = flag("volume_panel", false)
    val volumePanel: StateFlow<Boolean> = _volumePanel.asStateFlow()
    fun setVolumePanel(on: Boolean) = set("volume_panel", on, _volumePanel)

    /** The volume brought to 0 pauses the music; raised again, it plays on. */
    private val _pauseAtZero = flag("pause_at_zero", false)
    val pauseAtZero: StateFlow<Boolean> = _pauseAtZero.asStateFlow()
    fun setPauseAtZero(on: Boolean) = set("pause_at_zero", on, _pauseAtZero)

    private val _shinyDecoder = flag("shiny_decoder", false)
    /** Shiny's own decoder (FFmpeg) instead of the phone's. */
    val shinyDecoder: StateFlow<Boolean> = _shinyDecoder.asStateFlow()
    fun setShinyDecoder(on: Boolean) = set("shiny_decoder", on, _shinyDecoder)

    private val _reduceMotion = flag(REDUCE_MOTION, false)
    val reduceMotion: StateFlow<Boolean> = _reduceMotion.asStateFlow()

    /** Lower-bitrate streams, for metered networks. */
    private val _efficient = flag(EFFICIENT, false)
    val efficient: StateFlow<Boolean> = _efficient.asStateFlow()

    /**
     * Timed lyrics are asked of LRCLIB (which is sent a song's title, artist and length, nothing
     * else). On unless the listener turns it off, on the welcome or in Settings.
     */
    private val _timedLyrics = flag(TIMED_LYRICS, true)
    val timedLyrics: StateFlow<Boolean> = _timedLyrics.asStateFlow()

    private val _lyricsSourcesOff = MutableStateFlow(prefs.getStringSet(LYRICS_SOURCES_OFF, emptySet()).orEmpty().toSet())

    /** The lyrics libraries the listener has turned off, by their ids. */
    val lyricsSourcesOff: StateFlow<Set<String>> = _lyricsSourcesOff.asStateFlow()

    fun setLyricsSource(id: String, on: Boolean) {
        val next = if (on) _lyricsSourcesOff.value - id else _lyricsSourcesOff.value + id
        prefs.edit().putStringSet(LYRICS_SOURCES_OFF, next).apply()
        _lyricsSourcesOff.value = next
    }

    private val _lyricsFolders = MutableStateFlow(prefs.getStringSet(LYRICS_FOLDERS, emptySet()).orEmpty().toList().sorted())

    /** Folders the listener let AETHER read `.lrc` files from (Android's document trees), for the songs on the phone. */
    val lyricsFolders: StateFlow<List<String>> = _lyricsFolders.asStateFlow()

    fun addLyricsFolder(tree: String) = setLyricsFolders(_lyricsFolders.value + tree)
    fun removeLyricsFolder(tree: String) = setLyricsFolders(_lyricsFolders.value - tree)
    private fun setLyricsFolders(list: List<String>) {
        val distinct = list.distinct().sorted()
        prefs.edit().putStringSet(LYRICS_FOLDERS, distinct.toSet()).apply()
        _lyricsFolders.value = distinct
    }

    private val _romanise = flag(ROMANISE, true)

    /**
     * Words in another script are given in Latin letters as well (Korean, Chinese, Japanese kana,
     * Cyrillic, Greek, Arabic, Hebrew, the Indian scripts, Thai), worked out on the phone.
     */
    val romanise: StateFlow<Boolean> = _romanise.asStateFlow()
    fun setRomanise(on: Boolean) = set(ROMANISE, on, _romanise)

    private val _artistArt = flag(ARTIST_ART, true)

    /** An artist's portrait, lettered name and film, asked of Apple Music by the artist's name. */
    val artistArt: StateFlow<Boolean> = _artistArt.asStateFlow()

    private val _addons = MutableStateFlow(prefs.getStringSet(ADDONS, emptySet()).orEmpty().toList().sorted())

    /** The addresses of the sources the listener has added. */
    val addons: StateFlow<List<String>> = _addons.asStateFlow()

    fun addAddon(address: String) = setAddons(_addons.value + address.trim())
    fun removeAddon(address: String) {
        setAddons(_addons.value - address)
        setAddonChoices(_addonChoices.value - address)
    }

    private val _addonChoices = MutableStateFlow(readChoices())

    /** What the listener chose for each added source's settings (its quality, say), by its address. */
    val addonChoices: StateFlow<Map<String, Map<String, String>>> = _addonChoices.asStateFlow()

    fun addonChoices(address: String): Map<String, String> = _addonChoices.value[address].orEmpty()

    fun setAddonChoice(address: String, key: String, value: String) =
        setAddonChoices(_addonChoices.value + (address to (addonChoices(address) + (key to value))))

    private fun setAddonChoices(all: Map<String, Map<String, String>>) {
        val json = org.json.JSONObject()
        all.forEach { (address, values) -> json.put(address, org.json.JSONObject(values)) }
        prefs.edit().putString(ADDON_CHOICES, json.toString()).apply()
        _addonChoices.value = all
    }

    private fun readChoices(): Map<String, Map<String, String>> = runCatching {
        val json = org.json.JSONObject(prefs.getString(ADDON_CHOICES, null) ?: return emptyMap())
        json.keys().asSequence().associateWith { address ->
            val values = json.getJSONObject(address)
            values.keys().asSequence().associateWith { values.getString(it) }
        }
    }.getOrDefault(emptyMap())

    private fun setAddons(list: List<String>) {
        val distinct = list.distinct().sorted()
        prefs.edit().putStringSet(ADDONS, distinct.toSet()).apply()
        _addons.value = distinct
    }

    /** PODIUM's lighter glass instead of the full liquid glass. On unless the listener asks for the full effect. */
    /** Pictures and films in their own colour, and pages tinted by theirs, instead of black and white. */
    private val _inColour = flag(IN_COLOUR, false)
    val inColour: StateFlow<Boolean> = _inColour.asStateFlow()
    fun setInColour(on: Boolean) = set(IN_COLOUR, on, _inColour)
    /** Debug builds only: shows a player design and colour for this run of the app, saving nothing. */
    fun showForPicture(design: Int, colour: Boolean, face: String) { _playerDesign.value = design; _inColour.value = colour; pictureFace = face }
    /** Debug builds only: the one picture Home's head shows while pictures are taken. */
    var pictureFace: String? = null
        private set

    private val _simpleGlass = flag(SIMPLE_GLASS, true)
    val simpleGlass: StateFlow<Boolean> = _simpleGlass.asStateFlow()

    // The cycle used to open on black and white, with the original second; the rest kept their places.
    private val _artwork = MutableStateFlow(prefs.getInt(ARTWORK_CYCLE, prefs.getInt(ARTWORK, 0).let { if (it <= 1) 0 else it }))
    /** The treatment Now Playing opens with (an index into the cycle). */
    val artwork: StateFlow<Int> = _artwork.asStateFlow()

    private val _playerDesign = MutableStateFlow(prefs.getInt(PLAYER_DESIGN, 0))

    /** Which Now Playing is drawn: 0 the dial, 1 the poster. */
    val playerDesign: StateFlow<Int> = _playerDesign.asStateFlow()

    private val _playerLook = MutableStateFlow(prefs.getString(PLAYER_LOOK, "") ?: "")

    /** How the made-to-measure Now Playing is put together, as the player's editor left it (its own short code). */
    val playerLook: StateFlow<String> = _playerLook.asStateFlow()

    private val _autoplay = flag(AUTOPLAY, true)

    /** When the queue runs out, what's like its last song is added so the music goes on (the ∞ key). */
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()
    fun setAutoplay(on: Boolean) = set(AUTOPLAY, on, _autoplay)

    private val _djAutomix = flag(DJ_AUTOMIX, true)

    /** Automix DJ: each change of song planned live (tempo, loudness, on the bar); off, the old fixed crossfade. */
    val djAutomix: StateFlow<Boolean> = _djAutomix.asStateFlow()
    fun setDjAutomix(on: Boolean) = set(DJ_AUTOMIX, on, _djAutomix)

    private val _lyricsStyle = MutableStateFlow(prefs.getInt(LYRICS_STYLE, 0))
    /** How timed lyrics are drawn: 0 as constellations, 1 as one continuous line. */
    val lyricsStyle: StateFlow<Int> = _lyricsStyle.asStateFlow()

    private val _keptCollections = MutableStateFlow(prefs.getStringSet(KEPT_COLLECTIONS, emptySet()).orEmpty().toSet())
    /** The playlists and albums whose new songs are kept as well. */
    val keptCollections: StateFlow<Set<String>> = _keptCollections.asStateFlow()

    private val _profileName = MutableStateFlow(prefs.getString(PROFILE_NAME, null))
    /** The name the listener gave their Profile, if they did. */
    val profileName: StateFlow<String?> = _profileName.asStateFlow()

    private val _songVideo = flag(SONG_VIDEO, true)
    /** A song's cover plays its short film on Now Playing, where it has one. */
    val songVideo: StateFlow<Boolean> = _songVideo.asStateFlow()

    private val _musicVideo = flag(MUSIC_VIDEO, false)
    /**
     * A video (an official music video, or one someone uploaded) plays as video on Now Playing, its
     * pictures in step with its sound, instead of its cover. Off until the listener asks for it.
     */
    val musicVideo: StateFlow<Boolean> = _musicVideo.asStateFlow()
    fun setMusicVideo(on: Boolean) = set(MUSIC_VIDEO, on, _musicVideo)

    private val _fullScreen = flag(FULL_SCREEN, false)
    /** Android's bars hidden (PODIUM's D-85); a swipe from the edge brings them for a moment. */
    val fullScreen: StateFlow<Boolean> = _fullScreen.asStateFlow()
    fun setFullScreen(on: Boolean) = set(FULL_SCREEN, on, _fullScreen)

    private val _crossfade = MutableStateFlow(prefs.getInt(CROSSFADE, 0))
    /** Seconds the end of one song and the start of the next overlap; 0 is off. */
    val crossfade: StateFlow<Int> = _crossfade.asStateFlow()
    fun setCrossfade(seconds: Int) { prefs.edit().putInt(CROSSFADE, seconds).apply(); _crossfade.value = seconds }

    private val _soundBoost = MutableStateFlow(app.aether.core.model.SoundBoost(prefs.getInt("boostVolume", 0), prefs.getInt("boostBass", 0), prefs.getInt("boostTreble", 0), prefs.getBoolean("boostSoft", false),
        prefs.getFloat("boostBassHz", app.aether.core.model.SoundBoost.BassHz), prefs.getFloat("boostBassQ", 0.7f),
        prefs.getFloat("boostTrebleHz", app.aether.core.model.SoundBoost.TrebleHz), prefs.getFloat("boostTrebleQ", 0.7f)))
    /** Extra loudness and bass, for a phone that sounds too soft: the listener's to set (Ajustes → Sonido). */
    val soundBoost: StateFlow<app.aether.core.model.SoundBoost> = _soundBoost.asStateFlow()
    fun setSoundBoost(boost: app.aether.core.model.SoundBoost) {
        prefs.edit().putInt("boostVolume", boost.volumeDb).putInt("boostBass", boost.bassDb).putInt("boostTreble", boost.trebleDb).putBoolean("boostSoft", boost.soft)
            .putFloat("boostBassHz", boost.bassHz).putFloat("boostBassQ", boost.bassQ).putFloat("boostTrebleHz", boost.trebleHz).putFloat("boostTrebleQ", boost.trebleQ).apply()
        _soundBoost.value = boost
    }

    private val _stereoBadge = flag(STEREO_BADGE, true)
    /** The player shows STEREO, dimmed, when the music isn't spatial; off, the badge shows only when it is. */
    val stereoBadge: StateFlow<Boolean> = _stereoBadge.asStateFlow()
    fun setStereoBadge(on: Boolean) = set(STEREO_BADGE, on, _stereoBadge)

    private val _stereoWidth = MutableStateFlow(prefs.getInt(STEREO_WIDTH, 0).coerceIn(0, 3))
    /** Stereo widening, in steps: 0 off (the sound as it came), up to 3. */
    val stereoWidth: StateFlow<Int> = _stereoWidth.asStateFlow()
    fun setStereoWidth(step: Int) { val s = step.coerceIn(0, 3); prefs.edit().putInt(STEREO_WIDTH, s).apply(); _stereoWidth.value = s }

    private val _output = MutableStateFlow(readOutput())
    /** How the music leaves the phone (Ajustes → Salida de audio). */
    val output: StateFlow<app.aether.core.model.OutputSettings> = _output.asStateFlow()
    fun setOutput(o: app.aether.core.model.OutputSettings) {
        prefs.edit()
            .putString("out_driver", o.driver.name).putString("out_rate", o.rate.name).putInt("out_fixed", o.fixedHz)
            .putString("out_allowed", o.allowed.sorted().joinToString(",")).putBoolean("out_sync", o.baseRateSync)
            .putString("out_format", o.format.name).putString("out_volume", o.volume.name).putInt("out_buffer", o.bufferMs)
            .putBoolean("out_release", o.releaseOnPause).putBoolean("out_noeq", o.noEqualiser).putBoolean("out_noduck", o.noDucking)
            .putString("out_resample", o.resample.name).putString("out_dither", o.dither.name).putInt("out_settle", o.settleMs)
            .apply()
        _output.value = o
    }
    private val _outputProfiles = MutableStateFlow(readProfiles())
    /** Each output's own driver and switches (altavoz, auriculares, Bluetooth, DAC USB). */
    val outputProfiles: StateFlow<Map<app.aether.core.model.OutputKind, app.aether.core.model.OutputProfile>> = _outputProfiles.asStateFlow()
    fun setOutputProfile(kind: app.aether.core.model.OutputKind, p: app.aether.core.model.OutputProfile) {
        val k = "prof_${kind.name}"
        prefs.edit().putString("${k}_driver", p.driver.name).putBoolean("${k}_noeq", p.noEqualiser).putBoolean("${k}_noduck", p.noDucking).apply()
        _outputProfiles.value = _outputProfiles.value + (kind to p)
    }
    private fun readProfiles() = app.aether.core.model.OutputKind.entries.associateWith { kind ->
        val k = "prof_${kind.name}"
        val d = app.aether.core.model.OutputProfiles.default(kind)
        // The DAC's profile starts from the single choice there was before outputs had their own.
        val oldDriver = if (kind == app.aether.core.model.OutputKind.UsbDac) prefs.getString("out_driver", null) else null
        val driver = prefs.getString("${k}_driver", null) ?: oldDriver
        app.aether.core.model.OutputProfile(
            driver = app.aether.core.model.OutputDriver.entries.firstOrNull { it.name == driver } ?: d.driver,
            noEqualiser = prefs.getBoolean("${k}_noeq", if (kind == app.aether.core.model.OutputKind.UsbDac) prefs.getBoolean("out_noeq", d.noEqualiser) else d.noEqualiser),
            noDucking = prefs.getBoolean("${k}_noduck", if (kind == app.aether.core.model.OutputKind.UsbDac) prefs.getBoolean("out_noduck", d.noDucking) else d.noDucking),
        )
    }

    private val _replayGain = MutableStateFlow(
        app.aether.core.model.ReplayGain(
            mode = app.aether.core.model.ReplayGainMode.entries.firstOrNull { it.name == prefs.getString("rg_mode", null) } ?: app.aether.core.model.ReplayGainMode.Off,
            avoidClipping = prefs.getBoolean("rg_clip", true),
            preampDb = prefs.getFloat("rg_pre", 0f),
            untaggedDb = prefs.getFloat("rg_untagged", 0f),
        ),
    )
    /** Replay Gain (Ajustes → Sonido). */
    val replayGain: StateFlow<app.aether.core.model.ReplayGain> = _replayGain.asStateFlow()
    fun setReplayGain(r: app.aether.core.model.ReplayGain) {
        prefs.edit().putString("rg_mode", r.mode.name).putBoolean("rg_clip", r.avoidClipping).putFloat("rg_pre", r.preampDb).putFloat("rg_untagged", r.untaggedDb).apply()
        _replayGain.value = r
    }

    private val _focus = MutableStateFlow(
        app.aether.core.model.FocusRules(
            short = app.aether.core.model.ShortInterruption.entries.firstOrNull { it.name == prefs.getString("focus_short", null) } ?: app.aether.core.model.ShortInterruption.Lower,
            resume = prefs.getBoolean("focus_resume", true),
            pauseOnTakeover = prefs.getBoolean("focus_takeover", true),
        ),
    )
    /** How the music shares the sound with calls and other apps (Ajustes → Sonido). */
    val focus: StateFlow<app.aether.core.model.FocusRules> = _focus.asStateFlow()
    fun setFocus(f: app.aether.core.model.FocusRules) {
        prefs.edit().putString("focus_short", f.short.name).putBoolean("focus_resume", f.resume).putBoolean("focus_takeover", f.pauseOnTakeover).apply()
        _focus.value = f
    }

    private fun readOutput(): app.aether.core.model.OutputSettings {
        val d = app.aether.core.model.OutputSettings()
        fun <T : Enum<T>> e(key: String, all: Array<T>, def: T): T = prefs.getString(key, null)?.let { n -> all.firstOrNull { it.name == n } } ?: def
        return d.copy(
            driver = e("out_driver", app.aether.core.model.OutputDriver.entries.toTypedArray(), d.driver),
            rate = e("out_rate", app.aether.core.model.OutputRate.entries.toTypedArray(), d.rate),
            fixedHz = prefs.getInt("out_fixed", d.fixedHz),
            allowed = prefs.getString("out_allowed", null)?.split(',')?.mapNotNull { it.toIntOrNull() }?.toSet() ?: d.allowed,
            baseRateSync = prefs.getBoolean("out_sync", d.baseRateSync),
            format = e("out_format", app.aether.core.model.OutputFormat.entries.toTypedArray(), d.format),
            volume = e("out_volume", app.aether.core.model.OutputVolume.entries.toTypedArray(), d.volume),
            bufferMs = prefs.getInt("out_buffer", d.bufferMs),
            releaseOnPause = prefs.getBoolean("out_release", d.releaseOnPause),
            noEqualiser = prefs.getBoolean("out_noeq", d.noEqualiser),
            noDucking = prefs.getBoolean("out_noduck", d.noDucking),
            resample = e("out_resample", app.aether.core.model.ResampleQuality.entries.toTypedArray(), d.resample),
            dither = e("out_dither", app.aether.core.model.Dither.entries.toTypedArray(), d.dither),
            settleMs = prefs.getInt("out_settle", d.settleMs),
        )
    }

    private val _chartsCountry = MutableStateFlow(prefs.getString(CHARTS_COUNTRY, null))
    val chartsCountry: StateFlow<String?> = _chartsCountry.asStateFlow()

    /** Permissions the listener has already answered: never asked again. */
    fun asked(permission: String): Boolean = prefs.getBoolean("asked:$permission", false)
    fun markAsked(permission: String) = prefs.edit().putBoolean("asked:$permission", true).apply()

    fun setOnboarded() = set(ONBOARDED, true, _onboarded)

    private val _startingArtists = MutableStateFlow(readStartingArtists())
    /** The artists chosen on the first visit, as (name, id, picture url): Home shows them until the listener's own take their place. */
    val startingArtists: StateFlow<List<Triple<String, String, String>>> = _startingArtists.asStateFlow()
    fun setStartingArtists(artists: List<Triple<String, String, String>>) {
        prefs.edit().putString(STARTING_ARTISTS, artists.joinToString("\n") { (n, i, u) -> listOf(n, i, u).joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') } }).apply()
        _startingArtists.value = artists
    }
    private fun readStartingArtists() = prefs.getString(STARTING_ARTISTS, null).orEmpty().lines().mapNotNull { l ->
        l.split('\t').takeIf { it.size == 3 && it[0].isNotBlank() }?.let { Triple(it[0], it[1], it[2]) }
    }
    fun setHaptics(on: Boolean) = set(HAPTICS, on, _haptics)
    fun setReduceMotion(on: Boolean) = set(REDUCE_MOTION, on, _reduceMotion)
    fun setEfficient(on: Boolean) = set(EFFICIENT, on, _efficient)

    private fun cap(key: String) = MutableStateFlow(
        prefs.getString(key, null)?.let { saved -> QualityCap.entries.firstOrNull { it.name == saved } } ?: QualityCap.HI_RES,
    )

    private val _capWifi = cap(CAP_WIFI)
    /** The most a Wi-Fi network may carry. Everything, until the listener sets less. */
    val capWifi: StateFlow<QualityCap> = _capWifi.asStateFlow()
    fun setCapWifi(cap: QualityCap) { prefs.edit().putString(CAP_WIFI, cap.name).apply(); _capWifi.value = cap }

    private val _capMobile = cap(CAP_MOBILE)
    /** The most the mobile data may carry. Everything, until the listener sets less. */
    val capMobile: StateFlow<QualityCap> = _capMobile.asStateFlow()
    fun setCapMobile(cap: QualityCap) { prefs.edit().putString(CAP_MOBILE, cap.name).apply(); _capMobile.value = cap }
    fun setSimpleGlass(on: Boolean) = set(SIMPLE_GLASS, on, _simpleGlass)
    fun setTimedLyrics(on: Boolean) = set(TIMED_LYRICS, on, _timedLyrics)
    fun setArtistArt(on: Boolean) = set(ARTIST_ART, on, _artistArt)
    fun setPlayerDesign(index: Int) { prefs.edit().putInt(PLAYER_DESIGN, index).apply(); _playerDesign.value = index }
    fun setPlayerLook(code: String) { prefs.edit().putString(PLAYER_LOOK, code).apply(); _playerLook.value = code }
    fun setArtwork(index: Int) { prefs.edit().putInt(ARTWORK_CYCLE, index).apply(); _artwork.value = index }
    fun setLyricsStyle(index: Int) { prefs.edit().putInt(LYRICS_STYLE, index).apply(); _lyricsStyle.value = index }
    fun setCollectionKept(key: String, on: Boolean) {
        val next = if (on) _keptCollections.value + key else _keptCollections.value - key
        prefs.edit().putStringSet(KEPT_COLLECTIONS, next).apply()
        _keptCollections.value = next
    }
    fun setProfileName(name: String) {
        val trimmed = name.trim().ifEmpty { null }
        prefs.edit().putString(PROFILE_NAME, trimmed).apply()
        _profileName.value = trimmed
    }
    fun setSongVideo(on: Boolean) = set(SONG_VIDEO, on, _songVideo)

    /** Whether the next card is silver: each takes the other finish from the one before. */
    fun nextCardSilver(): Boolean {
        val next = !prefs.getBoolean(CARD_SILVER, true)
        prefs.edit().putBoolean(CARD_SILVER, next).apply()
        return next
    }

    fun setChartsCountry(code: String?) { prefs.edit().putString(CHARTS_COUNTRY, code).apply(); _chartsCountry.value = code }

    private fun set(key: String, value: Boolean, state: MutableStateFlow<Boolean>) {
        prefs.edit().putBoolean(key, value).apply()
        state.value = value
    }

    private companion object {
        const val ONBOARDED = "onboarded"
        const val STARTING_ARTISTS = "starting_artists"
        const val HAPTICS = "haptics"
        const val REDUCE_MOTION = "reduce_motion"
        const val EFFICIENT = "efficient"
        const val CAP_WIFI = "quality_cap_wifi"
        const val STEREO_WIDTH = "stereo_width"
        const val STEREO_BADGE = "stereo_badge"
        const val CAP_MOBILE = "quality_cap_mobile"
        const val SIMPLE_GLASS = "simple_glass"
        const val IN_COLOUR = "in_colour"
        const val TIMED_LYRICS = "timed_lyrics"
        const val ARTIST_ART = "artist_art"
        const val ADDONS = "addons"
        const val ADDON_CHOICES = "addon_choices"
        const val LYRICS_SOURCES_OFF = "lyrics_sources_off"
        const val ROMANISE = "romanise"
        const val LYRICS_FOLDERS = "lyrics_folders"
        const val ARTWORK = "artwork_treatment"
        const val ARTWORK_CYCLE = "artwork_cycle"
        const val PLAYER_DESIGN = "player_design"
        const val PLAYER_LOOK = "player_look"
        const val AUTOPLAY = "autoplay"
        const val DJ_AUTOMIX = "djAutomix"
        const val LYRICS_STYLE = "lyrics_style"
        const val SONG_VIDEO = "song_video"
        const val MUSIC_VIDEO = "music_video"
        const val CARD_SILVER = "card_silver"
        const val PROFILE_NAME = "profile_name"
        const val KEPT_COLLECTIONS = "kept_collections"
        const val CHARTS_COUNTRY = "charts_country"
        const val CROSSFADE = "crossfade"
        const val SONG_ORDERS = "song_orders"
        const val FULL_SCREEN = "full_screen"
    }
}
