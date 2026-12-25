package app.shiny.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** How the listener has set Shiny up. */
data class Prefs(
    val volume: Float = 1f,
    /** Lower-bitrate streams, for a metered connection. */
    val dataSaver: Boolean = false,
    /** How the cover is printed on Now Playing: 0 as it is, then mono, halftone, ASCII, dither. */
    val cover: Int = 0,
    /** Whether the lyrics libraries are asked for words in time with the song. */
    val timedLyrics: Boolean = true,
    /** How many seconds one song overlaps the next; 0 for none. One of CrossfadeRules.Choices. */
    val crossfade: Int = 0,
    /** Automix DJ: each change of song planned live on the bar (tempi meeting halfway); off, the fixed crossfade. */
    val djAutomix: Boolean = true,
    /** How the words are drawn, numbered as on the phone: 0 Constellations, 1 Line, 2 Verse. */
    val lyricsStyle: Int = 0,
    /** Whether Apple Music is asked for artists' portraits, lettering and films (as on the phone, on by default). */
    val artistArt: Boolean = true,
    /** Whether a song's own film plays over its cover on Now Playing. */
    val songVideo: Boolean = true,
    /** DJ Lyra: whether Tab and Q held together call her. */
    val lyraOn: Boolean = true,
    /** Whether she answers aloud (or only on the widget). */
    val lyraSpeaks: Boolean = true,
    /** Her voice: "piper" on this computer, or "elevenlabs" with the listener's key. */
    val lyraVoice: String = "piper",
    /** The ElevenLabs voice chosen, by its id. */
    val lyraElevenVoice: String = "",
    /** The Claude model that understands her requests (with the listener's key). */
    val lyraModel: String = "claude-haiku-5-5",
    /** Whether her widget floats over every window (or she lives only inside Shiny). */
    val lyraWidget: Boolean = true,
    /** Where the widget stands: a corner or the middle of an edge (see LyraPlace). */
    val lyraPlace: String = "BottomRight",
    /** On which screen, counting from 0 (the main one). */
    val lyraScreen: Int = 0,
    /** The keys held together to talk to her, as Windows' key codes: Left Ctrl and F unless the listener chose others. */
    val lyraKeys: List<Int> = listOf(0xA2, 0x46),
    /** How she talks: "paisa" (Medellín's Spanish, with vos) or "neutral". */
    val lyraStyle: String = "paisa",
    /** How often she speaks in DJ mode: "poco" (only as a set begins), "normal", "mucho". */
    val lyraDjTalk: String = "normal",
    /** Whether the song that's on is shown in the listener's Discord profile (needs the Discord application connected). */
    val discordPresence: Boolean = false,
)

/** The listener's settings, in a file of their own beside the library; written a moment after each change. */
class Settings(private val scope: CoroutineScope, private val file: File) {
    private val _prefs = MutableStateFlow(read())
    val prefs: StateFlow<Prefs> = _prefs
    private var writing: Job? = null

    fun change(how: (Prefs) -> Prefs) {
        _prefs.update(how)
        writing?.cancel()
        writing = scope.launch(Dispatchers.IO) {
            delay(400)
            runCatching {
                file.parentFile?.mkdirs()
                val p = _prefs.value
                file.writeText(buildJsonObject { put("volume", p.volume); put("dataSaver", p.dataSaver); put("cover", p.cover); put("timedLyrics", p.timedLyrics); put("crossfade", p.crossfade); put("djAutomix", p.djAutomix); put("lyricsStyle", p.lyricsStyle); put("artistArt", p.artistArt); put("songVideo", p.songVideo)
                    put("lyraOn", p.lyraOn); put("lyraSpeaks", p.lyraSpeaks); put("lyraVoice", p.lyraVoice); put("lyraElevenVoice", p.lyraElevenVoice)
                    put("lyraModel", p.lyraModel); put("lyraWidget", p.lyraWidget); put("lyraPlace", p.lyraPlace); put("lyraScreen", p.lyraScreen)
                    put("lyraKeys", p.lyraKeys.joinToString(",")); put("lyraStyle", p.lyraStyle); put("lyraDjTalk", p.lyraDjTalk); put("discordPresence", p.discordPresence) }.toString())
            }
        }
    }

    private fun read(): Prefs = runCatching {
        val o = Json.parseToJsonElement(file.readText()) as JsonObject
        fun text(key: String) = (o[key] as? JsonPrimitive)?.content
        Prefs(
            volume = text("volume")?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f,
            dataSaver = text("dataSaver") == "true",
            cover = text("cover")?.toIntOrNull()?.coerceIn(0, 4) ?: 0,
            timedLyrics = text("timedLyrics") != "false",
            crossfade = text("crossfade")?.toIntOrNull()?.takeIf { it in app.shiny.desktop.audio.CrossfadeRules.Choices } ?: 0,
            djAutomix = text("djAutomix") != "false",
            lyricsStyle = text("lyricsStyle")?.toIntOrNull()?.takeIf { it in 0..2 } ?: 0,
            artistArt = text("artistArt") != "false",
            songVideo = text("songVideo") != "false",
            lyraOn = text("lyraOn") != "false",
            lyraSpeaks = text("lyraSpeaks") != "false",
            lyraVoice = text("lyraVoice")?.takeIf { it == "piper" || it == "elevenlabs" } ?: "piper",
            lyraElevenVoice = text("lyraElevenVoice").orEmpty(),
            lyraModel = text("lyraModel")?.takeIf { it == "claude-haiku-5-5" || it == "claude-opus-5-5" } ?: "claude-haiku-5-5",
            lyraWidget = text("lyraWidget") != "false",
            lyraPlace = text("lyraPlace") ?: "BottomRight",
            lyraScreen = text("lyraScreen")?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            lyraKeys = text("lyraKeys")?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.filter { it in 1..254 }?.distinct()?.takeIf { it.size in 1..3 } ?: listOf(0xA2, 0x46),
            lyraStyle = text("lyraStyle")?.takeIf { it == "paisa" || it == "neutral" } ?: "paisa",
            lyraDjTalk = text("lyraDjTalk")?.takeIf { it in setOf("poco", "normal", "mucho") } ?: "normal",
            discordPresence = text("discordPresence") == "true",
        )
    }.getOrDefault(Prefs())
}
