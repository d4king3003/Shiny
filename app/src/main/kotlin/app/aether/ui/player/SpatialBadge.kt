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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.player.ATMOS_BADGE_LABEL
import app.aether.player.AtmosStatus
import app.aether.player.AudioPipeline
import app.aether.player.DolbyAtmosDetector
import app.aether.player.SPATIAL_BADGE_LABEL
import app.aether.player.openSystemAtmosSettings
import app.aether.ui.common.LocalContainer

/**
 * Dolby Atmos and spatial audio on Now Playing: a pill of the tab bar's frosted glass, with the waves
 * mark. Lit while the music is spatial: «Dolby Atmos» when the track itself is, SPATIAL AUDIO when it's
 * the phone's own engine making a stereo track spatial (a stereo track is never called Atmos).
 * Otherwise STEREO, dimmed, or nothing if the listener hid it (Ajustes → Sonido). Neutral white and
 * grey, so it sits the same in black and white and in colour. A touch says where the spatial sound
 * comes from, and opens the phone's own panel for it.
 */
@Composable
internal fun SpatialBadge(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { DolbyAtmosDetector.init(context) }
    val status by DolbyAtmosDetector.status.collectAsStateWithLifecycle()
    val stats by AudioPipeline.stats.collectAsStateWithLifecycle()
    val showStereo by LocalContainer.current.settings.stereoBadge.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    // Nothing playing yet: nothing to say.
    if (stats == null) return
    val label = when {
        status.isAtmosTrack -> ATMOS_BADGE_LABEL
        // The phone's own Dolby is making it spatial: named as the phone names it, as the PC does for Windows'.
        status.isSystemSpatialActive && status.makerDolby -> ATMOS_BADGE_LABEL
        status.isSystemSpatialActive -> SPATIAL_BADGE_LABEL
        else -> "STEREO"
    }
    if (!status.spatial && !showStereo) return
    GlassPill(
        label,
        modifier = if (status.spatial) modifier else modifier.alpha(0.55f),
        icon = Glyph.Spatial,
        small = true,
        lit = status.spatial,
        onClick = { open = true },
    )
    if (open) SpatialDetail(status) { open = false }
}

/** Where the spatial sound comes from: the track, the phone, both or neither; and the way to the phone's panel. */
@Composable
private fun SpatialDetail(status: AtmosStatus, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val (title, words) = when {
        status.isAtmosTrack && status.isSystemSpatialActive -> ATMOS_BADGE_LABEL to "La canción viene en Dolby Atmos, y el audio espacial del teléfono la está procesando."
        status.isAtmosTrack -> ATMOS_BADGE_LABEL to "La canción viene en Dolby Atmos: el espacio está en la propia grabación."
        status.isSystemSpatialActive && status.makerDolby ->
            ATMOS_BADGE_LABEL to "La canción es estéreo. El Dolby Atmos del teléfono la convierte en sonido espacial."
        status.isSystemSpatialActive && status.systemSource == AtmosStatus.SystemSource.MAKER_SETTING ->
            "Audio espacial" to "La canción es estéreo. El audio espacial del teléfono la convierte en sonido envolvente."
        status.isSystemSpatialActive -> "Audio espacial" to "La canción es estéreo. El audio espacial de Android la convierte en sonido envolvente."
        status.systemSpatialOn -> "Estéreo" to "El audio espacial del teléfono está activado, pero no se aplica a esta canción ni a esta salida."
        else -> "Estéreo" to "La canción es estéreo y el audio espacial del teléfono está apagado o no está disponible con esta salida."
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF080808))
                .border(0.8.dp, Ink.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            Txt(title, Type.Display)
            Spacer(Modifier.height(10.dp))
            Txt(words, Type.Body, color = Ink.Grey)
            Spacer(Modifier.height(14.dp))
            Txt("De la canción: " + if (status.isAtmosTrack) "Dolby Atmos" else "estéreo", Type.Label, color = Ink.Dim, upper = true)
            Spacer(Modifier.height(4.dp))
            val phone = when (status.systemSource) {
                AtmosStatus.SystemSource.SPATIALIZER -> "audio espacial de Android activado"
                AtmosStatus.SystemSource.MAKER_SETTING -> if (status.makerDolby) "Dolby Atmos del fabricante activado" else "audio espacial del fabricante activado"
                AtmosStatus.SystemSource.NONE -> "apagado o no disponible"
            }
            Txt("Del teléfono: $phone", Type.Label, color = Ink.Dim, upper = true)
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Txt("Cerrar", Type.Label, color = Ink.Grey, upper = true, modifier = Modifier.clip(RoundedCornerShape(50)).quietClick(onDismiss).padding(horizontal = 14.dp, vertical = 8.dp))
                GlassPill("Ajustes del teléfono", small = true, onClick = { onDismiss(); openSystemAtmosSettings(context) })
            }
        }
    }
}
