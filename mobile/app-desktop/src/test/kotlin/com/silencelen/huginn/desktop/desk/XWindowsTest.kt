package com.silencelen.huginn.desktop.desk

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import org.junit.Assume.assumeTrue
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What an X server says of the windows on it: a real one, with windows of the test's own. Where there is none to start, there is nothing to ask. */
class XWindowsTest {
    /** What it takes to be a program with windows. */
    internal interface Makes : Library {
        fun xcb_generate_id(c: Pointer): Int
        fun xcb_create_window(c: Pointer, depth: Byte, id: Int, parent: Int, x: Short, y: Short, width: Short, height: Short, border: Short, kind: Short, visual: Int, mask: Int, values: Pointer?): Int
        fun xcb_map_window(c: Pointer, window: Int): Int
        fun xcb_unmap_window(c: Pointer, window: Int): Int
        fun xcb_destroy_window(c: Pointer, window: Int): Int
        fun xcb_configure_window(c: Pointer, window: Int, mask: Short, values: Pointer): Int
        fun xcb_change_property(c: Pointer, mode: Byte, window: Int, property: Int, type: Int, format: Byte, length: Int, data: Pointer): Int
        fun xcb_set_selection_owner(c: Pointer, owner: Int, selection: Int, time: Int): Int
        fun xcb_flush(c: Pointer): Int
    }

    private val display = ":${4000 + ProcessHandle.current().pid() % 5000}"
    private var server: Process? = null
    private lateinit var x: Xcb
    private lateinit var makes: Makes
    private lateinit var c: Pointer
    private var root = 0
    private lateinit var windows: XWindows

    @BeforeTest
    fun start() {
        server = try {
            ProcessBuilder("Xvfb", display, "-screen", "0", "1000x800x24", "-nolisten", "tcp").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: IOException) { null }
        assumeTrue("there is no Xvfb here", server != null)
        x = Native.load("libxcb.so.1", Xcb::class.java)
        makes = Native.load("libxcb.so.1", Makes::class.java)
        val end = System.currentTimeMillis() + 20_000
        while (true) {
            c = x.xcb_connect(display, null)!!
            if (x.xcb_connection_has_error(c) == 0) break
            x.xcb_disconnect(c)
            check(System.currentTimeMillis() < end && server!!.isAlive) { "no X server on $display" }
            Thread.sleep(50)
        }
        root = x.xcb_setup_roots_iterator(x.xcb_get_setup(c)!!).data!!.getInt(0)
        windows = assertNotNull(XWindows.open(display, pid = 42))
    }

    @AfterTest
    fun stop() {
        server?.destroy()
        server?.waitFor(5, TimeUnit.SECONDS)
    }

    // ---- a program and its window manager

    private fun atom(name: String): Int = x.xcb_intern_atom_reply(c, x.xcb_intern_atom(c, 0, name.length.toShort(), name), null)!!.let { r -> r.getInt(8).also { Native.free(Pointer.nativeValue(r)) } }

    /** Everything asked for so far has been done when this returns: the server takes one after the other. */
    private fun done() { atom("done") }

    private fun make(x: Int, y: Int, wide: Int, tall: Int, parent: Int = root, shown: Boolean = true): Int {
        val id = makes.xcb_generate_id(c)
        makes.xcb_create_window(c, 0, id, parent, x.toShort(), y.toShort(), wide.toShort(), tall.toShort(), 0, 1, 0, 0, null)
        if (shown) makes.xcb_map_window(c, id)
        done()
        return id
    }

    private fun put(window: Int, property: String, type: String, vararg values: Int) {
        val data = Memory(4L * maxOf(values.size, 1)).apply { values.forEachIndexed { i, v -> setInt(4L * i, v) } }
        makes.xcb_change_property(c, 0, window, atom(property), atom(type), 32, values.size, data)
        done()
    }

    private fun says(window: Int, property: String, vararg atoms: String) = put(window, property, "ATOM", *atoms.map(::atom).toIntArray())

