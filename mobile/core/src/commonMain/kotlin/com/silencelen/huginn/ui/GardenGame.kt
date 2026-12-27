package com.silencelen.huginn.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * What somebody plays with the buddy out in the garden: what there is to be seen of that at any time since it began, all of
 * it in the picture's own pixels. The server hears of it once it is over ([Kind.wire]).
 */
sealed interface GardenGame {
    /** By the server's word for each. Those [away] are played where the buddy is on a trip, and the others at its home. */
    enum class Kind(val wire: String, val away: Boolean = false) {
        BALL("ball"), HIDE("hide"), LIFT("lift"), KITE("kite", away = true), ROAST("roast", away = true), STONES("stones", away = true), TREASURE("treasure", away = true);

        companion object { fun of(wire: String): Kind? = entries.firstOrNull { it.wire == wire } }
    }
    val kind: Kind

    /** What has become of it by now, for the server, when it can be over at any time. Null: nothing that it would hear of. The others have been played once they are [Moment.won]. */
    val played: GardenPlayed? get() = null

    /**
     * @param child where the buddy is
     * @param ball where its ball is. Null: that lies where it lay.
     * @param bushes those that have come up out of the grass
     * @param hides it is behind one of those, and can be looked for
     * @param under of the buddy nothing is painted from this row on: it is behind something. Null: all of it is there.
     * @param before it has come out from behind that, and stands before it
     * @param air it is in somebody's hand, or falls out of that
     * @param hearts since when there are some over it, in milliseconds, and [dust] at its feet, and leaves that [whirl] round it
     * @param toy what there is to be seen of a game that is played away from home
     * @param won it has been played, and only its gladness is left
     */
    data class Moment(
        val child: GardenSpot, val ball: Ball? = null, val bushes: List<Bush> = emptyList(), val hides: Boolean = false, val under: Int? = null, val before: Boolean = false, val air: Boolean = false,
        val hearts: Long? = null, val dust: Long? = null, val whirl: Long? = null, val toy: Toy? = null, val won: Boolean = false, val over: Boolean = false,
    )

    /** What is played with on a trip, at one moment: each of these games has its own. */
    sealed interface Toy

    /** A ball with its foot on column [x] and row [y], and so many pixels [up] over that. */
    data class Ball(val x: Int, val y: Int, val up: Int = 0, val rolls: Boolean = false)

    /**
     * A bush with its foot on column [x] and row [y], of which this part has [grown] out of the grass (0 to 1). It was
     * [shaken] so many milliseconds ago, and [leaves] have flown out of it for as long as that.
     */
    data class Bush(val x: Int, val y: Int, val grown: Float, val shaken: Long? = null, val leaves: Long? = null)

    fun at(ms: Long): Moment

    companion object {
        /** How long there are hearts over it, and dust at its feet. */
        const val HEARTS_MS = 1_700L
        const val DUST_MS = 600L

        private const val HOP_MS = 400L

        /** It is glad for so [long]: again and again it hops this [high], and lands before that is over. */
        internal fun GardenSpot.glad(t: Long, high: Int, long: Long): GardenSpot {
            val up = if (t - t % HOP_MS + HOP_MS > long) 0f else arc((t % HOP_MS / (HOP_MS * 0.7f)).coerceAtMost(1f), high)
            return copy(clip = BuddyClips.PETTED, up = up.roundToInt())
        }
    }
}

/** A game somebody has played with it: how often the best of their stones [hops], or how what they held over the fire is [done], by the server's word for that. */
data class GardenPlayed(val kind: GardenGame.Kind, val hops: Int? = null, val done: String? = null)

/**
 * How a ball has left somebody's hand: at column [from], so many pixels [up] over the grass, to come to rest at column [to],
 * after it was as [high] as that on its way.
 */
data class GardenThrow(val from: Int, val up: Int, val to: Int, val high: Int)

/**
 * They throw it a ball: up and over, and off the grass again twice, each time less. The buddy runs after that, takes it up
 * in its mouth, brings it back to where it [lay], and is glad.
 *
 * @param child where the buddy is as it is thrown, [rows] the ones it walks on, and [pace] the milliseconds it takes for a pixel
 */
