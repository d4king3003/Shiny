@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.aether.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import app.aether.core.designsystem.component.quietClick
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.GlassPill
import app.aether.core.designsystem.component.Txt
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Space
import app.aether.core.designsystem.theme.Type
import app.aether.core.model.OutputDriver
import app.aether.core.model.OutputKind
import app.aether.core.model.OutputProfile
import app.aether.core.model.OutputProfiles
import androidx.compose.runtime.setValue
import app.aether.core.model.OutputFormat
import app.aether.core.model.OutputRate
import app.aether.core.model.OutputRates
import app.aether.core.model.OutputSettings
import app.aether.core.model.OutputVolume
import app.aether.player.output.OutputStatus
import app.aether.ui.common.Colophon
import app.aether.ui.common.LocalContainer
import app.aether.ui.common.rememberPageListState
import app.aether.ui.detail.BackLine
import java.util.Locale

/**
 * Ajustes → Salida de audio: how the music leaves the phone. Normal (Android's own path), Resolución alta
 * (Android 14's bit-perfect route to a USB DAC) or USB exclusiva (Shiny's own driver talking to the DAC).
 * What it says it does is what the driver measured, never what it was asked for.
 */
@Composable
fun OutputScreen() {
    val settings = LocalContainer.current.settings
    val o by settings.output.collectAsStateWithLifecycle()
    val now by OutputStatus.now.collectAsStateWithLifecycle()
    val log by OutputStatus.log.collectAsStateWithLifecycle()
    val set: (OutputSettings) -> Unit = settings::setOutput
    val profiles by settings.outputProfiles.collectAsStateWithLifecycle()
    var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(OutputStatus.now.value.kind) }
    val profile = profiles[tab] ?: OutputProfiles.default(tab)
    // Which way the last change went (+1 to the right, −1 to the left), for the content coming in.
    var from by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val setProfile: (OutputProfile) -> Unit = { settings.setOutputProfile(tab, it) }

    LazyColumn(Modifier.fillMaxSize(), state = rememberPageListState()) {
        item { BackLine() }
        item {
            // Small: what's wanted here first is the settings, not the heading.
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.edge + 12.dp).padding(top = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Txt("Salida de audio", Type.Display, align = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Txt("Hi-Res Output y USB exclusiva necesitan un DAC USB.", Type.Meta, color = Ink.Dim, align = TextAlign.Center)
            }
        }
        item {
            Section("I", "Salida", top = 22.dp) {
                // Each output its own way out; the tab opens on the one in use.
                Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                    KindTabs(tab, now.kind) { next -> from = next.ordinal.compareTo(tab.ordinal); tab = next }
                    Spacer(Modifier.height(10.dp))
                    Txt(
                        if (tab == now.kind) "Ahora suena por aquí." else "Ahora suena por ${kindName(now.kind)}. Esto se aplica cuando suene por ${kindName(tab)}.",
                        Type.Meta, color = if (tab == now.kind) Ink.White else Ink.Dim, modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                // The tab's content comes in from the side moved towards: faded, blurred 4 px, 14 px off, then clear.
                Column(Modifier.entering(tab, from))  {
                    Rule()
                    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (OutputDriver.Normal in tab.drivers) DriverRow(
                            DriverMark.Android, "AudioTrack", "Normal · La salida de Android", "",
                            profile.driver == OutputDriver.Normal,
                        ) { setProfile(profile.copy(driver = OutputDriver.Normal)) }
                        if (OutputDriver.HiRes in tab.drivers) DriverRow(
                            DriverMark.HiRes, "Hi-Res Output", "Resolución alta · Android 14", "",
                            profile.driver == OutputDriver.HiRes,
                        ) { setProfile(profile.copy(driver = OutputDriver.HiRes)) }
                        if (OutputDriver.UsbExclusive in tab.drivers) DriverRow(
                            DriverMark.Usb, "USB exclusiva", "El driver propio de Shiny", "",
                            profile.driver == OutputDriver.UsbExclusive,
                        ) { setProfile(profile.copy(driver = OutputDriver.UsbExclusive)) }
                        // What the chosen one does, once, under them.
                        Txt(
                            when (profile.driver) {
                                OutputDriver.Normal -> if (tab.drivers.size == 1) "Aquí solo Android puede llevar la música: mezcla, remuestrea si hace falta y respeta el volumen del sistema."
                                    else "Android mezcla, remuestrea si hace falta y respeta el volumen del sistema. Funciona con todo."
                                OutputDriver.HiRes -> "La ruta bit-perfect de Android: la canción llega a su frecuencia y resolución, si la salida y el teléfono lo permiten."
                                OutputDriver.UsbExclusive -> "Habla directo con el DAC por USB, sin pasar por Android. Mientras suena, solo Shiny usa el DAC."
                            },
                            Type.Meta, color = Ink.Grey, modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
                        )
                    }
                    Rule()
                    Toggle("Sin ecualizador", "El ecualizador, el ensanchado, el refuerzo y Replay Gain se saltan en esta salida.", profile.noEqualiser) {
                        setProfile(profile.copy(noEqualiser = !profile.noEqualiser))
                    }
                    Toggle("Sin atenuación", "Una notificación no baja la música en esta salida.", profile.noDucking) {
                        setProfile(profile.copy(noDucking = !profile.noDucking))
                    }
                    if (tab == now.kind) StatusBlock(now, now.applied)
                }
            }
        }
        if (profile.driver != OutputDriver.Normal) {
            item {
                Section("II", "Frecuencia") {
                    Choice(
                        "Frecuencia de salida",
                        if (o.rate == OutputRate.FollowTrack) "La de cada canción, si el DAC la acepta." else "Siempre la misma; las canciones se convierten a ella.",
                        listOf("La de la canción", "Fija"),
                        o.rate.ordinal,
                    ) { set(o.copy(rate = OutputRate.entries[it])) }
                    if (o.rate == OutputRate.Fixed) {
                        Rates("Frecuencia fija", listOf(o.fixedHz)) { hz -> set(o.copy(fixedHz = hz)) }
                    } else {
                        Rates("Frecuencias permitidas", o.allowed.toList()) { hz ->
                            val next = if (hz in o.allowed) o.allowed - hz else o.allowed + hz
                            if (next.isNotEmpty()) set(o.copy(allowed = next))
                        }
                        Toggle(
                            "Sincronizar con la frecuencia base",
                            "Si la de la canción no se permite, se usa un múltiplo de su misma familia (44,1 → 88,2; 48 → 96).",
                            o.baseRateSync,
                        ) { set(o.copy(baseRateSync = !o.baseRateSync)) }
                    }
                }
            }
            item {
                Section("III", "Formato y volumen") {
                    Choice(
                        "Formato",
                        "Automático: el que guarda la canción sin perder nada (16 bit para 16 bit, 24 para lo demás).",
                        listOf("Auto", "16", "24", "32", "Flotante"),
                        o.format.ordinal,
                    ) { set(o.copy(format = OutputFormat.entries[it])) }
                    Choice(
                        "Volumen",
                        if (o.volume == OutputVolume.Hardware) "Los botones del teléfono mueven el volumen del propio DAC; la señal no se toca."
                        else "Shiny baja el volumen en la señal. Ya no es bit-perfect.",
                        listOf("Del DAC", "Por software"),
                        o.volume.ordinal,
                    ) { set(o.copy(volume = OutputVolume.entries[it])) }
                    Choice(
                        "Calidad del remuestreo",
                        when (o.resample) {
                            app.aether.core.model.ResampleQuality.Fast -> "Rápida: gasta menos batería; el filtro es más suave."
                            app.aether.core.model.ResampleQuality.Good -> "Buena: el equilibrio entre limpieza y batería."
                            app.aether.core.model.ResampleQuality.Best -> "Máxima: el filtro más limpio y preciso; gasta algo más."
                        } + " Solo cuando Shiny cambia la frecuencia de la canción.",
                        listOf("Rápida", "Buena", "Máxima"),
                        o.resample.ordinal,
                    ) { set(o.copy(resample = app.aether.core.model.ResampleQuality.entries[it])) }
                    Choice(
                        "Dither",
                        when (o.dither) {
                            app.aether.core.model.Dither.None -> "Ninguno: los bits que sobran se cortan."
                            app.aether.core.model.Dither.Triangular -> "Triangular: los bits que sobran se vuelven un ruido muy bajo, no distorsión."
                            app.aether.core.model.Dither.Shaped -> "Con forma: el mismo ruido, llevado a los agudos, donde el oído lo nota menos."
                        } + " Solo al bajar a 16 bits.",
                        listOf("Ninguno", "Triangular", "Con forma"),
                        o.dither.ordinal,
                    ) { set(o.copy(dither = app.aether.core.model.Dither.entries[it])) }
                    Choice(
                        "Búfer",
                        "Más grande aguanta mejor cortes; más chico responde antes al pausar o adelantar.",
                        OutputRates.BufferChoices.map { "$it ms" },
                        OutputRates.BufferChoices.indexOf(o.bufferMs).coerceAtLeast(0),
                    ) { set(o.copy(bufferMs = OutputRates.BufferChoices[it])) }
                }
            }
            item {
                Section("IV", "Comportamiento") {
                    Choice(
                        "Retraso al cambiar de frecuencia",
                        "Solo USB exclusiva: unos milisegundos para que el DAC se acomode antes de sonar. Súbelo si oyes un clic o se pierde el inicio de la canción.",
                        OutputRates.SettleChoices.map { if (it == 0) "No" else "$it ms" },
                        OutputRates.SettleChoices.indexOf(o.settleMs).coerceAtLeast(0),
                    ) { set(o.copy(settleMs = OutputRates.SettleChoices[it])) }
                    Toggle("Liberar el DAC en pausa", "Solo USB exclusiva: a los 3 segundos de pausa, el DAC vuelve a Android para otras apps.", o.releaseOnPause) {
                        set(o.copy(releaseOnPause = !o.releaseOnPause))
                    }
                }
            }
            item {
                Section("V", "Registro") {
                    Paragraph("Lo que el driver va haciendo, paso a paso. Si algo falla, una captura de esto ayuda a arreglarlo.")
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 14.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF0E0E0E)).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (log.isEmpty()) Txt("Todavía nada.", Type.Meta, color = Ink.Dim)
                        log.takeLast(40).forEach { line ->
                            Txt(line, Type.Meta.copy(fontFamily = FontFamily.Monospace, fontSize = 10.5.sp, lineHeight = 14.sp), color = Ink.Grey)
                        }
                    }
                }
            }
        }
        item { Colophon() }
    }
}

