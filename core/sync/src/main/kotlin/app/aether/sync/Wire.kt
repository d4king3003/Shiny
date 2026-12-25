package app.aether.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * How the phone and the computer talk on the home network: one request and one answer over a plain connection, each
 * sealed with AES-GCM under a key only the two of them have (it travels in the QR code, never over the network). A
 * message that isn't sealed with that key is refused, so nobody else on the Wi-Fi can read the playlists or change them.
 */

/** The pairing: where the computer listens, and the key both seal with. */
data class LinkCode(val hosts: List<String>, val port: Int, val key: ByteArray) {
    /** As the QR code carries it. */
    fun text(): String = "shiny-link:${hosts.joinToString(",")};$port;${Base64.getUrlEncoder().withoutPadding().encodeToString(key)}"

    companion object {
        const val Port = 47823

        fun parse(text: String): LinkCode? = runCatching {
            val body = text.trim().removePrefix("shiny-link:").takeIf { text.trim().startsWith("shiny-link:") } ?: return null
            val (hosts, port, key) = body.split(';')
            LinkCode(hosts.split(',').filter { it.isNotBlank() }, port.toInt(), Base64.getUrlDecoder().decode(key)).takeIf { it.key.size == 32 && it.hosts.isNotEmpty() }
        }.getOrNull()

        fun newKey(): ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }
    }
}

object SyncChannel {
    private val random = SecureRandom()
    private const val Max = 64 * 1024 * 1024

    private fun seal(key: ByteArray, plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also(random::nextBytes)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return iv + c.doFinal(plain)
    }

    private fun open(key: ByteArray, sealed: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, sealed, 0, 12))
        return c.doFinal(sealed, 12, sealed.size - 12)
    }

    private fun send(out: DataOutputStream, key: ByteArray, o: JsonObject) {
        val sealed = seal(key, o.toString().toByteArray(Charsets.UTF_8))
        out.writeInt(sealed.size); out.write(sealed); out.flush()
    }

    private fun receive(input: DataInputStream, key: ByteArray): JsonObject {
        val n = input.readInt()
        require(n in 13..Max) { "bad length" }
        val sealed = ByteArray(n).also(input::readFully)
        return Json.parseToJsonElement(open(key, sealed).toString(Charsets.UTF_8)) as JsonObject
    }

    /** One request to the computer at [host], answered; throws when it can't be reached or the key is wrong. */
    fun call(host: String, port: Int, key: ByteArray, request: JsonObject, connectMs: Int = 2_500, readMs: Int = 30_000): JsonObject =
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), connectMs)
            s.soTimeout = readMs
            send(DataOutputStream(s.getOutputStream().buffered()), key, request)
            receive(DataInputStream(s.getInputStream().buffered()), key)
        }

    /**
     * Listens on [port] until [running] says stop, answering each request with [answer]. The key is asked for each
     * time ([key]), so pairing again takes effect at once; a request sealed with another key is dropped unanswered.
     */
    fun serve(server: ServerSocket, key: () -> ByteArray?, answer: (JsonObject) -> JsonObject) {
        while (!server.isClosed) {
            val s = runCatching { server.accept() }.getOrNull() ?: break
            Thread {
                s.use {
                    runCatching {
                        it.soTimeout = 30_000
                        val k = key() ?: return@runCatching
                        val request = receive(DataInputStream(it.getInputStream().buffered()), k)
                        send(DataOutputStream(it.getOutputStream().buffered()), k, answer(request))
                    }
                }
            }.apply { isDaemon = true }.start()
        }
    }
}
