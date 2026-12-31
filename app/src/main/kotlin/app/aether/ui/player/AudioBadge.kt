package app.aether.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.player.AudioPipeline
import app.aether.player.AudioPipelineStats
import app.aether.player.SpatialAudioManager
import app.aether.player.SpatialState
import app.aether.ui.common.LocalContainer

/**
 * What's heard, as the player measured it: a small pill of the tab bar's glass (HI-RES LOSSLESS,
 * LOSSLESS, or the codec and its bitrate), lit for lossless; beside it [SpatialBadge] (Dolby Atmos,
 * spatial audio or stereo). Nothing while nothing is known. A touch opens the whole chain.
 */
@Composable
internal fun AudioBadges(modifier: Modifier = Modifier, quality: Boolean = true) {
    val stats by AudioPipeline.stats.collectAsStateWithLifecycle()
    val spatial by SpatialAudioManager.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val heard = stats ?: return
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        // Lossless: Shiny's mark and its words on glass; otherwise the codec and its bitrate.
        if (quality) {
            if (heard.lossless) app.aether.core.designsystem.component.LosslessPill(heard.hiRes, onClick = { open = true })
            else GlassPill(heard.label, small = true, onClick = { open = true })
        }
        SpatialBadge()
    }
    if (open) ChainDetail(heard, spatial) { open = false }
}

/**
 * The line under a player's keys: what's heard (its badges) and where it sounds («Dónde suena»),
 * centred; on a narrow screen it goes onto two lines rather than crowding.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun HeardLine(onOutputs: () -> Unit, modifier: Modifier = Modifier, quality: Boolean = true) {
    androidx.compose.foundation.layout.FlowRow(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        AudioBadges(quality = quality)
        OutputLine(onOutputs)
    }
}

/**
 * Under the seek bar, between its two times: while a song starts, "Mejorando la calidad" beside a dim
 * mark; once it sounds, what the player measured (Shiny's mark and Hi-Res Lossless or Lossless, or the
 * codec dimly). Small, so the times stay the line's own. A touch opens the whole chain.
 */
@Composable
internal fun QualityUnderBar(status: app.aether.core.model.PlaybackStatus, position: Long, modifier: Modifier = Modifier) {
    val stats by AudioPipeline.stats.collectAsStateWithLifecycle()
    val spatial by SpatialAudioManager.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val loading = (status == app.aether.core.model.PlaybackStatus.LOADING || status == app.aether.core.model.PlaybackStatus.BUFFERING) && position < 2_000L
    // The words stay a moment after the song begins, so the change is seen: then what's heard comes in.
    var holding by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(loading) {
        if (loading) holding = true else { kotlinx.coroutines.delay(2_600); holding = false }
    }
    val starting = loading || holding
    val heard = stats
    val style = Type.Label.copy(fontSize = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp), letterSpacing = androidx.compose.ui.unit.TextUnit(0f, androidx.compose.ui.unit.TextUnitType.Sp))
    androidx.compose.animation.AnimatedContent(
        targetState = when {
            starting || heard == null -> "up"
            heard.lossless -> if (heard.hiRes) "hi" else "lo"
            else -> heard.label
        },
        modifier = modifier,
        label = "quality",
    ) { now ->
        Row(
            (if (heard != null && now != "up") Modifier.quietClick { open = true } else Modifier).padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (now) {
                "up" -> {
                    app.aether.core.designsystem.component.LosslessMark(false, 11.dp, Ink.White.copy(alpha = 0.45f))
                    Spacer(Modifier.width(4.dp))
                    Txt("Mejorando la calidad", style, color = Ink.White.copy(alpha = 0.5f), maxLines = 1)
                }
                "hi", "lo" -> {
                    app.aether.core.designsystem.component.LosslessMark(now == "hi", 11.dp, Ink.White.copy(alpha = 0.75f))
                    Spacer(Modifier.width(4.dp))
                    Txt(if (now == "hi") "Hi-Res Lossless" else "Lossless", style, color = Ink.White.copy(alpha = 0.75f), maxLines = 1)
                }
                else -> Txt(now, style, color = Ink.White.copy(alpha = 0.5f), maxLines = 1, upper = true)
            }
        }
    }
    if (open && heard != null) ChainDetail(heard, spatial) { open = false }
}

