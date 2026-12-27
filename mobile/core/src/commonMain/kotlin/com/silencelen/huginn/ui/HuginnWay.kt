package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddySheet
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * The way Huginn takes as it looks in for the evening: once round the garden, over the roofs, back far off over the hills, and in
 * again and down, first its lantern and then it. And the way it leaves by, with that in its claws.
 *
 * Where everything is at a moment of that, in the columns and rows of the land. Pure, so that whoever paints it holds a clock and
 * nothing else. Its pictures head to the left: that is how it crosses the roofs, and far off it goes the other way round. It comes from
 * beyond what is [seen] as it begins and goes further than that, so that nobody who moves the view a little finds it at an end of its way.
 *
 * @param at where it sits, the column and row of its feet, and [lamp] where its lantern stands
 * @param ring so many rows over the foot of that its claws are round it
 * @param beak how far it reaches before its claws in the air, [tail] how far behind them, and [small] how far to either side when it is far off
 */
class HuginnWay(
    private val at: Pair<Int, Int>, private val lamp: Pair<Int, Int>, private val ring: Int, private val seen: IntRange,
    private val beak: Int = BEAK, private val tail: Int = TAIL, private val small: Int = SMALL,
) {
    /** One of its pictures with its foot at [x], [y]. It has been playing [clip] for [since] milliseconds, and heads right where it has [turned]. */
    data class On(val clip: String, val since: Long, val x: Float, val y: Float, val turned: Boolean = false)

    /** The [bird] is before all that stands there, the one that is [far] off behind it, and the [lamp] is where it has set that down. */
    data class Moment(val bird: On? = null, val far: On? = null, val lamp: Boolean = false)

    private val more = (seen.last - seen.first + 1) / 4
    private val right = maxOf(seen.last, at.first) + more
    private val left = minOf(seen.first, at.first) - more

    private val over = long(right + beak - (left - tail), OVER_A_COLUMN, OVER_MS)
    private val back = over + PAUSE_MS
    private val backed = back + long(right - left + 2 * small, FAR_A_COLUMN, FAR_MS)
    private val comesIn = backed + PAUSE_MS

    /** Its lantern stands there from then on. */
    val setsDown = comesIn + long(right + beak - lamp.first, IN_A_COLUMN, IN_MS)

    /** From then on it sits there, and whoever has looked has seen it come. */
    val sits = setsDown + FLUTTERS_MS

    /** It has left when that is over. */
    val gone = FLUTTERS_MS + long(lamp.first + tail - left, OVER_A_COLUMN, OVER_MS)

    /** Where it is [ms] after it has set out for here. */
    fun comes(ms: Long): Moment {
        val t = ms.coerceAtLeast(0)
        if (t < over) {
            val u = t / over.toFloat()
            return Moment(On(if (u in GLIDES) HOLDS_STILL else FLIES, t, between(right + beak, left - tail, u), at.second - LOW - SWINGS * sin(PI.toFloat() * u)))
        }
        if (t < back) return Moment()
        if (t < backed) {
            val u = (t - back) / (backed - back).toFloat()
            return Moment(far = On(BuddyClips.NOW, t, between(left - small, right + small, u), maxOf(HILLS, at.second - UNDER_TOP) - SWINGS * sin(PI.toFloat() * u), turned = true))
        }
        if (t < comesIn) return Moment()
        val (x, y) = lamp.first to lamp.second - ring
        if (t < setsDown) {
            // Slower and slower, and down to where its lantern touches the roof.
            val u = eased(t - comesIn, setsDown - comesIn, SLOWS_MS)
            return Moment(On(if (u in GLIDES_IN) HOLDS_STILL else FLIES, t, between(right + beak, x, u), y - HIGH * (1 - u).pow(0.85f) - 6 * sin(PI.toFloat() * u)))
        }
        // It lets go, and flutters back to where there is room for it.
        if (t < sits) return Moment(flutters((t - setsDown) / FLUTTERS_MS.toFloat(), t), lamp = true)
        return Moment(On(BuddyClips.NOW, t - sits, at.first.toFloat(), at.second.toFloat()), lamp = true)
    }

    /** Where it is [ms] after it has begun to leave. */
    fun leaves(ms: Long): Moment {
        val t = ms.coerceAtLeast(0)
        if (t < FLUTTERS_MS) return Moment(flutters(1 - t / FLUTTERS_MS.toFloat(), t), lamp = true)
        if (t >= gone) return Moment()
        val u = (t - FLUTTERS_MS) / (gone - FLUTTERS_MS).toFloat()
        // It is slow at first, and rises all the way.
        return Moment(On(FLIES, t, between(lamp.first, left - tail, u.pow(1.25f)), lamp.second - ring - RISES * u.pow(0.8f)))
    }

    /** With nothing in its claws between its lantern and its place, [u] of the way to that. */
    private fun flutters(u: Float, t: Long) = On(LANDS, t, between(lamp.first, at.first, u), between(lamp.second - ring, at.second, u) - 6 * sin(PI.toFloat() * u))

    companion object {
        /** It in the air with its lantern, beating its wings or not, and with nothing. */
        const val FLIES = "flies"
        const val HOLDS_STILL = "glides"
        const val LANDS = "lands"

        /** It says something, once; and it looks down at whoever says something to it. */
        const val SAYS = "says"
        const val LOW_HEAD = "low"

        private const val PAUSE_MS = 400L
        private const val FLUTTERS_MS = 700L

        /** So long it takes for a column over the roofs, far off, and as it comes in; and for all of them together no less than the one and no more than the other. */
        private const val OVER_A_COLUMN = 6.6f
        private const val FAR_A_COLUMN = 9.5f
        private const val IN_A_COLUMN = 7.5f
        private val OVER_MS = 3000L..7000L
        private val FAR_MS = 3600L..8000L
        private val IN_MS = 2600L..5200L

        /** For so long it slows down before it sets its lantern down. */
        private const val SLOWS_MS = 1500L

        /** So many rows over the one it will sit at it crosses the roofs, and so much higher in the middle of its way. */
        private const val LOW = 14
        private const val SWINGS = 8

        /** Far off it is on this row of the sky, or this far over the one it will sit at where that is further down: no more is seen over a low place than there has to be for this. */
        private const val HILLS = 118
        private const val UNDER_TOP = 48

        /** So much higher it comes in, and so much it rises as it leaves. */
        private const val HIGH = 46
        private const val RISES = 90

        private val GLIDES = 0.3f..0.62f
        private val GLIDES_IN = 0.35f..0.7f

        /** How large it is where nothing else is known. */
        private const val BEAK = 53
        private const val TAIL = 42
        private const val SMALL = 20

        private fun long(columns: Int, each: Float, all: LongRange) = (columns * each).toLong().coerceIn(all)
        private fun between(from: Int, to: Int, u: Float) = from + (to - from) * u

        /** From 0 to 1 in [long], and slower for the last [soft] of it. */
        private fun eased(t: Long, long: Long, soft: Long): Float {
            val all = long - soft / 2f
            val left = (long - t).coerceIn(0, long)
            return if (left < soft) 1 - left.toFloat() * left / (2 * soft * all) else t.coerceIn(0, long) / all
        }
    }
}

