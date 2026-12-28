package com.silencelen.huginn.ui

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.random.Random

/*
 * What somebody plays with the buddy while they are with it on a trip ([GardenGame.Kind.away]): they fly its kite, hold
 * something sweet over its fire, have stones hop over the water, and look for a treasure. Each of them begins with its way to
 * where that is, and is over by itself once nobody goes on with it.
 */

/** From where it is, as [child], it goes [to] the place for a game, and looks to the [right] there or to the left. */
internal class GardenThere(private val child: GardenSpot, private val to: Pair<Int, Int>, private val right: Boolean, pace: Float) {
    /** It is there after this. However far that is, nobody waits for it for longer. */
    val long = wayMs(child.x to child.y, to, pace / GardenFetch.QUICK).coerceAtMost(MOST_MS)

    fun at(ms: Long): GardenSpot = if (ms < long) on(child.x to child.y, to, ms, long) else GardenSpot(to.first, to.second, mirrored = right)

    private companion object { const val MOST_MS = 4_000L }
}

// ------------------------------------------------------------ something sweet

/**
 * It holds something sweet over the fire, white at first, then golden, then brown, and then it burns: nobody knows quite when.
 * Whoever [take]s it out while it is golden has done it just right. Left there it burns, and comes out by itself.
 *
 * @param place where it sits for that
 * @param chance how long it takes this time, from 0 to 1
 */
class GardenRoast(child: GardenSpot, place: Pair<Int, Int>, right: Boolean, pace: Float, chance: Float = Random.nextFloat()) : GardenGame {
    enum class Done(val wire: String) { WHITE("white"), GOLDEN("golden"), BROWN("brown"), BURNT("burnt") }

    /**
     * @param sweet what it has on its stick. Null: nothing, or not any more.
     * @param out they have taken it out, and that is how it came out
     * @param smoke since when there is some, in milliseconds
     */
    data class Now(val sweet: Done? = null, val out: Done? = null, val smoke: Long? = null) : GardenGame.Toy

    override val kind = GardenGame.Kind.ROAST
    private val there = GardenThere(child, place, right, pace)

    /** From when on it is over the fire, and from when on it is each of those. */
    private val holds = there.long + SITS_MS
    private val golden = holds + WHITE_MS + (chance.coerceIn(0f, 1f) * WHITE_MORE_MS).toLong()
    private val brown = golden + GOLDEN_MS
    private val burnt = brown + BROWN_MS
    private var out: Long? = null

    /** They have had enough before there was anything over the fire. */
    private var left = false

    private fun done(ms: Long): Done = when { ms < golden -> Done.WHITE; ms < brown -> Done.GOLDEN; ms < burnt -> Done.BROWN; else -> Done.BURNT }

    /** Somebody takes it out, so long after it began. False: there is nothing over the fire yet, or not any more. */
    fun take(ms: Long): Boolean {
        if (ms < holds || out != null || left) return false
        out = ms
        return true
    }

    /** They have had enough, so long after it began: it is taken out. With nothing over the fire yet that is all, and nobody has roasted anything. */
    fun ends(ms: Long) { if (!take(ms) && out == null) left = true }

    override val played: GardenPlayed? get() = out?.let { GardenPlayed(kind, done = done(it).wire) }

    override fun at(ms: Long): GardenGame.Moment {
        if (left || ms < there.long) return GardenGame.Moment(there.at(ms), toy = Now(), over = left)
        // Somebody has forgotten it.
        if (out == null && ms >= burnt + LEFT_MS) out = burnt + LEFT_MS
        val sits = there.at(there.long)
        val smoke = (ms - burnt).takeIf { it >= 0 }
        val out = out ?: return GardenGame.Moment(sits, toy = Now(done(ms).takeIf { ms >= holds }, smoke = smoke))
        val how = done(out)
        val t = ms - out - LOOKS_MS
        // It looks at it first, and then it is gone.
        val now = Now(how.takeIf { t < 0 }, how, smoke.takeIf { how == Done.BURNT && t < SMOKES_MS })
        val eats = t.coerceAtLeast(0)
        val glad = when (how) { Done.GOLDEN -> GLAD_MS; Done.BROWN -> GLAD_MS / 2; else -> 0L }
        val it = when {
            t < 0 -> sits
            eats < glad -> with(GardenGame) { sits.glad(eats, GLAD_HIGH, glad) }
            // Cold inside, or black: it shakes itself.
            glad == 0L && eats < SHAKES_MS -> sits.copy(clip = BuddyClips.POKED)
            else -> sits
        }
        return GardenGame.Moment(it, hearts = eats.takeIf { how == Done.GOLDEN && t >= 0 }, toy = now, won = t >= 0, over = t >= OVER_MS)
    }

