package com.silencelen.huginn.desktop.desk

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Structure.FieldOrder
import com.sun.jna.platform.win32.WinDef.POINT
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary

/** What is asked of `user32`. A window is a [Pointer] that nothing is ever read through. */
internal interface User32Asks : StdCallLibrary {
    @FieldOrder("cbSize", "dwTime")
    class LastInput : Structure() {
        @JvmField var cbSize: Int = 8
        @JvmField var dwTime: Int = 0
    }

    @FieldOrder("cbSize", "rcMonitor", "rcWork", "dwFlags")
    class Monitor : Structure() {
        @JvmField var cbSize: Int = 40
        @JvmField var rcMonitor: RECT = RECT()
        @JvmField var rcWork: RECT = RECT()
        @JvmField var dwFlags: Int = 0
    }

    fun GetForegroundWindow(): Pointer?
    fun GetShellWindow(): Pointer?
    fun GetDesktopWindow(): Pointer?
    fun IsWindow(w: Pointer): Boolean
    fun IsWindowVisible(w: Pointer): Boolean
    fun IsIconic(w: Pointer): Boolean
    fun IsZoomed(w: Pointer): Boolean
    fun GetWindowLongW(w: Pointer, index: Int): Int
    fun GetWindow(w: Pointer, which: Int): Pointer?
    fun GetWindowThreadProcessId(w: Pointer, process: IntByReference): Int
    fun GetWindowRect(w: Pointer, at: RECT): Boolean
    fun WindowFromPoint(at: POINT.ByValue): Pointer?
    fun MonitorFromRect(at: RECT, or: Int): Pointer?
    fun GetMonitorInfoW(monitor: Pointer, info: Monitor): Boolean
    fun GetLastInputInfo(info: LastInput): Boolean
}

internal interface Kernel32Asks : StdCallLibrary {
    fun GetTickCount(): Int
}

internal interface DwmAsks : StdCallLibrary {
    fun DwmGetWindowAttribute(w: Pointer, what: Int, at: RECT, size: Int): Int
    fun DwmGetWindowAttribute(w: Pointer, what: Int, at: IntByReference, size: Int): Int
}

internal interface Shell32Asks : StdCallLibrary {
    fun SHQueryUserNotificationState(state: IntByReference): Int
}

/** What Windows says of the windows there. Of one that has gone each call says that it could not. */
internal class WinWindows(
    private val user: User32Asks = Native.load("user32", User32Asks::class.java),
    private val kernel: Kernel32Asks = Native.load("kernel32", Kernel32Asks::class.java),
    private val shell: Shell32Asks = Native.load("shell32", Shell32Asks::class.java),
    private val dwm: DwmAsks = Native.load("dwmapi", DwmAsks::class.java),
    private val pid: Int = ProcessHandle.current().pid().toInt(),
) : WindowSystem {
    override fun front(): Long = Pointer.nativeValue(user.GetForegroundWindow())

    override fun window(id: Long): Seen? {
        val w = Pointer(id)
        if (!user.IsWindow(w)) return null
        val whose = process(w)
        val style = user.GetWindowLongW(w, GWL_STYLE)
        val shown = user.IsWindowVisible(w) && !user.IsIconic(w) && !cloaked(w)
        val captioned = style and WS_CAPTION == WS_CAPTION
        val kind = when {
            // What all windows are on. It is in front itself where there is no shell.
            id == Pointer.nativeValue(user.GetDesktopWindow()) -> Kind.DESKTOP
            // The desktop and the taskbar are the shell's, and so are its folders, which have a title bar.
            whose != 0 && whose == user.GetShellWindow()?.let { process(it) } && !captioned -> Kind.DESKTOP
            !shown || !captioned && style and WS_THICKFRAME == 0 -> Kind.OTHER
            user.GetWindowLongW(w, GWL_EXSTYLE) and WS_EX_TOOLWINDOW != 0 || user.GetWindow(w, GW_OWNER) != null -> Kind.OTHER
            else -> Kind.PROGRAM
        }
        return Seen(pane(w) ?: return null, kind, own = whose == pid, largest = captioned && user.IsZoomed(w))
    }

    private fun process(w: Pointer): Int = IntByReference().also { user.GetWindowThreadProcessId(w, it) }.value

    /** Somewhere it is not seen, though it is shown: on another virtual desktop, or put aside by its own program. */
    private fun cloaked(w: Pointer): Boolean = IntByReference().let { dwm.DwmGetWindowAttribute(w, DWMWA_CLOAKED, it, 4) == 0 && it.value != 0 }

    /** Without the border that can be gripped and not seen, which is part of its rectangle. Both are in pixels, whatever the scaling. */
    private fun pane(w: Pointer): Pane? {
        val at = RECT()
        if (dwm.DwmGetWindowAttribute(w, DWMWA_EXTENDED_FRAME_BOUNDS, at, at.size()) != 0 && !user.GetWindowRect(w, at)) return null
        return at.pane().takeIf { it.left < it.right && it.top < it.bottom }
    }

    override fun work(screen: Pane): Pane {
        val at = RECT().apply { left = screen.left; top = screen.top; right = screen.right; bottom = screen.bottom }
        val monitor = user.MonitorFromRect(at, MONITOR_DEFAULTTONEAREST) ?: return screen
        val info = User32Asks.Monitor()
        return if (user.GetMonitorInfoW(monitor, info)) info.rcWork.pane().meets(screen) ?: screen else screen
    }

    override fun ownAt(x: Int, y: Int): Boolean = user.WindowFromPoint(POINT.ByValue().also { it.x = x; it.y = y })?.let(::process) == pid

    /** Both count the milliseconds since the start, and begin again at 0 after 49 days. */
    override fun idle(): Long? = User32Asks.LastInput().let { if (user.GetLastInputInfo(it)) (kernel.GetTickCount() - it.dwTime).toLong() and 0xFFFFFFFFL else null }
        // The time of an input may be a moment ahead of the clock.
        ?.let { if (it > Int.MAX_VALUE) 0L else it }

    /** A film, a game, a talk, or a locked computer. Whether somebody has asked for no notifications Windows does not say here. */
    override fun busy(): Boolean = state().let { it != null && it != QUNS_ACCEPTS_NOTIFICATIONS }

    override fun empty(): Boolean = state() == QUNS_NOT_PRESENT

    private fun state(): Int? = IntByReference().let { if (shell.SHQueryUserNotificationState(it) == 0) it.value else null }

    private fun RECT.pane() = Pane(left, top, right, bottom)

    internal companion object {
        const val GWL_STYLE = -16
        const val GWL_EXSTYLE = -20
        const val WS_CAPTION = 0x00C00000
        const val WS_THICKFRAME = 0x00040000
        const val WS_EX_TOOLWINDOW = 0x00000080
        const val GW_OWNER = 4
        const val MONITOR_DEFAULTTONEAREST = 2
        const val DWMWA_EXTENDED_FRAME_BOUNDS = 9
        const val DWMWA_CLOAKED = 14
        const val QUNS_NOT_PRESENT = 1
        const val QUNS_ACCEPTS_NOTIFICATIONS = 5
    }
}
