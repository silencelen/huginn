package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The books of the library: thin on their shelf, and large for whoever points at one. */
@OptIn(ExperimentalTestApi::class)
class GardenBooksTest : GardenRig() {
    private val magenta = Color(0xFFB04088)

    /** The box round all of the garden that has the colour of a cover: left, top, right and bottom. Null: there is none. */
    private fun ComposeUiTest.cover(): List<Int>? {
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        val of = (0 until all.height).flatMap { y -> (0 until all.width).filter { all[it, y] == magenta }.map { it to y } }
        return if (of.isEmpty()) null else listOf(of.minOf { it.first }, of.minOf { it.second }, of.maxOf { it.first } + 1, of.maxOf { it.second } + 1)
    }
    private fun ComposeUiTest.shot(name: String) {
        val dir = System.getenv("BUDDY_SHOTS") ?: return
        ImageIO.write(onNodeWithTag(GARDEN_TAG).captureToImage().toAwtImage(), "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })
    }
    private fun ComposeUiTest.toThem(moves: Boolean = true) { bindings = "#b04088"; show(moves); intoLibrary(); pass(300) }
    private fun ComposeUiTest.point(at: Offset) = onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(at) }
    private fun ComposeUiTest.away() = point(Offset(4f, 4f))
    private val nine = "title.Work 9"
    private fun ComposeUiTest.out(id: String) = there("book.$id")
    /** Which one they read. */
    private fun read() = (visit.card as? GardenCard.Work)?.id

    @Test
    fun `the one they point at comes out large with its title and goes back`() = runComposeUiTest {
        toThem()
        assertEquals(null, cover())
        point(middle("work.w9"))
        pass(200)
        val coming = cover()!!
        assertFalse(there(nine), "it is not out yet")
        pass(500)
        val (left, top, right, bottom) = cover()!!
        assertEquals(34 * PX to 44 * PX, right - left to bottom - top)
        assertTrue(coming[2] - coming[0] < right - left && coming[3] - coming[1] < bottom - top)
        assertTrue(left >= 0 && right <= WIDE && top > 0 && bottom <= TALL)
        assertTrue(there(nine) && there("form.a story") && there("gap.w9"))
        shot("book-1-out")
        away()
        pass(500)
        assertFalse(there(nine) || out("w9") || there("gap.w9"))
        assertEquals(null, cover())
    }

    @Test
    fun `a cursor that only comes by takes none out`() = runComposeUiTest {
        toThem()
        for (id in listOf("w9", "w8", "w9")) { point(middle("work.$id")); pass(40); assertFalse(out("w8") || out("w9")) }
        away()
        pass(400)
        assertEquals(null, cover())
    }

    @Test
    fun `a click reads it and it is back on its shelf after that`() = runComposeUiTest {
        toThem()
        point(middle("work.w9"))
        pass(600)
        onNodeWithTag(GARDEN_TAG).performMouseInput { click(middle("work.w9")) }
        settle()
        assertTrue(there("card"))
        assertFalse(out("w9") || there(nine))
    }

    @Test
    fun `whoever goes from the shelf to the book itself has it still and can press it there`() = runComposeUiTest {
        toThem()
        point(middle("work.w9"))
        pass(600)
        val (left, top, right, bottom) = cover()!!
        val under = Offset((left + right) / 2f, bottom - 12f)
        assertTrue(under.y > middle("work.w9").y + 40)
        point(under)
        for (n in 0 until 20) { pass(50); assertEquals(listOf(left, top, right, bottom), cover(), "after ${n * 50} ms") }
        onNodeWithTag(GARDEN_TAG).performMouseInput { click(under) }
        settle()
        assertTrue(there("card"))
    }

