package app.aether.core.designsystem.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State as RuntimeState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.theme.Space

/**
 * The shape of what's coming, while it comes: grey blocks where the covers and the words will be, with one band of
 * light passing over them all together, left to right, so the page reads as on its way rather than empty. The band
 * is one sweep across the screen shared by every block, as one light over the page. With reduced motion asked for,
 * the blocks breathe instead of being swept.
 */
@Composable
fun Skeleton(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reduce = LocalReduceMotion.current
    val transition = rememberInfiniteTransition(label = "skeleton")
    val sweep = transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "sweep",
    )
    val width = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val light = remember(reduce, width) { SkeletonLight(sweep, width, reduce) }
    CompositionLocalProvider(LocalSkeletonLight provides light) { Box(modifier) { content() } }
}

private class SkeletonLight(val sweep: RuntimeState<Float>, val screenWidth: Float, val reduce: Boolean)

private val LocalSkeletonLight = staticCompositionLocalOf<SkeletonLight?> { null }

private val Base = Color(0xFF1C1C1E)
private val Shine = Color(0xFF3A3A3C)

/** One grey block, swept by the [Skeleton]'s light. */
@Composable
fun Bone(modifier: Modifier = Modifier, corner: Dp = 8.dp) {
    val light = LocalSkeletonLight.current
    // Where the block stands across the screen, so the light crosses all blocks as one.
    val left = remember { mutableFloatStateOf(0f) }
    Box(
        modifier
            .onGloballyPositioned { left.floatValue = it.boundsInRoot().left }
            .drawWithCache {
                val r = CornerRadius(corner.toPx())
                onDrawBehind {
                    drawRoundRect(Base, cornerRadius = r)
                    if (light == null) return@onDrawBehind
                    val t = light.sweep.value
                    if (light.reduce) {
                        // Breathing: the same light, everywhere at once, coming and going.
                        val a = 0.5f - 0.5f * kotlin.math.cos((t + 0.6f) / 2.2f * 2f * Math.PI.toFloat())
                        drawRoundRect(Shine.copy(alpha = 0.6f * a), cornerRadius = r)
                    } else {
                        val band = light.screenWidth * 0.45f
                        val centre = t * light.screenWidth - left.floatValue
                        val brush = Brush.linearGradient(
                            0f to Color.Transparent, 0.5f to Shine, 1f to Color.Transparent,
                            start = Offset(centre - band / 2f, 0f),
                            end = Offset(centre + band / 2f, size.height * 0.25f),
                        )
                        drawRoundRect(brush, cornerRadius = r)
                    }
                }
            },
    )
}

/** A song's row while it loads: the cover, its title and its line. */
@Composable
fun BoneRow(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Bone(Modifier.size(46.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Bone(Modifier.fillMaxWidth(0.62f).height(14.dp), corner = 4.dp)
            Spacer(Modifier.height(8.dp))
            Bone(Modifier.fillMaxWidth(0.38f).height(11.dp), corner = 4.dp)
        }
    }
}

/** Songs on their way: [count] rows. */
@Composable
fun SkeletonRows(count: Int = 6, modifier: Modifier = Modifier) {
    Skeleton(modifier.fillMaxWidth().padding(horizontal = Space.edge, vertical = 12.dp)) {
        Column { repeat(count) { BoneRow() } }
    }
}

/** A shelf on its way: its title, then covers side by side with their words beneath. */
@Composable
fun SkeletonShelf(modifier: Modifier = Modifier, topSpace: Dp = 52.dp) {
    Skeleton(modifier.fillMaxWidth().padding(top = topSpace)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Bone(Modifier.width(190.dp).height(30.dp), corner = 6.dp)
            Spacer(Modifier.height(30.dp))
            Row(Modifier.fillMaxWidth().padding(start = Space.edge), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                repeat(3) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Bone(Modifier.size(156.dp), corner = 18.dp)
                        Spacer(Modifier.height(14.dp))
                        Bone(Modifier.width(110.dp).height(13.dp), corner = 4.dp)
                        Spacer(Modifier.height(8.dp))
                        Bone(Modifier.width(76.dp).height(11.dp), corner = 4.dp)
                    }
                }
            }
        }
    }
}

/** An album, playlist or artist on its way: the cover, its name and line, then its songs. */
@Composable
fun SkeletonPage(modifier: Modifier = Modifier) {
    Skeleton(modifier.fillMaxWidth().padding(top = 96.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Bone(Modifier.size(220.dp), corner = 20.dp)
            Spacer(Modifier.height(26.dp))
            Bone(Modifier.width(200.dp).height(26.dp), corner = 6.dp)
            Spacer(Modifier.height(12.dp))
            Bone(Modifier.width(130.dp).height(13.dp), corner = 4.dp)
            Spacer(Modifier.height(30.dp))
            Column(Modifier.padding(horizontal = Space.edge)) { repeat(5) { BoneRow() } }
        }
    }
}