/** The tabs' glide: 450 ms that overshoots a touch and settles (cubic-bezier(.34, 1.56, .64, 1)). */
private val Glide = androidx.compose.animation.core.CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)

/**
 * The four outputs side by side, all in view (a tab list: each a tab, the open one selected). Behind the open one a
 * light glass that glides to the next with its place and its width; a dot under the one sounding now.
 */
@Composable
private fun KindTabs(open: OutputKind, sounding: OutputKind, onOpen: (OutputKind) -> Unit) {
    val shape = RoundedCornerShape(50)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val reduce = app.aether.core.designsystem.glass.LocalReduceMotion.current
    // Each tab's left edge and width, as laid out.
    val places = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateMapOf<OutputKind, Pair<Float, Float>>() }
    val x = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val w = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val target = places[open]
    androidx.compose.runtime.LaunchedEffect(open, target) {
        val (left, width) = target ?: return@LaunchedEffect
        if (w.value == 0f || reduce) { x.snapTo(left); w.snapTo(width); return@LaunchedEffect }
        val spec = androidx.compose.animation.core.tween<Float>(450, easing = Glide)
        kotlinx.coroutines.coroutineScope {
            launch { x.animateTo(left, spec) }
            launch { w.animateTo(width, spec) }
        }
    }
    Box(
        Modifier.fillMaxWidth().clip(shape).background(Color.White.copy(alpha = 0.05f)).border(0.8.dp, Color.White.copy(alpha = 0.12f), shape)
            .padding(4.dp),
    ) {
        // The open tab's glass, behind the words.
        if (w.value > 0f) Box(
            Modifier
                .matchParentSize()
                .wrapContentWidth(Alignment.Start)
                .graphicsLayer { translationX = x.value }
                .width(with(density) { w.value.toDp() })
                .clip(shape)
                .background(Color.White.copy(alpha = 0.16f))
                .border(0.8.dp, Color.White.copy(alpha = 0.4f), shape),
        )
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutputKind.entries.forEach { k ->
                val lit = k == open
                Column(
                    Modifier
                        .weight(1f)
                        .onGloballyPositioned { places[k] = it.positionInParent().x to it.size.width.toFloat() }
                        .clip(shape)
                        .semantics { role = Role.Tab; selected = lit }
                        .quietClick { onOpen(k) }
                        .padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Txt(
                        kindName(k), Type.Label.copy(fontSize = 10.5.sp, letterSpacing = 0.3.sp),
                        color = if (lit) Ink.White else Ink.Grey, maxLines = 1, upper = true,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.size(4.dp).clip(CircleShape).background(if (k == sounding) Ink.White else Color.Transparent))
                }
            }
        }
    }
}

