package app.aether.ui.player

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.aether.analysis.AudioAnalysis
import app.aether.analysis.AudioAnalyzer
import app.aether.analysis.Spectrogram
import app.aether.analysis.clock
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Track
import app.aether.ui.common.LocalContainer
import kotlin.math.ln
import kotlin.math.pow

/** The file behind [track], if the phone has one: a song of your folders, one kept, or your copy it plays from. */
@Composable
internal fun fileOf(track: Track): Uri? {
    val container = LocalContainer.current
    val found by produceState<Uri?>(null, track.id) {
        value = container.local.file(track.id)?.uri
            ?: container.downloads.keptFile(track.id)
            ?: runCatching { container.sources.phoneCopy(track.id, track)?.url?.let(Uri::parse) }.getOrNull()?.takeIf { it.scheme == "content" || it.scheme == "file" }
    }
    return found
}

/**
 * The key under the player's "more": a small spectrum on glass, there only when the song is a file on
 * the phone. A touch opens [AnalysisWindow].
 */
@Composable
internal fun AnalysisKey(track: Track, size: androidx.compose.ui.unit.Dp = 40.dp) {
    val uri = fileOf(track) ?: return
    var open by remember(track.id) { mutableStateOf(false) }
    Box(
        Modifier.size(size).clip(CircleShape).background(Color.White.copy(alpha = 0.22f))
            .semantics { role = Role.Button; contentDescription = "Análisis de audio" }
            .quietClick { open = true },
        contentAlignment = Alignment.Center,
    ) { AnalysisMark(Modifier.size(size * 0.46f), Color.White) }
    if (open) AnalysisWindow(uri) { open = false }
}

/** Shiny's mark for the analysis: five bars of a spectrum, falling to the right. */
@Composable
internal fun AnalysisMark(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val heights = floatArrayOf(0.55f, 0.95f, 0.75f, 0.45f, 0.25f)
        val gap = size.width / heights.size
        val w = gap * 0.46f
        heights.forEachIndexed { i, h ->
            val x = gap * i + gap / 2f
            drawLine(color, Offset(x, size.height), Offset(x, size.height * (1f - h)), w, StrokeCap.Round)
        }
    }
}

/** What the file holds, measured: its numbers, its silences and its spectrogram. */
@Composable
internal fun AnalysisWindow(uri: Uri, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var progress by remember(uri) { mutableFloatStateOf(0f) }
    var failed by remember(uri) { mutableStateOf<String?>(null) }
    val result by produceState(AudioAnalyzer.cached(uri), uri) {
        if (value == null) value = runCatching { AudioAnalyzer.analyse(context, uri) { progress = it } }
            .onFailure { failed = it.message ?: "No se pudo leer el archivo" }.getOrNull()
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(horizontal = 14.dp, vertical = 24.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF0B0B0B))
                .border(0.8.dp, Ink.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 22.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(Ink.White), contentAlignment = Alignment.Center) {
                    AnalysisMark(Modifier.size(15.dp), Color.Black)
                }
                Spacer(Modifier.width(10.dp))
                Txt("Análisis de audio", Type.TitleSmall.copy(fontSize = 22.sp))
            }
            Spacer(Modifier.height(16.dp))
            val a = result
            when {
                a != null -> Numbers(a)
                failed != null -> Txt(failed!!, Type.Body, color = Ink.Grey)
                else -> Measuring(progress)
            }
            Spacer(Modifier.height(18.dp))
            Txt(
                "Cerrar",
                Type.Label.copy(fontSize = 15.sp),
                modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(50)).quietClick(onDismiss).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun Measuring(progress: Float) {
    Txt("Leyendo cada muestra del archivo…", Type.Body, color = Ink.Grey)
    Spacer(Modifier.height(12.dp))
    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Ink.White.copy(alpha = 0.12f))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Ink.White))
    }
    Spacer(Modifier.height(6.dp))
    Txt("${(progress * 100).toInt()} %", Type.Meta, color = Ink.Grey)
}

