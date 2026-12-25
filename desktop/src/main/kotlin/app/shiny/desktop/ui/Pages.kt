package app.shiny.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.aether.core.model.Album
import app.aether.core.model.Artist
import app.aether.core.model.Destination
import app.aether.core.model.Feed
import app.aether.core.model.FeedFilter
import app.aether.core.model.FeedSection
import app.aether.core.model.Link
import app.aether.core.model.MediaEntity
import app.aether.core.model.MediaId
import app.aether.core.model.MediaKind
import app.aether.core.model.Outcome
import app.aether.core.model.PageToken
import app.aether.core.model.Playlist
import app.aether.core.model.SearchResults
import app.aether.core.model.Track
import app.aether.core.model.songCount
import app.shiny.desktop.words
import app.shiny.desktop.ForYou
import app.shiny.desktop.ForYouState
import app.shiny.desktop.Mix
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import kotlinx.coroutines.delay

/** A page that's on its way, has arrived, or couldn't. */
sealed interface Load<out T> {
    data object Waiting : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val why: String) : Load<Nothing>
}

/** Asks once for [key], and again when the second of the pair is called. */
@Composable
fun <T> rememberLoad(key: Any?, ask: suspend () -> Outcome<T>): Pair<Load<T>, () -> Unit> {
    var load by remember(key) { mutableStateOf<Load<T>>(Load.Waiting) }
    var attempt by remember(key) { mutableStateOf(0) }
    LaunchedEffect(key, attempt) {
        load = Load.Waiting
        load = when (val answer = runCatching { ask() }.getOrNull()) {
            is Outcome.Ok -> Load.Ready(answer.value)
            is Outcome.Err -> Load.Failed(words(answer.error))
            null -> Load.Failed("El servicio de música no respondió")
        }
    }
    return load to { attempt++ }
}

/** Opens whatever was pressed: a song plays, anything else has a page. */
@Composable
private fun opener(): (MediaEntity) -> Unit {
    val nav = LocalNav.current
    val player = LocalApp.current.player
    return { entity ->
        when (entity) {
            is Track -> player.play(listOf(entity))
            is Album -> nav.open(Route.Album(entity.id))
            is Artist -> nav.open(Route.Artist(entity.id))
            is Playlist -> nav.open(Route.Playlist(entity.id))
            is Link -> nav.open(Route.Browse(entity.destination, entity.title))
            else -> Unit
        }
    }
}

@Composable
private fun playingId(): String? = LocalApp.current.player.playback.collectAsState().value.current?.id?.value

/** A room's name at the head of its page, in the script. */
@Composable
private fun RoomName(name: String, aside: String? = null) {
    // A page opened from another stands clear of the back key at its top corner.
    Column(Modifier.fillMaxWidth().padding(start = PageEdge, end = PageEdge, top = if (LocalNav.current.canGoBack) 76.dp else 30.dp)) {
        Txt(name, Type.name(name))
        if (aside != null) {
            Spacer(Modifier.height(6.dp))
            Txt(aside, Type.Aside, color = Ink.Grey)
        }
    }
}

@Composable
private fun Sections(sections: List<FeedSection>) {
    val nav = LocalNav.current
    val player = LocalApp.current.player
    val open = opener()
    val playing = playingId()
    Column {
        sections.forEach { section ->
            SectionBlock(section, playing, open, { tracks, i -> player.play(tracks, i) }, section.more?.let { more -> { nav.open(Route.Browse(more, section.title)) } })
        }
    }
}

// --- Escuchar ---

