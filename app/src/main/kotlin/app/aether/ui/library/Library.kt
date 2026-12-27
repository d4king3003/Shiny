@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.library

import androidx.compose.foundation.background
import app.aether.core.designsystem.component.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import app.aether.ui.detail.inOrder
import app.aether.ui.detail.SongOrderBar
import app.aether.ui.detail.SongOrder
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.gestures.detectTapGestures
import app.aether.ui.common.ConfirmDialog
import app.aether.ui.common.PageAction
import app.aether.ui.common.PageMenu
import app.aether.ui.common.ExpandingSearch
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import app.aether.ui.common.rememberPageListState
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.AlbumCard
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.GlassSegments
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.glass.GlassWeight
import app.aether.core.designsystem.glass.liquidGlass
import app.aether.core.designsystem.theme.Corners
import app.aether.core.designsystem.theme.Space
import app.aether.ui.common.TrackList
import app.aether.core.designsystem.component.ArtistCard
import app.aether.core.designsystem.component.FolderCard
import app.aether.core.designsystem.component.FolderFile
import app.aether.core.designsystem.component.GlassButton
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.IconAction
import app.aether.core.designsystem.component.Notice
import app.aether.core.designsystem.component.TrackRow
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.songCount
import app.aether.core.model.Artwork
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import app.aether.ui.Route
import app.aether.ui.common.LocalContainer
import app.aether.ui.common.NameDialog
import app.aether.ui.detail.BackLine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import app.aether.R
import app.aether.ui.common.Colophon
import app.aether.ui.detail.SleeveActions
import app.aether.ui.detail.SleeveHead
import app.aether.ui.detail.SleeveLabel
import app.aether.ui.detail.sleeveTracks
import app.aether.ui.FolderLink
import app.aether.player.Downloads
import app.aether.ui.FolderPreview
import app.aether.ui.pageLanded

private enum class Shelf(val label: String) { Playlists("Playlists"), Kept("Descargas"), Phone("En este teléfono"), Songs("Canciones"), Albums("Álbumes"), Artists("Artistas"), History("Historial") }

