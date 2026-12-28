package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * How close somebody is to the land of a garden: from its closest, where the buddy's face is as large as a hand, to all of the land in one
 * view. Pure, as [GardenFit] is, which says the same of a room for one scale.
 */

/**
 * What a view shows of a picture at one moment.
 *
 * @param pixel how many of the screen's pixels one of its own takes: at rest a whole number, but for a land that is all in the view
 * @param from the column at the left end, and [across] how many there are from there to the right end
 * @param crown the view shows this many rows from the top of the picture, and under them those from [top] on
 * @param rows how many there are in the view, the last one cut by its edge as a rule
 */
data class GardenSight(val pixel: Float, val from: Float, val across: Float, val crown: Int, val top: Float, val rows: Int) {
    constructor(it: GardenFit) : this(it.pixel.toFloat(), it.from.toFloat(), it.across.toFloat(), it.crown, it.top.toFloat(), it.rows)

    /** How far down the view row [y] of the picture is, in the picture's own pixels. */
    fun down(y: Int): Float = if (y < crown) y.toFloat() else y - top + crown
}

/**
 * A view of [wide] by [tall] screen pixels onto a [land], at whatever scale.
 *
 * @param columns how wide the land is, and [walk] the ones there is something in, as in [fit]
 */
class GardenFrame(land: GardenPicture, val wide: Int, val tall: Int, columns: Int = land.wide, private val walk: IntRange = land.walked()) {
    private val columns = columns.coerceAtLeast(1)
    private val deep = land.tall
    val line = land.line
    private val low = land.seen.getOrElse(1) { deep - 1 }.coerceIn(line, deep - 1)
    private val high = land.seen.getOrElse(0) { 0 }.coerceIn(0, line)
    private val flies = land.flies
    val crown = land.crown.coerceIn(0, high)

    /** With all of the land in one view. That is the one scale at which it can rest that has no whole pixels, as a rule. */
    val whole: Float = run {
        val walks = (walk.last + 1 - walk.first).coerceIn(1, this.columns)
        maxOf(minOf(wide / walks.toFloat(), tall / deep.toFloat()), wide / this.columns.toFloat())
    }

    /** The closest somebody can come. */
    val closest: Float = floor(minOf(tall / CLOSE_ROWS, wide / CLOSE_COLUMNS)).coerceAtLeast(maxOf(ceil(whole), 1f))

    /** From here on the ground goes down as somebody goes further away: that is further than the garden ever is by itself. */
    private val lowers: Float = minOf(tall / ROWS, wide / COLUMNS) / CALM

    /** Where they see more over the land than it has the sky is painted no smaller than this: so large that it comes down to the land, in whole pixels. */
    private val skies: Float = listOf(whole, (tall / deep.toFloat()).coerceIn(whole, closest)).maxOf { (line + 1 - top(it)) * it / line.coerceAtLeast(1) }.let { if (top(whole) >= 0) 0f else ceil(it - 0.001f) }

    /** So many of the screen's pixels are one of the sky's, where the land has so many for each of its own: as many, but where they see more over it than it has. */
    fun sky(pixel: Float): Float = maxOf(pixel, skies)

    /**
     * As close as the garden is where nobody has chosen otherwise: whole pixels, about [ROWS] rows of the land from the upper edge of the
     * view to the lower one, but no fewer than about [COLUMNS] columns beside each other.
     *
     * @param was how close it is by now: that stays for as long as it is about right, so that nothing jumps while a window grows. Null: this is the first view of it.
     */
    fun usual(was: Float? = null): Float {
        val wish = minOf(tall / ROWS, wide / COLUMNS)
        val least = maxOf(ceil(whole), 1f)
        if (was != null && was == floor(was) && was in least..closest && abs(ln(was / wish)) < ln(CALM)) return was
        val under = floor(wish).coerceAtLeast(1f)
        return (if (wish / under < (under + 1) / wish) under else under + 1).coerceIn(least, closest)
    }

    /** The scales at which a view can rest: the last one that is no closer than [pixel], and the next one that is no further away. */
    private fun around(pixel: Float): Pair<Float, Float> =
        floor(pixel + 0.001f).let { if (it < 1 || it < whole) whole else it }.coerceAtMost(closest) to ceil(pixel - 0.001f).let { if (pixel <= whole) whole else it }.coerceAtMost(closest)

    /** The scale nearest to [pixel] at which a view can rest. */
    fun rest(pixel: Float): Float {
        val it = pixel.coerceIn(whole, closest)
        val (under, over) = around(it)
        return if (it / under < over / it) under else over
    }

    /** Where it comes to rest after somebody has gone from [began] to [now]: rather a little further that way than back, and never back where it was when they meant to go somewhere. */
    fun settles(began: Float, now: Float): Float {
        val at = now.coerceIn(whole, closest)
        val (under, over) = around(at)
        val (less, more) = ln(at / under) to ln(over / at)
        val rest = if (now < began) (if (more * BACK < less) over else under) else if (less * BACK < more) under else over
        return when {
            now > began * MEANT -> if (rest > began) rest else next(began, 1)
            now * MEANT < began -> if (rest < began) rest else next(began, -1)
            else -> rest(began)
        }
    }

    /** One step closer (1) than [pixel], or back (-1): so large that it is seen. */
    fun step(pixel: Float, by: Int): Float =
        if (by > 0) ceil(pixel * STEP - 0.001f).coerceIn(next(pixel, 1), closest)
        else floor(pixel / STEP + 0.001f).let { if (it < whole * STEP) whole else it }

