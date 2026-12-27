package app.aether.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.designsystem.glass.GlassWeight
import app.aether.core.designsystem.glass.LocalReduceMotion
import app.aether.core.designsystem.glass.liquidGlass
import app.aether.core.designsystem.glass.liquidTouch
import app.aether.core.designsystem.glass.rememberLiquidState
import app.aether.core.designsystem.theme.Corners
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type

// Shiny's own lossless mark, drawn for Shiny: one bold wave, crossed by a fine one (Lossless) or two
// (Hi-Res). The same drawing as on the PC, on a 24 × 20 grid.
private const val Bold = "M1.5 10C3.25 6.33 5 3 6.75 3C8.5 3 10.25 6.33 12 10C13.75 13.67 15.5 17 17.25 17C19 17 20.75 13.67 22.5 10"
private const val Fine = "M1.5 10C2.38 7.91 3.25 6 4.12 6C5 6 5.88 7.91 6.75 10C7.62 12.09 8.5 14 9.38 14C10.25 14 11.12 12.09 12 10C12.88 7.91 13.75 6 14.62 6C15.5 6 16.38 7.91 17.25 10C18.12 12.09 19 14 19.88 14C20.75 14 21.62 12.09 22.5 10"
private const val Finer = "M1.5 10C2.08 8.74 2.67 7.6 3.25 7.6C3.83 7.6 4.42 8.74 5 10C5.58 11.26 6.17 12.4 6.75 12.4C7.33 12.4 7.92 11.26 8.5 10C9.08 8.74 9.67 7.6 10.25 7.6C10.83 7.6 11.42 8.74 12 10C12.58 11.26 13.17 12.4 13.75 12.4C14.33 12.4 14.92 11.26 15.5 10C16.08 8.74 16.67 7.6 17.25 7.6C17.83 7.6 18.42 8.74 19 10C19.58 11.26 20.17 12.4 20.75 12.4C21.33 12.4 21.92 11.26 22.5 10"

/** The mark alone, [height] tall, in [color]: white on dark, black on light, as the place needs. */
@Composable
fun LosslessMark(hiRes: Boolean, height: Dp, color: Color = Ink.White, modifier: Modifier = Modifier) {
    val paths = remember { listOf(Bold, Fine, Finer).map { PathParser().parsePathString(it).toPath() } }
    Canvas(modifier.size(width = height * 1.2f, height = height)) {
        scale(size.height / 20f, pivot = Offset.Zero) {
            drawPath(paths[1], color.copy(alpha = color.alpha * 0.8f), style = Stroke(1.1f, cap = StrokeCap.Round))
            if (hiRes) drawPath(paths[2], color.copy(alpha = color.alpha * 0.6f), style = Stroke(0.8f, cap = StrokeCap.Round))
            drawPath(paths[0], color, style = Stroke(2.4f, cap = StrokeCap.Round))
        }
    }
}

/** The mark and its words in one line: "Hi-Res Lossless" or "Lossless". */
@Composable
fun LosslessLabel(hiRes: Boolean, color: Color = Ink.White, size: Float = 13f, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        LosslessMark(hiRes, (size * 1.15f).dp, color)
        Spacer(Modifier.width((size * 0.35f).dp))
        Txt(if (hiRes) "Hi-Res Lossless" else "Lossless", Type.Label.copy(fontSize = size.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp), color = color, maxLines = 1)
    }
}

/** The mark and its words on the tab bar's glass, with rounded corners: in the players, under the song's name. */
@Composable
fun LosslessPill(hiRes: Boolean, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val liquid = rememberLiquidState()
    val haptics = LocalHaptics.current
    val reduce = LocalReduceMotion.current
    LosslessLabel(
        hiRes,
        modifier = modifier
            .then(if (onClick != null) Modifier.semantics { role = Role.Button } else Modifier)
            .liquidGlass(Corners.of(9.dp), GlassWeight.Key, if (onClick != null) liquid else null)
            .then(if (onClick != null) Modifier.liquidTouch(liquid, reduce) { haptics.select(); onClick() } else Modifier)
            .padding(start = 9.dp, end = 11.dp, top = 5.dp, bottom = 5.dp),
    )
}