/** The listener's own archive. */
@Composable
fun LibraryScreen() {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    var shelf by rememberSaveable { mutableStateOf(Shelf.Playlists) }
    var naming by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    val importState by container.imports.state.collectAsStateWithLifecycle()
    LaunchedEffect(importState) {
        when (val s = importState) {
            is app.aether.ImportState.Done -> {
                actions.keep.note(if (s.missing == 0) "Importada: ${songCount(s.found)}" else "Importada: ${s.found} de ${s.found + s.missing}. Faltan ${s.missing}")
                container.imports.seen()
            }
            is app.aether.ImportState.Failed -> { actions.keep.note(s.why); container.imports.seen() }
            else -> Unit
        }
    }
    val liked by container.library.liked.collectAsStateWithLifecycle(emptyList())
    val playlists by container.library.playlistsWithPreview().collectAsStateWithLifecycle(emptyList())
    val saved by container.library.savedPlaylists.collectAsStateWithLifecycle(emptyList())
    val albums by container.library.albums.collectAsStateWithLifecycle(emptyList())
    val artists by container.library.artists.collectAsStateWithLifecycle(emptyList())
    val history by container.library.history(200).collectAsStateWithLifecycle(emptyList())
    val kept by container.downloads.entries.collectAsStateWithLifecycle()
    val snapshots by container.snapshots.all.collectAsStateWithLifecycle()
    val online by container.online.now.collectAsStateWithLifecycle()
    // The catalogue's playlists in the Library: saved ones, and ones songs were kept from.
    val fromCatalogue = remember(saved, snapshots) {
        saved + snapshots.values.filter { it.keptFrom && saved.none { s -> s.id == it.playlist.id } }.map { it.playlist }
    }
    // The phone's own music: read only with the listener's permission.
    val music = rememberPhoneMusic()
    // Its albums whose files are all lossless, read from the files themselves: right after the liked songs.
    val phone: app.aether.core.model.PhoneLibrary = container.local
    val fineAlbums by androidx.compose.runtime.produceState(emptyList<Pair<OfflineAlbum, String>>(), music.songs) {
        value = phoneAlbums(music.songs).mapNotNull { album ->
            app.aether.core.model.albumQuality(album.tracks.map { phone.fileFormat(it) })
                ?.takeIf { "Lossless" in it }
                ?.let { album to it }
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState(), contentPadding = PaddingValues(bottom = 0.dp)) {
            item {
                // The room's name alone at the head (Settings is on Profile's page).
                Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility), horizontalAlignment = Alignment.CenterHorizontally) {
                    Spacer(Modifier.height(64.dp))
                    Txt("Biblioteca", Type.Monument)
                    Spacer(Modifier.height(26.dp))
                    GlassSegments(Shelf.entries.map { it.label }, shelf.ordinal, { shelf = Shelf.entries[it] }, Modifier.padding(horizontal = Space.edge))
                    Spacer(Modifier.height(18.dp))
                }
            }
            when (shelf) {
                Shelf.Playlists -> {
                    val cards = buildList<@Composable () -> Unit> {
                        add {
                            app.aether.core.designsystem.component.VinylCard(
                                title = "Tus me gustas",
                                detail = songCount(liked.size),
                                covers = liked.take(12).map { it.artwork },
                                onOpen = { actions.nav.open(Route.Liked) },
                            )
                        }
                        fineAlbums.forEach { (album, quality) ->
                            add {
                                app.aether.core.designsystem.component.VinylCard(
                                    title = album.title,
                                    detail = songCount(album.tracks.size),
                                    covers = listOf(album.artwork),
                                    onOpen = { actions.nav.open(Route.OfflineAlbum(album.key)) },
                                    quality = quality,
                                    onQualitySettings = { actions.nav.open(Route.Settings) },
                                )
                            }
                        }
                        playlists.forEach { p ->
                            add {
                                // The playlist's own picture, when it has one, is the sleeve: else four of its songs.
                                app.aether.core.designsystem.component.VinylCard(
                                    title = p.title,
                                    detail = songCount(p.count),
                                    covers = p.artworkUri?.let { listOf(Artwork.single(it)) } ?: p.preview.map { it.artwork },
                                    onOpen = { actions.nav.open(Route.LocalPlaylist(p.id)) },
                                )
                            }
                        }
                        fromCatalogue.forEach { p ->
                            add {
                                val songs = snapshots[p.id]?.tracks.orEmpty()
                                val here = songs.count { kept[it.id]?.status == Downloads.Status.Kept }
                                if (!online && here == 0) {
                                    // Nothing of it on the phone, and no connection to fetch it: grey, and closed.
                                    Box {
                                        app.aether.core.designsystem.component.VinylCard(p.title, "Necesita conexión", listOf(p.artwork), onOpen = {}, modifier = Modifier.graphicsLayer { alpha = 0.32f })
                                        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { actions.keep.note("Ninguna de sus canciones está en este teléfono") } })
                                    }
                                } else {
                                    val detail = if (!online) "$here de ${songs.size} descargadas" else p.author
                                    app.aether.core.designsystem.component.VinylCard(p.title, detail, listOf(p.artwork), onOpen = { actions.nav.open(Route.Playlist(p.id)) })
                                }
                            }
                        }
                        add { NewTile("Nueva playlist", Glyph.Plus, onClick = { naming = true }) }
                        add {
                            val working = importState as? app.aether.ImportState.Working
                            val label = when {
                                working == null -> "Importar playlist"
                                working.total > 0 -> "Buscando ${working.done} de ${working.total}"
                                working.done > 0 -> "Leyendo ${working.done}"
                                else -> "Importando…"
                            }
                            NewTile(label, Glyph.Download, onClick = { if (working == null) importing = true })
                        }
                    }
                    items(cards.chunked(2)) { pair ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = Space.edge, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            pair.forEach { it() }
                            if (pair.size == 1) Spacer(Modifier.width(168.dp))
                        }
                    }
                }
                Shelf.Songs -> {
                    if (liked.isEmpty()) item { Notice("Aún no hay canciones que te gusten", "Toca el corazón en Reproduciendo para guardar una canción aquí.") }
                    else {
                        item { LikedActions(liked) }
                        item { TrackList(liked, playContext = liked) }
                    }
                }
                Shelf.Kept -> {
                    val ready = kept.values.filter { it.status == Downloads.Status.Kept }.map { it.track }
                    val under = kept.values.filter { it.status == Downloads.Status.Keeping || it.status == Downloads.Status.Queued }
                    if (kept.isEmpty()) item { Notice("Aún no hay descargas", "Mantén pulsada una canción y elige Descargar en este teléfono, o descarga una playlist entera desde su página. Las canciones descargadas suenan sin conexión.") }
                    else {
                        if (under.isNotEmpty()) item {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                Strapline("Descargando ${under.size}  ·  ${(under.sumOf { it.progress.toDouble() } / under.size * 100).toInt()}%")
                            }
                        }
                        if (ready.isNotEmpty()) {
                            item { PlayRow(ready) }
                            item { TrackList(ready, playContext = ready) }
                        }
                    }
                }
                Shelf.Phone -> phoneShelf(music)
                Shelf.Albums -> {
                    if (albums.isEmpty()) item { Notice("Aún no hay álbumes", "Guarda un álbum con el corazón de su página.") }
                    else items(albums.chunked(2)) { pair ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = Space.edge, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            pair.forEach { AlbumCard(it, onClick = { actions.open(it) }, width = 160.dp) }
                            if (pair.size == 1) Spacer(Modifier.width(160.dp))
                        }
                    }
                }
                Shelf.Artists -> {
                    if (artists.isEmpty()) item { Notice("Aún no hay artistas", "Sigue a un artista desde su página.") }
                    else items(artists.chunked(2)) { pair ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = Space.edge, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            pair.forEach { ArtistCard(it, onClick = { actions.open(it) }, width = 140.dp) }
                            if (pair.size == 1) Spacer(Modifier.width(140.dp))
                        }
                    }
                }
                Shelf.History -> {
                    if (history.isEmpty()) item { Notice("Aún no has escuchado nada", "Aquí aparecen las canciones que escuchas más de medio minuto.") }
                    else {
                        val byDay = history.groupBy { Instant.ofEpochMilli(it.at).atZone(ZoneId.systemDefault()).toLocalDate() }
                        byDay.forEach { (day, plays) ->
                            item(key = "d:$day") { Strapline(dayLabel(day), Modifier.padding(start = Space.edge, top = 28.dp, bottom = 10.dp)) }
                            item(key = "p:$day") { TrackList(plays.map { it.track }, playContext = plays.map { it.track }) }
                        }
                    }
                }
            }
            item(key = "colophon") { Colophon() }
        }
        if (naming) NameDialog("Nueva playlist", "", onDone = { name -> naming = false; scope.launch { container.library.createPlaylist(name) } }, onDismiss = { naming = false })
        if (importing) NameDialog("Pega el enlace de Spotify o YouTube", "", onDone = { link -> importing = false; if (link.isNotBlank()) container.imports.start(link) }, onDismiss = { importing = false })
    }
}

