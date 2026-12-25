package app.aether.ui.lyrics

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.quietClick
import app.aether.core.lyrics.LyricsLine
import app.aether.core.model.Track
import app.aether.ui.common.LocalContainer

/**
 * The line being sung, above the player's progress, as BitChord shows it: dim, and lit from left to
 * right as it's sung (word by word where the library timed the words, across the line where it
 * timed lines), the next line fading in as this one goes. Where nobody sings (an intro, a break, an
 * outro) three dots fill towards the next line; while the words are looked for, or for a song with
 * none, a word on it, never an empty space. Touch it for all the words.
 */
@Composable
fun SungLine(track: Track, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val container = LocalContainer.current
    val words = rememberWords(track)
    val playback by container.playback.state.collectAsStateWithLifecycle()
    val coarse by container.playback.position.collectAsStateWithLifecycle()
    val clock = remember { mutableLongStateOf(container.playback.positionNow()) }
    // Every frame while it plays, so the light moves smoothly; paused, it follows seeks.
    LaunchedEffect(playback.isPlaying, track.id) {
        clock.longValue = container.playback.positionNow()
        if (playback.isPlaying) while (true) withFrameMillis { clock.longValue = container.playback.positionNow() }
    }
    LaunchedEffect(coarse) { if (!playback.isPlaying) clock.longValue = container.playback.positionNow() }
    val duration = track.durationMs ?: playback.durationMs
    val shown by remember(words, duration) { derivedStateOf { shownAt(words, clock.longValue, duration) } }
    // How light the cover is where the line sits: on a light one the unsung words go dark and the sung
    // ones carry a shadow, so the line reads on any cover.
    val soft = app.aether.core.designsystem.art.rememberSoftArt(track.artwork, 48)
    val light = remember(soft) { soft?.let(::lightness) ?: 0f }
    val bright by androidx.compose.animation.core.animateFloatAsState(((light - 0.40f) / 0.22f).coerceIn(0f, 1f), tween(400), label = "bright")
    val dim = androidx.compose.ui.graphics.lerp(Dim, Color.Black.copy(alpha = 0.42f), bright)
    val lit = if (bright > 0f) LineStyle.copy(shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = 0.45f * bright), Offset(0f, 1f), 10f)) else LineStyle
    AnimatedContent(
        targetState = shown,
        contentKey = { it.key },
        transitionSpec = {
            (fadeIn(tween(320, delayMillis = 90)) + slideInVertically(tween(320, delayMillis = 90)) { it / 3 }) togetherWith fadeOut(tween(220))
        },
        contentAlignment = Alignment.CenterStart,
        modifier = modifier.fillMaxWidth().quietClick(onOpen),
        label = "sung line",
    ) { now ->
        Row(Modifier.fillMaxWidth().height(26.dp), verticalAlignment = Alignment.CenterVertically) {
            when (now) {
                is Shown.Sung -> {
                    LitText(now.line, now.nextStart, clock, lit, dim, Modifier.weight(1f, fill = false))
                    BasicText("  ›", style = LineStyle.copy(fontSize = 19.sp, color = dim))
                }
                is Shown.Break -> BreakDots(now.from, now.until, clock, bright)
                is Shown.Note -> {
                    BasicText(now.text, style = lit.copy(color = if (bright > 0.5f) Color.White else Dim), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (now.waiting) {
                        Spacer(Modifier.width(8.dp))
                        WaitingDots()
                    }
                    BasicText("  ›", style = LineStyle.copy(fontSize = 19.sp, color = dim))
                }
            }
        }
    }
}

private val LineStyle = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
private val Dim = Color.White.copy(alpha = 0.42f)

/**
 * How light the soft cover is across the band where the line sits (about the middle of the screen),
 * 0 dark to 1 white, after the player's veil over it.
 */
private fun lightness(art: androidx.compose.ui.graphics.ImageBitmap): Float {
    val px = art.toPixelMap()
    var sum = 0f
    var n = 0
    for (y in (px.height * 0.45f).toInt() until (px.height * 0.72f).toInt()) for (x in 0 until px.width) {
        val c = px[x, y]
        sum += 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
        n++
    }
    return if (n == 0) 0f else sum / n * 0.82f
}

/** What the line shows now. */
private sealed interface Shown {
    val key: Any

    data class Sung(val index: Int, val line: LyricsLine, val nextStart: Long?) : Shown {
        override val key: Any get() = "line$index"
    }

    data class Break(val from: Long, val until: Long) : Shown {
        override val key: Any get() = "break$from"
    }

    data class Note(val text: String, val waiting: Boolean = false) : Shown {
        override val key: Any get() = "note$text"
    }
}

/** A break shorter than this isn't one: the next line shows straight away. */
private const val BreakMs = 4_500L

private fun shownAt(words: Words, now: Long, duration: Long): Shown = when (words) {
    Words.Waiting -> Shown.Note("Buscando la letra", waiting = true)
    Words.Instrumental -> Shown.Note("Instrumental")
    is Words.Silent -> Shown.Note(words.title)
    is Words.Untimed -> Shown.Note(words.lines.firstOrNull() ?: "Letra")
    is Words.Timed -> timedAt(words.lines, now, duration)
}

