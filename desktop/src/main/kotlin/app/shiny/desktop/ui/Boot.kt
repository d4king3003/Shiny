package app.shiny.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.delay
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Surface
import org.jetbrains.skia.Typeface
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/*
 * The liquid-lens boot film, as on the phone (core:designsystem's boot/LiquidLensBoot.kt): the cross
 * of light under a lens of oil, a chrome ball widening into a long low lens over the wordmark, type
 * that decodes into "Shiny" signed in the script. The film's timeline (LensFilm) and its shader
 * (LENS_SHADER) are the phone's own files; only what prepares the pictures for the shader is written
 * again here, for Skia on the desktop.
 */

/** The film, played once; a touch ends it early. */
@Composable
fun LiquidLensBoot(onFinished: () -> Unit, modifier: Modifier = Modifier, speed: Float = 1.2f) {
    val finish by rememberUpdatedState(onFinished)
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (t < LensFilm.DURATION) withFrameNanos { now -> t = min(LensFilm.DURATION, (now - start) / 1e9f * speed) }
        delay(450)
        finish()
    }
    BootFrame(t, modifier.pointerInput(Unit) { detectTapGestures { finish() } })
}

/** One frame of the film, [t] seconds in. */
@Composable
fun BootFrame(t: Float, modifier: Modifier = Modifier) {
    // If this computer's graphics can't run the lens, the wordmark stands alone, as on older phones.
    val kit = remember { runCatching { BootKit() }.getOrNull() }
    Canvas(modifier.fillMaxSize().background(Ink.Black)) {
        if (kit == null || runCatching { kit.draw(this, t) }.isFailure) drawLightCross(intensity = 1f, extent = size.minDimension * 0.3f)
    }
}

private fun face(file: String): Typeface? =
    BootKit::class.java.classLoader.getResourceAsStream("font/$file")?.use { FontMgr.default.makeFromData(Data.makeFromBytes(it.readBytes())) }

/** The alpha of every pixel of [image], row by row, 0 to 1. */
private fun alphas(image: Image): FloatArray {
    val bitmap = Bitmap.makeFromImage(image)
    val bytes = bitmap.readPixels(ImageInfo(image.width, image.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB), image.width * 4, 0, 0)
    return FloatArray(image.width * image.height) { i -> if (bytes == null) 0f else (bytes[i * 4 + 3].toInt() and 0xFF) / 255f }
}

private fun scaled(image: Image, w: Int, h: Int): Image {
    val surface = Surface.makeRasterN32Premul(w, h)
    surface.canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.LINEAR, null, true)
    return surface.makeImageSnapshot()
}

/** JetBrains Mono's punctuation, drawn once: the characters the floor of type is set in, and how each fills six points of its cell. */
internal class GlyphAtlas(val image: Image, val glyphWidth: Int, val glyphHeight: Int, val chars: String, val shapes: Array<FloatArray>, val coverage: FloatArray) {
    val count: Int get() = chars.length

