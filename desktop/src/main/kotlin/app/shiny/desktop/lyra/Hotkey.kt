package app.shiny.desktop.lyra

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import kotlin.concurrent.thread

/*
 * The keys that call Lyra, anywhere in Windows, even with a game in front: held together, she listens; let go, she
 * stops. A low-level keyboard hook (the same kind push-to-talk uses) watches the keys go down and up; it never reads
 * anything else that's typed. Once both are down, the key that completed the pair, and the pair's repeats and
 * release, aren't passed on, so the game sees as little of them as can be helped (the first key's press has already
 * reached it). Windows only; elsewhere nothing is hooked.
 */
/**
 * What to do with each press and release of the keys that call Lyra, worked out apart from Windows (so it can be
 * checked): whether the key goes on to the window in front, and whether Lyra starts or stops listening.
 */
class KeyPair(private val keys: () -> Set<Int>) {
    enum class Says { Nothing, Start, Stop }
    class Decision(val passOn: Boolean, val says: Says)

    private val held = HashSet<Int>()
    private var active = false
    /** Keys whose release is kept back, because their press was. */
    private val kept = HashSet<Int>()

    fun key(code: Int, down: Boolean): Decision {
        val pair = keys()
        if (code !in pair) return Decision(true, Says.Nothing)
        if (down) {
            val fresh = held.add(code)
            if (!active && held.containsAll(pair)) {
                active = true
                kept += code
                return Decision(false, Says.Start)
            }
            // A held key's repeats, while Lyra listens, are kept from the window in front.
            if (active && (!fresh || code in kept)) return Decision(false, Says.Nothing)
            return Decision(true, Says.Nothing)
        }
        held.remove(code)
        val wasKept = kept.remove(code)
        val says = if (active) Says.Stop.also { active = false } else Says.Nothing
        return Decision(!wasKept, says)
    }
}

class Hotkey(
    /** The keys, as Windows' virtual-key codes: Tab (0x09) and Q (0x51) by default. */
    keys: () -> Set<Int>,
    private val onDown: () -> Unit,
    private val onUp: () -> Unit,
) : AutoCloseable {
    private val pair = KeyPair(keys)
    private val work = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "lyra-keys-work").apply { isDaemon = true } }
    @Volatile private var threadId = 0

    // Recording a new pair of keys (Settings' "Cambiar"): every key held at once is noted, and when they're all let go
    // the largest set held together is the new combination. Meanwhile no key reaches any window.
    @Volatile private var recording: ((Set<Int>) -> Unit)? = null
    private val recordHeld = HashSet<Int>()
    private val recordMost = HashSet<Int>()

    /** Waits for the listener to hold the keys they want (1 to 3) and let go, and gives them to [done]; Esc alone cancels. */
    fun record(done: (Set<Int>) -> Unit) {
        recordHeld.clear()
        recordMost.clear()
        recording = done
    }

    fun stopRecording() { recording = null }

    private fun recordKey(code: Int, down: Boolean) {
        val done = recording ?: return
        if (down) {
            recordHeld += code
            if (recordHeld.size > recordMost.size && recordHeld.size <= 3) { recordMost.clear(); recordMost += recordHeld }
        } else {
            recordHeld -= code
            if (recordHeld.isEmpty() && recordMost.isNotEmpty()) {
                val chosen = recordMost.toSet()
                recording = null
                // Esc alone is "never mind".
                if (chosen != setOf(0x1B)) work.execute { runCatching { done(chosen) } }
            }
        }
    }
    private var hook: WinUser.HHOOK? = null
    // Kept in a field: a callback the garbage collector frees would crash the hook.
    private val callback = WinUser.LowLevelKeyboardProc { code, wParam, info -> handle(code, wParam, info) }

    /** Whether the hook is in place. */
    @Volatile var listening = false
        private set

    fun start() {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows") || listening) return
        thread(name = "lyra-keys", isDaemon = true) {
            threadId = Kernel32.INSTANCE.GetCurrentThreadId()
            hook = User32.INSTANCE.SetWindowsHookEx(WinUser.WH_KEYBOARD_LL, callback, Kernel32.INSTANCE.GetModuleHandle(null), 0)
            listening = hook != null
            // The hook is called on this thread's message loop.
            val msg = WinUser.MSG()
            while (User32.INSTANCE.GetMessage(msg, null, 0, 0) > 0) {
                User32.INSTANCE.TranslateMessage(msg)
                User32.INSTANCE.DispatchMessage(msg)
            }
            hook?.let { User32.INSTANCE.UnhookWindowsHookEx(it) }
            listening = false
        }
    }

    private fun handle(code: Int, wParam: WinDef.WPARAM, info: WinUser.KBDLLHOOKSTRUCT): WinDef.LRESULT {
        if (code >= 0) {
            val w = wParam.toInt()
            val down = w == WinUser.WM_KEYDOWN || w == WinUser.WM_SYSKEYDOWN
            val up = w == WinUser.WM_KEYUP || w == WinUser.WM_SYSKEYUP
            if ((down || up) && recording != null) {
                recordKey(info.vkCode, down)
                return WinDef.LRESULT(1)
            }
            if (down || up) {
                val d = pair.key(info.vkCode, down)
                // Windows gives a hook a fraction of a second and quietly removes one that takes longer: the work
                // (opening the microphone, the music stepping back) is handed to a thread of its own, never done here.
                when (d.says) {
                    KeyPair.Says.Start -> work.execute { runCatching { onDown() }.onFailure { LyraLog.failed("keys down", it) } }
                    KeyPair.Says.Stop -> work.execute { runCatching { onUp() }.onFailure { LyraLog.failed("keys up", it) } }
                    KeyPair.Says.Nothing -> Unit
                }
                if (!d.passOn) return WinDef.LRESULT(1)
            }
        }
        return User32.INSTANCE.CallNextHookEx(hook, code, wParam, WinDef.LPARAM(com.sun.jna.Pointer.nativeValue(info.pointer)))
    }

    override fun close() {
        if (threadId != 0) User32.INSTANCE.PostThreadMessage(threadId, WinUser.WM_QUIT, null, null)
    }

    companion object {
        const val Tab = 0x09
        const val Q = 0x51
    }
}

