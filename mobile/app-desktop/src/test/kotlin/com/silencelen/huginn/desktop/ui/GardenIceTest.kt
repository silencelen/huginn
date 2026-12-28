package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** On a day with ice it skates on the pond in the woods, far from where it lives: how it gets there and back before the eyes of somebody, and whoever comes by. */
@OptIn(ExperimentalTestApi::class)
class GardenIceTest : GardenRig() {
    private fun on(x: Int, ms: Long) = GardenLeg(listOf(x, 154), ms)
    private val skates = GardenBusy(
        "skates", at = listOf(1_250, 154), right = true, things = listOf(GardenWith("skates", listOf(0, 1), rides = listOf(0, 1, 2, 3), sheet = "skates")),
        way = listOf(on(1_250, 1_600), on(1_290, 1_600), on(1_300, 1_600), on(1_260, 1_600)),
    )

    private fun BuddyState.poses(on: GardenBusy?) = copy(view = view!!.copy(
        busy = on?.let { BuddyBusy(it.does, it.right) }, buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = "idle", mood = "content", energy = 64, settled = on != null, stroll = true)),
    ))
    private fun at(on: GardenBusy?) { atHome = on; buddy.value = there.poses(on) }
    private fun winter(on: GardenBusy?) { season = GardenPicture.WINTER; far = true; long = 1_600; at(on) }

    /** They are at its home with it. What is heard first after they have come is what they have come to: this is something they have heard after that. */
    private fun ComposeUiTest.areThere() {
        winter(null)
        show()
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
    }

    private fun hears(on: GardenBusy?) {
        at(on)
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.run { garden!!.busy != on || on?.things.orEmpty().any { it.id !in things } }) { check(System.nanoTime() < end) { "nobody has heard of $on" }; Thread.sleep(3) }
    }

    @Test
    fun `whoever sees it set off is on the ice with it in a moment and home again`() = runComposeUiTest {
        areThere()
        hears(skates)
        var last = column("it")
        val from = mainClock.currentTime
        watch(20_000, "it skates", look = {
            val now = column("it")
            assertTrue(now - last in -8f..8f, "it is not anywhere all at once: from $last to $now")
            last = now
            assertTrue(inView("it"))
            // Nobody has skates on over the grass.
            if (now < 1_245) assertFalse(there("with.skates"))
        }) { there("with.skates") }
        assertTrue(mainClock.currentTime - from <= 16_500, "${mainClock.currentTime - from} ms")
        repeat(30) { pass(200); assertTrue(there("with.skates") && inView("it") && column("it") in 1_245f..1_305f) }
        node("it").performClick()
        pass(300)
        assertEquals(1, pets, "a tap pets it there")
        assertTrue(there("with.skates"))
        // It thaws, and home it goes: whoever takes the way home sees it there.
        hears(null)
        pass(400)
        assertFalse(there("with.skates"))
        press(Key.MoveHome)
        watch(16_000, "it is home as well") { inView("it") && column("it") < 120 }
    }

    @Test
    fun `whoever stays where they are finds a way there and it is on the ice`() = runComposeUiTest {
        areThere()
        // They read of one of the family.
        visit.show(GardenCard.Elder(1))
        settle()
        val before = left("silo")
        hears(skates)
        watch(9_000, "it is out of sight") { !inView("it") }
        assertEquals(before, left("silo"), 1f)
        tap("card.close")
        until("a way there") { there("road") }
        tap("road")
        until("on the ice with it") { there("with.skates") && inView("it") }
    }

    @Test
    fun `whoever comes finds it on the ice and reads what it does`() = runComposeUiTest {
        winter(skates)
        show()
        until("on the ice with it") { there("with.skates") && inView("it") }
        visit.show(GardenCard.Home)
        until("its bubbles") { "treat" in round() }
        onNodeWithTag("buddy.page.name").assertTextEquals("Skaii is on the pond, skating")
        onNodeWithTag("buddy.page.state").assertTextEquals("64% of the plan is left.")
    }
}
