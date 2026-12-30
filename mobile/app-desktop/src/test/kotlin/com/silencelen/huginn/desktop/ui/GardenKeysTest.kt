package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.data.GardenToy
import com.silencelen.huginn.data.GardenWith
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred

/**
 * Who has the keyboard once what had it here has gone by itself: the garden, so that its arrows go along it still. And who
 * keeps it, whatever happens there: whoever writes somewhere else in the window.
 */
@OptIn(ExperimentalTestApi::class)
class GardenKeysTest : GardenRig() {
    /** Null: nobody. */
    private fun ComposeUiTest.who(): String? =
        onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { it.config.getOrNull(SemanticsProperties.TestTag) ?: "one without a name" }?.removePrefix("$GARDEN_TAG.")

    private fun ComposeUiTest.on(what: String) {
        settle()
        node(what).requestFocus()
        pass(100)
        check(who() == what) { "it is at ${who()} and not at $what" }
    }

    /** What [has] the keyboard has it, and [key] goes along the garden: they are not at its end on that side. */
    private fun ComposeUiTest.goesAlong(key: Key = Key.DirectionRight, has: String = GARDEN_TAG) {
        assertEquals(has, who())
        val was = left("silo")
        press(key)
        assertTrue(left("silo") != was, "with $key")
    }

    private fun mood(pose: String) { buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = pose, mood = "content", energy = 64)))) }

    private fun isGone(moves: Boolean) = runComposeUiTest {
        home = listOf(GardenThing("lantern", "a lantern", "2025-12-22", generation = 1, by = "Wauvimi", placed = true))
        show(moves)
        runOnUiThread { visit.show(GardenCard.Thing("lantern")) }
        on("card.close")
        home = emptyList()
        learns("it is gone") { keeper.state.value.garden!!.home.isEmpty() }
        assertEquals(null, visit.card)
        goesAlong()
    }

    @Test
    fun `what they read of is gone, and its card with it`() = isGone(moves = true)

    @Test
    fun `and so where nothing moves`() = isGone(moves = false)

    @Test
    fun `an old one comes down for a party`() = runComposeUiTest {
        show()
        on("elder2")
        party = "grown"
        learns("a party") { keeper.state.value.garden!!.party != null }
        watch(30_000, "it comes down") { there("guest2") }
        settle()
        goesAlong()
    }

    @Test
    fun `an old one that waited for its child sets off with it`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        mood("asleep")
        show()
        until("it waits") { there("old") }
        on("old")
        buddy.value = there
        watch(60_000, "it is up in its nest") { !there("old") }
        pass(1_000)
        goesAlong()
    }

    /** It has the keyboard as it packs, and goes all the way to the door of its hut, and they with it. */
    private fun ComposeUiTest.leaves(look: () -> Unit = {}) {
        far = true
        show()
        on("it")
        trip = packs
        learns("it packs") { keeper.state.value.garden!!.outing != null }
        watch(120_000, "it has left", look) { keeper.state.value.garden!!.outing!!.isOut }
    }

    @Test
    fun `the buddy leaves for its trip, and nobody here knows where it is until the server says so`() = runComposeUiTest {
        val slow = CompletableDeferred<Unit>().also { hears = it }
        leaves()
        until("it is seen no more") { !there("it") }
        pass(3_000)
        assertTrue(!there("it"))
        goesAlong(Key.DirectionLeft)
        slow.complete(Unit)
        until("the server says where it is") { keeper.state.value.garden!!.outing!!.at != null && there("it") }
        pass(3_000)
        goesAlong(Key.DirectionLeft)
    }

    @Test
    fun `where the server has said so by the next frame it never goes, and has it still by its fire`() = runComposeUiTest {
        skips = { it.garden?.outing?.run { isOut && at == null } == true }
        val seen = { assertTrue(there("it"), "it is there all the time") }
        leaves(seen)
        watch(9_000, "it is by its fire", seen) { abs(column("it") - fires.at!!.first()) < 2 }
        settle()
        assertTrue(inView("it"))
        goesAlong(Key.DirectionLeft, has = "it")
    }

    @Test
    fun `it has flown its kite, and is at something else`() = runComposeUiTest {
        far = true
        trip = fires.copy(
            does = "kite", things = listOf(GardenWith("flying", listOf(772, 100), held = true, sheet = "flying")), wind = 1,
            games = listOf(GardenToy("kite", at = listOf(760, 154), roam = listOf(660, 840), sheets = mapOf("kite" to "kite"))),
        )
        show()
        keeper.look()
        until("its kite") { there("flying") && keeper.state.value.ready(GardenGame.Kind.KITE) != null }
        on("flying")
        trip = fires
        learns("it is at something else") { keeper.state.value.garden!!.outing!!.does == fires.does }
        pass(3_000)
        assertTrue(!there("flying"))
        goesAlong(Key.DirectionLeft)
    }

    @Test
    fun `the first answer takes them to where it is, and they were at something at home by then`() = runComposeUiTest {
        far = true
        roamsThere = listOf(600, 860)
        show()
        open = false
        settle()
        trip = fires
        down = true
        open = true
        until("the page") { there("silo") }
        repeat(3) { onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Tab) }; pass(60) }
        check(who() != GARDEN_TAG && who() != null)
        down = false
        keeper.look()
        until("the answer") { keeper.state.value.garden!!.outing?.isOut == true }
        pass(1_500)
        assertTrue(inView("it"))
        goesAlong(Key.DirectionLeft)
    }

    // ------------------------------------------------------------ at a door

    @Test
    fun `whoever is out again before its door is all open goes along the garden, and can take a picture of it`() = runComposeUiTest {
        show()
        press(Key.MoveEnd)
        tap("library")
        until("its room") { there("room") }
        runOnUiThread { visit.leave() }
        pass(1_400)
        // By now that is all here: the door opens at once.
        node("library").performClick()
        watch(3_000, "the door opens") { there("room") }
        pass(100)
        runOnUiThread { visit.leave() }
        pass(1_400)
        goesAlong(Key.DirectionLeft)
        node("camera").performClick()
        until("a picture") { there("print") }
    }

    @Test
    fun `a door that opens leaves it with whoever writes over the garden`() = runComposeUiTest {
        doors = false
        show()
        press(Key.MoveEnd)
        node("library").performClick()
        settle()
        writes = true
        settle()
        assertTrue(writes())
        doors = true
        keeper.look()
        until("its room") { there("room") }
        assertTrue(writes())
    }

    @Test
    fun `and so does its hut, where they are taken in as it sleeps there`() = runComposeUiTest {
        far = true
        show()
        open = false
        settle()
        trip = sleeps
        mood("asleep")
        down = true
        open = true
        until("the page") { there("silo") }
        writes = true
        settle()
        assertTrue(writes())
        down = false
        keeper.look()
        until("its room") { there("room") }
        assertTrue(writes())
    }

    @Test
    fun `whoever goes into a house, and out of it by something beside the garden, has it there`() = runComposeUiTest {
        show()
        intoLibrary()
        writes = true
        settle()
        assertTrue(writes())
        runOnUiThread { visit.leave() }
        settle()
        goesAlong(Key.DirectionLeft)
    }
}