/**
 * Información de audio: the way the song goes, step by step from the file to the output, each step with a mark
 * of Shiny's own and a line down to the next. Each says only what was measured. The gear opens Salida de audio.
 */
@Composable
private fun ChainDetail(stats: AudioPipelineStats, spatial: SpatialState, onDismiss: () -> Unit) {
    val container = LocalContainer.current
    val actions = app.aether.ui.LocalActions.current
    val state by container.playback.state.collectAsStateWithLifecycle()
    val served by container.sources.served.collectAsStateWithLifecycle()
    val eq by container.equaliser.shaping.collectAsStateWithLifecycle()
    val boost by container.settings.soundBoost.collectAsStateWithLifecycle()
    val width by container.settings.stereoWidth.collectAsStateWithLifecycle()
    val out by app.aether.player.output.OutputStatus.now.collectAsStateWithLifecycle()
    val output = out.applied
    val from = state.current?.id?.let { served[it] }?.takeIf { it.isNotBlank() }
    val track = state.current
    val file = track?.let { fileOf(it) }
    var analysing by remember { mutableStateOf(false) }

    // The direct driver's own measure when it carries the song; Android's otherwise.
    val direct = out.active && out.using != app.aether.core.model.OutputDriver.Normal
    val inRate = if (direct) out.sourceRate else stats.sampleRateHz
    // Through Android's mixer to a USB DAC that takes one rate: that's the rate it really gets.
    val dacRate = if (!direct && out.viaAndroid && out.dacName != null) out.dacRate.takeIf { it > 0 } else null
    val outRate = if (direct) out.rate else dacRate ?: stats.outputSampleRateHz
    val resampled = if (direct) out.resampled else (inRate != null && outRate != null && inRate != outRate)
    val resampler = when { !resampled -> null; direct -> "Shiny"; else -> "Android" }
    val bypass = output.noEqualiser
    val dsp = if (bypass) emptyList() else listOfNotNull(
        eq?.let { "Ecualizador: ${listOfNotNull(it.group, it.name).joinToString(" ")}" },
        if (boost.any) "Refuerzo de volumen o graves" else null,
        if (width > 0) "Ensanchado estéreo" else null,
        out.replayGainDb?.let { "Replay Gain: ${"%+.1f".format(java.util.Locale.forLanguageTag("es"), it)} dB" },
    )
    val perfect = if (direct) out.bitPerfect else state.bitPerfect
    val driver = when (if (direct) out.using else app.aether.core.model.OutputDriver.Normal) {
        app.aether.core.model.OutputDriver.Normal -> "Normal (Android)"
        app.aether.core.model.OutputDriver.HiRes -> "Resolución alta"
        app.aether.core.model.OutputDriver.UsbExclusive -> "USB exclusiva"
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF0B0B0B))
                .border(0.8.dp, Ink.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChainMark(Mark.Info, 26.dp)
                Spacer(Modifier.width(14.dp))
                Txt("Información de audio", Type.Title, modifier = Modifier.weight(1f))
                Box(
                    Modifier.clip(androidx.compose.foundation.shape.CircleShape)
                        .quietClick { onDismiss(); actions.go(app.aether.ui.Route.Output) }
                        .padding(6.dp),
                ) { app.aether.core.designsystem.component.Icon(app.aether.core.designsystem.component.Glyph.Gear, size = 22.dp) }
            }
            Spacer(Modifier.height(20.dp))

            Step(Mark.Track, "Pista") {
                if (file != null) Link("Análisis") { analysing = true }
                Value(listOfNotNull(stats.codec, stats.channels?.let(::channels), stats.bitrateKbps?.let { "$it kbps" }).joinToString(" · "))
                stats.sampleRateHz?.let { Value(khz(it)) }
                stats.bitDepth?.let { Value("$it bit") }
                Value(from?.let { "Desde tu fuente: $it" } ?: if (file != null) "Archivo de este teléfono" else "En línea")
            }
            Step(Mark.Decoder, "Decodificador") {
                Value(stats.decoder?.let(::decoderName) ?: "Aún no se sabe")
                if (stats.offload) Value("Envío directo, sin pasar por el mezclador")
            }
            Step(Mark.Dsp, "Procesado") {
                if (dsp.isEmpty()) Value(if (bypass) "Sin procesado: esta salida lo salta" else "Sin procesado")
                else dsp.forEach { Value(it) }
            }
            Step(Mark.Resample, "Remuestreo") {
                if (inRate != null && outRate != null) Value("${khz(inRate)} → ${khz(outRate)}")
                Value(if (resampled) "Se convierte a la frecuencia de la salida (lo hace $resampler)" else "No, llega a su propia frecuencia")
            }
            Step(Mark.Perfect, "Bit-perfect") {
                Value(if (perfect) "Sí, comprobado" else "No")
                if (!perfect) Value(
                    when {
                        resampled -> "Remuestreo: la frecuencia de la canción no la acepta la salida"
                        dsp.isNotEmpty() -> "El procesado cambia las muestras"
                        out.problem != null && output.direct -> out.problem!!
                        else -> "El mezclador de Android puede tocar las muestras"
                    },
                    dim = true,
                )
                Link("Frecuencias permitidas") { onDismiss(); actions.go(app.aether.ui.Route.Output) }
            }
            Step(Mark.Volume, "Volumen") {
                Value(if (direct) out.volume ?: "—" else "Del teléfono (Android)")
            }
            Step(Mark.Output, "Salida", last = true) {
                Value(driver)
                Value(if (direct) out.device ?: "DAC USB" else out.dacName.takeIf { out.viaAndroid } ?: state.outputDevice ?: "Este teléfono")
                if (direct) {
                    listOfNotNull(out.format, outRate?.let(::khz), stats.outputChannels?.let(::channels)).joinToString(" · ").takeIf { it.isNotBlank() }?.let { Value("Al DAC: $it") }
                } else {
                    listOfNotNull(stats.outputEncoding, stats.outputSampleRateHz?.let(::khz)).joinToString(" · ").takeIf { it.isNotBlank() }?.let { Value("A Android: $it") }
                    if (out.viaAndroid && out.dacName != null) Value(
                        "El DAC recibe: " + (listOfNotNull(dacRate?.let(::khz), out.dacFormat).joinToString(" · ").ifBlank { "lo que Android elija" }),
                    )
                }
                Value(
                    when {
                        !spatial.available -> if (stats.multichannel) "Multicanal" else "Estéreo"
                        spatial.enabled && spatial.spatializesThis -> "Audio espacial del teléfono"
                        else -> if (stats.multichannel) "Multicanal, sin espacializar" else "Estéreo, sin espacializar"
                    },
                    dim = true,
                )
            }

            Spacer(Modifier.height(14.dp))
            Txt(
                "Cerrar",
                Type.Label,
                modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(50)).quietClick(onDismiss).padding(horizontal = 14.dp, vertical = 8.dp),
                upper = true,
            )
        }
    }
    if (analysing && file != null) AnalysisWindow(file) { analysing = false }
}

