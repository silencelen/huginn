package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Whoever goes into a house comes closer to its door, that opens, and they are in there. */
@OptIn(ExperimentalTestApi::class)
class GardenDoorsTest : GardenRig() {
    private val house = Color(0xFFC06030)
    private val glare = Color(0xFFFFE6A0)

    /** How much of the garden is of this [colour], in the picture's own pixels as they are at first, and from its upper end so far [down]. */
    private fun ComposeUiTest.many(colour: Color, down: Float = 1f): Int {
        val image = onNodeWithTag(GARDEN_TAG).captureToImage()
        val all = image.toPixelMap()
        return (0 until (all.height * down).toInt() step PX).sumOf { y -> (0 until all.width step PX).count { x -> all[x, y] == colour } }
    }

    /** What is to be seen of the house over the ears of the buddy, which goes about before it. */
    private fun ComposeUiTest.walls() = many(house, 0.58f)

    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("BUDDY_SHOTS") ?: return
        ImageIO.write(onNodeWithTag(GARDEN_TAG).captureToImage().toAwtImage(), "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })
    }

    private fun ComposeUiTest.knock() { leaf = listOf(215, 125, 10, 15, 5); show(); press(Key.MoveEnd); node("library").performClick(); mainClock.advanceTimeByFrame() }
    private fun ComposeUiTest.outside() = there("silo")
    private fun ComposeUiTest.inside() = there("room")

    @Test
    fun `they come closer and closer and the door opens and then they are inside`() = runComposeUiTest {
        leaf = listOf(215, 125, 10, 15, 5)
        show()
        press(Key.MoveEnd)
        val (before, walls) = many(house) to walls()
        assertEquals(0, many(glare))
        node("library").performClick()
        val seen = (1..7).map { pass(100); many(house) }
        assertTrue(seen.zipWithNext().all { (a, b) -> b >= a } && seen.last() > 2 * before, "$before, then $seen")
        assertEquals(0, many(glare), "the door is still shut")
        assertFalse(inside())
        shot("door-1-nearer")
        pass(400)
        assertTrue(many(glare) > 0, "it opens")
        assertFalse(inside(), "and they are not in there before that")
        shot("door-2-opens")
        pass(200)
        shot("door-3-light")
        until("the room") { inside() }
        pass(900)
        assertFalse(outside() || there("way"))
        assertEquals(0, many(glare))
        shot("door-4-inside")
        // What is outside is as it was before.
        runOnUiThread { visit.leave() }
        settle()
        assertEquals(walls, walls())
    }

