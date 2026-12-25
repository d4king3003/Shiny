package app.aether.mix


/*
 * Automix: each transition planned as a DJ would, from the two songs' shapes. A song is read bar by bar (its beats
 * known): which bars are its loud ones (choruses, drops) and which its quiet ones (intro, outro), and its phrases of
 * eight bars. The outgoing song lets go where its last loud stretch ends, on a phrase; the incoming one comes in with
 * its intro so that its drop lands exactly as the transition ends; the length is what the two leave room for (16, 8
 * or 4 bars); and the style suits the pair: a long fusion when their keys agree and there's room, a short filtered
 * one when their keys clash, an echo when their tempi can't be brought together, and an impulse (a rising hiss and a
 * cut on the beat) when the incoming song starts at full strength.
 */
object DjMix {
    /** One way a DJ might take this transition: its style, how many bars, and why. */
    private class Choice(val style: TransitionStyle, val bars: Int, val why: String)

    /** How long a phrase is, in bars. */
    private const val Phrase = 8

    /** A song read bar by bar: each bar's loudness (0 to 1, the song's loud bars near 1), from its first beat. */
    class Bars(val energy: FloatArray, val firstBeatMs: Long, val barMs: Double) {
        fun timeOf(bar: Int): Long = (firstBeatMs + bar * barMs).toLong()
        val count get() = energy.size
        /** Whether bar [i] is one of the song's loud ones. */
        fun loud(i: Int) = energy.getOrElse(i) { 0f } >= 0.72f
    }

    fun bars(a: SongAnalysis): Bars? {
        val bpm = a.bpm ?: return null
        val first = a.beatMs ?: return null
        val barMs = 4 * 60_000.0 / bpm
        val n = ((a.durationMs - first) / barMs).toInt()
        if (n < 8) return null
        val raw = FloatArray(n) { k ->
            val from = first + k * barMs
            var s = 0f; var c = 0
            var t = from
            while (t < from + barMs) { s += a.loudnessAt(t.toLong()); c++; t += a.stepMs }
            if (c == 0) 0f else s / c
        }
        // Scaled by the song's own loud bars (its 85th percentile), so "loud" means loud for this song.
        val ref = raw.sorted()[(raw.size * 0.85).toInt().coerceAtMost(raw.size - 1)].coerceAtLeast(1e-4f)
        return Bars(FloatArray(n) { (raw[it] / ref).coerceAtMost(1.2f) }, first, barMs)
    }

    /** The first bar of the first loud stretch of at least four bars (an intro's end: the drop); null if none. */
    fun drop(b: Bars): Int? = (0..b.count - 4).firstOrNull { i -> (i until i + 4).all { b.loud(it) } }

    /** The bar after the last loud stretch of at least four bars ends (where the outro begins); null if none. */
    fun lastLoudEnd(b: Bars): Int? = (b.count - 1 downTo 3).firstOrNull { i -> (i - 3..i).all { b.loud(it) } }?.let { it + 1 }

    /**
     * Where to leave the song as a DJ would: at the end of a loud stretch (a chorus, a drop) from halfway through it on,
     * the first one there — not its whole length, so a set keeps its energy. The last one if none ends past halfway.
     */
    fun bestExit(b: Bars): Int? {
        val ends = (3 until b.count).filter { i -> (i - 3..i).all { b.loud(it) } && !b.loud(i + 1) }.map { it + 1 }
        return ends.firstOrNull { it >= b.count / 2 && it <= b.count - 4 } ?: lastLoudEnd(b)
    }

    /** [bar] moved to the nearest phrase boundary (counted from the first beat). */
    private fun phrase(bar: Int) = (Math.round(bar / Phrase.toDouble()) * Phrase).toInt()