@Composable
fun HomePage() {
    val app = LocalApp.current
    val source = app.source
    val shelf by app.library.shelf.collectAsState()
    // Made once Listen is opened, and again when the day or what the listener has heard has moved on.
    LaunchedEffect(shelf.history.size, shelf.liked.size) { app.forYou.ensure() }
    val mine by app.forYou.state.collectAsState()
    var filter by remember { mutableStateOf<FeedFilter?>(null) }
    val (load, retry) = rememberLoad("home:${filter?.title}") { filter?.let { source.filter(it) } ?: source.home() }
    // The filters are those of the whole page: choosing one doesn't take the others away.
    var filters by remember { mutableStateOf(emptyList<FeedFilter>()) }
    val more = remember(load) { mutableStateListOf<FeedSection>() }
    var next by remember(load) { mutableStateOf((load as? Load.Ready)?.value?.next) }
    LaunchedEffect(load) { (load as? Load.Ready)?.value?.filters?.takeIf { it.isNotEmpty() && filter == null }?.let { filters = it } }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = PageFoot)) {
        item { Masthead(list, "Escuchar", if (mine is ForYouState.Unknown) "Un santuario musical" else "Hecho con lo que escuchas") }
        item { DeskCard(Modifier.padding(horizontal = PageEdge).padding(top = 18.dp, bottom = 8.dp)) }
        when (val m = mine) {
            is ForYouState.Ready -> item { ForYouShelves(m.value) }
            ForYouState.Making -> item { Column(Modifier.padding(top = 30.dp)) { Waiting(); Txt("Preparando tus mezclas y recomendaciones…", Type.Aside, Modifier.fillMaxWidth(), color = Ink.Grey, align = androidx.compose.ui.text.style.TextAlign.Center) } }
            ForYouState.Unknown -> item { Notice("Aún no conozco tu gusto", "Escucha algunas canciones o marca tus favoritas: aquí aparecerán mezclas, canciones y artistas elegidos según lo que escuchas.") }
            ForYouState.Failed -> item { Notice("No se pudieron preparar tus recomendaciones", "El servicio de música no respondió.", "Reintentar") { app.forYou.ensure(force = true) } }
        }
        // The catalogue's own front page, for everyone, below what's the listener's own.
        if (mine !is ForYouState.Unknown) item {
            SectionHead("Explorar en YouTube Music", "Lo que suena ahora, para todos", Modifier.padding(horizontal = PageEdge).padding(top = 64.dp))
        }
        if (filters.isNotEmpty()) item {
            LazyRow(Modifier.padding(top = if (mine is ForYouState.Unknown) 26.dp else 0.dp), contentPadding = PaddingValues(horizontal = PageEdge), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filters) { f -> Pill(f.title, { filter = if (filter == f) null else f }, lit = filter == f) }
            }
        }
        when (load) {
            Load.Waiting -> item { Waiting() }
            is Load.Failed -> item { Notice(load.why, "Vuelve a intentarlo en un momento.", "Reintentar", retry) }
            is Load.Ready -> {
                item { Sections(load.value.sections) }
                item { Sections(more) }
                next?.let { token ->
                    item(key = "more:${token.value.hashCode()}") {
                        LaunchedEffect(token) {
                            val answer = source.homeMore(token)
                            if (answer is Outcome.Ok) { more += answer.value.sections; next = answer.value.next } else next = null
                        }
                        Waiting()
                    }
                }
            }
        }
    }
}

/** Listen's own shelves: the mixes made for the listener, then songs and artists chosen by what they play. */
@Composable
private fun ForYouShelves(mine: ForYou) {
    val app = LocalApp.current
    val nav = LocalNav.current
    val open = opener()
    val playing = playingId()
    val play = { tracks: List<Track>, i: Int -> app.player.play(tracks, i) }
    Column {
        if (mine.mixes.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(top = 40.dp)) {
            SectionHead("Tus mezclas", "Hechas para ti, cambian cada día", Modifier.padding(horizontal = PageEdge))
            LazyRow(contentPadding = PaddingValues(horizontal = PageEdge), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                items(mine.mixes) { mix -> MixCard(mix) { nav.open(Route.Mix(mix.id)) } }
            }
        }
        SectionBlock(FeedSection("Canciones para ti", mine.songs, strapline = "Aún no las escuchas; van con tu gusto"), playing, open, play, null)
        SectionBlock(FeedSection("Vuelve a escuchar", mine.again, strapline = "Tus más escuchadas"), playing, open, play, null, asCards = true)
        SectionBlock(FeedSection("Tus artistas", mine.yours, strapline = "Los que más escuchas"), playing, open, play, null)
        SectionBlock(FeedSection("Artistas que te pueden gustar", mine.similar, strapline = "Cerca de los que escuchas"), playing, open, play, null)
        SectionBlock(FeedSection("Nuevo de tus artistas", mine.releases, strapline = "Lanzamientos recientes"), playing, open, play, null)
    }
}

/** Four of a mix's covers, in their own colour, and its name beneath: a mix as a card. */
@Composable
private fun Mosaic(mix: Mix, modifier: Modifier) {
    val covers = mix.tracks.map { it.artwork }.distinctBy { it.sizes.firstOrNull()?.url }.take(4)
    Box(modifier.clip(CardShape).background(Ink.Charcoal)) {
        if (covers.size < 4) covers.firstOrNull()?.let { Picture(it, 480, Modifier.fillMaxSize(), shape = RectangleShape) }
        else Column(Modifier.fillMaxSize()) {
            for (r in 0..1) Row(Modifier.weight(1f).fillMaxWidth()) {
                for (c in 0..1) Picture(covers[r * 2 + c], 240, Modifier.weight(1f).fillMaxHeight(), shape = RectangleShape)
            }
        }
    }
}

