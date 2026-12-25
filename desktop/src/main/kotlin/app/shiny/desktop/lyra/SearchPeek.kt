package app.shiny.desktop.lyra

/** Prints what the catalogue answers to a few searches (`./gradlew :desktop:searchPeek -Pq="a|b"`): for writing checks against what's really there. */
fun main(args: Array<String>): Unit = kotlinx.coroutines.runBlocking {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-search-peek").apply { mkdirs() }
    val shiny = app.shiny.desktop.services(scope, folder, language = "es", volume = 0f, output = { app.shiny.desktop.audio.RecordingOutput() }, keptIn = java.io.File(folder, "Music"))
    for (q in args.joinToString(" ").split('|')) {
        println("== $q")
        (shiny.source.search(q.trim()) as? app.aether.core.model.Outcome.Ok)?.value?.items?.filterIsInstance<app.aether.core.model.Track>()?.take(6)?.forEach { println("   ${it.title} — ${it.artistLine}  [plays=${it.plays} kind=${it.kind}]") }
    }
    kotlin.system.exitProcess(0)
}
