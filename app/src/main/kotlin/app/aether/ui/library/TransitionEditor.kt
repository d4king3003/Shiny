@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.art.Picture
import app.aether.core.designsystem.component.GlassCircle
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.Strapline
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Motion
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.Track
import app.aether.mix.CurvePoint
import app.aether.mix.DjMix
import app.aether.mix.EqMove
import app.aether.mix.FilterMove
import app.aether.mix.SongAnalysis
import app.aether.mix.Transition
import app.aether.mix.TransitionStyle
import app.aether.mix.VolumeCurve
import app.aether.ui.common.LocalContainer
import app.aether.ui.detail.KeyMark
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.round

/*
 * The transition between two songs of a playlist, shaped by hand on the phone, as on the computer: the end of the first
 * song over the start of the second, each its wave on a lane of its own, the stretch where they sound together between
 * two marks. A lane dragged sideways moves its song under the transition; the tab at the foot of the right-hand mark
 * makes it longer or shorter; each lands on the nearest beat when let go. Points on the curves: a touch on a line makes
 * one, a point dragged goes where it's taken, a point touched twice goes. Every change is kept at once; leaving asks
 * whether to keep them.
 */

/**
 * Which hand-drawn curve the points belong to, and its colour: the one place in the app with colours of its own, so the
 * three lines can be told apart over each other (the listener asked for them).
 */
enum class Curve(val label: String, val color: Color) {
    Volume("Volumen", Color(0xFF4DA3FF)),
    Bass("Ecualizador", Color(0xFFF2C14E)),
    Filter("Filtro", Color(0xFFFF6FC8)),
}

