package app.aether.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.FingertipLight
import app.aether.core.designsystem.component.FolderCard
import app.aether.core.designsystem.component.FolderFile
import app.aether.core.designsystem.component.GlassButton
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.IconAction
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.component.clock
import app.aether.core.designsystem.theme.Corners
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Sans
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.songCount
import app.aether.core.model.Artwork
import app.aether.core.model.MediaId
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import app.aether.core.designsystem.theme.Serif
import app.aether.core.designsystem.theme.separate
import app.aether.core.model.withoutEmoji
import app.aether.ui.folderHead
import app.aether.ui.pageLanded
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.player.Downloads
import app.aether.ui.common.LocalContainer

/*
 * A playlist's page as a record's sleeve: the folder that was touched flies up and stays open and
 * large at the head of the page; the tracklist under it; the label's credit sits at the foot.
 */

/** How wide a folder stands at the head of its page. */
val FolderHeadWidth = 300.dp

/**
 * The folder held open at the head, where a folder that was touched lands, and the page's actions
 * under it. Its [files] are the first songs, or (before the list has loaded) what the folder showed.
 */
@Composable
fun SleeveHead(title: String, detail: String?, artwork: Artwork, files: List<FolderFile>, actions: @Composable () -> Unit) {
    Column(Modifier.separate().fillMaxWidth().padding(top = 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // The record in its sleeve, large: a mosaic of its songs (its own cover when there aren't four), the
        // record beside it. Touched, it only spins.
        app.aether.core.designsystem.component.VinylCard(
            title = title,
            detail = detail,
            covers = (files.map { it.artwork } + artwork).filterNot { it.isEmpty },
            onOpen = {},
            width = FolderHeadWidth,
            centred = true,
            modifier = Modifier.folderHead(),
        )
        Spacer(Modifier.height(28.dp))
        actions()
        Spacer(Modifier.height(34.dp))
    }
}

/**
 * Shuffle, play, keep it in the library (when it can be), and keep its songs on the phone. A playlist
 * or album says which one it is ([follows]): keeping it then keeps what's added to it later as well,
 * and the same key stops that.
 */
@Composable
fun SleeveActions(tracks: List<Track>, saved: Boolean?, onSave: (() -> Unit)?, follows: String? = null, keepKey: Boolean = true, third: (@Composable () -> Unit)? = null) {
    val actions = LocalActions.current
    val container = LocalContainer.current
    val kept by container.downloads.entries.collectAsStateWithLifecycle()
    val allKept = tracks.isNotEmpty() && tracks.all { kept[it.id]?.status == Downloads.Status.Kept }
    val following by container.settings.keptCollections.collectAsStateWithLifecycle()
    val followed = follows != null && follows in following
    val done = allKept || followed
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCircle(Glyph.Shuffle, "Aleatorio", { actions.shuffle(tracks) }, size = 50.dp)
        GlassButton("Reproducir", onClick = { actions.play(tracks, 0) })
        when {
            third != null -> third()
            saved != null && onSave != null -> GlassCircle(if (saved) Glyph.HeartFilled else Glyph.Heart, if (saved) "Guardado" else "Guardar", onSave, size = 50.dp, lit = saved)
            else -> GlassCircle(Glyph.Plus, "Añadir a la cola", { actions.playback.addToQueue(tracks) }, size = 50.dp)
        }
        if (keepKey) GlassCircle(
            if (done) Glyph.Check else Glyph.Download,
            when { followed -> "Descargando canciones nuevas. Detener"; allKept -> "Descargado en este teléfono"; else -> "Descargar en este teléfono" },
            {
                when {
                    followed -> {
                        container.keepSync.stop(follows!!)
                        actions.keep.note("Las canciones nuevas no se descargarán")
                    }
                    else -> {
                        if (!allKept) container.downloads.keep(tracks)
                        if (follows != null && tracks.isNotEmpty()) {
                            container.keepSync.follow(follows, tracks)
                            actions.keep.note("Las canciones nuevas se descargarán con Wi-Fi")
                        }
                    }
                }
            },
            size = 50.dp,
            lit = done,
        )
    }
}

private val CreditStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W600, fontSize = 17.sp, lineHeight = 21.sp)
private val RowStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W500, fontSize = 13.5.sp, lineHeight = 18.sp)
private val ByStyle = SpanStyle(fontFamily = Serif, fontWeight = FontWeight.W400, fontSize = 14.5.sp, color = Ink.Grey)

