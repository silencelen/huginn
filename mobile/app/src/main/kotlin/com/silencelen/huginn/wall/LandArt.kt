package com.silencelen.huginn.wall

import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.BuddyStep
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.buddy.BUDDY_SIZE
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.paintable
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.shadeUnder
import com.silencelen.huginn.ui.steps
import com.silencelen.huginn.widget.Pixels
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * How the land fills a screen, and what of it is painted when. Without Android: [LandWallpaper] puts it on the glass.
 *
 * ⚠ TOTAL ON PURPOSE. A picture with odd numbers in it is shown at its edge, or without what does not fit: there is nobody
 * a wallpaper could tell that something is wrong.
 */

/** What there is to be seen: the land where the buddy is, or the bare one, by [night] or by day. */
internal data class LandShown(val picture: LandPicture?, val night: Boolean)

/**
 * How it fills a screen: a square of [pixel] by [pixel] of the screen's pixels for each of its own, [across] columns of those from
 * column [left] on and [rows] rows from row [top] on. There are [spare] columns more than the screen is wide: so far it can go along.
 * By itself it [rests] with so many of them on its left, and the buddy in the middle.
 */
internal data class LandFrame(val pixel: Int, val left: Int, val top: Int, val across: Int, val rows: Int, val spare: Int, val rests: Int) {
    /**
     * How many of the screen's pixels are to the left of it, with the home screen's pages turned [part] of the way from the first to the
     * last of [pages]. Where there is one page, or the launcher says nothing of that, it rests.
     */
    fun aside(part: Float, pages: Int): Int {
        val goes = min(spare.toFloat(), (pages - 1).coerceAtLeast(0) * (across - spare) * A_PAGE)
        val from = (rests - goes / 2).coerceIn(0f, spare - goes)
        return ((from + part.coerceIn(0f, 1f) * goes) * pixel).roundToInt().coerceIn(0, spare * pixel)
    }
}

/** So much of the screen's width it goes along with each page. */
private const val A_PAGE = 1 / 8f

/** Pixels across one of the buddy's pictures. */
private const val ART = 32

/** The daemon's land is so high, with its first grass there: the bare one is as well. */
private const val TALL = 300
private const val LINE = 210

/**
 * The first grass is so far down the screen, or further where the land has no more rows below that: over it there is room for a
 * clock. Under the buddy's feet there are so many rows at least, for the dock.
 */
private const val DOWN = 0.68f
private const val UNDER_IT = 24

/**
 * How a land of [long] columns and [high] rows fills [wide] by [tall] pixels of a screen, with column [middle] of it in the middle, or as near
 * to that as it goes, and somebody's feet on row [feet]. Its pixels are as large as in the app, or a little larger: it never ends on a screen.
 */
internal fun landFrame(wide: Int, tall: Int, density: Float, middle: Int = 0, feet: Int = LINE, line: Int = LINE, high: Int = TALL, long: Int = LAND_WIDE): LandFrame {
    var pixel = buddyPixel(BUDDY_SIZE.value * density, ART)
    while (pixel * high < tall || pixel * long < wide) pixel++
    // Of the last row and the last column there is what the screen has room for.
    val rows = (tall + pixel - 1) / pixel
    val seen = (wide + pixel - 1) / pixel
    val spare = min(seen / 2, long - seen)
    val left = (middle - (seen + spare) / 2).coerceIn(0, long - seen - spare)
    val down = min((rows * DOWN).roundToInt(), rows - UNDER_IT - (feet - line).coerceAtLeast(0))
    // Somebody up on something is whole as well, however low the screen is.
    val top = min(line - down, feet - ART).coerceIn(0, high - rows)
    return LandFrame(pixel, left, top, seen + spare, rows, spare, rests = (middle - seen / 2 - left).coerceIn(0, spare))
}

/** A small picture over the large one: [pixels], with the first of them at [x], [y] there. */
internal class LandPatch(val pixels: Pixels, val x: Int, val y: Int)