private fun dayLabel(day: LocalDate): String {
    val today = LocalDate.now()
    return when (day) {
        today -> "Hoy"
        today.minusDays(1) -> "Ayer"
        else -> day.format(DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", java.util.Locale.forLanguageTag("es")))
    }
}

/** An empty folder outline: makes a new playlist, or brings one in from a link. */
@Composable
private fun NewTile(label: String, glyph: Glyph, onClick: () -> Unit) {
    Column(Modifier.width(168.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(168.dp, 144.dp).liquidGlass(Corners.Large, GlassWeight.Control, backdrop = null).quietClick(onClick),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                app.aether.core.designsystem.component.Icon(glyph, size = 22.dp, color = Ink.Grey)
                Spacer(Modifier.height(10.dp))
                Txt(label, Type.Aside, color = Ink.Grey, align = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

@Composable
internal fun PlayRow(tracks: List<Track>) {
    val actions = LocalActions.current
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        GlassCircle(Glyph.Shuffle, "Aleatorio", { actions.shuffle(tracks) }, size = 52.dp)
        Spacer(Modifier.width(14.dp))
        GlassButton("Reproducir", onClick = { actions.play(tracks, 0) })
        Spacer(Modifier.width(14.dp))
        GlassCircle(Glyph.Plus, "Añadir a la cola", { actions.playback.addToQueue(tracks) }, size = 52.dp)
    }
}

@Composable
fun LikedScreen() {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val liked by container.library.liked.collectAsStateWithLifecycle(emptyList())
    val look = rememberLikedLook()
    // The key that chooses the head stands in the top corner, level with the way back, while this page is on top.
    val page = app.aether.ui.LocalPage.current
    androidx.compose.runtime.DisposableEffect(page, look) {
        app.aether.ui.PageKey.owner = page?.id
        app.aether.ui.PageKey.content = { LikedLookKey(look) }
        onDispose { if (app.aether.ui.PageKey.owner == page?.id) { app.aether.ui.PageKey.owner = null; app.aether.ui.PageKey.content = null } }
    }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // What the search finds: every word typed, somewhere in a song's name, its artists or its album.
    val found = remember(liked, query) {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) liked
        else liked.filter { t -> val hay = "${t.title} ${t.artistLine} ${t.album?.title.orEmpty()}".lowercase(); words.all { it in hay } }
    }
    val list = rememberPageListState()
    // Searching, the page rises so the field stands near the top, above the keyboard, with what it finds below it.
    val clear = with(androidx.compose.ui.platform.LocalDensity.current) { 120.dp.roundToPx() }
    LaunchedEffect(searching) { if (searching) list.animateScrollToItem(1, -clear) }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = if (searching) 600.dp else 0.dp)) {
        item(key = "liked:head") { LikedHead(liked, look.look) }
        if (liked.isEmpty()) item { Notice("Aún no hay canciones que te gusten", "Toca el corazón en Reproduciendo para guardar una canción aquí.") }
        else {
            item {
                LikedActions(liked, onSearch = { searching = true }) { keys ->
                    ExpandingSearch(
                        open = searching,
                        query = query,
                        onOpen = { searching = it; if (!it) query = "" },
                        onQuery = { query = it },
                        hint = "Buscar en tus canciones",
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) { keys() }
                }
            }
            if (searching && query.isNotBlank() && found.isEmpty()) item { Notice("Sin resultados", "Ninguna de tus canciones coincide con \u201c${query.trim()}\u201d.") }
            item { TrackList(found, playContext = found) }
            if (!searching) item(key = "liked:suggest") { LikedSuggestions(liked) }
        }
        item(key = "colophon") { Colophon() }
    }
}

@Composable
fun HistoryScreen() {
    LibraryScreen()
}

/**
 * A playlist the listener made, as a record's sleeve: the folder open at its head, the tracklist in
 * sides, the label at its foot. Edit turns the list into one you can reorder and take songs out of;
 * rename it, or let it go.
 */
@Composable
fun LocalPlaylistScreen(id: Long) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    val playlist by container.library.playlist(id).collectAsStateWithLifecycle(null)
    val entries by container.library.entries(id).collectAsStateWithLifecycle(emptyList())
    val playback by container.playback.state.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val missingAll by container.imports.missing.collectAsStateWithLifecycle()
    val missing = missingAll[id].orEmpty()
    // Each song's tempo and key, measured one by one in the background (kept songs, or on Wi-Fi), once each.
    val measured by container.analysis.known.collectAsStateWithLifecycle()
    var picking by remember { mutableStateOf<VersionPick?>(null) }
    val p = playlist
    val context = androidx.compose.ui.platform.LocalContext.current
    // Who the playlist is named for, if anybody: only looked for when it has no photo of its own.
    val artistHead = rememberPlaylistArtist(p?.title, entries.map { it.track }, wanted = p != null && p.artworkUri == null)
    // With no photo of its own, its head is a mosaic of its covers or the artist who comes up most, as chosen.
    val look = rememberLikedLook("look:$id")
    val shownLook = look.look
    val heroic = p != null && (p.artworkUri != null || entries.isNotEmpty())
    val photoPicker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) scope.launch {
            val kept = savePlaylistPhoto(context, id, picked)
            if (kept != null) container.library.setPlaylistArtwork(id, kept) else actions.keep.note("No se pudo leer esa foto")
        }
    }
    val orders by container.settings.songOrders.collectAsStateWithLifecycle()
    val order = SongOrder.of(orders["local:$id"])
    val own = entries.map { it.track }
    LaunchedEffect(own) { if (own.isNotEmpty()) container.analysis.want(own) }
    // Its transitions (Mixear on or off), and Automix's progress on it.
    val mixes by container.transitions.all.collectAsStateWithLifecycle()
    val mix = mixes[id] ?: app.aether.Transitions.Mix()
    val automixing = container.autoMix.progress.collectAsStateWithLifecycle().value[id]
    val suggestions by container.mixSuggestions.states.collectAsStateWithLifecycle()
    // The pair whose transition is being shaped (its first song's place in the list shown), if one is.
    var shaping by remember(id) { mutableStateOf<Int?>(null) }
    // As the listener chose them to stand; Added is when each came, newest first.
    val tracks = remember(entries, order) { own.inOrder(order) { i -> entries[i].entryId } }
    // What the search finds: every word typed, somewhere in a song's name, its artists or its album.
    val found = remember(tracks, query) {
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) tracks
        else tracks.filter { t -> val hay = "${t.title} ${t.artistLine} ${t.album?.title.orEmpty()}".lowercase(); words.all { it in hay } }
    }
    // The transition between a song and the next, shaped on the whole screen.
    shaping?.let { i ->
        val a = found.getOrNull(i)
        val b = found.getOrNull(i + 1)
        if (a == null || b == null) shaping = null
        else TransitionEditor(id, a, b, onPreview = { t ->
            container.playback.play(found, i, positionMs = (t.outStartMs - 6_000).coerceAtLeast(0))
        }, onClose = { shaping = null })
    }
    // The folder that was touched stands open at once; the list follows once it has landed.
    val preview = actions.preview?.takeIf { it.key == "folder:local:$id" }
    val landed = pageLanded()
    Box(Modifier.fillMaxSize()) {
        // Searching, the page rises so the field stands near the top and what it finds has the room below,
        // with a screen's room at the foot to rise into however little is found.
        val list = rememberPageListState()
        val rise = with(androidx.compose.ui.platform.LocalDensity.current) { 330.dp.toPx() }
        // And comes back down as the search closes, the page as it was.
        var risen by remember { mutableStateOf(false) }
        LaunchedEffect(searching) {
            val spring = app.aether.core.designsystem.theme.Motion.fluid(0.5f, 1f, 0.5f)
            if (searching) {
                risen = true
                list.animateScrollBy(rise, spring)
            } else if (risen) {
                risen = false
                list.animateScrollBy(-(list.firstVisibleItemIndex * 2000f + list.firstVisibleItemScrollOffset), spring)
            }
        }
        app.aether.ui.detail.TintedPage(artistHead?.artist?.artwork ?: entries.firstOrNull()?.track?.artwork) {
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = if (searching) 900.dp else 0.dp)) {
            // A picture at the head stands right up to the top, as an artist's does.
            if (!heroic) item { BackLine() }
            if (p == null) {
                if (preview != null) item(key = "head") { SleeveHead(preview.title, preview.detail, preview.artwork, preview.files) {} }
                else item { Notice("Esta playlist ya no existe", "Puede que se haya eliminado.") }
                return@LazyColumn
            }
            item(key = "head") {
                // As it was when touched: the folder never reloads into something else on its page.
                val files = preview?.files ?: tracks.take(8).map { FolderFile(it.title, it.artwork) }
                val headActions: @Composable () -> Unit = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (tracks.isNotEmpty()) {
                            // The search key opens into a field across the row; the keys come back when it closes.
                            ExpandingSearch(
                                open = searching,
                                query = query,
                                onOpen = { searching = it; if (!it) query = "" },
                                onQuery = { query = it },
                                hint = "Buscar en esta playlist",
                                modifier = Modifier.padding(horizontal = 24.dp),
                            ) {
                                PlayKeys(tracks, "Buscar en esta playlist") { searching = true }
                            }
                        }
                        if (editing) {
                            Spacer(Modifier.height(16.dp))
                            GlassPill("Listo", icon = Glyph.Check, onClick = { editing = false }, lit = true, small = true)
                        }
                        // Automix (every transition planned as a DJ would) and Mixear (its transitions on or off).
                        if (tracks.size > 1 && !searching && !editing) {
                            Spacer(Modifier.height(16.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                PhoneAutomixKey(automixing) {
                                    container.autoMix.mixAll(id, own) { made ->
                                        actions.keep.note(if (made == 0) "Ya estaba toda mezclada" else "Automix listo: $made transiciones")
                                    }
                                }
                                GlassPill("Mixear", icon = if (mix.mixing) Glyph.Check else null, onClick = { container.transitions.setMixing(id, !mix.mixing) }, lit = mix.mixing, small = true)
                            }
                            if (automixing != null) {
                                Spacer(Modifier.height(10.dp))
                                Txt("Automix: ${automixing.done} de ${automixing.total} · sin Wi-Fi solo las descargadas se miden", Type.Meta, color = Ink.Grey, align = TextAlign.Center)
                            }
                        }
                        p.description?.let {
                            Spacer(Modifier.height(16.dp))
                            Txt(it, Type.Aside, color = Ink.Grey, align = TextAlign.Center, modifier = Modifier.padding(horizontal = 28.dp))
                        }
                    }
                }
                // The listener's own photo first; then, for a playlist named for an artist, their picture
                // or film; otherwise the folder.
                val photo = p.artworkUri
                when {
                    photo != null -> HeroHead({ PhotoHero(photo, p.title, songCount(entries.size)) }, headActions)
                    tracks.isNotEmpty() -> HeroHead({ LikedHead(tracks, shownLook, p.title, artistHead) }, headActions)
                    else -> SleeveHead(p.title, songCount(entries.size), preview?.artwork ?: tracks.firstOrNull()?.artwork ?: Artwork.None, files) { headActions() }
                }
            }
            if (!landed) return@LazyColumn
            if (entries.size > 1 && !editing && !searching) item(key = "order") {
                SongOrderBar(order, { container.settings.setSongOrder("local:$id", it.key.takeIf { k -> k != "own" }) }, withAdded = true, Modifier.padding(horizontal = Space.edge).padding(top = 10.dp, bottom = 30.dp))
            }
            if (entries.isEmpty()) item { Notice("Aún no hay canciones", "Mantén pulsada una canción en cualquier lugar y elige Añadir a playlist.") }
            if (searching && query.isNotBlank() && found.isEmpty()) item { Notice("No disponible", "Ninguna canción de esta playlist coincide con \u201c${query.trim()}\u201d.") }
            if (!editing) {
                // In the playlist's own order, between each song and the next: its transition, and a key to hear it.
                val ownOrder = order.key == "own" && !searching
                sleeveTracks(
                    found, playing = playback.current?.id, isPlaying = playback.isPlaying, keyPrefix = "t", measures = measured,
                    between = if (!ownOrder || !mix.mixing) null else { i ->
                        val next = found.getOrNull(i + 1)
                        val t = next?.let { container.transitions.between(id, found[i], it) }
                        if (next != null) TransitionChipRow(t, onEdit = { shaping = i }) {
                            // From a little before it lets go: the transition is heard, and the playlist goes on from there.
                            container.playback.play(found, i, positionMs = ((t?.outStartMs ?: ((found[i].durationMs ?: 0L) - 12_000)) - 6_000).coerceAtLeast(0))
                        }
                    },
                ) { i -> actions.play(found, i) }
            } else itemsIndexed(entries, key = { _, e -> e.entryId }) { i, e ->
                var dy by remember { mutableFloatStateOf(0f) }
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp).graphicsLayer { translationY = dy }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { TrackRow(e.track, onClick = { actions.play(own, i) }, onLongClick = { actions.openMenu(e.track) }, trailing = {}) }
                    IconAction(Glyph.Search, "Cambiar versión de YouTube", { picking = VersionPick(app.aether.WantedSong(e.track.title, e.track.artistLine, e.track.durationMs), e.entryId, i) }, size = 15.dp)
                    IconAction(Glyph.Close, "Quitar", { scope.launch { container.library.remove(id, e.entryId) } }, size = 13.dp)
                    Box(
                        Modifier.size(40.dp).pointerInput(e.entryId) {
                            detectVerticalDragGestures(onDragEnd = { dy = 0f }) { change, amount ->
                                change.consume()
                                dy += amount
                                val step = 62.dp.toPx()
                                if (abs(dy) > step) {
                                    val to = (i + if (dy > 0) 1 else -1).coerceIn(0, entries.lastIndex)
                                    scope.launch { container.library.move(id, e.entryId, to) }
                                    dy = 0f
                                }
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) { Txt("≡", Type.Title, color = Ink.Dim) }
                }
            }
            if (missing.isNotEmpty() && !searching) {
                item(key = "missing:head") {
                    Column(Modifier.fillMaxWidth().padding(top = 36.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Strapline("No encontradas  ·  ${missing.size}")
                        Spacer(Modifier.height(6.dp))
                        Txt("Toca los tres puntos para elegir una versión.", Type.Aside, color = Ink.Dim, align = TextAlign.Center)
                    }
                }
                itemsIndexed(missing, key = { i, m -> "missing:$i:${m.title}:${m.artist}" }) { _, m ->
                    var open by remember(m) { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp)) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Txt(m.title, Type.TitleSmall, color = Ink.Grey, maxLines = 1)
                                if (m.artist.isNotBlank()) Txt(m.artist, Type.Aside, color = Ink.Dim, maxLines = 1)
                            }
                            IconAction(Glyph.More, "Opciones de ${m.title}", { open = !open })
                        }
                        if (open) Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GlassPill("Cambiar versión de YouTube", icon = Glyph.Search, small = true, lit = true, onClick = { open = false; picking = VersionPick(m, null, 0) })
                            GlassPill("Quitar", small = true, onClick = { container.imports.dismiss(id, m) })
                        }
                    }
                }
            }
            // «Mezclan bien»: songs of its kind that go with its own in key and tempo, found on asking.
            if (tracks.isNotEmpty() && !editing && !searching) {
                item(key = "suggest:head") { SuggestionsHead(id, tracks) }
                val suggested = suggestions[id]?.found.orEmpty()
                items(suggested, key = { "suggest:${it.track.id.value}" }) { s ->
                    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp)) {
                        TrackRow(s.track, onClick = { container.playback.play(listOf(s.track), 0) }, onLongClick = { actions.openMenu(s.track) }, trailing = {
                            GlassPill("Añadir", icon = Glyph.Plus, small = true, onClick = {
                                scope.launch {
                                    // Right after the song it goes with, so the two can mix.
                                    val at = tracks.indexOfFirst { it.id == s.with.id }
                                    container.library.add(id, listOf(s.track))
                                    val added = container.library.entries(id).first().lastOrNull()
                                    if (added != null && at >= 0) container.library.move(id, added.entryId, at + 1)
                                    container.mixSuggestions.taken(id, s.track)
                                    actions.keep.note("Añadida después de ${s.with.title}")
                                }
                            })
                        })
                        Txt(s.reason, Type.Meta, Modifier.padding(start = 64.dp, bottom = 8.dp), color = Ink.Dim, maxLines = 1)
                    }
                }
            }
            if (tracks.isNotEmpty()) item(key = "label") { SleeveLabel(tracks.first().artwork, p.title, "Creadas por ti", tracks) }
            item(key = "colophon") { Colophon() }
        }
        }
        if (p != null) PageMenu(
            entries = listOfNotNull(
                PageAction(Glyph.Edit, "Renombrar") { renaming = true },
                if (p.artworkUri == null && tracks.isNotEmpty()) PageAction(if (shownLook == LikedLook.Covers) Glyph.Check else Glyph.Library, "Mosaico de portadas") { look.choose(LikedLook.Covers) } else null,
                if (p.artworkUri == null && tracks.isNotEmpty()) PageAction(if (shownLook == LikedLook.Artist) Glyph.Check else Glyph.Profile, "Artista que más se repite") { look.choose(LikedLook.Artist) } else null,
                PageAction(Glyph.Plus, if (p.artworkUri == null) "Añadir foto personalizada" else "Cambiar foto") {
                    photoPicker.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                if (p.artworkUri != null) PageAction(Glyph.Close, "Quitar foto") {
                    scope.launch { container.library.setPlaylistArtwork(id, null) }
                    deletePlaylistPhoto(context, id)
                } else null,
                if (tracks.isNotEmpty()) PageAction(if (editing) Glyph.Check else Glyph.Queue, if (editing) "Terminar edición" else "Editar canciones") { editing = !editing; searching = false; query = "" } else null,
                // Automix's transitions taken away; the listener's own stay.
                if (mix.pairs.values.any { it.automatic }) PageAction(Glyph.Close, "Quitar Automix") {
                    val n = container.transitions.clearAutomatic(id)
                    actions.keep.note(if (n == 1) "Se quitó 1 transición de Automix" else "Se quitaron $n transiciones de Automix")
                } else null,
                PageAction(Glyph.Trash, "Eliminar") { deleting = true },
            ),
        )
        picking?.let { pick ->
            VersionDialog(
                pick.song,
                onChoose = { track ->
                    picking = null
                    scope.launch {
                        if (pick.entryId == null) container.imports.resolve(id, pick.song, track)
                        else container.imports.replace(id, pick.entryId, pick.index, track)
                    }
                },
                onDismiss = { picking = null },
            )
        }
        if (renaming && p != null) NameDialog("Renombrar", p.title, onDone = { name -> renaming = false; scope.launch { container.library.editPlaylist(id, name, p.description) } }, onDismiss = { renaming = false })
        if (deleting && p != null) ConfirmDialog(
            title = "¿Eliminar \u201c${p.title}\u201d?",
            body = "La playlist se elimina para siempre. Sus canciones siguen donde estén, y las descargadas en este teléfono se conservan.",
            confirm = "Eliminar",
            onConfirm = {
                deleting = false
                container.keepSync.stop(app.aether.KeepSync.local(id))
                container.imports.forget(id)
                deletePlaylistPhoto(context, id)
                scope.launch { container.library.deletePlaylist(id) }
                actions.nav.back()
            },
            onDismiss = { deleting = false },
        )
    }
}

