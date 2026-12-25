package app.shiny.desktop.discord

import app.shiny.desktop.lyra.Secrets
import app.shiny.desktop.shinyFolder
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread

data class DiscordView(
    val linked: Boolean = false,
    val busy: Boolean = false,
    val said: String? = null,
    val channel: String? = null,
    val members: List<DiscordMember> = emptyList(),
    val speaking: Set<String> = emptySet(),
    val muted: Boolean = false,
    val deafened: Boolean = false,
    /** Whether Discord let Shiny mute and leave, and not only look. */
    val canControl: Boolean = false,
    val canShare: Boolean = false,
)

/**
 * The voice channel of the Discord running on this computer, over its local pipe (RPC), with the listener's own
 * application. Its ID, secret and refresh token are kept sealed with Windows' data protection. One thread owns
 * the pipe; it runs only while the panel is open.
 */
object DiscordHub {
    private const val Redirect = "http://127.0.0.1:8898/callback"
    private val http by lazy { OkHttpClient() }
    private val secrets by lazy { Secrets(File(shinyFolder(), "discord.json")) }

    val view = MutableStateFlow(DiscordView())
    private val asked = ConcurrentLinkedQueue<Pair<String, JsonObject>>()
    @Volatile private var session: Session? = null

    val savedClient: String get() = secrets.get("client").orEmpty()

    /** The panel has opened: back in without asking, when it was linked before. */
    @Synchronized
    fun open() {
        if (secrets.get("refresh") == null) view.value = DiscordView(said = view.value.said) else start(authorize = false)
    }

    @Synchronized
    fun close() {
        session?.stop = true
        session = null
    }

    @Synchronized
    fun connect(client: String, secret: String) {
        val id = client.trim()
        val key = secret.trim().ifEmpty { secrets.get("secret").orEmpty() }
        if (!id.matches(Regex("[0-9]{15,22}"))) { view.value = DiscordView(said = "El Client ID son solo números."); return }
        if (key.length < 20) { view.value = DiscordView(said = "Falta el Client Secret."); return }
        // Another application's permission is no use with this one.
        if (id != secrets.get("client")) secrets.set("refresh", null)
        secrets.set("client", id)
        secrets.set("secret", key)
        start(authorize = true)
    }

    @Synchronized
    fun forget() {
        close()
        for (name in listOf("client", "secret", "refresh")) secrets.set(name, null)
        view.value = DiscordView(said = "Desconectado.")
    }

    fun mute() = send("SET_VOICE_SETTINGS", buildJsonObject { put("mute", !view.value.muted) })
    fun deafen() = send("SET_VOICE_SETTINGS", buildJsonObject { put("deaf", !view.value.deafened) })
    fun leave() = send("SELECT_VOICE_CHANNEL", buildJsonObject { put("channel_id", JsonNull) })

    /** Discord's own window asks what to show; with a game open it may stream it right away. Not in its public docs. */
    fun share() = send("TOGGLE_SCREENSHARE", JsonObject(emptyMap()))

    private fun send(cmd: String, args: JsonObject) { asked.add(cmd to args) }

    private fun start(authorize: Boolean) {
        session?.stop = true
        asked.clear()
        view.value = DiscordView(busy = true, said = "Conectando con Discord…")
        val next = Session(authorize)
        session = next
        thread(name = "shiny-discord", isDaemon = true) { next.run() }
    }

    private class Session(val authorize: Boolean) {
        @Volatile var stop = false
        private var pipe: WinNT.HANDLE? = null
        private var channelId: String? = null

        private fun show(change: (DiscordView) -> DiscordView) {
            if (!stop) view.update(change)
        }

        fun run() {
            try {
                pipe = openPipe() ?: error("Abre Discord de escritorio.")
                write(0, buildJsonObject { put("v", 1); put("client_id", secrets.get("client").orEmpty()) })
                next(15_000) { it.str("evt") == "READY" }
                val scopes = signIn()
                show { DiscordView(linked = true, canControl = "rpc.voice.write" in scopes, canShare = "rpc.screenshare.write" in scopes) }
                subscribe("VOICE_CHANNEL_SELECT")
                subscribe("VOICE_SETTINGS_UPDATE")
                command("GET_VOICE_SETTINGS")
                command("GET_SELECTED_VOICE_CHANNEL")
                while (!stop) {
                    while (true) { val (cmd, args) = asked.poll() ?: break; command(cmd, args) }
                    val frame = read()
                    if (frame == null) Thread.sleep(40) else take(frame)
                }
            } catch (e: Exception) {
                show { DiscordView(said = e.message ?: "No se pudo conectar con Discord.") }
            } finally {
                pipe?.let { Kernel32.INSTANCE.CloseHandle(it) }
            }
        }

