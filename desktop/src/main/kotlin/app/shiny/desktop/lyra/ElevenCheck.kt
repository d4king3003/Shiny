package app.shiny.desktop.lyra

import app.shiny.desktop.shinyFolder
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import kotlin.system.exitProcess

/** What ElevenLabs answers to the key in Shiny's sealed store (`./gradlew :desktop:elevenCheck`); the key is never printed. */
fun main() {
    val secrets = Secrets(File(shinyFolder(), "secrets.json"))
    val key = secrets.get(Secrets.ElevenLabs) ?: run { println("ELEVEN no key stored"); exitProcess(2) }
    println("ELEVEN key ${secrets.hint(Secrets.ElevenLabs)}, ${key.length} characters, ${if (key.any { it.isWhitespace() }) "HAS SPACES" else "no spaces"}")
    val http = OkHttpClient()
    for (path in listOf("/v1/voices", "/v2/voices?page_size=5", "/v1/user/subscription", "/v1/models")) {
        val r = runCatching { http.newCall(Request.Builder().url("https://api.elevenlabs.io$path").header("xi-api-key", key).build()).execute().use { it.code to it.body?.string().orEmpty() } }
        r.onSuccess { (code, body) -> println("ELEVEN $path → HTTP $code ${body.take(260).replace('\n', ' ')}") }
            .onFailure { println("ELEVEN $path → ${it::class.simpleName}: ${it.message}") }
    }
    // SHINY_ELEVEN_LIST: every voice on the account, with its kind and how ElevenLabs describes it.
    if (System.getenv("SHINY_ELEVEN_LIST") != null) {
        val body = http.newCall(Request.Builder().url("https://api.elevenlabs.io/v1/voices").header("xi-api-key", key).build()).execute().use { it.body?.string().orEmpty() }
        val voices = (kotlinx.serialization.json.Json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject)["voices"] as kotlinx.serialization.json.JsonArray
        voices.forEach { v ->
            val o = v as kotlinx.serialization.json.JsonObject
            fun f(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
            val labels = (o["labels"] as? kotlinx.serialization.json.JsonObject)?.entries?.joinToString(", ") { "${it.key}=${(it.value as? kotlinx.serialization.json.JsonPrimitive)?.content}" }
            val langs = (o["verified_languages"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { ((it as? kotlinx.serialization.json.JsonObject)?.get("language") as? kotlinx.serialization.json.JsonPrimitive)?.content }?.distinct()
            println("VOICE ${f("category")} | ${f("name")} | ${f("voice_id")} | $labels | langs=$langs")
        }
    }
    // The voice chosen in Shiny (SHINY_ELEVEN_VOICE), asked to say a sentence as Lyra would.
    System.getenv("SHINY_ELEVEN_VOICE")?.let { voice ->
        val eleven = ElevenLabsVoice(http, { key }, { voice })
        val audio = eleven.speakToSamples("Hola, soy Lyra.")
        println("ELEVEN speak $voice → ${if (audio != null) "%.1f s of audio".format(audio.samples.size.toFloat() / audio.rate) else "nothing: ${eleven.lastTrouble}"}")
    }
    exitProcess(0)
}