/** How far in a row's words and its line stand from the screen's edge. */
private val RowEdge = Space.edge + 4.dp

/** How far the three dots' key reaches past the dots themselves: it's the dots that line up with the edge. */
private val DotsReach = 16.dp

/**
 * The tracklist: a head (Length, Tracklist), then each song with its length, a mark (pause on the one
 * that's playing), its name and who it's by, and a line between one song and the next. Touch to play
 * from there; hold, or touch the three dots, for the song's menu.
 */
fun LazyListScope.sleeveTracks(
    tracks: List<Track>, playing: MediaId?, isPlaying: Boolean, keyPrefix: String,
    /** Each song's tempo and key as measured, shown at the row's end (a playlist of the listener's); null for none. */
    measures: Map<String, app.aether.mix.SongAnalysis>? = null,
    /** Drawn under the song at each place (a playlist's transition into the next); null for nothing. */
    between: (@Composable (Int) -> Unit)? = null,
    onPlay: (Int) -> Unit,
) {
    if (tracks.isEmpty()) return
    val lengths = tracks.any { it.durationMs != null } || measures != null
    itemsIndexed(tracks, key = { i, t -> "$keyPrefix:$i:${t.id}" }) { i, t ->
        SleeveRow(
            track = t,
            number = i + 1,
            playing = t.id == playing,
            isPlaying = isPlaying,
            first = i == 0,
            lengths = lengths,
            measured = measures?.get(t.id.value),
            cover = true,
            onClick = { onPlay(i) },
        )
        between?.invoke(i)
    }
}

/** A key as the Camelot wheel names it ("12B"), in a small frame, as DJs read it. */
@Composable
fun KeyMark(camelot: String) {
    Box(Modifier.border(0.8.dp, Ink.Grey.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp)) {
        Txt(camelot, Type.Meta, color = Ink.White, maxLines = 1)
    }
}

/** The tracklist's head: Length (when the source gives lengths), Tracklist. */
@Composable
private fun SleeveHeader(lengths: Boolean, measures: Boolean = false, covers: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = RowEdge).padding(bottom = 4.dp)) {
        // Over the covers, the list's name starts where the songs' names do.
        if (covers) Spacer(Modifier.width(56.dp))
        else if (lengths) Txt("Duración", Type.Label, color = Ink.Dim, upper = true, modifier = Modifier.width(78.dp))
        else Spacer(Modifier.width(22.dp))
        Txt("Lista de canciones", Type.Label, color = Ink.Dim, upper = true, modifier = Modifier.weight(1f))
        // Over the rows' own tempo and key, at their end.
        if (measures) {
            Txt("BPM", Type.Label, color = Ink.Dim, upper = true, align = TextAlign.Center, modifier = Modifier.width(MeasureWidth))
            Txt("Tono", Type.Label, color = Ink.Dim, upper = true, align = TextAlign.Center, modifier = Modifier.width(MeasureWidth))
            Spacer(Modifier.width(DotsReach))
        }
    }
}

/** The width of a row's tempo and its key. */
private val MeasureWidth = 40.dp

/**
 * A tracklist drawn whole: for a list that sits among a page's other things (an
 * album's songs, an artist's best, a day of history). Touch to play from there; hold for the menu.
 */
