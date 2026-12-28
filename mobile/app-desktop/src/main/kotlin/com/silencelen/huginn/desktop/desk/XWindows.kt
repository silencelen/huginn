package com.silencelen.huginn.desktop.desk

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Structure.FieldOrder
import com.sun.jna.ptr.IntByReference

/**
 * The calls of `libxcb`, the library under the one the JDK itself draws with.
 *
 * ⚠ NOT `libX11`. There a question about a window that has gone is an error for one handler of the whole process,
 * whose own way with it is to end that. Here an error is the answer to its question: no reply. A cookie is a
 * structure of one `unsigned int`, which is passed as that.
 */
internal interface Xcb : Library {
    @FieldOrder("data", "rem", "index")
    open class Screens : Structure() {
        @JvmField var data: Pointer? = null
        @JvmField var rem: Int = 0
        @JvmField var index: Int = 0
        class ByValue : Screens(), Structure.ByValue
    }

    fun xcb_connect(display: String?, screen: IntByReference?): Pointer?
    fun xcb_connection_has_error(c: Pointer): Int
    fun xcb_disconnect(c: Pointer)
    fun xcb_get_setup(c: Pointer): Pointer?
    fun xcb_setup_roots_iterator(setup: Pointer): Screens.ByValue

    fun xcb_intern_atom(c: Pointer, onlyIfExists: Byte, length: Short, name: String): Int
    fun xcb_intern_atom_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
    fun xcb_get_selection_owner(c: Pointer, selection: Int): Int
    fun xcb_get_selection_owner_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
    fun xcb_get_property(c: Pointer, delete: Byte, window: Int, property: Int, type: Int, offset: Int, length: Int): Int
    fun xcb_get_property_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
    fun xcb_get_geometry(c: Pointer, window: Int): Int
    fun xcb_get_geometry_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
    fun xcb_translate_coordinates(c: Pointer, from: Int, to: Int, x: Short, y: Short): Int
    fun xcb_translate_coordinates_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
    fun xcb_get_window_attributes(c: Pointer, window: Int): Int
    fun xcb_get_window_attributes_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
}

/** The counters of `libxcb-sync`: one of them is how long nobody has used anything. It is not on every computer. */
internal interface XcbSync : Library {
    fun xcb_sync_initialize(c: Pointer, major: Byte, minor: Byte): Int
    fun xcb_sync_initialize_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
    fun xcb_sync_list_system_counters(c: Pointer): Int
    fun xcb_sync_list_system_counters_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
    fun xcb_sync_query_counter(c: Pointer, counter: Int): Int
    fun xcb_sync_query_counter_reply(c: Pointer, cookie: Int, error: Pointer?): Pointer?
}

/**
 * What an X server and its window manager say of the windows there, over a connection of its own.
 *
 * @param pid huginn's own process
 */
