package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenMoving
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The buddy's trips, for whoever looks at its garden: it leaves on foot, does something out there, sleeps in its hut, and comes home with a story. */
@OptIn(ExperimentalTestApi::class)
class GardenTripTest : GardenRig() {
    private val flags = Color(0xFFE01020)
    private val sea = 760

    private fun posts(what: String) = asked.count { it.startsWith("/v1/garden/$what") }
    private fun ComposeUiTest.says(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.button() = if (!there("road")) null else node("road").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
    /** The column of the land in the middle of what they see, and whether that is about there. The silo is in the picture wherever they look. */
    private fun ComposeUiTest.looksAt() = 140 + (WIDE / 2f - left("silo")) / PX
    private fun ComposeUiTest.seesAt(column: Int) = abs(looksAt() - column) < 60
    /** It can be seen: it is there also while it is behind the edge, or in a house. */
    private fun ComposeUiTest.shown(what: String = "it") = there(what) && inView(what) && colour(middle(what)) !in listOf(SKY, GRASS, THING).map { Color(0xFF000000 or it.drop(1).toLong(16)) }
    private fun asleep() { buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep", mood = "content", energy = 64)))) }

    /** They have come, and have heard since how it is now: what is new after that has happened while they were here. */
    private fun ComposeUiTest.away(on: GardenOuting = fires, moves: Boolean = true) {
        far = true
        trip = on
        show(moves)
        val reads = keeper.state.value.reads
        keeper.look()
        until("another answer") { keeper.state.value.reads > reads }
    }
    /** At one end of the land its first 120 columns are in view, and at the other one its last. */
    private val leftEnd = 60f
    private val rightEnd = 840f

    // ------------------------------------------------------------ out there

    @Test
    fun `whoever comes while it is by the sea is there as well, and sees what it does`() = runComposeUiTest {
        away()
        assertTrue(seesAt(sea), "${looksAt()}")
        assertTrue(inView("it") && !inView("silo"))
        until("what it has with it") { there("with.fire") && there("with.stick") }
        assertTrue(says("Skaii is by the sea."))
        // It stays where its fire is.
        val at = middle("it")
        pass(20_000)
        assertEquals(at.x, middle("it").x, 1f)
        // One press leads home, and another one there again.
        until("a way home") { button() == "Home" }
        tap("road")
        watch(3_000, "they are at home") { inView("silo") }
        until("a way there") { button() == "To Skaii" }
        tap("road")
        watch(3_000, "they are by the sea") { seesAt(sea) }
        assertTrue(inView("it"))
    }

    @Test
    fun `what is in its hand is there while it does that, and not on its way`() = runComposeUiTest {
        away()
        until("what it has with it") { there("with.fire") && there("with.stick") }
        node("it").performClick()
        pass(200)
        assertEquals(1, pets)
        assertTrue(there("with.fire"))
    }

    @Test
    fun `whoever has walked away from it is not fetched when it does something else`() = runComposeUiTest {
        away()
        press(Key.MoveHome)
        watch(3_000, "they are at home") { abs(looksAt() - leftEnd) < 2 }
        trip = fires.copy(does = "fish", at = listOf(700, 154), things = emptyList())
        keeper.look()
        until("that is known") { keeper.state.value.garden!!.outing!!.does == "fish" }
        pass(3_000)
        assertEquals(leftEnd, looksAt(), 2f)
    }

    @Test
    fun `whoever has come for something else comes in where it is the next time`() = runComposeUiTest {
        far = true
        show()
        assertTrue(inView("silo"))
        // It leaves while nobody looks, and they come with a card open.
        open = false
        settle()
        trip = fires
        learns("it is out there") { keeper.state.value.garden!!.outing?.isOut == true }
        visit.show(GardenCard.Diary)
        open = true
        until("the picture") { there("silo") }
        assertTrue(inView("silo") && there("card"))
        tap("card.close")
        assertTrue(inView("silo"), "nobody is taken away from there")
        open = false
        settle()
        open = true
        until("the picture") { there("silo") }
        assertTrue(seesAt(sea), "${looksAt()}")
    }

    @Test
    fun `whoever goes along with it as they hear that it is there comes in there`() = runComposeUiTest {
        far = true
        trip = packs
        show()
        until("its bundle") { keeper.state.value.bundle != null }
        open = false
        settle()
        // What is known here is of the last time for a while: it sets off before their eyes.
        down = true
        trip = fires
        open = true
        until("the picture") { there("silo") }
        watch(30_000, "it is in the woods") { column("it") > 350 }
        down = false
        keeper.look()
        until("it is out there") { keeper.state.value.garden!!.outing!!.isOut }
        pass(1_000)
        assertTrue(seesAt(sea), "${looksAt()}")
    }

    @Test
    fun `there is a way to it when it is far, and not for what is just beside what they see`() = runComposeUiTest {
        far = true
        asleep()
        show()
        repeat(2) { press(Key.DirectionRight) }
        assertTrue(!inView("it") && looksAt() - 150 in 78f..160f, "${looksAt()}")
        pass(3_000)
        assertEquals(null, button())
        press(Key.MoveEnd)
        until("a way there") { button() == "To Skaii" }
    }

    @Test
    fun `whoever has the keyboard on the way there has it still when that is not needed any more`() = runComposeUiTest {
        away()
        press(Key.MoveHome)
        until("a way there") { button() == "To Skaii" }
        node("road").requestFocus()
        settle()
        assertTrue(node("road").fetchSemanticsNode().config[SemanticsProperties.Focused])
        trip = null
        keeper.look()
        until("it is at home") { !there("road") }
        val was = looksAt()
        assertTrue(onNodeWithTag(GARDEN_TAG).fetchSemanticsNode().config[SemanticsProperties.Focused], "the page has it")
        // To whatever has the keyboard, and to nothing if that is gone.
        onRoot().performKeyInput { pressKey(Key.MoveEnd) }
        watch(3_000, "they are at the other end") { looksAt() > was + 300 }
    }

    // ------------------------------------------------------------ its hut

    @Test
    fun `asleep in its hut it is to be seen in its bed, and a hand on it does not wake it`() = runComposeUiTest {
        asleep()
        away(sleeps)
        until("its room") { there("room") && there("bed") }
        assertEquals("hut", visit.house)
        assertEquals(Color(0xFF20E0E0), colour(middle("bed")))
        assertTrue(says("Skaii sleeps in its hut by the sea."))
        node("bed").performClick()
        pass(100)
        assertEquals(1, pets)
        assertEquals(Color(0xFFE0E020), colour(middle("bed")))
        pass(400)
        assertEquals(Color(0xFF20E0E0), colour(middle("bed")), "and it goes on sleeping")
        assertFalse(there("it"))
        // One step back is away from what can be done with it, and the next one out of its door.
        runOnUiThread { visit.back() }
        settle()
        assertTrue(there("room"))
        runOnUiThread { visit.back() }
        settle()
        assertFalse(there("room"))
        assertTrue(seesAt(720), "${looksAt()}")
    }

    @Test
    fun `in its hut there is something to play with, what burns, and what it has found so far`() = runComposeUiTest {
        away()
        tap("hut")
        until("its room") { there("room") }
        until("all of it") { there("toy") && there("find0") }
        assertEquals("A shell", node("find0").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single())
        tap("toy")
        assertTrue(says("A kite") && says("For a day with wind."))
        tap("card.close")
        press(Key.MoveHome)
        until("the bed nobody is in") { there("bed") }
        tap("bed")
        assertTrue(says("Its bed"))
        assertEquals(0, pets)
        // It has come in with them, as into its houses at home.
        assertTrue(there("it"))
    }

    @Test
    fun `while it is at home its hut is empty, and while it is there its houses are`() = runComposeUiTest {
        far = true
        show()
        press(Key.MoveEnd)
        while (!inView("hut")) press(Key.DirectionLeft)
        tap("hut")
        until("its room") { there("room") && there("find0") }
        // It does not come in after them here: at home it lives somewhere else.
        pass(1_500)
        assertFalse(there("it") && inView("it"))
    }

    @Test
    fun `whoever is with it in its hut goes along as it goes to bed`() = runComposeUiTest {
        away(sleeps.copy(does = "inside"))
        until("its room") { there("room") && there("toy") && there("it") }
        assertFalse(there("bed") && inView("bed"))
        asleep()
        trip = sleeps
        keeper.look()
        until("it is in its bed") { keeper.state.value.bed != null }
        watch(3_000, "they are there") { there("bed") && inView("bed") }
        assertFalse(there("it"))
    }

    @Test
    fun `in the morning there is one of it in its hut, and not two`() = runComposeUiTest {
        asleep()
        away(sleeps)
        until("its bed") { there("bed") && colour(middle("bed")) == Color(0xFF20E0E0) }
        // It is up, and the garden has not heard that yet.
        buddy.value = there
        settle()
        assertTrue(there("it"))
        assertFalse(colour(middle("bed")) == Color(0xFF20E0E0))
    }

    @Test
    fun `nobody meets it in its houses before it has come home`() = runComposeUiTest {
        far = true
        trip = comes
        visit.goInto("library")
        show()
        until("the room") { there("room") && there("work.w9") }
        pass(1_500)
        assertTrue(keeper.state.value.homes && !there("it"))
        visit.back()
        watch(12_000, "it comes home") { posts("outing/1/home") == 1 }
    }

    // ------------------------------------------------------------ on its way

    @Test
    fun `a window of another size does not stop it on its way`() = runComposeUiTest {
        away(packs)
        watch(30_000, "it is in the woods") { column("it") > 420 }
        val was = column("it")
        size = DpSize(420.dp, TALL.dp)
        pass(400)
        assertTrue(column("it") in was - 1..was + 60 && colours(flags), "${column("it")} after $was")
        assertEquals(0, posts("outing"))
        watch(15_000, "it is there, and so are they", look = { assertTrue(!there("it") || inView("it")) }) { posts("outing/1/left") == 1 }
        assertTrue(looksAt() > 640, "${looksAt()}")
        pass(5_000)
        assertEquals(1, posts("outing"))
    }

    @Test
    fun `what they read of is not taken from them as it goes by`() = runComposeUiTest {
        days = (0..9).map { GardenDay("2025-12-${10 + it}", "busy", turns = 3.0) }
        away(packs)
        watch(20_000, "it goes") { column("it") > stand[0] + 60 }
        // One that is in view then: there is one in every 30 columns.
        val day = days[(looksAt().toInt() - 10) / 30].day
        visit.show(GardenCard.Day(day))
        settle()
        val at = looksAt()
        pass(10_000)
        assertEquals(at, looksAt(), 1f)
        tap("card.close")
        pass(2_000)
        assertEquals(at, looksAt(), 1f)
    }

    @Test
    fun `nor is one of the old ones, while they read of that`() = runComposeUiTest {
        away(packs)
        watch(20_000, "it goes") { column("it") > stand[0] + 10 }
        visit.show(GardenCard.Elder(1))
        settle()
        val at = looksAt()
        pass(10_000)
        assertEquals(at, looksAt(), 1f)
        assertTrue(column("it") > at + 80, "it has gone on: ${column("it")}")
    }

    @Test
    fun `a flower they have read of is not fetched again by a window of another size`() = runComposeUiTest {
        days = (0..9).map { GardenDay("2025-12-${10 + it}", "busy", turns = 3.0) }
        show()
        press(Key.MoveHome)
        visit.show(GardenCard.Day(days[1].day))
        settle()
        assertTrue(looksAt() < 150, "${looksAt()}")
        tap("card.close")
        repeat(3) { pull(80); settle() }
        val at = looksAt()
        assertTrue(at > 200, "that is out of view: $at")
        size = DpSize(WIDE.dp, 440.dp)
        pass(1_500)
        assertEquals(at, looksAt(), 2f)
        // The next one they read of is one they are taken to.
        visit.show(GardenCard.Day(days[2].day))
        settle()
        assertTrue(looksAt() < 150, "${looksAt()}")
    }

    @Test
    fun `whoever reads something sees it come home after that`() = runComposeUiTest {
        far = true
        show()
        runOnUiThread { visit.show(GardenCard.Diary) }
        settle()
        trip = comes
        keeper.look()
        until("it is known") { keeper.state.value.comes }
        pass(5_000)
        assertEquals(0, posts("outing"))
        // Also when they come back to the page, with the card before them still.
        open = false
        settle()
        open = true
        until("the picture") { there("silo") && there("card") }
        pass(12_000)
        assertEquals(0, posts("outing"))
        assertFalse(shown())
        tap("card.close")
        watch(8_000, "it comes in") { shown() }
        watch(12_000, "it is home") { posts("outing/1/home") == 1 }
    }

    @Test
    fun `in a wide window it comes in from the side as well`() = runComposeUiTest {
        size = DpSize(1_000.dp, TALL.dp)
        far = true
        trip = comes
        open = false
        show()
        open = true
        // From the very first frame on.
        val end = System.nanoTime() + 10_000_000_000
        while (!(there("silo") && shown())) { check(System.nanoTime() < end) { "it does not come" }; Thread.sleep(2); mainClock.advanceTimeByFrame() }
        // It goes about as far as column 290 at home, and they see 333.
        assertTrue(column("it") > 320, "${column("it")}")
        // Nearly there it goes on from where it is, in a window of another size as well.
        watch(20_000, "it is nearly there") { column("it") < 270 }
        val was = column("it")
        size = DpSize(960.dp, TALL.dp)
        pass(300)
        assertTrue(column("it") <= was + 2, "${column("it")} after $was")
        watch(30_000, "it is home") { posts("outing/1/home") == 1 }
    }

    /** By the sea with it, as it sets off for home. */
    private fun ComposeUiTest.setsOff() {
        away()
        trip = comes
        keeper.look()
        until("it is known") { keeper.state.value.comes }
        watch(6_000, "it goes") { column("it") < sea - 5 }
    }
    /** On another device somebody sees it come home before that is so here. */
    private fun ComposeUiTest.othersSeeIt() {
        trip = null
        keeper.look()
        until("it is known that it is home") { keeper.state.value.garden!!.outing == null }
    }

    @Test
    fun `whoever has stayed by the sea finds it at home, though others have seen it come there`() = runComposeUiTest {
        setsOff()
        press(Key.MoveEnd)
        until("a way home") { button() == "Home" }
        othersSeeIt()
        until("a way to it") { button() == "To Skaii" }
        tap("road")
        watch(4_000, "it is there") { shown() && looksAt() < 330 }
        press(Key.MoveHome)
        watch(12_000, "and wherever they look at home") { shown() && column("it") < 130 }
        assertEquals(0, posts("outing"), "that is known")
    }

    @Test
    fun `whoever goes home with it does that to the end, though others have seen it come there`() = runComposeUiTest {
        setsOff()
        pass(3_000)
        othersSeeIt()
        assertTrue(column("it") > 350 && colours(flags), "with its bundle, ${column("it")}")
        watch(36_000, "they are at home", look = { assertTrue(inView("it")) }) { looksAt() < 300 }
        settle()
        assertTrue(shown())
    }

    @Test
    fun `put away in the middle of that it goes on with them from there, a moment later or hours`() = runComposeUiTest {
        setsOff()
        pass(3_000)
        playing.value = false
        settle()
        val was = column("it")
        othersSeeIt()
        playing.value = true
        pass(500)
        assertTrue(shown() && column("it") in was - 40..was, "${column("it")} after $was")
        watch(36_000, "they are at home", look = { assertTrue(inView("it")) }) { looksAt() < 300 }
    }

    @Test
    fun `put away as it leaves it goes on with them from there as well`() = runComposeUiTest {
        away(packs)
        watch(30_000, "it is in the woods") { column("it") > 420 }
        playing.value = false
        settle()
        val was = column("it")
        until("it has left, and the server says where it is") { posts("outing/1/left") == 1 && keeper.state.value.garden!!.outing!!.at != null }
        playing.value = true
        pass(500)
        assertTrue(shown() && column("it") in was..was + 40, "${column("it")} after $was")
        watch(20_000, "it is by its fire, and so are they", look = { assertTrue(inView("it")) }) { abs(column("it") - sea) < 2 }
        assertTrue(seesAt(sea), "${looksAt()}")
        assertEquals(1, posts("outing"))
    }

    @Test
    fun `and it goes on from there before anybody here knows where it is by then`() = runComposeUiTest {
        val slow = CompletableDeferred<Unit>().also { hears = it }
        away(packs)
        watch(30_000, "it is in the woods") { column("it") > 420 }
        playing.value = false
        settle()
        val was = column("it")
        until("the server is told") { posts("outing/1/left") == 1 }
        playing.value = true
        watch(3_000, "it goes on", look = { assertTrue(shown(), "nobody is there") }) { column("it") > was + 30 }
        slow.complete(Unit)
        until("the server says where it is") { keeper.state.value.garden!!.outing!!.at != null }
        watch(20_000, "it is by its fire, and so are they", look = { assertTrue(inView("it")) }) { abs(column("it") - sea) < 2 }
        assertTrue(seesAt(sea), "${looksAt()}")
        assertEquals(1, posts("outing"))
    }

    @Test
    fun `it leaves on foot before their eyes, and is by the sea after that`() = runComposeUiTest {
        away(packs)
        assertTrue(inView("silo"))
        assertTrue(says("Skaii goes to the sea.") && says("I want to hear the waves."))
        until("its bundle") { colours(flags) }
        watch(6_000, "it goes") { there("it") && column("it") > stand[0] + 5 }
        assertEquals(0, posts("outing"))
        // They go along with it, all of the way.
        watch(36_000, "they are by the sea", look = { assertTrue(!there("it") || inView("it")) }) { posts("outing/1/left") == 1 }
        assertTrue(looksAt() > 660, "${looksAt()}")
        until("the server says where it is") { keeper.state.value.garden!!.outing!!.at != null }
        watch(9_000, "and to its fire") { abs(looksAt() - sea) < 6 && abs(column("it") - sea) < 2 }
        until("what it has with it") { there("with.fire") && there("with.stick") }
        assertEquals(1, posts("outing"))
    }

    @Test
    fun `whoever does not go along sees it leave, and is not taken there`() = runComposeUiTest {
        away(packs)
        until("its bundle") { colours(flags) }
        watch(6_000, "it goes") { column("it") > stand[0] + 5 }
        press(Key.MoveHome)
        watch(3_000, "it is out of their sight, and has left") { posts("outing/1/left") == 1 }
        until("the server says where it is") { keeper.state.value.garden!!.outing!!.at != null }
        pass(2_000)
        assertEquals(leftEnd, looksAt(), 2f, "nobody is pulled along to the other end of the land")
        assertEquals("To Skaii", button())
        tap("road")
        watch(3_000, "they are by the sea") { seesAt(sea) }
        assertTrue(inView("it"))
        assertEquals(1, posts("outing"))
    }

    @Test
    fun `whoever stops looking while it goes through the woods does not find it at home again`() = runComposeUiTest {
        away(packs)
        until("its bundle") { colours(flags) }
        watch(6_000, "it goes") { column("it") > stand[0] + 5 }
        assertEquals(0, posts("outing"))
        watch(20_000, "it is in the woods") { column("it") > 330 }
        assertEquals(0, posts("outing"))
        // To another page: nothing is read any more, and what they have seen is told all the same.
        open = false
        until("it has left") { posts("outing/1/left") == 1 }
        // And where it is by then they come in.
        open = true
        until("the server says where it is") { keeper.state.value.garden!!.outing!!.at != null }
        until("they are there") { there("silo") && seesAt(sea) }
        assertTrue(inView("it"), "${looksAt()}")
        assertEquals(1, posts("outing"))
    }

    private fun ComposeUiTest.colours(what: Color): Boolean {
        if (!there("it")) return false
        val (x, y) = middle("it").let { it.x.toInt() to it.y.toInt() }
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        return (x - 60..x + 60 step 3).any { a -> (y - 60..y + 60 step 3).any { b -> a in 0 until all.width && b in 0 until all.height && all[a, b] == what } }
    }

    @Test
    fun `it comes home at their right, puts down what it has found, and tells of it`() = runComposeUiTest {
        away(comes)
        assertTrue(inView("silo") && says("Skaii comes home from the sea."))
        watch(8_000, "it comes in") { inView("it") }
        assertTrue(middle("it").x > WIDE * 0.6f, "${middle("it")}")
        watch(12_000, "it is home") { posts("outing/1/home") == 1 }
        keeper.look()
        // First of all it tells them, and the old ones, who come down for that.
        watchReal("its story") { there("card.story") }
        assertTrue(says("A crab looked at me, and I looked at it.") && there("guest1") && there("guest2"))
        assertEquals(0, posts("finds"))
        // That is there until they have read it. Behind it nothing is put down.
        watchReal("it has told all of it") { posts("stories/1/heard") == 1 && !there("guest1") }
        pass(20_000)
        assertTrue(there("card.story"))
        assertEquals(0, posts("finds"))
        tap("card.close")
        watchReal("what it has found is in its place") { posts("finds/1/placed") == 1 }
        until("the picture has it") { there("find.1") }
        // It stands before that for a moment.
        pass(3_000)
        tap("find.1")
        assertTrue(says("A shell") && says("Skaii found it by the sea"))
    }

    /** As [until], for what takes many frames as well. */
    private fun ComposeUiTest.watchReal(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        while (!done()) { check(System.nanoTime() < end) { "waited 30 s for $what" }; Thread.sleep(1); pass(160) }
    }

    @Test
    fun `whoever is with it by the sea as it sets off sees it go, and is at home when it is`() = runComposeUiTest {
        away()
        assertTrue(seesAt(sea))
        trip = comes
        keeper.look()
        until("it is known") { keeper.state.value.comes }
        assertTrue(seesAt(sea), "${looksAt()}")
        watch(6_000, "it goes") { column("it") < sea - 5 }
        watch(36_000, "it is home, and so are they", look = { assertTrue(inView("it")) }) { posts("outing/1/home") == 1 }
        assertTrue(looksAt() < 300, "${looksAt()}")
        watchReal("its story") { there("card.story") }
    }

    @Test
    fun `whoever does not go home with it is by the sea still, and it comes in when they look there`() = runComposeUiTest {
        away()
        trip = comes
        keeper.look()
        until("it is known") { keeper.state.value.comes }
        watch(6_000, "it goes") { column("it") < sea - 5 }
        press(Key.MoveEnd)
        pass(6_000)
        assertEquals(rightEnd, looksAt(), 2f)
        assertEquals(0, posts("outing/1/home"))
        until("a way home, where it waits for them") { button() == "Home" }
        tap("road")
        watch(12_000, "it comes in") { inView("silo") && inView("it") }
        watch(12_000, "it is home") { posts("outing/1/home") == 1 }
    }

    // ------------------------------------------------------------ what it tells

    @Test
    fun `it tells its story to nobody who looks at something else`() = runComposeUiTest {
        far = true
        story = itsStory
        show()
        runOnUiThread { visit.show(GardenCard.Diary) }
        settle()
        pass(15_000)
        assertFalse(there("card.story") || there("guest1"))
        assertEquals(GardenCard.Diary, visit.card)
        tap("card.close")
        watchReal("its story") { there("card.story") }
    }

    @Test
    fun `a card they open while it tells is not taken from them, and it begins anew after that`() = runComposeUiTest {
        far = true
        story = itsStory
        show()
        watchReal("its story") { there("card.story") }
        visit.show(GardenCard.Diary)
        pass(20_000)
        assertEquals(GardenCard.Diary, visit.card)
        assertEquals(0, posts("stories"))
        tap("card.close")
        watchReal("it is told") { posts("stories/1/heard") == 1 }
    }

    @Test
    fun `its idea waits until it has told of its trip`() = runComposeUiTest {
        far = true
        story = itsStory
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(4, 1_766_499_000_000, "I would like to write a book of ponds.", "meal")))
        show()
        watchReal("its story") { there("card.story") }
        watchReal("it is told") { posts("stories/1/heard") == 1 && !there("guest1") }
        assertTrue(there("card.story"))
        tap("card.close")
        watchReal("its idea") { visit.card is GardenCard.Idea }
    }

