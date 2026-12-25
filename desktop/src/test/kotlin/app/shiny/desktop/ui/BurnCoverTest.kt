package app.shiny.desktop.ui

import org.jetbrains.skia.*
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull

class BurnCoverTest {
    @Test fun burnsAndShowsInStages() {
        val effect = RuntimeEffect.makeForShader(BURN)
        val src = Surface.makeRasterN32Premul(268, 268)
        src.canvas.clear(0xFF2E86DE.toInt()); src.canvas.drawRect(Rect.makeXYWH(0f, 134f, 268f, 134f), Paint().apply { color = 0xFFEE5A24.toInt() })
        val img = src.makeImageSnapshot()
        val out = Surface.makeRasterN32Premul(268 * 5, 268)
        out.canvas.clear(0xFF202020.toInt())
        for ((i, t) in listOf(0.1f, 0.3f, 0.5f, 0.7f, 0.9f).withIndex()) {
            val s = RuntimeShaderBuilder(effect)
            s.child("image", img.makeShader())
            s.uniform("size", 268f, 268f); s.uniform("t", t)
            out.canvas.save(); out.canvas.translate(268f * i, 0f)
            out.canvas.drawRect(Rect.makeWH(268f, 268f), Paint().apply { shader = s.makeShader() })
            out.canvas.restore()
        }
        val data = out.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)
        assertNotNull(data)
        File(System.getProperty("burn.out") ?: "build/burn.png").writeBytes(data.bytes)
    }
}