internal class XWindows private constructor(
    private val x: Xcb, private val c: Pointer, private val root: Int, private val pid: Int, sync: () -> XcbSync,
) : WindowSystem {
    private val atoms = HashMap<String, Int>()

    private val sync: XcbSync? = runCatching(sync).getOrNull()
    private val idling: Int? = runCatching { counter("IDLETIME") }.getOrNull()

    /** The reply to a question, read by [take] and given back. Null: there is none, as after an error. */
    private fun <T> Pointer?.reads(take: (Pointer) -> T): T? = this?.let { p -> try { take(p) } finally { Native.free(Pointer.nativeValue(p)) } }

    private fun atom(name: String): Int = atoms.getOrPut(name) {
        x.xcb_intern_atom_reply(c, x.xcb_intern_atom(c, 0, name.length.toShort(), name), null).reads { it.getInt(8) } ?: 0
    }

    private fun ask(window: Int, property: String, most: Int = 32): Int = x.xcb_get_property(c, 0, window, atom(property), 0, 0, most)

    /** The numbers of a property. Empty: it has none, or is not one of numbers. */
    private fun numbers(cookie: Int): IntArray =
        x.xcb_get_property_reply(c, cookie, null).reads { r -> if (r.getByte(1).toInt() == 32) r.getIntArray(32, r.getInt(16)) else null } ?: IntArray(0)

    /** What a question about a window's geometry has to say of its size. */
    private fun wideAndTall(cookie: Int): Pair<Int, Int>? = x.xcb_get_geometry_reply(c, cookie, null).reads { it.count(16) to it.count(18) }

    override fun front(): Long? {
        // Not every window manager says which it is. That is not the same as none: it may be a film.
        return numbers(ask(root, "_NET_ACTIVE_WINDOW", 1)).firstOrNull()?.wide()
    }

    override fun window(id: Long): Seen? {
        val w = id.toInt()
        // All asked at once, which is one way there and back, and every answer is fetched, whatever the others say.
        val size = x.xcb_get_geometry(c, w)
        val spot = x.xcb_translate_coordinates(c, w, root, 0, 0)
        val shown = x.xcb_get_window_attributes(c, w)
        val frame = ask(w, "_NET_FRAME_EXTENTS", 4)
        val shadow = ask(w, "_GTK_FRAME_EXTENTS", 4)
        val kind = ask(w, "_NET_WM_WINDOW_TYPE")
        val state = ask(w, "_NET_WM_STATE")
        val owner = ask(w, "_NET_WM_PID", 1)
        val over = ask(w, "WM_TRANSIENT_FOR", 1)

        val (wide, tall) = wideAndTall(size) ?: (0 to 0)
        val (left, top) = x.xcb_translate_coordinates_reply(c, spot, null).reads { it.getShort(12).toInt() to it.getShort(14).toInt() } ?: (0 to 0)
        // Mapped, and all it is in is as well.
        val seen = x.xcb_get_window_attributes_reply(c, shown, null).reads { it.getByte(26).toInt() == 2 && it.getByte(27).toInt() == 0 }
        val border = numbers(frame)
        val cast = numbers(shadow)
        val kinds = numbers(kind)
        val states = numbers(state).toSet()
        val process = process(owner)
        val parent = numbers(over).firstOrNull() ?: 0
        if (seen == null || wide == 0 || tall == 0) return null

        val out = if (border.size == 4) border else IntArray(4)
        val into = if (cast.size == 4) cast else IntArray(4)
        val pane = Pane(left - out[0] + into[0], top - out[2] + into[2], left + wide + out[1] - into[1], top + tall + out[3] - into[3])
        val kindOf = when {
            atom("_NET_WM_WINDOW_TYPE_DESKTOP") in kinds -> Kind.DESKTOP
            !seen || atom("_NET_WM_STATE_HIDDEN") in states || kinds.any { it in others } || parent != 0 -> Kind.OTHER
            else -> Kind.PROGRAM
        }
        return Seen(
            pane, kindOf, own = process == pid, full = atom("_NET_WM_STATE_FULLSCREEN") in states,
            largest = atom("_NET_WM_STATE_MAXIMIZED_HORZ") in states && atom("_NET_WM_STATE_MAXIMIZED_VERT") in states,
        )
    }

    /** A window can say of itself that it is several of these, and one of them is enough. */
    private val others: Set<Int> by lazy {
        listOf("DOCK", "TOOLBAR", "MENU", "UTILITY", "SPLASH", "DIALOG", "DROPDOWN_MENU", "POPUP_MENU", "TOOLTIP", "NOTIFICATION", "COMBO", "DND")
            .mapTo(HashSet()) { atom("_NET_WM_WINDOW_TYPE_$it") }
    }

    /**
     * Some window managers say it for each screen. All others say it for all screens together, as if a bar on one of
     * them were on every one: that is only good for the one screen there is. Else, and where nobody says it, each bar is
     * asked itself.
     */
    override fun work(screen: Pane): Pane {
        val desktop = numbers(ask(root, "_NET_CURRENT_DESKTOP", 1)).firstOrNull() ?: 0
        val each = spaces("_GTK_WORKAREAS_D$desktop").mapNotNull { it.meets(screen) }.maxByOrNull { it.pixels }
        val (wide, tall) = wideAndTall(x.xcb_get_geometry(c, root)) ?: return screen
        val all = if (screen.covers(Pane(0, 0, wide, tall))) spaces("_NET_WORKAREA").firstOrNull()?.meets(screen) else null
        return (each ?: all ?: besideBars(screen, wide, tall)).takeIf { it.pixels * 2 > screen.pixels } ?: screen
    }

    /** The rectangles of a property that has them as left, top, width and height. */
    private fun spaces(property: String): List<Pane> = numbers(ask(root, property, 256)).toList().chunked(4).filter { it.size == 4 }.map { (x, y, w, h) -> Pane(x, y, x + w, y + h) }

    private var barsAt: Long? = null
    private var bars = emptyList<IntArray>()

    /** What is left of [screen] by the bars that keep a part of it. Which there are is asked every [BARS_MS] at most: that is a question to every window. */
    private fun besideBars(screen: Pane, wide: Int, tall: Int): Pane {
        val now = System.nanoTime() / 1_000_000
        if (barsAt.let { it == null || now - it >= BARS_MS }) {
            barsAt = now
            bars = numbers(ask(root, "_NET_CLIENT_LIST", 1024)).map { ask(it, "_NET_WM_STRUT_PARTIAL", 12) }.map(::numbers).filter { it.size == 12 }
        }
        return bars.fold(screen) { left, b ->
            // So much at the left, right, upper and lower edge of all screens together, and from where to where along each.
            fun meets(part: Pane) = part.meets(screen) != null
            Pane(
                if (b[0] > 0 && meets(Pane(0, b[4], b[0], b[5] + 1))) maxOf(left.left, b[0]) else left.left,
                if (b[2] > 0 && meets(Pane(b[8], 0, b[9] + 1, b[2]))) maxOf(left.top, b[2]) else left.top,
                if (b[1] > 0 && meets(Pane(wide - b[1], b[6], wide, b[7] + 1))) minOf(left.right, wide - b[1]) else left.right,
                if (b[3] > 0 && meets(Pane(b[10], tall - b[3], b[11] + 1, tall))) minOf(left.bottom, tall - b[3]) else left.bottom,
            )
        }
    }

    /** Down through the windows that are in each other there: a window manager has put a frame round the one that says whose it is. */
    override fun ownAt(x: Int, y: Int): Boolean {
        var at = root
        repeat(8) {
            at = this.x.xcb_translate_coordinates_reply(c, this.x.xcb_translate_coordinates(c, root, at, x.toShort(), y.toShort()), null).reads { it.getInt(8) } ?: return false
            if (at == 0) return false
            if (process(ask(at, "_NET_WM_PID", 1)) == pid) return true
        }
        return false
    }

    /** An X server alone draws each window over all that is behind it. Who puts them together there says so by owning this. */
    override fun seesThrough(): Boolean = (x.xcb_get_selection_owner_reply(c, x.xcb_get_selection_owner(c, atom("_NET_WM_CM_S0")), null).reads { it.getInt(8) } ?: 0) != 0

    private fun process(cookie: Int): Int? = numbers(cookie).firstOrNull()

    override fun idle(): Long? {
        val s = sync ?: return null
        val at = idling ?: return null
        return s.xcb_sync_query_counter_reply(c, s.xcb_sync_query_counter(c, at), null).reads { (it.getInt(8).toLong() shl 32) or it.getInt(12).wide() }
    }

    /** Looks through the counters for the one called [name]. */
    private fun counter(name: String): Int? {
        val s = sync ?: return null
        s.xcb_sync_initialize_reply(c, s.xcb_sync_initialize(c, 3, 1), null).reads { } ?: return null
        return s.xcb_sync_list_system_counters_reply(c, s.xcb_sync_list_system_counters(c), null).reads { r ->
            // Each: its number, its resolution in 8 bytes, the length of its name in 2, and that, padded to 4 bytes in all.
            var at = 32L
            for (i in 0 until r.getInt(8)) {
                val length = r.count(at + 12)
                if (String(r.getByteArray(at + 14, length), Charsets.ISO_8859_1) == name) return@reads r.getInt(at)
                at += (14 + length + 3) / 4 * 4
            }
            null
        }
    }

    override fun close() = x.xcb_disconnect(c)

    private fun Int.wide(): Long = toLong() and 0xFFFFFFFFL
    private fun Pointer.count(at: Long): Int = getShort(at).toInt() and 0xFFFF

    companion object {
        const val BARS_MS = 2_000L

        /** A connection to the display this app is on. Null: there is none to be had. */
        fun open(
            display: String? = null, pid: Int = ProcessHandle.current().pid().toInt(),
            sync: () -> XcbSync = { Native.load("libxcb-sync.so.1", XcbSync::class.java) },
        ): XWindows? {
            val x = Native.load("libxcb.so.1", Xcb::class.java)
            val at = IntByReference()
            // Never null: one that could not be made says so when asked, and is given back like any other.
            val c = x.xcb_connect(display, at) ?: return null
            val screens = x.xcb_get_setup(c)?.takeIf { x.xcb_connection_has_error(c) == 0 }?.let { x.xcb_setup_roots_iterator(it) }
            val root = screens?.takeIf { it.rem > 0 }?.data?.getInt(0)
            if (root == null) { x.xcb_disconnect(c); return null }
            return XWindows(x, c, root, pid, sync)
        }
    }
}
