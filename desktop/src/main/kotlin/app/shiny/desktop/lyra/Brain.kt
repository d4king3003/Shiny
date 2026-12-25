package app.shiny.desktop.lyra

import app.aether.core.model.Artist
import app.aether.core.model.MediaKind
import app.aether.core.model.MusicSource
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.shiny.desktop.Taste
import app.shiny.desktop.artistKey
import app.shiny.desktop.plain
import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.messages.JsonOutputFormat
import com.anthropic.models.messages.MessageCreateParams
import com.anthropic.models.messages.OutputConfig
import com.anthropic.models.messages.StopReason
import com.anthropic.models.messages.ThinkingConfigDisabled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/*
 * What the listener asked Lyra for. Two ways to understand it: with the listener's Claude key, Claude reads what
 * Whisper heard (mistakes and all) beside the listener's artists and what's playing, and says what was meant, with
 * names put right ("Dragua Alejandro" is Rauw Alejandro); without a key, or with no connection, a handful of rules
 * for the plain requests. Either way she never says she didn't understand: she does the likeliest thing, and "otra"
 * gives the next likeliest.
 */

enum class Action { Play, PlayArtist, Pause, Resume, Next, Previous, VolumeUp, VolumeDown, VolumeSet, Another, Like, WhatsPlaying, DailyMix, Liked, Playlist, Dj, Nothing }

/**
 * What was asked for: what to do, and what with. [reply] may hold {titulo} and {artista}, filled in with what's found,
 * and {volumen}, the volume as it's left. [amount]: for the volume, in percent (how much to move it, or where to set it); 0 for none said.
 */
data class Wish(val action: Action, val title: String = "", val artist: String = "", val query: String = "", val reply: String = "", val amount: Int = 0)

/** A number of percent said in [t] ("20", "20 %", "veinte por ciento"); 0 when none. */
fun percentIn(t: String): Int {
    Regex("""(\d{1,3})""").find(t)?.let { return it.groupValues[1].toInt().coerceIn(0, 100) }
    val words = mapOf("cien" to 100, "noventa" to 90, "ochenta" to 80, "setenta" to 70, "sesenta" to 60, "cincuenta" to 50, "mitad" to 50,
        "cuarenta" to 40, "treinta" to 30, "veinte" to 20, "quince" to 15, "diez" to 10, "cinco" to 5)
    return words.entries.firstOrNull { Regex("""\b${it.key}\b""").containsMatchIn(t) }?.value ?: 0
}

/** What Lyra knows of the listener when she's asked: who they listen to, what's on, what they asked last. */
class Situation(
    val taste: Taste?,
    val playing: Track?,
    val lastWish: Wish?,
    val playlists: List<String>,
    /** Lyra has just asked, for her DJ mode, what kind of music they want today: a genre or mood said now is the answer. */
    val askedMood: Boolean = false,
)

interface Understanding {
    suspend fun understand(heard: String, now: Situation): Wish?
}

/** The plain requests, in Spanish, by rule: what works with no key and no connection. */
object Rules : Understanding {
    /**
     * Whether [text] says any of [phrases]: word for word, a word of five letters or more allowed one letter wrong
     * ("siguente" is "siguiente"), as Whisper writes what it isn't sure of.
     */
    private fun has(text: String, vararg phrases: String): Boolean {
        val said = text.split(' ').filter { it.isNotEmpty() }
        return phrases.any { phrase ->
            val want = phrase.split(' ')
            (0..said.size - want.size).any { i -> want.indices.all { k -> close(said[i + k], want[k]) } }
        }
    }

    private fun close(a: String, b: String) = a == b || (b.length >= 5 && kotlin.math.abs(a.length - b.length) <= 1 && editDistance(a, b) <= 1)