/** A song whose version is being chosen: one that wasn't found ([entryId] null), or the entry it replaces. */
private class VersionPick(val song: app.aether.WantedSong, val entryId: Long?, val index: Int)


/** Automix's green: the one green in the app, on its key and its transitions (the listener asked for it). */
private val AutomixGreen = androidx.compose.ui.graphics.Color(0xFF5BF0A0)

/**
 * Between two songs of a playlist: its transition, named (Automix's with its green dot, or the listener's own), and a
 * small key that plays it from a little before it begins, the playlist going on after.
 */
@Composable
private fun TransitionChipRow(t: app.aether.mix.Transition?, onEdit: () -> Unit, onPlay: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = Space.edge + 60.dp, top = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .background(Ink.White.copy(alpha = 0.08f))
                .border(0.8.dp, Ink.White.copy(alpha = 0.25f), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) { Icon(Glyph.Play, size = 11.dp, color = Ink.White) }
        Spacer(Modifier.width(8.dp))
        // Its name, and the way into its editor (a pair without one: "Transición", to make one).
        val automatic = t?.automatic == true
        Row(
            Modifier.clip(androidx.compose.foundation.shape.CircleShape)
                .border(0.8.dp, when { automatic -> AutomixGreen.copy(alpha = 0.6f); t != null -> Ink.White.copy(alpha = 0.6f); else -> Ink.White.copy(alpha = 0.2f) }, androidx.compose.foundation.shape.CircleShape)
                .clickable(onClick = onEdit)
                .padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (automatic) { Box(Modifier.size(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(AutomixGreen)); Spacer(Modifier.width(6.dp)) }
            Txt(when { t == null -> "Transición"; automatic -> "Automix · ${t.style.label}"; else -> "Transición personalizada" }, Type.Label, color = if (t == null) Ink.Grey else Ink.White, upper = true, maxLines = 1)
        }
    }
}

