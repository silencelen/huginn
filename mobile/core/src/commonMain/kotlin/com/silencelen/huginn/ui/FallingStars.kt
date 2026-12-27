package com.silencelen.huginn.ui

import com.silencelen.huginn.data.BuddySheet
import kotlin.random.Random

/** A star that falls: the [clip] it goes by, and where it is half way, in the garden's own columns and rows. */
data class FallingStar(val clip: String, val x: Int, val y: Int)

/** On a night that has many of them: when the next one falls, and where. */
object FallingStars {
    /** The smaller ones, and there are more of them. The large ones go by the clip that every sheet has. */
    const val FAINT = "faint"
    private const val LARGE = 3

    /** Whatever a server says, there is a while between two of them, and one now and then. */
    const val LEAST_MS = 500L
    const val MOST_MS = 10 * 60_000L

    /** So many places are looked at before there is none this time. */
    private const val TRIES = 8

    /** Rather high up than right over the hills. */
    private const val UPPER = 0.75f

    /** How long it is until the next one, somewhere between the least and the most of [every], in milliseconds. */
    fun pause(every: List<Long>, chance: Random): Long {
        val least = (every.getOrNull(0) ?: MOST_MS).coerceIn(LEAST_MS, MOST_MS)
        val most = (every.getOrNull(1) ?: least).coerceIn(least, MOST_MS)
        return if (most > least) chance.nextLong(least, most + 1) else least
    }

    /**
     * Where the next one falls, by the clips of its [sheet]: over one of the columns that are in [view]. It begins no higher than in the first
     * row that is, [top], and half of its way at least is over the row in which the sky [ends] in each column. Null: there is no room for one.
     */
    fun next(sheet: BuddySheet, view: IntRange, top: Int, ends: (Int) -> Int, chance: Random): FallingStar? {
        if (view.isEmpty()) return null
        val first = if (chance.nextInt(LARGE) == 0) listOf(BuddyClips.NOW, FAINT) else listOf(FAINT, BuddyClips.NOW)
        for (clip in first) {
            val way = sheet.steps(clip).ifEmpty { null } ?: continue
            val highest = top - way.minOf { it.dy }
            repeat(TRIES) {
                val x = view.random(chance)
                val lowest = way.take(way.size / 2 + 1).minOf { ends(x + it.dx) - it.dy } - 1
                if (lowest >= highest) return FallingStar(clip, x, highest + ((lowest - highest) * UPPER * chance.nextFloat()).toInt())
            }
        }
        return null
    }
}
