package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The party there is in the garden when the buddy has grown, and how it comes home from a journey. */
@OptIn(ExperimentalTestApi::class)
class GardenFeastTest : GardenRig() {
    private val parties get() = asked.count { it == "/v1/garden/party/grown/seen" }
    /** It is as it was before it grew. */
    private fun ComposeUiTest.isSmall() = colour(middle("it")) == Color(0xFF20E0E0)
    private fun ComposeUiTest.guests() = listOf(1, 2).filter { there("guest$it") }
    private fun BuddyState.feels(pose: String, mood: String = "content") =
        copy(view = view!!.copy(buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = pose, mood = mood, energy = 64))))

    @Test
    fun `the old ones come down for its party, and among them it grows`() = runComposeUiTest {
        party = "grown"
        show()
        until("the first of them") { there("guest2") }
        node("guest2").assertContentDescriptionEquals("Tavupath")
        assertFalse(there("elder2"), "its nest is empty")
        watch(6_000, "the other one") { there("guest1") }
        assertFalse(there("elder1"))
        watch(12_000, "they sit round it") { there("glitter") }
        assertEquals(152f, column("guest2"), 1.5f)
        assertEquals(76f, column("guest1"), 1.5f)
        assertEquals(126f, column("it"), 1.5f)
        assertTrue(isSmall(), "it has not grown yet")
        assertEquals(0, parties)
        watch(4_000, "the server is told, or on its way to be") { !isSmall() }
        until("the server is told") { parties == 1 }
        assertFalse(isSmall())
        watch(30_000, "they are up there again") { guests().isEmpty() }
        assertTrue(there("elder1") && there("elder2"))
        pass(8_000)
        assertEquals(listOf<Any>(1, emptyList<Int>(), false), listOf(parties, guests(), isSmall()), "once")
    }

    @Test
    fun `the garden opens where its party is to be, wherever it likes it best`() = runComposeUiTest {
        stand = listOf(270, 154)
        party = "grown"
        show()
        until("the first of them") { there("guest2") }
        assertTrue(inView("it") && inView("guest2"), "${middle("it")} ${middle("guest2")}")
        assertEquals(126f, column("it"), 1.5f)
        watch(20_000, "it has grown") { !isSmall() }
        until("the server is told") { parties == 1 }
    }

    @Test
    fun `when nobody looks any more it is over, and begins anew once they are back`() = runComposeUiTest {
        party = "grown"
        show()
        until("the first of them") { there("guest2") }
        pull(80)
        watch(3_000, "nobody is down there") { guests().isEmpty() }
        assertFalse(visit.watches)
        pass(6_000)
        assertEquals(0, parties)
        assertTrue(isSmall(), "where they look it is still small")
        pull(-80)
        watch(6_000, "they come again") { there("guest2") }
        watch(20_000, "it has grown") { !isSmall() }
        until("the server is told") { parties == 1 }
    }

    /** They sit there already, and something comes between that is over again: [over] leads them back. */
    private fun ComposeUiTest.comesBetween(what: () -> Unit, over: () -> Unit) {
        party = "grown"
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        show()
        until("the first of them") { there("guest2") }
        watch(6_000, "both") { guests().size == 2 }
        assertTrue(visit.watches)
        assertNull(visit.card, "no idea in the middle of that")
        what()
        pass(3_000)
        assertFalse(visit.watches, "it has been stopped")
        assertEquals(0, parties)
        over()
        watch(20_000, "all of them again") { guests().size == 2 }
        assertTrue(isSmall())
        watch(20_000, "it has grown", { assertNull(visit.card) }) { parties == 1 }
        watch(40_000, "and then it has its idea") { visit.card == GardenCard.Idea(7) }
    }

    @Test
    fun `whoever opens a card meanwhile sees it from the beginning once that is closed`() = runComposeUiTest { comesBetween({ tap("silo") }) { runOnUiThread { visit.back() } } }

    @Test
    fun `so does whoever has gone into a house`() = runComposeUiTest {
        comesBetween({ runOnUiThread { visit.goInto("library") }; until("the library") { there("room") } }) { runOnUiThread { visit.back() } }
    }

    @Test
    fun `and whose window has another size, or has shown nothing for a while`() = runComposeUiTest {
        comesBetween({ playing.value = false; size = DpSize(WIDE.dp - 30.dp, TALL.dp) }) { playing.value = true }
    }

    @Test
    fun `whose window only gets narrower is there still`() = runComposeUiTest {
        party = "grown"
        show()
        until("the first of them") { there("guest2") }
        size = DpSize(300.dp, TALL.dp)
        watch(30_000, "it has grown") { parties == 1 }
        assertTrue(inView("it"), "${middle("it")}")
    }

    @Test
    fun `whoever leaves once it has grown has seen that`() = runComposeUiTest {
        party = "grown"
        show()
        until("the server is told") { parties == 1 }
        open = false
        settle()
        open = true
        until("the garden") { there("it") }
        pass(6_000)
        assertEquals(listOf<Any>(1, emptyList<Int>(), false), listOf(parties, guests(), isSmall()))
    }

    @Test
    fun `where nothing moves it has grown already, and the server is told`() = runComposeUiTest {
        party = "grown"
        show(moves = false)
        until("the server is told") { parties == 1 }
        assertEquals(listOf<Any>(emptyList<Int>(), false), listOf(guests(), isSmall()))
    }

    @Test
    fun `before an empty desk there is no party, and there is one as soon as somebody is back`() = runComposeUiTest {
        stand = listOf(270, 154)
        attended = false
        party = "grown"
        show()
        repeat(60) { pass(200); assertEquals(listOf<Any>(0, emptyList<Int>()), listOf(parties, guests())) }
        attended = true
        watch(8_000, "they come down") { there("guest2") }
        watch(20_000, "it has grown") { parties == 1 }
        assertTrue(inView("it") && inView("guest2"))
    }

    @Test
    fun `whoever is gone before it has grown sees all of that once they are back`() = runComposeUiTest {
        party = "grown"
        show()
        until("the first of them") { there("guest2") }
        attended = false
        watch(8_000, "nobody is down there") { guests().isEmpty() }
        pass(10_000)
        assertEquals(0, parties)
        attended = true
        watch(8_000, "they come down") { there("guest2") }
        watch(20_000, "it has grown") { parties == 1 }
    }

    @Test
    fun `where nothing moves it has not grown before an empty desk either`() = runComposeUiTest {
        attended = false
        party = "grown"
        show(moves = false)
        pass(2_000)
        assertEquals(0, parties)
        attended = true
        until("the server is told") { parties == 1 }
    }

    @Test
    fun `at night it sleeps as small as it was, and in the morning they are taken to its party`() = runComposeUiTest {
        stand = listOf(270, 154)
        party = "grown"
        partyNow = false
        night = true
        buddy.value = there.feels("asleep", "sleeping")
        show()
        pass(8_000)
        assertEquals(listOf<Any>(0, emptyList<Int>(), true), listOf(parties, guests(), isSmall()))
        assertEquals(270f, column("it"), 1f)
        night = false
        partyNow = true
        buddy.value = there
        keeper.look()
        until("they come down") { there("guest2") }
        watch(20_000, "it has grown") { parties == 1 }
        assertTrue(inView("it") && inView("guest2"))
    }

    @Test
    fun `in a room it is as small as that as well`() = runComposeUiTest {
        party = "grown"
        // In a storm nobody comes down.
        partyNow = false
        show()
        assertTrue(isSmall())
        intoLibrary()
        until("it") { there("it") }
        watch(6_000, "it is in view") { inView("it") }
        assertTrue(isSmall())
    }

    @Test
    fun `whoever asks for that is taken to it, from another end of the garden and out of a house`() = runComposeUiTest {
        party = "grown"
        show()
        until("the first of them") { there("guest2") }
        // They go away before it has grown, and are left alone there.
        pull(80)
        watch(3_000, "nobody is down there") { guests().isEmpty() }
        val was = left("silo")
        pass(5_000)
        assertEquals(was, left("silo"))
        runOnUiThread { visit.goToSight("f") }
        watch(8_000, "they come") { there("guest2") }
        // It had gone along with them, and comes back to that as well.
        watch(3_000, "all of that is in view") { inView("it") && inView("guest2") }
        runOnUiThread { visit.goInto("library") }
        until("the library") { there("room") }
        assertEquals(0, parties)
        runOnUiThread { visit.goToSight("f") }
        until("the garden") { there("silo") }
        watch(8_000, "they come") { there("guest2") }
        watch(20_000, "it has grown") { parties == 1 }
    }

    @Test
    fun `one that falls due while it carries something begins once that is in its house`() = runComposeUiTest {
        news = mapOf("w9" to false)
        show()
        watch(10_000, "it sets off with that") { there("held") }
        party = "grown"
        keeper.look()
        until("the party") { keeper.state.value.party() != null }
        assertTrue(there("held"))
        watch(20_000, "it is in there", look = { assertEquals(emptyList(), guests()) }) { !there("held") }
        watch(15_000, "they come down") { there("guest2") }
        watch(20_000, "it has grown") { parties == 1 }
        assertTrue(inView("it") && inView("guest2"))
    }

    @Test
    fun `what is new waits until they have seen it grow`() = runComposeUiTest {
        show()
        press(Key.MoveEnd)
        pass(3_000)
        assertTrue(left("silo") < -100, "where it is to be is out of view")
        news = mapOf("w9" to false)
        party = "grown"
        keeper.look()
        watch(20_000, "they come down", look = { Thread.sleep(1); assertFalse(there("held"), "one after the other") }) { there("guest2") }
        watch(20_000, "it has grown") { parties == 1 }
        watch(30_000, "it sets off with that") { there("held") }
    }

    @Test
    fun `one that falls due while the buddy is in at its door for the rain begins as well`() = runComposeUiTest {
        show()
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
        weather = GardenPicture.RAIN
        atHome = GardenBusy("watches", at = listOf(220, 154), inside = GardenInside("library", listOf(PART + 70, 154), "sun"))
        buddy.value = there.feels("idle").let { it.copy(view = it.view!!.copy(busy = BuddyBusy("watches"))) }
        keeper.look()
        watch(20_000, "it is in there", look = { Thread.sleep(1) }) { !there("it") }
        pull(20)
        party = "grown"
        keeper.look()
        watch(20_000, "they come down", look = { Thread.sleep(1) }) { there("guest2") }
        watch(20_000, "it has grown") { parties == 1 }
        assertTrue(inView("it") && inView("guest2"))
    }

    // ------------------------------------------------------------ home from a journey

    @Test
    fun `it comes home with all it had with it, and takes what it has brought to its house`() = runComposeUiTest {
        show()
        open = false
        settle()
        news = mapOf("w9" to false)
        trips = setOf("w9")
        learns("all it has with it") { keeper.state.value.brings }
        open = true
        watch(6_000, "it is on its way in") { there("pack") }
        val at = column("it")
        assertTrue(at > 200f, "from the right: $at")
        watch(12_000, "it is there", { assertFalse(there("held"), "both would be too much") }) { !there("pack") }
        assertTrue(inView("it") && column("it") < at - 20, "${column("it")}")
        watch(6_000, "the card") { there("held") }
        watch(30_000, "it is in its house") { news["w9"] == true }
        watch(6_000, "it is out again") { !there("held") }
        pass(12_000)
        assertFalse(there("pack"), "once")
    }

    @Test
    fun `while it is away its sign stands at its place, and once they are back it comes in before them`() = runComposeUiTest {
        stand = listOf(170, 154)
        buddy.value = there.feels("away", "travelling")
        show()
        assertEquals(170f, column("it"), 1f)
        pull(-60)
        pass(9_000)
        assertEquals(170f, column("it"), 1f, "a sign goes nowhere")
        news = mapOf("w9" to false)
        trips = setOf("w9")
        keeper.look()
        until("the news") { keeper.state.value.comes }
        buddy.value = there
        watch(12_000, "it comes in") { there("pack") }
        watch(12_000, "it is there") { !there("pack") }
        assertTrue(inView("it"))
    }

    @Test
    fun `where nothing moves it is back, and what it has brought is in its house`() = runComposeUiTest {
        news = mapOf("w9" to false)
        trips = setOf("w9")
        show(moves = false)
        until("it is in its house") { news["w9"] == true }
        assertTrue(there("it") && inView("it"))
        assertFalse(there("pack"))
    }
}
