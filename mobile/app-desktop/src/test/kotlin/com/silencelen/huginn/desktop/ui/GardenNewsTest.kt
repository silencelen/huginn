package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What is new in the garden: the buddy takes it to its house, a flag is up on that until somebody has seen it there, and
 * what is in the air says how the server is.
 */
@OptIn(ExperimentalTestApi::class)
class GardenNewsTest : GardenRig() {
    private val told get() = asked.filter { it.endsWith("/carried") || it.endsWith("/seen") }.map { it.removePrefix("/v1/garden/works/") }
    private val held = Color(0xFF20E0E0)
    private val red = Color(0xFFE01020)
    private fun ComposeUiTest.flagIsUp() = there("flag.library")
    /** The columns the view begins at. */
    private fun ComposeUiTest.from() = 140 - left("silo") / PX

    @Test
    fun `something new is taken to its house, they go along, and a flag goes up`() = runComposeUiTest {
        news = mapOf("w8" to false, "w9" to false)
        size = size.copy(width = 300.dp)
        show()
        until("what it holds") { there("held") }
        assertFalse(flagIsUp())
        node("library").assertContentDescriptionEquals("Library")
        val head = node("held").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
        assertTrue(head < middle("it").y && abs(middle("held").x - middle("it").x) <= 2 * PX, "over its head: $head, ${middle("it")}")
        assertEquals(held, colour(middle("held")), "and it can be seen")

        val began = from()
        var last = middle("it").x
        watch(12_000, "it is at the door", { middle("it").x.let { x -> assertTrue(x in 40f..260f, "in view all the way: $x"); last = x } }) { !there("held") }
        assertTrue(from() > began + 20, "they went along: $began to ${from()}")
        assertEquals(emptyList(), told)
        assertFalse(flagIsUp(), "first it has to be in there")
        watch(2_000, "the flag") { flagIsUp() }
        until("the server is told") { told.size == 2 }
        assertEquals(setOf("w8/carried", "w9/carried"), told.toSet(), "of everything there is for this house")
        settle()
        val pole = node("flag.library").fetchSemanticsNode().let { it.positionInRoot + Offset(it.size.width / 2f, 5f * PX) }
        assertEquals(red, colour(pole), "it is up")
        node("library").assertContentDescriptionEquals("Library, with something new")
        watch(3_000, "it comes out") { colour(middle("it") + Offset(0f, 0f)) != colour(Offset(2f, 2f)) && middle("it").y > 140f * PX / 2 }
        pass(4_000)
        assertFalse(there("held"))
        assertEquals(2, told.size, "once")
    }

    private fun leftBehind(go: SemanticsNodeInteraction.() -> Unit) = runComposeUiTest {
        news = mapOf("w9" to false)
        show()
        until("what it holds") { there("held") }
        // It has set off, and they go along.
        val began = from()
        watch(3_000, "they go along") { from() > began + 6 }
        onNodeWithTag(GARDEN_TAG).go()
        pass(300)
        val here = from()
        assertFalse(flagIsUp(), "it is on its way")
        repeat(8) { pass(60); assertEquals(here, from()) }
        watch(12_000, "it is there all the same") { flagIsUp() }
        assertEquals(here, from())
    }
    @Test fun `whoever goes somewhere else stays there, and it goes on without them`() = leftBehind { performTouchInput { swipeRight() } }
    @Test fun `so does whoever turns a wheel sideways`() = leftBehind { performMouseInput { moveTo(center); repeat(6) { scroll(-1f, ScrollWheel.Horizontal); advanceEventTime(16) } } }

    /** Where it goes nowhere, what is new is in its house already. */
    private fun staysAtHome(moves: Boolean = true, how: (BuddyMood) -> BuddyMood = { it }) = runComposeUiTest {
        news = mapOf("w9" to false)
        val its = there.view!!.buddy!!
        buddy.value = there.copy(view = there.view!!.copy(buddy = its.copy(mood = how(its.mood!!))))
        show(moves)
        until("the flag") { flagIsUp() && told.isNotEmpty() }
        assertFalse(there("held"))
        assertEquals(listOf("w9/carried"), told)
        assertEquals(mapOf("w9" to true), news)
    }
    @Test fun `it sleeps, and the flag is up`() = staysAtHome { it.copy(pose = "asleep") }
    @Test fun `it holds its sign up, and the flag is up`() = staysAtHome { it.copy(sign = 2) }
    @Test fun `nothing moves here, and the flag is up`() = staysAtHome(moves = false)

