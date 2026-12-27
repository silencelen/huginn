package com.silencelen.huginn.desktop.desk

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary
import java.awt.Window

/** The one thing the buddy has `user32` do. All else it only asks ([User32Asks]). */
internal interface User32Puts : StdCallLibrary {
    fun SetWindowPos(w: Pointer, after: Pointer, x: Int, y: Int, wide: Int, tall: Int, how: Int): Boolean
}

/**
 * Keeps this window over all others. For the UI thread, before the window is shown.
 *
 * ⚠ On Windows NOT by [Window.setAlwaysOnTop]: that way the window is also made the one in use, where Windows lets it, and
 * whoever is typing in another program types into nothing as the buddy comes.
 */
internal fun Window.stayOnTop() {
    if (!DeskBuddy.WINDOWS) { isAlwaysOnTop = true; return }
    addNotify()
    putOnTop(Native.getWindowPointer(this))
}

internal fun putOnTop(w: Pointer, user: User32Puts = Native.load("user32", User32Puts::class.java)) {
    user.SetWindowPos(w, Pointer.createConstant(HWND_TOPMOST), 0, 0, 0, 0, SWP_NOSIZE or SWP_NOMOVE or SWP_NOACTIVATE or SWP_NOOWNERZORDER)
}

private const val HWND_TOPMOST = -1L
private const val SWP_NOSIZE = 0x0001
private const val SWP_NOMOVE = 0x0002
private const val SWP_NOACTIVATE = 0x0010
private const val SWP_NOOWNERZORDER = 0x0200
