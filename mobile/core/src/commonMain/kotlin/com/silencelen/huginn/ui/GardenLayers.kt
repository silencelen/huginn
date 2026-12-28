package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenClouds
import com.silencelen.huginn.data.GardenFar
import com.silencelen.huginn.data.GardenPicture
import kotlin.math.roundToInt

/*
 * Where everything goes that is behind the land of a garden in layers. The sky stays where it is in the view, the clouds nearly do,
 * and what is far off goes along more slowly than the land. Pure, as [GardenFit] is.
 */

/** Whether there is all here that it takes to paint it. */
fun GardenBehind.paintable(): Boolean =
    (listOf(sky) + listOfNotNull(moon, sun, bow, way) + clouds?.pictures.orEmpty()).all { it.wide in 1..GARDEN_WIDE_MAX && it.tall in 1..GARDEN_TALL_MAX && it.rows.isNotEmpty() } &&
        (stars == null || stars.wide in 1..GARDEN_WIDE_MAX) && (clouds == null || clouds.wide in 1..2 * GARDEN_WIDE_MAX) &&
        far.all { it.wide in 1..GARDEN_WIDE_MAX && it.tall in 1..GARDEN_TALL_MAX && it.rows.isNotEmpty() && it.covers.size > 1 && it.seen.size > 2 }

/** The sky as `0xAARRGGBB`, row by row, over [wide] columns, with its stars where [starry]. */
fun GardenBehind.skyPixels(wide: Int, starry: Boolean): IntArray {
    val some = sky.pixels()
    val out = IntArray(wide * sky.tall) { i -> some[i / wide * sky.wide + i % wide % sky.wide] }
    if (starry) for ((colour, at) in stars?.at.orEmpty()) {
        val ink = argbOf(colour)
        for (i in 0 until at.size - 1 step 2) if (at[i] in 0 until wide && at[i + 1] in 0 until sky.tall) out[at[i + 1] * wide + at[i]] = ink
    }
    return out
}

fun GardenFar.pixels(): IntArray = coloured(rows, palette, wide, tall)

/**
 * So many of the screen's pixels this goes to the right from where it was drawn, in a view that is [wide] of them.
 *
 * @param along how far along the view is
 * @param across how far along each column of the land is
 */
fun GardenFar.goes(along: Int, wide: Int, across: (Int) -> Int): Int {
    // At the edges of the view it still has to be there.
    val most = maxOf(along, across(covers[0])) - across(from)
    val less = maxOf(minOf(along + wide, across(covers[1])) - across(from + this.wide), least?.let { across(it) - across(0) } ?: Int.MIN_VALUE)
    return ((along + wide / 2 - across(rests)) * lags).roundToInt().coerceAtMost(most).coerceAtLeast(less)
}

/** Where the moon or the sun is in a view of so many columns and rows: which of them its middle is at. It is there wherever the view is in the garden. */
fun orbAt(columns: Int, rows: Int): Pair<Int, Int> = orbAt(columns.toFloat(), rows.toFloat()).let { (x, y) -> x.roundToInt() to y.roundToInt() }

/** The same between two of them: while somebody goes closer it does not go from one to the next. */
fun orbAt(columns: Float, rows: Float): Pair<Float, Float> = columns * ORB_ALONG to (ORB_HIGH + (rows - ORB_LOW_VIEW).coerceAtLeast(0f) * 0.3f).coerceAtMost(ORB_LOW.toFloat())
private const val ORB_ALONG = 0.74f
private const val ORB_HIGH = 22
private const val ORB_LOW = 62
private const val ORB_LOW_VIEW = 130

/** The column of the view that a rainbow has its middle over. */
fun bowAt(columns: Int): Int = (columns * 0.38f).roundToInt()

/**
 * The columns of a view, which can lie between two of them, that the foot of cloud [n] is at: before the first one while it comes into the view.
 *
 * @param first the column of the land at the left edge of the view
 * @param gone so many columns the clouds have gone on by themselves
 */
fun GardenClouds.column(n: Int, first: Float, gone: Float): Float {
    val x = (at[n].getOrElse(1) { 0 } + gone - first * (1 - lags) + PUFF).mod(wide.toFloat())
    return x - PUFF
}

