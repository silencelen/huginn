package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddyMeadow
import com.silencelen.huginn.data.BuddySheet

/*
 * How a buddy's sheet is played: which picture, where, and for how long. Pure, so
 * the composable that paints it holds a counter and nothing else.
 *
 * ⚠ TOTAL ON PURPOSE. A sheet is drawn once and then painted several times a
 * second for as long as the window is open, so a bad number in one (a picture that
 * is not there, a step of no time) must cost a skipped step, never a crash in the
 * draw phase or a loop that does not wait.
 */

/** The clips a sheet can have. */
object BuddyClips {
    /** What the buddy is doing, over and over. */
    const val NOW = "now"
    /** The same buddy on the move, over and over. */
    const val WALK = "walk"
    /** The same up a ladder, over and over. A sheet without it has its steps for that. */
    const val CLIMB = "climb"
    /** Its answer to a touch, once. */
    const val PETTED = "petted"
    const val POKED = "poked"
    /** It opens its eyes, looks at something, and shuts them again, once: only one that naps has this. */
    const val PEEKS = "peeks"
    /** The egg, over and over. */
    const val WAITING = "waiting"
    /** The egg opening, once, ending on the chick. */
    const val HATCHING = "hatching"
    /** A flag that goes up, once. */
    const val UP = "up"
}

/** One step: picture [frame] for [ms], moved by [dx], [dy] picture pixels from its place. */
data class BuddyStep(val frame: Int, val ms: Long, val dx: Int = 0, val dy: Int = 0)

/** A step is shown at least this long: a sheet full of zeros must not spin. */
const val BUDDY_STEP_MIN_MS = 30L
private const val BUDDY_STEP_MAX_MS = 60_000L

/** The steps of [clip] that can be shown; empty when the sheet has no such clip. */
fun BuddySheet.steps(clip: String): List<BuddyStep> = clips[clip].orEmpty().mapNotNull { s ->
    val frame = s.getOrNull(0)?.toInt() ?: return@mapNotNull null
    val ms = s.getOrNull(1) ?: return@mapNotNull null
    if (frame !in frames.indices || ms.isNaN()) return@mapNotNull null
    BuddyStep(
        frame = frame,
        ms = ms.toLong().coerceIn(BUDDY_STEP_MIN_MS, BUDDY_STEP_MAX_MS),
        // Something small can go as far as the largest picture does, such as a drop of rain.
        dx = (s.getOrNull(2) ?: 0.0).toInt().coerceIn(-BUDDY_SIZE_MAX, BUDDY_SIZE_MAX),
        dy = (s.getOrNull(3) ?: 0.0).toInt().coerceIn(-BUDDY_SIZE_MAX, BUDDY_SIZE_MAX),
    )
}

/** The milliseconds it takes for a pixel of its way, by how long its steps are. 0: it has none. */
fun BuddySheet.pace(): Float = steps(BuddyClips.WALK).sumOf { it.ms } * BuddyWalk.STEP / BuddyWalk.STRIDE

/** The largest picture a client will paint: a buddy is 32 by 32, and its kite with all of the string is the largest there is. */
const val BUDDY_SIZE_MAX = 192

/** Whether there is anything here to paint. */
fun BuddySheet.paintable(): Boolean = size in 1..BUDDY_SIZE_MAX && frames.isNotEmpty()

/**
 * Picture [frame] as `0xAARRGGBB`, row by row, 0 see-through. A short row, a
 * letter the palette does not have, or no such picture is see-through too.
 */
fun BuddySheet.pixels(frame: Int): IntArray = coloured(frames.getOrNull(frame).orEmpty(), palette, size, size)