@Composable
private fun Numbers(a: AudioAnalysis) {
    Field("Códec", "${a.codec}, ${if (a.lossless) "sin pérdida" else "con pérdida"}")
    Spacer(Modifier.height(12.dp))
    Trio(
        "Frecuencia" to khz(a.sampleRateHz),
        "Nyquist" to khz(a.nyquistHz),
        "Corte del espectro" to (a.cutoffHz?.let { khz(it) } ?: "—"),
    )
    // What the cut gives away, only when it's a wall: measured, and said as likely.
    val warning = when {
        a.upsampledFrom != null -> "Probablemente subido desde ${khz(a.upsampledFrom)}"
        a.fromLossy -> "Probablemente viene de un MP3 o AAC"
        a.sixteenInside -> "Dice ${a.bitDepth} bits, pero el sonido usa 16"
        else -> null
    }
    if (warning != null) {
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
            Box(Modifier.size(20.dp).clip(CircleShape).border(1.2.dp, Ink.White, CircleShape), contentAlignment = Alignment.Center) {
                Txt("!", Type.Label.copy(fontSize = 13.sp))
            }
            Spacer(Modifier.width(10.dp))
            Txt(warning, Type.Body.copy(fontSize = 16.sp))
        }
    }
    Spacer(Modifier.height(10.dp))
    Trio(
        "Profundidad" to (a.bitDepth?.let { "$it bit" } ?: "—"),
        "Decodificado" to a.decoded,
        "Tasa de bits" to (a.bitrateKbps?.let { "$it kbps" } ?: "—"),
    )
    Spacer(Modifier.height(12.dp))
    Trio(
        "Canales" to channels(a.channels),
        "Estéreo" to (a.correlation?.let { "Correlación %.2f".format(it) } ?: "—"),
        null,
    )
    Spacer(Modifier.height(12.dp))
    Trio(
        "Balance" to (a.balanceDb?.let { b -> if (kotlin.math.abs(b) < 0.05f) "Centrado" else "${if (b > 0) "D" else "I"} +%.2f dB".format(kotlin.math.abs(b)) } ?: "—"),
        "Lados / centro" to (a.sideMidDb?.let { "%.1f dB".format(it) } ?: "—"),
        "Pico" to "%.1f dBFS".format(a.peakDb),
    )
    Spacer(Modifier.height(12.dp))
    Trio(
        "Duración" to clock(a.durationMs),
        "Tamaño" to (a.sizeBytes?.let { "%.2f MB".format(it / 1048576.0) } ?: "—"),
        "Muestras" to "%,d".format(java.util.Locale.forLanguageTag("es"), a.samples),
    )
    Rule()
    Row(Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f)) { Field("Silencio al inicio", seconds(a.leadingSilenceS)) }
        Box(Modifier.weight(1f)) { Field("Silencio al final", seconds(a.trailingSilenceS)) }
    }
    Spacer(Modifier.height(12.dp))
    Field("Huecos dentro", if (a.gaps.isEmpty()) "Ninguno" else a.gaps.joinToString("\n") { (at, len) -> "En ${clock((at * 1000).toLong())}, ${seconds(len)}" })
    Rule()
    Txt("Espectrograma", Type.Body, color = Ink.Grey)
    Spacer(Modifier.height(10.dp))
    var side by remember { mutableStateOf(0) }
    if (a.left != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Todo", "I", "D").forEachIndexed { i, label ->
                val on = side == i
                Box(
                    Modifier.height(34.dp).widthIn(min = 44.dp).clip(CircleShape)
                        .border(1.dp, Ink.White.copy(alpha = if (on) 0.9f else 0.25f), CircleShape)
                        .quietClick { side = i }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) { Txt(label, Type.Body, color = if (on) Ink.White else Ink.Grey) }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    SpectrogramView(when (side) { 1 -> a.left ?: a.all; 2 -> a.right ?: a.all; else -> a.all }, a.cutoffHz)
}

/** The picture in greys: black is silence, white is loud; the frequency rises on a logarithmic scale. */
@Composable
private fun SpectrogramView(s: Spectrogram, cutoffHz: Int?) {
    val bitmap = remember(s) {
        val ramp = IntArray(256) { v -> val g = (255 * (v / 255f).pow(1.6f)).toInt(); (0xFF shl 24) or (g shl 16) or (g shl 8) or g }
        val px = IntArray(s.cols * s.rows)
        for (c in 0 until s.cols) for (r in 0 until s.rows) px[(s.rows - 1 - r) * s.cols + c] = ramp[s.at(c, r)]
        android.graphics.Bitmap.createBitmap(px, s.cols, s.rows, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    val marks = listOf(100_000, 50_000, 20_000, 10_000, 5_000, 2_000, 1_000, 500, 200, 100, 50).filter { it <= s.highHz }
    fun place(hz: Float) = (ln(hz / s.lowHz) / ln(s.highHz / s.lowHz)).coerceIn(0f, 1f)
    Row(Modifier.fillMaxWidth().height(230.dp)) {
        // The frequencies, at their heights.
        Box(Modifier.width(40.dp).fillMaxHeight()) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxHeight().fillMaxWidth()) {
                val h = maxHeight
                marks.forEach { hz ->
                    val y = h * (1f - place(hz.toFloat()))
                    Txt(if (hz >= 1000) "${hz / 1000}k" else "$hz", Type.Meta.copy(fontSize = 10.sp), color = Ink.Grey, modifier = Modifier.padding(top = (y - 7.dp).coerceAtLeast(0.dp)))
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Image(bitmap, contentDescription = "Espectrograma", contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.Low, modifier = Modifier.fillMaxWidth().fillMaxHeight())
            // Where the sound ends, a hairline.
            if (cutoffHz != null) Canvas(Modifier.fillMaxWidth().fillMaxHeight()) {
                val y = size.height * (1f - place(cutoffHz.toFloat()))
                drawLine(Color.White.copy(alpha = 0.55f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            }
        }
        Spacer(Modifier.width(8.dp))
        // The scale: 0 dB at the top, -120 at the foot.
        Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.weight(1f)) {
                Box(Modifier.width(8.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Brush.verticalGradient(listOf(Color.White, Color(0xFF555555), Color.Black))))
                Spacer(Modifier.width(4.dp))
                Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    listOf("0", "-60", "-120").forEach { Txt(it, Type.Meta.copy(fontSize = 10.sp), color = Ink.Grey) }
                }
            }
        }
    }
}

@Composable
private fun Rule() {
    Spacer(Modifier.height(16.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.White.copy(alpha = 0.14f)))
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun Field(name: String, value: String) {
    Column {
        Txt(name, Type.Meta.copy(fontSize = 13.sp), color = Ink.Grey)
        Spacer(Modifier.height(2.dp))
        Txt(value, Type.Body.copy(fontSize = 17.sp))
    }
}

@Composable
private fun Trio(a: Pair<String, String>?, b: Pair<String, String>?, c: Pair<String, String>?) {
    Row(Modifier.fillMaxWidth()) {
        listOf(a, b, c).forEach { p -> Box(Modifier.weight(1f)) { if (p != null) Field(p.first, p.second) } }
    }
}

private fun seconds(s: Float) = "%.2f s".format(s)

private fun khz(hz: Int): String = "%.1f kHz".format(hz / 1000f).replace(",0 ", " ").replace(".0 ", " ")

private fun channels(n: Int): String = when (n) {
    1 -> "Mono"
    2 -> "Estéreo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "$n canales"
}
