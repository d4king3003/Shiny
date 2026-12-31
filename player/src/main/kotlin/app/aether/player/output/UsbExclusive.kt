package app.aether.player.output

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlin.math.pow

/**
 * USB exclusiva's hold on the DAC: asks the listener's permission once (Android's own dialog), opens and
 * claims the DAC while the mode is on and the DAC is there, and gives it back to Android when either goes.
 * The phone's volume keys keep working: they move the DAC's own volume, or Shiny's, as the listener chose.
 */
internal class UsbExclusive(
    private val context: Context,
    private val hardwareVolume: () -> Boolean,
    /** The DAC was taken or given back: the music needs a new way out. */
    private val onChanged: () -> Unit,
    /** The DAC was unplugged while held: the music pauses, as with headphones pulled out. */
    private val onLost: () -> Unit,
) {
    private val manager = context.getSystemService(UsbManager::class.java)
    private val audio = context.getSystemService(AudioManager::class.java)

    @Volatile var dac: UsbDac? = null
        private set
    private var wanted = false
    private var asked: String? = null
    /** A DAC that failed: not tried again until it's plugged in again or the mode is chosen again. */
    private var broken: String? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                PERMISSION -> {
                    val ok = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    OutputStatus.log(if (ok) "Permiso USB concedido" else "Permiso USB negado")
                    if (!ok) OutputStatus.update { it.copy(problem = "Sin permiso para usar el DAC") }
                    reconsider()
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> { broken = null; asked = null; reconsider() }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val gone = device(i)
                    if (gone != null && gone.deviceName == dac?.device?.deviceName) {
                        OutputStatus.log("DAC desconectado")
                        runCatching { dac?.close(reset = false) }
                        dac = null
                        OutputStatus.update { it.copy(active = false, device = null, problem = "DAC desconectado") }
                        onLost()
                        onChanged()
                    }
                    if (gone?.deviceName == broken) broken = null
                }
                VOLUME_CHANGED -> applyVolume()
            }
        }
    }

    fun start() {
        val f = IntentFilter().apply {
            addAction(PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(VOLUME_CHANGED)
        }
        // System broadcasts (USB, volume) reach a receiver that isn't exported; the permission answer is Shiny's own.
        ContextCompat.registerReceiver(context, receiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        applyVolume()
    }

    fun stop() {
        runCatching { context.unregisterReceiver(receiver) }
        release(reset = true)
    }

    /** USB exclusiva chosen ([on]) or not. */
    fun want(on: Boolean) {
        if (on && !wanted) broken = null
        wanted = on
        reconsider()
    }

    fun reconsider() {
        if (!wanted) { resting = false; release(reset = true); return }
        if (dac != null) return
        val dev = manager?.deviceList?.values?.firstOrNull(UsbDac::isAudio)
        if (dev == null) {
            OutputStatus.update { it.copy(active = false, device = null, problem = "Conecta un DAC USB para usar USB exclusiva") }
            return
        }
        if (dev.deviceName == broken) return
        if (!manager.hasPermission(dev)) {
            if (asked != dev.deviceName) {
                asked = dev.deviceName
                OutputStatus.log("Pidiendo permiso para ${dev.productName ?: "el DAC"}")
                val intent = Intent(PERMISSION).setPackage(context.packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                manager.requestPermission(dev, PendingIntent.getBroadcast(context, 7, intent, flags))
            }
            return
        }
        val opened = UsbDac.open(manager, dev)
        if (opened == null) {
            broken = dev.deviceName
            OutputStatus.update { it.copy(active = false, problem = "No se pudo abrir el DAC en modo exclusivo") }
            return
        }
        dac = opened
        OutputStatus.update { it.copy(device = opened.name, rates = opened.rates, formats = opened.formats, problem = null) }
        applyVolume()
        onChanged()
    }

    /** The stream failed: the DAC goes back to Android and isn't tried again until replugged. */
    fun failed(why: String) {
        val d = dac ?: return
        broken = d.device.deviceName
        release(reset = true)
        OutputStatus.update { it.copy(active = false, problem = why) }
    }

    /** Let go while paused (Liberar el DAC en pausa): taken back at the next play. */
    var resting = false
        private set

    fun rest() {
        if (dac == null) return
        resting = true
        OutputStatus.log("En pausa: DAC liberado")
        release(notify = false)
    }

    /** Back from [rest]: true if the DAC was taken again (the music then needs its new way out). */
    fun wake(): Boolean {
        if (!resting) return false
        resting = false
        reconsider()
        return dac != null
    }

    /** When the DAC was last given back with a reset: Android takes a moment to see it again. */
    @Volatile var resetAt = 0L
        private set

    fun release(notify: Boolean = true, reset: Boolean = false) {
        val d = dac ?: return
        dac = null
        runCatching { d.close(reset) }
        if (reset) resetAt = android.os.SystemClock.elapsedRealtime()
        if (notify) onChanged()
    }

    /** The phone's music volume, 0..1. */
    private fun fraction(): Float {
        val a = audio ?: return 1f
        val max = a.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return a.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    /** The gain Shiny applies when the volume is its own: the top 50 dB of the volume bar, evenly. */
    @Volatile private var soft = 1f
    fun softGain(): Float = soft

    private fun applyVolume() {
        val f = fraction()
        soft = if (f <= 0f) 0f else 10f.pow(-(1f - f) * 50f / 20f)
        val d = dac ?: return
        if (hardwareVolume() && d.hasVolume) runCatching { d.setVolume(fraction()) }
    }

    private fun device(i: Intent): UsbDevice? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra(UsbManager.EXTRA_DEVICE)

    private companion object {
        const val PERMISSION = "app.shiny.USB_PERMISSION"
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    }
}
