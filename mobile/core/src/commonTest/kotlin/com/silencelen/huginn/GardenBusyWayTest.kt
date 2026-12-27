package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenBusy
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenFetch
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenThrow
import com.silencelen.huginn.ui.GardenWay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** With its can along its bed and back: that way is over the grass, and it can stop anywhere on it. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenBusyWayTest {
    private fun leg(x: Int, ms: Long, clip: String = "now") = GardenLeg(listOf(x, 227), ms, clip = clip)
    private val waters = GardenBusy(
        does = "waters", at = listOf(776, 227), right = true,
        way = listOf(leg(776, 5_000), leg(776, 1_200, "walk"), leg(812, 3_000), leg(812, 2_000, "walk"), leg(872, 200, "walk"), leg(868, 3_000), leg(868, 3_200, "walk"), leg(772, 200, "walk")),
    )
    private val way = GardenWay.of(waters)

    @Test
    fun `the way it goes along at home is read by the rules of those out there`() {
        assertEquals(8, way.size)
        assertEquals(17_800, GardenWay(way, right = true).long)
        assertEquals(emptyList(), GardenWay.of(waters.copy(way = emptyList())))
        assertEquals(emptyList(), GardenWay.of(waters.copy(at = listOf(780, 227))), "it does not begin where it is")
        assertEquals(emptyList(), GardenWay.of(waters.copy(at = null)))
        assertEquals(emptyList(), GardenWay.of(waters.copy(way = waters.way.map { it.copy(at = listOf(3)) })))
    }

    private val sheet = BuddySheet(key = "s", size = 32, frames = listOf(listOf("a")), palette = mapOf("a" to "#112233"), clips = mapOf("now" to listOf(listOf(0.0, 400.0)), "walk" to listOf(listOf(0.0, 140.0), listOf(0.0, 140.0))))
    private fun buddy(pose: String = "idle") = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose))), sheet = sheet)
    private val state = MutableStateFlow(buddy())
    private val home = GardenGround(stand = 286 to 240, across = 124..890, down = 226..252)
    private val bed = GardenGround(stand = 776 to 227, across = 124..890, down = 226..252, stops = listOf(776), right = true, way = way)
    private var view = 700..950
    private var life: Job? = null

    private fun TestScope.stroll(): GardenStroll = GardenStroll({ currentTime }, { 0.5f }).also { it.looks = { view } }
    private val GardenStroll.spot: GardenSpot get() = at.value!!
    private fun TestScope.lives(s: GardenStroll, ground: GardenGround) {
        life?.cancel()
        runCurrent()
        life = backgroundScope.launch { s.live(state, ground) }
        runCurrent()
    }
    private fun TestScope.pass(s: GardenStroll, ms: Long, look: (GardenSpot) -> Unit = {}) {
        val end = currentTime + ms
        while (currentTime < end) { advanceTimeBy(4); runCurrent(); look(s.spot) }
    }

    /** It waters, and is on the third stretch of its way: it goes along the bed. */
    private fun TestScope.waters(s: GardenStroll) {
        s.put(bed)
        lives(s, bed)
        pass(s, 9_700)
        assertTrue(s.spot.leg == 3 && s.spot.x in 813..871, "${s.spot}")
    }
    private fun aWay(all: List<GardenSpot>, most: Int = 1) { for ((a, b) in all.zipWithNext()) assertTrue(abs(a.x - b.x) <= most && abs(a.y - b.y) <= most, "$a to $b") }

    @Test
    fun `it goes along with it and back again and again`() = runTest {
        val s = stroll()
        s.put(bed)
        assertEquals(GardenSpot(776, 227, mirrored = true, leg = 0), s.spot)
        lives(s, bed)
        val all = mutableListOf<GardenSpot>()
        pass(s, 40_000) { all += it }
        assertEquals((0..7).toSet(), all.mapNotNull { it.leg }.toSet())
        assertTrue(all.all { it.x in 772..872 && it.y == 227 && it.up == 0 })
        assertTrue(all.filter { it.leg == 0 }.all { it.mirrored && it.clip == BuddyClips.NOW }, "to its bed it looks")
        aWay(all)
    }

    @Test
    fun `whoever pets it on that way stops it and it goes on from there`() = runTest {
        val s = stroll()
        waters(s)
        state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, sheet))
        pass(s, 40)
        val petted = s.spot
        assertEquals(BuddyClips.NOW, petted.clip)
        pass(s, 1_900) { assertEquals(petted, it, "it stays, with its can") }
        state.value = state.value.copy(act = null)
        val all = mutableListOf(s.spot)
        pass(s, 1_600) { all += it }
        aWay(all)
        assertTrue(all.last().x > petted.x + 10 && all.last().leg == 3 || all.last().leg!! > 3, "${all.last()}")
        // Under a hand as well, and it is not gone from under that.
        s.held = true
        pass(s, 40)
        val held = s.spot
        pass(s, 9_000) { assertEquals(held, it) }
        s.held = false
        all.clear()
        pass(s, 400) { all += it }
        aWay(all)
    }

    @Test
    fun `somebody can play with it wherever it is on that way`() = runTest {
        val s = stroll()
        s.put(bed)
        lives(s, bed)
        pass(s, 18_000) { assertTrue(s.plays(state.value) && !s.rides, "$it") }
        pass(s, 9_700)
        val was = s.spot
        assertTrue(was.leg != null && was.x != 776)
        assertTrue(s.begin(state.value) { at, pace -> GardenFetch(820 to 246, GardenThrow(820, 0, 760, 44), at, 226..252, pace) })
        assertEquals(was.x to was.y, s.spot.x to s.spot.y)
        val all = mutableListOf(s.spot)
        while (s.play.value != null) pass(s, 4) { all += it }
        // It runs after that.
        aWay(all, most = 2)
        assertTrue(all.all { it.leg == null }, "it has put its can down for that")
        pass(s, 8_000)
        assertTrue(s.spot.leg != null, "it waters again: ${s.spot}")
    }

    @Test
    fun `what is new it takes along from where it is and does not finish its round before`() = runTest {
        val s = stroll()
        waters(s)
        val was = s.spot
        var errand: GardenErrand? = GardenErrand("w1", null, 740 to 238)
        s.errand = { errand }
        s.delivered = { errand = null }
        pass(s, 40)
        assertTrue(s.spot.carries == "w1" && s.spot.leg == null && abs(s.spot.x - was.x) <= 1, "${s.spot}")
        while (errand != null) pass(s, 20)
        pass(s, 9_000)
        assertTrue(s.spot.leg != null, "and then it waters again")
    }

    @Test
    fun `when there is something else to do it goes there from where it is`() = runTest {
        for (next in listOf(home, GardenGround(stand = 850 to 227, across = 124..890, down = 226..252, stops = listOf(850), right = true))) {
            val s = stroll()
            waters(s)
            val all = mutableListOf(s.spot)
            lives(s, next)
            pass(s, 9_000) { all += it; assertNull(it.leg) }
            aWay(all)
            if (next !== home) assertEquals(GardenSpot(850, 227, mirrored = true), s.spot)
        }
    }

    @Test
    fun `it goes to sleep without its can`() = runTest {
        val s = stroll()
        waters(s)
        state.value = buddy(pose = "asleep")
        lives(s, home)
        pass(s, 400)
        assertNull(s.spot.leg)
        val was = s.spot
        pass(s, 4_000) { assertEquals(was, it, "before their eyes it stays where it is") }
        view = 200..400
        pass(s, 400)
        assertEquals(286 to 240, s.spot.x to s.spot.y)
    }

    @Test
    fun `whoever looks away for a while finds it where it was or at what it does by then`() = runTest {
        val s = stroll()
        waters(s)
        val was = s.spot
        life?.cancel()
        runCurrent()
        s.keepUp(bed, pauses = true)
        pass(s, 5_000)
        lives(s, bed)
        pass(s, 8)
        assertTrue(s.spot.leg == was.leg && abs(s.spot.x - was.x) <= 1, "$was, ${s.spot}")
        // Hours later it is somewhere else, and nobody has seen it go.
        life?.cancel()
        runCurrent()
        s.keepUp(bed, pauses = true)
        advanceTimeBy(3_600_000)
        val picks = GardenGround(stand = 850 to 227, across = 124..890, down = 226..252, stops = listOf(850), right = true)
        lives(s, picks)
        pass(s, 40)
        assertEquals(850 to 227, s.spot.x to s.spot.y)
        assertNull(s.spot.leg)
    }

    @Test
    fun `where nothing moves it stands at the end of its bed with its can`() = runTest {
        val s = stroll()
        waters(s)
        life?.cancel()
        runCurrent()
        s.keepUp(bed)
        assertEquals(GardenSpot(776, 227, mirrored = true, leg = 0), s.spot)
        s.keepUp(home.copy(stand = 740 to 240))
        assertEquals(GardenSpot(740, 240), s.spot)
    }
}
