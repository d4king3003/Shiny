@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.shiny.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.offset
import app.aether.core.model.Track
import app.aether.mix.CurvePoint
import app.aether.mix.DjMix
import app.aether.mix.EqMove
import app.aether.mix.FilterMove
import app.aether.mix.SongAnalysis
import app.aether.mix.Transition
import app.aether.mix.TransitionStyle
import app.aether.mix.VolumeCurve
import kotlin.math.abs
import kotlinx.coroutines.launch

/*
 * The transition between two songs of a playlist of the listener's, shaped by hand: the end of the first song over the
 * start of the second, each drawn as its wave on a lane of its own, with the stretch where they sound together between
 * two marks. A lane dragged sideways moves that song under the transition (where the first lets go, where the second
 * comes in); the right-hand mark dragged makes it longer or shorter; each lands on the nearest beat when let go. Above
 * the ready-made styles, below the three moves one by one. "Escuchar" plays the passage; "Guardar" keeps it.
 */

/** Whether what's dragged in the editor stays exactly where it's let go (kept while the app is open). */
private var FreeMove by mutableStateOf(false)

/** A small capsule between two songs of a playlist: the way into their transition, lit when it's the listener's own. */
@Composable
fun TransitionChip(custom: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, onPlay: (() -> Unit)? = null, automatic: Boolean = false) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // Its own transition, heard from the list: from a little before it, and the playlist goes on from there.
        if (onPlay != null) {
            Box(
                Modifier.size(24.dp).clip(RoundedCornerShape(7.dp)).background(Color.White.copy(alpha = 0.08f)).border(1.dp, LensRim, RoundedCornerShape(7.dp)).pressable(onPlay, hover = 0.8f),
                contentAlignment = Alignment.Center,
            ) { Icon(Glyph.Play, size = 10.dp, color = Ink.White) }
            Spacer(Modifier.width(6.dp))
        }
        Row(
            Modifier.clip(CircleShape)
                .background(if (custom && !automatic) Ink.White else Color.White.copy(alpha = 0.05f))
                .border(1.dp, if (automatic) androidx.compose.ui.graphics.SolidColor(AutomixGreen.copy(alpha = 0.6f)) else if (custom) androidx.compose.ui.graphics.SolidColor(Ink.White) else LensRim, CircleShape)
                .pressable(onClick, hover = 0.8f)
                .padding(horizontal = 14.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Automix's own: its green dot.
            if (automatic) { Box(Modifier.size(6.dp).clip(CircleShape).background(AutomixGreen)); Spacer(Modifier.width(7.dp)) }
            Txt(if (automatic) "Automix" else if (custom) "Transición personalizada" else "Transición", Type.Label, color = if (custom && !automatic) Ink.Black else if (automatic) Ink.White else Ink.Grey, upper = true)
        }
    }
}