    companion object {
        /** It sits down first. Then it is white for this long, and for up to so much longer. */
        const val SITS_MS = 400L
        const val WHITE_MS = 2_200L
        const val WHITE_MORE_MS = 2_200L

        /** Golden it is for this long, whoever has to be told of it included, and brown for that. Burnt, it is left there no longer than this. */
        const val GOLDEN_MS = 2_600L
        const val BROWN_MS = 1_500L
        const val LEFT_MS = 3_000L

        const val LOOKS_MS = 700L
        const val GLAD_MS = 2_800L
        private const val GLAD_HIGH = 6
        private const val SHAKES_MS = 700L
        private const val SMOKES_MS = 1_500L

        /** How it came out is told for as long as that. */
        const val OVER_MS = 3_000L
    }
}

// ------------------------------------------------------------ stones

/**
 * They throw stones over the water, one after the other, from beside the buddy: it counts how often each of them hops. That is
 * over once nobody has thrown one for a while, or they have had enough.
 *
 * @param place where it stands for that
 * @param hops where a stone can touch the water, one after the other
 */
class GardenStones(child: GardenSpot, private val place: Pair<Int, Int>, private val right: Boolean, private val hops: List<Pair<Int, Int>>, pace: Float) : GardenGame {
    /** A stone is on column [x] and row [y], and so many pixels [up] over that. */
    data class Stone(val x: Int, val y: Int, val up: Int)

    /** Where one has touched the water, so many milliseconds ago. */
    data class Ring(val x: Int, val y: Int, val ms: Long)

    /**
     * @param stone the one that flies, or the one it holds until it is thrown. Null: there is none just now.
     * @param rings what is to be seen of them on the water
     * @param count so often the last one has hopped by now. Null: none has, or that is long ago.
     * @param best it has not hopped as often before
     * @param ready another one can be thrown
     */
    data class Now(val stone: Stone? = null, val rings: List<Ring> = emptyList(), val count: Int? = null, val best: Boolean = false, val ready: Boolean = false) : GardenGame.Toy

    /** One that was thrown at [from], and hops [many] times. */
    private class Thrown(val from: Long, val many: Int, val best: Boolean) {
        /** When it touches the water for the [n]th time, from 0 on, and when it is gone. */
        fun touches(n: Int): Long = from + FIRST_MS + n * HOP_MS
        val gone = touches(many - 1) + SINKS_MS
    }

    override val kind = GardenGame.Kind.STONES
    private val there = GardenThere(child, place, right, pace)
    private val all = mutableListOf<Thrown>()

    /** They have had enough, so long after it began. */
    private var enough: Long? = null
    private val most: Int get() = all.maxOfOrNull { it.many } ?: 0
    private fun ready(ms: Long): Boolean = enough == null && ms >= there.long + TAKES_MS && (all.lastOrNull()?.let { ms >= it.gone + TAKES_MS } ?: true)

    /** Somebody throws one, so long after it began, [well] as that is (0 to 1). False: there is none to be thrown just now. */
    fun throws(ms: Long, well: Float): Boolean {
        if (!ready(ms)) return false
        val many = (1 + well.coerceIn(0f, 1f) * (hops.size - 1)).roundToInt().coerceIn(1, hops.size)
        all += Thrown(ms, many, many > most)
        return true
    }

    /** How well the next one goes, for which somebody has pressed while there was none yet. */
    private var next: Float? = null

    /** The same by a press, which cannot be too early: it is thrown as soon as there is one. [luck] is from 0 to 1. */
    fun press(ms: Long, luck: Float) { if (enough == null && !throws(ms, pressed(luck))) next = pressed(luck) }

    /** They have had enough, so long after it began: what is on its way still gets there. */
    fun ends(ms: Long) { next = null; if (enough == null) enough = max(ms, all.lastOrNull()?.let { it.gone + COUNTS_MS } ?: 0) }