    /** [query] with any part of it that's near one of the listener's own artists put right ("rau alejandelo" → "rauw alejandro"). */
    fun towardsTaste(query: String, taste: app.shiny.desktop.Taste?): String {
        val names = taste?.artists?.take(40)?.map { plain(it.what.name) }.orEmpty()
        val words = query.split(' ').filter { it.isNotEmpty() }
        for (name in names) {
            val n = name.split(' ').size
            for (i in 0..words.size - n) {
                val part = words.subList(i, i + n).joinToString(" ")
                val near = likeness(part, name) >= 0.6 || (part.length >= 3 && sounds(part) == sounds(name) && sounds(name).length >= 2)
                if (part != name && part.length >= 3 && near) return (words.subList(0, i) + name + words.subList(i + n, words.size)).joinToString(" ")
            }
        }
        // Words run together or split apart ("ragualejando" for Rauw Alejandro): one to three words side by side,
        // without their spaces, against each name without its own.
        for (name in names) {
            val bare = name.replace(" ", "")
            if (bare.length < 5) continue
            for (k in 1..3) for (i in 0..words.size - k) {
                val part = words.subList(i, i + k).joinToString("")
                if (part.length >= 5 && part != bare && likeness(part, bare) >= 0.72) return (words.subList(0, i) + name + words.subList(i + k, words.size)).joinToString(" ")
            }
        }
        return query
    }

    override suspend fun understand(heard: String, now: Situation): Wish {
        // Lyra's own name, and the words around a request, aren't part of it.
        val t = plain(heard).replace(Regex("""[^\p{L}\p{N} ]"""), " ").replace(Regex("""\b(lyra|lira|dj|oye|hey|por favor|porfa)\b"""), " ").replace(Regex("""\s+"""), " ").trim()
        return when {
            t.isEmpty() -> Wish(Action.Nothing)
            has(t, "otra", "otra version", "esa no", "no esa", "la otra") -> Wish(Action.Another)
            has(t, "siguiente", "salta", "saltala", "pasala", "adelante", "next") -> Wish(Action.Next)
            has(t, "anterior", "regresa", "atras") -> Wish(Action.Previous)
            has(t, "pausa", "pausala", "para la musica", "detente", "deten", "callate", "silencio") -> Wish(Action.Pause)
            // "pon el volumen al 20", "baja el volumen a un 20 %": where to leave it; "sube un 20 %": how much to move it.
            has(t, "volumen") && Regex("""\b(al|a un|a una|en un|en el|a)\s+(\d|cien|noventa|ochenta|setenta|sesenta|cincuenta|cuarenta|treinta|veinte|quince|diez|cinco|la mitad)""").containsMatchIn(t) -> Wish(Action.VolumeSet, amount = percentIn(t))
            has(t, "sube", "mas fuerte", "mas alto") -> Wish(Action.VolumeUp, amount = percentIn(t))
            has(t, "baja", "mas bajo", "mas despacio", "mas suave") -> Wish(Action.VolumeDown, amount = percentIn(t))
            has(t, "me gusta", "guardala", "favorita") && !has(t, "pon", "ponme", "reproduce") -> Wish(Action.Like)
            has(t, "que suena", "que cancion es", "como se llama") -> Wish(Action.WhatsPlaying)
            has(t, "mezcla diaria", "mi mezcla", "algo para mi") -> Wish(Action.DailyMix)
            has(t, "modo dj", "cambia el ambiente", "cambiame el ambiente", "sorprendeme") -> Wish(Action.Dj)
            Regex("""\balgo (para|pa) (relajar|dormir|entrenar|estudiar|trabajar|bailar|la fiesta|animar)""").find(t) != null ->
                Wish(Action.Dj, query = t.substringAfter("algo "))
            has(t, "mis favoritas", "canciones que me gustan", "mis me gusta") -> Wish(Action.Liked)
            t in setOf("sigue", "continua", "dale", "play", "reproduce") -> Wish(Action.Resume)
            else -> {
                val playlist = now.playlists.firstOrNull { plain(it).length > 2 && plain(it) in t }
                if (playlist != null && has(t, "playlist", "lista")) return Wish(Action.Playlist, query = playlist)
                // "pon/ponme/reproduce/quiero escuchar … [de <artista>]": the rest is what to look for.
                // The verb first, however it came out ("pome", "pone", "ponme").
                val first = t.substringBefore(' ')
                val verb = listOf("pon", "ponme", "ponle", "pone", "reproduce", "toca", "escuchar", "play").any { first == it || (first.length >= 3 && editDistance(first, it) <= 1) }
                val rest = if (verb) t.substringAfter(' ', "") else t.replace(Regex("""^quiero (escuchar|oir)\s+"""), "")
                val asked = towardsTaste(rest.replace(Regex("""^(la )?(cancion|rola|tema)( (que se )?llama(da)?)?\s+"""), ""), now.taste)
                val artistOnly = Regex("""^(algo|musica|canciones) (de|del) (.+)$""").find(asked)
                // Just an artist's name ("Rauw Alejandro"), one of the listener's own: that artist.
                val ownArtist = now.taste?.artists?.take(40)?.map { it.what.name }?.firstOrNull { plain(it) == asked }
                when {
                    artistOnly != null -> Wish(Action.PlayArtist, artist = artistOnly.groupValues[3], query = artistOnly.groupValues[3])
                    ownArtist != null -> Wish(Action.PlayArtist, artist = ownArtist, query = ownArtist)
                    else -> Wish(Action.Play, query = asked)
                }
            }
        }
    }
}

