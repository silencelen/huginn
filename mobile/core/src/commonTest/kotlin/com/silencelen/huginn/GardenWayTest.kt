package com.silencelen.huginn

import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenLeg
import com.silencelen.huginn.data.GardenOuting
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.GardenRoast
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStones
import com.silencelen.huginn.ui.GardenStretch
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenWay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The way the buddy goes along by itself on its trip: out on its surfboard, and in again on a wave. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenWayTest {
    // Four seconds on the shore, twelve out, two and a half there, and eight in.
    private val surf = listOf(
        GardenStretch(2_170 to 200, 4_000), GardenStretch(2_170 to 200, 12_000), GardenStretch(2_350 to 188, 2_500), GardenStretch(2_350 to 188, 8_000),
    )
    // Down with a hop in the middle, and up again on foot.
    private val ski = listOf(
        GardenStretch(1_520 to 226, 3_000), GardenStretch(1_520 to 226, 2_000), GardenStretch(1_590 to 238, 1_000, up = 26), GardenStretch(1_620 to 243, 2_000),
        GardenStretch(1_690 to 254, 1_500), GardenStretch(1_690 to 254, 9_000, clip = BuddyClips.WALK),
    )

    @Test
    fun `it goes along that by the clock and over and over`() {
        val way = GardenWay(surf, right = false)
        assertEquals(26_500, way.long)
        assertEquals(4_000, way.rests)
        fun at(ms: Long) = way.at(ms).let { Triple(it.x, it.y, it.leg) }
        assertEquals(Triple(2_170, 200, 0), at(0))
        assertEquals(Triple(2_170, 200, 1), at(4_000))
        assertEquals(Triple(2_260, 194, 1), at(10_000))
        assertEquals(Triple(2_350, 188, 2), at(17_000))
        assertEquals(Triple(2_260, 194, 3), at(22_500))
        assertEquals(Triple(2_170, 200, 0), at(26_500))
        assertEquals(at(10_000), at(10_000 + 5 * 26_500))
        assertEquals(Triple(2_170, 200, 0), at(-50), "before it has set out it has not")
    }

    @Test
    fun `what goes along with it on some of that has been there since the first of those`() {
        val way = GardenWay(surf, right = false)
        assertEquals(0, way.since(3_999, listOf(1, 2)), "it is not on any of them")
        assertEquals(500, way.since(4_500, listOf(1, 2)))
        assertEquals(12_300, way.since(16_300, listOf(1, 2)), "they follow each other")
        assertEquals(300, way.since(16_300, listOf(2)))
        assertEquals(1_500, way.since(20_000, listOf(3, 0)))
        assertEquals(1_500, way.since(20_000 + 3 * 26_500, listOf(3)), "each time anew")
        assertEquals(700, way.since(26_500 + 700, listOf(3, 0)), "a new round is a new beginning")
    }

    @Test
    fun `it looks where it goes and where it stands as it did before that`() {
        val way = GardenWay(surf, right = false)
        assertFalse(way.at(1_000).mirrored, "as it stood there")
        assertTrue(way.at(5_000).mirrored, "out")
        assertTrue(way.at(17_000).mirrored, "it waits for its wave, out there")
        assertFalse(way.at(20_000).mirrored, "in")
        assertTrue(GardenWay(surf, right = true).at(1_000).mirrored)
        assertFalse(GardenWay(surf, right = true).at(26_500 + 1_000).mirrored, "it has come in by then")
    }

    @Test
    fun `it is in the air in the middle of a hop and goes up again on foot`() {
        val way = GardenWay(ski, right = true)
        assertEquals(0, way.at(4_999).up)
        assertEquals(26, way.at(5_500).up)
        assertEquals(0, way.at(6_000).up)
        assertEquals(BuddyClips.NOW, way.at(5_500).clip)
        assertEquals(BuddyClips.WALK, way.at(12_000).clip)
        assertFalse(way.at(12_000).mirrored)
    }

    @Test
    fun `what a server says without any sense in it is no way`() {
        fun of(vararg legs: GardenLeg, at: List<Int>? = listOf(5, 6)) = GardenWay.of(GardenOuting(at = at, way = legs.toList()))
        assertEquals(listOf(GardenStretch(5 to 6, 900), GardenStretch(9 to 6, 200, up = 3, clip = "walk")), of(GardenLeg(listOf(5, 6), 900), GardenLeg(listOf(9, 6), 200, 3, "walk")))
        assertEquals(emptyList(), of())
        assertEquals(emptyList(), of(GardenLeg(listOf(5, 6), 9_000)), "one place is no way")
        assertEquals(emptyList(), of(GardenLeg(listOf(5, 6), 0), GardenLeg(listOf(9, 6), 0)), "that would never end")
        assertEquals(emptyList(), of(GardenLeg(listOf(5, 6), 900), GardenLeg(listOf(9), 900)))
        assertEquals(emptyList(), of(GardenLeg(listOf(7, 6), 900), GardenLeg(listOf(9, 6), 900)), "it does not begin where it is")
        assertEquals(listOf(0L, 5_000L), of(GardenLeg(listOf(5, 6), -7), GardenLeg(listOf(9, 6), 5_000)).map { it.ms })
    }

    // ------------------------------------------------------------ in the garden

    private val sheet = BuddySheet(key = "s", size = 32, frames = listOf(listOf("a")), palette = mapOf("a" to "#112233"), clips = mapOf("now" to listOf(listOf(0.0, 400.0)), "walk" to listOf(listOf(0.0, 140.0), listOf(0.0, 140.0))))
    private val state = MutableStateFlow(BuddyState(sheet = sheet))
    private val sea = GardenGround(2_170 to 200, 1_940..2_290, 226..250, stops = listOf(2_170), right = false, away = true, way = surf)
    private val fishes = GardenGround(1_958 to 226, 1_940..2_290, 226..250, stops = listOf(1_958), right = false, away = true)
    private var view = 1_930..2_384

    private fun TestScope.stroll() = GardenStroll({ currentTime }, { 0.5f }).also { it.looks = { view } }
    private val GardenStroll.spot: GardenSpot get() = at.value!!

    @Test
    fun `it rides for as long as it has that and what comes after that waits until it is ashore`() = runTest {
        val s = stroll()
        val first = launch { s.live(state, sea) }
        advanceTimeBy(500)
        assertEquals(0, s.spot.leg)
        assertFalse(s.rides, "it is on the shore")
        assertTrue(s.plays(state.value))
        advanceTimeBy(9_500)
        assertEquals(1, s.spot.leg)
        assertTrue(s.rides && s.spot.x in 2_255..2_262, "${s.spot}")
        assertFalse(s.plays(state.value), "nobody plays with it out there")
        // It is evening: it has something else to do now, somewhere else.
        first.cancel()
        val second = launch { s.live(state, fishes) }
        val ys = mutableSetOf<Int>()
        var last = s.spot
        while (s.spot.leg != null) { last = s.spot; ys += last.y; advanceTimeBy(20) }
        assertTrue(currentTime in 26_400..26_800, "at the end of that: $currentTime")
        assertTrue(ys.min() == 188 && ys.all { it <= 200 }, "it has not walked over the water")
        assertEquals(2_170 to 200, last.x to last.y)
        advanceTimeBy(15_000)
        assertEquals(1_958 to 226, s.spot.x to s.spot.y, "and then it is there")
        assertNull(s.spot.leg)
        second.cancel()
    }

    @Test
    fun `whoever pets it on its wave does not stop it`() = runTest {
        val s = stroll()
        val job = launch { s.live(state, sea) }
        advanceTimeBy(20_000)
        val x = s.spot.x
        state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, sheet))
        advanceTimeBy(2_000)
        assertTrue(s.spot.x < x - 30 && s.spot.leg == 3)
        state.value = state.value.copy(act = null)
        job.cancel()
    }

    @Test
    fun `whoever looks away for a while finds it where it is by then`() = runTest {
        val s = stroll()
        val first = launch { s.live(state, sea) }
        advanceTimeBy(8_000)
        first.cancel()
        s.keepUp(sea, pauses = true)
        advanceTimeBy(9_000)
        val again = launch { s.live(state, sea) }
        advanceTimeBy(100)
        assertEquals(2, s.spot.leg, "it went on by the clock")
        again.cancel()
        // Hours later it is at something else, and nobody has seen it come in.
        s.keepUp(sea, pauses = true)
        advanceTimeBy(3_600_000)
        val fish = launch { s.live(state, fishes) }
        advanceTimeBy(100)
        assertEquals(1_958 to 226, s.spot.x to s.spot.y)
        fish.cancel()
    }

    @Test
    fun `where nothing moves it stands on the shore with its board`() = runTest {
        val s = stroll()
        s.keepUp(sea)
        assertEquals(GardenSpot(2_170, 200, leg = 0), s.spot)
        val job = launch { s.live(state, sea) }
        advanceTimeBy(10_000)
        job.cancel()
        s.keepUp(sea)
        assertEquals(GardenSpot(2_170, 200, leg = 0), s.spot, "so it does when they have it stop")
        s.keepUp(fishes)
        assertEquals(GardenSpot(1_958, 226), s.spot)
    }

    @Test
    fun `it goes to sleep and is not out there any more`() = runTest {
        val s = stroll()
        val job = launch { s.live(state, sea) }
        advanceTimeBy(10_000)
        state.value = BuddyState(sheet = sheet.copy(clips = sheet.clips - "walk"))
        advanceTimeBy(300)
        assertEquals(2_170 to 200, s.spot.x to s.spot.y)
        job.cancel()
    }

    @Test
    fun `a game begins on the shore and it sets out anew after that`() = runTest {
        val s = stroll()
        val played = mutableListOf<GardenPlayed>()
        s.played = { played += it }
        val job = launch { s.live(state, sea) }
        advanceTimeBy(1_000)
        assertTrue(s.begin(state.value) { at, pace -> GardenRoast(at, 2_045 to 240, right = false, pace, chance = 0f) })
        advanceTimeBy(6_000)
        assertEquals(2_045 to 240, s.spot.x to s.spot.y)
        assertNull(s.spot.leg)
        s.touch { game, ms -> (game as GardenRoast).take(ms) }
        while (s.play.value != null) advanceTimeBy(100)
        assertEquals(listOf(GardenGame.Kind.ROAST), played.map { it.kind })
        advanceTimeBy(12_000)
        assertTrue(s.spot.leg != null && abs(s.spot.x - 2_170) < 200, "${s.spot}")
        job.cancel()
    }

    @Test
    fun `what they have played by then is told when they go`() = runTest {
        val s = stroll()
        val played = mutableListOf<GardenPlayed>()
        s.played = { played += it }
        val job = launch { s.live(state, fishes) }
        advanceTimeBy(500)
        s.begin(state.value) { at, pace -> GardenStones(at, 1_980 to 230, right = true, listOf(2_000 to 214, 2_020 to 201, 2_040 to 196), pace) }
        advanceTimeBy(3_000)
        s.touch { game, ms -> (game as GardenStones).throws(ms, 1f) }
        advanceTimeBy(500)
        assertEquals(emptyList(), played)
        s.letsGo()
        assertEquals(listOf(GardenPlayed(GardenGame.Kind.STONES, hops = 3)), played)
        s.letsGo()
        assertEquals(1, played.size, "once")
        job.cancel()
    }
}
