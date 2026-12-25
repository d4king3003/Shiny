package app.aether.ui.library

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import app.aether.core.designsystem.glass.GlassWeight
import app.aether.core.designsystem.glass.liquidGlass
import app.aether.core.designsystem.glass.liquidTouch
import app.aether.core.designsystem.theme.Corners
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.designsystem.art.ArtTreatment
import app.aether.core.designsystem.art.TreatedArtwork
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.ArtistPage
import app.aether.core.model.Outcome
import app.aether.core.model.Track
import app.aether.core.model.songCount
import app.aether.ui.common.LocalContainer

/** How the head of the liked songs is pictured: the covers of the songs, or the artist who comes up most. */
enum class LikedLook { Covers, Artist }

/** The look chosen, kept between visits, and whether the first-visit note has been seen. */
class LikedLookState(private val prefs: android.content.SharedPreferences, private val key: String = "look") {
    /** The look the listener chose here, or null while they haven't. */
    var chosen by mutableStateOf(runCatching { LikedLook.valueOf(prefs.getString(key, null) ?: "") }.getOrNull())
        private set
    val look: LikedLook get() = chosen ?: LikedLook.Covers
    var hinted by mutableStateOf(prefs.getBoolean("hinted", false))
        private set
    fun choose(l: LikedLook) { chosen = l; prefs.edit().putString(key, l.name).apply(); seen() }
    fun seen() { if (!hinted) { hinted = true; prefs.edit().putBoolean("hinted", true).apply() } }
}

@Composable
fun rememberLikedLook(key: String = "look"): LikedLookState {
    val context = LocalContext.current
    return remember(key) { LikedLookState(context.getSharedPreferences("liked_head", Context.MODE_PRIVATE), key) }
}

/**
 * The head of the liked songs: by default a mosaic of their covers, each melting into the next and the whole
 * fading to black over the list; or the artist liked most, with their film.
 */
@Composable
fun LikedHead(liked: List<Track>, look: LikedLook, title: String = "Tus me gustas", named: ArtistPage? = null) {
    // A playlist named for an artist has them already; otherwise the one who comes up most.
    val most = rememberMostLiked(liked, wanted = look == LikedLook.Artist && named == null)
    val page = named ?: most
    if (look == LikedLook.Artist && page != null) {
        app.aether.ui.detail.ArtistHero(page, title = title, detail = songCount(liked.size))
    } else {
        CoverMosaic(liked, title)
    }
}

/**
 * The key in the top corner that chooses the head, glass like the way back, with what it offers beneath it. The
 * first visit, a note beside it says what it does.
 */
@Composable
fun LikedLookKey(state: LikedLookState) {
    var choosing by remember { mutableStateOf(false) }
    val liquid = app.aether.core.designsystem.glass.rememberLiquidState()
    val reduce = app.aether.core.designsystem.glass.LocalReduceMotion.current
    // The note goes by itself after a while; seen once, it doesn't come back.
    if (!state.hinted) androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(7_000); state.seen() }
    Column(horizontalAlignment = Alignment.End) {
        Box(
            Modifier.size(44.dp)
                .liquidGlass(Corners.Pill, GlassWeight.Key, liquid)
                .liquidTouch(liquid, reduce) { choosing = !choosing; state.seen() },
            contentAlignment = Alignment.Center,
        ) { Icon(Glyph.More, size = 18.dp, color = Ink.White) }
        AnimatedVisibility(!state.hinted && !choosing, enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.padding(top = 8.dp).width(220.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xF0161616))
                    .border(0.5.dp, Ink.White.copy(alpha = 0.16f), RoundedCornerShape(14.dp)).clickable { state.seen() }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) { Txt("Aquí puedes cambiar entre las portadas y el artista que más escuchas", Type.Aside, color = Ink.White) }
        }
        AnimatedVisibility(choosing, enter = fadeIn(), exit = fadeOut()) {
            Column(
                Modifier.padding(top = 8.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF0161616)).border(0.5.dp, Ink.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp)),
            ) {
                listOf(LikedLook.Covers to "Mosaico de portadas", LikedLook.Artist to "Artista que más se repite").forEach { (l, label) ->
                    Box(
                        Modifier.clickable { state.choose(l); choosing = false }.padding(horizontal = 18.dp, vertical = 13.dp),
                    ) { Txt(label, Type.Aside, color = if (l == state.look) Ink.White else Ink.Grey, maxLines = 1) }
                }
            }
        }
    }
}