        /** What the permission that came back lets Shiny do. */
        private fun signIn(): List<String> {
            val token = if (!authorize) {
                val refresh = secrets.get("refresh") ?: error("Conecta Discord primero.")
                token(FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh))
            } else {
                show { it.copy(said = "Mira Discord y pulsa Autorizar.") }
                val look = listOf("rpc", "rpc.voice.read")
                val act = look + "rpc.voice.write"
                // Refused for a scope: ask for less. Looking alone is still worth having.
                fun orLess(e: IllegalStateException) { if (e.message?.contains("scope", ignoreCase = true) != true) throw e }
                val code = try {
                    askCode(act + "rpc.screenshare.write")
                } catch (e: IllegalStateException) {
                    orLess(e)
                    try { askCode(act) } catch (again: IllegalStateException) { orLess(again); askCode(look) }
                }
                token(FormBody.Builder().add("grant_type", "authorization_code").add("code", code).add("redirect_uri", Redirect))
            }
            command("AUTHENTICATE", buildJsonObject { put("access_token", token.str("access_token").orEmpty()) })
            next(15_000) { it.str("cmd") == "AUTHENTICATE" }
            return token.str("scope").orEmpty().split(' ')
        }

        private fun askCode(scopes: List<String>): String {
            command("AUTHORIZE", buildJsonObject {
                put("client_id", secrets.get("client").orEmpty())
                putJsonArray("scopes") { scopes.forEach { add(it) } }
            })
            return next(180_000) { it.str("cmd") == "AUTHORIZE" }.obj("data")?.str("code") ?: error("Discord no dio permiso.")
        }

        private fun token(form: FormBody.Builder): JsonObject {
            val body = form.add("client_id", secrets.get("client").orEmpty()).add("client_secret", secrets.get("secret").orEmpty()).build()
            http.newCall(Request.Builder().url("https://discord.com/api/oauth2/token").post(body).build()).execute().use { r ->
                val o = runCatching { Json.parseToJsonElement(r.body!!.string()) as JsonObject }.getOrNull()
                if (!r.isSuccessful || o == null) {
                    // A permission Discord no longer takes is let go, so the listener is asked again.
                    if (o?.str("error") == "invalid_grant") secrets.set("refresh", null)
                    error(if (r.code == 401) "El Client Secret no es de esta aplicación." else "Discord no aceptó la conexión (${r.code}).")
                }
                o.str("refresh_token")?.let { secrets.set("refresh", it) }
                return o
            }
        }

        private fun take(frame: JsonObject) {
            val data = frame.obj("data") ?: JsonObject(emptyMap())
            if (frame.str("evt") == "ERROR") {
                show { it.copy(said = "Discord no dejó hacerlo: ${data.str("message")}") }
                return
            }
            when (frame.str("cmd")) {
                "GET_SELECTED_VOICE_CHANNEL" -> channel(frame.obj("data"))
                "GET_VOICE_SETTINGS", "SET_VOICE_SETTINGS" -> settings(data)
                "DISPATCH" -> when (frame.str("evt")) {
                    "VOICE_CHANNEL_SELECT" -> command("GET_SELECTED_VOICE_CHANNEL")
                    "VOICE_SETTINGS_UPDATE" -> settings(data)
                    "VOICE_STATE_CREATE", "VOICE_STATE_UPDATE" -> discordMember(data)?.let { who ->
                        show { v -> v.copy(members = if (v.members.any { it.id == who.id }) v.members.map { if (it.id == who.id) who else it } else v.members + who) }
                    }
                    "VOICE_STATE_DELETE" -> discordMember(data)?.let { who -> show { v -> v.copy(members = v.members.filterNot { it.id == who.id }, speaking = v.speaking - who.id) } }
                    "SPEAKING_START" -> data.str("user_id")?.let { id -> show { it.copy(speaking = it.speaking + id) } }
                    "SPEAKING_STOP" -> data.str("user_id")?.let { id -> show { it.copy(speaking = it.speaking - id) } }
                }
            }
        }

