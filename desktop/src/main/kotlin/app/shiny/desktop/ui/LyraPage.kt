@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.shiny.desktop.ui

import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.offset
import app.aether.core.lyrics.Lyrics
import app.aether.core.lyrics.LyricsLine
import app.aether.core.lyrics.LyricsRequest
import app.aether.core.lyrics.LyricsResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.shiny.desktop.lyra.Phase
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/*
 * DJ Lyra's own room: a ring of white particles on black, the picture of her listening. At rest it breathes; while
 * the listener speaks it ruffles with their voice; while she thinks it turns; while she speaks it beats with her
 * voice; and while a song plays it moves with the music. Below it, what she heard and what she said, a key to hold
 * while speaking (for when the keyboard's keys can't reach her), and a line to write to her. At the right, the song
 * that's on, in its own colour, and what's been said.
 */

private const val Particles = 1400

/** Each particle's place on the ring, drawn once: its angle, how far off the ring it sits, its drift and its size. */
private class RingDust(seed: Int) {
    val angle = FloatArray(Particles)
    val off = FloatArray(Particles)
    val drift = FloatArray(Particles)
    val phase = FloatArray(Particles)
    val big = BooleanArray(Particles)

    init {
        val r = java.util.Random(seed.toLong())
        for (i in 0 until Particles) {
            angle[i] = (r.nextFloat() * 2 * PI).toFloat()
            // Most close to the ring, a few further out: a soft edge, not a line.
            off[i] = (r.nextGaussian() * 0.06).toFloat()
            drift[i] = 0.4f + r.nextFloat() * 1.2f
            phase[i] = r.nextFloat() * 6.283f
            big[i] = r.nextFloat() < 0.18f
        }
    }
}

/** The ring, moving with [energy] (0 to 1) and turning faster while [thinking]. */
@Composable
fun ParticleRing(energy: () -> Float, thinking: () -> Boolean, modifier: Modifier = Modifier, scatter: () -> Float = { 0f }) {
    val dust = remember { RingDust(7) }
    var t by remember { mutableFloatStateOf(0f) }
    var swing by remember { mutableFloatStateOf(0f) }
    var turn by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            t += dt
            // Eased towards what's heard: quick to rise, slower to settle, as a light meter is.
            val want = energy().coerceIn(0f, 1f)
            val k = if (want > swing) 1f - exp(-dt * 18f) else 1f - exp(-dt * 4f)
            swing += (want - swing) * k
            turn += dt * (if (thinking()) 1.6f else 0.12f)
        }
    }
    Canvas(modifier) {
        val c = Offset(size.width / 2, size.height / 2)
        val ring = size.minDimension * 0.34f
        val breath = 0.012f * sin(t * 1.1f)
        val small = ArrayList<Offset>(Particles)
        val large = ArrayList<Offset>(Particles / 4)
        for (i in 0 until Particles) {
            val a = dust.angle[i] + turn * dust.drift[i]
            // A few slow waves round the ring, their height set by what's heard.
            val wave = sin(a * 3f + t * 2.1f + dust.phase[i]) * 0.5f + sin(a * 7f - t * 3.3f) * 0.3f + sin(a * 13f + t * 5f + dust.phase[i]) * 0.2f
            // Leaving for the song's words: each grain flies outward at a speed of its own, as dust blown off.
            val away = scatter().let { it * it } * (1.2f + dust.phase[i] * 0.45f)
            val r = ring * (1f + dust.off[i] * (1f + swing * 2.5f) + breath + wave * swing * 0.28f + away)
            val p = Offset(c.x + cos(a) * r, c.y + sin(a) * r)
            if (dust.big[i]) large += p else small += p
        }
        // A faint light inside, brighter with the sound.
        drawCircle(Brush.radialGradient(0f to Color.White.copy(alpha = 0.06f + swing * 0.10f), 1f to Color.Transparent, center = c, radius = ring * 1.3f), ring * 1.3f, c)
        val left = 1f - scatter().coerceIn(0f, 1f)
        drawPoints(small, PointMode.Points, Color.White.copy(alpha = (0.55f + swing * 0.3f) * left), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawPoints(large, PointMode.Points, Color.White.copy(alpha = 0.85f * left), strokeWidth = 2.6.dp.toPx(), cap = StrokeCap.Round)
    }
}

