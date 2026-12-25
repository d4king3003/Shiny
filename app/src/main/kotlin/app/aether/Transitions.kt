package app.aether

import android.content.Context
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import app.aether.mix.CurvePoint
import app.aether.mix.DjMix
import app.aether.mix.EqMove
import app.aether.mix.FilterMove
import app.aether.mix.Transition
import app.aether.mix.TransitionStyle
import app.aether.mix.VolumeCurve
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File

/**
 * The transitions the listener shaped between songs of their playlists (and Automix's), as on the computer: for each
 * playlist, whether it's mixed ("Mixear") and its transitions from one song to the next, by "fromId>toId". Kept in one
 * small file of the app's own; the player asks for the one between two songs as it comes to them.
 */
class Transitions(context: Context, private val scope: CoroutineScope) {
    /** One playlist's: whether it's mixed, and its transitions. */
    data class Mix(val mixing: Boolean = true, val pairs: Map<String, Transition> = emptyMap())

    private val file = File(context.filesDir, "transitions.json")
    private val _all = MutableStateFlow(migrated(context, read()))
    /** Every playlist's, by its id. */
    val all: StateFlow<Map<Long, Mix>> = _all
    private val _changed = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    /** Each time anything changes (the player looks again). */
    val changed: SharedFlow<Unit> = _changed
    private var writing: Job? = null

    fun of(playlist: Long): Mix = _all.value[playlist] ?: Mix()

    fun between(playlist: Long, a: Track, b: Track): Transition? = of(playlist).pairs["${a.id.value}>${b.id.value}"]

    /** The transition between two songs in any playlist that's mixed (the player knows songs, not playlists). */
    fun between(a: MediaId, b: MediaId): Transition? = _all.value.values.firstNotNullOfOrNull { m -> m.pairs["${a.value}>${b.value}"]?.takeIf { m.mixing } }

    val any: Boolean get() = _all.value.values.any { it.mixing && it.pairs.isNotEmpty() }

    fun set(playlist: Long, a: Track, b: Track, t: Transition?) = change(playlist) { m ->
        val key = "${a.id.value}>${b.id.value}"
        m.copy(pairs = if (t == null) m.pairs - key else m.pairs + (key to t))
    }

    fun setMixing(playlist: Long, on: Boolean) = change(playlist) { it.copy(mixing = on) }

    /** A playlist's transitions all at once, as the computer's sync says (null: none at all). */
    fun replace(playlist: Long, mix: Mix?) {
        _all.update { if (mix == null) it - playlist else it + (playlist to mix) }
        _changed.tryEmit(Unit)
        writing?.cancel()
        writing = scope.launch(Dispatchers.IO) { kotlinx.coroutines.delay(300); runCatching { file.writeText(write(_all.value)) } }
    }

    /** Takes away Automix's (the listener's own stay); answers how many. */
    fun clearAutomatic(playlist: Long): Int {
        val n = of(playlist).pairs.count { it.value.automatic }
        change(playlist) { m -> m.copy(pairs = m.pairs.filterValues { !it.automatic }) }
        return n
    }