/** The editor over the whole screen, between [a] and [b] of [playlist]; [onPreview] plays the passage across [a]→[b]. */
@Composable
fun TransitionEditor(playlist: Long, a: Track, b: Track, onPreview: (Transition) -> Unit, onClose: () -> Unit) {
    val container = LocalContainer.current
    val transitions = container.transitions
    // As it was when the editor opened: what "Deshacer" puts back.
    val kept = remember(playlist, a.id, b.id) { transitions.between(playlist, a, b) }
    val first by produceState<SongAnalysis?>(null, a.id) { value = container.analysis.now(a) }
    val second by produceState<SongAnalysis?>(null, b.id) { value = container.analysis.now(b) }
    val firstMs = a.durationMs ?: first?.durationMs ?: 0L
    val secondMs = b.durationMs ?: second?.durationMs ?: 0L
    var shape by remember(playlist, a.id, b.id) { mutableStateOf(kept) }
    var touched by remember(playlist, a.id, b.id) { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    // The automatic transition once both songs are measured, unless there's one already.
    LaunchedEffect(first, second) { if (shape == null && first != null && second != null) shape = DjMix.plan(first, second, firstMs) }
    var open by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf(Curve.Volume) }
    // The lanes drawn taller, to place points closely.
    var tall by remember { mutableStateOf(false) }

    /** A change, kept at once: it's what the playlist plays from now on, heard at once if the passage is playing. */
    fun change(changed: Transition) {
        // Touched by the listener: theirs now, and Automix leaves it alone.
        val t = changed.copy(automatic = false, note = "")
        shape = t
        touched = true
        transitions.set(playlist, a, b, t)
    }
    fun close() { if (touched) leaving = true else onClose() }

    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(onBack = ::close)
        Box(Modifier.fillMaxSize().background(Ink.Black)) {
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt("Editar transición", EdHead, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.clip(RoundedCornerShape(5.dp)).background(AutomixGreenEditor).padding(horizontal = 6.dp, vertical = 1.dp)) {
                        Txt("Beta", EdSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W700), color = Ink.Black)
                    }
                    Spacer(Modifier.weight(1f))
                    // Saved as it changes: "Guardar" closes; lit once something was changed.
                    Box(
                        Modifier.clip(CircleShape).background(if (touched) AutomixGreenEditor else AutomixGreenEditor.copy(alpha = 0.22f))
                            .clickable { touched = false; onClose() }.padding(horizontal = 18.dp, vertical = 9.dp),
                    ) { Txt("Guardar", EdLabel, color = if (touched) Ink.Black else AutomixGreenEditor.copy(alpha = 0.7f)) }
                    Spacer(Modifier.width(6.dp))
                    PlainKey("Ampliar", { tall = !tall }) { expandMark(tall) }
                    PlainKey("Cerrar", ::close) { closeMark() }
                }
                Spacer(Modifier.height(18.dp))
                SongLine(a, first)
                Spacer(Modifier.height(12.dp))
                val t = shape
                val f = first
                val s = second
                if (t == null || f == null || s == null) {
                    Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                        Txt(
                            if (first == null && second == null) "Midiendo las dos canciones…" else "Midiendo…\nsin Wi-Fi solo se miden las descargadas.",
                            Type.Aside, color = Ink.Grey, align = TextAlign.Center,
                        )
                    }
                } else {
                    Lanes(a, b, t, f, s, firstMs, secondMs, editing, tall, { onPreview(t) }, ::change)
                }
                // Why Automix planned it so.
                if (t != null && t.note.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.padding(top = 6.dp).size(7.dp).clip(CircleShape).background(AutomixGreenEditor))
                        Spacer(Modifier.width(10.dp))
                        Txt(t.note, EdSmall, color = Ink.Grey)
                    }
                }
                Spacer(Modifier.height(12.dp))
                SongLine(b, second)
                if (t != null && f != null && s != null) {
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
                    LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            // The listener's own: its three curves become points to move.
                            PresetChip("Personalizada", own) { change(t.ownVolume().ownBass().ownFilter()) }
                        }
                        items(TransitionStyle.entries.size) { k ->
                            val style = TransitionStyle.entries[k]
                            PresetChip(style.label, !own && t.style == style, sparkle = style == TransitionStyle.Auto) {
                                // Its length in bars of the tempo it's mixed at.
                                val tempo = if (t.synced) s.bpm else f.bpm
                                change(if (style == TransitionStyle.Auto) DjMix.plan(f, s, firstMs) else t.with(style, tempo, firstMs))
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    // Each row opens its choices, and its curve becomes the one whose points are moved on the lanes.
                    Chooser(Curve.Volume, t.volume.label, VolumeCurve.entries.map { it.label }, open == "v", editing == Curve.Volume, { editing = Curve.Volume; open = if (open == "v") null else "v" }) { i -> val c = VolumeCurve.entries[i]; change(if (c == VolumeCurve.Custom) t.ownVolume() else t.copy(volume = c)); if (c == VolumeCurve.Custom) editing = Curve.Volume; open = null }
                    Chooser(Curve.Bass, t.eq.label, EqMove.entries.map { it.label }, open == "e", editing == Curve.Bass, { editing = Curve.Bass; open = if (open == "e") null else "e" }) { i -> val m = EqMove.entries[i]; change(if (m == EqMove.Custom) t.ownBass() else t.copy(eq = m)); if (m == EqMove.Custom) editing = Curve.Bass; open = null }
                    Chooser(Curve.Filter, t.filter.label, FilterMove.entries.map { it.label }, open == "f", editing == Curve.Filter, { editing = Curve.Filter; open = if (open == "f") null else "f" }) { i -> val m = FilterMove.entries[i]; change(if (m == FilterMove.Custom) t.ownFilter() else t.copy(filter = m)); if (m == FilterMove.Custom) editing = Curve.Filter; open = null }
                    // Beats matched: the outgoing song at the incoming one's tempo through the transition, its pitch kept.
                    val match = Transition.matchSpeed(f, s)
                    Row(CardRow, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Txt("Sincronización de ritmos", EdLabel)
                            Txt(when {
                                f.bpm == null || s.bpm == null -> "No se pudo medir el tempo de las dos: no se pueden sincronizar sus ritmos. Suena como una mezcla normal."
                                f.beatMs == null || s.beatMs == null -> "No se encontraron sus golpes con seguridad: no se pueden sincronizar sus ritmos. Suena como una mezcla normal."
                                match == 1f -> "Las dos van al mismo tempo: sus golpes ya coinciden."
                                match == null -> "Sus tempos están demasiado lejos (${round(f.bpm!!).toInt()} y ${round(s.bpm!!).toInt()} BPM) para sincronizar sus ritmos sin que se note. Suena como una mezcla normal."
                                t.synced -> "La primera va a ${round(f.bpm!! * t.speed).toInt()} BPM mientras se mezclan, sin cambiar su tono, y los golpes coinciden."
                                else -> "Cada una a su tempo."
                            }, EdSmall, color = Ink.Grey)
                        }
                        if (match != null && match != 1f) { Spacer(Modifier.width(12.dp)); MixSwitch(t.synced) { on -> change(t.copy(speed = if (on) match else 1f)) } }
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
                        GlassPill("Volver a la transición normal", icon = Glyph.Trash, small = true, onClick = {
                            transitions.set(playlist, a, b, null)
                            touched = false
                            onClose()
                        })
                    }
                    Spacer(Modifier.height(14.dp))
                    Txt("Cada cambio se guarda al momento y se oye con el botón del centro. Arrastra cada onda para elegir dónde sale la primera y dónde entra la segunda; la pestaña de abajo la alarga, o elige cuántas barras dura. Toca Volumen, Ecualizador o Filtro para mover los puntos de esa línea: toca la línea para crear uno y arrástralo; tócalo dos veces seguidas para quitarlo.", EdSmall, color = Ink.Dim)
                    Spacer(Modifier.height(30.dp))
                }
            }
            // Leaving with changes: keep them, or put back what was there.
            if (leaving) {
                Box(
                    Modifier.fillMaxSize().background(Color(0xCC000000)).clickable(remember { MutableInteractionSource() }, null) { leaving = false },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier.padding(28.dp).clip(RoundedCornerShape(26.dp)).background(Color(0xFF161616))
                            .border(0.8.dp, Ink.White.copy(alpha = 0.22f), RoundedCornerShape(26.dp)).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Txt("¿Te quedas con los cambios?", Type.Title, align = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        Txt(if (kept == null) "Si los deshaces, entre estas dos canciones vuelve la transición normal." else "Si los deshaces, vuelve la transición como estaba.", Type.Body, color = Ink.Grey, align = TextAlign.Center)
                        Spacer(Modifier.height(18.dp))
                        Row {
                            GlassPill("Deshacer", small = true, onClick = { transitions.set(playlist, a, b, kept); leaving = false; onClose() })
                            Spacer(Modifier.width(10.dp))
                            GlassPill("Mantener", icon = Glyph.Check, lit = true, small = true, onClick = { leaving = false; onClose() })
                        }
                    }
                }
            }
        }
    }
}

