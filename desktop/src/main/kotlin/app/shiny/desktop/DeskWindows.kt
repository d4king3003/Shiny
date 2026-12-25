package app.shiny.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import app.shiny.desktop.ui.AppServices
import app.shiny.desktop.ui.DeskKeys
import app.shiny.desktop.ui.DeskStage
import app.shiny.desktop.ui.EdgeLight
import app.shiny.desktop.ui.LocalApp
import app.shiny.desktop.ui.Nav
import app.shiny.desktop.ui.leaveDesk
import app.shiny.desktop.ui.rememberDeskColours
import app.shiny.desktop.ui.rememberPulse
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinUser

/**
 * Desktop mode's windows on the screen at [screen]: the stage (the whole screen), the light (a clear window
 * over everything, which the pointer goes straight through), and, with only the light on, a few keys in a corner.
 */
@Composable
fun DeskWindows(services: AppServices, nav: Nav, screen: java.awt.Rectangle, keys: (KeyEvent) -> Boolean) {
    val screens = remember { java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.size }
    val whole = DpSize(screen.width.dp, screen.height.dp)
    val corner = WindowPosition(screen.x.dp, screen.y.dp)
    if (!nav.deskOnlyLight) Window(
        onCloseRequest = { leaveDesk(nav) },
        title = "Shiny · Modo escritorio",
        undecorated = true,
        resizable = false,
        // As the words alone: over the taskbar only when there's another screen to work on.
        alwaysOnTop = screens > 1,
        state = rememberWindowState(position = corner, size = whole),
        onPreviewKeyEvent = keys,
    ) { DeskStage(services, nav) }

    if (nav.deskLight) Window(
        onCloseRequest = { nav.deskLight = false },
        title = "Shiny · Luz",
        undecorated = true,
        transparent = true,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
        state = rememberWindowState(position = corner, size = whole),
    ) {
        LaunchedEffect(Unit) {
            letThrough(window.windowHandle)
            // The stage is kept on top too, and a press on it lifts it over the light: the light goes back above.
            while (true) {
                raise(window.windowHandle)
                kotlinx.coroutines.delay(250)
            }
        }
        CompositionLocalProvider(LocalApp provides services) {
            val track = app.shiny.desktop.ui.deskDeck(services, nav).playback.collectAsState().value.current
            EdgeLight(rememberPulse(), rememberDeskColours(nav, track), Modifier.fillMaxSize(), nav.deskGlow, nav.deskGlowPlace)
        }
    }

    if (nav.deskOnlyLight) {
        val size = DpSize(290.dp, 54.dp)
        // Above the taskbar, at the screen's right.
        val at = remember {
            val usable = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            val bottom = if (usable.contains(screen.x + 1, screen.y + 1)) usable.y + usable.height else screen.y + screen.height - 56
            WindowPosition((screen.x + screen.width - size.width.value.toInt() - 18).dp, (bottom - size.height.value.toInt() - 14).dp)
        }
        Window(
            onCloseRequest = { leaveDesk(nav) },
            title = "Shiny · Luz",
            undecorated = true,
            resizable = false,
            alwaysOnTop = true,
            state = rememberWindowState(position = at, size = size),
            onPreviewKeyEvent = keys,
        ) { DeskKeys(services, nav) }
    }
}

/** Windows: back to the top of the windows kept on top, without taking the focus or moving. */
private fun raise(handle: Long) {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
    runCatching {
        val topmost = HWND(com.sun.jna.Pointer(-1L))
        val noSize = 0x0001
        val noMove = 0x0002
        val noActivate = 0x0010
        User32.INSTANCE.SetWindowPos(HWND(com.sun.jna.Pointer(handle)), topmost, 0, 0, 0, 0, noSize or noMove or noActivate)
    }.onFailure { it.printStackTrace() }
}

/** Windows: the pointer goes through the window to whatever is under it, and it takes no place on the taskbar. */
private fun letThrough(handle: Long) {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
    runCatching {
        val window = HWND(com.sun.jna.Pointer(handle))
        val layered = 0x00080000
        val through = 0x00000020
        val tool = 0x00000080
        val noActivate = 0x08000000
        val style = User32.INSTANCE.GetWindowLong(window, WinUser.GWL_EXSTYLE)
        User32.INSTANCE.SetWindowLong(window, WinUser.GWL_EXSTYLE, style or layered or through or tool or noActivate)
    }.onFailure { it.printStackTrace() }
}
