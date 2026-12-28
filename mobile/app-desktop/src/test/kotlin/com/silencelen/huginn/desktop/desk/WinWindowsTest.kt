package com.silencelen.huginn.desktop.desk

import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef.POINT
import com.sun.jna.platform.win32.WinDef.RECT
import com.sun.jna.ptr.IntByReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is made of the answers of Windows, over a stand-in for it. */
class WinWindowsTest {
    /** One window as Windows knows it. The first four numbers are its rectangle with the border nobody sees. */
    private class W(
        val at: List<Int> = listOf(93, 100, 1107, 807), val framed: List<Int>? = listOf(100, 100, 1100, 800), var style: Int = CAPTION or SIZES, var ex: Int = 0,
        var shown: Boolean = true, var small: Boolean = false, var large: Boolean = false, var cloaked: Int = 0, var owner: Long = 0, var process: Int = 500,
    )

    private class Stand(val windows: MutableMap<Long, W> = mutableMapOf()) : User32Asks, Kernel32Asks, Shell32Asks, DwmAsks {
        var front: Long = 1
        var under: Long = 0
        var tick = 100_000
        var used = 99_000
        var state = 5
        var fails = 0

        private fun of(w: Pointer) = windows[Pointer.nativeValue(w)]
        private fun RECT.put(at: List<Int>) = true.also { left = at[0]; top = at[1]; right = at[2]; bottom = at[3] }

        override fun GetForegroundWindow() = front.takeIf { it != 0L }?.let(::Pointer)
        override fun GetShellWindow() = Pointer(SHELL)
        override fun GetDesktopWindow() = Pointer(DESK)
        override fun IsWindow(w: Pointer) = of(w) != null
        override fun IsWindowVisible(w: Pointer) = of(w)?.shown == true
        override fun IsIconic(w: Pointer) = of(w)?.small == true
        override fun IsZoomed(w: Pointer) = of(w)?.large == true
        override fun GetWindowLongW(w: Pointer, index: Int) = of(w)?.let { if (index == -16) it.style else it.ex } ?: 0
        override fun GetWindow(w: Pointer, which: Int) = of(w)?.owner?.takeIf { which == 4 && it != 0L }?.let(::Pointer)
        override fun GetWindowThreadProcessId(w: Pointer, process: IntByReference): Int { process.value = if (Pointer.nativeValue(w) == SHELL) 77 else of(w)?.process ?: 0; return 1 }
        override fun GetWindowRect(w: Pointer, at: RECT) = of(w)?.let { at.put(it.at) } ?: false
        override fun WindowFromPoint(at: POINT.ByValue) = under.takeIf { it != 0L && at.x == 40 && at.y == 50 }?.let(::Pointer)
        override fun MonitorFromRect(at: RECT, or: Int) = Pointer(if (at.left >= 1920) 2 else 1)
        override fun GetMonitorInfoW(monitor: Pointer, info: User32Asks.Monitor): Boolean {
            check(info.cbSize == 40 && info.size() == 40)
            return if (Pointer.nativeValue(monitor) == 1L) info.rcWork.put(listOf(0, 0, 1920, 1032)) else info.rcWork.put(listOf(1920, 0, 3840, 1080))
        }
        override fun GetLastInputInfo(info: User32Asks.LastInput): Boolean { check(info.cbSize == 8 && info.size() == 8); info.dwTime = used; return true }
        override fun GetTickCount() = tick
        override fun DwmGetWindowAttribute(w: Pointer, what: Int, at: RECT, size: Int): Int { check(what == 9 && size == 16); return of(w)?.framed?.let { at.put(it); 0 } ?: -1 }
        override fun DwmGetWindowAttribute(w: Pointer, what: Int, at: IntByReference, size: Int): Int { check(what == 14 && size == 4); return of(w)?.let { at.value = it.cloaked; 0 } ?: -1 }
        override fun SHQueryUserNotificationState(state: IntByReference): Int { state.value = this.state; return fails }
    }

    private fun windows(stand: Stand) = WinWindows(stand, stand, stand, stand, pid = 42)
    private fun kind(w: W) = windows(Stand(mutableMapOf(1L to w))).window(1)?.kind

