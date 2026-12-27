package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenStory
import com.silencelen.huginn.data.GardenTelling
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * One of the old ones who come down to a party: from its [nest] down its [tree] to its [seat], each where its feet are.
 *
 * @param pace the milliseconds it takes for a pixel
 */
data class GardenComing(val generation: Int, val nest: Pair<Int, Int>, val tree: Pair<Int, Int>, val seat: Pair<Int, Int>, val pace: Float)

/**
 * The party there is because the buddy grows [to] another stage: where it stands [at] that, and who is [coming]. Or because
 * it is so many [years] since they met: then there is a [cake], where that says, and nobody grows. Or because it has a [story]
 * to tell. Or it is the other way round, and the first of those who are [coming] has something to tell ([telling]).
 */
data class GardenPartying(
    val to: String, val at: Pair<Int, Int>, val coming: List<GardenComing>, val cake: Pair<Int, Int>? = null, val years: Int = 0, val story: GardenStory? = null, val telling: GardenTelling? = null,
)

/**
 * How that goes, as a function of the time since it began: the old ones climb down and sit round it. It hops, for it can
 * hardly wait, and then it has grown, in a cloud of sparks. All of them are glad about that, and climb up again. Where there
 * is a cake it blows out the candles instead, and where there is a story it tells that, with one cloud after the other over its head.
 * Where one of the old ones tells something those are over that one, and the buddy sits still and listens.
 *
 * @param child where the buddy is when it begins, and [pace] the milliseconds it takes for a pixel
 */
class GardenParty(party: GardenPartying, child: Pair<Int, Int>, pace: Float) {
    /**
     * @param small it has not grown yet
     * @param old where each of those is that are down from the tree, by generation
     * @param glitters since when there are sparks round it, in milliseconds. Null: there are none yet.
     * @param grown it has, and stays so; or the candles are out, or all of the story is told
     * @param cake there is one, and since when its candles have been out, in milliseconds: below 0 they burn
     * @param cloud a story is told now, and has come to the cloud of this number
     * @param by the old one of this generation tells it. Null: the buddy does, or there is none.
     */
    data class Moment(
        val child: GardenSpot, val small: Boolean, val old: Map<Int, GardenSpot>, val glitters: Long?, val grown: Boolean, val over: Boolean, val cake: Long? = null, val cloud: Int? = null, val by: Int? = null,
    )

    private val hasCake = party.cake != null
    private val tells = party.story != null || party.telling != null

    /** The one of them that tells. Null: that is the buddy, or nobody does. */
    private val teller = party.coming.firstOrNull()?.takeIf { party.telling != null }

    /** All of them are there. */
    private val all: Long

    /** It has grown, or told all of it, and they go home. */
    private val grows: Long
    private val goes: Long
    private val coming: Map<Int, Acts<GardenSpot?>>
    private val self: Acts<GardenSpot>

    init {
        val (x, y) = party.at
        // They go before whoever sits there already.
        val low = (party.coming.map { it.seat.second } + y).max()
        fun GardenComing.way(back: Boolean) = listOf(tree, tree.first to low, seat).let { if (back) it.reversed() else it }
        fun GardenComing.under() = nest.second + UNDER
        fun GardenComing.high() = (tree.second - under()).coerceAtLeast(0)
        val down = party.coming.mapIndexed { i, one ->
            Acts<GardenSpot?>().apply {
                act(FIRST_MS + i * NEXT_MS) { null }
                act(LEAP_MS) { t -> one.leap(up = false, t) }
                val high = one.high()
                val slides = (high * SLIDE_MS).coerceIn(SLIDE_LEAST_MS, SLIDE_MOST_MS)
                act(slides) { t -> GardenSpot(one.tree.first, one.tree.second, BuddyClips.WALK, mirrored = t / HAND_MS % 2 == 1L, up = high - (high * t / slides).toInt()) }
                along(one.way(back = false), one.pace)
            }
        }
        val comes = wayMs(child, party.at, pace).coerceAtMost(COMES_MS)
        all = (down.map { it.long } + comes).max()
        val clouds = (party.story?.clouds ?: party.telling?.clouds)?.run { size.coerceAtLeast(1) } ?: 0
        fun once(t: Long) = if (t < HOP_MS) hop(t, EAGER_HIGH, HOP_MS) else 0
        grows = all + if (tells) clouds * CLOUD_MS else EAGER_MS + HOLDS_MS
        goes = grows + GLAD_MS

        // The last to come is the first to go, and nobody climbs over another.
        val climbs = HashMap<Pair<Int, Int>, Long>()
        for ((i, one) in party.coming.withIndex().reversed()) down[i].apply {
            // They look at the buddy, or at the one that tells.
            val sits = GardenSpot(one.seat.first, one.seat.second, mirrored = one.seat.first < (teller?.takeIf { it != one }?.seat?.first ?: x))
            if (one == teller) {
                until(all) { sits }
                for (n in 0 until clouds) act(CLOUD_MS) { t -> sits.copy(up = once(t)) }
            }
            until(grows + i * TURN_MS) { sits }
            val gets = goes + (party.coming.lastIndex - i) * TURN_MS
            val hops = gets - long
            until(gets) { t -> sits.copy(clip = BuddyClips.PETTED, up = hop(t, GLAD_HIGH, hops)) }
            along(one.way(back = true), one.pace)
            until((climbs[one.tree] ?: 0) + APART_MS) { GardenSpot(one.tree.first, one.tree.second) }
            climbs[one.tree] = long
            val high = one.high()
            val pulls = ceil(high / GardenHandover.PULL.toFloat()).toInt()
            act(pulls * PULL_MS) { t ->
                val n = (t / PULL_MS).toInt()
                val pulled = ((t % PULL_MS) / (PULL_MS * PULLS)).coerceAtMost(1f)
                GardenSpot(one.tree.first, one.tree.second, BuddyClips.WALK, mirrored = n % 2 == 1, up = ((n + pulled * (2 - pulled)) * high / pulls).roundToInt())
            }
            act(LEAP_MS) { t -> one.leap(up = true, t) }
        }
        coming = party.coming.withIndex().associate { (i, one) -> one.generation to down[i] }

        self = Acts<GardenSpot>().apply {
            act(comes) { t -> on(child, party.at, t, comes) }
            // It looks at the cake, at the one that tells, or to the tree they come down from. The pictures head to the left.
            val stands = GardenSpot(x, y, mirrored = (party.cake?.first ?: teller?.seat?.first ?: party.coming.firstOrNull()?.tree?.first ?: x) > x)
            until(all) { stands }
            // It tells it with all of its body: a hop with each cloud, and now to this side and now to that. While it listens it does not stir.
            if (teller != null) until(grows) { stands } else for (n in 0 until clouds) act(CLOUD_MS) { t -> stands.copy(mirrored = stands.mirrored != (t in TURNS_MS until 2 * TURNS_MS), up = once(t)) }
            if (!tells) act(EAGER_MS) { t -> stands.copy(up = hop(t, EAGER_HIGH, EAGER_MS)) }
            if (!tells) act(HOLDS_MS) { t -> stands.copy(x = x + (t / TREMBLE_MS % 2).toInt()) }
            act(GLAD_MS) { t -> stands.copy(clip = BuddyClips.PETTED, up = hop(t, GLAD_HIGH + 2, GLAD_MS)) }
            until(down.maxOfOrNull { it.long } ?: 0) { stands }
            act(WAVE_MS) { stands.copy(clip = BuddyClips.PETTED) }
        }
    }