/** Windows' key codes as a person names the keys, in Spanish. */
object KeyNames {
    fun of(code: Int): String = when (code) {
        0x09 -> "Tab"; 0x0D -> "Enter"; 0x14 -> "Bloq Mayús"; 0x1B -> "Esc"; 0x20 -> "Espacio"; 0x08 -> "Retroceso"
        0x10, 0xA0 -> "Shift izq."; 0xA1 -> "Shift der."
        0x11, 0xA2 -> "Ctrl izq."; 0xA3 -> "Ctrl der."
        0x12, 0xA4 -> "Alt izq."; 0xA5 -> "Alt Gr"
        0x5B -> "Windows"; 0x5D -> "Menú"
        0x21 -> "Re Pág"; 0x22 -> "Av Pág"; 0x23 -> "Fin"; 0x24 -> "Inicio"; 0x2D -> "Insert"; 0x2E -> "Supr"
        0x25 -> "←"; 0x26 -> "↑"; 0x27 -> "→"; 0x28 -> "↓"
        in 0x30..0x39 -> (code - 0x30).toString()
        in 0x41..0x5A -> code.toChar().toString()
        in 0x60..0x69 -> "Num ${code - 0x60}"
        in 0x70..0x87 -> "F${code - 0x6F}"
        0xC0 -> "Ñ"; 0xBA -> "´"; 0xBB -> "+"; 0xBC -> ","; 0xBD -> "-"; 0xBE -> "."; 0xDC -> "º"; 0xDB -> "'"; 0xDD -> "¡"; 0xDE -> "{"; 0xBF -> "}"
        else -> "Tecla $code"
    }

    /** "Ctrl izq. + F": the modifiers first, as people say them. */
    fun of(codes: Collection<Int>): String {
        val order = listOf(0xA2, 0xA3, 0x11, 0xA0, 0xA1, 0x10, 0xA4, 0xA5, 0x12, 0x5B)
        return codes.sortedBy { order.indexOf(it).let { i -> if (i < 0) 100 + it else i } }.joinToString(" + ") { of(it) }
    }
}
