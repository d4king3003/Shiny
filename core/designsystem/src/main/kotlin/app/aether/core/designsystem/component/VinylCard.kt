package app.aether.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Artwork
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A playlist as a record in its sleeve: the sleeve a mosaic of four of its songs' covers (one cover, whole, when it
 * has fewer than four of its own), and the record peeking out to the right, its label the first cover. Touched, the
 * record slides further out and spins, and the playlist opens; back on the list, it slides home again.
 */
@Composable
fun VinylCard(
    title: String,
    detail: String?,
    covers: List<Artwork>,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 168.dp,
    /** Its words centred under it, as at the head of its own page. */
    centred: Boolean = false,
    /** An album's quality line: when it's lossless, its glass mark stands in place of the detail. */
    quality: String? = null,
    onQualitySettings: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHaptics.current
    val reduce = LocalReduceMotion.current
    val slide = remember { Animatable(0f) }
    val spin = remember { Animatable(0f) }
    val distinct = remember(covers) { covers.filterNot { it.isEmpty }.distinctBy { it.url(160) } }
    val sleeve = width * 0.7f
    val disc = sleeve * 0.9f
    val px = with(LocalDensity.current) { sleeve.toPx() }
    Column(
        horizontalAlignment = if (centred) Alignment.CenterHorizontally else Alignment.Start,
        modifier = modifier
            .width(width)
            .clickable(remember { MutableInteractionSource() }, indication = null) {
                haptics.select()
                if (reduce) { onOpen(); return@clickable }
                scope.launch {
                    launch { slide.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
                    launch { spin.animateTo(spin.value + 360f, tween(700, easing = LinearEasing)) }
                    delay(300)
                    onOpen()
                    delay(700)
                    slide.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 300f))
                }
            },
    ) {
        // Centred, the sleeve and the record beside it stand together in the middle.
        val lead = if (centred) ((width - sleeve * 1.2f) / 2f).coerceAtLeast(0.dp) else 0.dp
        Box(Modifier.width(width).height(sleeve).padding(start = lead)) {
            // The record, behind the sleeve: grooves, its label the first cover, the hole in the middle.
            Box(
                Modifier
                    .size(disc)
                    .align(Alignment.CenterStart)
                    .graphicsLayer {
                        translationX = px * (0.3f + 0.2f * slide.value)
                        rotationZ = spin.value
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val r = size.minDimension / 2f
                    drawCircle(Color(0xFF111111), r)
                    drawCircle(Color(0xFF2E2E2E), r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
                    var k = 0.92f
                    while (k > 0.42f) {
                        drawCircle(Color(0xFF242424), r * k, style = Stroke(0.7.dp.toPx()))
                        k -= 0.075f
                    }
                    // A glint across the grooves, so it reads as vinyl as it turns.
                    drawArc(Color.White.copy(alpha = 0.07f), -60f, 40f, useCenter = true, topLeft = Offset.Zero, size = size)
                    drawArc(Color.White.copy(alpha = 0.07f), 120f, 40f, useCenter = true, topLeft = Offset.Zero, size = size)
                }
                val label = disc * 0.36f
                val first = distinct.firstOrNull()
                Box(Modifier.size(label).align(Alignment.Center).clip(CircleShape).background(Color(0xFF2A2A2A))) {
                    if (first != null) TreatedArtwork(first, ArtTreatment.Original, Modifier.fillMaxSize(), sizeHintPx = 160)
                }
                Box(Modifier.size(5.dp).align(Alignment.Center).clip(CircleShape).background(Ink.Black))
            }
            // The sleeve.
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier
                    .size(sleeve)
                    .clip(shape)
                    .background(Color(0xFF1C1C1E))
                    .border(0.5.dp, Color.White.copy(alpha = 0.16f), shape),
            ) {
                if (distinct.size >= 4) {
                    Column(Modifier.fillMaxSize()) {
                        for (row in 0 until 2) Row(Modifier.weight(1f)) {
                            for (col in 0 until 2) TreatedArtwork(distinct[row * 2 + col], ArtTreatment.Original, Modifier.weight(1f).fillMaxSize(), sizeHintPx = 240)
                        }
                    }
                } else distinct.firstOrNull()?.let { TreatedArtwork(it, ArtTreatment.Original, Modifier.fillMaxSize(), sizeHintPx = 400) }
                // An album's lossless mark, inside the cover in its lower left corner; its numbers in its little window.
                if (quality != null && "Lossless" in quality) AlbumQualityPill(quality, Modifier.align(Alignment.BottomStart).padding(7.dp), onSettings = onQualitySettings, corner = true)
            }
        }
        Spacer(Modifier.height(12.dp))
        val align = if (centred) androidx.compose.ui.text.style.TextAlign.Center else null
        if (title.isNotEmpty()) Txt(title, Type.TitleSmall, upper = true, maxLines = 2, align = align)
        if (!detail.isNullOrEmpty()) Txt(detail, Type.Meta, color = Ink.Grey, upper = true, maxLines = 1, align = align)
    }
}
