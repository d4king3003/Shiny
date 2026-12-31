package app.aether.player.output

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import app.aether.core.model.OutputFormat
import app.aether.core.model.OutputRates
import app.aether.player.UsbNative
import kotlin.math.max
import kotlin.math.min

/**
 * A USB Audio Class DAC (class 1 or 2), opened for Shiny alone: its descriptors read, its interfaces
 * claimed from the kernel's driver, and one stream at a time to it. [close] gives it back to Android.
 */
internal class UsbDac private constructor(
    val device: UsbDevice,
    private val conn: UsbDeviceConnection,
    private val d: Descriptors,
    private val claimed: List<UsbInterface>,
) {
    val name: String = device.productName?.takeIf { it.isNotBlank() } ?: "DAC USB"
    val uac2: Boolean get() = d.uac2
    val speed: Int = if (UsbNative.loaded) UsbNative.speed(conn.fileDescriptor) else -1
    val highSpeed: Boolean get() = speed >= 3

    /** The stereo playback settings it offers, with the rates each takes. */
    val alts: List<Alt> = d.alts.filter { it.channels == 2 && it.ep != 0 && it.subframe in 2..4 }.onEach { a ->
        a.supported = if (d.uac2) clockRates() else a.rates.ifEmpty { a.range?.let { r -> OutputRates.All.filter { it in r } } ?: emptyList() }
    }
    val rates: List<Int> get() = alts.flatMap { it.supported }.distinct().sorted()
    val formats: List<String> get() = alts.map { "${it.bits} bit" }.distinct()

    private val volumeUnit = d.volumeUnit()
    private var volumeRange: Pair<Int, Int>? = null
    val hasVolume: Boolean get() = volumeUnit != null

    class Stream(val handle: Long, val rate: Int, val alt: Alt, val pack: Pack)
    /** Held around every call into a stream, so none outlives it (the player's thread writes; the main one stops). */
    val lock = Any()
    var stream: Stream? = null
        private set

    /** Starts a stream at [rate] in the form [format] asks for (the nearest it has). Null if it can't. */
    fun start(rate: Int, format: OutputFormat, ringMs: Int, settleMs: Int = 0): Stream? = synchronized(lock) { begin(rate, format, ringMs, settleMs) }

    /** The rate the DAC was last set to, so a settling wait is only for a change. */
    private var lastRate = 0

    private fun begin(rate: Int, format: OutputFormat, ringMs: Int, settleMs: Int): Stream? {
        stop()
        val fits = alts.filter { rate in it.supported }
        if (fits.isEmpty()) { OutputStatus.log("El DAC no acepta ${rate} Hz"); return null }
        val want = when (format) { OutputFormat.Bit16 -> 16; OutputFormat.Bit24 -> 24; OutputFormat.Bit32, OutputFormat.Float32 -> 32; OutputFormat.Auto -> 24 }
        val alt = fits.minByOrNull { a -> if (format == OutputFormat.Auto) (if (a.bits >= 24) 0 else 100) + abs(a.bits - want) else abs(a.bits - want) }!!
        val iface = (0 until device.interfaceCount).map { device.getInterface(it) }.firstOrNull { it.id == alt.ifc && it.alternateSetting == alt.alt }
            ?: run { OutputStatus.log("No se encontró la interfaz ${alt.ifc}/${alt.alt}"); return null }
        if (!conn.setInterface(iface)) { OutputStatus.log("El DAC rechazó la interfaz ${alt.ifc}/${alt.alt}"); return null }
        val set = setRate(alt, rate)
        OutputStatus.log("Interfaz ${alt.ifc}/${alt.alt}: ${alt.bits} bit en ${alt.subframe} bytes, ${rate} Hz pedido, ${set ?: "?"} Hz confirmado")
        // Some DACs click or drop the first moment after a change of rate: they're given a while to settle.
        if (settleMs > 0 && rate != lastRate) { OutputStatus.log("Espera de ${settleMs} ms para que el DAC se acomode"); Thread.sleep(settleMs.toLong()) }
        lastRate = rate
        val period = 1 shl (alt.interval.coerceIn(1, 16) - 1)
        val perSecond = if (highSpeed) 8000 / period else 1000 / period
        val frameBytes = alt.subframe * 2
        val nominal = (rate.toLong() shl 16) / perSecond
        if (((nominal shr 16) + 1) * frameBytes > alt.maxPacket) {
            OutputStatus.log("Paquete de ${alt.maxPacket} bytes muy chico para ${rate} Hz")
            return null
        }
        val packets = (perSecond * 8 / 1000).coerceIn(1, 64)
        val ring = (rate.toLong() * frameBytes * max(ringMs * 2, 300) / 1000).toInt().let { it - it % frameBytes }
        val fb = if (alt.sync == 1 && alt.fbEp != 0) alt.fbEp else 0
        val h = UsbNative.start(conn.fileDescriptor, alt.ep, alt.maxPacket, packets, frameBytes, nominal, fb,
            if (alt.fbPacket > 0) alt.fbPacket else if (highSpeed) 4 else 3, highSpeed, if (highSpeed) period else 1, ring)
        if (h == 0L) { OutputStatus.log("No se pudo iniciar el envío"); return null }
        OutputStatus.log("Envío: ep 0x%02x, %d bytes/paquete, %d paquetes/s, sincronía %s%s".format(alt.ep, alt.maxPacket, perSecond,
            when (alt.sync) { 1 -> "asíncrona"; 2 -> "adaptativa"; 3 -> "síncrona"; else -> "ninguna" }, if (fb != 0) ", retorno 0x%02x".format(fb) else ""))
        val pack = when (alt.subframe) { 2 -> Pack.I16; 3 -> Pack.I24; else -> Pack.I32 }
        return Stream(h, rate, alt, pack).also { stream = it }
    }

    /** Stops [only] if it's still the stream running (null: whatever runs). */
    fun stop(only: Stream? = null): Unit = synchronized(lock) {
        val s = stream ?: return
        if (only != null && only !== s) return
        stream = null
        UsbNative.stop(s.handle)
        (0 until device.interfaceCount).map { device.getInterface(it) }.firstOrNull { it.id == s.alt.ifc && it.alternateSetting == 0 }?.let { conn.setInterface(it) }
    }

    /** The DAC's own volume, [fraction] of the way from silent to full; false if it has none. */
    fun setVolume(fraction: Float): Boolean {
        val unit = volumeUnit ?: return false
        val range = volumeRange ?: queryVolumeRange(unit)?.also { volumeRange = it } ?: return false
        val (minV, maxV) = range
        // In dB (1/256 dB steps): the top 50 dB of its range, evenly; nothing at all is its lowest.
        val span = min(maxV - minV, 50 * 256)
        val v = if (fraction <= 0f) minV else (maxV - ((1f - fraction.coerceIn(0f, 1f)) * span)).toInt()
        var ok = false
        for (ch in unit.channels) {
            val b = byteArrayOf(v.toByte(), (v shr 8).toByte())
            ok = conn.controlTransfer(0x21, 0x01, (0x02 shl 8) or ch, (unit.id shl 8) or d.acIfc, b, 2, 200) >= 0 || ok
        }
        return ok
    }

    /** Gives the DAC back. With [reset], it's also reset, so Android opens it anew (otherwise its old stream stays mute). */
    fun close(reset: Boolean) {
        stop()
        val back = claimed.map { i ->
            runCatching { conn.releaseInterface(i) }
            if (UsbNative.loaded) UsbNative.reattach(conn.fileDescriptor, i.id) else 0
        }
        val r = if (reset && UsbNative.loaded) UsbNative.reset(conn.fileDescriptor) else null
        conn.close()
        OutputStatus.log("DAC devuelto a Android (driver ${back.joinToString()}${r?.let { ", reinicio $it" } ?: ""})")
    }

    private fun setRate(alt: Alt, rate: Int): Int? {
        if (d.uac2) {
            val clock = d.clockFor(alt.terminal) ?: return null
            val b = byteArrayOf(rate.toByte(), (rate shr 8).toByte(), (rate shr 16).toByte(), (rate shr 24).toByte())
            conn.controlTransfer(0x21, 0x01, 0x0100, (clock shl 8) or d.acIfc, b, 4, 500)
            val back = ByteArray(4)
            return if (conn.controlTransfer(0xA1, 0x01, 0x0100, (clock shl 8) or d.acIfc, back, 4, 500) >= 4) le(back, 0, 4) else null
        }
        val b = byteArrayOf(rate.toByte(), (rate shr 8).toByte(), (rate shr 16).toByte())
        conn.controlTransfer(0x22, 0x01, 0x0100, alt.ep, b, 3, 500)
        val back = ByteArray(3)
        return if (conn.controlTransfer(0xA2, 0x81, 0x0100, alt.ep, back, 3, 500) >= 3) le(back, 0, 3) else null
    }

    /** A class 2 DAC's rates, asked of the clock that drives its playback. */
    private fun clockRates(): List<Int> {
        val clock = d.alts.firstOrNull { it.channels == 2 }?.let { d.clockFor(it.terminal) } ?: d.clocks.firstOrNull() ?: return emptyList()
        val head = ByteArray(2)
        if (conn.controlTransfer(0xA1, 0x02, 0x0100, (clock shl 8) or d.acIfc, head, 2, 500) < 2) return emptyList()
        val n = le(head, 0, 2)
        val all = ByteArray(2 + 12 * n)
        val got = conn.controlTransfer(0xA1, 0x02, 0x0100, (clock shl 8) or d.acIfc, all, all.size, 500)
        val out = ArrayList<Int>()
        var i = 2
        while (i + 12 <= got) {
            val lo = le(all, i, 4); val hi = le(all, i + 4, 4); val res = le(all, i + 8, 4)
            if (lo == hi || res == 0) { if (lo > 0) out += lo } else OutputRates.All.filter { it in lo..hi && (it - lo) % res == 0 }.forEach { out += it }
            i += 12
        }
        return out.distinct().sorted()
    }

    private fun queryVolumeRange(unit: Descriptors.VolumeUnit): Pair<Int, Int>? {
        val ch = unit.channels.first()
        val w = (0x02 shl 8) or ch
        val idx = (unit.id shl 8) or d.acIfc
        if (d.uac2) {
            val b = ByteArray(8)
            if (conn.controlTransfer(0xA1, 0x02, w, idx, b, 8, 300) < 8) return null
            return s16(b, 2) to s16(b, 4)
        }
        val lo = ByteArray(2); val hi = ByteArray(2)
        if (conn.controlTransfer(0xA1, 0x82, w, idx, lo, 2, 300) < 2) return null
        if (conn.controlTransfer(0xA1, 0x83, w, idx, hi, 2, 300) < 2) return null
        return s16(lo, 0) to s16(hi, 0)
    }

    class Alt(val ifc: Int, val alt: Int) {
        var channels = 0; var subframe = 0; var bits = 0; var formatTag = 1; var terminal = -1
        val rates = ArrayList<Int>(); var range: IntRange? = null
        var ep = 0; var maxPacket = 0; var interval = 1; var sync = 0; var fbEp = 0; var fbPacket = 0
        var supported: List<Int> = emptyList()
    }

    /** What a USB Audio Class device says of itself, read from its descriptors. */
    class Descriptors(val uac2: Boolean, val acIfc: Int, val alts: List<Alt>, val clocks: List<Int>,
                      private val terminalClock: Map<Int, Int>, private val selectors: Map<Int, Int>, private val multipliers: Map<Int, Int>,
                      private val units: List<VolumeUnit>) {
        class VolumeUnit(val id: Int, val source: Int, val channels: List<Int>)

        fun clockFor(terminal: Int): Int? {
            var id = terminalClock[terminal] ?: return clocks.firstOrNull()
            repeat(8) {
                if (id in clocks) return id
                id = selectors[id] ?: multipliers[id] ?: return clocks.firstOrNull()
            }
            return clocks.firstOrNull()
        }

        fun volumeUnit(): VolumeUnit? {
            val terminals = alts.map { it.terminal }.toSet()
            return units.firstOrNull { it.source in terminals && it.channels.isNotEmpty() } ?: units.firstOrNull { it.channels.isNotEmpty() }
        }

        companion object {
            fun parse(raw: ByteArray): Descriptors {
                fun u(i: Int) = if (i < raw.size) raw[i].toInt() and 0xFF else 0
                fun u16(i: Int) = u(i) or (u(i + 1) shl 8)
                fun u24(i: Int) = u16(i) or (u(i + 2) shl 16)
                fun u32(i: Int) = u24(i) or (u(i + 3) shl 24)
                var uac2 = false; var acIfc = 0
                val alts = ArrayList<Alt>(); val clocks = ArrayList<Int>()
                val terminalClock = HashMap<Int, Int>(); val selectors = HashMap<Int, Int>(); val multipliers = HashMap<Int, Int>()
                val units = ArrayList<VolumeUnit>()
                var cls = 0; var sub = 0; var alt: Alt? = null
                var i = 0
                while (i + 1 < raw.size) {
                    val len = u(i)
                    if (len < 2) break
                    when (u(i + 1)) {
                        0x04 -> {
                            val ifc = u(i + 2); val a = u(i + 3); cls = u(i + 5); sub = u(i + 6)
                            if (cls == 1 && sub == 1) { acIfc = ifc; uac2 = u(i + 7) == 0x20 }
                            alt = if (cls == 1 && sub == 2 && a > 0) Alt(ifc, a).also { alts += it } else null
                        }
                        0x24 -> {
                            val st = u(i + 2)
                            if (cls == 1 && sub == 1) when (st) {
                                0x02 -> if (uac2) terminalClock[u(i + 3)] = u(i + 7)
                                0x06 -> {
                                    val id = u(i + 3); val src = u(i + 4); val chans = ArrayList<Int>()
                                    if (uac2) {
                                        val n = (len - 6) / 4
                                        for (c in 0 until n) if (((u32(i + 5 + c * 4) shr 2) and 3) == 3) chans += c
                                    } else {
                                        val size = u(i + 5).coerceAtLeast(1)
                                        val n = (len - 7) / size
                                        for (c in 0 until n) if (u(i + 6 + c * size) and 0x02 != 0) chans += c
                                    }
                                    units += VolumeUnit(id, src, if (0 in chans) listOf(0) else chans)
                                }
                                0x0A -> if (uac2) clocks += u(i + 3)
                                0x0B -> if (uac2) selectors[u(i + 3)] = u(i + 5)
                                0x0C -> if (uac2) multipliers[u(i + 3)] = u(i + 4)
                            } else alt?.let { a ->
                                when (st) {
                                    0x01 -> {
                                        a.terminal = u(i + 3)
                                        if (uac2) { a.channels = u(i + 10); if (u(i + 5) != 1 || (u32(i + 6) and 1) == 0) a.formatTag = 0 } else a.formatTag = u16(i + 5)
                                    }
                                    0x02 -> if (uac2) { a.subframe = u(i + 4); a.bits = u(i + 5) } else {
                                        a.channels = u(i + 4); a.subframe = u(i + 5); a.bits = u(i + 6)
                                        val n = u(i + 7)
                                        if (n == 0) a.range = u24(i + 8)..u24(i + 11) else for (k in 0 until n) a.rates += u24(i + 8 + 3 * k)
                                    }
                                }
                            }
                        }
                        0x05 -> alt?.let { a ->
                            val addr = u(i + 2); val attr = u(i + 3); val mp = u16(i + 4)
                            if (attr and 3 == 1) {
                                if (addr and 0x80 == 0) {
                                    a.ep = addr; a.maxPacket = (mp and 0x7FF) * (((mp shr 11) and 3) + 1)
                                    a.interval = u(i + 6); a.sync = (attr shr 2) and 3
                                    if (len >= 9 && u(i + 8) != 0) a.fbEp = u(i + 8)
                                } else if ((attr shr 4) and 3 != 2 && (a.fbEp == 0 || a.fbEp == addr)) {
                                    a.fbEp = addr; a.fbPacket = mp and 0x7FF
                                }
                            }
                        }
                    }
                    i += len
                }
                return Descriptors(uac2, acIfc, alts.filter { it.formatTag == 1 }, clocks, terminalClock, selectors, multipliers, units)
            }
        }
    }

    companion object {
        /** Whether [d] plays audio: a USB Audio Class device with a streaming interface. */
        fun isAudio(d: UsbDevice): Boolean = (0 until d.interfaceCount).any {
            val i = d.getInterface(it); i.interfaceClass == UsbConstants.USB_CLASS_AUDIO && i.interfaceSubclass == 2
        }

        fun open(manager: UsbManager, device: UsbDevice): UsbDac? {
            if (!UsbNative.loaded) { OutputStatus.log("El driver nativo no cargó"); return null }
            val conn = manager.openDevice(device) ?: run { OutputStatus.log("Android no dejó abrir el DAC"); return null }
            val raw = conn.rawDescriptors ?: run { conn.close(); OutputStatus.log("Sin descriptores"); return null }
            val d = Descriptors.parse(raw)
            val ifaces = (0 until device.interfaceCount).map { device.getInterface(it) }
            val streaming = d.alts.map { it.ifc }.toSet()
            val wanted = ifaces.filter { it.alternateSetting == 0 && (it.id == d.acIfc || it.id in streaming) }
            val claimed = wanted.filter { conn.claimInterface(it, true) }
            OutputStatus.log("${device.productName ?: "DAC"}: UAC${if (d.uac2) 2 else 1}, ${d.alts.size} modos, interfaces ${claimed.map { it.id }} tomadas de ${wanted.map { it.id }}")
            if (claimed.none { it.id in streaming }) {
                claimed.forEach { conn.releaseInterface(it); UsbNative.reattach(conn.fileDescriptor, it.id) }
                conn.close()
                OutputStatus.log("No se pudo tomar la interfaz de audio")
                return null
            }
            return UsbDac(device, conn, d, claimed).also { dac ->
                OutputStatus.log("Velocidad USB ${when (dac.speed) { 2 -> "completa (USB 1.1)"; 3 -> "alta (USB 2.0)"; 5, 6 -> "súper"; else -> "${dac.speed}" }}")
                dac.alts.forEach { a -> OutputStatus.log("Modo ${a.ifc}/${a.alt}: ${a.bits} bit (${a.subframe} bytes), ${a.supported.joinToString { "${it / 100 / 10.0}k" }}") }
                OutputStatus.log(if (dac.hasVolume) "Volumen del DAC disponible" else "El DAC no tiene volumen propio")
            }
        }

        private fun le(b: ByteArray, at: Int, n: Int): Int { var v = 0; for (k in 0 until n) v = v or ((b[at + k].toInt() and 0xFF) shl (8 * k)); return v }
        private fun s16(b: ByteArray, at: Int): Int = ((b[at].toInt() and 0xFF) or (b[at + 1].toInt() shl 8)).toShort().toInt()
        private fun abs(v: Int) = kotlin.math.abs(v)
    }
}
