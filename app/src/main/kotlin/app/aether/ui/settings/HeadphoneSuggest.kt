package app.aether.ui.settings

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aether.core.model.EqProfile
import app.aether.core.model.HeadphoneMatch
import app.aether.ui.common.LocalContainer

/** The names of the headphones connected now: Bluetooth, USB and wired, as the phone gives them. */
internal fun connectedHeadphones(context: Context): List<String> {
    val am = context.getSystemService(AudioManager::class.java) ?: return emptyList()
    val kinds = setOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
    )
    return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in kinds }.mapNotNull { it.productName?.toString()?.takeIf(String::isNotBlank) }.distinct()
}

/** The headphones connected now, kept up to date as they come and go. */
@Composable
internal fun rememberConnectedHeadphones(): List<String> {
    val context = LocalContext.current
    var names by remember { mutableStateOf(connectedHeadphones(context)) }
    DisposableEffect(context) {
        val am = context.getSystemService(AudioManager::class.java)
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) { names = connectedHeadphones(context) }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) { names = connectedHeadphones(context) }
        }
        am?.registerAudioDeviceCallback(cb, null)
        onDispose { am?.unregisterAudioDeviceCallback(cb) }
    }
    return names
}

/** The equaliser profile measured for the headphones connected now, if Shiny has one: the device's name with it. */
@Composable
internal fun rememberHeadphoneSuggestion(): Pair<String, EqProfile>? {
    val eq = LocalContainer.current.equaliser
    val phones by eq.headphones.collectAsStateWithLifecycle()
    val names = rememberConnectedHeadphones()
    return remember(names, phones) { names.firstNotNullOfOrNull { n -> HeadphoneMatch.find(n, phones)?.let { n to it } } }
}

/**
 * Headphones that Shiny has a measured profile for, just connected: it's said once, while the app is open, unless
 * that profile is already the one in use.
 */
@Composable
internal fun HeadphoneSuggestionNote() {
    val actions = app.aether.ui.LocalActions.current
    val eq = LocalContainer.current.equaliser
    val on by eq.on.collectAsStateWithLifecycle()
    val chosen by eq.chosen.collectAsStateWithLifecycle()
    val found = rememberHeadphoneSuggestion()
    val said = remember { HashSet<String>() }
    androidx.compose.runtime.LaunchedEffect(found?.second?.id) {
        val (_, profile) = found ?: return@LaunchedEffect
        if (on && chosen.id == profile.id) return@LaunchedEffect
        if (!said.add(profile.id)) return@LaunchedEffect
        actions.keep.note("Hay un perfil para tus ${profile.name}: Ajustes → Ecualizador")
    }
}