/** Whether the right panel is open as the page opens: the snapshots draw it closed too. */
var LyraPanelStartsOpen = true

@Composable
fun LyraPage() {
    val app = LocalApp.current
    val lyra = app.lyra
    val state by lyra.state.collectAsState()
    val talk by lyra.talk.collectAsState()
    val prefs by app.settings.prefs.collectAsState()
    val playback by app.player.playback.collectAsState()
    val mic by lyra.microphone.level.collectAsState()
    val voice by lyra.voiceLevel.collectAsState()
    val music by app.player.engine.level.collectAsState()
    val now = rememberUpdatedState(Triple(state.phase, mic, voice))
    val song = rememberUpdatedState(music)
    val track = playback.current
    // The panel on the right (DJ mode, what's playing, the conversation) steps aside to the right when a song begins,
    // and comes back with the key in the corner.
    var panelOpen by remember { mutableStateOf(LyraPanelStartsOpen) }
    var lastSong by remember { mutableStateOf(track?.id) }
    LaunchedEffect(track?.id) { if (track != null && track.id != lastSong) panelOpen = false; lastSong = track?.id }
    val panel by androidx.compose.animation.core.animateFloatAsState(if (panelOpen) 1f else 0f, Motion.fluid(0.5f, 0.92f, 0.002f))
    // The song's words, when it has words in time: the ring's dust leaves it and becomes their constellations, while
    // she isn't listening or speaking (then the ring comes back, to show it).
    val sound by app.player.engine.sound.collectAsState()
    val words by androidx.compose.runtime.produceState<List<LyricsLine>?>(null, track?.id, track?.artistLine) {
        value = null
        val t = track ?: return@produceState
        if (t.artistLine.isBlank()) return@produceState
        val r = runCatching { app.lyrics(LyricsRequest(t.id.toString(), t.title, t.artistLine, t.album?.title, t.durationMs)) }.getOrNull()
        value = ((r as? LyricsResult.Found)?.lyrics as? Lyrics.Synced)?.lines?.takeIf { it.isNotEmpty() }
    }
    // Only once the singing is about to begin: through the intro the ring keeps moving with the music.
    val firstSung = words?.firstOrNull { it.text.isNotBlank() }?.startMs ?: Long.MAX_VALUE
    val sky = words != null && state.phase == Phase.Resting && !sound.loading && sound.positionMs >= firstSung - 1_500
    val scatter by androidx.compose.animation.core.animateFloatAsState(if (sky) 1f else 0f, Motion.fluid(1.1f, 0.95f, 0.002f))
    val position = rememberUpdatedState(sound.positionMs)
    Box(Modifier.fillMaxSize()) {
    Row(Modifier.fillMaxSize().padding(start = PageEdge, end = PageEdge, top = 30.dp, bottom = PageFoot - 20.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Txt("DJ Lyra", Type.name("DJ Lyra"), Modifier.fillMaxWidth())
            Spacer(Modifier.height(4.dp))
            val keys = if (lyra.keysReady) "Mantén ${lyra.keysName} en cualquier ventana, o el botón de abajo, y háblale." else "Las teclas no están activas: usa el botón de abajo, o revisa Ajustes → DJ Lyra."
            Txt(keys, Type.Aside, Modifier.fillMaxWidth(), color = Ink.Grey)
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
                val side = minOf(maxWidth, maxHeight)
                // The constellations, coming up as the dust leaves the ring.
                words?.let { lines ->
                    if (scatter > 0.01f) Constellations(lines, japanese = null, position = position, playing = sound.playing,
                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = ((scatter - 0.25f) / 0.75f).coerceIn(0f, 1f) })
                }
                if (scatter < 0.99f) ParticleRing(
                    scatter = { scatter },
                    energy = {
                        val (phase, m, v) = now.value
                        when (phase) {
                            Phase.Listening -> m * 1.6f
                            Phase.Speaking -> v
                            Phase.Thinking -> 0.18f
                            Phase.Resting -> song.value * 2.2f
                        }
                    },
                    thinking = { now.value.first == Phase.Thinking },
                    modifier = Modifier.size(side),
                )
                if (scatter < 0.5f) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = side * 0.5f).graphicsLayer { alpha = 1f - scatter * 2f }) {
                    Strapline(when (state.phase) { Phase.Listening -> "Escuchando"; Phase.Thinking -> "Pensando"; Phase.Speaking -> "Hablando"; Phase.Resting -> "Lista" })
                    val line = when (state.phase) { Phase.Listening -> ""; Phase.Thinking -> state.heard; else -> state.said }
                    if (line.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Txt(line, Type.Aside, align = TextAlign.Center, maxLines = 4, color = if (state.phase == Phase.Thinking) Ink.Grey else Ink.White)
                    }
                }
            }
            HoldToTalk(enabled = prefs.lyraOn && lyra.ready)
            Spacer(Modifier.height(14.dp))
            WriteToLyra()
            state.trouble?.let { Spacer(Modifier.height(8.dp)); Txt(it, Type.Body, color = Ink.Grey) }
        }
        // The panel, its room growing and shrinking with it, sliding out past the right edge.
        Box(Modifier.width((380 * panel).dp).fillMaxHeight().clipToBounds()) {
        Column(Modifier.requiredWidth(340.dp).fillMaxHeight().align(Alignment.TopStart).offset(x = (40 + 340 * (1f - panel)).dp).graphicsLayer { alpha = panel.coerceIn(0f, 1f) }) {
            Spacer(Modifier.height(44.dp))
            DjControls()
            Spacer(Modifier.height(26.dp))
            Strapline("Sonando")
            Spacer(Modifier.height(12.dp))
            if (track == null) Txt("Nada todavía. Pídele algo a Lyra.", Type.Aside, color = Ink.Grey)
            else {
                // Beside its title, so the DJ's panel and the conversation keep their room.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Picture(track.artwork, 360, Modifier.size(96.dp))
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Txt(track.title, Type.Title, maxLines = 2)
                        Txt(track.artistLine, Type.Body, color = Ink.Grey, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
            Strapline("Conversación")
            Spacer(Modifier.height(10.dp))
            val list = rememberLazyListState()
            LaunchedEffect(talk.size) { if (talk.isNotEmpty()) list.animateScrollToItem(talk.lastIndex) }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (talk.isEmpty()) item { Txt("Aquí aparece lo que le pides y lo que te responde.", Type.Body, color = Ink.Dim) }
                items(talk) { l ->
                    Column(Modifier.fillMaxWidth()) {
                        Strapline(if (l.mine) "Tú" else "Lyra", color = Ink.Dim)
                        Txt(l.text, Type.Body, color = if (l.mine) Ink.Grey else Ink.White)
                    }
                }
            }
        }
        }
    }
    // The key that opens and closes the panel, always in the top right corner.
    RoundKey(if (panelOpen) Glyph.Forward else Glyph.Back, { panelOpen = !panelOpen },
        Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = PageEdge), size = 40.dp, mark = 15.dp)
    }
}

