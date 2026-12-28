package com.silencelen.huginn.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Where the bubbles round the buddy go, a speech bubble, and a face at the edge of a window. Pure, in the pixels of whatever
 * they are shown in, and total: a window that is too small for all of it has them inside it still.
 */

/** A box in a window. Its right and its bottom are the first that are not in it. */
data class BubbleBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val wide: Int get() = right - left
    val tall: Int get() = bottom - top
    val x: Int get() = left + wide / 2
    val y: Int get() = top + tall / 2

    fun meets(other: BubbleBox): Boolean = left < other.right && other.left < right && top < other.bottom && other.top < bottom
    fun holds(other: BubbleBox): Boolean = other.left >= left && other.right <= right && other.top >= top && other.bottom <= bottom
    fun by(x: Int, y: Int): BubbleBox = BubbleBox(left + x, top + y, right + x, bottom + y)

    /** As large as it is, and in [window] as far as it fits: its top and its left end where it does not. */
    fun within(window: BubbleBox): BubbleBox =
        by(left.coerceAtMost(window.right - wide).coerceAtLeast(window.left) - left, top.coerceAtMost(window.bottom - tall).coerceAtLeast(window.top) - top)
}

/**
 * The places of some bubbles round a body, all of the same size: a round thing [ball] across, its name under it, and with that
 * [wide] and [tall]. They stand in an arc over it, [far] from its middle to either side and [high] above it, and that middle is a
 * little under its top, where its head is. Where there is no room for that the arc is somewhat wider, or goes round to the side
 * that is free, or there is a second one outside it. And where there is no arc to be had they stand in rows: over it, under it,
 * beside it, and at the very end before it.
 *
 * It keeps the form it has for as long as that fits: they do not jump about while somebody goes along in the garden.
 */
class BubbleRing(private val ball: Int, private val wide: Int, private val tall: Int, private val far: Int, private val high: Int) {
    private sealed interface Form

    /** Each of them so many degrees from straight up, and so many times as far away as the nearest are. */
    private class Arcs(val all: List<Pair<Float, Float>>) : Form
    private class Rows(val side: BubbleSide?, val across: Int) : Form

    private var last: Pair<Int, Form>? = null

    /** The places it has given last are only the ones that were left: before the body, or on each other. */
    var crowded = false
        private set

    /** Whether so many of them have a place round this [body] where none is on another, on that, or on what is [under] it. */
    fun fits(count: Int, body: BubbleBox, window: BubbleBox, under: BubbleBox? = null): Boolean =
        count <= 0 || Room(body, window, under).run { arcs(count) != null || rows(count, window).any { it is Rows && it.side != null && sound(count, it) != null } }

    /** The first is the one furthest to the left, and they go on as the hands of a clock do, the outer ones after the inner. [under] the body there may be something else that they leave free. */
    fun places(count: Int, body: BubbleBox, window: BubbleBox, under: BubbleBox? = null): List<BubbleBox> {
        if (count <= 0) return emptyList()
        val room = Room(body, window, under)
        last?.takeIf { it.first == count && !crowded }?.let { (_, form) -> room.sound(count, form)?.let { return it } }
        crowded = false
        room.arcs(count)?.let { last = count to it; return room.places(count, it) }
        for (form in rows(count, window)) room.sound(count, form)?.let { last = count to form; crowded = form is Rows && form.side == null; return it }
        last = null
        crowded = true
        return room.places(count, Rows(null, (window.wide / wide).coerceIn(1, count))).map { it.within(window) }
    }

    /** The compact ones first: a row as long as the window has nothing to do with whoever stands under it. */
    private fun rows(count: Int, window: BubbleBox): List<Form> {
        val most = (window.wide / wide).coerceIn(1, count)
        val good = ceil(sqrt(count * SHAPE)).toInt().coerceAtMost(most)
        return listOf(BubbleSide.OVER, BubbleSide.UNDER, BubbleSide.RIGHT, BubbleSide.LEFT, null).flatMap { side -> ((good..most) + (good - 1 downTo 1)).map { Rows(side, it) } }
    }

