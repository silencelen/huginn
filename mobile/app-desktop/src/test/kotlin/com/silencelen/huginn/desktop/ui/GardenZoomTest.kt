package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenClose
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow

/** Closer to the garden, and further away: by the wheel and Ctrl, by two fingers, and by keys. */
@OptIn(ExperimentalTestApi::class)
class GardenZoomTest : GardenRig() {
    private val kept = MutableStateFlow<Float?>(null)
    private val keeps = mutableListOf<Float?>()
    private fun close(at: Float?) = GardenClose(kept.also { it.value = at }) { keeps += it; kept.value = it }
    private fun ComposeUiTest.opensAt(at: Float?) { visit = visits(close = close(at)); show() }

    private fun ComposeUiTest.wheel(turns: Float, at: Offset, frames: () -> Unit = {}) {
        onNodeWithTag(GARDEN_TAG).performKeyInput { keyDown(Key.CtrlLeft) }
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(at); scroll(turns) }
        repeat(50) { mainClock.advanceTimeByFrame(); frames() }
        onNodeWithTag(GARDEN_TAG).performKeyInput { keyUp(Key.CtrlLeft) }
        settle()
    }
    private fun ComposeUiTest.ctrl(key: Key) { onNodeWithTag(GARDEN_TAG).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }; settle() }
    private fun ComposeUiTest.columnAt(x: Float): Float = 140 + (x - left("silo")) / pixel()
    private fun ComposeUiTest.isWhole() = pixel().let { assertEquals(it.roundToInt().toFloat(), it, "whole pixels") }

    @Test
    fun `with ctrl the wheel goes closer to what is under the cursor, softly, and rests at whole pixels`() = runComposeUiTest {
        opensAt(3f)
        val at = Offset(300f, 300f)
        val on = columnAt(at.x)
        val seen = mutableListOf<Float>()
        wheel(-2f, at) { seen += pixel() }
        assertTrue(pixel() > 3f, "${pixel()}")
        isWhole()
        assertEquals(on, columnAt(at.x), 0.6f)
        assertTrue(seen.distinct().size > 6, "not in one step: $seen")
        val near = pixel()
        wheel(2f, at)
        assertTrue(pixel() < near)
        isWhole()
    }

    @Test
    fun `the buddy does not move away under a hand on it`() = runComposeUiTest {
        opensAt(4f)
        for (turns in listOf(-1f, -1f, 2f)) {
            val at = middle("it")
            wheel(turns, at)
            assertTrue((middle("it") - at).getDistance() <= pixel(), "$at, ${middle("it")}")
        }
    }

    @Test
    fun `the name of what is taller than what they see is read whole`() = runComposeUiTest {
        size = DpSize(WIDE.dp, 300.dp)
        opensAt(6f)
        val page = onNodeWithTag(GARDEN_TAG).fetchSemanticsNode().boundsInRoot
        val silo = node("silo").fetchSemanticsNode()
        assertTrue(silo.positionInRoot.y < page.top, "it goes out of what they see: ${silo.positionInRoot}, $page")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(silo.boundsInRoot.center - page.topLeft) }
        pass(300)
        val sign = node("sign.${silo.config[SemanticsProperties.ContentDescription].single()}").fetchSemanticsNode()
        assertTrue(sign.positionInRoot.y >= page.top && sign.positionInRoot.y + sign.size.height <= page.bottom, "${sign.positionInRoot}, ${sign.size}, $page")
    }

    @Test
    fun `and it is not behind what is in the corner up there`() = runComposeUiTest {
        size = DpSize(WIDE.dp, 300.dp)
        opensAt(6f)
        val name = "sign.${node("silo").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()}"
        var cornered = 0
        // From the one side of what they see to the other.
        repeat(12) { pull(-30) }
        settle()
        repeat(24) {
            pull(20)
            settle()
            val silo = node("silo").fetchSemanticsNode().boundsInRoot
            if (silo.width < 8) return@repeat
            onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(silo.center) }
            pass(400)
            // Something else may lie before the middle of it.
            if (!there(name)) return@repeat
            val sign = node(name).fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }
            for (ball in listOf("camera", "map.open")) {
                val there = node(ball).fetchSemanticsNode().boundsInRoot
                assertFalse(there.overlaps(sign), "$ball $there, $sign")
                if (there.left < sign.right) cornered++
            }
            onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(2f, 298f)) }
            pass(200)
        }
        assertTrue(cornered > 0, "it never was near them")
    }

    @Test
    fun `in a room, where the camera is alone up there, a name is over its work wherever it is free`() = runComposeUiTest {
        hang = 50
        size = DpSize(WIDE.dp, TALL.dp)
        show()
        intoLibrary()
        var beside = 0
        repeat(12) {
            for (id in (0 until works).map { "work.w$it" }.filter { there(it) }) {
                val work = node(id).fetchSemanticsNode().boundsInRoot
                if (work.width < 40) continue
                onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(work.center) }
                pass(400)
                val name = "sign.${node(id).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()}"
                // Something else may lie before the middle of it.
                if (!there(name)) continue
                val sign = node(name).fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }
                val camera = node("camera").fetchSemanticsNode().boundsInRoot
                assertFalse(camera.overlaps(sign), "$camera, $sign")
                if (sign.right > camera.left - 4) continue
                assertTrue(sign.bottom <= work.top, "$sign, $work")
                if (sign.right > camera.left - 60) beside++
            }
            onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(2f, TALL - 2f)) }
            pull(-12)
            settle()
        }
        assertTrue(beside > 0, "it never was beside it")
    }

    @Test
    fun `without ctrl the wheel goes along, and one finger too, as close as it was`() = runComposeUiTest {
        opensAt(3f)
        val was = left("silo")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(100f, 200f)); scroll(1f) }
        settle()
        assertTrue(left("silo") < was)
        val by = left("silo")
        pull(20)
        settle()
        assertTrue(left("silo") < by - 20)
        assertEquals(3f, pixel())
        assertTrue(keeps.isEmpty())
    }

    @Test
    fun `two fingers go closer and further away, and what is between them stays there`() = runComposeUiTest {
        opensAt(3f)
        val on = columnAt(200f)
        val seen = mutableListOf<Float>()
        val page = onNodeWithTag(GARDEN_TAG)
        page.performTouchInput { down(0, Offset(160f, 200f)); down(1, Offset(240f, 200f)) }
        repeat(15) { page.performTouchInput { updatePointerBy(0, Offset(-2f, 0f)); updatePointerBy(1, Offset(2f, 0f)); move() }; mainClock.advanceTimeByFrame(); seen += pixel() }
        // It goes along with them, at any scale.
        assertTrue(seen.any { abs(it - it.roundToInt()) > 0.1f }, "$seen")
        assertEquals(3f * 140 / 80, pixel(), 0.3f)
        assertEquals(on, columnAt(200f), 1f)
        page.performTouchInput { up(0) }
        // The one that is left goes nowhere with it.
        val left = left("silo")
        page.performTouchInput { updatePointerBy(1, Offset(60f, 0f)); move(); up(1) }
        settle()
        isWhole()
        assertEquals(on, columnAt(200f), 1f)
        assertTrue(abs(left - left("silo")) < 40)
        assertEquals(listOf<Float?>(pixel()), keeps)
        assertNull(visit.card, "nobody has pressed anything")
    }

    @Test
    fun `ctrl with plus and minus goes a step, and with 0 it is as usual again`() = runComposeUiTest {
        opensAt(null)
        val usual = pixel()
        ctrl(Key.Equals)
        val near = pixel()
        assertTrue(near > usual)
        isWhole()
        assertEquals(near, keeps.last())
        ctrl(Key.Minus)
        assertEquals(usual, pixel())
        repeat(3) { ctrl(Key.Equals) }
        ctrl(Key.Zero)
        assertEquals(usual, pixel())
        assertNull(keeps.last())
    }

    /** One press after the other, each before the one before it is at its end. */
    private fun ComposeUiTest.quickly(key: Key, times: Int, frames: Int) = repeat(times) { onNodeWithTag(GARDEN_TAG).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(key) } }; frames(frames) }
    private fun ComposeUiTest.frames(many: Int, look: () -> Unit = {}) = repeat(many) { mainClock.advanceTimeByFrame(); look() }
    /** The wheel at this place while Ctrl is held, and no longer than that. */
    private fun ComposeUiTest.turns(by: Float, at: Offset) {
        onNodeWithTag(GARDEN_TAG).performKeyInput { keyDown(Key.CtrlLeft) }
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(at); scroll(by) }
        onNodeWithTag(GARDEN_TAG).performKeyInput { keyUp(Key.CtrlLeft) }
    }

    @Test
    fun `whoever presses quickly comes to where they come who take their time`() {
        for ((from, key) in listOf(3f to Key.Equals, 9f to Key.Minus)) {
            var slowly = emptyList<Float>()
            fun ComposeUiTest.sees() = listOf(pixel(), middle("it").x, middle("it").y, middle("silo").x, middle("silo").y)
            runComposeUiTest { opensAt(from); repeat(3) { ctrl(key) }; slowly = sees() }
            for (frames in listOf(3, 7, 15)) runComposeUiTest {
                opensAt(from)
                quickly(key, 3, frames)
                settle()
                for ((n, now) in sees().withIndex()) assertEquals(slowly[n], now, if (n == 0) 0f else slowly[0], "from $from, $frames frames between: $slowly, ${sees()}")
                assertTrue(inView("it") && middle("it").y in 0f..TALL.toFloat(), "${middle("it")}")
            }
        }
    }

    @Test
    fun `the wheel and the keys go on from each other`() = runComposeUiTest {
        opensAt(3f)
        val on = middle("it")
        // The wheel first, and a key before that has come to rest.
        turns(-1f, on)
        frames(6)
        quickly(Key.Equals, 1, 6)
        settle()
        isWhole()
        val near = pixel()
        assertTrue(near >= 4f, "$near")
        assertTrue(abs(middle("it").x - on.x) <= near && middle("it").y in TALL / 2f..TALL.toFloat(), "$on, ${middle("it")}")
        // And a key first: what the wheel is at stays under it, and is closer than by the key alone.
        ctrl(Key.Zero)
        runOnUiThread { kept.value = 3f }
        settle()
        assertEquals(3f, pixel())
        quickly(Key.Equals, 1, 6)
        val at = middle("it")
        turns(-2f, at)
        settle()
        settle()
        isWhole()
        assertTrue(pixel() > 4f, "${pixel()}")
        assertTrue((middle("it") - at).getDistance() <= pixel(), "$at, ${middle("it")}")
    }

    @Test
    fun `as the fingers let go it comes to rest softly`() = runComposeUiTest {
        opensAt(3f)
        val page = onNodeWithTag(GARDEN_TAG)
        page.performTouchInput { down(0, Offset(160f, 200f)); down(1, Offset(240f, 200f)) }
        repeat(5) { page.performTouchInput { updatePointerBy(0, Offset(-1.5f, 0f)); updatePointerBy(1, Offset(1.5f, 0f)); move() }; mainClock.advanceTimeByFrame() }
        val seen = mutableListOf(pixel())
        assertTrue(seen[0] in 3.4f..3.7f, "between two of them: $seen")
        page.performTouchInput { up(0); up(1) }
        frames(40) { seen += pixel() }
        assertEquals(4f, pixel())
        for ((one, next) in seen.zipWithNext()) assertTrue(abs(next - one) < 0.12f, "$seen")
    }

    @Test
    fun `where nothing is to move small turns of the wheel come to as much as they do elsewhere`() {
        val closest = listOf(true, false).map { moves ->
            var at = 0f
            runComposeUiTest {
                visit = visits(close = close(3f))
                show(moves)
                val on = middle("it")
                // As a touchpad sends them, each of them less than what is meant as going somewhere.
                repeat(14) { turns(-0.15f, on); frames(2); if (!moves) isWhole() }
                settle()
                isWhole()
                assertTrue((middle("it") - on).getDistance() <= pixel(), "$on, ${middle("it")}")
                at = pixel()
                assertEquals(at, keeps.last())
                // A little of it and then nothing is nowhere.
                turns(-0.1f, on)
                settle()
                assertEquals(at, pixel())
            }
            at
        }
        assertTrue(closest[0] > 3f, "$closest")
        assertEquals(closest[0], closest[1])
    }

    @Test
    fun `whoever pulls the garden before it is at rest keeps what they see`() {
        for (wheel in listOf(false, true)) runComposeUiTest {
            opensAt(3f)
            if (wheel) turns(-3f, Offset(200f, 300f)) else quickly(Key.Equals, 2, 1)
            frames(9)
            assertTrue(pixel() > 3f, "on its way: ${pixel()}")
            pull(20)
            settle()
            isWhole()
            val near = pixel()
            assertTrue(near > 3f, "$near")
            assertEquals<Float?>(near, keeps.lastOrNull(), "by the wheel: $wheel")
            if (wheel) return@runComposeUiTest
            // And as far up as it is for whoever opens it that close.
            val ground = middle("silo").y
            ctrl(Key.Zero)
            runOnUiThread { kept.value = near }
            settle()
            assertEquals(near, pixel())
            assertEquals(middle("silo").y, ground, 1f)
        }
    }

    @Test
    fun `it ends where all of the land is in the window, and that close where somebody still sees where they are`() = runComposeUiTest {
        far = true
        opensAt(3f)
        repeat(12) { ctrl(Key.Minus) }
        val least = pixel()
        // 900 columns of it in 360 pixels.
        assertEquals(0.4f, least, 0.05f)
        assertTrue(left("hut") + 40 * least <= 361f && left("silo") > 0)
        assertEquals(0f, keeps.last(), "all of it, in any window")
        assertEquals("Garden", visit.title)
        repeat(20) { ctrl(Key.Equals) }
        assertTrue(size.width.value / pixel() in 40f..80f, "${pixel()}")
    }

    @Test
    fun `from all of the land a flight ends as close as usual`() = runComposeUiTest {
        far = true
        opensAt(null)
        val usual = pixel()
        repeat(12) { ctrl(Key.Minus) }
        assertTrue(pixel() < 1)
        tap("map.open")
        tap("map.sea")
        pass(2_500)
        assertEquals(usual, pixel())
        assertTrue(inView("hut"))
        assertNull(keeps.last())
        // From any other closeness it is that one.
        repeat(2) { ctrl(Key.Equals) }
        val near = pixel()
        tap("map.open")
        tap("map.home")
        pass(2_500)
        assertEquals(near, pixel())
    }

    @Test
    fun `what they have chosen is there the next time, on another glass too`() {
        runComposeUiTest { opensAt(null); repeat(2) { ctrl(Key.Equals) } }
        val chosen = keeps.last()
        runComposeUiTest { visit = visits(close = GardenClose(kept) {}); show(); assertEquals(chosen, pixel()) }
    }

    @Test
    fun `a window that grows a little is as close as it was`() = runComposeUiTest {
        opensAt(null)
        var last = pixel()
        var steps = 0
        for (tall in 480..720 step 8) {
            size = DpSize(WIDE.dp + (tall - 480).dp, tall.dp)
            settle()
            isWhole()
            if (pixel() != last) steps++
            assertTrue(abs(pixel() - last) <= 1.01f, "one step at a time: $last, ${pixel()}")
            last = pixel()
        }
        assertTrue(steps in 1..2, "$steps")
        // And back by a few pixels again it stays.
        size = DpSize(size.width - 12.dp, size.height - 12.dp)
        settle()
        assertEquals(last, pixel())
    }

    @Test
    fun `ctrl and the wheel beside the garden are for whatever is there`() = runComposeUiTest {
        var heard = 0
        under = { Box(Modifier.size(500.dp, 480.dp).testTag("app").pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().let { if (it.type == PointerEventType.Scroll && it.changes.none { c -> c.isConsumed }) heard++ } } }) }
        opensAt(3f)
        onNodeWithTag(GARDEN_TAG).performKeyInput { keyDown(Key.CtrlLeft) }
        onNodeWithTag("app").performMouseInput { moveTo(Offset(430f, 200f)); scroll(-3f) }
        settle()
        assertEquals(1, heard)
        assertEquals(3f, pixel())
    }

    @Test
    fun `the bubbles round it are round it at any closeness`() {
        for (at in listOf(0f, 2f, 5f, 8f)) runComposeUiTest {
            opensAt(at)
            bubbles()
            val it = middle("it")
            val all = round()
            assertTrue(all.size > 3)
            for (one in all) bubble(one).fetchSemanticsNode().boundsInRoot.let { box ->
                assertTrue(box.left >= 0 && box.top >= 0 && box.right <= WIDE && box.bottom <= TALL, "at $at $one is at $box")
                assertFalse(box.deflate(12f).contains(it), "at $at $one is on it: $box, $it")
            }
        }
    }

    @Test
    fun `up and down look up into the tree and down again`() = runComposeUiTest {
        opensAt(6f)
        val usual = middle("silo").y
        press(Key.DirectionUp)
        assertTrue(middle("silo").y > usual, "they look up: all goes down")
        repeat(6) { press(Key.DirectionUp) }
        assertTrue(middle("elder2").y > 0)
        repeat(8) { press(Key.DirectionDown) }
        assertEquals(usual, middle("silo").y, 1f)
        // A finger does that as well, and a flight comes down again.
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(300f, 100f)); repeat(10) { moveBy(Offset(0f, 20f)) }; advanceEventTime(120); up() }
        settle()
        assertTrue(middle("silo").y > usual + 60, "${middle("silo").y}, $usual")
        tap("map.open")
        tap("map.houses")
        pass(2_000)
        assertEquals(usual, middle("silo").y, 1f)
    }

    @Test
    fun `whoever comes to a nest with the keyboard sees it, and the ground again after that`() = runComposeUiTest {
        opensAt(6f)
        val usual = middle("silo").y
        node("elder2").requestFocus()
        settle()
        assertTrue(whole("elder2"), "${node("elder2").fetchSemanticsNode().boundsInRoot}")
        node("silo").requestFocus()
        settle()
        assertEquals(usual, middle("silo").y, 1f)
        // The same for whoever is told of one, from wherever they are.
        runOnUiThread { visit.show(GardenCard.Elder(1)) }
        pass(2_500)
        assertTrue(whole("elder1"))
        runOnUiThread { visit.close() }
        settle()
        assertEquals(usual, middle("silo").y, 1f)
    }

    @Test
    fun `nothing moves by itself where nothing is to move`() = runComposeUiTest {
        visit = visits(close = close(3f))
        show(moves = false)
        onNodeWithTag(GARDEN_TAG).performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Equals) } }
        mainClock.advanceTimeByFrame(); mainClock.advanceTimeByFrame()
        val at = pixel()
        assertTrue(at > 3f)
        isWhole()
        settle()
        assertEquals(at, pixel())
    }
}
