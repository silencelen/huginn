package com.silencelen.huginn.desktop.desk

/** Whether the desktop of this computer is one the buddy can go out onto. */
enum class DeskAble {
    YES,
    /** No program is told there where the windows of others are. */
    WAYLAND,
    NO;

    companion object {
        /** What this computer's is. A `var` only so a test can say so. */
        internal var here: DeskAble = of(System.getProperty("os.name").orEmpty(), System.getenv())

        fun of(os: String, env: Map<String, String>): DeskAble = when {
            os.startsWith("Windows") -> YES
            !os.startsWith("Linux") -> NO
            // Also where an X server for older programs runs beside it: that one knows only of those.
            !env["WAYLAND_DISPLAY"].isNullOrBlank() || env["XDG_SESSION_TYPE"].equals("wayland", ignoreCase = true) -> WAYLAND
            env["DISPLAY"].isNullOrBlank() -> NO
            else -> YES
        }
    }
}

/** What the settings and the menus say of its outings on the desktop. */
internal object DeskWords {
    const val OPEN = "Open Huginn"
    const val HOME = "Send it home"
    const val KEEP = "Keep it off the desktop"
    const val LET = "Let it out on the desktop"

    /** The line under the switch. */
    fun setting(able: DeskAble, on: Boolean): String = when {
        able == DeskAble.WAYLAND -> "Wayland tells no program where the windows are, so it stays in Huginn's window."
        able == DeskAble.NO -> "This computer does not say where its windows are, so it stays in Huginn's window."
        on -> "While you work in another program it comes out when something waits for you, and for a stroll now and then. It sees where windows are, never what is in them. In a screen you share from another app, others see it too."
        else -> "It stays in Huginn's window."
    }
}