@Composable
fun SleeveList(tracks: List<Track>, playContext: List<Track> = tracks, alone: Boolean = false, artists: Boolean = true, covers: Boolean = true) {
    if (tracks.isEmpty()) return
    val lengths = tracks.any { it.durationMs != null }
    val container = LocalContainer.current
    val actions = LocalActions.current
    val playback by container.playback.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth()) {
        tracks.forEachIndexed { i, t ->
            SleeveRow(
                track = t,
                number = i + 1,
                playing = t.id == playback.current?.id,
                isPlaying = playback.isPlaying,
                first = i == 0,
                lengths = lengths,
                artists = artists,
                cover = covers,
                // Alone, a song brings its own radio: what follows it is what's like it, not its neighbours in the list.
                onClick = { if (alone) actions.playRadio(t) else actions.play(playContext, playContext.indexOf(t).coerceAtLeast(0)) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SleeveRow(
    track: Track, number: Int, playing: Boolean, isPlaying: Boolean, first: Boolean, lengths: Boolean, artists: Boolean = true,
    measured: app.aether.mix.SongAnalysis? = null,
    cover: Boolean = false,
    count: Int? = null,
    onClick: () -> Unit,
) {
    val lead = if (cover) CoverLead else NumberWidth
    val haptics = LocalHaptics.current
    val actions = LocalActions.current
    val dim = !track.available
    // On a page in colour, the song playing and the lines between songs take the page's colour.
    val tint = app.aether.core.designsystem.art.LocalPageColour.current
    val lineColour = tint?.line ?: RowLine
    // A plain list, as a music app's: its number, the song on one line and who it's by under it, whether it's on
    // the phone, its length, and the three dots. On the song that's playing, its mark stands where the number was.
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = FingertipLight,
                onLongClick = { haptics.strong(); actions.openMenu(track) },
                onClick = { haptics.select(); onClick() },
            )
            // Drawn with the row and not a piece of its own: a long list has one of these for every song.
            .drawBehind {
                if (!first) {
                    val inset = RowEdge.toPx() + lead.toPx()
                    drawLine(lineColour, Offset(inset, 0f), Offset(size.width - RowEdge.toPx(), 0f), strokeWidth = 0.5.dp.toPx())
                }
            }
            .padding(start = RowEdge - 6.dp, end = RowEdge - DotsReach)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (cover) Box(Modifier.width(CoverLead).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) {
            TreatedArtwork(track.artwork, ArtTreatment.Monochrome(), Modifier.size(46.dp).clip(RoundedCornerShape(5.dp)), sizeHintPx = 140)
            if (playing) Box(Modifier.size(46.dp).background(Ink.Black.copy(alpha = 0.5f), RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
                Icon(if (isPlaying) Glyph.Pause else Glyph.Play, size = 14.dp, color = tint?.accent ?: Ink.White)
            }
        } else Box(Modifier.width(NumberWidth), contentAlignment = Alignment.Center) {
            if (playing) Icon(if (isPlaying) Glyph.Pause else Glyph.Play, size = 13.dp, color = tint?.accent ?: Ink.White)
            else Txt(number.toString(), NumberStyle, color = Ink.Grey, maxLines = 1)
        }
        Column(Modifier.weight(1f)) {
            // Explicit words: the small grey "E", beside who it's by (beside the name where no one is shown).
            val explicitMark: @Composable () -> Unit = {
                Box(Modifier.padding(end = 5.dp).size(12.dp).background(Ink.Grey.copy(alpha = 0.85f), RoundedCornerShape(2.dp)), contentAlignment = Alignment.Center) {
                    BasicText("E", style = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W700, fontSize = 7.5.sp, lineHeight = 8.sp, color = Ink.Black))
                }
            }
            val byShown = artists && track.artistLine.isNotBlank()
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.explicit && !byShown) explicitMark()
                BasicText(
                    track.title.withoutEmoji(),
                    style = TitleStyle.copy(color = if (dim) Ink.White.copy(alpha = 0.35f) else if (playing && tint != null) tint.accent else Ink.White),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (byShown) {
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (track.explicit) explicitMark()
                    BasicText(track.artistLine.withoutEmoji(), style = ArtistStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        // Whether it's on the phone: a check when it's kept, dim while it's coming down.
        val kept = LocalContainer.current.downloads.entries.collectAsStateWithLifecycle().value[track.id]?.status
        // Where the plays are counted, the count takes the room: no check beside it.
        if (count == null) when (kept) {
            Downloads.Status.Kept -> Icon(Glyph.Check, Modifier.padding(start = 10.dp).semantics { contentDescription = "Descargado en este teléfono" }, size = 14.dp, color = KeptGreen)
            Downloads.Status.Keeping, Downloads.Status.Queued -> Icon(Glyph.Download, Modifier.padding(start = 10.dp), size = 13.dp, color = Ink.Dim)
            else -> Unit
        }
        // The catalogue leaves some songs' length out: then the length measured from the sound itself.
        // How many times you've played it, where the page counts them.
        if (count != null) Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyph.Play, size = 10.dp, color = tint?.accent ?: KeptGreen)
            Spacer(Modifier.width(4.dp))
            Txt(count.toString(), NumberStyle, color = tint?.accent ?: KeptGreen, maxLines = 1)
        }
        else if (lengths) (track.durationMs ?: measured?.durationMs)?.let {
            Txt(clock(it), NumberStyle, color = Ink.Grey, maxLines = 1, modifier = Modifier.padding(start = 12.dp))
        }
        IconAction(Glyph.More, "Más", { actions.openMenu(track) }, size = 18.dp, tint = Ink.Grey)
    }
}

/** Where a row's number stands. */
private val NumberWidth = 34.dp
/** Where a row's cover stands, with the room after it. */
private val CoverLead = 62.dp
private val TitleStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W500, fontSize = 14.5.sp, lineHeight = 19.sp)
private val ArtistStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W400, fontSize = 11.5.sp, lineHeight = 15.sp, color = Ink.Grey, letterSpacing = (-0.1).sp)
private val NumberStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.W400, fontSize = 14.sp, lineHeight = 18.sp)
/** The check on a song that's on the phone. */
private val KeptGreen = Color(0xFF5DCAA5)

