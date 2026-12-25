package app.aether.mix

import kotlin.math.abs

/*
 * Which songs mix, as DJs reckon it: keys near each other on the Camelot wheel, tempi within reach of each other.
 */

/** How well two songs' keys go together on the Camelot wheel: 0 the same, 1 next to each other, null not at all. */
fun keyDistance(a: String?, b: String?): Int? {
    fun parse(k: String?) = k?.let { Regex("""^(\d{1,2})([AB])$""").find(it) }?.let { it.groupValues[1].toInt() to it.groupValues[2] }
    val (na, la) = parse(a) ?: return null
    val (nb, lb) = parse(b) ?: return null
    if (na == nb && la == lb) return 0
    // The same number, minor and major (relative keys); or one step round the wheel, in the same mode.
    if (na == nb) return 1
    val step = ((na - nb) % 12 + 12) % 12
    return if (la == lb && (step == 1 || step == 11)) 1 else null
}

/** How far apart two tempi are, as a share (0.03 = 3%), counting half and double as the same beat; null if unknown. */
fun tempoDistance(a: Float?, b: Float?): Float? {
    if (a == null || b == null || a <= 0f || b <= 0f) return null
    return listOf(b / a, 2 * b / a, b / (2 * a)).minOf { abs(it - 1f) }
}

/** Within this share of each other, two tempi mix (6%: the beats can be matched without it being heard). */
const val TempoReach = 0.06f
