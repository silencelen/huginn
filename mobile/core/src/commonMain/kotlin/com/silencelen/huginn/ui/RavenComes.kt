package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddySheet
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Huginn brings the first egg: it flies in with that in a red cloth, sets it down, flies on, comes to stand there and
 * turns to have a look at it, bows, and is gone again over the chats, with the cloth.
 *
 * Where everything is at a moment of that, in pixels of the pictures, from the place the egg gets: along, and down. Pure,
 * so that whoever paints it holds a clock and nothing else. The pictures head to the left, and so this does: it comes in
 * from the right, by the edge the egg is near to, and leaves by the other one, where there is room for it to stand.
 *
 * @param near how many pixels there are from the egg's place to the edge it comes in by
 * @param far and to the one it leaves by
 * @param knot how far over the foot of the egg its claws hold the cloth
 * @param bow how long it bows
 * @param toes how far its toes reach under its foot where it stands
 * @param beak how far it reaches before its claws in the air, and [tail] how far behind them
 * @param behind how much of it there is behind its feet where it stands
 */
class RavenComes(
    private val near: Int, private val far: Int, private val knot: Int, private val bow: Long, private val toes: Int = 0,
    private val beak: Int = BEAK, private val tail: Int = TAIL, private val behind: Int = BEHIND,
) {
    /** One of them at [x], [y]: that is where its foot is. It has been playing [clip] for [since] milliseconds, and looks back where it has [turned]. */
    data class On(val clip: String, val since: Long, val x: Float, val y: Float, val turned: Boolean = false)

    /** The [cloth] is over the [egg], and the [raven] over both. Null: it is not there. */
    data class Moment(val raven: On?, val egg: On, val cloth: On?)

    /** Beside the egg there is as much room as it needs. Where the edge is near it stands closer, and the end of its tail is over that. */
    private val beside = minOf(BESIDE, far - behind).coerceAtLeast(CLOSE).toFloat()

    /** It leaves once it has bowed, and [ends] when it is out of sight. */
    val leaves = BOWS_MS + bow + STANDS_MS
    val ends = leaves + AWAY_MS

    fun at(ms: Long): Moment {
        val t = ms.coerceIn(0, ends)
        val egg = On(BuddyClips.WAITING, 0, 0f, 0f)
        if (t < DOWN_MS) {
            // Slower and slower, and lower and lower, a little up and down with its wings.
            val u = eased(t, DOWN_MS, SLOWS_MS)
            val x = (near + beak + 1) * (1 - u)
            val y = minOf(0f, -HIGH * (1 - u.pow(1.6f)) + 2 * sin(t / 210f))
            return Moment(On(FLIES, t, x, y - knot), egg.copy(x = x, y = y), On(BuddyClips.NOW, t, x, y))
        }
        val cloth = On(BuddyClips.NOW, t, 0f, 0f).takeIf { t < BOWS_MS + bow / 2 }
        if (t < LANDS_MS) {
            // It lets go, and comes down beyond that in a bow.
            val u = eased(t - DOWN_MS, LANDS_MS - DOWN_MS, 300)
            return Moment(On(FLIES, t, -beside * u, -knot * (1 - u) - toes * u - HOPS * sin(PI.toFloat() * u)), egg, cloth)
        }
        if (t < leaves) {
            val bows = t - BOWS_MS
            val (clip, since) = if (bows < 0) BuddyClips.NOW to t - LANDS_MS else if (bows < bow) BOWS to bows else BuddyClips.NOW to bows - bow
            return Moment(On(clip, since, -beside, -toes.toFloat(), turned = true), egg, cloth)
        }
        if (t >= ends) return Moment(null, egg, null)
        val u = (t - leaves) / AWAY_MS.toFloat()
        val way = far + tail + 1 - beside
        val (x, y) = -beside - way * u.pow(1.25f) to -toes - (way * CLIMBS).coerceIn(RISES) * u.pow(0.8f)
        return Moment(On(FLIES, t, x, y), egg, On(EMPTY, t, x, y + knot))
    }

    companion object {
        /** It in the air, the cloth's knot in its claws, and as it bows, once. */
        const val FLIES = "flies"
        const val BOWS = "bows"

        /** The cloth with nothing in it. */
        const val EMPTY = "empty"

        /** The egg is down, it stands beside that, it bows. */
        const val DOWN_MS = 2600L
        const val LANDS_MS = 3700L
        const val BOWS_MS = 5600L

        /** How long it stands there after that, and is under way until it is out of sight. */
        private const val STANDS_MS = 400L
        private const val AWAY_MS = 2400L

        /** For how long it slows down over the place. */
        private const val SLOWS_MS = 1500L

        /** So high over the ground it comes in, and so high it rises as it goes: by so much of its way, and between these two. */
        private const val HIGH = 66
        private const val CLIMBS = 0.8f
        private val RISES = 60f..128f
        private const val HOPS = 10

        /** So far from the egg it stands where there is room, and at the least: as it bows its beak comes to the side of that. */
        private const val BESIDE = 50
        private const val CLOSE = 42

        /** So far its beak reaches before its claws in the air, its tail behind them, and behind its feet on the ground, where nothing else is known. */
        private const val BEAK = 53
        private const val TAIL = 42
        private const val BEHIND = 30

        /** From 0 to 1 in [long], and slower for the last [soft] of it. */
        private fun eased(t: Long, long: Long, soft: Long): Float {
            val all = long - soft / 2f
            val left = (long - t).coerceIn(0, long)
            return if (left < soft) 1 - left.toFloat() * left / (2 * soft * all) else t.coerceIn(0, long) / all
        }
    }
}

/** What Huginn brings the first egg with: itself, and the cloth. */
data class BuddyBrings(val raven: BuddySheet, val cloth: BuddySheet) {
    /** So many rows over the foot of the egg the cloth is held. */
    val knot: Int get() = (cloth.foot.getOrElse(1) { cloth.ground() } - (cloth.knot.getOrNull(1) ?: cloth.extent(BuddyClips.NOW)?.top ?: 0)).coerceAtLeast(0)

    /** All of them can be shown. */
    val sound: Boolean get() = raven.paintable() && cloth.paintable() && listOf(RavenComes.FLIES, BuddyClips.NOW, RavenComes.BOWS).all { raven.steps(it).isNotEmpty() } &&
        cloth.steps(BuddyClips.NOW).isNotEmpty() && cloth.steps(RavenComes.EMPTY).isNotEmpty()

    private val toes: Int get() = ((raven.extent(BuddyClips.NOW)?.bottom ?: 0) - 1 - raven.foot.getOrElse(1) { raven.ground() }).coerceAtLeast(0)

    fun way(near: Int, far: Int): RavenComes {
        val (air, foot) = raven.extent(RavenComes.FLIES) to (raven.foot.firstOrNull() ?: (raven.size / 2))
        val behind = (listOf(BuddyClips.NOW, RavenComes.BOWS).mapNotNull { raven.extent(it)?.right }.maxOrNull() ?: raven.size) - foot
        return RavenComes(near, far, knot, raven.steps(RavenComes.BOWS).sumOf { it.ms }, toes, beak = foot - (air?.left ?: 0), tail = (air?.right ?: raven.size) - foot, behind = behind)
    }
}