/**
 * Her DJ mode: on and off, the set's mood as it plays, moods to ask for at once, and how often she talks between songs.
 */
@Composable
private fun DjControls() {
    val app = LocalApp.current
    val dj by app.lyra.dj.state.collectAsState()
    val prefs by app.settings.prefs.collectAsState()
    val asking by app.lyra.awaitingMood.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Strapline("Modo DJ", Modifier.weight(1f))
        // On while a set plays, or while she waits for the answer to her question.
        LiquidSwitch(dj.on || asking, { on -> if (on) app.lyra.startDj() else app.lyra.stopDj() })
    }
    Spacer(Modifier.height(10.dp))
    when {
        dj.on && dj.theme.isNotBlank() -> Txt(dj.theme, Type.Title, maxLines = 1)
        dj.on -> Txt("Armando tu tanda…", Type.Title, color = Ink.Grey, maxLines = 1)
        else -> Txt("Ella elige, va cambiando el ambiente y te habla entre canciones.", Type.Body, color = Ink.Grey)
    }
    if (dj.on && dj.planning && dj.theme.isNotBlank()) Txt("Eligiendo la siguiente tanda…", Type.Body, color = Ink.Dim)
    dj.trouble?.let { Spacer(Modifier.height(6.dp)); Txt(it, Type.Body, color = Ink.Grey) }
    if (app.lyra.awaitingMood.collectAsState().value) {
        Spacer(Modifier.height(6.dp))
        Txt("Decile qué querés con ${app.lyra.keysName} o el botón: urbano, en inglés, cumbia…", Type.Body, color = Ink.White)
    }
    Spacer(Modifier.height(12.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // A mood asked for now: a new set of it at once. The one chosen stays lit while it plays, and says so while
        // its set is being put together.
        listOf("Relajarme" to "algo para relajarme", "Energía" to "algo con energía", "Urbano" to "algo urbano", "Sorpréndeme" to "sorpréndeme con algo distinto")
            .forEach { (name, mood) ->
                val chosen = dj.on && dj.mood == mood
                Pill(if (chosen && dj.planning) "Armando…" else name, { app.lyra.djMood(mood) }, lit = chosen)
            }
    }
    Spacer(Modifier.height(12.dp))
    Strapline("Cuánto habla", color = Ink.Dim)
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("poco" to "Poco", "normal" to "Normal", "mucho" to "Mucho").forEach { (v, name) ->
            Pill(name, { app.settings.change { it.copy(lyraDjTalk = v) } }, lit = prefs.lyraDjTalk == v)
        }
    }
}

