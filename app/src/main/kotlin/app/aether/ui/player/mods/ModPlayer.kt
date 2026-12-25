@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.player.mods

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.Picture
import app.aether.core.designsystem.art.SoftArt
import app.aether.core.designsystem.art.rememberSoftArt
import app.aether.core.designsystem.component.DragSheet
import app.aether.core.designsystem.component.DragState
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.Pull
import app.aether.core.designsystem.component.dragsOpen
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.component.rememberDragState
import app.aether.core.designsystem.component.rememberSheetScroll
import app.aether.core.model.Lyrics
import app.aether.core.model.PlaybackState
import app.aether.core.model.PlaybackStatus
import app.aether.core.model.RepeatMode
import app.aether.core.model.Track
import app.aether.ui.LocalActions
import app.aether.ui.common.Load
import app.aether.ui.common.LocalContainer
import app.aether.ui.lyrics.LyricsStage
import app.aether.ui.player.Key
import app.aether.ui.player.QueueSheet
import app.aether.ui.player.rememberLyrics
import app.aether.ui.player.splitTitle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/*
 * Draws a player mod (see ModStore): its backgrounds at the back, its blocks top to bottom over them. Every number is
 * kept in range and anything it doesn't know is skipped, so no manifest can break the player.
 */

/** Everything a block can read, for this frame. */
internal class ModWorld(
    val mod: PlayerMod,
    val state: PlaybackState,
    val track: Track,
    val position: Long,
    val duration: Long,
    val liked: Boolean,
    val playing: Boolean,
    val lyrics: Lyrics?,
    val cover: Color,
    val landscape: Boolean,
    /** The width the blocks are laid out in. */
    val width: Dp,
    val align: String,
    val fonts: FontFamily?,
    /** Seconds of music played since the player opened: the clock every loop runs on. Read it only while drawing. */
    val clock: State<Float>,
    val act: (String) -> Unit,
    val seek: (Long) -> Unit,
    /** The mod's settings, as they're set now. */
    val settings: Map<String, String> = mod.defaults,
) {
    private val styles = mod.player["styles"] as? JsonObject
    val keyframes = mod.player["keyframes"] as? JsonObject

    /** A block with its style sheet rules under it: the type's rule, then each class, then its own fields. */
    fun styled(b: JsonObject): JsonObject {
        val sheet = styles ?: return b
        val type = b.str("type") ?: return b
        val rules = listOfNotNull(sheet[type] as? JsonObject) +
            b.str("class").orEmpty().split(' ').filter { it.isNotBlank() }.mapNotNull { sheet[".$it"] as? JsonObject }
        if (rules.isEmpty()) return b
        val merged = LinkedHashMap<String, JsonElement>()
        rules.forEach { r -> r.forEach { (k, v) -> if (k != "type") merged[k] = v } }
        b.forEach { (k, v) -> merged[k] = v }
        return JsonObject(merged)
    }

    private fun truthy(v: String?): Boolean = !v.isNullOrBlank() && v != "false" && v != "0"

    val line: Int get() = lyrics?.synced?.let { lines -> lines.indexOfLast { it.startMs <= position } } ?: -1
    fun lineText(at: Int): String = lyrics?.synced?.getOrNull(at)?.text.orEmpty()
    val singing: Boolean get() = line >= 0 && lineText(line).isNotBlank()

    fun holds(condition: String?): Boolean {
        val c = condition?.trim() ?: return true
        if (c.isEmpty()) return true
        if (c.startsWith("!")) return !holds(c.substring(1))
        if (c.contains("&&")) return c.split("&&").all { holds(it) }
        if (c.contains("||")) return c.split("||").any { holds(it) }
        return when (c) {
            "@playing" -> playing
            "@paused" -> !playing
            "@liked" -> liked
            "@shuffle" -> state.shuffle
            "@repeat" -> state.repeat != RepeatMode.OFF
            "@repeatOne" -> state.repeat == RepeatMode.ONE
            "@lyrics" -> lyrics?.synced?.isNotEmpty() == true
            "@landscape" -> landscape
            "@singing" -> singing
            "@hasNext", "@next" -> state.index + 1 < state.queue.size
            "@hasPrev", "@prev" -> state.index > 0
            else -> when {
                c.startsWith("@") -> false // one Shiny doesn't know yet: off
                c.contains("!=") -> c.substringBefore("!=").trim().let { settings[it] } != c.substringAfter("!=").trim()
                c.contains("=") -> c.substringBefore("=").trim().let { settings[it] } == c.substringAfter("=").trim()
                else -> truthy(settings[c])
            }
        }
    }

    fun fill(text: String): String = Regex("""\{([${'$'}A-Za-z0-9]+)\}""").replace(text) { m -> value(m.groupValues[1]) }

    private fun value(key: String): String {
        if (key.startsWith("$")) return settings[key.substring(1)] ?: "–"
        val (name, _) = splitTitle(track.title)
        fun around(offset: Int): Track? = state.queue.getOrNull(state.index + offset)
        Regex("""^next(\d*)(Artist|Length)?$""").find(key)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: 1
            val t = around(n.coerceIn(1, 10)) ?: return "–"
            return when (m.groupValues[2]) { "Artist" -> t.artistLine; "Length" -> clock(t.durationMs ?: 0); else -> splitTitle(t.title).first }
        }
        Regex("""^prev(Artist|Length)?$""").find(key)?.let { m ->
            val t = around(-1) ?: return "–"
            return when (m.groupValues[1]) { "Artist" -> t.artistLine; "Length" -> clock(t.durationMs ?: 0); else -> splitTitle(t.title).first }
        }
        return when (key) {
            "title" -> name
            "artist" -> track.artistLine
            "album" -> track.album?.title.orEmpty()
            "year" -> track.year?.toString() ?: "–"
            "line" -> lineText(line)
            "prevLine" -> lineText(line - 1)
            "nextLine" -> lineText(line + 1)
            "elapsed" -> clock(position)
            "remaining" -> "−" + clock((duration - position).coerceAtLeast(0))
            "length" -> clock(duration)
            "percent" -> (position * 100 / duration.coerceAtLeast(1)).coerceIn(0, 100).toString()
            "queue" -> "${state.index + 1} / ${state.queue.size}"
            "queuePosition" -> (state.index + 1).toString()
            "queueSize" -> state.queue.size.toString()
            "queueLeft" -> (state.queue.size - state.index - 1).coerceAtLeast(0).toString()
            else -> "–"
        }
    }

    fun color(raw: String?, default: Color): Color {
        var s = raw?.trim() ?: return default
        if (s.startsWith("$")) {
            val own = settings[s.substring(1).substringBefore('|')]?.trim()
            s = if (own != null && (own.startsWith("#") || own in setOf("ink", "inkSoft", "played", "remaining", "chip", "cover", "accent"))) own
            else s.substringAfter('|', "").ifEmpty { return default }
        }
        return when (s) {
            "ink" -> Color.White
            "inkSoft" -> Color.White.copy(alpha = 0.7f)
            "played" -> lift(cover)
            "remaining" -> Color.White.copy(alpha = 0.25f)
            "chip" -> Color.White.copy(alpha = 0.12f)
            "cover" -> cover
            "accent" -> lift(cover)
            "none", "transparent" -> Color.Transparent
            else -> hex(s) ?: default
        }
    }

    fun picture(raw: String?): String? {
        val s = raw?.trim() ?: return null
        Regex("""^\{(prev|next(\d*))?[Cc]over\}$""").find(s)?.let { m ->
            val offset = when {
                m.groupValues[1] == "prev" -> -1
                m.groupValues[1].startsWith("next") -> (m.groupValues[2].toIntOrNull() ?: 1).coerceIn(1, 10)
                else -> 0
            }
            return state.queue.getOrNull(state.index + offset)?.artwork?.url(600)
        }
        return mod.asset(s)
    }
}

private fun lift(c: Color): Color {
    // The cover's colour, made light enough to read over a dark player.
    val l = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
    if (l >= 0.55f) return c
    val k = (0.55f - l) / (1f - l).coerceAtLeast(0.01f)
    return Color(c.red + (1 - c.red) * k, c.green + (1 - c.green) * k, c.blue + (1 - c.blue) * k)
}

