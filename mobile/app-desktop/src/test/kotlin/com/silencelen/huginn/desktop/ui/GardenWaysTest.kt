package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The garden where it is not as it should be: a server that is slow or away, a very long room, a small glass, large letters. */
@OptIn(ExperimentalTestApi::class)
class GardenWaysTest : GardenRig() {
    private val wall = Color(0xFF102030)
    private val ground = Color(0xFF208040)

    private fun ComposeUiTest.words(n: Int) = runCatching { node("card.text").assertTextEquals("The words of $n.") }.isSuccess
    private fun ComposeUiTest.box(what: String) = node(what).fetchSemanticsNode().boundsInRoot
    private fun ComposeUiTest.has(what: String) = there(what) && runCatching { node(what).assertIsFocused() }.isSuccess
    private fun ComposeUiTest.inView(work: Int) = there("work.w$work") && left("work.w$work") >= 0 && left("work.w$work") + 40 * PX <= size.width.value
    private fun ComposeUiTest.close(work: Int) { tap("work.w$work"); until("the work") { words(work) } }
    private fun work(n: Int) = BuddyWork("w$n", "text", "Work $n", "library")

    /** The real time [what] takes, in milliseconds. */
    /** How long after [from] the server has been asked for that work, however long the drawing takes. */
    private fun asksFor(work: Int, from: Long): Long = reached.first { (path, at) -> path == "/v1/garden/works/w$work" && at >= from }.let { (_, at) -> (at - from) / 1_000_000 }
    private fun took(what: () -> Unit): Long = System.nanoTime().let { from -> what(); (System.nanoTime() - from) / 1_000_000 }

    // ---------------------------------------------------- to a work

    @Test
    fun `a work is close at once, and one goes in as soon as its house is there`() = runComposeUiTest {
        // The garden that is held is from before: there is no library in it.
        houses = emptyList()
        show()
        houses = listOf("library")
        down = true
        runOnUiThread { visit.goTo(work(9), "f") }
        pass(3_000)
        node("card.name").assertTextEquals("Work 9")
        assertTrue(there("silo") && there("card.late"), "outside, and it says why there is no more of it")
        assertFalse(there("late"), "that is said once")
        down = false
        keeper.look()
        until("the room, and the work close") { there("work.w9") && words(9) }
        assertFalse(there("silo") || there("card.late"))
        assertTrue(inView(9))
        assertEquals("library", visit.house)
    }

    @Test
    fun `a work whose house has no room is close outside`() = runComposeUiTest {
        show()
        runOnUiThread { visit.goTo(BuddyWork("k1", "postcard", "The pond", "travel-museum"), "f") }
        until("its tale") { there("card.text") && visit.house == null }
        node("card.text").assertTextEquals("One pebble did not roll away.")
        assertTrue(there("silo") && there("card"))
        assertTrue(visit.back())
        settle()
        assertFalse(there("card"))
        assertFalse(visit.back(), "nobody is before a door that does not open")
    }

    @Test
    fun `a work of another server's buddy is gone to as well`() = runComposeUiTest {
        show()
        open = false
        settle()
        // The app talks to another one by now, and its buddy's meadow has the button.
        buddy.value = BuddyState()
        learns("nothing to be known") { keeper.state.value.garden == null }
        buddy.value = there.copy(view = there.view!!.copy(family = "another"))
        learns("that one's garden") { keeper.state.value.garden != null }
        runOnUiThread { visit.goTo(work(9), "another"); open = true }
        until("the work, close") { there("work.w9") && words(9) }
        assertEquals("library", visit.house)
    }

    @Test
    fun `whoever thinks better of it at a door stays outside`() = runComposeUiTest {
        show()
        doors = false
        runOnUiThread { visit.goInto("library") }
        settle()
        assertEquals("library", visit.house)
        tap("silo")
        assertNull(visit.house, "that is what they want to see now")
        assertTrue("treat" in round())
        doors = true
        keeper.look()
        pass(1_500)
        Thread.sleep(400)
        settle()
        assertTrue(there("silo") && "treat" in round())
        assertFalse(there("room"))
    }

    // ---------------------------------------------------- along the wall

