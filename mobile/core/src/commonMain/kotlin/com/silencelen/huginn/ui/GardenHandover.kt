package com.silencelen.huginn.ui

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * An old one that has handed over to its child and is still down there with it.
 *
 * @param waits where it stands, beside the place its egg lay
 * @param tree the foot of the family's tree, and [nest] where its feet are once it sits in its nest up there
 * @param town where the houses begin
 * @param pace the milliseconds it takes for a pixel
 */
data class GardenLeaving(
    val generation: Int, val waits: Pair<Int, Int>, val tree: Pair<Int, Int>, val nest: Pair<Int, Int>, val town: Pair<Int, Int>, val pace: Float,
)

/**
 * How that goes, as a function of the time since it began: its child comes to it, and it leads the way to the foot of the
 * tree. There they hold each other. It climbs up to its nest by itself, and its child dances it a goodbye, and goes back
 * to where the houses are.
 *
 * @param child where its child is when it begins, and [pace] the milliseconds that one takes for a pixel
 */
class GardenHandover(private val old: GardenLeaving, private val child: Pair<Int, Int>, private val pace: Float) {
    /**
     * @param old where the old one is. Null: it is up in its nest, as the others are.
     */
    data class Moment(val child: GardenSpot, val old: GardenSpot?, val over: Boolean = false) {
        /** The column somebody who watches it looks at. In a narrow view there is no room for both: this is about the old one. */
        val look: Int get() = (old ?: child).x
    }

    /** Which side of the old one its child is on: the one away from the tree, as it follows. 1: its right. */
    private val side = if (old.tree.first <= old.waits.first) 1 else -1
    private fun beside(it: Pair<Int, Int>, by: Int = BESIDE) = it.first + side * by to it.second + 1

    /** Where they say goodbye: before the trunk, and a little beside it. */
    private val foot = old.tree.first + side * BEFORE to old.tree.second + IN_FRONT
    private val under = old.nest.second + UNDER

    private val acts = Acts<Moment>().apply {
        val (waits, met) = old.waits to beside(old.waits)
        val here = beside(foot)
        // They look at each other, and go away from there to the tree. The pictures head to the left: right is mirrored.
        val toChild = side > 0
        val toOld = !toChild
        fun both(child: GardenSpot, old: GardenSpot?) = Moment(child, old)

        val comes = wayMs(child, met, pace).coerceAtMost(COMES_MS)
        act(comes) { t -> both(on(child, met, t, comes), GardenSpot(waits.first, waits.second, mirrored = on(child, met, t, comes).x > waits.first)) }
        act(GREET_MS) { both(GardenSpot(met.first, met.second, mirrored = toOld), GardenSpot(waits.first, waits.second, mirrored = toChild)) }

        val way = wayMs(waits, foot, old.pace).coerceAtMost(WAY_MS)
        act(way + LAG_MS) { t ->
            both(on(met, here, t - LAG_MS, way, mirrored = toOld), on(waits, foot, t, way, mirrored = toOld))
        }
        val there = GardenSpot(foot.first, foot.second, mirrored = toChild)
        act(TURN_MS) { both(GardenSpot(here.first, here.second, mirrored = toOld), there) }

        // In its arms, and to and fro.
        val near = beside(foot, NEAR)
        val step = wayMs(here, near, pace)
        act(step) { t -> both(on(here, near, t, step, mirrored = toOld), there) }
        act(HUG_MS) { t ->
            val sways = SWAY[(t / SWAY_MS % SWAY.size).toInt()]
            both(GardenSpot(near.first + sways, near.second, BuddyClips.PETTED, toOld), there.copy(x = there.x + sways, clip = BuddyClips.PETTED))
        }
        act(step) { t -> both(on(near, here, t, step, mirrored = toOld), there) }
        val stays = GardenSpot(here.first, here.second, mirrored = toOld)
        act(TURN_MS) { both(stays, there) }

        // Up the trunk by itself, one pull after the other, and from there with a leap into its nest.
        val trunk = old.tree
        val to = wayMs(foot, trunk, old.pace)
        act(to) { t -> both(stays, on(foot, trunk, t, to, mirrored = toOld)) }
        val high = (trunk.second - under).coerceAtLeast(0)
        val pulls = ceil(high / PULL.toFloat()).toInt()
        act(pulls * PULL_MS) { t ->
            val n = (t / PULL_MS).toInt()
            val pulled = ((t % PULL_MS) / (PULL_MS * PULLS)).coerceAtMost(1f)
            both(stays, GardenSpot(trunk.first, trunk.second, BuddyClips.WALK, mirrored = n % 2 == 1, up = ((n + pulled * (2 - pulled)) * high / pulls).roundToInt()))
        }
        act(LEAP_MS) { t ->
            val f = t / LEAP_MS.toFloat()
            val (x, y) = trunk.first + ((old.nest.first - trunk.first) * f).roundToInt() to under + (old.nest.second - under) * f
            both(stays, GardenSpot(x, trunk.second, BuddyClips.WALK, mirrored = old.nest.first > trunk.first, up = (trunk.second - y + arc(f, LEAP)).roundToInt()))
        }

        // It is up there, and looks down.
        act(LOOK_MS) { both(stays, null) }
        act(DANCE.size * BEAT_MS) { t ->
            val f = t % BEAT_MS / BEAT_MS.toFloat()
            val beat = DANCE[(t / BEAT_MS).toInt()]
            val from = DANCE.getOrElse((t / BEAT_MS).toInt() - 1) { Beat() }.x
            both(stays.copy(x = stays.x + (from + (beat.x - from) * f).roundToInt(), clip = BuddyClips.WALK, mirrored = beat.turns(f) xor toOld, up = arc(f, beat.high).roundToInt()), null)
        }
        act(WAVE_MS) { both(stays.copy(clip = BuddyClips.PETTED), null) }
        val home = wayMs(here, old.town, pace)
        act(home) { t -> both(on(here, old.town, t, home), null) }
        act(1) { both(GardenSpot(old.town.first, old.town.second, mirrored = old.town.first > here.first), null) }
    }