/**
 * Automix for a list that isn't the listener's own (an album, a catalogue playlist): its songs are kept as a playlist of
 * theirs, "<title> · Automix", mixed, and played from the start. The same copy is used the next time.
 */
@Composable
fun AutomixHere(tracks: List<app.aether.core.model.Track>, title: String) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val all = container.autoMix.progress.collectAsStateWithLifecycle().value
    var mine by remember(tracks) { mutableStateOf<Long?>(null) }
    val playable = tracks.filter { it.available }
    if (playable.size < 2) return
    Spacer(Modifier.height(14.dp))
    PhoneAutomixKey(mine?.let { all[it] }) {
        if (mine?.let { all[it] } != null) return@PhoneAutomixKey
        scope.launch {
            val name = "$title · Automix"
            val id = container.library.createPlaylist(name, "Mezclada con Automix", tracks = playable)
            mine = id
            actions.keep.note("Mezclando «$title»…")
            container.autoMix.mixAll(id, playable) { made ->
                scope.launch {
                    actions.keep.note(if (made == 0) "Ya estaba mezclada. Está en tu Biblioteca como «$name»" else "Automix listo: $made transiciones. Está en tu Biblioteca como «$name»")
                    actions.play(playable, 0)
                }
            }
        }
    }
}

/**
 * The Automix key: a capsule of dark glass with liquid light inside, a green blob and a white one drifting round each
 * other on slow waves (faster while it's mixing).
 */