    /** What there is round this [body] in the [window]. */
    private inner class Room(val body: BubbleBox, val window: BubbleBox, val under: BubbleBox?) {
        private fun free(it: BubbleBox) = window.holds(it) && !it.meets(body) && under?.meets(it) != true
        private fun at(degrees: Float, grown: Float): BubbleBox {
            val at = degrees * PI / 180
            val (x, y) = body.x + (sin(at) * far * grown).roundToInt() to body.top + body.tall / HEAD - (cos(at) * high * grown).roundToInt()
            return BubbleBox(x - wide / 2, y - ball / 2, x - wide / 2 + wide, y - ball / 2 + tall)
        }

        fun places(count: Int, form: Form): List<BubbleBox> = when (form) {
            is Arcs -> form.all.map { (degrees, grown) -> at(degrees, grown) }
            is Rows -> inRows(count, form, if (form.side == BubbleSide.UNDER && under != null) body.copy(bottom = maxOf(body.bottom, under.bottom)) else body, beside(form.side))
        }

        /** The part of the window for rows on that [side]. What is said beside the body may be as high as they are: they stand next to that. */
        private fun beside(side: BubbleSide?): BubbleBox = when {
            side != BubbleSide.OVER || under == null || under.top >= body.top -> window
            under.right <= body.left -> window.copy(left = under.right)
            under.left >= body.right -> window.copy(right = under.left)
            else -> window
        }

        fun sound(count: Int, form: Form): List<BubbleBox>? = places(count, form).takeIf { all ->
            all.all { if (form is Rows && form.side == null) window.holds(it) else free(it) } && all.indices.none { a -> (0 until a).any { b -> all[a].meets(all[b]) } }
        }

        /** From where to where an arc of that size is free, in degrees: of several such parts the one over the body rather than one beside it. Null: nowhere. */
        private fun span(grown: Float): ClosedFloatingPointRange<Float>? {
            var best: Pair<Float, ClosedFloatingPointRange<Float>>? = null
            var from: Float? = null
            for (n in -HALF..HALF + 1) {
                val degrees = n * FINE
                if (n <= HALF && free(at(degrees, grown))) { if (from == null) from = degrees } else from?.let { first ->
                    val to = degrees - FINE
                    val cost = (if (first > 0) first else if (to < 0) -to else 0f) - (to - first) * 0.6f
                    if (best.let { it == null || cost < it.first }) best = cost to first..to
                    from = null
                }
            }
            return best?.second
        }

        /** So many of them in there, [step] degrees from each other and as near to straight up as they can. [turned] is where the middle of that is, and [short] what it lacks. */
        private inner class Arc(count: Int, val grown: Float, room: ClosedFloatingPointRange<Float>, step: Float = STEPS[0]) {
            private val wish = ((count - 1) * step).coerceAtMost(ROUND)
            private val long = wish.coerceAtMost(room.endInclusive - room.start)
            val turned = 0f.coerceAtMost(room.endInclusive - long / 2).coerceAtLeast(room.start + long / 2)
            val short = wish - long
            val all = List(count) { n -> (if (count == 1) turned else turned - long / 2 + long * n / (count - 1)) to grown }
        }

        /** The best there is. Null: there is none. */
        fun arcs(count: Int): Form? {
            var best: Pair<Float, Form>? = null
            fun tell(cost: Float, both: List<Pair<Float, Float>>) {
                if (best.let { it != null && cost >= it.first }) return
                // Whatever leads back is always at the left end.
                val first = both.minBy { (degrees, grown) -> sin(degrees * PI / 180) * grown }
                val all = listOf(first) + (both - first)
                Arcs(all).let { if (sound(count, it) != null) best = cost to it }
            }
            val spans = HashMap<Float, ClosedFloatingPointRange<Float>?>()
            fun room(grown: Float) = spans.getOrPut(grown) { span(grown) }
            GROWN.forEachIndexed { n, grown ->
                val inner = room(grown) ?: return@forEachIndexed
                STEPS.forEachIndexed { k, step -> Arc(count, grown, inner, step).let { tell(n * 3 + k + abs(it.turned) / 20 + it.short / 40, it.all) } }
                if (count >= SECOND && n < SECOND) OUTER.forEachIndexed { k, more ->
                    val outer = room(grown + more) ?: return@forEachIndexed
                    for (some in 1 until count) {
                        val (a, b) = Arc(some, grown, inner) to Arc(count - some, grown + more, outer)
                        tell(6 + n * 3 + k + (abs(a.turned) + abs(b.turned)) / 40 + (a.short + b.short) / 80 + abs(some.toFloat() / count - INNER) * 6, a.all + b.all)
                    }
                }
            }
            return best?.second
        }
    }

