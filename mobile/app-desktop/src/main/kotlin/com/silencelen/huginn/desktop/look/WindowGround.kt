package com.silencelen.huginn.desktop.look

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Color
import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener

/**
 * What is seen of [window] before and beside what is drawn in it: its ground, on the way up and while it is made larger, and on Windows the title
 * bar, which is light for every window that does not say that it is dark.
 *
 * The first thing in the window: it is set before the window is shown.
 */
@Composable
fun WindowGround(window: Window) {
    val dark by AppLook.dark.collectAsState()
    remember(window, dark) { Color(AppLook.look.scheme.background.toArgb()).also { runCatching { window.background = it } } }
    DisposableEffect(window, dark) {
        // Not before there is a window of the system's own behind it.
        val once = HierarchyListener { e -> if (e.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L && window.isDisplayable) TitleBar.here?.dress(window, dark) }
        window.addHierarchyListener(once)
        if (window.isDisplayable) TitleBar.here?.dress(window, dark)
        onDispose { window.removeHierarchyListener(once) }
    }
}

internal interface DwmSets : StdCallLibrary {
    fun DwmSetWindowAttribute(w: Pointer, what: Int, value: IntByReference, size: Int): Int
}

internal interface User32Sets : StdCallLibrary {
    fun SetWindowPos(w: Pointer, after: Pointer?, x: Int, y: Int, wide: Int, tall: Int, how: Int): Boolean
}

/** A title bar as dark as what is under it. Windows leaves it alone in high contrast, and where people have given their title bars a colour. */
internal class TitleBar(private val dwm: DwmSets, private val user: User32Sets) {
    fun dress(window: Window, dark: Boolean) { runCatching { Native.getWindowPointer(window) }.getOrNull()?.let { dress(it, dark) } }

    fun dress(w: Pointer, dark: Boolean) {
        runCatching {
            val on = IntByReference(if (dark) 1 else 0)
            // 20 since 20H1; before that it was 19, and what a Windows does not know it refuses.
            if (dwm.DwmSetWindowAttribute(w, DARK, on, 4) != 0 && dwm.DwmSetWindowAttribute(w, DARK_WAS, on, 4) != 0) return
            // Windows 10 draws the bar anew only when the frame may have changed.
            user.SetWindowPos(w, null, 0, 0, 0, 0, FRAME_ONLY)
        }
    }

    companion object {
        const val DARK = 20
        const val DARK_WAS = 19

        /** The frame has changed; where it is, how large, how high and who has the keyboard have not. */
        const val FRAME_ONLY = 0x0020 or 0x0001 or 0x0002 or 0x0004 or 0x0010

        val here: TitleBar? by lazy {
            if (!System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)) null
            else runCatching { TitleBar(Native.load("dwmapi", DwmSets::class.java), Native.load("user32", User32Sets::class.java)) }.getOrNull()
        }
    }
}