    private fun place(window: Int, x: Int, y: Int) {
        makes.xcb_configure_window(c, window, 3, Memory(8).apply { setInt(0, x); setInt(4, y) })
        done()
    }

    private fun close(window: Int) { makes.xcb_destroy_window(c, window); done() }

    private fun seen(window: Int) = windows.window(window.toLong())

    // ----

    @Test
    fun `a window is where it is seen, with the frame round it, and without a shadow of its own`() {
        val frame = make(99, 30, 302, 221)
        val inner = make(1, 20, 300, 200, parent = frame)
        assertEquals(Seen(Pane(100, 50, 400, 250)), seen(inner))
        put(inner, "_NET_FRAME_EXTENTS", "CARDINAL", 1, 1, 20, 1)
        assertEquals(Pane(99, 30, 401, 251), seen(inner)!!.pane)
        place(frame, 500, 300)
        assertEquals(Pane(500, 300, 802, 521), seen(inner)!!.pane)
        val own = make(200, 100, 400, 300)
        put(own, "_GTK_FRAME_EXTENTS", "CARDINAL", 10, 10, 8, 12)
        assertEquals(Pane(210, 108, 590, 388), seen(own)!!.pane)
    }

    @Test
    fun `a program's window is told from bars, menus, tooltips, questions and the desktop`() {
        val w = make(100, 100, 300, 200)
        assertEquals(Kind.PROGRAM, seen(w)!!.kind, "one that says nothing")
        says(w, "_NET_WM_WINDOW_TYPE", "_NET_WM_WINDOW_TYPE_NORMAL")
        assertEquals(Kind.PROGRAM, seen(w)!!.kind)
        for (kind in listOf("DOCK", "TOOLBAR", "MENU", "UTILITY", "SPLASH", "DIALOG", "DROPDOWN_MENU", "POPUP_MENU", "TOOLTIP", "NOTIFICATION", "COMBO", "DND")) {
            says(w, "_NET_WM_WINDOW_TYPE", "_NET_WM_WINDOW_TYPE_$kind", "_NET_WM_WINDOW_TYPE_NORMAL")
            assertEquals(Kind.OTHER, seen(w)!!.kind, kind)
        }
        says(w, "_NET_WM_WINDOW_TYPE", "_NET_WM_WINDOW_TYPE_DESKTOP")
        assertEquals(Kind.DESKTOP, seen(w)!!.kind)
        says(w, "_NET_WM_WINDOW_TYPE", "_NET_WM_WINDOW_TYPE_NORMAL")
        put(w, "WM_TRANSIENT_FOR", "WINDOW", make(0, 0, 50, 50))
        assertEquals(Kind.OTHER, seen(w)!!.kind, "a question of another window")
    }

    @Test
    fun `one that is not on the screen is none to sit on`() {
        val w = make(100, 100, 300, 200)
        says(w, "_NET_WM_STATE", "_NET_WM_STATE_HIDDEN")
        assertEquals(Kind.OTHER, seen(w)!!.kind, "made small")
        says(w, "_NET_WM_STATE")
        assertEquals(Kind.PROGRAM, seen(w)!!.kind)
        makes.xcb_unmap_window(c, w)
        done()
        assertEquals(Kind.OTHER, seen(w)!!.kind, "not shown")
        val frame = make(0, 0, 300, 200, shown = false)
        assertEquals(Kind.OTHER, seen(make(0, 0, 300, 200, parent = frame))!!.kind, "what it is in is not shown: it is on another desktop")
    }

