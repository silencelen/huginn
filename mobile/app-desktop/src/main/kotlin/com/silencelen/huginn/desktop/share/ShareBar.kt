package com.silencelen.huginn.desktop.share

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.ui.SharingBanner
import com.silencelen.huginn.desktop.look.DesktopTheme
import com.silencelen.huginn.desktop.look.WindowGround
import javax.swing.WindowConstants

/**
 * The share bar and the app's own tray, as values: what they show is decided
 * here, from [DesktopShares.captures] alone, so it is tested with no window.
 *
 * The bar is up from the moment a capture is armed on this computer until it
 * ends, whatever the main window does (hidden to the tray, minimized, covered):
 * nothing but the captures decides it.
 */
object ShareBarModel {
    /** The bar's size, in the window system's units (dp on the desktop). */
    const val WIDTH: Int = 440

    /**
     * A row's REAL height: the compact banner is its 32 dp Stop plus 1 dp above
     * and below (was a 48 dp Stop and 2 dp: 52). A window sized for less cuts
     * the rows under the first, and with a few captures the last row's Stop.
     */
    const val ROW_HEIGHT: Int = 34

    /** The Stop's height: at least 28 dp, a comfortable click on a pointer-driven desktop. */
    const val STOP_HEIGHT: Int = com.silencelen.huginn.ui.COMPACT_STOP_DP

    /** The bar's own padding above and below its rows ([ShareBarRows]). */
    const val PAD: Int = 2

    data class Row(val id: String, val line: String)

    /** A tray menu item: the person's Stop for one share. */
    data class TrayStop(val id: String, val label: String)

    fun visible(captured: List<Captured>): Boolean = captured.isNotEmpty()

    /** One row per share this computer captures, each with its Stop. */
    fun rows(captured: List<Captured>): List<Row> = captured.map { c ->
        val session = Shares.words(c.session)
        Row(c.id, if (c.missing) "The screen you picked to share with $session is not available" else "Sharing your screen with $session")
    }

    /** The window for [rows] rows: each row's real height, and the padding. */
    fun size(rows: Int): Pair<Int, Int> = WIDTH to rows.coerceAtLeast(1) * ROW_HEIGHT + 2 * PAD

    /**
     * The top centre of the first pinned screen that is there; when none is
     * (the picked screen went), of the first screen there is, so the Stop stays
     * in view. Where the bar goes only: capture never falls back.
     */
    fun place(captured: List<Captured>, present: List<ScreenBox>, width: Int = WIDTH): Pair<Int, Int> {
        val anchor = captured.firstNotNullOfOrNull { c -> c.pin?.bounds?.takeIf { !c.missing && it in present } }
            ?: present.firstOrNull()
            ?: return 0 to 0
        return anchor.x + (anchor.width - width) / 2 to anchor.y
    }

    /** The app's own tray: while this computer captures, its tooltip begins with it. */
    fun trayTooltip(captured: List<Captured>, base: String): String {
        if (captured.isEmpty()) return base
        val sessions = captured.map { Shares.words(it.session) }.distinct().joinToString(", ")
        return "Sharing your screen with $sessions · $base"
    }

    /** One "Stop sharing with <session>" per captured share, for the top of the tray's menu. */
    fun trayStops(captured: List<Captured>): List<TrayStop> =
        captured.map { TrayStop(it.id, "Stop sharing with ${Shares.words(it.session)}") }
}

/**
 * The share bar: its own window, always on top, undecorated, not resizable,
 * never focused, at the top centre of the pinned screen, with one row per share
 * this computer captures ("Sharing your screen with <session> · Stop"). Its
 * Stop is the person's Stop, the same call as the banner's. It has no other
 * close. Drawn in the app's own theme (each row is the banner itself), and it
 * may appear in the frames it guards.
 *
 * ⚠ Always on top and never focused are set in code here; whether a window
 * manager honours them is a device check (Windows, X11).
 */
@Composable
fun ShareBarWindow(shares: DesktopShares) {
    val captured by shares.captures.collectAsState()
    if (!ShareBarModel.visible(captured)) return
    // Where it opens; from then on the window's own content keeps it placed.
    val first = remember { barBounds(shares, captured) }
    Window(
        visible = true,
        create = {
            ComposeWindow().apply {
                // Before the window is displayable: no taskbar entry, no title bar.
                type = java.awt.Window.Type.UTILITY
                isUndecorated = true
                isResizable = false
                isAlwaysOnTop = true
                // Never takes focus: a click on Stop works, and typing stays where it was.
                focusableWindowState = false
                isFocusable = false
                isAutoRequestFocus = false
                defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
                title = "Huginn"
                setBounds(first[0], first[1], first[2], first[3])
            }
        },
        dispose = { it.dispose() },
    ) {
        // Read here, not captured from outside: this window's content is set once,
        // so it follows the captures itself (rows, the pinned screen, its size).
        val now by shares.captures.collectAsState()
        val rows = ShareBarModel.rows(now)
        val b = remember(now) { barBounds(shares, now) }
        LaunchedEffect(b) {
            if (window.x != b[0] || window.y != b[1] || window.width != b[2] || window.height != b[3]) {
                window.setBounds(b[0], b[1], b[2], b[3])
            }
            if (!window.isAlwaysOnTop) window.isAlwaysOnTop = true
        }
        WindowGround(window)
        // Sized for the letters as they are: the text size is the main window's.
        DesktopTheme(textScale = 1f) {
            ShareBarRows(rows, onStop = { shares.stop(it) }, modifier = Modifier.fillMaxSize())
        }
    }
}

/**
 * The bar's rows, each the app's banner with its Stop, inside the bar's own
 * padding: what [ShareBarModel.size] sizes the window for.
 */
@Composable
fun ShareBarRows(rows: List<ShareBarModel.Row>, onStop: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(vertical = ShareBarModel.PAD.dp)) {
        for (r in rows) SharingBanner(r.line, onStop = { onStop(r.id) }, compact = true)
    }
}

/** x, y, width, height of the bar for [captured]. */
private fun barBounds(shares: DesktopShares, captured: List<Captured>): List<Int> {
    val (w, h) = ShareBarModel.size(captured.size)
    val (x, y) = ShareBarModel.place(captured, shares.presentScreens(), w)
    return listOf(x, y, w, h)
}
