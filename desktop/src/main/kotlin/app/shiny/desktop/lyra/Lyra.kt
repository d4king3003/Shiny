package app.shiny.desktop.lyra

import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.shiny.desktop.ForYouState
import app.shiny.desktop.ForYouStore
import app.shiny.desktop.Library
import app.shiny.desktop.Player
import app.shiny.desktop.Settings
import app.shiny.desktop.plain
import app.shiny.desktop.tasteOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File

/*
 * DJ Lyra: the keys held, she listens; let go, she works out what was asked, does it, and says so in her own voice.
 * The music steps back while she listens and speaks, and comes back after.
 */

enum class Phase { Resting, Listening, Thinking, Speaking }

data class LyraState(
    val phase: Phase = Phase.Resting,
    /** What she heard, as Whisper wrote it. */
    val heard: String = "",
    /** What she said back. */
    val said: String = "",
    /** The song she put on, to show for a moment. */
    val track: Track? = null,
    /** Why she can't listen or speak, if she can't. */
    val trouble: String? = null,
)

class Lyra(
    private val scope: CoroutineScope,
    private val source: app.aether.core.model.MusicSource,
    private val player: Player,
    private val library: Library,
    private val forYou: ForYouStore,
    private val settings: Settings,
    val secrets: Secrets,
    private val http: OkHttpClient,
    private val folder: File = lyraFolder(),
) {
    private val _state = MutableStateFlow(LyraState())
    val state: StateFlow<LyraState> = _state

    /** One line of what was said, by the listener or by her. */
    data class Line(val mine: Boolean, val text: String)
    private val _talk = MutableStateFlow<List<Line>>(emptyList())
    /** The last things said, the latest last: for her page. */
    val talk: StateFlow<List<Line>> = _talk
    private fun note(mine: Boolean, text: String) { if (text.isNotBlank()) _talk.update { (it + Line(mine, text)).takeLast(12) } }

    private val _voiceLevel = MutableStateFlow(0f)
    /** How loud her voice is as she speaks, 0 to 1. */
    val voiceLevel: StateFlow<Float> = _voiceLevel

    /** Whether her keys are listening across Windows. */
    val keysReady: Boolean get() = hotkey.listening

    val microphone = Microphone()
    private val whisperModel = File(folder, "whisper/ggml-small-q5_1.bin")
    private var ears: Ears? = null
    private val piper = PiperVoice(folder)
    private val eleven = ElevenLabsVoice(http, { secrets.get(Secrets.ElevenLabs) }, { settings.prefs.value.lyraElevenVoice })
    private val voice = VoiceChain { if (settings.prefs.value.lyraVoice == "elevenlabs") listOf(eleven, piper) else listOf(piper) }
    private val claude = ClaudeUnderstanding({ secrets.get(Secrets.Claude) }, { settings.prefs.value.lyraModel }, { phrases.forClaude })

    /** Her DJ mode: sets with a mood of their own, and a line between songs. */
    val dj = DjMode(scope, source, player, library, settings, claude, { phrases.forClaude }, ::spokenFor, ::speakAside, vary = { phrases.varied(it) })

    /** Her voice for [text], made now (to be played later); null if no voice could. */
    private suspend fun spokenFor(text: String): SpokenAudio? =
        if (!settings.prefs.value.lyraSpeaks) null else withContext(Dispatchers.IO) { runCatching { voice.speakToSamples(text) }.getOrNull() }

    /**
     * A DJ line, over the music (stepped back), when she isn't busy with the listener: she waits a few seconds for a
     * request to finish, and lets the line go if it doesn't. Unsaid (only written on her page) when "Que hable" is off.
     */
    private suspend fun speakAside(line: String, prepared: SpokenAudio?) {
        val waited = System.currentTimeMillis()
        while (_state.value.phase != Phase.Resting && System.currentTimeMillis() - waited < 8_000) kotlinx.coroutines.delay(200)
        if (_state.value.phase != Phase.Resting) return
        val text = greeted(line)
        // A greeting put before it means the voice made ahead of time no longer says the whole of it.
        val audio = prepared.takeIf { text == line }
        LyraLog.say("dj says: \"$text\"")
        note(false, text)
        if (!settings.prefs.value.lyraSpeaks) return
        val sound = audio ?: spokenFor(text) ?: return LyraLog.say("dj: no voice came: ${voiceTrouble()}")
        val mine = ++turn
        _state.update { it.copy(phase = Phase.Speaking, said = text, trouble = null) }
        duck(0.35f)
        try {
            withContext(Dispatchers.IO) { Speaker.play(sound) { _voiceLevel.value = it } }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            LyraLog.failed("dj speakers", e)
        } finally {
            if (turn == mine) { unduck(); _state.update { it.copy(phase = Phase.Resting) } }
        }
    }

    private val _awaitingMood = MutableStateFlow(false)
    /** Whether she has asked what they want to hear in DJ mode and is waiting for the answer. */
    val awaitingMood: StateFlow<Boolean> = _awaitingMood
    private var moodTimeout: Job? = null

    /** A mood chosen on her page: it answers her question, if she asked one, and starts its set. */
    fun djMood(mood: String?) {
        _awaitingMood.value = false
        moodTimeout?.cancel()
        dj.start(mood)
    }

    /** DJ mode off: and no question left waiting. */
    fun stopDj() {
        _awaitingMood.value = false
        moodTimeout?.cancel()
        dj.stop()
    }

    /** Waits for the answer to her question; with none in forty seconds, she chooses herself. */
    private fun awaitMood() {
        _awaitingMood.value = true
        moodTimeout?.cancel()
        moodTimeout = scope.launch {
            kotlinx.coroutines.delay(40_000)
            if (!_awaitingMood.value) return@launch
            _awaitingMood.value = false
            LyraLog.say("dj: no answer, she chooses")
            dj.start(null)
            speakAside(phrases.djMyChoice, null)
        }
    }

    /**
     * DJ mode switched on from her page: she greets for the time of day and asks what they want to hear today, and
     * the answer (held keys or the button) sets the first set's mood.
     */
    fun startDj() {
        if (claude.clientOrNull() == null) { dj.start(null); return }
        LyraLog.say("dj: asks what to play")
        working?.cancel()
        val mine = ++turn
        awaitMood()
        working = scope.launch(Dispatchers.Default) {
            try { say(phrases.askMood) } finally { if (turn == mine) { unduck(); _state.update { it.copy(phase = Phase.Resting) } } }
        }
    }

    /** Her words of her own, in the style chosen in Settings. */
    private val phrases: Phrases get() = Phrases(settings.prefs.value.lyraStyle, keysName)
    /** Tab and Q; SHINY_LYRA_KEYS (Windows' key codes) stands in for them only in the checks, with keys no program uses. */
    private val testKeys = System.getenv("SHINY_LYRA_KEYS")?.split(',')?.mapNotNull { it.trim().removePrefix("0x").toIntOrNull(16) }?.toSet()?.takeIf { it.size in 1..3 }
    /** The keys that call her: the listener's choice in Settings (read as they press, so a change takes at once). */
    val keys: Set<Int> get() = testKeys ?: settings.prefs.value.lyraKeys.toSet()
    private val hotkey = Hotkey({ keys }, ::press, ::release)

    /** The keys, named: "Ctrl izq. + F". */
    val keysName: String get() = KeyNames.of(keys)

    /** Settings' "Cambiar": the next keys held together become hers; [done] is told which, or null if Esc cancelled. */
    fun recordKeys(done: (String?) -> Unit) {
        hotkey.record { chosen ->
            settings.change { it.copy(lyraKeys = chosen.toList()) }
            LyraLog.say("new keys: ${KeyNames.of(chosen)}")
            done(KeyNames.of(chosen))
        }
    }

    fun stopRecordingKeys() = hotkey.stopRecording()

    private var lastWish: Wish? = null
    /** The other songs the last request could have meant, for "otra". */
    private var others: List<Track> = emptyList()
    private var working: Job? = null
    /** Which request is the latest: one that ends after a newer has begun leaves the state and the music alone. */
    @Volatile private var turn = 0
    private var musicVolume: Float? = null

    /** Whether her ears and voice are on this computer. */
    val ready: Boolean get() = whisperModel.isFile && piper.ready

    /** Puts the keys in place (everywhere in Windows) and has her ears ready before she's first called. */
    fun start() {
        LyraLog.say("start: whisper ${if (whisperModel.isFile) "found" else "MISSING at ${whisperModel.path}"}, piper ${piper.whyNot ?: "found"}")
        if (!ready) {
            _state.update { it.copy(trouble = "Faltan los archivos de voz de Lyra en ${folder.path}.") }
            return
        }
        hotkey.start()
        scope.launch(Dispatchers.IO) {
            ears()
            // Her voice made ready too (Piper takes a few seconds to open the first time), with a word nobody hears.
            runCatching { piper.speakToSamples("Hola.") }
            kotlinx.coroutines.delay(500)
            app.shiny.desktop.Startup.mark("lyra: keys ${if (hotkey.listening) "listening" else "not hooked"}, ears ${if (ears != null) "ready" else "missing"}")
            LyraLog.say("started: keys ${if (hotkey.listening) "hooked" else "NOT hooked"}, ears ${if (ears != null) "ready" else "missing"}, voice ${settings.prefs.value.lyraVoice}, Claude key ${if (secrets.get(Secrets.Claude) != null) "yes" else "no"}")
            // SHINY_LYRA_SELFTEST: the voice test, then the keys pressed and let go a moment later (silence: nothing
            // is sent anywhere), as a person would; what happens goes to lyra.log.
            if (System.getenv("SHINY_LYRA_SELFTEST") != null) {
                kotlinx.coroutines.delay(2_000)
                testVoice()
            }
        }
    }

    private fun ears(): Ears? = ears ?: synchronized(this) { ears ?: runCatching { Ears(whisperModel) }.getOrNull().also { ears = it } }

    /** The keys went down: the music steps back, and she listens. */
    fun press() {
        LyraLog.say("keys down (Lyra ${if (settings.prefs.value.lyraOn) "on" else "off"})")
        if (!settings.prefs.value.lyraOn) return
        working?.cancel()
        turn++
        duck(0.2f)
        if (!microphone.start()) {
            LyraLog.say("microphone didn't open: ${microphone.trouble}")
            _state.value = LyraState(Phase.Resting, trouble = microphone.trouble)
            unduck()
            return
        }
        _state.value = LyraState(Phase.Listening)
        LyraLog.say("listening")
        // The way to Claude opened while the listener speaks, so the answer takes a second, not three.
        claude.warm()
    }

    /** The keys came up: she works out what was said, does it, and answers. */
    fun release() {
        if (_state.value.phase != Phase.Listening) return
        val samples = microphone.stop()
        LyraLog.say("keys up: %.1f s of sound".format(samples.size.toFloat() / EarRate))
        _state.update { it.copy(phase = Phase.Thinking) }
        val mine = ++turn
        working = scope.launch(Dispatchers.Default) {
            try {
                handle(samples)
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                LyraLog.failed("handling the request", e)
            } finally {
                if (turn == mine) {
                    unduck()
                    _state.update { it.copy(phase = Phase.Resting) }
                }
            }
        }
    }

    /** What she does with [samples]: also called by the checks, with a voice of their own. */
    suspend fun handle(samples: FloatArray) {
        val taste = tasteOf(library.shelf.value)
        val hints = taste.artists.take(25).map { it.what.name } + taste.songs.take(10).map { it.what.title }
        // Nearly silence (the keys held, nothing said): nothing to make out, and nothing sent anywhere.
        val loudness = loudest(samples)
        if (loudness < 0.03f) {
            LyraLog.say("only silence (loudest %.3f)".format(loudness))
            return say(phrases.notHeard)
        }
        val t0 = System.nanoTime()
        val heard = withContext(Dispatchers.IO) { ears()?.hear(samples, hints) }.orEmpty().let(::withoutInventions)
        LyraLog.say("Whisper took %.1f s".format((System.nanoTime() - t0) / 1e9))
        _state.update { it.copy(heard = heard) }
        LyraLog.say("heard: \"$heard\"")
        note(true, heard)
        if (heard.isBlank()) return say(phrases.notHeard)
        val reply = act(heard)
        say(reply)
    }

    /** What [heard] asks for, done; and what to say about it. */
    suspend fun act(heard: String): String {
        val taste = tasteOf(library.shelf.value)
        val now = Situation(taste.takeIf { !it.isEmpty }, player.playback.value.current, lastWish, library.shelf.value.playlists.map { it.title }, askedMood = _awaitingMood.value)
        // Whatever is said now answers her question (or leaves it behind).
        _awaitingMood.value = false
        moodTimeout?.cancel()
        // Claude when there's a key and a connection; the rules otherwise, or if Claude couldn't answer.
        val literal = Rules.understand(heard, now)
        val t0 = System.nanoTime()
        val wish = runCatching { claude.understand(heard, now) }.getOrNull() ?: literal
        LyraLog.say("understanding took %.1f s".format((System.nanoTime() - t0) / 1e9))
        val current = player.playback.value.current
        fun fill(template: String, t: Track?): String {
            val who = t?.artists?.firstOrNull()?.name.orEmpty()
            // Some of the catalogue's rows come without the artist: then the sentence goes without it ("Sola", not "Sola de .").
            val shaped = if (who.isBlank()) template.replace(Regex("""\s+de \{artista\}"""), "") else template
            return shaped.replace("{titulo}", t?.title.orEmpty()).replace("{artista}", who)
        }
        // For a song, Claude's sentence only when it leaves the names to what was found: it speaks before the catalogue
        // answers, and a name of its own may not be the song that plays.
        fun reply(default: String, t: Track? = null) = fill(wish.reply.takeUnless { it.isBlank() || (t != null && "{titulo}" !in it) } ?: default, t)
        // "La canción más famosa de Grupo Frontera": the artist's own best-known song, as their page has it first.
        val famous = Regex("""\b(mas (famosa|conocida|escuchada|sonada|popular)|mayor exito|mejor cancion|su exito)\b""").containsMatchIn(plain(heard))
        if (famous && wish.action in setOf(Action.Play, Action.PlayArtist)) {
            val who = wish.artist.ifBlank { plain(heard).substringAfterLast(" de ", "") }
            val best = who.takeIf { it.length >= 2 }?.let { artistFor(source, Wish(Action.PlayArtist, artist = it, query = it)) }
                ?.let { (source.artist(it.id) as? Outcome.Ok)?.value?.topTracks?.firstOrNull { t -> t.available } }
            if (best != null) {
                others = emptyList()
                playWithRadio(best)
                LyraLog.say("playing: ${best.title} — ${best.artistLine} (the artist's best known)")
                return fill(phrases.play, best)
            }
        }
        val answer: String = when (wish.action) {
            Action.Play -> {
                // Claude's reading and the words as they came, both asked: a request can be read two ways.
                val found = candidates(source, wish, taste, alsoMeant = literal.takeIf { it !== wish })
                val first = found.firstOrNull()
                // A name that's an artist's, with no song of that name: the artist.
                val looksLikeArtist = wish.title.isBlank() && first != null && likeness(plain(first.title), plain(wish.query)) < 0.5 &&
                    first.artists.any { likeness(plain(it.name), plain(wish.query)) >= 0.8 }
                if (looksLikeArtist) playArtist(wish.copy(action = Action.PlayArtist, artist = wish.query)) ?: run {
                    others = found.drop(1).take(6); playWithRadio(first!!); reply(phrases.play, first)
                } else if (first == null) {
                    // Nothing by that name: perhaps it was an artist.
                    playArtist(wish) ?: phrases.nothingFound(wish.query.ifBlank { heard })
                } else {
                    others = found.drop(1).take(6)
                    playWithRadio(first)
                    LyraLog.say("playing: ${first.title} — ${first.artistLine}")
                    reply(phrases.play, first)
                }
            }
            Action.Another -> {
                val next = others.firstOrNull()
                if (next == null) {
                    phrases.noOther
                } else {
                    others = others.drop(1)
                    playWithRadio(next)
                    fill(phrases.another, next)
                }
            }
            Action.PlayArtist -> {
                val song = songNamedWithArtist(source, wish, literal, taste)
                if (song != null) {
                    others = emptyList()
                    playWithRadio(song)
                    LyraLog.say("playing: ${song.title} — ${song.artistLine} (asked as a song of ${wish.artist})")
                    fill(phrases.play, song)
                } else playArtist(wish) ?: phrases.noArtist(wish.artist.ifBlank { wish.query })
            }
            Action.Pause -> { if (player.engine.sound.value.playing) player.toggle(); reply(phrases.pause) }
            Action.Resume -> { if (!player.engine.sound.value.playing) player.toggle(); reply(phrases.resume) }
            Action.Next -> { player.next(); reply(phrases.next) }
            Action.Previous -> { player.previous(); reply(phrases.previous) }
            Action.VolumeUp, Action.VolumeDown, Action.VolumeSet -> {
                val base = musicVolume ?: player.engine.volume
                // A fifth of the way when no amount was said: a step that's heard.
                val step = (if (wish.amount > 0) wish.amount else 20) / 100f
                val v = when (wish.action) {
                    Action.VolumeSet -> (wish.amount.takeIf { it > 0 } ?: 50) / 100f
                    Action.VolumeUp -> base + step
                    else -> base - step
                }.coerceIn(0.02f, 1f)
                // Kept as the music's volume (her voice ducks it and gives it back) and as the listener's, for the bar.
                musicVolume = v
                settings.change { it.copy(volume = v) }
                val percent = "${kotlin.math.round(v * 100).toInt()} por ciento"
                LyraLog.say("volume: ${kotlin.math.round(base * 100).toInt()} -> ${kotlin.math.round(v * 100).toInt()} %")
                (wish.reply.takeIf { it.isNotBlank() && "{volumen}" in it } ?: phrases.volumeAt).replace("{volumen}", percent)
            }
            Action.Like -> {
                if (current == null) phrases.nothingPlaying else { library.setLiked(current, true); reply(phrases.liked, current) }
            }
            Action.WhatsPlaying -> if (current == null) phrases.nothingPlaying else fill(phrases.playing, current)
            Action.DailyMix -> {
                val mix = (forYou.state.value as? ForYouState.Ready)?.value?.mixes?.firstOrNull()
                if (mix == null) phrases.mixNotReady else { player.play(mix.tracks); reply(phrases.dailyMix) }
            }
            Action.Liked -> {
                val liked = library.shelf.value.liked
                if (liked.isEmpty()) phrases.noLiked else { player.shuffle(liked); reply(phrases.likedShuffled) }
            }
            Action.Playlist -> {
                val p = library.shelf.value.playlists.maxByOrNull { likeness(plain(it.title), plain(wish.query)) }
                if (p == null || p.tracks.isEmpty()) phrases.noPlaylist else { player.play(p.tracks); reply(phrases.playlist(p.title)) }
            }
            Action.Dj -> when {
                // "Pon el modo DJ", not yet answering her question: she greets and asks what they want today.
                wish.query.isBlank() && !now.askedMood -> { awaitMood(); phrases.askMood }
                else -> {
                    dj.start(wish.query.ifBlank { null })
                    // Her answer in her own words (Claude's, in her style), unless it names a song before one is chosen.
                    if (dj.state.value.trouble != null) phrases.djNeedsKey
                    else wish.reply.takeIf { it.isNotBlank() && "{" !in it } ?: phrases.djStarting
                }
            }
            Action.Nothing -> phrases.here
        }
        LyraLog.say("understood (${if (wish === literal) "rules" else "Claude"}): ${wish.action} \"${wish.title}\" \"${wish.artist}\" \"${wish.query}\"")
        if (wish.action != Action.Another) lastWish = wish
        return answer
    }

    /** [track] on now, and after it what goes with it (its radio on the catalogue), so "siguiente" has somewhere to go. */
    private suspend fun playWithRadio(track: Track) {
        player.play(listOf(track))
        _state.update { it.copy(track = track) }
        val radio = (source.upNext(track) as? Outcome.Ok)?.value?.tracks.orEmpty().filter { it.available && it.id != track.id }.take(25)
        // Only if the listener hasn't moved on meanwhile.
        if (radio.isNotEmpty() && player.playback.value.current?.id == track.id) player.addToQueue(radio)
    }

    /** How loud the loudest moment of [samples] is (20 ms at a time), 0 to 1. */
    private fun loudest(samples: FloatArray): Float {
        val window = EarRate / 50
        var best = 0.0
        var i = 0
        while (i + window <= samples.size) {
            var sum = 0.0
            for (k in i until i + window) sum += samples[k] * samples[k]
            best = maxOf(best, kotlin.math.sqrt(sum / window))
            i += window
        }
        return best.toFloat()
    }

    /** The artist a wish names, playing from their best known songs; what to say, or null if they weren't found. */
    private suspend fun playArtist(wish: Wish): String? {
        val artist = artistFor(source, wish) ?: return null
        val page = (source.artist(artist.id) as? Outcome.Ok)?.value ?: return null
        val songs = page.topTracks.filter { it.available }.ifEmpty { return null }
        player.play(songs)
        others = emptyList()
        _state.update { it.copy(track = songs.first()) }
        return wish.reply.takeIf { it.isNotBlank() && "{titulo}" !in it }?.replace("{artista}", page.artist.name) ?: phrases.artist(page.artist.name)
    }

    /** When she last spoke aloud or on her page: after three hours (or at the first words), she greets for the time of day. */
    @Volatile private var lastGreeted = 0L

    /**
     * [text], greeting for the time of day once in a while and only then: "Buenas noches, papacito." goes before her
     * first words of three hours; any greeting in her words after that (Claude's, in a DJ line) is taken out, so she
     * never says good night twice.
     */
    private fun greeted(text: String): String {
        if (text.isBlank()) return text
        val now = System.currentTimeMillis()
        val due = now - lastGreeted > 3 * 3_600_000L
        val greeting = Greeting
        val greets = greeting.containsMatchIn(text)
        return when {
            due -> { lastGreeted = now; if (greets) text else "${phrases.greeting()} $text" }
            greets -> text.replace(greeting, "").replaceFirstChar { it.uppercase() }
            else -> text
        }
    }

    private suspend fun say(said: String) {
        val text = greeted(phrases.varied(said))
        _state.update { it.copy(phase = Phase.Speaking, said = text) }
        LyraLog.say("says: \"$text\"")
        note(false, text)
        if (!settings.prefs.value.lyraSpeaks) return LyraLog.say("(not aloud: \"Que hable\" is off)")
        val audio = withContext(Dispatchers.IO) { runCatching { voice.speakToSamples(text) }.onFailure { LyraLog.failed("voice", it) }.getOrNull() }
        // Whether the voice chosen is the one that spoke; when ElevenLabs couldn't, Piper stood in, and the listener is told why.
        val elevenWanted = settings.prefs.value.lyraVoice == "elevenlabs" && eleven.ready
        _voiceNote.value = if (elevenWanted) eleven.lastTrouble?.let { elevenInWords(it) } else null
        if (elevenWanted && eleven.lastTrouble != null) LyraLog.say("ElevenLabs couldn't speak (${eleven.lastTrouble?.take(160)})${if (audio != null) ", Piper spoke instead" else ""}")
        if (audio == null) return LyraLog.say("no voice came: ${voiceTrouble()}")
        duck(0.25f)
        withContext(Dispatchers.IO) {
            runCatching { Speaker.play(audio) { _voiceLevel.value = it } }
                .onSuccess { LyraLog.say("spoke (%.1f s)".format(audio.samples.size.toFloat() / audio.rate)) }
                .onFailure { LyraLog.failed("speakers", it) }
        }
    }

    private val _voiceNote = MutableStateFlow<String?>(null)
    /** Why the ElevenLabs voice chosen didn't speak the last time (the computer's voice did), in the listener's words; null when it did. */
    val voiceNote: StateFlow<String?> = _voiceNote

    private fun elevenInWords(trouble: String): String = when {
        "paid_plan_required" in trouble || "HTTP 402" in trouble ->
            "Esa voz es de la biblioteca de ElevenLabs: con la cuenta gratis, ElevenLabs no deja usarla desde otras apps. Elige una de las voces de ElevenLabs (las primeras) o mejora tu plan. Mientras tanto habla la voz de tu equipo."
        "HTTP 401" in trouble -> "ElevenLabs no aceptó la clave para hablar (le falta el permiso de texto a voz). Mientras tanto habla la voz de tu equipo."
        "HTTP 404" in trouble -> "Esa voz ya no está en tu cuenta de ElevenLabs. Elige otra. Mientras tanto habla la voz de tu equipo."
        "quota" in trouble -> "Se acabaron los caracteres de este mes en ElevenLabs. Mientras tanto habla la voz de tu equipo."
        "HTTP" in trouble -> "ElevenLabs no pudo hablar (${trouble.substringBefore(':')}). Mientras tanto habla la voz de tu equipo."
        else -> "No hubo conexión con ElevenLabs. Mientras tanto habla la voz de tu equipo."
    }

    /** Why no voice came, as far as can be told. */
    private fun voiceTrouble(): String = when {
        settings.prefs.value.lyraVoice == "elevenlabs" && !eleven.ready && !piper.ready -> "no ElevenLabs key or voice, and Piper missing"
        settings.prefs.value.lyraVoice == "elevenlabs" && eleven.lastTrouble != null -> "ElevenLabs: ${eleven.lastTrouble}; Piper ${if (piper.ready) "also failed" else "missing"}"
        !piper.ready -> "Piper: ${piper.whyNot}"
        else -> "Piper gave nothing back"
    }

    private fun duck(level: Float) {
        if (musicVolume == null) musicVolume = player.engine.volume
        player.engine.volume = (musicVolume ?: 1f) * level
    }

    private fun unduck() {
        musicVolume?.let { player.engine.volume = it }
        musicVolume = null
    }

    /** A request typed on her page, done as if it had been said. */
    fun ask(text: String) {
        if (text.isBlank()) return
        working?.cancel()
        val mine = ++turn
        _state.value = LyraState(Phase.Thinking, heard = text)
        LyraLog.say("typed: \"$text\"")
        note(true, text)
        working = scope.launch(Dispatchers.Default) {
            try {
                say(act(text))
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                LyraLog.failed("handling the typed request", e)
            } finally {
                if (turn == mine) { unduck(); _state.update { it.copy(phase = Phase.Resting) } }
            }
        }
    }

    /** Says a sentence, to hear her voice from Settings. */
    fun testVoice() {
        LyraLog.say("voice test from Settings (voice: ${settings.prefs.value.lyraVoice})")
        working?.cancel()
        val mine = ++turn
        working = scope.launch(Dispatchers.Default) {
            try { say(phrases.hello) } finally { if (turn == mine) { unduck(); _state.update { it.copy(phase = Phase.Resting) } } }
        }
    }

    /** The voices on the listener's ElevenLabs account, by name; empty without a key or a connection. */
    /** Why ElevenLabs wouldn't list the voices, the last time it was asked; null when it did. */
    @Volatile var elevenTrouble: String? = null
        private set

    /** A voice on the listener's ElevenLabs account; [ownMade]: one of ElevenLabs' own, which any plan may use from another app. */
    data class ElevenVoice(val id: String, val name: String, val ownMade: Boolean)

    suspend fun elevenVoices(): List<ElevenVoice> = withContext(Dispatchers.IO) {
        val k = secrets.get(Secrets.ElevenLabs) ?: return@withContext emptyList()
        runCatching {
            http.newCall(okhttp3.Request.Builder().url("https://api.elevenlabs.io/v1/voices").header("xi-api-key", k).build()).execute().use { r ->
                if (!r.isSuccessful) {
                    val body = r.body?.string().orEmpty()
                    val said = Regex(""""message"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.get(1)
                    elevenTrouble = when {
                        "api_key_id_used_as_api_key" in body -> "Pegaste el ID de la clave, no la clave. La clave empieza por sk_ y ElevenLabs solo la muestra al crearla."
                        r.code == 401 && "missing_permissions" in body -> "A esa clave le falta el permiso para leer voces: actívalo en ElevenLabs."
                        else -> "ElevenLabs respondió ${r.code}: ${said ?: body.take(160)}"
                    }
                    LyraLog.say("ElevenLabs voices: HTTP ${r.code} ${said.orEmpty()}")
                    return@use emptyList()
                }
                elevenTrouble = null
                val voices = (kotlinx.serialization.json.Json.parseToJsonElement(r.body!!.string()) as kotlinx.serialization.json.JsonObject)["voices"] as? kotlinx.serialization.json.JsonArray
                voices.orEmpty().mapNotNull { v ->
                    val o = v as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                    val id = (o["voice_id"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
                    val name = (o["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: id
                    ElevenVoice(id, name, (o["category"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "premade")
                }.sortedBy { !it.ownMade }
            }
        }.onFailure { elevenTrouble = "No hubo conexión con ElevenLabs." }.getOrDefault(emptyList())
    }

    fun close() {
        hotkey.close()
        piper.close()
        ears?.close()
    }
}
