package app.shiny.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import app.aether.core.model.Artwork
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import kotlin.math.max

/** The ways a cover is printed on Now Playing, in the order Settings offers them. */
val CoverTreatments = listOf("Original", "Mono", "Semitono", "ASCII", "Tramado")

// One compiled shader per treatment for the whole app (the phone's own: ArtShaders).
private val effects = HashMap<Int, RuntimeEffect?>()
private fun effectFor(treatment: Int): RuntimeEffect? = synchronized(effects) {
    effects.getOrPut(treatment) {
        runCatching {
            RuntimeEffect.makeForShader(
                when (treatment) {
                    1 -> ArtShaders.MONOCHROME
                    2 -> ArtShaders.HALFTONE
                    3 -> ArtShaders.ASCII
                    else -> ArtShaders.DITHER
                },
            )
        }.getOrNull()
    }
}

private val ramp by lazy { runCatching { GlyphAtlas.ramp() }.getOrNull() }

/**
 * A cover printed as the listener chose: as it is, in black and white with grain, as a dot screen,
 * rebuilt from characters, or dithered. The picture is fetched once and the print drawn by the same
 * shaders the phone uses.
 */
@Composable
fun TreatedCover(artwork: Artwork, treatment: Int, modifier: Modifier = Modifier, shape: Shape = CardShape) {
    val effect = if (treatment == 0) null else effectFor(treatment)
    val atlas = if (treatment == 3) ramp else null
    if (effect == null || (treatment == 3 && atlas == null)) {
        Picture(artwork, 900, modifier, shape)
        return
    }
    val url = artwork.url(900)
    val image by produceState<Image?>(null, url) {
        value = null
        if (url == null) return@produceState
        value = runCatching {
            val context = PlatformContext.INSTANCE
            val result = SingletonImageLoader.get(context).execute(ImageRequest.Builder(context).data(pictureModel(url)).build())
            (result as? SuccessResult)?.image?.toBitmap()?.let { Image.makeFromBitmap(it) }
        }.getOrNull()
    }
    val glyphs = remember(atlas) { atlas?.image?.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR) }
    Box(modifier.clip(shape).background(Ink.Coal)) {
        val picture = image ?: return@Box
        Canvas(Modifier.fillMaxSize()) {
            // The picture fills the box, cropped about its centre.
            val k = max(size.width / picture.width, size.height / picture.height)
            val placed = Matrix33.makeTranslate((size.width - picture.width * k) / 2f, (size.height - picture.height * k) / 2f).makeConcat(Matrix33.makeScale(k, k))
            val s = RuntimeShaderBuilder(effect)
            s.child("image", picture.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR, placed))
            s.uniform("size", size.width, size.height)
            s.uniform("time", 0f)
            s.uniform("exposure", 1f)
            s.uniform("develop", 0f)
            when (treatment) {
                1 -> { s.uniform("contrast", 1.12f); s.uniform("grain", 0.5f) }
                2 -> { s.uniform("contrast", 1.1f); s.uniform("grain", 0.3f); s.uniform("dotPx", 4.5.dp.toPx()); s.uniform("angle", 0.785f) }
                3 -> {
                    val cell = 5.dp.toPx()
                    s.uniform("contrast", 1.25f); s.uniform("grain", 0.4f)
                    s.child("glyphs", glyphs!!)
                    s.uniform("cell", cell, cell * atlas!!.glyphHeight / atlas.glyphWidth)
                    s.uniform("glyphPx", atlas.glyphWidth.toFloat(), atlas.glyphHeight.toFloat())
                    s.uniform("glyphCount", atlas.count.toFloat())
                    s.uniform("floorLevel", 0.06f)
                }
                else -> { s.uniform("contrast", 1.1f); s.uniform("grain", 0f); s.uniform("dotPx", 1.6.dp.toPx()) }
            }
            val print = Paint().apply { shader = s.makeShader() }
            drawIntoCanvas { it.nativeCanvas.drawRect(Rect.makeWH(size.width, size.height), print) }
        }
    }
}
