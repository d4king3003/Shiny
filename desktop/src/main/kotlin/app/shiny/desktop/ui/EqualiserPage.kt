package app.shiny.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aether.core.model.EqKind
import app.aether.core.model.EqMath
import app.aether.core.model.EqProfile
import app.aether.core.model.EqTunings
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

private const val Points = 160
private const val RangeDb = 12f
private val Marks = listOf(100f to "100", 1_000f to "1K", 10_000f to "10K")

private const val Notice =
    "Deja tus audífonos con su sonido por defecto y apaga cualquier otro ecualizador de este equipo. Todo aquí supone que nada más está modificando la música."

/**
 * The equaliser, as on the phone (app/.../ui/settings/Equaliser.kt), laid out wide: the curve and its
 * switch stay at the left while the list of what it can be scrolls at the right. Tunings of our own,
 * profiles brought in from elsewhere, and headphones by name.
 */
@Composable
fun EqualiserPage() {
    val app = LocalApp.current
    val nav = LocalNav.current
    val eq = app.equaliser
    val on by eq.on.collectAsState()
    val chosen by eq.chosen.collectAsState()
    val imported by eq.imported.collectAsState()
    val brands = remember(eq.headphones) { eq.headphones.groupBy { it.group.orEmpty() } }
    val choose: (EqProfile) -> Unit = { p ->
        eq.choose(p.id)
        if (p.kind == EqKind.Headphones) nav.say("Deja tus audífonos con su sonido por defecto")
    }
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(470.dp).fillMaxHeight().padding(start = PageEdge, end = 24.dp, top = 76.dp, bottom = PageFoot)) {
            Txt("Ecualizador", Type.name("Ecualizador"))
            Spacer(Modifier.height(10.dp))
            Txt(Notice, Type.Aside, color = Ink.Grey)
            Spacer(Modifier.height(30.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Txt(listOfNotNull(chosen.group, chosen.name).joinToString(" "), Type.TitleSmall, maxLines = 1)
                    chosen.detail?.let { Txt(it, Type.Meta, color = Ink.Grey, maxLines = 1) }
                }
                Spacer(Modifier.width(14.dp))
                Pill("No", { eq.setOn(false) }, lit = !on)
                Spacer(Modifier.width(8.dp))
                Pill("Sí", { eq.setOn(true) }, lit = on)
            }
            Spacer(Modifier.height(18.dp))
            Curve(chosen, on, Modifier.fillMaxWidth().height(230.dp))
            Spacer(Modifier.height(18.dp))
            Txt("Desactivado, o en Plano, el audio pasa sin tocarse. Lo que realza se compensa bajando antes el volumen, para que nada se sature.", Type.Aside, color = Ink.Dim)
        }
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(top = 76.dp, bottom = PageFoot, end = PageEdge)) {
            item { Head("Preajustes") }
            items(EqTunings.All, key = { it.id }) { p -> ProfileRow(p, p.id == chosen.id && on) { choose(p) } }
            item {
                Column {
                    Head("Los tuyos", "Un archivo ParametricEQ o GraphicEQ: los generan AutoEq, squig.link, Equalizer APO, Wavelet y otros.")
                    Pill("Importar un perfil", {
                        val picked = pickProfile() ?: return@Pill
                        val made = runCatching { picked.takeIf { it.length() < 512 * 1024 }?.readText() }.getOrNull()?.let { eq.import(profileName(picked), it) }
                        nav.say(if (made != null) "Importado: ${made.name}" else "Ese archivo no es un perfil de ecualizador")
                    }, Modifier.padding(top = 4.dp, bottom = 14.dp), icon = Glyph.Plus)
                }
            }
            items(imported, key = { it.id }) { p -> ProfileRow(p, p.id == chosen.id && on, onRemove = { eq.remove(p.id) }) { choose(p) } }
            item { Head("Audífonos", "Elige los que llevas puestos. Cada modelo se corrige, a partir de sus mediciones publicadas, hacia la misma respuesta de referencia.") }
            brands.forEach { (brand, models) ->
                item(key = "brand:$brand") { Txt(brand, Type.Title, Modifier.padding(top = 24.dp, bottom = 8.dp), color = Ink.Grey) }
                items(models, key = { it.id }) { p -> ProfileRow(p, p.id == chosen.id && on) { choose(p) } }
            }
        }
    }
}