    override val played: GardenPlayed? get() = most.takeIf { it > 0 }?.let { GardenPlayed(kind, hops = it) }

    private val side = if (right) 1 else -1
    private val hand = place.first + side * HAND to place.second

    private fun flies(it: Thrown, ms: Long): Stone? {
        if (ms >= it.touches(it.many - 1)) return null
        val n = if (ms < it.touches(0)) -1 else ((ms - it.touches(0)) / HOP_MS).toInt()
        val (from, to) = (if (n < 0) hand else hops[n]) to hops[n + 1]
        val f = if (n < 0) (ms - it.from) / FIRST_MS.toFloat() else (ms - it.touches(n)) / HOP_MS.toFloat()
        val high = if (n < 0) HAND_UP * (1 - f) + arc(f, FIRST_HIGH) else arc(f, 1) * HOP_HIGH * LESS.pow(n)
        return Stone(from.first + ((to.first - from.first) * f).roundToInt(), from.second + ((to.second - from.second) * f).roundToInt(), high.roundToInt())
    }

    override fun at(ms: Long): GardenGame.Moment {
        if (ms < there.long) return GardenGame.Moment(there.at(ms), toy = Now(), over = enough != null)
        next?.let { if (throws(ms, it)) next = null }
        val last = all.lastOrNull()
        val quiet = ms - (last?.gone ?: there.long)
        if (quiet >= WAITS_MS) ends(ms)
        val rings = all.takeLast(2).flatMap { one -> List(one.many) { n -> hops[n].let { (x, y) -> Ring(x, y, ms - one.touches(n)) } }.filter { it.ms in 0 until RINGS_MS } }
        val count = last?.takeIf { ms < it.gone + COUNTS_MS }?.let { one -> (0 until one.many).count { ms >= one.touches(it) } }?.takeIf { it > 0 }
        val stands = there.at(there.long)
        val glad = last?.takeIf { it.best && it.many >= GOOD }?.let { ms - it.touches(it.many - 1) }?.takeIf { it in 0 until GLAD_MS }
        val stone = last?.let { flies(it, ms) } ?: Stone(hand.first, hand.second, HAND_UP).takeIf { ready(ms) }
        val over = enough?.let { ms >= it } == true
        return GardenGame.Moment(
            if (glad == null) stands else with(GardenGame) { stands.glad(glad, GLAD_HIGH, GLAD_MS) }, hearts = glad,
            toy = Now(stone, rings, count, best = last?.best == true && last.many > 1, ready = ready(ms)), won = over && last != null, over = over,
        )
    }

    companion object {
        /** From its middle to the stone in its hand, and how high it holds that. */
        const val HAND = 13
        const val HAND_UP = 9

        /** So long it takes to where a stone touches the water first, and from there to the next place, and how high that is: each time a little less. */
        const val FIRST_MS = 420L
        private const val FIRST_HIGH = 10
        const val HOP_MS = 330L
        private const val HOP_HIGH = 26f
        private const val LESS = 0.6f
        const val SINKS_MS = 250L
        const val RINGS_MS = 1_100L

        /** It takes up the next one after this. How often the last one hopped is told for so long. */
        const val TAKES_MS = 300L
        const val COUNTS_MS = 2_200L

        /** So many hops at least, and more than ever: it is glad about that. */
        const val GOOD = 3
        const val GLAD_MS = 1_700L
        private const val GLAD_HIGH = 6

        /** Nobody has thrown one for so long. */
        const val WAITS_MS = 14_000L

        /**
         * How well a stone is thrown by a hand that goes [fast], in the garden's pixels a second, and [up] of that upwards: quick and
         * flat is best, and not away from the water.
         *
         * @param luck from 0 to 1: no two of them hop alike
         */
        fun well(fast: Float, up: Float, right: Boolean, luck: Float): Float {
            val along = if (right) fast else -fast
            val all = hypot(fast, up)
            if (along <= 0 || all <= 0) return 0f
            val flat = (along / all).pow(2)
            return ((all - SLOW) / (QUICK - SLOW)).coerceIn(0f, 1f) * (0.3f + 0.7f * flat) + (luck - 0.5f) * LUCK
        }

        /** The same for one that is thrown by a press: mostly in the middle, and now and then all of the way. */
        fun pressed(luck: Float): Float = 0.15f + 0.95f * luck

        private const val SLOW = 40f
        private const val QUICK = 520f
        private const val LUCK = 0.3f
    }
}