/** Claude, with the listener's own key, for what the rules can't make out. */
class ClaudeUnderstanding(private val key: () -> String?, private val model: () -> String, private val voice: () -> String = { "" }) : Understanding {
    private var client: AnthropicClient? = null
    private var clientKey: String? = null

    /** The connection to Claude, for the DJ's sets; null without a key. */
    fun clientOrNull(): AnthropicClient? = client()

    private fun client(): AnthropicClient? {
        val k = key()?.takeIf { it.isNotBlank() } ?: return null
        if (client == null || clientKey != k) {
            client = AnthropicOkHttpClient.builder().apiKey(k).maxRetries(1).timeout(java.time.Duration.ofSeconds(12)).build()
            clientKey = k
        }
        return client
    }

    @Volatile private var warmAt = 0L

    /**
     * Opens the connection to Claude while the listener is still speaking (it's the secure handshake that made the
     * first request of a while take three seconds rather than one), by asking which model it is: no charge for that.
     * Done at most once a minute.
     */
    fun warm() {
        val now = java.lang.System.currentTimeMillis()
        if (now - warmAt < 60_000) return
        warmAt = now
        val c = client() ?: return
        val m = model()
        kotlin.concurrent.thread(name = "lyra-warm", isDaemon = true) { runCatching { c.models().retrieve(m) } }
    }

