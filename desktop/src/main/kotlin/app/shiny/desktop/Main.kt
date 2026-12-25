package app.shiny.desktop

import app.shiny.desktop.ui.deskChoices
import app.shiny.desktop.ui.keepDesk
import app.shiny.desktop.ui.recallDesk
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.aether.sources.youtube.YouTubeSource
import app.aether.sources.youtube.YouTubeStreamResolver
import app.aether.ytmusic.YouTubeMusic
import app.shiny.desktop.audio.AudioEngine
import app.shiny.desktop.ui.AppServices
import app.shiny.desktop.ui.Nav
import app.shiny.desktop.ui.Shell
import okhttp3.OkHttpClient
import java.awt.Dimension
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Shiny for the desktop: the catalogue as a guest, in the language and country the computer is set to. */
fun main() {
    // Opened from Windows (javaw), there's no console: what goes wrong is written to a file of the listener's own
    // (the last run only), so it never fails without a trace.
    if (System.console() == null) runCatching {
        val file = java.io.File(shinyFolder(), "shiny-errores.log").apply { parentFile?.mkdirs() }
        val out = java.io.PrintStream(java.io.FileOutputStream(file, false), true, Charsets.UTF_8)
        out.println("Shiny abierto ${java.time.LocalDateTime.now()}")
        System.setErr(out)
        System.setOut(out)
        Thread.setDefaultUncaughtExceptionHandler { t, e -> out.println("Error en ${t.name}:"); e.printStackTrace(out) }
    }
    Startup.mark("main")
    app()
}

/**
 * How long opening takes, step by step, written to %TEMP%\shiny-startup.txt only when SHINY_TIMING is set:
 * for measuring the start, never on by itself.
 */
object Startup {
    private val on = System.getenv("SHINY_TIMING") != null
    private val began = java.lang.management.ManagementFactory.getRuntimeMXBean().startTime
    private val lines = StringBuilder()
    fun mark(step: String) {
        if (!on) return
        synchronized(lines) {
            lines.append("%6d ms  %s%n".format(System.currentTimeMillis() - began, step))
            java.io.File(System.getProperty("java.io.tmpdir"), "shiny-startup.txt").writeText(lines.toString())
        }
    }
}