/** A round key to hold while speaking, as the keyboard's keys do: down, she listens; up, she acts. */
@Composable
private fun HoldToTalk(enabled: Boolean) {
    val lyra = LocalApp.current.lyra
    val state by lyra.state.collectAsState()
    val held = state.phase == Phase.Listening
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(64.dp).clip(CircleShape)
                .background(if (held) Color.White else Color.White.copy(alpha = 0.06f))
                .border(1.dp, Ink.Edge, CircleShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val down = awaitPointerEvent()
                            if (down.changes.any { it.pressed }) {
                                lyra.press()
                                do { val e = awaitPointerEvent() } while (e.changes.any { it.pressed })
                                lyra.release()
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) { Icon(Glyph.Mic, size = 26.dp, color = if (held) Color.Black else Ink.White) }
        Spacer(Modifier.width(16.dp))
        Txt(if (held) "Suelta cuando termines" else "Mantén pulsado y háblale", Type.TitleSmall, color = if (enabled) Ink.White else Ink.Dim)
    }
}

/** A line to write a request in, for when speaking isn't possible. */
@Composable
private fun WriteToLyra() {
    val lyra = LocalApp.current.lyra
    var text by remember { mutableStateOf("") }
    fun send() { lyra.ask(text.trim()); text = "" }
    Row(
        Modifier.widthIn(max = 520.dp).fillMaxWidth().clip(CircleShape).background(Color.White.copy(alpha = 0.06f)).border(1.dp, Ink.Edge, CircleShape).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Txt("O escríbele: «pon algo de Feid»", Type.Body, color = Ink.Dim, maxLines = 1)
            BasicTextField(
                text, { text = it.replace("\n", "") }, singleLine = true,
                textStyle = Type.Body.copy(color = Ink.White), cursorBrush = SolidColor(Ink.White),
                keyboardActions = KeyboardActions(onDone = { send() }),
                modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Enter) { send(); true } else false },
            )
        }
        if (text.isNotBlank()) MarkKey(Glyph.Forward, { send() }, size = 18.dp)
    }
}