    /** So many in a row, the last row in the middle under the others, in the room there is on that side of it. */
    private fun inRows(count: Int, form: Rows, body: BubbleBox, window: BubbleBox): List<BubbleBox> {
        val down = (count + form.across - 1) / form.across
        val (long, high) = form.across * wide to down * tall
        // Only along the side it is on is it put into the window: it would come to stand before it else.
        val all = when (form.side) {
            BubbleSide.OVER -> BubbleBox(body.x - long / 2, body.top - high, body.x - long / 2 + long, body.top).let { it.by(it.within(window).left - it.left, 0) }
            BubbleSide.UNDER -> BubbleBox(body.x - long / 2, body.bottom, body.x - long / 2 + long, body.bottom + high).let { it.by(it.within(window).left - it.left, 0) }
            BubbleSide.RIGHT -> BubbleBox(body.right, body.y - high / 2, body.right + long, body.y - high / 2 + high).let { it.by(0, it.within(window).top - it.top) }
            BubbleSide.LEFT -> BubbleBox(body.left - long, body.y - high / 2, body.left, body.y - high / 2 + high).let { it.by(0, it.within(window).top - it.top) }
            null -> BubbleBox(body.x - long / 2, body.y - high / 2, body.x - long / 2 + long, body.y - high / 2 + high).within(window)
        }
        return List(count) { n ->
            val row = n / form.across
            val here = if (row == down - 1) count - row * form.across else form.across
            val from = all.left + (all.wide - here * wide) / 2
            BubbleBox(from + n % form.across * wide, all.top + row * tall, from + (n % form.across + 1) * wide, all.top + (row + 1) * tall)
        }
    }

    private companion object {
        /** An arc goes round by so many degrees at the most. From one to the next it is the first of [STEPS], or more where they are on each other else. It is looked for in steps of [FINE]. */
        const val ROUND = 202f
        val STEPS = listOf(50f, 60f, 67f)
        const val FINE = 5f
        const val HALF = 36

        /** So many times as large as it would like to be, and by so much is a second one larger. From so many on there may be two. */
        val GROWN = listOf(1f, 1.15f, 1.3f, 1.45f, 1.6f, 1.8f)
        val OUTER = listOf(0.75f, 0.9f, 1.05f, 1.2f, 1.35f)
        const val SECOND = 4
        /** So many of them all are in the inner one, if they can. */
        const val INNER = 0.62f

        /** This part of the body is over the middle of an arc. And so much wider than high are rows. */
        const val HEAD = 8
        const val SHAPE = 1.6f
    }
}

/** On which side of something a bubble is. */
enum class BubbleSide { OVER, UNDER, LEFT, RIGHT }

/**
 * A speech bubble is in this [box], on that [side] of what it is about. Its tail points at that from the edge nearest to it, and is
 * [tail] from the left end of that edge, or from its top. Null: it is in the middle of nothing, and has none.
 */
data class SpeechPlace(val box: BubbleBox, val side: BubbleSide?, val tail: Int)