    @Test
    fun `before an empty desk nothing new is carried anywhere`() = runComposeUiTest {
        attended = false
        news = mapOf("w9" to false)
        show()
        repeat(40) { pass(200); assertFalse(there("held")) }
        assertEquals(emptyList(), told)
        attended = true
        watch(6_000, "it sets off with that") { there("held") }
        watch(20_000, "the flag") { flagIsUp() }
    }

    @Test
    fun `nor is it in its place there before somebody is back where nothing moves`() = runComposeUiTest {
        attended = false
        news = mapOf("w9" to false)
        home = listOf(GardenThing("lantern", "a lantern", "2025-12-22", generation = 3))
        show(moves = false)
        val placed = { asked.filter { it.startsWith("/v1/garden/things/") } }
        repeat(100) { Thread.sleep(3); pass(50); assertFalse(flagIsUp()) }
        assertEquals(emptyList(), told + placed())
        attended = true
        until("the flag") { flagIsUp() && told.isNotEmpty() && placed().isNotEmpty() }
        assertEquals(listOf("w9/carried", "/v1/garden/things/lantern/placed"), told + placed())
    }

    @Test
    fun `a flag is up until what is new has been seen in there`() = runComposeUiTest {
        news = mapOf("w0" to true, "w9" to true)
        show()
        until("the flag") { flagIsUp() }
        intoLibrary()
        assertTrue(there("new.w9") && !there("new.w8"))
        node("work.w9").assertContentDescriptionEquals("Work 9, Wauvimi, new")
        until("it has been seen") { told == listOf("w9/seen") }
        // The eldest is new as well, at the other end of the room.
        runOnUiThread { visit.back() }
        settle()
        assertTrue(flagIsUp())
        intoLibrary()
        assertFalse(there("new.w9"), "they know that one by now")
        press(Key.MoveHome)
        until("that one") { there("new.w0") }
        until("it has been seen too") { told == listOf("w9/seen", "w0/seen") }
        assertTrue(there("new.w0"), "its stars stay while they are there")
        runOnUiThread { visit.back() }
        settle()
        assertTrue(there("silo") && !flagIsUp())
        node("library").assertContentDescriptionEquals("Library")
    }

    @Test
    fun `what they have gone to straight away is seen, and never carried`() = runComposeUiTest {
        news = mapOf("w9" to false)
        open = false
        show()
        runOnUiThread { visit.goTo(BuddyWork("w9", "text", "Work 9", "library"), "f"); open = true }
        until("it is told") { told.isNotEmpty() }
        assertEquals(listOf("w9/seen"), told)
        runOnUiThread { visit.leave() }
        settle()
        pass(2_000)
        assertTrue(there("silo") && !there("held") && !flagIsUp())
    }

    @Test
    fun `a flag stays up while the server cannot be told, and it is told once it can`() = runComposeUiTest {
        news = mapOf("w9" to false)
        show()
        until("what it holds") { there("held") }
        down = true
        watch(14_000, "the flag") { flagIsUp() }
        asked.clear()
        pass(500)
        assertTrue(flagIsUp())
        down = false
        keeper.look()
        until("the server knows") { news == mapOf("w9" to true) }
        assertTrue(flagIsUp() && !there("held"))
    }

    // ------------------------------------------------------------ in the air