@Composable
private fun PhoneAutomixKey(progress: app.aether.PhoneAutoMix.Progress?, onClick: () -> Unit) {
    var t by remember { mutableFloatStateOf(0f) }
    val busy = progress != null
    LaunchedEffect(busy) {
        var last = androidx.compose.runtime.withFrameNanos { it }
        while (true) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            t += ((now - last) / 1e9f).coerceAtMost(0.05f) * (if (busy) 2.4f else 1f)
            last = now
        }
    }
    Box(Modifier.height(40.dp).clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            val r = size.height / 2
            drawRoundRect(androidx.compose.ui.graphics.Color(0xFF0B1410), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
            val green = androidx.compose.ui.geometry.Offset(size.width * (0.5f + 0.38f * kotlin.math.sin(t * 0.9f)), size.height * (0.5f + 0.35f * kotlin.math.cos(t * 1.3f)))
            val white = androidx.compose.ui.geometry.Offset(size.width * (0.5f + 0.38f * kotlin.math.sin(t * 0.7f + 2.4f)), size.height * (0.5f + 0.4f * kotlin.math.sin(t * 1.1f + 1f)))
            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(AutomixGreen.copy(alpha = if (busy) 0.85f else 0.65f), androidx.compose.ui.graphics.Color.Transparent), green, size.width * 0.42f), size.width * 0.42f, green)
            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Ink.White.copy(alpha = if (busy) 0.55f else 0.4f), androidx.compose.ui.graphics.Color.Transparent), white, size.width * 0.3f), size.width * 0.3f, white, blendMode = androidx.compose.ui.graphics.BlendMode.Plus)
            drawRoundRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Ink.White.copy(alpha = 0.28f), androidx.compose.ui.graphics.Color.Transparent), 0f, size.height * 0.5f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
            drawRoundRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Ink.White.copy(alpha = 0.55f), AutomixGreen.copy(alpha = 0.35f))), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
        }
        Txt(if (progress == null) "Automix" else "Mezclando ${progress.done} de ${progress.total}", Type.Label, color = Ink.White, upper = true, maxLines = 1, modifier = Modifier.padding(horizontal = 20.dp))
    }
}


