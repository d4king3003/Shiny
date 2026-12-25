package app.shiny.desktop

import app.shiny.desktop.ui.DotMorph
import app.shiny.desktop.ui.DotPrint
import app.shiny.desktop.ui.statueImage
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.system.exitProcess

/**
 * The statues' dot morph, measured before it's trusted on Listen (`./gradlew :desktop:statueProbe`): how long
 * one takes to make, how many dots it moves, and how long a frame takes to draw on the processor alone (the
 * window draws on the graphics card, so this is the worst case). Leaves three frames in the temp folder.
 */
fun main() {
    var failed = 0
    fun check(name: String, ok: Boolean, detail: String) { println("STATUE ${if (ok) "ok  " else "FAIL"} $name  ($detail)"); if (!ok) failed++ }
    for ((w, h, dot) in listOf(Triple(760, 560, 2.3f), Triple(950, 700, 2.9f))) {
        val a = statueImage("statue")!!
        val b = statueImage("god_zeus")!!
        val made = System.nanoTime()
        val morph = DotMorph.build(DotPrint(a, w, h, 1.45f, 0.18f), DotPrint(b, w, h, 1.45f, 0.18f), w, h, dot, 0.6f, dot / 2.3f)
        val makeMs = (System.nanoTime() - made) / 1e6
        check("a morph is made in good time", makeMs < 1500, "%dx%d at %.1f px: %d dots, %.0f ms".format(w, h, dot, morph.dots, makeMs))
        val surface = Surface.makeRasterN32Premul(w, h)
        val times = ArrayList<Double>()
        for (f in 0..120) {
            val t = f / 120f
            surface.canvas.clear(0xFF000000.toInt())
            val start = System.nanoTime()
            morph.draw(surface.canvas, t)
            surface.flushAndSubmit()
            times += (System.nanoTime() - start) / 1e6
            if (f == 0 || f == 50 || f == 120) surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)?.bytes?.let { File(System.getProperty("java.io.tmpdir"), "shiny-statue-${w}-$f.png").writeBytes(it) }
        }
        // The sums and the calls alone, recorded without drawing a pixel: what the processor pays before the drawing.
        val recorder = org.jetbrains.skia.PictureRecorder()
        val sums = ArrayList<Double>()
        for (f in 0..60) {
            val c = recorder.beginRecording(org.jetbrains.skia.Rect.makeWH(w.toFloat(), h.toFloat()))
            val start = System.nanoTime()
            morph.draw(c, f / 60f)
            sums += (System.nanoTime() - start) / 1e6
            recorder.finishRecordingAsPicture().close()
        }
        val sumsMedian = sums.drop(5).sorted()[sums.size / 2 - 3]
        val sorted = times.drop(5).sorted()
        // The window draws on the graphics card (`statueWindowProbe` measures it there); on the processor alone it's
        // only a reference. What the window's own thread pays each frame is the sums and the calls.
        check("the sums and calls of a frame fit within a 60 Hz frame", sumsMedian < 16.7, "median %.1f ms; drawn by the processor alone, median %.0f ms (reference only)".format(sumsMedian, sorted[sorted.size / 2]))
    }
    println(if (failed == 0) "STATUE ALL PASSED" else "STATUE $failed FAILED")
    exitProcess(if (failed == 0) 0 else 1)
}
