package app.shiny.desktop.lyra

import io.github.givimad.whisperjni.WhisperContext
import io.github.givimad.whisperjni.WhisperFullParams
import io.github.givimad.whisperjni.WhisperJNI
import io.github.givimad.whisperjni.WhisperSamplingStrategy
import java.io.File

/*
 * Lyra's ears: what the listener said, as text, worked out on this computer by Whisper (whisper.cpp). Nothing
 * that's heard leaves the computer. Whisper is told beforehand the names it's likely to hear (the listener's
 * artists, Lyra's own name), which is what lets it catch "Feid" or "Rauw Alejandro" said fast or half-said.
 */

/** Audio Whisper takes: 16 kHz, mono, samples from -1 to 1. */
const val EarRate = 16_000

class Ears(model: File) : AutoCloseable {
    private val whisper: WhisperJNI
    private val context: WhisperContext

    init {
        WhisperJNI.loadLibrary()
        WhisperJNI.setLibraryLogger(null)
        whisper = WhisperJNI()
        context = whisper.init(model.toPath()) ?: error("Whisper couldn't read ${model.name}")
    }

    /**
     * What was said in [samples] (16 kHz mono), in Spanish. [hints] are the words most likely to be heard, which
     * Whisper leans towards: artists' and songs' names. Empty when nothing was said.
     */
    @Synchronized
    fun hear(samples: FloatArray, hints: List<String> = emptyList()): String {
        if (samples.size < EarRate / 4) return ""
        // Greedy, with a few tries at the hard words: a request is short, and an answer in a second matters more.
        val params = WhisperFullParams(WhisperSamplingStrategy.GREEDY).apply {
            language = "es"
            greedyBestOf = 2
            // No second, warmer passes when unsure (each took seconds): a near miss ("carolce") is put right by
            // what comes after, which knows the listener's artists and asks the catalogue.
            temperatureInc = 0f
            // Whisper's encoder reads 30 s of audio (1500 frames) whatever was said: told how long the request really
            // is, it reads only that, several times faster. Little room past the end: silence there is what sets it
            // repeating itself.
            val seconds = (samples.size + 2 * EarRate / 5).toDouble() / EarRate
            audioCtx = (maxOf(4.0, seconds + 1.0) / 30.0 * 1500).toInt().coerceAtMost(1500)
            nThreads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 8)
            noTimestamps = true
            singleSegment = true
            noContext = true
            suppressNonSpeechTokens = true
            printProgress = false
            printRealtime = false
            printTimestamps = false
            // Whisper reads the prompt as what came before: the names it should expect, written as they're spelt.
            // Names in capitals ("FEID") are written as names: Whisper copies the prompt's style, capitals and all.
            initialPrompt = (listOf("Lyra") + hints.map(::asName)).distinct().take(40).joinToString(", ").take(600)
        }
        // A little silence on both sides: Whisper misses words that start or end right at the edge.
        val pad = FloatArray(EarRate / 5)
        val audio = pad + samples + pad
        if (whisper.full(context, params, audio, audio.size) != 0) return ""
        val text = (0 until whisper.fullNSegments(context)).joinToString(" ") { whisper.fullGetSegmentText(context, it) }
            .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ").replace(Regex("""\s+"""), " ").trim()
        return withoutRepeats(text)
    }

    override fun close() {
        runCatching { context.close() }
    }
}

/**
 * [text] with a phrase said once where Whisper wrote it again and again ("pon algo de Karol G pon algo de Karol G…"),
 * which it sometimes does at the end of a short request: any run of 1 to 10 words repeated straight after itself
 * is kept once.
 */
fun withoutRepeats(text: String): String {
    var words = text.split(' ').filter { it.isNotEmpty() }.toMutableList()
    fun same(a: String, b: String) = a.lowercase().trim(',', '.', '!', '?') == b.lowercase().trim(',', '.', '!', '?')
    // The request starting over ("pon algo de Karol G pon algo de Kar"): everything from the second start goes.
    if (words.size >= 6) {
        val again = (2..words.size - 2).firstOrNull { i -> same(words[i], words[0]) && same(words[i + 1], words[1]) }
        if (again != null) words = words.subList(0, again).toMutableList()
    }
    var changed = true
    while (changed) {
        changed = false
        loop@ for (n in 1..minOf(10, words.size / 2)) {
            var i = 0
            while (i + 2 * n <= words.size) {
                if ((0 until n).all { same(words[i + it], words[i + n + it]) }) {
                    repeat(n) { words.removeAt(i + n) }
                    changed = true
                    break@loop
                }
                i++
            }
        }
    }
    return words.joinToString(" ")
}

/**
 * What Whisper writes when there was no speech, only noise or the hush of a room: the endings of the videos it learnt
 * from ("gracias por ver", "subtítulos por…"), or a stray syllable. Those come back as nothing.
 */
fun withoutInventions(text: String): String {
    val t = text.lowercase().replace(Regex("""[^\p{L}\p{N} ]"""), " ").replace(Regex("""\s+"""), " ").trim()
    val inventions = listOf("gracias por ver", "gracias por su atencion", "gracias por su atención", "subtitulos", "subtítulos", "suscribete", "suscríbete", "amara org")
    if (t.isEmpty() || inventions.any { t.startsWith(it) }) return ""
    // A request has at least one word of three letters or more.
    if (t.split(' ').none { it.length >= 3 }) return ""
    return text
}

/**
 * A name as it's written in a sentence: every word in capitals made a name ("FEID" is Feid, "SI TÚ SUPIERAS (Bonus
 * Track)" is Si Tú Supieras (Bonus Track)), so Whisper doesn't take up writing in capitals. Short ones ("DJ") stay.
 */
fun asName(name: String): String {
    val words = name.split(' ')
    fun capitals(w: String) = w.any { it.isLetter() } && w.none { it.isLowerCase() }
    val lettered = words.filter { w -> w.any { it.isLetter() } }
    // A name mostly in capitals is shouting, and every capital word goes; a lone one ("DJ Snake") is an initialism.
    val shouting = lettered.count(::capitals) * 2 > lettered.size
    return words.joinToString(" ") { w -> if (shouting && capitals(w)) w.lowercase().replaceFirstChar { it.titlecase() } else w }
}

/** [samples] at [from] Hz, made 16 kHz for Whisper (linear interpolation: speech needs no better). */
fun toEarRate(samples: FloatArray, from: Int): FloatArray {
    if (from == EarRate) return samples
    val n = (samples.size.toLong() * EarRate / from).toInt()
    return FloatArray(n) { i ->
        val at = i.toDouble() * from / EarRate
        val k = at.toInt().coerceAtMost(samples.size - 2)
        val f = (at - k).toFloat()
        samples[k] * (1 - f) + samples[k + 1] * f
    }
}