@Composable
fun TransitionEditor(playlist: Long, a: Track, b: Track, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val app = LocalApp.current
    // As it was when the editor opened: what "Deshacer" puts back.
    val kept = remember(playlist, a.id, b.id) { app.library.transition(playlist, a, b) }
    val first by produceState<SongAnalysis?>(null, a.id) { value = app.analysis.now(a) }
    val second by produceState<SongAnalysis?>(null, b.id) { value = app.analysis.now(b) }
    val firstMs = a.durationMs ?: first?.durationMs ?: 0L
    val secondMs = b.durationMs ?: second?.durationMs ?: 0L
    var shape by remember(playlist, a.id, b.id) { mutableStateOf(kept) }
    // Whether the listener has changed anything since the editor opened.
    var touched by remember(playlist, a.id, b.id) { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    // The automatic transition once both songs are measured, unless the listener already has one of their own.
    LaunchedEffect(first, second) { if (shape == null && first != null && second != null) shape = DjMix.plan(first, second, firstMs) }
    var open by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(Curve.Volume) }
    // The lanes drawn taller, to place points closely.
    var tall by remember { mutableStateOf(false) }

    /**
     * A change, kept at once: it's what the playlist plays from now on, and what's heard if the passage is playing
     * (so there's nothing to save before listening). Leaving asks whether to keep it.
     */
    fun change(changed: Transition) {
        // Touched by the listener: theirs now, and Automix leaves it alone.
        val t = changed.copy(automatic = false, note = "")
        shape = t
        touched = true
        app.library.setTransition(playlist, a, b, t)
        if (app.player.trying?.let { it.first == a.id.value && it.second == b.id.value } == true) app.player.trying = Triple(a.id.value, b.id.value, t)
        app.player.transitionsChanged()
    }
    fun undo() {
        app.library.setTransition(playlist, a, b, kept)
        app.player.transitionsChanged()
    }
    // Leaving the editor leaves nothing being tried.
    DisposableEffect(Unit) { onDispose { app.player.trying = null } }
    Box(modifier.width(500.dp).fillMaxHeight()) {
    Column(
        Modifier.fillMaxSize()
            // On the page, not over the window's backdrop: deep glass with the lens's rim, as glass on a page is drawn.
            .clip(RoundedCornerShape(28.dp))
            .background(Color(0xFF0E0E0E))
            .border(1.dp, LensRim, RoundedCornerShape(28.dp))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt("Editar transición", EdHead, maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clip(RoundedCornerShape(5.dp)).background(AutomixGreen).padding(horizontal = 6.dp, vertical = 1.dp)) {
                Txt("Beta", EdSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W700), color = Ink.Black)
            }
            Spacer(Modifier.weight(1f))
            // Kept already as it's changed: this only closes, without asking. Lit once something was changed.
            Box(
                Modifier.clip(CircleShape).background(if (touched) AutomixGreen else AutomixGreen.copy(alpha = 0.22f))
                    .pressable({ touched = false; onClose() }, hover = 0.85f).padding(horizontal = 18.dp, vertical = 8.dp),
            ) { Txt("Guardar", EdLabel, color = if (touched) Ink.Black else AutomixGreen.copy(alpha = 0.75f)) }
            Spacer(Modifier.width(6.dp))
            PlainKey({ tall = !tall }) { expandMark(tall) }
            PlainKey({ if (touched) leaving = true else onClose() }) { closeMark() }
        }
        Spacer(Modifier.height(18.dp))
        SongLine(a, first)
        Spacer(Modifier.height(12.dp))
        val t = shape
        if (t == null || first == null || second == null) {
            Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                Txt("Midiendo las dos canciones…", Type.Aside, color = Ink.Grey)
            }
        } else {
            Lanes(a, b, t, first!!, second!!, firstMs, secondMs, editing, tall) { change(it) }
        }
        // Why Automix planned it so.
        if (t != null && t.note.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 6.dp).size(7.dp).clip(CircleShape).background(AutomixGreen))
                Spacer(Modifier.width(10.dp))
                Txt(t.note, EdSmall, color = Ink.Grey)
            }
        }
        Spacer(Modifier.height(12.dp))
        SongLine(b, second)
        if (t != null && first != null && second != null) {
            Spacer(Modifier.height(18.dp))
            // "Presets", between two hairlines.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(1.dp).background(Ink.White.copy(alpha = 0.12f)))
                Txt("Presets", EdSmall, Modifier.padding(horizontal = 12.dp), color = Ink.Grey)
                Box(Modifier.weight(1f).height(1.dp).background(Ink.White.copy(alpha = 0.12f)))
            }
            Spacer(Modifier.height(14.dp))
            val own = t.volume == VolumeCurve.Custom || t.eq == EqMove.Custom || t.filter == FilterMove.Custom ||
                TransitionStyle.entries.none { st -> t.style == st && t.volume == st.volume && t.eq == st.eq && t.filter == st.filter }
            // The presets in one line, moved along with the arrows (or the wheel).
            val styles = androidx.compose.foundation.lazy.rememberLazyListState()
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.lazy.LazyRow(Modifier.weight(1f), state = styles, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { PresetChip("Personalizada", own) { change(t.ownVolume().ownBass().ownFilter()) } }
                    items(TransitionStyle.entries.size) { k ->
                        val st = TransitionStyle.entries[k]
                        PresetChip(st.label, !own && t.style == st, sparkle = st == TransitionStyle.Auto) {
                            // Its length in bars of the tempo it's mixed at.
                            val tempo = if (t.synced) second?.bpm else first?.bpm
                            change(if (st == TransitionStyle.Auto) DjMix.plan(first, second, firstMs) else t.with(st, tempo, firstMs))
                        }
                    }
                }
                if (styles.canScrollBackward || styles.canScrollForward) {
                    Spacer(Modifier.width(8.dp))
                    RoundKey(Glyph.Back, { scope.launch { styles.animateScrollBy(-260f, Motion.fluid()) } }, size = 30.dp, mark = 11.dp, enabled = styles.canScrollBackward)
                    Spacer(Modifier.width(4.dp))
                    RoundKey(Glyph.Forward, { scope.launch { styles.animateScrollBy(260f, Motion.fluid()) } }, size = 30.dp, mark = 11.dp, enabled = styles.canScrollForward)
                }
            }
            Spacer(Modifier.height(14.dp))
            // Each row opens its choices, and its curve becomes the one whose points are moved on the lanes.
            Chooser(Curve.Volume, t.volume.label, VolumeCurve.entries.map { it.label }, open == "v", editing == Curve.Volume, { editing = Curve.Volume; open = if (open == "v") null else "v" }) { i -> val c = VolumeCurve.entries[i]; change(if (c == VolumeCurve.Custom) t.ownVolume() else t.copy(volume = c)); if (c == VolumeCurve.Custom) editing = Curve.Volume; open = null }
            Chooser(Curve.Bass, t.eq.label, EqMove.entries.map { it.label }, open == "e", editing == Curve.Bass, { editing = Curve.Bass; open = if (open == "e") null else "e" }) { i -> val m = EqMove.entries[i]; change(if (m == EqMove.Custom) t.ownBass() else t.copy(eq = m)); if (m == EqMove.Custom) editing = Curve.Bass; open = null }
            Chooser(Curve.Filter, t.filter.label, FilterMove.entries.map { it.label }, open == "f", editing == Curve.Filter, { editing = Curve.Filter; open = if (open == "f") null else "f" }) { i -> val m = FilterMove.entries[i]; change(if (m == FilterMove.Custom) t.ownFilter() else t.copy(filter = m)); if (m == FilterMove.Custom) editing = Curve.Filter; open = null }
            // Beats matched: the outgoing song at the incoming one's tempo through the transition, its pitch kept.
            val match = Transition.matchSpeed(first, second)
            Row(CardRow, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt("Sincronización de ritmos", EdLabel)
                    Txt(when {
                        first?.bpm == null || second?.bpm == null -> "No se pudo medir el tempo de las dos: no se pueden sincronizar sus ritmos. Suena como una mezcla normal."
                        first?.beatMs == null || second?.beatMs == null -> "No se encontraron sus golpes con seguridad: no se pueden sincronizar sus ritmos. Suena como una mezcla normal."
                        match == 1f -> "Las dos van al mismo tempo: sus golpes ya coinciden."
                        match == null -> "Sus tempos están demasiado lejos (${kotlin.math.round(first!!.bpm!!).toInt()} y ${kotlin.math.round(second!!.bpm!!).toInt()} BPM) para sincronizar sus ritmos sin que se note. Suena como una mezcla normal."
                        t.synced -> "La primera va a ${kotlin.math.round(first!!.bpm!! * t.speed).toInt()} BPM mientras se mezclan, sin cambiar su tono, y los golpes coinciden."
                        else -> "Cada una a su tempo."
                    }, EdSmall, color = Ink.Grey)
                }
                if (match != null && match != 1f) { Spacer(Modifier.width(12.dp)); MixSwitch(t.synced) { on -> change(t.copy(speed = if (on) match else 1f, inSpeed = 1f)) } }
            }
            Row(CardRow, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt("Eco", EdLabel)
                    Txt("La primera canción se repite y se apaga sobre la segunda.", EdSmall, color = Ink.Grey)
                }
                Spacer(Modifier.width(12.dp))
                MixSwitch(t.echo) { on -> change(t.copy(echo = on)) }
            }
            Row(CardRow, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt("Voces por turnos", EdLabel)
                    Txt("La voz de la primera se aparta pronto y la de la segunda espera a que se haya ido, para que no canten a la vez.", EdSmall, color = Ink.Grey)
                }
                Spacer(Modifier.width(12.dp))
                MixSwitch(t.voices) { on -> change(t.copy(voices = on)) }
            }
            if (kept != null || touched) {
                Spacer(Modifier.height(14.dp))
                Pill("Volver a la transición normal", {
                    app.library.setTransition(playlist, a, b, null)
                    app.player.transitionsChanged()
                    touched = false
                    onClose()
                }, icon = Glyph.Trash)
            }
            Spacer(Modifier.height(12.dp))
            Txt("Cada cambio se guarda al momento y se oye con el botón del centro. Arrastra cada onda para elegir dónde sale la primera y dónde entra la segunda; la pestaña de abajo la alarga, o elige cuántas barras dura. Elige Volumen, Ecualizador o Filtro para mover los puntos de esa línea: toca la línea para crear uno y arrástralo; doble clic en un punto lo quita.", EdSmall, color = Ink.Dim)
        }
    }
    // Leaving with changes: keep them, or put back what was there.
    if (leaving) {
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp)).background(Color(0xCC000000)).pressable({ leaving = false }, hover = 1f), contentAlignment = Alignment.Center) {
            Column(
                Modifier.padding(32.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF161616)).border(1.dp, LensRim, RoundedCornerShape(24.dp)).padding(26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Txt("¿Te quedas con los cambios?", Type.Title)
                Spacer(Modifier.height(8.dp))
                Txt(if (kept == null) "Si los deshaces, entre estas dos canciones vuelve la transición normal." else "Si los deshaces, vuelve la transición como estaba.", Type.Body, color = Ink.Grey, align = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.height(18.dp))
                Row {
                    Pill("Deshacer", { undo(); leaving = false; onClose() })
                    Spacer(Modifier.width(10.dp))
                    Pill("Mantener", { leaving = false; onClose() }, icon = Glyph.Check, lit = true)
                }
            }
        }
    }
    }
}

