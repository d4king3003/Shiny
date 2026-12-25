package app.aether.ui.menu

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import app.aether.core.designsystem.glass.LocalReduceMotion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.GlassPanel
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.PanelDivider
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.theme.Corners
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import app.aether.ui.Route
import app.aether.ui.common.LocalContainer
import kotlinx.coroutines.launch
import app.aether.player.Downloads
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.aether.core.designsystem.component.IconAction

/** What can be done with a track: grouped glass rows, each with its flat mark. */
@Composable
fun TrackMenu(track: Track, close: () -> Unit) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    val liked by container.library.isLiked(track.id).collectAsStateWithLifecycle(false)
    val playlists by container.library.playlists.collectAsStateWithLifecycle(emptyList())
    val kept by container.downloads.entries.collectAsStateWithLifecycle()
    val keeping = kept[track.id]
    var choosing by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val reduce = LocalReduceMotion.current
    val thumb = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // Keeping is sent down from the cover it's about: Now Playing's if that's open, or the one here.
    fun keep() {
        container.downloads.keep(listOf(track))
        actions.keep.fly(track, actions.keep.boundsOf(if (actions.player.value > 0.5f) actions.keep.cover else thumb[0]), reduce)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.edge, vertical = 14.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TreatedArtwork(track.artwork, ArtTreatment.Cover, Modifier.size(58.dp).clip(Corners.Small).onPlaced { thumb[0] = it }, sizeHintPx = 200)
            Spacer(Modifier.width(14.dp))
            Column {
                Txt(track.title, Type.TitleSmall, maxLines = 2)
                Txt(track.artistLine, Type.Meta, color = Ink.Grey, maxLines = 1)
            }
        }
        if (!choosing) {
            Head("Esta canción")
            Entry(Glyph.Next, "Reproducir a continuación") { container.playback.playNext(listOf(track)); close() }
            Entry(Glyph.Queue, "Añadir a la cola") { container.playback.addToQueue(listOf(track)); close() }
            Entry(Glyph.Plus, "Añadir a playlist") { choosing = true }
            Entry(if (liked) Glyph.HeartFilled else Glyph.Heart, if (liked) "Quitar de tus me gustas" else "Me gusta") {
                scope.launch { container.library.setLiked(track, !liked) }
                close()
            }
            // A song on the phone is on the phone already.
            if (track.id.source != container.local.id) {
                when (keeping?.status) {
                    null -> Entry(Glyph.Download, "Descargar en este teléfono") { keep(); close() }
                    Downloads.Status.Kept -> Entry(Glyph.Check, "Descargada en este teléfono  ·  Quitar") { container.downloads.forget(track.id); close() }
                    Downloads.Status.Failed -> Entry(Glyph.Download, "No se pudo descargar  ·  Reintentar") { container.downloads.forget(track.id); keep(); close() }
                    else -> Entry(Glyph.Download, "Descargando  ${(keeping.progress * 100).toInt()}%  ·  Detener") { container.downloads.forget(track.id); close() }
                }
            }
            Entry(Glyph.Share, "Compartir tarjeta de la canción") { actions.card.openSong(track); close() }
            Head("Ir a")
            Entry(Glyph.Discover, "Iniciar radio") { actions.play(listOf(track)); close() }
            track.album?.id?.let { album -> Entry(Glyph.Library, "Ir al álbum") { actions.go(Route.Album(album)) } }
            track.artists.firstOrNull { it.id != null }?.let { a -> Entry(Glyph.Listen, "Ir a ${a.name}") { actions.go(Route.Artist(a.id!!)) } }
        } else {
            Head("Añadir a playlist")
            if (naming) NewPlaylistLine(track.title) { name ->
                scope.launch { container.library.createPlaylist(name, tracks = listOf(track)) }
                actions.keep.note("Añadida a $name")
                close()
            } else Entry(Glyph.Plus, "Nueva playlist") { naming = true }
            playlists.forEach { p ->
                Entry(Glyph.Library, p.title) {
                    scope.launch { container.library.add(p.id, listOf(track)) }
                    actions.keep.note("Añadida a ${p.title}")
                    close()
                }
            }
        }
    }
}

/**
 * "New playlist", become the place its name is written: the words go in on this very line, where the
 * label was, with the keyboard up below it. Left empty, the playlist takes the song's name.
 */
@Composable
private fun NewPlaylistLine(fallback: String, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val finish = { onDone(name.trim().ifEmpty { fallback }) }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Glyph.Plus, size = 17.dp, color = Ink.White)
        Spacer(Modifier.width(20.dp))
        Box(Modifier.weight(1f).padding(vertical = 17.dp)) {
            if (name.isEmpty()) Txt("Nueva playlist", Type.TitleSmall, color = Ink.Dim, maxLines = 1)
            BasicTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                textStyle = Type.TitleSmall.copy(color = Ink.White),
                cursorBrush = SolidColor(Ink.White),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        IconAction(Glyph.Check, "Crear la playlist", { finish() }, size = 17.dp)
    }
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ink.White.copy(alpha = 0.6f)))
}

/** A group's name in small spaced capitals, over a hairline: no boxes, the type carries it. */
@Composable
private fun Head(title: String) {
    Txt(title, Type.Label, color = Ink.Grey, upper = true, modifier = Modifier.padding(start = 4.dp, top = 30.dp, bottom = 10.dp))
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ink.Hairline))
}

/** One thing to do: its mark, its name in the engraved capitals, a hairline under it. */
@Composable
private fun Entry(glyph: Glyph, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().quietClick(onClick).padding(horizontal = 4.dp, vertical = 17.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(glyph, size = 17.dp, color = Ink.Grey)
        Spacer(Modifier.width(20.dp))
        Txt(label, Type.TitleSmall, maxLines = 1)
    }
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(Ink.Hairline))
}
