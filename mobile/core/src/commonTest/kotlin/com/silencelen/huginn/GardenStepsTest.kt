package com.silencelen.huginn

import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenSteps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** When a foot of the buddy's is heard in the snow. */
class GardenStepsTest {
    private fun walks(x: Int, up: Int = 0, inside: Boolean = false) = GardenSpot(x, 226, BuddyClips.WALK, up = up, inside = inside)
    private fun GardenSteps.along(spots: Iterable<GardenSpot>) = spots.count { at(it) }

    @Test
    fun `it sets down one after the other as it goes and whichever way that is`() {
        assertEquals(10, GardenSteps().along((100..170).map { walks(it) }))
        assertEquals(10, GardenSteps().along((170 downTo 100).map { walks(it) }))
        // Three columns at a time it takes no more of them.
        assertTrue(GardenSteps().along((100..310 step 3).map { walks(it) }) in 28..30)
    }

    @Test
    fun `where it stands or is not on the ground there is none`() {
        assertEquals(0, GardenSteps().along(List(200) { walks(100) }))
        assertEquals(0, GardenSteps().along((100..300).map { GardenSpot(it, 226) }), "it does something else")
        assertEquals(0, GardenSteps().along((100..300).map { walks(it, up = 4) }), "somebody has it in their hand")
        assertEquals(0, GardenSteps().along((100..300).map { walks(it, inside = true) }), "nobody sees it")
    }

    @Test
    fun `whoever has not looked for a while hears one of them and not all`() {
        val steps = GardenSteps()
        assertFalse(steps.at(walks(100)))
        assertTrue(steps.at(walks(400)))
        assertFalse(steps.at(walks(401)))
        // Its next way begins with its first foot.
        assertFalse(steps.at(null))
        assertFalse(steps.at(walks(900)))
        assertEquals(1, steps.along((901..907).map { walks(it) }))
    }
}