class GardenFetch(private val lay: Pair<Int, Int>, private val thrown: GardenThrow, child: GardenSpot, rows: IntRange, pace: Float) : GardenGame {
    override val kind = GardenGame.Kind.BALL

    /** A long way takes the ball longer. */
    private val slow = sqrt(abs(thrown.to - thrown.from) / USUAL).coerceIn(0.6f, 1.25f)

    /** So long after it was thrown it is still, and where it is until then and from then on. */
    internal val rests = (FLIES_MS * slow).toLong()
    internal fun flies(t: Long): GardenGame.Ball {
        val gone = 1 - (1 - (t / rests.toFloat()).coerceIn(0f, 1f)).pow(1.7f)
        val x = thrown.from + ((thrown.to - thrown.from) * gone).roundToInt()
        var from = 0f
        for ((n, hop) in HOPS.withIndex()) {
            val (part, high) = hop
            val f = (t / rests.toFloat() - from) / part
            if (f < 1) return GardenGame.Ball(x, lay.second, (arc(f, 1) * thrown.high * high + if (n == 0) thrown.up * (1 - f) else 0f).roundToInt(), rolls = true)
            from += part
        }
        return GardenGame.Ball(x, lay.second, rolls = t < rests)
    }

    private class Both(val child: GardenSpot, val ball: GardenGame.Ball, val hearts: Long? = null)
    private val acts = Acts<Both>().apply {
        val row = (lay.second - UNDER_IT).coerceIn(rows)
        val stands = child.copy(clip = BuddyClips.NOW, mirrored = thrown.to > child.x, up = 0)
        act(LOOKS_MS) { t -> Both(stands, flies(t)) }
        // Up its ladder it comes down before it runs. The ball does not wait for that.
        val from = child.ladder?.foot ?: (child.x to child.y)
        child.down()?.let { down -> act(down.long) { t -> Both(down.at(t), flies(LOOKS_MS + t)) } }
        val sets = this.long
        val side = if (thrown.to >= child.x) 1 else -1
        // As near as its mouth has to be. It can be nearer than that already, and steps back.
        val near = thrown.to - side * REACHES to row
        val runs = wayMs(from, near, pace / QUICK).coerceAtMost(RUNS_MS)
        act(runs) { t -> Both(on(from, near, t, runs), flies(sets + t)) }
        val there = GardenSpot(near.first, near.second, mirrored = side > 0)
        until(rests + SNIFFS_MS) { t -> Both(there, flies(sets + runs + t)) }
        fun GardenSpot.has(way: Int, up: Float = 1f) = Both(this, GardenGame.Ball(x + way * MOUTH, lay.second, ((lay.second - y + HOLDS_AT + x / 5 % 2) * up).roundToInt()))
        act(TAKES_MS) { t -> there.has(side, (t / LIFTS_MS).coerceAtMost(1f)) }

        val back = if (lay.first >= near.first) 1 else -1
        val home = lay.first - back * BESIDE to row
        val brings = wayMs(near, home, pace).coerceAtMost(BRINGS_MS)
        act(brings) { t -> on(near, home, t, brings, mirrored = back > 0).has(back) }
        val stays = GardenSpot(home.first, home.second, mirrored = back > 0)
        val lies = GardenGame.Ball(lay.first, lay.second)
        act(PUTS_MS) { t ->
            val f = t / PUTS_MS.toFloat()
            Both(stays, GardenGame.Ball(home.first + back * (MOUTH + ((BESIDE - MOUTH) * f).roundToInt()), lay.second, ((lay.second - row + HOLDS_AT) * (1 - f * f)).roundToInt()))
        }
        act(LOOKS_MS) { Both(stays, lies) }
        act(GLAD_MS) { t -> with(GardenGame) { Both(stays.glad(t, GLAD_HIGH, GLAD_MS), lies, hearts = (t - HOP_FIRST_MS).takeIf { it >= 0 }) } }
    }

    val long: Long get() = acts.long

