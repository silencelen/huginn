package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyWork
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.DoorWay
import com.silencelen.huginn.ui.TuneBar
import com.silencelen.huginn.ui.TunePlayer
import com.silencelen.huginn.ui.TuneRun
import com.silencelen.huginn.ui.TuneSound
import com.silencelen.huginn.ui.TuneVoice
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** The garden and its rooms, as somebody finds them ([GardenRig]). */
@OptIn(ExperimentalTestApi::class)
class GardenPageTest : GardenRig() {
    // ---------------------------------------------------- outside

    @Test
    fun `it opens where the buddy stands, and what can be touched is right where it is painted`() {
        for (way in LayoutDirection.entries) runComposeUiTest {
            visit = visits()
            show(way = way)
            // Column 150 is in the middle of the view.
            assertEquals(140f * PX - (150 * PX - WIDE / 2), left("silo"), "$way")
            assertTrue(abs(middle("it").x - WIDE / 2) <= PX, "$way: the buddy is at ${middle("it")}")
            until("the picture") { thing(colour(middle("silo"))) }
            // At its left edge as well, and not one pixel before that.
            val (edge, y) = left("silo") to middle("silo").y
            assertTrue(thing(colour(Offset(edge, y))))
            assertFalse(thing(colour(Offset(edge - 1, y))))
            press(Key.MoveHome)
            assertEquals(20f * PX, left("elder1"), "$way")
            assertTrue(thing(colour(Offset(left("elder1") + 1, node("elder1").fetchSemanticsNode().positionInRoot.y + 1))))
            node("elder1").assertContentDescriptionEquals("Wauvimi, the first")
        }
    }