    override suspend fun understand(heard: String, now: Situation): Wish? = withContext(Dispatchers.IO) {
        val c = client() ?: return@withContext null
        val m = model()
        val context = buildString {
            appendLine("Transcripción (puede tener errores de oído): \"$heard\"")
            now.taste?.artists?.take(25)?.map { it.what.name }?.takeIf { it.isNotEmpty() }?.let { appendLine("Artistas que más escucha: ${it.joinToString(", ")}") }
            now.taste?.songs?.take(15)?.map { "${it.what.title} — ${it.what.artistLine}" }?.takeIf { it.isNotEmpty() }?.let { appendLine("Sus canciones más escuchadas: ${it.joinToString("; ")}") }
            now.playing?.let { appendLine("Sonando ahora: ${it.title} — ${it.artistLine}") }
            now.lastWish?.let { appendLine("Lo último que pidió: ${it.action} ${it.title} ${it.artist}".trim()) }
            if (now.askedMood) appendLine("Lyra acaba de preguntarle qué quiere escuchar hoy en el modo DJ. Si responde con un género, un ambiente o un estilo (\"urbano\", \"reggaetón\", \"algo en inglés\", \"cumbia\", \"lo que vos querás\"), es Dj con eso en query (vacío si la deja elegir a ella); si nombra una canción o un artista concretos, es Play o PlayArtist como siempre.")
            if (now.playlists.isNotEmpty()) appendLine("Sus playlists: ${now.playlists.joinToString(", ")}")
        }
        val params = MessageCreateParams.builder()
            .model(m)
            .maxTokens(400L)
            .system(System + "\n\nCómo hablas en reply:\n" + voice())
            .apply {
                // Haiku answers fastest with no thinking at all; Opus can't turn it off, so it thinks as little as it can.
                if (m.startsWith("claude-haiku")) thinking(ThinkingConfigDisabled.builder().build())
            }
            .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).format(JsonOutputFormat.builder().schema(Schema).build()).build())
            .addUserMessage(context)
            .build()
        val response = runCatching { c.messages().create(params) }.getOrNull() ?: return@withContext null
        if (response.stopReason().orElse(null) == StopReason.REFUSAL) return@withContext null
        val text = response.content().mapNotNull { b -> b.text().orElse(null)?.text() }.joinToString("")
        runCatching {
            val o = Json.parseToJsonElement(text) as JsonObject
            fun s(k: String) = (o[k] as? JsonPrimitive)?.content.orEmpty()
            Wish(Action.entries.firstOrNull { it.name == s("action") } ?: Action.Play, s("title"), s("artist"), s("query"), s("reply"),
                s("amount").toDoubleOrNull()?.toInt()?.coerceIn(0, 100) ?: 0)
        }.getOrNull()
    }

    private companion object {
        val System = """
Eres DJ Lyra, la DJ de voz de un reproductor de música. Te llega lo que un reconocedor de voz transcribió de lo que dijo el
oyente, en español, y suele tener errores: nombres de artistas y canciones escritos como suenan ("dragua alejandro" es
Rauw Alejandro, "carolce" es Karol G, "fei" puede ser Feid). Tu trabajo es decidir qué quiso pedir.

- Si la transcripción no parece un pedido (ruido, una sílaba suelta, palabras sin sentido como "La M"), usa action
  Nothing: el oyente pudo pulsar las teclas sin hablar.
- Si sí parece un pedido, nunca respondas que no entendiste: elige siempre lo más probable. Apóyate en los artistas y canciones que más escucha:
  si un nombre se parece a uno de ellos, casi seguro es ese.
- Muchas canciones que pide son en inglés, y el reconocedor las escribe como suenan dichas por un hispanohablante:
  "bili yin" es "Billie Jean", "esmels lai tin espirit" es "Smells Like Teen Spirit", "dimon de bilibers" es "Demons" de
  Imagine Dragons, "jotel california de los igols" es "Hotel California" de Eagles. Lee la transcripción en voz alta en tu
  cabeza y piensa qué título en inglés suena así, sobre todo cuando nombra a un artista de habla inglesa: busca entre
  las canciones conocidas de ESE artista la que suene parecido, y pon su título real en title.
- El artista que nombra manda: si dijo un artista, no lo cambies por otro (un "de X" mal escrito es X corregido, nunca un
  artista distinto). Si dijo "<título> de <artista>", es una canción (Play), aunque no reconozcas el título: deja el
  título tal como llegó y el artista corregido; PlayArtist es solo cuando no nombra ninguna canción.
- Corrige títulos y artistas a como se escriben en el catálogo ("yamado de emergencia" es "Llamado de Emergencia").
  Si solo dijo la canción, pon el artista si lo sabes.
- Nunca cambies la canción que pidió por otra distinta, aunque sea del mismo artista y más famosa: corrige cómo se
  escribe, no qué pidió. Si no reconoces el título, deja sus palabras tal como llegaron en title y en query: el
  catálogo sabe buscarlas.
- "la canción llamada X" puede querer decir que X es el título, o que el título empieza por "Llamado/Llamada"
  ("Llamado de Emergencia"): pon en query la frase completa tal como la dijo, y en title tu mejor lectura.
- action: Play (una canción concreta), PlayArtist (un artista, sin canción concreta), Pause, Resume, Next, Previous,
  VolumeUp, VolumeDown, VolumeSet (dejar el volumen en un nivel: "ponlo al 20 %", "baja el volumen a un 20 %"), Another (la anterior petición no era esa: otra opción), Like (guardar la que suena),
  WhatsPlaying, DailyMix (su mezcla diaria o "algo para mí"), Liked (sus canciones favoritas), Playlist (una de sus
  playlists, por su nombre en query), Dj (el modo DJ: que tú elijas y vayas cambiando el ambiente: "pon el modo DJ",
  "ponme algo para relajarme", "cámbiame el ambiente", "algo para entrenar", "sorpréndeme"; en query el ambiente que
  pidió, o vacío si solo pidió el modo DJ), Nothing (no pidió nada).
- amount: solo para el volumen, en por ciento. VolumeSet: el nivel final ("a un 20 %" → 20). VolumeUp/VolumeDown:
  cuánto moverlo ("súbele un 20 %" → 20); 0 si no dijo cuánto. "a/al N" es VolumeSet, "un N" sin "a" es mover. 0 en lo demás.
- query: lo que buscarías en el catálogo (título y artista corregidos, o el artista, o un estado de ánimo y género).
- reply: lo que Lyra dirá en voz alta, una frase corta (máximo 12 palabras), cálida, en español latino, sin emojis.
  Para Play usa {titulo} y {artista}, que se rellenan con lo que de verdad se encuentre: "Va, aquí tienes {titulo} de {artista}."
  Si no estás segura de cuál era, dilo con naturalidad: "Creo que es {titulo} de {artista}; si no, dime otra."
  Nunca escribas en reply el nombre de una canción o un artista: solo {titulo} y {artista}, porque el catálogo puede
  encontrar otra cosa. Para el volumen usa {volumen} ("Listo, volumen al {volumen}."), nunca un número tuyo.
- Usa cadenas vacías para lo que no aplique.
""".trimIndent()

        val Schema: JsonOutputFormat.Schema = JsonOutputFormat.Schema.builder()
            .putAdditionalProperty("type", JsonValue.from("object"))
            .putAdditionalProperty("properties", JsonValue.from(mapOf(
                "action" to mapOf("type" to "string", "enum" to Action.entries.map { it.name }),
                "title" to mapOf("type" to "string"),
                "artist" to mapOf("type" to "string"),
                "query" to mapOf("type" to "string"),
                "reply" to mapOf("type" to "string"),
                "amount" to mapOf("type" to "integer"),
            )))
            .putAdditionalProperty("required", JsonValue.from(listOf("action", "title", "artist", "query", "reply", "amount")))
            .putAdditionalProperty("additionalProperties", JsonValue.from(false))
            .build()
    }
}

