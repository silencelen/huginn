package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskScreen
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A rectangle in pixels of the glass, which is how an operating system says where things are. */
data class Pane(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun covers(other: Pane): Boolean = left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom

    fun holds(x: Int, y: Int): Boolean = x in left until right && y in top until bottom

    /** What both have. Null: they do not meet. */
    fun meets(other: Pane): Pane? =
        Pane(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom)).takeIf { it.left < it.right && it.top < it.bottom }

    val pixels: Long get() = (right - left).toLong() * (bottom - top)
}

/**
 * One screen, in pixels ([pane]) and in the units AWT places windows in ([box]), which are the app's dp there: a
 * screen has a scaling of its own, and what is on it is so many times as far from its corner in pixels.
 */
data class Glass(val name: String, val box: DeskBox, val pane: Pane, val scale: Float) {
    val screen: DeskScreen = DeskScreen(name, box, scale)

    fun x(pixel: Int): Float = box.left + (pixel - pane.left) / scale
    fun y(pixel: Int): Float = box.top + (pixel - pane.top) / scale
    fun box(p: Pane): DeskBox = DeskBox(x(p.left), y(p.top), x(p.right), y(p.bottom))

    /** The pixel at [spot]. */
    fun pixel(spot: BuddySpot): Pair<Int, Int> =
        pane.left + ((spot.x - box.left) * scale).roundToInt() to pane.top + ((spot.y - box.top) * scale).roundToInt()

    /**
     * The window that has at least these pixels of the pane, in AWT's units.
     *
     * ⚠ It begins and ends where a unit and a pixel do so together: AWT has whole units only, and on a screen whose units are one and a half
     * pixels a window and what is painted for it would not be of one size.
     */
    fun window(left: Int, top: Int, right: Int, bottom: Int): Rectangle {
        val whole = (1..20).firstOrNull { n -> n * scale % 1 == 0f } ?: 1
        fun down(pixels: Int) = floor(pixels / scale / whole).toInt() * whole
        fun long(from: Int, to: Int, most: Float) = (ceil((to - from * scale) / scale / whole).toInt() * whole).coerceAtMost((most - from).toInt())
        val (l, t) = down(left) to down(top)
        return Rectangle(box.left.toInt() + l, box.top.toInt() + t, long(l, right, box.right - box.left), long(t, bottom, box.bottom - box.top))
    }

    companion object {
        /**
         * AWT's screen [name] at [bounds].
         *
         * ⚠ Its corner is in pixels already on Windows, where each screen has a scaling of its own, and only its size
         * is divided by that. On X11 there is one scaling, and it goes for the corner too.
         */
        fun of(name: String, bounds: Rectangle, scale: Double, corner: Boolean): Glass {
            val left = if (corner) bounds.x else (bounds.x * scale).roundToInt()
            val top = if (corner) bounds.y else (bounds.y * scale).roundToInt()
            return Glass(
                name, DeskBox(bounds.x.toFloat(), bounds.y.toFloat(), (bounds.x + bounds.width).toFloat(), (bounds.y + bounds.height).toFloat()),
                Pane(left, top, left + (bounds.width * scale).roundToInt(), top + (bounds.height * scale).roundToInt()), scale.toFloat(),
            )
        }

        /** The screens this computer has just now. */
        fun all(windows: Boolean): List<Glass> = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { d ->
            d.defaultConfiguration.let { of(d.iDstring, it.bounds, it.defaultTransform.scaleX, corner = windows) }
        }
    }
}
