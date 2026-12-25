@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.shiny.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.onSizeChanged
import app.shiny.desktop.PlaylistSort
import app.shiny.desktop.Downloads
import app.shiny.desktop.playlistView
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.aether.WantedSong
import app.aether.core.model.Artwork
import app.aether.core.model.Track
import app.aether.core.model.songCount
import app.shiny.desktop.ImportState
import app.shiny.desktop.LocalPlaylist
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A song's menu: the song, and where it stands if it was opened from one of the listener's playlists. */
class TrackMenu(val track: Track, val playlistId: Long? = null, val index: Int = -1)

/** A question asked in a pane over the page: a name, a link. */
class Prompt(val title: String, val hint: String, val initial: String = "", val secret: Boolean = false, val onDone: (String) -> Unit)

/** A song whose version is being chosen: one an import couldn't find ([index] below 0), or the one it replaces. */
class VersionPick(val playlistId: Long, val song: WantedSong, val index: Int = -1)

enum class LibraryTab(val label: String) { Playlists("Playlists"), Songs("Canciones"), Kept("Descargadas"), History("Historial") }

// --- Biblioteca ---

@Composable
fun LibraryPage() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val shelf by app.library.shelf.collectAsState()
    val importing by app.importer.state.collectAsState()
    val keptEntries by app.downloads.entries.collectAsState()
    val playing = app.player.playback.collectAsState().value.current?.id?.value
    LaunchedEffect(importing) {
        when (val s = importing) {
            is ImportState.Done -> {
                nav.say(if (s.missing == 0) "Importada: ${songCount(s.found)}" else "Importada: ${s.found} de ${s.found + s.missing}. Faltan ${s.missing}")
                app.importer.seen()
                nav.open(Route.LocalPlaylist(s.playlistId))
            }
            is ImportState.Failed -> { nav.say(s.why); app.importer.seen() }
            else -> Unit
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        item {
            Column(Modifier.fillMaxWidth().padding(start = PageEdge, end = PageEdge, top = 30.dp)) {
                Txt("Biblioteca", Type.Monument)
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LibraryTab.entries.forEach { t -> Pill(t.label, { nav.libraryTab = t }, lit = nav.libraryTab == t) }
                }
            }
        }
        when (nav.libraryTab) {
            LibraryTab.Playlists -> item {
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = PageEdge).padding(top = 34.dp), horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(30.dp)) {
                    Tile("Canciones que te gustan", songCount(shelf.liked.size), shelf.liked.firstOrNull()?.artwork ?: Artwork.None) { nav.libraryTab = LibraryTab.Songs }
                    shelf.playlists.forEach { p ->
                        Tile(p.title, songCount(p.tracks.size) + if (p.missing.isNotEmpty()) "  ·  faltan ${p.missing.size}" else "", p.photoArtwork ?: p.tracks.firstOrNull()?.artwork ?: Artwork.None) { nav.open(Route.LocalPlaylist(p.id)) }
                    }
                    EmptyTile("Nueva playlist", Glyph.Plus) {
                        nav.prompt = Prompt("Nueva playlist", "Su nombre") { name -> if (name.isNotBlank()) nav.open(Route.LocalPlaylist(app.library.createPlaylist(name))) }
                    }
                    val working = importing as? ImportState.Working
                    EmptyTile(
                        when {
                            working == null -> "Importar playlist"
                            working.total > 0 -> "Buscando ${working.done} de ${working.total}"
                            working.done > 0 -> "Leyendo ${working.done}"
                            else -> "Importando…"
                        },
                        Glyph.Download,
                    ) { if (working == null) nav.prompt = Prompt("Importar playlist", "Pega el enlace de Spotify o YouTube") { link -> if (link.isNotBlank()) app.importer.start(link) } }
                }
            }
            LibraryTab.Songs -> {
                if (shelf.liked.isEmpty()) item { Notice("Aún no hay canciones que te gusten", "Pulsa el corazón de una canción para guardarla aquí.") }
                else {
                    item { PlayKeys(shelf.liked, Modifier.padding(start = PageEdge, top = 30.dp, bottom = 12.dp)) }
                    itemsIndexed(shelf.liked) { i, t -> TrackRow(t, t.id.value == playing, { app.player.play(shelf.liked, i) }, Modifier.padding(horizontal = PageEdge - 8.dp), showAlbum = true) }
                }
            }
            LibraryTab.Kept -> {
                // What plays with no connection: every song kept on this computer, the latest first.
                val kept = keptEntries.values.filter { it.status != Downloads.Status.Failed }.map { it.track }.reversed()
                if (kept.isEmpty()) item { Notice("Aún no hay canciones descargadas", "Abre los tres puntos de una canción y elige Descargar, o pulsa Descargar en una playlist o un álbum. Suenan sin conexión.") }
                else {
                    item {
                        Row(Modifier.padding(start = PageEdge, top = 30.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            PlayKeys(kept)
                            Spacer(Modifier.width(18.dp))
                            Txt(songCount(kept.size) + "  ·  en Música\\Shiny", Type.Body, color = Ink.Grey)
                        }
                    }
                    itemsIndexed(kept) { i, t -> TrackRow(t, t.id.value == playing, { app.player.play(kept, i) }, Modifier.padding(horizontal = PageEdge - 8.dp), showAlbum = true) }
                }
            }
            LibraryTab.History -> {
                if (shelf.history.isEmpty()) item { Notice("Aún no has escuchado nada", "Aquí aparece lo que vas escuchando.") }
                else shelf.history.groupBy { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() }.forEach { (day, plays) ->
                    item { Strapline(dayLabel(day), Modifier.padding(start = PageEdge, top = 34.dp, bottom = 10.dp)) }
                    val tracks = plays.map { it.track }
                    itemsIndexed(tracks) { i, t -> TrackRow(t, false, { app.player.play(tracks, i) }, Modifier.padding(horizontal = PageEdge - 8.dp), showAlbum = true) }
                }
            }
        }
    }
}