/** One step of the chain: its mark, and under it a line with an arrow down to the next (none after the last). */
@Composable
private fun Step(mark: Mark, title: String, last: Boolean = false, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
        Column(Modifier.width(30.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            ChainMark(mark, 24.dp)
            if (!last) androidx.compose.foundation.Canvas(Modifier.width(12.dp).weight(1f).padding(top = 6.dp, bottom = 4.dp)) {
                val x = size.width / 2
                val w = 1.4.dp.toPx()
                val c = Ink.White.copy(alpha = 0.55f)
                drawLine(c, Offset(x, 0f), Offset(x, size.height), w, StrokeCap.Round)
                val a = 4.5.dp.toPx()
                drawLine(c, Offset(x - a, size.height - a), Offset(x, size.height), w, StrokeCap.Round)
                drawLine(c, Offset(x + a, size.height - a), Offset(x, size.height), w, StrokeCap.Round)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(bottom = if (last) 0.dp else 18.dp)) {
            Txt(title, Type.TitleSmall)
            Spacer(Modifier.height(3.dp))
            content()
        }
    }
}

@Composable
private fun Value(text: String, dim: Boolean = false) {
    Txt(text, Type.Body, color = if (dim) Ink.Grey else Ink.White.copy(alpha = 0.86f), modifier = Modifier.padding(vertical = 1.dp))
}

@Composable
private fun Link(text: String, onClick: () -> Unit) {
    Txt(
        text,
        Type.Body.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
        color = Ink.White,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).quietClick(onClick).padding(vertical = 2.dp),
    )
}

