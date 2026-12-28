package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyKeeper
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenThing
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.buddy.BUDDY_ASKS_TAG
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.buddyVerbs
import kotlinx.coroutines.launch
import java.util.concurrent.CountDownLatch
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the buddy decides by itself, as it is seen in the garden: what it brings home, what is on its mind, what it asks, and its diary. */
@OptIn(ExperimentalTestApi::class)
class GardenMindTest : GardenRig() {
    private val told get() = asked.filter { it.startsWith("/v1/garden/things/") }.map { it.removePrefix("/v1/garden/things/") }
    private val lantern = GardenThing("lantern", "a lantern", "2025-12-22", generation = 1, by = "Wauvimi")
    private val held = Color(0xFF20E0E0)

    private fun ComposeUiTest.awaits(ms: Long, what: String, look: () -> Unit = {}, done: () -> Boolean) {
        val end = mainClock.currentTime + ms
        while (!done()) { check(mainClock.currentTime < end) { "waited $ms ms for $what" }; Thread.sleep(1); mainClock.advanceTimeByFrame(); look() }
    }
    private fun mood(how: (BuddyMood) -> BuddyMood) {
        val its = there.view!!.buddy!!
        buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(buddy = its.copy(mood = how(its.mood!!))))
    }
    private fun has(idea: Long?) { buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(idea = idea?.let { BuddyIdea(it, 5, "I would like to paint our house by night.", "snack") })) }

    /** The pixel its foot stands on, in the middle of that. */
    private fun ComposeUiTest.atCorner(): Offset {
        val put = node("put.lantern").fetchSemanticsNode()
        return put.positionInRoot + Offset(5.5f * PX, 7.5f * PX)
    }

    // ------------------------------------------------------------ what it has found

    @Test
    fun `what it has found it takes to its corner, puts it down there, and it can be looked at`() = runComposeUiTest {
        home = listOf(lantern)
        show()
        until("what it holds") { there("held") }
        assertFalse(there("put.lantern") || there("thing.lantern"))
        // The server does not hear of it for a while: it stands there all the same.
        down = true
        awaits(14_000, "it is there") { there("put.lantern") }
        assertFalse(there("held"), "it is not in two places")
        // So long as it stands before it, its shadow is on that.
        pass(3_000)
        val foot = atCorner()
        assertTrue(middle("it").x > foot.x + 40, "it has gone aside: ${middle("it")}, $foot")
        assertEquals(held, colour(foot))
        // It stands on the row and column the server has said, and stays there when the picture has it: it is never gone.
        down = false
        keeper.look()
        awaits(10_000, "the server knows, and its picture", { assertNotEquals(Color(0xFF208040), colour(foot), "there is only grass") }) { home.single().placed && there("thing.lantern") }
        settle()
        val heard = told.size
        assertFalse(there("put.lantern"), "nor in two pictures")
        node("thing.lantern").fetchSemanticsNode().let { assertEquals(foot, it.positionInRoot + Offset(5.5f * PX, 7.5f * PX)) }
        pass(2_000)
        assertEquals(heard, told.size, "nobody has to be told again")

        node("thing.lantern").assertContentDescriptionEquals("A lantern")
        tap("thing.lantern")
        node("card.name").assertTextEquals("A lantern")
        node("card.words").assertTextEquals("Wauvimi brought it home on Monday 22 December")
    }

    @Test
    fun `it lies there for as long as the picture with it takes to be painted`() = runComposeUiTest {
        home = listOf(lantern)
        show()
        until("what it holds") { there("held") }
        down = true
        awaits(14_000, "it is there") { there("put.lantern") }
        pass(3_000)
        val foot = atCorner()
        val before = keeper.state.value.land
        down = false
        keeper.look()
        // From the moment that picture has come the machine has no time for it.
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.land === before) { check(System.nanoTime() < end) { "it does not come" }; Thread.sleep(1) }
        val busy = CountDownLatch(1)
        repeat(Runtime.getRuntime().availableProcessors() + 2) { scope.launch { busy.await() } }
        try {
            repeat(30) { mainClock.advanceTimeByFrame(); assertEquals(held, colour(foot), "after $it frames") }
        } finally { busy.countDown() }
        awaits(10_000, "it is painted", { assertNotEquals(Color(0xFF208040), colour(foot), "there is only grass") }) { !there("put.lantern") }
        assertTrue(thing(colour(foot)))
    }

    private fun keeps(how: (BuddyMood) -> BuddyMood) = runComposeUiTest {
        home = listOf(lantern)
        mood(how)
        show()
        pass(3_000)
        assertEquals(emptyList(), told)
        assertFalse(there("held") || there("put.lantern"))
        mood { it }
        until("it sets off") { there("held") }
    }
    @Test fun `at night it keeps it until it is up again`() = keeps { it.copy(pose = "asleep") }
    @Test fun `so it does while it has a sign to hold up`() = keeps { it.copy(sign = 2) }

    @Test
    fun `where nothing moves it stands there already`() = runComposeUiTest {
        home = listOf(lantern)
        show(moves = false)
        until("it is there") { told == listOf("lantern/placed") && there("thing.lantern") }
        assertFalse(there("held"))
    }

    // ------------------------------------------------------------ what is on its mind

    /** When a cloud came and went, in ms from when the garden was there. */
    private fun ComposeUiTest.clouds(ms: Long): List<Pair<Long, Boolean>> {
        val began = mainClock.currentTime
        val out = mutableListOf<Pair<Long, Boolean>>()
        while (mainClock.currentTime < began + ms) {
            Thread.sleep(1); mainClock.advanceTimeByFrame()
            val on = there("tale")
            if (on != (out.lastOrNull()?.second == true)) out += mainClock.currentTime - began to on
        }
        return out
    }

    @Test
    fun `now and then something on its mind is seen over its head, one thing after the other`() = runComposeUiTest {
        thoughts = listOf("moon", "house")
        show()
        val seen = clouds(24_000)
        assertEquals(listOf(true, false, true, false), seen.take(4).map { it.second }, "$seen")
        assertTrue(seen[1].first - seen[0].first in 3_800..5_000 && seen[2].first - seen[1].first in 11_000..13_500, "$seen")
        assertEquals(listOf("thought moon", "thought house"), asked.filter { it.startsWith("thought") }, "each is asked for once")
    }

    @Test
    fun `its cloud is over its head wherever it goes`() = runComposeUiTest {
        thoughts = listOf("moon")
        show()
        var least = Float.MAX_VALUE; var most = 0f; var seen = 0
        repeat(1_600) {
            Thread.sleep(1); mainClock.advanceTimeByFrame()
            if (there("tale")) {
                seen++
                val (cloud, it) = middle("tale") to middle("it")
                assertTrue(abs(cloud.x - it.x) <= 2 * PX && cloud.y < it.y - 20 * PX, "$cloud over $it")
                least = minOf(least, it.x); most = maxOf(most, it.x)
            }
        }
        assertTrue(seen > 100, "$seen")
    }

    private fun nothing(what: () -> Unit) = runComposeUiTest {
        thoughts = listOf("moon")
        what()
        show()
        assertEquals(emptyList(), clouds(9_000))
    }
    @Test fun `asleep it has none`() = nothing { mood { it.copy(pose = "asleep") } }
    @Test fun `nor with its sign up`() = nothing { mood { it.copy(sign = 2) } }

    @Test
    fun `it thinks of nothing while somebody pets it, or while it takes something out`() = runComposeUiTest {
        thoughts = listOf("moon")
        show()
        awaits(6_000, "a cloud") { there("tale") }
        pass(500)
        buddy.value = buddy.value.copy(act = BuddyAct(1, BuddyClips.PETTED, buddy.value.sheet!!))
        pass(400)
        assertFalse(there("tale"))
        buddy.value = buddy.value.copy(act = null)
        awaits(6_000, "another") { there("tale") }
        home = listOf(lantern)
        keeper.look()
        until("what it holds") { there("held") }
        assertFalse(there("tale"))
    }

    @Test
    fun `nor while they are told of something out there`() = runComposeUiTest {
        thoughts = listOf("moon")
        show()
        runOnUiThread { visit.show(GardenCard.Elder(1)) }
        assertEquals(emptyList(), clouds(9_000))
        assertEquals(GardenCard.Elder(1), visit.card)
        runOnUiThread { visit.close() }
        awaits(6_000, "a cloud") { there("tale") }
    }

    @Test
    fun `no name is written over its cloud`() = runComposeUiTest {
        thoughts = listOf("moon")
        stand = listOf(90, 154)
        show()
        val (first, second) = keeper.state.value.garden!!.family.sortedBy { it.generation }.map { it.name }
        until("their names") { there("sign.$first") && there("sign.$second") }
        awaits(6_000, "a cloud") { there("tale") }
        pass(500)
        assertFalse(there("sign.$second"), "the one whose nest is over it")
        assertTrue(there("sign.$first"), "the other one is too far off for that")
        awaits(6_000, "it is gone") { !there("tale") }
        pass(500)
        assertTrue(there("sign.$second") && there("sign.$first"))
    }

    // ------------------------------------------------------------ what it would like to do

    private fun ComposeUiTest.asks(what: String) = onNodeWithTag("$BUDDY_ASKS_TAG.$what", useUnmergedTree = true)
    /** What Escape does, and the way back of a phone. */
    private fun ComposeUiTest.back() { runOnUiThread { visit.back() }; settle() }
    private fun ComposeUiTest.answer(what: String) { asks(what).performClick(); settle() }

    @Test
    fun `it asks by itself over its head, and is answered once`() = runComposeUiTest {
        has(7)
        show()
        until("its card") { visit.card == GardenCard.Idea(7) }
        asks("words").assertTextEquals("I would like to paint our house by night.")
        answer("go")
        // It is over once the server has heard that: until then the question is where it was.
        assertEquals(listOf(true) to GardenCard.Idea(7), answers.toList() to visit.card)
        has(null)
        settle()
        assertNull(visit.card)
        has(8)
        until("the next one") { visit.card == GardenCard.Idea(8) }
        answer("notNow")
        assertEquals(listOf(true, false) to null, answers.toList() to visit.card)
        pass(1_000)
        assertFalse(there("card"))
    }

    @Test
    fun `put away it does not come up again, and one of the bubbles round it asks still`() = runComposeUiTest {
        has(7)
        show()
        until("its card") { visit.card == GardenCard.Idea(7) }
        back()
        intoLibrary()
        runOnUiThread { visit.back() }
        pass(2_000)
        assertNull(visit.card)
        assertEquals(emptyList(), answers.toList())
        bubbles("asks")
        asks("words").assertTextEquals("I would like to paint our house by night.")
        pass(700)
        answer("notNow")
        assertEquals(listOf(false), answers.toList())
    }

    @Test
    fun `answered by way of the silo it does not come up again`() = runComposeUiTest {
        show()
        tap("silo")
        has(7)
        pass(1_000)
        assertFalse("asks" in round(), "nothing comes to those that are up")
        // The next time it is with them, before it comes up by itself.
        visit.close()
        tap("silo")
        bubbles("asks")
        pass(700)
        answer("notNow")
        pass(1_000)
        assertEquals(listOf(false) to null, answers.toList() to visit.card)
    }

    @Test
    fun `a press that comes in the moment its card does was meant for something else`() = runComposeUiTest {
        show()
        has(7)
        awaits(2_000, "its card") { there("card") }
        pass(300)
        asks("go").performClick()
        back()
        assertEquals(emptyList<Boolean>() to GardenCard.Idea(7), answers.toList() to visit.card)
        answer("go")
        assertEquals(listOf(true) to GardenCard.Idea(7), answers.toList() to visit.card)
        back()
        assertNull(visit.card)
    }

    @Test
    fun `whoever goes back from what a larger one takes finds the question where it was`() = runComposeUiTest {
        val large = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint the whole family.", "feast"), warnings = mapOf("feast" to "This feast uses Opus time."))
        buddy.value = there.copy(view = large)
        verbs = { buddyVerbs(BuddyKeeper(HuginnClient({ "" }, { "" }), "desktop") { 0 }, large, act = { answers += true }) }
        show()
        until("its card") { visit.card == GardenCard.Idea(7) }
        answer("go")
        onNodeWithText("This feast uses Opus time.").fetchSemanticsNode()
        onNodeWithText("Back").performClick()
        settle()
        assertEquals(emptyList<Boolean>() to GardenCard.Idea(7), answers.toList() to visit.card)
        asks("words").assertTextEquals("I would like to paint the whole family.")
        answer("notNow")
        assertEquals(listOf(true) to null, answers.toList() to visit.card, "a no costs nothing")
    }

    @Test
    fun `answered by the keyboard by way of the silo, the garden has that then`() = runComposeUiTest {
        has(7)
        show()
        until("its card") { visit.card == GardenCard.Idea(7) }
        // By key all the way: a hand has the keyboard nowhere.
        press(Key.Tab)
        runOnUiThread { visit.show(GardenCard.Home) }
        settle()
        bubble("asks").requestFocus()
        bubble("asks").performKeyInput { pressKey(Key.Enter) }
        settle()
        pass(700)
        asks("notNow").requestFocus()
        asks("notNow").performKeyInput { pressKey(Key.Enter) }
        settle()
        assertEquals(listOf(false), answers.toList())
        // The server has heard it, and there is nothing to answer any more.
        has(null)
        settle()
        assertNull(visit.card)
        onNodeWithTag(GARDEN_TAG).assertIsFocused()
    }

    @Test
    fun `whoever writes somewhere else goes on writing when its card comes and goes by itself`() = runComposeUiTest {
        beside = { BasicTextField("", {}, Modifier.testTag("words")) }
        show()
        onNodeWithTag("words").requestFocus()
        has(7)
        until("its card") { visit.card == GardenCard.Idea(7) }
        has(null)
        settle()
        assertNull(visit.card)
        onNodeWithTag("words").assertIsFocused()
        // Whoever closes a card is in the garden.
        has(8)
        until("the next one") { visit.card == GardenCard.Idea(8) }
        back()
        onNodeWithTag(GARDEN_TAG).assertIsFocused()
    }

    @Test
    fun `however large the letters are, its question can be answered`() = runComposeUiTest {
        size = DpSize(360.dp, 640.dp)
        letters = 2f
        val long = "I would like to write a long letter to all those who ever lived here, and to hang it up in the library beside the door."
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, long, "snack")))
        show()
        until("its card") { visit.card == GardenCard.Idea(7) }
        val card = node("card").fetchSemanticsNode().boundsInRoot
        for (what in listOf("go", "notNow")) asks(what).fetchSemanticsNode().let { assertTrue(it.positionInRoot.y + it.size.height <= card.bottom, "$what: ${it.positionInRoot} ${it.size} in $card") }
        assertTrue(SemanticsProperties.LiveRegion in asks("words").fetchSemanticsNode().config, "whoever does not see it come is told")
        answer("notNow")
        assertEquals(listOf(false), answers.toList())
    }

    @Test
    fun `it waits until nothing else is open, and for whoever is in a house`() = runComposeUiTest {
        show()
        tap("silo")
        has(7)
        settle()
        assertEquals(GardenCard.Home, visit.card)
        runOnUiThread { visit.close() }
        settle()
        assertEquals(GardenCard.Idea(7), visit.card)
        // Whatever they touch comes first.
        runOnUiThread { visit.show(GardenCard.Elder(1)) }
        settle()
        assertEquals(GardenCard.Elder(1), visit.card)
        tap("card.close")
        assertEquals(GardenCard.Idea(7), visit.card)
        // In a window as small as this one its words are before the door.
        node("library").performSemanticsAction(SemanticsActions.OnClick)
        until("its room") { there("room") }
        assertNull(visit.card)
        runOnUiThread { visit.back() }
        settle()
        assertEquals(GardenCard.Idea(7), visit.card)
        // Somebody has answered it elsewhere.
        has(null)
        settle()
        assertNull(visit.card)
        assertEquals(emptyList(), answers.toList())
    }

    @Test
    fun `where its words are hidden it asks nothing`() = runComposeUiTest {
        talks = false
        has(7)
        show()
        pass(1_500)
        assertNull(visit.card)
        tap("silo")
        assertTrue(round().isNotEmpty() && "asks" !in round(), "${round()}")
        assertTrue(onAllNodesWithTag(BUDDY_ASKS_TAG, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        runOnUiThread { visit.close() }
        talks = true
        settle()
        assertEquals(GardenCard.Idea(7), visit.card)
        talks = false
        settle()
        assertNull(visit.card)
    }

    @Test
    fun `asleep, or told to be quiet, it does not ask by itself`() = runComposeUiTest {
        has(7)
        mood { it.copy(pose = "asleep") }
        show()
        pass(1_500)
        assertNull(visit.card)
        mood { it }
        settle()
        assertEquals(GardenCard.Idea(7), visit.card)
        buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(hush = BuddyHush(5)))
        settle()
        assertNull(visit.card)
        // Whoever looks in finds it there.
        tap("silo")
        bubbles("asks")
        pass(1_000)
        asks("words").assertTextEquals("I would like to paint our house by night.")
        // Until there is nothing to answer any more.
        has(null)
        settle()
        assertNull(visit.card)
    }

    // ------------------------------------------------------------ its diary

    private val book = (6..23).map { GardenDay("2025-12-%02d".format(it), kind = if (it == 23) null else if (it % 3 == 0) "busy" else "calm", turns = 3.0, line = if (it % 2 == 0) "What it wrote on the $it." else null) }
    private fun ComposeUiTest.row(day: Int) = node("card.diary.2025-12-%02d".format(day))
    private fun ComposeUiTest.top(day: Int) = row(day).fetchSemanticsNode().positionInRoot.y
    /** Between the upper and the lower edge of its paper. */
    private fun ComposeUiTest.seen(day: Int): Boolean {
        val card = node("card.paper").fetchSemanticsNode()
        return top(day) > card.positionInRoot.y + 50 && top(day) < card.positionInRoot.y + card.size.height - 20
    }
    private fun ComposeUiTest.says(day: Int): String = row(day).fetchSemanticsNode().children.joinToString(" / ") { n -> n.config[SemanticsProperties.Text].joinToString { it.text } }

    @Test
    fun `its diary opens at the last day, and a day leads to its card and back to the same place`() = runComposeUiTest {
        days = book
        show()
        runOnUiThread { visit.read() }
        settle()
        node("card.name").assertTextEquals("Its diary")
        assertTrue(seen(23) && seen(22) && !seen(6), "${top(23)} ${top(6)}")
        assertEquals(listOf("Today, so far", "Monday 22 December / What it wrote on the 22.", "Sunday 21 December · A busy day", "Friday 19 December · A day like most"), listOf(23, 22, 21, 19).map { says(it) })

        node("card.diary").performTouchInput { swipeDown() }
        settle()
        val day = (6..22 step 2).first { seen(it) }
        val place = top(day)
        assertTrue(place > top(23) - 100_000 && !seen(23), "they have gone back in it")
        row(day).performClick()
        settle()
        assertEquals(GardenCard.Day("2025-12-%02d".format(day), diary = true), visit.card)
        node("card.line").assertTextEquals("What it wrote on the $day.")
        node("card.text").assertTextEquals("Claude answered 3 times.")
        tap("card.next")
        assertEquals(GardenCard.Day("2025-12-%02d".format(day + 1), diary = true), visit.card)
        assertFalse(there("card.line"))
        runOnUiThread { visit.back() }
        settle()
        assertEquals(GardenCard.Diary to place, visit.card to top(day))
        runOnUiThread { visit.back() }
        settle()
        assertNull(visit.card)
    }

    @Test
    fun `opened before there is anything in it, it is at the last day once there is`() = runComposeUiTest {
        show()
        runOnUiThread { visit.read() }
        settle()
        onNodeWithText("Nothing is written in it yet.").assertExists()
        days = book
        keeper.look()
        until("its days") { there("card.diary.2025-12-23") }
        assertTrue(seen(23))
        onNodeWithText("Nothing is written in it yet.").assertDoesNotExist()
    }

    @Test
    fun `from a line of it the keyboard comes along to the card of that day`() = runComposeUiTest {
        days = book
        show()
        runOnUiThread { visit.read() }
        settle()
        row(22).requestFocus()
        row(22).performKeyInput { pressKey(Key.Enter) }
        settle()
        assertEquals(GardenCard.Day("2025-12-22", diary = true), visit.card)
        val card = node("card").fetchSemanticsNode().boundsInRoot
        val it = onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot
        assertTrue(it.top >= card.top && it.bottom <= card.bottom, "$it in $card")
    }

    @Test
    fun `a line of its diary says who wrote it where that was one before it`() = runComposeUiTest {
        days = listOf(GardenDay("2025-12-21", "calm", line = "I climbed a wall.", by = "Tavupath"), GardenDay("2025-12-22", "calm", line = "I am new here."), GardenDay("2025-12-23"))
        show()
        runOnUiThread { visit.read() }
        settle()
        assertEquals(listOf("Sunday 21 December · written by Tavupath / I climbed a wall.", "Monday 22 December / I am new here."), listOf(21, 22).map { says(it) })
        row(21).performClick()
        settle()
        onNodeWithText("written by Tavupath").assertExists()
    }

    @Test
    fun `a day somebody has come to by its flower has no diary to go back to`() = runComposeUiTest {
        days = book.takeLast(3)
        show()
        runOnUiThread { visit.show(GardenCard.Day("2025-12-22")) }
        settle()
        node("card.line").assertTextEquals("What it wrote on the 22.")
        runOnUiThread { visit.back() }
        settle()
        assertNull(visit.card)
    }
}
