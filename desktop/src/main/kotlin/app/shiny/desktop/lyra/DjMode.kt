package app.shiny.desktop.lyra

import app.aether.core.model.MusicSource
import app.aether.core.model.Track
import app.shiny.desktop.Library
import app.shiny.desktop.Player
import app.shiny.desktop.Settings
import app.shiny.desktop.plain
import app.shiny.desktop.tasteOf
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.ThinkingConfigDisabled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDateTime

/*
 * Lyra's DJ mode, as a radio host would do it: she plays sets of five or six songs with a mood of their own, half from
 * the listener's own artists and half new to them, and changes the mood every twenty minutes or so (or when asked:
 * "algo para relajarme"). She says a line as a set begins, over the first seconds of its first song, and now and then
 * one about a song, as often as the listener chose (poco, normal, mucho). Claude chooses the songs and writes the
 * lines; the catalogue finds them, and a song it can't find is left out, with its line, so she never names a song that
 * isn't the one playing. Playing anything else ends the mode.
 */

/** What the DJ is doing: on or off, the mood of the set now, and whether the next set is being chosen. */
data class DjState(
    val on: Boolean = false,
    val theme: String = "",
    val planning: Boolean = false,
    val trouble: String? = null,
    /** The mood the listener asked for (as asked), while its sets play; null when she chooses. */
    val mood: String? = null,
)

/** A set: its mood, its songs as the catalogue found them, and what she says before each (by the song's id). */
class DjSet(val theme: String, val tracks: List<Track>, val lines: Map<String, String>)

