package app.aether.analysis

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** One picture of the sound: [cols] moments by [rows] heights, each a level from 0 (-120 dB) to 255 (0 dB). */
class Spectrogram(val cols: Int, val rows: Int, val levels: ByteArray, val lowHz: Float, val highHz: Float) {
    fun at(col: Int, row: Int): Int = levels[col * rows + row].toInt() and 0xFF
}

/**
 * What a file holds, measured from its own samples: nothing here is taken from a tag.
 * [cutoffHz] is where the sound ends in the spectrum; [upsampledFrom] and [fromLossy] say what that cut gives away.
 */
data class AudioAnalysis(
    val codec: String,
    val lossless: Boolean,
    val sampleRateHz: Int,
    /** The depth the file says it stores, read from its header (FLAC, WAV); null where it can't be read. */
    val bitDepth: Int?,
    /** For a file over 16 bits whose low bits are all empty: it holds 16 bits of sound. */
    val sixteenInside: Boolean,
    /** What the decoder hands over: "16 bit entero", "32 bit flotante"… */
    val decoded: String,
    val bitrateKbps: Int?,
    val channels: Int,
    val durationMs: Long,
    val sizeBytes: Long?,
    val samples: Long,
    val cutoffHz: Int?,
    /** The rate it was most likely made at before being raised, in Hz (44 100 or 48 000). */
    val upsampledFrom: Int?,
    /** A lossless file whose sound ends where an MP3's or AAC's does. */
    val fromLossy: Boolean,
    /** -1 to 1: how alike the two sides are (1 is mono). Null for one channel. */
    val correlation: Float?,
    /** The right side's level over the left's, in dB. */
    val balanceDb: Float?,
    /** How much of the sound is the difference between the sides, in dB under the middle. */
    val sideMidDb: Float?,
    val peakDb: Float,
    val leadingSilenceS: Float,
    val trailingSilenceS: Float,
    /** Silences of two seconds or more inside the song: where they start and how long, in seconds. */
    val gaps: List<Pair<Float, Float>>,
    val all: Spectrogram,
    val left: Spectrogram?,
    val right: Spectrogram?,
) {
    val nyquistHz: Int get() = sampleRateHz / 2
}

object AudioAnalyzer {
    private const val COLS = 300
    private const val ROWS = 220
    private const val LOW_HZ = 20f
    private const val SILENT = 0.001f // -60 dBFS

