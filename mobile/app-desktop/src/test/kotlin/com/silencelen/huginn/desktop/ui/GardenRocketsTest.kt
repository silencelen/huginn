package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.BuddyIdea
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlinx.coroutines.CompletableDeferred
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Something large is done, and the buddy has three rockets for its person: how they stand in the garden, how it lights them, and what they open into. */
@OptIn(ExperimentalTestApi::class)
class GardenRocketsTest : GardenRig() {
    private val told get() = asked.count { it == "/v1/garden/rockets" }
    /** The column of the garden in the middle of what they see. */
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX
    private fun ComposeUiTest.stand() = there("rockets.now")
    private fun ComposeUiTest.burn() = there("rockets.lit")
    private fun ComposeUiTest.says(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun evening(on: GardenRockets = itsRockets) {
        night = true
        rockets = on
    }

    /** The garden has heard of that, and not a frame has gone by since. */
    private fun hears(what: String, done: () -> Boolean) {
        val reads = keeper.state.value.reads
        keeper.look()
        val end = System.nanoTime() + 10_000_000_000
        while (keeper.state.value.reads <= reads || !done()) { check(System.nanoTime() < end) { "nobody has heard of $what" }; Thread.sleep(3) }
    }

    /** What is in one of its colours in the sky: how much of that, and the column and the row in the middle of it. */
    private class Seen(val many: Int, val column: Float, val row: Float) { override fun toString() = "$many at $column, $row" }
    private val colours = listOf(0xFFFFD35A, 0xFFFF8FC8, 0xFF7ACBFF).map(::Color)
    private fun ComposeUiTest.sky(rows: IntRange = 36..93): List<Seen> {
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        val zero = spot(0, 0)
        val lines = spot(0, rows.first).y.toInt().coerceAtLeast(0) until spot(0, rows.last + 1).y.toInt().coerceAtMost(all.height)
        val seen = colours.map { Triple(ArrayList<Int>(), ArrayList<Int>(), it) }
        for (y in lines step PX) for (x in 1 until all.width step PX) { val ink = all[x, y]; for ((xs, ys, colour) in seen) if (ink == colour) { xs += ((x - zero.x) / PX).toInt(); ys += ((y - zero.y) / PX).toInt() } }
        return seen.map { (xs, ys) -> if (xs.isEmpty()) Seen(0, 0f, 0f) else Seen(xs.size, (xs.min() + xs.max()) / 2f, (ys.min() + ys.max()) / 2f) }
    }

    // ------------------------------------------------------------ before their eyes

    @Test
    fun `whoever comes sees it light them and all three open and the server hears of that once`() = runComposeUiTest {
        evening()
        show()
        assertTrue(stand(), "they stand there")
        assertEquals(180f, column("rockets.now"), 1f)
        // All there is to be seen of it is in view.
        assertTrue(looksAt() - 60 <= 140 && looksAt() + 60 >= 226 + 16, "they look at ${looksAt()}")
        assertEquals(226f, column("it"), 1.5f)
        watch(6_000, "it lights them") { burn() }
        assertFalse(stand())
        assertEquals(202f, column("it"), 1.5f)
        val from = mainClock.currentTime
        val opens = LongArray(3)
        val stands = ArrayList<Pair<Long, Float>>()
        watch(9_300, "the last of them is out", look = {
            assertEquals(0, told, "before the last is out")
            val at = mainClock.currentTime - from
            if (at >= 1_500) { assertEquals(226f, column("it"), 1.5f, "it is out of the way at $at"); stands += at to feet("it") }
            if (at % 5 == 0L) sky().forEachIndexed { i, it -> if (opens[i] == 0L && it.many > 12) opens[i] = at }
        }) { mainClock.currentTime - from >= 9_000 }
        val ground = stands.maxOf { it.second }
        val hops = stands.filter { it.second < ground - PX }.map { it.first }
        // Each goes up for a while first, and is white as it opens.
        for ((i, at) in listOf(1_700L, 3_950L, 6_200L).withIndex()) {
            assertTrue(opens[i] - at in 0L..500L, "${opens.toList()}")
            assertTrue(hops.any { it - at in 0L..500L }, "it hops at that: $hops")
        }
        until("the server is told") { told == 1 }
        assertEquals("""rockets {"day":"2025-12-22"}""", asked.single { it.startsWith("rockets") })
        assertFalse(burn() || stand(), "there is nothing left of them")
        pass(4_000)
        assertFalse(visit.watches)
        pass(20_000)
        assertFalse(burn() || stand() || there("bursts"))
        assertEquals(1, told)
    }

    @Test
    fun `each of them opens at its place and in its colour`() = runComposeUiTest {
        evening()
        show()
        watch(6_000, "it lights them") { burn() }
        for ((i, place) in listOf(170 to 72, 180 to 66, 190 to 70).withIndex()) {
            pass(if (i == 0) 2_100 else 2_250)
            val seen = sky()[i]
            assertTrue(seen.many > 20 && abs(seen.column - place.first) <= 2, "$i opens at $seen")
            assertTrue(seen.row in place.second - 4f..place.second + 8f, "$i opens at $seen, and sinks a little")
        }
    }

    @Test
    fun `on its way up each of them is seen from the grass to where it opens`() = runComposeUiTest {
        evening()
        show()
        watch(6_000, "it lights them") { burn() }
        pass(1_000)
        val light = Color(0xFFFFF4BD)
        // Between the grass and the sky there are the hills.
        fun row(): Int? {
            val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
            return (40..150).firstOrNull { all[spot(170, it).x.toInt(), spot(170, it).y.toInt()] == light }
        }
        val rows = (0 until 8).map { row().also { pass(80) } }
        assertTrue(rows.all { it != null }, "$rows")
        assertTrue(rows.zipWithNext().all { (a, b) -> b!! < a!! } && rows.first()!! > 94 && rows.last()!! < 90, "$rows")
    }

    @Test
    fun `they are behind what stands there`() = runComposeUiTest {
        // Something high on the left of it: the middle of the first is behind that.
        ends = List(300) { if (it < 175) 0 else 94 }
        evening()
        show()
        watch(6_000, "it lights them") { burn() }
        pass(2_100)
        val seen = sky()[0]
        assertTrue(seen.many in 1..200 && seen.column >= 175, "$seen")
    }

    @Test
    fun `a few words say what they are for while it does that`() = runComposeUiTest {
        evening()
        show()
        watch(6_000, "it lights them") { burn() }
        assertTrue(says("A project is finished."))
        assertEquals(LiveRegionMode.Polite, node("why").fetchSemanticsNode().config[SemanticsProperties.LiveRegion], "and whoever does not see them is told")
        watch(16_000, "it is over") { !visit.watches }
        settle()
        assertFalse(there("why"))
        rockets = itsRockets.copy(day = "2025-12-23", why = GardenRockets.DAY)
        keeper.look()
        until("the next ones") { there("why") }
        assertTrue(says("That was a very long day."))
    }

    // ------------------------------------------------------------ they wait for somebody

    @Test
    fun `whoever has walked on is led there by a press on the buddy`() = runComposeUiTest {
        evening()
        show()
        watch(4_000, "it goes to them") { visit.watches }
        press(Key.MoveHome)
        watch(4_000, "nobody looks") { !visit.watches }
        pass(8_000)
        assertTrue(inView("it") && !inView("rockets.now"), "it has come along with them")
        assertEquals(0, told)
        tap("it")
        assertEquals(1, pets, "a press pets it all the same")
        watch(8_000, "it lights them") { burn() }
        assertTrue(inView("rockets.lit") && inView("it"))
        watch(12_000, "the server is told") { told == 1 }
        // After that a press is one, and takes nobody anywhere.
        watch(8_000, "it is over") { !visit.watches }
        press(Key.MoveHome)
        pass(9_000)
        val at = looksAt()
        tap("it")
        pass(1_000)
        assertEquals(at, looksAt(), 1f)
        assertEquals(2, pets)
    }

    @Test
    fun `so they are by a press on one of them`() = runComposeUiTest {
        size = DpSize(240.dp, TALL.dp)
        evening()
        show()
        watch(4_000, "it goes to them") { visit.watches }
        press(Key.MoveHome)
        watch(4_000, "nobody looks") { !visit.watches }
        // Here the rockets are at the edge of what they see, and the rest is not there.
        repeat(2) { onNodeWithTag(GARDEN_TAG).performTouchInput { down(Offset(200f, 60f)); repeat(10) { moveBy(Offset(-(52.5f * PX + 18) / 10, 0f)) }; advanceEventTime(120); up() }; settle() }
        pass(2_000)
        assertTrue(inView("rockets.now") && looksAt() + 40 < 192, "they look at ${looksAt()}")
        assertFalse(visit.watches)
        node("rockets").fetchSemanticsNode().config.let { assertEquals("Its rockets" to "Light them", it[SemanticsProperties.ContentDescription].single() to it[SemanticsActions.OnClick].label) }
        assertTrue(canBeHeard("rockets"))
        tap("rockets")
        assertNull(visit.card)
        watch(8_000, "it lights them") { burn() }
        watch(12_000, "the server is told") { told == 1 }
        assertEquals(0, pets)
    }

    @Test
    fun `whoever is somewhere else in the garden is taken to them once`() = runComposeUiTest {
        night = true
        show()
        press(Key.MoveHome)
        pass(1_500)
        runOnUiThread { visit.show(GardenCard.Elder(1)) }
        settle()
        rockets = itsRockets
        hears("them") { keeper.state.value.rocketing() != null }
        repeat(30) { pass(100); assertFalse(visit.watches, "not while they read of something") }
        tap("card.close")
        watch(8_000, "it lights them") { burn() }
        assertTrue(inView("rockets.lit"))
        watch(12_000, "the server is told") { told == 1 }
    }

    @Test
    fun `by day there are none and in the dark they are there as soon as the server says so`() = runComposeUiTest {
        rockets = itsRockets.copy(now = false)
        show()
        pass(5_000)
        assertFalse(stand() || visit.watches)
        // It is dark by its own clock before the picture of the land is.
        rockets = itsRockets
        keeper.look()
        watch(20_000, "it lights them", look = { Thread.sleep(1) }) { burn() }
        assertFalse(keeper.state.value.land!!.night)
    }

    // ------------------------------------------------------------ what comes between

    @Test
    fun `whoever leaves in the middle of that sees it from the beginning the next time`() = runComposeUiTest {
        evening()
        show()
        watch(6_000, "it lights them") { burn() }
        pass(3_000)
        open = false
        settle()
        assertEquals(0, told)
        open = true
        until("the garden") { there("silo") }
        assertTrue(stand(), "they stand there again")
        watch(8_000, "it lights them") { burn() }
        watch(12_000, "the server is told") { told == 1 }
        // Whoever leaves now has seen them.
        open = false
        settle()
        open = true
        until("the garden") { there("silo") }
        pass(6_000)
        assertFalse(stand() || burn())
        assertEquals(1, told)
    }

    @Test
    fun `on a phone that is turned it begins once more and is told once`() = runComposeUiTest {
        evening()
        show()
        watch(6_000, "it lights them") { burn() }
        pass(1_000)
        turns(DpSize(TALL.dp, WIDE.dp))
        watch(8_000, "it lights them") { burn() }
        assertEquals(0, told)
        watch(12_000, "the server is told") { told == 1 }
        pass(10_000)
        assertEquals(1, told)
    }

    @Test
    fun `where they have been seen on another device it lights none and what burns already burns to its end`() = runComposeUiTest {
        evening()
        show()
        watch(4_000, "it goes to them") { visit.watches }
        rockets = null
        hears("that") { keeper.state.value.garden!!.rockets == null }
        pass(500)
        assertFalse(visit.watches || stand() || burn())
        rockets = itsRockets.copy(day = "2025-12-23")
        keeper.look()
        watch(20_000, "it lights the next ones", look = { Thread.sleep(1) }) { burn() }
        rockets = null
        hears("that") { keeper.state.value.garden!!.rockets == null }
        pass(2_000)
        assertTrue(burn() && sky()[0].many > 0)
        pass(5_000)
        assertTrue(sky()[2].many > 0, "the last of them")
        watch(12_000, "it is over") { !visit.watches }
        assertEquals(0, told, "who has seen them first has said so")
    }

    @Test
    fun `while the server has not heard yet that they are out they are`() = runComposeUiTest {
        evening()
        val slow = CompletableDeferred<Unit>().also { hears = it }
        show()
        until("all of them") { told == 1 }
        open = false
        settle()
        open = true
        until("the garden") { there("silo") }
        pass(3_000)
        assertFalse(stand() || visit.watches)
        slow.complete(Unit)
        until("it has heard") { rockets == null }
        assertEquals(1, told)
    }

    @Test
    fun `what is here from another evening is not lit before the garden has said so again`() = runComposeUiTest {
        evening()
        open = false
        show()
        down = true
        passed += 3 * 3_600_000
        open = true
        until("the garden") { there("it") }
        repeat(30) { pass(100); assertFalse(visit.watches) }
        down = false
        keeper.look()
        watch(9_000, "it lights them", look = { Thread.sleep(1) }) { burn() }
    }

    @Test
    fun `what it would like to make it asks once they are out`() = runComposeUiTest {
        evening()
        buddy.value = there.copy(view = there.view!!.copy(idea = BuddyIdea(7, 5, "I would like to paint our house by night.", "snack")))
        show()
        watch(20_000, "the server is told", look = { assertNull(visit.card) }) { told == 1 }
        watch(20_000, "and then it asks") { visit.card == GardenCard.Idea(7) }
    }

    // ------------------------------------------------------------ where nothing moves

    /** In a narrow window nothing of these is in view from where it lives. */
    private val farOff = itsRockets.copy(at = listOf(250, 155), from = listOf(228, 155), stand = listOf(214, 156))

    @Test
    fun `where nothing moves whoever comes finds them in view with the buddy beside them`() = runComposeUiTest {
        size = DpSize(240.dp, TALL.dp)
        evening(farOff)
        show(moves = false)
        for (what in listOf("rockets.now", "rockets", "it")) assertTrue(whole(what), "$what, and they look at ${looksAt()}")
        assertEquals(0, told)
        // Whoever goes on from there stays where they go.
        press(Key.MoveHome)
        settle()
        hears("nothing new") { true }
        pass(3_000)
        assertFalse(inView("rockets.now"))
        runOnUiThread { visit.goToSight() }
        settle()
        assertTrue(whole("rockets.now"), "they have asked for what there is to be seen, and look at ${looksAt()}")
        tap("rockets")
        until("the server is told") { told == 1 }
    }

    @Test
    fun `where nothing moves nobody is taken anywhere because it gets dark`() = runComposeUiTest {
        size = DpSize(240.dp, TALL.dp)
        night = true
        show(moves = false)
        val at = looksAt()
        rockets = farOff
        hears("them") { keeper.state.value.rocketing() != null }
        pass(3_000)
        assertEquals(at, looksAt(), 1f)
        assertFalse(inView("rockets.now"))
        runOnUiThread { visit.goToSight() }
        settle()
        assertTrue(whole("rockets.now") && whole("rockets"), "they look at ${looksAt()}")
        assertEquals(0, told)
    }

    @Test
    fun `where nothing moves they stand there and a press says what they were for`() = runComposeUiTest {
        evening()
        show(moves = false)
        pass(3_000)
        assertTrue(stand() && inView("rockets.now") && !burn())
        assertEquals(0, told)
        tap("it")
        assertTrue(stand(), "nor does it light them by itself")
        assertEquals("Its rockets" to "Look at them", node("rockets").fetchSemanticsNode().config.let { it[SemanticsProperties.ContentDescription].single() to it[SemanticsActions.OnClick].label })
        tap("rockets")
        assertEquals("2025-12-22", (visit.card as? GardenCard.Rockets)?.rockets?.day)
        assertEquals("Its rockets", node("card").fetchSemanticsNode().config[SemanticsProperties.PaneTitle])
        assertTrue(says("A project is finished."))
        until("the server is told") { told == 1 }
        assertFalse(stand(), "that was for these")
        assertTrue(says("A project is finished."), "and the card is there until it is closed")
        tap("card.close")
        pass(2_000)
        assertFalse(there("card"))
        assertEquals(1, told)
    }
}