private fun dayLabel(day: LocalDate): String {
    val today = LocalDate.now()
    return when (day) {
        today -> "Hoy"
        today.minusDays(1) -> "Ayer"
        else -> day.format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", Locale.forLanguageTag("es")))
    }
}

@Composable
fun PlayKeys(tracks: List<Track>, modifier: Modifier = Modifier) {
    val player = LocalApp.current.player
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill("Reproducir", { player.play(tracks, 0) }, icon = Glyph.Play, lit = true)
        Pill("Aleatorio", { player.shuffle(tracks) }, icon = Glyph.Shuffle)
        Pill("Añadir a la cola", { player.addToQueue(tracks) }, icon = Glyph.Plus)
    }
}

/** One of the listener's own collections as a card: the cover of its first song, its name, how much it holds. */
@Composable
private fun Tile(title: String, detail: String, artwork: Artwork, onOpen: () -> Unit) {
    Column(Modifier.width(196.dp).pressable(onOpen)) {
        Picture(artwork, 480, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(12.dp))
        Txt(title, Type.TitleSmall, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Txt(detail, Type.Body, color = Ink.Grey, maxLines = 1)
    }
}

/** An empty outline: makes something new. */
@Composable
private fun EmptyTile(label: String, glyph: Glyph, onClick: () -> Unit) {
    Box(Modifier.width(196.dp).aspectRatio(1f).clip(CardShape).border(1.dp, Ink.Edge, CardShape).pressable(onClick), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(glyph, size = 22.dp, color = Ink.Grey)
            Spacer(Modifier.height(12.dp))
            Txt(label, Type.Aside, color = Ink.Grey, align = TextAlign.Center)
        }
    }
}

// --- One of the listener's playlists ---

/** A song being dragged to a new place: where it was in the list shown, where it would go, how far it has moved. */
private data class Drag(val from: Int? = null, val target: Int = 0, val dy: Float = 0f)

/** Six dots in two columns: where a song is taken to move it. */
@Composable
private fun Grip(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.size(width = 14.dp, height = 22.dp)) {
        val r = 1.6.dp.toPx()
        for (c in 0..1) for (row in 0..2) drawCircle(Ink.Dim, r, androidx.compose.ui.geometry.Offset(size.width * (0.3f + 0.4f * c), size.height * (0.25f + 0.25f * row)))
    }
}

