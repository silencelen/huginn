package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What has kept the buddy in one of its houses is over while they look at the other end of the garden, on a phone: it comes to them, however that ends. */
@OptIn(ExperimentalTestApi::class)
class GardenOutAgainPageTest : GardenRig() {
    private fun ComposeUiTest.many(what: String) = onAllNodesWithTag("$GARDEN_TAG.$what", useUnmergedTree = true).fetchSemanticsNodes().size
    /** The column of the garden in the middle of what they see. */
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX

    /** The garden hears that it is at that now, what falls there, whether it is dark, and whether somebody works. */
    private fun hears(on: GardenBusy?, falls: String?, dark: Boolean, works: Boolean) {
        atHome = on
        weather = falls
        night = dark
        buddy.value = there.copy(
            view = there.view!!.copy(busy = on?.let { BuddyBusy(it.does, it.right) }, buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "idle", mood = "content", energy = 64, settled = works, stroll = true))),
        )
        val reads = keeper.state.value.reads
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.reads <= reads || keeper.state.value.garden!!.busy != on) { check(System.nanoTime() < end) { "nobody has heard of $on" }; Thread.sleep(3) }
    }

    private fun out(house: String = "library", does: String = GardenBusy.WATCHES, falls: String? = null, dark: Boolean = false, works: Boolean = false) = runComposeUiTest {
        houses = listOf(house)
        stand = listOf(110, 154)
        show()
        until("it is there") { many("it") == 1 }
        // What is heard first after they have come is what they have come to: this begins after that.
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
        hears(GardenBusy(does, at = listOf(220, 154), inside = GardenInside(house, listOf(60, 154))), GardenPicture.RAIN, dark = false, works = true)
        watch(30_000, "it is in there") { many("it") == 0 }
        press(Key.MoveHome)
        pass(2_000)
        assertEquals(60f, looksAt(), 1f)
        assertFalse(there("it"))
        hears(null, falls, dark, works)
        watch(15_000, "it comes to them") { many("it") == 1 && inView("it") && column("it") < 110 }
        repeat(20) { pass(200); assertTrue(there("it") && inView("it"), "and stays with them: ${column("it")}") }
        assertTrue(feet("it") > spot(0, 149).y, "on the grass")
        assertEquals(60f, looksAt(), 1f, "nobody has been taken anywhere")
    }

    @Test
    fun `the rain is over after dark`() = out(dark = true)

    @Test
    fun `it turns to snow`() = out(falls = GardenPicture.SNOW)

    @Test
    fun `it is over and somebody works`() = out(works = true)

    @Test
    fun `it is over after dark and somebody works`() = out(dark = true, works = true)

    @Test
    fun `it has painted in its art museum`() = out("art-museum", "paints")

    @Test
    fun `it has hummed in its music hall and it rains still`() = out("music-hall", "hums", falls = GardenPicture.RAIN)

    @Test
    fun `it has read in its travel museum until dark`() = out("travel-museum", "reads", dark = true)
}
