package app.shiny.desktop

import app.aether.core.model.EqFilter
import app.aether.core.model.EqKind
import app.aether.core.model.EqProfile
import app.aether.core.model.EqShape
import app.aether.core.model.EqText
import app.aether.core.model.EqTunings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.util.UUID

/**
 * The equaliser's settings, as on the phone (core/data/.../EqualiserStore.kt): whether it's on, what's
 * chosen, and the profiles the listener has brought in, in a file of their own beside the library. The
 * headphones are AutoEq's published corrections, the phone's own list (`eq_headphones.json`, see NOTICES).
 */
class EqualiserStore(private val scope: CoroutineScope, private val file: File) {
    private val saved = runCatching { Json.parseToJsonElement(file.readText()) as JsonObject }.getOrNull()

    private val _on = MutableStateFlow((saved?.get("on") as? JsonPrimitive)?.content == "true")
    val on: StateFlow<Boolean> = _on

    private val _imported = MutableStateFlow(readImported())
    val imported: StateFlow<List<EqProfile>> = _imported

    /** Every headphone model, by maker. Read once, from inside the app. */
    val headphones: List<EqProfile> = readCatalogue()

    private val _chosenId = MutableStateFlow((saved?.get("chosen") as? JsonPrimitive)?.content ?: EqTunings.Flat.id)

    /** The chosen one, Flat if what was chosen has gone. */
    val chosen: StateFlow<EqProfile> = combine(_chosenId, _imported) { id, mine ->
        EqTunings.All.firstOrNull { it.id == id } ?: mine.firstOrNull { it.id == id } ?: headphones.firstOrNull { it.id == id } ?: EqTunings.Flat
    }.stateIn(scope, SharingStarted.Eagerly, EqTunings.Flat)

    /** What the music should go through; null when nothing should touch it. */
    val shaping: StateFlow<EqProfile?> = combine(_on, chosen) { on, profile -> profile.takeIf { on && it.shaping } }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private var writing: Job? = null

    fun setOn(on: Boolean) {
        _on.value = on
        write()
    }

    /** Takes [id] and turns the equaliser on: choosing something means wanting to hear it. */
    fun choose(id: String) {
        _chosenId.value = id
        _on.value = true
        write()
    }

    /** Brings in [text] under [name] and chooses it. Null if it isn't a profile. */
    fun import(name: String, text: String): EqProfile? {
        val filters = EqText.parse(text)?.takeIf { it.isNotEmpty() } ?: return null
        val profile = EqProfile("imported:${UUID.randomUUID()}", name.ifBlank { "Importado" }, EqKind.Imported, filters, detail = "${filters.size} filtros")
        _imported.value = _imported.value + profile
        choose(profile.id)
        return profile
    }

    fun remove(id: String) {
        _imported.value = _imported.value.filter { it.id != id }
        write()
    }

    private fun write() {
        writing?.cancel()
        writing = scope.launch(Dispatchers.IO) {
            delay(300)
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(buildJsonObject {
                    put("on", _on.value)
                    put("chosen", _chosenId.value)
                    putJsonArray("imported") {
                        _imported.value.forEach { p -> add(buildJsonObject { put("id", p.id); put("name", p.name); put("f", filtersJson(p.filters)) }) }
                    }
                }.toString())
            }
        }
    }

    private fun readImported(): List<EqProfile> = runCatching {
        (saved?.get("imported") as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val name = (o["name"] as? JsonPrimitive)?.content ?: "Importado"
            val filters = filtersOf(o["f"])
            EqProfile(id, name, EqKind.Imported, filters, detail = "${filters.size} filtros")
        }
    }.getOrDefault(emptyList())

    private fun readCatalogue(): List<EqProfile> = runCatching {
        val text = EqualiserStore::class.java.classLoader.getResourceAsStream("eq_headphones.json")!!.use { it.readBytes().decodeToString() }
        (Json.parseToJsonElement(text) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val brand = (o["b"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val name = (o["n"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val by = (o["by"] as? JsonPrimitive)?.content.orEmpty()
            EqProfile("phones:$brand $name", name, EqKind.Headphones, filtersOf(o["f"]), group = brand, detail = "Medido por $by")
        }
    }.getOrDefault(emptyList())

    private fun filtersOf(rows: JsonElement?): List<EqFilter> = (rows as? JsonArray).orEmpty().mapNotNull { r ->
        val row = r as? JsonArray ?: return@mapNotNull null
        val shape = when ((row.getOrNull(0) as? JsonPrimitive)?.content) {
            "LSC" -> EqShape.LowShelf
            "HSC" -> EqShape.HighShelf
            "LP" -> EqShape.LowPass
            "HP" -> EqShape.HighPass
            else -> EqShape.Peak
        }
        fun n(i: Int) = (row.getOrNull(i) as? JsonPrimitive)?.doubleOrNull?.toFloat()
        EqFilter(shape, n(1) ?: return@mapNotNull null, n(2) ?: 0f, n(3) ?: 0.707f)
    }

    private fun filtersJson(filters: List<EqFilter>) = buildJsonArray {
        filters.forEach { f ->
            val code = when (f.shape) {
                EqShape.Peak -> "PK"
                EqShape.LowShelf -> "LSC"
                EqShape.HighShelf -> "HSC"
                EqShape.LowPass -> "LP"
                EqShape.HighPass -> "HP"
            }
            add(buildJsonArray { add(JsonPrimitive(code)); add(JsonPrimitive(f.hz)); add(JsonPrimitive(f.gainDb)); add(JsonPrimitive(f.q)) })
        }
    }
}