/** One song's tempo through the mix, small: its name, then − BPM +, half a BPM a step (lit when it isn't its own). */
@Composable
private fun TempoStepper(label: String, bpm: Float, speed: Float, onSpeed: (Float) -> Unit) {
    val now = bpm * speed
    fun to(target: Float) = onSpeed((target / bpm).coerceIn(0.75f, 1.33f).let { if (kotlin.math.abs(it - 1f) < 0.001f) 1f else it })
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt(label, Type.Label, color = Ink.Dim, upper = true)
        Spacer(Modifier.width(8.dp))
        RoundKey(Glyph.Back, { to(now - 0.5f) }, size = 24.dp, mark = 9.dp)
        Txt("%.1f".format(now), Type.Body, Modifier.width(44.dp), color = if (speed == 1f) Ink.Grey else Ink.White, align = androidx.compose.ui.text.style.TextAlign.Center)
        RoundKey(Glyph.Forward, { to(now + 0.5f) }, size = 24.dp, mark = 9.dp)
    }
}

/** A small key of words, lit when on. */
@Composable
private fun SmallKey(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(if (on) Ink.White else Color.White.copy(alpha = 0.05f))
            .border(1.dp, if (on) Ink.White else Ink.Faint, CircleShape).pressable(onClick, hover = 0.8f).padding(horizontal = 12.dp, vertical = 5.dp),
    ) { Txt(label, Type.Label, color = if (on) Ink.Black else Ink.Grey, upper = true) }
}

/** The key that picks which curve's points are edited: its colour, lit when it's the one. */
@Composable
private fun CurveKey(curve: Curve, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(if (on) curve.color.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f))
            .border(1.dp, if (on) curve.color else Ink.Faint, CircleShape).pressable(onClick, hover = 0.8f).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(curve.color))
        Spacer(Modifier.width(7.dp))
        Txt(curve.label, Type.Label, color = if (on) Ink.White else Ink.Grey, upper = true)
    }
}

/** A song as the editor names it: cover, title and artist, and its tempo and key when they're measured. */
@Composable
private fun SongLine(t: Track, measured: SongAnalysis?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Picture(t.artwork, 120, Modifier.size(26.dp), RoundedCornerShape(4.dp))
        Spacer(Modifier.width(10.dp))
        // "title • artist" on one line.
        androidx.compose.foundation.text.BasicText(
            androidx.compose.ui.text.buildAnnotatedString {
                pushStyle(androidx.compose.ui.text.SpanStyle(color = Ink.White, fontWeight = androidx.compose.ui.text.font.FontWeight.W700)); append(t.title); pop()
                pushStyle(androidx.compose.ui.text.SpanStyle(color = Ink.Grey)); if (t.artistLine.isNotBlank()) append(" • " + t.artistLine); pop()
            },
            Modifier.weight(1f), style = EdLabel, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        measured?.bpm?.let { Spacer(Modifier.width(8.dp)); Txt("${kotlin.math.round(it).toInt()} BPM", EdSmall, color = Ink.Grey) }
        measured?.camelot?.let {
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clip(RoundedCornerShape(5.dp)).background(KeyLilac).padding(horizontal = 5.dp, vertical = 1.dp)) {
                Txt(it, EdSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W700), color = Color(0xFF2A1745))
            }
        }
    }
}

/** One of the three moves: its name and the one chosen; opened, every one to choose from. */
@Composable
private fun Chooser(curve: Curve, chosen: String, all: List<String>, open: Boolean, editing: Boolean, onToggle: () -> Unit, onPick: (Int) -> Unit) {
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, Motion.fluid(0.5f, 0.8f), label = "chevron")
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(CardGrey)
        .border(1.dp, if (editing) curve.color.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(10.dp))) {
        Row(
            Modifier.fillMaxWidth().pressable(onToggle, hover = 0.9f).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(width = 3.dp, height = 14.dp).clip(RoundedCornerShape(2.dp)).background(curve.color))
            Spacer(Modifier.width(10.dp))
            Txt(curve.label, EdLabel, Modifier.weight(1f))
            Txt(chosen, EdSmall.copy(fontSize = 13.sp), color = Ink.Grey, maxLines = 1)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.graphicsLayer { rotationZ = turn }) { Icon(Glyph.Down, size = 12.dp, color = Ink.Grey) }
        }
        if (open) {
            FlowRow(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                all.forEachIndexed { i, label -> PresetChip(label, label == chosen, small = true) { onPick(i) } }
            }
        }
    }
}

/** The editor's own type: sans, as the rest of its panel. */
private val EdHead = Type.TitleSmall.copy(fontSize = 17.sp, letterSpacing = 0.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.W700, fontFeatureSettings = null)
private val EdLabel = Type.TitleSmall.copy(fontSize = 14.sp, letterSpacing = 0.sp, fontFeatureSettings = null)
private val EdSmall = Type.Label.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp)