/**
 * Songs that mix well with a playlist: found on asking (each candidate is measured, which means fetching it), shown as
 * they're found with their tempo and key, and why they go; "Añadir" puts one right after the song it goes with.
 */
@Composable
private fun MixSuggestionsSection(id: Long, p: LocalPlaylist) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val state = app.mixSuggestions.states.collectAsState().value[id]
    val playing = app.player.playback.collectAsState().value.current?.id?.value
    Column(Modifier.fillMaxWidth().padding(top = 44.dp)) {
        Row(Modifier.padding(horizontal = PageEdge), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Mezclan bien", Type.Display)
                Spacer(Modifier.height(6.dp))
                Txt("Canciones de su mismo estilo en un tono y un tempo que van con las tuyas, medidas una por una.", Type.Aside, color = Ink.Grey)
            }
            when {
                state?.searching == true -> Pill("Parar", { app.mixSuggestions.stop(id) }, icon = Glyph.Close)
                else -> Pill(if (state?.found.isNullOrEmpty()) "Buscar sugerencias" else "Buscar más", { app.mixSuggestions.search(id, p.tracks) }, icon = Glyph.Search, lit = state == null)
            }
        }
        if (state?.searching == true) {
            Spacer(Modifier.height(12.dp))
            Strapline(if (state.total == 0) "Buscando canciones de su estilo…" else "Escuchando ${state.listened} de ${state.total} · ${state.found.size} encontradas", Modifier.padding(horizontal = PageEdge), color = Ink.Grey)
        }
        state?.note?.let { Spacer(Modifier.height(12.dp)); Txt(it, Type.Body, Modifier.padding(horizontal = PageEdge), color = Ink.Grey) }
        Spacer(Modifier.height(14.dp))
        state?.found.orEmpty().forEach { s ->
            Row(Modifier.fillMaxWidth().padding(start = PageEdge - 8.dp, end = PageEdge - 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    TrackRow(s.track, s.track.id.value == playing, { app.player.play(listOf(s.track)) }, showAlbum = true, menu = TrackMenu(s.track), measured = s.measured, withMeasures = true)
                    Txt(s.reason, Type.Body, Modifier.padding(start = 68.dp, bottom = 6.dp), color = Ink.Dim, maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                Pill("Añadir", {
                    // Right after the song it goes with, so the two can mix.
                    val at = p.tracks.indexOfFirst { it.id == s.with.id }
                    app.library.add(id, listOf(s.track))
                    if (at >= 0 && at + 1 < p.tracks.size + 1) app.library.move(id, p.tracks.size, at + 1)
                    app.mixSuggestions.taken(id, s.track)
                    nav.say("Añadida después de ${s.with.title}")
                }, icon = Glyph.Plus)
            }
        }
    }
}

/** One entry of a folded menu: its words, its mark, what it does. */
class MenuEntry(val label: String, val glyph: Glyph, val action: () -> Unit)

/** A round key with three dots; pressed, a list drops down from it with [entries], and closes when one is chosen. */
@Composable
fun MoreMenu(entries: List<MenuEntry>) {
    var open by remember { mutableStateOf(false) }
    Box {
        RoundKey(Glyph.More, { open = !open }, size = 44.dp, mark = 18.dp, lit = open)
        if (open) androidx.compose.ui.window.Popup(
            alignment = Alignment.TopStart,
            offset = androidx.compose.ui.unit.IntOffset(0, with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.roundToPx() }),
            onDismissRequest = { open = false },
            properties = androidx.compose.ui.window.PopupProperties(focusable = true),
        ) {
            Column(
                Modifier.width(280.dp).clip(RoundedCornerShape(18.dp)).background(Ink.Coal).border(1.dp, LensRim, RoundedCornerShape(18.dp)).padding(vertical = 8.dp),
            ) {
                entries.forEach { e ->
                    Row(
                        Modifier.fillMaxWidth().pressable({ open = false; e.action() }, hover = 0.7f).padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(e.glyph, size = 15.dp, color = Ink.Grey)
                        Spacer(Modifier.width(14.dp))
                        Txt(e.label, Type.Label, color = Ink.White, upper = true)
                    }
                }
            }
        }
    }
}