    /**
     * The transition from [outgoing] to [incoming], planned from their shapes; [outgoingMs] long. Without what it needs
     * (tempo and beats of both), the plain automatic one.
     */
    fun plan(outgoing: SongAnalysis?, incoming: SongAnalysis?, outgoingMs: Long, previous: TransitionStyle? = null): Transition {
        val plain = Transition.auto(outgoing, incoming, outgoingMs)
        if (outgoing == null || incoming == null) return plain
        val a = bars(outgoing) ?: return plain
        val b = bars(incoming) ?: return plain
        val speed = Transition.matchSpeed(outgoing, incoming)
        val keys = keyDistance(outgoing.camelot, incoming.camelot)
        // The bars as the mix goes: the incoming song's when the beats are matched, the outgoing's otherwise.
        val mixBpm = if (speed != null) incoming.bpm!! else outgoing.bpm!!

        // Where the incoming song's drop is (on a phrase when it's near one), and how long its intro is.
        val dropAt = drop(b)?.let { d -> phrase(d).takeIf { kotlin.math.abs(it - d) <= 2 } ?: d }
        val intro = dropAt ?: 0
        // Where the outgoing song's outro begins, on a phrase; and how many bars it has left from there.
        val exitAt = (bestExit(a)?.let { phrase(it) } ?: (a.count - 16)).coerceIn(4, a.count - 4)
        val outro = a.count - exitAt

        val strongStart = intro < 4
        val room = listOf(16, 8, 4).firstOrNull { it <= intro && it <= outro } ?: 4
        // What a DJ might do here, the best first; the first that isn't the one just used is taken, so a set doesn't
        // sound the same at every change. (No echo: Automix leaves that to the listener.)
        val choices: List<Choice> = when {
            speed == null && strongStart -> listOf(
                Choice(TransitionStyle.TapeBrake, 2, "Sus tempos están muy lejos y la segunda arranca fuerte: la primera frena como un tocadiscos apagado y la segunda cae en el compás."),
                Choice(TransitionStyle.Cut, 1, "Sus tempos están muy lejos y la segunda arranca fuerte: corte limpio en el compás."),
                Choice(TransitionStyle.Sweep, 4, "Sus tempos están muy lejos: a la primera se le van los graves con un filtro mientras la segunda sube por debajo."),
            )
            speed == null -> listOf(
                Choice(TransitionStyle.Sweep, 4, "Sus tempos están muy lejos: a la primera se le van los graves con un filtro mientras la segunda sube hasta su drop."),
                Choice(TransitionStyle.TapeBrake, 2, "Sus tempos están muy lejos: la primera frena como un tocadiscos apagado y la segunda cae en su drop."),
                Choice(TransitionStyle.QuickBlend, 2, "Sus tempos están muy lejos: mezcla de dos compases, tan corta que los ritmos no chocan."),
                Choice(TransitionStyle.Cut, 1, "Sus tempos están muy lejos: corte limpio en el compás, justo en el drop de la segunda."),
            )
            strongStart -> listOf(
                Choice(TransitionStyle.Impulse, 4, "La segunda arranca fuerte, sin intro: sube un ruido sobre la primera mientras la segunda entra por debajo, y estalla en el compás."),
                Choice(TransitionStyle.Sweep, 4, "La segunda arranca fuerte: la primera se aclara con un filtro mientras la segunda sube por debajo."),
                Choice(TransitionStyle.Cut, 1, "La segunda arranca fuerte: corte limpio en el compás."),
            )
            keys == null -> listOf(
                Choice(TransitionStyle.BassWave, minOf(room, 8), "Sus tonos chocan: mezcla corta, con filtro, para que no desafinen juntas."),
                Choice(TransitionStyle.Sweep, 4, "Sus tonos chocan: la primera se aclara con un filtro y la segunda sube hasta su drop."),
                Choice(TransitionStyle.QuickBlend, 2, "Sus tonos chocan: dos compases nada más, para que no desafinen."),
            )
            room >= 16 -> listOf(
                Choice(TransitionStyle.Shiny, 16, "Tonos compatibles y una intro larga: suenan las dos enteras, la segunda sin graves, y al final se cambian los graves."),
                Choice(TransitionStyle.Fusion, 16, "Tonos compatibles y una intro larga: se funden poco a poco, banda por banda."),
                Choice(TransitionStyle.Crescendo, 16, "Tonos compatibles y una intro larga: la segunda se abre poco a poco y estalla en su drop."),
                Choice(TransitionStyle.Auto, 8, "Tonos compatibles: los graves cambian de una a otra a mitad de la mezcla."),
            )
            else -> listOf(
                Choice(TransitionStyle.Shiny, room, "Tonos compatibles: suenan las dos enteras, la segunda sin graves, y al final se cambian los graves."),
                Choice(TransitionStyle.Auto, room, "Tonos compatibles: los graves cambian de una a otra a mitad de la mezcla."),
                Choice(TransitionStyle.BassWave, room, "Tonos compatibles: la segunda entra apagada y se abre mientras los graves cambian de mano."),
                Choice(TransitionStyle.Crescendo, room, "Tonos compatibles: la segunda se abre poco a poco y la primera se aclara hasta irse."),
            )
        }
        val chosen = choices.firstOrNull { it.style != previous } ?: choices.first()
        val style = chosen.style
        val bars = chosen.bars
        val why = chosen.why
        val length = Transition.barsMs(bars, mixBpm)
        // A cut (the incoming song heard only from a point on, on a bar line): the outgoing song's loud stretch runs
        // right up to it, and the incoming one starts there on its drop (its first beat when it has no intro).
        // A blend: the outgoing song from where its outro begins, the incoming one from `bars` bars before its drop,
        // so the drop lands as the transition ends.
        val cut = when (style.volume) { VolumeCurve.LateCut -> 0.75f; VolumeCurve.CutMiddle -> 0.5f; VolumeCurve.BrakeCut -> 1f; else -> null }
        val inBar = when {
            strongStart -> 0
            // Rising under the outgoing song from a quarter of the way: half the bars before its drop, so the drop lands at three quarters.
            style.volume == VolumeCurve.LateCut -> (intro - bars / 2).coerceAtLeast(0)
            cut != null -> intro
            else -> (intro - bars).coerceAtLeast(0)
        }
        val inStart = b.timeOf(inBar).coerceAtLeast(0)
        var outStart = a.timeOf(if (cut != null) (exitAt - Math.round(cut * bars)).coerceAtLeast(0) else exitAt)
        val used = (length * (speed ?: 1f)).toLong()
        if (outStart + used > outgoingMs) outStart = a.timeOf(((outgoingMs - used - a.firstBeatMs) / a.barMs).toInt().coerceAtLeast(0))
        val shape = Transition(outStart, inStart, length, speed = speed ?: 1f).with(style, mixBpm, outgoingMs).copy(lengthMs = length, outStartMs = outStart, speed = speed ?: 1f)
        val where = when {
            style.volume == VolumeCurve.LateCut -> " Suenan juntas: la segunda sube por debajo y su drop cae en el compás donde termina la parte fuerte de la primera, que ahí se va."
            cut != null -> " El corte cae en el compás donde termina la parte fuerte de la primera, y la segunda entra en su primer golpe."
            strongStart -> ""
            else -> " Sale al terminar una parte fuerte y el drop de la segunda cae justo al final."
        }
        return shape.copy(note = why + where + " · $bars barras" + if (speed != null && speed != 1f) " · ritmos sincronizados" else "", automatic = true)
    }
}