/** Content arriving with [key]: from transparent, 4 px blurred and 14 px towards the side [from] (+1 right, −1 left), to clear. */
@Composable
private fun Modifier.entering(key: Any, from: Int): Modifier {
    val reduce = app.aether.core.designsystem.glass.LocalReduceMotion.current
    val t = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(1f) }
    val first = androidx.compose.runtime.remember { booleanArrayOf(true) }
    androidx.compose.runtime.LaunchedEffect(key) {
        if (first[0] || reduce) { first[0] = false; t.snapTo(1f); return@LaunchedEffect }
        t.snapTo(0f)
        t.animateTo(1f, androidx.compose.animation.core.tween(450, easing = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f)))
    }
    return graphicsLayer {
        val left = 1f - t.value
        alpha = t.value.coerceIn(0f, 1f)
        translationX = from * 14.dp.toPx() * left
        val blur = 4.dp.toPx() * left
        renderEffect = if (blur > 0.05f && android.os.Build.VERSION.SDK_INT >= 31) androidx.compose.ui.graphics.BlurEffect(blur, blur, androidx.compose.ui.graphics.TileMode.Decal) else null
    }
}

private enum class DriverMark { Android, HiRes, Usb }

/** One driver: its mark, its name and what it does; the chosen one lit, with a check. */
@Composable
private fun DriverRow(mark: DriverMark, title: String, kind: String, detail: String, chosen: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = if (chosen) 0.12f else 0.04f))
            .border(0.8.dp, Color.White.copy(alpha = if (chosen) 0.45f else 0.1f), shape)
            .semantics { role = Role.RadioButton; selected = chosen }
            .quietClick(onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DriverIcon(mark, if (chosen) Ink.White else Ink.Grey)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Txt(title, Type.TitleSmall.copy(fontSize = 13.sp), color = if (chosen) Ink.White else Ink.White.copy(alpha = 0.8f), maxLines = 1)
            Txt(kind, Type.Meta.copy(fontSize = 13.sp), color = Ink.Grey, maxLines = 1)
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(20.dp).clip(CircleShape).border(1.2.dp, Color.White.copy(alpha = if (chosen) 1f else 0.3f), CircleShape)
                .background(if (chosen) Color.White else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) { if (chosen) app.aether.core.designsystem.component.Icon(app.aether.core.designsystem.component.Glyph.Check, size = 12.dp, color = Color.Black) }
    }
}

