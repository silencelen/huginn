package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenClose
import com.silencelen.huginn.ui.buddy.GardenTitle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The map of the garden, the flight over the land to one of its places, and the line that says where somebody is. */
@OptIn(ExperimentalTestApi::class)
class GardenMapTest : GardenRig() {
    private fun ComposeUiTest.who(): String? =
        onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { it.config.getOrNull(SemanticsProperties.TestTag) ?: "one without a name" }?.removePrefix("$GARDEN_TAG.")

    private fun ComposeUiTest.says(what: String): String = node(what).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
    private fun ComposeUiTest.opens() { tap("map.open"); assertTrue(there("map") && visit.map) }
    /** The column of the garden in the middle of what they see. */
    private fun ComposeUiTest.mid(): Float = 140 + (size.width.value / 2 - left("silo")) / pixel()

    /** The line that is over the garden in both apps. */
    private fun titled() { beside = { GardenTitle(visit, Modifier.testTag("title")) } }
    private fun ComposeUiTest.heard(): String = onNodeWithTag("title").fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    @Test
    fun `it has all of its places, says where somebody is and where the buddy is, and has a red dot where something is new`() = runComposeUiTest {
        far = true
        news = mapOf("w9" to true)
        show()
        opens()
        assertEquals("Home, you are here, the buddy is here", says("map.home"))
        assertEquals("Houses, something new", says("map.houses"))
        assertEquals("Sea", says("map.sea"))
        // The land goes on from one to the next.
        assertTrue(middle("map.home").x < middle("map.houses").x && middle("map.houses").x < middle("map.sea").x)
        for (none in listOf("patch", "woods", "mountains")) assertFalse(there("map.$none"), "$none is not in this garden")
        assertTrue(there("map.new") && there("map.it"))
        // It stands at its place, and the red dot is at the other one.
        assertTrue(abs(middle("map.it").x - middle("map.home").x) < 60 && abs(middle("map.new").x - middle("map.houses").x) < 60)
        for (one in listOf("home", "houses", "sea")) assertTrue(whole("map.$one"), one)
    }

    @Test
    fun `the buddy is at the sea on its trip, and in its house there while it sleeps`() {
        for (on in listOf(fires, sleeps)) runComposeUiTest {
            far = true
            trip = on
            visit = visits()
            show()
            // While it sleeps they come in where it does.
            if (on.inside) { runOnUiThread { visit.leave() }; until("the garden") { there("silo") } }
            opens()
            assertTrue("the buddy is here" in says("map.sea") && "the buddy is here" !in says("map.home"), says("map.sea"))
            assertTrue(abs(middle("map.it").x - middle("map.sea").x) < 60)
        }
    }

    @Test
    fun `where there is nothing but its home there is no map`() = runComposeUiTest {
        houses = emptyList()
        show()
        assertFalse(there("map.open"))
        assertTrue(there("camera"))
    }

    @Test
    fun `a press on the word under its bubble opens it too`() = runComposeUiTest {
        show()
        val under = node("map.open").fetchSemanticsNode().boundsInRoot.let { Offset(it.center.x, it.bottom + 9f) }
        onNodeWithTag(GARDEN_TAG).performTouchInput { click(under) }
        settle()
        assertTrue(visit.map && visit.card == null, "${visit.card}")
    }

    @Test
    fun `it is out in the garden and not in a house`() = runComposeUiTest {
        show()
        opens()
        runOnUiThread { visit.goInto("library") }
        until("the room") { there("room") }
        assertFalse(there("map") || there("map.open") || visit.map)
        runOnUiThread { visit.leave() }
        until("the garden") { there("silo") }
        assertTrue(there("map.open") && !there("map"))
    }

    @Test
    fun `a press beside its places puts it away, and so does the way back`() = runComposeUiTest {
        show()
        opens()
        assertTrue(visit.goesBack)
        val was = left("silo")
        onNodeWithTag(GARDEN_TAG).performMouseInput { click(Offset(3f, 200f)) }
        settle()
        assertFalse(there("map") || visit.map)
        assertNull(visit.card, "nothing under it has heard of that")
        opens()
        runOnUiThread { assertTrue(visit.back()) }
        settle()
        assertFalse(there("map") || visit.goesBack)
        assertEquals(was, left("silo"))
        // Somebody who has it read out puts it away by that.
        opens()
        node("map").fetchSemanticsNode().config[SemanticsActions.Dismiss].action!!.let { away -> runOnUiThread { away() } }
        settle()
        assertFalse(there("map"))
    }