/**
 * An album's mark under its name, from its quality line ("Hi-Res Lossless   ·   24-bit  96 kHz   ·   FLAC"):
 * the glass pill alone; its numbers and codec wait in a little window that a tap opens. Nothing for an
 * album that isn't all lossless.
 */
@Composable
fun AlbumQualityPill(quality: String?, modifier: Modifier = Modifier, onSettings: (() -> Unit)? = null, corner: Boolean = false) {
    val parts = quality?.split("   ·   ").orEmpty()
    val tier = parts.firstOrNull { "Lossless" in it } ?: return
    val hiRes = tier.startsWith("Hi-Res")
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    // In the corner of a cover it's only shown: a tap there opens the album, never the little window by mistake.
    if (corner) CornerPill(hiRes, modifier, null) else LosslessPill(hiRes, modifier, onClick = { open = true })
    if (open) {
        val numbers = parts.firstOrNull { "kHz" in it }?.replace(Regex("\\s+"), " ")?.replace("-bit ", "-bit/")
        val codec = parts.firstOrNull { it != tier && "kHz" !in it && it != "Dolby Atmos" }
        QualityWindow(hiRes, listOfNotNull(numbers, codec).joinToString(" "), onSettings?.let { go -> { open = false; go() } }) { open = false }
    }
}

/** The pill made small, for the corner of a cover: a dark wash and a bright rim, so it reads over any picture. */
@Composable
private fun CornerPill(hiRes: Boolean, modifier: Modifier, onClick: (() -> Unit)?) {
    val shape = Corners.of(6.dp)
    // Small and on one line at any card size and any system font size: it's a mark, not text to read.
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, fontScale = 1f),
    ) {
        LosslessLabel(
            hiRes,
            size = 9.5f,
            modifier = modifier
                .wrapContentWidth(unbounded = true)
                .then(if (onClick != null) Modifier.semantics { role = Role.Button } else Modifier)
                .clip(shape)
                .background(Color.Black.copy(alpha = 0.38f))
                .border(0.8.dp, Color.White.copy(alpha = 0.3f), shape)
                .then(if (onClick != null) Modifier.quietClick(onClick) else Modifier)
                .padding(start = 5.dp, end = 7.dp, top = 2.5.dp, bottom = 2.5.dp),
        )
    }
}

/** The little window of a quality: the mark, its word, its numbers, and the way to the quality settings. */
@Composable
fun QualityWindow(hiRes: Boolean, said: String, onSettings: (() -> Unit)?, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        val shape = Corners.of(20.dp)
        androidx.compose.foundation.layout.Column(
            Modifier
                .width(250.dp)
                .liquidGlass(shape, GlassWeight.Key)
                .padding(top = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            LosslessMark(hiRes, 40.dp, Ink.White)
            Spacer(Modifier.size(10.dp))
            Txt(if (hiRes) "Hi-Res Lossless" else "Lossless", Type.TitleSmall, color = Ink.White)
            if (said.isNotEmpty()) Txt(said, Type.Meta, color = Ink.Grey, modifier = Modifier.padding(top = 3.dp))
            Spacer(Modifier.size(16.dp))
            if (onSettings != null) WindowKey("Ajustes de calidad", bold = false, onSettings)
            WindowKey("OK", bold = true, onDismiss)
        }
    }
}

@Composable
fun WindowKey(label: String, bold: Boolean, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Box(
        Modifier
            .fillMaxWidth()
            .drawBehind { drawLine(Ink.White.copy(alpha = 0.14f), Offset.Zero, Offset(size.width, 0f), strokeWidth = 1f) }
            .quietClick(onClick)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Txt(label, Type.Label.copy(fontSize = 14.sp, letterSpacing = 0.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium), color = Ink.White)
    }
}