    @Test
    fun `it says whether it fills the screen, is as large as it gets, and whose it is`() {
        val w = make(0, 0, 1000, 800)
        fun flags() = seen(w)!!.let { Triple(it.full, it.largest, it.own) }
        assertEquals(Triple(false, false, false), flags())
        says(w, "_NET_WM_STATE", "_NET_WM_STATE_MAXIMIZED_HORZ")
        assertEquals(Triple(false, false, false), flags(), "only as wide")
        says(w, "_NET_WM_STATE", "_NET_WM_STATE_MAXIMIZED_HORZ", "_NET_WM_STATE_MAXIMIZED_VERT")
        assertEquals(Triple(false, true, false), flags())
        says(w, "_NET_WM_STATE", "_NET_WM_STATE_FULLSCREEN")
        assertEquals(Triple(true, false, false), flags())
        put(w, "_NET_WM_PID", "CARDINAL", 41)
        assertFalse(seen(w)!!.own)
        put(w, "_NET_WM_PID", "CARDINAL", 42)
        assertTrue(seen(w)!!.own)
    }

    @Test
    fun `the window in use, and what the bars leave of the screen`() {
        val screen = Pane(0, 0, 1000, 800)
        assertNull(windows.front(), "nobody says which it is: that may be a film over the whole screen")
        assertEquals(screen, windows.work(screen))
        val w = make(100, 100, 300, 200)
        put(root, "_NET_ACTIVE_WINDOW", "WINDOW", w)
        assertEquals(w.toLong(), windows.front())
        put(root, "_NET_ACTIVE_WINDOW", "WINDOW", 0)
        assertEquals(0L, windows.front(), "there is none")
        // One rectangle for each virtual desktop, all of them alike.
        put(root, "_NET_WORKAREA", "CARDINAL", 0, 24, 1000, 740, 0, 24, 1000, 740)
        assertEquals(Pane(0, 24, 1000, 764), windows.work(screen))
        put(root, "_NET_WORKAREA", "CARDINAL", 0, 0, 10, 10)
        assertEquals(screen, windows.work(screen), "that cannot be right")
    }

    @Test
    fun `where nobody says what the bars leave of the one screen there is, each bar is asked`() {
        val screen = Pane(0, 0, 1000, 800)
        val bar = make(0, 760, 1000, 40)
        put(bar, "_NET_WM_STRUT_PARTIAL", "CARDINAL", 0, 0, 0, 40, 0, 0, 0, 0, 0, 0, 0, 999)
        put(root, "_NET_CLIENT_LIST", "WINDOW", bar)
        assertEquals(Pane(0, 0, 1000, 760), windows.work(screen))
        put(root, "_NET_WORKAREA", "CARDINAL", 0, 0, 1000, 770)
        assertEquals(Pane(0, 0, 1000, 770), windows.work(screen), "a window manager that says it has the last word")
    }

    @Test
    fun `of two screens each has the bars that are on it, whatever is said of both together`() {
        val (left, right) = Pane(0, 0, 500, 800) to Pane(500, 0, 1000, 600)
        put(root, "_NET_WORKAREA", "CARDINAL", 0, 0, 1000, 560)
        // At the foot of the right screen, which ends 200 pixels higher than the left one.
        val bar = make(500, 560, 500, 40)
        put(bar, "_NET_WM_STRUT_PARTIAL", "CARDINAL", 0, 0, 0, 240, 0, 0, 0, 0, 0, 0, 500, 999)
        put(root, "_NET_CLIENT_LIST", "WINDOW", make(0, 0, 50, 50), bar)
        assertEquals(left, windows.work(left))
        assertEquals(Pane(500, 0, 1000, 560), windows.work(right))
        // It moves to the upper edge of the left one, and another one stands at its side.
        put(bar, "_NET_WM_STRUT_PARTIAL", "CARDINAL", 0, 0, 30, 0, 0, 0, 0, 0, 0, 499, 0, 0)
        val side = make(0, 0, 40, 800)
        put(side, "_NET_WM_STRUT_PARTIAL", "CARDINAL", 40, 0, 0, 0, 0, 799, 0, 0, 0, 0, 0, 0)
        put(root, "_NET_CLIENT_LIST", "WINDOW", bar, side)
        Thread.sleep(XWindows.BARS_MS + 50)
        assertEquals(Pane(40, 30, 500, 800), windows.work(left))
        assertEquals(right, windows.work(right))
        // A window manager that knows it for each screen has the last word.
        put(root, "_NET_CURRENT_DESKTOP", "CARDINAL", 1)
        put(root, "_GTK_WORKAREAS_D1", "CARDINAL", 0, 0, 500, 770, 500, 0, 500, 580)
        assertEquals(Pane(0, 0, 500, 770), windows.work(left))
        assertEquals(Pane(500, 0, 1000, 580), windows.work(right))
    }

