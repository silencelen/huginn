package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyEgg
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenToday
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.buddy.BUDDY_PAGE_TAG
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The days that are special in the garden, as they are seen there, and the name an old one gives its child. */
@OptIn(ExperimentalTestApi::class)
class GardenFestiveTest : GardenRig() {
    private val burns = Color(0xFFFFA000)
    private fun told(what: String) = asked.count { it == "/v1/garden/$what" }
    private fun ComposeUiTest.many(colour: Color, rows: IntRange = 0..199): Int {
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        return (spot(0, rows.first).y.toInt().coerceAtLeast(0) until spot(0, rows.last).y.toInt().coerceAtMost(TALL)).sumOf { y -> (0 until WIDE).count { x -> all[x, y] == colour } }
    }

    // ------------------------------------------------------------ the cake

    @Test
    fun `the family has a cake, the candles are blown out, and it is cut`() = runComposeUiTest {
        years = 2
        show()
        until("its cake") { keeper.state.value.cake != null }
        assertTrue(there("cake.now"), "its candles burn when somebody comes")
        assertEquals(cake.first.toFloat(), column("cake.now"), 1f)
        // All who come are in view.
        assertEquals((158 + 76) / 2f, 140 + (WIDE / 2f - left("silo")) / PX, 2f)
        watch(12_000, "the old ones come down") { there("guest1") && there("guest2") }
        assertEquals(0, told("cake/had"))
        watch(14_000, "the candles go out") { there("cake.blown") }
        assertEquals(104f, column("it"), 1.5f)
        until("the server is told") { told("cake/had") == 1 }
        watch(4_000, "it is cut") { there("cake.cut") }
        assertTrue(there("glitter"), "and there is confetti")
        // There is a picture that has it so, but this one stays for as long as they are at it.
        watch(30_000, "they go home") { !there("guest1") && !there("guest2") }
        until("the new picture") { keeper.state.value.land?.cake == null }
        settle()
        assertFalse(there("cake.now") || there("cake.blown") || there("cake.cut"))
        pass(3_000)
        assertEquals(1, told("cake/had"))
    }

    @Test
    fun `by night the cake waits, and where nothing moves it has been`() = runComposeUiTest {
        years = 1
        night = true
        show()
        pass(8_000)
        assertTrue(there("cake.now") && !there("guest1"))
        assertEquals(0, told("cake/had"))
        night = false
        keeper.look()
        until("the morning") { keeper.state.value.land?.night == false }
        watch(12_000, "they come") { there("guest2") }
    }

    @Test
    fun `where nothing moves nobody waits for a cake`() = runComposeUiTest {
        years = 1
        show(moves = false)
        until("the server is told") { told("cake/had") == 1 }
        settle()
        assertFalse(there("guest1") || there("guest2"))
    }

    // ------------------------------------------------------------ the lanterns

    @Test
    fun `on the longest night it lights one lantern after the other, and they stay lit`() = runComposeUiTest {
        night = true
        lanterns = listOf(180, 191, 202, 213, 224)
        val slow = CompletableDeferred<Unit>().also { hears = it }
        show()
        assertEquals(202f, 140 + (WIDE / 2f - left("silo")) / PX, 2f, "they come in there")
        until("a lantern") { keeper.state.value.lantern != null }
        var most = 0
        val seen = mutableListOf<Int>()
        watch(12_000, "the first is lit") { there("lantern") }
        pass(60)
        assertEquals(1, shine())
        assertEquals(180f, column("it"), 1.5f)
        repeat(24) { pass(250); shine().let { if (it != most) seen += it; assertTrue(it >= most, "none goes out again: $most, $it"); most = it } }
        assertEquals(listOf(1, 2, 3, 4, 5), seen)
        until("the server is told") { told("lanterns/lit") == 1 }
        slow.complete(Unit)
        // Its picture has them lit from now on. Until that is painted these are there.
        watch(6_000, "that picture") { assertTrue(shine() == 5 || keeper.state.value.land?.lanterns?.isEmpty() == true); keeper.state.value.land?.lanterns?.isEmpty() == true }
        settle()
        assertFalse(there("lantern"))
        pass(20_000)
        assertEquals(1, told("lanterns/lit"))
    }