private fun timedAt(lines: List<LyricsLine>, now: Long, duration: Long): Shown {
    fun nextSung(from: Int): Int? = (from until lines.size).firstOrNull { lines[it].text.isNotBlank() }
    fun sung(i: Int) = Shown.Sung(i, lines[i], lines.getOrNull(i + 1)?.startMs)
    val first = nextSung(0) ?: return Shown.Note("Instrumental")
    val at = lines.indexOfLast { it.startMs <= now }
    if (at < 0 || (at < first)) {
        val start = lines[first].startMs
        return if (start >= BreakMs && now < start - 600) Shown.Break(0, start) else sung(first)
    }
    val line = lines[at]
    if (line.text.isBlank()) {
        val next = nextSung(at + 1) ?: return Shown.Break(line.startMs, duration.coerceAtLeast(line.startMs + 1))
        val start = lines[next].startMs
        return if (start - line.startMs >= BreakMs && now < start - 600) Shown.Break(line.startMs, start) else sung(next)
    }
    val end = line.sungUntilMs
    val next = nextSung(at + 1)
    if (end != null && now > end + 800) {
        if (next == null) return if (duration - end >= BreakMs) Shown.Break(end, duration) else sung(at)
        val start = lines[next].startMs
        if (start - end >= BreakMs && now < start - 600) return Shown.Break(end, start)
    }
    return sung(at)
}

/** Where each stretch of the line is sung: its characters and its time. */
private class Stretch(val from: Int, val until: Int, val startMs: Long, val endMs: Long)

private fun stretchesOf(line: LyricsLine, nextStart: Long?): List<Stretch> {
    val text = line.text
    if (line.words.isNotEmpty()) {
        var cursor = 0
        return line.words.mapIndexed { i, w ->
            val piece = w.text.trim()
            val at = text.indexOf(piece, cursor).takeIf { it >= 0 } ?: cursor.coerceAtMost(text.length)
            val until = (at + piece.length).coerceAtMost(text.length)
            cursor = until
            val end = w.endMs ?: line.words.getOrNull(i + 1)?.startMs ?: line.sungUntilMs ?: (w.startMs + 450)
            Stretch(at, until, w.startMs, end.coerceAtLeast(w.startMs + 1))
        }
    }
    // Timed by the line: the light crosses it in about the time it takes to sing, never past the next line.
    val natural = line.startMs + 600 + text.length * 70L
    val end = line.endMs ?: nextStart?.let { minOf(it - 250, natural) } ?: natural
    return listOf(Stretch(0, text.length, line.startMs, end.coerceAtLeast(line.startMs + 300)))
}

/** How far along the line the singing is, in characters (fractional). */
private fun sungChars(stretches: List<Stretch>, now: Long): Float {
    var reached = 0f
    for (s in stretches) {
        if (now < s.startMs) break
        reached = if (now >= s.endMs) s.until.toFloat()
        else s.from + (s.until - s.from) * ((now - s.startMs).toFloat() / (s.endMs - s.startMs))
    }
    return reached
}

/** The line twice: dim beneath, white above it masked to what's been sung, with a soft edge. */
@Composable
private fun LitText(line: LyricsLine, nextStart: Long?, clock: androidx.compose.runtime.LongState, lit: TextStyle, dim: Color, modifier: Modifier) {
    val stretches = remember(line, nextStart) { stretchesOf(line, nextStart) }
    val layout = remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    Box(modifier) {
        BasicText(line.text, style = LineStyle.copy(color = dim), maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = { layout.value = it })
        BasicText(
            line.text,
            style = lit,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val text = layout.value ?: return@drawWithContent
                    val chars = sungChars(stretches, clock.longValue)
                    val edge = 18.dp.toPx()
                    val x = when {
                        chars <= 0f -> -edge
                        chars >= line.text.length -> size.width + edge
                        else -> {
                            val i = chars.toInt().coerceIn(0, line.text.length - 1)
                            val box = text.getBoundingBox(i)
                            (box.left + (box.right - box.left) * (chars - i)).coerceAtMost(size.width + edge)
                        }
                    }
                    drawRect(
                        Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = x - edge / 2, endX = x + edge / 2),
                        blendMode = BlendMode.DstIn,
                    )
                },
        )
    }
}

/** Three dots that light one by one across a break, breathing, and gather in just before the words come back. */
@Composable
private fun BreakDots(from: Long, until: Long, clock: androidx.compose.runtime.LongState, bright: Float) {
    Canvas(Modifier.size(width = 52.dp, height = 20.dp)) {
        val now = clock.longValue
        val p = ((now - from).toFloat() / (until - from).coerceAtLeast(1)).coerceIn(0f, 1f)
        val breath = 1f + 0.12f * kotlin.math.sin(now / 260.0).toFloat()
        val gather = if (p > 0.92f) 1f - (p - 0.92f) / 0.08f else 1f
        val r = 4.dp.toPx() * breath * gather
        val gap = 16.dp.toPx()
        for (i in 0..2) {
            val lit = (p * 3f - i).coerceIn(0f, 1f)
            val off = androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.3f), Color.Black.copy(alpha = 0.35f), bright)
            drawCircle(androidx.compose.ui.graphics.lerp(off, Color.White, lit), radius = r, center = Offset(r.coerceAtLeast(4.dp.toPx()) + i * gap, size.height / 2))
        }
    }
}

/** Three small dots taking turns, while the words are looked for. */
@Composable
private fun WaitingDots() {
    val t by rememberInfiniteTransition(label = "waiting").animateFloat(0f, 3f, infiniteRepeatable(tween(1200), RepeatMode.Restart), label = "turn")
    Canvas(Modifier.size(width = 30.dp, height = 12.dp)) {
        for (i in 0..2) {
            val d = kotlin.math.abs(t - i - 0.5f).coerceAtMost(1.5f)
            drawCircle(Color.White.copy(alpha = 0.85f - 0.4f * d), radius = 2.6.dp.toPx(), center = Offset(4.dp.toPx() + i * 10.dp.toPx(), size.height / 2))
        }
    }
}
