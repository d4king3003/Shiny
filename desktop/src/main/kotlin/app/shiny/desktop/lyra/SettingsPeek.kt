package app.shiny.desktop.lyra

import kotlin.system.exitProcess

/** Changes a setting in a folder of its own and says whether it reached the disk (`./gradlew :desktop:settingsPeek`). */
fun main() {
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-settings-peek").apply { deleteRecursively(); mkdirs() }
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val s = app.shiny.desktop.Settings(scope, java.io.File(folder, "settings.json"))
    s.change { it.copy(lyraVoice = "elevenlabs", lyraElevenVoice = "abc") }
    Thread.sleep(1500)
    val f = java.io.File(folder, "settings.json")
    println("PEEK written: ${f.isFile} ${if (f.isFile) f.readText() else ""}")
    val again = app.shiny.desktop.Settings(scope, f)
    println("PEEK read back: voice=${again.prefs.value.lyraVoice} id=${again.prefs.value.lyraElevenVoice}")
    exitProcess(0)
}