    @Test
    fun `a program's window is where it can be seen, without the border that cannot`() {
        assertEquals(Seen(Pane(100, 100, 1100, 800)), windows(Stand(mutableMapOf(1L to W()))).window(1))
        assertEquals(Pane(93, 100, 1107, 807), windows(Stand(mutableMapOf(1L to W(framed = null)))).window(1)!!.pane, "where only the older call answers")
        assertNull(windows(Stand()).window(1), "closed meanwhile")
        assertNull(windows(Stand(mutableMapOf(1L to W(at = listOf(0, 0, 0, 0), framed = null)))).window(1), "it is nowhere")
    }

    @Test
    fun `it is told from bars, menus, tooltips, questions, and what is not on the screen`() {
        assertEquals(Kind.PROGRAM, kind(W()))
        assertEquals(Kind.PROGRAM, kind(W(style = SIZES)), "one that draws its own title bar")
        assertEquals(Kind.PROGRAM, kind(W(style = CAPTION)), "of one size")
        assertEquals(Kind.OTHER, kind(W(style = 0)), "a menu, a tooltip")
        assertEquals(Kind.OTHER, kind(W(ex = 0x80)), "a tool of a program")
        assertEquals(Kind.OTHER, kind(W(owner = 7)), "a question of another window")
        assertEquals(Kind.OTHER, kind(W(small = true)))
        assertEquals(Kind.OTHER, kind(W(shown = false)))
        assertEquals(Kind.OTHER, kind(W(cloaked = 2)), "on another virtual desktop")
        assertEquals(Kind.OTHER, kind(W(style = 0x00800000)), "a border is not a title bar")
    }

    @Test
    fun `the desktop and the taskbar are the shell's, and a folder's window is a program's`() {
        assertEquals(Kind.DESKTOP, kind(W(process = 77, style = 0)))
        assertEquals(Kind.PROGRAM, kind(W(process = 77)))
    }

    @Test
    fun `without a shell the desktop is what all windows are on`() {
        assertEquals(Kind.DESKTOP, windows(Stand(mutableMapOf(DESK to W(at = listOf(0, 0, 1920, 1080), framed = null, style = 0, process = 3)))).window(DESK)!!.kind)
    }

    @Test
    fun `it says whose it is, and whether it is as large as it gets`() {
        assertTrue(windows(Stand(mutableMapOf(1L to W(process = 42)))).window(1)!!.own)
        assertTrue(windows(Stand(mutableMapOf(1L to W(large = true)))).window(1)!!.largest)
        assertFalse(windows(Stand(mutableMapOf(1L to W(large = true, style = 0)))).window(1)!!.largest, "without its title bar it shows a film")
    }

    @Test
    fun `the window in use, and none`() {
        assertEquals(1L, windows(Stand()).front())
        assertEquals(0L, windows(Stand().apply { front = 0 }).front())
    }

    @Test
    fun `what the taskbar leaves of each screen`() {
        val w = windows(Stand())
        assertEquals(Pane(0, 0, 1920, 1032), w.work(Pane(0, 0, 1920, 1080)))
        assertEquals(Pane(1920, 0, 3840, 1080), w.work(Pane(1920, 0, 3840, 1080)))
    }

    @Test
    fun `whether huginn's window is what is seen somewhere`() {
        val s = Stand(mutableMapOf(5L to W(process = 42), 6L to W()))
        assertFalse(windows(s).ownAt(40, 50), "nothing is there")
        assertTrue(windows(s.apply { under = 5 }).ownAt(40, 50))
        assertFalse(windows(s).ownAt(41, 50))
        assertFalse(windows(s.apply { under = 6 }).ownAt(40, 50))
    }

    @Test
    fun `how long nobody has used anything, also after 49 days, and never less than nothing`() {
        val s = Stand()
        assertEquals(1_000, windows(s).idle())
        assertEquals(1_500, windows(s.apply { used = -500; tick = 1_000 }).idle())
        assertEquals(0, windows(s.apply { used = 1_010; tick = 1_000 }).idle())
    }

    @Test
    fun `anything but the one state in which Windows shows notifications is no time for it`() {
        val s = Stand()
        assertFalse(windows(s).busy())
        for (state in listOf(1, 2, 3, 4, 6, 7)) assertTrue(windows(s.apply { this.state = state }).busy(), "$state")
        assertEquals(listOf(1), (1..7).filter { windows(s.apply { state = it }).empty() }, "with its screen saver on")
        assertFalse(windows(s.apply { state = 1; fails = -1 }).let { it.busy() || it.empty() }, "it would not say")
    }

    private companion object {
        const val CAPTION = 0x00C00000
        const val SIZES = 0x00040000
        const val SHELL = 900L
        const val DESK = 901L
    }
}
