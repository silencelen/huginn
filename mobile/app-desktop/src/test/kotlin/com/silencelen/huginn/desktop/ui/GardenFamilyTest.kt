package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.click
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyEgg
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenGuest
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The life of the family out in the garden: the egg that rests beside its parent, how that one hands over to its child,
 * a flower for each day and those that come by, and what is up the ladder in a house.
 */
@OptIn(ExperimentalTestApi::class)
class GardenFamilyTest : GardenRig() {
    private val held = Color(0xFF20E0E0)
    private val lamp = Color(0xFFE01020)

    // ------------------------------------------------------------ the egg

    private fun resting(until: Long = 1_766_540_000_000, reads: Boolean = false) {
        egg = listOf(180, 152)
        buddy.value = there.copy(
            egg = eggSheet,
            view = there.view!!.copy(egg = BuddyEgg(1, until), canHatch = false, buddy = there.view!!.buddy!!.copy(stage = "elder", mood = BuddyMood(pose = if (reads) "reading" else "idle", mood = "content", settled = reads))),
        )
    }

    /** Whether something is written over the egg at 180. The egg says the same itself, so that no reader finds it twice: only an eye sees this one. */
    private fun ComposeUiTest.sign() = colour(spot(180, 152 - 32 + 2) - Offset(0f, 3f)) == Color(0xFFFFFAF0)

    @Test
    fun `an egg that rests lies in its blanket, and a touch lights its lamp and says when it can hatch`() = runComposeUiTest {
        // It sits with the egg: where it goes for a walk is by chance, and it could step in front of that.
        resting(reads = true)
        show()
        until("its blanket") { there("cosy") }
        node("egg").fetchSemanticsNode().config.let { assertTrue("An egg is resting. It can hatch" in "$it", "$it") }
        val blanket = middle("egg").copy(y = feet("egg") - 2 * PX)
        val head = Offset(middle("cosy").x, node("cosy").fetchSemanticsNode().positionInRoot.y + 2 * PX)
        assertEquals(held, colour(blanket), "it is under it, or before its foot")
        assertNotEquals(lamp, colour(head))
        // A finger is gone again afterwards; a cursor stays where it is.
        node("egg").performTouchInput { click() }
        settle()
        assertEquals(lamp, colour(head), "the lamp")
        assertEquals(0, hatches)
        assertTrue(sign(), "when it can")
        pass(7_000)
        assertFalse(sign(), "only for a moment")
        assertNotEquals(lamp, colour(head), "only for a moment")
        // Whoever has a cursor on it is told for as long as that.
        node("egg").performMouseInput { moveTo(center) }
        pass(9_000)
        assertTrue(sign(), "as long as it is pointed at")
    }

    @Test
    fun `one that can hatch does so at a touch`() = runComposeUiTest {
        egg = listOf(180, 152)
        buddy.value = there.copy(egg = eggSheet, view = there.view!!.copy(egg = BuddyEgg(1, 2), canHatch = true))
        show()
        node("egg").assertContentDescriptionEquals("An egg is waiting")
        tap("egg")
        assertEquals(1, hatches)
    }

