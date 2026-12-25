package app.shiny.desktop.lyra

import com.sun.jna.platform.win32.Crypt32Util
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Base64

/*
 * The listener's own keys (Claude, ElevenLabs), sealed with Windows' data protection (DPAPI): only their own Windows
 * account on this computer can open them. Never written in the code, the settings or the logs, and never sent
 * anywhere but to the service each belongs to.
 */
class Secrets(private val file: File) {
    private val values = HashMap<String, String>()

    init {
        runCatching {
            val o = Json.parseToJsonElement(file.readText()) as JsonObject
            for ((name, v) in o) {
                val sealed = Base64.getDecoder().decode((v as JsonPrimitive).content)
                values[name] = String(Crypt32Util.cryptUnprotectData(sealed), Charsets.UTF_8)
            }
        }
    }

    @Synchronized
    fun get(name: String): String? = values[name]

    /** Keeps [value] under [name], sealed; null forgets it. */
    @Synchronized
    fun set(name: String, value: String?) {
        if (value.isNullOrBlank()) values.remove(name) else values[name] = value.trim()
        runCatching {
            file.parentFile?.mkdirs()
            val text = buildJsonObject {
                for ((k, v) in values) put(k, Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(v.toByteArray(Charsets.UTF_8))))
            }.toString()
            val part = File(file.parentFile, file.name + ".part")
            part.writeText(text)
            java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }
    }

    /** "sk-ant-…a1B2": enough to tell which key it is, never the key. */
    fun hint(name: String): String? = get(name)?.let { if (it.length > 12) it.take(7) + "…" + it.takeLast(4) else "…" }

    companion object {
        const val Claude = "anthropic"
        const val ElevenLabs = "elevenlabs"
    }
}