    private fun next(pixel: Float, by: Int): Float =
        if (by > 0) (floor(pixel + 0.001f) + 1).coerceAtMost(closest) else (ceil(pixel - 0.001f) - 1).let { if (it < ceil(whole) || it < 1) whole else it }

    /** No closer than [pixel], and with rows [up] and the ground in the view, as far as there is room for both. */
    fun seeing(up: Int, pixel: Float): Float = minOf(pixel, floor(tall / (low - up.coerceIn(0, line) + 1f + crown)).coerceAtLeast(1f)).coerceAtLeast(whole)

    /**
     * The first row under the crown as it is where nobody has looked higher up: much of the land, little of the sky, and the ground where it is walked on.
     * The further away somebody goes from there the lower is the ground: all of the land is a strip under one large sky.
     */
    fun top(pixel: Float, up: Int? = null): Float {
        val first = near(pixel, up)
        // With somebody up there they are further away by themselves: it goes down from there on.
        val lowers = up?.let { minOf(lowers, seeing(it, usual())) } ?: lowers
        if (pixel >= lowers || whole >= lowers) return first
        val all = tall / pixel
        val over = line - first + crown
        val goes = over + (all * LOW - over) * (ln(lowers / pixel) / ln(lowers / whole)).coerceAtMost(1f)
        val top = line + crown - goes.coerceAtMost(all - (low + 1 - line)).coerceAtLeast(over)
        return if (pixel == floor(pixel)) ceil(top) else top
    }

    private fun near(pixel: Float, up: Int?): Float {
        val exact = pixel == floor(pixel)
        val rows = (tall / pixel).let { if (exact) ceil(it) else it }
        val full = (tall / pixel).let { if (exact) floor(it) else it }
        val ground = (rows * GROUND_PART).let { if (exact) it.roundToInt().toFloat() else it }
        // More than there is: its sky goes on over it, and its ground under it.
        if (rows > deep) return crown - (rows - deep) * (1 - GROUND_PART)
        val last = (deep - rows + crown).coerceAtLeast(crown.toFloat())
        val least = (low + 1 - (full - crown)).coerceIn(crown.toFloat(), last)
        val seen = minOf(high, up ?: high).coerceAtLeast(0).toFloat()
        return (line - (rows - ground - crown)).coerceIn(least, seen.coerceIn(least, last)).coerceAtMost((flies?.toFloat() ?: seen).coerceAtLeast(least))
    }

    /** Between these rows somebody can look up and down. */
    fun tops(pixel: Float): ClosedFloatingPointRange<Float> {
        val usual = top(pixel)
        if (tall / pixel >= deep) return usual..usual
        return minOf(crown.toFloat(), usual)..maxOf(usual, deep - tall / pixel + crown)
    }

    /** The land at this scale, from row [top] on or as near to that as it goes. Null: as it is where nobody has looked higher up. */
    fun sight(pixel: Float, top: Float? = null, up: Int? = null): GardenSight {
        val exact = pixel == floor(pixel)
        val need = (wide / pixel).let { if (exact) ceil(it) else it }.coerceAtMost(columns.toFloat())
        var from = walk.first.coerceIn(0, columns - 1).toFloat()
        var to = (walk.last + 1).toFloat().coerceIn(from + 1, columns.toFloat())
        if (to - from < need) {
            from = ((from + to - need) / 2).let { if (exact) floor(it) else it }.coerceIn(0f, columns - need)
            to = from + need
        }
        val rows = ceil(tall / pixel - 0.001f).toInt()
        val first = top?.coerceIn(tops(pixel)) ?: top(pixel, up)
        // Whole pixels of the screen, so that everything lies on them.
        return GardenSight(pixel, from, to - from, crown, (first * pixel).roundToInt() / pixel, rows)
    }

    companion object {
        /** So many rows of the land are seen where nobody has chosen otherwise, and no fewer columns than these. */
        const val ROWS = 125f
        const val COLUMNS = 84f

        /** As close as anybody comes: with about so much of the land. */
        private const val CLOSE_ROWS = 56f
        private const val CLOSE_COLUMNS = 52f

        /** It may be as many times too close or too far away before it changes by itself. */
        private const val CALM = 1.3f

        /** Whoever has gone further than this has meant to. */
        private const val MEANT = 1.04f

        /** The way back is so many times as long as it is for whoever has gone the other way. */
        private const val BACK = 1.5f

        /** One step closer is so many times as close, at least. */
        private const val STEP = 1.18f

        private const val GROUND_PART = 0.3f

        /** With all of the land in the view it begins so far down. */
        private const val LOW = 0.85f
    }
}

/** How somebody flies over the land: slowly at both ends, and no longer than it takes to see where that goes. */
object GardenFlight {
    /** So long the way over so many [columns] takes. */
    fun ms(columns: Float): Int = (LONG_MS * sqrt(abs(columns) / FAR)).roundToInt().coerceIn(SHORT_MS, LONG_MS)

    /** What part of the way is behind them when so much of the time is. */
    fun along(t: Float): Float = t.coerceIn(0f, 1f).let { if (it < 0.5f) 4 * it * it * it else 1 - (2 - 2 * it).let { left -> left * left * left } / 2 }

    /** The same for whoever goes after somebody that is on its way itself: at once, and slowly only at the end. */
    fun after(t: Float): Float = 1 - (1 - t.coerceIn(0f, 1f)).let { it * it * it }

    private const val LONG_MS = 1_700
    private const val SHORT_MS = 450

    /** From here on a way is a long one: from the home to the woods it is about as far. */
    private const val FAR = 1_000f
}