    @Test
    fun `under it the garden stays where it is`() = runComposeUiTest {
        far = true
        show()
        opens()
        val was = left("silo")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(180f, 240f)); scroll(3f) }
        settle()
        assertEquals(was, left("silo"))
        press(Key.DirectionRight)
        assertEquals(was, left("silo"), "the arrow keys go from place to place")
        press(Key.MoveEnd)
        settle()
        assertEquals(was, left("silo"), "and no other key goes along under it")
    }

    // ------------------------------------------------------------ the way there

    /** The left edge of the silo in each frame of the way to [stop]. */
    private fun ComposeUiTest.flies(stop: String): List<Float> {
        opens()
        node("map.$stop").performClick()
        val all = mutableListOf(left("silo"))
        watch(4_000, "the way to $stop", { all += left("silo") }) { all.size > 12 && all.takeLast(8).distinct().size == 1 }
        settle()
        return all
    }

    @Test
    fun `a press on a place puts it away and goes there over the land, slowly at both ends`() = runComposeUiTest {
        far = true
        val titles = mutableListOf<String>()
        beside = { GardenTitle(visit, Modifier.testTag("title")); if (titles.lastOrNull() != visit.title) titles += visit.title }
        show()
        val way = flies("sea")
        assertFalse(visit.map)
        assertTrue(inView("hut"))
        assertEquals(692f, mid(), 1f)
        val steps = way.zipWithNext { a, b -> a - b }.dropWhile { it == 0f }.dropLastWhile { it == 0f }
        assertTrue(steps.all { it >= 0 }, "straight on: $steps")
        val most = steps.max()
        assertTrue(steps.take(6).max() < most / 4 && steps.takeLast(6).max() < most / 4, "slowly at both ends: $steps")
        assertTrue(most < 2 * size.width.value / 10, "no leap: $most")
        // It says every place on the way.
        assertEquals(listOf("Home", "Houses", "Sea"), titles.dropWhile { it == "Garden" })
    }

    @Test
    fun `a long way takes about as long as two seconds, and a short one is shorter`() {
        fun took(stop: String): Int = 0.let { _ ->
            var frames = 0
            runComposeUiTest {
                far = true
                visit = visits()
                show()
                frames = flies(stop).zipWithNext { a, b -> a != b }.let { it.lastIndexOf(true) - it.indexOf(true) }
            }
            frames
        }
        val (near, away) = took("houses") * 16 to took("sea") * 16
        assertTrue(away in 1_000..1_800, "$away ms to the sea")
        assertTrue(near in 300..away - 300, "$near ms to the houses")
    }

    @Test
    fun `whoever takes hold of the garden on the way has it at once`() = runComposeUiTest {
        far = true
        show()
        opens()
        node("map.sea").performClick()
        pass(500)
        val on = left("silo")
        assertTrue(on < 0, "it is on its way")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(180f, 60f)) }
        pass(32)
        val held = left("silo")
        pass(600)
        assertEquals(held, left("silo"), "under a finger it stays where it is")
        onNodeWithTag(GARDEN_TAG).performTouchInput { up() }
        settle()
        assertEquals(held, left("silo"), "and goes on to nowhere")
        // By the wheel as well: that goes back a little, and the way is over.
        opens()
        node("map.sea").performClick()
        pass(500)
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(Offset(180f, 60f)); scroll(-1f) }
        settle()
        val by = left("silo")
        pass(1_500)
        assertEquals(by, left("silo"))
        assertTrue(!inView("hut"))
    }

    @Test
    fun `where nothing is to move they are there at once`() = runComposeUiTest {
        far = true
        show(moves = false)
        tap("map.open")
        node("map.sea").performClick()
        pass(48)
        assertEquals(692f, mid(), 1f)
        val was = left("silo")
        settle()
        assertEquals(was, left("silo"))
    }

    @Test
    fun `it is the same way to the buddy where that is out of view`() = runComposeUiTest {
        far = true
        trip = fires
        visit = visits()
        show()
        flies("home")
        pass(2_000)
        val all = mutableListOf(left("silo"))
        onNodeWithTag("$GARDEN_TAG.road", useUnmergedTree = true).performClick()
        watch(4_000, "the way to it", { all += left("silo") }) { inView("it") && all.takeLast(8).distinct().size == 1 }
        val steps = all.zipWithNext { a, b -> a - b }.dropWhile { it == 0f }.dropLastWhile { it == 0f }
        assertTrue(steps.take(6).max() < steps.max() / 4 && steps.takeLast(6).max() < steps.max() / 4, "$steps")
    }

    // ------------------------------------------------------------ by the keyboard, and read out

    @Test
    fun `the arrow keys and tab go from place to place, and enter goes there`() = runComposeUiTest {
        far = true
        show()
        node("map.open").requestFocus()
        pass(100)
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Enter) }
        settle()
        assertEquals("map.home", who(), "it begins where they are")
        press(Key.DirectionRight)
        assertEquals("map.houses", who())
        press(Key.Tab)
        assertEquals("map.sea", who())
        press(Key.Tab)
        assertEquals("map.home", who(), "round and round")
        press(Key.DirectionLeft)
        assertEquals("map.sea", who())
        onNodeWithTag(GARDEN_TAG).performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) } }
        settle()
        assertEquals("map.houses", who())
        press(Key.DirectionDown)
        press(Key.Enter)
        pass(2_500)
        assertTrue(inView("hut") && !there("map"))
        assertEquals(GARDEN_TAG, who(), "the keyboard is the garden's again")
        val was = left("silo")
        press(Key.DirectionLeft)
        assertTrue(left("silo") > was)
    }

    @Test
    fun `whoever has opened it with the mouse begins with the arrow keys where they are too`() = runComposeUiTest {
        far = true
        show()
        pull(500)
        settle()
        assertEquals("Sea", visit.title)
        tap("map.open")
        press(Key.DirectionRight)
        assertEquals("map.sea", who())
        press(Key.DirectionRight)
        assertEquals("map.home", who())
        // They are still on the way as it opens, and somewhere else by the time of the first key.
        node("map.home").performClick()
        pass(400)
        assertEquals("Sea", visit.title)
        opens()
        settle()
        assertEquals("Home", visit.title)
        press(Key.DirectionRight)
        assertEquals("map.home", who())
    }

    @Test
    fun `whoever puts it away by the keyboard has the garden again`() = runComposeUiTest {
        show()
        node("map.open").requestFocus()
        pass(100)
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Enter) }
        settle()
        runOnUiThread { visit.back() }
        settle()
        assertEquals(GARDEN_TAG, who())
    }

    @Test
    fun `what the buddy asks by itself waits until the map is away`() = runComposeUiTest {
        show()
        opens()
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(seq = 7, text = "May I paint the sea?")))
        settle()
        assertFalse(there("card"))
        assertTrue(there("map"))
        runOnUiThread { visit.back() }
        settle()
        assertTrue(there("card") && visit.card is GardenCard.Idea)
    }

    @Test
    fun `what it says while the map is open is said once that is away`() = runComposeUiTest {
        fun line(text: String, seq: Long) { buddy.value = there.copy(view = there.view!!.copy(lines = listOf(BuddyLine(seq = seq, at = 1_766_499_970_000, text = text)))) }
        line("I like this rain.", 4)
        show()
        until("what it says") { there("says") }
        opens()
        assertFalse(there("says"))
        pass(12_000)
        runOnUiThread { visit.back() }
        until("the same again, for they have not read it") { there("says") }
        watch(12_000, "they have") { !there("says") }
        // And so with what it says only then.
        opens()
        line("And this wind.", 5)
        pass(12_000)
        assertFalse(there("says"))
        runOnUiThread { visit.back() }
        until("the next one") { there("says") }
    }

    @Test
    fun `what is to be seen once begins when the map is away`() = runComposeUiTest {
        fun parties() = asked.count { it == "/v1/garden/party/grown/seen" }
        attended = false
        party = "grown"
        show()
        opens()
        attended = true
        repeat(80) { pass(200); assertFalse(there("guest2"), "nobody comes down behind the map") }
        assertEquals(0, parties())
        runOnUiThread { visit.back() }
        watch(8_000, "they come down") { there("guest2") }
        watch(20_000, "it has grown") { parties() == 1 }
    }

    @Test
    fun `wherever else they are taken in the garden, the map is away`() {
        val ways = mapOf<String, () -> Unit>(
            "out of the house, or once more to the garden" to { visit.leave() }, "to what there is to be seen" to { visit.goToSight("f") },
            "to a game" to { visit.play(GardenGame.Kind.BALL, "f") },
        )
        for ((what, goes) in ways) runComposeUiTest {
            visit = visits()
            show()
            opens()
            runOnUiThread { goes() }
            settle()
            assertFalse(there("map") || visit.map, what)
        }
    }

    @Test
    fun `whoever comes back to the garden is before that, and not before its map`() = runComposeUiTest {
        show()
        opens()
        // On a phone that is turned the page is made once more, and they are here still.
        turns(DpSize(TALL.dp, WIDE.dp))
        assertTrue(there("map"))
        open = false
        settle()
        open = true
        until("the garden") { there("silo") }
        assertFalse(there("map") || visit.map)
    }

    @Test
    fun `whoever leaves on the way is there when they come back`() = runComposeUiTest {
        far = true
        show()
        opens()
        node("map.sea").performClick()
        pass(400)
        assertTrue(!inView("hut"), "it is on its way")
        open = false
        settle()
        open = true
        until("the garden") { there("silo") }
        val at = left("silo")
        assertEquals(692f, mid(), 1f)
        pass(3_000)
        assertEquals(at, left("silo"), "and nothing goes on by itself")
        // The window may have another size meanwhile, and they are on their way still.
        opens()
        node("map.home").performClick()
        pass(200)
        size = DpSize(size.width + 40.dp, size.height)
        pass(3_000)
        assertEquals("Home", visit.title)
    }

    @Test
    fun `a screen reader comes upon nothing that is behind the map`() = runComposeUiTest {
        far = true
        show()
        fun heard(what: String) = onAllNodesWithTag("$GARDEN_TAG.$what").fetchSemanticsNodes().isNotEmpty()
        val garden = listOf("silo", "it", "library", "elder2").filter(::heard)
        assertTrue(garden.size > 2, "$garden")
        opens()
        for (one in garden) assertFalse(heard(one), one)
        for (one in listOf("home", "houses", "sea")) assertTrue(heard("map.$one"), one)
        runOnUiThread { visit.back() }
        settle()
        for (one in garden) assertTrue(heard(one), one)
    }

    @Test
    fun `home and end go to the first of its places and to the last`() = runComposeUiTest {
        far = true
        show()
        pull(200)
        settle()
        assertEquals("Houses", visit.title)
        opens()
        press(Key.MoveEnd)
        assertEquals("map.sea", who())
        press(Key.MoveHome)
        assertEquals("map.home", who())
        press(Key.DirectionRight)
        assertEquals("map.houses", who())
    }

    // ------------------------------------------------------------ the line over the garden

    @Test
    fun `at a border it does not say one place and then the other`() = runComposeUiTest {
        far = true
        show()
        // The houses begin with column 194.
        pull(194 + 4 - mid().toInt())
        settle()
        assertEquals("Home", visit.title, "a little over it, at ${mid()}")
        pull(14)
        settle()
        assertEquals("Houses", visit.title, "at ${mid()}")
        pull(-10)
        settle()
        assertEquals("Houses", visit.title, "a little back again, at ${mid()}")
        pull(-24)
        settle()
        assertEquals("Home", visit.title, "at ${mid()}")
    }

    @Test
    fun `it is read out once they are there, and not on the way`() = runComposeUiTest {
        far = true
        titled()
        show()
        settle()
        assertEquals("Home", heard())
        assertEquals(LiveRegionMode.Polite, onNodeWithTag("title").fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        opens()
        node("map.sea").performClick()
        val all = mutableListOf<String>()
        watch(4_000, "the way to the sea", { all += heard() }) { inView("hut") && heard() == "Sea" }
        assertEquals(listOf("Home", "Sea"), all.distinct(), "nothing of the houses in between")
    }

    @Test
    fun `in a house it is the name of that, and with all of the land before them it is the garden's`() = runComposeUiTest {
        far = true
        titled()
        visit = visits(close = GardenClose.here(0f))
        show()
        assertEquals("Garden", visit.title)
        flies("houses")
        assertEquals("Houses", visit.title)
        runOnUiThread { visit.goInto("library") }
        until("the room") { there("room") }
        assertEquals("Library", visit.title)
    }

    @Test
    fun `it asks the server for nothing`() = runComposeUiTest {
        far = true
        show()
        val before = asked.toList()
        flies("sea")
        flies("home")
        // What it asks for by the clock is the same with a map and without.
        assertEquals(emptyList(), asked.drop(before.size).filter { "picture" in it || "png" in it || "sheet" in it })
    }

    @Test
    fun `all of it has room in a small window and in a turned phone, with large letters too`() {
        for ((wide, tall) in listOf(320 to 480, 640 to 300, 1400 to 800)) for (large in listOf(1f, 1.8f)) runComposeUiTest {
            far = true
            size = DpSize(wide.dp, tall.dp)
            letters = large
            visit = visits(close = GardenClose.here())
            show()
            opens()
            val all = listOf("home", "houses", "sea").map { node("map.$it").fetchSemanticsNode().boundsInRoot }
            for (one in all) assertTrue(one.left >= 0 && one.top >= 0 && one.right <= wide && one.bottom <= tall, "$wide x $tall: $one")
            for ((n, one) in all.withIndex()) for (other in all.drop(n + 1)) assertFalse(one.overlaps(other), "$wide x $tall, letters $large: $one $other")
            for (one in all) assertTrue(one.width >= 44 && one.height >= 48, "$one can be hit")
        }
    }
}
