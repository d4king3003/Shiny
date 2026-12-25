package app.aether.ui.lyrics

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.lyrics.Lyrics
import app.aether.core.lyrics.ProviderAnswer
import app.aether.core.model.Track
import app.aether.ui.common.LocalContainer
import kotlinx.coroutines.launch

/**
 * "Elegir proveedor de letras": every lyrics library asked for this song on its own, each with what
 * it answered, the one in use ticked. Touching one that has the words makes it this song's.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LyricsSources(track: Track, current: String?, onClose: () -> Unit) {
    val container = LocalContainer.current
    val choice = container.lyricsChoice
    val consent by container.settings.timedLyrics.collectAsStateWithLifecycle()
    val answers = remember(track.id) { mutableStateMapOf<String, ProviderAnswer>() }
    LaunchedEffect(track.id, consent) {
        if (!consent) return@LaunchedEffect
        val request = lyricsRequestOf(track)
        choice.providers.forEach { library -> launch { answers[library.id] = choice.ask(library, request) } }
    }
    val chosen = choice.chosen(track.id.toString())
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = onClose), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.72f).dp)
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(Color(0xFF1C1C1E))
                    .clickable(interactionSource = null, indication = null) {}
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                    .padding(horizontal = 18.dp),
            ) {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(Ink.White.copy(alpha = 0.25f)))
                }
                Spacer(Modifier.height(18.dp))
                Txt("Elegir proveedor de letras", Type.TitleSmall, maxLines = 1)
                Spacer(Modifier.height(14.dp))
                if (!consent) {
                    Txt("Las letras sincronizadas están desactivadas. Actívalas en Ajustes para buscar en las bibliotecas de letras.", Type.Body, color = Ink.Grey)
                    Spacer(Modifier.height(24.dp))
                    return@Column
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    choice.providers.forEach { library ->
                        val answer = answers[library.id]
                        val found = answer as? ProviderAnswer.Found
                        val inUse = found != null && (chosen?.id == library.id || (chosen == null && current == library.attribution.name))
                        val detail = when {
                            inUse -> "Proveedor actual"
                            answer == null -> "Buscando…"
                            found != null -> when (val l = found.lyrics) {
                                is Lyrics.Synced -> if (l.lines.any { it.words.isNotEmpty() }) "Palabra por palabra" else "Sincronizada por línea"
                                is Lyrics.Plain -> "Sin sincronizar"
                                Lyrics.Instrumental -> "Instrumental"
                            }
                            answer == ProviderAnswer.NotFound -> "No se encontró la letra"
                            answer == ProviderAnswer.Offline -> "Sin conexión"
                            else -> "No respondió"
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Ink.White.copy(alpha = if (inUse) 0.14f else 0.07f))
                                .clickable(enabled = found != null && !inUse) {
                                    choice.choose(track.id.toString(), library)
                                    onClose()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(40.dp).clip(CircleShape).background(Ink.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
                                when {
                                    inUse -> Icon(Glyph.Check, size = 18.dp, color = Ink.White)
                                    answer == null -> Searching()
                                    found != null -> Icon(Glyph.Lyrics, size = 17.dp, color = Ink.White)
                                    else -> Icon(Glyph.Close, size = 15.dp, color = Ink.Grey)
                                }
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.alpha(if (found != null || answer == null) 1f else 0.7f)) {
                                Txt(library.attribution.name, Type.Body, maxLines = 1)
                                Txt(detail, Type.Meta, color = Ink.Grey, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A dot breathing while a library is asked. */
@Composable
private fun Searching() {
    val breath by rememberInfiniteTransition(label = "asking").animateFloat(0.25f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "breath")
    Box(Modifier.size(8.dp).alpha(breath).clip(CircleShape).background(Ink.White))
}