/** The cards' grey, the key's lilac, the waves' amber, the box's grey. */
private val CardGrey = Color(0xFF1C1C1E)
private val KeyLilac = Color(0xFFD6B4FF)
private val WaveAmber = Color(0xFFE29A4B)
private val BoxGrey = Color(0xFF2A2A2C)
private val CardRow = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(CardGrey).padding(horizontal = 16.dp, vertical = 12.dp)

/** One preset: white when it's the one; Auto with a small sparkle. */
@Composable
private fun PresetChip(label: String, on: Boolean, sparkle: Boolean = false, small: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Ink.White else CardGrey).pressable(onClick, hover = 0.85f)
            .padding(horizontal = if (small) 12.dp else 14.dp, vertical = if (small) 7.dp else 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sparkle) {
            val c = if (on) Ink.Black else Ink.White
            Canvas(Modifier.size(12.dp)) {
                val m = size.width / 2
                drawPath(Path().apply { moveTo(m, 0f); quadraticTo(m, m, size.width, m); quadraticTo(m, m, m, size.height); quadraticTo(m, m, 0f, m); quadraticTo(m, m, m, 0f); close() }, c)
            }
            Spacer(Modifier.width(6.dp))
        }
        Txt(label, if (small) EdSmall.copy(fontSize = 13.sp) else EdLabel.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W500), color = if (on) Ink.Black else Ink.White, maxLines = 1)
    }
}

/** On or off: green when on. */
@Composable
private fun MixSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val at by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, Motion.fluid(0.35f, 0.75f), label = "mixswitch")
    Box(
        Modifier.size(width = 44.dp, height = 26.dp).clip(CircleShape)
            .background(androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.18f), AutomixGreen, at))
            .pressable({ onChange(!on) }, hover = 0.9f),
    ) {
        Box(Modifier.offset(x = (3 + 18 * at).dp, y = 3.dp).size(20.dp).clip(CircleShape).background(Ink.White))
    }
}

/** A bare key of the header: what [draw] draws, in a 34 dp touch. */
@Composable
private fun PlainKey(onClick: () -> Unit, draw: DrawScope.() -> Unit) {
    Canvas(Modifier.size(34.dp).clip(CircleShape).pressable(onClick, hover = 0.8f).padding(10.dp), onDraw = draw)
}

