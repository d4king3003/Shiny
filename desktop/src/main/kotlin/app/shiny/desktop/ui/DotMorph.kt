package app.shiny.desktop.ui

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import java.awt.image.BufferedImage
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * One halftone print turning into another, dot by dot (core/designsystem/.../art/DotMorph.kt on the phone).
 * Every dot of the first is a particle with somewhere to be in the second: it lifts, drifts along a curve
 * and settles, shrinking in the air and swelling to the size the new picture wants of it.
 *
 * The phone does the motion in a mesh's vertex shader, which the desktop's Skia doesn't have. Here the same
 * sums run on the processor each frame, and the dots are drawn as round points, gathered by size into a
 * dozen calls: the same picture, a few milliseconds a frame (measured by `:desktop:statueProbe`).
 */

/** The figures behind Listen, in the order the phone shows them (photographs credited in third_party/STATUE_PHOTOS.md). */
val Statues = listOf("statue", "god_zeus", "god_hera", "god_apollo", "god_nike", "god_smyrna", "god_artemis", "god_poseidon", "god_athena", "god_hermes", "god_aphrodite", "god_dionysus")

/** One of [Statues], read from the app's own resources. */
fun statueImage(name: String): BufferedImage? =
    runCatching { Thread.currentThread().contextClassLoader.getResourceAsStream("statues/$name.jpg")?.use { javax.imageio.ImageIO.read(it) } }.getOrNull()

/** Brightness is matched in this many equal shares of the dots; within a share, nearby dots go to nearby places. */
private const val Shares = 24

/** Dots both ends leave smaller than this are never seen, and are left out. */
private const val SmallestPx = 0.35f

private const val CurveSide = 1024

/** How many sizes the dots are drawn in: a dot's radius is rounded to one of them, finer than an eye can tell. */
private const val Sizes = 16

/** A print's brightness where a dot of its screen stands: the picture cropped to fill the box, [focusY] its band down. */
class DotPrint(image: BufferedImage, width: Int, height: Int, private val contrast: Float, focusY: Float = 0.5f, stretch: Boolean = false) {
    private val bw = image.width
    private val bh = image.height
    private val pixels = image.getRGB(0, 0, bw, bh, null, 0, bw)
    private val scale = max(width.toFloat() / bw, height.toFloat() / bh)
    private val left = (width - bw * scale) / 2f
    private val top = (height - bh * scale) * focusY

    // A photograph that isn't a statue is spread over the whole range first: its darkest and lightest 3% are the ends.
    private val low: Float
    private val span: Float
    init {
        if (stretch) {
            val hist = IntArray(256)
            for (c in pixels) hist[((0.2126f * ((c shr 16) and 255) + 0.7152f * ((c shr 8) and 255) + 0.0722f * (c and 255))).toInt().coerceIn(0, 255)]++
            val cut = pixels.size * 0.03f
            var acc = 0f; var lo = 0
            while (lo < 254 && acc + hist[lo] < cut) { acc += hist[lo]; lo++ }
            acc = 0f; var hi = 255
            while (hi > lo + 1 && acc + hist[hi] < cut) { acc += hist[hi]; hi-- }
            low = lo / 255f
            span = ((hi - lo).coerceAtLeast(24)) / 255f
        } else { low = 0f; span = 1f }
    }

    fun tone(x: Float, y: Float): Float {
        val c = pixels[((y - top) / scale).toInt().coerceIn(0, bh - 1) * bw + ((x - left) / scale).toInt().coerceIn(0, bw - 1)]
        val l = ((0.2126f * ((c shr 16) and 255) + 0.7152f * ((c shr 8) and 255) + 0.0722f * (c and 255)) / 255f - low) / span
        return ((l - 0.5f) * contrast + 0.5f).coerceIn(0f, 1f)
    }
}

