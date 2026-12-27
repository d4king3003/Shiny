package app.aether.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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

/** The whole chain, from the stream to the output, each line only as far as it's known. */
@Composable
private fun ChainDetail(stats: AudioPipelineStats, spatial: SpatialState, onDismiss: () -> Unit) {
    val container = LocalContainer.current
    val state by container.playback.state.collectAsStateWithLifecycle()
    val served by container.sources.served.collectAsStateWithLifecycle()
    val from = state.current?.id?.let { served[it] }?.takeIf { it.isNotBlank() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF080808))
                .border(0.8.dp, Ink.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            Txt("Cadena de audio", Type.Display)
            Spacer(Modifier.height(6.dp))
            Txt(stats.label, Type.Label, color = if (stats.lossless) Ink.White else Ink.Grey, upper = true)
            Spacer(Modifier.height(18.dp))

            Part("Lo que suena")
            Line("Códec", stats.codec)
            stats.sampleRateHz?.let { Line("Frecuencia", khz(it)) }
            stats.bitDepth?.let { Line("Profundidad", "$it-bit") }
            stats.channels?.let { Line("Canales", channels(it)) }
            stats.bitrateKbps?.let { Line("Tasa de bits", "$it kbps") }
            Line("Origen", from?.let { "Tu fuente: $it" } ?: "La fuente de la canción")

            Part("Decodificación")
            Line("Decodificador", stats.decoder ?: "Aún no se sabe")
            Line("Envío directo", if (stats.offload) "Sí, sin pasar por el mezclador" else "No")

            Part("Salida")
            stats.outputEncoding?.let { Line("Formato", it) }
            stats.outputSampleRateHz?.let { Line("Frecuencia", khz(it)) }
            stats.outputChannels?.let { Line("Canales", channels(it)) }
            Line("Hacia", state.outputDevice ?: "Este teléfono")
            Line("Bit-perfect", if (state.bitPerfect) "Sí, comprobado" else "No")

            Part("Audio espacial")
            Line("Del teléfono", when {
                !spatial.available -> "No disponible con esta salida"
                spatial.enabled -> "Activado"
                else -> "Apagado en Ajustes de Android"
            })
            if (spatial.available) Line("Esta canción", if (spatial.spatializesThis) "Se espacializa" else "Se escucha tal cual")
            if (spatial.headTracking) Line("Seguimiento de cabeza", "Disponible")
            Line("La grabación", if (stats.multichannel) "Multicanal" else "Estéreo")

            Spacer(Modifier.height(20.dp))
            Txt(
                "Cerrar",
                Type.Label,
                modifier = Modifier.align(Alignment.End).clip(RoundedCornerShape(50)).quietClick(onDismiss).padding(horizontal = 14.dp, vertical = 8.dp),
                upper = true,
            )
        }
    }
}

@Composable
private fun Part(name: String) {
    Spacer(Modifier.height(14.dp))
    Txt(name, Type.Label, color = Ink.Dim, upper = true)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun Line(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Txt(name, Type.Body, color = Ink.Grey, modifier = Modifier.weight(1f), maxLines = 1)
        Spacer(Modifier.width(12.dp))
        Txt(value, Type.Body, modifier = Modifier.weight(1.4f))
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
