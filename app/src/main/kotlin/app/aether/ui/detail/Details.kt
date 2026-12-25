@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.detail

import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import app.aether.ui.common.rememberPageListState
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.DragSheet
import app.aether.core.designsystem.component.GlassButton
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.GlassPanel
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.rememberDragState
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.IconAction
import app.aether.core.designsystem.component.Loading
import app.aether.core.designsystem.component.Notice
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.songCount
import app.aether.core.model.AlbumPage
import app.aether.core.model.Charts
import app.aether.core.model.Destination
import app.aether.core.model.Feed
import app.aether.core.model.FeedSection
import app.aether.core.model.MediaId
import app.aether.core.model.Outcome
import app.aether.core.model.PageToken
import app.aether.core.model.PlaylistPage
import app.aether.core.model.SectionStyle
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import app.aether.ui.Route
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.common.SectionBlock
import app.aether.ui.common.TrackList
import app.aether.ui.common.rememberLoad
import kotlinx.coroutines.launch
import app.aether.ui.common.Colophon
import app.aether.ui.common.pageLoading
import app.aether.core.designsystem.component.FolderFile
import app.aether.core.designsystem.theme.separate
import app.aether.ui.common.sections
import app.aether.ui.pageLanded

/** The space a page leaves at its top for the shell's floating back key and the blurred status bar. */
@Composable
fun BackLine() {
    Spacer(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility).height(64.dp))
}

@Composable
fun AlbumScreen(id: MediaId) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    val source = container.sources.of(id) ?: return
    val (load, retry) = rememberLoad("album:$id") { source.album(id) }
    val saved by container.library.isSaved(id).collectAsStateWithLifecycle(false)
    TintedPage((load as? Load.Ready<AlbumPage>)?.value?.album?.artwork) {
    LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState(), contentPadding = PaddingValues(bottom = 0.dp)) {
        when (load) {
            Load.Loading -> { item { BackLine() }; pageLoading() }
            is Load.Failed -> { item { BackLine() }; item { Notice(load.title, load.body, action = "Reintentar", onAction = retry) } }
            is Load.Ready<AlbumPage> -> {
                val page = load.value
                item(key = "hero") {
                    AlbumHero(page, onArtist = page.album.artists.firstOrNull()?.id?.let { a -> { actions.nav.open(Route.Artist(a)) } })
                }
                item(key = "actions") {
                    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        SleeveActions(page.tracks, saved = saved, onSave = { scope.launch { container.library.save(page.album, !saved) } }, follows = app.aether.KeepSync.album(id))
                        app.aether.ui.library.AutomixHere(page.tracks, page.album.title)
                    }
                }
                item { TrackList(page.tracks, numbered = true, artists = false) }
                page.description?.let { d -> item { Description(d) } }
                item(key = "colophon") { Colophon() }
            }
        }
    }
    }
}

/**
 * A playlist, as a record's sleeve: the folder that was touched flies up and stays open at the head;
 * the tracklist under it; the label's credit at the foot. Long playlists keep loading as the list
 * nears its end.
 */