@Composable
private fun MixCard(mix: Mix, onOpen: () -> Unit) {
    Column(Modifier.width(196.dp).pressable(onOpen)) {
        Mosaic(mix, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(12.dp))
        Txt(mix.title, Type.TitleSmall, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Txt(mix.note, Type.Body, color = Ink.Grey, maxLines = 2)
    }
}

/** One of the mixes made for the listener: played, shuffled, or kept in their Library as a playlist. */
@Composable
fun MixPage(id: String) {
    val app = LocalApp.current
    val nav = LocalNav.current
    app.forYou.state.collectAsState().value
    val mix = app.forYou.mix(id)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        if (mix == null) { item { Notice("Esta mezcla ya cambió", "Las mezclas se rehacen cada día. Vuelve a Escuchar para ver las de hoy.") }; return@LazyColumn }
        item {
            Row(Modifier.fillMaxWidth().padding(start = PageEdge, end = PageEdge, top = 76.dp), verticalAlignment = Alignment.Bottom) {
                Mosaic(mix, Modifier.size(264.dp))
                Spacer(Modifier.width(36.dp))
                Column(Modifier.weight(1f)) {
                    Strapline("Mezcla hecha para ti")
                    Spacer(Modifier.height(12.dp))
                    Txt(mix.title, Type.name(mix.title, Type.Monument.copy(fontSize = Type.Monument.fontSize * 0.86f)), maxLines = 2)
                    Spacer(Modifier.height(10.dp))
                    Txt(mix.note, Type.Body, color = Ink.Grey, maxLines = 2)
                    Spacer(Modifier.height(6.dp))
                    Txt(songCount(mix.tracks.size), Type.Body, color = Ink.Grey, maxLines = 1)
                    Spacer(Modifier.height(26.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Pill("Reproducir", { app.player.play(mix.tracks, 0) }, icon = Glyph.Play, lit = true)
                        Pill("Aleatorio", { app.player.shuffle(mix.tracks) }, icon = Glyph.Shuffle)
                        KeepAllPill(mix.tracks, "esta mezcla")
                        AutomixHereKey(mix.tracks, mix.title)
                        Pill("Guardar en Biblioteca", {
                            val day = mix.title + " · " + java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.forLanguageTag("es")))
                            app.library.createPlaylist(day, "Mezcla hecha por Shiny con lo que escuchas", mix.tracks)
                            nav.say("Guardada en tu Biblioteca")
                        }, icon = Glyph.Plus)
                    }
                }
            }
        }
        item { TrackColumn(mix.tracks, numbered = false, showAlbum = true) }
    }
}

// --- Descubrir ---

