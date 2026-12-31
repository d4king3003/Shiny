package app.aether.core.model

/** How the music leaves the phone. */
enum class OutputDriver {
    /** Android's own path (AudioTrack through the mixer): what every app uses. */
    Normal,
    /** Android 14's bit-perfect route to a USB DAC: the mixer passes the song through untouched. */
    HiRes,
    /** Shiny talks to the USB DAC itself, past Android's audio entirely. */
    UsbExclusive,
}

enum class OutputRate { FollowTrack, Fixed }

enum class OutputFormat { Auto, Bit16, Bit24, Bit32, Float32 }

enum class OutputVolume {
    /** The DAC's own volume, where it has one. */
    Hardware,
    /** Shiny scales the samples (not bit-perfect below full volume). */
    Software,
}

/** The output's settings (Ajustes → Salida de audio). */
/**
 * The resampler's care: [zeros] zero-crossings each side of its filter, its window's [beta] and its [cutoff] (of the
 * lower rate's half): more is a steeper, cleaner filter for more work.
 */
enum class ResampleQuality(val zeros: Int, val beta: Double, val cutoff: Double) {
    Fast(16, 8.0, 0.92),
    Good(32, 9.0, 0.96),
    Best(64, 10.0, 0.975),
}

/** Going down to 16 bits: nothing (the lost bits cut off), triangular noise, or noise pushed up out of hearing's best. */
enum class Dither { None, Triangular, Shaped }

data class OutputSettings(
    val driver: OutputDriver = OutputDriver.Normal,
    val rate: OutputRate = OutputRate.FollowTrack,
    val fixedHz: Int = 48_000,
    /** The rates the output may use when following the song; empty means all. */
    val allowed: Set<Int> = OutputRates.All.toSet(),
    /** A song the DAC can't take at its own rate goes to a multiple of its family (44.1 or 48 kHz) first. */
    val baseRateSync: Boolean = true,
    val format: OutputFormat = OutputFormat.Auto,
    val volume: OutputVolume = OutputVolume.Hardware,
    val bufferMs: Int = 50,
    /** USB exclusive: the DAC goes back to Android while paused. */
    val releaseOnPause: Boolean = false,
    /** The equaliser, widening and boost stay out of this output. */
    val noEqualiser: Boolean = true,
    /** A notification doesn't lower the music (a lowered song isn't bit-perfect). */
    val noDucking: Boolean = true,
    /** How carefully a song is taken to another rate, where Shiny does it. */
    val resample: ResampleQuality = ResampleQuality.Good,
    /** What hides the bits lost going down to 16. */
    val dither: Dither = Dither.Triangular,
    /** USB exclusive: how long the DAC is given to settle on a new rate before the music is sent (0: none). */
    val settleMs: Int = 0,
) {
    val direct: Boolean get() = driver != OutputDriver.Normal
}

object OutputRates {
    /** The DAC's settling times offered, in ms. */
    val SettleChoices = listOf(0, 100, 250, 500)

    val All = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 352_800, 384_000, 705_600, 768_000)
    val BufferChoices = listOf(20, 50, 100, 200)

    /**
     * The rate to send a song of [source] Hz at, of those the device takes ([supported]); null if none.
     * Following the song: its own rate where allowed, else (with base-rate sync) the smallest multiple of its
     * family, else the smallest rate above it, else the highest there is.
     */
    fun pick(source: Int, supported: Collection<Int>, s: OutputSettings): Int? {
        if (supported.isEmpty()) return null
        if (s.rate == OutputRate.Fixed) return supported.minByOrNull { kotlin.math.abs(it - s.fixedHz) }
        val allowed = supported.filter { s.allowed.isEmpty() || it in s.allowed }.ifEmpty { supported.toList() }.sorted()
        if (source in allowed) return source
        if (s.baseRateSync && source > 0) {
            val family = allowed.filter { it % source == 0 || source % it == 0 }
            family.firstOrNull { it > source }?.let { return it }
            family.lastOrNull()?.let { return it }
        }
        return allowed.firstOrNull { it > source } ?: allowed.last()
    }
}

/** The kinds of output the phone can play through; each has its own way out (Ajustes → Salida de audio). */
enum class OutputKind {
    Speaker, Wired, Bluetooth, UsbDac;

    /** The drivers that can carry music to this kind of output. */
    val drivers: List<OutputDriver>
        get() = when (this) {
            Speaker, Bluetooth -> listOf(OutputDriver.Normal)
            Wired -> listOf(OutputDriver.Normal, OutputDriver.HiRes)
            UsbDac -> OutputDriver.entries
        }
}

/** One output's own choices: its driver, and whether the equaliser and the ducking reach it. */
data class OutputProfile(
    val driver: OutputDriver = OutputDriver.Normal,
    val noEqualiser: Boolean = false,
    val noDucking: Boolean = false,
)

object OutputProfiles {
    fun default(kind: OutputKind) = if (kind == OutputKind.UsbDac) OutputProfile(noEqualiser = true, noDucking = true) else OutputProfile()

    /** The settings that apply on [kind]: the shared DAC choices, with that output's own driver and switches. */
    fun effective(shared: OutputSettings, kind: OutputKind, profile: OutputProfile): OutputSettings = shared.copy(
        driver = profile.driver.takeIf { it in kind.drivers } ?: OutputDriver.Normal,
        noEqualiser = profile.noEqualiser,
        noDucking = profile.noDucking,
    )
}
