package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddyTreat
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyNotNow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Whoever presses something that is not possible now is told why. */
class BuddyNotNowTest {
    private val calm = BuddyView(hatched = true, buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle"), wardrobe = listOf("bow")))
    private fun posed(pose: String) = calm.copy(buddy = calm.buddy!!.copy(mood = BuddyMood(pose = pose)))

    @Test
    fun `why nobody can play with it`() {
        assertEquals("It is asleep.", BuddyNotNow.play(posed("asleep")))
        assertEquals("It is on a trip.", BuddyNotNow.play(posed("away")))
        assertEquals("It is on a trip.", BuddyNotNow.play(calm.copy(outing = BuddyOuting(1, "sea", "there"))))
        assertEquals("It is busy indoors.", BuddyNotNow.play(calm.copy(busy = BuddyBusy("reads", inside = "library"))))
        assertEquals("It does not feel like it now.", BuddyNotNow.play(calm))
        // What it gets up to by itself in there it leaves for them.
        for (does in listOf("books", "hideout")) assertEquals("It does not feel like it now.", BuddyNotNow.play(calm.copy(busy = BuddyBusy(does, inside = "library"))), does)
        // What is so on this device comes first: it would not change by waiting.
        assertEquals("There is no garden to play in.", BuddyNotNow.play(posed("asleep"), garden = false))
        assertEquals("Nothing moves here, so it cannot play.", BuddyNotNow.play(posed("asleep"), still = true))
    }

    @Test
    fun `why it takes no treat, and that it takes one`() {
        assertNull(BuddyNotNow.treat(calm))
        assertNull(BuddyNotNow.treat(calm.copy(treat = BuddyTreat(1, "meal", "done"))))
        assertEquals("It is still at its meal.", BuddyNotNow.treat(calm.copy(treat = BuddyTreat(1, "meal", "cooking"))))
        assertEquals("It is making something.", BuddyNotNow.treat(calm.copy(treat = BuddyTreat(1, "meal", "cooking", own = true))), "nobody gave it that")
        assertEquals("It cannot make anything now.", BuddyNotNow.treat(calm.copy(ready = false)))
    }

    @Test
    fun `why there is nothing to put on`() {
        assertNull(BuddyNotNow.clothes(calm))
        assertEquals("It has no clothes yet.", BuddyNotNow.clothes(calm.copy(buddy = Buddy(name = "Skaii"))))
    }
}