/** «Mezclan bien»'s head: what it is, the key that looks (or stops looking), and how far it's got. */
@Composable
private fun SuggestionsHead(id: Long, tracks: List<app.aether.core.model.Track>) {
    val container = LocalContainer.current
    val state = container.mixSuggestions.states.collectAsStateWithLifecycle().value[id]
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = 40.dp, bottom = 10.dp)) {
        Txt("Mezclan bien", Type.Display)
        Spacer(Modifier.height(6.dp))
        Txt("Canciones de su mismo estilo en un tono y un tempo que van con las tuyas, medidas una por una (con Wi-Fi).", Type.Aside, color = Ink.Grey)
        Spacer(Modifier.height(14.dp))
        if (state?.searching == true) GlassPill("Parar", icon = Glyph.Close, small = true, onClick = { container.mixSuggestions.stop(id) })
        else GlassPill(if (state?.found.isNullOrEmpty()) "Buscar sugerencias" else "Buscar más", icon = Glyph.Search, small = true, lit = state == null, onClick = { container.mixSuggestions.search(id, tracks) })
        if (state?.searching == true) {
            Spacer(Modifier.height(10.dp))
            Txt(if (state.total == 0) "Buscando canciones de su estilo…" else "Escuchando ${state.listened} de ${state.total} · ${state.found.size} encontradas", Type.Label, color = Ink.Grey, upper = true)
        }
        state?.note?.let { Spacer(Modifier.height(10.dp)); Txt(it, Type.Meta, color = Ink.Grey) }
    }
}


