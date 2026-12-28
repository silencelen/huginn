package com.silencelen.huginn.ui.buddy

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenGame.Kind.BALL
import com.silencelen.huginn.ui.GardenGame.Kind.HIDE
import com.silencelen.huginn.ui.GardenGame.Kind.KITE
import com.silencelen.huginn.ui.GardenGame.Kind.LIFT
import kotlin.test.Test
import kotlin.test.assertEquals

/** What somebody is offered to play with the buddy, by what it is at. */
class BuddyOffersTest {
    private fun games(pose: String = "idle", busy: BuddyBusy? = null, keen: Boolean = true, outing: BuddyOuting? = null): List<GardenGame.Kind> {
        val played = mutableListOf<GardenGame.Kind>()
        val view = BuddyView(family = "f", buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose, keen = keen)), busy = busy, outing = outing)
        buddyOffers(view, BuddyVerbs({}, {}, {}, {}, {}, {}, play = { played += it }), 600).filter { it.part == BuddyPart.PLAY }.forEach { it.press() }
        return played
    }

    @Test
    fun `at home it plays all there is there`() {
        assertEquals(listOf(BALL, HIDE, LIFT), games())
        assertEquals(listOf(BALL, HIDE, LIFT), games(busy = BuddyBusy("digs")))
        assertEquals(listOf(BALL, HIDE, LIFT), games(busy = BuddyBusy("shelters")), "it only sits under its oak")
    }

    @Test
    fun `in one of its houses it plays nothing`() {
        for (does in listOf("reads", "paints", "hums", "naps", "looks", "watches", "dances")) for (house in listOf("library", "art-museum", "music-hall", "travel-museum"))
            assertEquals(emptyList(), games(busy = BuddyBusy(does, inside = house)), "$does in $house")
        // An older server has a window, and no word for where that is.
        assertEquals(emptyList(), games(busy = BuddyBusy("watches")))
    }

    @Test
    fun `from what it gets up to by itself in there it comes out for them`() {
        for (does in listOf("books", "hideout")) assertEquals(listOf(BALL, HIDE, LIFT), games(busy = BuddyBusy(does, inside = "library")), does)
    }

    @Test
    fun `while it naps it does not hide, and a ball can be thrown all the same`() {
        assertEquals(listOf(BALL, LIFT), games("napping", keen = false))
        assertEquals(listOf(BALL, HIDE, LIFT), games("napping"), "one that gets up for it")
    }

    @Test
    fun `out on its trip there is what there is there`() =
        assertEquals(listOf(KITE), games(outing = BuddyOuting(1, "sea", "there", "kite", plays = listOf("kite")), busy = BuddyBusy("paints", inside = "library")))
}
