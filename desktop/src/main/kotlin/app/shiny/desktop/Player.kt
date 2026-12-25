package app.shiny.desktop

import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.SourceError
import app.aether.core.model.Track
import app.shiny.desktop.audio.AudioEngine
import app.shiny.desktop.audio.CrossfadeRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What's in the queue and which of it is the song now. */
data class Playback(
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    /** The song's address is being asked for. */
    val resolving: Boolean = false,
    val error: String? = null,
    /** The listener's playlist the queue was played from, if it was: its transitions apply. */
    val from: Long? = null,
) {
    val current: Track? get() = queue.getOrNull(index)
    val hasNext: Boolean get() = index in 0 until queue.lastIndex
    val hasPrevious: Boolean get() = index > 0

    /** Without the song at [at]; the one that's on is never taken out. */
    fun without(at: Int): Playback =
        if (at == index || at !in queue.indices) this else copy(queue = queue.filterIndexed { i, _ -> i != at }, index = if (at < index) index - 1 else index)

    /** With the song at [from] put at [to]; the one that's on stays on, wherever that leaves it. */
    fun moved(from: Int, to: Int): Playback {
        if (from == index || from == to || from !in queue.indices || to !in queue.indices) return this
        val list = queue.toMutableList().apply { add(to, removeAt(from)) }
        val now = if (from < index && to >= index) index - 1 else if (from > index && to <= index) index + 1 else index
        return copy(queue = list, index = now)
    }
}

/**
 * The queue, and the one engine it feeds. A song's stream is asked of its source when its turn comes,
 * and the next song's a little before the current one ends, so that it follows without a gap, or fades in
 * over it ([crossfadeSeconds]).
 */
