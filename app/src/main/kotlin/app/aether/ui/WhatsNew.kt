package app.aether.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.aether.core.designsystem.component.LosslessMark
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.WindowKey
import app.aether.core.designsystem.glass.GlassWeight
import app.aether.core.designsystem.glass.liquidGlass
import app.aether.core.designsystem.theme.Corners
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type

/**
 * What's new in this phone's Shiny, written here and not taken from GitHub's release notes (those speak
 * for the PC too). Shown once, the first time an updated Shiny opens: a fresh install has nothing "new".
 */
object PhoneNews {
    class Item(val title: String, val detail: String, val mark: Boolean = false)

    val byVersion: Map<String, List<Item>> = mapOf(
        "2.5.0" to listOf(
            Item("Logo Lossless y Hi-Res de Shiny", "Una marca propia, blanca o negra según el fondo, en el reproductor y en tus álbumes.", mark = true),
            Item("Tus álbumes lossless en Tus listas", "Cada álbum Lossless o Hi-Res que añades aparece justo después de Tus me gustas."),
            Item("La calidad, dentro de la portada", "Una pastilla de vidrio en la esquina; tócala y una ventanita te dice los bits, los kHz y el formato."),
            Item("Mejorando la calidad", "Bajo la barra de la canción: mientras carga, y luego Hi-Res Lossless o Lossless cuando suena.", mark = true),
            Item("Reproductor sin transparencias", "Con el cristal Líquido, detrás del reproductor solo se ve la portada borrosa."),
            Item("Copia lossless de tus archivos", "Si tienes la canción en FLAC o ALAC en el teléfono, Shiny suena desde tu archivo, también desde el perfil del artista y la búsqueda."),
            Item("Del álbum al artista", "En un álbum de tu teléfono, toca el nombre del artista para ir a su perfil."),
            Item("Calidad máxima", "Elige en Ajustes hasta dónde llega: Alta, Lossless o Hi-Res."),
            Item("Insignia de calidad con detalle", "Toca la pastilla del reproductor para ver lo que suena, cómo se decodifica y por dónde sale."),
            Item("Audio espacial y Dolby Atmos", "El reproductor dice si la canción viene en Atmos y si el audio espacial del teléfono la está procesando."),
        ),
    )
}

@Composable
fun WhatsNew() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("whats_new", Context.MODE_PRIVATE) }
    val info = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull() }
    val version = info?.versionName ?: return
    val items = PhoneNews.byVersion[version] ?: return
    // Seen as this version and this many news: news added to a version shows once more.
    val mark = "$version:${items.size}"
    var open by remember {
        val seen = prefs.getString("seen", null)
        val updated = info.lastUpdateTime > info.firstInstallTime
        mutableStateOf(seen != mark && (seen != null || updated))
    }
    if (open) androidx.compose.runtime.LaunchedEffect(mark) { app.aether.update.UpdatedReceiver.notifyNews(context) }
    if (!open) return
    // OK closes it for now: it shows again the next time Shiny opens. "No volver a mostrar" keeps it
    // away until the next update brings news of its own.
    val later = { open = false }
    val never = { prefs.edit().putString("seen", mark).apply(); open = false }
    Dialog(onDismissRequest = later) {
        Column(
            Modifier
                .width(300.dp)
                .liquidGlass(Corners.of(22.dp), GlassWeight.Key)
                .padding(top = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // The version on its own small glass, as the quality marks are.
            Row(
                Modifier.liquidGlass(Corners.of(9.dp), GlassWeight.Key).padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Txt("✦", Type.Label.copy(fontSize = 12.sp, letterSpacing = 0.sp), color = Ink.White)
                Spacer(Modifier.width(5.dp))
                Txt("Nuevo en Shiny $version", Type.Label.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp), color = Ink.White, maxLines = 1)
            }
            Spacer(Modifier.size(12.dp))
            Txt("Esto es lo nuevo", Type.TitleSmall, color = Ink.White)
            Column(
                Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items.forEach { item ->
                    Column(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (item.mark) { LosslessMark(true, 14.dp, Ink.White); Spacer(Modifier.width(5.dp)) }
                            Txt(item.title, Type.Label.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp), color = Ink.White)
                        }
                        Txt(item.detail, Type.Meta, color = Ink.Grey, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
            WindowKey("No volver a mostrar", bold = false, never)
            WindowKey("OK", bold = true, later)
        }
    }
}
