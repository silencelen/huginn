package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenRockets
import kotlin.math.roundToInt

/** The rockets it is to light, [of] which kind and for which day: they stand [at] this place, it goes [from] there to light them, and has its [stand] to look at them. */
data class GardenRocketing(val of: GardenRockets, val at: Pair<Int, Int>, val from: Pair<Int, Int>, val stand: Pair<Int, Int>) {
    /** The columns there is something to be seen in, from the edge of the first that opens to where it stands. */
    val all: IntRange get() = (of.opens.mapNotNull { it.at.place()?.first } + at.first).let { opens -> minOf(opens.min(), stand.first) - WIDE..maxOf(opens.max() + WIDE, stand.first + GardenStroll.BODY) }

    /** Somebody can look at all of that in this [land]: at where they and the buddy stand, and at the middle of what there is to be seen. */
    fun isIn(land: GardenPicture): Boolean = listOf(at, from, stand).all { (x, y) -> x in 0 until land.wide && y in 0 until land.tall } && (all.first + all.last) / 2 in 0 until land.wide

    /** So far to each side goes one that has opened. */
    private companion object { const val WIDE = 30 }
}

/** These with their places. Null: the server does not say where they are. */
fun GardenRockets.placed(): GardenRocketing? = GardenRocketing(this, at.place() ?: return null, from.place() ?: return null, stand.place() ?: return null)

/**
 * It lights three rockets, goes a few steps away from them, and looks: one after the other they go up and open, and it hops at each.
 *
 * @param child where the buddy is as it begins, and [pace] the milliseconds it takes for a pixel
 */
class GardenLaunch(all: GardenRocketing, child: Pair<Int, Int>, pace: Float) {
    /**
     * @param lit so long ago it has lit them, in milliseconds. Null: not yet.
     * @param done the last of them is out
     */
    data class Moment(val child: GardenSpot, val lit: Long?, val done: Boolean, val over: Boolean)

    /** They are lit, and the last of them is out, so long after it began. */
    private val lit: Long
    private val out: Long
    private val acts = Acts<GardenSpot>()

    init {
        val (from, stand) = all.from to all.stand
        // It looks at them from both places. The pictures head to the left.
        fun looks(at: Pair<Int, Int>) = GardenSpot(at.first, at.second, mirrored = all.at.first > at.first)
        val comes = wayMs(child, from, pace).coerceAtMost(COMES_MS)
        acts.act(comes) { t -> on(child, from, t, comes) }
        acts.act(REACHES_MS) { t -> looks(from).copy(up = arc(t / REACHES_MS.toFloat(), REACHES).roundToInt()) }
        lit = comes + REACHES_MS / 2
        val goes = wayMs(from, stand, pace).coerceAtMost(GOES_MS)
        acts.act(goes) { t -> on(from, stand, t, goes) }
        val opens = all.of.opens.map { lit + it.goes + UP_MS }.sorted()
        for (one in opens) {
            acts.until(one) { looks(stand) }
            acts.act(HOP_MS) { t -> looks(stand).copy(up = arc(t / HOP_MS.toFloat(), HIGH).roundToInt()) }
        }
        out = (opens.lastOrNull() ?: (lit + UP_MS)) + OPENS_MS
        acts.until(out) { looks(stand) }
        acts.act(GLAD_MS) { t -> with(GardenGame) { looks(stand).glad(t, HIGH, GLAD_MS) } }
    }

    val long: Long get() = acts.long

    fun at(ms: Long): Moment = Moment(acts.at(ms), (ms - lit).takeIf { it >= 0 }, done = ms >= out, over = ms >= long)

    companion object {
        /** It is on its way to them no longer than this, and as long to its place, where it is before the first of them opens. */
        const val COMES_MS = 3_000L
        const val GOES_MS = 1_300L

        /** It reaches up to them, so high and for so long, and in the middle of that they are lit. */
        const val REACHES_MS = 460L
        private const val REACHES = 5

        /** A rocket goes up for this long before it opens, and none is there longer than this after that. */
        const val UP_MS = 800L
        const val OPENS_MS = 2_900L

        /** So long is a hop, and so high. */
        const val HOP_MS = 480L
        private const val HIGH = 5
        const val GLAD_MS = 2_400L
    }
}