/** The line between two songs: a little more than a hairline, so it's still there on a dim screen. */
private val RowLine = Ink.White.copy(alpha = 0.16f)

/** The label's credit at the foot of the sleeve: the cover small, the name, who made it, and its count and length. */
@Composable
fun SleeveLabel(artwork: Artwork, title: String, by: String?, tracks: List<Track>) {
    val total = tracks.sumOf { it.durationMs ?: 0L }
    val length = when {
        total <= 0 -> null
        total >= 3_600_000 -> "${total / 3_600_000} hr ${(total % 3_600_000) / 60_000} min"
        else -> "${total / 60_000} min"
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.edge + 4.dp).padding(top = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        TreatedArtwork(artwork, ArtTreatment.Cover, Modifier.size(64.dp).clip(Corners.Small), sizeHintPx = 200)
        Spacer(Modifier.width(16.dp))
        Column {
            Txt(title, CreditStyle, maxLines = 2)
            if (!by.isNullOrBlank()) Txt(by, Type.Body, color = Ink.Grey, maxLines = 1)
            Txt(listOfNotNull(songCount(tracks.size), length).joinToString("  ·  "), Type.Label, color = Ink.Dim, upper = true, maxLines = 1)
        }
    }
}

/** The ways a playlist's songs can stand; [Added] only where the playlist knows when each came. */
enum class SongOrder(val key: String, val label: String) {
    Own("own", "Tu orden"), Title("title", "Título"), Artist("artist", "Artista"), Album("album", "Álbum"), Added("added", "Añadida"), Length("length", "Duración");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: Own
    }
}

/**
 * The songs in [order]. Names compare as the phone's language does; songs without what's sorted on
 * go last; [added] ranks songs by when they came (larger is newer), newest first.
 */
fun List<Track>.inOrder(order: SongOrder, added: ((Int) -> Long)? = null): List<Track> {
    val words = java.text.Collator.getInstance().apply { strength = java.text.Collator.PRIMARY }
    fun byText(key: (Track) -> String?) = withIndex().sortedWith { a, b ->
        val x = key(a.value)?.takeIf { it.isNotBlank() }
        val y = key(b.value)?.takeIf { it.isNotBlank() }
        when {
            x == null && y == null -> a.index - b.index
            x == null -> 1
            y == null -> -1
            else -> words.compare(x, y).takeIf { it != 0 } ?: (a.index - b.index)
        }
    }.map { it.value }
    return when (order) {
        SongOrder.Own -> this
        SongOrder.Title -> byText { it.title }
        SongOrder.Artist -> byText { it.artistLine }
        SongOrder.Album -> byText { it.album?.title }
        SongOrder.Added -> if (added == null) this else withIndex().sortedByDescending { added(it.index) }.map { it.value }
        SongOrder.Length -> withIndex().sortedWith(compareBy<IndexedValue<Track>> { it.value.durationMs == null }.thenBy { it.value.durationMs ?: 0L }.thenBy { it.index }).map { it.value }
    }
}

/** The choice of order, in the tab bar's glass: one tap, the lit drop sliding to it. */
@Composable
fun SongOrderBar(order: SongOrder, onOrder: (SongOrder) -> Unit, withAdded: Boolean, modifier: Modifier = Modifier) {
    val choices = SongOrder.entries.filter { withAdded || it != SongOrder.Added }
    app.aether.core.designsystem.component.GlassSegments(choices.map { it.label }, choices.indexOf(order).coerceAtLeast(0), { onOrder(choices[it]) }, modifier)
}