/**
 * The songs a wish could mean, the likeliest first: the catalogue's answers to it, scored by how close their title and
 * artist are to what was asked, whether the listener already listens to that artist or that song, and whether they're
 * the song itself (a live take, karaoke or a cover counts less, unless that's what was asked for).
 */
suspend fun candidates(source: MusicSource, wish: Wish, taste: Taste?, alsoMeant: Wish? = null): List<Track> {
    // Every reading of the request (Claude's, and the listener's words as they came), each asked of the catalogue.
    val readings = listOfNotNull(wish, alsoMeant?.takeIf { it.action == Action.Play && it.query.isNotBlank() })
    val queries = readings.map { w -> w.query.ifBlank { listOf(w.title, w.artist).filter { it.isNotBlank() }.joinToString(" ") } }.filter { it.isNotBlank() }
    if (queries.isEmpty()) return emptyList()
    // "<title> de <artist>" with the artist misheard ("de emergencia de fake"): the title alone is asked too, and the
    // listener's own artists decide among its answers.
    val titleOnly = if (wish.title.isBlank() && wish.artist.isBlank()) plain(queries.first()).substringBeforeLast(" de ", "").takeIf { it.length >= 3 } else null
    val asks = (queries + listOfNotNull(titleOnly)).distinct()
    // Where the catalogue put each song in its answers: its own sense of what's meant (relevance and how well known).
    val rank = HashMap<String, Int>()
    val tracks = ArrayList<Track>()
    for ((n, q) in asks.withIndex()) {
        val results = (source.search(q) as? Outcome.Ok)?.value
        val answers = results?.items.orEmpty().filterIsInstance<Track>().filter { it.available }
        answers.forEachIndexed { i, t ->
            rank[t.id.value] = minOf(rank[t.id.value] ?: Int.MAX_VALUE, i)
            if (tracks.none { it.id == t.id }) tracks += t
        }
        // The first reading asked again among songs only: the top answer is often the music video, whose intro puts
        // the words out of time, and the song itself may not be among the mixed answers at all. (YouTube Music's
        // songs filter, known by its id, "EgWKAQII…", not by its label.)
        if (n == 0) results?.filters?.firstOrNull { it.key.startsWith("EgWKAQII") }?.let { songs ->
            // Added after the mixed answers, never ahead of them: they're there for the song's own version (a song
            // outranks its video), not to change which song the catalogue thinks was meant.
            (source.search(q, songs) as? Outcome.Ok)?.value?.items.orEmpty().filterIsInstance<Track>().filter { it.available }.take(5).forEachIndexed { i, t ->
                if (tracks.none { it.id == t.id }) { rank[t.id.value] = 3 + i; tracks += t }
            }
        }
    }
    val mine = taste?.artists?.take(40)?.map { artistKey(it.what) }?.toSet().orEmpty()
    val heard = taste?.heard.orEmpty()
    val wantTitles = (readings.map { plain(it.title) } + queries.map { plain(it) } + listOfNotNull(titleOnly)).filter { it.isNotEmpty() }.distinct()
    val wantArtist = plain(readings.firstNotNullOfOrNull { it.artist.takeIf { a -> a.isNotBlank() } }.orEmpty())
    val oddVersion = Regex("""\b(live|en vivo|karaoke|cover|instrumental|sped up|slowed|remix|8d)\b""")
    val askedOdd = queries.any { oddVersion.containsMatchIn(plain(it)) }
    fun score(t: Track): Double {
        var s = 0.0
        // How close the title is to the closest reading of what was asked.
        s += 3.0 * wantTitles.maxOf { likeness(plain(t.title), it) }
        if (wantArtist.isNotEmpty()) s += 2.0 * (t.artists.maxOfOrNull { likeness(plain(it.name), wantArtist) } ?: 0.0)
        // The catalogue's own order: its first answers are the likelier and the better known.
        val r = rank[t.id.value] ?: 99
        if (r < 8) s += 1.5 * (1.0 - r / 8.0)
        if (t.artists.any { artistKey(it) in mine }) s += 0.6
        if (t.id.value in heard) s += 0.4
        // A song, not a video about one, an episode or a clip.
        if (t.kind == MediaKind.SONG) s += 0.3 else s -= 1.0
        if (!askedOdd && oddVersion.containsMatchIn(plain(t.title))) s -= 1.2
        return s
    }
    return tracks.map { it to score(it) }.sortedByDescending { it.second }.map { it.first }.distinctBy { plain(it.title) + "|" + plain(it.artistLine) }
}