/** What there is to see of Huginn on its evening: itself, the same far off, and its lantern. */
data class HuginnSheets(val bird: BuddySheet, val far: BuddySheet, val lamp: BuddySheet) {
    /** All of them can be shown. */
    val sound: Boolean get() = listOf(bird, far, lamp).all { it.paintable() && it.steps(BuddyClips.NOW).isNotEmpty() } &&
        listOf(HuginnWay.FLIES, HuginnWay.HOLDS_STILL, HuginnWay.LANDS, HuginnWay.SAYS, HuginnWay.LOW_HEAD).all { bird.steps(it).isNotEmpty() }

    private val foot: Pair<Int, Int> by lazy { bird.foot.place() ?: (bird.size / 2 to bird.ground()) }

    /** All that is ever seen of it as it sits there, in columns and rows from its feet. */
    val sitting: BuddyExtent by lazy { (bird.extent(BuddyClips.NOW) ?: BuddyExtent(0, 0, bird.size, bird.size)).let { BuddyExtent(it.left - foot.first, it.top - foot.second, it.right - foot.first, it.bottom - foot.second) } }

    /** The top of its head then: the middle of the first row there is anything of it in, from its feet as well. */
    val head: Pair<Int, Int> by lazy {
        val ink = bird.pixels(bird.steps(BuddyClips.NOW).first().frame)
        val row = ink.indexOfFirst { it != 0 }.coerceAtLeast(0) / bird.size
        val columns = (0 until bird.size).filter { ink[row * bird.size + it] != 0 }.ifEmpty { listOf(foot.first) }
        (columns.first() + columns.last()) / 2 - foot.first to row - foot.second
    }

    /** The way it takes to its place [at] and its lantern's, by the columns somebody sees as it sets out. */
    fun way(at: Pair<Int, Int>, lamp: Pair<Int, Int>, seen: IntRange): HuginnWay {
        val (air, foot) = bird.extent(HuginnWay.FLIES) to (bird.foot.firstOrNull() ?: (bird.size / 2))
        val hangs = this.lamp.foot.getOrElse(1) { this.lamp.ground() } - (this.lamp.knot.getOrNull(1) ?: this.lamp.extent(BuddyClips.NOW)?.top ?: 0)
        return HuginnWay(at, lamp, hangs.coerceAtLeast(0), seen, beak = foot - (air?.left ?: 0), tail = (air?.right ?: bird.size) - foot, small = (far.size + 1) / 2)
    }
}
