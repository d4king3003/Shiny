package app.shiny.desktop.audio

import app.aether.core.model.Outcome
import app.aether.core.model.Track

/**
 * Real songs measured (`./gradlew :desktop:analysisPeek -Pq="boom clap charli xcx=92/12B|..."`): each search's first
 * song, its tempo and key as measured here, beside what's expected (after the "=") when given.
 */
fun main(args: Array<String>): Unit = kotlinx.coroutines.runBlocking {
    val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val folder = java.io.File(System.getProperty("java.io.tmpdir"), "shiny-analysis-peek").apply { deleteRecursively(); mkdirs() }
    val shiny = app.shiny.desktop.services(scope, folder, language = "es", volume = 0f, output = { RecordingOutput() }, keptIn = java.io.File(folder, "Music"))
    // With SHINY_DUMP set, each song's samples are kept there (raw floats) for TempoLab.
    System.getenv("SHINY_DUMP")?.let { dir ->
        java.io.File(dir).mkdirs()
        shiny.analysis.onSamples = { t, s ->
            val bytes = java.nio.ByteBuffer.allocate(s.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { asFloatBuffer().put(s) }
            java.io.File(dir, t.title.filter { it.isLetterOrDigit() }.take(24) + ".f32").writeBytes(bytes.array())
        }
    }
    for (q in args.joinToString(" ").split('|')) {
        val (words, expected) = q.split('=').let { it[0].trim() to it.getOrNull(1)?.trim() }
        val t = (shiny.source.search(words) as? Outcome.Ok)?.value?.items?.filterIsInstance<Track>()?.firstOrNull { it.available } ?: continue
        val t0 = System.nanoTime()
        val a = shiny.analysis.now(t)
        println("ANALYSIS ${t.title} — ${t.artistLine} [${t.kind}]: ${a?.bpm} BPM, ${a?.camelot} (${a?.keyName})  expected $expected  (%.1f s)".format((System.nanoTime() - t0) / 1e9))
    }
    kotlin.system.exitProcess(0)
}