/** Automix's green, on its notes here as on the list. */
private val AutomixGreenEditor = Color(0xFF5BF0A0)

/** The key that picks which curve's points are edited: its colour, lit when it's the one. */
@Composable
private fun CurveKey(curve: Curve, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(if (on) curve.color.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f))
            .border(1.dp, if (on) curve.color else Ink.Faint, CircleShape).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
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
        Box(Modifier.size(26.dp).clip(RoundedCornerShape(4.dp)).background(Ink.Coal)) { Picture(t.artwork.url(120), 120, Modifier.fillMaxSize()) }
        Spacer(Modifier.width(10.dp))
        // "title • artist" on one line.
        androidx.compose.foundation.text.BasicText(
            androidx.compose.ui.text.buildAnnotatedString {
                pushStyle(androidx.compose.ui.text.SpanStyle(color = Ink.White, fontWeight = androidx.compose.ui.text.font.FontWeight.W700)); append(t.title); pop()
                pushStyle(androidx.compose.ui.text.SpanStyle(color = Ink.Grey)); if (t.artistLine.isNotBlank()) append(" • " + t.artistLine); pop()
            },
            Modifier.weight(1f), style = EdLabel, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        measured?.bpm?.let { Spacer(Modifier.width(8.dp)); Txt("${round(it).toInt()} BPM", EdSmall, color = Ink.Grey) }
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
    val turn by animateFloatAsState(if (open) 180f else 0f, Motion.fluid(0.5f, 0.8f), label = "chevron")
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(CardGrey)
        .border(1.dp, if (editing) curve.color.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(10.dp))) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 15.dp),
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

/** The cards' grey, the key's lilac, the waves' amber. */
private val CardGrey = Color(0xFF1C1C1E)
private val KeyLilac = Color(0xFFD6B4FF)
private val WaveAmber = Color(0xFFE29A4B)
private val CardRow = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(10.dp)).background(CardGrey).padding(horizontal = 16.dp, vertical = 13.dp)

/** One preset: white when it's the one; Auto with a small sparkle. */
@Composable
private fun PresetChip(label: String, on: Boolean, sparkle: Boolean = false, small: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(if (on) Ink.White else CardGrey).clickable(onClick = onClick)
            .padding(horizontal = if (small) 12.dp else 14.dp, vertical = if (small) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sparkle) {
            val c = if (on) Ink.Black else Ink.White
            Canvas(Modifier.size(12.dp)) {
                val m = size.width / 2
                val star = Path().apply {
                    moveTo(m, 0f); quadraticTo(m, m, size.width, m); quadraticTo(m, m, m, size.height); quadraticTo(m, m, 0f, m); quadraticTo(m, m, m, 0f); close()
                }
                drawPath(star, c)
            }
            Spacer(Modifier.width(6.dp))
        }
        Txt(label, if (small) EdSmall.copy(fontSize = 13.sp) else EdLabel.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.W500), color = if (on) Ink.Black else Ink.White, maxLines = 1)
    }
}

/** On or off: green when on. */
@Composable
private fun MixSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val at by animateFloatAsState(if (on) 1f else 0f, Motion.fluid(0.35f, 0.75f), label = "mixswitch")
    Box(
        Modifier.size(width = 48.dp, height = 28.dp).clip(CircleShape)
            .background(androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.18f), AutomixGreenEditor, at))
            .clickable { onChange(!on) },
    ) {
        Box(Modifier.offset(x = (3 + 20 * at).dp, y = 3.dp).size(22.dp).clip(CircleShape).background(Ink.White))
    }
}