/** Two corner arrows: outwards to draw the lanes taller, inwards to bring them back. */
private fun DrawScope.expandMark(inwards: Boolean) {
    val w = size.width
    val st = Stroke(1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    val k = w * 0.38f
    fun corner(x: Float, y: Float, dx: Float, dy: Float) = drawPath(Path().apply { moveTo(x + dx * k, y); lineTo(x, y); lineTo(x, y + dy * k) }, Ink.White, style = st)
    if (!inwards) { corner(w, 0f, -1f, 1f); corner(0f, w, 1f, -1f) } else { corner(w * 0.6f, w * 0.4f, 1f, -1f); corner(w * 0.4f, w * 0.6f, -1f, 1f) }
    drawLine(Ink.White, Offset(w * 0.6f, w * 0.4f), Offset(w, 0f), 1.6.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(Ink.White, Offset(w * 0.4f, w * 0.6f), Offset(0f, w), 1.6.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
}

private fun DrawScope.closeMark() {
    val w = size.width
    drawLine(Ink.White, Offset(w * 0.1f, w * 0.1f), Offset(w * 0.9f, w * 0.9f), 1.6.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(Ink.White, Offset(w * 0.9f, w * 0.1f), Offset(w * 0.1f, w * 0.9f), 1.6.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
}

/**
 * The two songs' waves around the transition, on a time line that starts a little before it and ends a little after.
 * The first song is drawn as it is from where it lets go, the second from where it comes in. Over each lane, its
 * volume (a white line) and its bass (a dashed grey one) through the transition, each with its points: the one being
 * edited ([editing]) can be touched. A touch on its line makes a point there; a point dragged goes where it's taken
 * (the first and last only up and down); a point double-clicked goes. Dragged anywhere else, a lane moves its song
 * under the transition, and the right-hand mark makes it longer or shorter. The song playing, if it's one of the two,
 * has its place marked.
 */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun Lanes(a: Track, b: Track, t: Transition, first: SongAnalysis, second: SongAnalysis, firstMs: Long, secondMs: Long, editing: Curve, tall: Boolean, onChange: (Transition) -> Unit) {
    // How close the lanes are drawn (Ctrl and the wheel over them), and from where: only the view, never the sound.
    var zoom by remember { mutableStateOf(1f) }
    var viewStart by remember { mutableStateOf(Float.NaN) }
    /** The view's scale (px a ms) and where the transition starts on it, for [t] on a lane [w] px wide. */
    fun viewOf(t: Transition, w: Float): Pair<Float, Float> {
        val m = marginMs(t).toFloat()
        val full = t.lengthMs + 2 * m
        if (zoom <= 1.001f) return (w / full) to (m * w / full)
        val visible = full / zoom
        val start = (if (viewStart.isNaN()) -m else viewStart).coerceIn(-m, t.lengthMs + m - visible)
        val sc = w / visible
        return sc to (-start * sc)
    }
    val app = LocalApp.current
    val playback by app.player.playback.collectAsState()
    val sound by app.player.engine.sound.collectAsState()
    // The scale is held while dragging, so a mark that's dragged doesn't move the ground under it.
    var heldView by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    val latest = androidx.compose.runtime.rememberUpdatedState(t)
    val editingNow = androidx.compose.runtime.rememberUpdatedState(editing)
    var lastTap by remember { mutableStateOf(0L to Offset.Zero) }
    // Whether the passage across this transition is what's playing now.
    val previewing = app.player.trying?.let { it.first == a.id.value && it.second == b.id.value } == true &&
        (playback.current?.id == a.id || playback.current?.id == b.id) && sound.playing
    // Where the passage is as it's heard, read from the engine's own clock on every frame: one line across both lanes.
    var passageMs by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(a.id, b.id) {
        while (true) {
            androidx.compose.runtime.withFrameNanos { }
            val p = app.player.engine.passage
            passageMs = p?.takeIf { (it.from as? Track)?.id == a.id && (it.to as? Track)?.id == b.id }?.ms
        }
    }
    val laneHeight by androidx.compose.animation.core.animateFloatAsState(if (tall) 420f else 250f, Motion.fluid(0.45f, 0.85f), label = "lanes")
    Box(contentAlignment = Alignment.Center) {
    Canvas(
        // From edge to edge of the panel: the songs run on past the transition's box on both sides.
        Modifier.fillMaxWidth().layout { m, c ->
            val bleed = 24.dp.roundToPx()
            val p = m.measure(c.copy(minWidth = c.maxWidth + 2 * bleed, maxWidth = c.maxWidth + 2 * bleed))
            layout(c.maxWidth, p.height) { p.place(-bleed, 0) }
        }.height(laneHeight.dp)
            .pointerHoverIcon(PointerIcon.Hand)
            .onPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Scroll) { e ->
                if (!e.keyboardModifiers.isCtrlPressed) return@onPointerEvent
                val ch = e.changes.firstOrNull() ?: return@onPointerEvent
                val w = size.width.toFloat()
                val now = latest.value
                val (sc, sx) = viewOf(now, w)
                val msAt = (ch.position.x - sx) / sc
                val m = marginMs(now).toFloat()
                val full = now.lengthMs + 2 * m
                zoom = (zoom * if (ch.scrollDelta.y < 0) 1.25f else 1f / 1.25f).coerceIn(1f, 16f)
                viewStart = msAt - ch.position.x / w * (full / zoom)
                e.changes.forEach { it.consume() }
            }
            .pointerInput(firstMs, secondMs) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val now0 = latest.value
                    val (scale, startAt) = viewOf(now0, size.width.toFloat())
                    heldView = scale to startAt
                    val geo = Geometry(size.width.toFloat(), size.height.toFloat(), startAt, startAt + now0.lengthMs * scale)
                    val reach = 12.dp.toPx()
                    // What was touched: a point, a line, the length mark, or a lane.
                    val kind = editingNow.value
                    var target: Grab = when {
                        // The length's tab, at the foot of the right-hand mark (clear of the curves' end points).
                        abs(down.position.x - geo.endX) < reach * 1.5f && down.position.y > geo.h - 34.dp.toPx() -> Grab.Length
                        else -> pointAt(now0, kind, geo, down.position, reach)?.let { (lane, i) -> Grab.Point(lane, i) }
                            ?: lineAt(now0, kind, geo, down.position, reach)?.let { lane ->
                                // A touch on a line: a new point there, which the same touch then carries.
                                val (made, i) = addPoint(now0, kind, lane, geo.p(down.position.x), geo.level(lane, down.position.y))
                                onChange(made)
                                Grab.Point(lane, i)
                            }
                            ?: if (down.position.y < geo.h / 2) Grab.FirstLane else Grab.SecondLane
                    }
                    // A second click on a point, quickly: it goes.
                    val (when0, where0) = lastTap
                    if (target is Grab.Point && System.currentTimeMillis() - when0 < 350 && (where0 - down.position).getDistance() < reach) {
                        val g = target as Grab.Point
                        onChange(removePoint(latest.value, kind, g.lane, g.index))
                        lastTap = 0L to Offset.Zero
                        heldView = null
                        return@awaitEachGesture
                    }
                    lastTap = System.currentTimeMillis() to down.position
                    var moved = false
                    drag@ while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break@drag
                        if (!change.pressed) break@drag
                        val delta = change.position - change.previousPosition
                        if (delta == Offset.Zero) continue
                        moved = true
                        change.consume()
                        val now = latest.value
                        val ms = (delta.x / scale).toLong()
                        onChange(when (val g = target) {
                            Grab.FirstLane -> now.copy(outStartMs = (now.outStartMs - ms).coerceIn(0, (firstMs - (now.lengthMs * now.speed).toLong()).coerceAtLeast(0)))
                            Grab.SecondLane -> now.copy(inStartMs = (now.inStartMs - ms).coerceIn(0, (secondMs - now.lengthMs).coerceAtLeast(0)))
                            Grab.Length -> now.copy(lengthMs = (now.lengthMs + ms).coerceIn(0, 60_000))
                            is Grab.Point -> movePoint(now, kind, g.lane, g.index, geo.p(change.position.x), geo.level(g.lane, change.position.y))
                        })
                    }
                    // The length let go: a whole number of bars, when the tempo is known.
                    if (moved && target == Grab.Length && !FreeMove) {
                        val now = latest.value
                        val tempo = if (now.synced) second.bpm else first.bpm ?: second.bpm
                        if (tempo != null && now.lengthMs > 0) {
                            val bar = Transition.barsMs(1, tempo)
                            onChange(now.copy(lengthMs = (kotlin.math.round(now.lengthMs.toDouble() / bar).coerceAtLeast(1.0) * bar).toLong()))
                        }
                    }
                    // A lane let go lands on the nearest beat.
                    if (moved && !FreeMove && (target == Grab.FirstLane || target == Grab.SecondLane)) {
                        val now = latest.value
                        onChange(now.copy(outStartMs = Transition.onBeat(now.outStartMs, first).coerceIn(0, (firstMs - now.lengthMs).coerceAtLeast(0)),
                            inStartMs = Transition.onBeat(now.inStartMs, second).coerceIn(0, (secondMs - now.lengthMs).coerceAtLeast(0))))
                    }
                    heldView = null
                }
            },
    ) {
        val (scale, startX) = heldView ?: viewOf(t, size.width)
        val endX = startX + t.lengthMs * scale
        val geo = Geometry(size.width, size.height, startX, endX)
        val laneH = size.height / 2
        // The transition's box: a rounded panel, the mix's beats as faint lines across it.
        drawRoundRect(BoxGrey, Offset(startX, 0f), Size((endX - startX).coerceAtLeast(1f), size.height), CornerRadius(14.dp.toPx()))
        // Each lane's wave: at x, the song at its own place there (the outgoing at its own speed through the transition).
        wave(first, laneTop = 0f, laneH, startX, endX) { x -> val ms = (x - startX) / scale; t.outStartMs + (if (ms in 0f..t.lengthMs.toFloat()) ms * t.speed else if (ms > t.lengthMs) t.lengthMs * t.speed + (ms - t.lengthMs) else ms).toLong() }
        wave(second, laneTop = laneH, laneH, startX, endX) { x -> val ms = (x - startX) / scale; t.inStartMs + (if (ms <= t.lengthMs) ms * t.inSpeed else t.lengthMs * t.inSpeed + (ms - t.lengthMs)).toLong() }
        // Each song's beats, where they fall on the line: the outgoing song's just above the middle, the incoming
        // one's just below; a bar's first beat taller, in green. Lined up, the two songs are on the beat.
        fun xOfFirst(ms: Double): Float {
            val into = ms - t.outStartMs
            val inside = t.lengthMs * t.speed
            return when {
                into < 0 -> startX + (into * scale).toFloat()
                into <= inside -> startX + (into / t.speed * scale).toFloat()
                else -> endX + ((into - inside) * scale).toFloat()
            }
        }
        fun xOfSecond(ms: Double): Float {
            val into = ms - t.inStartMs
            val inside = t.lengthMs * t.inSpeed
            return if (into <= inside) startX + (into / t.inSpeed * scale).toFloat() else endX + ((into - inside) * scale).toFloat()
        }
        fun ticks(a: SongAnalysis, lane: Int, xOf: (Double) -> Float) {
            val bpm = a.bpm ?: return
            val beat = 60_000.0 / bpm
            val first = (a.beatMs ?: return).toDouble()
            // Only the beats on screen.
            var k = 0
            var ms = first
            while (ms < a.durationMs) {
                val x = xOf(ms)
                if (x > size.width) break
                if (x >= startX && x <= endX && lane == 0) {
                    // Inside the box, the mix's beats (the outgoing song's): a bar's first a little brighter.
                    val bar = k % 4 == 0
                    drawLine(Ink.White.copy(alpha = if (bar) 0.13f else 0.05f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                }
                k++
                ms = first + k * beat
            }
        }
        ticks(first, 0, ::xOfFirst)
        ticks(second, 1, ::xOfSecond)
        if (t.lengthMs > 0) {
            // The bass, dashed, and the volume, solid, for each song; the curve being edited is the brighter, with its points.
            for (curve in Curve.entries.sortedBy { it == editing }) for (lane in 0..1) {
                val line = Path()
                for (k in 0..80) {
                    val p = k / 80f
                    val v = levelOf(t, curve, lane, p)
                    val x = startX + (endX - startX) * p
                    val y = geo.y(lane, v)
                    if (k == 0) line.moveTo(x, y) else line.lineTo(x, y)
                }
                val on = curve == editing
                drawPath(line, curve.color.copy(alpha = if (on) 1f else 0.55f), style = Stroke(if (on) 2.6.dp.toPx() else 1.8.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                if (on) points(t, curve, lane).forEach { pt ->
                    val c = Offset(startX + (endX - startX) * pt.p, geo.y(lane, pt.v))
                    drawCircle(Ink.Black, 6.dp.toPx(), c)
                    drawCircle(curve.color, 6.dp.toPx(), c, style = Stroke(1.8.dp.toPx()))
                }
            }
        }
        // The two marks; the right-hand one is a handle.
        // The right edge's tab: drawn out or in, the transition is longer or shorter.
        drawRoundRect(Ink.White.copy(alpha = 0.9f), Offset(endX - 4.dp.toPx(), size.height / 2 - 14.dp.toPx()), Size(8.dp.toPx(), 28.dp.toPx()), CornerRadius(4.dp.toPx()))
        // Where the passage is: one line across both lanes, at what's sounding now.
        val playAt = passageMs?.let { startX + it * scale }
        if (playAt != null && playAt in 0f..size.width) {
            drawLine(AutomixGreen, Offset(playAt, 0f), Offset(playAt, size.height), 2.dp.toPx())
        }
    }
    // In the middle: plays the passage from a little before it; while it plays, stops it (the next play starts it over).
    PreviewKey(previewing) { if (previewing) app.player.engine.setPlaying(false) else app.player.tryTransition(a, b, t) }
    }
    // Each song's tempo through the mix (the incoming one goes back to its own after it); Ctrl and the wheel draw closer.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        first.bpm?.let { TempoStepper("Sale", it, t.speed) { v -> onChange(t.copy(speed = v)) } }
        Spacer(Modifier.width(18.dp))
        second.bpm?.let { TempoStepper("Entra", it, t.inSpeed) { v -> onChange(t.copy(inSpeed = v)) } }
        Spacer(Modifier.weight(1f))
        if (zoom > 1.001f) { SmallKey("Ver todo", false) { zoom = 1f; viewStart = Float.NaN }; Spacer(Modifier.width(8.dp)) }
        // Free movement: what's dragged stays exactly where it's let go, not pulled to the nearest beat or bar.
        SmallKey("Movimiento libre", FreeMove) { FreeMove = !FreeMove }
    }
    Spacer(Modifier.height(8.dp))
    // Its length in bars of the tempo it's mixed at (the incoming song's, when the beats are matched).
    val bpm = if (t.synced) second.bpm else first.bpm ?: second.bpm
    val barMs = bpm?.let { Transition.barsMs(1, it) }
    val bars = barMs?.let { t.lengthMs.toDouble() / it }
    var choosingBars by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Txt("Sale ${clock(t.outStartMs)}", EdSmall, Modifier.weight(1f), color = Ink.Dim)
        val whole = bars?.let { kotlin.math.round(it) }?.takeIf { it >= 1 && abs(bars - it) < 0.05 }
        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF3A3A3C)).pressable({ if (barMs != null) choosingBars = !choosingBars }, hover = 0.85f).padding(horizontal = 14.dp, vertical = 6.dp)) {
            Txt(when { t.lengthMs == 0L -> "Sin mezcla"; whole != null -> "${whole.toInt()} ${if (whole.toInt() == 1) "barra" else "barras"}"; else -> "%.1f s".format(t.lengthMs / 1000f) }, EdLabel.copy(fontSize = 13.sp))
        }
        Txt("Entra ${clock(t.inStartMs)}", EdSmall, Modifier.weight(1f), color = Ink.Dim, align = androidx.compose.ui.text.style.TextAlign.End)
    }
    if (choosingBars && barMs != null) {
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            listOf(1, 2, 4, 8, 16).forEach { n ->
                PresetChip("$n", bars != null && abs(bars - n) < 0.05, small = true, onClick = {
                    // That many bars, ending where it ended: the outgoing song lets go that much earlier or later.
                    val length = Transition.barsMs(n, bpm)
                    val end = t.outStartMs + (t.lengthMs * t.speed).toLong()
                    val out = Transition.onBeat((end - (length * t.speed).toLong()).coerceAtLeast(0), first)
                    onChange(t.copy(lengthMs = length, outStartMs = out))
                    choosingBars = false
                })
                Spacer(Modifier.width(6.dp))
            }
        }
    }
}