/**
 * "<something> de <artist>" that was taken for the artist alone ("Scrip de Radiohead" is "Creep"): the catalogue is asked
 * for the song, and one of that artist's songs that answers is the one meant. Null when nothing but the artist was named.
 */
suspend fun songNamedWithArtist(source: MusicSource, wish: Wish, literal: Wish, taste: Taste?): Track? {
    val asked = plain(literal.takeIf { it.action == Action.Play }?.query.orEmpty())
    val title = asked.substringBeforeLast(" de ", "")
    // "con alguna canción de Bad Bunny" names no song.
    val named = title.replace(Regex("""\b(con|alguna|algun|algo|una|unas|un|cancion|canciones|musica|tema|temas|rola|rolas|la|el|las|los|pon|ponme|de|del)\b"""), " ").trim()
    if (named.length < 3 || wish.artist.isBlank()) return null
    val reading = Wish(Action.Play, title = title, artist = wish.artist, query = "$title ${wish.artist}")
    return candidates(source, reading, taste, alsoMeant = literal).firstOrNull { t -> t.artists.any { likeness(plain(it.name), plain(wish.artist)) >= 0.8 } }
}

/** The artist a wish names, from the catalogue. */
suspend fun artistFor(source: MusicSource, wish: Wish): Artist? {
    val name = wish.artist.ifBlank { wish.query }.ifBlank { return null }
    val items = (source.search(name) as? Outcome.Ok)?.value?.items.orEmpty()
    val want = plain(name)
    fun near(n: String) = likeness(plain(n), want) >= 0.5 || sounds(n) == sounds(name)
    items.filterIsInstance<Artist>().filter { near(it.name) }.maxByOrNull { likeness(plain(it.name), want) }?.let { return it }
    // No artist by that name among the answers: the one most of the songs found are by, if it sounds like it.
    val byArtist = items.filterIsInstance<Track>().flatMap { it.artists }.filter { it.id != null && near(it.name) }
    val best = byArtist.groupingBy { it.id }.eachCount().maxByOrNull { it.value }?.key ?: return null
    return byArtist.first { it.id == best }.let { Artist(it.id!!, it.name) }
}

