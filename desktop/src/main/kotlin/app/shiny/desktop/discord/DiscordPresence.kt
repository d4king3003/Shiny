package app.shiny.desktop.discord

import app.aether.core.model.Track
import app.shiny.desktop.Player
import app.shiny.desktop.Settings
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.ptr.IntByReference
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.abs

/** What the listener's Discord profile says they're listening to. */
data class Listening(val id: String, val title: String, val artist: String, val album: String?, val art: String?, val startMs: Long, val endMs: Long?)

/** The "SET_ACTIVITY" call for [now]; with no art when it's refused, and cleared with null. */
internal fun presenceCall(now: Listening?, pid: Long, withArt: Boolean = true, nonce: String = UUID.randomUUID().toString()): JsonObject = buildJsonObject {
    put("cmd", "SET_ACTIVITY")
    putJsonObject("args") {
        put("pid", pid)
        if (now != null) putJsonObject("activity") {
            // Listening to, not playing; Discord wants every text at least two characters long, and no more than 128.
            put("type", 2)
            put("details", fit(now.title))
            put("state", fit(now.artist))
            putJsonObject("timestamps") { put("start", now.startMs); now.endMs?.let { put("end", it) } }
            if (withArt && now.art != null && now.art.length <= 256) putJsonObject("assets") {
                put("large_image", now.art)
                now.album?.let { put("large_text", fit(it)) }
            }
        }
    }
    put("nonce", nonce)
}

private fun fit(text: String): String = text.trim().take(120).let { if (it.length < 2) "♪ $it".trim().padEnd(2, ' ') else it }

/**
 * Shows the song that's on in the listener's Discord profile ("Escuchando"), over the same local pipe the
 * voice panel uses, with the same application of theirs. Only while it's switched on in Settings, a song is playing
 * and Discord is open; the activity goes away when the music pauses. One thread; nothing is asked of anyone else.
 */
class DiscordPresence(private val player: Player, private val settings: Settings) {
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        thread(name = "shiny-presence", isDaemon = true) { loop() }
    }

    private fun wanted(): Listening? {
        if (!settings.prefs.value.discordPresence || DiscordHub.savedClient.isEmpty()) return null
        val track = player.playback.value.current ?: return null
        val sound = player.engine.sound.value
        if (!sound.playing) return null
        val length = sound.durationMs.takeIf { it > 0 } ?: track.durationMs
        val start = System.currentTimeMillis() - sound.positionMs
        return Listening(track.id.value, track.title, track.artistLine.ifBlank { "Artista desconocido" }, track.album?.title, art(track), start, length?.let { start + it })
    }

    private fun art(track: Track): String? = track.artwork.url(512)?.takeIf { it.startsWith("https://") }

    private fun loop() {
        var pipe: DiscordPipe? = null
        var client = ""
        var sent: Listening? = null
        var plain = false          // Discord refused the cover: go on without it
        var retryAt = 0L
        var idleSince = 0L
        while (true) {
            try {
                Thread.sleep(1_000)
                val now = wanted()
                if (now == null) {
                    if (pipe != null && sent != null) { runCatching { pipe.send(presenceCall(null, pid)) }; sent = null; idleSince = System.currentTimeMillis() }
                    // A little while paused keeps the pipe; longer, and it's let go.
                    if (pipe != null && System.currentTimeMillis() - idleSince > 60_000) { pipe.close(); pipe = null }
                    pipe?.poll()
                    continue
                }
                if (pipe != null && client != DiscordHub.savedClient) { pipe.close(); pipe = null; sent = null }
                if (pipe == null) {
                    if (System.currentTimeMillis() < retryAt) continue
                    client = DiscordHub.savedClient
                    pipe = DiscordPipe.open(client)
                    if (pipe == null) { retryAt = System.currentTimeMillis() + 15_000; continue }
                    sent = null
                }
                // What Discord says back: a cover it can't take is let go.
                while (true) {
                    val frame = pipe.poll() ?: break
                    if (frame.str("evt") == "ERROR" && !plain) { plain = true; sent = null }
                }
                val last = sent
                if (last == null || last.id != now.id || abs(last.startMs - now.startMs) > 2_500) {
                    pipe.send(presenceCall(now, pid, withArt = !plain))
                    sent = now
                }
            } catch (e: Exception) {
                runCatching { pipe?.close() }
                pipe = null
                sent = null
                retryAt = System.currentTimeMillis() + 15_000
            }
        }
    }

    private val pid = ProcessHandle.current().pid()
}

/** The local pipe of Discord, spoken to as an application of the listener's own: a handshake, then calls. */
internal class DiscordPipe private constructor(private val handle: WinNT.HANDLE) {
    fun send(call: JsonObject) {
        val bytes = discordFrame(1, call.toString())
        check(Kernel32.INSTANCE.WriteFile(handle, bytes, bytes.size, IntByReference(), null)) { "Discord se cerró." }
    }

    /** A whole frame when one has arrived, without waiting; null otherwise. */
    fun poll(): JsonObject? {
        val ready = IntByReference()
        check(Kernel32.INSTANCE.PeekNamedPipe(handle, null, 0, null, ready, null)) { "Discord se cerró." }
        if (ready.value < 8) return null
        val head = java.nio.ByteBuffer.wrap(exactly(8)).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val op = head.int
        val length = head.int
        check(length in 0..4_000_000) { "Discord mandó algo que no se entiende." }
        val o = Json.parseToJsonElement(String(exactly(length), Charsets.UTF_8)) as JsonObject
        check(op != 2) { "Discord cerró la conexión." }
        if (op == 3) { write(4, o.toString()); return null }
        return o
    }

    fun close() { Kernel32.INSTANCE.CloseHandle(handle) }

    private fun write(op: Int, json: String) {
        val bytes = discordFrame(op, json)
        check(Kernel32.INSTANCE.WriteFile(handle, bytes, bytes.size, IntByReference(), null)) { "Discord se cerró." }
    }

    private fun exactly(n: Int): ByteArray {
        val all = ByteArray(n)
        var got = 0
        while (got < n) {
            val part = ByteArray(n - got)
            val count = IntByReference()
            check(Kernel32.INSTANCE.ReadFile(handle, part, part.size, count, null) && count.value > 0) { "Discord se cerró." }
            part.copyInto(all, got, 0, count.value)
            got += count.value
        }
        return all
    }

    companion object {
        /** Connected as [client], or null when Discord isn't open or doesn't take it. */
        fun open(client: String): DiscordPipe? {
            val handle = (0..9).firstNotNullOfOrNull { i ->
                Kernel32.INSTANCE.CreateFile("\\\\.\\pipe\\discord-ipc-$i", WinNT.GENERIC_READ or WinNT.GENERIC_WRITE, 0, null, WinNT.OPEN_EXISTING, 0, null)
                    .takeIf { it != WinBase.INVALID_HANDLE_VALUE }
            } ?: return null
            val pipe = DiscordPipe(handle)
            return try {
                pipe.write(0, buildJsonObject { put("v", 1); put("client_id", client) }.toString())
                val end = System.currentTimeMillis() + 5_000
                var ready = false
                while (!ready && System.currentTimeMillis() < end) {
                    val frame = pipe.poll()
                    if (frame == null) Thread.sleep(40) else ready = frame.str("evt") == "READY"
                }
                if (ready) pipe else { pipe.close(); null }
            } catch (e: Exception) {
                pipe.close()
                null
            }
        }
    }
}