    companion object {
        const val TYPE_CHARSET = " .'`,:;-_~^\"=+*<>!|/\\()[]{}#%@&$"
        val CIRCLES = arrayOf(floatArrayOf(0.3f, 0.22f), floatArrayOf(0.7f, 0.16f), floatArrayOf(0.3f, 0.52f), floatArrayOf(0.7f, 0.46f), floatArrayOf(0.3f, 0.82f), floatArrayOf(0.7f, 0.76f))
        const val CIRCLE_RADIUS = 0.2f

        const val RAMP_CANDIDATES = " .`',:;-~_^\"=+*<>!?|/\\()[]{}1ilrcxzvunjtfosaekhdbpqwmgyXZUJCLQ0OYEKHDBPRAMW#%&$@"

        /** Characters from the emptiest to the fullest, in [steps] even steps of ink: what a picture is rebuilt from. */
        fun ramp(steps: Int = 18): GlyphAtlas {
            val all = build(RAMP_CANDIDATES.toSet().joinToString(""), 24, 40, heavy = false)
            val order = all.chars.indices.sortedBy { all.coverage[it] }
            val most = all.coverage.maxOrNull()?.takeIf { it > 0f } ?: 1f
            val picked = ArrayList<Int>()
            for (s in 0 until steps) {
                val target = most * s / (steps - 1)
                val best = order.minByOrNull { kotlin.math.abs(all.coverage[it] - target) } ?: continue
                if (best !in picked) picked += best
            }
            return build(picked.sortedBy { all.coverage[it] }.map { all.chars[it] }.joinToString(""), 24, 40, heavy = false)
        }

        fun build(chars: String, w: Int = 48, h: Int = 80, heavy: Boolean = true): GlyphAtlas {
            val mono = face("jetbrains_mono.ttf")
            val bold = if (!heavy) mono else runCatching { mono?.makeClone(org.jetbrains.skia.FontVariation("wght", 700f)) }.getOrNull() ?: mono
            val font = Font(bold, h * 0.8f)
            val paint = Paint().apply { color = 0xFFFFFFFF.toInt(); isAntiAlias = true }
            val surface = Surface.makeRasterN32Premul(w * chars.length, h)
            val metrics = font.metrics
            val baseline = h / 2f - (metrics.ascent + metrics.descent) / 2f
            chars.forEachIndexed { i, ch ->
                val canvas = surface.canvas
                canvas.save()
                canvas.clipRect(Rect.makeXYWH(i * w.toFloat(), 0f, w.toFloat(), h.toFloat()))
                val s = ch.toString()
                canvas.drawString(s, i * w + w / 2f - font.measureTextWidth(s) / 2f, baseline, font, paint)
                canvas.restore()
            }
            val image = surface.makeImageSnapshot()
            val a = alphas(image)
            val raw = Array(chars.length) { FloatArray(6) }
            val coverage = FloatArray(chars.length)
            for (i in chars.indices) {
                var ink = 0f
                for (y in 0 until h) for (x in 0 until w) ink += a[y * image.width + i * w + x]
                coverage[i] = ink / (w * h)
                val r = CIRCLE_RADIUS * w
                for (k in 0 until 6) {
                    val px = CIRCLES[k][0] * w
                    val py = CIRCLES[k][1] * h
                    var sum = 0f
                    var n = 0
                    for (y in floor(py - r).toInt()..ceil(py + r).toInt()) for (x in floor(px - r).toInt()..ceil(px + r).toInt()) {
                        if (x < 0 || y < 0 || x >= w || y >= h) continue
                        if ((x - px) * (x - px) + (y - py) * (y - py) > r * r) continue
                        sum += a[y * image.width + i * w + x]
                        n++
                    }
                    raw[i][k] = if (n > 0) sum / n else 0f
                }
            }
            for (k in 0 until 6) {
                val m = raw.maxOf { it[k] }.coerceAtLeast(1e-6f)
                for (i in chars.indices) raw[i][k] /= m
            }
            return GlyphAtlas(image, w, h, chars, raw, coverage)
        }
    }
}

/** A mark the lens stands over (the cross, the wordmark): its picture, and where it sits so its ink fills the shot's slot. */
private class Mark(val full: Image, val rect: FloatArray) {
    val shader: Shader = full.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
    private var small: FloatArray? = null
    private var smallW = 0
    private var smallH = 0
    private var smallFor = 0f

    /** How much ink there is at ([x], [y]), seen through a cell [footprint] across. */
    fun coverage(x: Float, y: Float, footprint: Float): Float {
        val u = (x - rect[0]) / rect[2]
        val v = (y - rect[1]) / rect[3]
        if (u < 0f || v < 0f || u > 1f || v > 1f) return 0f
        if (small == null || smallFor != footprint) prepareSmall(footprint)
        val px = small!!
        val fx = u * (smallW - 1)
        val fy = (1f - v) * (smallH - 1)
        val x0 = floor(fx).toInt().coerceIn(0, smallW - 1)
        val y0 = floor(fy).toInt().coerceIn(0, smallH - 1)
        val x1 = min(x0 + 1, smallW - 1)
        val y1 = min(y0 + 1, smallH - 1)
        val ax = fx - x0
        val ay = fy - y0
        fun a(xx: Int, yy: Int) = px[yy * smallW + xx]
        val top = a(x0, y0) * (1 - ax) + a(x1, y0) * ax
        val bottom = a(x0, y1) * (1 - ax) + a(x1, y1) * ax
        return top * (1 - ay) + bottom * ay
    }

    private fun prepareSmall(footprint: Float) {
        val targetW = max(8, (rect[2] / footprint).roundToInt())
        var b = full
        while (b.width / 2 >= targetW) b = scaled(b, b.width / 2, max(1, b.height / 2))
        val h = max(1, (targetW.toFloat() * full.height / full.width).roundToInt())
        b = scaled(b, targetW, h)
        small = alphas(b)
        smallW = b.width
        smallH = b.height
        smallFor = footprint
    }

