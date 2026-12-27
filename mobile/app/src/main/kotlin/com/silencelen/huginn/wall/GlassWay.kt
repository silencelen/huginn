package com.silencelen.huginn.wall

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyExtent
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.extent
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.shadeUnder
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.widget.Pixels
import kotlin.math.roundToInt

/*
 * How the buddy comes up to the glass of the locked screen while something waits for its person: by which steps, where it stands
 * and how large it is there, and what it does then. Without Android, and without a clock: how long each step lasts is said here,
 * and [LandGlass] goes by that.
 *
 * ⚠ TOTAL ON PURPOSE, as all of the land is ([LandArt]): a sheet with odd numbers in it has fewer steps, and never one of no time.
 */

/** Its way has so many places. At the first it stands in the land, and at the last close to the glass. */
internal const val CLOSE = 3

/** How it looks at place number [near] of its way: picture [frame] of its sheet, moved by [dx] and [dy] of its own pixels. [knocks]: against the glass, just now. */
internal data class GlassLook(val near: Int, val frame: Int, val dx: Int = 0, val dy: Int = 0, val knocks: Boolean = false)

/** It looks like that for [ms]. */
internal class GlassStep(val ms: Long, val look: GlassLook)

/** Where it stands on a screen: each of its pixels is a square of [pixel] of the screen's, the middle of its feet is at [x], and the row under them begins at [y]. */
internal data class GlassPlace(val pixel: Int, val x: Int, val y: Int)

/** What is painted for that: [pixels], each of them a square of [pixel] of the screen's, and the first one at [x], [y] there. */
internal class GlassSpot(val pixels: Pixels, val pixel: Int, val x: Int, val y: Int)

/** What it does on its way, by its [sheet]: that of the buddy as it holds up its sign. Up to the glass it walks, and there it knocks and blinks. */
internal class GlassWay(val sheet: BuddySheet) {
    private val now = if (sheet.paintable()) sheet.steps(BuddyClips.NOW) else emptyList()
    private val walk = if (sheet.paintable()) sheet.steps(BuddyClips.WALK).ifEmpty { now } else emptyList()
    private val extent: BuddyExtent? = if (now.isEmpty()) null else sheet.extent(BuddyClips.NOW, BuddyClips.WALK)
    private val middle = sheet.size / 2

    private fun BuddyStep.look(near: Int) = GlassLook(near, frame, dx, dy)
    private val BuddyStep.paced: Long get() = ms.coerceAtLeast(PACE_MS)

    /** As it stands there while nothing is to move. Null: there is nothing to be seen of it, and it does not come. */
    val still: GlassLook? = now.firstOrNull()?.takeIf { extent != null }?.look(CLOSE)

    fun comes(): List<GlassStep> = walks(1..CLOSE, COMES_MS)

    /** Back by the same steps, from place number [near] on. After the last of them it is in the land again. */
    fun leaves(near: Int): List<GlassStep> = walks(near - 1 downTo 1, LEAVES_MS)

    private fun walks(way: IntProgression, ms: Long): List<GlassStep> = buildList {
        var n = 0
        if (still != null) for (near in way) {
            var left = ms
            while (left > 0) {
                val step = walk[n++ % walk.size]
                // What would be left for less than a step goes to this one.
                val takes = if (left - step.paced < PACE_MS) left else step.paced
                add(GlassStep(takes, step.look(near)))
                left -= takes
            }
        }
    }

    /**
     * What it does close to the glass, for as long as it is there. For the first minute it knocks a few times, stands still, breathes and
     * blinks once, and begins again. After that it blinks now and then, and that is all.
     */
    fun stands(): Sequence<GlassStep> = sequence {
        val still = still ?: return@sequence
        fun stays(ms: Long) = GlassStep(ms, still)
        var left = BLINK_MOST_MS
        val blinks = now.takeWhile { left -= it.paced; left >= 0 }.map { GlassStep(it.paced, it.look(CLOSE)) }
        val rest = ROUND_MS - 2 * KNOCKS * KNOCK_MS - AFTER_MS - blinks.sumOf { it.ms }
        repeat(ROUNDS) {
            repeat(KNOCKS) { yield(GlassStep(KNOCK_MS, still.copy(knocks = true))); yield(stays(KNOCK_MS)) }
            yield(stays(AFTER_MS)); yieldAll(blinks); yield(stays(rest))
        }
        while (true) { yield(stays(LandWall.REST_MS)); yieldAll(blinks) }
    }