private fun app() = application {
    val scope = rememberCoroutineScope()
    val services = remember { services(scope).also { Startup.mark("services made") } }
    // DJ Lyra's keys, everywhere in Windows, and her ears made ready, once the app is up.
    androidx.compose.runtime.DisposableEffect(Unit) {
        // Not while the packaging script opens the app to note what it loads (it says so twice: its flag, and a
        // folder of its own); always otherwise.
        val training = System.getenv("SHINY_TRAIN") != null && System.getenv("APPDATA").orEmpty().contains("shiny-train")
        runCatching { app.shiny.desktop.lyra.LyraLog.say("app opened (data in ${shinyFolder().path}${if (training) ", packaging run: Lyra stays off" else ""})") }
            .onFailure { it.printStackTrace() }
        if (!training) runCatching { services.lyra.start() }.onFailure { it.printStackTrace() }
        // The paired phone's link, listening on the home network while the app is open.
        if (!training) runCatching { services.phoneLink?.start() }.onFailure { it.printStackTrace() }
        if (!training) runCatching { services.presence.start() }.onFailure { it.printStackTrace() }
        onDispose { services.lyra.close(); services.phoneLink?.stop() }
    }
    val nav = remember { Nav().apply { recallDesk() } }
    // Each change to desktop mode's choices is written down.
    androidx.compose.runtime.LaunchedEffect(Unit) { androidx.compose.runtime.snapshotFlow { nav.deskChoices() }.collect { nav.keepDesk(it) } }
    val windowState = rememberWindowState(size = DpSize(1400.dp, 880.dp))
    // The main window itself, for the words' own window to learn which screen it stands on.
    val mainWindow = remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.awt.ComposeWindow?>(null) }
    // For checking the full screen without a hand on the mouse: SHINY_DEMO=lyrics opens the words alone a moment after starting.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (System.getenv("SHINY_DEMO") == "lyrics") {
            // Silently: a song has to be on for the words to be alone with, and nobody asked to hear it.
            services.player.engine.volume = 0f
            kotlinx.coroutines.delay(6_000)
            (services.source.search("creep radiohead") as? app.aether.core.model.Outcome.Ok)?.value?.items?.filterIsInstance<app.aether.core.model.Track>()?.firstOrNull()?.let { services.player.play(listOf(it)) }
            kotlinx.coroutines.delay(2_000); nav.nowPlaying = true; nav.lyricsOnly = true
            kotlinx.coroutines.delay(9_000); nav.lyricsOnly = false
        }
    }
    // For checking desktop mode without a hand on the mouse: SHINY_DEMO=desk (or desklight), silent, closing itself.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val demo = System.getenv("SHINY_DEMO")
        if (demo == "desk" || demo == "desklight") {
            services.player.engine.volume = 0f
            kotlinx.coroutines.delay(6_000)
            (services.source.search("blinding lights the weeknd") as? app.aether.core.model.Outcome.Ok)?.value?.items?.filterIsInstance<app.aether.core.model.Track>()?.take(6)?.let { services.player.play(it) }
            kotlinx.coroutines.delay(2_000); nav.deskOnlyLight = demo == "desklight"; nav.desk = true
            kotlinx.coroutines.delay(40_000); services.player.engine.stop(); exitApplication()
        }
    }
    // The keys both windows answer to.
    val keys: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = { e ->
        // The keyboard's own music keys, while the window is the one in front.
        if (e.type == KeyEventType.KeyDown && e.key == Key.MediaPlayPause) { services.player.toggle(); true }
        else if (e.type == KeyEventType.KeyDown && e.key == Key.MediaNext) { services.player.next(); true }
        else if (e.type == KeyEventType.KeyDown && e.key == Key.MediaPrevious) { services.player.previous(); true }
        // Back, as a browser goes back: Alt and the left arrow, or Escape.
        else if (e.type == KeyEventType.KeyDown && ((e.key == Key.DirectionLeft && e.isAltPressed) || e.key == Key.Escape)) {
            // Whatever is on top goes first: a pane, then the words alone, then Now Playing, then the page.
            when {
                nav.menu != null || nav.prompt != null || nav.confirm != null || nav.picking != null -> { nav.menu = null; nav.prompt = null; nav.confirm = null; nav.picking = null; true }
                nav.desk -> { app.shiny.desktop.ui.leaveDesk(nav); true }
                nav.lyricsOnly -> { nav.lyricsOnly = false; true }
                nav.nowPlaying -> { nav.nowPlaying = false; true }
                nav.canGoBack -> { nav.back(); true }
                else -> false
            }
        } else false
    }
    // The app's own mark on its window and on the taskbar.
    val mark = remember {
        runCatching {
            val bytes = Thread.currentThread().contextClassLoader.getResourceAsStream("icon.png")!!.use { it.readBytes() }
            androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
        }.getOrNull()
    }
    Window(
        onCloseRequest = { services.player.engine.stop(); exitApplication() },
        title = "Shiny",
        icon = mark,
        state = windowState,
        // Put away while the words have the screen to themselves; it comes back as it was.
        visible = !nav.lyricsOnly && !nav.desk,
        onPreviewKeyEvent = keys,
    ) {
        window.minimumSize = Dimension(980, 640)
        mainWindow.value = window
        androidx.compose.runtime.LaunchedEffect(Unit) {
            darkTitleBar(window.windowHandle)
            Startup.mark("window composed")
            androidx.compose.runtime.withFrameNanos { }
            Startup.mark("first frame")
            // Packaging opens the app once with SHINY_TRAIN set, to note what it loads as it starts (Java's AOT
            // cache): it closes itself, normally, once the page has come up.
            if (System.getenv("SHINY_TRAIN") != null) {
                kotlinx.coroutines.delay(12_000)
                services.player.engine.stop()
                exitApplication()
            }
        }
        // SHINY_TIMING_PART leaves out part of the window, for measuring what the first picture costs.
        val part = System.getenv("SHINY_TIMING_PART")
        if (part != "boot") Shell(services, nav)
        // DJ Lyra inside Shiny's own window, when her widget isn't floating over everything.
        val prefs by services.settings.prefs.collectAsState()
        if (prefs.lyraOn && !prefs.lyraWidget && services.lyra.ready) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
            app.shiny.desktop.ui.LyraBubble(
                services.lyra.state.collectAsState().value, services.lyra.microphone.level.collectAsState().value, app.shiny.desktop.lyra.LyraPlace.BottomRight,
                androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(bottom = 96.dp).size(180.dp),
            )
        }
        // The opening film stands over the window, then fades to it.
        var booting by remember { androidx.compose.runtime.mutableStateOf(true) }
        val film by androidx.compose.animation.core.animateFloatAsState(if (booting) 1f else 0f, app.shiny.desktop.ui.Motion.fluid(0.7f, 1f, 0.002f))
        if (film > 0.002f && part != "shell") app.shiny.desktop.ui.LiquidLensBoot(onFinished = { booting = false }, modifier = androidx.compose.ui.Modifier.graphicsLayer { alpha = film })
    }
    // The words alone: a window of their own with no title bar and no frame, exactly as large as the
    // screen the main window stands on. An ordinary window, not the system's exclusive full screen,
    // which Windows minimises the moment anything on another screen is clicked: this one stays where it
    // is while the listener works or plays on their other screen.
    // DJ Lyra's widget, over every window, when Settings say so.
    app.shiny.desktop.ui.LyraWidgetWindow(services)
    // Desktop mode, on the screen the main window stands on.
    if (nav.desk) {
        val own = remember { mainWindow.value?.graphicsConfiguration?.bounds ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds }
        // The chosen monitor, while it's still plugged in.
        val screen = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.getOrNull(nav.deskScreen)?.defaultConfiguration?.bounds ?: own
        // Moved to another monitor, the windows are made again there.
        androidx.compose.runtime.key(screen) { DeskWindows(services, nav, screen, keys) }
    }
    if (nav.lyricsOnly) {
        val screens = remember { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.size }
        val screen = remember { mainWindow.value?.graphicsConfiguration?.bounds ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds }
        Window(
            onCloseRequest = { nav.lyricsOnly = false },
            title = "Shiny",
            undecorated = true,
            resizable = false,
            // With a second screen to work on, the words stay over this one's taskbar even when the other has the focus.
            // With only one screen they don't: that would leave no way to see anything else.
            alwaysOnTop = screens > 1,
            state = rememberWindowState(
                placement = androidx.compose.ui.window.WindowPlacement.Floating,
                position = androidx.compose.ui.window.WindowPosition(screen.x.dp, screen.y.dp),
                size = DpSize(screen.width.dp, screen.height.dp),
            ),
            onPreviewKeyEvent = keys,
        ) { app.shiny.desktop.ui.LyricsWindow(services, nav) }
    }
}
private interface Dwm : com.sun.jna.Library {
    fun DwmSetWindowAttribute(window: com.sun.jna.Pointer, attribute: Int, value: com.sun.jna.ptr.IntByReference, size: Int): Int
}

/** On Windows, the window's own title bar in black, as the rest of it is. Elsewhere, and if Windows says no, nothing. */
private fun darkTitleBar(handle: Long) {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
    runCatching {
        val dwm = com.sun.jna.Native.load("dwmapi", Dwm::class.java)
        // 20 is DWMWA_USE_IMMERSIVE_DARK_MODE; 35 the caption's colour (Windows 11), here black.
        dwm.DwmSetWindowAttribute(com.sun.jna.Pointer(handle), 20, com.sun.jna.ptr.IntByReference(1), 4)
        dwm.DwmSetWindowAttribute(com.sun.jna.Pointer(handle), 35, com.sun.jna.ptr.IntByReference(0x000000), 4)
    }
}
