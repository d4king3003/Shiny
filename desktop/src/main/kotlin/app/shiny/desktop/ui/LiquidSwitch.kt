package app.shiny.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * An on/off switch of the app's glass: a capsule with the lens's rim, and a drop of glass inside it that slides from
 * one end to the other on a spring. Pressed, the drop swells; moving, it stretches the way it's going and settles with
 * a little give, as liquid would. Off, the capsule is clear glass and the drop white; on, the capsule fills with white
 * and the drop turns to dark glass. Tapped, it changes; dragged, it follows the hand and lands on the nearer side.
 */
@Composable
fun LiquidSwitch(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val position = remember { Animatable(if (on) 1f else 0f) }
    val press = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val change by rememberUpdatedState(onChange)
    // Slightly under-damped: the drop overshoots a hair and comes back, a liquid's settling.
    LaunchedEffect(on) { if (!dragging) position.animateTo(if (on) 1f else 0f, Motion.fluid(0.42f, 0.74f)) }
    val width = 58.dp
    val height = 32.dp
    Canvas(
        modifier.size(width, height)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        scope.launch { press.animateTo(1f, Motion.fluid(0.25f, 0.8f)) }
                        tryAwaitRelease()
                        scope.launch { press.animateTo(0f, Motion.fluid(0.35f, 0.8f)) }
                    },
                    onTap = { change(!on) },
                )
            }
            .pointerInput(Unit) {
                val travel = (width - height).toPx()
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true; scope.launch { press.animateTo(1f, Motion.fluid(0.25f, 0.8f)) } },
                    onDragEnd = {
                        dragging = false
                        val goesOn = position.value > 0.5f
                        scope.launch { press.animateTo(0f, Motion.fluid(0.35f, 0.8f)) }
                        scope.launch { position.animateTo(if (goesOn) 1f else 0f, Motion.fluid(0.42f, 0.74f)) }
                        if (goesOn != on) change(goesOn)
                    },
                    onDragCancel = { dragging = false; scope.launch { press.animateTo(0f) } },
                ) { _, dx -> scope.launch { position.snapTo((position.value + dx / travel).coerceIn(-0.08f, 1.08f)) } }
            },
    ) {
        val p = position.value.coerceIn(0f, 1f)
        val r = size.height / 2f
        // The capsule: clear glass, filling with white as it turns on.
        drawRoundRect(Color.White.copy(alpha = 0.06f + 0.86f * p), cornerRadius = CornerRadius(r))
        drawRoundRect(LensRim, cornerRadius = CornerRadius(r), style = Stroke(1.dp.toPx()))
        // The drop: swollen while held, stretched along the way it's moving by how fast.
        val speed = abs(position.velocity)
        val stretch = 1f + (speed * 0.05f).coerceAtMost(0.35f) + press.value * 0.22f
        val squash = 1f - (speed * 0.015f).coerceAtMost(0.08f) + press.value * 0.06f
        val knob = (size.height - 6.dp.toPx())
        val w = knob * stretch
        val h = knob * squash
        val cx = r + (size.width - 2 * r) * position.value
        val topLeft = Offset((cx - w / 2).coerceIn(2.dp.toPx(), size.width - w - 2.dp.toPx()), center.y - h / 2)
        val body = lerp(Color.White, Color(0xFF111111), p)
        drawRoundRect(body, topLeft, Size(w, h), CornerRadius(h / 2))
        // A little shade towards its foot: a drop with depth, not a flat disc.
        drawRoundRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.16f * (1f - p))), topLeft.y + h * 0.4f, topLeft.y + h), topLeft, Size(w, h), CornerRadius(h / 2))
        // Its rim of light and a highlight at the top, so it reads as glass rather than paint.
        drawRoundRect(LensRim, topLeft, Size(w, h), CornerRadius(h / 2), style = Stroke(1.dp.toPx()))
        drawRoundRect(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f + 0.25f * p), Color.Transparent), topLeft.y, topLeft.y + h * 0.55f),
            Offset(topLeft.x + w * 0.18f, topLeft.y + 1.5.dp.toPx()), Size(w * 0.64f, h * 0.42f), CornerRadius(h * 0.21f),
        )
    }
}

/** For the snapshots: the switch off and on, three times its size, to look at. */
@Composable
fun SwitchGallery() {
    androidx.compose.foundation.layout.Row(
        Modifier.size(600.dp, 200.dp).background(Color.Black),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        LiquidSwitch(false, {}, Modifier.graphicsLayer(scaleX = 3f, scaleY = 3f))
        LiquidSwitch(true, {}, Modifier.graphicsLayer(scaleX = 3f, scaleY = 3f))
    }
}
