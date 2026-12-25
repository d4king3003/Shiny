package app.shiny.desktop.audio

import app.aether.mix.Analyzer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Songs' tempo measured again from samples kept by AnalysisPeek (SHINY_DUMP): `./gradlew :desktop:tempoLab -Pdir=<folder>`.
 * Each file name may end in "_<bpm>" in the file's own name list below; this prints what is measured.
 */
fun main(args: Array<String>) {
    val dir = File(args.firstOrNull() ?: error("a folder"))
    for (f in dir.listFiles { x -> x.extension == "f32" }!!.sortedBy { it.name }) {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val x = FloatArray(b.remaining()).also { b.get(it) }
        val t0 = System.nanoTime()
        val (bpm, beat) = Analyzer.tempo(x)
        println("TEMPO %-26s %6.1f BPM  beat %s  (%.0f ms)".format(f.nameWithoutExtension, bpm ?: 0f, beat, (System.nanoTime() - t0) / 1e6))
    }
}
