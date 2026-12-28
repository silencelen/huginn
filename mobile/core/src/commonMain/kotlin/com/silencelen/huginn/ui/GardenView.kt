package com.silencelen.huginn.ui

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.data.GardenRoom
import com.silencelen.huginn.data.GardenSeats
import com.silencelen.huginn.data.GardenWork
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.roundToInt

/*
 * How the garden and its rooms fill a view. Pure, as the buddy's own pictures are ([BuddySheet.steps]), and total:
 * a picture with odd numbers in it is shown at its edge, or not at all.
 */

/** The widest and highest picture a client will paint; the daemon's garden is 2385 by 300, and 150 wider for each further tree. */
const val GARDEN_WIDE_MAX = 4096
const val GARDEN_TALL_MAX = 1024

/** Whether there is a picture here to paint, with ground in it. */
fun GardenPicture.paintable(): Boolean =
    wide in 1..GARDEN_WIDE_MAX && tall in 1..GARDEN_TALL_MAX && rows.isNotEmpty() && line in 1 until tall && behind?.paintable() != false

/** The picture as `0xAARRGGBB`, row by row. */
fun GardenPicture.pixels(): IntArray = coloured(rows, palette, wide, tall)

/**
 * The wall and the floor of a room's part that is not here yet, a colour for each row: as they are in this one, where nothing
 * is before them.
 *
 * ⚠ SOFTLY. By lamplight every other pixel of a wall is a shade lighter, and one column of that, drawn wide, is all stripes.
 */
fun GardenPicture.bareWall(): IntArray {
    val column = coloured(rows.map { it.getOrNull(bare.coerceIn(0, (wide - 1).coerceAtLeast(0)))?.toString().orEmpty() }, palette, 1, tall)
    // The ceiling, the wall and the floor, each by itself.
    val ends = listOf(0, crown.coerceIn(0, tall), line.coerceIn(0, tall), tall).sorted()
    return IntArray(tall) { y ->
        val (from, until) = ends.last { it <= y } to ends.first { it > y }
        val first = (y - SOFT / 2).coerceAtMost(until - SOFT).coerceAtLeast(from)
        val some = column.slice(first until (first + SOFT).coerceAtMost(until))
        listOf(24, 16, 8, 0).fold(0) { all, by -> all or (some.sumOf { it ushr by and 0xFF } / some.size shl by) }
    }
}

/** So many rows are blended into one of those. */
private const val SOFT = 12

/** The largest of the small pictures: what the buddy carries, a postcard's, and the cover of a book, which is the tallest of them. */
private const val SMALL_MAX = 192

/** Whether there is one of those here to paint. It has no ground in it. */
fun GardenPicture.small(): Boolean = wide in 1..SMALL_MAX && tall in 1..SMALL_MAX && rows.isNotEmpty()

/**
 * The part of a picture, or of several side by side, that somebody can go along in a view.
 *
 * @param pixel how many of the screen's pixels one of its own takes, across and down
 * @param from the column at the left end, and [across] how many there are from there to the right end: as many as
 *   the view is wide, at least
 * @param crown the view shows this many rows from the top of the picture, and under them those from [top] on
 * @param rows how many there are in the view, the last one cut by its edge as a rule
 */
data class GardenFit(val pixel: Int, val from: Int, val across: Int, val crown: Int, val top: Int, val rows: Int) {
    /** How far down the view row [y] of the picture is, in the picture's own pixels. */
    fun down(y: Int): Int = if (y < crown) y else y - top + crown
}

/** So much of a view is ground, where the picture leaves it a choice. */
private const val GROUND_PART = 0.3f

/**
 * How this picture, and those like it beside it, fill [wide] by [tall] screen pixels.
 *
 * It is drawn at [wanted] screen pixels for one of its own; at fewer where what has to be seen would not fit, and at
 * more where there is not enough of it for the view. What is left out is sky, or the wall over what hangs there, and
 * ground.
 *
 * @param columns how wide all of them are together
 * @param walk the columns there is something in: a view goes from one end of that to the other, and shows more only
 *   when it is wider
 * @param up the highest row of somebody who is there just now, and is to be seen as well. Null: nobody is.
 */