/** The covers of the liked songs, five across and three down, each one melting into its neighbours, fading to black below. */
@Composable
private fun CoverMosaic(liked: List<Track>, title: String) {
    val covers = remember(liked) { liked.map { it.artwork }.filterNot { it.isEmpty }.distinctBy { it.url(200) }.take(Across * Down) }
    // Each cover once, as large as there's room for: few songs make a few big covers, many make the full five by four.
    val rows = remember(covers.size) {
        val r = kotlin.math.sqrt(covers.size.toDouble()).let { kotlin.math.round(it).toInt() }.coerceIn(1, Down)
        List(r) { i -> covers.size / r + if (i < covers.size % r) 1 else 0 }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(400.dp)) {
        val width = maxWidth
        val tall = width / Across * Down
        val rowHeight = tall / rows.size.coerceAtLeast(1)
        Box(
            Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                drawContent()
                drawRect(Brush.verticalGradient(0f to Color.Black, 0.5f to Color.Black, 0.92f to Color.Transparent), blendMode = BlendMode.DstIn)
            },
        ) {
            val places = rows.flatMapIndexed { r, n -> List(n) { c -> Triple(r, c, n) } }
            covers.forEachIndexed { i, art ->
                val (r, c, n) = places[i]
                val cellWidth = width / n
                // Drawn larger than its place and faded at its edges, so neighbours overlap and blend.
                val spread = maxOf(cellWidth, rowHeight) * (if (n <= 3) 1.2f else 1.6f)
                val x = cellWidth * c + (cellWidth - spread) / 2
                val y = rowHeight * r + (rowHeight - spread) / 2
                TreatedArtwork(
                    art, ArtTreatment.Monochrome(),
                    Modifier.offset(x, y).size(spread)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(Brush.radialGradient(0f to Color.Black, 0.62f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                        },
                    sizeHintPx = if (n <= 2) 720 else if (n <= 3) 480 else 260,
                )
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt(
                title, Type.Headline.copy(fontSize = 38.sp, lineHeight = 42.sp), align = TextAlign.Center, maxLines = 2,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            )
            Spacer(Modifier.height(10.dp))
            Strapline(songCount(liked.size))
        }
    }
}

private const val Across = 5
private const val Down = 4

/** The artist who comes up most among the liked songs, with their page: asked for only when it's wanted. */
@Composable
private fun rememberMostLiked(liked: List<Track>, wanted: Boolean): ArtistPage? {
    val container = LocalContainer.current
    // Counted by name: a liked song often knows its artists' names and not their pages.
    val top = remember(liked) {
        liked.flatMap { t -> t.artists.map { it to t } }.groupBy { it.first.name.lowercase() }.maxByOrNull { it.value.size }?.value
    }
    val page by produceState<ArtistPage?>(null, top?.firstOrNull()?.first?.name, wanted) {
        if (!wanted || top == null) return@produceState
        val (ref, song) = top.first()
        val id = top.firstNotNullOfOrNull { it.first.id }
            ?: runCatching { app.aether.ui.profile.Faces(container).of(app.aether.ui.profile.ArtistStat(ref.name, null, top.size, 0, song, 0, song.artwork)).id }.getOrNull()
            ?: return@produceState
        val source = container.sources.of(id) ?: return@produceState
        value = (runCatching { source.artist(id) }.getOrNull() as? Outcome.Ok)?.value
    }
    return page
}