class DjMode(
    private val scope: CoroutineScope,
    private val source: MusicSource,
    private val player: Player,
    private val library: Library,
    private val settings: Settings,
    private val claude: ClaudeUnderstanding,
    private val style: () -> String,
    /** Her voice made ready ahead of time, so a line starts as its song does. */
    private val voiceFor: suspend (String) -> SpokenAudio?,
    /** Says a line over the music (ducked), when she isn't busy with the listener. */
    private val speakAside: suspend (String, SpokenAudio?) -> Unit,
    /** Her pet names spread out over a line (Claude leans on one). */
    private val vary: (String) -> String = { it },
) {
    private val _state = MutableStateFlow(DjState())
    val state: StateFlow<DjState> = _state

    /** The songs the DJ put in the queue: a song that isn't one of them means the listener took over. */
    private val mine = HashSet<String>()
    /** What she'll say as a song begins, by its id; and which of those open a set (always said). */
    private val lines = HashMap<String, String>()
    private val opens = HashSet<String>()
    /** Songs already played in the mode, never chosen twice. */
    private val played = HashSet<String>()
    private val playedNames = ArrayList<String>()
    /** The moods so far, the latest last, and when the one now began. */
    private val themes = ArrayList<String>()
    private var themeSince = 0L
    /** A line's voice, made while the song before it plays. */
    private var ready: Pair<String, SpokenAudio?>? = null
    private var watching: Job? = null
    private var planning: Job? = null
    /** Songs into the current set; how many of its songs she has spoken over. */
    private var lastIndex = -1

    /** Starts the mode (or, if it's on, a new set at once) with [mood] if the listener asked for one. */
    /** The mood being chosen now, so the same request made again meanwhile (a double click) isn't asked twice. */
    private var choosing: String? = null

    fun start(mood: String? = null) {
        if (planning?.isActive == true && choosing == (mood ?: "")) return
        if (claude.clientOrNull() == null) {
            _state.value = DjState(trouble = "El modo DJ necesita tu clave de Claude (Ajustes → DJ Lyra).")
            return
        }
        planning?.cancel()
        choosing = mood ?: ""
        // Lit at once on her page, before the set is chosen: the press is seen to have been taken.
        _state.update { it.copy(on = true, planning = true, trouble = null, mood = mood) }
        LyraLog.say("dj: start${mood?.let { " ($it)" }.orEmpty()}")
        planning = scope.launch(Dispatchers.Default) {
            val set = plan(mood, first = true)
            if (set == null || set.tracks.isEmpty()) {
                _state.update { it.copy(on = false, planning = false, trouble = "No pude armar la tanda: revisa la conexión y prueba otra vez.") }
                return@launch
            }
            remember(set)
            player.play(set.tracks)
            _state.update { it.copy(planning = false) }
            watch()
        }
    }

    fun stop() {
        if (!_state.value.on) return
        LyraLog.say("dj: stop")
        planning?.cancel(); watching?.cancel()
        mine.clear(); lines.clear(); opens.clear(); ready = null; lastIndex = -1
        _state.value = DjState()
    }

    /** A set chosen, put in the mode's memory: its songs, its lines and its mood. */
    fun remember(set: DjSet) {
        set.tracks.forEach { mine += it.id.value; played += key(it); playedNames += "${it.title} — ${it.artistLine}" }
        lines.putAll(set.lines)
        set.tracks.firstOrNull()?.let { opens += it.id.value }
        themes += set.theme
        themeSince = System.currentTimeMillis()
        _state.update { it.copy(theme = set.theme) }
        LyraLog.say("dj: set \"${set.theme}\": ${set.tracks.joinToString("; ") { "${it.title} — ${it.artistLine}" }}")
    }

    /** Follows the queue: a line as a song begins, the next set before this one runs out, and the end when the listener takes over. */
    private fun watch() {
        watching?.cancel()
        watching = scope.launch(Dispatchers.Default) {
            player.playback.collect { p ->
                val current = p.current ?: return@collect
                if (current.id.value !in mine) { stop(); return@collect }
                if (p.index == lastIndex) return@collect
                lastIndex = p.index
                val id = current.id.value
                val line = lines.remove(id)?.takeIf { id in opens || shouldTalk(p.index) }
                if (line != null) {
                    val audio = ready?.takeIf { it.first == line }?.second
                    ready = null
                    scope.launch {
                        // Over the song's first seconds, once it's sounding.
                        val waited = System.currentTimeMillis()
                        while (!(player.engine.sound.value.playing && player.engine.sound.value.positionMs > 300) && System.currentTimeMillis() - waited < 10_000) kotlinx.coroutines.delay(100)
                        speakAside(line, audio)
                    }
                }
                // The next song's line made ready now, while this one plays.
                p.queue.getOrNull(p.index + 1)?.let { next ->
                    val nextLine = lines[next.id.value]?.takeIf { next.id.value in opens || shouldTalk(p.index + 1) }
                    if (nextLine != null) scope.launch { ready = nextLine to voiceFor(nextLine) }
                }
                // Two songs before the end of the queue, the next set is chosen and put after it.
                if (p.index >= p.queue.size - 2 && planning?.isActive != true) {
                    planning = scope.launch(Dispatchers.Default) {
                        _state.update { it.copy(planning = true) }
                        val set = plan(null, first = false)
                        if (set != null && set.tracks.isNotEmpty() && _state.value.on) { remember(set); player.addToQueue(set.tracks) }
                        _state.update { it.copy(planning = false) }
                    }
                }
            }
        }
    }

    /** How often she speaks over a song inside a set: poco never, normal one song in three, mucho every other. */
    private fun shouldTalk(index: Int): Boolean = when (settings.prefs.value.lyraDjTalk) {
        "poco" -> false
        "mucho" -> index % 2 == 0
        else -> index % 3 == 0
    }

    // A song and its versions ("Impaciente" and "Impaciente (Remix)") are one.
    private fun key(t: Track) = plain(t.title).substringBefore(" (").substringBefore(" - ").trim() + "|" + plain(t.artists.firstOrNull()?.name.orEmpty())

    /** The next set: Claude chooses its mood and songs; the catalogue finds them. */
    suspend fun plan(mood: String?, first: Boolean): DjSet? = withContext(Dispatchers.IO) {
        val c = claude.clientOrNull() ?: return@withContext null
        val shelf = library.shelf.value
        val taste = tasteOf(shelf)
        val recent = shelf.history.sortedByDescending { it.at }.take(15).map { "${it.track.title} — ${it.track.artistLine}" }
        val now = LocalDateTime.now()
        val minutes = if (themes.isEmpty()) 0 else ((System.currentTimeMillis() - themeSince) / 60_000).toInt()
        val context = buildString {
            appendLine("Hora: ${now.hour}:${"%02d".format(now.minute)}, ${now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.forLanguageTag("es"))}.")
            if (first) appendLine("Es la primera tanda: el oyente acaba de encender el modo DJ.")
            mood?.takeIf { it.isNotBlank() }?.let { appendLine("El oyente pidió: \"$it\". La tanda es eso, y empieza ya.") }
            if (themes.isNotEmpty()) appendLine("Ambientes que ya sonaron (el último es el de ahora, hace $minutes minutos): ${themes.takeLast(4).joinToString(" → ")}")
            taste.artists.take(25).map { it.what.name }.takeIf { it.isNotEmpty() }?.let { appendLine("Artistas que más escucha: ${it.joinToString(", ")}") }
            taste.songs.take(12).map { "${it.what.title} — ${it.what.artistLine}" }.takeIf { it.isNotEmpty() }?.let { appendLine("Sus canciones más escuchadas: ${it.joinToString("; ")}") }
            if (recent.isNotEmpty()) appendLine("Lo último que escuchó: ${recent.joinToString("; ")}")
            if (playedNames.isNotEmpty()) appendLine("Ya sonaron en este rato: ${playedNames.takeLast(30).joinToString("; ")}")
        }
        val m = settings.prefs.value.lyraModel
        val params = MessageCreateParams.builder()
            .model(m)
            .maxTokens(1200L)
            .system(Prompt + "\n\nCómo hablas:\n" + style())
            .apply { if (m.startsWith("claude-haiku")) thinking(ThinkingConfigDisabled.builder().build()) }
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).format(JsonOutputFormat.builder().schema(Schema).build()).build())
            .addUserMessage(context)
            .build()
        val t0 = System.nanoTime()
        val response = runCatching { c.messages().create(params) }.onFailure { LyraLog.failed("dj plan", it) }.getOrNull() ?: return@withContext null
        if (response.stopReason().orElse(null) == StopReason.REFUSAL) return@withContext null
        val text = response.content().mapNotNull { b -> b.text().orElse(null)?.text() }.joinToString("")
        val o = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return@withContext null
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.content.orEmpty()
        val theme = o.s("theme").ifBlank { "Tanda" }
        val intro = o.s("intro")
        val wanted = (o["songs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { Triple(it.s("title"), it.s("artist"), it.s("line")) }
        LyraLog.say("dj: Claude chose \"$theme\" in %.1f s: ${wanted.joinToString("; ") { "${it.first} — ${it.second}" }}".format((System.nanoTime() - t0) / 1e9))
        // Each artist asked of the catalogue at once. Claude's song, when the catalogue has it by that artist; otherwise one
        // of the artist's own best-known songs not heard lately (Claude knows artists far better than it knows titles).
        // Live recordings and the like aren't what a set is made of, unless Claude named one.
        val odd = Regex("""\b(en vivo|live|desde|unplugged|acustico|remix|sped up|slowed)\b""")
        val heardLately = recent.map { plain(it.substringBefore(" — ")).substringBefore(" (") }.toSet()
        val taken = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val found = wanted.map { (title, artist, line) ->
            async {
                val named = title.takeIf { it.isNotBlank() }?.let { t ->
                    candidates(source, Wish(Action.Play, title = t, artist = artist, query = "$t $artist"), taste).firstOrNull { s ->
                        likeness(plain(s.title), plain(t)) >= 0.6 && s.artists.any { likeness(plain(it.name), plain(artist)) >= 0.7 }
                    }
                }?.takeIf { key(it) !in played && taken.add(key(it)) }
                val song = named ?: artistFor(source, Wish(Action.PlayArtist, artist = artist, query = artist))?.let { a ->
                    val page = (source.artist(a.id) as? app.aether.core.model.Outcome.Ok)?.value
                    page?.topTracks.orEmpty().filter { it.available && !odd.containsMatchIn(plain(it.title)) && key(it) !in played && plain(it.title).substringBefore(" (") !in heardLately }
                        .take(8).shuffled().firstOrNull { taken.add(key(it)) }
                }
                song?.let { Triple(it, line, named != null) }
            }
        }.awaitAll().filterNotNull()
        if (found.isEmpty()) return@withContext null
        LyraLog.say("dj: found ${found.size}: ${found.joinToString("; ") { "${it.first.title} — ${it.first.artistLine}${if (it.third) "" else " (by artist)"}" }}")
        // As said aloud: the title without what's in brackets ("Corazón Roto pt. 3", not "... (con JHAYCO y Ryan Castro)").
        fun spoken(t: Track) = t.title.substringBefore(" (").substringBefore(" [").trim()
        // Every song and artist Claude might name by mistake: one it named that isn't the one playing is put right.
        val mentionable = (wanted.map { it.first } + playedNames.map { it.substringBefore(" — ") } + taste.songs.take(30).map { it.what.title })
            // Capitalised as titles are, and not a common word ("Solo", "Toda"): a sentence's own words are left alone.
            .map { it.substringBefore(" (").trim() }.filter { it.length >= 6 || " " in it }.distinct().sortedByDescending { it.length }
        val artistsNamed = (wanted.map { it.second } + taste.artists.take(30).map { it.what.name }).filter { it.length >= 3 }.distinct().sortedByDescending { it.length }
        fun fill(s: String, t: Track): String {
            var out = s.replace("{titulo}", spoken(t)).replace("{artista}", t.artists.firstOrNull()?.name.orEmpty())
            mentionable.filter { !it.equals(spoken(t), ignoreCase = true) }.forEach { other ->
                out = out.replace(Regex("""\b${Regex.escape(other)}\b"""), spoken(t))
            }
            // "Arrancamos con Gasolina de Daddy Yankee" when the song is POKITO: a capitalised name right before
            // "de <someone>" is a song's title, and it becomes the one that plays.
            val artistName = t.artists.firstOrNull()?.name.orEmpty()
            out = TitleBeforeArtist.replace(out) { m ->
                val said = m.groupValues[2].trim()
                val isArtist = artistsNamed.any { it.equals(said, ignoreCase = true) } || t.artists.any { it.name.equals(said, ignoreCase = true) }
                if (isArtist || said.equals(spoken(t), ignoreCase = true)) m.value else m.groupValues[1] + spoken(t)
            }
            artistsNamed.filter { a -> t.artists.none { plain(it.name) == plain(a) } }.forEach { other ->
                out = out.replace(Regex("""\b${Regex.escape(other)}\b""", RegexOption.IGNORE_CASE), t.artists.firstOrNull()?.name.orEmpty())
            }
            return out
        }
        val lines = HashMap<String, String>()
        found.forEachIndexed { i, (t, line, _) ->
            val said = if (i == 0) intro.ifBlank { line } else line
            if (said.isNotBlank()) lines[t.id.value] = vary(fill(said, t))
        }
        DjSet(theme, found.map { it.first }, lines)
    }

    internal companion object {
        /** A capitalised name after a word that brings a song in ("con", "pongo", "suena"…), followed by "de <Someone>". */
        val TitleBeforeArtist = Regex("""(\b(?:con|pongo|suena|sonando|va|llega|toca|escuchá|escucha|tenés|tienes|traigo)\s+)(\p{Lu}[\p{L}\p{N}'’!¡?¿.& ]{0,40}?)(?=\s+de\s+\p{Lu})""")

        val Prompt = """
Eres DJ Lyra, la DJ de un reproductor de música, como una locutora de radio que conoce al oyente. Armas la siguiente
tanda de canciones y escribes lo que dirás entre ellas.

- Una tanda tiene un ambiente (theme): 2 a 4 palabras en español, para mostrar en pantalla ("Urbano tranqui",
  "Para relajarte", "Clásicos en inglés", "Energía de mañana").
- Si el oyente pidió algo, la tanda es eso. Si no, sigue el ambiente de ahora mientras lleve menos de unos 20 minutos;
  después cámbialo con sentido: según la hora (más calma de noche, más energía en la mañana y la tarde), y a veces un
  contraste con lo que viene escuchando (si viene muy en inglés, algo urbano en español; si viene muy movido, algo suave).
- songs: 6 entradas, cada una un artista distinto (artist, exacto como está en las plataformas) que encaje con el
  ambiente. Mitad artistas que el oyente escucha, mitad artistas nuevos para el oyente que encajen con su gusto. title:
  una canción de ese artista que encaje con el ambiente, SOLO si estás totalmente segura de que existe con ese título;
  si dudas, déjalo vacío y el reproductor elige una de las conocidas de ese artista. Nunca una canción de "Lo último que
  escuchó" ni de "Ya sonaron". Ordénalas para que fluyan.
- intro: lo que dices al empezar la tanda, 10 a 25 palabras: el ambiente y por qué, hablándole al oyente
  ("Venís muy en inglés hoy, así que te cambio a algo más urbano. Arrancamos con {titulo} de {artista}.").
  No saludes con buenos días, tardes o noches: el saludo lo pone ella aparte, una sola vez. Si el ambiente sigue igual que la tanda anterior, no lo expliques otra vez:
  algo corto para seguir.
- line de cada canción: una frase de 6 a 14 palabras que dirías al empezar esa canción, como en la radio. Escribe
  siempre {titulo} y {artista}, nunca los nombres: la canción puede ser otra de ese artista. Habla del artista, del
  ambiente o de por qué se la pones; nada de datos de la canción. La line de la primera va vacía (para ella está intro).
- En intro y en line nunca nombres una canción ni un artista con su nombre: solo {titulo} y {artista}.
- Español latino, sin emojis, nada de listas ni de comillas.
""".trimIndent()

        val Schema: JsonOutputFormat.Schema = JsonOutputFormat.Schema.builder()
            .putAdditionalProperty("type", JsonValue.from("object"))
            .putAdditionalProperty("properties", JsonValue.from(mapOf(
                "theme" to mapOf("type" to "string"),
                "intro" to mapOf("type" to "string"),
                "songs" to mapOf(
                    "type" to "array",
                    "items" to mapOf(
                        "type" to "object",
                        "properties" to mapOf("title" to mapOf("type" to "string"), "artist" to mapOf("type" to "string"), "line" to mapOf("type" to "string")),
                        "required" to listOf("title", "artist", "line"),
                        "additionalProperties" to false,
                    ),
                ),
            )))
            .putAdditionalProperty("required", JsonValue.from(listOf("theme", "intro", "songs")))
            .putAdditionalProperty("additionalProperties", JsonValue.from(false))
            .build()
    }
}