/** The drivers' marks, drawn by Shiny in thin lines. The Android robot is Google's, shared under CC BY 3.0. */
@Composable
private fun DriverIcon(mark: DriverMark, color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val u = size.minDimension / 24f
        val st = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun p(x: Float, y: Float) = Offset(x * u, y * u)
        fun l(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, p(x1, y1), p(x2, y2), st.width, StrokeCap.Round)
        when (mark) {
            // The Android robot's head: a half dome, two eyes, two antennae.
            DriverMark.Android -> {
                drawArc(color, 180f, 180f, false, p(4f, 7f), Size(16f * u, 16f * u), style = st)
                l(4f, 15f, 20f, 15f)
                drawCircle(color, 1.1f * u, p(9f, 11.5f))
                drawCircle(color, 1.1f * u, p(15f, 11.5f))
                l(7.5f, 8.2f, 5.6f, 5f)
                l(16.5f, 8.2f, 18.4f, 5f)
                // Its body below, cut short: a phone's speaker.
                drawRoundRect(color, p(4f, 16.5f), Size(16f * u, 4.5f * u), CornerRadius(2f * u), style = st)
            }
            // A stepped wave turning smooth: more of the sound kept.
            DriverMark.HiRes -> {
                drawPath(Path().apply {
                    moveTo(2f * u, 14f * u); lineTo(4f * u, 14f * u); lineTo(4f * u, 9f * u); lineTo(6f * u, 9f * u); lineTo(6f * u, 7f * u)
                    lineTo(8f * u, 7f * u); lineTo(8f * u, 10f * u); lineTo(10f * u, 10f * u); lineTo(10f * u, 14f * u); lineTo(12f * u, 14f * u)
                }, color, style = st)
                drawPath(Path().apply { moveTo(12f * u, 14f * u); cubicTo(14f * u, 20f * u, 16f * u, 20f * u, 18f * u, 13f * u); cubicTo(19f * u, 9f * u, 20.5f * u, 8f * u, 22f * u, 10f * u) }, color, style = st)
                l(2f, 21f, 22f, 21f)
            }
            // The USB trident.
            DriverMark.Usb -> {
                l(12f, 3.5f, 12f, 19f)
                drawPath(Path().apply { moveTo(9.8f * u, 6f * u); lineTo(12f * u, 2.5f * u); lineTo(14.2f * u, 6f * u); close() }, color)
                drawCircle(color, 2f * u, p(12f, 20.5f))
                drawPath(Path().apply { moveTo(12f * u, 15f * u); lineTo(6.5f * u, 11.5f * u); lineTo(6.5f * u, 9f * u) }, color, style = st)
                drawCircle(color, 1.5f * u, p(6.5f, 8f))
                drawPath(Path().apply { moveTo(12f * u, 12.5f * u); lineTo(17.5f * u, 9.5f * u); lineTo(17.5f * u, 7.5f * u) }, color, style = st)
                drawRect(color, p(16.3f, 5f), Size(2.4f * u, 2.4f * u))
            }
        }
    }
}

