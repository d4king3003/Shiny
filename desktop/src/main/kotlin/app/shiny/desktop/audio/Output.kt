package app.shiny.desktop.audio

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** The rate everything is mixed at: songs at another rate are converted as they're decoded. */
const val MixRate = 48_000

/** Stereo, always. */
const val MixChannels = 2

/**
 * Where the mixed sound goes: the sound card, or (for the checks) a recording. Float samples,
 * interleaved stereo, at [MixRate]. Only the engine's own thread calls it.
 */
interface AudioOutput {
    /** Sends [count] samples from [samples]; may wait until there's room. */
    fun write(samples: FloatArray, count: Int)

    /** How much has been sent but not yet heard, in milliseconds. */
    val pendingMs: Long

    fun pause()
    fun resume()

    /** Forgets what's waiting to be heard (a seek, another song). */
    fun flush()

    /** Waits until everything sent has been heard. */
    fun drain()

    /** Whether it keeps the pace of the clock. A recording doesn't: it takes the sound as fast as it comes. */
    val realtime: Boolean get() = true
}

/** The computer's sound card, through Java's own mixer, as 16-bit stereo. */
class SoundCardOutput : AudioOutput {
    private val format = AudioFormat(MixRate.toFloat(), 16, MixChannels, true, false)

    // A fifth of a second in the card's own buffer: pause and seek answer at once.
    private val line: SourceDataLine = AudioSystem.getSourceDataLine(format).also { it.open(format, MixRate * 4 / 5) }
    private var bytes = ByteArray(0)

    override fun write(samples: FloatArray, count: Int) {
        if (bytes.size < count * 2) bytes = ByteArray(count * 2)
        for (i in 0 until count) {
            // The only place the sound becomes 16-bit: everything before is float, so nothing in between clips.
            val s = (samples[i] * 32767f).coerceIn(-32768f, 32767f).toInt()
            bytes[i * 2] = s.toByte()
            bytes[i * 2 + 1] = (s shr 8).toByte()
        }
        if (!line.isRunning) line.start()
        line.write(bytes, 0, count * 2)
    }

    override val pendingMs: Long get() = (line.bufferSize - line.available()).toLong() / (2 * MixChannels) * 1000 / MixRate

    override fun pause() { if (line.isRunning) line.stop() }
    override fun resume() { if (!line.isRunning) line.start() }
    override fun flush() = line.flush()
    override fun drain() = line.drain()
}

/**
 * The mix kept in memory instead of heard: what the checks listen to (AudioProbe). [paced], it keeps the
 * clock's pace as a sound card does, for checks of what happens over time (the next song asked for ahead).
 */
class RecordingOutput(private val paced: Boolean = false) : AudioOutput {
    private var startedAt = 0L
    @Volatile private var data = FloatArray(MixRate * MixChannels * 30)
    @Volatile var size = 0
        private set

    /** Everything recorded so far, interleaved stereo. */
    fun samples(): FloatArray = data.copyOf(size)

    override fun write(samples: FloatArray, count: Int) {
        if (size + count > data.size) data = data.copyOf(maxOf(data.size * 2, size + count))
        samples.copyInto(data, size, 0, count)
        size += count
        if (paced) {
            if (startedAt == 0L) startedAt = System.nanoTime()
            heldSamples += count
            heldMs = heldSamples * 1000 / (MixRate * MixChannels)
            val ahead = heldMs - (System.nanoTime() - startedAt) / 1_000_000
            if (ahead > 150) Thread.sleep(ahead - 100)
        }
    }

    private var heldMs = 0L
    /** Counted in samples: a block isn't a whole number of ms, and rounding each one would run the clock fast. */
    private var heldSamples = 0L

    // Paced, what's been written ahead of the clock is still to be "heard", as in a sound card's buffer.
    override val pendingMs: Long get() = if (!paced || startedAt == 0L) 0 else (heldMs - (System.nanoTime() - startedAt) / 1_000_000).coerceAtLeast(0)
    override fun pause() = Unit
    override fun resume() = Unit
    // A jump in the song: the clock starts again from here.
    override fun flush() { startedAt = 0L; heldMs = 0L; heldSamples = 0L }
    override fun drain() = Unit
    override val realtime: Boolean get() = paced
}