    @Test
    fun `a click in the moment they come to it reads it and leaves none out`() = runComposeUiTest {
        toThem()
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(middle("work.w9")); press(); release() }
        settle()
        assertEquals("w9", read())
        away()
        runOnUiThread { visit.back() }
        settle()
        assertTrue(visit.card == null && !out("w9"))
    }

    @Test
    fun `the book has the cursor wherever its cover is and what looks out over it is the next one`() = runComposeUiTest {
        apart = 12
        toThem()
        point(middle("work.w8"))
        pass(600)
        val (left, top, right, bottom) = cover()!!
        // The next one is behind the cover, but for its upper end.
        val behind = middle("work.w9") + Offset(0f, 6f)
        assertTrue(behind.x > left && behind.x < right && behind.y > top && behind.y < bottom)
        point(behind)
        for (n in 0 until 20) { pass(50); assertTrue(out("w8") && there("title.Work 8") && !out("w9"), "after ${n * 50} ms") }
        onNodeWithTag(GARDEN_TAG).performMouseInput { click(behind) }
        settle()
        assertEquals("w8", read())
        runOnUiThread { visit.back() }
        away()
        settle()
        point(middle("work.w8"))
        pass(600)
        assertTrue(out("w8"))
        point(Offset(middle("work.w9").x, cover()!![1] - 5f))
        pass(700)
        assertTrue(out("w9") && !out("w8"))
    }

    @Test
    fun `it has the cursor over the buddy too and where its title is`() = runComposeUiTest {
        apart = 46
        hang = 85
        toThem(moves = false)
        point(middle("work.w9"))
        pass(200)
        val over = Offset(middle("it").x, cover()!![3] - 6f)
        assertTrue(cover()!!.let { (left, _, right, _) -> over.x > left && over.x < right } && node("it").fetchSemanticsNode().boundsInRoot.contains(over))
        point(over)
        pass(1_000)
        assertTrue(out("w9"))
        point(middle(nine))
        pass(1_000)
        assertTrue(out("w9"))
        onNodeWithTag(GARDEN_TAG).performMouseInput { click(over) }
        settle()
        assertEquals("w9" to 0, read() to pets)
    }

    @Test
    fun `a room that comes up under a cursor brings nothing out before that moves`() = runComposeUiTest {
        toThem()
        val at = middle("work.w9")
        runOnUiThread { visit.leave() }
        settle()
        point(at)
        pass(100)
        runOnUiThread { visit.goInto("library") }
        until("its newest work") { there("work.w9") }
        assertEquals(at, middle("work.w9"))
        pass(900)
        assertFalse(out("w9"), "it only lies there")
        point(at + Offset(1f, 0f))
        pass(600)
        assertTrue(out("w9"))
        // And so with all of the page.
        open = false
        settle()
        open = true
        until("its newest work") { there("work.w9") }
        pass(900)
        assertFalse(out("w9"))
        point(at)
        pass(600)
        assertTrue(out("w9"))
    }

    @Test
    fun `of the cursor and the keyboard it is the one that has moved last`() = runComposeUiTest {
        works = 2
        toThem()
        val at = middle("work.w1")
        point(at)
        pass(600)
        assertTrue(out("w1"))
        for (n in 0 until 12) { if (out("w0")) break; onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Tab) }; pass(500) }
        assertTrue(out("w0") && there("title.Work 0") && !there("title.Work 1") && !out("w1"))
        assertEquals(at, middle("work.w1"), "the cursor is on that still")
        point(at + Offset(1f, 0f))
        pass(600)
        assertTrue(out("w1") && there("title.Work 1") && !out("w0"))
    }

    @Test
    fun `the next one comes out for whoever goes on to that`() = runComposeUiTest {
        toThem()
        point(middle("work.w9"))
        pass(600)
        point(middle("work.w8"))
        pass(600)
        assertTrue(out("w8") && there("gap.w8") && !out("w9"))
        assertTrue(there("title.Work 8") && there("form.a poem") && !there(nine))
        assertEquals(34 * PX, cover()!!.let { it[2] - it[0] })
    }

    @Test
    fun `a finger brings it out first and reads it with the next press`() = runComposeUiTest {
        toThem()
        val at = middle("work.w9")
        fun tapAt(it: Offset) { onNodeWithTag(GARDEN_TAG).performTouchInput { click(it) }; settle() }
        tapAt(at)
        assertTrue(out("w9") && there(nine) && !there("card"))
        // Beside it there is nothing: it goes back.
        tapAt(Offset(6f, TALL - 6f))
        assertFalse(out("w9") || there("card"))
        tapAt(at)
        val (left, _, right, bottom) = cover()!!
        tapAt(Offset((left + right) / 2f, bottom - 12f))
        assertTrue(there("card"))
        runOnUiThread { visit.back() }
        settle()
        assertFalse(out("w9"), "and it is not out any more after that")
    }

    @Test
    fun `a finger that begins on the book goes along the room and one that taps its title reads it`() = runComposeUiTest {
        toThem()
        onNodeWithTag(GARDEN_TAG).performTouchInput { click(middle("work.w9")) }
        settle()
        val (left, top, right, bottom) = cover()!!
        val was = middle("work.w9").x
        onNodeWithTag(GARDEN_TAG).performTouchInput {
            down(Offset((left + right) / 2f, (top + bottom) / 2f))
            repeat(10) { moveBy(Offset(8f, 0f)) }
            advanceEventTime(120)
            up()
        }
        settle()
        assertTrue(middle("work.w9").x - was > 30, "${middle("work.w9").x} was $was")
        assertTrue(out("w9") && visit.card == null, "it goes along with the room")
        onNodeWithTag(GARDEN_TAG).performTouchInput { click(middle(nine)) }
        settle()
        assertEquals("w9", read())
    }

    @Test
    fun `a step back puts the book back that a finger has taken out and the next one leads out`() = runComposeUiTest {
        toThem()
        onNodeWithTag(GARDEN_TAG).performTouchInput { click(middle("work.w9")) }
        settle()
        assertTrue(out("w9"))
        runOnUiThread { assertTrue(visit.back()) }
        settle()
        assertTrue(!out("w9") && there("room") && visit.house == "library")
        runOnUiThread { visit.back() }
        settle()
        assertTrue(!there("room") && visit.house == null)
    }

    @Test
    fun `with the keyboard it is the one that has it and a screen reader reads it at once`() = runComposeUiTest {
        toThem()
        node("work.w9").assertContentDescriptionEquals("Work 9, a story, Wauvimi")
        node("work.w8").assertContentDescriptionEquals("Work 8, a poem, Wauvimi")
        for (n in 0 until 12) { if (out("w9") || out("w8")) break; onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Tab) }; pass(500) }
        assertTrue(out("w9") || out("w8"))
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Enter) }
        settle()
        assertTrue(there("card"))
        runOnUiThread { visit.back() }
        settle()
        node("work.w8").performSemanticsAction(SemanticsActions.OnClick)
        settle()
        assertTrue(there("card"))
    }

    @Test
    fun `where nothing moves it is out at once`() = runComposeUiTest {
        toThem(moves = false)
        point(middle("work.w9"))
        pass(120)
        assertEquals(34 * PX, cover()!!.let { it[2] - it[0] })
        assertTrue(there(nine))
        away()
        pass(120)
        assertEquals(null, cover())
    }

    /** What the light round a new one looks like just now. */
    private fun ComposeUiTest.round(id: String): List<Color> = node("work.$id").fetchSemanticsNode().positionInRoot.let { at ->
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        (0 until 60 step 4).map { all[(at.x.toInt() - 9 - it / 4).coerceAtLeast(0), at.y.toInt() + it] }
    }

    @Test
    fun `a new one glows and says so and the light goes on moving`() = runComposeUiTest {
        news = mapOf("w9" to true)
        toThem()
        assertTrue(there("new.w9") && !there("new.w8"))
        node("work.w9").assertContentDescriptionEquals("Work 9, a new story, Wauvimi")
        val first = round("w9")
        shot("book-2-new")
        pass(800)
        assertNotEquals(first, round("w9"))
        // They are there still, and it glows as long as they are.
        pass(4_000)
        assertTrue(there("new.w9"))
        point(middle("work.w9"))
        pass(600)
        assertTrue(out("w9") && there("form.a new story") && !there("new.w9"), "one that is out does not glow behind itself")
        shot("book-3-new-out")
    }

    @Test
    fun `where nothing moves it glows and stands still`() = runComposeUiTest {
        news = mapOf("w9" to true)
        toThem(moves = false)
        val first = round("w9")
        assertNotEquals(1, first.toSet().size, "there is light, and it is less further away: $first")
        pass(900)
        assertEquals(first, round("w9"))
    }
}