    override fun at(ms: Long): GardenGame.Moment = acts.at(ms).let { GardenGame.Moment(it.child, it.ball, hearts = it.hearts, won = ms >= long - GLAD_MS, over = ms >= long) }

    companion object {
        /** So long a ball is on its way that is thrown so far, and what part of that each time it is off the ground takes, and how high that is. */
        const val FLIES_MS = 2_000L
        const val USUAL = 76f
        private val HOPS = listOf(0.45f to 1f, 0.225f to 0.32f, 0.145f to 0.11f)

        /** It lies so many rows under the feet of whoever it is thrown for. */
        const val UNDER_IT = 8

        /** It looks after the ball, and runs, so much faster than it walks, and never longer than this. */
        const val LOOKS_MS = 250L
        const val QUICK = 1.6f
        const val RUNS_MS = 2_600L
        const val SNIFFS_MS = 100L
        const val TAKES_MS = 400L
        private const val LIFTS_MS = 130f
        const val BRINGS_MS = 4_000L
        const val PUTS_MS = 200L

        /** From its middle to the ball it stands before, to the one in its mouth, and to the one it has put down. The mouth is so high. */
        const val REACHES = 12
        const val MOUTH = 13
        const val BESIDE = 17
        const val HOLDS_AT = 5

        const val GLAD_MS = 2_800L
        private const val GLAD_HIGH = 6
        private const val HOP_FIRST_MS = 400L
    }
}

/**
 * Hide and seek: [bushes] come up out of the grass, a whirl of leaves goes round the buddy, and it is gone. Now and then
 * it looks out over the one it is [behind]. Whoever touches a wrong one shakes that, and it cannot help looking out. When
 * they have found it, it jumps out for joy. Where nobody looks for it any more it comes out by itself. Up its ladder it comes down
 * first, and all of that begins once it is on the grass.
 *
 * @param bushes where the foot of each of them is
 * @param child where the buddy is as it begins, and [high] so many pixels from its feet to the top of its head
 * @param towards the column in the middle of what they see: it looks that way, and jumps out that way
 */
class GardenSeek(private val bushes: List<Pair<Int, Int>>, private val behind: Int, child: GardenSpot, private val high: Int, private val towards: Int, rows: IntRange) : GardenGame {
    override val kind = GardenGame.Kind.HIDE

    /** Its way down to the grass, if there is one: all of the rest begins [after] that. */
    private val climbs = child.down()
    private val after: Long = climbs?.long ?: 0
    private val child = climbs?.at(after) ?: child
    private val shaken = arrayOfNulls<Long>(bushes.size)

    /** Since when it is out, and whether that was somebody's doing. */
    private var out: Long? = null
    private var found = false
    private val bush = bushes[behind]
    private val side = if (towards >= bush.first) 1 else -1

    /** Down behind it none of the buddy is to be seen. */
    private val down = bush.first to bush.second - DOWN + high
    private val lands = bush.first + side * OUT to (bush.second + BEFORE_IT).coerceIn(rows)

    /** Somebody touches the bush [n], so long after it began. True: there it is. */
    fun touch(n: Int, ms: Long): Boolean {
        val t = ms - after
        if (n !in bushes.indices || t < HIDDEN_MS || out != null) return false
        shaken[n] = t
        if (n != behind) return false
        found = true
        out = t
        return true
    }

    /** Nobody looks for it any more, so long after it began: it comes out by itself. */
    fun comesOut(ms: Long) { if (out == null) out = max(ms - after, HIDDEN_MS) }

    /** So far it is up behind its bush at [ms], of [PEEKS]. */
    private fun peek(ms: Long): Int {
        fun up(t: Long) = if (t !in 0 until PEEK_MS) 0f else (minOf(t, PEEK_MS - t) / RISES_MS.toFloat()).coerceAtMost(1f)
        val since = ms - HIDDEN_MS - FIRST_PEEK_MS
        val wrong = shaken.filterNotNull().maxOrNull()?.let { up(ms - it - LAUGHS_MS) } ?: 0f
        return (PEEKS * max(wrong, if (since < 0) 0f else up(since % AGAIN_MS))).roundToInt()
    }