// ------------------------------------------------------------ a treasure

/**
 * There is something in the ground. They [point] somewhere, and it goes there and digs: that was cold, warm or hot. Once it is
 * near enough there is a chest, and what is in that shines. The longer they look the nearer is near enough.
 *
 * @param across the columns in which it can dig, and [rows] the rows
 * @param lies where the treasure is
 */
class GardenDig(private val child: GardenSpot, private val across: IntRange, private val rows: IntRange, private val lies: Pair<Int, Int>, private val pace: Float) : GardenGame {
    enum class Near { COLD, WARM, HOT, HERE }

    /** A chest on column [x] and row [y], so many pixels [up] out of its hole. [open]: since when it is, in milliseconds. */
    data class Chest(val x: Int, val y: Int, val up: Int, val open: Long? = null)

    /**
     * @param holes where it has dug, with the one it is at
     * @param digs what flies there now, on the right of it (true) or on its left
     * @param near how near that last one was
     * @param shown how much is still to be seen of all that, from 1 to 0
     * @param at how near the hole is that it digs just now: that is heard before it is said
     */
    data class Now(val holes: List<Pair<Int, Int>> = emptyList(), val digs: Boolean? = null, val near: Near? = null, val chest: Chest? = null, val shown: Float = 1f, val at: Near? = null) : GardenGame.Toy

    /** It sets off for the place [at] so long after it began, and stands [beside] that. */
    private class Hole(val at: Pair<Int, Int>, val from: GardenSpot, val beside: Pair<Int, Int>, val sets: Long, goes: Long, val near: Near) {
        val begins = sets + goes
        val ends = begins + DIGS_MS
        val right = at.first > beside.first
        fun child(ms: Long): GardenSpot = when {
            ms < begins -> on(from.x to from.y, beside, ms - sets, begins - sets)
            ms < ends -> GardenSpot(beside.first, beside.second, BuddyClips.WALK, mirrored = right)
            else -> GardenSpot(beside.first, beside.second, mirrored = right)
        }
    }

    override val kind = GardenGame.Kind.TREASURE
    private val holes = mutableListOf<Hole>()

    /** Where they have pointed while it was at another one. */
    private var next: Pair<Int, Int>? = null
    private var enough: Long? = null

    private val found: Hole? get() = holes.lastOrNull()?.takeIf { it.near == Near.HERE }

    /** They would like it to dig on column [x] and row [y], so long after it began. False: there is nothing to be looked for any more. */
    fun point(x: Int, y: Int, ms: Long): Boolean {
        if (enough != null || found?.let { ms >= it.begins } == true) return false
        next = x.coerceIn(across) to y.coerceIn(rows)
        // Where it has not begun yet it leaves that, and where it has it ends it first.
        if (holes.lastOrNull()?.let { ms in it.begins until it.ends } != true) goesOn(ms)
        return true
    }

    /** They have had enough, so long after it began. */
    fun ends(ms: Long) { if (enough == null && found?.let { ms >= it.begins } != true) enough = ms }

    override val played: GardenPlayed? get() = GardenPlayed(kind).takeIf { opened }
    private var opened = false

    private fun goesOn(ms: Long) {
        val to = next ?: return
        next = null
        val at = standing(ms)
        if (holes.lastOrNull()?.let { ms < it.begins } == true) holes.removeAt(holes.lastIndex)
        // On the side it comes from, unless there is no room for it.
        val side = if (at.x <= to.first) -1 else 1
        val beside = listOf(side, -side).map { to.first + it * BESIDE }.let { all -> all.firstOrNull { it in across } ?: all.first() } to (to.second - BEHIND).coerceAtLeast(rows.first)
        val far = hypot((to.first - lies.first).toFloat(), (to.second - lies.second) * DEEP)
        val reach = REACH + holes.size * MORE
        val near = when { far <= reach -> Near.HERE; far <= reach + HOT -> Near.HOT; far <= reach + WARM -> Near.WARM; else -> Near.COLD }
        holes += Hole(to, at, beside, ms, wayMs(at.x to at.y, beside, pace / GardenFetch.QUICK).coerceAtMost(GOES_MS), near)
    }

