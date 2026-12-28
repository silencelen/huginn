package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenFound
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenLeft
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenProp
import com.silencelen.huginn.data.GardenScene
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the buddy gets up to by itself: whoever looks comes upon it at that, once each time, or upon what it has left there. */
@OptIn(ExperimentalTestApi::class)
class GardenDoingsTest : GardenRig() {
    private val oh = "Oh! I was only trying it out."

    /** To and fro over a stone, with its shadow, and a cloud before all of that. */
    private fun swings(seq: Long = 7, found: GardenFound? = GardenFound(oh, rest = 1_000, way = listOf(GardenLeg(listOf(212, 154), 800, right = true), GardenLeg(listOf(212, 154), 800)))) = GardenBusy(
        "swings", at = listOf(200, 154), right = true, things = listOf(GardenWith("any", listOf(212, 154), sheet = "any")),
        scene = GardenScene(
            seq, still = 1_000, way = listOf(GardenLeg(listOf(200, 154), 1_000, high = 20, right = true), GardenLeg(listOf(224, 154), 1_000, high = 20, right = true)),
            things = listOf(GardenProp("stone", listOf(212, 156), sheet = "stone"), GardenProp("shade", listOf(0, 1), only = true, goes = true, sheet = "shade"), GardenProp("cloud", listOf(212, 120), front = true, sheet = "cloud")),
            found = found,
        ),
    )

    private fun BuddyState.poses(on: GardenBusy?) = copy(view = view!!.copy(
        busy = on?.let { BuddyBusy(it.does, it.right, it.inside?.room) }, buddy = view!!.buddy!!.copy(mood = BuddyMood(pose = "idle", mood = "content", energy = 64, settled = on != null, stroll = true)),
    ))
    private fun at(on: GardenBusy?) { atHome = on; buddy.value = there.poses(on) }

    /** The garden hears that it is at that now. */
    private fun ComposeUiTest.hears(what: String, done: () -> Boolean) { keeper.look(); until(what, done) }
    private fun ComposeUiTest.says(words: String = oh) = onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `whoever opens the garden comes upon it at that, and it notices them once`() = runComposeUiTest {
        at(swings())
        show()
        until("what it has with it") { there("with.stone") && there("with.cloud") }
        assertFalse(there("with.any"), "what an older app has for that is not there as well")
        watch(4_000, "it says something") { says() }
        // It is by its stone then, on its feet, without what is there only while it is at that.
        assertFalse(there("with.shade"))
        assertTrue(there("with.stone") && there("with.cloud"))
        watch(4_000, "it is at it again") { there("with.shade") }
        assertEquals(212f, column("with.stone"), 2f)
        // To and fro, and its shadow with it, over and over.
        val (its, shade) = mutableListOf<Float>() to mutableListOf<Float>()
        repeat(40) { pass(50); its += column("it"); shade += column("with.shade") }
        assertTrue(its.max() - its.min() > 15f && shade.max() - shade.min() > 15f, "$its $shade")
        its.zip(shade).forEach { (a, b) -> assertEquals(a, b, 2.5f, "$its $shade") }
        watch(12_000, "it has said that") { !says() }
        repeat(20) { pass(200); assertFalse(says()); assertTrue(there("with.shade")) }
        // And not once more as they come back to the page, for the same time.
        open = false
        pass(300)
        open = true
        until("the page again") { there("with.stone") }
        repeat(20) { pass(200); assertFalse(says()) }
        // But another day, when it is at that again.
        at(swings(seq = 8))
        hears("it is at that again") { says() }
    }

    @Test
    fun `nobody has come upon it who looks at something else`() = runComposeUiTest {
        at(swings())
        // Its own bubbles are round it.
        visit.show(GardenCard.Home)
        show()
        until("what it has with it") { there("with.stone") }
        repeat(15) { pass(200); assertFalse(says()) }
        // Then they look at the tree, and have it out of their sight.
        visit.show(GardenCard.Elder(1))
        settle()
        repeat(15) { pass(200); assertFalse(says()) }
        visit.close()
        repeat(15) { pass(200); assertFalse(says()) }
        // They go on to where it is.
        pull(80)
        pull(60)
        watch(6_000, "it says something") { says() }
    }