/** A small square key over the lanes: a play mark, or a stop square while the passage plays. */
@Composable
private fun PreviewKey(playing: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.size(width = 44.dp, height = 30.dp).clip(shape).background(Color(0xE63A3A3C)).pressable(onClick, hover = 0.8f),
        contentAlignment = Alignment.Center,
    ) {
        if (playing) Box(Modifier.size(11.dp).clip(RoundedCornerShape(2.dp)).background(Ink.White))
        else Icon(Glyph.Play, size = 15.dp, color = Ink.White)
    }
}

/**
 * Which hand-drawn curve the points belong to, and its colour: the one place in the app with colours of its own,
 * so the three lines can be told apart over each other (the listener asked for them).
 */
enum class Curve(val label: String, val color: Color) {
    Volume("Volumen", Color(0xFF4DA3FF)),
    Bass("Ecualizador", Color(0xFFF2C14E)),
    Filter("Filtro", Color(0xFFFF6FC8)),
}

/** What a touch on the lanes took hold of. */
private sealed interface Grab {
    data object FirstLane : Grab
    data object SecondLane : Grab
    data object Length : Grab
    data class Point(val lane: Int, val index: Int) : Grab
}

/** Where things are on the lanes: x for a place in the transition, y for a level in a lane, and back. */
private class Geometry(val w: Float, val h: Float, val startX: Float, val endX: Float) {
    private val laneH get() = h / 2
    fun p(x: Float) = if (endX - startX < 1f) 0f else ((x - startX) / (endX - startX)).coerceIn(0f, 1f)
    fun y(lane: Int, v: Float) = lane * laneH + laneH * (0.92f - 0.84f * v.coerceIn(0f, 1f))
    fun level(lane: Int, y: Float) = ((0.92f - (y - lane * laneH) / laneH) / 0.84f).coerceIn(0f, 1f)
}