/** The names of a playlist's columns, lined up over its songs. */
@Composable
private fun MeasureHeads() {
    Row(Modifier.fillMaxWidth().padding(start = PageEdge - 30.dp + 22.dp + 8.dp, end = PageEdge - 8.dp + 8.dp + 36.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Strapline("Título", Modifier.padding(start = 60.dp).weight(1f), color = Ink.Dim)
        Strapline("Álbum", Modifier.weight(0.6f).padding(horizontal = 16.dp), color = Ink.Dim)
        Box(Modifier.width(MeasureColumn), contentAlignment = Alignment.Center) { Strapline("BPM", color = Ink.Dim) }
        Box(Modifier.width(MeasureColumn), contentAlignment = Alignment.Center) { Strapline("Tono", color = Ink.Dim) }
        Box(Modifier.padding(start = 10.dp).width(48.dp + 24.dp), contentAlignment = Alignment.CenterEnd) { Strapline("Duración", color = Ink.Dim) }
    }
}

/** Above a playlist's songs: a search among them, and how they're ordered. */
@Composable
private fun PlaylistTools(query: String, onQuery: (String) -> Unit, sort: PlaylistSort, onSort: (PlaylistSort) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = PageEdge).padding(bottom = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.width(320.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.06f)).border(1.dp, Ink.Edge, CircleShape).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Glyph.Search, size = 15.dp, color = Ink.Grey)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Txt("Buscar en la playlist", Type.Body, color = Ink.Dim, maxLines = 1)
                androidx.compose.foundation.text.BasicTextField(query, onQuery, singleLine = true, textStyle = Type.Body.copy(color = Ink.White), cursorBrush = androidx.compose.ui.graphics.SolidColor(Ink.White), modifier = Modifier.fillMaxWidth())
            }
            if (query.isNotEmpty()) MarkKey(Glyph.Close, { onQuery("") }, size = 14.dp)
        }
        Spacer(Modifier.width(8.dp))
        PlaylistSort.entries.forEach { s -> Pill(s.label, { onSort(s) }, lit = sort == s) }
    }
}

/** For the snapshots: a playlist page opens with this transition's editor open. */
var ShapingAtFirst: Int? = null

