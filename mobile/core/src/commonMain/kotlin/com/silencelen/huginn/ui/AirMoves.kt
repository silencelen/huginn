package com.silencelen.huginn.ui

import com.silencelen.huginn.data.GardenAir
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/*
 * What falls or drifts over the garden and the meadow: where each of its pictures is after so long. In whole pixels of
 * its own, so that whoever paints them knows when there is something else to paint.
 */

/** So many of them a client paints, and none that is larger. */
private const val LAYERS_MAX = 4
private const val LAYER_MAX = 512

/** Those that can be painted. */
fun List<GardenAir>.paintable(): List<GardenAir> = filter { it.wide in 1..LAYER_MAX && it.tall in 1..LAYER_MAX && it.rows.isNotEmpty() }.take(LAYERS_MAX)

fun GardenAir.pixels(): IntArray = coloured(rows, palette, wide, tall)

/**
 * One of them at one moment: moved this far along and down, and never further than it is large, as it goes on beside itself.
 *
 * @param strikes lightning, so much of the way across a view, from 0 to 1
 */
data class AirSpot(val x: Int, val y: Int, val strikes: Float? = null)

/** Where it is [ms] after it began. Null: it is lightning, and there is none just now. */
fun GardenAir.at(ms: Long): AirSpot? {
    if (every > 0) {
        val which = ms / every
        val since = ms % every - (every * (0.15f + 0.6f * chance(which, 1))).toLong()
        return AirSpot(0, 0, chance(which, 2)).takeIf { since in 0 until STROKE_MS || since in AGAIN_MS until AGAIN_MS + 2 * STROKE_MS }
    }
    val swings = sway.getOrNull(1)?.takeIf { it >= STROKE_MS }?.let { sway[0] * sin(2 * PI * ms / it) } ?: 0.0
    return AirSpot(
        floor((by.getOrNull(0) ?: 0.0) * ms / 1_000 + swings).toInt().mod(wide),
        floor((by.getOrNull(1) ?: 0.0) * ms / 1_000).toInt().mod(tall),
    )
}

/** Lightning is there twice, the second time for longer. */
private const val STROKE_MS = 80L
private const val AGAIN_MS = 150L

/** A number from 0 to 1 for the [n]th stroke, the same one each time it is asked for. */
private fun chance(n: Long, what: Int): Float {
    var h = (n * 31 + what) * -0x61c8864680b583ebL
    h = (h xor (h ushr 30)) * -0x40a7b892e31b1a47L
    h = (h xor (h ushr 27)) * -0x6b2fb644ecceee15L
    return ((h xor (h ushr 31)) ushr 40).toInt() / (1 shl 24).toFloat()
}