@Composable
fun SearchPage() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val open = opener()
    val playing = playingId()
    var results by remember { mutableStateOf<Load<SearchResults>?>(null) }
    var tab by remember { mutableStateOf(SearchTab.All) }
    // A tab other than "Todo" asks the catalogue for its own kind alone, and more of it as it's wanted.
    var tabbed by remember { mutableStateOf<Load<SearchResults>?>(null) }
    val extra = remember { androidx.compose.runtime.mutableStateListOf<MediaEntity>() }
    var next by remember { mutableStateOf<app.aether.core.model.PageToken?>(null) }
    var moreWaiting by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(tab, results) {
        extra.clear()
        val ready = (results as? Load.Ready)?.value
        if (tab == SearchTab.All || ready == null) { tabbed = null; next = null; return@LaunchedEffect }
        tabbed = Load.Waiting
        val made = searchTab(app.source, nav.query.trim(), tab, ready)
        next = made.next
        tabbed = Load.Ready(made)
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(nav.query) {
        val asked = nav.query.trim()
        if (asked.isEmpty()) { results = null; return@LaunchedEffect }
        // Asked once the typing has paused, not for every letter.
        delay(380)
        results = Load.Waiting
        results = when (val answer = app.source.search(asked)) {
            is Outcome.Ok -> Load.Ready(answer.value)
            is Outcome.Err -> Load.Failed(words(answer.error))
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        item { RoomName("Descubrir") }
        item {
            Row(
                Modifier.padding(start = PageEdge, end = PageEdge, top = 26.dp).widthIn(max = 720.dp).fillMaxWidth()
                    .clip(CircleShape).background(Color.White.copy(alpha = 0.06f)).border(1.dp, Ink.Edge, CircleShape).padding(horizontal = 22.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Glyph.Search, size = 18.dp, color = Ink.Grey)
                Spacer(Modifier.width(14.dp))
                Box(Modifier.weight(1f)) {
                    if (nav.query.isEmpty()) Txt("Canciones, artistas, álbumes", Type.TitleSmall, color = Ink.Dim, maxLines = 1)
                    BasicTextField(
                        value = nav.query,
                        onValueChange = { nav.query = it },
                        singleLine = true,
                        textStyle = Type.Title.copy(color = Ink.White),
                        cursorBrush = SolidColor(Ink.White),
                        keyboardActions = KeyboardActions.Default,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (nav.query.isNotEmpty()) MarkKey(Glyph.Close, { nav.query = "" }, size = 14.dp)
            }
        }
        if (results != null) item {
            Row(Modifier.padding(start = PageEdge, end = PageEdge, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchTab.entries.forEach { t -> Pill(t.label, { tab = t }, lit = tab == t) }
            }
        }
        when (val r = results) {
            null -> item { Notice("Busca algo que escuchar", "Una canción, quien la canta, un álbum o una playlist.") }
            Load.Waiting -> item { Waiting() }
            is Load.Failed -> item { Notice(r.why, "Vuelve a intentarlo en un momento.") }
            is Load.Ready -> if (tab != SearchTab.All) {
                when (val t = tabbed) {
                    null, Load.Waiting -> item { Waiting() }
                    is Load.Failed -> item { Notice(t.why, "Vuelve a intentarlo en un momento.") }
                    is Load.Ready -> {
                        val list = (t.value.items + extra).filter { tab.holds(it) }
                        if (list.isEmpty()) item { Notice("Nada de esto con ese nombre", "Prueba con otra pestaña.") }
                        else if (tab == SearchTab.Songs || tab == SearchTab.Videos) item {
                            val tracks = list.filterIsInstance<Track>()
                            Column(Modifier.fillMaxWidth().padding(horizontal = PageEdge - 8.dp).padding(top = 26.dp)) {
                                tracks.forEachIndexed { i, track -> TrackRow(track, playing = track.id.value == playing, onClick = { app.player.play(tracks, i) }, showAlbum = tab == SearchTab.Songs) }
                            }
                        } else item {
                            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                            androidx.compose.foundation.layout.FlowRow(
                                Modifier.fillMaxWidth().padding(horizontal = PageEdge).padding(top = 30.dp),
                                horizontalArrangement = Arrangement.spacedBy(22.dp), verticalArrangement = Arrangement.spacedBy(26.dp),
                            ) { list.forEach { e -> EntityCard(e, { open(e) }) } }
                        }
                        if (next != null) item {
                            Row(Modifier.padding(start = PageEdge, top = 28.dp)) {
                                Pill(if (moreWaiting) "Buscando…" else "Ver más", {
                                    val token = next
                                    if (token != null && !moreWaiting) {
                                        moreWaiting = true
                                        scope.launch {
                                            val page = (app.source.searchMore(nav.query.trim(), token) as? Outcome.Ok)?.value
                                            if (page != null) { extra += page.items; next = page.next } else next = null
                                            moreWaiting = false
                                        }
                                    }
                                })
                            }
                        }
                    }
                }
            } else {
                val items = r.value.items
                val songs = items.filterIsInstance<Track>().filter { it.kind == MediaKind.SONG }
                val videos = items.filterIsInstance<Track>().filter { it.kind != MediaKind.SONG }
                val artists = items.filterIsInstance<Artist>()
                val albums = items.filterIsInstance<Album>()
                val playlists = items.filterIsInstance<Playlist>()
                if (items.isEmpty()) item { Notice("Nada con ese nombre", "Prueba con menos palabras o con otra forma de escribirlo.") }
                if (songs.isNotEmpty()) item {
                    Column(Modifier.padding(top = 44.dp)) {
                        SectionHead("Canciones", modifier = Modifier.padding(horizontal = PageEdge))
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PageEdge - 8.dp)) {
                            TrackGrid(songs.take(12), playing, if (maxWidth > 760.dp) 2 else 1) { i -> app.player.play(listOf(songs[i])) }
                        }
                    }
                }
                listOf("Artistas" to artists, "Álbumes" to albums, "Videos" to videos, "Playlists" to playlists).forEach { (title, group) ->
                    if (group.isNotEmpty()) item { SectionBlock(FeedSection(title, group), playing, open, { t, i -> app.player.play(t, i) }, null) }
                }
            }
        }
    }
}

// --- A page's head: its picture at the left, its name and keys beside it ---

@Composable
private fun CollectionHead(kind: String, title: String, by: String?, details: String?, artwork: app.aether.core.model.Artwork, tracks: List<Track>, onBy: (() -> Unit)? = null, film: String? = null) {
    val player = LocalApp.current.player
    // Clear of the back key, which stands at the page's top corner.
    Row(Modifier.fillMaxWidth().padding(start = PageEdge, end = PageEdge, top = 76.dp), verticalAlignment = Alignment.Bottom) {
        Box(Modifier.size(264.dp)) {
            Picture(artwork, 720, Modifier.fillMaxSize())
            // The cover, moving, over the still one once its first picture is there; in its own colour, as the cover is.
            if (film != null) {
                val up = remember(film) { androidx.compose.animation.core.Animatable(0f) }
                var framed by remember(film) { mutableStateOf(false) }
                LaunchedEffect(framed) { if (framed) up.animateTo(1f, Motion.fluid(0.7f, 1f, 0.002f)) }
                Film(film, playing = pageInSight(), modifier = Modifier.fillMaxSize().clip(CardShape).graphicsLayer { alpha = up.value }, mono = false, widest = 720) { framed = true }
            }
        }
        Spacer(Modifier.width(36.dp))
        Column(Modifier.weight(1f)) {
            Strapline(kind)
            Spacer(Modifier.height(12.dp))
            Txt(title, Type.name(title, Type.Monument.copy(fontSize = Type.Monument.fontSize * 0.86f)), maxLines = 2)
            if (!by.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Txt(by, Type.Title, if (onBy != null) Modifier.pressable(onBy) else Modifier, color = Ink.White, maxLines = 1)
            }
            if (!details.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Txt(details, Type.Body, color = Ink.Grey, maxLines = 1)
            }
            Spacer(Modifier.height(26.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill("Reproducir", { player.play(tracks, 0) }, icon = Glyph.Play, lit = true)
                Pill("Aleatorio", { player.shuffle(tracks) }, icon = Glyph.Shuffle)
                KeepAllPill(tracks, if (kind == "Playlist") "esta playlist" else "este álbum")
                AutomixHereKey(tracks, title)
            }
        }
    }
}

@Composable
private fun TrackColumn(tracks: List<Track>, numbered: Boolean, showAlbum: Boolean) {
    val player = LocalApp.current.player
    val playing = playingId()
    Column(Modifier.fillMaxWidth().padding(horizontal = PageEdge - 8.dp).padding(top = 34.dp)) {
        tracks.forEachIndexed { i, track ->
            TrackRow(track, playing = track.id.value == playing, onClick = { player.play(tracks, i) }, number = if (numbered) track.trackNumber ?: (i + 1) else null, showAlbum = showAlbum)
        }
    }
}

@Composable
fun AlbumPage(id: MediaId) {
    val source = LocalApp.current.source
    val nav = LocalNav.current
    val (load, retry) = rememberLoad("album:$id") { source.album(id) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        when (load) {
            Load.Waiting -> item { Waiting() }
            is Load.Failed -> item { Notice(load.why, "Vuelve a intentarlo en un momento.", "Reintentar", retry) }
            is Load.Ready -> {
                val page = load.value
                val artist = page.album.artists.firstOrNull()
                item {
                    CollectionHead(
                        page.album.type ?: "Álbum", page.album.title, page.album.artists.joinToString(", ") { it.name },
                        listOfNotNull(page.album.year?.toString(), page.details).joinToString("  ·  "),
                        page.album.artwork, page.tracks,
                        onBy = artist?.id?.let { a -> { nav.open(Route.Artist(a)) } },
                        film = rememberAlbumFilm(page.album),
                    )
                }
                item { TrackColumn(page.tracks, numbered = true, showAlbum = false) }
                page.description?.let { d -> item { Txt(d, Type.Body, Modifier.padding(horizontal = PageEdge).padding(top = 40.dp).widthIn(max = 820.dp), color = Ink.Grey) } }
            }
        }
    }
}

@Composable
fun PlaylistPage(id: MediaId) {
    val source = LocalApp.current.source
    val (load, retry) = rememberLoad("playlist:$id") { source.playlist(id) }
    val more = remember(load) { mutableStateListOf<Track>() }
    var next by remember(load) { mutableStateOf<PageToken?>((load as? Load.Ready)?.value?.next) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        when (load) {
            Load.Waiting -> item { Waiting() }
            is Load.Failed -> item { Notice(load.why, "Vuelve a intentarlo en un momento.", "Reintentar", retry) }
            is Load.Ready -> {
                val page = load.value
                val all = page.tracks + more
                item { CollectionHead("Playlist", page.playlist.title, page.playlist.author, page.details ?: songCount(all.size), page.playlist.artwork, all) }
                item { TrackColumn(all, numbered = false, showAlbum = true) }
                next?.let { token ->
                    item(key = "more:${token.value.hashCode()}") {
                        LaunchedEffect(token) {
                            val answer = source.tracksMore(token)
                            if (answer is Outcome.Ok) { more += answer.value.items; next = answer.value.next } else next = null
                        }
                        Waiting()
                    }
                }
            }
        }
    }
}

@Composable
fun ArtistPage(id: MediaId) {
    val app = LocalApp.current
    val (load, retry) = rememberLoad("artist:$id") { app.source.artist(id) }
    val playing = playingId()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        when (load) {
            Load.Waiting -> item { Waiting() }
            is Load.Failed -> item { Notice(load.why, "Vuelve a intentarlo en un momento.", "Reintentar", retry) }
            is Load.Ready -> {
                val page = load.value
                // The artist's picture across the page's width, in black and white, Apple's portrait and film over it.
                item { ArtistBanner(page) }
                if (page.topTracks.isNotEmpty()) item {
                    Row(Modifier.padding(start = PageEdge, top = 22.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Pill("Reproducir", { app.player.play(page.topTracks, 0) }, icon = Glyph.Play, lit = true)
                        Pill("Aleatorio", { app.player.shuffle(page.topTracks) }, icon = Glyph.Shuffle)
                    }
                }
                if (page.topTracks.isNotEmpty()) item {
                    Column(Modifier.padding(top = 44.dp)) {
                        SectionHead("Top canciones", "Las más escuchadas", Modifier.padding(horizontal = PageEdge))
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PageEdge - 8.dp)) {
                            TrackGrid(page.topTracks.take(10), playing, if (maxWidth > 760.dp) 2 else 1) { i -> app.player.play(page.topTracks, i) }
                        }
                    }
                }
                // The songs have just been shown; the rest of the page is the artist's shelves.
                item { Sections(page.sections.filterNot { s -> s.items.all { it is Track && it.kind == MediaKind.SONG } }) }
                page.description?.let { d ->
                    item {
                        Column(Modifier.padding(horizontal = PageEdge).padding(top = 48.dp).widthIn(max = 820.dp)) {
                            Txt("Acerca de", Type.Display)
                            Spacer(Modifier.height(14.dp))
                            Txt(d, Type.Body, color = Ink.Grey)
                        }
                    }
                }
            }
        }
    }
}

/** A shelf's "see all", a mood, a genre: a page of sections from the source. */
@Composable
fun BrowsePage(destination: Destination, title: String) {
    val source = LocalApp.current.source
    val (load, retry) = rememberLoad("browse:$destination") { source.browse(destination) }
    val player = LocalApp.current.player
    val playing = playingId()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = PageFoot)) {
        item { RoomName((load as? Load.Ready<Feed>)?.value?.title?.ifBlank { null } ?: title) }
        when (load) {
            Load.Waiting -> item { Waiting() }
            is Load.Failed -> item { Notice(load.why, "Vuelve a intentarlo en un momento.", "Reintentar", retry) }
            is Load.Ready -> {
                val sections = load.value.sections
                if (sections.isEmpty()) item { Notice("Aquí no hay nada", "YouTube Music envió esta página vacía. Inténtalo más tarde.") }
                // "See all" of one shelf is that shelf whole: its songs as a list, not the first few.
                if (sections.size == 1 && sections[0].items.all { it is Track }) {
                    val tracks = sections[0].items.filterIsInstance<Track>()
                    itemsIndexed(tracks) { i, track ->
                        TrackRow(track, playing = track.id.value == playing, onClick = { player.play(tracks, i) }, modifier = Modifier.padding(horizontal = PageEdge - 8.dp).padding(top = if (i == 0) 30.dp else 0.dp), showAlbum = true)
                    }
                } else item { Sections(sections) }
            }
        }
    }
}
