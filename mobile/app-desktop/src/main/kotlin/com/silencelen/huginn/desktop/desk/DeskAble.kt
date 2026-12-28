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

    /** What can be said to what it tells, beside the answers there are to that. */
    const val SHOW = "Show me"
    const val LATER = "Later"

    /** And to a paper on which nobody waits for anything. */
    const val READ = "Got it"

    /** What its bubbles there are called. */
    const val BUBBLES = "What can be done with it"

    /** How notifications reach this computer while it is the one that tells them, and what comes [otherwise]. */
    const val TELLS = "Huginn's buddy"
    fun telling(otherwise: String): String = "It comes up from behind the taskbar and tells you. Where it can't be seen, as in front of a film or a game, there is one ordinary notification for all of it ($otherwise)."

    /** The line under the switch. [still]: animations are off on this computer. */
    fun setting(on: Boolean, still: Boolean): String =
        if (!on) "It stays in Huginn's window."
        else "${if (still) "With animations off it only comes to tell you who waits." else "It sees where windows are, never what is in them."} If you share your screen from another app, others see it and what it says."

    /** And why it can never come out here. Null: it can. */
    fun whyNever(able: DeskAble): String? = when (able) {
        DeskAble.YES -> null
        DeskAble.WAYLAND -> "Not with Wayland, which tells no program where windows are."
        DeskAble.NO -> "This computer does not say where its windows are."
    }
}