    /** One dot in a picture of 100 by 100 columns, that falls ten rows and goes along five in a second. */
    private val dot = GardenAir(wide = 100, tall = 100, palette = mapOf("d" to "#ffff00"), rows = List(100) { y -> if (y == 4) "...d" + ".".repeat(96) else ".".repeat(100) }, by = listOf(5.0, 10.0))
    private val yellow = Color(0xFFFFFF00)
    private fun ComposeUiTest.dots(colour: Color = yellow): List<Pair<Int, Int>> {
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        return (0 until TALL / PX).flatMap { y -> (0 until WIDE / PX).map { x -> x to y } }.filter { (x, y) -> all[x * PX + 1, y * PX + 1] == colour }
    }

    @Test
    fun `what is in the air falls over all of it, and goes along with the land`() = runComposeUiTest {
        air = listOf(dot)
        show()
        until("the air") { there("air") }
        val before = dots()
        assertTrue(before.size in 1..4, "one to every hundred columns and rows: $before")
        pass(1_000)
        val after = dots()
        val moved = before.map { (x, y) -> x + 5 to y + 10 }
        assertTrue(after.any { (x, y) -> moved.any { abs(it.first - x) <= 1 && abs(it.second - y) <= 1 } }, "$before to $after")
        // It is as far away as the land: where somebody goes, it stays where that is.
        playing.value = false
        pass(100)
        val here = dots()
        pass(1_000)
        assertEquals(here, dots(), "nobody sees it, and it waits")
        val was = from()
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(center); scroll(1f) }
        settle()
        val gone = (from() - was).toInt()
        assertTrue(gone > 5)
        val there = dots()
        assertTrue(there.isNotEmpty() && there.all { (x, y) -> here.any { abs((it.first - gone).mod(100) - x.mod(100)) <= 1 && it.second == y } }, "$here and $gone further $there")
    }

    @Test
    fun `lightning strikes the hills, between the houses, and is over`() = runComposeUiTest {
        air = listOf(GardenAir(wide = 10, tall = 30, palette = mapOf("d" to "#ffff00"), rows = List(30) { "dddddddddd" }, by = listOf(0.0, 0.0), every = 2_000))
        show()
        until("the air") { there("air") }
        var strokes = 0
        var lit = false
        repeat(600) {
            mainClock.advanceTimeByFrame()
            if (it % 4 == 0) {
                val now = dots()
                if (now.isNotEmpty() && !lit) {
                    strokes++
                    val foot = middle("silo").y / PX + 15 + 10 - 6
                    assertEquals(10 to 30, now.distinctBy { p -> p.first }.size to now.distinctBy { p -> p.second }.size, "one stroke, whole")
                    assertTrue(abs(now.maxOf { p -> p.second } - foot) <= 1, "its foot on the hills: ${now.maxOf { p -> p.second }}, $foot")
                    val from = from().toInt()
                    assertTrue(listOf(20..51, 70..101, 140..163, 200..239).none { place -> now.any { p -> p.first + from in place } }, "in front of nothing that stands there")
                }
                lit = now.isNotEmpty()
            }
        }
        assertTrue(strokes in 3..12, "$strokes in ten seconds")
    }

    @Test
    fun `where nothing moves there is nothing in the air, and the card says why there is a storm`() = runComposeUiTest {
        air = listOf(dot)
        weather = "storm"
        show(moves = false)
        assertFalse(there("air"))
        assertEquals(emptyList(), dots())
        tap("silo")
        onNodeWithTag("buddy.page.weather").assertTextEquals("There is a storm: the server can't keep up.")
    }

    // ------------------------------------------------------------ close

    @Test
    fun `a postcard is close with its picture and its tale`() = runComposeUiTest {
        show()
        runOnUiThread { visit.goTo(BuddyWork("k1", "postcard", "The pond", "travel-museum"), "f") }
        until("its tale") { there("card.text") }
        node("card.text").assertTextEquals("One pebble did not roll away.")
        val card = node("card.postcard").fetchSemanticsNode()
        assertEquals(30f / 18, card.size.width.toFloat() / card.size.height, 0.2f)
        assertEquals(held, colour(middle("card.postcard")))
        assertEquals(Color(0xFFFFFAF0), colour(card.positionInRoot + Offset(-4f, 8f)), "with the white edge such a card has")
    }
}