internal fun hex(s: String): Color? {
    val h = s.removePrefix("#")
    val v = h.toLongOrNull(16) ?: return null
    return when (h.length) {
        3 -> Color(0xFF000000 or ((v shr 8 and 0xF) * 0x11 shl 16) or ((v shr 4 and 0xF) * 0x11 shl 8) or ((v and 0xF) * 0x11))
        6 -> Color(0xFF000000 or v)
        8 -> Color(v)
        else -> null
    }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

// Reading the manifest: forgiving ("12" and 12, "true" and true), every number kept in range.
internal fun JsonObject.num(key: String, min: Float, max: Float, default: Float): Float =
    (this[key] as? JsonPrimitive)?.let { it.floatOrNull ?: it.contentOrNull?.toFloatOrNull() }?.takeIf { !it.isNaN() }?.coerceIn(min, max) ?: default
internal fun JsonObject.numOrNull(key: String, min: Float, max: Float): Float? =
    (this[key] as? JsonPrimitive)?.let { it.floatOrNull ?: it.contentOrNull?.toFloatOrNull() }?.coerceIn(min, max)
internal fun JsonObject.bool(key: String, default: Boolean = false): Boolean =
    (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() } ?: default
internal fun JsonObject.blocks(key: String = "blocks"): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().take(40)
private fun JsonObject.colors(w: ModWorld): List<Color>? =
    (this["colors"] as? JsonArray)?.mapNotNull { it.prim() }?.take(6)?.map { w.color(it, Color.White) }?.takeIf { it.size >= 2 }

@Composable
fun NowPlayingMod(mod: PlayerMod, player: DragState, onClose: () -> Unit, menu: (@Composable () -> Unit)? = null) {
    val container = LocalContainer.current
    val actions = LocalActions.current
    val haptics = LocalHaptics.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by container.playback.state.collectAsStateWithLifecycle()
    val track = state.current ?: return
    val position by container.playback.position.collectAsStateWithLifecycle()
    val liked by container.library.isLiked(track.id).collectAsStateWithLifecycle(false)
    val lyricsLoad = rememberLyrics(track)
    val lyrics = (lyricsLoad as? Load.Ready)?.value
    val queueSheet = rememberDragState()
    val lyricsPane = rememberDragState(give = Pull.Give, flick = Pull.Flick)
    BackHandler(enabled = lyricsPane.visible) { lyricsPane.hide() }
    val screen = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    SideEffect { lyricsPane.travelPx = screen }
    val lyricsScroll = rememberSheetScroll(lyricsPane)
    val playing = state.isPlaying || state.status == PlaybackStatus.BUFFERING || state.status == PlaybackStatus.LOADING
    val landscape = LocalConfiguration.current.screenWidthDp > LocalConfiguration.current.screenHeightDp
    val insets = WindowInsets.systemBarsIgnoringVisibility.asPaddingValues()
    val p = mod.player

    // One clock for every loop: it runs while the music plays and holds still when it doesn't.
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            clock.floatValue += (now - last) / 1_000_000_000f
            last = now
        }
    }
    // The cover's main colour, from a few of its pixels.
    val tiny = rememberSoftArt(track.artwork, 8)
    val cover = remember(tiny) { tiny?.let(::average) ?: Color(0xFF3A3A44) }
    val fonts = remember(mod.id) { loadFonts(mod) }

    val act: (String) -> Unit = { name ->
        when (name) {
            "playPause", "play", "pause" -> actions.playback.toggle()
            "previous", "prev" -> { haptics.strong(); actions.playback.previous() }
            "next" -> { haptics.strong(); actions.playback.next() }
            "shuffle" -> actions.playback.setShuffle(!state.shuffle)
            "repeat" -> actions.playback.cycleRepeat()
            "forward" -> actions.playback.seekTo((position + 10_000).coerceAtMost(state.durationMs))
            "rewind", "back" -> actions.playback.seekTo((position - 10_000).coerceAtLeast(0))
            "like" -> scope.launch { container.library.setLiked(track, !liked) }
            "lyrics" -> lyricsPane.show()
            "queue" -> queueSheet.show()
            "close" -> onClose()
            "menu", "more" -> actions.openMenu(track)
            else -> if (name.startsWith("skip:")) name.removePrefix("skip:").toIntOrNull()?.let { actions.playback.skipTo(it) }
            else if (name.startsWith("link:https://")) runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(name.removePrefix("link:"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val bgWorld = ModWorld(mod, state, track, position, state.durationMs.coerceAtLeast(1), liked, playing, lyrics, cover, landscape, 0.dp, "center", fonts, clock, act, actions.playback::seekTo)
        Backgrounds(p["background"], bgWorld)
        val dim = p.num("dim", 0f, 0.9f, 0f)
        if (dim > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
        val pad = p.num("padding", 0f, 64f, 24f).dp
        val align = p.str("align") ?: "center"
        val scrolls = p.bool("scroll")
        Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding() + 12.dp)) {
            // The top line: close, the mod's own header blocks, and the menu.
            val headerWorld = bgWorld
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Key(Glyph.Down, "Cerrar", 24.dp, onClick = onClose)
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                    p.blocks("header").take(8).forEach { b -> RowItem(b, headerWorld) }
                }
                Key(Glyph.More, "Más", 24.dp) { actions.openMenu(track) }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = pad)) {
                val w = ModWorld(mod, state, track, position, state.durationMs.coerceAtLeast(1), liked, playing, lyrics, cover, landscape, maxWidth, align, fonts, clock, act, actions.playback::seekTo)
                Column(
                    Modifier.fillMaxSize().then(if (scrolls) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    horizontalAlignment = horizontal(align),
                ) {
                    p.blocks().forEach { b -> ColumnItem(b, w, scrolls) }
                }
            }
        }
        DragSheet(queueSheet) { QueueSheet(state) }
        menu?.invoke()
        if (lyricsPane.visible) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { translationY = (1f - lyricsPane.value.coerceIn(0f, 1f)) * screen }
                    .nestedScroll(lyricsScroll)
                    .dragsOpen(lyricsPane),
            ) { LyricsStage(track, lyricsPane) }
        }
    }
}

private fun average(bitmap: androidx.compose.ui.graphics.ImageBitmap): Color {
    val px = bitmap.toPixelMap()
    var r = 0f; var g = 0f; var b = 0f; var n = 0
    for (x in 0 until px.width) for (y in 0 until px.height) {
        val c = px[x, y]
        r += c.red; g += c.green; b += c.blue; n++
    }
    if (n == 0) return Color.Gray
    return Color(r / n, g / n, b / n)
}

private fun loadFonts(mod: PlayerMod): FontFamily? = runCatching {
    val font = mod.font ?: return null
    val regular = mod.file(font.str("regular")) ?: return null
    Typeface.createFromFile(regular) // a broken file throws here, and the player keeps Shiny's letters
    val bold = mod.file(font.str("bold"))?.takeIf { runCatching { Typeface.createFromFile(it) }.isSuccess }
    if (bold != null) FontFamily(
        androidx.compose.ui.text.font.Font(regular, FontWeight.Normal),
        androidx.compose.ui.text.font.Font(bold, FontWeight.Bold),
    ) else FontFamily(androidx.compose.ui.text.font.Font(regular, FontWeight.Normal))
}.getOrNull()

private fun horizontal(align: String?): Alignment.Horizontal = when (align) {
    "start", "left" -> Alignment.Start
    "end", "right" -> Alignment.End
    else -> Alignment.CenterHorizontally
}

private fun textAlign(align: String?): TextAlign = when (align) {
    "start", "left" -> TextAlign.Start
    "end", "right" -> TextAlign.End
    else -> TextAlign.Center
}

// ---------- Backgrounds ----------

@Composable
private fun Backgrounds(raw: JsonElement?, w: ModWorld) {
    val layers = when (raw) {
        is JsonArray -> raw.filterIsInstance<JsonObject>().take(4)
        is JsonObject -> listOf(raw)
        else -> listOf(JsonObject(mapOf("type" to JsonPrimitive("ambient"))))
    }
    layers.forEachIndexed { i, layer ->
        val opacity = if (i == 0) 1f else layer.num("opacity", 0f, 1f, 1f)
        Box(Modifier.fillMaxSize().alpha(opacity).then(Modifier.common(layer, w, enterable = false))) { Background(layer, w) }
    }
}