    /**
     * Its places on [wide] by [tall] pixels of a screen, from its [home], where it stands in the land. The last one is in the middle of the
     * lower part: over the two buttons in the corners there, or between them where it can be larger. It is [LARGER] times as large then, or
     * as large as there is room for under the clock. Null: there is none, and it stays where it is.
     */
    fun places(home: GlassPlace, wide: Int, tall: Int, density: Float): List<GlassPlace>? {
        val all = extent ?: return null
        // To its left there is room for the lines beside its paw as well.
        val half = maxOf(middle - all.left, all.right - middle, LINES.wide - paw).coerceAtLeast(1)
        // A knock takes it up by one of its pixels.
        val high = (sheet.ground() - all.top).coerceAtLeast(1) + 1
        val clock = (tall + CLOCK - 1) / CLOCK
        val corner = (CORNER * density).roundToInt()
        fun large(floor: Int, room: Int) = GlassPlace(minOf(LARGER * home.pixel, (floor - clock) / high, room / (2 * half)), wide / 2, floor)
        val last = listOf(large(tall - corner, wide), large(tall - (EDGE * density).roundToInt(), wide - 2 * corner)).maxBy { it.pixel }
        if (last.pixel <= home.pixel) return null
        return (1..CLOSE).map { near ->
            fun part(from: Int, to: Int) = from + ((to - from) * (near - 1) / (CLOSE - 1f)).roundToInt()
            if (near == 1) home else part(home.pixel, last.pixel).let { GlassPlace(it, part(home.x, last.x), part(home.y, last.y).coerceIn(clock + high * it, last.y)) }
        }
    }

    /** What is painted of it as it [look]s at that [place]: it stands over ground that is dark in the land's [shade], and as it knocks there are some lines beside its paw. */
    fun spot(look: GlassLook, place: GlassPlace, shade: Int): GlassSpot =
        pictures.getOrPut(look.copy(near = 0) to shade) { painted(look, shade) }.run { GlassSpot(pixels, place.pixel, place.x + left * place.pixel, place.y + top * place.pixel) }

    /** A picture of it: the first of the [pixels] is so many to the [left] and to the [top] of its feet, as less than nothing. */
    private class Picture(val pixels: Pixels, val left: Int, val top: Int)
    private val pictures = HashMap<Pair<GlassLook, Int>, Picture>()

    private fun painted(look: GlassLook, shade: Int): Picture {
        // The ground stays where it is, however high it jumps.
        val (dx, dy) = look.dx - middle to look.dy - sheet.ground() - if (look.knocks) 1 else 0
        val under = shadeUnder(0, 0)
        val (beside, over) = paw - LINES.wide to -PAW - LINES.tall / 2
        val (left, top) = minOf(dx, under.minOf { it.second }, beside) to minOf(dy, under.minOf { it.first }, over)
        val across = maxOf(sheet.size + dx, under.maxOf { it.second + it.third }, paw) - left
        val argb = IntArray(across * (1 - top))
        fun dot(x: Int, y: Int, ink: Int) { if (ink != 0 && y <= 0) argb[(y - top) * across + x - left] = ink }
        for ((row, from, columns) in under) for (x in from until from + columns) dot(x, row, shade)
        sheet.pixels(look.frame).forEachIndexed { i, ink -> dot(i % sheet.size + dx, i / sheet.size + dy, ink) }
        if (look.knocks) LINES.argb.forEachIndexed { i, ink -> dot(beside + i % LINES.wide, over + i / LINES.wide, ink) }
        return Picture(Pixels(argb, across, 1 - top), left, top)
    }

    /** So far from the middle of its feet is the outer side of the paw that has the sign in it, which is the one it knocks with. */
    private val paw: Int by lazy {
        val art = sheet.pixels(still?.frame ?: 0)
        val row = sheet.ground() - PAW
        ((0 until sheet.size).firstOrNull { x -> (row - 1..row + 1).any { y -> art.getOrElse(y * sheet.size + x) { 0 } != 0 } } ?: 0) - middle
    }

    companion object {
        /** So long it is at each place of its way there, and of its way back. */
        const val COMES_MS = 600L
        const val LEAVES_MS = 500L

        /** No step of it is shorter than this, whatever its sheet says: nobody paints a screen more often for that. */
        const val PACE_MS = 100L

        /** It knocks so many times, each of them so long, and as long between two. Then it stands still, and blinks after a while. All of that again and again for a minute. */
        const val KNOCKS = 3
        const val KNOCK_MS = 150L
        const val AFTER_MS = 1_300L
        const val ROUND_MS = 6_000L
        const val ROUNDS = 10
        private const val BLINK_MOST_MS = ROUND_MS - 2 * KNOCKS * KNOCK_MS - AFTER_MS - 500

        /** Close to the glass it is so many times as large as in the land. */
        const val LARGER = 3

        /** The upper one of so many parts of the screen is the clock's. */
        const val CLOCK = 3

        /** In dp: a button in the lower corners and the room around it, and what is along the lower edge itself. */
        const val CORNER = 96
        const val EDGE = 24

        /** So many rows over the ground its paws are. */
        private const val PAW = 8

        /** Light ones with something dark under them: they are seen on snow as well. */
        private val LINES: Pixels = listOf(
            "ww...",
            "sww..",
            ".ss..",
            ".....",
            "www..",
            "sss..",
            ".....",
            ".ww..",
            "wws..",
            "ss...",
        ).let { rows -> Pixels(rows.joinToString("").map { if (it == 'w') argbOf("#fffaf0") else if (it == 's') argbOf("#1d2233b0") else 0 }.toIntArray(), rows[0].length, rows.size) }
    }
}
