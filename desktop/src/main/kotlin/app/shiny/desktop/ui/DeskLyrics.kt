package app.shiny.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.lyrics.Lyrics
import app.aether.core.lyrics.LyricsLine
import app.aether.core.lyrics.LyricsRequest
import app.aether.core.lyrics.LyricsResult
import app.aether.core.model.Track
import java.io.File
import kotlin.math.abs

/*
 * Desktop mode's words, in several looks. Big in the middle of the screen when the covers are put away;
 * a single line under the bar when they're out.
 */

enum class DeskWords(val label: String) { Stage("Escenario"), Karaoke("Karaoke"), Neon("Neón"), Cascade("Cascada"), Headline("Titular"), Mural("Mural"), Fisheye("Ojo de pez"), Typewriter("Máquina"), Wave("Ola") }

private fun face(file: String, weight: FontWeight) = File(System.getenv("WINDIR") ?: "C:\\Windows", "Fonts\\$file").takeIf { it.exists() }?.let { FontFamily(Font(it, weight)) }

/** The stage's heavy serif: the first of these this Windows has. */
private val Poster: FontFamily by lazy {
    face("COOPBL.TTF", FontWeight.Black) ?: face("ROCKEB.TTF", FontWeight.Black) ?: face("georgiab.ttf", FontWeight.Black) ?: FontFamily.Serif
}

private val Tall: FontFamily by lazy { face("impact.ttf", FontWeight.Bold) ?: DeskSans }
private val Hand: FontFamily by lazy { face("segoepr.ttf", FontWeight.Normal) ?: FontFamily.Cursive }
private val Mono: FontFamily by lazy { face("consolab.ttf", FontWeight.Bold) ?: FontFamily.Monospace }

private class Sung(val text: String, val start: Long, val end: Long)

/** A line's words with their times: the library's when it timed them, else shared out by their length. */
private fun wordsOf(line: LyricsLine, until: Long): List<Sung> {
    if (line.words.isNotEmpty()) return line.words.mapIndexed { i, w ->
        Sung(w.text.trim(), w.startMs, w.endMs ?: line.words.getOrNull(i + 1)?.startMs ?: (w.startMs + 400))
    }
    val parts = line.text.split(' ').filter { it.isNotBlank() }
    if (parts.isEmpty()) return emptyList()
    val letters = parts.sumOf { it.length + 2 }
    val span = ((line.endMs ?: until) - line.startMs).coerceIn(300L, letters * 110L)
    var at = line.startMs
    return parts.map { p -> val long = span * (p.length + 2) / letters; Sung(p, at, at + long).also { at += long } }
}

private val Aside = Regex("""\([^()]*\)""")

/** A line's words without what's in brackets; the whole of it when that's all there is. */
private fun lead(text: String) = text.replace(Aside, " ").replace(Regex("""\s+"""), " ").trim().ifEmpty { text }

/** A line parted into what the lead sings and the answering voice: what's in brackets, and what the library kept apart. */
private fun voices(line: LyricsLine, until: Long): Pair<List<Sung>, List<Sung>> {
    var depth = 0
    val (inside, outside) = wordsOf(line, until).map { w ->
        val aside = depth > 0 || '(' in w.text
        depth = (depth + w.text.count { it == '(' } - w.text.count { it == ')' }).coerceAtLeast(0)
        w to aside
    }.partition { it.second }
    val apart = line.background?.let { wordsOf(it, until) }.orEmpty()
    // A line that's all in brackets is the line.
    return if (outside.isEmpty()) inside.map { it.first } to apart
    else outside.map { it.first } to (inside.map { it.first } + apart).sortedBy { it.start }
}

/** The shortest stretch without words that's counted down. */
private const val Break = 7_000L

/**
 * The stretch with nothing to sing that follows line [index] (-1: the opening), as from and until in the
 * song's time; null when the words go on, or after the last of them.
 */
internal fun instrumental(lines: List<LyricsLine>, index: Int): LongRange? {
    fun silent(line: LyricsLine) = line.text.none { it.isLetterOrDigit() }
    val until = lines.drop(index + 1).firstOrNull { !silent(it) }?.startMs ?: return null
    val line = lines.getOrNull(index)
    val from = when {
        line == null -> 0L
        silent(line) -> line.startMs
        // A held last word is given its time before the count begins.
        else -> (wordsOf(line, lines.getOrNull(index + 1)?.startMs ?: until).lastOrNull()?.end ?: line.startMs) + 2_000
    }
    return if (until - from >= Break) from..until else null
}

