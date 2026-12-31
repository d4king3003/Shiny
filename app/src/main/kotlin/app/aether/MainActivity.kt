package app.aether

import android.os.Bundle
import android.provider.Settings as SystemSettings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.graphics.Color
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import app.aether.ui.AetherRoot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var updateCheck: Job? = null

    /** «Panel de volumen» on: the volume keys move the music's volume and show Shiny's own bar, not Android's. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val up = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP
        val down = event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
        if ((up || down) && (application as AetherApp).container.settings.volumePanel.value) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) app.aether.ui.VolumePanel.press(this, up)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val container = (application as AetherApp).container
        container.playback.connect()
        // The boot film plays on a cold start only: not when the activity is recreated.
        val coldStart = savedInstanceState == null && !booted
        booted = true
        val systemReducesMotion = SystemSettings.Global.getFloat(contentResolver, SystemSettings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        // Debug builds only: `--es aether.preview welcome` shows the welcome again without touching
        // the listener's settings, so it can be looked at on a phone that has been through it;
        // `--es aether.preview update` looks for an update as if this were an old version.
        val debug = packageName.endsWith(".debug")
        val preview = intent?.getStringExtra("aether.preview")
        val previewWelcome = debug && preview == "welcome"
        if (debug && preview == "update") container.updates.checkNow(pretend = "0.0.1")
        // `--es aether.preview stage --ei aether.design N --ez aether.colour B`: a made-up song (its own
        // cover, nothing plays) in the player design N, for the set-up's pictures. Nothing is saved.
        if (debug && preview == "stage") {
            val coverUrl = "android.resource://$packageName/${R.drawable.setup_cover}"
            container.settings.showForPicture(intent.getIntExtra("aether.design", 0), intent.getBooleanExtra("aether.colour", true), coverUrl)
            val cover = app.aether.core.model.Artwork.single(coverUrl, 900, 900)
            val songs = listOf("Luz de madrugada", "Sala privada", "Mar en calma").mapIndexed { i, t ->
                app.aether.core.model.Track(app.aether.core.model.MediaId.of("demo", "$i"), t, listOf(app.aether.core.model.ArtistRef("Shiny")), durationMs = 214_000, artwork = cover)
            }
            container.playback.stage(app.aether.core.model.PlaybackState(status = app.aether.core.model.PlaybackStatus.PAUSED, queue = songs, index = 1, positionMs = 78_000, durationMs = 214_000))
        }
        // «Animación de inicio» off: straight to the rooms (the welcome, the first time, still comes).
        val film = coldStart && (container.settings.bootAnimation.value || !container.settings.onboarded.value)
        setContent { AetherRoot(container, playBoot = film, systemReducesMotion = systemReducesMotion, previewWelcome = previewWelcome) }
        // Full screen (PODIUM's D-85): Android's bars hidden while the setting is on; a swipe from the
        // edge shows them for a moment. The pages keep the room the bars take, so nothing moves under
        // the camera or jumps when they come and go.
        lifecycleScope.launch { container.settings.fullScreen.collect(::applyFullScreen) }
        // Every screen paints its own black from its first frame; the window's black beneath it was
        // one more full screen of paint on every frame. It stays for the splash, then goes.
        window.decorView.post { window.setBackgroundDrawable(null) }
    }

    // Some phones bring the bars back when the window has its focus again (a dialog, the shade): hidden again.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyFullScreen((application as AetherApp).container.settings.fullScreen.value)
    }

    private fun applyFullScreen(on: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val bars = WindowInsetsCompat.Type.systemBars()
        if (on) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(bars)
        } else {
            controller.show(bars)
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // Debug builds: the update preview works on a running app too.
        if (packageName.endsWith(".debug") && intent.getStringExtra("aether.preview") == "update") {
            (application as AetherApp).container.updates.checkNow(pretend = "0.0.1")
        }
        // Debug builds: `--es aether.mixtest "<playlist name>|<n>"` plays its n-th transition (from 0) from 15 s before it.
        if (packageName.endsWith(".debug")) intent.getStringExtra("aether.mixtest")?.let { spec ->
            val container = (application as AetherApp).container
            lifecycleScope.launch {
                val name = spec.substringBefore('|').trim().lowercase()
                val n = spec.substringAfter('|', "0").trim().toIntOrNull() ?: 0
                val list = container.library.playlists.first().firstOrNull { it.title.trim().lowercase() == name } ?: return@launch
                val tracks = container.library.entries(list.id).first().map { it.track }
                val a = tracks.getOrNull(n) ?: return@launch
                val b = tracks.getOrNull(n + 1) ?: return@launch
                val t = container.transitions.between(list.id, a, b)
                // Testing a transition needs the playlist mixed.
                if (!container.transitions.of(list.id).mixing) { container.transitions.setMixing(list.id, true); android.util.Log.w("ShinyMix", "test: Mixear turned on") }
                android.util.Log.w("ShinyMix", "test: mixing ${container.transitions.of(list.id).mixing}, ${a.title} -> ${b.title}: ${t?.style} out ${t?.outStartMs} in ${t?.inStartMs} length ${t?.lengthMs} heard ${t?.heardFrom}")
                container.playback.play(tracks, n, positionMs = ((t?.outStartMs ?: 0L) - 15_000).coerceAtLeast(0))
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // The paired computer: playlists brought to the same while Shiny is in front.
        (application as AetherApp).container.sync.resume()
        // A quiet look for a newer AETHER, once the opening has played and the room has settled.
        val updates = (application as AetherApp).container.updates
        updateCheck?.cancel()
        updateCheck = lifecycleScope.launch {
            delay(UpdateCheckAfterMs)
            updates.autoCheck()
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's page that lets AETHER install updates: carry on with the one waiting.
        (application as AetherApp).container.updates.resumed()
    }

    override fun onStop() {
        updateCheck?.cancel()
        (application as AetherApp).container.sync.pause()
        super.onStop()
    }

    private companion object {
        /** Per process: coming back to a running app never replays the boot. */
        var booted = false

        /** Long enough for the boot film and the first room to have the screen to themselves. */
        const val UpdateCheckAfterMs = 6_000L
    }
}