class Player(
    private val scope: CoroutineScope,
    private val source: MusicSource,
    val engine: AudioEngine,
    private val saver: () -> Boolean = { false },
    private val crossfadeSeconds: () -> Int = { 0 },
    /** A song kept on the computer, as a stream of its file: played from there, with or without a connection. */
    private val kept: (app.aether.core.model.MediaId) -> app.aether.core.model.Stream? = { null },
) {
    /** Where a song's audio comes from: its kept file when there is one, the catalogue otherwise. */
    private suspend fun streamFor(id: app.aether.core.model.MediaId): Outcome<app.aether.core.model.Stream> =
        kept(id)?.let { Outcome.Ok(it) } ?: source.stream(id, efficient = saver())

    /** The transition the listener shaped from one song to the next in the playlist [from], if there is one. */
    @Volatile var transitionFor: (from: Long?, Track, Track) -> app.aether.mix.Transition? = { _, _, _ -> null }

    /** A transition being tried in the editor, between these two songs (by id), in place of the kept one. */
    @Volatile var trying: Triple<String, String, app.aether.mix.Transition>? = null

    private fun transitionBetween(p: Playback, a: Track, b: Track): app.aether.mix.Transition? =
        trying?.takeIf { it.first == a.id.value && it.second == b.id.value }?.third ?: transitionFor(p.from, a, b)

    /**
     * Whether Automix DJ plans the changes of song in what's playing from the playlist [from] (the playlists' transitions
     * and the fixed crossfade set aside). Off in a playlist with Mixear off: its songs simply follow.
     */
    @Volatile var djOn: (from: Long?) -> Boolean = { false }

    /** Automix DJ's plan from one song to the next (measuring them if need be); null for none (they simply follow). */
    @Volatile var djPlanFor: suspend (Track, Track) -> app.aether.mix.Transition? = { _, _ -> null }

    private val _playback = MutableStateFlow(Playback())
    val playback: StateFlow<Playback> = _playback
    private var starting: Job? = null

    /** The song that's on starts again when it ends. */
    val repeatOne = MutableStateFlow(false)

    fun toggleRepeat() {
        repeatOne.value = !repeatOne.value
        prepareNext()
    }
    private var preparing: Job? = null

    init {
        engine.onEnded = { scope.launch { if (repeatOne.value) start() else if (_playback.value.hasNext) next() } }
        engine.onAdvanced = { token -> scope.launch { advanced(token) } }
    }

    /** The engine went on by itself to the song that was preloaded ([token] is that song). */
    private fun advanced(token: Any?) {
        val p = _playback.value
        val id = (token as? Track)?.id
        val at = (p.index + 1 until p.queue.size).firstOrNull { p.queue[it].id == id } ?: (p.index + 1)
        if (at !in p.queue.indices) return
        _playback.update { it.copy(index = at, resolving = false, error = null) }
        val track = _playback.value.current ?: return
        onStarted(track)
        fillArtist(track)
        prepareNext()
    }

    /**
     * Asks for the next song's stream once the current one is near its end, and hands it to the engine.
     * Called whenever what comes next may have changed.
     */
    private fun prepareNext() {
        preparing?.cancel()
        engine.cancelPreload()
        // Nothing is handed over ahead of time while the song is set to start again.
        if (repeatOne.value) return
        val p = _playback.value
        val current = p.current ?: return
        val following = p.queue.getOrNull(p.index + 1) ?: return
        val kept = transitionBetween(p, current, following)
        preparing = scope.launch {
            // The listener's own transition (or what's tried in the editor) first; Automix DJ plans the rest, now, from
            // both songs' measurements.
            val shaped = kept ?: if (djOn(p.from)) djPlanFor(current, following) else null
            // Near the end, not before: an address asked for too early can expire, and a song skipped is asked for nothing.
            // With a transition the listener shaped, near where it begins.
            while (true) {
                val s = engine.sound.value
                // The song's length once it's open (before a note of it is heard, when it's waiting to be played).
                val length = maxOf(s.durationMs, engine.openedDurationMs)
                if (shaped != null && length > 0 && s.positionMs >= shaped.outStartMs - Ahead) break
                if (shaped == null && length > 0 && length - s.positionMs <= Ahead + crossfadeSeconds() * 1_000L) break
                kotlinx.coroutines.delay(500)
            }
            val answer = streamFor(following.id) as? Outcome.Ok ?: return@launch
            // The queue may have moved on while the address was asked for. (By id: a song is swapped in place
            // when its artist is filled in, and it's still the same song.)
            val now = _playback.value
            if (now.index != p.index || now.current?.id != current.id || now.queue.getOrNull(now.index + 1)?.id != following.id) return@launch
            val mayFade = !CrossfadeRules.gapless(songOf(current), songOf(following))
            engine.preload(answer.value, following, mayFade, shaped)
        }
    }

    private fun songOf(t: Track) = CrossfadeRules.Song(t.album?.id?.value ?: t.album?.title, t.trackNumber, t.durationMs)

    /** The crossfade's length changed in Settings: it's what the engine uses from now on. */
    fun setCrossfade(seconds: Int) {
        engine.crossfadeMs = seconds.coerceAtLeast(0) * 1_000L
    }

    /** Plays [tracks] from [index]; [from] is the listener's playlist they come from, whose transitions then apply. */
    fun play(tracks: List<Track>, index: Int = 0, from: Long? = null, startPlaying: Boolean = true) {
        val playable = tracks.filter { it.available }
        if (playable.isEmpty()) return
        val at = playable.indexOf(tracks.getOrNull(index)).coerceAtLeast(0)
        _playback.value = Playback(playable, at, from = from)
        start(startPlaying)
    }

    /** Each start of something to play: a wait begun for an earlier one sees it's no longer its turn. */
    @Volatile private var session = 0

    /**
     * Plays the passage across a transition, from [leadMs] before it: the song is opened silent, put there, and only once
     * the incoming song is open and decoded at its in point does it begin, so the transition is heard exactly as set.
     */
    private fun playPassage(tracks: List<Track>, index: Int, from: Long?, transition: app.aether.mix.Transition, leadMs: Long) {
        play(tracks, index, from, startPlaying = false)
        val mine = session
        val at = (transition.outStartMs - leadMs).coerceAtLeast(0)
        scope.launch {
            val waited = System.currentTimeMillis()
            while (engine.openedDurationMs <= 0 && System.currentTimeMillis() - waited < 15_000) { if (session != mine) return@launch; kotlinx.coroutines.delay(50) }
            if (session != mine) return@launch
            engine.seekTo(at)
            prepareNext()
            val ready = System.currentTimeMillis()
            while (!engine.preloadReady && System.currentTimeMillis() - ready < 12_000) { if (session != mine) return@launch; kotlinx.coroutines.delay(50) }
            if (session == mine) engine.setPlaying(true)
        }
    }

    /**
     * Plays the passage across a transition being shaped: [a] from a little before it lets go, then [b] as the
     * transition brings it in. Whatever was playing gives way to it.
     */
    fun tryTransition(a: Track, b: Track, transition: app.aether.mix.Transition, leadMs: Long = 6_000) {
        trying = Triple(a.id.value, b.id.value, transition)
        playPassage(listOf(a, b), 0, null, transition, leadMs)
    }

    /**
     * Plays [tracks] (the playlist [from]) from [index], starting a little before its transition into the next song:
     * the transition is heard, and the playlist goes on from there.
     */
    fun playAcross(tracks: List<Track>, index: Int, from: Long, transition: app.aether.mix.Transition, leadMs: Long = 6_000) {
        trying = null
        playPassage(tracks, index, from, transition, leadMs)
    }

    private var retuning: Job? = null

    /**
     * A transition was changed (from the editor, perhaps many times a second while something is dragged). When the
     * song that follows is already open from the same place, the engine takes the new shape at once; otherwise it's
     * opened again, once, when the changes have stopped for a moment — never once per movement.
     */
    fun transitionsChanged() {
        val p = _playback.value
        val current = p.current ?: return
        val following = p.queue.getOrNull(p.index + 1) ?: return
        // The listener's own takes its new shape at once; otherwise (Automix DJ's, or none) planned again, once.
        val shaped = transitionBetween(p, current, following)
        if (shaped != null && engine.retune(following, shaped)) return
        retuning?.cancel()
        retuning = scope.launch { kotlinx.coroutines.delay(400); prepareNext() }
    }

    /** What's playing now belongs to the playlist [id] (the same songs, as they are in the queue): its transitions apply from here on. */
    fun attachTo(id: Long) {
        _playback.update { it.copy(from = id) }
        prepareNext()
    }

    fun shuffle(tracks: List<Track>, from: Long? = null) = play(tracks.filter { it.available }.shuffled(), 0, from)

    /** Called with each song as it begins to sound: the library's history. */
    @Volatile var onStarted: (Track) -> Unit = {}

    /** Right after the song now; with nothing playing, it plays. */
    fun playNext(track: Track) {
        if (_playback.value.current == null) return play(listOf(track))
        _playback.update { it.copy(queue = it.queue.toMutableList().apply { add(it.index + 1, track) }) }
        prepareNext()
    }

    /** Puts [tracks] in place of everything after the song that's on; what was already played stays. */
    fun replaceUpcoming(tracks: List<Track>) {
        val playable = tracks.filter { it.available }
        if (playable.isEmpty() || _playback.value.current == null) return
        _playback.update { it.copy(queue = it.queue.take(it.index + 1) + playable) }
        prepareNext()
    }

    fun removeFromQueue(at: Int) {
        _playback.update { it.without(at) }
        prepareNext()
    }

    fun moveInQueue(from: Int, to: Int) {
        _playback.update { it.moved(from, to) }
        prepareNext()
    }

    /** At the queue's end; with nothing playing, it plays. */
    fun addToQueue(tracks: List<Track>) {
        val playable = tracks.filter { it.available }
        if (playable.isEmpty()) return
        if (_playback.value.current == null) return play(playable)
        val wasLast = !_playback.value.hasNext
        _playback.update { it.copy(queue = it.queue + playable) }
        // Only when there was nothing after the current song does what follows it change.
        if (wasLast) prepareNext()
    }

    /** Goes to the song at [index] of the queue. */
    fun jumpTo(index: Int) {
        if (index !in _playback.value.queue.indices) return
        _playback.update { it.copy(index = index) }
        start()
    }

    fun next() {
        if (!_playback.value.hasNext) return
        _playback.update { it.copy(index = it.index + 1) }
        start()
    }

    /** Back to the song's start once it's under way, as every player does; otherwise the song before. */
    fun previous() {
        if (engine.sound.value.positionMs > 3_000 || !_playback.value.hasPrevious) {
            engine.seekTo(0)
            return
        }
        _playback.update { it.copy(index = it.index - 1) }
        start()
    }

    /** What play starts when nothing has been chosen yet (Shiny just opened): their own songs, set by the app. */
    var whenEmpty: (() -> List<Track>)? = null

    fun toggle() {
        val sound = engine.sound.value
        if (_playback.value.current == null) {
            whenEmpty?.invoke()?.takeIf { it.isNotEmpty() }?.let { play(it) }
            return
        }
        // Nothing loaded and nothing on its way (a search that was cut short leaves no song behind): ask again.
        val idle = !sound.loading && sound.durationMs == 0L && starting?.isActive != true
        if (sound.error != null || idle) start() else engine.setPlaying(!sound.playing)
    }

    fun seekTo(positionMs: Long) = engine.seekTo(positionMs)

    private fun start(play: Boolean = true) {
        val track = _playback.value.current ?: return
        session++
        starting?.cancel()
        preparing?.cancel()
        engine.stop()
        _playback.update { it.copy(resolving = true, error = null) }
        val mine = session
        starting = scope.launch {
            try {
                when (val answer = streamFor(track.id)) {
                    is Outcome.Ok -> {
                        _playback.update { it.copy(resolving = false) }
                        engine.load(answer.value, play = play, token = track)
                        onStarted(track)
                        prepareNext()
                        fillArtist(track)
                    }
                    is Outcome.Err -> _playback.update { it.copy(resolving = false, error = words(answer.error)) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _playback.update { it.copy(resolving = false, error = "Esta canción no se pudo reproducir") }
            } finally {
                // Cut short or failed: "looking for it" mustn't outlive the search, or play would wait on it forever.
                if (session == mine && _playback.value.resolving) _playback.update { it.copy(resolving = false) }
            }
        }
    }

    /**
     * Some of the catalogue's rows leave the artist out: who made it is found now, as the song starts, so
     * its name, its page and its lyrics have someone to go by.
     */
    private fun fillArtist(track: Track) {
        if (track.artists.isNotEmpty()) return
        scope.launch {
            val whole = (source.upNext(track) as? Outcome.Ok)?.value?.tracks?.firstOrNull { it.id == track.id && it.artists.isNotEmpty() } ?: return@launch
            // Swapped in place, as the same song: the queue keeps pointing at what was there.
            _playback.update { p ->
                p.copy(queue = p.queue.map { if (it === track) it.copy(artists = whole.artists, album = it.album ?: whole.album, durationMs = it.durationMs ?: whole.durationMs) else it })
            }
        }
    }

    private companion object {
        /** How long before a song's end the next one is asked for. */
        const val Ahead = 30_000L
    }
}

/** Why a source had nothing to give, in the listener's words. */
fun words(error: SourceError): String = when (error) {
    SourceError.Offline -> "Estás sin conexión"
    SourceError.Network -> "Se perdió la conexión"
    is SourceError.RateLimited -> "El servicio de música está ocupado"
    SourceError.AuthRequired -> "Esto necesita una cuenta de YouTube Music"
    SourceError.AuthExpired -> "Tu sesión ha terminado"
    is SourceError.NotFound -> "Esto ya no está aquí"
    is SourceError.NotPlayable -> "Esto no se puede reproducir ahora"
    SourceError.Unsupported -> "No disponible"
    is SourceError.Server -> "El servicio de música no respondió"
}