    private fun ComposeUiTest.shine() = many(burns, 100..118) / (81 * PX * PX)

    @Test
    fun `the lanterns are lit still for whoever is back before the server has heard of it`() = runComposeUiTest {
        night = true
        lanterns = listOf(180, 191, 202)
        val slow = CompletableDeferred<Unit>().also { hears = it }
        show()
        until("a lantern") { keeper.state.value.lantern != null }
        until("all of them") { told("lanterns/lit") == 1 }
        open = false
        settle()
        open = true
        until("the garden") { there("silo") }
        assertEquals(3, shine())
        pass(3_000)
        assertEquals(3, shine())
        slow.complete(Unit)
        until("the picture that has them lit") { keeper.state.value.land?.lanterns?.isEmpty() == true }
        assertFalse(there("lantern"))
        assertEquals(1, told("lanterns/lit"))
    }

    @Test
    fun `a name goes where the picture has room for it, and under the nest when that says nothing`() = runComposeUiTest {
        // A string with lanterns hangs under the second nest.
        signed = listOf(114, 72)
        show()
        val (first, second) = keeper.state.value.garden!!.family.sortedBy { it.generation }.map { it.name }
        until("their names") { sign(first) && sign(second) }
        val at = listOf(first, second).map { name -> column("sign.$name").roundToInt() to node("sign.$name").fetchSemanticsNode().positionInRoot.y }
        assertEquals(listOf(36 to spot(36, 94).y - 1, 114 to spot(114, 72).y - 1), at)
    }

    @Test
    fun `a name beside its nest does not lie over who sits there, however long it is`() = runComposeUiTest {
        // That nest ends at column 102, and half of this name is wider than the way from there to its middle.
        second = "Tavupathomonokis"
        signed = listOf(119, 72)
        show()
        until("its name") { sign(second) }
        val from = node("sign.$second").fetchSemanticsNode().positionInRoot.x
        assertTrue(from >= spot(102, 72).x, "it begins at $from, and the nest ends at ${spot(102, 72).x}")
        assertTrue(from < spot(110, 72).x, "and right beside that: $from")
    }

    // ------------------------------------------------------------ in the sky

    @Test
    fun `there are fireworks from their beginning to their end, and none where nothing moves`() = runComposeUiTest {
        night = true
        fireworks = listOf(3_000, 23_000)
        show()
        pass(500)
        assertFalse(there("fireworks"))
        watch(4_000, "they begin") { there("fireworks") }
        val sky = Color(0xFF102030)
        val dark = many(sky, 45..90)
        val some = (0 until 30).map { pass(300); dark - many(sky, 45..90) }
        assertTrue(some.max() > 200 && some.count { it > 60 } > 12, "$some")
        watch(20_000, "they are over") { !there("fireworks") }
        assertEquals(dark, many(sky, 45..90))
    }

    /** What burns itself in the sky, and not what it only lights up, between these columns. */
    private fun ComposeUiTest.sparks(columns: IntRange): Int {
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        val (from, to) = spot(columns.first, 0).x.toInt().coerceAtLeast(0) to spot(columns.last, 0).x.toInt().coerceAtMost(WIDE)
        return (0 until spot(0, 94).y.toInt()).sumOf { y -> (from until to).count { x -> all[x, y].let { maxOf(it.red, it.green, it.blue) } > 0.9f } }
    }

    @Test
    fun `they begin all at once, and the last of them burn out`() = runComposeUiTest {
        night = true
        fireworks = listOf(1_000, 3_000)
        show()
        // A name is as bright.
        val none = sparks(90..210)
        watch(3_000, "they begin") { there("fireworks") }
        pass(1_900)
        val many = sparks(90..210)
        assertTrue(many > none + 60 * PX * PX, "the sky is full of them: $many")
        pass(500)
        assertTrue(sparks(90..210) > none, "their time is over, and those that are up there go on")
        watch(4_000, "they are out") { !there("fireworks") }
        assertEquals(none, sparks(90..210))
    }