    // ------------------------------------------------------------ what moves by itself

    @Test
    fun `what moves out there is only there where somebody can see it on its way`() = runComposeUiTest {
        far = true
        // The one goes from column 60 to 140, the other from 800 to 880.
        moving = listOf(GardenMoving("sails", "now", listOf(60, 100), "mover"), GardenMoving("boat", "now", listOf(800, 100), "mover"))
        show()
        until("both are known") { keeper.state.value.moving.size == 2 }
        press(Key.MoveHome)
        assertTrue(there("moves.sails") && !there("moves.boat"))
        fun moves() = colour(spot(60, 100)) == Color(0xFF804000)
        until("it comes to where it begins again") { moves() }
        watch(9_000, "it goes on") { !moves() }
        press(Key.MoveEnd)
        assertTrue(!there("moves.sails") && there("moves.boat"))
    }

    // ------------------------------------------------------------ where nothing moves

    @Test
    fun `where nothing moves it is where it is, and what it has to tell is on its card`() = runComposeUiTest {
        away(moves = false)
        assertTrue(seesAt(sea) && inView("it"))
        until("what it has with it") { there("with.fire") && there("with.stick") }
        trip = comes
        keeper.look()
        until("it is told that it is home") { posts("outing/1/home") == 1 }
        // They are by the sea still, and it is not.
        assertTrue(seesAt(sea) && !(there("it") && inView("it")), "${looksAt()}")
        until("a way to it") { button() == "To Skaii" || there("card.story") }
        keeper.look()
        until("its story") { there("card.story") }
        until("that is told too") { posts("stories/1/heard") == 1 }
        until("what it has found") { posts("finds/1/placed") == 1 }
    }

    @Test
    fun `and where it leaves there it has left`() = runComposeUiTest {
        away(packs, moves = false)
        until("it is told") { posts("outing/1/left") == 1 }
        until("the server says where it is") { keeper.state.value.garden!!.outing!!.at != null }
        assertTrue(inView("silo"))
    }
}
