package app.aether.ui.detail

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.LocalPageColour
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.SectionHeading
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Sans
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Album
import app.aether.core.model.ArtistPage
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import app.aether.ui.common.LocalContainer

/** The artist's newest album or single, as a card under the buttons: its cover, its year, its name. */
@Composable
internal fun RecentRelease(page: ArtistPage) {
    // Each release with the shelf it sits on: "Álbumes" says it's an album where the release itself doesn't.
    val (newest, shelf) = page.sections.flatMap { s -> s.items.filterIsInstance<Album>().map { it to s.title } }
        .filter { it.first.year != null }.maxByOrNull { it.first.year!! } ?: return
    val kind = albumKind(newest.type, shelf)
    val actions = LocalActions.current
    val tint = LocalPageColour.current
    Row(
        Modifier
            .padding(horizontal = Space.edge)
            .padding(top = 26.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background((tint?.accent ?: Ink.White).copy(alpha = 0.07f))
            .border(0.5.dp, Ink.White.copy(alpha = 0.12f), RoundedCornerShape(20.dp))
            .clickable { actions.open(newest) }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TreatedArtwork(newest.artwork, ArtTreatment.Monochrome(), Modifier.size(84.dp).clip(RoundedCornerShape(10.dp)), sizeHintPx = 260)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Txt(newest.year.toString(), Type.Aside, color = Ink.Grey, maxLines = 1)
            BasicText(newest.title, style = ReleaseTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (kind != null) {
                Spacer(Modifier.height(2.dp))
                Txt(kind, Type.Aside, color = Ink.Grey, maxLines = 1)
            }
        }
    }
}

/** "Álbum" or "EP" when it is one; a single song says nothing. */
private fun albumKind(type: String?, shelf: String): String? {
    val t = type?.lowercase()
    return when {
        t != null && (t.contains("single") || t.contains("sencillo")) -> null
        t == "ep" -> "EP"
        t != null && (t.contains("album") || t.contains("álbum")) -> "Álbum"
        shelf.contains("lbum", ignoreCase = true) -> "Álbum"
        else -> null
    }
}

private val ReleaseTitle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W600, fontSize = 19.sp, lineHeight = 24.sp, color = Ink.White)

/**
 * The artist's best songs four to a column, the columns side by side: slide sideways for more. After them,
 * the artist's songs you play most, each with how many times, most first. The heading follows the column on show.
 */
@Composable
internal fun ArtistTopSongs(title: String, top: List<Track>, mine: List<Pair<Track, Int>>) {
    if (top.isEmpty() && mine.isEmpty()) return
    val container = LocalContainer.current
    val actions = LocalActions.current
    val playback by container.playback.state.collectAsStateWithLifecycle()
    val columns = remember(top, mine) {
        top.chunked(PerColumn).mapIndexed { i, c -> Shelf(c.map { it to null }, i * PerColumn, false) } +
            mine.chunked(PerColumn).mapIndexed { i, c -> Shelf(c.map { it.first to it.second }, i * PerColumn, true) }
    }
    val mineContext = remember(mine) { mine.map { it.first } }
    val state = rememberLazyListState()
    val width = (LocalConfiguration.current.screenWidthDp * 0.88f).dp
    val shown by remember(columns) { derivedStateOf {
        val i = state.firstVisibleItemIndex
        val past = state.layoutInfo.visibleItemsInfo.firstOrNull()?.let { state.firstVisibleItemScrollOffset > it.size / 2 } ?: false
        (if (past) i + 1 else i).coerceIn(0, (columns.size - 1).coerceAtLeast(0))
    } }
    val onMine = columns.getOrNull(shown)?.mine == true
    Column(Modifier.fillMaxWidth().padding(top = 44.dp)) {
        Crossfade(if (onMine) "Tus más escuchadas" else "Canciones principales", animationSpec = tween(260), label = "heading") { SectionHeading(it) }
        Spacer(Modifier.height(10.dp))
        LazyRow(
            state = state,
            flingBehavior = rememberSnapFlingBehavior(state),
            contentPadding = PaddingValues(end = 24.dp),
        ) {
            itemsIndexed(columns) { _, shelf ->
                Column(Modifier.width(width)) {
                    shelf.rows.forEachIndexed { j, (t, count) ->
                        SleeveRow(
                            track = t,
                            number = shelf.start + j + 1,
                            playing = t.id == playback.current?.id,
                            isPlaying = playback.isPlaying,
                            first = j == 0,
                            lengths = false,
                            cover = true,
                            count = count,
                            onClick = {
                                val context = if (shelf.mine) mineContext else top
                                actions.play(context, context.indexOf(t).coerceAtLeast(0))
                            },
                        )
                    }
                }
            }
        }
        // Which column is on show: the ones after the gap are yours.
        if (columns.size > 1) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            columns.forEachIndexed { i, c ->
                if (i > 0 && c.mine && !columns[i - 1].mine) Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.padding(horizontal = 3.dp).size(if (i == shown) 7.dp else 5.dp).clip(CircleShape)
                        .background(if (i == shown) (if (c.mine) LocalPageColour.current?.accent ?: MineGreen else Ink.White) else Ink.White.copy(alpha = 0.3f)),
                )
            }
        }
    }
}

private class Shelf(val rows: List<Pair<Track, Int?>>, val start: Int, val mine: Boolean)

private const val PerColumn = 5
private val MineGreen = androidx.compose.ui.graphics.Color(0xFF5DCAA5)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/** At the foot: how many follow the artist and listen each month, then what's told of them, opened with a touch. */
@Composable
internal fun ArtistAbout(page: ArtistPage) {
    val facts = listOfNotNull(page.subscribers?.let { "$it suscriptores" }, page.monthlyAudience)
    if (facts.isEmpty() && page.description.isNullOrBlank()) return
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 48.dp, bottom = 12.dp)) {
        SectionHeading("Acerca del artista")
        Spacer(Modifier.height(14.dp))
        if (facts.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(Modifier.padding(horizontal = Space.edge), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            facts.forEach { f ->
                Box(
                    Modifier.clip(CircleShape).background(Ink.White.copy(alpha = 0.08f)).border(0.5.dp, Ink.White.copy(alpha = 0.12f), CircleShape)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) { Txt(f, Type.Aside, color = Ink.White, maxLines = 1) }
            }
        }
        page.description?.takeIf { it.isNotBlank() }?.let { d ->
            Txt(
                d, Type.Aside, color = Ink.Grey, maxLines = if (open) Int.MAX_VALUE else 4,
                modifier = Modifier.padding(horizontal = Space.edge).padding(top = 14.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { open = !open },
            )
        }
    }
}
