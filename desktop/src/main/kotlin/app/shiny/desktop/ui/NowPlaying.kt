package app.shiny.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.shiny.desktop.ui.line.ContinuousLine
import app.shiny.desktop.ui.line.LineScript
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.lyrics.Lyrics
import app.aether.core.lyrics.LyricsRequest
import app.aether.core.lyrics.LyricsResult
import app.aether.core.model.Track

/** What the panel's right side shows. */
private enum class Side(val label: String) { Lyrics("Letra"), Queue("A continuación") }

/**
 * Now Playing, laid out wide: the song's cover and name at the left, and at the right its words as a
 * night sky of constellations (or the queue). It stands over the page; the player's bar stays below.
 */
@Composable
fun NowPlayingPanel(onClose: () -> Unit) {
    val app = LocalApp.current
    val playback by app.player.playback.collectAsState()
    val sound by app.player.engine.sound.collectAsState()
    val track = playback.current
    var side by remember { mutableStateOf(Side.Lyrics) }
    Box(Modifier.fillMaxSize().background(Ink.Black)) {
        if (track == null) {
            Notice("Nada suena todavía", "Elige una canción y su letra aparecerá aquí.")
        } else Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(380.dp).fillMaxHeight().padding(start = PageEdge, end = 24.dp, top = 84.dp, bottom = 124.dp)) {
                Strapline("Reproduciendo")
                Spacer(Modifier.height(18.dp))
                // Printed as the listener chose in Settings.
                val print = app.settings.prefs.collectAsState().value.cover
                Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                    TreatedCover(track.artwork, print, Modifier.fillMaxSize())
                    // The song's own film, in colour over the cover as it is (never over a print the listener chose).
                    val film = if (print == 0) rememberSongFilm(track) else null
                    if (film != null) {
                        val up = remember(film) { androidx.compose.animation.core.Animatable(0f) }
                        var framed by remember(film) { mutableStateOf(false) }
                        LaunchedEffect(framed) { if (framed) up.animateTo(1f, Motion.fluid(0.7f, 1f, 0.002f)) }
                        Film(film, playing = !LocalNav.current.lyricsOnly, modifier = Modifier.fillMaxSize().clip(CardShape).graphicsLayer { alpha = up.value }, mono = false, widest = 1080) { framed = true }
                    }
                }
                Spacer(Modifier.height(24.dp))
                Txt(track.title, Type.Display, maxLines = 3)
                Spacer(Modifier.height(8.dp))
                Txt(track.artistLine, Type.Title, color = Ink.Grey, maxLines = 2)
                track.album?.title?.let {
                    Spacer(Modifier.height(4.dp))
                    Txt(it, Type.Body, color = Ink.Dim, maxLines = 1)
                }
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Side.entries.forEach { s -> Pill(s.label, { side = s }, lit = side == s) }
                }
            }
            // The sky keeps to its own side: a figure travelling off never crosses the cover.
            Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                when (side) {
                    Side.Lyrics -> LyricsSky(track, sound.playing && !sound.loading)
                    Side.Queue -> LazyColumn(Modifier.fillMaxSize().padding(top = 84.dp, end = PageEdge)) {
                        item { Txt("A continuación", Type.Display, Modifier.padding(start = 8.dp, bottom = 18.dp)) }
                        itemsIndexed(playback.queue) { i, t -> TrackRow(t, playing = i == playback.index, onClick = { app.player.jumpTo(i) }) }
                    }
                }
            }
        }
        RoundKey(Glyph.Down, onClose, Modifier.align(Alignment.TopStart).padding(start = 18.dp, top = 16.dp), size = 40.dp, mark = 15.dp)
    }
}