    @Test
    fun `whoever walks on from a work is not fetched back, and nothing goes on behind one that is held up`() = runComposeUiTest {
        works = 24
        show()
        intoLibrary()
        val begins = left("work.w23")
        close(23)
        val there = left("work.w23")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(100f, 40f)) }
        repeat(4) { onNodeWithTag(GARDEN_TAG).performMouseInput { scroll(-1f) }; pass(220) }
        assertEquals(there, left("work.w23"), "not by the wheel: it began at $begins")
        assertTrue(words(23), "it is held up still")
        tap("card.close")
        assertNull(visit.card)
        repeat(16) { onNodeWithTag(GARDEN_TAG).performMouseInput { scroll(-1f) }; pass(220) }
        until("what hangs there") { there("work.w12") }
        val at = left("work.w12")
        pass(2_000)
        assertEquals(at, left("work.w12"), "by the wheel")
        press(Key.MoveHome)
        until("the first of them") { there("work.w0") }
        pass(1_000)
        assertEquals(10f * PX, left("work.w0"), "by a key")
        onNodeWithTag(GARDEN_TAG).performTouchInput { swipe(Offset(300f, 60f), Offset(40f, 60f), durationMillis = 90) }
        pass(3_000)
        val some = (0 until works).first { inView(it) }
        val far = left("work.w$some")
        assertTrue(some > 1, "it has gone along: $some")
        pass(1_000)
        assertEquals(far, left("work.w$some"), "by a finger")
        assertTrue(!there("work.w23"), "and that one is far from there")
        // From one that hangs there to the one before it, and the wall goes along with that.
        close(some)
        press(Key.DirectionLeft)
        until("that one") { words(some - 1) && inView(some - 1) }
    }

    @Test
    fun `the arrow keys go on, however far what has the keyboard is by then`() = runComposeUiTest {
        works = 24
        show()
        intoLibrary()
        for (n in 1..12) if (!has("work.w23")) press(Key.Tab)
        assertTrue(has("work.w23"))
        repeat(40) { press(Key.DirectionLeft) }
        until("the other end") { there("work.w0") }
        assertEquals(10f * PX, left("work.w0"))
        assertTrue(has("work.w23"))
        press(Key.Enter)
        until("the one that has the keyboard") { words(23) && inView(23) }
        for (n in 22 downTo 8) { press(Key.DirectionLeft); until("work $n") { words(n) && inView(n) } }
    }

    @Test
    fun `a click beside what has the keyboard leaves it with the garden`() = runComposeUiTest {
        show()
        press(Key.Tab)
        val had = listOf("elder1", "elder2", "silo", "library", "it").filter { has(it) }
        assertEquals(1, had.size, "$had")
        onNodeWithTag(GARDEN_TAG).performMouseInput { click(Offset(340f, 30f)) }
        pass(300)
        assertFalse(has(had.single()))
        val at = left("silo")
        press(Key.DirectionRight)
        assertTrue(left("silo") < at - 60, "$at, ${left("silo")}")
    }

    @Test
    fun `whoever comes back to a card that is open has the keys as well`() = runComposeUiTest {
        runOnUiThread { visit.show(GardenCard.Elder(1)) }
        show()
        assertTrue(there("card"))
        val at = left("silo")
        press(Key.DirectionRight)
        assertTrue(left("silo") < at - 60, "$at, ${left("silo")}")
    }

    @Test
    fun `a button that has nothing to do keeps the keyboard, and an egg that is hatched gives it back`() = runComposeUiTest {
        works = 3
        egg = listOf(110, 154)
        buddy.value = there.copy(view = there.view!!.copy(canHatch = true), egg = eggSheet)
        show()
        for (n in 1..12) if (!has("egg")) press(Key.Tab)
        press(Key.Enter)
        assertEquals(1, hatches)
        egg = emptyList()
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(name = "Murrel", generation = 4)), act = BuddyAct(1, BuddyClips.HATCHING, eggSheet))
        settle()
        press(Key.MoveEnd)
        assertEquals(300f * PX - WIDE, 140f * PX - left("silo"), "outside")
        tap("library")
        until("its room") { there("work.w2") }
        close(2)
        for (n in 1..12) if (!has("card.previous")) press(Key.Tab)
        for (n in 1 downTo 0) { press(Key.Enter); until("work $n") { words(n) } }
        node("card.previous").assertIsNotEnabled().assertIsFocused()
        press(Key.Enter)
        assertTrue(words(0))
        press(Key.DirectionRight)
        until("the way back") { words(1) }
    }

    @Test
    fun `at an end one is there again when the window is as it was`() = runComposeUiTest {
        show()
        press(Key.MoveEnd)
        val outside = left("silo")
        size = DpSize(700.dp, TALL.dp)
        settle()
        size = DpSize(WIDE.dp, TALL.dp)
        settle()
        assertEquals(outside, left("silo"))
        intoLibrary()
        press(Key.MoveEnd)
        val at = left("work.w9")
        size = DpSize(700.dp, TALL.dp)
        settle()
        assertTrue(left("work.w9") > at + 300, "there is more of it to be seen")
        size = DpSize(WIDE.dp, TALL.dp)
        settle()
        assertEquals(at, left("work.w9"))
    }

    @Test
    fun `where nothing is to move one is there at once`() = runComposeUiTest {
        show(moves = false)
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.MoveEnd) }
        pass(40)
        assertEquals(300f * PX - WIDE, 140f * PX - left("silo"))
        tap("library")
        until("its newest work") { there("work.w9") }
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.MoveHome) }
        pass(40)
        until("the first") { there("work.w0") }
        assertEquals(10f * PX, left("work.w0"))
        runOnUiThread { visit.goTo(work(9), "f") }
        val seen = mutableSetOf<Float>()
        repeat(40) { pass(16); Thread.sleep(2); if (there("work.w9")) seen += left("work.w9") }
        assertTrue(seen.size <= 2, "there, or not there: $seen")
        assertTrue(inView(9))
    }

    @Test
    fun `of a room with more parts than are shown one sees the same when something new comes`() = runComposeUiTest {
        works = 204
        show()
        intoLibrary()
        press(Key.MoveHome)
        repeat(4) { press(Key.DirectionRight) }
        until("what hangs there") { there("work.w8") }
        val at = left("work.w8")
        assertFalse(there("work.w3"), "the eldest two parts are left out")
        works = 206
        keeper.look()
        until("one more part") { keeper.state.value.garden!!.rooms.getValue("library").parts.size == 103 }
        until("what hung there") { there("work.w8") }
        assertEquals(at, left("work.w8"))
    }

    @Test
    fun `from the one that was the newest one goes on to what is new, and nothing moves before that`() = runComposeUiTest {
        show()
        intoLibrary()
        close(9)
        node("card.next").assertIsNotEnabled()
        val at = left("work.w9")
        works = 11
        keeper.look()
        until("it to be known") { runCatching { node("card.next").assertIsEnabled() }.isSuccess }
        assertEquals(at, left("work.w9"))
        press(Key.DirectionRight)
        until("the newest") { words(10) && inView(10) }
    }

    // ---------------------------------------------------- without the server

    @Test
    fun `what is not here is a bare wall, that is said after a while, and it comes as soon as it can`() = runComposeUiTest {
        works = 24
        show()
        intoLibrary()
        doors = false
        press(Key.MoveHome)
        assertFalse(there("late"), "not at once")
        for (x in listOf(5f, 180f, 355f)) assertEquals(listOf(wall, ground), listOf(100f, 450f).map { colour(Offset(x, it)) }, "at $x")
        pass(2_000)
        assertTrue(there("late"))
        doors = true
        val ms = took {
            keeper.look()
            until("the first of them") { there("work.w0") }
        }
        assertTrue(ms < 2_500, "it did not wait for the next try: $ms ms")
        assertFalse(there("late"))
        assertTrue(thing(colour(middle("work.w0"))))
        // The same before a door.
        doors = false
        runOnUiThread { visit.leave(); visit.goInto("library") }
        works = 25
        keeper.look()
        until("the room to be another one") { keeper.state.value.garden!!.rooms.getValue("library").parts.size == 13 }
        pass(2_000)
        assertTrue(there("late") && there("silo") || there("room"), "a door that does not open says why")
    }

    @Test
    fun `that the next work does not come is said over the last one, and a press asks again`() = runComposeUiTest {
        show()
        intoLibrary()
        close(9)
        down = true
        tap("card.previous")
        assertTrue(words(9) && !there("card.late"))
        pass(2_000)
        assertTrue(words(9) && there("card.late"))
        node("card.previous").assertIsEnabled()
        down = false
        val from = System.nanoTime()
        tap("card.previous")
        until("the one before") { words(8) }
        assertTrue(asksFor(8, from) < 2_500, "${asksFor(8, from)} ms")
        assertFalse(there("card.late"))
    }

    @Test
    fun `an arrow key asks again for a work that does not come, as the arrow on its card does`() = runComposeUiTest {
        show()
        intoLibrary()
        close(9)
        down = true
        press(Key.DirectionLeft)
        // By now the next try is six seconds away.
        val end = System.nanoTime() + 5_000_000_000
        while (System.nanoTime() < end) { Thread.sleep(50); pass(50) }
        assertTrue(words(9) && there("card.late"))
        down = false
        val from = System.nanoTime()
        press(Key.DirectionLeft)
        until("the one before") { words(8) }
        assertTrue(asksFor(8, from) < 2_500, "${asksFor(8, from)} ms")
    }

    @Test
    fun `whoever presses once more at a door that does not open has the room asked for again`() = runComposeUiTest {
        doors = false
        show()
        press(Key.MoveEnd)
        tap("library")
        val end = System.nanoTime() + 5_000_000_000
        while (System.nanoTime() < end) { Thread.sleep(50); pass(50) }
        assertTrue(there("late") && !there("room"))
        doors = true
        val ms = took {
            tap("library")
            until("the room") { there("room") }
        }
        assertTrue(ms < 2_500, "$ms ms")
    }

    @Test
    fun `whoever is in a room as night falls stays there, and has it as it was until the other pictures are here`() = runComposeUiTest {
        show()
        intoLibrary()
        val at = left("work.w9")
        doors = false
        light = " by night"
        keeper.look()
        until("the other room") { keeper.state.value.garden!!.rooms.getValue("library").parts.first().endsWith("by night") }
        repeat(20) {
            pass(100)
            assertTrue(there("room") && there("work.w9") && thing(colour(middle("work.w9"))))
        }
        doors = true
        keeper.look()
        until("the room by night") { keeper.state.value.parts.keys.any { it.endsWith("by night") } }
        repeat(20) {
            pass(100)
            assertTrue(there("room") && there("work.w9") && thing(colour(middle("work.w9"))))
        }
        assertEquals(at, left("work.w9"), 1f, "and they are where they were")
        assertFalse(there("late"))
    }

    @Test
    fun `what it says is not over its head where its words are hidden`() = runComposeUiTest {
        buddy.value = there.copy(view = there.view!!.copy(lines = listOf(BuddyLine(1, 1_766_499_990_000, "A pond is a small sea."))))
        show()
        fun said() = onAllNodesWithText("A pond is a small sea.").fetchSemanticsNodes().isNotEmpty()
        assertTrue(said())
        talks = false
        settle()
        assertFalse(said())
        tap("silo")
        assertFalse(said())
        assertTrue("treat" in round() && onAllNodesWithText("Skaii is calm").fetchSemanticsNodes().isNotEmpty(), "all the rest is there")
    }

    // ---------------------------------------------------- the glass

    @Test
    fun `a work is held up in the dark before all else, and the wall is as it was after it`() = runComposeUiTest {
        hang = 100
        size = DpSize(WIDE.dp, 330.dp)
        show()
        intoLibrary()
        val (before, beside) = box("work.w9") to Offset(4f, 326f)
        assertEquals(ground, colour(beside))
        close(9)
        val (work, page) = box("card.text") to box("card")
        assertEquals(WIDE.toFloat() to 330f, page.width to page.height)
        assertTrue(work.top >= 0 && work.height > 0 && work.bottom <= box("card.close").top, "what can be done with it is under it: $work")
        assertTrue(colour(beside).luminance() < ground.luminance() / 2, "all is dark beside it: ${colour(beside)}")
        tap("card.close")
        assertEquals(before, box("work.w9"))
        assertEquals(ground, colour(beside))
    }

    @Test
    fun `the way along the wall is the same for somebody who reads from the right`() = runComposeUiTest {
        show(way = LayoutDirection.Rtl)
        intoLibrary()
        close(9)
        assertTrue(left("card.previous") < left("card.next"))
        assertTrue(left("card.close") < left("card.previous"), "what puts it away is as they read")
    }

    @Test
    fun `with very large letters on a small glass there is still all of a work to be read`() = runComposeUiTest {
        size = DpSize(320.dp, 280.dp)
        letters = 2f
        show()
        intoLibrary()
        close(9)
        repeat(4) { press(Key.DirectionDown); settle() }
        val (text, card) = box("card.text") to box("card")
        assertTrue(text.height >= 40 && text.bottom <= card.bottom, "$text in $card")
        assertTrue(box("card.close").let { it.top >= card.top && it.bottom <= card.bottom })
    }

    @Test
    fun `in a very low view no name is over the next nest`() = runComposeUiTest {
        fun sign(px: Int) = box("elder1").let { colour(Offset(it.center.x, it.bottom + 2 * px + 2)) } == Color(0xFFFFFAF0)
        show()
        press(Key.MoveHome)
        assertTrue(sign(PX))
        size = DpSize(290.dp, 150.dp)
        settle()
        press(Key.MoveHome)
        assertFalse(sign(1))
    }
}