    override fun at(ms: Long): GardenGame.Moment = if (climbs != null && ms < after) GardenGame.Moment(climbs.at(ms)) else onTheGrass(ms - after)

    private fun onTheGrass(ms: Long): GardenGame.Moment {
        if (out == null && ms >= HIDDEN_MS + GIVES_UP_MS) out = HIDDEN_MS + GIVES_UP_MS
        val out = out
        val gone = out != null && ms >= out + STAYS_MS
        val all = bushes.mapIndexed { n, (x, y) ->
            // Once it is gone all of them move: none of them has given it away.
            val rustles = (ms - HIDDEN_MS + SHAKE_MS).takeIf { it in 0 until SHAKE_MS }
            val grown = (ms / GROWS_MS.toFloat()).coerceIn(0f, 1f) - if (out == null) 0f else ((ms - out - STAYS_MS) / GROWS_MS.toFloat()).coerceIn(0f, 1f)
            val touched = shaken[n]?.let { ms - it }?.takeIf { it < LEAVES_MS }
            GardenGame.Bush(x, y, 1 - (1 - grown) * (1 - grown), touched ?: rustles, touched)
        }.takeIf { !gone || ms < out!! + STAYS_MS + GROWS_MS }.orEmpty()
        val stands = child.copy(clip = BuddyClips.NOW, up = 0)
        val whirl = (ms - GROWS_MS).takeIf { it in 0 until WHIRL_MS }
        return when {
            ms < GROWS_MS -> GardenGame.Moment(with(GardenGame) { stands.glad(ms, GLAD_HIGH, GROWS_MS) }, bushes = all)
            // In the middle of the leaves it is there, and then it is not.
            ms < HIDDEN_MS -> GardenGame.Moment(stands.copy(inside = ms > GROWS_MS + WHIRL_MS / 2), bushes = all, whirl = whirl)
            out == null || ms < out + COMES_MS -> {
                // Where it is found it comes up at once.
                val up = if (out == null) peek(ms) else max(peek(out), (PEEKS * (ms - out) / COMES_MS).toInt())
                GardenGame.Moment(GardenSpot(down.first, down.second - up, mirrored = side > 0), bushes = all, hides = out == null, under = bush.second - GROUND)
            }
            else -> {
                val t = ms - out - COMES_MS
                val from = down.second - PEEKS
                val f = (t / LEAPS_MS.toFloat()).coerceAtMost(1f)
                val x = down.first + ((lands.first - down.first) * f).roundToInt()
                val lies = GardenSpot(lands.first, lands.second, mirrored = side > 0)
                val it = if (f < 1) GardenSpot(x, lands.second, BuddyClips.WALK, mirrored = side > 0, up = ((lands.second - from) * (1 - f) + arc(f, LEAP)).roundToInt()) else with(GardenGame) { lies.glad(t - LEAPS_MS, GLAD_HIGH, GLAD_MS) }
                val over = t >= LEAPS_MS + GLAD_MS
                GardenGame.Moment(it, bushes = all, before = true, hearts = (t - LEAPS_MS - HEARTS_FROM_MS).takeIf { it >= 0 && found }, won = f >= 1 && found, over = over)
            }
        }
    }