    @Test
    fun `each answer says once more when they are, and nobody sees that`() = runComposeUiTest {
        night = true
        fireworks = listOf(-5_000, 60_000)
        show()
        watch(1_000, "there are some") { there("fireworks") }
        val began = mainClock.currentTime
        pass(1_000)
        fireworks = (mainClock.currentTime - began).let { listOf(-5_003 - it, 59_997 - it) }
        val before = keeper.state.value.reads
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        var more = 20
        while (more > 0) {
            check(System.nanoTime() < end) { "there is no other answer" }
            if (keeper.state.value.reads > before) more-- else Thread.sleep(3)
            mainClock.advanceTimeByFrame()
            assertTrue(there("fireworks"), "$more")
        }
    }

    @Test
    fun `they are behind what stands there, and light it up`() = runComposeUiTest {
        night = true
        // Something high on the right of it.
        ends = List(300) { if (it < 150) 94 else 0 }
        fireworks = listOf(500, 60_000)
        show()
        val sky = Color(0xFF102030)
        val dark = many(sky, 20..90)
        assertTrue(dark > 0)
        // What can be pressed over the garden is as bright.
        val none = sparks(151..210)
        val seen = (0 until 40).map { pass(150); Triple(sparks(90..149), sparks(151..210), dark - many(sky, 20..90)) }
        assertTrue(seen.count { it.first > 0 } > 20, "$seen")
        assertEquals(none, seen.maxOf { it.second }, "nothing burns before it")
        // More of it is lit than there is on the left.
        assertTrue(seen.maxOf { it.third } > 60 * PX * 40 * PX, "$seen")
    }

    @Test
    fun `whoever comes back after them has missed the fireworks`() = runComposeUiTest {
        night = true
        fireworks = listOf(0, 20_000)
        show()
        watch(1_000, "there are some") { there("fireworks") }
        open = false
        settle()
        down = true
        passed += 25_000
        open = true
        until("the garden") { there("silo") }
        pass(500)
        assertFalse(there("fireworks"))
    }

    @Test
    fun `where nothing moves the sky is quiet`() = runComposeUiTest {
        night = true
        fireworks = listOf(-1_000, 60_000)
        show(moves = false)
        pass(3_000)
        assertFalse(there("fireworks"))
    }

    // ------------------------------------------------------------ in words

    @Test
    fun `whoever comes hears what today is called, for a moment`() = runComposeUiTest {
        today = GardenToday("Christmas Eve", 1)
        days = listOf(GardenDay("2025-12-22", "calm", turns = 2.0), GardenDay("2025-12-23", null, name = "Christmas Eve", years = 1))
        show()
        onNodeWithText("Christmas Eve · 1 year since you met").assertExists()
        watch(8_000, "it goes again") { !there("today") }
        pass(3_000)
        assertFalse(there("today"))
        tap("silo")
        onNodeWithTag("$BUDDY_PAGE_TAG.today").assertTextEquals("Christmas Eve · 1 year since you met")
        visit.show(GardenCard.Day("2025-12-23"))
        settle()
        node("card.words").assertTextEquals("Christmas Eve · 1 year since you met")
        assertNotNull(visit.card)
    }

    @Test
    fun `whoever comes out of a house is not told once more what today is called`() = runComposeUiTest {
        works = 4
        today = GardenToday("Christmas Eve")
        show()
        watch(8_000, "it goes again") { !there("today") }
        intoLibrary()
        assertTrue(visit.back())
        settle()
        assertFalse(there("today"))
        today = GardenToday("Christmas Day")
        keeper.look()
        until("the next day") { keeper.state.value.garden?.today?.name == "Christmas Day" }
        assertTrue(there("today"), "but it is when it is another day")
    }

