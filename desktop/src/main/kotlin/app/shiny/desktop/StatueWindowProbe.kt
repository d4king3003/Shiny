package app.shiny.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.shiny.desktop.ui.DotMorph
import app.shiny.desktop.ui.DotPrint
import app.shiny.desktop.ui.statueImage
import kotlin.system.exitProcess

/**
 * The statues' dot morph in a real window, on the graphics card as Listen would draw it
 * (`./gradlew :desktop:statueWindowProbe`): it runs the morph over and over for eight seconds, then says how
 * long frames took to come and how long the drawing took, and closes.
 */
fun main() {
    val w = 950
    val h = 700
    val morph = DotMorph.build(DotPrint(statueImage("statue")!!, w, h, 1.45f, 0.18f), DotPrint(statueImage("god_zeus")!!, w, h, 1.45f, 0.18f), w, h, 2.9f, 0.6f, 1.26f)
    val gaps = ArrayList<Double>()
    val draws = ArrayList<Double>()
    application {
        Window(onCloseRequest = ::exitApplication, title = "Shiny: prueba de estatuas", state = rememberWindowState(size = DpSize(w.dp, h.dp))) {
            var t by remember { mutableFloatStateOf(0f) }
            LaunchedEffect(Unit) {
                val start = withFrameNanos { it }
                var last = start
                while (true) {
                    val now = withFrameNanos { it }
                    if (now - start > 1_000_000_000L) gaps += (now - last) / 1e6
                    last = now
                    t = ((now - start) / 1e9f % 4f) / 4f
                    if (now - start > 9_000_000_000L) break
                }
                println("STATUE renderer ${System.getenv("SKIKO_RENDER_API") ?: System.getProperty("skiko.renderApi") ?: "por defecto"}: ${gaps.size} frames asked, ${draws.size} drawn")
                if (gaps.size < 4 || draws.size < 4) exitProcess(1)
                val g = gaps.sorted()
                val d = draws.drop(minOf(30, draws.size / 2)).sorted()
                println("STATUE window: %d frames, gap median %.1f ms, 95th %.1f ms; drawing median %.1f ms, 95th %.1f ms".format(g.size, g[g.size / 2], g[(g.size * 0.95).toInt()], d[d.size / 2], d[(d.size * 0.95).toInt()]))
                exitProcess(0)
            }
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color.Black)
                val start = System.nanoTime()
                when (System.getenv("STATUE_DRAW")) {
                    "points" -> drawIntoCanvas { morph.drawPoints(it.nativeCanvas, t) }
                    // Only a small square moving: what a frame costs with nothing to draw.
                    "none" -> drawRect(Color.White, topLeft = androidx.compose.ui.geometry.Offset(t * size.width, 0f), size = androidx.compose.ui.geometry.Size(20f, 20f))
                    else -> drawIntoCanvas { morph.draw(it.nativeCanvas, t) }
                }
                draws += (System.nanoTime() - start) / 1e6
            }
        }
    }
}
