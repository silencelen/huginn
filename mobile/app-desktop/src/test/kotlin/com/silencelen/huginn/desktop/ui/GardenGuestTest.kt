package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyBusy
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyLine
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenFound
import com.silencelen.huginn.data.GardenInside
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenScene
import com.silencelen.huginn.data.GardenToday
import com.silencelen.huginn.ui.GardenWords
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import com.silencelen.huginn.ui.buddy.GardenHead
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The garden where nobody has gone to it: it lies there beside something else, and until somebody touches it nothing in it has been seen. */
@OptIn(ExperimentalTestApi::class)
class GardenGuestTest : GardenRig() {
    /** What of the works the server has heard. */
    private val told get() = asked.filter { it.startsWith("/v1/garden/works/") && (it.endsWith("/seen") || it.endsWith("/carried")) }.map { it.removePrefix("/v1/garden/works/") }

    private fun ComposeUiTest.touch() = onNodeWithTag(GARDEN_TAG).performTouchInput { click(Offset(4f, 4f)) }
    private fun ComposeUiTest.says(words: String) = onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `it does not notice whoever has not touched it`() = runComposeUiTest {
        val oh = "Oh! I was only trying it out."
        atHome = GardenBusy(
            "swings", at = listOf(200, 154), right = true,
            scene = GardenScene(7, still = 1_000, way = listOf(GardenLeg(listOf(200, 154), 1_000, high = 20, right = true), GardenLeg(listOf(224, 154), 1_000, high = 20, right = true)), found = GardenFound(oh, rest = 1_000, way = listOf(GardenLeg(listOf(212, 154), 800, right = true), GardenLeg(listOf(212, 154), 800)))),
        )
        buddy.value = there.copy(view = there.view!!.copy(busy = BuddyBusy("swings", true), buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "idle", mood = "content", settled = true, stroll = true))))
        visit.guest = true
        show()
        repeat(30) { pass(200); assertFalse(says(oh), "it is found by nobody") }
        assertTrue(visit.guest)
        touch()
        assertFalse(visit.guest)
        watch(6_000, "it says something") { says(oh) }
    }

    @Test
    fun `nothing new is carried before a guest`() = runComposeUiTest {
        news = mapOf("w9" to false)
        visit.guest = true
        show()
        repeat(40) { pass(200); assertFalse(there("held")) }
        assertEquals(emptyList(), told)
        touch()
        watch(6_000, "it sets off with that") { there("held") }
    }

    @Test
    fun `what hangs before a guest in a room is as new as it was`() = runComposeUiTest {
        news = mapOf("w9" to true)
        show()
        intoLibrary()
        until("it has been seen") { told == listOf("w9/seen") }
        // Something else has come since they were in there, and they do not come for that.
        runOnUiThread { visit.back() }
        settle()
        open = false
        pass(300)
        news = mapOf("w8" to true)
        runOnUiThread { visit.goInto("library", "f"); visit.guest = true }
        open = true
        until("its works") { there("work.w8") }
        repeat(20) { Thread.sleep(3); pass(200) }
        assertEquals(listOf("w9/seen"), told)
        touch()
        until("it has been seen") { told == listOf("w9/seen", "w8/seen") }
    }

    private val words = "Two green runs before noon."
    private fun line() { buddy.value = there.copy(view = there.view!!.copy(lines = listOf(BuddyLine(seq = 4, at = 1_766_499_970_000, text = words)))) }
    /** The garden goes from beside their list, and comes there again for a guest. */
    private fun ComposeUiTest.comesAgain() { open = false; pass(300); visit.guest = true; open = true; until("the picture") { there("silo") } }

    @Test
    fun `what has stood over its head before a guest for all of its time it has said`() = runComposeUiTest {
        visit.guest = true
        show()
        line()
        watch(2_000, "it says that") { says(words) }
        // Something is opened there in the middle of it.
        pass(1_000)
        comesAgain()
        watch(2_000, "it has not said that yet") { says(words) }
        assertEquals(listOf<Long>(), read)
        watch(20_000, "it has said that") { !says(words) }
        assertEquals(listOf(4L), read)
        assertTrue(visit.guest)
        comesAgain()
        repeat(15) { pass(200); assertFalse(says(words), "once") }
        touch()
        repeat(15) { pass(200); assertFalse(says(words), "once") }
        assertEquals(listOf(4L), read)
    }

    @Test
    fun `with the app in the back it has said nothing to a guest, and says it as they are there again`() = runComposeUiTest {
        visit.guest = true
        inFront = false
        show()
        line()
        watch(2_000, "it says that") { says(words) }
        watch(20_000, "it goes by") { !says(words) }
        repeat(15) { pass(200); assertFalse(says(words), "nobody is there") }
        assertEquals(listOf<Long>(), read)
        // They are back, and turn to something else before the end of it.
        inFront = true
        comesAgain()
        watch(2_000, "it says that") { says(words) }
        inFront = false
        watch(20_000, "it goes by") { !says(words) }
        assertEquals(listOf<Long>(), read)
        inFront = true
        comesAgain()
        watch(2_000, "it says that") { says(words) }
        watch(20_000, "it has said that") { !says(words) }
        assertEquals(listOf(4L), read)
        comesAgain()
        repeat(15) { pass(200); assertFalse(says(words), "once") }
    }

    /** It has gone in out of the rain since the last time, and as the server says so they are taken in there to it. */
    private fun ComposeUiTest.takenIn() {
        visit.guest = true
        show()
        open = false
        settle()
        atHome = GardenBusy("watches", at = listOf(220, 154), inside = GardenInside("library", listOf(PART + 70, 154), "sun"))
        weather = GardenPicture.RAIN
        // Until there is an answer they are where it was.
        down = true
        open = true
        until("the picture") { there("silo") }
        settle()
        assertEquals(null, visit.house)
        down = false
        keeper.look()
        until("they are in there with it") { visit.house == "library" && there("room") }
        pass(1_000)
    }

    @Test
    fun `a guest who is taken to where it is has touched nothing yet`() = runComposeUiTest {
        takenIn()
        assertTrue(visit.guest)
        // And from there somebody goes into something who only has it read out to them.
        node("work.w2").performSemanticsAction(SemanticsActions.OnClick)
        pass(300)
        assertFalse(visit.guest)
    }

    @Test
    fun `over a garden that has a part of the screen is where they are, and the way back out of a house`() = runComposeUiTest {
        beside = { GardenHead(visit, Modifier.width(300.dp).testTag("head")) }
        fun head() = onNodeWithTag("head").fetchSemanticsNode().size.height
        fun title() = node("title").fetchSemanticsNode().config
        fun isSaid() = title().getOrNull(SemanticsProperties.LiveRegion) != null
        takenIn()
        assertEquals(GardenWords.house("library"), title()[SemanticsProperties.Text].single().text)
        assertFalse(isSaid(), "they have not gone in there")
        val inside = head()
        assertTrue(node("out").fetchSemanticsNode().touchBoundsInRoot.let { it.width >= 48 && it.height >= 48 })
        tap("out")
        assertEquals(null, visit.house)
        assertFalse(visit.guest)
        assertTrue(isSaid())
        assertFalse(there("out"))
        assertEquals(inside, head(), "the garden under it stays where it is")
    }

    @Test
    fun `a guest keeps the keyboard where it was`() = runComposeUiTest {
        visit.guest = true
        show()
        pass(500)
        fun has() = onNodeWithTag(GARDEN_TAG).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Focused) == true
        assertFalse(has())
        touch()
        pass(300)
        assertTrue(has())
    }

    @Test
    fun `whoever has the garden read out to them opens something, and is no guest after that`() = runComposeUiTest {
        visit.guest = true
        show()
        pass(500)
        assertTrue(visit.guest)
        node("library").performSemanticsAction(SemanticsActions.OnClick)
        pass(300)
        assertFalse(visit.guest)
    }

    /** The garden is beside their list once more, as the apps have it: they have not gone to it. */
    private fun ComposeUiTest.comesBy() {
        open = false
        pass(300)
        runOnUiThread { visit.guest = true; visit.comesBy() }
        open = true
        until("the picture") { there("silo") }
    }
    /** They go to it, on its own tab. */
    private fun ComposeUiTest.goesTo() {
        open = false
        pass(300)
        runOnUiThread { visit.guest = false; visit.comesTo() }
        open = true
        until("the picture") { there("silo") }
    }

    @Test
    fun `beside a list it says what today is called once, until the app is opened again`() = runComposeUiTest {
        today = GardenToday("Christmas Eve")
        visit.guest = true
        visit.comesBy()
        show()
        assertTrue(there("today"))
        pass(1_500)
        assertTrue(there("today"))
        // Something is opened there in the middle of it, and closed again.
        comesBy()
        repeat(10) { assertFalse(there("today")); pass(200) }
        today = GardenToday("Christmas Day")
        keeper.look()
        until("the next day") { keeper.state.value.garden?.today?.name == "Christmas Day" }
        assertTrue(there("today"), "but it is another day")
        watch(8_000, "it goes again") { !there("today") }
        // The app has been left with the garden there, and is opened again.
        runOnUiThread { visit.begins() }
        pass(300)
        assertTrue(there("today"), "they have not been told since")
        watch(8_000, "it goes again") { !there("today") }
        comesBy()
        repeat(10) { assertFalse(there("today")); pass(200) }
        // On its own tab they are told each time.
        repeat(2) { goesTo(); assertTrue(there("today")); pass(1_500) }
        comesBy()
        repeat(10) { assertFalse(there("today")); pass(200) }
    }

    private fun has(idea: Long) { buddy.value = buddy.value.copy(view = buddy.value.view!!.copy(idea = BuddyIdea(idea, 5, "I would like to paint our house by night.", "snack"))) }

    @Test
    fun `beside a list its idea comes up by itself once, until the app is opened again`() = runComposeUiTest {
        far = true
        has(7)
        visit.guest = true
        visit.comesBy()
        show()
        fun ComposeUiTest.asks() = there("card") || there("asks")
        until("it asks") { there("card") }
        pass(1_500)
        comesBy()
        repeat(10) { assertFalse(asks()); pass(200) }
        // Nor is its face at the edge, from where they do not see it.
        touch()
        settle()
        press(Key.MoveEnd)
        assertFalse(inView("it"))
        repeat(10) { assertFalse(asks()); pass(200) }
        // One they have asked for themselves is. Its question is there until they close it.
        runOnUiThread { visit.show(GardenCard.Idea(7)) }
        repeat(2) { settle(); assertTrue(there("asks")); comesBy() }
        touch()
        settle()
        press(Key.MoveHome)
        // It goes about at a pace of its own, and may be on its way to where they look.
        until("they see it") { inView("it") && there("card") }
        comesBy()
        assertTrue(there("card"))
        runOnUiThread { visit.close() }
        has(8)
        until("it asks something else") { there("card") }
        pass(1_500)
        runOnUiThread { visit.begins() }
        pass(1_500)
        assertTrue(there("card"), "the app is opened again, and it is there still")
        comesBy()
        repeat(10) { assertFalse(asks()); pass(200) }
        runOnUiThread { visit.begins() }
        until("it asks once more") { there("card") }
        pass(1_500)
        // On its own tab it asks each time.
        repeat(2) { goesTo(); until("it asks") { there("card") } }
        comesBy()
        repeat(10) { assertFalse(asks()); pass(200) }
    }

    @Test
    fun `a book they have taken out where they were taken is something they have opened there`() = runComposeUiTest {
        bindings = "#b04088"
        takenIn()
        val id = listOf("w2", "w3").first { there("work.$it") && inView("work.$it") }
        onNodeWithTag(GARDEN_TAG).performTouchInput { click(middle("work.$id")) }
        settle()
        assertTrue(there("book.$id"))
        assertTrue(visit.holds)
        assertTrue(visit.back())
        settle()
        assertFalse(there("book.$id"))
        assertFalse(visit.holds)
    }

    @Test
    fun `beside a list its face in another house comes up once as well`() = runComposeUiTest {
        houses = listOf("library", "music-hall")
        atHome = GardenBusy("watches", at = listOf(220, 154), inside = GardenInside("library", listOf(PART + 70, 154), "sun"))
        visit.guest = true
        visit.comesBy()
        show()
        until("they are in there with it") { visit.house == "library" && there("room") }
        touch()
        runOnUiThread { visit.goInto("music-hall") }
        until("the hall") { visit.house == "music-hall" && there("room") }
        has(7)
        until("its face") { there("asks") }
        pass(1_500)
        assertTrue(there("asks"), "it does not go while they look at it")
        fun isNotThereAgain() {
            open = false
            pass(300)
            runOnUiThread { visit.guest = true; visit.comesBy() }
            open = true
            until("the hall") { there("room") }
            repeat(8) { pass(200); assertFalse(there("asks")) }
        }
        repeat(3) { isNotThereAgain() }
        runOnUiThread { visit.begins() }
        until("the app is opened the next time") { there("asks") }
        pass(1_500)
        runOnUiThread { visit.begins() }
        pass(1_500)
        assertTrue(there("asks"), "the app is opened again, and it is there still")
        isNotThereAgain()
    }

    @Test
    fun `what comes up by itself, and where they are taken, is nothing they have opened there`() = runComposeUiTest {
        takenIn()
        assertEquals("library", visit.house)
        assertFalse(visit.holds)
        runOnUiThread { visit.goInto("library") }
        assertTrue(visit.holds, "they have gone in themselves")
        runOnUiThread { visit.leave() }
        settle()
        assertFalse(visit.holds)
        has(7)
        until("it asks") { visit.card is GardenCard.Idea }
        assertFalse(visit.holds)
        runOnUiThread { visit.show(GardenCard.Idea(7)) }
        assertTrue(visit.holds, "they have asked it")
        runOnUiThread { visit.show(GardenCard.Home) }
        assertTrue(visit.holds)
        runOnUiThread { visit.close() }
        settle()
        tap("map.open")
        assertTrue(visit.holds)
        runOnUiThread { while (visit.goesBack) visit.back() }
        assertFalse(visit.holds)
    }
}
