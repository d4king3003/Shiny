package app.shiny.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.aether.core.model.Album
import app.aether.core.model.Artist
import app.aether.core.model.Artwork
import app.aether.core.model.FeedSection
import app.aether.core.model.Link
import app.aether.core.model.MediaEntity
import app.aether.core.model.MediaKind
import app.aether.core.model.Playlist
import app.aether.core.model.Podcast
import app.aether.core.model.Track
import coil3.compose.AsyncImage
import okio.Path.Companion.toOkioPath
import kotlinx.coroutines.launch

val CardShape: Shape = RoundedCornerShape(16.dp)
val SmallShape: Shape = RoundedCornerShape(10.dp)

private val Greyscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/**
 * What the image loader is handed for [url]: a picture on this computer (a playlist's own photo,
 * `file:` address) as the file itself, which the loader reads from disk; anything else as the address.
 */
fun pictureModel(url: String): Any =
    if (url.startsWith("file:")) runCatching { java.io.File(java.net.URI(url)).toOkioPath() }.getOrDefault(url) else url

/** A picture from a source. Covers keep their own colour; everything else ([mono]) is printed in black and white. */
@Composable
fun Picture(artwork: Artwork, px: Int, modifier: Modifier = Modifier, shape: Shape = CardShape, mono: Boolean = false) {
    Box(modifier.clip(shape).background(Ink.Coal)) {
        val url = artwork.url(px)
        if (url != null) AsyncImage(model = pictureModel(url), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = if (mono) Greyscale else null)
    }
}

/** Something that can be pressed: the hand, and a little light under the pointer. No ripple: nothing here is Material. */
@Composable
fun Modifier.pressable(onClick: () -> Unit, enabled: Boolean = true, rest: Float = 1f, hover: Float = 0.78f): Modifier {
    if (!enabled) return this
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val alpha by animateFloatAsState(if (hovered) hover else rest, Motion.snappy(0.002f))
    // Pressed, it gives a little under the pointer, and springs back.
    val give by animateFloatAsState(if (pressed) 0.965f else 1f, Motion.fluid(0.3f, 0.7f, 0.0005f))
    return this
        .graphicsLayer { this.alpha = alpha; scaleX = give; scaleY = give }
        .hoverable(source)
        .pointerHoverIcon(PointerIcon.Hand)
        .clickable(interactionSource = source, indication = null, onClick = onClick)
}

/** A capsule holding a few words: [lit] is the one that matters on the page, white with black words. */
@Composable
fun Pill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Glyph? = null, lit: Boolean = false) {
    Row(
        modifier
            .clip(CircleShape)
            .background(if (lit) Ink.White else Color.White.copy(alpha = 0.06f))
            .border(1.dp, if (lit) SolidColor(Ink.White) else LensRim, CircleShape)
            .pressable(onClick, hover = 0.82f)
            .padding(horizontal = 22.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (icon != null) Icon(icon, size = 14.dp, color = if (lit) Ink.Black else Ink.White)
        Txt(text, Type.LabelLarge, color = if (lit) Ink.Black else Ink.White, upper = true, maxLines = 1)
    }
}

/** A round key holding one mark. */
@Composable
fun RoundKey(glyph: Glyph, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 44.dp, mark: Dp = 18.dp, enabled: Boolean = true, lit: Boolean = false) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (lit) Ink.White else Color.White.copy(alpha = 0.06f))
            .border(1.dp, if (lit) SolidColor(Ink.White) else LensRim, CircleShape)
            .pressable(onClick, enabled, hover = 0.8f),
        contentAlignment = Alignment.Center,
    ) { Icon(glyph, size = mark, color = when { lit -> Ink.Black; enabled -> Ink.White; else -> Ink.Faint }) }
}

/** A mark alone, for the player's keys. */
@Composable
fun MarkKey(glyph: Glyph, onClick: () -> Unit, size: Dp = 22.dp, enabled: Boolean = true) {
    Box(Modifier.size(size + 20.dp).clip(CircleShape).pressable(onClick, enabled, hover = 0.6f), contentAlignment = Alignment.Center) {
        Icon(glyph, size = size, color = if (enabled) Ink.White else Ink.Faint)
    }
}

fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * A song as a row: its cover (or its number on an album), its name in the grotesk's capitals, who
 * made it in the serif, and its length.
 */
