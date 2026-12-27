package com.silencelen.huginn.ui

import kotlin.math.abs

/** Says when the buddy sets down a foot, on its way over the ground of the garden. */
class GardenSteps {
    private var was: GardenSpot? = null
    private var gone = 0

    /** It is here [now]. True: with a foot down just now. */
    fun at(now: GardenSpot?): Boolean {
        val before = was
        was = now
        if (now == null || before == null || !now.walks || !before.walks) { gone = 0; return false }
        gone += abs(now.x - before.x)
        if (gone < FOOT) return false
        // Whoever has not looked for a while hears one of them, and not all.
        gone = if (gone < 2 * FOOT) gone - FOOT else 0
        return true
    }

    /** On its feet, and not in the air, on a wave or in a house. */
    private val GardenSpot.walks: Boolean get() = clip == BuddyClips.WALK && up == 0 && !inside

    private companion object {
        /** From one foot to the other, in pixels of the picture: its walk has two in each round. */
        const val FOOT = 7
    }
}