@Composable
fun LocalPlaylistPage(id: Long) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val shelf by app.library.shelf.collectAsState()
    val playing = app.player.playback.collectAsState().value.current?.id?.value
    val p: LocalPlaylist? = shelf.playlist(id)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // The listener's own photo first; then, for a playlist named for an artist, their picture; otherwise its first cover.
    val photo = p?.photoArtwork
    val artist = rememberPlaylistArtist(p?.title.orEmpty(), p?.tracks.orEmpty(), wanted = p != null && photo == null)
    var query by remember(id) { mutableStateOf("") }
    // Each song's tempo and key, measured one by one in the background (each is measured once and kept).
    val measured by app.analysis.known.collectAsState()
    LaunchedEffect(p?.tracks) { p?.tracks?.let { app.analysis.want(it) } }
    var drag by remember(id) { mutableStateOf(Drag()) }
    var rowPx by remember { mutableStateOf(0f) }
    // The transition being shaped: from the song at this place in the playlist's own order to the next.
    var shaping by remember(id) { mutableStateOf(ShapingAtFirst) }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        if (p == null) {
            item { Notice("Esta playlist ya no existe", "Puede que se haya eliminado.") }
            return@LazyColumn
        }
        val keys: @Composable () -> Unit = {
            val mixingAll = app.autoMix.progress.collectAsState().value[id]
            if (mixingAll != null) {
                Strapline("Automix: ${mixingAll.done} de ${mixingAll.total} transiciones · las que editaste a mano se quedan como están", color = Ink.Grey)
                Spacer(Modifier.height(12.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (p.tracks.isNotEmpty()) {
                    Pill("Reproducir", { app.player.play(p.tracks, 0, from = id) }, icon = Glyph.Play, lit = true)
                    Pill("Aleatorio", { app.player.shuffle(p.tracks, from = id) }, icon = Glyph.Shuffle)
                    KeepAllPill(p.tracks, "“${p.title}”")
                }
                // Automix: every transition planned as a DJ would (the listener's own left as they are).
                if (p.tracks.size > 1) AutomixKey(mixingAll) {
                    app.autoMix.mixAll(id) { made ->
                        nav.say(if (made == 0) "Ya estaba toda mezclada" else "Automix listo: $made ${if (made == 1) "transición" else "transiciones"}")
                        app.player.transitionsChanged()
                    }
                }
                // Its transitions on or off.
                if (p.tracks.size > 1) Pill("Mixear", { app.library.setMixing(id, !p.mixing); app.player.transitionsChanged() }, icon = if (p.mixing) Glyph.Check else null, lit = p.mixing)
                // The rest, folded away: renaming, its photo, deleting it.
                val choose = {
                    pickImage()?.let { picked -> scope.launch { if (!app.library.setPhoto(id, picked)) nav.say("No se pudo leer esa foto") } }
                    Unit
                }
                MoreMenu(
                    buildList {
                        if (p.transitions.values.any { it.automatic }) add(MenuEntry("Quitar Automix", Glyph.Close) {
                            val n = app.library.clearAutomatic(id)
                            app.player.transitionsChanged()
                            nav.say("Quitadas $n transiciones de Automix · las tuyas siguen")
                        })
                        add(MenuEntry("Renombrar", Glyph.Edit) { nav.prompt = Prompt("Renombrar", "Su nombre", p.title) { app.library.rename(id, it) } })
                        if (p.photo == null) add(MenuEntry("Añadir foto personalizada", Glyph.Plus, choose))
                        else {
                            add(MenuEntry("Cambiar foto", Glyph.Edit, choose))
                            add(MenuEntry("Quitar foto", Glyph.Close) { scope.launch { app.library.setPhoto(id, null) } })
                        }
                        add(MenuEntry("Eliminar", Glyph.Trash) { nav.confirm = Confirm("¿Eliminar “${p.title}”?", "La playlist se elimina para siempre. Sus canciones siguen donde estén.", "Eliminar") { app.library.delete(id); nav.back() } })
                    },
                )
            }
        }
        val detail = listOf(p.note ?: "Creada por ti", songCount(p.tracks.size)).joinToString("  ·  ")
        if (photo != null || artist != null) {
            item { PlaylistBanner(photo ?: artist!!.artist.artwork, mono = photo == null, title = p.title, detail = detail) }
            item { Box(Modifier.padding(start = PageEdge, end = PageEdge, top = 22.dp)) { keys() } }
        } else item {
            Row(Modifier.fillMaxWidth().padding(start = PageEdge, end = PageEdge, top = 76.dp), verticalAlignment = Alignment.Bottom) {
                Picture(p.tracks.firstOrNull()?.artwork ?: Artwork.None, 720, Modifier.width(264.dp).aspectRatio(1f))
                Spacer(Modifier.width(36.dp))
                Column(Modifier.weight(1f)) {
                    Strapline(p.note ?: "Creada por ti")
                    Spacer(Modifier.height(12.dp))
                    Txt(p.title, Type.name(p.title, Type.Monument.copy(fontSize = Type.Monument.fontSize * 0.86f)), maxLines = 2)
                    Spacer(Modifier.height(8.dp))
                    Txt(songCount(p.tracks.size), Type.Body, color = Ink.Grey)
                    Spacer(Modifier.height(26.dp))
                    keys()
                }
            }
        }
        if (p.tracks.isEmpty() && p.missing.isEmpty()) item { Notice("Aún no hay canciones", "Abre los tres puntos de cualquier canción y elige Añadir a playlist.") }
        item { Spacer(Modifier.height(30.dp)) }
        // What's shown: the songs the search finds, in the order chosen; each keeps its place in the playlist's own order.
        val view = playlistView(p.tracks, p.sort, query)
        val shown = view.map { p.tracks[it] }
        val canMove = p.sort == PlaylistSort.Own && query.isBlank()
        if (p.tracks.size > 1) item { PlaylistTools(query, { query = it }, p.sort, { s -> app.library.setSort(id, s) }) }
        // The columns' names, over the songs: their tempo and key are measured as the page is looked at.
        if (p.tracks.isNotEmpty()) item { MeasureHeads() }
        if (view.isEmpty() && query.isNotBlank()) item { Notice("Ninguna canción con eso", "Prueba con otra palabra del título, del artista o del álbum.") }
        itemsIndexed(view, key = { _, i -> "${p.tracks[i].id.value}#$i" }) { k, i ->
            val t = p.tracks[i]
            // While a song is dragged it follows the pointer, and those it passes step aside to make its room.
            val dragged = drag.from == k
            val shift = when {
                drag.from == null || dragged || rowPx <= 0f -> 0f
                k > drag.from!! && k <= drag.target -> -rowPx
                k < drag.from!! && k >= drag.target -> rowPx
                else -> 0f
            }
            val stepAside by animateFloatAsState(shift, Motion.fluid(0.35f, 0.9f, 0.5f))
            Row(
                Modifier.fillMaxWidth().padding(start = PageEdge - 30.dp, end = PageEdge - 8.dp)
                    .onSizeChanged { if (k == 0) rowPx = it.height.toFloat() }
                    .zIndex(if (dragged) 1f else 0f)
                    .graphicsLayer { translationY = if (dragged) drag.dy else stepAside; shadowElevation = 0f }
                    .then(if (dragged) Modifier.clip(SmallShape).background(Ink.Charcoal) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(width = 22.dp, height = 40.dp), contentAlignment = Alignment.Center) {
                    if (canMove) Grip(Modifier.pointerHoverIcon(PointerIcon.Hand).pointerInput(id, p.tracks.size) {
                        detectDragGestures(
                            onDragStart = { drag = Drag(k, k, 0f) },
                            onDrag = { change, amount ->
                                change.consume()
                                val dy = drag.dy + amount.y
                                val to = (k + kotlin.math.round(dy / rowPx.coerceAtLeast(1f)).toInt()).coerceIn(0, p.tracks.lastIndex)
                                drag = drag.copy(dy = dy, target = to)
                            },
                            onDragEnd = { val d = drag; drag = Drag(); if (d.from != null && d.target != d.from) app.library.move(id, d.from, d.target) },
                            onDragCancel = { drag = Drag() },
                        )
                    })
                }
                Box(Modifier.weight(1f)) {
                    TrackRow(t, t.id.value == playing, { app.player.play(shown, k, from = id) }, showAlbum = true, menu = TrackMenu(t, id, i), measured = measured[t.id.value], withMeasures = true)
                }
            }
            // Between this song and the next, in the playlist's own order: the way into their transition.
            if (canMove && p.mixing && drag.from == null && i < p.tracks.lastIndex) {
                val next = p.tracks[i + 1]
                val own = p.transitions["${t.id.value}>${next.id.value}"]
                TransitionChip(
                    custom = own != null,
                    onClick = { shaping = i },
                    onPlay = own?.let { tr -> { app.player.playAcross(p.tracks, i, id, tr) } },
                    automatic = own?.automatic == true,
                    modifier = Modifier.padding(start = PageEdge + 38.dp, top = 2.dp, bottom = 6.dp),
                )
            }
        }
        if (p.tracks.isNotEmpty()) item { MixSuggestionsSection(id, p) }
        if (p.missing.isNotEmpty()) {
            item {
                Column(Modifier.padding(start = PageEdge, top = 40.dp, bottom = 10.dp)) {
                    Txt("No encontradas", Type.Display)
                    Spacer(Modifier.height(6.dp))
                    Txt("${p.missing.size} que el catálogo no reconoció por su nombre. Elige tú la versión.", Type.Aside, color = Ink.Grey)
                }
            }
            items(p.missing) { m ->
                Row(Modifier.fillMaxWidth().padding(horizontal = PageEdge).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Txt(m.title, Type.TitleSmall, color = Ink.Grey, maxLines = 1)
                        if (m.artist.isNotBlank()) Txt(m.artist, Type.Body, color = Ink.Dim, maxLines = 1)
                    }
                    Pill("Cambiar versión de YouTube", { nav.picking = VersionPick(id, m) }, icon = Glyph.Search)
                    Spacer(Modifier.width(10.dp))
                    Pill("Quitar", { app.library.dismiss(id, m) })
                }
            }
        }
    }
    // The editor, over the right of the page, while a transition is being shaped.
    val pl = p
    val at = shaping
    if (pl != null && at != null && at < pl.tracks.lastIndex) {
        TransitionEditor(id, pl.tracks[at], pl.tracks[at + 1], onClose = { shaping = null },
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 16.dp, bottom = PageFoot - 10.dp))
    }
    }
}