private enum class Mark { Info, Track, Decoder, Dsp, Resample, Perfect, Volume, Output }

/** Shiny's own marks for the chain: thin white lines, drawn here. */
@Composable
private fun ChainMark(mark: Mark, size: androidx.compose.ui.unit.Dp) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val c = Ink.White
        val st = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        fun l(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(c, p(x1, y1), p(x2, y2), st.width, StrokeCap.Round)
        when (mark) {
            Mark.Info -> {
                drawCircle(c, 10f * u, p(12f, 12f), style = st)
                l(12f, 11f, 12f, 17f); drawCircle(c, 1.2f * u, p(12f, 7.6f))
            }
            // A file's page with a sound wave on it.
            Mark.Track -> {
                drawPath(Path().apply { moveTo(5f * u, 2.5f * u); lineTo(14.5f * u, 2.5f * u); lineTo(19f * u, 7f * u); lineTo(19f * u, 21.5f * u); lineTo(5f * u, 21.5f * u); close() }, c, style = st)
                listOf(8f to 2f, 10.5f to 4.5f, 13f to 3f, 15.5f to 1.5f).forEach { (x, h) -> l(x, 14.5f - h, x, 14.5f + h) }
            }
            // A chip.
            Mark.Decoder -> {
                drawRoundRect(c, p(6f, 6f), Size(12f * u, 12f * u), CornerRadius(2f * u), style = st)
                drawRoundRect(c, p(9.5f, 9.5f), Size(5f * u, 5f * u), CornerRadius(1f * u), style = st)
                listOf(9f, 12f, 15f).forEach { k -> l(k, 2.5f, k, 6f); l(k, 18f, k, 21.5f); l(2.5f, k, 6f, k); l(18f, k, 21.5f, k) }
            }
            // Three sliders.
            Mark.Dsp -> {
                listOf(6f to 9f, 12f to 15f, 18f to 7f).forEach { (x, y) ->
                    l(x, 3f, x, 21f); drawCircle(Color(0xFF0B0B0B), 2.6f * u, p(x, y)); drawCircle(c, 2.6f * u, p(x, y), style = st)
                }
            }
            // One wave becoming a finer one.
            Mark.Resample -> {
                drawPath(Path().apply { moveTo(2f * u, 12f * u); cubicTo(4f * u, 4f * u, 7f * u, 4f * u, 9f * u, 12f * u); cubicTo(10f * u, 16f * u, 11f * u, 16f * u, 12f * u, 12f * u) }, c, style = st)
                listOf(12f, 15f, 18f).forEach { x -> drawPath(Path().apply { moveTo(x * u, 12f * u); quadraticTo((x + 0.75f) * u, 8f * u, (x + 1.5f) * u, 12f * u); quadraticTo((x + 2.25f) * u, 16f * u, (x + 3f) * u, 12f * u) }, c, style = st) }
            }
            // Bits, and a check: they arrive as they were.
            Mark.Perfect -> {
                drawRoundRect(c, p(3f, 4f), Size(5f * u, 7f * u), CornerRadius(2.5f * u), style = st)
                l(12.5f, 4f, 12.5f, 11f)
                l(4f, 14f, 4f, 21f)
                drawPath(Path().apply { moveTo(9f * u, 17.5f * u); lineTo(12f * u, 20.5f * u); lineTo(20f * u, 12.5f * u) }, c, style = st)
            }
            Mark.Volume -> {
                drawPath(Path().apply { moveTo(3f * u, 9f * u); lineTo(7f * u, 9f * u); lineTo(12f * u, 4.5f * u); lineTo(12f * u, 19.5f * u); lineTo(7f * u, 15f * u); lineTo(3f * u, 15f * u); close() }, c, style = st)
                drawArc(c, -45f, 90f, false, p(10f, 8f), Size(8f * u, 8f * u), style = st)
                drawArc(c, -50f, 100f, false, p(9f, 4.5f), Size(13f * u, 15f * u), style = st)
            }
            // A plug: where the sound leaves.
            Mark.Output -> {
                drawRoundRect(c, p(7f, 7f), Size(10f * u, 8f * u), CornerRadius(2f * u), style = st)
                l(10f, 3f, 10f, 7f); l(14f, 3f, 14f, 7f)
                l(12f, 15f, 12f, 18f)
                drawPath(Path().apply { moveTo(12f * u, 18f * u); cubicTo(12f * u, 21f * u, 8f * u, 21.5f * u, 6f * u, 21.5f * u) }, c, style = st)
            }
        }
    }
}

