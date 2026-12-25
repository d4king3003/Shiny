package app.aether

import android.content.Context
import android.util.Log
import app.aether.sync.LinkCode
import app.aether.sync.PendingLink
import app.aether.sync.SyncChannel
import app.aether.sync.SyncLink
import app.aether.sync.SyncMerge
import app.aether.sync.SyncPlaylist
import app.aether.sync.SyncWire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.util.Base64

/*
 * The phone's side of the link with the computer (the computer's is desktop/.../PhoneLink.kt; what both share is
 * core:sync). Paired once by the QR code the computer shows, then, while Shiny is open on the phone, it looks every
 * little while whether either side's playlists or liked songs changed, and if so brings both to the same. The key is
 * sealed with the Android Keystore; what was agreed last time (to tell what changed since) is kept in a small file.
 */
class PhoneSync(private val context: Context, private val scope: CoroutineScope, private val container: Container) {
    data class Status(
        val paired: Boolean,
        val computer: String? = null,
        val lastSync: Long? = null,
        val syncing: Boolean = false,
        val trouble: String? = null,
        /** What the last sync did, in a few words. */
        val last: String? = null,
    )

    private val prefs = context.getSharedPreferences("sync", Context.MODE_PRIVATE)
    private val keys get() = container.keys
    private val file = File(context.filesDir, "sync.json")
    private val _status = MutableStateFlow(Status(paired = prefs.getString("hosts", null) != null, computer = prefs.getString("computer", null), lastSync = prefs.getLong("last", 0L).takeIf { it > 0 }))
    val status: StateFlow<Status> = _status
    private val running = Mutex()
    private var watching: Job? = null