@Composable
fun TrackRow(
    track: Track, playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, number: Int? = null, showAlbum: Boolean = false,
    menu: TrackMenu? = TrackMenu(track),
    /** The song's tempo and key as measured, in columns of their own (a playlist's); null for rows without them. */
    measured: app.aether.mix.SongAnalysis? = null, withMeasures: Boolean = false,
) {
    val nav = LocalNav.current
    Row(
        modifier.fillMaxWidth().clip(SmallShape).pressable(onClick, enabled = track.available, hover = 0.7f).padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) Txt(number.toString(), Type.Meta, Modifier.width(36.dp), color = if (playing) Ink.White else Ink.Dim, align = TextAlign.Center)
        else Picture(track.artwork, 120, Modifier.size(46.dp), SmallShape)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Txt(track.title, Type.TitleSmall, color = when { !track.available -> Ink.Faint; else -> Ink.White }, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (track.explicit) { ExplicitMark(); Spacer(Modifier.width(7.dp)) }
                Txt(track.artistLine, Type.Body, Modifier.weight(1f, fill = false), color = Ink.Grey, maxLines = 1)
            }
        }
        if (showAlbum) {
            Txt(track.album?.title.orEmpty(), Type.Meta, Modifier.weight(0.6f).padding(horizontal = 16.dp), color = Ink.Dim, maxLines = 1)
        }
        if (playing) Txt("Sonando", Type.Label, Modifier.padding(end = 14.dp), color = Ink.White, upper = true)
        // Measured, or nothing: an unknown tempo or key is left blank, never guessed.
        if (withMeasures) {
            Txt(measured?.bpm?.let { kotlin.math.round(it).toInt().toString() }.orEmpty(), Type.Meta, Modifier.width(MeasureColumn), color = Ink.Grey, align = TextAlign.Center)
            Box(Modifier.width(MeasureColumn), contentAlignment = Alignment.Center) { measured?.camelot?.let { KeyMark(it) } }
        }
        // Kept on the computer (or on its way): it plays with no connection.
        KeptMark(track)
        Spacer(Modifier.width(10.dp))
        // In a column of its own width where the columns line up, whether or not the song's length is known.
        // The catalogue leaves some songs' length out: then the length measured from the sound itself.
        if (withMeasures) Box(Modifier.width(48.dp), contentAlignment = Alignment.CenterEnd) { (track.durationMs ?: measured?.durationMs)?.let { Txt(clock(it), Type.Meta, color = Ink.Dim) } }
        else track.durationMs?.let { Txt(clock(it), Type.Meta, color = Ink.Dim) }
        // The three dots: what can be done with the song.
        if (menu != null) MarkKey(Glyph.More, { nav.menu = menu }, size = 16.dp)
    }
}

/** The small grey "E" a song with explicit words carries. */
@Composable
fun ExplicitMark() {
    Box(Modifier.size(15.dp).clip(RoundedCornerShape(3.dp)).background(Ink.Grey), contentAlignment = Alignment.Center) {
        Txt("E", Type.Label.copy(fontSize = 10.sp, lineHeight = 10.sp), color = Ink.Black, maxLines = 1)
    }
}

/** The width of a playlist's BPM and key columns. */
val MeasureColumn = 64.dp

/** A key as the Camelot wheel names it ("12B"), in a small frame, as DJs read it. */
@Composable
fun KeyMark(camelot: String) {
    Box(Modifier.clip(RoundedCornerShape(5.dp)).border(1.dp, Ink.Grey.copy(alpha = 0.6f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp)) {
        Txt(camelot, Type.Meta, color = Ink.White)
    }
}

/** Songs set in columns across the page's width, read down each column in turn. */
@Composable
fun TrackGrid(tracks: List<Track>, playingId: String?, columns: Int, onPlay: (Int) -> Unit) {
    val perColumn = (tracks.size + columns - 1) / columns
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        for (c in 0 until columns) {
            Column(Modifier.weight(1f)) {
                for (i in c * perColumn until minOf((c + 1) * perColumn, tracks.size)) {
                    TrackRow(tracks[i], playing = tracks[i].id.value == playingId, onClick = { onPlay(i) })
                }
            }
        }
    }
}

/** An album, playlist or artist as a card. */
@Composable
fun EntityCard(entity: MediaEntity, onOpen: () -> Unit, width: Dp = 176.dp, wide: Boolean = false) {
    val round = entity is Artist
    Column(Modifier.width(if (wide) width * 1.6f else width).pressable(onOpen), horizontalAlignment = if (round) Alignment.CenterHorizontally else Alignment.Start) {
        Picture(
            entity.artwork,
            480,
            Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9f else 1f),
            shape = if (round) CircleShape else CardShape,
            mono = round,
        )
        Spacer(Modifier.height(12.dp))
        Txt(entity.title, Type.TitleSmall, maxLines = 1, align = if (round) TextAlign.Center else null)
        val detail = when (entity) {
            is Album -> listOfNotNull(entity.type, entity.artists.joinToString(", ") { it.name }.ifBlank { null }, entity.year?.toString()).joinToString("  ·  ")
            is Playlist -> entity.author ?: entity.subtitle.orEmpty()
            is Track -> entity.artistLine
            is Artist -> entity.subtitle.orEmpty()
            is Podcast -> entity.author.orEmpty()
            is Link -> ""
        }
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Txt(detail, Type.Body, color = Ink.Grey, maxLines = 1, align = if (round) TextAlign.Center else null)
        }
    }
}