    val long: Long = self.long

    fun at(ms: Long): Moment {
        // Once, and once again, and then it stays so.
        val grown = !hasCake && !tells
        val small = grown && (ms < grows - 2 * BLINK_MS || ms in grows - BLINK_MS until grows)
        val down = coming.mapNotNull { (n, acts) -> if (ms >= acts.long) null else acts.at(ms)?.let { n to it } }.toMap()
        return Moment(
            self.at(ms), small, down, (ms - all - EAGER_MS).takeIf { it >= 0 && grown }, grown = ms >= grows, over = ms >= long, cake = if (hasCake) ms - grows else null,
            cloud = ((ms - all) / CLOUD_MS).toInt().takeIf { tells && ms in all until grows }, by = teller?.generation,
        )
    }

    /** Out of its nest to the trunk, or the other way. */
    private fun GardenComing.leap(up: Boolean, t: Long): GardenSpot {
        val f = (t / LEAP_MS.toFloat()).let { if (up) it else 1 - it }
        val under = nest.second + UNDER
        return GardenSpot(
            tree.first + ((nest.first - tree.first) * f).roundToInt(), tree.second, BuddyClips.WALK, mirrored = (nest.first > tree.first) == up,
            up = (tree.second - under - (nest.second - under) * f + arc(f, LEAP)).roundToInt(),
        )
    }

    /** All of a [way] on foot, and no longer than [WALK_MS]. */
    private fun Acts<GardenSpot?>.along(way: List<Pair<Int, Int>>, pace: Float) {
        val legs = way.zipWithNext()
        val whole = legs.sumOf { (a, b) -> wayMs(a, b, pace) }
        val quick = if (whole > WALK_MS) WALK_MS / whole.toFloat() else 1f
        for ((from, to) in legs) (wayMs(from, to, pace) * quick).toLong().let { long -> act(long) { t -> on(from, to, t, long) } }
    }

    companion object {
        /** The first of them leaves its nest after this, and each of the others so much later. */
        const val FIRST_MS = 700L
        const val NEXT_MS = 700L
        const val LEAP_MS = 480L

        /** Down the trunk they slide, so long for a pixel of it, and change hands so often. */
        private const val SLIDE_MS = 14L
        private const val SLIDE_LEAST_MS = 300L
        private const val SLIDE_MOST_MS = 1_500L
        private const val HAND_MS = 220L

        /** Nobody is on the way to their seat longer than this, nor the buddy to where it stands. */
        const val WALK_MS = 2_600L
        const val COMES_MS = 3_000L

        /** It hops, and holds its breath, and then it has grown. In between it is as large as that for a blink. */
        const val EAGER_MS = 1_200L
        const val HOLDS_MS = 700L
        private const val TREMBLE_MS = 60L
        const val BLINK_MS = 170L
        const val GLAD_MS = 3_600L
        const val WAVE_MS = 1_000L

        /** So long there is each cloud over its head as it tells its story, and a third of that it looks to the other side. */
        const val CLOUD_MS = 3_000L
        private const val TURNS_MS = CLOUD_MS / 3

        /** One after the other they begin to hop, and get up. */
        private const val TURN_MS = 260L

        /** Whoever climbs is so far ahead of the next one. */
        private const val APART_MS = 900L
        private const val PULL_MS = 250L
        private const val PULLS = 0.65f
        private const val UNDER = 8
        private const val LEAP = 12
        private const val EAGER_HIGH = 3
        private const val GLAD_HIGH = 5
        private const val HOP_MS = 400L

        /** Up and down, and a moment on the ground: again and again, for as [long] as there is time for a whole one. */
        private fun hop(t: Long, high: Int, long: Long): Int = if (t - t % HOP_MS + HOP_MS > long) 0 else arc((t % HOP_MS / (HOP_MS * 0.7f)).coerceAtMost(1f), high).roundToInt()
    }
}