    private fun standing(ms: Long): GardenSpot = holes.lastOrNull()?.child(ms) ?: child.copy(clip = BuddyClips.NOW, up = 0)

    override fun at(ms: Long): GardenGame.Moment {
        val last = holes.lastOrNull()
        if (next != null && (last == null || ms >= last.ends)) goesOn(ms)
        val hole = holes.lastOrNull()
        val it = standing(ms)
        val done = holes.filter { ms >= it.begins + SEEN_MS }.map { it.at }
        val found = found?.takeIf { ms >= it.ends }
        if (found != null) {
            val t = ms - found.ends
            val open = (t - OPENS_MS).takeIf { it >= 0 }
            if (open != null) opened = true
            val chest = Chest(found.at.first, found.at.second, (RISES * (t / RISES_MS.toFloat()).coerceAtMost(1f)).roundToInt(), open)
            val glad = if (open == null || open >= GLAD_MS) it else with(GardenGame) { it.glad(open, GLAD_HIGH, GLAD_MS) }
            val over = OPENS_MS + GLAD_MS + LIES_MS
            return GardenGame.Moment(glad, hearts = open, toy = Now(done, near = Near.HERE, chest = chest, shown = ((over - t) / FADES_MS.toFloat()).coerceIn(0f, 1f)), won = open != null, over = t >= over)
        }
        val since = hole?.ends ?: 0
        if (enough == null && ms - since >= WAITS_MS) enough = ms
        val left = enough?.let { ms - it }
        val now = Now(
            done, digs = hole?.right.takeIf { hole != null && ms in hole.begins until hole.ends }, near = hole?.near.takeIf { hole != null && ms >= hole.ends },
            shown = if (left == null) 1f else (1 - left / FADES_MS.toFloat()).coerceIn(0f, 1f), at = hole?.near.takeIf { hole != null && ms in hole.begins until hole.ends },
        )
        return GardenGame.Moment(it, toy = now, over = left != null && left >= FADES_MS)
    }

    companion object {
        /** It stands so many columns beside the place, and so many rows behind it. */
        const val BESIDE = 24
        private const val BEHIND = 2

        /** It digs for this long. After so much of that there is a hole. The way there takes no longer than that. */
        const val DIGS_MS = 1_700L
        private const val SEEN_MS = 500L
        const val GOES_MS = 3_200L

        /** So near is near enough, and with each hole there is it is so much more. So many columns further is hot, or warm. A row counts more than a column. */
        const val REACH = 15f
        const val MORE = 3f
        const val HOT = 24f
        const val WARM = 70f
        private const val DEEP = 1.5f

        /** The chest comes up so far in this time, and opens after that. It is glad, and all of it is there for a while longer. */
        private const val RISES = 4
        const val RISES_MS = 700L
        const val OPENS_MS = 1_000L
        const val GLAD_MS = 2_800L
        private const val GLAD_HIGH = 6
        private const val LIES_MS = 1_200L
        const val FADES_MS = 600L

        /** Nobody has pointed anywhere for so long. */
        const val WAITS_MS = 25_000L
    }
}

// ------------------------------------------------------------ the kite

/** What the kite has to fly in: the columns that are seen, and the first row it can go up to. */
data class GardenSky(val across: IntRange, val top: Int)

/**
 * They hold its kite by the string, and it runs along underneath. The kite is on a long string and comes after the hand that
 * [pull]s it, over it and beyond. When that lets it come down low the buddy jumps for it. Whoever has had enough gives it back.
 *
 * @param place where it stands for that, and [roam] the columns it can run along
 * @param wind how much there is of that, from 0 to 2
 * @param sky what they see of it, by now
 */
class GardenKite(child: GardenSpot, private val place: Pair<Int, Int>, private val roam: IntRange, wind: Int, private val sky: () -> GardenSky, private val pace: Float) : GardenGame {
    /**
     * The kite is on column [x] and row [y].
     *
     * @param hand where the string ends: in somebody's hand, or else ([held] is false) in that of the buddy
     */
    data class Now(val x: Float, val y: Float, val hand: Pair<Float, Float>, val held: Boolean) : GardenGame.Toy

    override val kind = GardenGame.Kind.KITE
    private val there = GardenThere(child, place, right = true, pace)
    private val blows = wind.coerceIn(0, 2)