@Composable
private fun Head(title: String, detail: String? = null) {
    Column(Modifier.fillMaxWidth().padding(top = 30.dp, bottom = 12.dp)) {
        Txt(title, Type.Display)
        if (detail != null) {
            Spacer(Modifier.height(6.dp))
            Txt(detail, Type.Meta, color = Ink.Grey)
        }
    }
}

@Composable
private fun ProfileRow(profile: EqProfile, chosen: Boolean, onRemove: (() -> Unit)? = null, onChoose: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.Hairline))
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).pressable(onChoose, hover = 0.7f).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Txt(profile.name, Type.TitleSmall, maxLines = 1)
                profile.detail?.let { Txt(it, Type.Meta, color = Ink.Grey, maxLines = 1) }
            }
            if (onRemove != null) MarkKey(Glyph.Trash, onRemove, size = 15.dp)
            if (chosen) {
                Spacer(Modifier.width(10.dp))
                Icon(Glyph.Check, size = 16.dp)
            }
        }
    }
}

/** What the sound is being asked to do, on a logarithmic width: the same sums the filters run on. Reshapes on a spring. */
@Composable
private fun Curve(profile: EqProfile, on: Boolean, modifier: Modifier) {
    val target = remember(profile.id, on) { if (on) EqMath.curve(profile.filters, Points) else FloatArray(Points) }
    val shown = remember { FloatArray(Points) }
    val from = remember { FloatArray(Points) }
    val travel = remember { Animatable(1f) }
    LaunchedEffect(target) {
        shown.copyInto(from)
        travel.snapTo(0f)
        travel.animateTo(1f, Motion.fluid(0.55f, 0.82f))
    }
    val measurer = rememberTextMeasurer()
    val label = remember { Type.Label.copy(fontSize = 9.sp, color = Ink.Dim) }
    Canvas(modifier) {
        val k = travel.value
        for (i in 0 until Points) shown[i] = from[i] + (target[i] - from[i]) * k
        val foot = 16.dp.toPx()
        val h = size.height - foot
        val mid = h / 2f
        val perDb = mid / RangeDb
        val hair = 1f
        drawLine(Ink.White.copy(alpha = 0.3f), Offset(0f, mid), Offset(size.width, mid), hair)
        for (db in listOf(-6f, 6f)) drawLine(Ink.White.copy(alpha = 0.09f), Offset(0f, mid - db * perDb), Offset(size.width, mid - db * perDb), hair)
        for ((hz, name) in Marks) {
            val x = EqMath.across(hz) * size.width
            drawLine(Ink.White.copy(alpha = 0.09f), Offset(x, 0f), Offset(x, h), hair)
            val text = measurer.measure(name, label)
            drawText(text, topLeft = Offset(x - text.size.width / 2f, size.height - text.size.height))
        }
        val line = Path()
        val fill = Path().apply { moveTo(0f, mid) }
        for (i in 0 until Points) {
            val x = i / (Points - 1f) * size.width
            val y = mid - shown[i].coerceIn(-RangeDb, RangeDb) * perDb
            if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
            fill.lineTo(x, y)
        }
        fill.lineTo(size.width, mid)
        fill.close()
        drawPath(fill, Brush.verticalGradient(0f to Ink.White.copy(alpha = 0.2f), 0.5f to Ink.White.copy(alpha = 0.03f), 1f to Ink.White.copy(alpha = 0.2f), startY = 0f, endY = h))
        drawPath(line, if (on) Ink.White else Ink.Dim, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Asks for an equaliser profile with the system's own file dialog. */
private fun pickProfile(): File? {
    val dialog = FileDialog(null as Frame?, "Elige un perfil de ecualizador", FileDialog.LOAD)
    dialog.file = "*.txt"
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory ?: "", name).takeIf { it.isFile }
}

/** The file's name without the words these files carry ("Sennheiser HD 600 ParametricEQ" → "Sennheiser HD 600"). */
private fun profileName(file: File): String =
    file.nameWithoutExtension.replace(Regex("""(?i)\b(parametric|graphic|fixed\s*band)\s*eq\b"""), " ").replace('_', ' ').trim().replace(Regex("""\s+"""), " ").ifBlank { "Importado" }
