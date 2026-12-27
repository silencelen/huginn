package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An evening on which an old one comes down and tells of a day they had. */
@OptIn(ExperimentalTestApi::class)
class GardenTalesTest : GardenRig() {
    private val told get() = asked.count { it == "/v1/garden/telling" }
    private fun ComposeUiTest.guests() = listOf(1, 2).filter { there("guest$it") }
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX
    private fun ComposeUiTest.says(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private val onCard get() = (visit.card as? GardenCard.Telling)?.telling?.day == itsTelling.day

    private fun evening() {
        night = true
        telling = itsTelling
    }

    private fun hears(what: String, done: () -> Boolean) {
        val reads = keeper.state.value.reads
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.reads <= reads || !done()) { check(System.nanoTime() < end) { "nobody has heard of $what" }; Thread.sleep(3) }
    }

    // ------------------------------------------------------------ to its end

    @Test
    fun `whoever comes sees them come down and hears all of it and the server is told once`() = runComposeUiTest {
        evening()
        show()
        assertEquals(126f, column("it"), 1.5f, "it is there where it listens")
        watch(3_000, "the one that tells") { there("guest2") }
        node("guest2").assertContentDescriptionEquals("Tavupath")
        assertFalse(there("guest1") || there("elder2") || there("sign.Tavupath"), "its nest is empty")
        watch(6_000, "the other one") { there("guest1") }
        watch(12_000, "a cloud") { there("tells") }
        assertEquals(98f, column("guest2"), 1.5f)
        assertEquals(158f, column("guest1"), 1.5f)
        assertEquals(126f, column("it"), 1.5f)
        assertTrue(inView("guest2") && inView("guest1") && inView("it"), "they look at ${looksAt()}")
        val from = mainClock.currentTime
        watch(8_000, "it has told all of it", look = {
            if (there("tells")) {
                assertEquals(98f, column("tells"), 2f, "over the one that tells")
                assertTrue(feet("tells") <= feet("guest2") - 20 * PX, "over its head: ${feet("tells")}, ${feet("guest2")}")
                assertNull(visit.card, "it has not come to its end yet")
                assertEquals(0, told)
            }
        }) { !there("tells") }
        assertTrue(mainClock.currentTime - from in 5_500..6_500, "one cloud after the other: ${mainClock.currentTime - from} ms")
        assertEquals(listOf("rain", "cake"), asked.filter { it.startsWith("thought ") }.map { it.removePrefix("thought ") }.distinct())
        watch(200, "its words") { onCard }
        settle()
        assertEquals("Tavupath tells of Tuesday 14 October", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
        assertTrue(says("Tavupath tells of Tuesday 14 October") && says("It rained all day, and then there was cake."))
        until("the server is told") { told == 1 }
        assertEquals("""telling {"day":"2025-12-23"}""", asked.single { it.startsWith("telling") })
        assertEquals(listOf(1, 2), guests(), "they sit there still")
        assertTrue(feet("guest2") <= node("card").fetchSemanticsNode().positionInRoot.y + 1, "over the card, and not behind it")
        watch(30_000, "they are up there again") { guests().isEmpty() }
        assertTrue(there("elder1") && there("elder2"))
        assertTrue(onCard, "it is there until they have read it")
        tap("card.close")
        pass(10_000)
        assertEquals(listOf<Any>(1, emptyList<Int>(), false), listOf(told, guests(), there("card")), "once")
    }

    @Test
    fun `it is told to its end also when a storm comes up or it is their bedtime`() = runComposeUiTest {
        evening()
        show()
        watch(20_000, "a cloud") { there("tells") }
        telling = null
        weather = GardenPicture.STORM
        late = true
        hears("the storm") { keeper.state.value.garden!!.telling == null }
        until("the picture of that") { keeper.state.value.land?.weather == GardenPicture.STORM }
        assertTrue(there("tells") && guests().size == 2)
        watch(8_000, "its words") { onCard }
        until("the server is told") { told == 1 }
        watch(30_000, "they are up there again") { guests().isEmpty() }
        assertEquals("""telling {"day":"2025-12-23"}""", asked.single { it.startsWith("telling") })
    }

    @Test
    fun `whatever it goes to do after that does not cut their way home short`() = runComposeUiTest {
        evening()
        builds = listOf(patch, tower)
        atHome = digs
        show()
        until("the server is told") { told == 1 }
        until("what it is at now") { keeper.state.value.garden!!.busy == digs && "spade" in keeper.state.value.things }
        assertEquals(listOf(1, 2), guests())
        val last = HashMap<Int, Pair<Float, Float>>()
        watch(30_000, "they are up there again", look = { for (n in guests()) last[n] = column("guest$n") to (feet("guest$n") - spot(0, 0).y) / PX }) { guests().isEmpty() }
        for ((n, x) in listOf(1 to 36f, 2 to 86f)) last.getValue(n).let { (column, row) -> assertTrue(abs(column - x) <= 3 && row < 110, "$n was at $column, $row the last time") }
        tap("card.close")
        watch(20_000, "it digs") { there("with.spade") && abs(column("it") - 34) < 2 }
    }

    // ------------------------------------------------------------ what comes between

    /** Something comes between as they listen, and is over again: [over] leads them back. */
    private fun ComposeUiTest.comesBetween(what: () -> Unit, over: () -> Unit) {
        evening()
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        show()
        watch(20_000, "a cloud", look = { assertNull(visit.card, "no idea in the middle of that") }) { there("tells") }
        assertTrue(visit.watches)
        what()
        pass(3_000)
        assertFalse(visit.watches, "it has been stopped")
        assertEquals(0, told)
        over()
        watch(20_000, "all of them again") { guests().size == 2 }
        watch(20_000, "its words", { assertTrue(visit.card == null || onCard) }) { onCard }
        until("the server is told") { told == 1 }
        watch(30_000, "they are up there again") { guests().isEmpty() }
        tap("card.close")
        watch(20_000, "and then it has its idea") { visit.card == GardenCard.Idea(7) }
        assertEquals(1, told)
    }

    @Test
    fun `whoever reads of something else meanwhile hears it from the beginning once that is closed`() = runComposeUiTest { comesBetween({ tap("silo") }) { tap("card.close") } }

    @Test
    fun `so does whoever has gone into a house`() = runComposeUiTest {
        comesBetween({ runOnUiThread { visit.goInto("library") }; until("the library") { there("room") } }) { runOnUiThread { visit.back() } }
    }

    @Test
    fun `and whoever has left the garden in the middle of that`() = runComposeUiTest {
        comesBetween({ open = false; settle() }) { open = true; until("the garden") { there("silo") } }
    }

    @Test
    fun `and whose phone has been turned`() = runComposeUiTest { comesBetween({ playing.value = false; turns(DpSize(TALL.dp, WIDE.dp)) }) { playing.value = true } }

    @Test
    fun `on two devices at once each of them tells it to its end`() = runComposeUiTest {
        evening()
        show()
        watch(20_000, "a cloud") { there("tells") }
        // The other one was a little earlier.
        telling = null
        hears("that") { keeper.state.value.garden!!.telling == null }
        watch(8_000, "its words") { onCard }
        until("the server is told") { told == 1 }
        // Whoever comes only now finds nobody down there.
        open = false
        settle()
        visit.close()
        open = true
        until("the garden") { there("silo") }
        pass(5_000)
        assertEquals(emptyList<Int>(), guests())
        assertEquals(1, told)
    }

    @Test
    fun `what is here from another evening is not told before the garden has said so again`() = runComposeUiTest {
        evening()
        open = false
        show()
        down = true
        passed += 14 * 3_600_000
        open = true
        until("the garden") { there("it") }
        repeat(40) { pass(100); assertEquals(emptyList<Int>(), guests()) }
        telling = null
        night = false
        down = false
        keeper.look()
        until("the morning") { keeper.state.value.garden!!.telling == null }
        pass(3_000)
        assertEquals(0, told)
        assertFalse(there("card"))
    }

    @Test
    fun `in a narrow window the one that tells is whole in view with the buddy`() = runComposeUiTest {
        size = DpSize(240.dp, TALL.dp)
        evening()
        show()
        watch(20_000, "a cloud") { there("tells") }
        settle()
        assertTrue(looksAt() - 40 <= 98 - 16 && looksAt() + 40 >= 126 + 16, "they look at ${looksAt()}")
        watch(8_000, "its words") { onCard }
    }

    @Test
    fun `where nothing moves its words are on a card and nobody climbs`() = runComposeUiTest {
        evening()
        show(moves = false)
        until("its words") { onCard }
        until("the server is told") { told == 1 }
        assertEquals(emptyList<Int>(), guests())
        assertTrue(says("It rained all day, and then there was cake."))
        tap("card.close")
        pass(3_000)
        assertEquals(1, told)
        assertFalse(there("card"))
    }
}