/** Three dots that fill as the wait goes by, and the seconds left. */
@Composable
private fun Countdown(wait: LongRange, now: () -> Long, colour: Color, big: Boolean) {
    val left by remember(wait) { derivedStateOf { ((wait.last - now() + 999) / 1000).coerceAtLeast(0) } }
    val dot = if (big) 26.dp else 11.dp
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.foundation.Canvas(Modifier.size(dot * 5, dot * 1.4f)) {
            val done = ((now() - wait.first).toFloat() / (wait.last - wait.first)).coerceIn(0f, 1f)
            val r = dot.toPx() / 2f
            for (i in 0 until 3) {
                val full = (done * 3f - i).coerceIn(0f, 1f)
                val c = Offset(r + i * r * 4f, size.height / 2f)
                drawCircle(Color.White.copy(alpha = 0.25f), r, c)
                drawCircle(lerp(colour, Color.White, 0.25f).copy(alpha = full), r * (0.6f + 0.55f * full), c)
            }
        }
        DeskText("La letra vuelve en $left s", if (big) 30.sp else 16.sp, Modifier.padding(top = if (big) 18.dp else 2.dp), Color.White.copy(alpha = 0.7f))
    }
}

/** How much earlier (or, below zero, later) each song's words are shown, in ms; remembered. */
object DeskShift {
    private val kept by lazy { java.util.prefs.Preferences.userRoot().node("shiny/lyrics-shift") }
    private val live = mutableStateMapOf<String, Long>()
    private val read = HashMap<String, Long>()
    fun of(id: String): Long = live[id] ?: read.getOrPut(id) { kept.getLong(id.take(80), 0L) }
    fun move(id: String, by: Long) {
        val to = (of(id) + by).coerceIn(-10_000L, 10_000L)
        live[id] = to
        kept.putLong(id.take(80), to)
    }
}