    val long: Long get() = acts.long

    fun at(ms: Long): Moment = acts.at(ms).copy(over = ms >= acts.long)

    /** One beat of the dance: it goes to [x] with a hop so [high], and turns round so often on the way. */
    private class Beat(val x: Int = 0, val high: Int = 0, val round: Int = 0) {
        fun turns(f: Float): Boolean = if (round == 0) x > 0 else (f * round).toInt() % 2 == 1
    }

    companion object {
        /** From one's middle to the other's while they go, and while they hold each other. */
        const val BESIDE = 24
        const val NEAR = 15

        /** They say goodbye so far before the trunk, and so many rows down the grass from it. */
        const val BEFORE = 19
        const val IN_FRONT = 5

        /** Its child does not take longer than this to come to it, however far away it was, nor they to the tree. */
        const val COMES_MS = 3_000L
        const val WAY_MS = 7_000L

        const val GREET_MS = 900L
        const val LAG_MS = 400L
        const val TURN_MS = 500L
        const val HUG_MS = 3_200L
        private const val SWAY_MS = 260L
        private val SWAY = listOf(0, 1, 1, 0, -1, -1)

        /** A pull takes it so far up the trunk, in the first part of its time. */
        const val PULL = 9
        const val PULL_MS = 340L
        private const val PULLS = 0.65f

        /** It leaps from so far under its nest, and so high over the straight way there. */
        private const val UNDER = 8
        private const val LEAP = 12
        const val LEAP_MS = 560L

        const val LOOK_MS = 800L
        const val BEAT_MS = 360L
        private val DANCE = listOf(Beat(-6, 5), Beat(6, 5), Beat(-6, 5), Beat(6, 5), Beat(0, 9, round = 4), Beat(0, 4), Beat(0, 4))
        const val WAVE_MS = 1_800L
    }
}

/** What happens one after the other, as a function of the time since it began. */
internal class Acts<T> {
    private class Act<T>(val from: Long, val at: (Long) -> T)
    private val all = mutableListOf<Act<T>>()

    /** How long all there is so far takes. */
    var long = 0L
        private set

    /** The next thing takes so [long], and is at any moment of that as [at] says. */
    fun act(long: Long, at: (Long) -> T) { all += Act(this.long, at); this.long += long.coerceAtLeast(0) }

    /** The next thing goes on until [end], and there is none when that is over already. */
    fun until(end: Long, at: (Long) -> T) { if (end > long) act(end - long, at) }

    /** At [ms]. After the end it stays as it was then. */
    fun at(ms: Long): T {
        val t = ms.coerceIn(0, (long - 1).coerceAtLeast(0))
        return all.last { it.from <= t }.let { it.at(t - it.from) }
    }
}

/** [high] in the middle of the way, [f] (0 to 1) of it, and on the ground at both ends. */
internal fun arc(f: Float, high: Int): Float = 4 * high * f * (1 - f)

/** So long takes the way [from] here [to] there, at this [pace] for a pixel. */
internal fun wayMs(from: Pair<Int, Int>, to: Pair<Int, Int>, pace: Float): Long = (max(abs(to.first - from.first), abs(to.second - from.second)) * pace).toLong()

/** On its way [from] here [to] there, which takes it so [long]: before that it has not set off, and after it, it stands there. */
internal fun on(from: Pair<Int, Int>, to: Pair<Int, Int>, t: Long, long: Long, mirrored: Boolean = to.first > from.first): GardenSpot {
    val f = if (long <= 0) 1f else (t / long.toFloat()).coerceIn(0f, 1f)
    return GardenSpot(
        from.first + ((to.first - from.first) * f).roundToInt(), from.second + ((to.second - from.second) * f).roundToInt(),
        if (f > 0f && f < 1f) BuddyClips.WALK else BuddyClips.NOW, mirrored,
    )
}