@Composable
fun PlaylistScreen(id: MediaId) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    val source = container.sources.of(id) ?: return
    val (load, retry) = rememberLoad("playlist:$id") { source.playlist(id) }
    val saved by container.library.isSaved(id).collectAsStateWithLifecycle(false)
    val playback by container.playback.state.collectAsStateWithLifecycle()
    val more = remember(id) { mutableStateListOf<Track>() }
    var next by remember(id) { mutableStateOf<PageToken?>(null) }
    var started by remember(id) { mutableStateOf(false) }
    val page = (load as? Load.Ready<PlaylistPage>)?.value
    LaunchedEffect(page) { if (page != null && !started) { started = true; next = page.next } }
    val orders by container.settings.songOrders.collectAsStateWithLifecycle()
    val order = SongOrder.of(orders["yt:${id.value}"]).takeIf { it != SongOrder.Added } ?: SongOrder.Own
    // Sorted, the whole playlist is fetched first, so songs never jump about as pages arrive.
    LaunchedEffect(order, next) {
        val token = next ?: return@LaunchedEffect
        if (order == SongOrder.Own || more.size > 5_000) return@LaunchedEffect
        val r = source.tracksMore(token)
        if (r is Outcome.Ok) { more += r.value.items; next = r.value.next } else next = null
    }
    // What it holds, remembered on the phone as it loads, so its kept songs can be found offline.
    LaunchedEffect(page, more.size) { page?.let { container.snapshots.seen(it.playlist, it.tracks + more) } }
    // Songs kept from this page put it in the Library: the ones newly kept while it's open, not ones
    // kept long ago from somewhere else.
    val entries by container.downloads.entries.collectAsStateWithLifecycle()
    val keptBefore = remember(id) { entries.keys.toSet() }
    LaunchedEffect(entries, page, more.size) {
        val ids = page?.let { (it.tracks + more).map { t -> t.id }.toSet() } ?: return@LaunchedEffect
        if (entries.keys.any { it in ids && it !in keptBefore }) container.snapshots.keptFrom(id)
    }
    val snapshots by container.snapshots.all.collectAsStateWithLifecycle()
    // The folder that was touched stands open at once; the list follows once it has landed.
    val preview = actions.preview?.takeIf { it.key == "folder:$id" }
    val landed = pageLanded()
    TintedPage(preview?.artwork ?: page?.playlist?.artwork) {
    LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState(), contentPadding = PaddingValues(bottom = 0.dp)) {
        item { BackLine() }
        when (load) {
            Load.Loading -> {
                if (preview != null) item(key = "head") {
                    SleeveHead(preview.title, preview.detail, preview.artwork, preview.files) { SleeveActions(emptyList(), saved = null, onSave = null) }
                }
                if (landed) pageLoading()
            }
            is Load.Failed -> {
                // Offline, a playlist with songs kept from it opens on those songs.
                val snapshot = snapshots[id]
                val kept = snapshot?.tracks?.filter { entries[it.id]?.status == app.aether.player.Downloads.Status.Kept }.orEmpty()
                if (snapshot == null || kept.isEmpty()) {
                    item { Notice(load.title, load.body, action = "Reintentar", onAction = retry) }
                } else {
                    item(key = "head") {
                        SleeveHead(snapshot.playlist.title, "${kept.size} de ${snapshot.tracks.size} en este teléfono", snapshot.playlist.artwork, kept.take(8).map { FolderFile(it.title, it.artwork) }) {
                            SleeveActions(kept, saved = null, onSave = null)
                        }
                    }
                    if (landed) {
                        sleeveTracks(kept, playing = playback.current?.id, isPlaying = playback.isPlaying, keyPrefix = "t") { i -> actions.play(kept, i) }
                        item(key = "colophon") { Colophon() }
                    }
                }
            }
            is Load.Ready -> {
                val p = load.value
                val all = (p.tracks + more).inOrder(order)
                val whole = order == SongOrder.Own || next == null
                item(key = "head") {
                    // The folder stays as it was when touched, its pictures already in memory: it never
                    // reloads into something else once its list arrives.
                    val files = preview?.files ?: remember(p.tracks.firstOrNull()?.id) { all.take(8).map { FolderFile(it.title, it.artwork) } }
                    SleeveHead(preview?.title ?: p.playlist.title, preview?.detail ?: p.playlist.author ?: songCount(all.size), preview?.artwork ?: p.playlist.artwork, files) {
                        SleeveActions(all, saved = saved, onSave = { scope.launch { container.library.save(p.playlist, !saved) } })
                        if (landed) app.aether.ui.library.AutomixHere(all, p.playlist.title)
                    }
                }
                if (!landed) return@LazyColumn
                if (p.tracks.size > 1) item(key = "order") {
                    SongOrderBar(order, { container.settings.setSongOrder("yt:${id.value}", it.key.takeIf { k -> k != "own" }) }, withAdded = false, Modifier.padding(horizontal = Space.edge).padding(top = 10.dp, bottom = 30.dp))
                }
                if (whole) sleeveTracks(all, playing = playback.current?.id, isPlaying = playback.isPlaying, keyPrefix = "t") { i -> actions.play(all, i) }
                if (!whole) item(key = "gathering") { app.aether.core.designsystem.component.SkeletonRows(6) }
                if (order == SongOrder.Own) next?.let { token ->
                    item(key = "more:${token.value.hashCode()}") {
                        LaunchedEffect(token) {
                            val r = source.tracksMore(token)
                            if (r is Outcome.Ok) { more += r.value.items; next = r.value.next } else next = null
                        }
                        app.aether.core.designsystem.component.SkeletonRows(3)
                    }
                }
                item(key = "label") { SleeveLabel(p.playlist.artwork, p.playlist.title, p.playlist.author, all) }
                p.description?.let { d -> item { Description(d) } }
                item(key = "colophon") { Colophon() }
            }
        }
    }
    }
}

