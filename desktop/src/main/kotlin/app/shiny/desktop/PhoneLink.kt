package app.shiny.desktop

import app.aether.sync.LinkCode
import app.aether.sync.SyncChannel
import app.aether.sync.SyncWire
import app.shiny.desktop.lyra.LyraLog
import app.shiny.desktop.lyra.Secrets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.Base64

/*
 * The computer's side of the phone link: while Shiny is open and a phone is paired, it listens on the home network for
 * the phone (only requests sealed with the pairing key are answered). The phone does the working out; the computer
 * says what it has and writes what it's told. The key is kept with Lyra's, sealed by Windows for this user.
 */
class PhoneLink(private val library: Library, private val secrets: Secrets) {
    /** When the phone last synced, and what came of it; null before it ever has. */
    data class Status(val paired: Boolean, val lastSync: Long? = null, val listening: Boolean = false, val trouble: String? = null)

    private val _status = MutableStateFlow(Status(paired = key() != null))
    val status: StateFlow<Status> = _status
    private var server: ServerSocket? = null

    private fun key(): ByteArray? = secrets.get(KeyName)?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }?.takeIf { it.size == 32 }

    /** Starts listening, if a phone is paired. */
    fun start() {
        if (key() == null || server?.isClosed == false) return
        val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(LinkCode.Port)) } }.getOrElse {
            _status.value = _status.value.copy(listening = false, trouble = "No pude abrir el puerto ${LinkCode.Port}: ${it.message}")
            return
        }
        server = s
        _status.value = _status.value.copy(listening = true, trouble = null)
        Thread({ SyncChannel.serve(s, ::key, ::answer) }, "phone-link").apply { isDaemon = true }.start()
        runCatching { LyraLog.say("phone link: listening on ${LinkCode.Port}") }
    }

    fun stop() { runCatching { server?.close() }; server = null; _status.value = _status.value.copy(listening = false) }

    /** A new pairing: a new key (the old phone is forgotten), and the code its QR carries. */
    fun pair(): LinkCode {
        val key = LinkCode.newKey()
        secrets.set(KeyName, Base64.getEncoder().encodeToString(key))
        _status.value = Status(paired = true)
        stop(); start()
        return LinkCode(hosts(), LinkCode.Port, key)
    }

    /** The code of the pairing there is (to show its QR again), or null. */
    fun code(): LinkCode? = key()?.let { LinkCode(hosts(), LinkCode.Port, it) }

    fun unpair() { stop(); secrets.set(KeyName, null); _status.value = Status(paired = false) }

    /** This computer's addresses on the home network (not the loopback, not virtual adapters'). */
    private fun hosts(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual && !Regex("(?i)virtual|vmware|vbox|hyper-v|vethernet|wsl|docker|bluetooth").containsMatchIn(it.displayName.orEmpty() + it.name) }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
            .map { it.hostAddress }
    }.getOrDefault(emptyList()).ifEmpty { listOf("127.0.0.1") }

    /** What changes when the playlists or the liked songs do (the phone asks this first, cheaply). */
    private fun version(): Int = library.shelf.value.let { s -> (s.playlists.map { listOf(it.id, it.title, it.note, it.tracks.map { t -> t.id.value }, it.transitions, it.mixing) } to s.liked.map { it.id.value }).hashCode() }

    private fun answer(request: JsonObject): JsonObject = runCatching {
        when ((request["op"] as? JsonPrimitive)?.content) {
            "hello" -> buildJsonObject { put("name", runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("PC")); put("version", version()) }
            "version" -> buildJsonObject { put("version", version()) }
            "state" -> {
                val s = library.shelf.value
                buildJsonObject {
                    put("version", version())
                    put("playlists", buildJsonArray {
                        s.playlists.forEach { p ->
                            add(SyncWire.playlist(app.aether.sync.SyncPlaylist(p.id, p.title, p.note, p.tracks, p.transitions.mapValues { jsonOf(it.value) }, p.mixing)))
                        }
                    })
                    put("liked", buildJsonArray { s.liked.forEach { add(SyncWire.track(it)) } })
                }
            }
            "apply" -> {
                val made = LinkedHashMap<String, Long>()
                (request["writes"] as? JsonArray).orEmpty().forEach { w ->
                    val o = w as? JsonObject ?: return@forEach
                    val p = SyncWire.playlistOf(o["playlist"]) ?: return@forEach
                    val id = (o["id"] as? JsonPrimitive)?.content?.toLongOrNull()
                    val written = library.syncWrite(id, p.title, p.note, p.tracks, p.transitions.mapNotNull { (k, v) -> transitionOf(v)?.let { k to it } }.toMap(), p.mixing)
                    (o["key"] as? JsonPrimitive)?.content?.let { made[it] = written }
                }
                (request["deletes"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content?.toLongOrNull() }.forEach { library.delete(it) }
                (request["liked"] as? JsonArray)?.let { arr -> library.syncLiked(arr.mapNotNull(SyncWire::trackOf)) }
                _status.value = _status.value.copy(lastSync = System.currentTimeMillis(), trouble = null)
                runCatching { LyraLog.say("phone link: synced (${made.size} made, ${(request["writes"] as? JsonArray)?.size ?: 0} written)") }
                buildJsonObject { putJsonObject("made") { made.forEach { (k, v) -> put(k, v) } }; put("version", version()) }
            }
            else -> buildJsonObject { put("error", "unknown") }
        }
    }.getOrElse { buildJsonObject { put("error", it.message ?: "failed") } }

    private companion object {
        const val KeyName = "phone-link"
    }
}
