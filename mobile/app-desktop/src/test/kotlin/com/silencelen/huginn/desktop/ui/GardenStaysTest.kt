package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.data.GardenToy
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Where they are in the garden: they stay there while their phone is turned, and nobody takes them anywhere for something they wanted long ago. */
@OptIn(ExperimentalTestApi::class)
class GardenStaysTest : GardenRig() {
    private val onItsSide = DpSize(TALL.dp, WIDE.dp)
    private fun ComposeUiTest.looks() = 140 + (size.width.value / 2 - left("silo")) / pixel()
    private fun asleep() { buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "content", energy = 64)))) }

    private val kite = GardenToy("kite", at = listOf(760, 154), roam = listOf(660, 840), sheets = mapOf("kite" to "kite"))

    /** Out on its board, further than they see from where it began. */
    private val surfs = fires.copy(
        does = "surf", at = listOf(740, 150), right = false, wind = 1, games = listOf(kite),
        things = listOf(GardenWith("surfboard", listOf(0, 1), rides = listOf(0, 1, 2, 3), sheet = "surfboard"), GardenWith("wave", listOf(-12, 4), front = true, rides = listOf(3), sheet = "wave")),
        way = listOf(GardenLeg(listOf(740, 150), 3_000), GardenLeg(listOf(740, 150), 6_000), GardenLeg(listOf(840, 142), 1_500), GardenLeg(listOf(840, 142), 4_000)),
    )

    private fun ComposeUiTest.surfing() {
        far = true
        roamsThere = listOf(600, 860)
        trip = surfs
        show()
        keeper.look()
        until("all it takes") { keeper.state.value.run { garden!!.outing!!.games.all { ready(GardenGame.Kind.of(it.id)!!) != null } && garden!!.outing!!.things.all { it.id in things } } }
    }

    // ------------------------------------------------------------ a phone that is turned

    @Test
    fun `whoever has gone home by themselves is there still, wherever it has gone to bed`() = runComposeUiTest {
        far = true
        roamsThere = listOf(600, 860)
        trip = fires
        show()
        keeper.look()
        until("it is there") { there("it") }
        press(Key.MoveHome)
        trip = sleeps
        asleep()
        learns("it sleeps") { keeper.state.value.garden!!.outing?.does == GardenOuting.SLEEPS }
        pass(2_000)
        assertEquals(null, visit.house)
        lays()
        pass(2_000)
        assertEquals(null, visit.house)
        assertTrue(!there("room") && looks() < 200)
    }

    /** They turn it, as with [turns], and whatever the page shows then is what they see. */
    private fun ComposeUiTest.lays() {
        turned = true
        open = false
        pass(100)
        turned = false
        size = onItsSide
        open = true
        until("the page again") { there("silo") || there("room") }
    }

    @Test
    fun `whoever has walked on from one that waits is where they were`() = runComposeUiTest {
        far = true
        handover = 2
        asleep()
        show()
        pass(1_000)
        press(Key.MoveEnd)
        pass(3_000)
        assertTrue(looks() > 700)
        lays()
        pass(2_000)
        assertTrue(looks() > 700, "they look at ${looks()}")
    }

    @Test
    fun `whoever is on the way to its line gets there`() = runComposeUiTest {
        far = true
        line = listOf("bow", "scarf")
        show()
        press(Key.MoveEnd)
        runOnUiThread { visit.show(GardenCard.Home) }
        settle()
        onNodeWithContentDescription("More for Skaii").performClick()
        settle()
        onNodeWithText("Its washing line").performClick()
        pass(120)
        check(looks() > 130) { "they are on the way: ${looks()}" }
        lays()
        pass(1_500)
        // Its line is at the beginning of the land, and they see further on their side.
        assertTrue(abs(looks() - maxOf(atLine.first.toFloat(), size.width.value / 2 / pixel())) < 3, "they look at ${looks()}")
    }

    // ------------------------------------------------------------ gone, and here again

    /** For so long nothing here has a frame. */
    private fun ComposeUiTest.goesBy(ms: Long) = mainClock.advanceTimeBy(ms, ignoreFrameDuration = true)
    private fun ComposeUiTest.begins(most: Long): Boolean {
        val end = mainClock.currentTime + most
        while (mainClock.currentTime < end) { if (there("hand")) return true; mainClock.advanceTimeByFrame() }
        return false
    }

    @Test
    fun `whoever leaves on the way home is not walked there the next time`() = runComposeUiTest {
        far = true
        roamsThere = listOf(600, 860)
        trip = fires
        show()
        keeper.look()
        until("a way home") { there("road") }
        node("road").performClick()
        pass(80)
        open = false
        settle()
        goesBy(3_600_000)
        open = true
        watch(3_000, "the page") { there("silo") }
        val at = looks()
        pass(3_000)
        assertTrue(abs(looks() - at) < 3, "from $at to ${looks()}")
    }

    @Test
    fun `what they wished for in a garden that was not to be seen is over an hour later`() = runComposeUiTest {
        surfing()
        open = false
        settle()
        runOnUiThread { visit.play(GardenGame.Kind.KITE) }
        goesBy(3_600_000)
        open = true
        assertTrue(!begins(30_000))
        assertTrue(!visit.goesBack)
    }

    @Test
    fun `and not a moment later`() = runComposeUiTest {
        surfing()
        open = false
        settle()
        runOnUiThread { visit.play(GardenGame.Kind.KITE) }
        goesBy(10_000)
        open = true
        assertTrue(begins(40_000))
    }

    /** They wait for it to be back from its wave, and put their phone into a pocket for an hour. */
    private fun pocket(changes: Boolean) = runComposeUiTest {
        surfing()
        watch(30_000, "it is out on its wave") { column("it") > 800 }
        runOnUiThread { visit.play(GardenGame.Kind.KITE) }
        pass(200)
        playing.value = false
        goesBy(3_600_000)
        if (changes) turns(size)
        playing.value = true
        assertTrue(!begins(30_000))
    }

    @Test
    fun `what they have waited for is over once their phone has been in a pocket for an hour`() = pocket(changes = false)

    @Test
    fun `and so where the page was made anew by then, as it is with other colours for the night`() = pocket(changes = true)

    @Test
    fun `whoever turns their phone while they wait has what they wished for`() = runComposeUiTest {
        surfing()
        watch(30_000, "it is out on its wave") { column("it") > 800 }
        runOnUiThread { visit.play(GardenGame.Kind.KITE) }
        pass(200)
        turns(onItsSide)
        assertTrue(begins(40_000))
    }

    // ------------------------------------------------------------ on the way

    @Test
    fun `whoever turns the wheel back on the way to it is where that takes them, and goes along with nobody`() = runComposeUiTest {
        surfing()
        press(Key.MoveHome)
        until("a way there") { there("road") }
        node("road").performClick()
        watch(2_000, "on the way") { looks() > 250 }
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(100f, 100f)); scroll(-1f) }
        pass(700)
        val at = looks()
        assertTrue(at < 700)
        repeat(6) { pass(500); assertTrue(abs(looks() - at) < 2, "from $at to ${looks()}") }
    }

    @Test
    fun `an egg that opens at the edge of what they see is all in view as it does`() = runComposeUiTest {
        egg = listOf(215, 152)
        show()
        /** So many pixels of the screen there are between the middle of it and the right edge. */
        fun edge() = size.width.value - (left("silo") + (215 - 140) * PX)
        pull((-edge() / PX).toInt() + 5)
        settle()
        check(edge() in 0f..10f * PX) { "it is at the edge: ${edge()}" }
        buddy.value = there.copy(act = BuddyAct(1, BuddyClips.HATCHING, eggSheet))
        pass(1_500)
        assertTrue(edge() >= 16 * PX, "${edge()}")
    }
}