/** The curve [curve] of [lane] (0 the outgoing song, 1 the incoming) at [p], 0 to 1. */
private fun levelOf(t: Transition, curve: Curve, lane: Int, p: Float): Float = when (curve) {
    Curve.Volume -> t.gains(p).let { if (lane == 0) it.first else it.second }
    Curve.Bass -> t.bassLevels(p).let { if (lane == 0) it.first else it.second }
    Curve.Filter -> t.openness(p).let { if (lane == 0) it.first else it.second }
}

/** Whether [curve] is already the listener's own in [t]. */
private fun isOwn(t: Transition, curve: Curve) = when (curve) {
    Curve.Volume -> t.volume == VolumeCurve.Custom
    Curve.Bass -> t.eq == EqMove.Custom
    Curve.Filter -> t.filter == FilterMove.Custom
}

/** [t] with [curve] made the listener's own. */
private fun own(t: Transition, curve: Curve) = when (curve) { Curve.Volume -> t.ownVolume(); Curve.Bass -> t.ownBass(); Curve.Filter -> t.ownFilter() }

/** The points of a curve as drawn: its own when it's the listener's, otherwise its ends (where a touch starts it). */
internal fun points(t: Transition, curve: Curve, lane: Int): List<CurvePoint> {
    val own = if (!isOwn(t, curve)) null else when (curve) {
        Curve.Volume -> if (lane == 0) t.outVolume else t.inVolume
        Curve.Bass -> if (lane == 0) t.outBass else t.inBass
        Curve.Filter -> if (lane == 0) t.outFilter else t.inFilter
    }
    return own?.sortedBy { it.p } ?: listOf(CurvePoint(0f, levelOf(t, curve, lane, 0f)), CurvePoint(1f, levelOf(t, curve, lane, 1f)))
}

/** [t] with its [curve] made the listener's own (starting from what it was), and that lane's points replaced by [how]. */
private fun withPoints(t: Transition, curve: Curve, lane: Int, how: (List<CurvePoint>) -> List<CurvePoint>): Transition {
    val o = own(t, curve)
    return when (curve) {
        Curve.Volume -> if (lane == 0) o.copy(outVolume = how(o.outVolume.sortedBy { it.p })) else o.copy(inVolume = how(o.inVolume.sortedBy { it.p }))
        Curve.Bass -> if (lane == 0) o.copy(outBass = how(o.outBass.sortedBy { it.p })) else o.copy(inBass = how(o.inBass.sortedBy { it.p }))
        Curve.Filter -> if (lane == 0) o.copy(outFilter = how(o.outFilter.sortedBy { it.p })) else o.copy(inFilter = how(o.inFilter.sortedBy { it.p }))
    }
}

/** The point of the edited curve under [at], if one is there: its lane and its place among that lane's points. */
private fun pointAt(t: Transition, curve: Curve, geo: Geometry, at: Offset, reach: Float): Pair<Int, Int>? {
    // Not yet the listener's own: its five points as they'd be made.
    if (!isOwn(t, curve)) return pointAt(own(t, curve), curve, geo, at, reach)
    for (lane in 0..1) points(t, curve, lane).forEachIndexed { i, pt ->
        val c = Offset(geo.startX + (geo.endX - geo.startX) * pt.p, geo.y(lane, pt.v))
        if ((c - at).getDistance() < reach) return lane to i
    }
    return null
}

/** The lane whose edited curve passes under [at], if one does. */
private fun lineAt(t: Transition, curve: Curve, geo: Geometry, at: Offset, reach: Float): Int? {
    if (at.x < geo.startX - reach || at.x > geo.endX + reach) return null
    val p = geo.p(at.x)
    return (0..1).firstOrNull { lane -> abs(geo.y(lane, levelOf(t, curve, lane, p)) - at.y) < reach }
}

/** A new point on a lane's curve at [p], [v]; answers the transition and the point's place among that lane's points. */
internal fun addPoint(t: Transition, curve: Curve, lane: Int, p: Float, v: Float): Pair<Transition, Int> {
    val made = withPoints(t, curve, lane) { pts -> (pts + CurvePoint(p, v)).sortedBy { it.p } }
    val pts = points(made, curve, lane)
    return made to pts.indexOfFirst { it.p == p && it.v == v }.coerceAtLeast(0)
}

/** A lane's point [i] moved to [p], [v]: between its neighbours, and the ends only up and down. */
internal fun movePoint(t: Transition, curve: Curve, lane: Int, i: Int, p: Float, v: Float): Transition = withPoints(t, curve, lane) { pts ->
    if (i !in pts.indices) return@withPoints pts
    val lo = if (i == 0) 0f else pts[i - 1].p + 0.01f
    val hi = if (i == pts.lastIndex) 1f else pts[i + 1].p - 0.01f
    val place = when (i) { 0 -> 0f; pts.lastIndex -> 1f; else -> p.coerceIn(lo, maxOf(lo, hi)) }
    pts.toMutableList().also { it[i] = CurvePoint(place, v) }
}