    @Test
    fun `a pet and a way home are as with all it does, and its things wait there for it`() = runComposeUiTest {
        at(swings(found = null))
        show()
        until("what it has with it") { there("with.shade") }
        node("it").performClick()
        pass(200)
        assertEquals(1, pets)
        repeat(20) { pass(200); assertTrue(there("with.stone")) }
        at(null)
        hears("all of that is put away") { !there("with.stone") && !there("with.shade") && !there("with.cloud") }
        assertTrue(there("it"))
        assertFalse(says())
    }

    @Test
    fun `where nothing is to move all of it stands there as in the middle of that, and nobody is noticed`() = runComposeUiTest {
        at(swings())
        show(moves = false)
        until("what it has with it") { there("with.stone") && there("with.shade") }
        assertEquals(224f, column("it"), 1.5f)
        assertEquals(224f, column("with.shade"), 1.5f)
        repeat(20) { pass(200); assertFalse(says()); assertEquals(224f, column("it"), 1.5f) }
    }

    @Test
    fun `no name is written over it while it is up there, wherever it is on its way just now`() = runComposeUiTest {
        at(null)
        show()
        until("who sits up there") { there("sign.Wauvimi") }
        // From high up before the first nest down to the grass, far from all of the others.
        val up = swings(found = null).let { it.copy(scene = it.scene!!.copy(way = listOf(GardenLeg(listOf(36, 154), 1_000, high = 40), GardenLeg(listOf(200, 154), 3_000)))) }
        at(up.copy(at = listOf(36, 154)))
        hears("it makes room") { there("with.stone") && !there("sign.Wauvimi") }
        repeat(20) { pass(300); assertFalse(there("sign.Wauvimi"), "${column("it")}") }
        at(null)
        hears("the name again") { there("sign.Wauvimi") }
    }

    @Test
    fun `in a room they come upon it as well`() = runComposeUiTest {
        houses = listOf("library")
        val rug = 4 * PART
        at(swings().copy(
            inside = GardenInside("library", listOf(rug + 50, 154)),
            scene = GardenScene(
                9, room = "library", way = listOf(GardenLeg(listOf(rug + 50, 154), 1_000), GardenLeg(listOf(rug + 74, 154), 1_000)),
                things = listOf(GardenProp("pile", listOf(rug + 90, 154), sheet = "pile"), GardenProp("shade", listOf(0, 1), only = true, goes = true, sheet = "shade")),
                found = GardenFound(oh, way = listOf(GardenLeg(listOf(rug + 60, 154), 600, right = true), GardenLeg(listOf(rug + 60, 154), 600))),
            ),
        ))
        show()
        until("in the room with it") { there("room") && there("it") && there("with.pile") }
        watch(4_000, "it says something") { says() }
        assertFalse(there("with.shade"))
        watch(4_000, "it is at it again") { there("with.shade") }
        visit.leave()
        until("outside") { there("silo") }
        assertFalse(there("with.pile") || there("with.shade") || there("it"))
    }

    /** From its rug, which is so far to the left, to a pile of its books, and to and fro before that. */
    private val rug = 4 * PART + 50
    private val begins = rug + 40
    private val setsUp = swings().copy(
        inside = GardenInside("library", listOf(rug, 154)),
        scene = GardenScene(
            9, room = "library", way = listOf(GardenLeg(listOf(begins, 157), 1_500), GardenLeg(listOf(begins, 157), 1_500), GardenLeg(listOf(begins - 16, 157), 1_500)),
            things = listOf(GardenProp("pile", listOf(begins + 10, 157), sheet = "pile")),
        ),
    )
    /** The column of the room in the middle of the buddy, by the two works that hang there. */
    private fun ComposeUiTest.inRoom(): Float = 4 * PART + 10 + 64 * (middle("it").x - left("work.w8")) / (left("work.w9") - left("work.w8"))