    /** Where the hand is, and where it is on its way to. */
    private var handX = place.first + HAND_X
    private var handY = place.second + HAND_Y
    private var toX = handX
    private var toY = handY

    /** Where the kite is, and how fast it goes, in pixels a second. */
    private var x = 0f
    private var y = 0f
    private var vx = 0f
    private var vy = 0f

    /** Where the buddy runs, and which way, and where the kite was a moment ago: it is there now. */
    private var under = place.first.toFloat()
    private var runs = 0
    private var right = true
    private val was = ArrayDeque<Float>()
    private var leaps: Long? = null

    /** All of that is as it was so long after it began. */
    private var done = there.long
    private var moved = there.long
    private var back: Long? = null

    /** The rows a hand can be in. */
    private val rows = place.second - 62f..place.second + 24f

    init {
        val (a, b) = hold(place.first.toFloat())
        x = a
        y = b
    }

    /** So it is in the buddy's hands, which stands on column [at]. */
    private fun hold(at: Float): Pair<Float, Float> = at + HOLD_X to place.second - HOLD_Y

    /** The hand is on column [x] and row [y] now, so long after it began. */
    fun pull(x: Float, y: Float, ms: Long) {
        if (back != null) return
        val seen = sky().across
        toX = x.coerceIn(seen.first.toFloat(), max(seen.first, seen.last).toFloat())
        toY = y.coerceIn(rows)
        moved = max(ms, there.long)
    }

    /** The hand goes so far from where it is. */
    fun by(dx: Float, dy: Float, ms: Long) = pull(toX + dx, toY + dy, ms)

    /** They give it back, so long after it began. */
    fun ends(ms: Long) { if (back == null) back = ms }

    override val played: GardenPlayed? get() = GardenPlayed(kind).takeIf { (back ?: done) - there.long >= FLOWN_MS }

    /** Where the kite would come to rest for the hand as it is, so long after it began. */
    private fun rests(ms: Long): Pair<Float, Float> {
        val high = LOW + (rows.endInclusive - handY) * (PULLS + blows * 0.15f)
        val t = ms / 1000f
        // Where they see only a little of the sky it does not lean or swing out of that.
        val seen = sky().across.let { it.last - it.first }
        val sways = min(5f + 5 * blows, seen * SWAYS_PART)
        val leans = min((LEANS + blows * 9) * high / 100, seen * LEANS_PART)
        val x = handX + leans + sways * sin(t * (1.3f + blows * 0.5f)) + sways * 0.35f * sin(t * 3.1f)
        val y = place.second - high + (3 + 2 * blows) * sin(t * (1.9f + blows * 0.4f) + 1)
        return x to y
    }

    private fun step(ms: Long) {
        val s = STEP_MS / 1000f
        handX += (toX - handX) * min(1f, s * HAND_FAST)
        handY += (toY - handY) * min(1f, s * HAND_FAST)
        val (seen, top) = sky()
        val back = back
        val (goalX, goalY) = if (back == null) rests(ms) else hold(under)
        // Coming home it is as quick as it has to be, and without any swing.
        val (pull, rest) = if (back == null) STIFF to SOFT else HOME_STIFF to HOME_SOFT
        vx += ((goalX - x) * pull - vx * rest) * s
        vy += ((goalY - y) * pull - vy * rest) * s
        x += vx * s
        y += vy * s
        if (back == null) {
            val (first, last) = seen.first + ROUND to max(seen.first, seen.last) - ROUND
            if (first < last && x !in first..last) { x = x.coerceIn(first, last); vx = 0f }
            val (up, down) = top + ROUND to place.second - LOWEST
            if (y !in up..down) { y = y.coerceIn(up, max(up, down)); vy = 0f }
        }
        was.addLast(x)
        val goal = (if (was.size > LATE_STEPS) was.removeFirst() else was.first()).coerceIn(roam.first.toFloat(), roam.last.toFloat())
        val far = goal - under
        // It stops when it is there, and sets off again only when that is some way off.
        if (back != null || abs(far) < (if (runs == 0) SETS else 1f)) runs = 0 else {
            runs = sign(far).toInt()
            right = runs > 0
            under += runs * min(abs(far), STEP_MS / (pace.coerceAtLeast(1f) / QUICK))
        }
        if (back == null && y > place.second - REACHES && abs(x - under) < REACHES_X && leaps.let { it == null || ms - it > AGAIN_MS }) leaps = ms
    }