/** A bare key of the header: what [draw] draws, in a 36 dp touch. */
@Composable
private fun PlainKey(what: String, onClick: () -> Unit, draw: DrawScope.() -> Unit) {
    Canvas(Modifier.size(36.dp).clip(CircleShape).clickable(onClickLabel = what, onClick = onClick).padding(10.dp), onDraw = draw)
}

/** Two corner arrows: outwards to draw the lanes taller, inwards to bring them back. */
private fun DrawScope.expandMark(inwards: Boolean) {
    val w = size.width
    val st = Stroke(1.6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    val k = w * 0.38f
    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
        drawPath(Path().apply { moveTo(x + dx * k, y); lineTo(x, y); lineTo(x, y + dy * k) }, Ink.White, style = st)
    }
    if (!inwards) { corner(w, 0f, -1f, 1f); corner(0f, w, 1f, -1f) } else { corner(w * 0.6f, w * 0.4f, 1f, -1f); corner(w * 0.4f, w * 0.6f, -1f, 1f) }
    drawLine(Ink.White, Offset(w * 0.6f, w * 0.4f), Offset(w, 0f), 1.6.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(Ink.White, Offset(w * 0.4f, w * 0.6f), Offset(0f, w), 1.6.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
}

private fun DrawScope.closeMark() {
    val w = size.width
    drawLine(Ink.White, Offset(w * 0.1f, w * 0.1f), Offset(w * 0.9f, w * 0.9f), 1.6.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
    drawLine(Ink.White, Offset(w * 0.9f, w * 0.1f), Offset(w * 0.1f, w * 0.9f), 1.6.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
}

/** On or off, a knob of light sliding in a dark capsule on a spring. */
@Composable
internal fun GlideSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val at by animateFloatAsState(if (on) 1f else 0f, Motion.fluid(0.35f, 0.75f), label = "switch")
    Box(
        Modifier.size(width = 52.dp, height = 30.dp).clip(CircleShape)
            .background(androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.85f), at))
            .border(0.8.dp, Ink.White.copy(alpha = 0.3f), CircleShape)
            .clickable { onChange(!on) },
    ) {
        Box(Modifier.offset(x = (3 + 22 * at).dp, y = 3.dp).size(24.dp).clip(CircleShape).background(androidx.compose.ui.graphics.lerp(Ink.White, Ink.Black, at)))
    }
}

/**
 * The two songs' waves around the transition, on a time line that starts a little before it and ends a little after,
 * with the curve being edited ([editing]) over each lane and its points. A touch on its line makes a point there; a
 * point dragged goes where it's taken (the first and last only up and down); a point touched twice goes. Dragged
 * anywhere else, a lane moves its song under the transition, and the tab of the right-hand mark makes it longer.
 */
@Composable
private fun Lanes(a: Track, b: Track, t: Transition, first: SongAnalysis, second: SongAnalysis, firstMs: Long, secondMs: Long, editing: Curve, tall: Boolean, onPreview: () -> Unit, onChange: (Transition) -> Unit) {
    val container = LocalContainer.current
    val playback by container.playback.state.collectAsStateWithLifecycle()
    val position by container.playback.position.collectAsStateWithLifecycle()
    var heldView by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    // How close the lanes are drawn (two fingers spread over them), and from where: only the view, never the sound.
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
    val latest = rememberUpdatedState(t)
    val editingNow = rememberUpdatedState(editing)
    var lastTap by remember { mutableStateOf(0L to Offset.Zero) }
    val playingHere = (playback.current?.id == a.id || playback.current?.id == b.id) && playback.isPlaying
    // Where the passage is, in ms from the transition's start: one clock across both songs. While the incoming song is
    // still getting to its place (it loads, silent, ahead of being heard) the clock runs on by itself: never back.
    val clock = remember { longArrayOf(Long.MIN_VALUE, 0L) }
    val passage: Long? = run {
        val heardInMs = (t.heardFrom * t.lengthMs).toLong()
        val raw = when (playback.current?.id) {
            a.id -> ((position - t.outStartMs) / t.speed.coerceAtLeast(0.1f)).toLong()
            b.id -> ((position - t.inStartMs) / t.inSpeed.coerceAtLeast(0.1f)).toLong() + heardInMs
            else -> null
        } ?: return@run null
        val now = android.os.SystemClock.elapsedRealtime()
        val running = clock[0] != Long.MIN_VALUE && now - clock[1] < 6_000 && playback.isPlaying
        val shown = if (running && raw < clock[0] - 150) clock[0] + (now - clock[1]) else raw
        if (!running || raw >= shown - 150) { clock[0] = raw; clock[1] = now }
        shown
    }
    val laneHeight by animateFloatAsState(if (tall) 400f else 240f, Motion.fluid(0.45f, 0.85f), label = "lanes")
    Box(contentAlignment = Alignment.Center) {
        Canvas(
            // From edge to edge of the screen: the songs run on past the transition's box on both sides.
            Modifier.fillMaxWidth().layout { m, c ->
                val bleed = 20.dp.roundToPx()
                val p = m.measure(c.copy(minWidth = c.maxWidth + 2 * bleed, maxWidth = c.maxWidth + 2 * bleed))
                layout(c.maxWidth, p.height) { p.place(-bleed, 0) }
            }.height(laneHeight.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            if (e.changes.count { it.pressed } >= 2) {
                                val change = e.calculateZoom()
                                val at = e.calculateCentroid().x
                                val w = size.width.toFloat()
                                val now = latest.value
                                val (sc, sx) = viewOf(now, w)
                                val msAt = (at - sx) / sc
                                val m = marginMs(now).toFloat()
                                zoom = (zoom * change).coerceIn(1f, 16f)
                                viewStart = msAt - at / w * ((now.lengthMs + 2 * m) / zoom)
                                e.changes.forEach { it.consume() }
                            }
                        } while (e.changes.any { it.pressed })
                    }
                }
                .pointerInput(firstMs, secondMs) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val now0 = latest.value
                        val (scale, startAt) = viewOf(now0, size.width.toFloat())
                        heldView = scale to startAt
                        val geo = Geometry(size.width.toFloat(), size.height.toFloat(), startAt, startAt + now0.lengthMs * scale)
                        val reach = 20.dp.toPx()
                        val kind = editingNow.value
                        var target: Grab = when {
                            abs(down.position.x - geo.endX) < reach * 1.3f && abs(down.position.y - geo.h / 2) < 30.dp.toPx() -> Grab.Length
                            else -> pointAt(now0, kind, geo, down.position, reach)?.let { (lane, i) -> Grab.Point(lane, i) }
                                ?: lineAt(now0, kind, geo, down.position, reach * 0.8f)?.let { lane ->
                                    val (made, i) = addPoint(now0, kind, lane, geo.p(down.position.x), geo.level(lane, down.position.y))
                                    onChange(made)
                                    Grab.Point(lane, i)
                                }
                                ?: if (down.position.y < geo.h / 2) Grab.FirstLane else Grab.SecondLane
                        }
                        // A second touch on a point, quickly: it goes.
                        val (when0, where0) = lastTap
                        if (target is Grab.Point && System.currentTimeMillis() - when0 < 400 && (where0 - down.position).getDistance() < reach) {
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
                            if (event.changes.count { it.pressed } >= 2) { moved = false; continue }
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
                                onChange(now.copy(lengthMs = (round(now.lengthMs.toDouble() / bar).coerceAtLeast(1.0) * bar).toLong()))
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
            // The transition's box: a rounded panel, the beats of the mix as faint lines across it.
            drawRoundRect(BoxGrey, Offset(startX, 0f), Size((endX - startX).coerceAtLeast(1f), size.height), CornerRadius(14.dp.toPx()))
            wave(first, 0f, laneH, startX, endX) { x -> val ms = (x - startX) / scale; t.outStartMs + (if (ms in 0f..t.lengthMs.toFloat()) ms * t.speed else if (ms > t.lengthMs) t.lengthMs * t.speed + (ms - t.lengthMs) else ms).toLong() }
            wave(second, laneH, laneH, startX, endX) { x -> val ms = (x - startX) / scale; t.inStartMs + (if (ms <= t.lengthMs) ms * t.inSpeed else t.lengthMs * t.inSpeed + (ms - t.lengthMs)).toLong() }
            // Each song's beats: the outgoing's just above the middle, the incoming's just below; a bar's first in green.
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
            fun ticks(s: SongAnalysis, lane: Int, xOf: (Double) -> Float) {
                val bpm = s.bpm ?: return
                val beat = 60_000.0 / bpm
                val from = (s.beatMs ?: return).toDouble()
                var k = 0
                var ms = from
                while (ms < s.durationMs) {
                    val x = xOf(ms)
                    if (x > size.width) break
                    if (x >= startX && x <= endX && lane == 0) {
                        // Inside the box, the mix's beats (the outgoing song's): a bar's first a little brighter.
                        val bar = k % 4 == 0
                        drawLine(Ink.White.copy(alpha = if (bar) 0.13f else 0.05f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    }
                    k++
                    ms = from + k * beat
                }
            }
            ticks(first, 0, ::xOfFirst)
            ticks(second, 1, ::xOfSecond)
            if (t.lengthMs > 0) {
                for (curve in Curve.entries.sortedBy { it == editing }) for (lane in 0..1) {
                    val line = Path()
                    for (k in 0..80) {
                        val p = k / 80f
                        val x = startX + (endX - startX) * p
                        val y = geo.y(lane, levelOf(t, curve, lane, p))
                        if (k == 0) line.moveTo(x, y) else line.lineTo(x, y)
                    }
                    val on = curve == editing
                    drawPath(line, curve.color.copy(alpha = if (on) 1f else 0.55f), style = Stroke(if (on) 2.6.dp.toPx() else 1.8.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    if (on) points(t, curve, lane).forEach { pt ->
                        val c = Offset(startX + (endX - startX) * pt.p, geo.y(lane, pt.v))
                        drawCircle(Ink.Black, 7.dp.toPx(), c)
                        drawCircle(curve.color, 7.dp.toPx(), c, style = Stroke(2.dp.toPx()))
                    }
                }
            }
            // The right edge's tab: drawn out or in, the transition is longer or shorter.
            drawRoundRect(Ink.White.copy(alpha = 0.9f), Offset(endX - 4.dp.toPx(), size.height / 2 - 14.dp.toPx()), Size(8.dp.toPx(), 28.dp.toPx()), CornerRadius(4.dp.toPx()))
            // One line across both lanes, moving on through the transition: where the passage is now. The outgoing song's
            // place before the transition; then the time since it began (the incoming song reaches its in point as it's
            // first heard, so its place tells the time as well).
            val playAt = passage?.let { startX + it * scale }
            if (playAt != null && playAt in 0f..size.width) {
                drawLine(AutomixGreenEditor, Offset(playAt, 0f), Offset(playAt, size.height), 2.dp.toPx())
            }
        }
        // In the middle: plays the passage from a little before it; while one of the two plays, stops it.
        PreviewKey(playingHere) { if (playingHere) container.playback.toggle() else onPreview() }
    }
    // Each song's tempo through the mix (the incoming one goes back to its own after it); free movement; two fingers draw closer.
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        first.bpm?.let { TempoStepper("Sale", it, t.speed) { v -> onChange(t.copy(speed = v)) } }
        second.bpm?.let { TempoStepper("Entra", it, t.inSpeed) { v -> onChange(t.copy(inSpeed = v)) } }
        SmallKey("Movimiento libre", FreeMove) { FreeMove = !FreeMove }
        if (zoom > 1.001f) SmallKey("Ver todo", false) { zoom = 1f; viewStart = Float.NaN }
    }
    // Its length in bars of the tempo it's mixed at (the incoming song's, when the beats are matched).
    val bpm = if (t.synced) second.bpm else first.bpm ?: second.bpm
    val barMs = bpm?.let { Transition.barsMs(1, it) }
    val bars = barMs?.let { t.lengthMs.toDouble() / it }
    var choosingBars by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().offset(y = (-16).dp), verticalAlignment = Alignment.CenterVertically) {
        Txt("Sale ${clock(t.outStartMs)}", EdSmall, Modifier.weight(1f), color = Ink.Dim)
        val whole = bars?.let { round(it) }?.takeIf { it >= 1 && abs(bars - it) < 0.05 }
        Box(
            Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xFF3A3A3C)).clickable { if (barMs != null) choosingBars = !choosingBars }
                .padding(horizontal = 14.dp, vertical = 7.dp),
        ) {
            Txt(when { t.lengthMs == 0L -> "Sin mezcla"; whole != null -> "${whole.toInt()} ${if (whole.toInt() == 1) "barra" else "barras"}"; else -> "%.1f s".format(t.lengthMs / 1000f) }, EdLabel.copy(fontSize = 13.sp))
        }
        Txt("Entra ${clock(t.inStartMs)}", EdSmall, Modifier.weight(1f), color = Ink.Dim, align = TextAlign.End)
    }
    if (choosingBars && bpm != null) {
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
            listOf(1, 2, 4, 8, 16).forEach { n ->
                PresetChip("$n", bars != null && abs(bars - n) < 0.05, small = true, onClick = {
                    // That many bars, ending where it ended: the outgoing song lets go that much earlier or later.
                    val length = Transition.barsMs(n, bpm)
                    val end = t.outStartMs + (t.lengthMs * t.speed).toLong()
                    val out = Transition.onBeat((end - (length * t.speed).toLong()).coerceAtLeast(0), first)
                    onChange(t.copy(lengthMs = length, outStartMs = out))
                    choosingBars = false
                })
            }
        }
    }
}

