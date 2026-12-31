package app.aether.player

import java.nio.ByteBuffer

/** Shiny's USB audio driver, in C (src/main/cpp/shinyusb.c). */
internal object UsbNative {
    val loaded: Boolean = runCatching { System.loadLibrary("shinyusb") }.isSuccess

    external fun speed(fd: Int): Int
    external fun reattach(fd: Int, ifc: Int): Int
    external fun reset(fd: Int): Int
    external fun start(
        fd: Int, ep: Int, maxPacket: Int, packets: Int, frameBytes: Int, nominal: Long,
        fbEp: Int, fbPacket: Int, highSpeed: Boolean, mfPerPacket: Int, ringBytes: Int,
    ): Long
    external fun write(h: Long, buffer: ByteBuffer, pos: Int, len: Int): Int
    external fun setPlaying(h: Long, on: Boolean)
    external fun frames(h: Long): Long
    external fun flush(h: Long): Int
    external fun flushes(h: Long): Int
    external fun queued(h: Long): Int
    external fun error(h: Long): Int
    external fun underruns(h: Long): Long
    external fun feedback(h: Long): Long
    external fun stop(h: Long)
}
