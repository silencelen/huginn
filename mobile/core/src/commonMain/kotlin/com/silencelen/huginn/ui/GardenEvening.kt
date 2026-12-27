package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenSun
import com.silencelen.huginn.data.GardenSunset

/*
 * The evening in the garden: how the sun goes down, and what Huginn sits on. The sun goes by whole rows, each of which takes some
 * time: whoever paints it asks when the next one begins, and does nothing until then. All times are counted from the server's answer.
 */

/** So many rows [sun] has gone down [ms] after that answer. Null: it is dark by then. */
fun GardenSunset.down(sun: GardenSun, ms: Long): Int? = if (ms >= to) null else ((ms - from).coerceAtLeast(0) * sun.down.coerceAtLeast(0) / (to - from).coerceAtLeast(1)).toInt()

/** In so many milliseconds after that it is on another row, or gone. */
fun GardenSunset.next(sun: GardenSun, ms: Long): Long {
    val row = down(sun, ms) ?: return Long.MAX_VALUE
    // The first moment at which it is one further down.
    val then = if (sun.down <= 0) to else from + ((row + 1) * (to - from) + sun.down - 1) / sun.down
    return (minOf(then, to) - ms).coerceAtLeast(1)
}

/** The house on whose roof somebody sits whose feet are [at] this column and row. Null: on none. */
fun GardenPicture.under(at: Pair<Int, Int>): GardenPlace? =
    places.firstOrNull { it.of == GardenPlace.HOUSE && at.first in it.x until it.x + it.wide && at.second in it.y until it.y + it.tall }
