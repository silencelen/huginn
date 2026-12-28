package com.silencelen.huginn.ui

import kotlin.math.roundToInt

/** From 0 to 1 with a soft start and a soft end. */
fun eased(part: Float): Float = part.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

private fun part(ms: Long, from: Long, to: Long): Float = ((ms - from).toFloat() / (to - from)).coerceIn(0f, 1f)

/**
 * How somebody goes into a house of the garden: they come closer to its door, that opens while they do, and they are inside.
 * All of it goes by how long they are on their way.
 */
object DoorWay {
    /** They are as close as they come. */
    const val NEAR_MS = 1_600L

    /** From here on the door opens, if there is something behind it by then, and here it is open. */
    const val OPENS_MS = 800L
    const val OPEN_MS = 1_400L

    /** From here on the room is seen, if it is there by then, and that takes so long. */
    const val IN_MS = 1_300L
    const val ROOM_MS = 700

    /** So long they stand before a door that nobody opens. */
    const val STANDS_MS = 800L

    /** Whoever turns round before that is back where they were in this time. */
    const val BACK_MS = 240

    /** With one more press they are so many times faster. */
    const val HURRIES = 6

    /** So many times larger is all of it then. */
    private const val CLOSE = 5f

    fun near(ms: Long): Float = eased(ms.toFloat() / NEAR_MS)
    fun open(ms: Long): Float = part(ms, OPENS_MS, OPEN_MS)
    fun times(near: Float): Float = 1 + (CLOSE - 1) * near

    /**
     * How far a view that is [long] is moved as it grows, for the door [at] that place in it to come into its middle, or as near
     * to that as the picture goes: there is never anything beside it.
     */
    fun moved(at: Float, long: Float, near: Float): Float {
        val times = times(near)
        return (at + (long / 2 - at) * near - at * times).coerceIn(long * (1 - times), 0f)
    }
}

/** How a book comes out of its shelf, for whoever points at it, and goes back. */
object BookOut {
    const val OUT_MS = 380
    const val BACK_MS = 300

    /** It is that far out when its title is there. */
    const val TITLED = 0.95f

    /** So many of the picture's rows it begins under the top of its place: what stands beside it can still be pointed at. */
    const val LOWER = 5

    /** Where the [book] is that is so [wide] and [tall] once it is out: before its shelf, a little under its place, and all of it in the [room] there is. */
    fun large(book: BubbleBox, wide: Int, tall: Int, lower: Int, room: BubbleBox): BubbleBox {
        val left = (book.x - wide / 2).coerceAtMost(room.right - wide).coerceAtLeast(room.left)
        val top = (book.top + lower).coerceAtMost(room.bottom - tall).coerceAtLeast(room.top)
        return BubbleBox(left, top, left + wide, top + tall)
    }

    /** And where it is on its way there, [out] so far. */
    fun at(book: BubbleBox, large: BubbleBox, out: Float): BubbleBox {
        fun between(a: Int, b: Int) = (a + (b - a) * out).roundToInt()
        return BubbleBox(between(book.left, large.left), between(book.top, large.top), between(book.right, large.right), between(book.bottom, large.bottom))
    }
}
