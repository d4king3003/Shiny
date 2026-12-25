package app.aether.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.WantedSong
import app.aether.core.designsystem.component.GlassButton
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Loading
import app.aether.core.designsystem.component.TrackRow
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.glass.GlassWeight
import app.aether.core.designsystem.glass.liquidGlass
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import app.aether.ui.common.LocalContainer

/**
 * Chooses which of YouTube Music's songs stands for [song]: the likeliest are listed, a touch plays
 * one so it can be heard first, and "Elegir" takes it. The words asked for can be changed.
 */
@Composable
fun VersionDialog(song: WantedSong, onChoose: (Track) -> Unit, onDismiss: () -> Unit) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val playback by container.playback.state.collectAsStateWithLifecycle()
    var typed by remember(song) { mutableStateOf(listOf(song.title, song.artist.substringBefore(',')).filter { it.isNotBlank() }.joinToString(" ")) }
    var asked by remember(song) { mutableStateOf<String?>(null) }
    var versions by remember(song) { mutableStateOf<List<Track>?>(null) }
    LaunchedEffect(song, asked) {
        versions = null
        versions = container.imports.versions(song, asked)
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)).pointerInput(Unit) { detectTapGestures { onDismiss() } }.imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(28.dp))
                .liquidGlass(RoundedCornerShape(28.dp), GlassWeight.Pane)
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Txt("Cambiar versión de YouTube", Type.Label, color = Ink.Grey, upper = true)
            Spacer(Modifier.height(12.dp))
            Txt(song.title, Type.Display, Modifier.padding(horizontal = 24.dp), align = TextAlign.Center, maxLines = 2)
            if (song.artist.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Txt(song.artist, Type.Aside, Modifier.padding(horizontal = 24.dp), color = Ink.Grey, align = TextAlign.Center, maxLines = 1)
            }
            Spacer(Modifier.height(16.dp))
            BasicTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                textStyle = Type.TitleSmall.copy(color = Ink.White, textAlign = TextAlign.Center),
                cursorBrush = SolidColor(Ink.White),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { asked = typed }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            )
            Spacer(Modifier.height(8.dp))
            Txt("Toca una canción para escucharla. Elegir la pone en la playlist.", Type.Aside, Modifier.padding(horizontal = 24.dp), color = Ink.Dim, align = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            val found = versions
            when {
                found == null -> Loading()
                found.isEmpty() -> Txt("Nada con ese nombre. Cambia las palabras de arriba y busca otra vez.", Type.Aside, Modifier.padding(horizontal = 24.dp, vertical = 28.dp), color = Ink.Grey, align = TextAlign.Center)
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    items(found.take(12), key = { it.id.value }) { track ->
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                TrackRow(track, onClick = { actions.play(listOf(track), 0) }, playing = playback.current?.id == track.id, trailing = {})
                            }
                            Spacer(Modifier.width(8.dp))
                            GlassPill("Elegir", small = true, onClick = { onChoose(track) })
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            GlassButton("Cerrar", onClick = onDismiss)
        }
    }
}