    @Test
    fun `whoever sits with it tells it now and then of a work, in a cloud over its head`() = runComposeUiTest {
        resting(reads = true)
        stories = listOf("w1", "w2")
        // Where the server has it sit while an egg lies there.
        show()
        until("a cloud") { pass(500); there("tale") }
        assertTrue(abs(middle("tale").x - middle("it").x) <= 2 * PX && feet("tale") < middle("it").y, "over its head: ${feet("tale")} ${middle("it")}")
        assertEquals(listOf("/v1/buddy/sheet"), asked.filter { it.startsWith("/v1/buddy/sheet") }.distinct())
        watch(9_000, "it is over") { !there("tale") }
        watch(16_000, "the next one") { there("tale") }
        // It is told of nothing while nobody sits there.
        buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(buddy = buddy.value.view!!.buddy!!.copy(mood = BuddyMood(pose = "idle"))))
        settle()
        assertFalse(there("tale"))
    }

    // ------------------------------------------------------------ hand over

    private val climbs get() = asked.count { it == "/v1/garden/elders/2/home" }

    @Test
    fun `an old one leads its child to the tree and climbs to its nest, and is petted there from then on`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        node("old").assertContentDescriptionEquals("Tavupath")
        assertFalse(there("elder2"), "its nest is empty")
        assertTrue(there("elder1"))
        assertEquals(185f, column("old"), 1f)
        assertEquals(0, climbs)

        // They go to the tree, the old one first, and whoever looks goes along.
        var closest = 1_000f
        var high = 0f
        val ground = feet("old")
        watch(40_000, "it is up there", {
            if (there("old")) {
                closest = minOf(closest, abs(column("old") - column("it")))
                high = maxOf(high, ground - feet("old"))
                assertTrue(middle("it").x in 0f..WIDE.toFloat() || middle("old").x in 0f..WIDE.toFloat(), "one of them is in view")
            }
        }) { !there("old") }
        assertTrue(closest <= 16f, "they held each other: $closest")
        assertTrue(high >= 40 * PX, "it climbed: $high")
        assertEquals(ground, feet("it"), 12f * PX, "its child is down there still")
        until("the server is told") { climbs == 1 }
        assertTrue(there("elder2"), "it sits in its nest now")
        // And its child goes back to the houses.
        watch(15_000, "home again") { column("it") > 170f }
        pass(3_000)
        assertEquals(1, climbs, "once")
        assertFalse(there("old"))
    }

    @Test
    fun `the garden opens where an old one waits to say goodbye, wherever its child likes it best`() = runComposeUiTest {
        stand = listOf(40, 154)
        egg = listOf(215, 152)
        show()
        until("the garden") { there("it") }
        assertFalse(middle("silo").x < WIDE, "they are at the other end of it")
        // They look at something else, and when they come back its egg has hatched.
        open = false
        settle()
        handover = 2
        learns("the news") { keeper.state.value.let { it.garden?.handover == 2 && it.parent != null } }
        open = true
        until("the old one") { there("old") }
        val old = middle("old").x
        assertTrue(old in 0f..WIDE.toFloat() && middle("it").x in old..old + 40 * PX, "both are in view: $old ${middle("it")}")
        watch(40_000, "it is up there") { !there("old") }
        until("the server is told") { climbs == 1 }
    }

    @Test
    fun `it has an idea only after that`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        show()
        until("the old one") { there("old") }
        watch(40_000, "it is up there", { assertEquals(null, visit.card) }) { !there("old") }
        // Down there its child dances still.
        pass(3_000)
        assertEquals(null, visit.card)
        watch(15_000, "its card") { visit.card == GardenCard.Idea(7) }
    }

    @Test
    fun `whoever pulls the garden a little to the side while they go is taken along again, and sees it climb`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        watch(6_000, "they are on their way") { column("old") < 178f }
        val was = left("silo")
        pull(20)
        pass(100)
        assertTrue(left("silo") < was - 10 * PX && inView("old"), "it is pulled, and shows them still: $was ${left("silo")} ${middle("old")}")
        val ground = feet("old")
        var high = 0f
        watch(30_000, "it is up there", { if (there("old") && inView("old")) high = maxOf(high, ground - feet("old")) }) { !there("old") }
        assertTrue(high >= 40 * PX, "they have seen it climb: $high")
        until("the server is told") { climbs == 1 }
    }

    @Test
    fun `pulled on to where they stood and the houses are, only its child comes back there`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        watch(9_000, "they are on their way") { column("old") < 170f }
        pull(58)
        pass(100)
        val was = left("silo")
        assertTrue(140 - was / PX in 150f..184f, "the place where it stood is in view, and the tree is not: $was")
        watch(45_000, "its child is back", { if (there("old")) assertEquals(was, left("silo"), "they are not taken away from what they look at") }) { !there("old") && inView("it") }
        until("the server is told") { climbs == 1 }
        pass(5_000)
        assertFalse(there("old"))
    }

    @Test
    fun `in a view with no room for both it is the old one they go along with`() = runComposeUiTest {
        size = DpSize(120.dp, TALL.dp)
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        watch(40_000, "it is up there", { if (there("old")) assertTrue(inView("old"), "${middle("old")}") }) { !there("old") }
        until("the server is told") { climbs == 1 }
    }

    @Test
    fun `behind a card nobody says goodbye, and once that is closed they do`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        runOnUiThread { visit.show(GardenCard.Diary) }
        settle()
        assertTrue(node("card").fetchSemanticsNode().positionInRoot.y < feet("old") - 10 * PX, "it covers them: ${node("card").fetchSemanticsNode().positionInRoot} ${feet("old")}")
        pass(40_000)
        assertEquals(0, climbs)
        assertTrue(there("old"))
        tap("card.close")
        watch(40_000, "it is up there") { !there("old") }
        until("the server is told") { climbs == 1 }
    }

    /** They have gone along to the foot of the tree, from where nobody sees any more where the old one waited. Then something comes between, and is over again. */
    private fun ComposeUiTest.comesBetween(what: () -> Unit, over: () -> Unit) {
        egg = listOf(215, 152)
        handover = 2
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        show()
        until("the old one") { there("old") }
        watch(15_000, "they are at the tree") { column("old") < 122f }
        assertTrue(visit.watches)
        what()
        pass(4_000)
        assertFalse(visit.watches, "it has been stopped")
        assertEquals(0, climbs)
        over()
        var high = 0f
        watch(45_000, "it is up there", { if (there("old") && inView("old")) high = maxOf(high, node("old").fetchSemanticsNode().positionInRoot.y.let { at -> feetOfOld - at }) }) { climbs == 1 }
        assertTrue(high >= 40 * PX, "they have seen it climb: $high")
        watch(30_000, "and then it has its idea") { visit.card == GardenCard.Idea(7) }
    }
    /** Where the head of an old one is that stands in the grass. */
    private val ComposeUiTest.feetOfOld get() = (154 - 31 - 40) * PX.toFloat()

    @Test
    fun `whoever opens a card at the tree is taken back to where they begin anew once that is closed`() = runComposeUiTest {
        comesBetween({ tap("silo") }) { runOnUiThread { visit.back() } }
    }

    @Test
    fun `so is whoever has gone into a house`() = runComposeUiTest {
        comesBetween({ runOnUiThread { visit.goInto("library") }; until("the library") { there("room") } }) { runOnUiThread { visit.back() } }
    }

    @Test
    fun `and whose window has another size, or has shown nothing for a while`() = runComposeUiTest {
        comesBetween({ playing.value = false; size = DpSize(WIDE.dp - 30.dp, TALL.dp) }) { playing.value = true }
    }

    /** Another size of the window is another view of the garden, and what goes on in it begins anew. */
    private fun resized(to: List<DpSize>) = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        watch(15_000, "they are at the tree") { column("old") < 122f }
        for (it in to) { size = it; pass(48) }
        var high = 0f
        watch(60_000, "it is up there", { if (there("old") && inView("old")) high = maxOf(high, feet("it") - feet("old")) }) { climbs == 1 }
        assertTrue(high >= 40 * PX, "they have seen it climb: $high")
    }

    @Test
    fun `whose window only gets narrower`() = resized(listOf(DpSize(330.dp, TALL.dp)))

    @Test
    fun `or wider`() = resized(listOf(DpSize(400.dp, TALL.dp)))

    @Test
    fun `or lower`() = resized(listOf(DpSize(WIDE.dp, 440.dp)))

    @Test
    fun `or is pulled at its edge for a while`() = resized(List(30) { DpSize((WIDE - 2 * it).dp, TALL.dp) })

    @Test
    fun `whoever was called away from one is taken to the next one all the same`() = runComposeUiTest {
        val (then, now) = listOf(2, 3).map { there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(generation = it))) }
        youngest = 2
        egg = listOf(215, 152)
        handover = 1
        buddy.value = then
        show()
        until("the old one") { there("old") }
        watch(15_000, "they are at the tree") { column("old") < 122f }
        playing.value = false
        pass(3_000)
        playing.value = true
        watch(60_000, "it is up there") { !there("old") && !visit.watches }
        // They look at the other end of the garden, and there its child sleeps, when that one's child hatches.
        buddy.value = then.copy(view = then.view!!.copy(buddy = then.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        press(Key.MoveEnd)
        pass(4_000)
        youngest = 3
        handover = 2
        keeper.look()
        buddy.value = now
        until("the next old one") { there("old") }
        until("that they are taken there") { inView("old") }
        watch(40_000, "it is up there") { climbs == 1 }
    }

    @Test
    fun `and in the morning whoever was called away in the evening`() = runComposeUiTest {
        egg = listOf(110, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        watch(9_000, "it has begun") { visit.watches }
        playing.value = false
        night = true
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        keeper.look()
        until("it is night") { keeper.state.value.land?.night == true }
        playing.value = true
        pass(2_000)
        press(Key.MoveEnd)
        pass(3_000)
        assertFalse(inView("old"), "by night they all sleep")
        night = false
        buddy.value = there
        keeper.look()
        until("it is day") { keeper.state.value.land?.night == false }
        until("the old one") { inView("old") }
    }

    @Test
    fun `whoever has gone away from them by themselves stays there`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        watch(6_000, "they are on their way") { column("old") < 178f }
        // To the other end of the garden, past where they are going: nobody sees them any more.
        press(Key.MoveEnd)
        press(Key.MoveHome)
        pass(100)
        runOnUiThread { visit.show(GardenCard.Home) }
        pass(3_000)
        val was = left("silo")
        runOnUiThread { visit.close() }
        pass(6_000)
        assertEquals(was, left("silo"), "nobody takes them anywhere")
    }

    @Test
    fun `what somebody comes to with the keyboard stays in view while they go`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        watch(9_000, "they are on their way") { column("old") < 170f }
        node("silo").performSemanticsAction(SemanticsActions.RequestFocus)
        onNodeWithTag(GARDEN_TAG).performKeyInput { pressKey(Key.Tab) }
        settle()
        val focused = { onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().single().let { it.positionInRoot.x + it.size.width / 2f } }
        val was = focused()
        assertTrue(was in 0f..size.width.value, "it is in view: $was")
        pass(6_000)
        assertEquals(was, focused(), 1f)
    }

    @Test
    fun `whoever is there when the night is over is taken to an old one that waits`() = runComposeUiTest {
        egg = listOf(110, 152)
        handover = 2
        night = true
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        show()
        until("the old one") { there("old") }
        press(Key.MoveEnd)
        assertFalse(inView("old"))
        pass(3_000)
        assertFalse(inView("old"), "by night they all sleep")
        night = false
        keeper.look()
        until("it is day") { keeper.state.value.land?.night == false }
        until("the old one") { inView("old") }
    }

    @Test
    fun `a card goes with what it is about, and leaves room for the next`() = runComposeUiTest {
        home = listOf(GardenThing("lantern", "a lantern", "2025-12-22", generation = 1, by = "Wauvimi", placed = true))
        show()
        runOnUiThread { visit.show(GardenCard.Thing("lantern")) }
        settle()
        assertTrue(there("card.close"))
        home = emptyList()
        keeper.look()
        until("it is gone") { visit.card == null }
        assertFalse(there("card"))
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        settle()
        assertEquals(GardenCard.Idea(7), visit.card)
    }

    @Test
    fun `a step back in the first moment of a question does not put it away`() = runComposeUiTest {
        show()
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        watch(2_000, "its card") { there("card") }
        pass(100)
        runOnUiThread { assertTrue(visit.back()) }
        settle()
        assertEquals(GardenCard.Idea(7), visit.card, "nobody has read that yet")
        runOnUiThread { assertTrue(visit.back()) }
        settle()
        assertEquals(null, visit.card)
    }

    @Test
    fun `a letter longer than its card is read to its end with the keyboard`() = runComposeUiTest {
        size = DpSize(300.dp, 400.dp)
        letters = 1.6f
        letter = mapOf(1 to List(12) { "The lamp by the silo is yours now, and so is the pond." }.joinToString(" ") + " Be well.")
        show()
        press(Key.MoveHome)
        val was = left("silo")
        tap("elder1")
        val foot = { node("card.letter").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height } }
        val edge = node("card").fetchSemanticsNode().let { it.positionInRoot.y + it.size.height }
        val first = foot()
        assertTrue(first > edge + 50, "it goes on under the edge: $first $edge")
        press(Key.DirectionDown)
        assertTrue(foot() < first - 20, "a little further: $first ${foot()}")
        repeat(12) { press(Key.PageDown) }
        assertTrue(foot() <= edge, "its end is there: ${foot()} $edge")
        assertEquals(was, left("silo"), "and the garden has stayed where it was")
        repeat(14) { press(Key.PageUp) }
        assertEquals(first, foot(), 1f)
    }

    @Test
    fun `a card that leaves them in view stops nobody`() = runComposeUiTest {
        // There is room for all of the land, and for the card of one that has a book under that.
        size = DpSize(WIDE.dp, 600.dp)
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        runOnUiThread { visit.show(GardenCard.Elder(2)) }
        settle()
        assertTrue(there("card"))
        watch(40_000, "it is up there") { !there("old") }
        until("the server is told") { climbs == 1 }
        assertEquals(GardenCard.Elder(2), visit.card)
    }

    @Test
    fun `nor does a window that has been made larger meanwhile`() = runComposeUiTest {
        egg = listOf(215, 152)
        show()
        size = DpSize(WIDE.dp, 900.dp)
        settle()
        handover = 2
        keeper.look()
        until("the old one") { there("old") }
        watch(40_000, "it is up there") { !there("old") }
        until("the server is told") { climbs == 1 }
    }

    @Test
    fun `they are taken to an old one that has to wait once, and again the next time they come to the garden`() = runComposeUiTest {
        // At the other end of it than the houses. Its child sleeps.
        egg = listOf(110, 152)
        handover = 2
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        show()
        until("the old one") { there("old") }
        assertTrue(inView("old"))
        intoLibrary()
        runOnUiThread { visit.back() }
        until("the garden again") { there("old") }
        assertTrue(inView("library") && !inView("old"), "they are where they went in: ${middle("library")} ${middle("old")}")
        pass(3_000)
        assertFalse(inView("old"))
        open = false
        settle()
        open = true
        until("the next time") { there("old") }
        assertTrue(inView("old"), "${middle("old")}")
    }

    @Test
    fun `what an old one wrote to its child is on its card`() = runComposeUiTest {
        letter = mapOf(1 to "Dear child, the lamp is yours now.")
        show()
        press(Key.MoveHome)
        tap("elder1")
        node("card.name").assertTextEquals("Wauvimi, the first")
        onNodeWithText("Its letter to Tavupath").fetchSemanticsNode()
        node("card.letter").assertTextEquals("Dear child, the lamp is yours now.")
        tap("card.close")
        tap("elder2")
        node("card.name").assertTextEquals("Tavupath, the second")
        assertFalse(there("card.letter"))
    }

    @Test
    fun `it is petted while it waits, and nobody goes anywhere while its child sleeps`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        show()
        until("the old one") { there("old") }
        pass(6_000)
        assertEquals(185f, column("old"), 1f)
        tap("old")
        assertEquals(GardenCard.Elder(2), visit.card)
        assertEquals(0, climbs)
    }

    @Test
    fun `where nothing moves it sits in its nest at once`() = runComposeUiTest {
        egg = listOf(215, 152)
        handover = 2
        show(moves = false)
        until("the server is told") { climbs == 1 }
        settle()
        assertTrue(there("elder2") && !there("old"))
    }

    @Test
    fun `out of its egg comes the child, and its parent is still where it was`() = runComposeUiTest {
        egg = listOf(215, 152)
        youngest = 2
        buddy.value = there.copy(egg = eggSheet, view = there.view!!.copy(egg = BuddyEgg(1, 2), canHatch = true, buddy = there.view!!.buddy!!.copy(generation = 2, name = "Tavupath")))
        show()
        until("its blanket") { there("cosy") }
        val was = column("it")
        // It opens: the server has the child by then, and the garden has not heard of that yet.
        buddy.value = there.copy(act = BuddyAct(1, BuddyClips.HATCHING, eggSheet))
        pass(1_000)
        assertTrue(there("old") && there("cosy"), "it is there while the egg opens, with the blanket")
        assertEquals(WIDE / 2f, middle("cosy").x, 30f * PX, "they look at the egg now")
        assertEquals(was, column("old"), 1f)
        assertFalse(there("it"))
        youngest = 3
        handover = 2
        buddy.value = there
        keeper.look()
        until("the child") { there("it") }
        assertTrue(there("old"))
        assertEquals(WIDE / 2f, middle("old").x, 60f * PX, "and now at the one that waits for its child")
        assertFalse(there("elder2"))
        until("it is up there") { pass(1_000); climbs == 1 }
    }

    /** It opens before their eyes, with its parent wherever that is. */
    private fun ComposeUiTest.hatchedHere() {
        egg = listOf(215, 152)
        youngest = 2
        buddy.value = there.copy(egg = eggSheet, view = there.view!!.copy(egg = BuddyEgg(1, 2), canHatch = true, buddy = there.view!!.buddy!!.copy(generation = 2, name = "Tavupath")))
    }
    private fun ComposeUiTest.hatches() {
        buddy.value = there.copy(act = BuddyAct(1, BuddyClips.HATCHING, eggSheet))
        pass(1_000)
        youngest = 3
        handover = 2
        trip = null
        buddy.value = there
        keeper.look()
        until("the child") { there("it") }
    }

    @Test
    fun `one that was by the sea as its egg hatched is at the tree for its child all the same`() = runComposeUiTest {
        hatchedHere()
        far = true
        trip = fires
        show()
        hatches()
        assertTrue(column("old") < 300, "${column("old")}")
        until("it is up there") { pass(1_000); climbs == 1 }
    }

    @Test
    fun `nor does it matter how far it has gone with them`() = runComposeUiTest {
        hatchedHere()
        far = true
        // As far as it is in the real one: over a shorter way they are at the tree soon enough in any case.
        long = 2_385
        roams = listOf(0, 2_384)
        show()
        press(Key.MoveEnd)
        until("it has come along") { pass(500); column("it") > 2_200 }
        hatches()
        until("it is up there") { pass(1_000); climbs == 1 }
    }

    @Test
    fun `whoever has seen it hatch is taken to what there is to be seen after that as well`() = runComposeUiTest {
        hatchedHere()
        far = true
        show()
        hatches()
        until("it is up there") { pass(1_000); climbs == 1 }
        press(Key.MoveEnd)
        pass(3_000)
        years = 1
        keeper.look()
        until("there is a cake") { there("cake.now") }
        // To the middle of all who are at that, and not to where its egg was, at 215, nor to where the young one stands by then.
        watch(12_000, "all of it begins") { there("guest1") && there("guest2") }
        assertEquals(cake.first.toFloat(), 140 + (WIDE / 2f - left("silo")) / PX, 25f)
        watch(20_000, "it is cut") { there("cake.cut") }
    }

    // ------------------------------------------------------------ its days

    private val fortnight = (0..9).map { GardenDay("2025-12-${14 + it}", if (it == 9) null else "busy", turns = 3.0 + it) }

    @Test
    fun `a flower tells of its day, and one goes from there to the day before and the next`() = runComposeUiTest {
        days = fortnight
        show()
        // The fifth is at column 130 and row 160, 9 columns wide and 12 rows high.
        val at = spot(134, 165)
        assertEquals(Color(0xFFC06030), colour(at))
        // In the corner of the meadow, which nothing lies on.
        val meadow = Offset(2f, TALL - 2f)
        val before = colour(meadow)
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(at); up() }
        settle()
        assertEquals(GardenCard.Day("2025-12-18"), visit.card)
        node("card.name").assertTextEquals("Thursday 18 December")
        node("card.words").assertTextEquals("A busy day")
        node("card.text").assertTextEquals("Claude answered 7 times.")
        assertTrue(colour(meadow).luminance() < before.luminance() / 2, "it is dark out there")
        fun marked(day: String) = node("flower.$day").fetchSemanticsNode().let { assertTrue(it.positionInRoot.x >= 0f && it.positionInRoot.x + it.size.width <= WIDE && it.size.width == 9 * PX, "it is marked, and in view: ${it.positionInRoot}") }
        marked("2025-12-18")
        node("card.previous").performClick()
        settle()
        node("card.name").assertTextEquals("Wednesday 17 December")
        // As far back as it goes, and the garden goes along with it.
        repeat(6) { node("card.previous").performClick(); settle() }
        node("card.name").assertTextEquals("Sunday 14 December")
        marked("2025-12-14")
        assertFalse(there("flower.2025-12-18"), "the one they read of, and no other")
        repeat(9) { node("card.next").performClick(); settle() }
        node("card.words").assertTextEquals("Today, so far")
        node("card.next").performClick()
        settle()
        node("card.name").assertTextEquals("Tuesday 23 December")
    }

    @Test
    fun `beside the flowers is only grass, and a drag over them is a walk`() = runComposeUiTest {
        days = fortnight
        show()
        val first = left("silo")
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(spot(134, 180)); up() }
        settle()
        assertEquals(null, visit.card)
        onNodeWithTag(GARDEN_TAG).performTouchInput { down(spot(134, 165)); repeat(9) { moveBy(Offset(-6f * PX, 0f)) }; up() }
        settle()
        assertEquals(null, visit.card)
        assertTrue(left("silo") < first - 10 * PX, "they have walked on")
    }

    @Test
    fun `whoever has no hand for a flower finds its days in the bubbles round it`() = runComposeUiTest {
        days = fortnight
        show()
        tap("silo")
        bubbles("things", "diary")
        assertEquals(GardenCard.Diary, visit.card)
    }

    // ------------------------------------------------------------ guests

    @Test
    fun `those that come by are there, and go about`() = runComposeUiTest {
        guests = listOf(GardenGuest("bee", 120, 130), GardenGuest("snail", 170, 165))
        show()
        until("the guests") { there("guests") }
        val seen = mutableSetOf<Int>()
        fun row(y: Int) = spot(0, y).y.let { at -> (0 until WIDE / PX).filter { colour(Offset(it * PX + 1f, at)) == held } }
        repeat(6) { row(162).let { at -> assertEquals(10, at.size, "$at"); seen += at.first() }; pass(1_000) }
        assertTrue(seen.size >= 4, "a snail does get on: $seen")
        assertTrue(seen.max() - seen.min() <= 8, "slowly: $seen")
    }

    // ------------------------------------------------------------ the attic

    @Test
    fun `a ladder leads up to the attic, and one step back down again`() = runComposeUiTest {
        above = 2
        show()
        intoLibrary()
        assertFalse(there("work.w3"), "that one is upstairs")
        press(Key.MoveHome)
        until("the ladder") { there("ladder") }
        node("ladder").assertContentDescriptionEquals("Up to the attic")
        tap("ladder")
        until("the attic") { there("work.w3") }
        assertEquals("library-attic", visit.house)
        node("ladder").assertContentDescriptionEquals("Down to the library")
        press(Key.MoveHome)
        assertTrue(there("work.w0"))
        runOnUiThread { assertTrue(visit.back()) }
        until("the library again") { onAllNodesWithContentDescription("Up to the attic").fetchSemanticsNodes().isNotEmpty() }
        node("ladder").assertContentDescriptionEquals("Up to the attic")
        runOnUiThread { assertTrue(visit.back()) }
        settle()
        assertEquals(null, visit.house)
        assertTrue(there("silo"))
    }

    @Test
    fun `from one work to the one before goes up the ladder, and back down again`() = runComposeUiTest {
        above = 2
        show()
        intoLibrary()
        press(Key.MoveHome)
        press(Key.DirectionRight)
        until("the eldest down here") { there("work.w4") }
        tap("work.w4")
        until("its words") { there("card.text") }
        node("card.previous").performClick()
        until("the one before") { there("work.w3") }
        assertEquals("library-attic" to GardenCard.Work("w3", "Work 3", "Wauvimi", 1), visit.house to visit.card)
        node("card.name").assertTextEquals("Work 3")
        node("card.next").performClick()
        until("down again") { there("work.w4") }
        assertEquals("library", visit.house)
        node("card.name").assertTextEquals("Work 4")
    }

    @Test
    fun `however wide the view is, a room begins with its ladder, and what is new is shown down there`() = runComposeUiTest {
        above = 2
        news = mapOf("w9" to true)
        size = size.copy(width = 900.dp)
        show()
        intoLibrary()
        assertTrue(there("work.w9") && there("new.w9"))
        press(Key.MoveHome)
        until("the ladder") { there("ladder") }
        tap("ladder")
        until("the attic") { there("work.w3") }
        assertFalse(there("new.w9"))
        assertFalse(there("work.w4"))
    }
}