internal fun coloured(rows: List<String>, palette: Map<String, String>, wide: Int, tall: Int): IntArray {
    val out = IntArray(wide * tall)
    // Each colour at the number of its letter: a garden has most of a million pixels to look up.
    val letters = palette.keys.filter { it.length == 1 }
    val ink = IntArray((letters.maxOfOrNull { it[0].code } ?: 0) + 1)
    for (letter in letters) ink[letter[0].code] = argbOf(palette.getValue(letter))
    for (y in 0 until minOf(tall, rows.size)) {
        val row = rows[y]
        for (x in 0 until minOf(wide, row.length)) row[x].code.let { if (it < ink.size) out[y * wide + x] = ink[it] }
    }
    return out
}

/** The widest and highest meadow a client will paint; the daemon's is 260 by 164. */
const val BUDDY_MEADOW_MAX = 1024

/** Whether there is a meadow here to paint, with a place in it for the buddy. */
fun BuddyMeadow.paintable(): Boolean =
    wide in 1..BUDDY_MEADOW_MAX && tall in 1..BUDDY_MEADOW_MAX && rows.isNotEmpty() && stand in 0 until wide && turf in 0 until tall

/** The meadow as `0xAARRGGBB`, row by row. */
fun BuddyMeadow.pixels(): IntArray = coloured(rows, palette, wide, tall)

/** What a client shows of a meadow, in its pixels: from [left] and [top], [wide] by [tall], with the buddy's feet at [x], [y] of that. */
data class BuddyCut(val left: Int, val top: Int, val wide: Int, val tall: Int, val x: Int, val y: Int)

/** So many rows under the turf are its feet, for what it has with it there. Null: this server does not say. */
val BuddyMeadow.under: Int? get() = (feet - turf).takeIf { it > 0 }

/** On either side of the buddy there is this much of the meadow, where nobody needs more. */
private const val BESIDE_IT = 28

/**
 * The part of this meadow that fits [wide] by [tall]: its middle, where its composition is, unless
 * that would leave the buddy out. The buddy stands [under] rows below the turf, and there are [below]
 * more under that. What is larger than the meadow is shown at its edge.
 *
 * With [onIt] it is what is around the buddy, which is then always in the middle: a picture may be wider
 * than the meadow, that goes on to both sides ([still]).
 *
 * @param beside on either side of the buddy there is this much of it, at least
 */
fun BuddyMeadow.cut(wide: Int, tall: Int, under: Int, below: Int, onIt: Boolean = false, beside: Int = BESIDE_IT): BuddyCut {
    val w = if (onIt) wide.coerceAtLeast(1) else wide.coerceIn(1, this.wide)
    val h = tall.coerceIn(1, this.tall)
    val most = minOf(beside, (w - 1) / 2)
    val left = if (onIt) stand - w / 2 else ((this.wide - w) / 2).coerceIn(stand - (w - 1 - most), stand - most).coerceIn(0, this.wide - w)
    val feet = (turf + under).coerceAtMost(this.tall - 1)
    val top = (feet + below - h).coerceIn(0, this.tall - h)
    return BuddyCut(left, top, w, h, stand - left, feet - top)
}

/** The ground under its feet where it stands: a row on each side of its soles, half as wide as these. */
internal val SHADE = listOf(10, 8)

/** The ground its feet leave dark in [cut] of this meadow, as rows of (row, first column, columns). */
fun BuddyMeadow.shaded(cut: BuddyCut): List<Triple<Int, Int, Int>> =
    if (argbOf(shade) == 0) emptyList() else shadeUnder(cut.x, cut.y)

/**
 * [cut] of this meadow with the picture [sheet] has of [step] of [clip] standing in it, as `0xAARRGGBB`, [BuddyCut.wide]
 * to a row: a still, for where nothing can move. Beyond its sides the meadow goes on as it looks in a mirror,
 * and so without a seam. [mirrored] the buddy looks to the right.
 */