    companion object {
        const val TEXELS_PER_UNIT = 1400f

        /** The cross of light, square. */
        fun symbol(shot: LensFilm.Shot): Mark {
            val px = (TEXELS_PER_UNIT * shot.slotH).roundToInt()
            val image = ImageBitmap(px, px)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), Size(px.toFloat(), px.toFloat())) { drawLightCross(intensity = 1.25f) }
            return fit(Image.makeFromBitmap(image.asSkiaBitmap()), shot)
        }

        /** Shiny, signed in the script. */
        fun wordmark(shot: LensFilm.Shot): Mark {
            val font = Font(face("pinyon_script.ttf"), TEXELS_PER_UNIT * shot.slotH * 0.62f)
            val paint = Paint().apply { color = 0xFFFFFFFF.toInt(); isAntiAlias = true }
            val text = "Shiny"
            val wide = font.measureTextWidth(text)
            // Room at both sides: the script's swashes reach past what its letters measure.
            val w = (wide * 1.3f).roundToInt()
            val h = (font.size * 1.6f).roundToInt()
            val surface = Surface.makeRasterN32Premul(w, h)
            val metrics = font.metrics
            surface.canvas.drawString(text, w / 2f - wide / 2f, h / 2f - (metrics.ascent + metrics.descent) / 2f, font, paint)
            return fit(surface.makeImageSnapshot(), shot)
        }

        /** Where the whole picture sits so its visible ink fills the shot's slot. */
        private fun fit(image: Image, shot: LensFilm.Shot): Mark {
            val a = alphas(image)
            var minX = image.width; var minY = image.height; var maxX = -1; var maxY = -1
            for (y in 0 until image.height) for (x in 0 until image.width) {
                if (a[y * image.width + x] > 12f / 255f) {
                    if (x < minX) minX = x; if (x > maxX) maxX = x
                    if (y < minY) minY = y; if (y > maxY) maxY = y
                }
            }
            if (maxX < 0) { minX = 0; minY = 0; maxX = image.width - 1; maxY = image.height - 1 }
            val bx = minX.toFloat() / image.width
            val by = minY.toFloat() / image.height
            val bw = (maxX - minX + 1).toFloat() / image.width
            val bh = (maxY - minY + 1).toFloat() / image.height
            val aspect = image.width.toFloat() / image.height
            val inkAspect = bw * aspect / bh
            val inkW = min(shot.slotW, shot.slotH * inkAspect)
            val width = inkW / bw
            val height = width / aspect
            val cx = shot.slotCenterX - (bx + bw / 2 - 0.5f) * width
            val cy = shot.slotCenterY + (by + bh / 2 - 0.5f) * height
            return Mark(image, floatArrayOf(cx - width / 2, cy - height / 2, width, height))
        }
    }
}

/** The floor of type under the lens: for every cell, which character best draws the mark there. */
private class TypeFloor(private val atlas: GlyphAtlas) {
    var originX = 0f; var originY = 0f; var cellW = 1f; var cellH = 1f; var cols = 1; var rows = 1
    var shader: Shader? = null
    private var key: String? = null
    private val dot = atlas.chars.indexOf('.').coerceAtLeast(0)

    fun build(aspect: Float, half: Float, mark: Mark, rect: FloatArray) {
        cellH = 2f / ROWS
        cellW = cellH * atlas.glyphWidth / atlas.glyphHeight
        val hw = aspect * half + MARGIN
        val hh = half + MARGIN
        originX = floor(-hw / cellW) * cellW
        originY = floor(-hh / cellH) * cellH
        cols = ceil(2 * hw / cellW).toInt() + 2
        rows = ceil(2 * hh / cellH).toInt() + 2
        val k = "$cols|$rows|${rect.joinToString()}|${System.identityHashCode(mark)}"
        if (k == key) return
        key = k
        // Each cell as the shader reads it: red the character, green whether it's lit, blue how much ink.
        val bytes = ByteArray(cols * rows * 4)
        for (i in 0 until cols * rows) { bytes[i * 4] = dot.toByte(); bytes[i * 4 + 3] = 0xFF.toByte() }
        val footprint = 2f * GlyphAtlas.CIRCLE_RADIUS * cellW
        val cx0 = max(0, floor((rect[0] - originX) / cellW).toInt() - 1)
        val cx1 = min(cols - 1, ceil((rect[0] + rect[2] - originX) / cellW).toInt() + 1)
        val cy0 = max(0, floor((rect[1] - originY) / cellH).toInt() - 1)
        val cy1 = min(rows - 1, ceil((rect[1] + rect[3] - originY) / cellH).toInt() + 1)
        val v = FloatArray(6)
        for (cy in cy0..cy1) for (cx in cx0..cx1) {
            val lx = originX + cx * cellW
            val ly = originY + cy * cellH
            var top = 0f
            for (i in 0 until 6) {
                val c = GlyphAtlas.CIRCLES[i]
                v[i] = mark.coverage(lx + c[0] * cellW, ly + (1f - c[1]) * cellH, footprint)
                if (v[i] > top) top = v[i]
            }
            if (top < 0.04f) continue
            val mean = v.sum() / 6f
            for (i in 0 until 6) v[i] = (v[i] / top).pow(CONTRAST) * top
            var best = 0
            var bestD = Float.MAX_VALUE
            for (g in 0 until atlas.count) {
                val s = atlas.shapes[g]
                var d = 0f
                for (i in 0 until 6) { val e = s[i] - v[i]; d += e * e }
                if (d < bestD) { bestD = d; best = g }
            }
            val at = (cy * cols + cx) * 4
            bytes[at] = best.toByte()
            bytes[at + 1] = 0xFF.toByte()
            bytes[at + 2] = (mean * 255).roundToInt().coerceIn(0, 255).toByte()
        }
        val image = Image.makeRaster(ImageInfo(cols, rows, ColorType.RGBA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB), bytes, cols * 4)
        shader = image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT)
    }

    private companion object {
        const val ROWS = 90f
        const val MARGIN = 0.8f
        const val CONTRAST = 1.6f
    }
}