/**
 * How alike two names are, 0 to 1: the share of one's words found in the other, and how close the whole is
 * letter by letter (so "rawu alejando" is still near "rauw alejandro").
 */
fun likeness(a: String, b: String): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    if (a == b) return 1.0
    val wa = a.split(' ').filter { it.isNotEmpty() }
    val wb = b.split(' ').filter { it.isNotEmpty() }.toSet()
    val words = wa.count { w -> wb.any { it == w || (w.length > 3 && it.length > 3 && editDistance(it, w) <= 1) } }.toDouble() / maxOf(wa.size, wb.size)
    val letters = 1.0 - editDistance(a, b).toDouble() / maxOf(a.length, b.length)
    // One inside the other counts for as much of it as it covers: "emergencia" is only part of "llamado de emergencia".
    val within = if (a.contains(b) || b.contains(a)) 0.85 * minOf(1.0, minOf(a.length, b.length).toDouble() / maxOf(a.length, b.length) / 0.6) else 0.0
    return maxOf(words, letters, within)
}

/**
 * How a name sounds, roughly, as a string of its consonants with the ones the ear mixes up made one: "Feid" and
 * "fate" are both "ft", "Rauw" and "rau" both "r". Used only against the listener's own artists, where a near
 * sound almost surely is the one they meant.
 */
fun sounds(name: String): String {
    val s = plain(name).replace(Regex("[^a-z ]"), "")
        .replace("qu", "k").replace("ll", "y").replace("ch", "x").replace("sh", "x")
        .replace(Regex("c(?=[ei])"), "s").replace('c', 'k').replace('z', 's').replace('v', 'b').replace('d', 't').replace('g', 'k')
        .replace("h", "").replace("w", "").replace(" ", "")
    return s.filter { it !in "aeiouy" }.replace(Regex("(.)\\1+"), "$1")
}

fun editDistance(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    var cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
        cur[0] = i
        for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        val t = prev; prev = cur; cur = t
    }
    return prev[b.length]
}
