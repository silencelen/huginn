package com.silencelen.huginn.desktop.desk

/** What kind of window it is. */
enum class Kind {
    /** One as programs have them. */
    PROGRAM,
    /** A bar, a menu, a tooltip, a question that another window asks, or nothing that is on the screen now. */
    OTHER,
    /** The desktop itself, which is as large as the screen and yet nothing that is watched. */
    DESKTOP,
}

/**
 * What is known of a window. Where it is and what kind of window: never its title, its program's name or what is in it.
 *
 * @param pane what can be seen of it, without a border or a shadow that nobody sees
 * @param own it is huginn's
 * @param full it says itself that it fills its screen, taskbar and all
 * @param largest it has been made as large as it gets, and has its title bar still
 */
data class Seen(val pane: Pane, val kind: Kind = Kind.PROGRAM, val own: Boolean = false, val full: Boolean = false, val largest: Boolean = false)

/**
 * The questions an operating system is asked while the buddy is out on its desktop. They are in pixels, and each may be
 * about a window that has just gone: then there is no answer, and nothing fails. Not for the UI thread.
 */
interface WindowSystem : AutoCloseable {
    /** The window in use. 0: none. Null: nobody says, or can say any more. */
    fun front(): Long?

    fun window(id: Long): Seen?

    /** What no bar takes up of the screen at [screen]. */
    fun work(screen: Pane): Pane

    /** Whether it is a window of huginn's that is seen at this place. */
    fun ownAt(x: Int, y: Int): Boolean

    /** How many milliseconds ago somebody last used a key, a button or the pointer. Null: it does not say. */
    fun idle(): Long?

    /** It says itself that this is no time to bother anybody. */
    fun busy(): Boolean = false

    /** It says itself that nobody is there: its screen saver is on. */
    fun empty(): Boolean = false

    /** Whether a window there can be seen through. */
    fun seesThrough(): Boolean = true

    override fun close() {}
}