/** For [ms] the buddy is as [patch] has it. Null: as in the picture. */
internal class LandStep(val ms: Long, val patch: LandPatch?)

/**
 * What is painted: the [land] with all that is in it, and what the buddy does there now and then, step by step.
 *
 * @property home the column and the row in it on which the buddy stands, or where the middle of the house is that it is in
 * @property shade the colour of the ground under its feet
 * @property gone its place once it has left that, with what it has in its hands. Null: nobody sees it there anyway
 */
internal class LandArt(val frame: LandFrame, val land: Pixels, val steps: List<LandStep>, val home: Pair<Int, Int>, val shade: Int = 0, val gone: LandPatch? = null)

/**
 * What is shown, for [wide] by [tall] pixels of a screen of this [density]. That is work for some frames of a phone: [LandWall] has it done
 * beside whatever paints.
 *
 * @param goesOn is asked between the parts of that work, and throws where nobody waits for it any more
 */
internal fun LandShown.art(wide: Int, tall: Int, density: Float, goesOn: () -> Unit = {}): LandArt {
    val land = picture?.land?.takeIf { it.paintable() }
    if (picture == null || land == null) return landFrame(wide, tall, density).let { LandArt(it, bareLand(it, night), emptyList(), it.rests + (it.across - it.spare) / 2 to LINE + UNDER_IT / 2 - it.top) }
    val feet = picture.at.place() ?: (land.wide / 2 to land.line)
    val frame = landFrame(wide, tall, density, picture.middle, feet.second, land.line, land.tall, land.wide)
    val empty = LandBoard(frame, land)
    val board = empty.copy()
    for (one in picture.behind) board.paint(one)
    val its = picture.its?.takeIf { it.paintable() }
    val steps = its?.steps(picture.clip).orEmpty()
    goesOn()
    // Lightning is there for a moment only.
    val air = land.air.paintable().filter { it.every <= 0 }.map { one -> LandFall(one.pixels(), one.wide, one.tall).also { goesOn() } }
    /** All but what falls, which is over all of that. */
    fun with(step: BuddyStep?, on: LandBoard = board, front: List<LandThing> = picture.front): LandBoard = on.copy().also { b ->
        if (its != null && step != null) {
            for ((row, from, columns) in shadeUnder(feet.first, feet.second)) for (x in from until from + columns) b.dot(x, row, argbOf(land.shade))
            b.paint(its, step, feet, picture.right)
        }
        for (one in front) b.paint(one)
    }
    val first = with(steps.firstOrNull())
    val seen = first.under(air, goesOn)
    // Of all that it does only what is different then is painted.
    fun LandBoard.patch(): LandPatch? { goesOn(); return patchOver(first, seen, air) }
    val patches = steps.distinctBy { it.copy(ms = 0) }.associate { it.copy(ms = 0) to with(it).patch() }
    for (one in picture.behind) if (!one.held) empty.paint(one)
    val gone = with(null, empty, picture.front.filter { !it.held }).patch()
    val all = steps.map { LandStep(it.ms, patches[it.copy(ms = 0)]) }.takeIf { all -> all.any { it.patch != null } }.orEmpty()
    return LandArt(frame, seen.pixels, all, (if (its == null) picture.middle else feet.first) - frame.left to feet.second - frame.top, argbOf(land.shade), gone)
}

/** One layer of what falls or drifts over a land, again and again beside itself: its colours, [wide] to a row. */
private class LandFall(val inks: IntArray, val wide: Int, val tall: Int)

/** The part of the land in [frame], to paint on: every place is one of the land's. */
private class LandBoard private constructor(private val frame: LandFrame, private val argb: IntArray) {
    constructor(frame: LandFrame, land: GardenPicture) : this(frame, IntArray(frame.across * frame.rows)) {
        val all = land.pixels()
        for (i in argb.indices) argb[i] = OPAQUE or all[(frame.top + i / frame.across) * land.wide + frame.left + i % frame.across]
    }