        private fun settings(data: JsonObject) = show { it.copy(muted = data.yes("mute") || data.yes("deaf"), deafened = data.yes("deaf")) }

        private fun channel(data: JsonObject?) {
            val id = data?.str("id")
            if (id != channelId) {
                channelId?.let { old -> ChannelEvents.forEach { subscribe(it, old, on = false) } }
                id?.let { new -> ChannelEvents.forEach { subscribe(it, new) } }
                channelId = id
            }
            val people = (data?.get("voice_states") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { discordMember(it) }
            show { it.copy(said = null, channel = id?.let { data.str("name").orEmpty().ifBlank { "Llamada" } }, members = people, speaking = emptySet()) }
        }

        private fun subscribe(event: String, channel: String? = null, on: Boolean = true) = command(
            if (on) "SUBSCRIBE" else "UNSUBSCRIBE",
            buildJsonObject { channel?.let { put("channel_id", it) } },
            event,
        )

        private fun command(cmd: String, args: JsonObject = JsonObject(emptyMap()), event: String? = null) = write(1, buildJsonObject {
            put("cmd", cmd)
            putJsonObject("args") { args.forEach { (k, v) -> put(k, v) } }
            event?.let { put("evt", it) }
            put("nonce", UUID.randomUUID().toString())
        })

        /** The first frame that [wanted] takes, within [wait] ms. */
        private fun next(wait: Long, wanted: (JsonObject) -> Boolean): JsonObject {
            val end = System.currentTimeMillis() + wait
            while (!stop && System.currentTimeMillis() < end) {
                val frame = read()
                if (frame == null) { Thread.sleep(40); continue }
                if (frame.str("evt") == "ERROR") error("Discord: ${frame.obj("data")?.str("message")}")
                if (wanted(frame)) return frame
            }
            error("Discord no contestó.")
        }

        private fun openPipe(): WinNT.HANDLE? = (0..9).firstNotNullOfOrNull { i ->
            Kernel32.INSTANCE.CreateFile("\\\\.\\pipe\\discord-ipc-$i", WinNT.GENERIC_READ or WinNT.GENERIC_WRITE, 0, null, WinNT.OPEN_EXISTING, 0, null)
                .takeIf { it != WinBase.INVALID_HANDLE_VALUE }
        }

        private fun write(op: Int, json: JsonObject) {
            val bytes = discordFrame(op, json.toString())
            check(Kernel32.INSTANCE.WriteFile(pipe, bytes, bytes.size, IntByReference(), null)) { "Discord se cerró." }
        }

        /** A whole frame when one has begun to arrive; null when there's nothing, without waiting. */
        private fun read(): JsonObject? {
            val ready = IntByReference()
            check(Kernel32.INSTANCE.PeekNamedPipe(pipe, null, 0, null, ready, null)) { "Discord se cerró." }
            if (ready.value < 8) return null
            val head = java.nio.ByteBuffer.wrap(exactly(8)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val op = head.int
            val length = head.int
            check(length in 0..4_000_000) { "Discord mandó algo que no se entiende." }
            val o = Json.parseToJsonElement(String(exactly(length), Charsets.UTF_8)) as JsonObject
            if (op == 2) error("Discord cerró la conexión: ${o.str("message")}")
            if (op == 3) { write(4, o); return null }
            return o
        }

        private fun exactly(n: Int): ByteArray {
            val all = ByteArray(n)
            var got = 0
            while (got < n) {
                val part = ByteArray(n - got)
                val count = IntByReference()
                check(Kernel32.INSTANCE.ReadFile(pipe, part, part.size, count, null) && count.value > 0) { "Discord se cerró." }
                part.copyInto(all, got, 0, count.value)
                got += count.value
            }
            return all
        }
    }

    private val ChannelEvents = listOf("VOICE_STATE_CREATE", "VOICE_STATE_UPDATE", "VOICE_STATE_DELETE", "SPEAKING_START", "SPEAKING_STOP")
}