/** Whether what's dragged in the editor stays exactly where it's let go (kept while the app is open). */
private var FreeMove by mutableStateOf(false)

/** One song's tempo through the mix, small: its name, then − BPM +, half a BPM a step (white when it isn't its own). */
@Composable
private fun TempoStepper(label: String, bpm: Float, speed: Float, onSpeed: (Float) -> Unit) {
    val now = bpm * speed
    fun to(target: Float) = onSpeed((target / bpm).coerceIn(0.75f, 1.33f).let { if (abs(it - 1f) < 0.001f) 1f else it })
    Row(verticalAlignment = Alignment.CenterVertically) {
        Txt(label, Type.Label, color = Ink.Dim, upper = true)
        Spacer(Modifier.width(6.dp))
        GlassCircle(Glyph.Back, "Menos", { to(now - 0.5f) }, size = 30.dp, iconSize = 11.dp)
        Txt("%.1f".format(now), Type.Meta, Modifier.width(42.dp), color = if (speed == 1f) Ink.Grey else Ink.White, align = TextAlign.Center)
        GlassCircle(Glyph.Forward, "Más", { to(now + 0.5f) }, size = 30.dp, iconSize = 11.dp)
    }
}

/** A small key of words, lit when on. */
@Composable
private fun SmallKey(label: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape).background(if (on) Ink.White else Color.White.copy(alpha = 0.05f))
            .border(1.dp, if (on) Ink.White else Ink.Faint, CircleShape).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
    ) { Txt(label, Type.Label, color = if (on) Ink.Black else Ink.Grey, upper = true) }
}

