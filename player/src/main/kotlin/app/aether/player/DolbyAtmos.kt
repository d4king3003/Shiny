package app.aether.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** The badge's words while the track itself is Dolby Atmos. */
const val ATMOS_BADGE_LABEL = "Dolby Atmos"

/**
 * Whether what's heard is spatial, and from where: the track itself ([isAtmosTrack], read from its
 * format), or the phone's own engine ([isSystemSpatialActive]: Android's spatializer on and taking this
 * music, or the maker's own Dolby Atmos switch on).
 */
data class AtmosStatus(
    val isAtmosTrack: Boolean = false,
    val isSystemSpatialActive: Boolean = false,
    /** The phone's engine is there and on, whether or not it takes this music. */
    val systemSpatialOn: Boolean = false,
    /** Where the phone's answer came from: Android's spatializer, or the maker's own setting. */
    val systemSource: SystemSource = SystemSource.NONE,
    /** The maker's switch that is on is Dolby's own ("dolby_atmos_enabled"…), not a generic spatial one. */
    val makerDolby: Boolean = false,
) {
    enum class SystemSource { NONE, SPATIALIZER, MAKER_SETTING }

    val spatial: Boolean get() = isAtmosTrack || isSystemSpatialActive
}

/**
 * Dolby Atmos and spatial audio, watched live:
 *
 * - the track, from the format the player was handed ([AudioPipelineStats.isAtmosTrack]);
 * - the phone, from Android's spatializer where there is one (Android 12L, API 32, and up: available
 *   and enabled for the output in use), looked at again as it changes and as headphones come and go;
 * - before that, or where it says nothing, from the maker's own Dolby or spatial setting, when the
 *   phone has one and it reads on. Only read, never changed.
 */
object DolbyAtmosDetector {
    private val _status = MutableStateFlow(AtmosStatus())
    val status: StateFlow<AtmosStatus> = _status.asStateFlow()

    private var started = false
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Starts watching, once. */
    fun init(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        SpatialAudioManager.init(app)
        // Headphones connected or taken off: the spatializer's answer may change with them.
        runCatching {
            app.getSystemService(AudioManager::class.java)?.registerAudioDeviceCallback(object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = SpatialAudioManager.refresh()
                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = SpatialAudioManager.refresh()
            }, Handler(Looper.getMainLooper()))
        }
        scope.launch {
            combine(AudioPipeline.stats, SpatialAudioManager.state) { stats, spatial -> stats to spatial }.collect { (stats, spatial) ->
                val makerKey = makerSettingOn()
                val maker = makerKey != null
                val viaSpatializer = spatial.available && spatial.enabled
                _status.value = AtmosStatus(
                    isAtmosTrack = stats?.isAtmosTrack == true,
                    isSystemSpatialActive = (viaSpatializer && spatial.spatializesThis) || (!viaSpatializer && maker && stats != null),
                    systemSpatialOn = viaSpatializer || maker,
                    systemSource = when {
                        viaSpatializer -> AtmosStatus.SystemSource.SPATIALIZER
                        maker -> AtmosStatus.SystemSource.MAKER_SETTING
                        else -> AtmosStatus.SystemSource.NONE
                    },
                    makerDolby = !viaSpatializer && makerKey?.startsWith("dolby") == true,
                )
            }
        }
    }

    /**
     * The maker's own switch for Dolby Atmos or spatial sound, where the phone keeps one in its settings
     * (Samsung, Motorola, Lenovo, Xiaomi and others name them differently): on only when one is found
     * and reads on. A phone without any reads as off.
     */
    private fun makerSettingOn(): String? {
        val resolver = app.contentResolver
        for (key in MakerKeys) {
            val system = runCatching { Settings.System.getString(resolver, key) }.getOrNull()
            val global = runCatching { Settings.Global.getString(resolver, key) }.getOrNull()
            if (system.on() || global.on()) return key
        }
        return null
    }

    private fun String?.on(): Boolean = this != null && (this == "1" || equals("true", ignoreCase = true) || equals("on", ignoreCase = true))

    private val MakerKeys = listOf(
        "dolby_atmos_enabled",
        "dolby_atmos_state",
        "dolby_audio_enabled",
        "dolby_status",
        "spatial_audio_enabled",
        "spatial_audio",
        "sound_spatial_audio",
    )
}

/**
 * Opens the phone's own panel for Dolby Atmos or spatial sound: the maker's Dolby app where there is
 * one, else Android's sound settings.
 */
fun openSystemAtmosSettings(context: Context) {
    val pm = context.packageManager
    val dolby = DolbyApps.firstNotNullOfOrNull { pm.getLaunchIntentForPackage(it) }
    val tries = listOfNotNull(dolby, Intent(Settings.ACTION_SOUND_SETTINGS), Intent(Settings.ACTION_SETTINGS))
    for (intent in tries) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}

private val DolbyApps = listOf(
    "com.dolby.daxappui",
    "com.dolby.dax2appUI",
    "com.dolby.ds1appUI",
    "com.motorola.dolby.dolbyui",
    "com.lenovo.dolby.ds1appUI",
)