fun BuddyMeadow.still(cut: BuddyCut, sheet: BuddySheet?, clip: String, mirrored: Boolean = false, step: Int = 0): IntArray {
    val all = pixels()
    val columns = IntArray(cut.wide) { (cut.left + it).mod(2 * wide).let { x -> if (x < wide) x else 2 * wide - 1 - x } }
    val out = IntArray(cut.wide * cut.tall) { all[(cut.top + it / cut.wide) * wide + columns[it % cut.wide]] }
    fun dot(x: Int, y: Int, ink: Int) { if (ink != 0 && x in 0 until cut.wide && y in 0 until cut.tall) out[y * cut.wide + x] = ink }
    val shown = sheet?.takeIf { it.paintable() }?.steps(clip)?.getOrNull(step) ?: return out
    for ((row, from, columns) in shaded(cut)) for (x in from until from + columns) dot(x, row, argbOf(shade))
    sheet.pixels(shown.frame).forEachIndexed { i, ink ->
        val x = (i % sheet.size + shown.dx).let { if (mirrored) sheet.size - 1 - it else it }
        dot(cut.x - sheet.size / 2 + x, cut.y - sheet.ground() + i / sheet.size + shown.dy, ink)
    }
    return out
}

/**
 * [art], [across] to a row, as [wide] by [tall] of the screen's pixels, [pixel] by [pixel] for one of its own. Its
 * last column may be cut, and its first row: its foot is the picture's. In a higher picture there is more of its
 * first row above it, as a meadow has more sky.
 */
fun magnified(art: IntArray, across: Int, pixel: Int, wide: Int, tall: Int): IntArray {
    val above = tall - art.size / across * pixel
    return IntArray(wide * tall) { i ->
        val y = (i / wide - above).coerceAtLeast(0) / pixel
        art[y * across + (i % wide / pixel).coerceAtMost(across - 1)]
    }
}

/** The row its feet stand on is the last but one: how many rows of a picture are above the ground. */
fun BuddySheet.ground(): Int = size - 1

/** What is drawn of a buddy, in picture pixels: from [left] and [top] up to, and without, [right] and [bottom]. */
data class BuddyExtent(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** The most that [clips] ever fill, their moves and all: where a hand can reach it, and the room it needs. Null: nothing. */
fun BuddySheet.extent(vararg clips: String): BuddyExtent? {
    var all: BuddyExtent? = null
    for (step in clips.flatMap(::steps).distinct()) pixels(step.frame).forEachIndexed { i, ink ->
        if (ink == 0) return@forEachIndexed
        val x = i % size + step.dx
        val y = i / size + step.dy
        all = all?.let { BuddyExtent(minOf(it.left, x), minOf(it.top, y), maxOf(it.right, x + 1), maxOf(it.bottom, y + 1)) }
            ?: BuddyExtent(x, y, x + 1, y + 1)
    }
    return all
}

/** The first row of its head, in the middle of the picture, where something can be put on it as it walks: its ears are on both sides of that. */
fun BuddySheet.brow(): Int {
    val art = steps(BuddyClips.WALK).firstOrNull()?.let { pixels(it.frame) } ?: return 0
    return (0 until size).firstOrNull { y -> (size * 3 / 8 until size * 5 / 8).any { x -> art[y * size + x] != 0 } } ?: 0
}

/** `#rrggbb` as an opaque colour, `#rrggbbaa` as one that lets that much through, and 0 (see-through) for anything else. */
fun argbOf(hex: String): Int {
    if (hex.length != 7 && hex.length != 9 || hex[0] != '#') return 0
    val rgb = hex.substring(1, 7).toIntOrNull(16)?.takeIf { it >= 0 } ?: return 0
    val covers = if (hex.length == 7) 0xFF else hex.substring(7).toIntOrNull(16)?.takeIf { it >= 0 } ?: return 0
    return (covers shl 24) or rgb
}

/**
 * How many screen pixels one picture pixel takes, for a picture that should be
 * about [wantedPx] across. Always whole: at 2.5 some columns of a face would be
 * two pixels wide and others three. On a tie the smaller, which is the one that
 * still fits.
 */
fun buddyPixel(wantedPx: Float, size: Int): Int {
    if (size <= 0 || wantedPx.isNaN()) return 1
    val exact = wantedPx / size
    val low = exact.toInt()
    return maxOf(1, if (exact - low > 0.5f) low + 1 else low)
}
