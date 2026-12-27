package com.silencelen.huginn.data

import kotlinx.serialization.Serializable

/*
 * What the family does together of an evening, and what the buddy lights when something large is done.
 */

/**
 * An old one has something to tell this evening: what it wrote in its diary on one of its days.
 *
 * @property day the evening that is, and [of] the day it tells of, such as `2026-12-22`
 * @property by the generation that tells it, and its [name]
 * @property clouds what is to be seen over its head meanwhile, one after the other, by the names of their pictures
 * @property old who comes down from the tree for that: the one that tells is the first, and then those who listen, the youngest first
 */
@Serializable
data class GardenTelling(
    val day: String = "", val by: Int = 0, val of: String = "", val text: String = "", val clouds: List<String> = emptyList(), val name: String? = null, val old: List<Int> = emptyList(),
)

/**
 * The buddy has three rockets, for something large that was done.
 *
 * @property day the evening they are for, and [why] there are some, by the server's word for that
 * @property now it can light them
 * @property at where they stand on the grass, where it goes [from] there to light them, and where it has its [stand] to look
 * @property opens what each of them opens into, the first one first
 */
@Serializable
data class GardenRockets(
    val day: String = "", val why: String = "", val now: Boolean = false,
    val at: List<Int> = emptyList(), val from: List<Int> = emptyList(), val stand: List<Int> = emptyList(), val opens: List<GardenBurst> = emptyList(),
) {
    companion object {
        /** A project is finished. */
        const val PROJECT = "project"

        /** There was a very long day. */
        const val DAY = "day"
    }
}

/**
 * One of them: [into] what it opens, by the server's word for that, [at] which column and row, and in which [colours], the light one first.
 * It is to go up [after] so many milliseconds from when they were lit, and [goes] then, or as late as anybody waits for it.
 */
@Serializable
data class GardenBurst(val into: String = "", val at: List<Int> = emptyList(), val after: Long = 0, val colours: List<String> = emptyList()) {
    val goes: Long get() = after.coerceIn(0, WAITS_MS)
}

private const val WAITS_MS = 30_000L
