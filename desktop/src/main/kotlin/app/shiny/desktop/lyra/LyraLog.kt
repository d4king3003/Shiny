package app.shiny.desktop.lyra

import app.shiny.desktop.shinyFolder
import java.io.File
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/*
 * What Lyra did, step by step, in a small file of the listener's own (%APPDATA%\Shiny\lyra.log): the keys going down
 * and up, the microphone, what was heard and understood, what she said, and every error, so nothing she can't do
 * fails silently. No audio is kept; the file keeps its last 400 lines.
 */
object LyraLog {
    private val file = File(shinyFolder(), "lyra.log")
    private val lines = ArrayDeque<String>()
    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    init {
        runCatching { if (file.isFile) lines.addAll(file.readLines().takeLast(300)) }
    }

    @Synchronized
    fun say(what: String) {
        val line = "${LocalTime.now().format(clock)}  $what"
        lines.addLast(line)
        while (lines.size > 400) lines.removeFirst()
        println("lyra.log: $line")
        runCatching { file.parentFile?.mkdirs(); file.writeText(lines.joinToString("\n", postfix = "\n")) }
            .onFailure { println("lyra.log could not be written at ${file.absolutePath}: $it") }
    }

    fun failed(what: String, e: Throwable) = say("ERROR $what: ${e::class.simpleName}: ${e.message}")
}
