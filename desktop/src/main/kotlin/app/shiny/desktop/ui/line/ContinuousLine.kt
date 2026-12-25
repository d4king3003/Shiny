// Ported from PODIUM (feature/nowplaying/line, GPL-3.0), through AETHER's app/.../ui/lyrics/line/ContinuousLine.kt.
// On the desktop the drawing is Skia's, the same library Android's canvas stands on.
package app.shiny.desktop.ui.line

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.shiny.desktop.ui.LyricClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.Path
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathMeasure
import org.jetbrains.skia.PathOp
import org.jetbrains.skia.TextLine
import org.jetbrains.skia.Typeface

/**
 * Lyrics as one line: a white line writes the words by hand on black, flows from each phrase's last
 * letter into the next, and draws instrumental line art between them, a single drawing the display
 * follows. The drawing is a function of the playback position; a seek makes the pen retrace its route
 * to the new place, never a new drawing. It's prepared off the main thread for each song and display
 * shape; each frame only maps the position to a cursor and draws what's prepared. Time comes from a
 * [LyricClock]: the display's own frame times, leaning onto [positionNow]. Music never depends on
 * this: it reads the position, nothing else.
 */
@Composable
internal fun ContinuousLine(
    positionNow: () -> Long,
    script: LineScript,
    trackKey: String,
    advancing: Boolean,
    description: String,
    modifier: Modifier = Modifier,
) {
    // The desktop has no "reduce motion" setting of its own: the whole drawing, as the phone draws it by default.
    val reduced = false
    val density = LocalDensity.current.density
    BoxWithConstraints(modifier.fillMaxSize().semantics { contentDescription = description }) {
        val aspect = if (constraints.maxWidth > 0) constraints.maxHeight.toFloat() / constraints.maxWidth else 1f
        // Rounded so a resize by a pixel or two doesn't rebuild the drawing.
        val shape = (aspect * 50f).toInt() / 50f
        val outlines = remember { OutlineGlyphs() }
        val composition by produceState<LineComposition?>(null, script, trackKey, shape) {
            value = null
            value = withContext(Dispatchers.Default) {
                LineComposition(script, LineComposition.seedOf(trackKey), shape, { cp -> LineHand.glyph(cp) ?: outlines.glyph(cp) }, outlines::word)
            }
        }
        val current = composition ?: return@BoxWithConstraints
        val painter = remember(density) { LinePainter(density) }
        val frame = remember(current) { LineFrame() }
        val playhead = remember(current) { LinePlayhead() }
        val clock = remember(current) { LyricClock() }
        var tick by remember { mutableLongStateOf(0L) }
        val isAdvancing by rememberUpdatedState(advancing)
        val position by rememberUpdatedState(positionNow)
        LaunchedEffect(current) {
            var first = true
            var prepared = -1
            while (isActive) {
                val nanos = withFrameNanos { it }
                val at = clock.update(nanos, position(), isAdvancing)
                // A seek is what the clock couldn't explain by time passing.
                playhead.update(current.cursorAt(at), nanos / 1_000_000, clock.jumped && !first, reduced)
                current.frameAt(playhead.shown, reduced, frame)
                first = false
                tick++
                // Prepare the next sections' routes and their paths before the pen reaches them (once per section).
                if (frame.section != prepared) {
                    prepared = frame.section
                    val next = prepared + 1..minOf(prepared + 2, current.sections.lastIndex)
                    launch(Dispatchers.Default) { for (i in next) painter.prepare(current.geometry(i).path) }
                }
                // Paused and still: look for a seek a few times a second instead of every frame.
                if (!isAdvancing && !playhead.travelling) delay(PAUSED_POLL_MS)
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            @Suppress("UNUSED_EXPRESSION")
            tick // read in the draw phase: a new frame redraws without recomposing
            drawRect(LineInk.Paper)
            drawIntoCanvas { painter.draw(it.nativeCanvas, size.width, size.height, current, frame, reduced) }
        }
    }
}

/**
 * Characters the hand doesn't write (another script, a symbol), traced from the system font's
 * outline so the pen still draws them as line. Slanted like the hand, sized to its x-height, cached;
 * thread-safe (the composition is prepared off the main thread). Where the system's own face lacks a
 * character, the face Windows would fall back to for it is asked.
 */
internal class OutlineGlyphs {
    private val base: Typeface = FontMgr.default.legacyMakeTypeface("", FontStyle.NORMAL) ?: Typeface.makeEmpty()
    private val cache = HashMap<Int, Glyph?>()
    private val words = HashMap<String, Glyph?>()

    fun glyph(codePoint: Int): Glyph? = synchronized(this) {
        if (cache.containsKey(codePoint)) return cache[codePoint]
        build(codePoint).also { cache[codePoint] = it }
    }

    /**
     * A word with letters the hand doesn't write, traced whole (shaped, so joined scripts take their
     * joined forms); null for a word it does. Upright, and gone through in reading order.
     */
    fun word(word: String): Glyph? = synchronized(this) {
        if (handWrites(word)) return null
        if (words.containsKey(word)) return words[word]
        buildWord(word).also { words[word] = it }
    }

    private fun handWrites(word: String): Boolean {
        var i = 0
        while (i < word.length) {
            val cp = word.codePointAt(i)
            if (Character.isLetter(cp) && LineHand.glyph(cp) == null) return false
            i += Character.charCount(cp)
        }
        return true
    }

    /** A face that has [codePoint]: the system's own, or the one it falls back to. */
    private fun fontFor(codePoint: Int): Font {
        val face = if (base.getUTF32Glyph(codePoint) != 0.toShort()) base
        else FontMgr.default.matchFamilyStyleCharacter(null, FontStyle.NORMAL, null, codePoint) ?: base
        return Font(face, TEXT_SIZE)
    }

    /** [text] shaped in [font], as one outline at the origin (baseline at y 0), and how far it advances. */
    private fun outline(text: String, font: Font): Pair<Path, Float> {
        val out = PathBuilder()
        val line = TextLine.make(text, font)
        val glyphs = line.glyphs
        val positions = line.positions
        for (i in glyphs.indices) {
            val g = font.getPath(glyphs[i]) ?: continue
            out.addPath(g, positions[i * 2], positions[i * 2 + 1])
        }
        return out.detach() to line.width
    }

    private fun buildWord(word: String): Glyph? {
        val first = word.codePointAt(0)
        val (path, width) = outline(word, fontFor(first))
        // Joined letters overlap: as one outline, the pen doesn't draw the seams between them.
        val whole = runCatching { Path.makeCombining(PathBuilder().detach(), path, PathOp.UNION) }.getOrNull() ?: path
        val traced = contours(whole, slant = 0f)
        val ordered = if (LinePhraseSetter.isRightToLeft(word)) traced.sortedByDescending { edge(it, right = true) } else traced.sortedBy { edge(it, right = false) }
        return Glyph.traced(ordered, (width / 100f).coerceAtLeast(0.2f))
    }

    /** The contour's furthest x on one side (x and y alternate in it). */
    private fun edge(contour: FloatArray, right: Boolean): Float {
        var at = contour[0]
        for (i in contour.indices step 2) at = if (right) maxOf(at, contour[i]) else minOf(at, contour[i])
        return at
    }

    private fun build(codePoint: Int): Glyph? {
        if (Character.isWhitespace(codePoint) || Character.getType(codePoint) == Character.CONTROL.toInt()) return null
        val text = String(Character.toChars(codePoint))
        val (path, width) = outline(text, fontFor(codePoint))
        return Glyph.traced(contours(path, SLANT), (width / 100f).coerceAtLeast(0.2f))
    }

    /** Each contour of [path] as points along it (x and y alternating, in ems), slanted by [slant]. */
    private fun contours(path: Path, slant: Float): List<FloatArray> {
        val contours = ArrayList<FloatArray>()
        val measure = PathMeasure(path, false, 1f)
        val current = FloatList(64)
        do {
            val length = measure.length
            if (length <= 0f) continue
            current.clear()
            var d = 0f
            while (true) {
                val p = measure.getPosition(minOf(d, length)) ?: break
                current.add((p.x - p.y * slant) / 100f, p.y / 100f)
                if (d >= length) break
                d += STEP
            }
            if (current.size >= 4) contours += current.toArray()
        } while (measure.nextContour())
        return contours
    }

    private companion object {
        /** Sized so the system font's x-height meets the hand's (half an em). */
        const val TEXT_SIZE = 92f
        const val SLANT = 0.16f

        /** How far apart the points along an outline are, in the font's units (Android's approximation was 0.6 px). */
        const val STEP = 1.2f
    }
}

private const val PAUSED_POLL_MS = 250L
