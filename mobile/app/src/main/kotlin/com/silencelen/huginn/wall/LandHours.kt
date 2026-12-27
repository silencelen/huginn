package com.silencelen.huginn.wall

import kotlinx.serialization.Serializable

/** When the sky of a land has turned [red] the last time that is known here, and when it was [dark] then. */
@Serializable
internal data class LandEvening(val red: Long = 0, val dark: Long = 0)

/** How light it is in a land. */
internal enum class LandLight { DAY, DUSK, NIGHT }

/**
 * The hours at which the light of a land can change, by the clock of this phone: at five and at nine in the morning, and in the evening
 * with the sun, as it went down on its last known [evening]. Of a land without one that is at nine and at eleven.
 *
 * Between five and nine it gets light with the sun, or once the buddy is up, and only the server knows when that is. So it is between
 * nine and eleven in the evening where there is no sun: the buddy may be in its bed by then.
 *
 * @param minuteOf the minute of the day here at such a time
 */
internal class LandHours(private val evening: LandEvening?, private val minuteOf: (Long) -> Int) {
    private val sun = evening?.let { minuteOf(it.red) to minuteOf(it.dark) }?.takeIf { (red, dark) -> red in NOON until dark }
    private val lights = MORNINGS + (sun?.let { (red, dark) -> listOf((red + DRIFT).coerceAtMost(dark), dark + 1) } ?: EVENINGS)

    /** Which of the times between those hours it is [at]. 0 is the night: after midnight it is still the same one. */
    fun stretchOf(at: Long): Int = minuteOf(at).let { minute -> lights.count { it <= minute } % lights.size }

    /** How light it is by the clock alone. */
    fun lightAt(at: Long): LandLight = when (stretchOf(at)) {
        NIGHT -> LandLight.NIGHT
        EVENING -> if (sun == null) LandLight.DAY else LandLight.DUSK
        else -> LandLight.DAY
    }

    /** Whether only the server knows how light it is. */
    fun unsure(at: Long): Boolean = stretchOf(at).let { it == MORNING || it == EVENING && sun == null }

    /** In how many milliseconds the next of those hours is. */
    fun next(at: Long): Long {
        val minute = minuteOf(at)
        return ((lights.firstOrNull { it > minute } ?: (lights.first() + DAY)) - minute) * MINUTE_MS - at.mod(MINUTE_MS)
    }

    /**
     * What is known of the evening once a land that can go by the sun has been [dark] at that time, or has not. Before nine only the sun
     * makes it dark. And where it is light at an hour at which it was dark the last time, the sun goes down later by now.
     */
    fun learned(at: Long, dark: Boolean): LandEvening? = when {
        minuteOf(at) < NOON -> evening
        !dark -> evening?.takeIf { stretchOf(at) != NIGHT }
        minuteOf(at) < EVENINGS[0] && (sun == null || stretchOf(at) != NIGHT) -> LandEvening(at - DUSK_MS, at)
        else -> evening
    }

    companion object {
        /** The stretches of a day, but for that between the morning and the evening. */
        const val NIGHT = 0
        const val MORNING = 1
        const val EVENING = 3

        private const val NOON = 12 * 60
        private const val DAY = 24 * 60
        private const val MINUTE_MS = 60_000L

        /** The sky is red for so long. */
        const val DUSK_MS = 30 * MINUTE_MS

        /** From one evening that somebody has seen to the next the sun goes down so many minutes later at most, or it is asked for once more. */
        private const val DRIFT = 4

        /**
         * A minute after the hour, as no two clocks are the same: asked on the stroke of eleven, a server that is a second behind says that
         * it is light, and that would be here for a quarter of an hour.
         */
        private val MORNINGS = listOf(5, 9).map { it * 60 + 1 }
        private val EVENINGS = listOf(21, 23).map { it * 60 + 1 }
    }
}
