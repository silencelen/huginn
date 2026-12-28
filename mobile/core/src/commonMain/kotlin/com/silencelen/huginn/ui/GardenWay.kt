package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenFound
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenScene
import kotlin.math.roundToInt

/**
 * A stretch of a way: from [at] it is where the next one begins after [ms], in a straight line. In the middle of that it is so many pixels [up] in the air.
 * It goes by this [clip]. One that takes no time at all is no way: it is there at once.
 *
 * @param high so many pixels over that row it is all the time, on its swing
 * @param right which way it looks on it. Null: where it goes.
 */
data class GardenStretch(val at: Pair<Int, Int>, val ms: Long, val up: Int = 0, val clip: String = BuddyClips.NOW, val high: Int = 0, val right: Boolean? = null)

/**
 * A way that ends where it began, and which the buddy goes along again and again by itself, as when it rides a wave.
 *
 * @param right whether it looks to the right where it has not gone anywhere yet
 */
class GardenWay(val all: List<GardenStretch>, private val right: Boolean) {
    /** Once along all of it takes so long. */
    val long: Long = all.sumOf { it.ms }

    private fun next(n: Int): GardenStretch = all[(n + 1) % all.size]
    private fun ends(n: Int): Pair<Int, Int> = next(n).at

    /** So long it stays at the very beginning: there it can stop. Where it does not stay at all it has only that moment for it. */
    val rests: Long = all.indices.takeWhile { ends(it) == all.first().at }.sumOf { all[it].ms }.coerceAtLeast(MOMENT_MS)

    /** Which way it looks on each stretch: where it goes, or else as on the one before. */
    private val looks: List<Boolean> = all.indices.runningFold(right) { was, n -> (ends(n).first - all[n].at.first).let { if (it == 0) was else it > 0 } }.drop(1)

    /** Whether it is where it can stop, so long after it set out for the first time. */
    fun rests(ms: Long): Boolean = ms % long < rests

    /** The stretch it is on then, and for how long it has been on that. */
    private fun on(ms: Long): Pair<Int, Long> {
        var t = ms.coerceAtLeast(0) % long
        var n = 0
        while (n < all.lastIndex && t >= all[n].ms) t -= all[n++].ms
        return n to t
    }

    /** For so long it has been on one of these [stretches] then, counted from the first of those that follow each other. */
    fun since(ms: Long, stretches: Collection<Int>): Long {
        var (n, t) = on(ms)
        if (n !in stretches) return 0
        while (n > 0 && n - 1 in stretches) t += all[--n].ms
        return t
    }

    /** Where it is then, and on which stretch. */
    fun at(ms: Long): GardenSpot {
        val (n, t) = on(ms)
        val (from, to) = all[n].at to ends(n)
        val f = t / all[n].ms.coerceAtLeast(1).toFloat()
        // Back at the beginning it looks as it did when it came in, and not as before it had gone anywhere.
        val back = ms >= long && ms % long < rests
        return GardenSpot(
            from.first + ((to.first - from.first) * f).roundToInt(), from.second + ((to.second - from.second) * f).roundToInt(), all[n].clip,
            mirrored = all[n].right ?: if (back) looks.last() else looks[n], up = arc(f, all[n].up).roundToInt() + (all[n].high + (next(n).high - all[n].high) * f).roundToInt(), leg = n,
        )
    }

    companion object {
        /** The least there is to a way that is one. */
        private const val LEAST_MS = 1_000L
        private const val MOMENT_MS = 400L

        /** The one there is of this trip. None where it stays in one place, or where there is no sense in what the server says of it. */
        fun of(on: GardenOuting): List<GardenStretch> = of(on.way, on.at)

        /** The one it goes along at home, beside what it has built, by the same rules. */
        fun of(busy: GardenBusy): List<GardenStretch> = of(busy.scene?.takeIf { it.room == null }?.way ?: busy.way, busy.at)

        /** The one of what it gets up to by itself, which begins wherever it says. In a room that begins [from] that column of it. */
        fun of(scene: GardenScene, from: Int = 0): List<GardenStretch> = scene.way.shifted(from).let { of(it, it.firstOrNull()?.at) }

        /** What it does once when somebody comes upon it: that begins and ends somewhere else. */
        fun of(found: GardenFound, from: Int = 0): List<GardenStretch> = found.way.shifted(from).let { of(it, it.firstOrNull()?.at) }

        private fun List<GardenLeg>.shifted(from: Int): List<GardenLeg> = if (from == 0) this else map { leg -> leg.copy(at = leg.at.mapIndexed { n, v -> if (n == 0) v - from else v }) }

        private fun of(way: List<GardenLeg>, at: List<Int>?): List<GardenStretch> = way.map { GardenStretch(it.at.place() ?: return emptyList(), it.ms.coerceAtLeast(0), it.up.coerceAtLeast(0), it.clip, it.high.coerceAtLeast(0), it.right) }
            .takeIf { it.size > 1 && it.first().at == at?.place() && it.sumOf(GardenStretch::ms) >= LEAST_MS }.orEmpty()
    }
}