/** The song's words as constellations, asked of the lyrics libraries once per song and kept. */
@Composable
private fun LyricsSky(track: Track, playing: Boolean, alone: Boolean = false) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val sound by app.player.engine.sound.collectAsState()
    // Asked again when who made it becomes known: without the artist no library can tell which song it is.
    val result by produceState<LyricsResult?>(null, track.id, track.artistLine) {
        value = null
        if (track.artistLine.isBlank()) { kotlinx.coroutines.delay(4_000) }
        value = runCatching { app.lyrics(LyricsRequest(track.id.toString(), track.title, track.artistLine, track.album?.title, track.durationMs)) }.getOrDefault(LyricsResult.Failed)
    }
    // The player's own report of where the song is; the sky carries the time on between reports.
    val position = androidx.compose.runtime.rememberUpdatedState(sound.positionMs)
    Box(Modifier.fillMaxSize()) {
        when (val r = result) {
            null -> Quiet("Buscando la letra", "Se consultan varias bibliotecas a la vez.")
            is LyricsResult.Found -> when (val words = r.lyrics) {
                is Lyrics.Synced -> {
                    val style = app.settings.prefs.collectAsState().value.lyricsStyle
                    if (style == 1) {
                        // The song written by hand as one line, across the whole sky.
                        val engine = app.player.engine
                        val script = remember(words.lines, track.durationMs) { LineScript.synced(words.lines, track.durationMs) }
                        ContinuousLine({ engine.sound.value.positionMs }, script, track.id.toString(), playing, "Letra de ${track.title}, escrita en una sola línea")
                    } else if (style == 2) {
                        // The song as a page that's sung, at a reading width in the middle, going into the black above and below.
                        val engine = app.player.engine
                        Verse(
                            words.lines,
                            emptyList(),
                            positionNow = { engine.sound.value.positionMs },
                            playing = playing,
                            onSeek = { app.player.seekTo(it) },
                            modifier = Modifier.align(Alignment.TopCenter).fillMaxHeight().widthIn(max = 860.dp).fillMaxWidth().padding(top = if (alone) 24.dp else 60.dp),
                        )
                        Box(Modifier.fillMaxWidth().height(150.dp).align(Alignment.TopCenter).background(androidx.compose.ui.graphics.Brush.verticalGradient(0.4f to Ink.Black, 1f to androidx.compose.ui.graphics.Color.Transparent)))
                        Box(Modifier.fillMaxWidth().height(170.dp).align(Alignment.BottomCenter).background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to androidx.compose.ui.graphics.Color.Transparent, 0.6f to Ink.Black)))
                    } else Constellations(words.lines, japanese = null, position = position, playing = playing, modifier = Modifier.fillMaxSize())
                    val credit = "Letra: ${r.provider.name}" + if (words.wordTimed) "  ·  palabra por palabra" else ""
                    Strapline(credit, Modifier.align(Alignment.BottomCenter).padding(bottom = if (alone) 24.dp else 116.dp), color = Ink.Dim)
                }
                is Lyrics.Plain -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 90.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    words.lines.forEach { Txt(it, Type.Title.copy(fontSize = 21.sp, lineHeight = 31.sp), Modifier.widthIn(max = 640.dp), color = Ink.White.copy(alpha = 0.86f), align = TextAlign.Center) }
                }
                Lyrics.Instrumental -> if (app.settings.prefs.collectAsState().value.lyricsStyle == 1) {
                    // A song without words is drawn too, in Line: one composition across it.
                    val engine = app.player.engine
                    val script = remember(track.durationMs) { LineScript.instrumental(track.durationMs) }
                    ContinuousLine({ engine.sound.value.positionMs }, script, track.id.toString(), playing, "Instrumental. Esta canción no tiene letra.")
                } else Quiet("Instrumental", "Sin letra: solo escucha.")
            }
            LyricsResult.Offline -> Quiet("Sin conexión", "Las letras necesitan conexión la primera vez.")
            is LyricsResult.RateLimited -> Quiet("Demasiadas consultas", "Las bibliotecas pidieron una pausa; inténtalo en un momento.")
            else -> Quiet("Esta no tiene letra", "Ninguna de las bibliotecas de letras tiene esta canción.")
        }
        // A small key at the sky's corner: the words alone, with everything else put away; and back.
        // Only where there are words to be alone with.
        val words = (result as? LyricsResult.Found)?.lyrics
        if (alone) Pill("Salir", { nav.lyricsOnly = false }, Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 22.dp).graphicsLayer { alpha = 0.55f }, icon = Glyph.Close)
        else if (words is Lyrics.Synced || words is Lyrics.Plain) Pill("Solo letra", { nav.lyricsOnly = true }, Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 22.dp), icon = Glyph.Lyrics)
    }
}

/**
 * The words alone: the rooms at the side, the cover and the player are put away, and the sky has the
 * whole window. The key at its corner, or Escape, brings everything back.
 */
@Composable
fun LyricsOnly() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val playback by app.player.playback.collectAsState()
    val sound by app.player.engine.sound.collectAsState()
    val track = playback.current
    // The sky is what the drawer's glass frosts: recorded here, apart from the window beneath.
    val sky = remember { Backdrop() }
    Box(Modifier.fillMaxSize().background(Ink.Black)) {
        Box(Modifier.fillMaxSize().background(Ink.Black).backdropSource(sky)) {
            if (track == null) androidx.compose.runtime.LaunchedEffect(Unit) { nav.lyricsOnly = false }
            else LyricsSky(track, sound.playing && !sound.loading, alone = true)
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalBackdrop provides sky) { EdgeDrawer() }
    }
}