    companion object {
        /** The bushes come up in this time, the leaves whirl round it for that, and then they look for it. */
        const val GROWS_MS = 700L
        const val WHIRL_MS = 1_000L
        const val HIDDEN_MS = GROWS_MS + WHIRL_MS + 300L

        /** So far over the foot of its bush is the top of its head, and nothing of it is painted on so many of the last rows. */
        const val DOWN = 16
        const val GROUND = 5

        /** It looks out so far, for so long, the first time after this, and again and again. Up and down take it this. */
        const val PEEKS = 20
        const val PEEK_MS = 900L
        const val FIRST_PEEK_MS = 2_600L
        const val AGAIN_MS = 3_600L
        const val RISES_MS = 160L

        /** After somebody has shaken a wrong one it looks out as well. */
        const val LAUGHS_MS = 800L

        /** A bush that is touched shakes for this long, and leaves fly out of it for longer. */
        const val SHAKE_MS = 500L
        const val LEAVES_MS = 900L

        /** Found, it comes up, and leaps so high out of its bush, and so far to the side. It is glad, and the bushes go again. */
        const val COMES_MS = 120L
        const val LEAPS_MS = 600L
        private const val LEAP = 16
        const val OUT = 34
        private const val BEFORE_IT = 3
        const val GLAD_MS = 2_800L
        private const val GLAD_HIGH = 6
        private const val HEARTS_FROM_MS = 400L
        const val STAYS_MS = 1_500L

        /** Nobody has found it for this long. */
        const val GIVES_UP_MS = 90_000L

        /** How many bushes there is room for in a view [wide] columns wide, each of them [bush] wide: two at least. */
        fun bushes(wide: Int, bush: Int): Int = (wide / (bush + APART)).coerceIn(2, 4)
        private const val APART = 14
    }
}

/**
 * Somebody has picked it up: it hangs from their hand, a little over the grass, and goes where that goes. Let go of, it
 * falls the rest of the way, and is glad.
 *
 * @param child where it was, [rows] the ones it can stand on, and [across] the columns
 */
class GardenLift(private val child: GardenSpot, private val rows: IntRange, private val across: IntRange) : GardenGame {
    override val kind = GardenGame.Kind.LIFT
    private var x = 0f
    private var y = 0f

    /** When it was let go of, how high it was then, and how long it falls. */
    private var gone: Long? = null
    private var from = 0
    private var falls = 0L

    /** Their hand has gone so far, in the garden's pixels. */
    fun by(dx: Float, dy: Float) { if (gone == null) { x += dx; y += dy } }

    /** It hangs over this [column] now. */
    fun over(column: Float) { if (gone == null) x = column - child.x }

    /** It stays where it is put, once they let go of it, so long after it began. */
    fun letGo(ms: Long) {
        if (gone != null) return
        from = hangs(ms).up
        gone = ms
        falls = (FALLS_MS * sqrt(from.toFloat())).roundToLong()
    }

    /** Where it stands once it is on the ground: the column and row under it. All of it is in the garden there. */
    val under: Pair<Int, Int> get() = (child.x + x.roundToInt()).coerceIn(across.first + GardenStroll.BODY, across.last - GardenStroll.BODY) to (child.y + y.roundToInt()).coerceIn(rows)

    private fun hangs(ms: Long): GardenSpot {
        val (column, row) = under
        val f = (ms / LIFTS_MS.toFloat()).coerceIn(0f, 1f)
        val high = row - (child.y + y) + HIGH * f * (2 - f)
        return GardenSpot(column, row, mirrored = child.mirrored, up = high.roundToInt().coerceAtLeast((LEAST * f).roundToInt()))
    }

    override fun at(ms: Long): GardenGame.Moment {
        val gone = gone ?: return GardenGame.Moment(hangs(ms), air = true)
        val t = ms - gone
        val stands = hangs(gone).copy(up = 0)
        if (t < falls) return GardenGame.Moment(stands.copy(up = (from * (1 - (t / falls.toFloat()).pow(2))).roundToInt()), air = true)
        val down = t - falls
        val glad = down - SETTLES_MS
        val it = if (glad < 0) stands else with(GardenGame) { stands.glad(glad, high = 0, GLAD_MS) }
        val over = glad >= GLAD_MS
        return GardenGame.Moment(it, dust = down.takeIf { it < GardenGame.DUST_MS }, hearts = (glad - HEARTS_FROM_MS).takeIf { it >= 0 }, won = glad >= 0, over = over)
    }

    companion object {
        /** So high it hangs over the grass, once it has been lifted, and never less than that. */
        const val HIGH = 16
        const val LIFTS_MS = 180L
        private const val LEAST = 6

        /** So long it falls, times the root of how high that is. */
        private const val FALLS_MS = 34f
        const val SETTLES_MS = 200L
        const val GLAD_MS = 2_300L
        private const val HEARTS_FROM_MS = 200L
    }
}
