package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenGuest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The step of a clip that repeats, [ms] after it began. Null: it has none. */
fun List<BuddyStep>.at(ms: Long): BuddyStep? = getOrNull(on(ms).first)

/** Which of these steps that is, and how much of its time has gone by. */
fun List<BuddyStep>.on(ms: Long): Pair<Int, Long> {
    var left = ms.mod(sumOf { it.ms }.coerceAtLeast(1))
    forEachIndexed { n, step -> if (left < step.ms) return n to left else left -= step.ms }
    return 0 to 0L
}

/**
 * Where the [n]th of the garden's guests is, [ms] after somebody came to look: about its own place there, as its kind goes.
 * One this client does not know stays where it is.
 */
fun GardenGuest.at(n: Int, ms: Long): GardenSpot {
    fun turn(long: Long): Double = 2 * PI * ms / long + 1.9 * n
    fun flies(dx: Double, dy: Double, right: Boolean) = GardenSpot(x + dx.roundToInt(), y + dy.roundToInt(), kind, right)
    return when (kind) {
        // From one flower to the next and back, in a lying eight.
        "bee" -> turn(6_500L + 900 * (n % 3)).let { a -> flies(24 * sin(a), 8 * sin(2 * a) + 1.5 * sin(11 * a), cos(a) > 0) }
        "butterfly" -> turn(12_000L + 1_700 * (n % 3)).let { a -> flies(30 * sin(a) + 7 * sin(3 * a), 9 * sin(2 * a + 1) + 2 * sin(13 * a), 30 * cos(a) + 21 * cos(3 * a) > 0) }
        "snail" -> (ms / CREEP_MS + 5L * n).mod(2L * CREEPS).toInt().let { GardenSpot(x - if (it < CREEPS) it else 2 * CREEPS - it, y, kind, it >= CREEPS) }
        "robin" -> {
            val t = ms + 1_700L * n
            val leg = (t / LEG_MS % LEGS.size).toInt()
            val (from, way) = LEGS[leg]
            val hopping = (t % LEG_MS - STANDS_MS).coerceAtLeast(0) / HOP_MS.toFloat()
            val f = hopping % 1
            GardenSpot(x + (from + way * hopping).roundToInt(), y, kind, way > 0, up = (4 * HOP_HIGH * f * (1 - f)).roundToInt())
        }
        else -> GardenSpot(x, y, kind)
    }
}

/** A snail goes so far, a pixel in so long. */
private const val CREEPS = 18
private const val CREEP_MS = 900L

/** A robin stands, and then hops a few times: twice to one side and twice back. */
private const val STANDS_MS = 2_700L
private const val HOP_MS = 240L
private const val HOP_HIGH = 4
private const val LEG_MS = STANDS_MS + 3 * HOP_MS
private val LEGS = listOf(0 to -5, -15 to -5, -30 to 5, -15 to 5)