@Composable
private fun Background(b: JsonObject, w: ModWorld) {
    val art = w.track.artwork
    when (b.str("type")) {
        "blurredCover" -> {
            SoftArt(art, Modifier.fillMaxSize().alpha(0.75f), px = 40)
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f)))
        }
        "coverBlur" -> {
            val blur = b.num("blur", 0f, 80f, 40f)
            SoftArt(art, Modifier.fillMaxSize(), px = (64 - blur * 0.7f).toInt().coerceIn(8, 64))
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = b.num("dim", 0f, 0.9f, 0.25f))))
        }
        "darkGradient" -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(w.cover.copy(alpha = 0.55f).compositeOverBlack(), Color(0xFF0A0A0A), Color.Black))))
        "solid" -> Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0C)))
        "tones" -> {
            val split = (w.position.toFloat() / w.duration).coerceIn(0f, 1f)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to lift(w.cover).copy(alpha = 0.85f).compositeOverBlack(), split to w.cover.compositeOverBlack(), (split + 0.001f).coerceAtMost(1f) to Color(0xFF111114), 1f to Color(0xFF111114))))
        }
        "color" -> Box(Modifier.fillMaxSize().background(w.color(b.str("color"), Color.Black)))
        "gradient" -> Box(Modifier.fillMaxSize().background(Brush.verticalGradient(b.colors(w) ?: listOf(Color(0xFF222222), Color.Black))))
        "image" -> {
            val blur = b.num("blur", 0f, 60f, 0f)
            Picture(
                w.mod.asset(b.str("image")),
                1080,
                Modifier.fillMaxSize().then(if (blur > 0f) Modifier.blur(blur.dp) else Modifier),
                contentScale = ContentScale.Crop,
            )
        }
        "liveCover", "shader" -> {
            val fallback = b["fallback"] as? JsonObject
            if (fallback != null && fallback.str("type") !in setOf("liveCover", "shader")) Background(fallback, w)
            else Background(JsonObject(mapOf("type" to JsonPrimitive("blurredCover"))), w)
        }
        else -> {
            // ambient: the cover's colours, stretched big and drifting slowly.
            val drift = rememberInfiniteTransition(label = "ambient")
            val turn by drift.animateFloat(0f, 360f, infiniteRepeatable(tween(60_000, easing = LinearEasing)), label = "turn")
            SoftArt(art, Modifier.fillMaxSize().graphicsLayer { scaleX = 2.4f; scaleY = 2.4f; rotationZ = turn }, px = 6)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.15f), 1f to Color.Black.copy(alpha = 0.6f))))
        }
    }
}

private fun Color.compositeOverBlack(): Color = Color(red * alpha, green * alpha, blue * alpha)

// ---------- Layout ----------

private val Sharing = setOf("title", "artist", "album", "text", "time", "lyrics", "progress", "visualizer", "column", "bottomBar", "queue", "volume", "blur", "scroll")

@Composable
private fun ColumnScope.ColumnItem(raw: JsonObject, w: ModWorld, scrolls: Boolean) {
    val b = w.styled(raw)
    if (!w.holds(b.str("when"))) return
    val type = b.str("type")
    val slot = when {
        type == "space" && b.bool("grow") && !scrolls -> Modifier.weight(1f)
        type == "scroll" && b["height"] == null && !scrolls -> Modifier.weight(1f)
        else -> Modifier
    }
    Block(b, w, slot, inRow = false)
}

@Composable
private fun RowScope.RowItem(raw: JsonObject, w: ModWorld) {
    val b = w.styled(raw)
    if (!w.holds(b.str("when"))) return
    val type = b.str("type")
    val shares = when (type) {
        "space" -> b.bool("grow")
        "box", "shape", "image" -> b["width"] == null
        in Sharing -> !b.bool("wrap")
        else -> false
    }
    Block(b, w, if (shares) Modifier.weight(1f) else Modifier, inRow = true)
}

