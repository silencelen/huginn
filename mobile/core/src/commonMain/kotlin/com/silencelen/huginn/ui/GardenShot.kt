package com.silencelen.huginn.ui

import kotlin.math.roundToInt

/**
 * What of a view of the garden is on a picture somebody takes of it, in the pixels of that view: four by three of the
 * land's own pixels, whole ones, with the buddy in the middle where it can be seen, and more over it than under its feet.
 * Three by four where that takes to have all of somebody else on it.
 *
 * @param times so much larger it is printed: by whole pixels, and so they stay sharp
 */
data class GardenShot(val left: Int, val top: Int, val wide: Int, val tall: Int, val times: Int) {
    /** Of [across] of the land's pixels, each of them [pixel] of the view's. */
    private constructor(left: Int, top: Int, wide: Int, tall: Int, across: Int, pixel: Int) : this(left, top, wide, tall, (PRINTED + across * pixel - 1) / (across * pixel))

    /** Somebody else who is to be on it. */
    data class With(val left: Int, val top: Int, val right: Int, val bottom: Int)

    companion object {
        /** At most so many of the land's pixels are across it, and it is printed at least so many of a screen's wide. */
        private const val ACROSS = 192
        const val PRINTED = 1080

        /** Of what is on it this much is over the buddy's feet. */
        private const val OVER = 0.72f

        /** The same of one that is taller than it is wide: so many across, half of the buddy, and so much ground under its feet. */
        private const val UPRIGHT = 144
        private const val BODY = 16
        private const val UNDER = 6

        /**
         * Of a view of [wide] by [tall] pixels in which one of the land's is [pixel] of them, and the first whole one of a row
         * begins at [first].
         *
         * @param feet where the buddy's are. Null: it is not in view, and the middle of that is on it.
         * @param with where somebody else is who is there: the first column and row of that, and the ones after the last.
         * @return null where there is no room for a picture
         */
        fun of(wide: Int, tall: Int, pixel: Int, first: Int, feet: Pair<Int, Int>?, with: With? = null): GardenShot? {
            if (pixel < 1) return null
            val (columns, rows) = (wide - first) / pixel to tall / pixel
            with?.let { upright(columns, rows, pixel, first, feet, it) }?.let { return it }
            val across = minOf(ACROSS, columns, rows * 4 / 3) / 4 * 4
            if (across < 4) return null
            val down = across * 3 / 4
            val column = feet?.let { (it.first - first).floorDiv(pixel) - across / 2 } ?: ((columns - across) / 2)
            val row = feet?.let { it.second.floorDiv(pixel) - (down * OVER).roundToInt() } ?: ((rows - down) / 2)
            return GardenShot(first + column.coerceIn(0, columns - across) * pixel, row.coerceIn(0, rows - down) * pixel, across * pixel, down * pixel, across, pixel)
        }

        /** The one that has the buddy and all of somebody else on it. Null: that is more than there is room for, on such a one or in the view. */
        private fun upright(columns: Int, rows: Int, pixel: Int, first: Int, feet: Pair<Int, Int>?, with: With): GardenShot? {
            val across = minOf(UPRIGHT, columns, rows * 3 / 4) / 3 * 3
            if (across < 3) return null
            val down = across / 3 * 4
            val at = feet?.let { (it.first - first).floorDiv(pixel) to it.second.floorDiv(pixel) }
            val from = minOf((with.left - first).floorDiv(pixel), at?.first?.minus(BODY) ?: Int.MAX_VALUE)
            val to = maxOf((with.right - first).ceilDiv(pixel), at?.first?.plus(BODY) ?: 0)
            val top = with.top.floorDiv(pixel)
            val low = maxOf(with.bottom.ceilDiv(pixel), at?.second?.plus(UNDER) ?: 0)
            if (to - from > across || low - top > down || from < 0 || to > columns || top < 0) return null
            val column = ((from + to - across) / 2).coerceIn(0, columns - across)
            // What is left over is over both of them, and under them, alike.
            val row = ((top + low - down) / 2).coerceIn(0, rows - down)
            return GardenShot(first + column * pixel, row * pixel, across * pixel, down * pixel, across, pixel)
        }

        private fun Int.ceilDiv(by: Int): Int = -(-this).floorDiv(by)
    }
}