private fun khz(hz: Int): String = "%.1f kHz".format(hz / 1000f).replace(".0 ", " ")

private fun channels(n: Int): String = when (n) {
    1 -> "Mono"
    2 -> "Estéreo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "$n canales"
}


/**
 * A decoder's own name, as Android gives it ("c2.android.flac.decoder"), said plainly: whose it is and the format,
 * "Android · FLAC". Shiny's own (FFmpeg, built in) is "Shiny · FLAC"; another app's or the phone's is never called Shiny.
 */
internal fun decoderName(raw: String): String {
    val n = raw.lowercase()
    // Shiny's own (FFmpeg): "ffmpegLavc60.3.100-flac", the library's version then the codec.
    Regex("^ffmpeg[^-]*-(.+)$").find(n)?.let { m ->
        val codec = m.groupValues[1]
        val format = Formats[codec] ?: Formats[codec.removeSuffix("float").removeSuffix("_fixed")] ?: codec.uppercase()
        return "Shiny · $format"
    }
    val parts = n.split('.')
    val format = parts.firstOrNull { it in Formats }?.let { Formats[it] }
        ?: parts.getOrNull(2)?.takeIf { it.isNotBlank() && it != "decoder" }?.uppercase()
    val maker = when {
        n.startsWith("c2.android.") || n.startsWith("omx.google.") -> "Android"
        n.contains("qti") || n.contains("qcom") -> "Qualcomm"
        n.contains("mtk") || n.contains("mediatek") -> "MediaTek"
        n.contains("exynos") || n.contains("sec.") -> "Samsung"
        n.contains("hisi") || n.contains("kirin") -> "HiSilicon"
        n.contains("dolby") -> "Dolby"
        n.contains("ffmpeg") -> "FFmpeg"
        else -> null
    }
    return listOfNotNull(maker, format).joinToString(" · ").ifEmpty { raw }
}

private val Formats = mapOf(
    "flac" to "FLAC", "mp3" to "MP3", "aac" to "AAC", "opus" to "Opus", "vorbis" to "Vorbis", "raw" to "PCM",
    "alac" to "ALAC", "amrnb" to "AMR", "amrwb" to "AMR-WB", "g711" to "G.711", "ac3" to "AC-3", "eac3" to "E-AC-3",
    "ac4" to "AC-4", "dts" to "DTS", "mpeg" to "MPEG", "wma" to "WMA", "ape" to "APE", "dsd" to "DSD",
    "dca" to "DTS", "truehd" to "Dolby TrueHD", "mlp" to "MLP", "wavpack" to "WavPack", "wmav2" to "WMA",
    "dsd_lsbf" to "DSD", "dsd_msbf" to "DSD", "pcm_s16le" to "PCM", "pcm_s24le" to "PCM", "mp2" to "MP2",
)