/** A mood or a genre: its name on a tile. */
@Composable
fun LinkTile(link: Link, onOpen: () -> Unit) {
    Box(
        Modifier.size(width = 220.dp, height = 76.dp).clip(CardShape).background(Ink.Charcoal).border(1.dp, Ink.Hairline, CardShape).pressable(onOpen).padding(horizontal = 18.dp),
        contentAlignment = Alignment.CenterStart,
    ) { Txt(link.title, Type.Title, maxLines = 2) }
}

/** A section's head: the small line above, its name, and what's at its right. */
@Composable
fun SectionHead(title: String, strapline: String? = null, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(bottom = 18.dp), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            if (strapline != null) {
                Strapline(strapline)
                Spacer(Modifier.height(8.dp))
            }
            Txt(title, Type.Display, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { trailing() }
    }
}

/**
 * One of a page's sections. Songs are set in columns; everything else is a shelf of cards that the
 * two keys at its head slide along, a screen's width at a time (a mouse has no way to throw a row sideways).
 */
@Composable
fun SectionBlock(section: FeedSection, playingId: String?, onOpen: (MediaEntity) -> Unit, onPlay: (List<Track>, Int) -> Unit, onMore: (() -> Unit)?, asCards: Boolean = false) {
    val items = section.items
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 44.dp)) {
        if (!asCards && items.all { it is Track && it.kind == MediaKind.SONG }) {
            val tracks = items.filterIsInstance<Track>()
            SectionHead(section.title, section.strapline, Modifier.padding(horizontal = PageEdge)) {
                if (onMore != null) Pill("Ver todo", onMore)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PageEdge - 8.dp)) {
                val columns = when { maxWidth > 1100.dp -> 3; maxWidth > 640.dp -> 2; else -> 1 }
                val shown = tracks.take(columns * 4)
                TrackGrid(shown, playingId, columns) { i -> onPlay(tracks, i) }
            }
        } else {
            val row = rememberLazyListState()
            val scope = rememberCoroutineScope()
            var width by remember { mutableStateOf(0) }
            SectionHead(section.title, section.strapline, Modifier.padding(horizontal = PageEdge)) {
                if (onMore != null) Pill("Ver todo", onMore)
                RoundKey(Glyph.Back, { scope.launch { row.animateScrollBy(-width * 0.8f, Motion.fluid()) } }, size = 38.dp, mark = 14.dp, enabled = row.canScrollBackward)
                RoundKey(Glyph.Forward, { scope.launch { row.animateScrollBy(width * 0.8f, Motion.fluid()) } }, size = 38.dp, mark = 14.dp, enabled = row.canScrollForward)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                width = constraints.maxWidth
                LazyRow(state = row, contentPadding = PaddingValues(horizontal = PageEdge), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    items(items) { entity ->
                        when (entity) {
                            is Link -> LinkTile(entity) { onOpen(entity) }
                            // A song as a card plays within its shelf, the next ones after it.
                            is Track -> EntityCard(entity, { val tracks = items.filterIsInstance<Track>(); onPlay(tracks, tracks.indexOf(entity)) }, wide = section.wide || entity.kind != MediaKind.SONG)
                            else -> EntityCard(entity, { onOpen(entity) }, wide = section.wide)
                        }
                    }
                }
            }
        }
    }
}

/** The room a page leaves at its foot for the player floating over it. */
val PageFoot = 150.dp

/** How far a page's content stands from the window's edges. */
val PageEdge = 44.dp

/** A thin line with what's done of it in white: the song's place, or the volume. Touch or drag to set it. */
@Composable
fun Bar(fraction: Float, onSet: (Float) -> Unit, modifier: Modifier = Modifier, onDone: (Float) -> Unit = {}) {
    val set by rememberUpdatedState(onSet)
    val done by rememberUpdatedState(onDone)
    var width by remember { mutableStateOf(1f) }
    var last by remember { mutableStateOf(0f) }
    Box(
        modifier
            .height(22.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .pointerInput(Unit) { detectTapGestures { p -> val f = (p.x / size.width).coerceIn(0f, 1f); set(f); done(f) } }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = { done(last) },
                ) { change, _ -> last = (change.position.x / size.width).coerceIn(0f, 1f); set(last) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)))
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(3.dp).clip(CircleShape).background(Ink.White))
    }
}

/** While a page is on its way. */
@Composable
fun Waiting(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(vertical = 80.dp), contentAlignment = Alignment.Center) { Strapline("Cargando", color = Ink.Dim) }
}

/** When there's nothing to show, and why. */
@Composable
fun Notice(title: String, body: String?, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Txt(title, Type.Display, align = TextAlign.Center)
        if (body != null) {
            Spacer(Modifier.height(10.dp))
            Txt(body, Type.Aside, color = Ink.Grey, align = TextAlign.Center)
        }
        if (action != null && onAction != null) {
            Spacer(Modifier.height(24.dp))
            Pill(action, onAction)
        }
    }
}
