package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the buddy builds at home, and tends, for whoever looks at its garden: it is at that and nowhere else, until somebody plays with it. */
@OptIn(ExperimentalTestApi::class)
class GardenBusyTest : GardenRig() {
    private fun ComposeUiTest.says(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.focused(what: String) = there(what) && node(what).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
    private fun ComposeUiTest.button() = if (!there("road")) null else node("road").fetchSemanticsNode().let { all -> all.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.Text)?.single()?.text } }
    /** The column of the garden in the middle of what they see. */
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX
    private fun ComposeUiTest.isAt(column: Int) = there("it") && abs(column("it") - column) < 2
    private val bed = 34

    private fun BuddyState.poses(pose: String, on: GardenBusy? = null) = copy(view = view!!.copy(
        busy = on?.let { BuddyBusy(it.does, it.right) }, buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = pose, mood = "content", energy = 64, settled = on != null, stroll = true)),
    ))
    /** As the server says it: what it is at in both of its answers, and that it is busy with something of its own. */
    private fun at(on: GardenBusy?) { atHome = on; buddy.value = there.poses("idle", on) }

    /** They have come, and have heard since how it is now: what is new after that has happened while they were here. */
    private fun ComposeUiTest.here(on: GardenBusy? = digs, moves: Boolean = true) {
        builds = listOf(patch, tower)
        at(on)
        show(moves)
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
        if (on != null) until("what it has with it") { on.things.all { it.id in keeper.state.value.things } }
    }

    /** The garden hears that it is at that now, and not a frame has gone by since. */
    private fun hears(on: GardenBusy?) {
        at(on)
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.run { garden!!.busy != on || on?.things.orEmpty().any { it.id !in things } }) { check(System.nanoTime() < end) { "nobody has heard of $on" }; Thread.sleep(3) }
    }

    // ------------------------------------------------------------ at its bed

    @Test
    fun `whoever comes in finds it at its bed with all it has there`() = runComposeUiTest {
        here()
        assertTrue(inView("it") && isAt(bed), "${column("it")}, and they look at ${looksAt()}")
        assertTrue(there("with.pit") && there("with.spade"))
        repeat(40) { pass(500); assertTrue(isAt(bed), "${column("it")}") }
        node("it").performClick()
        pass(200)
        assertEquals(1, pets, "a tap pets it")
        assertTrue(isAt(bed))
        // They go somewhere else, and it does not come after them.
        press(Key.MoveEnd)
        pass(9_000)
        assertTrue(isAt(bed) && !inView("it"), "${column("it")}")
        until("a way there") { button() == "To Skaii" }
        tap("road")
        watch(3_000, "they are there") { inView("it") }
        assertNull(visit.card)
    }

    @Test
    fun `whoever sees it set off for that goes along`() = runComposeUiTest {
        here(null)
        assertTrue(isAt(stand[0]))
        hears(digs)
        watch(15_000, "it is at its bed", look = { assertTrue(inView("it"), "${column("it")} of ${looksAt()}") }) { there("with.spade") }
        assertTrue(isAt(bed))
        assertEquals(60f, looksAt(), 1f)
        // It is over, and it goes about again: it comes along with them, and nobody is taken anywhere.
        hears(null)
        pass(400)
        assertFalse(there("with.spade") || there("with.pit"))
        pass(20_000)
        assertEquals(60f, looksAt(), 1f)
        assertTrue(inView("it"))
    }

    @Test
    fun `whoever reads of something out there or has gone somewhere themselves stays there`() = runComposeUiTest {
        here(null)
        visit.show(GardenCard.Elder(1))
        settle()
        val at = looksAt()
        hears(digs)
        watch(15_000, "it is at its bed") { isAt(bed) }
        assertEquals(at, looksAt(), 1f)
        tap("card.close")
        // They walk on, and it begins something else where they do not look.
        press(Key.MoveEnd)
        val end = looksAt()
        hears(waters.copy(at = listOf(90, 154), way = waters.way.drop(2) + waters.way.take(2)))
        watch(15_000, "it waters") { there("with.pours") && isAt(90) }
        assertEquals(end, looksAt(), 1f)
    }

    @Test
    fun `nor is anybody taken along who goes somewhere just as it sets off`() = runComposeUiTest {
        here(null)
        val from = looksAt()
        // One step with a key is on its way.
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.DirectionRight) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertTrue(looksAt() < from + 40, "${looksAt()} after $from")
        hears(digs)
        watch(15_000, "it is at its bed") { isAt(bed) }
        assertEquals(from + 48, looksAt(), 2f)
    }

    @Test
    fun `with its can it goes along the bed and back`() = runComposeUiTest {
        here(waters)
        watch(9_000, "it waters where it stands") { isAt(bed) && there("with.pours") && !there("with.can") }
        watch(4_000, "it goes on") { there("with.can") && !there("with.pours") }
        watch(4_000, "the other end", look = { assertTrue(there("with.can") || there("with.pours")) }) { there("with.pours") }
        assertEquals(90f, column("it"), 2f)
        val (can, its) = middle("with.pours") to middle("it")
        assertTrue(can.x > its.x && abs(can.x - its.x) < 12 * PX, "before it, where it looks: $can, $its")
        watch(9_000, "and back") { isAt(bed) && there("with.pours") }
    }

    @Test
    fun `where nothing moves it is at that at once`() = runComposeUiTest {
        here(digs, moves = false)
        assertTrue(isAt(bed) && there("with.spade") && there("with.pit"))
        hears(waters.copy(at = listOf(90, 154), way = waters.way.drop(2) + waters.way.take(2)))
        settle()
        assertTrue(isAt(90) && there("with.pours") && !there("with.spade"), "${column("it")}")
        hears(digs)
        settle()
        assertTrue(isAt(bed) && there("with.spade"), "${column("it")}")
    }

    @Test
    fun `whoever turns their phone finds it there with no way before their eyes`() = runComposeUiTest {
        here(null)
        hears(digs)
        watch(6_000, "it is on its way") { column("it") < stand[0] - 20 }
        turns(DpSize(TALL.dp, WIDE.dp))
        assertTrue(isAt(bed) && inView("it"), "${column("it")}")
    }

    // ------------------------------------------------------------ whoever comes again

    @Test
    fun `it has gone there since the last time and they come in there`() = runComposeUiTest {
        here(null)
        press(Key.MoveEnd)
        val end = looksAt()
        open = false
        settle()
        at(digs)
        learns("it digs") { keeper.state.value.garden!!.busy != null }
        open = true
        until("the picture") { there("silo") }
        assertTrue(inView("it") && isAt(bed), "${looksAt()}")
        // The next time they come in where they were, for it is there still.
        press(Key.MoveEnd)
        open = false
        settle()
        open = true
        until("the picture") { there("silo") }
        assertEquals(end, looksAt(), 1f)
        // So does whoever has seen it begin something else there, and has walked on.
        press(Key.MoveHome)
        hears(waters)
        watch(9_000, "it waters") { there("with.pours") && inView("it") }
        pass(100)
        press(Key.MoveEnd)
        open = false
        settle()
        open = true
        until("the picture") { there("silo") }
        assertEquals(end, looksAt(), 1f)
        // It has been free since then: that is another time.
        open = false
        settle()
        at(null)
        learns("it is free") { keeper.state.value.garden!!.busy == null }
        open = true
        until("the picture") { there("silo") }
        assertEquals(end, looksAt(), 1f)
        press(Key.MoveEnd)
        open = false
        settle()
        at(waters)
        learns("it waters") { keeper.state.value.garden!!.busy != null }
        open = true
        until("the picture") { there("silo") }
        assertTrue(inView("it") && isAt(bed), "${looksAt()}")
    }

    @Test
    fun `while it is at that it is in none of its houses`() = runComposeUiTest {
        here()
        visit.goInto("library")
        until("the room") { there("room") && there("work.w9") }
        pass(2_000)
        assertFalse(there("it"))
        hears(null)
        watch(6_000, "it comes in") { there("it") }
    }

    @Test
    fun `asleep it is at its own place whatever the garden says still`() = runComposeUiTest {
        builds = listOf(patch, tower)
        atHome = digs
        buddy.value = there.poses("asleep")
        show()
        assertTrue(isAt(stand[0]), "${column("it")}")
        assertFalse(there("with.spade"))
    }

    // ------------------------------------------------------------ somebody plays with it

    @Test
    fun `its ball takes it away from that and then it goes back to it`() = runComposeUiTest {
        toys = true
        here()
        until("its toys") { keeper.state.value.run { bush != null && ball != null && lifted != null } }
        visit.play(GardenGame.Kind.BALL)
        watch(20_000, "it runs") { !there("with.spade") && column("it") > 80 }
        watch(20_000, "it has brought it") { played.isNotEmpty() }
        assertEquals(listOf(GardenGame.Kind.BALL), played)
        watch(30_000, "it digs again") { isAt(bed) && there("with.spade") }
        // Behind a bush beside its bed.
        visit.play(GardenGame.Kind.HIDE)
        until("the bushes") { there("bush0") }
        assertFalse(there("with.spade"))
        var n = 0
        while (there("bush0")) { tap("bush$n"); check(++n <= 4) { "it is behind none of them" } }
        watch(9_000, "it is found") { played.size == 2 }
        watch(30_000, "it digs again") { isAt(bed) && there("with.spade") }
    }

    @Test
    fun `put down somewhere else it stays there until there is something else to do`() = runComposeUiTest {
        toys = true
        here()
        until("its toys") { keeper.state.value.lifted != null }
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        pull(50)
        pass(1_200)
        assertFalse(there("with.spade"), "it has nothing in its hands up there")
        tap("puts")
        watch(9_000, "it is down") { played.isNotEmpty() }
        pass(4_000)
        val at = column("it")
        assertTrue(at > 90, "$at")
        repeat(40) { pass(500); assertEquals(at, column("it"), 1.5f) }
        // In a window of another size as well.
        size = DpSize(420.dp, TALL.dp)
        pass(4_000)
        assertEquals(at, column("it"), 1.5f)
        hears(waters)
        watch(20_000, "it waters") { there("with.pours") && isAt(bed) }
        hears(null)
        pass(400)
        // And whoever goes and comes again finds it at whatever it is at.
        visit.play(GardenGame.Kind.LIFT)
        until("the button") { there("puts") }
        tap("puts")
        pass(6_000)
        open = false
        settle()
        at(digs)
        learns("it digs") { keeper.state.value.garden!!.busy == digs }
        open = true
        until("the picture") { there("silo") }
        assertTrue(isAt(bed) && inView("it"), "${column("it")}")
    }

    @Test
    fun `what is new it takes to its house from there`() = runComposeUiTest {
        news = mapOf("w9" to false)
        here(waters)
        until("it has it over its head") { there("held") }
        watch(20_000, "it is on its way", look = { assertFalse(there("held") && there("with.can"), "it has its hands full") }) { column("it") > 150 }
        until("it is in there") { keeper.state.value.news.all { it.carried } }
        watch(30_000, "it waters again") { there("with.can") }
    }

    // ------------------------------------------------------------ what it has built

    @Test
    fun `a press on what it has built says what that is, and so does a key`() = runComposeUiTest {
        here()
        assertEquals("Its vegetable patch" to "Look at it", node("build.patch").fetchSemanticsNode().config.let { it[SemanticsProperties.ContentDescription].single() to it[SemanticsActions.OnClick].label })
        assertTrue(canBeHeard("build.patch"))
        tap("build.patch")
        assertEquals(GardenCard.Build("patch"), visit.card)
        assertEquals("Its vegetable patch", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
        assertTrue(says("Its vegetable patch") && says("Peas and radishes. It sowed them on 3 April."))
        assertTrue(feet("build.patch") <= node("card").fetchSemanticsNode().positionInRoot.y, "it is over that, and not behind it")
        assertEquals(0, pets)
        tap("card.close")
        assertFalse(there("card"))
        var tabs = 0
        while (!focused("build.lookout")) { press(Key.Tab); check(++tabs < 24) { "no way there by key" } }
        press(Key.Enter)
        assertEquals("Its lookout", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
        assertTrue(says("It finished it on 2 May."))
        assertTrue(inView("build.lookout"))
        // What there is to say of it changes while they read.
        builds = listOf(patch, tower.copy(says = "It looks at the stars there."))
        keeper.look()
        until("that") { says("It looks at the stars there.") }
        // It is not there any more: neither is its card.
        builds = listOf(patch)
        keeper.look()
        until("it is gone") { !there("card") && !there("build.lookout") }
        assertNull(visit.card)
    }

    @Test
    fun `nobody is taken away from the card of what it has built`() = runComposeUiTest {
        here(null)
        press(Key.MoveHome)
        tap("build.patch")
        val at = looksAt()
        hears(stars)
        pass(9_000)
        assertEquals(at, looksAt(), 1f)
        assertTrue(there("card"))
    }

    @Test
    fun `its card says what it is at`() = runComposeUiTest {
        here()
        visit.show(GardenCard.Home)
        settle()
        assertTrue(says("at its vegetable patch, digging · 64%"))
        assertEquals("Skaii, at its vegetable patch, digging", node("it").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
    }
}