/**
 * Where a speech bubble goes, [wide] by [tall], that belongs to [of]: over it, or else under it, or beside it, as long as it is in
 * [window] with all of it. With none of those it lies over it as far up as it goes.
 *
 * @param gap how long its tail is, and [corner] how near to a corner of it that may be
 */
fun speechPlace(of: BubbleBox, wide: Int, tall: Int, window: BubbleBox, gap: Int, corner: Int): SpeechPlace {
    fun at(left: Int, top: Int) = BubbleBox(left, top, left + wide, top + tall)
    val over = at(of.x - wide / 2, of.top - gap - tall)
    val under = at(of.x - wide / 2, of.bottom + gap)
    val right = at(of.right + gap, of.y - tall / 2)
    val left = at(of.left - gap - wide, of.y - tall / 2)
    val side = when {
        over.top >= window.top -> BubbleSide.OVER
        under.bottom <= window.bottom -> BubbleSide.UNDER
        right.right <= window.right -> BubbleSide.RIGHT
        left.left >= window.left -> BubbleSide.LEFT
        else -> null
    }
    val box = when (side) {
        BubbleSide.OVER, null -> over
        BubbleSide.UNDER -> under
        BubbleSide.RIGHT -> right
        BubbleSide.LEFT -> left
    }.within(window)
    val upright = side == BubbleSide.LEFT || side == BubbleSide.RIGHT
    val long = if (upright) box.tall else box.wide
    val tail = if (upright) of.y - box.top else of.x - box.left
    return SpeechPlace(box, side, if (long <= 2 * corner) long / 2 else tail.coerceIn(corner, long - corner))
}

/**
 * Where a few words about somebody at [of] go, at the most [most] wide and with that as high as [tallAt] says: under their feet, or beside
 * them on the side with more room, or over them. Never on them, as long as there is any room in the [window] that is not theirs.
 *
 * @param gap so far off them, and [least] so wide at the least they can be read beside them
 */
fun signPlace(of: BubbleBox, most: Int, window: BubbleBox, gap: Int, least: Int, tallAt: (wide: Int) -> Int): BubbleBox {
    val wide = most.coerceIn(0, window.wide)
    val tall = tallAt(wide)
    fun along(top: Int) = BubbleBox(of.x - wide / 2, top, of.x - wide / 2 + wide, top + tall).let { it.by(it.within(window).left - it.left, 0) }
    along(of.bottom + gap).let { if (it.bottom <= window.bottom) return it }
    val (left, right) = of.left - gap - window.left to window.right - of.right - gap
    fun beside(room: Int): BubbleBox {
        val (w, h) = minOf(most, room).let { it to tallAt(it) }
        val at = if (right >= left) of.right + gap else of.left - gap - w
        // With its foot where theirs is.
        return BubbleBox(at, of.bottom - h, at + w, of.bottom).let { it.by(0, it.within(window).top - it.top) }
    }
    val room = maxOf(left, right)
    if (room >= minOf(least, most)) beside(room).let { if (it.tall <= window.tall) return it }
    along(of.top - gap - tall).let { if (it.top >= window.top) return it }
    return if (room > 0) beside(room) else along(of.bottom + gap).within(window)
}

/**
 * Where a face at the edge of [window] goes that stands for something out of it, and at which edge: the one it is nearest to when somebody goes
 * straight there. Null: the middle of that is in the window. Then there is no need for one.
 */
fun edgePlace(of: BubbleBox, size: Int, window: BubbleBox): Pair<BubbleBox, BubbleSide>? {
    val side = when {
        of.x < window.left -> BubbleSide.LEFT
        of.x >= window.right -> BubbleSide.RIGHT
        of.y < window.top -> BubbleSide.OVER
        of.y >= window.bottom -> BubbleSide.UNDER
        else -> return null
    }
    val at = BubbleBox(of.x - size / 2, of.y - size / 2, of.x - size / 2 + size, of.y - size / 2 + size)
    return at.within(window) to side
}