fun GardenPicture.fit(wide: Int, tall: Int, wanted: Int, columns: Int = this.wide, walk: IntRange = walked(), up: Int? = null): GardenFit {
    val across = columns.coerceAtLeast(1)
    val low = (seen.getOrElse(1) { this.tall - 1 }).coerceIn(line, this.tall - 1)
    val high = seen.getOrElse(0) { 0 }.let { minOf(it, up ?: it) }.coerceIn(0, line)
    val top = crown.coerceIn(0, high)
    var pixel = wanted.coerceAtLeast(1)
    while (pixel > 1 && tall / pixel < top + low - high + 1) pixel--
    while (pixel * across < wide || pixel * this.tall < tall) pixel++
    val rows = (tall + pixel - 1) / pixel
    // The first row under the crown: as much ground as looks right, and no more than leaves all in view that has to be
    // seen. In a view too small for that it is the ground that is seen, and who walks there.
    val last = (this.tall - rows + top).coerceAtLeast(top)
    val least = (low + 1 - (tall / pixel - top)).coerceIn(top, last)
    // Now and then something flies higher up than that: a view that is high enough has it all the time, and none is another size for it.
    val first = (line - (rows - (rows * GROUND_PART).roundToInt() - top)).coerceIn(least, high.coerceIn(least, last)).coerceAtMost((flies ?: high).coerceAtLeast(least))
    val need = ((wide + pixel - 1) / pixel).coerceAtMost(across)
    var from = walk.first.coerceIn(0, across - 1)
    var to = (walk.last + 1).coerceIn(from + 1, across)
    if (to - from < need) {
        from = ((from + to - need) / 2).coerceIn(0, across - need)
        to = from + need
    }
    return GardenFit(pixel, from, to - from, top, first, rows)
}

/** A column and a row, where a picture says them. */
fun List<Int>.place(): Pair<Int, Int>? = if (size > 1) this[0] to this[1] else null

/** Where one stands that sits with an egg, which is on its right there: whose egg it was waits here for its child. */
fun GardenPicture.waits(): Pair<Int, Int>? = egg.place()?.let { (x, y) -> x - WITH_IT to y + 2 }
private const val WITH_IT = 30

/** Where the houses begin: right after the silo. */
fun GardenPicture.town(): Pair<Int, Int>? = stand.place()?.let { (x, y) -> (places.firstOrNull { it.of == GardenPlace.SILO }?.let { it.x + it.wide + PAST_IT } ?: x) to y }
private const val PAST_IT = 14

/** Where the buddy stands at its party, or by its cake, and the column in the middle of all who are there when so [many] of the old ones come. */
fun GardenSeats.at(many: Int): Pair<Pair<Int, Int>, Int>? = (stand.place() ?: at.place())?.let { me ->
    val all = seats.take(many).mapNotNull { it.place()?.first } + me.first
    me to (all.min() + all.max()) / 2
}

/** The columns there is something in, all of them where the picture does not say. */
fun GardenPicture.walked(): IntRange {
    val from = walk.getOrElse(0) { 0 }.coerceIn(0, (wide - 1).coerceAtLeast(0))
    return from..(walk.getOrElse(1) { wide } - 1).coerceIn(from, (wide - 1).coerceAtLeast(from))
}

/** So many parts of a room are shown at most: what is wider than that no screen can lay out. */
const val ROOM_PARTS_MAX = 100

/** This room with its newest parts. Null: there is nothing in it to be shown. */
fun GardenRoom.newestParts(): GardenRoom? {
    if (wide !in 1..GARDEN_WIDE_MAX || parts.isEmpty()) return null
    val skipped = (parts.size - ROOM_PARTS_MAX).coerceAtLeast(0)
    return if (skipped == 0) this else copy(from = from + skipped, parts = parts.drop(skipped), newest = newest - skipped * wide, end = end - skipped * wide)
}