@Composable
private fun Block(b: JsonObject, w: ModWorld, slot: Modifier, inRow: Boolean) {
    val type = b.str("type") ?: return
    val m = slot.then(Modifier.common(b, w))
    when (type) {
        "space" -> {
            val size = b.num("size", 0f, 300f, 16f).dp
            Spacer(if (inRow) m.width(size) else m.height(size))
        }
        "cover" -> CoverBlock(b, w, m)
        "title" -> Words(b, w, m, splitTitle(w.track.title).first, 24f, "bold", "ink", 2)
        "artist" -> Words(b, w, m, w.track.artistLine, 16f, "medium", "inkSoft", 1)
        "album" -> Words(b, w, m, w.track.album?.title.orEmpty(), 14f, "medium", "inkSoft", 1)
        "text" -> Words(b, w, m, w.fill(b.str("text").orEmpty().take(200)), 14f, "medium", "inkSoft", 2)
        "time" -> Words(
            b, w, m,
            when (b.str("show")) { "remaining" -> "−" + clock((w.duration - w.position).coerceAtLeast(0)); "length" -> clock(w.duration); else -> clock(w.position) },
            13f, "semibold", "inkSoft", 1,
        )
        "lyrics" -> LyricsBlock(b, w, m)
        "progress" -> Progress(b, w, m)
        "controls" -> Controls(b, w, m)
        "bottomBar" -> BottomBar(b, w, m)
        "queue" -> QueueBlock(b, w, m)
        "volume" -> Volume(b, w, m)
        "button" -> ButtonBlock(b, w, m)
        "image" -> ImageBlock(b, w, m)
        "shape" -> ShapeBlock(b, w, m)
        "path" -> PathBlock(b, w, m)
        "blur" -> BlurBlock(b, w, m)
        "visualizer" -> Visualizer(b, w, m)
        "row" -> Row(
            m.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(b.num("gap", 0f, 80f, 12f).dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { b.blocks().forEach { RowItem(it, w) } }
        "column" -> Column(
            m.then(if (inRow) Modifier else Modifier.fillMaxWidth()),
            verticalArrangement = Arrangement.spacedBy(b.num("gap", 0f, 80f, 12f).dp),
            horizontalAlignment = horizontal(b.str("align") ?: w.align),
        ) { b.blocks().forEach { ColumnItem(it, w, scrolls = false) } }
        "stack" -> Box(
            m.fillMaxWidth().then(b.numOrNull("height", 8f, 800f)?.let { Modifier.height(it.dp) } ?: Modifier),
            contentAlignment = when (b.str("align")) { "top" -> Alignment.TopCenter; "bottom" -> Alignment.BottomCenter; "start" -> Alignment.CenterStart; "end" -> Alignment.CenterEnd; else -> Alignment.Center },
        ) {
            b.blocks().forEach { raw ->
                val child = w.styled(raw)
                if (w.holds(child.str("when"))) {
                    // A column, row or panel without a height of its own takes the stack's whole height, so its growing spaces push.
                    val fills = child.str("type") in setOf("column", "row") || (child.str("type") in setOf("box", "card") && child["height"] == null && child.blocks().isNotEmpty())
                    Block(child, w, if (fills) Modifier.matchParentSize() else Modifier, inRow = false)
                }
            }
        }
        "box", "card" -> Panel(b, w, m, inRow)
        "gradient" -> ShapeBlock(b, w, m)
        "scroll" -> {
            val height = b.numOrNull("height", 40f, 1200f)
            val gap = b.num("gap", 0f, 80f, 12f).dp
            if (b.str("direction") == "row") Row(
                m.fillMaxWidth().then(height?.let { Modifier.height(it.dp) } ?: Modifier).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalAlignment = Alignment.CenterVertically,
            ) { b.blocks().forEach { raw -> val child = w.styled(raw); if (w.holds(child.str("when"))) Block(child, w, Modifier, inRow = true) } }
            else Column(
                m.fillMaxWidth().then(height?.let { Modifier.height(it.dp) } ?: Modifier).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(gap),
                horizontalAlignment = horizontal(w.align),
            ) { b.blocks().forEach { ColumnItem(it, w, scrolls = true) } }
        }
        else -> Unit // shader, surface, or one Shiny doesn't know yet: skipped
    }
}

// ---------- What every block takes: nudges, states, loops and an entrance ----------

private class Pose(val x: Float = 0f, val y: Float = 0f, val rotate: Float = 0f, val scale: Float = 1f, val opacity: Float = 1f, val blur: Float = 0f)

private fun pose(o: JsonObject, base: Pose? = null): Pose = Pose(
    x = o.num("x", -400f, 400f, 0f) + (base?.x ?: 0f),
    y = o.num("y", -400f, 400f, 0f) + (base?.y ?: 0f),
    rotate = o.num("rotate", -180f, 180f, 0f) + (base?.rotate ?: 0f),
    scale = o.num("scale", 0f, 5f, 1f) * (base?.scale ?: 1f),
    opacity = o.num("opacity", 0f, 1f, 1f) * (base?.opacity ?: 1f),
    blur = o.num("blur", 0f, 60f, 0f) + (base?.blur ?: 0f),
)

private fun transition(raw: JsonElement?): AnimationSpec<Float> {
    val prim = raw as? JsonPrimitive
    if (prim?.contentOrNull == "spring") return spring(dampingRatio = 0.6f, stiffness = 260f)
    prim?.floatOrNull?.let { return if (it <= 0f) snap() else tween(it.toInt().coerceAtMost(5000), easing = FastOutSlowInEasing) }
    val o = raw as? JsonObject ?: return tween(350, easing = FastOutSlowInEasing)
    val duration = o.num("duration", 0f, 5000f, 350f).toInt()
    val easing = when (o.str("easing")) {
        "linear" -> LinearEasing
        "back" -> CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
        "in" -> CubicBezierEasing(0.4f, 0f, 1f, 1f)
        "out" -> CubicBezierEasing(0f, 0f, 0.2f, 1f)
        else -> FastOutSlowInEasing
    }
    return if (duration == 0) snap() else tween(duration, easing = easing)
}

private class Frame(val at: Float, val props: Map<String, Float>, val easing: androidx.compose.animation.core.Easing?)

private val Rest = mapOf("x" to 0f, "y" to 0f, "scale" to 1f, "scaleX" to 1f, "scaleY" to 1f, "rotate" to 0f, "opacity" to 1f)

private fun easing(name: String?): androidx.compose.animation.core.Easing? = when (name?.trim()) {
    null -> null
    "linear" -> LinearEasing
    "ease" -> CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
    "easeIn" -> CubicBezierEasing(0.42f, 0f, 1f, 1f)
    "easeOut" -> CubicBezierEasing(0f, 0f, 0.58f, 1f)
    "easeInOut" -> CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
    "back" -> CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
    "anticipate" -> CubicBezierEasing(0.36f, 0f, 0.66f, -0.56f)
    else -> Regex("""cubic-bezier\(([^)]+)\)""").find(name)?.groupValues?.get(1)?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }
        ?.takeIf { it.size == 4 }?.let { CubicBezierEasing(it[0], it[1], it[2], it[3]) } ?: FastOutSlowInEasing
}

/** Keyframes by name (from player.keyframes) or written in place: css style ("from", "50%", "to") or a list with "at". */
private fun frames(raw: JsonElement?, w: ModWorld): List<Frame>? {
    val src = when (raw) {
        is JsonPrimitive -> raw.contentOrNull?.let { w.keyframes?.get(it) }
        else -> raw
    }
    fun props(o: JsonObject) = o.entries.mapNotNull { (k, v) -> if (k in Rest) (v as? JsonPrimitive)?.let { it.floatOrNull ?: it.contentOrNull?.toFloatOrNull() }?.let { k to it } else null }.toMap()
    val list = when (src) {
        is JsonObject -> src.entries.mapNotNull { (k, v) ->
            val at = when (k.trim()) { "from" -> 0f; "to" -> 1f; else -> k.trim().removeSuffix("%").toFloatOrNull()?.div(100f) } ?: return@mapNotNull null
            (v as? JsonObject)?.let { Frame(at.coerceIn(0f, 1f), props(it), easing(it.str("easing"))) }
        }
        is JsonArray -> src.filterIsInstance<JsonObject>().map { o ->
            val at = o.num("at", 0f, 100f, 0f).let { if (it > 1f) it / 100f else it }
            Frame(at, props(o), easing(o.str("easing")))
        }
        else -> null
    }?.sortedBy { it.at }?.take(24)
    return list?.takeIf { it.isNotEmpty() }
}

/** The pose [frames] give at [t] (0 to 1): each property between the frames around it, at rest where none says. */
private fun sample(frames: List<Frame>, t: Float, fallback: androidx.compose.animation.core.Easing?): Map<String, Float> =
    Rest.mapValues { (key, rest) ->
        val have = frames.filter { key in it.props }
        if (have.isEmpty()) return@mapValues rest
        val withEnds = buildList {
            if (have.first().at > 0f) add(Frame(0f, mapOf(key to rest), null))
            addAll(have)
            if (have.last().at < 1f) add(Frame(1f, mapOf(key to rest), null))
        }
        val i = withEnds.indexOfLast { it.at <= t }.coerceAtLeast(0)
        val a = withEnds[i]
        val b = withEnds.getOrNull(i + 1) ?: return@mapValues a.props[key] ?: rest
        val span = (b.at - a.at).takeIf { it > 0f } ?: return@mapValues b.props[key] ?: rest
        val k = ((t - a.at) / span).coerceIn(0f, 1f)
        val eased = (a.easing ?: fallback ?: FastOutSlowInEasing).transform(k)
        val from = a.props[key] ?: rest
        val to = b.props[key] ?: rest
        from + (to - from) * eased
    }

private class Loop(
    val type: String, val speed: Float, val amount: Float,
    val frames: List<Frame>? = null, val duration: Float = 2000f, val delay: Float = 0f,
    val repeat: String = "loop", val clock: String = "time", val easing: androidx.compose.animation.core.Easing? = null,
)

private fun loops(raw: JsonElement?, w: ModWorld): List<Loop> {
    val items = when (raw) { is JsonArray -> raw.take(4); null -> emptyList(); else -> listOf(raw) }
    return items.mapNotNull { e ->
        when (e) {
            is JsonPrimitive -> e.contentOrNull?.let { name ->
                frames(e, w)?.let { Loop("keyframes", 1f, 1f, it) } ?: Loop(name, 1f, 1f)
            }
            is JsonObject -> if (e["keyframes"] != null) frames(e["keyframes"], w)?.let {
                Loop(
                    "keyframes", 1f, 1f, it,
                    duration = e.num("duration", 50f, 120000f, 2000f), delay = e.num("delay", 0f, 60000f, 0f),
                    repeat = e.str("repeat") ?: "loop", clock = e.str("clock") ?: "time", easing = easing(e.str("easing")),
                )
            } else e.str("type")?.let { Loop(it, e.num("speed", 0.1f, 4f, 1f), e.num("amount", 0f, 3f, 1f)) }
            else -> null
        }
    }
}

/** How far through a keyframe loop is, from its clock. */
private fun phase(l: Loop, w: ModWorld, seconds: Float): Float = when (l.clock) {
    "progress" -> (w.position.toFloat() / w.duration).coerceIn(0f, 1f)
    "level", "bass", "mid", "treble" -> max(0f, sin(seconds * 2 * PI.toFloat() * 2f)).pow(4) // Shiny doesn't hear the music: a steady beat stands in
    "line", "word" -> w.lyrics?.synced?.let { lines ->
        val i = w.line
        val start = lines.getOrNull(i)?.startMs ?: return@let 0f
        val end = lines.getOrNull(i + 1)?.startMs ?: (start + 4000)
        ((w.position - start).toFloat() / (end - start).coerceAtLeast(1)).coerceIn(0f, 1f)
    } ?: 0f
    else -> {
        val ms = seconds * 1000f - l.delay
        if (ms <= 0f) 0f else {
            val r = ms / l.duration
            when (l.repeat) {
                "once" -> r.coerceAtMost(1f)
                "pingpong" -> (r % 2f).let { if (it > 1f) 2f - it else it }
                else -> r % 1f
            }
        }
    }
}

@Composable
private fun Modifier.common(b: JsonObject, w: ModWorld, enterable: Boolean = true): Modifier {
    val base = pose(b)
    // States: poses that hold while their condition does, adding up.
    var target = base
    when (val states = b["states"]) {
        is JsonObject -> states.entries.take(8).forEach { (cond, v) -> if (v is JsonObject && w.holds(cond)) target = pose(v, target) }
        is JsonArray -> states.take(8).filterIsInstance<JsonObject>().forEach { v -> if (w.holds(v.str("when"))) target = pose(v, target) }
        else -> Unit
    }
    val spec = remember(b["transition"]) { transition(b["transition"]) }
    val x by animateFloatAsState(target.x, spec, label = "x")
    val y by animateFloatAsState(target.y, spec, label = "y")
    val rotate by animateFloatAsState(target.rotate, spec, label = "rotate")
    val scale by animateFloatAsState(target.scale, spec, label = "scale")
    val opacity by animateFloatAsState(target.opacity, spec, label = "opacity")
    val blur by animateFloatAsState(target.blur, spec, label = "blur")
    val loops = remember(b["animate"], w.mod.id) { loops(b["animate"], w) }

    // The entrance, when the player opens (and for every song with "on": "song"); an "on" song animation plays the same way.
    val onSong = (b["on"] as? JsonObject)?.get("song")
    val enter = if (enterable) (b["enter"] ?: onSong) else null
    val enterObj = enter as? JsonObject
    val enterFrames = remember(enter, w.mod.id) {
        when {
            enterObj?.get("keyframes") != null -> frames(enterObj["keyframes"], w)
            enter is JsonPrimitive -> frames(enter, w)
            else -> null
        }
    }
    val enterType = when {
        enterFrames != null -> "keyframes"
        enter is JsonPrimitive -> enter.contentOrNull
        else -> enterObj?.str("type")
    }
    val again = enterObj?.str("on") == "song" || (b["enter"] == null && onSong != null)
    val progress = remember { Animatable(if (enterType == null) 1f else 0f) }
    LaunchedEffect(enterType, if (again) w.track.id else Unit) {
        if (enterType == null) return@LaunchedEffect
        progress.snapTo(0f)
        delay(enterObj?.num("delay", 0f, 3000f, 0f)?.toLong() ?: 0L)
        val ms = enterObj?.num("duration", 50f, 3000f, if (enterFrames != null) 600f else 450f)?.toInt() ?: if (enterFrames != null) 600 else 450
        progress.animateTo(1f, tween(ms, easing = if (enterFrames != null) LinearEasing else CubicBezierEasing(0.2f, 0f, 0f, 1f)))
    }
    val enterEasing = remember(enterObj) { easing(enterObj?.str("easing")) }
    val origin = origin(b)
    val density = LocalDensity.current.density
    return this
        .graphicsLayer {
            val t = w.clock.value
            var tx = x * density
            var ty = y * density
            var rot = rotate
            var sx = scale
            var sy = scale
            var a = opacity
            for (l in loops) {
                val k = t * l.speed
                val amt = l.amount
                when (l.type) {
                    "keyframes" -> {
                        val f = sample(l.frames!!, phase(l, w, t), l.easing)
                        tx += f.getValue("x") * density; ty += f.getValue("y") * density; rot += f.getValue("rotate")
                        sx *= f.getValue("scale") * f.getValue("scaleX"); sy *= f.getValue("scale") * f.getValue("scaleY")
                        a *= f.getValue("opacity")
                    }
                    "float" -> ty += sin(k * 2 * PI.toFloat() / 3f) * 6f * density * amt
                    "sway" -> rot += sin(k * 2 * PI.toFloat() / 4f) * 4f * amt
                    "breathe" -> { val g = 1f + 0.03f * amt * sin(k * 2 * PI.toFloat() / 4f); sx *= g; sy *= g }
                    "pulse" -> a *= 1f - 0.25f * amt * (0.5f + 0.5f * sin(k * 2 * PI.toFloat() / 2.5f))
                    "spin" -> rot += k * 36f * amt
                    "beat" -> { val g = 1f + 0.045f * amt * max(0f, sin(k * 2 * PI.toFloat() * 2f)).pow(6); sx *= g; sy *= g }
                    "shake" -> tx += sin(k * 2 * PI.toFloat() * 9f) * 1.6f * density * amt * max(0f, sin(k * 2 * PI.toFloat() * 2f)).pow(4)
                    "drift" -> { tx += sin(k * 2 * PI.toFloat() / 20f) * 24f * density * amt; ty += cos(k * 2 * PI.toFloat() / 26f) * 18f * density * amt; sx *= 1.12f; sy *= 1.12f }
                    "zoom" -> { val g = 1.08f + 0.06f * amt * sin(k * 2 * PI.toFloat() / 24f); sx *= g; sy *= g }
                }
            }
            val e = progress.value
            if (enterType != null && e < 1f) {
                if (enterFrames != null) {
                    val f = sample(enterFrames, e, enterEasing)
                    tx += f.getValue("x") * density; ty += f.getValue("y") * density; rot += f.getValue("rotate")
                    sx *= f.getValue("scale") * f.getValue("scaleX"); sy *= f.getValue("scale") * f.getValue("scaleY")
                    a *= f.getValue("opacity")
                } else {
                    val left = 1f - e
                    when (enterType) {
                        "rise" -> ty += 24f * density * left
                        "drop" -> ty -= 24f * density * left
                        "zoom" -> { sx *= 1f - 0.15f * left; sy *= 1f - 0.15f * left }
                        "slideStart" -> tx -= 40f * density * left
                        "slideEnd" -> tx += 40f * density * left
                    }
                    a *= e
                }
            }
            translationX = tx
            translationY = ty
            rotationZ = rot
            scaleX = sx
            scaleY = sy
            alpha = a.coerceIn(0f, 1f)
            transformOrigin = origin
        }
        .then(if (blur > 0.5f && Build.VERSION.SDK_INT >= 31) Modifier.blur(blur.dp) else Modifier)
}

private fun origin(b: JsonObject): TransformOrigin {
    val ox = b.numOrNull("originX", 0f, 1f)
    val oy = b.numOrNull("originY", 0f, 1f)
    val words = b.str("origin")?.lowercase()?.split(' ').orEmpty()
    val x = ox ?: when { "left" in words || "start" in words -> 0f; "right" in words || "end" in words -> 1f; else -> 0.5f }
    val y = oy ?: when { "top" in words -> 0f; "bottom" in words -> 1f; else -> 0.5f }
    return TransformOrigin(x, y)
}

// ---------- The song ----------

private fun weight(name: String?): FontWeight = when (name) {
    "thin" -> FontWeight.Thin
    "light" -> FontWeight.Light
    "normal", "regular" -> FontWeight.Normal
    "medium" -> FontWeight.Medium
    "semibold" -> FontWeight.SemiBold
    "bold" -> FontWeight.Bold
    "black" -> FontWeight.Black
    else -> FontWeight.Normal
}

private fun textStyle(b: JsonObject, w: ModWorld, size: Float, weight: String, color: String): TextStyle {
    val s = b.num("size", 8f, 72f, size)
    return TextStyle(
        fontSize = s.sp,
        lineHeight = (s * 1.22f).sp,
        fontWeight = weight(b.str("weight") ?: weight),
        color = w.color(b.str("color") ?: color, Color.White),
        letterSpacing = b.num("spacing", -0.1f, 1f, 0f).em,
        textAlign = textAlign(b.str("align") ?: w.align),
        fontFamily = w.fonts,
    )
}

@Composable
private fun Words(b: JsonObject, w: ModWorld, m: Modifier, text: String, size: Float, weight: String, color: String, lines: Int) {
    val shown = if (b.bool("upper")) text.uppercase() else text
    BasicText(
        shown,
        style = textStyle(b, w, size, weight, color),
        maxLines = b.num("lines", 1f, 4f, lines.toFloat()).toInt(),
        overflow = TextOverflow.Ellipsis,
        modifier = if (b.bool("wrap")) m else m.fillMaxWidth(),
    )
}

@Composable
private fun CoverBlock(b: JsonObject, w: ModWorld, m: Modifier) {
    val aspect = when (val a = b["aspect"]) {
        is JsonPrimitive -> a.contentOrNull?.let { s ->
            if (':' in s) s.split(':').let { (it[0].toFloatOrNull() ?: 1f) / (it.getOrNull(1)?.toFloatOrNull() ?: 1f) } else s.toFloatOrNull()
        }?.coerceIn(0.25f, 4f) ?: 1f
        else -> 1f
    }
    val bw = b.numOrNull("width", 16f, 600f)
    val bh = b.numOrNull("height", 16f, 800f)
    val width: Dp
    val height: Dp
    when {
        bw != null && bh != null -> { width = bw.dp; height = bh.dp }
        bw != null -> { width = bw.dp; height = (bw / aspect).dp }
        bh != null -> { height = bh.dp; width = (bh * aspect).dp }
        else -> { width = w.width * b.num("size", 0.1f, 1f, 0.8f); height = width / aspect }
    }
    val corner = b.num("corner", 0f, 80f, 18f).dp
    val shape: Shape = when (b.str("shape")) {
        "circle" -> if (aspect == 1f) CircleShape else RoundedCornerShape(50)
        "square" -> RectangleShape
        else -> RoundedCornerShape(corner)
    }
    val spins = b.bool("spin")
    val speed = b.num("spinSpeed", 0.1f, 4f, 1f)
    val fit = if (b.str("fit") == "fit") ContentScale.Fit else ContentScale.Crop
    var dragged by remember { mutableFloatStateOf(0f) }
    Box(
        m.size(width, height)
            .pointerInput(Unit) { detectTapGestures { w.act("playPause") } }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        if (dragged > 80f * density) w.act("previous") else if (dragged < -80f * density) w.act("next")
                        dragged = 0f
                    },
                    onDragCancel = { dragged = 0f },
                ) { change, dx -> change.consume(); dragged += dx }
            }
            .graphicsLayer { translationX = dragged * 0.5f },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { if (spins) rotationZ = w.clock.value * 51f * speed }
                .then(if (b.bool("shadow")) Modifier.shadow(24.dp, shape) else Modifier)
                .clip(shape)
                .background(Color(0xFF1A1A1A)),
        ) {
            Picture(w.track.artwork.url(900), 900, Modifier.fillMaxSize(), contentScale = fit)
        }
        b.str("frame")?.let { frame -> Picture(w.mod.asset(frame), 900, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    }
}

