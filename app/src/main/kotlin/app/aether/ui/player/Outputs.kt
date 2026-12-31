package app.aether.ui.player

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.designsystem.component.Glyph
import app.aether.core.designsystem.component.Icon
import app.aether.core.designsystem.component.LocalHaptics
import app.aether.core.designsystem.component.quietClick
import app.aether.core.designsystem.theme.Ink
import app.aether.core.designsystem.theme.Type
import app.aether.player.OutputChoice

/** One place the music can be heard: its name as the listener knows it, and what kind of output it is. */
internal data class OutputPlace(val id: Int, val type: Int, val name: String, val kind: String)

/** Where the music can go now, and where it's heard (the id of one of them, when that can be told). */
internal data class OutputsNow(val places: List<OutputPlace>, val sounding: Int?)

/** The sheet's height: the head, the automatic row and a few outputs. */
internal val OutputSheetHeight = 530.dp

private val Bluetooth = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26 /* BLE_HEADSET */, 27 /* BLE_SPEAKER */, 30 /* BLE_BROADCAST */)
private val Wired = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_AUX_LINE)
private val Usb = setOf(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY)
private val Hdmi = setOf(AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29 /* HDMI_EARC */, AudioDeviceInfo.TYPE_LINE_DIGITAL)

private fun placeOf(d: AudioDeviceInfo): OutputPlace? {
    val product = d.productName?.toString()?.trim().orEmpty()
    // The phone's own model stands in as the product name of its built-in outputs: never shown as an output's name.
    val own = product.isEmpty() || product.equals(Build.MODEL, ignoreCase = true)
    return when (d.type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> OutputPlace(d.id, d.type, "Este teléfono", "Altavoz")
        in Bluetooth -> OutputPlace(d.id, d.type, if (own) "Bluetooth" else product, "Bluetooth")
        in Wired -> OutputPlace(d.id, d.type, "Audífonos", "Con cable")
        in Usb -> OutputPlace(d.id, d.type, if (own) "Audífonos USB" else product, "USB")
        in Hdmi -> OutputPlace(d.id, d.type, if (own) "Pantalla" else product, "HDMI")
        else -> null
    }
}

private fun read(audio: AudioManager?): OutputsNow {
    if (audio == null) return OutputsNow(emptyList(), null)
    // One row per output: a USB or Bluetooth device often shows up more than once (its ways of taking sound).
    val places = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull(::placeOf).distinctBy { it.kind to it.name }
        .sortedBy { if (it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) 0 else 1 }
    val chosen = OutputChoice.chosen.value
    val routed = if (Build.VERSION.SDK_INT >= 33) runCatching {
        val media = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build()
        audio.getAudioDevicesForAttributes(media).firstOrNull()
    }.getOrNull() else null
    val sounding = places.firstOrNull { routed != null && it.id == routed.id }
        ?: routed?.let { r -> places.firstOrNull { it.type == r.type } }
        ?: places.firstOrNull { it.id == chosen }
        // Without the phone saying, the way Android itself goes: headphones of any kind before the speaker.
        ?: places.firstOrNull { it.type in Bluetooth || it.type in Usb || it.type in Wired }
        ?: places.firstOrNull()
    return OutputsNow(places, sounding?.id)
}

/** Where the music can go and where it's heard, kept up to date while shown. */
@Composable
internal fun rememberOutputs(): OutputsNow {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    var now by remember { mutableStateOf(read(audio)) }
    val chosen by OutputChoice.chosen.collectAsStateWithLifecycle()
    DisposableEffect(audio) {
        val watch = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) { now = read(audio) }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) { now = read(audio) }
        }
        audio?.registerAudioDeviceCallback(watch, android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose { audio?.unregisterAudioDeviceCallback(watch) }
    }
    // A change of route says nothing to the callback: looked at again, now and then, and just after a choice.
    LaunchedEffect(chosen) {
        while (true) {
            now = read(audio)
            kotlinx.coroutines.delay(if (chosen != null) 700 else 2_000)
        }
    }
    return now
}

/** Under the player's keys: where the music is heard. Touched, «Dónde suena» opens. */
@Composable
internal fun OutputLine(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val now = rememberOutputs()
    val name = now.places.firstOrNull { it.id == now.sounding }?.name ?: "Este teléfono"
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .semantics { role = Role.Button; contentDescription = "Dónde suena: $name" }
            .quietClick(onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Glyph.Speaker, size = 15.dp, color = Color.White.copy(alpha = 0.6f), weight = 1.6f)
        Spacer(Modifier.width(6.dp))
        BasicText(name, style = Type.Meta.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif, fontSize = 14.sp, color = Color.White.copy(alpha = 0.6f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** «Dónde suena»: the phone's own choice, then each output there is; the one picked carries a check. */
@Composable
internal fun OutputSheet(onLeave: () -> Unit = {}) {
    val now = rememberOutputs()
    val actions = app.aether.ui.LocalActions.current
    val chosen by OutputChoice.chosen.collectAsStateWithLifecycle()
    val haptics = LocalHaptics.current
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        BasicText("Dónde suena", style = Type.Display.copy(color = Ink.White), modifier = Modifier.padding(start = 6.dp))
        Spacer(Modifier.height(18.dp))
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Color.White.copy(alpha = 0.07f)).padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            OutputRow(Glyph.Spark, "Automático", "Lo que use este teléfono", picked = chosen == null) {
                haptics.tick(); OutputChoice.choose(null)
            }
            now.places.forEach { place ->
                val sounding = place.id == now.sounding
                val line = when {
                    sounding -> "Sonando · ${place.kind}"
                    else -> "Toca para que suene aquí"
                }
                OutputRow(Glyph.Speaker, place.name, line, picked = chosen == place.id, lit = sounding) {
                    haptics.tick(); OutputChoice.choose(place.id)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        BasicText(
            "Si conectas o quitas unos audífonos, la música vuelve a sonar donde el teléfono elija.",
            style = Type.Meta.copy(color = Ink.Grey),
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        Spacer(Modifier.height(22.dp))
        // Ajustes → Salida de audio: the drivers (Normal, Resolución alta, USB exclusiva) and their settings.
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            app.aether.core.designsystem.component.GlassPill(
                "Configuración de salida de audio",
                trailingIcon = Glyph.Forward,
                onClick = { onLeave(); actions.go(app.aether.ui.Route.Output) },
            )
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun OutputRow(glyph: Glyph, name: String, line: String, picked: Boolean, lit: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .semantics { role = Role.Button; contentDescription = "$name. $line" }
            .quietClick(onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(Color.White.copy(alpha = if (lit) 0.22f else 0.1f)),
            contentAlignment = Alignment.Center,
        ) { Icon(glyph, size = 20.dp, color = Color.White) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(name, style = Type.Title.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Ink.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            BasicText(line, style = Type.Meta.copy(color = if (lit) Color.White.copy(alpha = 0.8f) else Ink.Grey), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (picked) Icon(Glyph.Check, size = 20.dp, color = Ink.White, weight = 2f)
    }
}