    @Test
    fun `one goes along by finger, wheel and keys, and the buddy comes along`() = runComposeUiTest {
        show()
        val at = left("silo")
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(center); scroll(1f) }
        settle()
        assertEquals(at - 96, left("silo"), "a notch of the wheel")
        onNodeWithTag(GARDEN_TAG).performTouchInput { swipe(Offset(100f, 60f), Offset(200f, 60f), durationMillis = 400) }
        settle()
        assertTrue(left("silo") > at - 40, "the finger has taken it back to the right: ${left("silo")}")
        press(Key.MoveEnd)
        assertEquals(300f * PX - WIDE, 140f * PX - left("silo"), "the far end is at the edge")
        val coming = middle("it").x
        assertTrue(coming < WIDE / 2 - 60, "it has not had the time to come: $coming")
        press(Key.DirectionLeft)
        assertEquals(300f * PX - WIDE - WIDE * 0.4f, 140f * PX - left("silo"), 1f, "an arrow key")
        press(Key.MoveEnd)
        assertTrue(middle("it").x > coming, "it is on its way: ${middle("it")}")
        pass(12_000)
        // It has come, and may have taken a few steps to either side since then: all of its picture is in the view.
        val half = 16f * PX
        assertTrue(middle("it").x in half..WIDE - half, "it has come along: ${middle("it")}")
        // Whatever has the keyboard, the arrows go along, and that something is gone does not end it.
        runOnUiThread { visit.show(GardenCard.Diary) }
        settle()
        tap("card.close")
        assertFalse(there("card"))
        press(Key.DirectionLeft)
        assertEquals(300f * PX - WIDE - WIDE * 0.4f, 140f * PX - left("silo"), 1f, "after a card")
    }

    @Test
    fun `under a finger nothing has the keyboard, and a key that is pressed gives it to the garden`() = runComposeUiTest {
        show(atDesk = false)
        tap("elder2")
        tap("card.close")
        onNodeWithTag(GARDEN_TAG).assertIsNotFocused()
        // This one says that there are keys.
        press(Key.Tab)
        onNodeWithTag(GARDEN_TAG).assertIsFocused()
        press(Key.MoveEnd)
        assertEquals(300f * PX - WIDE, 140f * PX - left("silo"))
    }

    @Test
    fun `nobody stands in the dark while the meadow is being painted`() = runComposeUiTest {
        scope.launch { keeper.followWhile(flowOf(true)) }
        mainClock.autoAdvance = false
        until("the garden") { keeper.state.value.let { it.land != null && it.elders.size == 2 } }
        // Painted on a thread that has something else to do first.
        val busy = CountDownLatch(1)
        val threads = Runtime.getRuntime().availableProcessors().coerceAtLeast(64)
        repeat(threads) { scope.launch(Dispatchers.Default) { busy.await() } }
        try {
            page(moves = true, way = LayoutDirection.Ltr, atDesk = true)
            settle()
            assertFalse(there("it") || there("silo") || there("elder1"))
        } finally { busy.countDown() }
        until("the picture") { there("it") }
        assertTrue(there("silo") && there("elder1"))
        assertTrue(thing(colour(middle("silo"))))
    }

    @Test
    fun `an elder answers a hand, and says who it was`() = runComposeUiTest {
        show()
        press(Key.MoveHome)
        tap("elder2")
        node("card.name").assertTextEquals("Tavupath, the second")
        assertTrue(node("card.words").fetchSemanticsNode().config.toString().contains("8 works"))
        assertEquals(0, pets, "that is the living one's")
        tap("card.close")
        assertFalse(there("card"))
        assertEquals(20f * PX, left("elder1"), "and it is where it was")
    }

    @Test
    fun `the silo and the buddy have what can be done with it round it, and a tap on the buddy pets it as well`() = runComposeUiTest {
        show()
        node("silo").assertContentDescriptionEquals("The silo, where Skaii lives")
        node("it").performClick()
        settle()
        assertEquals(1 to GardenCard.Home, pets to visit.card)
        assertTrue(visit.back())
        settle()
        assertFalse(there("card"))
        // The silo's own place: the buddy is in front of its middle.
        node("silo").performMouseInput { moveTo(Offset(2f, 2f)); press(); release() }
        settle()
        assertEquals(GardenCard.Home, visit.card)
        onNodeWithText("Skaii is", substring = true).assertExists()
        assertTrue("treat" in round(), "${round()}")
        assertEquals(1, pets, "that is no hand on it")
        assertTrue(visit.back())
        settle()
        assertFalse(there("card"))
        assertFalse(visit.back(), "there is nothing further back")
    }

    @Test
    fun `a bubble stands out from the garden behind it`() = runComposeUiTest {
        show()
        val before = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        bubbles("more")
        val after = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        for (id in round()) bubble(id).fetchSemanticsNode().let { node ->
            // All along two lines through it there is something of it that is seen against what was there: on each side its rim, and what is in it.
            val (left, y) = node.positionInRoot.x.toInt() to (node.positionInRoot.y + 30).toInt()
            val middle = left + node.size.width / 2
            for ((of, line) in listOf("rim on the left" to (middle - 33..middle - 22), "inside" to (middle - 14..middle + 14), "rim on the right" to (middle + 22..middle + 33))) {
                val most = line.maxOf { x -> listOf(y, y + 4).maxOf { contrast(before[x, it], after[x, it]) } }
                assertTrue(most >= 1.5f, "$id, its $of: $most")
            }
        }
    }

    @Test
    fun `an egg lies where the picture says, and who comes out of it sets off from there`() = runComposeUiTest {
        egg = listOf(110, 154)
        buddy.value = there.copy(view = there.view!!.copy(canHatch = true), egg = eggSheet)
        show()
        val lies = 110f * PX - (150 * PX - WIDE / 2)
        assertEquals(lies, middle("egg").x, PX.toFloat())
        tap("egg")
        assertEquals(1, hatches)
        // It opens: nobody but the egg is there, and it stays where it is when the server's next picture has none.
        egg = emptyList()
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(name = "Murrel", generation = 4)), act = BuddyAct(1, BuddyClips.HATCHING, eggSheet))
        mainClock.advanceTimeBy(100)
        until("the next picture") { keeper.state.value.land!!.egg.isEmpty() || buddy.value.act == null }
        assertTrue(there("egg") && buddy.value.act != null)
        assertFalse(there("it"))
        assertEquals(lies, middle("egg").x, PX.toFloat())
        while (buddy.value.act != null) mainClock.advanceTimeByFrame()
        pass(400)
        assertFalse(there("egg"))
        assertEquals(lies, middle("it").x, 2f * PX, "it is where its egg was")
    }

    @Test
    fun `an egg that opens when nobody knows where it lay opens where the buddy stands`() = runComposeUiTest {
        buddy.value = there.copy(act = BuddyAct(1, BuddyClips.HATCHING, eggSheet))
        show()
        assertEquals(WIDE / 2f, middle("egg").x, PX.toFloat())
        while (buddy.value.act != null) mainClock.advanceTimeByFrame()
        pass(400)
        assertEquals(WIDE / 2f, middle("it").x, 2f * PX)
    }

    @Test
    fun `in a window of another size one is at the same place`() = runComposeUiTest {
        show()
        onNodeWithTag(GARDEN_TAG).performMouseInput { moveTo(center); scroll(1f) }
        settle()
        // Column 182 is in the middle now.
        size = DpSize(480.dp, 600.dp)
        settle()
        assertEquals(140f * PX - (182 * PX - 240), left("silo"))
        size = DpSize(WIDE.dp, TALL.dp)
        settle()
        assertEquals(140f * PX - (182 * PX - 180), left("silo"))
    }

    @Test
    fun `where nothing is to move, the buddy is simply where one looks`() = runComposeUiTest {
        show(moves = false)
        press(Key.MoveEnd)
        val at = middle("it")
        assertTrue(at.x > 0 && at.x < WIDE, "$at")
        pass(8_000)
        assertEquals(at, middle("it"))
    }

    // ---------------------------------------------------- in a room

    @Test
    fun `a door opens at the newest work, and outside one is where one was`() = runComposeUiTest {
        show()
        press(Key.MoveEnd)
        val outside = left("library")
        assertEquals(emptyList(), asked.filter { "sheet " in it }, "no room is fetched before somebody goes in")
        intoLibrary()
        assertEquals("library", visit.house)
        assertFalse(there("library"), "the garden is outside")
        assertTrue(left("work.w9") > 0 && left("work.w9") + 40 * PX <= WIDE, "${left("work.w9")}")
        until("the picture") { thing(colour(middle("work.w9"))) }
        // What is in view, and what is beside that.
        assertEquals(setOf("4", "3"), asked.filter { "sheet " in it }.map { it.substringAfterLast(' ') }.toSet())
        assertTrue(middle("it").x in 0f..WIDE.toFloat(), "it has come in as well")
        assertTrue(visit.back())
        settle()
        assertNull(visit.house)
        assertEquals(outside, left("library"))
    }

    @Test
    fun `from the card one goes to the next work, and the wall goes along`() = runComposeUiTest {
        show()
        intoLibrary()
        tap("work.w9")
        until("the work") { onAllNodesWithTag("$GARDEN_TAG.card.text").fetchSemanticsNodes().isNotEmpty() }
        node("card.name").assertTextEquals("Work 9")
        node("card.text").assertTextEquals("The words of 9.")
        node("card.next").assertIsNotEnabled()
        node("card.previous").assertIsEnabled()
        assertEquals("Work 9", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
        for (n in 8 downTo 6) {
            // The key does what the button does while a work is close.
            if (n % 2 == 0) tap("card.previous") else press(Key.DirectionLeft)
            until("work $n") { runCatching { node("card.text").assertTextEquals("The words of $n.") }.isSuccess }
            node("card.name").assertTextEquals("Work $n")
            assertEquals("Work $n", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
            until("it to be in view") { there("work.w$n") && left("work.w$n") >= 0 && left("work.w$n") + 40 * PX <= WIDE }
        }
        press(Key.DirectionRight)
        until("work 7") { runCatching { node("card.text").assertTextEquals("The words of 7.") }.isSuccess }
        // One step back closes the card, the next one leaves the house.
        assertTrue(visit.back())
        settle()
        assertFalse(there("card"))
        assertEquals("library", visit.house)
        val at = left("work.w7")
        press(Key.DirectionLeft)
        assertEquals(at + WIDE * 0.4f, left("work.w7"), 1f, "without a card the key goes along again")
    }

    @Test
    fun `a work is gone to from anywhere, however far away it hangs`() = runComposeUiTest {
        show()
        runOnUiThread { visit.goTo(BuddyWork("w1", "text", "Work 1", "library"), "f") }
        settle()
        node("card.name").assertTextEquals("Work 1")
        until("it to be close and in view") {
            runCatching { node("card.text").assertTextEquals("The words of 1.") }.isSuccess && there("work.w1") && left("work.w1") >= 0 && left("work.w1") + 40 * PX <= WIDE
        }
        assertEquals("library", visit.house)
    }

    @Test
    fun `a door opens onto something, and until then one stands before it`() = runComposeUiTest {
        show()
        press(Key.MoveEnd)
        doors = false
        node("library").performClick()
        // As close as they come. They do not stand there for long.
        pass(DoorWay.NEAR_MS)
        assertEquals("library", visit.house, "the way back is there at once")
        assertTrue(there("silo") && thing(colour(Offset(middle("library").x, 4f))), "the garden is still there, and they are close to that house")
        until("it to be asked for") { "/v1/buddy/sheet 4" in asked }
        assertFalse(there("room"))
        // Somebody thinks better of it, and then goes in after all.
        assertTrue(visit.back())
        settle()
        assertNull(visit.house)
        doors = true
        settle()
        assertFalse(there("room"))
        tap("library")
        until("the room") { there("work.w9") }
        assertFalse(there("silo"))
        assertTrue(thing(colour(middle("work.w9"))), "it was painted before the door opened")
    }

    // ---------------------------------------------------- a tune

    /** Plays nothing, and says it has been heard as far as the test wants. */
    private class Player : TunePlayer {
        val played = CopyOnWriteArrayList<ShortArray>()
        @Volatile var heard: Int? = 0
        @Volatile var stopped = 0
        @Volatile var works = true
        /** Until it is open nothing begins. */
        @Volatile var opens = CountDownLatch(0)

        override fun play(samples: ShortArray): TuneRun? {
            opens.await()
            if (!works) return null
            played += samples
            val n = played.size
            var over = false
            return object : TuneRun {
                override fun heard() = if (over || n < played.size) null else heard
                override fun stop() { if (!over) stopped++; over = true }
            }
        }

        fun at(sixteenth: Int) { heard = ((sixteenth + 0.5) * TuneSound.STEP * TuneSound.RATE).toInt() }
    }

    private fun ComposeUiTest.intoHall(player: TunePlayer) {
        houses = listOf("library", "music-hall")
        visit = visits(player)
        show()
        runOnUiThread { visit.goInto("music-hall") }
        until("its tunes") { there("work.t1") }
    }

    private fun ComposeUiTest.listenSays(what: String) { onNodeWithTag("$GARDEN_TAG.card.listen").assertContentDescriptionEquals(what) }

    /** The colour in the middle of what a tune's place says of its [note], [up] rows above it. */
    private fun ComposeUiTest.note(tune: Int, note: Int, up: Int = 0): Color {
        val (x, y, wide) = hall(0).places[tune].notes[note]
        val place = hall(0).places[tune]
        val at = node("work.t$tune").fetchSemanticsNode().positionInRoot
        return colour(Offset(at.x + (x - place.x + wide / 2f) * PX, at.y + (y - place.y - up + 0.5f) * PX))
    }

    /** Some of the pixels of its notes. */
    private fun ComposeUiTest.score() = node("card.score").captureToImage().toPixelMap().let { all -> List(all.width * all.height / 7) { all[it * 7 % all.width, it * 7 / all.width] } }

    @Test
    fun `a tune is heard from its card, lights up on the wall note by note, and the buddy dances`() = runComposeUiTest {
        val player = Player()
        // The longest note there is: it goes on for as long as the buddy is watched here.
        lasts = 64
        intoHall(player)
        val rug = middle("it").x
        tap("work.t1")
        until("the tune") { there("card.listen") }
        listenSays("Listen")
        tap("card.close")
        // The first note of the other one is out of view: the wall has gone along to this one.
        assertEquals(List(3) { true }, listOf(note(0, 1), note(1, 0), note(1, 1)).map(::thing), "as they are painted")
        tap("work.t1")
        until("the tune") { there("card.score") }
        val quiet = score()
        player.at(1)
        tap("card.listen")
        until("it to be on") { visit.tunes!!.beat == 1 }
        listenSays("Stop")
        assertEquals(TuneSound.samples(listOf(TuneBar(0, 4, 60), TuneBar(8, lasts, 64)), TuneVoice.FLUTE).toList(), player.played.single().toList())
        settle()
        assertNotEquals(quiet, score(), "its notes say how far it is")
        // Without the card it goes on. On the wall the first of its notes is heard and stands out, the second one waits its turn, and the other tune is as it was.
        tap("card.close")
        assertEquals("t1", visit.tunes!!.on)
        val (first, second) = Color(0xFFE2544C) to Color(0xFF3F86B8)
        assertEquals(first, note(1, 0, up = 2))
        assertTrue(note(1, 1).let { it != second && !thing(it) }, "${note(1, 1)}")
        assertTrue(thing(note(0, 1)))
        player.at(9)
        until("the second") { visit.tunes!!.beat == 9 }
        assertTrue(thing(note(1, 0)), "what has been heard is as it is painted")
        assertEquals(second, note(1, 1, up = 2))
        val seen = mutableSetOf<Int>()
        repeat(80) { pass(100); seen += middle("it").x.toInt() }
        assertTrue(seen.min() < rug - 20 * PX && seen.max() > rug + 20 * PX, "it goes to and fro about $rug: ${seen.min()} to ${seen.max()}")
        player.heard = null
        until("its end") { visit.tunes!!.on == null }
        assertTrue(thing(note(1, 1)) && thing(note(1, 0)))
        pass(5_000)
        // From which side it comes back depends on where it was: it may look the other way now, and its middle is a column over.
        assertEquals(rug, middle("it").x, 1f * PX, "and it is back on its rug")
    }

    @Test
    fun `a tune ends with the hall, with the garden, and when another one begins`() = runComposeUiTest {
        val player = Player()
        intoHall(player)
        fun listen(n: Int) {
            runOnUiThread { visit.show(GardenCard.Work("t$n")) }
            until("tune $n") { runCatching { node("card.name").assertTextEquals("Tune $n") }.isSuccess && there("card.listen") }
            tap("card.listen")
            until("it to be on") { visit.tunes!!.beat >= 0 && visit.tunes!!.on == "t$n" }
        }
        listen(1)
        listen(0)
        assertEquals(2 to 1, player.played.size to player.stopped, "the first has made room for the second")
        // The same button stops it again.
        tap("card.listen")
        until("silence") { player.stopped == 2 }
        assertNull(visit.tunes!!.on)
        listen(1)
        runOnUiThread { visit.close() }
        settle()
        assertEquals(2, player.stopped)
        assertTrue(visit.back())
        settle()
        until("silence outside") { player.stopped == 3 && visit.tunes!!.on == null }
        assertNull(visit.house)
    }

    @Test
    fun `whoever has had enough before a tune begins hears nothing of it, and a device without sound says so`() = runComposeUiTest {
        val player = Player()
        player.opens = CountDownLatch(1)
        intoHall(player)
        tap("work.t0")
        until("the tune") { there("card.listen") }
        tap("card.listen")
        assertEquals("t0", visit.tunes!!.on)
        tap("card.listen")
        assertNull(visit.tunes!!.on)
        player.opens.countDown()
        until("what has begun to be ended") { player.played.size == 1 && player.stopped == 1 }
        assertNull(visit.tunes!!.on)
        assertFalse(there("card.silent"))
        player.works = false
        tap("card.listen")
        until("a word about it") { there("card.silent") }
        assertNull(visit.tunes!!.on)
        listenSays("Listen")
    }

    // ---------------------------------------------------- the server

    @Test
    fun `the same server by another address leaves one where one is, and another server's garden begins outside`() = runComposeUiTest {
        show()
        intoLibrary()
        press(Key.DirectionLeft)
        keeper.look()
        until("the garden to be read again") { keeper.state.value.reads == 2 }
        val at = left("work.w9")
        buddy.value = BuddyState()
        until("nothing to be known") { keeper.state.value.garden == null }
        assertFalse(there("work.w9"))
        buddy.value = there
        until("the room again") { there("work.w9") }
        assertEquals(at, left("work.w9"))
        buddy.value = there.copy(view = there.view!!.copy(family = "another"))
        until("the garden") { there("silo") }
        assertNull(visit.house)
        assertEquals(140f * PX - (150 * PX - WIDE / 2), left("silo"), "and in the middle of that")
    }

    @Test
    fun `a house that is gone is left, and one that cannot be asked about stays`() = runComposeUiTest {
        show()
        intoLibrary()
        down = true
        keeper.look()
        until("no answer") { keeper.state.value.away }
        assertEquals("library", visit.house)
        assertTrue(there("work.w9"))
        // A work nobody has seen yet: it says so, and comes once it can.
        tap("work.w8")
        pass(2_000)
        onNodeWithText("This server has not answered yet").assertExists()
        node("card.name").assertTextEquals("Work 8")
        down = false
        pass(4_000)
        until("the work") { runCatching { node("card.text").assertTextEquals("The words of 8.") }.isSuccess }
        houses = emptyList()
        keeper.look()
        until("the house to be gone") { visit.house == null }
        assertTrue(there("silo"))
        assertFalse(there("library"))
        assertTrue(there("card"), "what they were reading they can read out here")
    }

    /** How well one of these is seen on the other: 1 is not at all, and 21 black on white. */
    private fun contrast(a: Color, b: Color): Float { val (less, more) = listOf(a.luminance(), b.luminance()).sorted(); return (more + 0.05f) / (less + 0.05f) }
}