@Composable
private fun Description(text: String) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.edge, vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Strapline("Acerca de")
        Spacer(Modifier.height(12.dp))
        GlassPanel(Modifier.quietClick { open = !open }) {
            Txt(text, Type.Aside, color = Ink.Grey, align = TextAlign.Center, maxLines = if (open) Int.MAX_VALUE else 5, modifier = Modifier.padding(vertical = 12.dp))
        }
    }
}

@Composable
fun ArtistScreen(id: MediaId) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    val source = container.sources.of(id) ?: return
    val (load, retry) = rememberLoad("artist:$id") { source.artist(id) }
    val followed by container.library.isSaved(id).collectAsStateWithLifecycle(false)
    val ready = (load as? Load.Ready<app.aether.core.model.ArtistPage>)?.value
    // This artist's songs you've played, each with how many times, most first: from the plays kept on the phone.
    val mine by androidx.compose.runtime.produceState(emptyList<Pair<Track, Int>>(), ready?.artist?.id) {
        val artist = ready?.artist ?: return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            container.library.history(5000).first().map { it.track }
                .filter { t -> t.artists.any { it.id == artist.id || it.name.equals(artist.name, ignoreCase = true) } }
                .groupBy { it.id }.map { (_, plays) -> plays.first() to plays.size }
                .sortedByDescending { it.second }.take(12)
        }
    }
    TintedPage(ready?.artist?.artwork) {
    LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState(), contentPadding = PaddingValues(bottom = 0.dp)) {
        when (load) {
            Load.Loading -> { item { BackLine() }; pageLoading() }
            is Load.Failed -> { item { BackLine() }; item { Notice(load.title, load.body, action = "Reintentar", onAction = retry) } }
            is Load.Ready -> {
                val a = load.value
                item(key = "hero") { ArtistHero(a) }
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        GlassCircle(Glyph.Shuffle, "Aleatorio", { actions.shuffle(a.topTracks) }, size = 52.dp)
                        Spacer(Modifier.width(14.dp))
                        GlassButton("Reproducir", onClick = {
                            val first = a.topTracks.firstOrNull() ?: return@GlassButton
                            actions.play(listOf(first))
                        })
                        Spacer(Modifier.width(14.dp))
                        GlassPill(if (followed) "Siguiendo" else "Seguir", icon = if (followed) Glyph.Check else Glyph.Plus, lit = followed,
                            onClick = { scope.launch { container.library.follow(a.artist, !followed) } })
                    }
                }
                item(key = "recent") { RecentRelease(a) }
                val topAt = a.sections.indexOfFirst { it.style == SectionStyle.LIST }
                // Two shelves can share a name ("Singles"): the place keeps the key unique.
                itemsIndexed(a.sections, key = { i, s -> "s:$i:${s.title}" }) { i, section ->
                    if (i == topAt) {
                        ArtistTopSongs(section.title, section.items.filterIsInstance<Track>(), mine)
                    } else if (section.style == SectionStyle.LIST) {
                        Column(Modifier.separate().padding(top = 48.dp)) {
                            app.aether.core.designsystem.component.SectionHeading(section.title)
                            Spacer(Modifier.height(16.dp))
                            TrackList(section.items.filterIsInstance<Track>(), playContext = a.topTracks, artists = false)
                        }
                    } else {
                        SectionBlock(section)
                    }
                }
                item(key = "about") { ArtistAbout(a) }
                item(key = "colophon") { Colophon() }
            }
        }
    }
    }
}

