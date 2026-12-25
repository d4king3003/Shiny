package app.shiny.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import app.shiny.desktop.ForYouState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.exp

/*
 * Listen's head, as on the phone (app/.../ui/home/Home.kt, Masthead): a classical statue printed as a fine
 * halftone in white ink on black, coming slowly out of the dark, "Escuchar" over its foot. Every so often its
 * dots lift and fly to make the next figure. The change waits until the page is still and seen, and holds,
 * the dots stopped in the air, while the page is scrolled; it carries on along the same curve afterwards.
 */

/** How long each figure is on show before the next may come: time Listen is seen, not time away. */
private const val StatueHoldMs = 9_000L

/** How long Listen must have been still before a figure changes; and before an interrupted change carries on. */
private const val StillBeforeChangeMs = 3_500L
private const val StillBeforeResumeMs = 1_200L

/** The change's spring: Apple's response of 3.6 s, critically damped, as the phone's. */
private const val ChangeResponse = 3.6f

/** The print's screen: a dot this far apart (a little coarser than the phone's 2.3, for a screen seen from further), at this angle. */
private const val DotDp = 2.8f
private const val ScreenAngle = 0.6f
private const val Contrast = 1.45f

/** The statues are portraits: across the page's width, the band about their faces is shown. */
private const val FocusY = 0.2f

/** A listener's artist is a square photograph: its face sits lower than a statue's in the band shown. */
private const val PhotoFocusY = 0.4f

/** How much of the page's width the figure takes, at the right. */
private const val FigureShare = 0.62f

val MastheadHeight = 540.dp

/** 0 to 1 along a critically damped spring of [response] seconds, [seconds] into it. */
private fun springAt(seconds: Float, response: Float): Float {
    val w = 2f * PI.toFloat() / response
    return 1f - (1f + w * seconds) * exp(-w * seconds)
}

@Composable
fun Masthead(list: LazyListState, title: String, aside: String?) {
    val density = LocalDensity.current.density
    val window = LocalWindowInfo.current
    val inSight = pageInSight()
    val seenNow by rememberUpdatedState(inSight && window.isWindowFocused)
    BoxWithConstraints(Modifier.fillMaxWidth().height(MastheadHeight).clipToBounds()) {
        // The figure stands in the right part of the page, at its own scale; rounded, so that a window resized by a
        // few pixels doesn't make the print again.
        val w = ((constraints.maxWidth * FigureShare).toInt() / 48) * 48
        val h = constraints.maxHeight
        // The listener's artists, once their pictures are known; the statues till then and when there are too few.
        val app = LocalApp.current
        // Held outside composition: a change of artists is met by the next print, and nothing here is drawn again for it.
        val figs = remember { arrayOf(figuresOf((app.forYou.state.value as? ForYouState.Ready)?.value?.yours.orEmpty())) }
        LaunchedEffect(Unit) {
            app.forYou.ensure()
            app.forYou.state.collect { figs[0] = figuresOf((it as? ForYouState.Ready)?.value?.yours.orEmpty()) }
        }
        var shown by remember { mutableIntStateOf(0) }
        var morph by remember { mutableStateOf<DotMorph?>(null) }
        val change = remember { mutableFloatStateOf(0f) }
        val emerge = remember { Animatable(0f) }
        LaunchedEffect(Unit) { emerge.animateTo(1f, Motion.fluid(2.2f, 1f, 0.002f)) }
        val seen = { seenNow && list.firstVisibleItemIndex == 0 }
        val still = { seen() && !list.isScrollInProgress }

        // The print shown and the one to come, made off the main thread; the figure on show is the morph at its start.
        LaunchedEffect(shown, w, h) {
            if (w <= 0 || h <= 0) return@LaunchedEffect
            val made = withContext(Dispatchers.Default) {
                runCatching {
                    val figures = figs[0]
                    val fa = figures[shown % figures.size]
                    val fb = figures[(shown + 1) % figures.size]
                    val a = figureImage(fa, app.source) ?: return@runCatching null
                    val b = figureImage(fb, app.source) ?: return@runCatching null
                    DotMorph.build(DotPrint(a, w, h, Contrast, if (fa.stretch) PhotoFocusY else FocusY, fa.stretch), DotPrint(b, w, h, Contrast, if (fb.stretch) PhotoFocusY else FocusY, fb.stretch), w, h, DotDp * density, ScreenAngle, density)
                }.getOrNull()
            } ?: return@LaunchedEffect
            // The new morph begins where the last one ended: the same dots, so the swap can't be seen.
            morph = made
            change.floatValue = 0f

            // Held: counted only while it can be seen.
            suspend fun stillFor(ms: Long) {
                while (true) {
                    snapshotFlow { still() }.first { it }
                    val since = System.currentTimeMillis()
                    while (still() && System.currentTimeMillis() - since < ms) withFrameNanos { }
                    if (still()) return
                }
            }
            var held = 0L
            while (held < StatueHoldMs) {
                snapshotFlow { seen() }.first { it }
                val since = System.currentTimeMillis()
                while (seen() && held + (System.currentTimeMillis() - since) < StatueHoldMs) kotlinx.coroutines.delay(100)
                held += System.currentTimeMillis() - since
            }
            stillFor(StillBeforeChangeMs)
            // Its own clock, which runs only while the page is still.
            var elapsed = 0f
            var last = -1L
            while (true) {
                if (!still()) {
                    last = -1L
                    stillFor(StillBeforeResumeMs)
                    continue
                }
                val now = withFrameNanos { it }
                if (last >= 0L) elapsed += ((now - last) / 1e9f).coerceAtMost(1f / 30f)
                last = now
                val p = springAt(elapsed, ChangeResponse)
                if (p > 0.9995f) break
                change.floatValue = p
            }
            change.floatValue = 1f
            shown = (shown + 1) % figs[0].size
        }

        Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(with(LocalDensity.current) { w.toDp() })) {
            Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = emerge.value * 0.92f }) {
                val m = morph ?: return@Canvas
                drawIntoCanvas { m.draw(it.nativeCanvas, change.floatValue) }
            }
            // The room's darkness drawn in from the left, so the figure stands out of it.
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color.Black, 0.38f to Color.Black.copy(alpha = 0.25f), 0.6f to Color.Transparent)))
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.4f to Color.Transparent, 0.72f to Color.Black.copy(alpha = 0.55f), 1f to Color.Black)))
        Column(Modifier.align(Alignment.BottomStart).padding(start = PageEdge, bottom = 26.dp)) {
            Txt(title, Type.name(title, Type.Monument.copy(fontSize = Type.Monument.fontSize * 1.35f, lineHeight = Type.Monument.lineHeight * 1.35f)))
            if (aside != null) {
                Spacer(Modifier.height(4.dp))
                Txt(aside, Type.Aside, color = Ink.Grey)
            }
        }
    }
}
