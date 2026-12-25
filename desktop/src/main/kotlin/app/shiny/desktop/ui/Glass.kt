package app.shiny.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Glass, for the desktop. On the phone it's Kyant's Backdrop (a lens that bends what's behind it);
 * here it's the same idea in what Compose for the desktop offers: whatever stands behind a pane is
 * recorded once as it's drawn, and the pane draws that again through a deep blur, under a dark tint
 * and a rim of light. Only what can be touched is glass.
 */

/** What stands behind the glass: the page, as it was last drawn, and where it is in the window. */
class Backdrop {
    var layer: GraphicsLayer? = null
    var origin by mutableStateOf(Offset.Zero)
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** Records this content as it's drawn, for the glass over it to sample. The glass must not be inside it. */
@Composable
fun Modifier.backdropSource(backdrop: Backdrop): Modifier {
    val layer = rememberGraphicsLayer()
    backdrop.layer = layer
    return this
        .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
}

/** The rim of light round a pane of glass: brightest at its top edge, as if lit from above. */
val LensRim = Brush.verticalGradient(0f to Color.White.copy(alpha = 0.34f), 0.35f to Color.White.copy(alpha = 0.07f), 1f to Color.White.copy(alpha = 0.16f))

/** A pane of glass in [shape]: what's behind it frosted, darkened by [tint], with the rim of light. */
@Composable
fun Modifier.glass(shape: Shape, blur: Dp = 30.dp, tint: Color = Color(0x8C000000)): Modifier {
    val backdrop = LocalBackdrop.current
    val frost = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    return this
        .onGloballyPositioned { at = it.positionInRoot() }
        .clip(shape)
        .drawWithContent {
            val behind = backdrop?.layer
            if (behind != null) {
                // The page behind, drawn again into a layer of its own that Skia blurs as it's laid down.
                val sigma = blur.toPx() / 2f
                val frosting = org.jetbrains.skia.Paint().apply { imageFilter = org.jetbrains.skia.ImageFilter.makeBlur(sigma, sigma, org.jetbrains.skia.FilterTileMode.CLAMP) }
                drawRect(Color.Black)
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.saveLayer(org.jetbrains.skia.Rect.makeWH(size.width, size.height), frosting)
                    translate(backdrop.origin.x - at.x, backdrop.origin.y - at.y) { drawLayer(behind) }
                    canvas.nativeCanvas.restore()
                }
            } else drawRect(Ink.Coal)
            drawRect(tint)
            drawContent()
            // Twice the hairline's width: the clip keeps the inner half.
            drawOutline(shape.createOutline(size, layoutDirection, this), LensRim, style = Stroke(2.dp.toPx()))
        }
}