/** Everything the film needs made once: the shader, the characters, the two marks. */
private class BootKit {
    private val effect = RuntimeEffect.makeForShader(LENS_SHADER)
    private val atlas = GlyphAtlas.build(GlyphAtlas.TYPE_CHARSET)
    private val atlasShader = atlas.image.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.LINEAR)
    private val marks = listOf(Mark.symbol(LensFilm.SYMBOL), Mark.wordmark(LensFilm.WORDMARK))
    private val floor = TypeFloor(atlas)

    fun draw(scope: DrawScope, t: Float) = with(scope) {
        val index = if (t >= LensFilm.WORDMARK.start) 1 else 0
        val shot = LensFilm.SHOTS[index]
        val mark = marks[index]
        val f = LensFilm.frame(shot, t - shot.start)
        val look = shot.look
        val aspect = size.width / size.height
        val half = LensFilm.viewHalf(aspect)
        // The symbol falls away into the cut: its rect shrinks about its centre.
        val k = f.recede
        val rect = floatArrayOf(mark.rect[0] + mark.rect[2] * (1 - k) / 2, mark.rect[1] + mark.rect[3] * (1 - k) / 2, mark.rect[2] * k, mark.rect[3] * k)
        floor.build(aspect, half, mark, rect)
        val s = RuntimeShaderBuilder(effect)
        s.uniform("res", size.width, size.height)
        s.uniform("viewHalf", half)
        s.uniform("aspect", aspect)
        s.child("markTex", mark.shader)
        s.uniform("markRect", rect[0], rect[1], rect[2], rect[3])
        s.uniform("markSize", mark.full.width.toFloat(), mark.full.height.toFloat())
        s.uniform("ink", 0.93f, 0.947f, 1f)
        s.uniform("floorCol", 0.0012f, 0.0014f, 0.002f)
        s.uniform("depth", look.depth)
        s.uniform("ior", look.ior)
        s.uniform("dispersion", f.dispersion)
        s.uniform("knee", look.dispersionKnee)
        s.uniform("slopeCap", look.maxSlope)
        s.uniform("samples", 8f)
        s.uniform("reflectAmt", f.reflect)
        s.uniform("softbox", look.softbox)
        s.uniform("walls", look.horizon)
        s.uniform("ringLight", look.ringLight)
        s.uniform("ringSpread", look.ringLightWidth)
        s.uniform("ball", shot.dome.centerX, shot.dome.centerY, f.ballZ, shot.ballRadius)
        s.uniform("domeCenter", shot.dome.centerX, shot.dome.centerY)
        s.uniform("dome", f.radius, f.height, f.exponent)
        s.uniform("domeAspect", f.aspect)
        s.uniform("shapeP", f.crown, f.flat, f.shoulder)
        s.uniform("edgeP", f.edge)
        s.uniform("wave", f.ring, look.ringWidth, look.ringWavelength, f.ringReach)
        s.uniform("wavePhase", f.wavePhase)
        s.uniform("ripple", f.ripple, look.rippleWavelength, f.ripplePhase, look.rippleReach)
        s.uniform("reveal", look.reveal)
        s.uniform("revealSoft", look.revealSoft)
        s.uniform("seed", 0f)
        s.uniform("typed", 1f)
        s.child("typeMap", floor.shader!!)
        s.uniform("typeOrigin", floor.originX, floor.originY)
        s.uniform("typeCell", floor.cellW, floor.cellH)
        s.uniform("typeDims", floor.cols.toFloat(), floor.rows.toFloat())
        s.child("atlas", atlasShader)
        s.uniform("glyphPx", atlas.glyphWidth.toFloat(), atlas.glyphHeight.toFloat())
        s.uniform("resolve", f.resolve)
        s.uniform("dots", 0.05f * f.dots)
        s.uniform("balance", look.balance[0], look.balance[1], look.balance[2])
        s.uniform("vignette", look.vignette)
        s.uniform("exposure", look.exposure)
        s.uniform("fade", f.fade)
        s.uniform("saturation", look.saturation)
        s.uniform("blackLevel", look.black)
        val lens = Paint().apply { shader = s.makeShader() }
        drawIntoCanvas { it.nativeCanvas.drawRect(Rect.makeWH(size.width, size.height), lens) }
    }
}
