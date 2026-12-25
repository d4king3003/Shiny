package app.aether.ui.player

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer

/** The cover going out: it chars and burns away from the bottom up, an ember line eating it, and what's behind shows through. */
private const val BURN = """
uniform shader image;
uniform float2 size;
uniform float t;

float hash(float2 p) { return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }
float noise(float2 p) {
    float2 i = floor(p); float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1, 0)), f.x), mix(hash(i + float2(0, 1)), hash(i + float2(1, 1)), f.x), f.y);
}
float fbm(float2 p) { return 0.5 * noise(p) + 0.25 * noise(p * 2.0) + 0.125 * noise(p * 4.0) + 0.0625 * noise(p * 8.0); }

half4 main(float2 p) {
    half4 c = image.eval(p);
    float2 uv = p / size;
    float v = 0.7 * fbm(uv * 5.0) / 0.9375 + 0.3 * (1.0 - uv.y);
    float b = t * 1.3 - 0.3;
    float d = v - b;
    if (d < 0.0) return half4(0);
    half3 rgb = c.rgb;
    float charred = clamp((d - 0.07) / 0.16, 0.0, 1.0);
    rgb = rgb * half(mix(0.12, 1.0, charred));
    float glow = 1.0 - clamp(d / 0.07, 0.0, 1.0);
    half3 fire = mix(half3(1.0, 0.25, 0.02), half3(1.0, 0.9, 0.45), half(glow * glow));
    float ember = 1.0 - clamp((d - 0.03) / 0.22, 0.0, 1.0);
    rgb = mix(rgb, fire, half(clamp(glow * 1.2 + ember * 0.35, 0.0, 1.0)));
    return half4(rgb * c.a, c.a);
}
"""

/**
 * Whatever is inside burns away as [progress] goes from 0 (whole) to 1 (gone). Android 13 and later do it in a shader;
 * older phones with a noise picture used as a mask (the same fire, a little less fine); and if even that can't be had,
 * the picture is drawn as it is.
 */
fun Modifier.burnAway(progress: () -> Float): Modifier =
    if (Build.VERSION.SDK_INT >= 33) composed {
        val shader = remember { runCatching { makeBurn() }.getOrNull() }
        if (shader == null) Modifier.burnWithMask(progress)
        else Modifier.graphicsLayer {
            renderEffect = runCatching {
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("t", progress())
                RenderEffect.createRuntimeShaderEffect(shader, "image").asComposeRenderEffect()
            }.getOrNull()
        }
    } else burnWithMask(progress)

@RequiresApi(33)
private fun makeBurn() = RuntimeShader(BURN)

/** The same height-and-noise field the shader uses, baked once into a small picture (light is far, dark is near). */
private val burnField: ImageBitmap by lazy {
    val n = 96
    val px = IntArray(n * n)
    fun hash(x: Int, y: Int): Float { var h = x * 374761393 + y * 668265263; h = (h xor (h ushr 13)) * 1274126177; return ((h xor (h ushr 16)) and 0xffff) / 65535f }
    fun noise(x: Float, y: Float): Float {
        val xi = kotlin.math.floor(x).toInt(); val yi = kotlin.math.floor(y).toInt()
        var fx = x - xi; var fy = y - yi
        fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy)
        val a = hash(xi, yi); val b = hash(xi + 1, yi); val c = hash(xi, yi + 1); val d = hash(xi + 1, yi + 1)
        return (a + (b - a) * fx) + ((c + (d - c) * fx) - (a + (b - a) * fx)) * fy
    }
    for (y in 0 until n) for (x in 0 until n) {
        val u = x / n.toFloat(); val w = y / n.toFloat()
        val f = 0.5f * noise(u * 5, w * 5) + 0.25f * noise(u * 10, w * 10) + 0.125f * noise(u * 20, w * 20) + 0.0625f * noise(u * 40, w * 40)
        val v = (0.7f * f / 0.9375f + 0.3f * (1f - w)).coerceIn(0f, 1f)
        val g = (v * 255).toInt()
        px[y * n + x] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    }
    android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

/** A mask: the field's level against [level], hard-edged, as alpha; [colour] gives it a colour of its own (else it keeps the picture's). */
private fun cut(level: Float, colour: Int?): ColorFilter {
    val k = 36f
    val e = -255f * k * level
    val rgb = colour
    return ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        0f, 0f, 0f, 0f, if (rgb != null) ((rgb shr 16) and 255).toFloat() else 0f,
        0f, 0f, 0f, 0f, if (rgb != null) ((rgb shr 8) and 255).toFloat() else 0f,
        0f, 0f, 0f, 0f, if (rgb != null) (rgb and 255).toFloat() else 0f,
        k, 0f, 0f, 0f, e,
    )))
}

private fun Modifier.burnWithMask(progress: () -> Float): Modifier = composed {
    val still = rememberGraphicsLayer()
    Modifier
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            val t = progress().coerceIn(0f, 1f)
            if (t <= 0.001f) { drawContent(); return@drawWithContent }
            val b = t * 1.3f - 0.3f
            val whole = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt())
            still.record { this@drawWithContent.drawContent() }
            // The picture; fire laid over what is past the burn line; the picture again where it hasn't yet caught; and what is burnt, gone.
            drawLayer(still)
            drawImage(burnField, dstSize = whole, colorFilter = cut(b, 0xFFFF6A10.toInt()), blendMode = BlendMode.SrcAtop)
            drawIntoCanvas { canvas ->
                canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height), androidx.compose.ui.graphics.Paint())
                drawLayer(still)
                drawImage(burnField, dstSize = whole, colorFilter = cut(b + 0.07f, null), blendMode = BlendMode.DstIn)
                canvas.restore()
            }
            drawImage(burnField, dstSize = whole, colorFilter = cut(b, null), blendMode = BlendMode.DstIn)
        }
}