/** A list's keys: search at the left (it opens into a field across the row), shuffle, play, and keep them all on the phone. */
@Composable
internal fun PlayKeys(tracks: List<Track>, searchLabel: String, onSearch: (() -> Unit)?) {
    val actions = LocalActions.current
    val container = LocalContainer.current
    val kept by container.downloads.entries.collectAsStateWithLifecycle()
    val allKept = tracks.isNotEmpty() && tracks.all { kept[it.id]?.status == Downloads.Status.Kept }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (onSearch != null) {
            GlassCircle(Glyph.Search, searchLabel, onSearch, size = 52.dp)
            Spacer(Modifier.width(14.dp))
        }
        GlassCircle(Glyph.Shuffle, "Aleatorio", { actions.shuffle(tracks) }, size = 52.dp)
        Spacer(Modifier.width(14.dp))
        GlassCircle(Glyph.Play, "Reproducir", { actions.play(tracks, 0) }, size = 64.dp, lit = true)
        Spacer(Modifier.width(14.dp))
        GlassCircle(
            if (allKept) Glyph.Check else Glyph.Download,
            if (allKept) "Todas descargadas en este teléfono" else "Descargar todas en este teléfono",
            {
                if (!allKept) {
                    val left = tracks.filter { kept[it.id]?.status != Downloads.Status.Kept }
                    container.downloads.keep(left)
                    actions.keep.note("Descargando ${left.size} canciones")
                } else actions.keep.note("Ya están todas en este teléfono")
            },
            size = 52.dp, lit = allKept,
        )
    }
}

/**
 * Liked songs' keys: shuffle, play, and keep them all on the phone (a check once they all are); below, a switch that
 * keeps every song liked from now on as well, on Wi-Fi, by itself.
 */
@Composable
private fun LikedActions(liked: List<Track>, onSearch: (() -> Unit)? = null, searchable: @Composable (keys: @Composable () -> Unit) -> Unit = { it() }) {
    val actions = LocalActions.current
    val container = LocalContainer.current
    val kept by container.downloads.entries.collectAsStateWithLifecycle()
    val following by container.settings.keptCollections.collectAsStateWithLifecycle()
    val auto = app.aether.KeepSync.Liked in following
    val allKept = liked.isNotEmpty() && liked.all { kept[it.id]?.status == Downloads.Status.Kept }
    val coming = liked.count { kept[it.id]?.status == Downloads.Status.Keeping || kept[it.id]?.status == Downloads.Status.Queued }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        searchable { PlayKeys(liked, "Buscar en tus canciones", onSearch) }
        if (coming > 0) { Spacer(Modifier.height(10.dp)); Strapline("Descargando $coming") }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Descargar automáticamente", Type.TitleSmall)
                Txt("Cada canción que te guste se descarga sola, con Wi-Fi.", Type.Meta, color = Ink.Grey)
            }
            Spacer(Modifier.width(12.dp))
            GlideSwitch(auto) { on ->
                if (on) {
                    // Those already liked come down too, then every new one.
                    container.downloads.keep(liked.filter { kept[it.id]?.status != Downloads.Status.Kept })
                    container.keepSync.follow(app.aether.KeepSync.Liked, liked)
                    actions.keep.note("Las canciones que te gusten se descargarán con Wi-Fi")
                } else {
                    container.keepSync.stop(app.aether.KeepSync.Liked)
                    actions.keep.note("Las nuevas ya no se descargarán solas")
                }
            }
        }
    }
}


/**
 * «Te pueden gustar»: songs of the same kind as the liked ones (from the catalogue's radios of a few of them), none
 * liked already, each with a heart to like it there. "Otras" asks again from other liked songs.
 */
@Composable
private fun LikedSuggestions(liked: List<Track>) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    var round by remember { mutableStateOf(0) }
    val likedIds = liked.map { it.id }.toSet()
    // Asked once per round, not each time a heart is given (the list just loses the one liked).
    val found by androidx.compose.runtime.produceState<List<Track>?>(null, round) {
        value = null
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val seeds = liked.shuffled().take(5)
            val out = LinkedHashMap<String, Track>()
            for (seed in seeds) {
                val radio = (container.youtube.upNext(seed) as? app.aether.core.model.Outcome.Ok)?.value?.tracks.orEmpty()
                radio.filter { it.available && it.id !in likedIds && it.id != seed.id }.take(4).forEach { out.putIfAbsent(it.id.value, it) }
            }
            out.values.shuffled().take(15)
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 40.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt("Te pueden gustar", Type.Display)
                Spacer(Modifier.height(4.dp))
                Txt("Del mismo estilo de las que te gustan.", Type.Aside, color = Ink.Grey)
            }
            GlassPill("Otras", small = true, onClick = { round++ })
        }
        Spacer(Modifier.height(12.dp))
        val shown = found?.filter { it.id !in likedIds }
        when {
            shown == null -> Txt("Buscando…", Type.Meta, Modifier.padding(horizontal = 24.dp), color = Ink.Dim)
            shown.isEmpty() -> Txt("No encontré más ahora. Prueba «Otras».", Type.Meta, Modifier.padding(horizontal = 24.dp), color = Ink.Dim)
            else -> shown.forEachIndexed { i, t ->
                Box(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp)) {
                    TrackRow(t, onClick = { actions.play(shown, i) }, onLongClick = { actions.openMenu(t) }, trailing = {
                        GlassCircle(Glyph.Heart, "Me gusta", {
                            scope.launch { container.library.setLiked(t, true) }
                            actions.keep.note("Añadida a tus me gustas")
                        }, size = 38.dp, iconSize = 15.dp)
                    })
                }
            }
        }
    }
}