    private fun change(playlist: Long, how: (Mix) -> Mix) {
        _all.update { it + (playlist to how(it[playlist] ?: Mix())) }
        _changed.tryEmit(Unit)
        writing?.cancel()
        writing = scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(300)
            runCatching { file.writeText(write(_all.value)) }
        }
    }

    /**
     * Once: Automix's "cut at the end" transitions made before the two songs were heard together. The incoming song
     * now rises under the outgoing one from a quarter of the way, so it starts half the transition earlier, its drop
     * still landing where it did.
     */
    private fun migrated(context: Context, all: Map<Long, Mix>): Map<Long, Mix> {
        val prefs = context.getSharedPreferences("mix", Context.MODE_PRIVATE)
        if (prefs.getInt("lateCut", 1) >= 2) return all
        val out = all.mapValues { (_, m) ->
            m.copy(pairs = m.pairs.mapValues { (_, t) ->
                if (t.automatic && t.style.volume == VolumeCurve.LateCut) t.copy(inStartMs = (t.inStartMs - t.lengthMs / 2).coerceAtLeast(0)) else t
            })
        }
        prefs.edit().putInt("lateCut", 2).apply()
        if (out != all) runCatching { file.writeText(write(out)) }
        return out
    }

    private fun read(): Map<Long, Mix> = runCatching {
        val root = Json.parseToJsonElement(file.readText()) as JsonObject
        root.mapNotNull { (k, v) ->
            val id = k.toLongOrNull() ?: return@mapNotNull null
            val o = v as? JsonObject ?: return@mapNotNull null
            id to Mix(
                mixing = (o["mixing"] as? JsonPrimitive)?.content != "false",
                pairs = (o["pairs"] as? JsonObject).orEmpty().mapNotNull { (pk, pv) -> transitionOf(pv)?.let { pk to it } }.toMap(),
            )
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun write(all: Map<Long, Mix>): String = buildJsonObject {
        all.forEach { (id, m) ->
            putJsonObject(id.toString()) {
                put("mixing", m.mixing)
                putJsonObject("pairs") { m.pairs.forEach { (k, t) -> put(k, jsonOf(t)) } }
            }
        }
    }.toString()

    companion object {
        /** A transition as written, the same fields as on the computer. */
        fun jsonOf(t: Transition): JsonObject = buildJsonObject {
            put("out", t.outStartMs); put("in", t.inStartMs); put("length", t.lengthMs)
            put("volume", t.volume.name); put("eq", t.eq.name); put("filter", t.filter.name); put("echo", t.echo); put("style", t.style.name); put("speed", t.speed)
            fun curve(name: String, c: List<CurvePoint>) { if (c.isNotEmpty()) putJsonArray(name) { c.forEach { pt -> add(buildJsonArray { add(JsonPrimitive(pt.p)); add(JsonPrimitive(pt.v)) }) } } }
            curve("outVolume", t.outVolume); curve("inVolume", t.inVolume); curve("outBass", t.outBass); curve("inBass", t.inBass)
            curve("outFilter", t.outFilter); curve("inFilter", t.inFilter)
            if (t.note.isNotEmpty()) put("note", t.note)
            if (t.automatic) put("automatic", true)
            if (t.voices) put("voices", true)
            if (t.beatMs > 0f) put("beat", t.beatMs)
            if (t.inSpeed != 1f) put("inSpeed", t.inSpeed)
        }

        fun transitionOf(e: JsonElement?): Transition? {
            val o = e as? JsonObject ?: return null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.content
            fun curve(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { pt ->
                val a = pt as? JsonArray ?: return@mapNotNull null
                val p = (a.getOrNull(0) as? JsonPrimitive)?.content?.toFloatOrNull() ?: return@mapNotNull null
                val v = (a.getOrNull(1) as? JsonPrimitive)?.content?.toFloatOrNull() ?: return@mapNotNull null
                CurvePoint(p.coerceIn(0f, 1f), v.coerceIn(0f, 1f))
            }
            return Transition(
                s("out")?.toLongOrNull() ?: return null, s("in")?.toLongOrNull() ?: return null, s("length")?.toLongOrNull() ?: return null,
                volume = VolumeCurve.entries.firstOrNull { it.name == s("volume") } ?: VolumeCurve.Smooth,
                eq = EqMove.entries.firstOrNull { it.name == s("eq") } ?: EqMove.None,
                filter = FilterMove.entries.firstOrNull { it.name == s("filter") } ?: FilterMove.None,
                echo = s("echo") == "true",
                style = TransitionStyle.entries.firstOrNull { it.name == s("style") } ?: TransitionStyle.Auto,
                speed = s("speed")?.toFloatOrNull()?.takeIf { it in 0.5f..2f } ?: 1f,
                outVolume = curve("outVolume"), inVolume = curve("inVolume"), outBass = curve("outBass"), inBass = curve("inBass"),
                outFilter = curve("outFilter"), inFilter = curve("inFilter"),
                note = s("note").orEmpty(), automatic = s("automatic") == "true",
                voices = s("voices") == "true",
                beatMs = s("beat")?.toFloatOrNull()?.takeIf { it in 200f..2_000f } ?: 0f,
                inSpeed = s("inSpeed")?.toFloatOrNull()?.takeIf { it in 0.5f..2f } ?: 1f,
            )
        }
    }
}

/**
 * Automix on the phone, as on the computer: every pair of songs of a playlist planned as a DJ would (DjMix), one after
 * another in the background, the listener's own left as they are, the style never the same twice running. Songs that
 * can't be measured now (not kept, not on Wi-Fi) get a plain transition, planned again next time.
 */
class PhoneAutoMix(private val scope: CoroutineScope, private val transitions: Transitions, private val analysis: PhoneAnalysis) {
    data class Progress(val done: Int, val total: Int)

    private val _progress = MutableStateFlow<Map<Long, Progress>>(emptyMap())
    val progress: StateFlow<Map<Long, Progress>> = _progress

    fun mixAll(playlist: Long, tracks: List<Track>, done: (Int) -> Unit = {}) {
        if (_progress.value.containsKey(playlist)) return
        scope.launch(Dispatchers.IO) {
            transitions.setMixing(playlist, true)
            val pairs = tracks.zipWithNext()
            var made = 0
            var previous: TransitionStyle? = null
            _progress.update { it + (playlist to Progress(0, pairs.size)) }
            pairs.forEachIndexed { i, (a, b) ->
                val existing = transitions.between(playlist, a, b)
                if (existing != null && !existing.automatic) previous = existing.style
                if (existing?.automatic != false) {
                    val first = analysis.now(a)
                    val second = analysis.now(b)
                    val length = a.durationMs ?: first?.durationMs ?: 0L
                    if (length > 0) {
                        val plan = DjMix.plan(first, second, length, previous)
                        previous = plan.style
                        transitions.set(playlist, a, b, plan.copy(automatic = true, note = plan.note.ifEmpty { "No se pudo medir alguna de las dos (sin Wi-Fi o sin descargar): mezcla sencilla de ocho barras." }))
                        made++
                    }
                }
                _progress.update { it + (playlist to Progress(i + 1, pairs.size)) }
            }
            _progress.update { it - playlist }
            done(made)
        }
    }
}
