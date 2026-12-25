package app.aether.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.Picture
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.ui.LocalActions
import app.aether.ui.common.NameDialog
import app.aether.ui.detail.BackLine
import app.aether.ui.player.mods.ModStore
import app.aether.ui.player.mods.PendingMod
import app.aether.ui.player.mods.PlayerMod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Player mods: Now Playing screens made by anyone, added from a .zip, a manifest.json or a link. */
@Composable
fun PlayerModsScreen() {
    val context = LocalContext.current
    val store = remember { ModStore.get(context) }
    val mods by store.mods.collectAsStateWithLifecycle()
    val active by store.active.collectAsStateWithLifecycle()
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    var linking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<PendingMod?>(null) }
    LaunchedEffect(Unit) { runCatching { store.installBundled(context) } }

    fun read(result: Result<PendingMod>) {
        busy = false
        result.onSuccess { pending = it; problem = null }.onFailure { problem = it.message ?: "No se pudo leer ese mod." }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val bytes = withContext(Dispatchers.IO) { readAll(context, uri) }
                if (bytes == null) { busy = false; problem = "Ese archivo no se pudo abrir, o pasa de 48 MB." }
                else read(store.inspect(bytes))
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item { BackLine() }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.edge).padding(top = 36.dp, bottom = 12.dp)) {
                Txt("Mods del reproductor", Type.Display)
                Spacer(Modifier.height(6.dp))
                Txt(
                    "Pantallas de Reproduciendo hechas por la comunidad: un manifest.json (solo o en un .zip con sus imágenes y letras) que dice qué fondo, portada, botones, textos y animaciones lleva. Usan el mismo formato que los reproductores de Mochy Music. Con un mod en uso, Reproduciendo lo muestra en lugar de tu diseño; al quitarlo vuelve tu diseño.",
                    Type.Meta, color = Ink.Grey,
                )
            }
        }
        items(mods, key = { it.id }) { mod -> ModRow(mod, mod.id == active, onUse = { store.use(if (mod.id == active) null else mod.id) }, onRemove = { store.remove(mod.id) }) }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.edge).padding(top = 18.dp, bottom = 120.dp)) {
                if (mods.isEmpty()) Txt("Todavía no tienes mods. Añade uno desde un archivo o un enlace.", Type.Meta, color = Ink.Grey, modifier = Modifier.padding(bottom = 18.dp))
                problem?.let { Txt(it, Type.Meta, color = Color(0xFFFF8A80), modifier = Modifier.padding(bottom = 14.dp)) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassPill(if (busy) "Leyendo…" else "Archivo", icon = Glyph.Plus, onClick = { if (!busy) pick.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "text/plain", "*/*")) })
                    GlassPill("Enlace", icon = Glyph.Share, onClick = { if (!busy) linking = true })
                }
            }
        }
    }

    if (linking) NameDialog("Enlace del mod (manifest.json, .zip o repositorio de GitHub)", "https://", onDone = { typed ->
        linking = false
        busy = true
        scope.launch { read(store.inspect(typed)) }
    }, onDismiss = { linking = false })

    pending?.let { p ->
        ConfirmMod(p.mod, replaces = mods.any { it.id == p.mod.id }, onAdd = {
            pending = null
            scope.launch {
                runCatching { store.install(p) }
                    .onSuccess { actions.keep.note("Se añadió ${it.name}. Pulsa Usar para verlo en Reproduciendo") }
                    .onFailure { problem = it.message ?: "No se pudo guardar el mod." }
            }
        }, onCancel = { pending = null })
    }
}

@Composable
private fun ModRow(mod: PlayerMod, using: Boolean, onUse: () -> Unit, onRemove: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.edge, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Picture(mod.asset(mod.icon), 160, Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF1C1C1E)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Txt(mod.name, Type.Body)
                Txt(listOfNotNull(mod.author.ifBlank { null }?.let { "de $it" }, mod.version.ifBlank { null }?.let { "v$it" }, if (mod.bundled) "incluido" else null).joinToString(" · ").ifEmpty { mod.id }, Type.Meta, color = Ink.Grey)
            }
        }
        if (mod.description.isNotBlank()) Txt(mod.description, Type.Meta, color = Ink.Grey, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassPill(if (using) "En uso" else "Usar", small = true, lit = using, icon = if (using) Glyph.Check else null, onClick = onUse)
            GlassPill("Quitar", small = true, icon = Glyph.Trash, onClick = onRemove)
        }
    }
}

@Composable
private fun ConfirmMod(mod: PlayerMod, replaces: Boolean, onAdd: () -> Unit, onCancel: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onCancel) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color(0xFF161618)).padding(22.dp)) {
            Txt(if (replaces) "¿Actualizar este mod?" else "¿Añadir este mod?", Type.Label, color = Ink.Grey)
            Spacer(Modifier.height(10.dp))
            Txt(mod.name, Type.Body)
            Txt(listOfNotNull(mod.author.ifBlank { null }?.let { "de $it" }, mod.version.ifBlank { null }?.let { "v$it" }).joinToString(" · "), Type.Meta, color = Ink.Grey)
            if (mod.description.isNotBlank()) Txt(mod.description, Type.Meta, color = Ink.Grey, modifier = Modifier.padding(top = 8.dp))
            Txt("Solo cambia cómo se ve Reproduciendo. No ejecuta código.", Type.Meta, color = Ink.Grey, modifier = Modifier.padding(top = 12.dp))
            Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                GlassPill("Cancelar", small = true, onClick = onCancel)
                GlassPill(if (replaces) "Actualizar" else "Añadir", small = true, lit = true, onClick = onAdd)
            }
        }
    }
}

private fun readAll(context: Context, uri: Uri): ByteArray? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > 48L * 1024 * 1024) return null
        }
        out.toByteArray()
    }
}.getOrNull()