/** The answering voice: small, leaning, in the light's colour, each word arriving as it's sung. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Backing(words: List<Sung>, now: () -> Long, colour: Color, size: TextUnit, modifier: Modifier) {
    val time = now()
    FlowRow(modifier.graphicsLayer { rotationZ = -3f }, horizontalArrangement = Arrangement.Center) {
        words.forEach { w ->
            val up by animateFloatAsState(if (time >= w.start - 60) 1f else 0f, Motion.fluid(0.35f, 0.65f, 0.002f))
            BasicText(
                w.text,
                Modifier.padding(horizontal = (size.value * 0.14f).dp).graphicsLayer { alpha = up.coerceIn(0f, 1f); scaleX = 0.6f + 0.4f * up; scaleY = 0.6f + 0.4f * up },
                TextStyle(fontFamily = Hand, fontSize = size, color = lerp(colour, Color.White, 0.45f), shadow = Shadow(colour.copy(alpha = 0.9f), Offset.Zero, 20f)),
                softWrap = false,
            )
        }
    }
}

private fun progress(word: Sung, now: Long) = ((now - word.start).toFloat() / (word.end - word.start).coerceAtLeast(1)).coerceIn(0f, 1f)

@Composable
fun DeskLyrics(track: Track, colour: Color, look: DeskWords, big: Boolean, pulse: State<Pulse>, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    val sound by deck().sound.collectAsState()
    val result by produceState<LyricsResult?>(null, track.id, track.artistLine) {
        value = null
        if (track.artistLine.isBlank()) kotlinx.coroutines.delay(4_000)
        value = runCatching { app.lyrics(LyricsRequest(track.id.toString(), track.title, track.artistLine, track.album?.title, track.durationMs)) }.getOrDefault(LyricsResult.Failed)
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val words = DeskVersions.chosen(track.id.toString()) ?: (result as? LyricsResult.Found)?.lyrics as? Lyrics.Synced
        if (words == null) {
            DeskText(if (result == null) "Buscando la letra…" else "Sin letra sincronizada para esta canción", if (big) 28.sp else 17.sp, color = Color.White.copy(alpha = 0.55f))
            return@Box
        }
        // The engine reports its place four times a second: carried on between reports, frame by frame.
        val now by produceState(sound.positionMs, sound.positionMs, sound.playing) {
            val began = System.nanoTime()
            value = sound.positionMs
            while (sound.playing && !sound.loading) {
                androidx.compose.runtime.withFrameNanos { }
                value = sound.positionMs + (System.nanoTime() - began) / 1_000_000
            }
        }
        val song = track.id.toString()
        val time = { now + DeskShift.of(song) }
        val index by remember(words, song) { derivedStateOf { words.lines.indexOfLast { it.startMs <= time() + 150 } } }
        fun parted(i: Int) = words.lines.getOrNull(i)?.let { voices(it, words.lines.getOrNull(i + 1)?.startMs ?: (it.startMs + 5_000)) }
        val coming = remember(words, index) { instrumental(words.lines, index) }
        val waiting by remember(coming) { derivedStateOf { coming != null && time() >= coming.first && time() < coming.last - 400 } }
        if (waiting && coming != null) {
            Countdown(coming, time, colour, big)
            return@Box
        }
        if (look == DeskWords.Cascade && big) Cascade(words.lines, index, colour)
        else AnimatedContent(
            index,
            Modifier.fillMaxSize(),
            transitionSpec = {
                when (look) {
                    DeskWords.Neon -> (scaleIn(Motion.fluid(0.45f, 0.7f), initialScale = 0.8f) + fadeIn()) togetherWith (scaleOut(Motion.fluid(0.4f, 1f), targetScale = 1.2f) + fadeOut())
                    else -> (slideInVertically(Motion.fluid(0.55f, 0.85f)) { it / 3 } + fadeIn()) togetherWith (slideOutVertically(Motion.fluid(0.55f, 0.9f)) { -it / 3 } + fadeOut())
                }
            },
            contentAlignment = Alignment.Center,
        ) { i ->
            val sung = remember(words, i) { parted(i)?.first.orEmpty() }
            val next = words.lines.getOrNull(i + 1)?.text?.let(::lead).orEmpty()
            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                if (sung.isEmpty()) DeskText("♪", if (big) 90.sp else 28.sp, color = colour)
                else when (look) {
                    DeskWords.Stage -> if (big) Staged(sung, time, colour) else Swept(sung, time, colour, 32.sp, Poster)
                    DeskWords.Neon -> Neon(sung, time, colour, if (big) 84.sp else 32.sp, pulse)
                    DeskWords.Headline -> Headline(sung, time, if (big) 150.sp else 40.sp)
                    DeskWords.Mural -> if (big) Mural(words.lines, i, sung, time, colour) else Headline(sung, time, 40.sp)
                    DeskWords.Fisheye -> Fisheye(sung, time, colour, if (big) 68.sp else 28.sp)
                    DeskWords.Typewriter -> Typed(sung, time, colour, if (big) 58.sp else 28.sp)
                    DeskWords.Wave -> Waving(sung, time, colour, if (big) 78.sp else 32.sp)
                    else -> Swept(sung, time, colour, if (big) 70.sp else 32.sp, DeskSans)
                }
                if ((look != DeskWords.Stage && look != DeskWords.Headline && look != DeskWords.Mural) || !big) DeskText(next, if (big) 28.sp else 18.sp, Modifier.padding(top = if (big) 18.dp else 2.dp), Color.White.copy(alpha = 0.42f))
            }
        }
        // The answering voice, over the words; a line's may still be going when the next begins.
        val backing = remember(words, index) {
            Pair(parted(index - 1)?.second.orEmpty(), parted(index)?.second.orEmpty())
        }
        val answering by remember(backing) {
            derivedStateOf { backing.second.firstOrNull()?.let { if (time() >= it.start - 60) backing.second else null } ?: backing.first.takeIf { it.isNotEmpty() && time() < it.last().end + 600 } }
        }
        answering?.let { said ->
            // The column's lines are above; it has its room underneath.
            val under = look == DeskWords.Cascade || !big
            Backing(said, time, colour, if (big) 46.sp else 20.sp, Modifier.align(if (under) Alignment.BottomCenter else Alignment.TopCenter).fillMaxWidth().padding(start = if (big) 220.dp else 0.dp))
        }
    }
}

/** One to three words to a row, each arriving as it's sung, the one being sung in the light's colour; the rows lean like a poster's. */
@Composable
private fun Staged(words: List<Sung>, now: () -> Long, colour: Color) {
    val rows = remember(words) {
        val out = mutableListOf<MutableList<Sung>>()
        for (w in words) {
            val row = out.lastOrNull()
            if (row == null || row.size >= 3 || row.sumOf { it.text.length + 1 } + w.text.length > 13) out += mutableListOf(w) else row += w
        }
        out
    }
    val time = now()
    val at = rows.indexOfLast { it.first().start <= time }.coerceAtLeast(0)
    // Never more than three rows: earlier ones leave as the line goes on.
    val first = (at - 2).coerceAtLeast(0)
    val tall = if (rows.size > 2) 96.sp else 120.sp
    val gold = lerp(colour, Color(0xFFFFD34D), 0.45f)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        for (r in first..minOf(first + 2, rows.lastIndex)) {
            Row(Modifier.graphicsLayer { rotationZ = if (r % 2 == 0) -1.6f else 1.4f }, horizontalArrangement = Arrangement.spacedBy(26.dp)) {
                rows[r].forEach { w ->
                    val came = time >= w.start - 60
                    val singing = came && time < w.end + 120
                    val up by animateFloatAsState(if (came) 1f else 0f, Motion.fluid(0.38f, 0.72f, 0.002f))
                    val ink by androidx.compose.animation.animateColorAsState(if (singing) gold else Color(0xFFF6F1E7), Motion.fluid(0.25f))
                    BasicText(
                        w.text,
                        Modifier.graphicsLayer {
                            alpha = up.coerceIn(0f, 1f)
                            translationY = (1f - up) * 40.dp.toPx()
                            scaleX = 0.7f + 0.3f * up
                            scaleY = 0.7f + 0.3f * up
                        }.blur((10f * (1f - up).coerceIn(0f, 1f)).dp, BlurredEdgeTreatment.Unbounded),
                        TextStyle(fontFamily = Poster, fontSize = tall, lineHeight = tall * 1.08f, color = ink, shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 5f), 18f)),
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/** The whole line, filled with colour from left to right as it's sung, word by word. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swept(words: List<Sung>, now: () -> Long, colour: Color, size: TextUnit, family: FontFamily) {
    val time = now()
    val base = TextStyle(fontFamily = family, fontWeight = FontWeight.Bold, fontSize = size, lineHeight = size * 1.22f, shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 3f), 14f))
    val ink = lerp(colour, Color.White, 0.15f)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        words.forEach { w ->
            val done = progress(w, time)
            val lift by animateFloatAsState(if (done > 0f && done < 1f) 1f else 0f, Motion.fluid(0.3f, 0.7f, 0.002f))
            Box(Modifier.padding(horizontal = (size.value * 0.13f).dp).graphicsLayer { translationY = -size.value * 0.09f * lift * density }) {
                BasicText(w.text, style = base.copy(color = Color.White.copy(alpha = 0.35f)), softWrap = false)
                BasicText(
                    w.text,
                    Modifier.drawWithContent { clipRect(right = this.size.width * done) { this@drawWithContent.drawContent() } },
                    base.copy(color = ink, shadow = Shadow(colour.copy(alpha = 0.8f), Offset.Zero, 26f)),
                    softWrap = false,
                )
            }
        }
    }
}

/** Tubes of light: unlit until sung, then glowing in the colour, breathing with the beat. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Neon(words: List<Sung>, now: () -> Long, colour: Color, size: TextUnit, pulse: State<Pulse>) {
    val time = now()
    val base = TextStyle(fontFamily = DeskSans, fontWeight = FontWeight.Bold, fontSize = size, lineHeight = size * 1.2f)
    FlowRow(Modifier.fillMaxWidth().graphicsLayer { val k = 1f + 0.035f * pulse.value.beat; scaleX = k; scaleY = k }, horizontalArrangement = Arrangement.Center) {
        words.forEach { w ->
            val lit by animateFloatAsState(if (time >= w.start - 40) 1f else 0f, Motion.fluid(0.22f, 0.6f, 0.002f))
            val text = w.text.uppercase()
            Box(Modifier.padding(horizontal = (size.value * 0.16f).dp)) {
                if (lit > 0.01f) {
                    // The halo, then the tube, then its white-hot middle.
                    BasicText(text, style = base.copy(color = colour.copy(alpha = lit.coerceIn(0f, 1f)), shadow = Shadow(colour, Offset.Zero, 48f)), softWrap = false)
                    BasicText(text, style = base.copy(color = Color.White.copy(alpha = 0.9f * lit.coerceIn(0f, 1f)), shadow = Shadow(colour, Offset.Zero, 14f)), softWrap = false)
                }
                BasicText(text, style = base.copy(color = lerp(Color.White.copy(alpha = 0.4f), Color.White, lit.coerceIn(0f, 1f)), drawStyle = Stroke(2f)), softWrap = false)
            }
        }
    }
}

/** The song as a column: the line being sung large and sharp, those about it smaller and softer the farther they are. */
@Composable
private fun Cascade(lines: List<LyricsLine>, index: Int, colour: Color) {
    val place by animateFloatAsState(index.toFloat(), Motion.fluid(0.6f, 0.86f, 0.001f))
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        for (i in (index - 2)..(index + 1)) {
            val line = lines.getOrNull(i) ?: continue
            androidx.compose.runtime.key(i) {
                val far = abs(i - place)
                BasicText(
                    lead(line.text).ifBlank { "♪" },
                    Modifier.fillMaxWidth()
                        .graphicsLayer {
                            val d = i - place
                            translationY = (d * 92f + d.coerceIn(-1f, 1f) * 16f) * density
                            val k = 1f - 0.32f * abs(d).coerceAtMost(1f)
                            scaleX = k
                            scaleY = k
                            alpha = (1f - 0.3f * abs(d)).coerceIn(0f, 1f)
                        }
                        .blur((far.coerceAtMost(3f) * 2.2f).dp, BlurredEdgeTreatment.Unbounded),
                    TextStyle(
                        fontFamily = DeskSans, fontWeight = FontWeight.Bold, fontSize = (54f * 30f / line.text.length.coerceAtLeast(30)).coerceAtLeast(34f).sp, textAlign = TextAlign.Center,
                        color = if (i == index) lerp(Color.White, colour, 0.35f) else Color.White,
                        shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 3f), 16f),
                    ),
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A line in short bursts: what's being sung now and the word before it that belongs with it. */
private fun bursts(words: List<Sung>): List<List<Sung>> {
    val out = mutableListOf<MutableList<Sung>>()
    for (w in words) {
        val last = out.lastOrNull()
        if (last == null || last.size >= 2 || last.sumOf { it.text.length + 1 } + w.text.length > 10) out += mutableListOf(w) else last += w
    }
    return out
}

/** Narrow heavy capitals, one burst at a time, thrown in sideways. */
@Composable
private fun Headline(words: List<Sung>, now: () -> Long, size: TextUnit) {
    val parts = remember(words) { bursts(words) }
    val time = now()
    val at = parts.indexOfLast { it.first().start <= time + 60 }.coerceAtLeast(0)
    AnimatedContent(
        at,
        transitionSpec = {
            (slideInHorizontally(Motion.fluid(0.28f, 0.75f)) { it / 2 } + fadeIn()) togetherWith (slideOutHorizontally(Motion.fluid(0.25f, 1f)) { -it / 2 } + fadeOut(Motion.fluid(0.15f)))
        },
        contentAlignment = Alignment.Center,
    ) { i ->
        val settle = remember { androidx.compose.animation.core.Animatable(0f) }
        androidx.compose.runtime.LaunchedEffect(Unit) { settle.animateTo(1f, Motion.fluid(0.32f, 0.8f, 0.002f)) }
        BasicText(
            parts.getOrNull(i).orEmpty().joinToString(" ") { it.text }.uppercase(),
            Modifier.fillMaxWidth().graphicsLayer { scaleX = 1.7f - 0.7f * settle.value; scaleY = 0.85f + 0.15f * settle.value }
                .blur((14f * (1f - settle.value).coerceIn(0f, 1f)).dp, BlurredEdgeTreatment.Unbounded),
            TextStyle(fontFamily = Tall, fontSize = size, lineHeight = size * 1.15f, color = Color.White, textAlign = TextAlign.Center, shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 5f), 20f)),
            softWrap = false,
        )
    }
}

/** Where the earlier words are written on the wall: across, down (from the middle), and their lean. */
private val Spots = listOf(
    Triple(-270f, -140f, -8f), Triple(260f, -115f, 6f), Triple(-260f, 118f, 5f), Triple(270f, 150f, -6f),
    Triple(20f, -175f, 3f), Triple(-20f, 178f, -4f),
)

/** The burst being sung large in the middle, the lines already sung left about it in a hurried hand. */
@Composable
private fun Mural(lines: List<LyricsLine>, index: Int, words: List<Sung>, now: () -> Long, colour: Color) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        for (j in (index - Spots.size).coerceAtLeast(0) until index) {
            val text = lead(lines[j].text).split(' ').take(3).joinToString(" ").uppercase()
            if (text.isBlank()) continue
            val (x, y, lean) = Spots[j % Spots.size]
            val age = index - j
            BasicText(
                text,
                Modifier.graphicsLayer { translationX = x * density; translationY = y * density; rotationZ = lean },
                TextStyle(fontFamily = Hand, fontSize = 30.sp, color = lerp(Color.White, colour, 0.25f).copy(alpha = (0.42f - 0.05f * age).coerceAtLeast(0.1f))),
                softWrap = false,
            )
        }
        Headline(words, now, 128.sp)
    }
}

/** Seen through a round lens: the middle of each row swells and the ends fall away. */
@Composable
private fun Fisheye(words: List<Sung>, now: () -> Long, colour: Color, size: TextUnit) {
    val rows = remember(words) {
        val out = mutableListOf<MutableList<Sung>>()
        for (w in words) {
            val row = out.lastOrNull()
            if (row == null || row.sumOf { it.text.length + 1 } + w.text.length > 18) out += mutableListOf(w) else row += w
        }
        out
    }
    val time = now()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEach { row ->
            val letters = row.flatMapIndexed { i, w -> (if (i > 0) listOf(' ' to w) else emptyList()) + w.text.uppercase().map { it to w } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                letters.forEachIndexed { i, (letter, w) ->
                    val across = if (letters.size < 2) 0f else (i.toFloat() / (letters.size - 1)) * 2f - 1f
                    BasicText(
                        letter.toString(),
                        Modifier.graphicsLayer {
                            val swell = 1.38f - 0.62f * across * across
                            scaleX = 0.8f + 0.2f * swell
                            scaleY = swell
                            rotationY = across * 40f
                        },
                        TextStyle(
                            fontFamily = DeskSans, fontWeight = FontWeight.Bold, fontSize = size, lineHeight = size * 1.45f,
                            color = if (time >= w.start) lerp(Color.White, colour, if (time < w.end) 0.8f else 0.05f) else Color.White.copy(alpha = 0.32f),
                            shadow = Shadow(Color.Black.copy(alpha = 0.5f), Offset(0f, 3f), 12f),
                        ),
                    )
                }
            }
        }
    }
}

