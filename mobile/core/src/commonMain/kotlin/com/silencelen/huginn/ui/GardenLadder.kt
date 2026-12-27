package com.silencelen.huginn.ui

import kotlin.math.min
import kotlin.math.roundToInt

/** A ladder that goes straight up, from its [foot] on the grass to its [top]: whoever has come up it stands there. */
data class GardenLadder(val foot: Pair<Int, Int>, val top: Pair<Int, Int>) {
    /** Somebody on it, so many rows [up] over the grass. */
    internal fun at(up: Int, clip: String, mirrored: Boolean): GardenSpot {
        val high = (foot.second - top.second).coerceAtLeast(1)
        return GardenSpot(foot.first + (top.first - foot.first) * up / high, foot.second - up, clip, mirrored, ladder = this)
    }

    companion object {
        /** The one that leads to the place [at], and has its foot [by] there. Null: there is none, or there is no sense in what the server says of it. */
        fun of(by: Pair<Int, Int>?, at: Pair<Int, Int>): GardenLadder? = by?.takeIf { it.second > at.second }?.let { GardenLadder(it, at) }
    }
}

/**
 * The buddy on a [ladder], from row [from] of that to row [to], as a function of the time since it began: hand over hand from one
 * rung to the next, and with each of them on the other side, as those go who climb to their nest ([GardenHandover]).
 */
class GardenClimb(private val ladder: GardenLadder, from: Int, to: Int) {
    /** What it takes hold of one after the other, in rows over the grass: it begins where it is, and rests at each for a moment. */
    private val rungs: List<Int> = buildList {
        val (here, there) = ladder.foot.second - from to ladder.foot.second - to
        add(here)
        val between = (1..(maxOf(here, there) - 1) / GardenHandover.PULL).map { it * GardenHandover.PULL }.filter { it > min(here, there) }
        addAll(if (there > here) between else between.asReversed())
        if (there != here) add(there)
    }

    val long: Long get() = rungs.lastIndex * GardenHandover.PULL_MS

    /** Where it is then. Once it is there it stands, on the ladder or on the grass before that. */
    fun at(ms: Long): GardenSpot {
        val n = (ms.coerceAtLeast(0) / GardenHandover.PULL_MS).toInt()
        if (n >= rungs.lastIndex) return ladder.at(rungs.last(), BuddyClips.NOW, side(rungs.lastIndex - 1)).let { if (rungs.last() > 0) it else it.copy(ladder = null) }
        val pulled = (ms % GardenHandover.PULL_MS / (GardenHandover.PULL_MS * PULLS)).coerceIn(0f, 1f)
        return ladder.at(rungs[n] + ((rungs[n + 1] - rungs[n]) * pulled * (2 - pulled)).roundToInt(), BuddyClips.WALK, side(n))
    }

    /** The same for each part of the ladder, up and down. */
    private fun side(n: Int): Boolean = n >= 0 && min(rungs[n], rungs[n + 1]) / GardenHandover.PULL % 2 == 1

    private companion object {
        /** It pulls for this part of the time, and rests for what is left. */
        const val PULLS = 0.65f
    }
}

/** Its way down from there, for whatever needs its feet on the grass. Null: it is on that. */
internal fun GardenSpot.down(): GardenClimb? = ladder?.let { GardenClimb(it, y, it.foot.second) }