/** Any other page of sections: a mood, new releases, a shelf's "See all", a podcast. */
@Composable
fun BrowseScreen(destination: Destination, title: String?) {
    val container = LocalContainer.current
    val source = container.sources.of(destination.source) ?: return
    val (load, retry) = rememberLoad("browse:${destination.key}:${destination.params}") { source.browse(destination) }
    FeedPage(title, load, retry, whole = true)
}

@Composable
private fun FeedPage(title: String?, load: Load<Feed>, retry: () -> Unit, whole: Boolean = false, extra: (@Composable () -> Unit)? = null) {
    LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState(), contentPadding = PaddingValues(bottom = 0.dp)) {
        item { BackLine() }
        item {
            // The shelf that was opened names the page ("Singles & EPs"); the service's own title for
            // it, when it says something else (the artist's name), stands small above it.
            val own = (load as? Load.Ready)?.value?.title?.takeIf { it.isNotBlank() }
            val name = title?.takeIf { it.isNotBlank() } ?: own ?: ""
            val over = own?.takeIf { title != null && !title.contains(it, ignoreCase = true) && !it.contains(title, ignoreCase = true) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (over != null) {
                    Strapline(over)
                    Spacer(Modifier.height(10.dp))
                }
                Txt(name, Type.name(name), align = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
        if (extra != null) item { extra() }
        when (load) {
            Load.Loading -> pageLoading()
            is Load.Failed -> item { Notice(load.title, load.body, action = "Reintentar", onAction = retry) }
            is Load.Ready -> {
                // A page the service sends with nothing on it says so, rather than standing blank.
                if (load.value.sections.all { it.items.isEmpty() }) item { Notice("Aquí no hay nada", "YouTube Music envió esta página vacía. Inténtalo más tarde.", action = "Reintentar", onAction = retry) }
                sections(load.value.sections, topSpace = 48.dp, whole = whole)
                item(key = "colophon") { Colophon() }
            }
        }
    }
}

/** The charts, for any of the countries they're kept for. */
@Composable
fun ChartsScreen() {
    val container = LocalContainer.current
    val source = container.sources.primary
    val country by container.settings.chartsCountry.collectAsStateWithLifecycle()
    val picker = rememberDragState()
    val (load, retry) = rememberLoad("charts:${country ?: ""}") { source.charts(country) }
    val charts = (load as? Load.Ready<Charts>)?.value
    Box(Modifier.fillMaxSize()) {
        FeedPage(
            "Listas",
            when (load) {
                is Load.Ready -> Load.Ready(Feed(load.value.sections, title = "Listas"))
                is Load.Failed -> load
                Load.Loading -> Load.Loading
            },
            retry,
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Strapline("Semanales, diarias y tendencias")
                Spacer(Modifier.height(14.dp))
                GlassPill(charts?.country?.name ?: "Donde estás", trailingIcon = Glyph.Down, onClick = { if (charts != null) picker.show() })
            }
        }
        DragSheet(picker) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = Space.edge)) {
                item { Txt("País", Type.Display, modifier = Modifier.padding(vertical = 16.dp)) }
                items(charts?.countries.orEmpty(), key = { it.code }) { c ->
                    Txt(
                        c.name,
                        Type.Title.copy(fontStyle = if (c.code == charts?.country?.code) FontStyle.Italic else FontStyle.Normal),
                        color = if (c.code == charts?.country?.code) Ink.White else Ink.Grey,
                        modifier = Modifier.fillMaxWidth().quietClick { container.settings.setChartsCountry(c.code); picker.hide() }.padding(vertical = 11.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun MoodsScreen() {
    val container = LocalContainer.current
    val (load, retry) = rememberLoad("moods") { container.sources.primary.moods() }
    LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState(), contentPadding = PaddingValues(bottom = 0.dp)) {
        item { BackLine() }
        item { Txt("Estados de ánimo y géneros", Type.Monument, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) }
        when (load) {
            Load.Loading -> pageLoading()
            is Load.Failed -> item { Notice(load.title, load.body, action = "Reintentar", onAction = retry) }
            is Load.Ready -> {
                sections(load.value.map { group -> FeedSection(group.title, group.moods, style = SectionStyle.GRID) }, topSpace = 48.dp)
                item(key = "colophon") { Colophon() }
            }
        }
    }
}
