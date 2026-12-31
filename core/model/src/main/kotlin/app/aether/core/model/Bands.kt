package app.aether.core.model

import kotlin.math.pow
import kotlin.math.sqrt

/** The equaliser the listener moves by hand: [gains] in dB, one per band of a standard layout of [count] bands. */
data class ManualBands(val count: Int = 10, val gains: List<Float> = List(10) { 0f }) {
    /** The bands' centres, in Hz. */
    val hz: List<Float> get() = centres(count)

    /** As filters: one peak per band, its width the band's own (octave for 10, third-octave for 31, and so on). */
    fun profile(): EqProfile = EqProfile(
        Id, "Manual", EqKind.Tuning,
        hz.zip(gains).map { (f, g) -> EqFilter(EqShape.Peak, f, g, q(count)) },
        detail = "$count bandas",
    )

    /** The same curve on another number of bands: each new band takes the old curve's gain at its frequency. */
    fun resized(next: Int): ManualBands {
        if (next == count) return this
        val old = hz
        val gainsAt = centres(next).map { f ->
            val i = old.indexOfLast { it <= f }
            when {
                i < 0 -> gains.first()
                i >= old.size - 1 -> gains.last()
                else -> {
                    val t = (kotlin.math.ln(f / old[i]) / kotlin.math.ln(old[i + 1] / old[i])).toFloat()
                    gains[i] + (gains[i + 1] - gains[i]) * t
                }
            }
        }
        return ManualBands(next, gainsAt.map { (it * 2).let(Math::round) / 2f })
    }

    fun with(index: Int, db: Float): ManualBands =
        copy(gains = gains.toMutableList().also { it[index] = db.coerceIn(-RangeDb, RangeDb) })

    companion object {
        const val Id = "manual"
        const val RangeDb = 12f
        val Counts = listOf(5, 10, 15, 31)

        /** The usual centres: octaves for 10, two-thirds of an octave for 15, thirds for 31; 5 spread across. */
        fun centres(count: Int): List<Float> = when (count) {
            5 -> listOf(60f, 230f, 910f, 3_600f, 14_000f)
            10 -> listOf(31f, 62f, 125f, 250f, 500f, 1_000f, 2_000f, 4_000f, 8_000f, 16_000f)
            15 -> listOf(25f, 40f, 63f, 100f, 160f, 250f, 400f, 630f, 1_000f, 1_600f, 2_500f, 4_000f, 6_300f, 10_000f, 16_000f)
            31 -> listOf(
                20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f,
                800f, 1_000f, 1_250f, 1_600f, 2_000f, 2_500f, 3_150f, 4_000f, 5_000f, 6_300f, 8_000f, 10_000f, 12_500f, 16_000f, 20_000f,
            )
            else -> centres(10)
        }

        /** A band's Q from how far apart its neighbours are (in octaves): wide enough that a flat row stays flat. */
        fun q(count: Int): Float {
            val octaves = when (count) { 5 -> 2f; 10 -> 1f; 15 -> 2f / 3f; 31 -> 1f / 3f; else -> 1f }
            val n = 2.0.pow(octaves.toDouble())
            return (sqrt(n) / (n - 1)).toFloat()
        }

        /** How a band's centre reads: 31, 1k, 2,5k. */
        fun label(hz: Float): String = when {
            hz >= 1000f -> (hz / 1000f).let { if (it == it.toInt().toFloat()) "${it.toInt()}k" else "%.1fk".format(java.util.Locale.forLanguageTag("es"), it) }
            hz == hz.toInt().toFloat() -> hz.toInt().toString()
            else -> "%.1f".format(java.util.Locale.forLanguageTag("es"), hz)
        }
    }
}