class DotMorph private constructor(
    private val n: Int,
    private val ox: FloatArray, private val oy: FloatArray,
    private val gx: FloatArray, private val gy: FloatArray,
    private val ra: FloatArray, private val rb: FloatArray,
    private val delay: FloatArray, private val seed: FloatArray,
    private val unit: Float,
    private val largest: Float,
) {
    /** How many dots it moves. */
    val dots: Int get() = n

    private val paint = Paint().apply {
        isAntiAlias = true
        mode = PaintMode.STROKE
        strokeCap = PaintStrokeCap.ROUND
        color = 0xFFFFFFFF.toInt()
    }
    private val coords = Array(Sizes) { FloatArray(n * 2) }
    private val counts = IntArray(Sizes)

    // The dots as sprites: each a small square showing a soft white disc, in batches of [Batch] squares, every
    // dot always drawn (one too small to see is a square of no size), so no array is made while it runs.
    private val batches = (n + Batch - 1) / Batch
    private val positions = Array(batches) { b -> FloatArray(quadsIn(b) * 8) }
    private val corners = Array(batches) { b -> FloatArray(quadsIn(b) * 8).also { c -> for (q in 0 until quadsIn(b)) { val o = q * 8; c[o] = 0f; c[o + 1] = 0f; c[o + 2] = SpritePx; c[o + 3] = 0f; c[o + 4] = SpritePx; c[o + 5] = SpritePx; c[o + 6] = 0f; c[o + 7] = SpritePx } } }
    private val indices = Array(batches) { b -> ShortArray(quadsIn(b) * 6).also { x -> for (q in 0 until quadsIn(b)) { val v = q * 4; val o = q * 6; x[o] = v.toShort(); x[o + 1] = (v + 1).toShort(); x[o + 2] = (v + 2).toShort(); x[o + 3] = v.toShort(); x[o + 4] = (v + 2).toShort(); x[o + 5] = (v + 3).toShort() } } }
    private fun quadsIn(b: Int) = min(Batch, n - b * Batch)
    private val spritePaint = Paint().apply {
        isAntiAlias = false
        shader = disc.makeShader(org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.FilterTileMode.CLAMP, org.jetbrains.skia.SamplingMode.LINEAR)
    }

    /** [t]: 0 is the first print, 0.94 and on the second. */
    fun draw(canvas: Canvas, t: Float) {
        for (i in 0 until n) {
            // The phone's vertex shader, line for line.
            val u = ((t / 0.94f - delay[i] * 0.46f) / 0.54f).coerceIn(0f, 1f)
            val e = u * u * (3f - 2f * u)
            val lift = sin(Math.PI.toFloat() * e)
            val wx = gx[i] - ox[i]
            val wy = gy[i] - oy[i]
            val bend = lift * (seed[i] - 0.5f) * 0.4f
            var cx = ox[i] + wx * e - wy * bend
            var cy = oy[i] + wy * e + wx * bend
            if (lift > 0f) {
                cx += sin(cy / (62f * unit) + seed[i] * 6.283f + t * 5f) * lift * 11f * unit
                cy += cos(cx / (54f * unit) + seed[i] * 4f + t * 4f) * lift * 11f * unit
            }
            val r = (ra[i] + (rb[i] - ra[i]) * e) * (1f - 0.38f * lift)
            // The sprite's disc reaches DiscOf of its half: the square is a little larger than the dot.
            val half = if (r < SmallestPx) 0f else r / DiscOf
            val p = positions[i / Batch]
            val o = (i % Batch) * 8
            p[o] = cx - half; p[o + 1] = cy - half
            p[o + 2] = cx + half; p[o + 3] = cy - half
            p[o + 4] = cx + half; p[o + 5] = cy + half
            p[o + 6] = cx - half; p[o + 7] = cy + half
        }
        for (b in 0 until batches) canvas.drawVertices(org.jetbrains.skia.VertexMode.TRIANGLES, positions[b], null, corners[b], indices[b], org.jetbrains.skia.BlendMode.MODULATE, spritePaint)
    }

    /** The first way: round points gathered by size. Kept to compare in the probes. */
    fun drawPoints(canvas: Canvas, t: Float) {
        counts.fill(0)
        val step = largest / (Sizes - 1)
        for (i in 0 until n) {
            // The phone's vertex shader, line for line.
            val u = ((t / 0.94f - delay[i] * 0.46f) / 0.54f).coerceIn(0f, 1f)
            val e = u * u * (3f - 2f * u)
            val lift = sin(Math.PI.toFloat() * e)
            val wx = gx[i] - ox[i]
            val wy = gy[i] - oy[i]
            val bend = lift * (seed[i] - 0.5f) * 0.4f
            var cx = ox[i] + wx * e - wy * bend
            var cy = oy[i] + wy * e + wx * bend
            if (lift > 0f) {
                val dx = sin(cy / (62f * unit) + seed[i] * 6.283f + t * 5f)
                val dy = cos(cx / (54f * unit) + seed[i] * 4f + t * 4f)
                cx += dx * lift * 11f * unit
                cy += dy * lift * 11f * unit
            }
            val r = (ra[i] + (rb[i] - ra[i]) * e) * (1f - 0.38f * lift)
            if (r < SmallestPx) continue
            val size = min(Sizes - 1, (r / step + 0.5f).toInt())
            val k = counts[size]
            coords[size][k] = cx
            coords[size][k + 1] = cy
            counts[size] = k + 2
        }
        for (s in 0 until Sizes) {
            if (counts[s] == 0) continue
            paint.strokeWidth = max(SmallestPx, s * step) * 2f
            canvas.drawPoints(coords[s].copyOf(counts[s]), paint)
        }
    }

    companion object {
        /** Squares per call: four corners each, within what a 16-bit index can count. */
        private const val Batch = 16_000
        private const val SpritePx = 64f
        private const val DiscOf = 0.9f

        /** A soft white disc filling [DiscOf] of a square: what every dot is drawn with. */
        private val disc: org.jetbrains.skia.Image by lazy {
            val s = org.jetbrains.skia.Surface.makeRasterN32Premul(SpritePx.toInt(), SpritePx.toInt())
            s.canvas.clear(0)
            s.canvas.drawCircle(SpritePx / 2f, SpritePx / 2f, SpritePx / 2f * DiscOf, Paint().apply { isAntiAlias = true; color = 0xFFFFFFFF.toInt() })
            s.makeImageSnapshot()
        }

        /** Position along a Hilbert curve: cells near on the curve are near on the page. */
        private fun along(x0: Int, y0: Int): Int {
            var x = x0
            var y = y0
            var d = 0
            var s = CurveSide / 2
            while (s > 0) {
                val rx = if (x and s != 0) 1 else 0
                val ry = if (y and s != 0) 1 else 0
                d += s * s * ((3 * rx) xor ry)
                if (ry == 0) {
                    if (rx == 1) {
                        x = CurveSide - 1 - x
                        y = CurveSide - 1 - y
                    }
                    val t = x
                    x = y
                    y = t
                }
                s /= 2
            }
            return d
        }

        /** The cells from darkest to brightest, in equal shares, each share along the curve. */
        private fun ranked(tones: FloatArray, curve: IntArray): IntArray {
            val n = tones.size
            val byTone = LongArray(n) { ((tones[it] * 65535f).toLong() shl 32) or it.toLong() }
            byTone.sort()
            val out = IntArray(n)
            var start = 0
            for (share in 1..Shares) {
                val end = share * n / Shares
                val part = LongArray(end - start) { k ->
                    val cell = (byTone[start + k] and 0xFFFFFFFFL).toInt()
                    (curve[cell].toLong() shl 32) or cell.toLong()
                }
                part.sort()
                part.forEachIndexed { k, v -> out[start + k] = (v and 0xFFFFFFFFL).toInt() }
                start = end
            }
            return out
        }

        /**
         * Pairs the dots of [a] with the dots of [b], as they stand on a box [width] by [height] at [dotPx]
         * apart and [angle] radians, ready to draw. Off the main thread.
         */
        fun build(a: DotPrint, b: DotPrint, width: Int, height: Int, dotPx: Float, angle: Float, unit: Float): DotMorph {
            val s = sin(angle)
            val k = cos(angle)
            val xs = floatArrayOf(0f, width * k, -height * s, width * k - height * s)
            val ys = floatArrayOf(0f, width * s, height * k, width * s + height * k)
            val iLow = floor(xs.min() / dotPx).toInt()
            val iHigh = ceil(xs.max() / dotPx).toInt()
            val jLow = floor(ys.min() / dotPx).toInt()
            val jHigh = ceil(ys.max() / dotPx).toInt()
            val room = (iHigh - iLow + 1) * (jHigh - jLow + 1)
            val cx = FloatArray(room)
            val cy = FloatArray(room)
            val curve = IntArray(room)
            val seeds = IntArray(room)
            var n = 0
            for (i in iLow..iHigh) for (j in jLow..jHigh) {
                val rx = (i + 0.5f) * dotPx
                val ry = (j + 0.5f) * dotPx
                val x = k * rx + s * ry
                val y = -s * rx + k * ry
                if (x < -dotPx || x > width + dotPx || y < -dotPx || y > height + dotPx) continue
                cx[n] = x
                cy[n] = y
                curve[n] = along(min(((x + dotPx) / (width + dotPx * 2) * (CurveSide - 1)).toInt(), CurveSide - 1), min(((y + dotPx) / (height + dotPx * 2) * (CurveSide - 1)).toInt(), CurveSide - 1))
                val h = (i * 73856093) xor (j * 19349663)
                seeds[n] = (h xor (h ushr 13)) and 255
                n++
            }
            val tonesA = FloatArray(n) { a.tone(cx[it], cy[it]) }
            val tonesB = FloatArray(n) { b.tone(cx[it], cy[it]) }
            val orderA = ranked(tonesA, curve.copyOf(n))
            val orderB = ranked(tonesB, curve.copyOf(n))
            val reach = dotPx * 0.66f
            fun radius(tone: Float) = sqrt(tone) * reach

            val keep = (0 until n).filter { max(radius(tonesA[orderA[it]]), radius(tonesB[orderB[it]])) >= SmallestPx }
            val m = keep.size
            val ox = FloatArray(m); val oy = FloatArray(m); val gx = FloatArray(m); val gy = FloatArray(m)
            val ra = FloatArray(m); val rb = FloatArray(m); val delay = FloatArray(m); val seed = FloatArray(m)
            keep.forEachIndexed { q, idx ->
                val c = orderA[idx]
                val g = orderB[idx]
                ox[q] = cx[c]; oy[q] = cy[c]; gx[q] = cx[g]; gy[q] = cy[g]
                ra[q] = radius(tonesA[c]); rb[q] = radius(tonesB[g])
                // From the foot of the picture up, a little unevenly: the face comes last (bytes on the phone).
                delay[q] = ((0.72f * (1f - cy[c] / height) + 0.28f * seeds[c] / 255f).coerceIn(0f, 1f) * 255f).toInt() / 255f
                seed[q] = seeds[c] / 255f
            }
            return DotMorph(m, ox, oy, gx, gy, ra, rb, delay, seed, unit, reach)
        }
    }
}
