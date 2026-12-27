package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the buddy can wear hangs on a line in its garden. */
@OptIn(ExperimentalTestApi::class)
class GardenLineTest : GardenRig() {
    private val cloth = Color(0xFF000000 or HELD.drop(1).toLong(16))

    /** Whether the one at that place on the line hangs there. */
    private fun ComposeUiTest.hangs(n: Int): Boolean = colour(spot(100 + 22 * n, 108)) == cloth
    private fun ComposeUiTest.says(what: String) = node(what).fetchSemanticsNode().config.let { it[SemanticsProperties.ContentDescription].single() to it[SemanticsActions.OnClick].label }
    private fun ComposeUiTest.clothes() { line = listOf("bow", "scarf"); show(); until("its clothes") { keeper.state.value.hanging.size == 2 && there("hangs.scarf") } }

    @Test
    fun `it comes for what somebody has chosen there, hops into that, and what it wore hangs there again`() = runComposeUiTest {
        clothes()
        assertTrue(hangs(0) && hangs(1))
        assertEquals("The bow" to "Put it on", says("hangs.bow"))
        node("hangs.bow").performClick()
        watch(9_000, "it is there") { dressed.isNotEmpty() }
        assertEquals(listOf<String?>("bow"), dressed)
        assertTrue(abs(column("it") - atLine.first) < 2f, "it stands before it: ${column("it")}")
        settle()
        assertTrue(!hangs(0) && hangs(1), "nothing hangs there that it wears")
        assertEquals("The bow, which it wears" to "Take it off", says("hangs.bow"))
        node("hangs.scarf").performClick()
        watch(4_000, "that as well") { dressed.size == 2 }
        settle()
        assertEquals(listOf<String?>("bow", "scarf"), dressed)
        assertTrue(hangs(0) && !hangs(1))
        // A press on the empty place, and it wears nothing.
        node("hangs.scarf").performClick()
        watch(4_000, "it hangs there again") { dressed.size == 3 }
        settle()
        assertTrue(dressed.last() == null && hangs(0) && hangs(1), "$dressed")
    }

    @Test
    fun `whoever chooses something else while it is on its way has that put on`() = runComposeUiTest {
        clothes()
        node("hangs.bow").performClick()
        pass(300)
        node("hangs.scarf").performClick()
        pass(5_000)
        assertEquals(listOf<String?>("scarf"), dressed)
    }

    @Test
    fun `asleep it has that on at once, and so it has where nothing moves`() = runComposeUiTest {
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        line = listOf("bow", "scarf")
        show()
        until("its clothes") { keeper.state.value.hanging.size == 2 && inView("hangs.bow") }
        node("hangs.bow").performClick()
        settle()
        assertEquals(listOf<String?>("bow"), dressed)
    }

    @Test
    fun `where nothing is to move it wears it at once`() = runComposeUiTest {
        line = listOf("bow", "scarf")
        show(moves = false)
        until("its clothes") { keeper.state.value.hanging.size == 2 && there("hangs.scarf") }
        node("hangs.scarf").performClick()
        settle()
        assertEquals(listOf<String?>("scarf"), dressed)
    }

    @Test
    fun `with something else to do it has that on after a while all the same`() = runComposeUiTest {
        toys = true
        clothes()
        runOnUiThread { visit.play(GardenGame.Kind.LIFT) }
        until("it is in their hand") { there("puts") }
        node("hangs.bow").performClick()
        pass(3_000)
        assertTrue(dressed.isEmpty(), "$dressed")
        pass(5_000)
        assertEquals(listOf<String?>("bow"), dressed)
    }

    @Test
    fun `its card has the way to that line, from wherever they are`() = runComposeUiTest {
        works = 4
        clothes()
        press(Key.MoveEnd)
        assertTrue(!inView("hangs.bow"))
        runOnUiThread { visit.show(GardenCard.Home) }
        settle()
        fromMenu("Its washing line")
        until("the line") { inView("hangs.bow") && !there("card") }
        // From a house as well.
        intoLibrary()
        runOnUiThread { visit.show(GardenCard.Home) }
        settle()
        fromMenu("Its washing line")
        until("the line again") { there("hangs.bow") && inView("hangs.bow") && !there("room") }
    }

    @Test
    fun `whoever has no clothes yet has no line`() = runComposeUiTest {
        show()
        runOnUiThread { visit.show(GardenCard.Home) }
        settle()
        onNodeWithContentDescription("More for Skaii").performClick()
        settle()
        onNodeWithText("Its washing line").assertDoesNotExist()
        assertTrue(!there("hangs.bow"))
    }

    @Test
    fun `whoever goes before it is there has it wear that all the same`() = runComposeUiTest {
        clothes()
        node("hangs.bow").performClick()
        pass(100)
        open = false
        settle()
        assertEquals(listOf<String?>("bow"), dressed)
        open = true
        until("the garden") { there("hangs.scarf") }
        pass(9_000)
        assertEquals(listOf<String?>("bow"), dressed, "that once")
    }

    @Test
    fun `whoever turns their phone meanwhile sees it come all the same`() = runComposeUiTest {
        clothes()
        node("hangs.bow").performClick()
        pass(100)
        turns(DpSize(TALL.dp, WIDE.dp))
        assertTrue(dressed.isEmpty(), "$dressed")
        until("its clothes") { there("hangs.scarf") }
        watch(9_000, "it is there") { dressed.isNotEmpty() }
        assertEquals(listOf<String?>("bow"), dressed)
    }

    @Test
    fun `what they choose in its menu is what it wears, and not what they chose before that`() = runComposeUiTest {
        toys = true
        clothes()
        buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(buddy = buddy.value.view!!.buddy!!.copy(wardrobe = listOf("bow", "scarf"))))
        runOnUiThread { visit.play(GardenGame.Kind.LIFT) }
        until("it is in their hand") { there("puts") }
        node("hangs.bow").performClick()
        pass(300)
        runOnUiThread { visit.show(GardenCard.Home) }
        settle()
        onNodeWithText("Clothes").performClick()
        settle()
        onNodeWithText("Wear the scarf").performClick()
        pass(9_000)
        assertEquals(listOf<String?>("scarf"), dressed)
    }

    @Test
    fun `with the keyboard they go to each of them, and Enter puts it on`() = runComposeUiTest {
        clothes()
        var tabs = 0
        while (node("hangs.scarf").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) != true) { press(Key.Tab); check(++tabs < 24) { "no way to it by key" } }
        press(Key.Enter)
        watch(9_000, "it is there") { dressed.isNotEmpty() }
        assertEquals(listOf<String?>("scarf"), dressed)
    }
}
