package app.shiny.desktop.lyra

import app.shiny.desktop.shinyFolder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.system.exitProcess

/**
 * Lyra's keys for the phone (`./gradlew :desktop:phoneKeys -Pto=<file> -Pvoice=<id> -Pmodel=<id>`): the keys sealed on
 * this computer, opened and written to [to] for the cable to carry to the phone's app (which seals them with the
 * Android Keystore and deletes the file). The keys are never printed; the file is the caller's to delete.
 */
fun main(args: Array<String>) {
    val options = args.associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val to = File(options["to"] ?: run { println("PHONEKEYS no destination"); exitProcess(2) })
    val secrets = Secrets(File(shinyFolder(), "secrets.json"))
    val claude = secrets.get(Secrets.Claude)
    val eleven = secrets.get(Secrets.ElevenLabs)
    to.writeText(buildJsonObject {
        claude?.let { put("claude", it) }
        eleven?.let { put("eleven", it) }
        options["voice"]?.takeIf { it.isNotBlank() }?.let { put("voice", it) }
        options["model"]?.takeIf { it.isNotBlank() }?.let { put("model", it) }
    }.toString())
    println("PHONEKEYS written: Claude ${if (claude != null) "yes" else "no"}, ElevenLabs ${if (eleven != null) "yes" else "no"}")
    exitProcess(0)
}
