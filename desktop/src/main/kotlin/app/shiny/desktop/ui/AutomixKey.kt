package app.shiny.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.shiny.desktop.AutoMix
import kotlin.math.cos
import kotlin.math.sin

/** Automix's colour: a fresh green, the one green in the app (the listener asked for its key to have it). */
val AutomixGreen = Color(0xFF5BF0A0)

/**
 * The Automix key: a capsule of glass with liquid light moving inside it, white and green, two soft blobs drifting
 * round each other on slow waves (faster, and brighter, while it's mixing). Its words say what it's doing.
 */
@Composable
fun AutomixKey(progress: AutoMix.Progress?, onClick: () -> Unit) {
    var t by remember { mutableFloatStateOf(0f) }
    val busy = progress != null
    LaunchedEffect(busy) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            t += ((now - last) / 1e9f).coerceAtMost(0.05f) * (if (busy) 2.4f else 1f)
            last = now
        }
    }
    Box(Modifier.height(39.dp).clip(CircleShape).pressable(onClick, hover = 0.85f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val r = size.height / 2
            // The glass: dark and clear.
            drawRoundRect(Color(0xFF0B1410), cornerRadius = CornerRadius(r))
            // The liquid: a green blob and a white one, each on its own slow wave across the capsule.
            val green = Offset(size.width * (0.5f + 0.38f * sin(t * 0.9f)), size.height * (0.5f + 0.35f * cos(t * 1.3f)))
            val white = Offset(size.width * (0.5f + 0.38f * sin(t * 0.7f + 2.4f)), size.height * (0.5f + 0.4f * sin(t * 1.1f + 1f)))
            drawCircle(Brush.radialGradient(listOf(AutomixGreen.copy(alpha = if (busy) 0.85f else 0.65f), Color.Transparent), green, size.width * 0.42f), size.width * 0.42f, green)
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = if (busy) 0.55f else 0.4f), Color.Transparent), white, size.width * 0.3f), size.width * 0.3f, white, blendMode = BlendMode.Plus)
            // The light along its top edge, and the lens's rim.
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.Transparent), 0f, size.height * 0.5f), cornerRadius = CornerRadius(r))
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), AutomixGreen.copy(alpha = 0.35f))), cornerRadius = CornerRadius(r), style = Stroke(1.2.dp.toPx()))
        }
        Row(Modifier.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(7.dp).height(7.dp).clip(CircleShape).let { m -> m }) {
                Canvas(Modifier.matchParentSize()) { drawCircle(Color.White) }
            }
            Spacer(Modifier.width(9.dp))
            Txt(if (progress == null) "Automix" else "Mezclando ${progress.done} de ${progress.total}", Type.LabelLarge, color = Ink.White, upper = true, maxLines = 1)
        }
    }
}

/**
 * Desktop mode's Automix key, for what's playing. If its playlist already has transitions, it switches them on or off;
 * if not, they're made (the queue first kept in the Library as a playlist of its own, when it came from the catalogue)
 * and from then on they apply, without the song stopping.
 */
fun toggleAutomix(app: AppServices, nav: Nav, scope: kotlinx.coroutines.CoroutineScope, spotify: Boolean) {
    if (spotify) return nav.say("Automix solo mezcla la música de Shiny, no la de Spotify")
    val now = app.player.playback.value
    val song = now.current ?: return nav.say("Pon una canción primero")
    val own = now.from?.let { app.library.shelf.value.playlist(it) }
    if (own != null && own.transitions.isNotEmpty()) {
        app.library.setMixing(own.id, !own.mixing)
        app.player.transitionsChanged()
        return nav.say(if (own.mixing) "Automix apagado en «${own.title}»" else "Automix encendido en «${own.title}»")
    }
    val songs = now.queue.filter { it.available }
    if (own == null && songs.size < 2) return nav.say("Hacen falta al menos dos canciones para mezclar")
    val name = "Automix · ${song.artistLine.substringBefore(',').ifBlank { song.title }}"
    val id = own?.id
        ?: app.library.shelf.value.playlists.firstOrNull { p -> p.title == name && p.tracks.map { it.id } == songs.map { it.id } }?.id
        ?: app.library.createPlaylist(name, "Mezclada con Automix desde la cola", songs)
    if (app.autoMix.progress.value.containsKey(id)) return
    nav.say("Mezclando…")
    app.autoMix.mixAll(id) { made ->
        scope.launch {
            app.player.attachTo(id)
            app.player.transitionsChanged()
            nav.say("Automix listo (${if (made == 0) "ya estaba mezclada" else "$made transiciones"}). Está en tu Biblioteca como «${app.library.shelf.value.playlist(id)?.title}»")
        }
    }
}

/**
 * Automix for a list that isn't the listener's own yet (an album, a playlist or a mix of the catalogue): it's kept in
 * the Library as "<name> · Automix", mixed there, and played from the start. Pressed again, it uses the one already kept.
 */
@Composable
fun AutomixHereKey(tracks: List<app.aether.core.model.Track>, title: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val all by app.autoMix.progress.collectAsState()
    var mine by remember(tracks) { mutableStateOf<Long?>(null) }
    val playable = tracks.filter { it.available }
    if (playable.size < 2) return
    AutomixKey(mine?.let { all[it] }) {
        if (mine?.let { all[it] } != null) return@AutomixKey
        val name = "$title · Automix"
        val kept = app.library.shelf.value.playlists.firstOrNull { p -> p.title == name && p.tracks.map { it.id } == playable.map { it.id } }
        val id = kept?.id ?: app.library.createPlaylist(name, "Mezclada con Automix", playable)
        mine = id
        nav.say("Mezclando «$title»…")
        app.autoMix.mixAll(id) { made ->
            scope.launch {
                val songs = app.library.shelf.value.playlist(id)?.tracks ?: playable
                app.player.transitionsChanged()
                app.player.play(songs, 0, from = id)
                nav.say("Automix listo (${if (made == 0) "ya estaba mezclada" else "$made transiciones"}). Está en tu Biblioteca como «$name»")
            }
        }
    }
}
