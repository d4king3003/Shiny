package app.aether.player.output

import android.util.Log
import app.aether.core.model.OutputDriver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the output is doing, measured where it happens, for Ajustes → Salida de audio and the player's
 * quality window: the driver in use, the device, the rate and format the device gets, and whether the
 * song reaches it untouched. [log] is the driver's own account, step by step.
 */
object OutputStatus {
    data class Now(
        val driver: OutputDriver = OutputDriver.Normal,
        /** The driver actually carrying the music (a wanted one that couldn't start falls back to Normal). */
        val using: OutputDriver = OutputDriver.Normal,
        val device: String? = null,
        val active: Boolean = false,
        val sourceRate: Int = 0,
        val rate: Int = 0,
        val format: String? = null,
        val resampled: Boolean = false,
        val bitPerfect: Boolean = false,
        val volume: String? = null,
        val problem: String? = null,
        /** The rates and formats the device says it takes. */
        val rates: List<Int> = emptyList(),
        val formats: List<String> = emptyList(),
        /** The song goes to Android's mixer, which then feeds the DAC ([rate] and [format] are what Android gets). */
        val viaAndroid: Boolean = false,
        /** What Android sends the USB DAC, when the DAC takes only one rate and one format (0 / null: Android's choice). */
        val dacRate: Int = 0,
        val dacFormat: String? = null,
        /** The USB DAC behind Android's mixer, if one is connected. */
        val dacName: String? = null,
        /** The output the music is going to, and the settings that apply there. */
        val kind: app.aether.core.model.OutputKind = app.aether.core.model.OutputKind.Speaker,
        val applied: app.aether.core.model.OutputSettings = app.aether.core.model.OutputSettings(),
        /** Replay Gain on the playing song, in dB (null: none). */
        val replayGainDb: Float? = null,
    )

    private val _now = MutableStateFlow(Now())
    val now: StateFlow<Now> = _now.asStateFlow()

    fun update(change: (Now) -> Now) { _now.value = change(_now.value) }

    private val lines = ArrayDeque<String>()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.ROOT)

    /** Where the log is also kept, so what happened with the phone locked can be read afterwards. */
    @Volatile var file: java.io.File? = null

    fun log(line: String) {
        Log.i("ShinyOutput", line)
        synchronized(lines) {
            val stamped = "${clock.format(Date())}  $line"
            file?.let { f -> runCatching { if (f.length() > 512_000) f.delete(); f.appendText(stamped + "\n") } }
            lines.addLast(stamped)
            while (lines.size > 80) lines.removeFirst()
            _log.value = lines.toList()
        }
    }
}