    val pixels: Pixels get() = Pixels(argb, frame.across, frame.rows)
    fun copy() = LandBoard(frame, argb.copyOf())

    fun dot(x: Int, y: Int, ink: Int) {
        val (column, row) = x - frame.left to y - frame.top
        if (ink == 0 || column !in 0 until frame.across || row !in 0 until frame.rows) return
        val i = row * frame.across + column
        argb[i] = over(ink, argb[i])
    }

    fun paint(thing: LandThing) {
        val step = thing.sheet.takeIf { it.paintable() }?.steps(thing.clip)?.firstOrNull() ?: return
        paint(thing.sheet, step, thing.at.place() ?: return, thing.right)
    }

    /** The picture of this [step], with the sheet's foot at [at], and all of it the other way round about that if it looks to the [right]. */
    fun paint(sheet: BuddySheet, step: BuddyStep, at: Pair<Int, Int>, right: Boolean) {
        val (fx, fy) = sheet.foot.place() ?: (sheet.size / 2 to sheet.ground())
        sheet.pixels(step.frame).forEachIndexed { i, ink ->
            val x = i % sheet.size + step.dx - fx
            // A buddy's foot is between two columns, and that of anything else is one.
            dot(at.first + if (!right) x else if (sheet.foot.isEmpty()) -1 - x else -x, at.second + i / sheet.size + step.dy - fy, ink)
        }
    }

    /** All of this with what falls or drifts there over it, as that is at one moment: it stands still in the air. */
    fun under(air: List<LandFall>, goesOn: () -> Unit): LandBoard = copy().also { b ->
        for (one in air) {
            goesOn()
            for (row in 0 until frame.rows) {
                val from = (frame.top + row).mod(one.tall) * one.wide
                var column = frame.left.mod(one.wide)
                for (i in row * frame.across until (row + 1) * frame.across) {
                    val ink = one.inks[from + column]
                    if (ink != 0) b.argb[i] = over(ink, b.argb[i])
                    if (++column == one.wide) column = 0
                }
            }
        }
    }

    /** What is seen here at place [i] through all that falls. */
    private fun through(air: List<LandFall>, i: Int): Int {
        var seen = argb[i]
        for (one in air) {
            val ink = one.inks[(frame.top + i / frame.across).mod(one.tall) * one.wide + (frame.left + i % frame.across).mod(one.wide)]
            if (ink != 0) seen = over(ink, seen)
        }
        return seen
    }

    /**
     * All that is seen otherwise here than in [seen], which is [other] with all that falls there over it, or null. Where this is as the other
     * one is, so is what is seen: only through the rest that is looked at once more.
     */
    fun patchOver(other: LandBoard, seen: LandBoard, air: List<LandFall>): LandPatch? {
        var (left, top, right, bottom) = listOf(frame.across, frame.rows, -1, -1)
        for (i in argb.indices) if (argb[i] != other.argb[i] && through(air, i) != seen.argb[i]) {
            val (x, y) = i % frame.across to i / frame.across
            if (x < left) left = x; if (x > right) right = x; if (y < top) top = y; if (y > bottom) bottom = y
        }
        if (right < 0) return null
        val wide = right - left + 1
        return LandPatch(Pixels(IntArray(wide * (bottom - top + 1)) {
            val i = (top + it / wide) * frame.across + left + it % wide
            if (argb[i] == other.argb[i]) seen.argb[i] else through(air, i)
        }, wide, bottom - top + 1), left, top)
    }
}

private const val OPAQUE = 0xFF shl 24

/** [ink] over [under], as much of it as it covers. */
private fun over(ink: Int, under: Int): Int {
    val covers = ink ushr 24
    if (covers == 0xFF) return ink
    fun mixed(by: Int) = (((ink ushr by and 0xFF) * covers + (under ushr by and 0xFF) * (0xFF - covers) + 127) / 0xFF) shl by
    return OPAQUE or mixed(16) or mixed(8) or mixed(0)
}