// --- Panes over the page ---

/** A pane of raised black over a dimmed page; a touch outside puts it away. */
@Composable
fun Modal(onDismiss: () -> Unit, width: Int = 520, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)).pointerInput(Unit) { detectTapGestures { onDismiss() } }, contentAlignment = Alignment.Center) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier.widthIn(max = width.dp).fillMaxWidth().padding(24.dp).glass(shape, tint = Color(0xB3080808)).pointerInput(Unit) { detectTapGestures { } }.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

class Confirm(val title: String, val body: String, val action: String, val onConfirm: () -> Unit)

@Composable
fun ConfirmPane(c: Confirm, onDismiss: () -> Unit) = Modal(onDismiss) {
    Txt(c.title, Type.Display, align = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    Txt(c.body, Type.Aside, color = Ink.Grey, align = TextAlign.Center)
    Spacer(Modifier.height(24.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Pill("Cancelar", onDismiss)
        Pill(c.action, { onDismiss(); c.onConfirm() }, lit = true)
    }
}

@Composable
fun PromptPane(prompt: Prompt, onDismiss: () -> Unit) = Modal(onDismiss) {
    var text by remember(prompt) { mutableStateOf(prompt.initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(prompt) { runCatching { focus.requestFocus() } }
    fun done() { onDismiss(); prompt.onDone(text.trim()) }
    Strapline(prompt.title)
    Spacer(Modifier.height(20.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (text.isEmpty()) Txt(prompt.hint, Type.Aside, color = Ink.Dim, align = TextAlign.Center)
        BasicTextField(
            value = text,
            onValueChange = { text = it.replace("\n", "") },
            singleLine = true,
            textStyle = Type.Title.copy(color = Ink.White, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Ink.White),
            keyboardActions = KeyboardActions(onDone = { done() }),
            // A key is shown as dots, never in the clear.
            visualTransformation = if (prompt.secret) androidx.compose.ui.text.input.PasswordVisualTransformation('•') else androidx.compose.ui.text.input.VisualTransformation.None,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
    Spacer(Modifier.height(10.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Edge))
    Spacer(Modifier.height(24.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Pill("Cancelar", onDismiss)
        Pill("Listo", { done() }, lit = true)
    }
}

@Composable
internal fun MenuLine(glyph: Glyph, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(SmallShape).pressable(onClick, hover = 0.62f).padding(horizontal = 10.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(glyph, size = 16.dp)
        Spacer(Modifier.width(16.dp))
        Txt(label, Type.TitleSmall, maxLines = 1)
    }
}

/** What can be done with a song. */
@Composable
fun TrackPane(menu: TrackMenu, onDismiss: () -> Unit) = Modal(onDismiss, width = 460) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val shelf by app.library.shelf.collectAsState()
    val track = menu.track
    val liked = shelf.isLiked(track)
    fun then(what: () -> Unit): () -> Unit = { onDismiss(); what() }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Picture(track.artwork, 160, Modifier.width(54.dp).aspectRatio(1f), SmallShape)
        Spacer(Modifier.width(14.dp))
        Column {
            Txt(track.title, Type.TitleSmall, maxLines = 1)
            Txt(track.artistLine, Type.Body, color = Ink.Grey, maxLines = 1)
        }
    }
    Spacer(Modifier.height(16.dp))
    Column(Modifier.fillMaxWidth().heightIn(max = 430.dp)) {
        MenuLine(if (liked) Glyph.HeartFilled else Glyph.Heart, if (liked) "Quitar de canciones que te gustan" else "Me gusta", then { app.library.setLiked(track, !liked) })
        MenuLine(Glyph.Next, "Reproducir a continuación", then { app.player.playNext(track) })
        MenuLine(Glyph.Queue, "Añadir a la cola", then { app.player.addToQueue(listOf(track)) })
        KeepMenuLine(track) { what -> then(what) }
        track.artists.firstOrNull()?.id?.let { a -> MenuLine(Glyph.Forward, "Ir a ${track.artists.first().name}", then { nav.nowPlaying = false; nav.open(Route.Artist(a)) }) }
        track.album?.id?.let { a -> MenuLine(Glyph.Forward, "Ir al álbum", then { nav.nowPlaying = false; nav.open(Route.Album(a)) }) }
        if (menu.playlistId != null) {
            MenuLine(Glyph.Search, "Cambiar versión de YouTube", then { nav.picking = VersionPick(menu.playlistId, WantedSong(track.title, track.artistLine, track.durationMs), menu.index) })
            val size = shelf.playlist(menu.playlistId)?.tracks?.size ?: 0
            if (menu.index > 0) MenuLine(Glyph.Back, "Mover al principio", then { app.library.move(menu.playlistId, menu.index, 0) })
            if (menu.index in 0 until size - 1) MenuLine(Glyph.Forward, "Mover al final", then { app.library.move(menu.playlistId, menu.index, size - 1) })
            MenuLine(Glyph.Close, "Quitar de esta playlist", then { app.library.removeAt(menu.playlistId, menu.index) })
        }
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(Ink.Hairline))
        Strapline("Añadir a playlist", Modifier.padding(start = 10.dp, top = 6.dp, bottom = 4.dp))
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(shelf.playlists) { p -> MenuLine(Glyph.Plus, p.title, then { app.library.add(p.id, listOf(track)); nav.say("Añadida a ${p.title}") }) }
            item { MenuLine(Glyph.Plus, "Nueva playlist", then { nav.prompt = Prompt("Nueva playlist", "Su nombre") { name -> if (name.isNotBlank()) { app.library.createPlaylist(name, tracks = listOf(track)); nav.say("Añadida a $name") } } }) }
        }
    }
}

/** Chooses which of the catalogue's songs stands for [VersionPick.song]: the key at the left plays one, to hear it first. */
@Composable
fun VersionPane(pick: VersionPick, onDismiss: () -> Unit) = Modal(onDismiss, width = 620) {
    val app = LocalApp.current
    var typed by remember(pick) { mutableStateOf(listOf(pick.song.title, pick.song.artist.substringBefore(',')).filter { it.isNotBlank() }.joinToString(" ")) }
    var asked by remember(pick) { mutableStateOf<String?>(null) }
    var versions by remember(pick) { mutableStateOf<List<Track>?>(null) }
    LaunchedEffect(pick, asked) {
        versions = null
        versions = runCatching { app.importer.versions(pick.song, asked) }.getOrDefault(emptyList())
    }
    // Asked again once the typing has paused.
    LaunchedEffect(typed) { delay(600); asked = typed.trim() }
    Strapline("Cambiar versión de YouTube")
    Spacer(Modifier.height(12.dp))
    Txt(pick.song.title, Type.Display, align = TextAlign.Center, maxLines = 2)
    if (pick.song.artist.isNotBlank()) Txt(pick.song.artist, Type.Aside, color = Ink.Grey, align = TextAlign.Center, maxLines = 1)
    Spacer(Modifier.height(16.dp))
    BasicTextField(typed, { typed = it.replace("\n", "") }, singleLine = true, textStyle = Type.Title.copy(color = Ink.White, textAlign = TextAlign.Center), cursorBrush = SolidColor(Ink.White), modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Edge))
    Spacer(Modifier.height(10.dp))
    Txt("Pulsa una canción para escucharla. Elegir la pone en la playlist.", Type.Aside, color = Ink.Dim, align = TextAlign.Center)
    Spacer(Modifier.height(8.dp))
    val found = versions
    when {
        found == null -> Waiting(Modifier.height(120.dp))
        found.isEmpty() -> Txt("Nada con ese nombre. Cambia las palabras de arriba.", Type.Aside, Modifier.padding(vertical = 28.dp), color = Ink.Grey, align = TextAlign.Center)
        else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 330.dp)) {
            items(found.take(12)) { t ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TrackRow(t, false, { app.player.play(listOf(t)) }, menu = null) }
                    Pill("Elegir", {
                        onDismiss()
                        if (pick.index < 0) app.library.resolve(pick.playlistId, pick.song, t) else app.library.replaceAt(pick.playlistId, pick.index, t)
                    })
                }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
    Pill("Cerrar", onDismiss)
}
