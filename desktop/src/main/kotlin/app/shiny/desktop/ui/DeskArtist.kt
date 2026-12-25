package app.shiny.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.model.Album
import app.aether.core.model.Artist
import app.aether.core.model.ArtistPage
import app.aether.core.model.ArtistRef
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.shiny.desktop.plain
import kotlinx.coroutines.launch

/*
 * An artist, opened from their name in desktop mode's bar: their picture, their songs, their albums,
 * with a search of what's there. It stands where the covers do.
 */

private class Found(val page: ArtistPage?)

@Composable
internal fun DeskArtist(who: ArtistRef, others: List<ArtistRef>, modifier: Modifier, onWho: (ArtistRef) -> Unit, onClose: () -> Unit) {
    val app = LocalApp.current
    val shelf by app.library.shelf.collectAsState()
    val playback by app.player.playback.collectAsState()
    val scope = rememberCoroutineScope()
    val found by produceState<Found?>(null, who) {
        value = null
        value = Found(
            runCatching {
                // A name without its page is looked up by the name.
                val id = who.id ?: (app.source.search(who.name) as? Outcome.Ok)?.value?.items?.filterIsInstance<Artist>()?.firstOrNull()?.id
                id?.let { (app.source.artist(it) as? Outcome.Ok)?.value }
            }.getOrNull(),
        )
    }
    var typed by remember(who) { mutableStateOf("") }
    var searching by remember(who) { mutableStateOf(false) }
    /** The album opened, and its songs. */
    var opened by remember(who) { mutableStateOf<Pair<Album, List<Track>?>?>(null) }
    val page = found?.page
    val shape = RoundedCornerShape(26.dp)
    Column(modifier.clip(shape).background(Brush.verticalGradient(listOf(Color(0xF52A2D33), Color(0xF515171B)))).pointerInput(Unit) { detectTapGestures { } }) {
        Box(Modifier.fillMaxWidth().height(150.dp)) {
            if (page != null) Picture(page.artist.artwork, 900, Modifier.align(Alignment.CenterEnd).width(430.dp).fillMaxHeight(), RoundedCornerShape(0.dp))
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.45f to Color(0xFF282B31), 0.8f to Color.Transparent)))
            Column(Modifier.align(Alignment.BottomStart).padding(start = 24.dp, bottom = 8.dp).width(500.dp)) {
                // With several artists on the song, each is a press away.
                Row {
                    (if (others.size > 1) others else listOf(ArtistRef("Artista"))).forEach { a ->
                        val on = others.size <= 1 || a.name == who.name
                        Box(Modifier.padding(end = 6.dp).clip(CircleShape).background(Color.White.copy(alpha = if (on) 0.16f else 0.05f)).pressable({ if (others.size > 1) onWho(a) }, hover = 0.7f).padding(horizontal = 10.dp, vertical = 3.dp)) {
                            DeskText(a.name, 12.sp, color = Color.White.copy(alpha = if (on) 0.95f else 0.6f))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                DeskText(page?.artist?.name ?: who.name, 32.sp, weight = FontWeight.Bold)
                DeskText(playback.current?.let { "Sonando “${it.title}”" } ?: page?.monthlyAudience.orEmpty(), 14.sp, color = Color.White.copy(alpha = 0.65f))
            }
            DeskKey(DeskIcon.Close, onClose, mine = 16.dp, box = 34.dp, disc = true, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            DeskKey(DeskIcon.Play, { page?.topTracks?.takeIf { it.isNotEmpty() }?.let { app.player.play(it) } }, mine = 18.dp, box = 40.dp, disc = true)
            Spacer(Modifier.width(14.dp))
            if (searching) Box(Modifier.weight(1f).background(Color.White.copy(alpha = 0.1f), RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 7.dp)) {
                if (typed.isEmpty()) DeskText("Buscar en sus canciones y álbumes", 14.sp, color = Color.White.copy(alpha = 0.45f))
                BasicTextField(typed, { typed = it.replace("\n", "") }, singleLine = true, textStyle = TextStyle(fontFamily = DeskSans, fontSize = 14.sp, color = Color.White), cursorBrush = SolidColor(Color.White), modifier = Modifier.fillMaxWidth())
            } else Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            DeskKey(DeskIcon.Search, { searching = !searching; typed = "" }, mine = 18.dp, box = 36.dp)
        }
        if (page == null) {
            DeskText(if (found == null) "Cargando…" else "No se encontró la página de este artista.", 15.sp, Modifier.padding(24.dp), Color.White.copy(alpha = 0.6f))
            return@Column
        }
        val words = plain(typed)
        fun fits(text: String) = words.isEmpty() || words in plain(text)
        val songs = (opened?.second ?: if (opened == null) page.topTracks else emptyList()).filter { fits(it.title) }
        val albums = page.sections.flatMap { it.items }.filterIsInstance<Album>().distinctBy { it.id }.filter { fits(it.title) }
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
            Column(Modifier.weight(1.4f)) {
                val album = opened
                Row(Modifier.padding(start = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (album != null) DeskKey(DeskIcon.Back, { opened = null }, mine = 14.dp, box = 26.dp)
                    DeskText(album?.first?.title ?: "Populares", 16.sp, weight = FontWeight.Bold)
                }
                if (album != null && album.second == null) DeskText("Cargando el álbum…", 14.sp, Modifier.padding(10.dp), Color.White.copy(alpha = 0.6f))
                LazyColumn {
                    itemsIndexed(songs) { i, t ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).pressable({ app.player.play(songs, i) }, hover = 0.7f).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                            DeskText("${i + 1}", 13.sp, Modifier.width(24.dp), Color.White.copy(alpha = 0.5f))
                            Picture(t.artwork, 120, Modifier.size(36.dp), RoundedCornerShape(6.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                DeskText(t.title, 14.sp, weight = FontWeight.SemiBold)
                                DeskText(t.artistLine, 12.sp, color = Color.White.copy(alpha = 0.55f))
                            }
                            t.durationMs?.let { DeskText("%d:%02d".format(it / 60_000, it / 1000 % 60), 12.sp, color = Color.White.copy(alpha = 0.5f)) }
                            val liked = shelf.isLiked(t)
                            DeskKey(if (liked) DeskIcon.HeartFull else DeskIcon.Heart, { app.library.setLiked(t, !liked) }, mine = 15.dp, box = 30.dp)
                        }
                    }
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                DeskText("Álbumes", 16.sp, Modifier.padding(start = 8.dp, bottom = 4.dp), weight = FontWeight.Bold)
                LazyColumn {
                    itemsIndexed(albums) { _, a ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).pressable({
                                opened = a to null
                                scope.launch {
                                    val tracks = (runCatching { app.source.album(a.id) }.getOrNull() as? Outcome.Ok)?.value?.tracks.orEmpty()
                                    // An album's songs often come without a cover of their own: they take its.
                                    if (opened?.first?.id == a.id) opened = a to tracks.map { if (it.artwork.isEmpty) it.copy(artwork = a.artwork) else it }
                                }
                            }, hover = 0.7f).padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Picture(a.artwork, 120, Modifier.size(40.dp), RoundedCornerShape(7.dp))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                DeskText(a.title, 14.sp, weight = FontWeight.SemiBold)
                                DeskText(listOfNotNull(a.year?.toString(), a.type).joinToString(" · ").ifEmpty { a.subtitle.orEmpty() }, 12.sp, color = Color.White.copy(alpha = 0.55f))
                            }
                        }
                    }
                }
            }
        }
    }
}