    @Test
    fun `whoever presses once more is in there at once`() = runComposeUiTest {
        for (hurries in listOf<ComposeUiTest.() -> Unit>({ onNodeWithTag(GARDEN_TAG).performTouchInput { click(centerRight) } }, { onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Spacebar) } })) {
            if (!there("silo")) { knock() } else { node("library").performClick(); mainClock.advanceTimeByFrame() }
            pass(200)
            assertTrue(there("way"))
            hurries()
            pass(300)
            assertTrue(inside())
            pass(900)
            runOnUiThread { visit.leave() }
            settle()
            assertTrue(outside() && !inside())
        }
    }

    @Test
    fun `whoever turns round is outside again`() = runComposeUiTest {
        leaf = listOf(215, 125, 10, 15, 5)
        show()
        press(Key.MoveEnd)
        val (before, walls) = many(house) to walls()
        shot("door-6-before")
        node("library").performClick()
        pass(900)
        assertTrue(many(house) > 2 * before)
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Escape) }
        if (there("way")) runOnUiThread { visit.back() }
        pass(DOOR)
        shot("door-7-after")
        assertEquals(walls to 0, walls() to many(glare))
        assertTrue(outside() && !there("way"))
        pass(2_000)
        assertFalse(inside(), "and nobody takes them in there after that")
        tap("library")
        assertTrue(inside())
    }

    @Test
    fun `a house that they do not see opens as a page does`() = runComposeUiTest {
        show()
        press(Key.MoveHome)
        runOnUiThread { visit.goInto("library") }
        mainClock.advanceTimeByFrame()
        assertFalse(there("way"))
        until("the room") { inside() }
        pass(DOOR)
        assertFalse(outside())
    }

    @Test
    fun `where nothing moves nobody comes closer to anything`() = runComposeUiTest {
        leaf = listOf(215, 125, 10, 15, 5)
        show(moves = false)
        press(Key.MoveEnd)
        val before = walls()
        node("library").performClick()
        var last = before
        until("the room") { if (!inside()) last = walls(); inside() }
        assertEquals(before, last)
        pass(100)
        assertFalse(outside())
    }

    @Test
    fun `a door at the edge of what they see comes to the middle`() = runComposeUiTest {
        show()
        // Of the library there is only the left half to be seen.
        assertTrue(middle("library").x > WIDE - 60 && left("library") < WIDE)
        node("library").performTouchInput { click(centerLeft + Offset(3f, 0f)) }
        mainClock.advanceTimeByFrame()
        assertTrue(there("way"))
        settle()
        assertTrue(inside())
        runOnUiThread { visit.leave() }
        settle()
        assertTrue(abs(middle("library").x - WIDE / 2) < 40, "${middle("library").x}")
    }

    @Test
    fun `a door is not opened before the room is there and whoever has stood before it for a while goes back and waits outside`() = runComposeUiTest {
        leaf = listOf(215, 125, 10, 15, 5)
        show()
        press(Key.MoveEnd)
        val (before, walls) = many(house) to walls()
        down = true
        node("library").performClick()
        val seen = (1..20).map { pass(100); many(house) to many(glare) }
        shot("door-5-stands")
        assertTrue(seen.last().first > 2 * before && there("way"), "they stand before it: $seen")
        assertEquals(0, seen.maxOf { it.second }, "and it is shut")
        assertFalse(inside())
        pass(700)
        assertEquals(walls to 0, walls() to many(glare))
        assertTrue(outside() && !there("way"), "nothing keeps them from something else")
        until("it is told that nobody answers") { there("late") }
        assertEquals("library", visit.house)
        down = false
        learns("the room") { inside() }
        pass(900)
        assertFalse(outside() || there("way"))
    }

    @Test
    fun `a room that comes as they stand before its door has that opened`() = runComposeUiTest {
        leaf = listOf(215, 125, 10, 15, 5)
        doors = false
        show()
        press(Key.MoveEnd)
        node("library").performClick()
        pass(1_700)
        assertTrue(there("way") && !inside() && many(glare) == 0)
        doors = true
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.parts.isEmpty()) { check(System.nanoTime() < end) { "no room" }; Thread.sleep(5) }
        val lit = (1..7).map { pass(50); many(glare) }
        assertTrue(lit.max() > 0, "$lit")
        pass(700)
        assertFalse(outside() || there("way"))
    }

    @Test
    fun `whoever has gone along for a door is back where they were when they turn round`() = runComposeUiTest {
        show()
        val at = left("silo")
        node("library").performTouchInput { click(centerLeft + Offset(3f, 0f)) }
        pass(900)
        assertTrue(!there("silo") || abs(left("silo") - at) > 20, "they are on their way")
        runOnUiThread { visit.back() }
        pass(1_200)
        assertTrue(abs(left("silo") - at) <= PX, "${left("silo")}, $at")
    }

    /** They have turned to something else while they were on the way in: nobody takes them in there any more. */
    private fun ComposeUiTest.staysOutside(what: String) {
        pass(3_000)
        assertTrue(outside() && !inside() && !there("way") && !there("late"), what)
        assertNull(visit.house, what)
    }

    @Test
    fun `whoever looks at the picture they have just taken stays outside`() = runComposeUiTest {
        leaf = listOf(215, 125, 10, 15, 5)
        show()
        press(Key.MoveEnd)
        val walls = walls()
        node("camera").performClick()
        until("the picture") { there("print") }
        node("library").performClick()
        pass(300)
        assertTrue(there("way"))
        node("print").performClick()
        staysOutside("it is large before them")
        assertEquals(GardenCard.Print, visit.card)
        runOnUiThread { visit.back() }
        staysOutside("and put away")
        assertEquals(walls, walls())
        assertFalse(visit.goesBack)
    }

    @Test
    fun `whoever turns to somebody on the way in stays outside also once that one has gone`() = runComposeUiTest {
        night = true
        huginn = comesBy.copy(now = false)
        atHome = tells
        show()
        press(Key.MoveEnd)
        node("library").performSemanticsAction(SemanticsActions.OnClick)
        pass(300)
        node("huginn").performSemanticsAction(SemanticsActions.OnClick)
        staysOutside("they read what it said")
        assertEquals(GardenCard.Huginn, visit.card)
        huginn = null
        atHome = null
        learns("it has flown on") { keeper.state.value.garden!!.huginn == null }
        staysOutside("it has gone")
        assertTrue(visit.card == null && !visit.goesBack)
        tap("library")
        assertTrue(inside())
    }

    @Test
    fun `a slow way in is not a server that does not answer`() = runComposeUiTest {
        show()
        press(Key.MoveEnd)
        node("library").performClick()
        var ms = 0
        while (!inside()) {
            mainClock.advanceTimeBy(250, ignoreFrameDuration = true)
            ms += 250
            assertFalse(there("late"), "after $ms ms")
            check(ms < 20_000)
        }
        assertTrue(ms > 2_000, "$ms")
    }

    /** They were in [room], and come again: there it is at something else by now, and that is known a moment later. */
    private fun ComposeUiTest.comeAgain(room: String, then: () -> Unit) {
        assertTrue(inside() && visit.house == room)
        open = false
        settle()
        then()
        val reads = keeper.state.value.reads
        // The page is there before the server has said anything.
        down = true
        open = true
        until("the page") { inside() }
        assertEquals(reads, keeper.state.value.reads)
        down = false
        learns("how it is by now") { keeper.state.value.reads > reads }
        pass(2_500)
        assertTrue(inside() && !outside() && !there("late"))
        assertEquals(room, visit.house)
    }

    @Test
    fun `whoever finds it at something else at the same window is in there with it`() = runComposeUiTest {
        fun at(does: String) = GardenBusy(does, at = listOf(220, 154), inside = GardenInside("library", listOf(PART + 70, 154)))
        atHome = at("watches")
        show()
        comeAgain("library") { atHome = at("looks") }
    }

    @Test
    fun `whoever finds it in the hut they were in is in there with it`() = runComposeUiTest {
        far = true
        trip = fires
        show()
        runOnUiThread { visit.goInto("hut") }
        until("the hut") { inside() }
        comeAgain("hut") { trip = sleeps.copy(does = "inside") }
    }

    private companion object { const val DOOR = 400L }
}