// ------------------------------------------------------------ before there is any land

/** The colours of the bare land, the app's own: its sky, from the [top] down to the hills, with stars in it by night, those hills, the grass, what grows in that, and its heather. */
private class Bare(val top: Int, val low: Int, val stars: Int?, val hills: Int, val near: Int, val grass: Int, val blades: Int, val heather: Int)
private val BY_DAY = Bare(argbOf("#b49cdb"), argbOf("#f4f6f3"), null, argbOf("#cdead6"), argbOf("#a5d2b3"), argbOf("#7cb98e"), argbOf("#5b9a6e"), argbOf("#b49cdb"))
private val BY_NIGHT = Bare(argbOf("#0e100f"), argbOf("#3a2a63"), argbOf("#e2e6e1"), argbOf("#25332b"), argbOf("#1f3d2c"), argbOf("#17301f"), argbOf("#1f3d2c"), argbOf("#5b3e8a"))

/** So many colours its sky has. */
private const val BANDS = 9

/** Sky, hills and grass in the app's own colours, as high in [frame] as the land's would be: what there is before the server has said how that is, or where there is none. */
private fun bareLand(frame: LandFrame, night: Boolean): Pixels {
    val c = if (night) BY_NIGHT else BY_DAY
    val line = LINE - frame.top
    val far = IntArray(frame.across) { x -> line - 22 - (9 * sin(x / 23.0) + 5 * sin(x / 9.0 + 2)).roundToInt() }
    val near = IntArray(frame.across) { x -> line - 7 - (6 * sin(x / 31.0 + 4) + 2 * sin(x / 11.0)).roundToInt() }
    val sky = IntArray(BANDS) { over((0xFF * (BANDS - 1 - it) / (BANDS - 1) shl 24) or (c.top and 0xFFFFFF), c.low) }
    val band = (line / BANDS).coerceAtLeast(1)
    // From one of its colours to the next it goes by every fourth pixel, and then by every other one.
    fun skyAt(x: Int, y: Int): Int {
        val left = band - y % band
        val next = if (left > 5) false else if (left > 3) (x + 2 * y) % 4 == 0 else (x + y) % 2 == 0
        return sky[(y / band + if (next) 1 else 0).coerceAtMost(BANDS - 1)]
    }
    val argb = IntArray(frame.across * frame.rows) { i ->
        val (x, y) = i % frame.across to i / frame.across
        if (y >= line) c.grass else if (y >= near[x]) c.near else if (y >= far[x]) c.hills else skyAt(x, y)
    }
    fun dot(x: Int, y: Int, ink: Int) { if (x in 0 until frame.across && y in 0 until frame.rows) argb[y * frame.across + x] = ink }
    var seed = 7
    fun next(most: Int): Int { seed = (seed * 1103515245 + 12345) and 0x7FFFFFFF; return (seed ushr 8) % most }
    if (c.stars != null) repeat(frame.across * line / 700) { dot(next(frame.across), next((line - 60).coerceAtLeast(1)), c.stars) }
    // Tufts of three blades, and now and then a sprig of heather.
    repeat(frame.across * (frame.rows - line).coerceAtLeast(0) / 90) {
        val (x, y) = next(frame.across) to line + 3 + next((frame.rows - line).coerceAtLeast(1))
        if (it % 6 == 0) { for (k in 0..2) dot(x, y - k, c.blades); for (k in 2..4) dot(x + k % 2, y - k, c.heather); dot(x + 1, y - 3, c.heather) } else { dot(x, y, c.blades); dot(x + 1, y - 1, c.blades); dot(x + 2, y, c.blades) }
    }
    return Pixels(argb, frame.across, frame.rows)
}
