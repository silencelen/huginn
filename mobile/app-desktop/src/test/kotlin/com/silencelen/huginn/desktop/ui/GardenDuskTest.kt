package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.GardenSun
import com.silencelen.huginn.data.GardenSunset
import com.silencelen.huginn.ui.buddy.GARDEN_TAG
import com.silencelen.huginn.ui.buddy.GardenCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The evening in the garden goes by the sun: it goes down behind the hills, and what waits for somebody goes on in the dark. */
@OptIn(ExperimentalTestApi::class)
class GardenDuskTest : GardenRig() {
    private fun told(what: String) = asked.count { it == "/v1/garden/$what" }
    private fun ComposeUiTest.looksAt() = 140 + (size.width.value / 2f - left("silo")) / PX

    /** The columns and rows of the garden in which the sun is painted. Null: nowhere. */
    private fun ComposeUiTest.sun(): Pair<IntRange, IntRange>? {
        val ink = Color(0xFFFFC080)
        val all = onNodeWithTag(GARDEN_TAG).captureToImage().toPixelMap()
        val zero = spot(0, 0)
        val some = (0 until all.height).flatMap { y -> (0 until all.width).filter { x -> all[x, y] == ink }.map { x -> ((x - zero.x + 1) / PX).toInt() to ((y - zero.y + 1) / PX).toInt() } }
        if (some.isEmpty()) return null
        return some.minOf { it.first }..some.maxOf { it.first } to some.minOf { it.second }..some.maxOf { it.second }
    }

    private fun evening(from: Long, to: Long) {
        dusk = true
        // A hill on the right of it that is higher than the others.
        ends = List(300) { if (it < 182) 90 else 60 }
        sunset = GardenSunset(from, to, listOf(GardenSun(listOf(180, 70), 40)), "sunset")
    }

    @Test
    fun `the sun goes down behind the hills until it is dark whether the server says so or not`() = runComposeUiTest {
        evening(from = -10_000, to = 30_000)
        show()
        val from = mainClock.currentTime
        // Its first rows are over the hill on the left still. What is behind the other one nobody sees.
        val (columns, rows) = sun()!!
        assertEquals(173..181, columns)
        assertTrue(rows.first in 73..76 && rows.last == minOf(89, rows.first + 14), "$rows")
        val reads = keeper.state.value.reads
        val seen = ArrayList<Int>()
        while (sun() != null) { seen += sun()!!.second.first; pass(500); check(mainClock.currentTime < from + 40_000) { "it does not go down" } }
        assertTrue(seen.zipWithNext().all { (a, b) -> b - a in 0..1 }, "$seen")
        assertTrue(seen.last() == 89, "until nothing of it is over the hills: $seen")
        watch(40_000, "it is gone") { !there("sun.0") }
        assertTrue(mainClock.currentTime - from in 27_000..31_000, "${mainClock.currentTime - from}")
        assertEquals(reads, keeper.state.value.reads)
    }

    @Test
    fun `whoever comes back finds it where it is by then`() = runComposeUiTest {
        evening(from = 0, to = 400_000)
        show()
        assertEquals(63, sun()!!.second.first)
        open = false
        settle()
        down = true
        passed += 100_000
        open = true
        until("the garden") { there("silo") }
        assertEquals(73, sun()!!.second.first)
    }

    @Test
    fun `where nothing moves it goes down as well`() = runComposeUiTest {
        evening(from = 0, to = 40_000)
        show(moves = false)
        val was = sun()!!.second.first
        pass(5_000)
        assertTrue(sun()!!.second.first - was in 4..6, "${sun()!!.second.first} after $was")
    }

    @Test
    fun `before it goes down and once it is dark there is none`() = runComposeUiTest {
        show()
        assertFalse(there("sun.0"))
        assertNull(sun())
        // It has begun by now, and a while later it is over.
        evening(from = 0, to = 6_000)
        keeper.look()
        until("the sun") { there("sun.0") }
        watch(8_000, "it is dark") { !there("sun.0") }
        assertNull(sun())
    }

    // ------------------------------------------------------------ what waits, in the dark

    /** It is dark, and not yet time for bed. */
    private fun inTheDark() { night = true; late = false }

    @Test
    fun `there is a party in the dark`() = runComposeUiTest {
        stand = listOf(270, 154)
        inTheDark()
        party = "grown"
        show()
        until("the first of them") { there("guest2") }
        assertTrue(inView("it") && inView("guest2"))
        watch(30_000, "the server is told, or on its way to be") { visit.watches && there("glitter") }
        until("the server is told") { told("party/grown/seen") == 1 }
        watch(30_000, "they are up there again") { !there("guest1") && !there("guest2") }
    }

    @Test
    fun `they have a cake in the dark`() = runComposeUiTest {
        inTheDark()
        years = 2
        show()
        watch(12_000, "the old ones come down") { there("guest1") && there("guest2") }
        watch(14_000, "the candles go out") { there("cake.blown") }
        until("the server is told") { told("cake/had") == 1 }
    }

    @Test
    fun `it tells of its trip in the dark`() = runComposeUiTest {
        inTheDark()
        far = true
        story = itsStory
        show()
        watch(20_000, "what it tells") { (visit.card as? GardenCard.Story)?.story?.seq == 1L }
        until("the server is told") { told("stories/1/heard") == 1 }
    }

    @Test
    fun `it leaves for a trip in the dark`() = runComposeUiTest {
        inTheDark()
        far = true
        trip = packs
        show()
        watch(60_000, "it has left") { told("outing/1/left") == 1 }
    }

    @Test
    fun `an old one says goodbye in the dark`() = runComposeUiTest {
        inTheDark()
        egg = listOf(215, 152)
        handover = 2
        show()
        until("the old one") { there("old") }
        watch(60_000, "it is up there") { told("elders/2/home") == 1 }
    }

    @Test
    fun `and whoever is there in the evening is taken to it until it is time for bed`() = runComposeUiTest {
        egg = listOf(110, 152)
        handover = 2
        inTheDark()
        buddy.value = there.copy(view = there.view!!.copy(buddy = there.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep"))))
        show()
        until("the old one") { there("old") }
        press(Key.MoveEnd)
        pass(3_000)
        assertFalse(inView("old"), "they all sleep")
        // Somebody is up with them, and it is as dark as it was.
        buddy.value = there
        until("the old one") { inView("old") }
    }
}