@Composable
private fun StatusBlock(now: OutputStatus.Now, o: OutputSettings) {
    val lines = buildList {
        val using = when (now.using) { OutputDriver.Normal -> "Normal"; OutputDriver.HiRes -> "Resolución alta"; OutputDriver.UsbExclusive -> "USB exclusiva" }
        add("Usando" to if (now.active) using else "—")
        now.device?.let { add("Dispositivo" to it) }
        if (now.active && now.rate > 0 && now.viaAndroid) {
            // Through Android's mixer: what Shiny hands it isn't what the DAC gets.
            add("Canción" to khz(now.sourceRate))
            add("A Android" to listOfNotNull(khz(now.rate), now.format).joinToString(" · "))
            now.dacName?.let { dac ->
                add("DAC" to dac)
                add("El DAC recibe" to if (now.dacRate > 0 || now.dacFormat != null)
                    listOfNotNull(now.dacRate.takeIf { it > 0 }?.let(::khz), now.dacFormat).joinToString(" · ")
                else "Lo que Android elija")
                if (now.dacRate > 0) add("Remuestreo" to if (now.dacRate != now.sourceRate) "Sí, lo hace Android" else "No")
            }
            now.volume?.let { add("Volumen" to it) }
        } else if (now.active && now.rate > 0) {
            add("Canción" to khz(now.sourceRate))
            add("Al DAC" to listOfNotNull(khz(now.rate), now.format).joinToString(" · "))
            add("Remuestreo" to if (now.resampled) "Sí, lo hace Shiny" else "No")
            now.volume?.let { add("Volumen" to it) }
            if (now.using != OutputDriver.Normal) add("Bit-perfect" to if (now.bitPerfect && !(o.volume == OutputVolume.Software)) "Sí" else "No")
        }
        if (now.rates.isNotEmpty() && o.direct) add("El DAC acepta" to now.rates.joinToString(", ") { khz(it).removeSuffix(" kHz") } + " kHz")
        if (now.formats.isNotEmpty() && o.direct) add("Formatos" to now.formats.joinToString(", "))
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEach { (k, v) ->
            Row {
                Txt(k, Type.Meta, Modifier.width(120.dp), color = Ink.Dim)
                Txt(v, Type.Meta, color = Ink.White)
            }
        }
        now.problem?.takeIf { o.direct }?.let {
            Spacer(Modifier.height(4.dp))
            Txt(it, Type.Meta, color = Ink.Grey)
        }
        if (!now.active && o.direct) Txt("Se aplica al poner una canción.", Type.Meta, color = Ink.Dim)
    }
    Rule()
}

@Composable
private fun Rates(title: String, on: List<Int>, onTap: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
        Words(title, null)
        Spacer(Modifier.height(14.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutputRates.All.forEach { hz -> GlassPill(khz(hz).removeSuffix(" kHz"), small = true, lit = hz in on, onClick = { onTap(hz) }) }
        }
    }
    Rule()
}

private fun kindName(k: OutputKind): String = when (k) {
    OutputKind.Speaker -> "Altavoz"
    OutputKind.Wired -> "Auriculares"
    OutputKind.Bluetooth -> "Bluetooth"
    OutputKind.UsbDac -> "DAC USB"
}

private fun khz(hz: Int): String {
    val k = hz / 1000.0
    return (if (hz % 1000 == 0) "%.0f" else "%.1f").format(Locale.forLanguageTag("es"), k) + " kHz"
}