@Composable
private fun LyricsBlock(b: JsonObject, w: ModWorld, m: Modifier) {
    val line = w.line
    if (b.str("style") == "flow") {
        val height = b.num("height", 16f, 600f, 72f).dp
        val size = b.num("size", 8f, 60f, 14f)
        val active = w.color(b.str("active"), Color.White)
        val prefix = b.str("prefix")?.take(8).orEmpty()
        Column(m.fillMaxWidth().height(height), verticalArrangement = Arrangement.Center, horizontalAlignment = horizontal(b.str("align") ?: w.align)) {
            for (i in (line - 1)..(line + 1)) {
                val text = w.lineText(i)
                if (text.isBlank()) continue
                val now = i == line
                BasicText(
                    (if (now) prefix else "") + text,
                    style = TextStyle(fontSize = size.sp, fontFamily = w.fonts, color = if (now) active else Color.White.copy(alpha = 0.4f), textAlign = textAlign(b.str("align") ?: w.align), fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }
    val height = b.num("height", 60f, 800f, 160f).dp
    val size = b.num("size", 14f, 60f, 28f)
    val text = w.lineText(line).ifBlank { if (w.lyrics?.synced.isNullOrEmpty()) "" else "♪" }
    Box(m.fillMaxWidth().height(height).quietClick { w.act("lyrics") }, contentAlignment = Alignment.Center) {
        BasicText(
            text,
            style = TextStyle(fontSize = size.sp, lineHeight = (size * 1.2f).sp, fontWeight = FontWeight.Bold, fontFamily = w.fonts, color = w.color(b.str("color"), Color.White), textAlign = textAlign(b.str("align") ?: w.align)),
            maxLines = 4, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---------- Controls ----------

@Composable
private fun Bar(style: String?, value: Float, color: Color, track: Color, held: Boolean, modifier: Modifier) {
    Canvas(modifier.fillMaxWidth().height(24.dp)) {
        val y = size.height / 2
        val x = size.width * value
        when (style) {
            "thick", "pill" -> {
                val t = (if (style == "pill") 12 else if (held) 9 else 6).dp.toPx()
                drawLine(track, Offset(t / 2, y), Offset(size.width - t / 2, y), strokeWidth = t, cap = StrokeCap.Round)
                if (x > 0f) drawLine(color, Offset(t / 2, y), Offset(x.coerceAtLeast(t / 2), y), strokeWidth = t, cap = StrokeCap.Round)
            }
            else -> {
                val t = 3.dp.toPx()
                drawLine(track, Offset(0f, y), Offset(size.width, y), strokeWidth = t, cap = StrokeCap.Round)
                drawLine(color, Offset(0f, y), Offset(x, y), strokeWidth = t, cap = StrokeCap.Round)
                drawCircle(color, radius = (if (held) 7 else 5).dp.toPx(), center = Offset(x, y))
            }
        }
    }
}

@Composable
private fun Progress(b: JsonObject, w: ModWorld, m: Modifier) {
    var drag by remember { mutableFloatStateOf(-1f) }
    val shown = if (drag >= 0f) drag else (w.position.toFloat() / w.duration).coerceIn(0f, 1f)
    val color = w.color(b.str("color"), Color.White)
    val track = w.color(b.str("track") ?: "chip", Color.White.copy(alpha = 0.2f))
    val seeks = b.bool("seek", true)
    Column(m.fillMaxWidth()) {
        Bar(
            b.str("style"), shown, color, track, drag >= 0f,
            if (!seeks) Modifier else Modifier
                .pointerInput(w.duration) { detectTapGestures { at -> w.seek((at.x / size.width * w.duration).toLong()) } }
                .pointerInput(w.duration) {
                    detectHorizontalDragGestures(
                        onDragStart = { at -> drag = (at.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { w.seek((drag * w.duration).toLong()); drag = -1f },
                        onDragCancel = { drag = -1f },
                    ) { change, _ -> change.consume(); drag = (change.position.x / size.width).coerceIn(0f, 1f) }
                },
        )
        if (b.bool("times", true)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val style = TextStyle(fontSize = 12.sp, color = Color.White.copy(alpha = 0.65f), fontFamily = w.fonts)
            BasicText(clock((shown * w.duration).toLong()), style = style)
            BasicText("−" + clock((w.duration - (shown * w.duration).toLong()).coerceAtLeast(0)), style = style)
        }
    }
}

@Composable
private fun Controls(b: JsonObject, w: ModWorld, m: Modifier) {
    val size = b.num("size", 28f, 96f, 48f)
    val plain = b.str("style") == "plain"
    val fill = w.color(b.str("color"), Color.White)
    val icon = w.color(b.str("icon"), if (plain) Color.White else Color.Black)
    val playing = w.playing
    Row(m.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        Round(Glyph.Previous, "Anterior", size * 0.78f, if (plain) Color.Transparent else Color.White.copy(alpha = 0.12f), if (plain) icon else Color.White) { w.act("previous") }
        Round(if (playing) Glyph.Pause else Glyph.Play, if (playing) "Pausar" else "Reproducir", size * (if (plain) 1.2f else 1.3f), if (plain) Color.Transparent else fill, icon) { w.act("playPause") }
        Round(Glyph.Next, "Siguiente", size * 0.78f, if (plain) Color.Transparent else Color.White.copy(alpha = 0.12f), if (plain) icon else Color.White) { w.act("next") }
    }
}

@Composable
private fun Round(glyph: Glyph, label: String, size: Float, fill: Color, tint: Color, image: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp)
            .semantics { role = Role.Button; contentDescription = label }
            .clip(CircleShape)
            .background(fill)
            .quietClick(onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) Picture(image, 256, Modifier.size((size * 0.55f).dp), contentScale = ContentScale.Fit, colorFilter = null)
        else Icon(glyph, size = (size * 0.46f).dp, color = tint)
    }
}

private fun glyphFor(action: String, w: ModWorld): Pair<Glyph, Boolean> = when (action) {
    "playPause", "play", "pause" -> (if (w.playing) Glyph.Pause else Glyph.Play) to false
    "previous", "prev", "rewind", "back" -> Glyph.Previous to false
    "next", "forward" -> Glyph.Next to false
    "shuffle" -> Glyph.Shuffle to w.state.shuffle
    "repeat" -> (if (w.state.repeat == RepeatMode.ONE) Glyph.RepeatOne else Glyph.Repeat) to (w.state.repeat != RepeatMode.OFF)
    "like" -> (if (w.liked) Glyph.HeartFilled else Glyph.Heart) to w.liked
    "lyrics" -> Glyph.Lyrics to false
    "queue" -> Glyph.Queue to false
    "close" -> Glyph.Down to false
    "share" -> Glyph.Share to false
    else -> Glyph.More to false
}

private fun caller(b: JsonObject): String? = b.str("action") ?: b.str("link")?.takeIf { it.startsWith("https://") }?.let { "link:$it" }

@Composable
private fun ButtonBlock(b: JsonObject, w: ModWorld, m: Modifier) {
    val action = caller(b) ?: return
    val (glyph, on) = glyphFor(action, w)
    val size = b.num("size", 24f, 96f, 44f)
    val image = (if (on) b.str("imageOn") else null) ?: b.str("image")
    Box(m) {
        Round(
            glyph, action, size,
            w.color(b.str("fill") ?: "chip", Color.White.copy(alpha = 0.12f)),
            w.color(b.str("color"), Color.White).let { if (on || b.str("color") != null) it else it.copy(alpha = 0.85f) },
            image = image?.let { w.mod.asset(it) },
        ) { w.act(action) }
    }
}

@Composable
private fun BottomBar(b: JsonObject, w: ModWorld, m: Modifier) {
    val pills = b.str("style") == "pills" || b.str("style") == "volume"
    val height = b.num("height", 36f, 160f, if (pills) 48f else 76f).dp
    val corner = RoundedCornerShape(b.num("corner", 0f, 80f, 22f).dp)
    val ink = w.color(b.str("color"), Color.White)
    val fill = b.colors(w)?.let { Brush.verticalGradient(it) } ?: Brush.linearGradient(listOf(w.color(b.str("fill"), Color.White.copy(alpha = 0.1f)), w.color(b.str("fill"), Color.White.copy(alpha = 0.1f))))
    Row(m.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(b.num("gap", 0f, 40f, 10f).dp)) {
        val next = w.state.queue.getOrNull(w.state.index + 1)
        Row(Modifier.weight(1f).height(height).clip(corner).background(fill).quietClick { w.act("lyrics") }.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Glyph.Lyrics, size = 18.dp, color = ink)
            Spacer(Modifier.width(10.dp))
            BasicText(if (pills) "Letra" else w.lineText(w.line).ifBlank { "Letra" }, style = TextStyle(fontSize = 13.sp, color = ink, fontFamily = w.fonts), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.weight(1f).height(height).clip(corner).background(fill).quietClick { w.act("queue") }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!pills && next != null) {
                Picture(next.artwork.url(120), 120, Modifier.size(height * 0.55f).clip(RoundedCornerShape(8.dp)))
                Spacer(Modifier.width(10.dp))
            } else {
                Icon(Glyph.Queue, size = 18.dp, color = ink)
                Spacer(Modifier.width(10.dp))
            }
            BasicText(if (pills || next == null) "A continuación" else splitTitle(next.title).first, style = TextStyle(fontSize = 13.sp, color = ink, fontFamily = w.fonts), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun QueueBlock(b: JsonObject, w: ModWorld, m: Modifier) {
    val limit = b.num("limit", 1f, 20f, 4f).toInt()
    val upcoming = w.state.queue.withIndex().drop(w.state.index + 1).take(limit)
    val coverSize = b.num("coverSize", 24f, 72f, 40f).dp
    val corner = RoundedCornerShape(b.num("corner", 0f, 36f, 10f).dp)
    val style = textStyle(b, w, 14f, "semibold", "ink").copy(textAlign = TextAlign.Start)
    val soft = style.copy(fontSize = style.fontSize * 0.85f, fontWeight = FontWeight.Normal, color = w.color(b.str("artistColor") ?: "inkSoft", Color.White))
    val height = b.numOrNull("height", 60f, 600f)
    Column(
        m.fillMaxWidth().then(height?.let { Modifier.height(it.dp).verticalScroll(rememberScrollState()) } ?: Modifier),
        verticalArrangement = Arrangement.spacedBy(b.num("gap", 0f, 32f, 10f).dp),
    ) {
        if (upcoming.isEmpty()) BasicText(b.str("empty") ?: "No hay nada a continuación", style = soft)
        upcoming.forEachIndexed { n, (i, t) ->
            Row(
                Modifier.fillMaxWidth().quietClick {
                    when (b.str("tap")) { "queue" -> w.act("queue"); "none" -> Unit; else -> w.act("skip:$i") }
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (b.bool("numbers")) { BasicText("${n + 1}", style = soft); Spacer(Modifier.width(10.dp)) }
                if (b.bool("covers", true)) { Picture(t.artwork.url(120), 120, Modifier.size(coverSize).clip(corner)); Spacer(Modifier.width(12.dp)) }
                Column(Modifier.weight(1f)) {
                    BasicText(splitTitle(t.title).first, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(t.artistLine, style = soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (b.bool("times")) BasicText(clock(t.durationMs ?: 0), style = soft)
            }
        }
    }
}

@Composable
private fun Volume(b: JsonObject, w: ModWorld, m: Modifier) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVol = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember { mutableIntStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    var drag by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(Unit) { while (true) { if (drag < 0f) level = audio.getStreamVolume(AudioManager.STREAM_MUSIC); delay(1000) } }
    fun set(f: Float) {
        val v = (f * maxVol).toInt().coerceIn(0, maxVol)
        if (v != level) { level = v; audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) }
    }
    val color = w.color(b.str("color"), Color.White)
    val icons = b.bool("icons", true)
    Row(m.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (icons) BasicText("🔈", style = TextStyle(fontSize = 13.sp, color = color))
        Bar(
            b.str("style"), if (drag >= 0f) drag else level.toFloat() / maxVol, color, w.color(b.str("track") ?: "chip", Color.White.copy(alpha = 0.2f)), drag >= 0f,
            Modifier.weight(1f).padding(horizontal = 8.dp)
                .pointerInput(Unit) { detectTapGestures { at -> set(at.x / size.width) } }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { at -> drag = (at.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = { drag = -1f },
                        onDragCancel = { drag = -1f },
                    ) { change, _ -> change.consume(); drag = (change.position.x / size.width).coerceIn(0f, 1f); set(drag) }
                },
        )
        if (icons) BasicText("🔊", style = TextStyle(fontSize = 13.sp, color = color))
    }
}

// ---------- Decoration ----------

@Composable
private fun ImageBlock(b: JsonObject, w: ModWorld, m: Modifier) {
    val url = w.picture(b.str("image")) ?: w.picture(b.str("fallback"))
    val height = b.num("height", 8f, 600f, 120f).dp
    val width = b.numOrNull("width", 8f, 600f)
    val tint = b.str("tint")?.let { w.color(it, Color.White) }
    Box(
        m.then(width?.let { Modifier.width(it.dp) } ?: Modifier.fillMaxWidth())
            .height(height)
            .clip(RoundedCornerShape(b.num("corner", 0f, 80f, 12f).dp)),
    ) {
        Picture(
            url, 900, Modifier.fillMaxSize(),
            colorFilter = tint?.let { ColorFilter.tint(it) },
            contentScale = if (b.str("fit") == "fit") ContentScale.Fit else ContentScale.Crop,
        )
    }
}

@Composable
private fun ShapeBlock(b: JsonObject, w: ModWorld, m: Modifier) {
    val kind = b.str("shape") ?: "rect"
    val height = b.num("height", 1f, 600f, 2f).dp
    val width = b.numOrNull("width", 1f, 600f)
    val shape: Shape = when (kind) {
        "circle" -> CircleShape
        "pill", "line" -> RoundedCornerShape(50)
        else -> RoundedCornerShape(b.num("corner", 0f, 300f, 0f).dp)
    }
    val brush = b.colors(w)?.let { Brush.verticalGradient(it) } ?: Brush.linearGradient(List(2) { w.color(b.str("color"), Color.White) })
    val stroke = b.numOrNull("stroke", 0.5f, 40f)
    val size = m.then(width?.let { Modifier.width(it.dp) } ?: Modifier.fillMaxWidth()).height(if (kind == "circle" && width != null) width.dp else height)
    if (stroke != null) Box(size.border(stroke.dp, brush, shape)) else Box(size.clip(shape).background(brush))
}

@Composable
private fun PathBlock(b: JsonObject, w: ModWorld, m: Modifier) {
    val d = b.str("d")?.take(8000) ?: return
    val path = remember(d) { runCatching { PathParser().parsePathString(d).toPath() }.getOrNull() } ?: return
    val box = b.str("viewBox")?.split(Regex("[ ,]+"))?.mapNotNull { it.toFloatOrNull() }.orEmpty()
    val (vx, vy, vw, vh) = when (box.size) { 4 -> box; 2 -> listOf(0f, 0f, box[0], box[1]); else -> listOf(0f, 0f, 24f, 24f) }
    val height = (b.numOrNull("size", 4f, 600f) ?: b.numOrNull("height", 4f, 600f) ?: 48f)
    val width = b.numOrNull("width", 4f, 600f) ?: (height * vw / vh.coerceAtLeast(0.01f))
    val stroke = b.numOrNull("stroke", 0.5f, 40f)
    val fillRaw = b.str("fill")
    val fill = if (fillRaw == "none" || (fillRaw == null && stroke != null)) null else w.color(fillRaw ?: "ink", Color.White)
    val gradient = b.colors(w)
    val strokeColor = w.color(b.str("strokeColor") ?: "ink", Color.White)
    Canvas(m.size(width.dp, height.dp)) {
        val sx = size.width / vw.coerceAtLeast(0.01f)
        val sy = size.height / vh.coerceAtLeast(0.01f)
        translate(-vx * sx, -vy * sy) {
            scale(sx, sy, pivot = Offset.Zero) {
                when {
                    gradient != null -> drawPath(path, Brush.verticalGradient(gradient, startY = vy, endY = vy + vh))
                    fill != null -> drawPath(path, fill)
                }
                if (stroke != null) drawPath(path, strokeColor, style = Stroke(stroke.dp.toPx() / ((sx + sy) / 2f), cap = StrokeCap.Round))
            }
        }
    }
}

@Composable
private fun BlurBlock(b: JsonObject, w: ModWorld, m: Modifier) {
    // A band that softens what's behind it. Shiny lays its tint (a real backdrop blur needs the glass of a box).
    val colors = b.colors(w) ?: listOf(w.color(b.str("tint") ?: b.str("color"), Color.Black.copy(alpha = 0.35f)), w.color(b.str("tint") ?: b.str("color"), Color.Black.copy(alpha = 0.35f)))
    val brush = when (b.str("direction") ?: b.str("progressive")) {
        "bottomToTop" -> Brush.verticalGradient(listOf(Color.Transparent) + colors)
        "topToBottom" -> Brush.verticalGradient(colors + Color.Transparent)
        "radial" -> Brush.radialGradient(colors)
        else -> Brush.verticalGradient(colors)
    }
    Box(
        m.then(b.numOrNull("width", 8f, 600f)?.let { Modifier.width(it.dp) } ?: Modifier.fillMaxWidth())
            .height(b.num("height", 8f, 800f, 96f).dp)
            .clip(RoundedCornerShape(b.num("corner", 0f, 300f, 0f).dp))
            .background(brush),
    )
}

@Composable
private fun Visualizer(b: JsonObject, w: ModWorld, m: Modifier) {
    // Shiny doesn't listen to the sound itself, so the bars move with the music's clock instead: a lively stand-in.
    val style = b.str("style") ?: "bars"
    val count = b.num("count", 4f, 40f, 24f).toInt()
    val height = b.num("height", 16f, 400f, 64f).dp
    val color = w.color(b.str("color"), Color.White)
    val fill = b.num("fill", 0.1f, 1f, 0.6f)
    val round = b.bool("round", true)
    val lively by animateFloatAsState(if (w.playing) 1f else 0f, tween(500), label = "lively")
    Canvas(m.fillMaxWidth().height(height)) {
        val t = w.clock.value
        fun level(i: Int): Float {
            val f = i.toFloat() / count
            val wobble = 0.5f + 0.5f * sin(t * (3.1f + f * 5f) + i * 1.7f) * sin(t * (1.3f + f * 2.2f) + i * 0.6f)
            val bass = (1f - f).pow(1.5f) * (0.5f + 0.5f * max(0f, sin(t * 2 * PI.toFloat() * 2f)).pow(4))
            return (0.08f + lively * (0.55f * wobble + 0.45f * bass)).coerceIn(0.04f, 1f)
        }
        val slot = size.width / count
        val bar = slot * fill
        val cap = if (round) StrokeCap.Round else StrokeCap.Butt
        when (style) {
            "ring" -> {
                val r = size.minDimension * 0.32f
                for (i in 0 until count) {
                    val a = i * 2 * PI.toFloat() / count
                    val len = size.minDimension * 0.16f * level(i)
                    val dir = Offset(cos(a), sin(a))
                    drawLine(color, center + dir * r, center + dir * (r + len), strokeWidth = ((2 * PI.toFloat() * r / count) * fill * 0.45f).coerceAtMost(3.5.dp.toPx()), cap = cap)
                }
            }
            "wave" -> {
                val p = androidx.compose.ui.graphics.Path()
                for (i in 0..count) {
                    val x = i * size.width / count
                    val y = size.height / 2 + (level(i % count) - 0.5f) * size.height * (if (i % 2 == 0) 1 else -1)
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                drawPath(p, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            }
            else -> for (i in 0 until count) {
                val x = slot * i + slot / 2
                val h = size.height * level(i)
                when (style) {
                    "mirror" -> drawLine(color, Offset(x, size.height / 2 - h / 2), Offset(x, size.height / 2 + h / 2), strokeWidth = bar, cap = cap)
                    "dots" -> drawCircle(color, bar / 2, Offset(x, size.height - h))
                    else -> drawLine(color, Offset(x, size.height), Offset(x, size.height - h), strokeWidth = bar, cap = cap)
                }
            }
        }
    }
}

// ---------- Panels ----------

@Composable
private fun Panel(b: JsonObject, w: ModWorld, m: Modifier, inRow: Boolean) {
    val corner = RoundedCornerShape(b.num("corner", 0f, 300f, 22f).dp)
    val glass = when (val g = b["glass"]) {
        is JsonPrimitive -> g.booleanOrNull == true || (g.floatOrNull ?: 0f) > 0f
        is JsonObject -> true
        else -> false
    }
    val glassTint = ((b["glass"] as? JsonObject)?.str("tint"))?.let { w.color(it, Color.White.copy(alpha = 0.1f)) }
    val colors = b.colors(w)
    val brush: Brush? = when {
        colors != null -> when (b.str("gradient")) {
            "horizontal" -> Brush.horizontalGradient(colors)
            "diagonal" -> Brush.linearGradient(colors)
            "radial" -> Brush.radialGradient(colors)
            else -> Brush.verticalGradient(colors)
        }
        b.str("fill") != null -> SolidBrush(w.color(b.str("fill"), Color.Transparent))
        glass -> SolidBrush(glassTint ?: Color.White.copy(alpha = 0.1f))
        else -> null
    }
    val stroke = b.numOrNull("stroke", 0.5f, 20f) ?: if (glass) 1f else null
    val strokeColor = w.color(b.str("strokeColor"), Color.White.copy(alpha = 0.18f))
    val action = caller(b)
    val width = b.numOrNull("width", 8f, 600f)
    val height = b.numOrNull("height", 8f, 800f)
    val modifier = m
        .then(width?.let { Modifier.width(it.dp) } ?: if (inRow) Modifier else Modifier.fillMaxWidth())
        .then(height?.let { Modifier.height(it.dp) } ?: Modifier)
        .then(if (b.bool("shadow")) Modifier.shadow(18.dp, corner) else Modifier)
        .clip(corner)
        .then(brush?.let { Modifier.background(it) } ?: Modifier)
        .then(stroke?.let { Modifier.border(it.dp, strokeColor, corner) } ?: Modifier)
        .then(action?.let { a -> Modifier.quietClick { w.act(a) } } ?: Modifier)
        .padding(b.num("padding", 0f, 80f, 16f).dp)
    val gap = b.num("gap", 0f, 80f, 8f).dp
    if (b.str("direction") == "row") Row(modifier, horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
        b.blocks().forEach { RowItem(it, w) }
    } else Column(modifier, verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = horizontal(b.str("align") ?: w.align)) {
        b.blocks().forEach { ColumnItem(it, w, scrolls = false) }
    }
}

private fun SolidBrush(c: Color): Brush = androidx.compose.ui.graphics.SolidColor(c)