    private val cache = object : LinkedHashMap<String, AudioAnalysis>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AudioAnalysis>?) = size > 6
    }

    fun cached(uri: Uri): AudioAnalysis? = synchronized(cache) { cache[uri.toString()] }

    /** Decodes the whole file at [uri] and measures it; [progress] goes from 0 to 1. */
    suspend fun analyse(context: Context, uri: Uri, progress: (Float) -> Unit = {}): AudioAnalysis = withContext(Dispatchers.Default) {
        cached(uri)?.let { return@withContext it }
        val header = Header.read(context, uri)
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: error("El archivo no tiene audio")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val rate = header?.rate ?: format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = header?.channels ?: format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val expected = header?.samples?.takeIf { it > 0 } ?: (durationUs * rate / 1_000_000L)
            val size = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { l -> l > 0 } } }.getOrNull()

            val work = Work(rate, max(expected, 1L))
            val decoded = decode(extractor, format, work, expected, progress)
            val samples = work.frames
            val durationMs = if (samples > 0) samples * 1000L / rate else durationUs / 1000L
            // Android hands a FLAC over already unpacked, as raw samples: the file's own header says what it is.
            val lossless = mime in LOSSLESS || header != null
            val cut = work.cutoff()
            val sharp = cut?.second == true
            val cutoff = cut?.first
            val upFrom = if (lossless && sharp && cutoff != null && rate > 48_000 && cutoff <= 24_500) (if (cutoff <= 22_600) 44_100 else 48_000) else null
            val fromLossy = lossless && sharp && cutoff != null && upFrom == null && cutoff < 20_500 && cutoff < rate * 0.43
            AudioAnalysis(
                codec = header?.kind ?: codecName(mime),
                lossless = lossless,
                sampleRateHz = rate,
                bitDepth = header?.bits,
                sixteenInside = (header?.bits ?: 0) > 16 && work.lowBitsSeen == 0 && work.lowBitsMeasured && samples > 0,
                decoded = decoded,
                bitrateKbps = size?.let { s -> if (durationMs > 0) (s * 8 / durationMs).toInt() else null },
                channels = channels,
                durationMs = durationMs,
                sizeBytes = size,
                samples = samples,
                cutoffHz = cutoff,
                upsampledFrom = upFrom,
                fromLossy = fromLossy,
                correlation = work.correlation(channels),
                balanceDb = work.balance(channels),
                sideMidDb = work.sideMid(channels),
                peakDb = (20 * log10(max(work.peak, 1e-9f))).toFloat(),
                leadingSilenceS = work.leading(),
                trailingSilenceS = work.trailing(),
                gaps = work.gaps(),
                all = work.picture(0),
                left = if (channels > 1) work.picture(1) else null,
                right = if (channels > 1) work.picture(2) else null,
            ).also { a -> synchronized(cache) { cache[uri.toString()] = a } }
        } finally {
            extractor.release()
        }
    }

    private val LOSSLESS = setOf("audio/flac", "audio/alac", "audio/raw", "audio/x-wav", "audio/wav")

    private fun codecName(mime: String) = when (mime) {
        "audio/flac" -> "FLAC"
        "audio/alac" -> "ALAC"
        "audio/raw", "audio/x-wav", "audio/wav" -> "WAV"
        "audio/mp4a-latm" -> "AAC"
        "audio/mpeg" -> "MP3"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/eac3", "audio/eac3-joc" -> "E-AC-3"
        "audio/ac4" -> "AC-4"
        else -> mime.substringAfter('/').uppercase()
    }

    /** Runs the file through its decoder, handing every frame to [work]. Returns what the decoder gave. */
    private suspend fun decode(extractor: MediaExtractor, format: MediaFormat, work: Work, expected: Long, progress: (Float) -> Unit): String {
        val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
        val codec = MediaCodec.createDecoderByType(mime)
        // Float where a real decoder can give it, so a 24-bit file reaches us whole. A WAV's "decoder"
        // only passes its samples on, and there the encoding says what the file holds: left as it is.
        if (mime == "audio/raw") codec.configure(format, null, null, 0)
        else {
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
            runCatching { codec.configure(format, null, null, 0) }.onFailure {
                format.removeKey(MediaFormat.KEY_PCM_ENCODING)
                codec.configure(format, null, null, 0)
            }
        }
        codec.start()
        val info = MediaCodec.BufferInfo()
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var inputDone = false
        var lastShown = -1
        try {
            while (true) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val buffer = codec.getInputBuffer(i)!!
                        val n = extractor.readSampleData(buffer, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = codec.outputFormat
                        encoding = if (out.containsKey(MediaFormat.KEY_PCM_ENCODING)) out.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                        channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    o >= 0 -> {
                        // The format of this very buffer: some decoders change it without saying so first.
                        runCatching { codec.getOutputFormat(o) }.getOrNull()?.let { out ->
                            encoding = if (out.containsKey(MediaFormat.KEY_PCM_ENCODING)) out.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        val buffer = codec.getOutputBuffer(o)!!
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        buffer.order(ByteOrder.nativeOrder())
                        work.take(buffer, encoding, channels)
                        codec.releaseOutputBuffer(o, false)
                        val shown = (work.frames * 100 / max(expected, 1L)).toInt().coerceAtMost(99)
                        if (shown != lastShown) { lastShown = shown; progress(shown / 100f) }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
        work.finish()
        progress(1f)
        return when (encoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> "32 bit flotante"
            AudioFormat.ENCODING_PCM_32BIT -> "32 bit entero"
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24 bit entero"
            AudioFormat.ENCODING_PCM_8BIT -> "8 bit entero"
            else -> "16 bit entero"
        }
    }

    /** Everything measured while the samples go by. */
    private class Work(val rate: Int, val expected: Long) {
        var frames = 0L
        var peak = 0f
        var lowBitsSeen = 0
        var lowBitsMeasured = false
        private var ll = 0.0
        private var rr = 0.0
        private var lr = 0.0
        private var mm = 0.0
        private var ss = 0.0

        // Silence, in blocks of 10 ms: the first and last block with sound, and the quiet runs between.
        private val block = max(1, rate / 100)
        private var blockPeak = 0f
        private var blockFill = 0
        private var blocks = 0
        private var firstLoud = -1
        private var lastLoud = -1
        private var quietSince = -1
        private val quietRuns = ArrayList<Pair<Int, Int>>()

        // The spectrogram: one window of [n] frames at each of [COLS] moments.
        private val n = when { rate <= 50_000 -> 4096; rate <= 100_000 -> 8192; else -> 16384 }
        private val ringL = FloatArray(n)
        private val ringR = FloatArray(n)
        private var ringAt = 0
        private var nextCol = 0
        private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }
        private val fft = Fft(n)
        private val pictures = Array(3) { ByteArray(COLS * ROWS) }
        private val ltas = DoubleArray(n / 2)
        private var ltasCount = 0
        private val highHz = rate / 2f
        // Each row of the picture covers these FFT bins, spaced by the logarithm of the frequency.
        private val rowBins: Array<IntRange> = Array(ROWS) { r ->
            val f0 = LOW_HZ * Math.pow((highHz / LOW_HZ).toDouble(), r.toDouble() / ROWS).toFloat()
            val f1 = LOW_HZ * Math.pow((highHz / LOW_HZ).toDouble(), (r + 1).toDouble() / ROWS).toFloat()
            val b0 = (f0 / rate * n).toInt().coerceIn(1, n / 2 - 1)
            val b1 = (f1 / rate * n).toInt().coerceIn(b0, n / 2 - 1)
            b0..b1
        }

        fun take(buffer: java.nio.ByteBuffer, encoding: Int, channels: Int) {
            when (encoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> {
                    val f = buffer.asFloatBuffer()
                    val count = f.remaining() / channels
                    for (i in 0 until count) {
                        val l = f.get(i * channels)
                        val r = if (channels > 1) f.get(i * channels + 1) else l
                        frame(l, r, true)
                    }
                }
                AudioFormat.ENCODING_PCM_32BIT -> {
                    val b = buffer.asIntBuffer()
                    val count = b.remaining() / channels
                    for (i in 0 until count) {
                        val l = b.get(i * channels) / 2147483648f
                        val r = if (channels > 1) b.get(i * channels + 1) / 2147483648f else l
                        frame(l, r, true)
                    }
                }
                AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                    val count = buffer.remaining() / (3 * channels)
                    val base = buffer.position()
                    fun at(i: Int): Float { val k = base + i * 3; return ((buffer.get(k).toInt() and 0xFF) or ((buffer.get(k + 1).toInt() and 0xFF) shl 8) or (buffer.get(k + 2).toInt() shl 16)) / 8388608f }
                    for (i in 0 until count) {
                        val l = at(i * channels)
                        val r = if (channels > 1) at(i * channels + 1) else l
                        frame(l, r, true)
                    }
                }
                else -> {
                    val s = buffer.asShortBuffer()
                    val count = s.remaining() / channels
                    for (i in 0 until count) {
                        val l = s.get(i * channels) / 32768f
                        val r = if (channels > 1) s.get(i * channels + 1) / 32768f else l
                        frame(l, r, false)
                    }
                }
            }
        }

        private fun frame(l0: Float, r0: Float, deep: Boolean) {
            // A sample that isn't a number counts as silence, so one bad one can't spoil the rest.
            val l = if (l0.isFinite()) l0.coerceIn(-1f, 1f) else 0f
            val r = if (r0.isFinite()) r0.coerceIn(-1f, 1f) else 0f
            val al = if (l < 0) -l else l
            val ar = if (r < 0) -r else r
            val a = if (al > ar) al else ar
            if (a > peak) peak = a
            ll += l * l; rr += r * r; lr += l * r
            val m = (l + r) * 0.5f
            val s = (l - r) * 0.5f
            mm += m * m; ss += s * s
            // The eight bits under the top sixteen: all empty means a 24-bit file carries 16 bits of sound.
            if (deep) {
                lowBitsMeasured = true
                lowBitsSeen = lowBitsSeen or ((l * 8388608f).roundToInt() and 0xFF) or ((r * 8388608f).roundToInt() and 0xFF)
            }
            if (a > blockPeak) blockPeak = a
            if (++blockFill == block) endBlock()
            ringL[ringAt] = l
            ringR[ringAt] = r
            ringAt = (ringAt + 1) % n
            frames++
            // A column is taken once the window centred on its moment is full.
            if (nextCol < COLS && frames >= n && frames - n / 2 >= (nextCol.toLong() * expected) / COLS) {
                column(nextCol)
                nextCol++
            }
        }

        private fun endBlock() {
            if (blockPeak >= SILENT) {
                if (firstLoud < 0) firstLoud = blocks
                if (quietSince >= 0 && firstLoud >= 0 && quietSince > firstLoud) quietRuns += quietSince to blocks
                quietSince = -1
                lastLoud = blocks
            } else if (quietSince < 0) {
                quietSince = blocks
            }
            blocks++
            blockPeak = 0f
            blockFill = 0
        }

        fun finish() {
            if (blockFill > 0) endBlock()
            // A song shorter than the window, or the last columns not reached: the rest are taken from the end.
            while (nextCol < COLS && frames >= n) { column(nextCol); nextCol++ }
        }

        private val re = FloatArray(n)
        private val im = FloatArray(n)
        private val power = FloatArray(n / 2)

        private fun column(col: Int) {
            // 0 the middle of the two sides, 1 the left, 2 the right.
            for (which in 0..2) {
                for (i in 0 until n) {
                    val k = (ringAt + i) % n
                    val v = when (which) { 0 -> (ringL[k] + ringR[k]) * 0.5f; 1 -> ringL[k]; else -> ringR[k] }
                    re[i] = v * window[i]
                    im[i] = 0f
                }
                fft.run(re, im)
                // A full-scale sine reads 0 dB: the Hann window halves it, the FFT spreads it over n/2.
                val scale = 2f / (n * 0.5f)
                for (b in 0 until n / 2) {
                    val amp = sqrt(re[b] * re[b] + im[b] * im[b]) * scale
                    power[b] = amp * amp
                    if (which == 0) ltas[b] += (amp * amp).toDouble()
                }
                if (which == 0) ltasCount++
                val picture = pictures[which]
                for (row in 0 until ROWS) {
                    var top = 0f
                    for (b in rowBins[row]) if (power[b] > top) top = power[b]
                    val db = if (!(top > 0f)) -200.0 else 10 * log10(top.toDouble())
                    picture[col * ROWS + row] = (((db + 120.0) / 120.0 * 255.0).coerceIn(0.0, 255.0)).roundToInt().toByte()
                }
            }
        }

        fun picture(which: Int) = Spectrogram(COLS, ROWS, pictures[which], LOW_HZ, highHz)

        /** Where the sound stops in the long-run spectrum, and whether it stops as a wall does. */
        fun cutoff(): Pair<Int, Boolean>? {
            if (ltasCount == 0) return null
            val bins = n / 2
            val hzPerBin = rate.toFloat() / n
            // Smoothed over about 300 Hz, in dB.
            val span = max(1, (300f / hzPerBin).toInt())
            val db = DoubleArray(bins)
            var sum = 0.0
            for (b in 0 until bins) {
                sum += ltas[b]
                if (b >= span) sum -= ltas[b - span]
                val mean = sum / min(b + 1, span) / ltasCount
                db[b] = if (mean <= 0) -200.0 else 10 * log10(mean)
            }
            val loudest = db.drop((200f / hzPerBin).toInt()).maxOrNull() ?: return null
            if (loudest < -100) return null
            // The floor: what the top 3% of the band holds.
            val topStart = (bins * 0.97).toInt()
            val floor = db.copyOfRange(topStart, bins).sorted().let { it[it.size / 2] }
            var edge = -1
            for (b in bins - 1 downTo 1) if (db[b] > floor + 12) { edge = b; break }
            if (edge < 0) return null
            val edgeHz = (edge * hzPerBin).roundToInt()
            // A wall: 25 dB or more between just under the edge and just over it.
            val under = mean(db, ((edgeHz - 2000) / hzPerBin).toInt(), ((edgeHz - 500) / hzPerBin).toInt())
            val over = mean(db, ((edgeHz + 500) / hzPerBin).toInt(), ((edgeHz + 2000) / hzPerBin).toInt())
            val sharp = edgeHz < highHz * 0.9f && under != null && over != null && under - over >= 25
            return edgeHz to sharp
        }

        private fun mean(db: DoubleArray, from: Int, to: Int): Double? {
            val a = from.coerceIn(0, db.size - 1)
            val b = to.coerceIn(0, db.size - 1)
            if (b <= a) return null
            return (a..b).sumOf { db[it] } / (b - a + 1)
        }

        fun correlation(channels: Int): Float? = if (channels < 2 || ll <= 0 || rr <= 0) null else (lr / sqrt(ll * rr)).toFloat()
        fun balance(channels: Int): Float? = if (channels < 2 || ll <= 0 || rr <= 0) null else (10 * log10(rr / ll)).toFloat()
        fun sideMid(channels: Int): Float? = if (channels < 2 || mm <= 0) null else if (ss <= 0) -120f else (10 * log10(ss / mm)).toFloat()

        private val blockS get() = block.toFloat() / rate
        fun leading(): Float = if (firstLoud < 0) blocks * blockS else firstLoud * blockS
        fun trailing(): Float = if (lastLoud < 0) 0f else (blocks - 1 - lastLoud) * blockS
        fun gaps(): List<Pair<Float, Float>> = quietRuns.filter { (a, b) -> (b - a) * blockS >= 2f }.map { (a, b) -> a * blockS to (b - a) * blockS }
    }

    /** A plain radix-2 FFT, in place. */
    private class Fft(private val n: Int) {
        private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
        private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
        private val bits = Integer.numberOfTrailingZeros(n)
        private val rev = IntArray(n) { Integer.reverse(it) ushr (32 - bits) }

        fun run(re: FloatArray, im: FloatArray) {
            for (i in 0 until n) {
                val j = rev[i]
                if (j > i) { val t = re[i]; re[i] = re[j]; re[j] = t; val u = im[i]; im[i] = im[j]; im[j] = u }
            }
            var size = 2
            while (size <= n) {
                val half = size / 2
                val step = n / size
                var start = 0
                while (start < n) {
                    var k = 0
                    for (j in start until start + half) {
                        val c = cosT[k]; val s = sinT[k]
                        val tr = re[j + half] * c + im[j + half] * s
                        val ti = -re[j + half] * s + im[j + half] * c
                        re[j + half] = re[j] - tr; im[j + half] = im[j] - ti
                        re[j] += tr; im[j] += ti
                        k += step
                    }
                    start += size
                }
                size *= 2
            }
        }
    }

    /** What a FLAC's STREAMINFO or a WAV's fmt chunk says: rate, channels, depth and length. */
    private class Header(val kind: String, val rate: Int, val channels: Int, val bits: Int, val samples: Long) {
        companion object {
            fun read(context: Context, uri: Uri): Header? = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val head = ByteArray(4096)
                    var got = 0
                    while (got < head.size) { val k = input.read(head, got, head.size - got); if (k <= 0) break; got += k }
                    flac(head, got) ?: wav(head, got)
                }
            }.getOrNull()

            private fun u(b: ByteArray, i: Int) = b[i].toInt() and 0xFF

            private fun flac(b: ByteArray, got: Int): Header? {
                var at = 0
                // An ID3 tag can come first.
                if (got > 10 && b[0] == 'I'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == '3'.code.toByte()) {
                    at = 10 + ((u(b, 6) shl 21) or (u(b, 7) shl 14) or (u(b, 8) shl 7) or u(b, 9))
                }
                if (at + 26 > got || String(b, at, 4, Charsets.ISO_8859_1) != "fLaC") return null
                val s = at + 8 + 10
                val rate = (u(b, s) shl 12) or (u(b, s + 1) shl 4) or (u(b, s + 2) ushr 4)
                val channels = ((u(b, s + 2) ushr 1) and 0x7) + 1
                val bits = (((u(b, s + 2) and 0x1) shl 4) or (u(b, s + 3) ushr 4)) + 1
                val samples = ((u(b, s + 3) and 0xF).toLong() shl 32) or (u(b, s + 4).toLong() shl 24) or (u(b, s + 5).toLong() shl 16) or (u(b, s + 6).toLong() shl 8) or u(b, s + 7).toLong()
                return Header("FLAC", rate, channels, bits, samples)
            }

            private fun wav(b: ByteArray, got: Int): Header? {
                if (got < 44 || String(b, 0, 4, Charsets.ISO_8859_1) != "RIFF" || String(b, 8, 4, Charsets.ISO_8859_1) != "WAVE") return null
                var at = 12
                while (at + 8 <= got) {
                    val id = String(b, at, 4, Charsets.ISO_8859_1)
                    val len = u(b, at + 4) or (u(b, at + 5) shl 8) or (u(b, at + 6) shl 16) or (u(b, at + 7) shl 24)
                    if (id == "fmt " && at + 24 <= got) {
                        val channels = u(b, at + 10) or (u(b, at + 11) shl 8)
                        val rate = u(b, at + 12) or (u(b, at + 13) shl 8) or (u(b, at + 14) shl 16) or (u(b, at + 15) shl 24)
                        val bits = u(b, at + 22) or (u(b, at + 23) shl 8)
                        return Header("WAV", rate, channels, bits, 0)
                    }
                    at += 8 + len + (len and 1)
                }
                return null
            }
        }
    }
}

/** "3:29" for [ms]. */
internal fun clock(ms: Long): String { val s = (ms / 1000.0).roundToLong(); return "%d:%02d".format(s / 60, s % 60) }