    /** Where it is, and the row of its feet, in each frame from now on in which it is in there: until some seconds after it was first where its way begins. */
    private fun ComposeUiTest.frames(): List<Pair<Float, Float>> {
        val all = mutableListOf<Pair<Float, Float>>()
        var been = 0
        val end = System.nanoTime() + 60_000_000_000
        while (been < 300) {
            check(System.nanoTime() < end) { "it has not been there: $all" }
            mainClock.advanceTimeByFrame()
            if (!there("it") || !there("work.w8") || !there("work.w9")) { Thread.sleep(3); continue }
            all += inRoom() to feet("it") / PX
            if (been > 0 || abs(all.last().first - begins) < 1) been++
        }
        return all
    }

    @Test
    fun `in a room it is on its way from the first moment on, and not on its rug`() = runComposeUiTest {
        houses = listOf("library")
        at(setsUp)
        show()
        val all = frames()
        assertTrue(all.all { (x) -> x in begins - 18f..begins + 2f }, "$all")
        assertTrue(all.any { (x) -> x < begins - 14 }, "to and fro: $all")
    }

    @Test
    fun `whoever is in there with it as that begins sees it go to where its way begins`() = runComposeUiTest {
        houses = listOf("library")
        at(null)
        show()
        intoLibrary()
        watch(9_000, "it is in there with them") { there("it") && inView("it") }
        // The garden hears that it is at that now, and not a frame has gone by since.
        at(setsUp)
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.garden!!.busy != setsUp) { check(System.nanoTime() < end) { "nobody has heard of it" }; Thread.sleep(3) }
        val all = frames()
        all.zipWithNext { (x, y), (atX, atY) -> assertTrue(abs(atX - x) < 3 && abs(atY - y) < 3, "from $x, $y to $atX, $atY: ${all.map { it.first.toInt() }.distinct()}") }
    }

    @Test
    fun `what lies there in pieces of which the same is to be said is one thing to press`() = runComposeUiTest {
        val (pots, heap) = "Its pots, in a row. They are full of rain." to "A heap of leaves, quite flat in the middle."
        leaves = listOf(165, 180, 195).mapIndexed { n, x -> GardenLeft("pot$n", listOf(x, 154), says = pots, sheet = "pot") } + GardenLeft("heap", listOf(110, 154), says = heap, sheet = "heap")
        at(null)
        show()
        until("all of that") { (0..2).all { there("lies.pot$it") } && there("lies.heap") }
        settle()
        assertEquals(listOf("left.pot0", "left.heap"), tags("left."))
        // All of them are in it, from the first to the last.
        val all = node("left.pot0").fetchSemanticsNode().boundsInRoot
        for (n in 0..2) assertTrue(middle("lies.pot$n") in all, "$n: ${middle("lies.pot$n")} $all")
        assertFalse(middle("lies.heap") in all)
        tap("left.pot0")
        until("what those are") { says(pots) }
        tap("left.heap")
        until("what that is") { says(heap) && !says(pots) }
    }
    private fun ComposeUiTest.tags(of: String) = onAllNodes(SemanticsMatcher(of) { it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith("$GARDEN_TAG.$of") == true }, useUnmergedTree = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix("$GARDEN_TAG.") }

    @Test
    fun `whoever comes too late finds what it has left there, and a press says what that is`() = runComposeUiTest {
        val words = "A heap of leaves, quite flat in the middle."
        leaves = listOf(GardenLeft("heap", listOf(270, 154), says = words, sheet = "heap"), GardenLeft("books", listOf(4 * PART + 40, 154), room = "library", says = "A tower of books.", sheet = "books"))
        houses = listOf("library")
        at(null)
        show()
        until("what it has left") { there("lies.heap") }
        assertFalse(there("lies.books"), "that is in its library")
        press(Key.MoveEnd)
        until("in view") { inView("lies.heap") }
        assertFalse(says(words))
        tap("left.heap")
        until("what that is") { says(words) }
        // By the next day it has cleared that away.
        leaves = leaves.drop(1)
        hears("it is gone") { !there("lies.heap") && visit.card == null }
        tap("library")
        until("in the house") { there("room") }
        until("what lies there") { there("lies.books") }
    }
}