/** Typed as it's sung, letter by letter, with the cursor at the end. */
@Composable
private fun Typed(words: List<Sung>, now: () -> Long, colour: Color, size: TextUnit) {
    val time = now()
    val whole = words.joinToString(" ") { it.text }
    val typed = words.joinToString(" ") { w -> w.text.take((progress(w, time) * w.text.length * 1.4f).toInt().coerceAtMost(w.text.length)) }.trimEnd()
    val cursor = if (time / 400 % 2 == 0L) "▌" else " "
    // The whole line holds its place unseen, so what's typed doesn't wander as it grows.
    val shown = androidx.compose.ui.text.buildAnnotatedString {
        append(typed)
        pushStyle(androidx.compose.ui.text.SpanStyle(color = colour)); append(cursor); pop()
        pushStyle(androidx.compose.ui.text.SpanStyle(color = Color.Transparent, shadow = Shadow(Color.Transparent))); append(whole.drop(typed.length)); pop()
    }
    BasicText(shown, Modifier.fillMaxWidth(), TextStyle(fontFamily = Mono, fontSize = size, lineHeight = size * 1.3f, color = Color(0xFFF4F1EA), textAlign = TextAlign.Center, shadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(3f, 3f), 4f)))
}

/** The letters ride a wave; those already sung are filled with the colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Waving(words: List<Sung>, now: () -> Long, colour: Color, size: TextUnit) {
    val time = now()
    var before = 0
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        words.forEach { w ->
            val first = before
            before += w.text.length + 1
            val done = progress(w, time) * w.text.length
            val singing = time >= w.start && time < w.end + 150
            Row(Modifier.padding(horizontal = (size.value * 0.14f).dp)) {
                w.text.forEachIndexed { i, letter ->
                    BasicText(
                        letter.toString(),
                        Modifier.graphicsLayer { translationY = kotlin.math.sin(time / 230f - (first + i) * 0.55f) * size.value * (if (singing) 0.14f else 0.05f) * density },
                        TextStyle(
                            fontFamily = DeskSans, fontWeight = FontWeight.Bold, fontSize = size, lineHeight = size * 1.35f,
                            color = if (i < done) lerp(colour, Color.White, 0.2f) else Color.White.copy(alpha = 0.45f),
                            shadow = Shadow(if (i < done) colour.copy(alpha = 0.7f) else Color.Black.copy(alpha = 0.5f), Offset.Zero, 22f),
                        ),
                    )
                }
            }
        }
    }
}
