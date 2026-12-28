package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A finger that strokes the buddy in its garden. */
@OptIn(ExperimentalTestApi::class)
class GardenStrokeTest : GardenRig() {
    private fun ComposeUiTest.toAndFro(times: Int) = onNodeWithTag(GARDEN_TAG).performTouchInput { repeat(times) { n -> repeat(6) { moveBy(Offset(if (n % 2 == 0) 5f else -5f, 0f), delayMillis = 16) } } }

    /** A finger goes so far, as slowly as that, in one step for each picture. */
    private fun ComposeUiTest.goes(x: Float, ms: Int) = repeat(ms / 16) { onNodeWithTag(GARDEN_TAG).performTouchInput { moveBy(Offset(x / (ms / 16), 0f), delayMillis = 16) }; mainClock.advanceTimeByFrame() }

    /** The app shows its answer, and says when that is over. */
    private fun ComposeUiTest.answers(n: Long) {
        runOnUiThread { buddy.value = there.copy(act = BuddyAct(n, BuddyClips.PETTED, there.sheet!!), acts = n) }
        pass(60)
        runOnUiThread { buddy.value = there.copy(acts = n) }
    }

    @Test
    fun `it is petted over and over, stays under the hand, and nothing comes up round it`() = runComposeUiTest {
        toys = true
        show()
        until("its ball") { there("ball.it") && keeper.state.value.lifted != null }
        val (at, silo) = middle("it") to left("silo")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(at) }
        toAndFro(6)
        pass(50)
        assertEquals(1, pets)
        // The app shows its answer, and says when that is over.
        repeat(3) { n ->
            runOnUiThread { buddy.value = there.copy(act = BuddyAct(10L + n, BuddyClips.PETTED, there.sheet!!), acts = 10L + n) }
            pass(1_300)
            runOnUiThread { buddy.value = there.copy(acts = 10L + n) }
            toAndFro(2)
            pass(50)
            assertEquals(n + 2, pets)
        }
        assertTrue(abs(middle("it").x - at.x) < 2, "it has not walked away from under it: ${middle("it")}, $at")
        assertEquals(silo, left("silo"), "and the garden has not gone along")
        toAndFro(60)
        assertTrue(abs(middle("it").x - at.x) < 2, "however long that goes on")
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        settle()
        assertNull(visit.card)
        assertEquals(emptyList(), played)
        val stroked = pets
        pass(2_000)
        assertEquals(stroked, pets)
    }

    @Test
    fun `with a second finger anywhere they come closer, and nobody is stroked by that`() = runComposeUiTest {
        show()
        val at = middle("it")
        fun wide() = node("silo").fetchSemanticsNode().size.width
        val page = onNodeWithTag(GARDEN_TAG)
        page.performTouchInput { down(0, at) }
        toAndFro(6)
        pass(50)
        assertEquals(1, pets)
        val before = wide()
        page.performTouchInput { down(1, at + Offset(70f, -70f)) }
        repeat(15) {
            page.performTouchInput { updatePointerBy(0, Offset(-2f, 2f)); updatePointerBy(1, Offset(2f, -2f)); move() }
            mainClock.advanceTimeByFrame()
        }
        assertTrue(wide() > before * 1.2f, "$before, ${wide()}")
        // Its answer is over, and it is asked for no other one.
        runOnUiThread { buddy.value = there.copy(act = BuddyAct(10L, BuddyClips.PETTED, there.sheet!!), acts = 10L) }
        pass(200)
        runOnUiThread { buddy.value = there.copy(acts = 10L) }
        pass(200)
        page.performTouchInput { up(1); repeat(6) { updatePointerBy(0, Offset(if (it % 2 == 0) 9f else -9f, 0f)); move(delayMillis = 16) } }
        pass(200)
        assertEquals(1, pets, "nor by the one that is left")
        page.performTouchInput { up(0) }
        settle()
        assertEquals(1, pets)
        assertNull(visit.card)
    }

    @Test
    fun `a hand that goes over it and a little beside it strokes it all the while, and the garden stays`() = runComposeUiTest {
        show()
        val at = middle("it")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(at) }
        goes(70f, 480)
        goes(-140f, 960)
        val silo = left("silo")
        for (n in 1L..4) {
            val had = pets
            answers(n)
            goes(if (n % 2 == 1L) 140f else -140f, 960)
            assertTrue(pets > had, "the ${n}. time: $pets")
            assertTrue(abs(left("silo") - silo) < 2, "the ${n}. time: ${left("silo")}, $silo")
        }
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        settle()
        assertTrue(abs(left("silo") - silo) < 2, "nor does it go on by itself")
    }

    @Test
    fun `with a second finger that rests the garden does not go on by itself`() = runComposeUiTest {
        show()
        val page = onNodeWithTag(GARDEN_TAG)
        page.performTouchInput { down(0, middle("it")) }
        repeat(6) { page.performTouchInput { updatePointerBy(0, Offset(-16f, 0f)); move(16) }; mainClock.advanceTimeByFrame() }
        val silo = left("silo")
        page.performTouchInput { down(1, Offset(320f, 200f)) }
        pass(600)
        assertTrue(abs(left("silo") - silo) < 2, "${left("silo")}, $silo")
        page.performTouchInput { up(1); up(0) }
    }

    /** It is asleep in its bed, before their eyes. */
    private fun ComposeUiTest.toBed(moves: Boolean = true) {
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "content", energy = 64))))
        far = true
        trip = sleeps
        show(moves)
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
        until("its room") { there("room") && there("bed") }
    }

    /** A press of so many [ms] on it there. */
    private fun ComposeUiTest.pressed(ms: Long) {
        pets = 0
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(middle("bed")) }
        pass(ms)
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        settle()
    }

    @Test
    fun `a long press on it in its bed pets it once, and its bubbles come up as after a short one`() = runComposeUiTest {
        toBed()
        for (ms in listOf(100L, 600, 600, 100)) {
            pressed(ms)
            assertEquals(1 to GardenCard.Home, pets to visit.card, "pressed for $ms")
            visit.close()
            settle()
        }
    }

    @Test
    fun `whoever keeps a hand on it in its bed pets it over and over`() = runComposeUiTest {
        toBed()
        pressed(5_000)
        assertTrue(pets in 4..5, "$pets")
    }

    @Test
    fun `and no more often where nothing moves`() = runComposeUiTest {
        toBed(moves = false)
        pressed(600)
        assertEquals(1, pets)
        visit.close()
        settle()
        pressed(5_000)
        assertTrue(pets in 4..5, "$pets")
    }

    @Test
    fun `whoever goes along from it and back a little is on their way still`() = runComposeUiTest {
        show()
        val silo = left("silo")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(middle("it")) }
        goes(-80f, 240)
        goes(30f, 128)
        goes(-80f, 240)
        val gone = left("silo") - silo
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        settle()
        assertTrue(gone < -100, "$gone")
        assertEquals(0, pets)
        assertNull(visit.card)
    }

    @Test
    fun `whoever slowly goes on past it goes along the garden from there`() = runComposeUiTest {
        show()
        val (at, silo) = middle("it") to left("silo")
        val page = onNodeWithTag(GARDEN_TAG)
        page.performTouchInput { down(at) }
        // In steps that a finger makes in one picture: about 160 to the left in more than a second.
        repeat(80) { page.performTouchInput { moveBy(Offset(-2f, 0f), delayMillis = 16) }; mainClock.advanceTimeByFrame() }
        assertTrue(left("silo") < silo - 60, "${left("silo")}, $silo")
        page.performTouchInput { up() }
        settle()
        assertTrue(pets <= 1, "$pets")
        assertNull(visit.card)
    }

    @Test
    fun `a flick that begins on it goes along the garden, and on after that`() = runComposeUiTest {
        show()
        val (at, silo) = middle("it") to left("silo")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(at); repeat(6) { moveBy(Offset(-14f, 0f), delayMillis = 16) }; up() }
        mainClock.advanceTimeByFrame()
        val first = left("silo")
        assertTrue(first < silo - 50, "$first, $silo")
        settle()
        assertTrue(left("silo") < first - 5, "as with any other it goes on for a little")
        assertEquals(0, pets)
        assertNull(visit.card)
    }
}