    private fun code(): LinkCode? {
        val hosts = prefs.getString("hosts", null)?.split(',')?.filter { it.isNotBlank() } ?: return null
        val key = keys.get(KeyName)?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() } ?: return null
        return LinkCode(hosts, prefs.getInt("port", LinkCode.Port), key)
    }

    /** Paired with the computer whose QR code this is: what was agreed with any other is forgotten, then a first sync. */
    fun pair(code: LinkCode) {
        keys.put(KeyName, Base64.getEncoder().encodeToString(code.key))
        prefs.edit().putString("hosts", code.hosts.joinToString(",")).putInt("port", code.port).remove("computer").remove("last").remove("playsSent").apply()
        file.delete()
        _status.value = Status(paired = true)
        syncNow()
    }

    fun unpair() {
        keys.remove(KeyName)
        prefs.edit().clear().apply()
        file.delete()
        _status.value = Status(paired = false)
    }

    /** While Shiny is in front: a look every so often, a sync when something changed. */
    fun resume() {
        if (watching?.isActive == true) return
        watching = scope.launch(Dispatchers.IO) {
            while (isActive) {
                if (code() != null) runCatching { sync(onlyIfChanged = true) }
                delay(20_000)
            }
        }
    }

    fun pause() { watching?.cancel(); watching = null }

    fun syncNow() { scope.launch(Dispatchers.IO) { sync(onlyIfChanged = false) } }

    /** The first of the computer's addresses that answers. */
    private fun call(code: LinkCode, request: JsonObject): JsonObject {
        val first = prefs.getString("reached", null)?.takeIf { it in code.hosts }
        var last: Throwable? = null
        for (host in listOfNotNull(first) + code.hosts.filter { it != first }) {
            try {
                val answer = SyncChannel.call(host, code.port, code.key, request)
                if (host != first) prefs.edit().putString("reached", host).apply()
                return answer
            } catch (e: Throwable) { last = e }
        }
        throw last ?: IllegalStateException("no host")
    }

    private suspend fun sync(onlyIfChanged: Boolean) = running.withLock {
        val code = code() ?: return@withLock
        sendPlays(code)
        val saved = read()
        // Cheap first: has the computer changed, or the phone, since the last sync?
        val phone = phonePlaylists()
        val phoneLiked = container.library.liked.first()
        val print = fingerprint(phone, phoneLiked)
        if (onlyIfChanged && saved != null) {
            val pcVersion = runCatching { (call(code, buildJsonObject { put("op", "version") })["version"] as? JsonPrimitive)?.content?.toIntOrNull() }
                .getOrElse { _status.update { s -> s.copy(trouble = "El PC no responde: ¿está Shiny abierto en el mismo Wi-Fi?") }; return@withLock }
            if (pcVersion == saved.pcVersion && print == saved.print) { _status.update { it.copy(trouble = null) }; return@withLock }
        }
        _status.update { it.copy(syncing = true, trouble = null) }
        try {
            val hello = call(code, buildJsonObject { put("op", "hello") })
            val computer = (hello["name"] as? JsonPrimitive)?.content
            val state = call(code, buildJsonObject { put("op", "state") })
            val pc = (state["playlists"] as? JsonArray).orEmpty().mapNotNull(SyncWire::playlistOf)
            val pcLiked = (state["liked"] as? JsonArray).orEmpty().mapNotNull(SyncWire::trackOf)
            val plan = SyncMerge.plan(phone, pc, saved?.links.orEmpty(), phoneLiked, pcLiked, saved?.liked.orEmpty())

            // The computer first: if it can't be reached now, the phone stays as it was.
            val answer = call(code, buildJsonObject {
                put("op", "apply")
                put("writes", buildJsonArray { plan.pcWrites.forEach { w -> add(buildJsonObject { w.id?.let { put("id", it) }; put("key", w.key); put("playlist", SyncWire.playlist(w.playlist)) }) } })
                putJsonArray("deletes") { plan.pcDeletes.forEach { add(JsonPrimitive(it)) } }
                put("liked", buildJsonArray { plan.liked.forEach { add(SyncWire.track(it)) } })
            })
            val pcMade = (answer["made"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.toLongOrNull()?.let { k to it } }.toMap()
            val pcVersion = (answer["version"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0

            // Then the phone.
            val phoneMade = HashMap<String, Long>()
            val library = container.library
            for (w in plan.phoneWrites) {
                val p = w.playlist
                val target = w.id
                val id = if (target == null) library.createPlaylist(p.title, p.note, tracks = p.tracks)
                else {
                    val existing = phone.firstOrNull { it.id == target }
                    if (existing == null || existing.title != p.title || existing.note != p.note) library.editPlaylist(target, p.title, p.note)
                    if (existing == null || existing.tracks.map { it.id } != p.tracks.map { it.id }) {
                        library.entries(target).first().forEach { e -> library.remove(target, e.entryId) }
                        library.add(target, p.tracks)
                    }
                    target
                }
                phoneMade[w.key] = id
                container.transitions.replace(id, Transitions.Mix(p.mixing, p.transitions.mapNotNull { (k, v) -> Transitions.transitionOf(v)?.let { k to it } }.toMap()))
            }
            for (id in plan.phoneDeletes) { library.deletePlaylist(id); container.transitions.replace(id, null) }
            val likedNow = phoneLiked.map { it.id.value }.toSet()
            val likedWanted = plan.liked.map { it.id.value }.toSet()
            phoneLiked.filter { it.id.value !in likedWanted }.forEach { library.setLiked(it, false) }
            // Added oldest last, so the newest ends up first as it is on the computer.
            plan.liked.filter { it.id.value !in likedNow }.reversed().forEach { library.setLiked(it, true) }

            val links = plan.links.mapNotNull { l -> link(l, phoneMade, pcMade) }
            val after = fingerprint(phonePlaylists(), container.library.liked.first())
            write(Saved(links, likedWanted, pcVersion, after))
            val now = System.currentTimeMillis()
            prefs.edit().putLong("last", now).apply { computer?.let { putString("computer", it) } }.apply()
            val made = plan.phoneWrites.count { it.id == null }
            val summary = buildList {
                if (made > 0) add("$made playlist${if (made == 1) "" else "s"} nueva${if (made == 1) "" else "s"} del PC")
                val sent = plan.pcWrites.count { it.id == null }
                if (sent > 0) add("$sent enviada${if (sent == 1) "" else "s"} al PC")
                val changed = plan.phoneWrites.count { it.id != null } + plan.pcWrites.count { it.id != null }
                if (changed > 0) add("$changed actualizada${if (changed == 1) "" else "s"}")
            }.joinToString(" · ").ifEmpty { "Todo igual" }
            Log.w(Tag, "synced: $summary")
            _status.value = Status(paired = true, computer = computer, lastSync = now, last = summary)
        } catch (e: Throwable) {
            Log.w(Tag, "sync failed: $e")
            _status.update { it.copy(syncing = false, trouble = "No se pudo sincronizar con el PC: ¿está Shiny abierto en el mismo Wi-Fi?") }
        }
    }

    /** Every play on the phone, for the computer's Profile: sent whole, and only when there's a new one. */
    private suspend fun sendPlays(code: LinkCode) {
        val played = runCatching { container.library.history(20_000).first() }.getOrNull() ?: return
        if (played.isEmpty()) return
        // The leading number goes up when what's sent changes, so it all goes again once. The computer's key is in
        // it too: a computer linked anew (or another one) gets every play, not only those after it was linked.
        val mark = "3:${code.key.contentHashCode()}:${played.size}:${played.first().at}"
        if (prefs.getString("playsSent", null) == mark) return
        val answer = runCatching {
            call(code, buildJsonObject {
                put("op", "plays")
                put("plays", buildJsonArray { played.forEach { p -> add(buildJsonObject { put("at", p.at); put("track", SyncWire.track(p.track)) }) } })
            })
        }.getOrNull() ?: return
        if ((answer["ok"] as? JsonPrimitive)?.content == "true") {
            prefs.edit().putString("playsSent", mark).apply()
            Log.w(Tag, "plays sent: ${played.size}")
        }
    }

    private fun link(l: PendingLink, phoneMade: Map<String, Long>, pcMade: Map<String, Long>): SyncLink? {
        val phone = l.phoneId ?: l.phoneKey?.let { phoneMade[it] } ?: return null
        val pc = l.pcId ?: l.pcKey?.let { pcMade[it] } ?: return null
        return SyncLink(phone, pc, l.base)
    }

    private suspend fun phonePlaylists(): List<SyncPlaylist> {
        val library = container.library
        return library.playlists.first().map { p ->
            val mix = container.transitions.of(p.id)
            SyncPlaylist(p.id, p.title, p.description, library.entries(p.id).first().map { it.track }, mix.pairs.mapValues { Transitions.jsonOf(it.value) }, mix.mixing)
        }
    }

    private fun fingerprint(playlists: List<SyncPlaylist>, liked: List<app.aether.core.model.Track>): Int =
        (playlists.map { it.id to it.snap() } to liked.map { it.id.value }).hashCode()

    /** What was agreed at the last sync. */
    private data class Saved(val links: List<SyncLink>, val liked: Set<String>, val pcVersion: Int, val print: Int)

    private fun read(): Saved? = runCatching {
        val o = Json.parseToJsonElement(file.readText()) as JsonObject
        Saved(
            (o["links"] as? JsonArray).orEmpty().mapNotNull { e ->
                val l = e as? JsonObject ?: return@mapNotNull null
                SyncLink(
                    (l["phone"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@mapNotNull null,
                    (l["pc"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@mapNotNull null,
                    SyncWire.snapOf(l["base"]) ?: return@mapNotNull null,
                )
            },
            (o["liked"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }.toSet(),
            (o["pcVersion"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
            (o["print"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
        )
    }.getOrNull()

    private fun write(s: Saved) = runCatching {
        file.writeText(buildJsonObject {
            put("links", buildJsonArray { s.links.forEach { l -> add(buildJsonObject { put("phone", l.phoneId); put("pc", l.pcId); put("base", SyncWire.snap(l.base)) }) } })
            putJsonArray("liked") { s.liked.forEach { add(JsonPrimitive(it)) } }
            put("pcVersion", s.pcVersion); put("print", s.print)
        }.toString())
    }

    private companion object {
        const val KeyName = "sync-key"
        const val Tag = "ShinySync"
    }
}