    override fun at(ms: Long): GardenGame.Moment {
        if (ms < there.long) {
            val it = there.at(ms)
            val side = if (it.mirrored) 1 else -1
            val at = it.x + side * HOLD_X to it.y - HOLD_Y
            return GardenGame.Moment(it, toy = Now(at.first, at.second, at.first to at.second + STRING, held = false), over = back != null)
        }
        if (back == null && ms - moved >= WAITS_MS) ends(ms)
        // Whoever has been away for a while finds it where it was.
        if (ms - done > PAUSE_MS) done = ms - STEP_MS
        while (done + STEP_MS <= ms) { done += STEP_MS; step(done) }
        val back = back
        val column = under.roundToInt()
        val leap = leaps?.let { ms - it }?.takeIf { it < LEAPS_MS }
        val stands = GardenSpot(column, place.second, if (runs != 0) BuddyClips.WALK else BuddyClips.NOW, mirrored = right)
        val hearts = leaps?.let { ms - it }?.takeIf { it < GardenGame.HEARTS_MS }
        if (back != null) {
            val t = ms - back
            val lands = t >= LANDS_MS
            val glad = if (lands) with(GardenGame) { stands.copy(mirrored = true).glad(t - LANDS_MS, GLAD_HIGH, GLAD_MS) } else stands.copy(clip = BuddyClips.NOW, mirrored = true)
            val flown = played != null
            return GardenGame.Moment(
                glad.takeIf { flown } ?: glad.copy(clip = BuddyClips.NOW, up = 0), hearts = (t - LANDS_MS).takeIf { it >= 0 && flown } ?: hearts, toy = Now(x, y, under + HOLD_X to place.second - HAND_UP, held = false),
                won = lands && flown, over = t >= LANDS_MS + if (flown) GLAD_MS else 0,
            )
        }
        val it = if (leap == null) stands else stands.copy(clip = BuddyClips.PETTED, up = arc(leap / LEAPS_MS.toFloat(), LEAP).roundToInt())
        return GardenGame.Moment(it, hearts = hearts, toy = Now(x, y, handX to handY, held = true))
    }

    companion object {
        /** From its feet to its kite while it has that in its hands, and to the end of the string. */
        private const val HOLD_X = 11f
        private const val HOLD_Y = 26f
        private const val HAND_UP = 12f
        private const val STRING = 14f

        /** So far from the buddy they have the string at first. */
        const val HAND_X = -22f
        const val HAND_Y = -22f

        /** With their hand down on the grass it flies so high over that, and for each row further up so many more. For each hundred rows it leans so far over. */
        const val LOW = 46f
        const val PULLS = 1.55f
        const val LEANS = 34f

        /** But no further than this part of what they see, and it swings no further to each side than that one. */
        private const val LEANS_PART = 0.12f
        private const val SWAYS_PART = 0.09f

        /** It is drawn to where it would rest, and slowed down on its way: so it swings a little beyond. */
        private const val STIFF = 13f
        private const val SOFT = 3.1f
        private const val HOME_STIFF = 40f
        private const val HOME_SOFT = 11f
        private const val HAND_FAST = 16f

        /** Its middle stays so far from the ends of what they see, and so high over the grass. */
        private const val ROUND = 16f
        const val LOWEST = 40f

        /** So long later the buddy is where the kite was. It sets off when that is so far away, and runs so much faster than it walks. */
        private const val LATE_STEPS = 40
        private const val SETS = 8f
        private const val QUICK = 2.2f

        /** It jumps for a kite that is no higher over the grass than this, and no further to the side. */
        const val REACHES = 66f
        private const val REACHES_X = 18f
        const val LEAPS_MS = 560L
        const val LEAP = 20
        const val AGAIN_MS = 1_300L

        /** One step of all that, and how much of a pause is none. */
        const val STEP_MS = 10L
        private const val PAUSE_MS = 400L

        /** It has flown when it has been up for this long. Given back it comes down in that. */
        const val FLOWN_MS = 2_500L
        const val LANDS_MS = 900L
        const val GLAD_MS = 2_000L
        private const val GLAD_HIGH = 6

        /** Nobody has pulled at the string for so long. */
        const val WAITS_MS = 25_000L
    }
}
