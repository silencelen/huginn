package com.silencelen.huginn.ui

import kotlin.math.roundToInt

/** The lanterns it is to light: the [columns] they hang in, from the left to the right, and the [row] it goes along on under them. */
data class GardenLighting(val columns: List<Int>, val row: Int)

/**
 * On the longest night it goes along under the lanterns with its own, and lights one after the other: under each it stops,
 * and hops up to that. When all of them are lit it is glad.
 *
 * @param child where the buddy is as it begins, and [pace] the milliseconds it takes for a pixel
 */
class GardenLights(all: GardenLighting, child: Pair<Int, Int>, pace: Float) {
    /**
     * @param lit so many of them are, from the first one on
     * @param hearts since when there are some over it, in milliseconds
     * @param done all of them are
     */
    data class Moment(val child: GardenSpot, val lit: Int, val hearts: Long?, val done: Boolean, val over: Boolean)

    private class Step(val child: GardenSpot, val lit: Int, val hearts: Long? = null)
    private val acts = Acts<Step>().apply {
        var here = child
        all.columns.forEachIndexed { n, x ->
            val to = x to all.row
            // To the first one it may be a long way.
            val goes = wayMs(here, to, pace).let { if (n == 0) it.coerceAtMost(COMES_MS) else it }
            val from = here
            act(goes) { t -> Step(on(from, to, t, goes), n) }
            val stands = GardenSpot(x, all.row, mirrored = true)
            act(REACHES_MS) { t -> Step(stands.copy(up = arc(t / REACHES_MS.toFloat(), REACHES).roundToInt()), if (t < REACHES_MS / 2) n else n + 1) }
            here = to
        }
        val stands = GardenSpot(here.first, here.second, mirrored = true)
        act(LOOKS_MS) { Step(stands.copy(mirrored = false), all.columns.size) }
        act(GLAD_MS) { t -> Step(with(GardenGame) { stands.copy(mirrored = false).glad(t, GLAD_HIGH, GLAD_MS) }, all.columns.size, hearts = t) }
    }

    val long: Long get() = acts.long
    private val many = all.columns.size

    fun at(ms: Long): Moment = acts.at(ms).let { Moment(it.child, it.lit, it.hearts, done = it.lit == many, over = ms >= long) }

    companion object {
        /** It is on its way to the first of them no longer than this. */
        const val COMES_MS = 3_000L

        /** It hops up to one so high, in this time, and in the middle of that it is lit. */
        const val REACHES_MS = 460L
        private const val REACHES = 5

        /** Then it looks back at all of them, and is glad. */
        const val LOOKS_MS = 700L
        const val GLAD_MS = 2_800L
        private const val GLAD_HIGH = 5
    }
}
