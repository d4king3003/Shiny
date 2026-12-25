package app.shiny.desktop.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.RuntimeEffect
import org.jetbrains.skia.RuntimeShaderBuilder

/** The cover going out: it chars and burns away from the bottom up, an ember line eating it, and what's behind shows through. */
internal const val BURN = """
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
    float char = clamp((d - 0.07) / 0.16, 0.0, 1.0);
    rgb = rgb * half(mix(0.12, 1.0, char));
    float glow = 1.0 - clamp(d / 0.07, 0.0, 1.0);
    half3 fire = mix(half3(1.0, 0.25, 0.02), half3(1.0, 0.9, 0.45), half(glow * glow));
    float ember = 1.0 - clamp((d - 0.03) / 0.22, 0.0, 1.0);
    rgb = mix(rgb, fire, half(clamp(glow * 1.2 + ember * 0.35, 0.0, 1.0)));
    return half4(rgb * c.a, c.a);
}
"""

private val burnEffect by lazy { runCatching { RuntimeEffect.makeForShader(BURN) }.getOrNull() }

/** Whatever is inside burns away as [progress] goes from 0 (whole) to 1 (gone). */
fun Modifier.burning(progress: () -> Float): Modifier = graphicsLayer {
    val effect = burnEffect ?: return@graphicsLayer
    val s = RuntimeShaderBuilder(effect)
    s.uniform("size", size.width, size.height)
    s.uniform("t", progress())
    renderEffect = ImageFilter.makeRuntimeShader(s, "image", null).asComposeRenderEffect()
}