/** A small square key over the lanes: a play mark, or a stop square while it plays. */
@Composable
private fun PreviewKey(playing: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(width = 46.dp, height = 32.dp).clip(shape).background(Color(0xE63A3A3C)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (playing) Box(Modifier.size(12.dp).clip(RoundedCornerShape(2.dp)).background(Ink.White))
        else Icon(Glyph.Play, size = 16.dp, color = Ink.White)
    }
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

private fun levelOf(t: Transition, curve: Curve, lane: Int, p: Float): Float = when (curve) {
    Curve.Volume -> t.gains(p).let { if (lane == 0) it.first else it.second }
    Curve.Bass -> t.bassLevels(p).let { if (lane == 0) it.first else it.second }
    Curve.Filter -> t.openness(p).let { if (lane == 0) it.first else it.second }
}

private fun isOwn(t: Transition, curve: Curve) = when (curve) {
    Curve.Volume -> t.volume == VolumeCurve.Custom
    Curve.Bass -> t.eq == EqMove.Custom
    Curve.Filter -> t.filter == FilterMove.Custom
}

private fun own(t: Transition, curve: Curve) = when (curve) { Curve.Volume -> t.ownVolume(); Curve.Bass -> t.ownBass(); Curve.Filter -> t.ownFilter() }

/** The points of a curve as drawn: its own when it's the listener's, otherwise its ends. */
private fun points(t: Transition, curve: Curve, lane: Int): List<CurvePoint> {
    val own = if (!isOwn(t, curve)) null else when (curve) {
        Curve.Volume -> if (lane == 0) t.outVolume else t.inVolume
        Curve.Bass -> if (lane == 0) t.outBass else t.inBass
        Curve.Filter -> if (lane == 0) t.outFilter else t.inFilter
    }
    return own?.sortedBy { it.p } ?: listOf(CurvePoint(0f, levelOf(t, curve, lane, 0f)), CurvePoint(1f, levelOf(t, curve, lane, 1f)))
}

private fun withPoints(t: Transition, curve: Curve, lane: Int, how: (List<CurvePoint>) -> List<CurvePoint>): Transition {
    val o = own(t, curve)
    return when (curve) {
        Curve.Volume -> if (lane == 0) o.copy(outVolume = how(o.outVolume.sortedBy { it.p })) else o.copy(inVolume = how(o.inVolume.sortedBy { it.p }))
        Curve.Bass -> if (lane == 0) o.copy(outBass = how(o.outBass.sortedBy { it.p })) else o.copy(inBass = how(o.inBass.sortedBy { it.p }))
        Curve.Filter -> if (lane == 0) o.copy(outFilter = how(o.outFilter.sortedBy { it.p })) else o.copy(inFilter = how(o.inFilter.sortedBy { it.p }))
    }
}

private fun pointAt(t: Transition, curve: Curve, geo: Geometry, at: Offset, reach: Float): Pair<Int, Int>? {
    if (!isOwn(t, curve)) return pointAt(own(t, curve), curve, geo, at, reach)
    for (lane in 0..1) points(t, curve, lane).forEachIndexed { i, pt ->
        val c = Offset(geo.startX + (geo.endX - geo.startX) * pt.p, geo.y(lane, pt.v))
        if ((c - at).getDistance() < reach) return lane to i
    }
    return null
}

private fun lineAt(t: Transition, curve: Curve, geo: Geometry, at: Offset, reach: Float): Int? {
    if (at.x < geo.startX - reach || at.x > geo.endX + reach) return null
    val p = geo.p(at.x)
    return (0..1).firstOrNull { lane -> abs(geo.y(lane, levelOf(t, curve, lane, p)) - at.y) < reach }
}

private fun addPoint(t: Transition, curve: Curve, lane: Int, p: Float, v: Float): Pair<Transition, Int> {
    val made = withPoints(t, curve, lane) { pts -> (pts + CurvePoint(p, v)).sortedBy { it.p } }
    val pts = points(made, curve, lane)
    return made to pts.indexOfFirst { it.p == p && it.v == v }.coerceAtLeast(0)
}

private fun movePoint(t: Transition, curve: Curve, lane: Int, i: Int, p: Float, v: Float): Transition = withPoints(t, curve, lane) { pts ->
    if (i !in pts.indices) return@withPoints pts
    val lo = if (i == 0) 0f else pts[i - 1].p + 0.01f
    val hi = if (i == pts.lastIndex) 1f else pts[i + 1].p - 0.01f
    val place = when (i) { 0 -> 0f; pts.lastIndex -> 1f; else -> p.coerceIn(lo, maxOf(lo, hi)) }
    pts.toMutableList().also { it[i] = CurvePoint(place, v) }
}

private fun removePoint(t: Transition, curve: Curve, lane: Int, i: Int): Transition = withPoints(t, curve, lane) { pts ->
    if (i <= 0 || i >= pts.lastIndex) pts else pts.filterIndexed { k, _ -> k != i }
}

/**
 * Both songs whole, on one line of time, the first above and the second below where the transition puts it, with the
 * stretch where they meet marked. Each row dragged sideways moves its song; while dragged it grows, to be read.
 */
@Composable
private fun Overview(t: Transition, first: SongAnalysis, second: SongAnalysis, firstMs: Long, secondMs: Long, onChange: (Transition) -> Unit) {
    var dragging by remember { mutableStateOf(0) } // 1: the first song, 2: the second
    val tall by animateFloatAsState(if (dragging != 0) 1f else 0f, Motion.fluid(0.4f, 0.85f), label = "overview")
    val latest = rememberUpdatedState(t)
    var heldSpan by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    fun span(t: Transition): Pair<Long, Long> {
        val secondAt = t.outStartMs + (t.lengthMs * t.speed).toLong() - (t.inStartMs + t.lengthMs)
        return minOf(0L, secondAt) to maxOf(firstMs, secondAt + secondMs).coerceAtLeast(1)
    }
    Canvas(
        Modifier.fillMaxWidth().height((52 + 40 * tall).dp).clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.03f)).border(1.dp, Ink.Hairline, RoundedCornerShape(12.dp))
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
        val secondAt = t.outStartMs + (t.lengthMs * t.speed).toLong() - (t.inStartMs + t.lengthMs)
        val (from, to) = heldSpan ?: span(t)
        val k = size.width / (to - from).toFloat()
        val rowH = size.height / 2
        fun row(s: SongAnalysis, offset: Long, top: Float, color: Color) {
            val mid = top + rowH / 2
            var x = 0f
            while (x < size.width) {
                val ms = (from + x / k).toLong() - offset
                if (ms in 0..s.durationMs) {
                    val h = rowH * 0.42f * s.loudnessAt(ms)
                    drawLine(color, Offset(x, mid - h), Offset(x, mid + h), 1.5.dp.toPx())
                }
                x += 2.dp.toPx()
            }
        }
        row(first, 0, 0f, if (dragging == 1) Ink.White else Ink.White.copy(alpha = 0.7f))
        row(second, secondAt, rowH, if (dragging == 2) Ink.White else Ink.Grey)
        val x0 = (t.outStartMs - from) * k
        val x1 = (t.outStartMs + t.lengthMs * t.speed - from) * k
        drawRoundRect(AutomixGreenEditor.copy(alpha = 0.16f), Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), size.height), CornerRadius(4.dp.toPx()))
        drawRoundRect(AutomixGreenEditor.copy(alpha = 0.8f), Offset(x0, 0f), Size((x1 - x0).coerceAtLeast(2f), size.height), CornerRadius(4.dp.toPx()), style = Stroke(1.dp.toPx()))
        val margin = marginMs(t)
        val v0 = (t.outStartMs - margin - from) * k
        val v1 = (t.outStartMs + t.lengthMs * t.speed + margin - from) * k
        drawRoundRect(Ink.White.copy(alpha = 0.85f), Offset(v0, 1f), Size((v1 - v0).coerceAtLeast(4f), size.height - 2f), CornerRadius(5.dp.toPx()), style = Stroke(1.5.dp.toPx()))
    }
}

/** How much of each song is shown before and after the transition. */
private fun marginMs(t: Transition) = maxOf(6_000L, t.lengthMs / 3)

private fun clock(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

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

private val BoxGrey = Color(0xFF2A2A2C)