    @Test
    fun `whether huginn's window is what is seen somewhere`() {
        val frame = make(100, 100, 300, 200)
        val inner = make(5, 20, 290, 175, parent = frame)
        make(0, 0, 290, 175, parent = inner)
        assertFalse(windows.ownAt(200, 200))
        put(inner, "_NET_WM_PID", "CARDINAL", 42)
        assertTrue(windows.ownAt(200, 200))
        assertFalse(windows.ownAt(50, 50), "nothing is there")
        make(150, 150, 100, 100)
        assertFalse(windows.ownAt(200, 200), "another window is over it")
        assertTrue(windows.ownAt(300, 200))
    }

    @Test
    fun `a window that has gone, also between two questions, is no answer and no error`() {
        val w = make(100, 100, 300, 200)
        put(root, "_NET_ACTIVE_WINDOW", "WINDOW", 0)
        assertNotNull(seen(w))
        close(w)
        repeat(3) { assertNull(seen(w)) }
        assertNull(windows.window(0))
        assertNull(windows.window(0x7FFFFFF0))
        val ids = java.util.concurrent.LinkedBlockingQueue<Int>()
        // One program opens and closes windows as fast as it can, and this one asks for them all the while.
        val busy = thread { repeat(1_500) { val id = make(it % 500, it % 300, 200, 100); ids += id; makes.xcb_destroy_window(c, id) }; done(); ids += 0 }
        var there = 0
        var gone = 0
        while (true) {
            val id = ids.poll(20, TimeUnit.SECONDS) ?: error("it stopped")
            if (id == 0) break
            repeat(2) { if (seen(id) == null) gone++ else there++ }
        }
        busy.join()
        assertTrue(gone > 0, "$there were there still, $gone were not")
        assertEquals(0L, windows.front(), "and it goes on answering")
    }

    @Test
    fun `it says how long nobody has used anything`() {
        val first = assertNotNull(windows.idle())
        Thread.sleep(300)
        assertTrue(assertNotNull(windows.idle()) - first in 200..20_000, "$first, ${windows.idle()}")
        assertNull(assertNotNull(XWindows.open(display, sync = { throw UnsatisfiedLinkError("it is not on this computer") })).idle())
    }

    @Test
    fun `no display, or one that goes away, is no answer`() {
        assertNull(XWindows.open(":${display.drop(1).toInt() + 5000}"))
        val w = make(100, 100, 300, 200)
        put(root, "_NET_ACTIVE_WINDOW", "WINDOW", w)
        assertEquals(w.toLong(), windows.front())
        server!!.destroy()
        server!!.waitFor(5, TimeUnit.SECONDS)
        assertNull(seen(w))
        assertNull(windows.front())
        assertNull(windows.idle())
        assertFalse(windows.ownAt(200, 200))
        assertEquals(Pane(0, 0, 1000, 800), windows.work(Pane(0, 0, 1000, 800)))
        windows.close()
    }


    @Test
    fun `a window can be seen through while somebody puts all of them together`() {
        assertFalse(windows.seesThrough())
        val somebody = make(0, 0, 1, 1, shown = false)
        makes.xcb_set_selection_owner(c, somebody, atom("_NET_WM_CM_S0"), 0)
        done()
        assertTrue(windows.seesThrough())
        close(somebody)
        assertFalse(windows.seesThrough())
    }
}
