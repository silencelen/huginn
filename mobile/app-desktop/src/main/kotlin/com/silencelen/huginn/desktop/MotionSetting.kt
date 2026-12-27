package com.silencelen.huginn.desktop

import com.silencelen.huginn.desktop.setup.ClaudePath
import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.awt.Toolkit

/**
 * Whether this computer has been asked to keep still: "Animation effects" off in the
 * settings of Windows, "Reduce animation" or the like on a Linux desktop. False where
 * nothing says so.
 *
 * Linux desktops tell every window by XSETTINGS, which the JDK keeps among its desktop
 * properties. Not for the UI thread: the first question on Windows unpacks a library.
 */
internal object MotionSetting {
    fun isOff(
        windows: Boolean = ClaudePath.isWindows(),
        windowsAnimates: () -> Boolean? = ::clientAreaAnimation,
        gtkAnimates: () -> Any? = { Toolkit.getDefaultToolkit().getDesktopProperty("gnome.Gtk/EnableAnimations") },
    ): Boolean = runCatching {
        if (windows) windowsAnimates() == false else (gtkAnimates() as? Number)?.toInt() == 0
    }.getOrDefault(false)

    private const val SPI_GETCLIENTAREAANIMATION = 0x1042

    /** The one call jna-platform has no binding for. */
    internal interface SystemParameters : StdCallLibrary {
        fun SystemParametersInfoW(action: Int, param: Int, value: IntByReference, change: Int): Boolean
    }

    /** Null: Windows would not say. */
    private fun clientAreaAnimation(): Boolean? {
        val on = IntByReference(1)
        val said = Native.load("user32", SystemParameters::class.java).SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION, 0, on, 0)
        return if (said) on.value != 0 else null
    }
}