/** A lane's point [i] taken away (never the first or last). */
internal fun removePoint(t: Transition, curve: Curve, lane: Int, i: Int): Transition = withPoints(t, curve, lane) { pts ->
    if (i <= 0 || i >= pts.lastIndex) pts else pts.filterIndexed { k, _ -> k != i }
}

/**
 * Both songs whole, on one line of time, the first above and the second below where the transition puts it, with the
 * stretch where they meet marked: where in the songs the transition is. Under the pointer it grows, to be read.
 */
@Composable
private fun Overview(t: Transition, first: SongAnalysis, second: SongAnalysis, firstMs: Long, secondMs: Long, onChange: (Transition) -> Unit) {
    val hover = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val over by hover.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(0) } // 1: the first song, 2: the second
    val tall by androidx.compose.animation.core.animateFloatAsState(if (over || dragging != 0) 1f else 0f, Motion.fluid(0.4f, 0.85f))
    val latest = androidx.compose.runtime.rememberUpdatedState(t)
    // The whole span shown, held while dragging so the ground doesn't move under the hand.
    var heldSpan by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    fun span(t: Transition): Pair<Long, Long> {
        val secondAt = t.outStartMs + (t.lengthMs * t.speed).toLong() - (t.inStartMs + t.lengthMs)
        return minOf(0L, secondAt) to maxOf(firstMs, secondAt + secondMs).coerceAtLeast(1)
    }
    Canvas(
        Modifier.fillMaxWidth().height((44 + 56 * tall).dp).clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.03f)).border(1.dp, Ink.Hairline, RoundedCornerShape(12.dp))
            .hoverable(hover)
            .pointerHoverIcon(PointerIcon.Hand)
            // Each song dragged on its own row: the first moves where it lets go, the second where it comes in.
            .pointerInput(firstMs, secondMs) {
                detectHorizontalDragGestures(
                    onDragStart = { at -> dragging = if (at.y < size.height / 2) 1 else 2; heldSpan = span(latest.value) },
                    onDragEnd = {
                        val now = latest.value
                        if (!FreeMove) onChange(now.copy(outStartMs = Transition.onBeat(now.outStartMs, first).coerceIn(0, (firstMs - (now.lengthMs * now.speed).toLong()).coerceAtLeast(0)),
                            inStartMs = Transition.onBeat(now.inStartMs, second).coerceIn(0, (secondMs - now.lengthMs).coerceAtLeast(0))))
                        dragging = 0; heldSpan = null
                    },
                    onDragCancel = { dragging = 0; heldSpan = null },
                ) { change, dx ->
                    change.consume()
                    val (from, to) = heldSpan ?: span(latest.value)
                    val ms = (dx * (to - from) / size.width).toLong()
                    val now = latest.value
                    onChange(if (dragging == 1) now.copy(outStartMs = (now.outStartMs - ms).coerceIn(0, (firstMs - (now.lengthMs * now.speed).toLong()).coerceAtLeast(0)))
                        else now.copy(inStartMs = (now.inStartMs - ms).coerceIn(0, (secondMs - now.lengthMs).coerceAtLeast(0))))
                }
            },
    ) {
        // The second song starts where its in point meets the first's out point (the first's own time, near enough).
        val secondAt = t.outStartMs + (t.lengthMs * t.speed).toLong() - (t.inStartMs + t.lengthMs)
        val (from, to) = heldSpan ?: span(t)
        val k = size.width / (to - from).toFloat()
        val rowH = size.height / 2
        fun row(a: SongAnalysis, offset: Long, top: Float, color: Color) {
            val mid = top + rowH / 2
            var x = 0f
            while (x < size.width) {
                val ms = (from + x / k).toLong() - offset
                if (ms in 0..a.durationMs) {
                    val h = rowH * 0.42f * a.loudnessAt(ms)
                    drawLine(color, Offset(x, mid - h), Offset(x, mid + h), 1.5.dp.toPx())
                }
                x += 2.dp.toPx()
            }
        }
        row(first, 0, 0f, if (dragging == 1) Ink.White else Ink.White.copy(alpha = 0.7f))
        row(second, secondAt, rowH, if (dragging == 2) Ink.White else Ink.Grey)
        // Where they meet.
        val x0 = (t.outStartMs - from) * k
        val x1 = (t.outStartMs + t.lengthMs * t.speed - from) * k
        drawRoundRect(AutomixGreen.copy(alpha = 0.16f), Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), size.height), CornerRadius(4.dp.toPx()))
        drawRoundRect(AutomixGreen.copy(alpha = 0.8f), Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), size.height), CornerRadius(4.dp.toPx()), style = Stroke(1.dp.toPx()))
        // What the lanes below show: a white frame round it.
        val margin = marginMs(t)
        val v0 = (t.outStartMs - margin - from) * k
        val v1 = (t.outStartMs + t.lengthMs * t.speed + margin - from) * k
        drawRoundRect(Ink.White.copy(alpha = 0.85f), Offset(v0, 1f), Size((v1 - v0).coerceAtLeast(4f), size.height - 2f), CornerRadius(5.dp.toPx()), style = Stroke(1.5.dp.toPx()))
    }
}

/** How much of each song is shown before and after the transition. */
private fun marginMs(t: Transition) = maxOf(6_000L, t.lengthMs / 3)

/** A song's wave in a lane: its loudness as bars round the lane's middle, its bass drawn brighter within them. */
private fun DrawScope.wave(a: SongAnalysis, laneTop: Float, laneH: Float, boxFrom: Float, boxTo: Float, songMsAt: (Float) -> Long) {
    val mid = laneTop + laneH / 2
    val step = 2.dp.toPx()
    var x = 0f
    while (x < size.width) {
        val ms = songMsAt(x)
        if (ms in 0..a.durationMs) {
            // Inside the transition's box at full strength; outside it, a little quieter.
            val inside = x in boxFrom..boxTo
            val h = laneH * 0.36f * a.loudnessAt(ms)
            drawLine(WaveAmber.copy(alpha = if (inside) 0.95f else 0.6f), Offset(x, mid - h), Offset(x, mid + h), 1.4.dp.toPx())
            val hb = laneH * 0.36f * a.bassAt(ms)
            drawLine(Ink.White.copy(alpha = if (inside) 0.95f else 0.55f), Offset(x, mid - hb), Offset(x, mid + hb), 1.4.dp.toPx())
        }
        x += step
    }
}