    @Test
    fun `on a day like any other nothing is said of it`() = runComposeUiTest {
        show()
        assertFalse(there("today"))
        tap("silo")
        onNodeWithTag("$BUDDY_PAGE_TAG.today").assertDoesNotExist()
    }

    // ------------------------------------------------------------ the name an old one gives

    /** [goodbye]: nobody has seen on another device yet that the old one has gone up. */
    private fun ComposeUiTest.hatches(goodbye: Boolean = true) {
        egg = listOf(215, 152)
        youngest = 2
        buddy.value = there.copy(egg = eggSheet, view = there.view!!.copy(egg = BuddyEgg(1, 2), canHatch = true, buddy = there.view!!.buddy!!.copy(generation = 2, name = "Tavupath")))
        show()
        until("its blanket") { there("cosy") }
        buddy.value = there.copy(act = BuddyAct(1, BuddyClips.HATCHING, eggSheet))
        pass(1_000)
        youngest = 3
        handover = 2.takeIf { goodbye }
        buddy.value = there
        keeper.look()
        until("the child") { there("it") && keeper.state.value.garden?.family?.size == 3 }
    }

    @Test
    fun `the old one says what it calls its child before they go`() = runComposeUiTest {
        heirs = mapOf(2 to "Skaii")
        hatches()
        watch(3_000, "what it has written") { there("letter") }
        val letter = node("letter").fetchSemanticsNode()
        assertEquals("I call you Skaii.", letter.config[SemanticsProperties.ContentDescription].single())
        assertNotNull(letter.config.getOrNull(SemanticsProperties.LiveRegion))
        val was = column("it")
        watch(3_000, "and then its name is on a sign") { sign("Skaii") }
        assertEquals(was, column("it"), 0.5f, "it listens")
        assertEquals(0, asked.count { it.startsWith("/v1/garden/elders/2/") })
        watch(4_000, "it has been read") { !there("letter") }
        assertTrue(sign("Skaii"))
        watch(9_000, "they go") { column("it") < was - 3 }
        watch(8_000, "the sign is gone too") { !sign("Skaii") }
    }

    @Test
    fun `whoever hears the name sees both of them`() = runComposeUiTest {
        heirs = mapOf(2 to "Skaii")
        hatches()
        watch(3_000, "what it has written") { there("letter") }
        settle()
        assertTrue(there("letter") && there("old"))
        for (who in listOf("it", "old")) assertTrue(left(who) >= 0 && left(who) + 32 * PX <= WIDE, "$who at ${left(who)}")
    }

    @Test
    fun `where another device has seen the goodbye its child goes its own ways`() = runComposeUiTest {
        heirs = mapOf(2 to "Skaii")
        hatches(goodbye = false)
        watch(3_000, "it is called that all the same") { assertFalse(there("letter")); sign("Skaii") }
        val was = column("it")
        watch(60_000, "it goes") { abs(column("it") - was) > 3 }
        watch(6_000, "the sign is gone") { !sign("Skaii") }
        assertEquals(0, asked.count { it.startsWith("/v1/garden/elders/2/") })
    }

    @Test
    fun `a goodbye that another device sees while the name is said here is over`() = runComposeUiTest {
        heirs = mapOf(2 to "Skaii")
        hatches()
        watch(3_000, "what it has written") { there("letter") }
        handover = null
        keeper.look()
        until("the end of that") { keeper.state.value.garden?.handover == null }
        assertFalse(there("letter"))
        assertTrue(sign("Skaii"))
        val was = column("it")
        watch(60_000, "it goes") { abs(column("it") - was) > 3 }
        watch(6_000, "the sign is gone") { !sign("Skaii") }
    }

    @Test
    fun `one that has chosen its name itself is told nothing, and they go at once`() = runComposeUiTest {
        hatches()
        val was = column("it")
        watch(6_000, "they go") { assertFalse(there("letter")); column("it") < was - 3 }
    }

    /** A sign with [words] on it is out there. It says nothing to a screen reader, so it is known by its letters only. */
    private fun ComposeUiTest.sign(words: String): Boolean = there("sign.$words")
}