/** So many columns all of them have gone to the right by then, in a view that begins at column [first] of the land: fewer than they are wide together. */
fun GardenClouds.gone(first: Float, gone: Float): Float = (gone - first * (1 - lags)).mod(wide.toFloat())

/** And its row in a view that shows so [many] rows of a sky that is as high as [line]: all the clouds there are are in as much of it as one sees. */
fun GardenClouds.row(n: Int, many: Int, line: Int): Int = at[n].getOrElse(2) { 0 } * many / line.coerceAtLeast(1)

/** No cloud is wider than this. */
private const val PUFF = 80

/**
 * The rows of all of them in such a view, in which the moon or the sun has its middle at row [orb]. Null: neither is there.
 *
 * Whatever the clouds do they leave two thirds of that to be seen. Those that would hide more of it go either over it or under it, spread over
 * all the rows there are there. Each stays in its row the whole way.
 *
 * @param sinks it goes down from there: all of them are over it then
 */
fun GardenClouds.rows(many: Int, line: Int, orb: Int? = null, sinks: Boolean = false): List<Int> {
    val own = at.indices.map { row(it, many, line) }
    if (orb == null || own.isEmpty()) return own
    val (first, last) = own.min() to own.max()
    return own.mapIndexed { n, row ->
        val cloud = pictures.getOrNull(at[n].getOrElse(0) { 0 }) ?: return@mapIndexed row
        val foot = cloud.foot.getOrElse(1) { cloud.tall }
        // The last row for a foot over it, and the first one under it.
        val over = orb - ORB_HALF + OVER_ORB - cloud.tall + foot
        val low = orb + ORB_HALF - UNDER_ORB + foot
        if (row <= over || row >= low && !sinks) return@mapIndexed row
        // Where there are only a few rows under it, as in a view that is low, all would be before the same part of it.
        val under = if (last - low < FEW) low + UNDER_ORB else low
        val from = if (sinks) minOf(first, over - FEW) else first
        val above = (over - from + 1).coerceAtLeast(0)
        val below = if (sinks) 0 else (last - under + 1).coerceAtLeast(LEAST)
        val share = (row - over - 1) * (above + below) / ((if (sinks) last + 1 else low) - over - 1)
        if (share < above) from + share else under + share - above
    }
}

/**
 * So far the clouds have gone on in a view that opens, after [gone]: as much further as it takes for none of them to be before the moon or the
 * sun, whose middle is at [orb], nor to come there at once.
 *
 * @param rows what [rows] says of this view
 * @param first the column of the land at the left edge of it
 */
fun GardenClouds.opening(rows: List<Int>, orb: Pair<Int, Int>, first: Float, gone: Float): Float {
    val (x, y) = orb
    /** So many columns [n] has to go on before it is past it. Null: it is not before it. */
    fun goes(n: Int, gone: Float): Float? {
        val cloud = pictures.getOrNull(at[n].getOrElse(0) { 0 }) ?: return null
        val top = rows[n] - cloud.foot.getOrElse(1) { cloud.tall }
        val left = column(n, first, gone) - cloud.foot.getOrElse(0) { cloud.wide / 2 }
        val past = x + ORB_HALF + 1f
        val before = top < y + ORB_HALF && top + cloud.tall > y - ORB_HALF && left < past && left + cloud.wide > x - ORB_HALF - SOON
        return if (before) past - left + 0.01f else null
    }
    var now = gone
    repeat(2 * at.size) { now += at.indices.firstNotNullOfOrNull { goes(it, now) } ?: return now }
    return gone
}

/** Half of the moon, and of the sun without the light round it. A cloud over it may be before so many rows of that, and one under it before so many: a third of it, together. */
private const val ORB_HALF = 11
private const val OVER_ORB = 4
private const val UNDER_ORB = 6

/** Fewer rows than that are not enough for clouds to be spread over, and there are so many for them at least. */
private const val FEW = 10
private const val LEAST = 4

/** One that comes to it in fewer columns than that is as good as there. */
private const val SOON = 12