/**
 * The drawer at the window's right edge while the words are alone: the pointer at that edge brings it
 * out, and leaving it puts it away. A pane of glass over the sky holding the queue and a search, so
 * that the next song can be chosen without leaving the words.
 */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.EdgeDrawer() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val playback by app.player.playback.collectAsState()
    val edge = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pane = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val atEdge by edge.collectIsHoveredAsState()
    val onPane by pane.collectIsHoveredAsState()
    var out by remember { mutableStateOf(nav.drawerPinned) }
    var searching by remember { mutableStateOf(nav.drawerPinned && nav.query.isNotBlank()) }
    var typed by remember { mutableStateOf(nav.query) }
    var found by remember { mutableStateOf<List<Track>?>(null) }
    // It leaves a moment after the pointer does, so brushing its edge doesn't make it flicker.
    androidx.compose.runtime.LaunchedEffect(atEdge, onPane) {
        if (atEdge || onPane || nav.drawerPinned) out = true else { kotlinx.coroutines.delay(420); out = false }
    }
    androidx.compose.runtime.LaunchedEffect(typed, searching) {
        val asked = typed.trim()
        if (!searching || asked.isEmpty()) { found = null; return@LaunchedEffect }
        kotlinx.coroutines.delay(380)
        found = (app.source.search(asked) as? app.aether.core.model.Outcome.Ok)?.value?.items?.filterIsInstance<Track>().orEmpty()
    }
    val shown by androidx.compose.animation.core.animateFloatAsState(if (out) 1f else 0f, Motion.fluid(0.45f, 0.9f, 0.002f))
    // Where the pointer has to come: a strip down the right edge, and a faint mark that something is there.
    Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(26.dp).hoverable(edge), contentAlignment = Alignment.Center) {
        Box(Modifier.width(3.dp).height(46.dp).graphicsLayer { alpha = 0.3f * (1f - shown) }.background(Ink.White, androidx.compose.foundation.shape.CircleShape))
    }
    if (shown > 0.002f) Column(
        Modifier.align(Alignment.CenterEnd).padding(top = 76.dp, bottom = 22.dp, end = 16.dp).width(420.dp).fillMaxHeight()
            .graphicsLayer { alpha = shown; translationX = (1f - shown) * 60.dp.toPx() }
            .hoverable(pane)
            .glass(androidx.compose.foundation.shape.RoundedCornerShape(30.dp), tint = androidx.compose.ui.graphics.Color(0x73000000))
            .padding(horizontal = 14.dp, vertical = 18.dp),
    ) {
        Row(Modifier.padding(horizontal = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("A continuación", { searching = false }, lit = !searching)
            Pill("Buscar", { searching = true }, lit = searching, icon = Glyph.Search)
        }
        Spacer(Modifier.height(14.dp))
        if (searching) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
                if (typed.isEmpty()) Txt("Canciones, artistas, álbumes", Type.TitleSmall, color = Ink.Dim, maxLines = 1)
                androidx.compose.foundation.text.BasicTextField(typed, { typed = it.replace("\n", "") }, singleLine = true, textStyle = Type.Title.copy(color = Ink.White), cursorBrush = androidx.compose.ui.graphics.SolidColor(Ink.White), modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(1.dp).background(Ink.Edge))
            Spacer(Modifier.height(8.dp))
            val songs = found
            when {
                typed.isBlank() -> Txt("Escribe para buscar. Una canción suena al pulsarla; sus tres puntos la añaden a la cola.", Type.Aside, Modifier.padding(10.dp), color = Ink.Grey)
                songs == null -> Waiting(Modifier.height(120.dp))
                songs.isEmpty() -> Txt("Nada con ese nombre.", Type.Aside, Modifier.padding(10.dp), color = Ink.Grey)
                else -> LazyColumn(Modifier.fillMaxSize()) { itemsIndexed(songs) { _, t -> TrackRow(t, playing = t.id == playback.current?.id, onClick = { app.player.play(listOf(t)) }) } }
            }
        } else {
            if (playback.queue.size <= 1) Txt("No hay más canciones en la cola. Búscalas aquí al lado.", Type.Aside, Modifier.padding(10.dp), color = Ink.Grey)
            LazyColumn(Modifier.fillMaxSize()) { itemsIndexed(playback.queue) { i, t -> TrackRow(t, playing = i == playback.index, onClick = { app.player.jumpTo(i) }) } }
        }
    }
}

@Composable
private fun Quiet(title: String, body: String) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Txt(title, Type.Display, align = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Txt(body, Type.Body, color = Ink.Grey, align = TextAlign.Center)
    }
}