/** The rooms up a ladder have the name of what is under them, and this. */
private const val ATTIC = "-attic"

/** Whether this is one, and the house a room is in by its name. */
fun isAttic(room: String): Boolean = room.endsWith(ATTIC)
fun houseOf(room: String): String = room.removeSuffix(ATTIC)

/** The ground its feet leave dark, with its feet at [x], [y]: rows of (row, first column, columns), as in its meadow. */
fun shadeUnder(x: Int, y: Int): List<Triple<Int, Int, Int>> = SHADE.mapIndexed { i, half -> Triple(y - 1 + i, x - half, 2 * half) }

// ------------------------------------------------------------ works, close

/** A painting as `0xAARRGGBB`, row by row, as wide as its widest one: 0 where the paper is seen. */
fun GardenWork.paintingPixels(): IntArray {
    val colours = palette.map(::argbOf)
    val wide = rows.maxOfOrNull { it.length } ?: 0
    return IntArray(wide * rows.size) { i -> rows[i / wide].getOrNull(i % wide)?.digitToIntOrNull()?.let(colours::getOrNull) ?: 0 }
}

/** One note of a tune: it begins [from] sixteenths after the first and lasts [long], and [pitch] is its number on a keyboard, 60 for the middle C. */
data class TuneBar(val from: Int, val long: Int, val pitch: Int)

private val STEPS = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)

/** The number of a note such as `C#4` or `Bb3`. Null: it is a rest, or nothing this client can read. */
internal fun pitchOf(name: String): Int? {
    val step = STEPS[name.firstOrNull()] ?: return null
    val sharp = when (name.getOrNull(1)) { '#' -> 1; 'b' -> -1; else -> 0 }
    val octave = name.drop(if (sharp == 0) 1 else 2).toIntOrNull()?.takeIf { it in 0..9 } ?: return null
    return 12 * (octave + 1) + step + sharp
}

/** The notes of a tune that sound. A rest is a gap between them. */
fun GardenWork.bars(): List<TuneBar> = notes.sounding()

/** Those of what it hums. None: there is nothing yet. */
fun Buddy.hummed(): List<TuneBar> = hums.orEmpty().sounding()

private fun List<List<JsonPrimitive>>.sounding(): List<TuneBar> {
    var at = 0
    return mapNotNull { note ->
        val long = note.getOrNull(1)?.intOrNull?.coerceIn(0, 64) ?: 0
        val from = at
        at += long
        note.getOrNull(0)?.contentOrNull?.let(::pitchOf)?.takeIf { long > 0 }?.let { TuneBar(from, long, it) }
    }
}

/**
 * This garden with all that is there in the light it had in the [last] that was seen: until its land is painted what looks another way by night
 * than by day looks as it did, and then all of it changes at once. What was not there yet comes as it is, but for what moves by itself: that waits.
 */
fun GardenState.inTheLightOf(last: GardenState): GardenState {
    val (now, was) = (land ?: return this) to (last.land ?: return this)
    if (now.night == was.night && now.dusk == was.dusk && now.weather == was.weather) return this
    fun <K, V> Map<K, V>.by(those: Map<K, V>) = mapValues { (of, it) -> those[of] ?: it }
    return copy(
        garden = garden?.copy(moving = last.garden?.moving.orEmpty()), moving = last.moving,
        elders = elders.by(last.elders), old = old.by(last.old), things = things.by(last.things), hanging = hanging.by(last.hanging), held = held.by(last.held),
        flag = flag?.let { last.flag ?: it }, cosy = cosy?.let { last.cosy ?: it }, guests = guests?.let { last.guests ?: it }, parent = parent?.let { last.parent ?: it },
        cake = cake?.let { last.cake ?: it }, lantern = lantern?.let { last.lantern ?: it }, rockets = rockets?.let { last.rockets ?: it }, ball = ball?.let { last.ball ?: it },
        bush = bush?.let { last.bush ?: it }, lifted = lifted?.let { last.lifted ?: it }, bed = bed?.let { last.bed ?: it }, fire = fire?.let { last.fire ?: it },
    )
}
