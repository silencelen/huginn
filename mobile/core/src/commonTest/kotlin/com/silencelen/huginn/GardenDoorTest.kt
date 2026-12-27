package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenDressing
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenFetch
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLadder
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStretch
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenThrow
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** In at the door of its library as it rains, and out again after that. And the long way to the pond, and back. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenDoorTest {
    /** As many steps to a column as the real one takes. */
    private val sheet = BuddySheet(
        key = "s", size = 32, frames = listOf(listOf("a")), palette = mapOf("a" to "#112233"),
        clips = mapOf("now" to listOf(listOf(0.0, 560.0)), "walk" to listOf(listOf(0.0, 130.0), listOf(0.0, 110.0), listOf(0.0, 130.0), listOf(0.0, 110.0)), "petted" to listOf(listOf(0.0, 300.0))),
    )
    private fun buddy(pose: String = "idle") = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose))), sheet = sheet)
    private val state = MutableStateFlow(buddy())

    private val sill = 396 to 217
    private val home = GardenGround(stand = 286 to 240, across = 124..890, down = 226..252)
    private val within = GardenGround(stand = sill, across = 124..890, down = 226..252, stops = listOf(396), right = false, door = true)
    private var view = 300..420
    private var life: Job? = null

    private fun TestScope.stroll(): GardenStroll = GardenStroll({ currentTime }, { 0.5f }).also { it.looks = { view } }
    private val GardenStroll.spot: GardenSpot get() = at.value!!
    private val GardenSpot.place get() = x to y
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

    /** What there was to be seen until that is [done], each place once. */
    private fun TestScope.until(s: GardenStroll, most: Long, what: String, look: (GardenSpot) -> Unit = {}, done: () -> Boolean): List<GardenSpot> {
        val from = currentTime
        val way = mutableListOf(s.spot)
        while (!done()) {
            assertTrue(currentTime - from < most, "$what: not within $most ms, ${s.spot}")
            pass(s, 4) { look(it); if (it != way.last()) way += it }
        }
        return way
    }
    private fun List<GardenSpot>.isAWay(most: Int = 1) { for ((a, b) in zipWithNext()) assertTrue(abs(a.x - b.x) <= most && abs(a.y - b.y) <= most, "$a to $b") }

    // ------------------------------------------------------------ in at its door

    @Test
    fun `whoever sees it as the rain begins sees it walk to the door and go in`() = runTest {
        val s = stroll()
        s.put(home.copy(stand = 330 to 246))
        lives(s, within)
        val way = until(s, 6_000, "it is in there") { s.spot.inside }
        way.isAWay()
        assertTrue(way.dropLast(1).none { it.inside })
        assertEquals(sill, way.last().place)
        // Over the grass, and only at the door up to that.
        assertTrue(way.filter { it.y < 226 }.all { it.x == 396 }, "${way.filter { it.y < 226 }}")
        pass(s, 20_000) { assertTrue(it.inside && it.place == sill, "it stays in there: $it") }
    }

    @Test
    fun `whoever comes by then does not see it at all`() = runTest {
        val s = stroll()
        s.put(within)
        assertTrue(s.spot.inside)
        lives(s, within)
        pass(s, 9_000) { assertTrue(it.inside && it.place == sill, "$it") }
        // They look at the other end of the garden, and are back.
        view = 700..820
        pass(s, 9_000) { assertTrue(it.inside, "$it") }
        view = 300..420
        pass(s, 9_000) { assertTrue(it.inside, "$it") }
        assertFalse(s.plays(state.value), "nobody plays with it out here")
    }

    @Test
    fun `in a window of another size it is in there still and not before the door for a moment`() = runTest {
        val s = stroll()
        s.put(within)
        lives(s, within)
        pass(s, 1_000)
        val seen = mutableListOf<GardenSpot>()
        val look = backgroundScope.launch { s.at.collect { seen += it!! } }
        for (size in listOf(IntRange.EMPTY, 200..500, 380..500)) {
            view = size
            lives(s, within.copy(across = 124..880))
            pass(s, 700)
            lives(s, within)
            pass(s, 700)
        }
        look.cancel()
        assertTrue(seen.all { it.inside && it.place == sill }, "${seen.firstOrNull { !it.inside }}")
    }

    @Test
    fun `where nobody sees the way it is in there at once`() = runTest {
        val s = stroll()
        view = 600..720
        s.put(home.copy(stand = 640 to 240))
        lives(s, within)
        until(s, 9_000, "in there") { s.spot.inside }.let { way -> assertTrue(way.all { it.x in 580..741 || it.x == 396 }, "${way.filter { it.x !in 580..741 }.take(5)}") }
    }

    @Test
    fun `once it is over it comes out at that door and goes about as on any day`() = runTest {
        val s = stroll()
        s.put(within)
        lives(s, within)
        pass(s, 2_000)
        lives(s, home)
        assertFalse(s.spot.inside)
        assertTrue(s.spot.x in 395..397 && s.spot.y in 217..218, "right there: ${s.spot}")
        val way = until(s, 9_000, "on the grass") { s.spot.y in 226..252 }
        way.isAWay()
        assertTrue(way.none { it.inside })
        pass(s, 9_000) { assertFalse(it.inside) }
    }

    @Test
    fun `whatever takes it out of there has it come out at the door first`() = runTest {
        val s = stroll()
        s.put(within)
        lives(s, within)
        pass(s, 1_000)
        var wish: GardenDressing? = GardenDressing("hat", 340 to 230)
        s.dressing = { wish }
        s.dresses = { wish = null }
        val way = until(s, 9_000, "its line") { wish == null }
        way.isAWay()
        assertTrue(way.first().inside && way.drop(1).none { it.inside }, "nobody puts anything on that is not to be seen")
        until(s, 14_000, "and in again") { s.spot.inside }
        // With something new to its house: that is another door, and it comes back from there.
        var errand: GardenErrand? = GardenErrand("w1", "library", 330 to 218)
        s.errand = { errand }
        s.delivered = { errand = null }
        until(s, 9_000, "it carries that") { s.spot.carries == "w1" && !s.spot.inside }
        until(s, 14_000, "that is there") { errand == null }
        until(s, 14_000, "and it is in there") { s.spot.inside && s.spot.place == sill }
    }

    @Test
    fun `down from its lookout first and then in`() = runTest {
        val s = stroll()
        val ladder = GardenLadder(360 to 226, 360 to 155)
        val lookout = GardenGround(stand = 360 to 155, across = 124..890, down = 226..252, stops = listOf(360), right = false, ladder = ladder)
        s.put(lookout)
        lives(s, lookout)
        pass(s, 400)
        lives(s, within)
        val way = until(s, 12_000, "in there") { s.spot.inside }
        way.isAWay()
        assertTrue(way.any { it.ladder != null && it.y in 170..210 }, "they see it climb down")
        assertTrue(way.last().ladder == null)
    }

    @Test
    fun `a ball that flies as the rain begins is brought back before that`() = runTest {
        val s = stroll()
        s.put(home.copy(stand = 330 to 240))
        lives(s, home.copy(stand = 330 to 240))
        pass(s, 400)
        assertTrue(s.begin(state.value) { at, pace -> GardenFetch(340 to 246, GardenThrow(340, 0, 390, 44), at, 226..252, pace) })
        pass(s, 400)
        lives(s, within)
        until(s, 14_000, "it has it", look = { if (s.play.value != null) assertFalse(it.inside) }) { s.play.value == null }
        until(s, 9_000, "and in it goes") { s.spot.inside }
    }

    @Test
    fun `petted on its way it waits and then goes in`() = runTest {
        val s = stroll()
        s.put(home.copy(stand = 330 to 240))
        lives(s, within)
        until(s, 4_000, "on its way") { s.spot.x > 350 }
        state.value = state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, sheet))
        pass(s, 400)
        val here = s.spot.place
        pass(s, 1_500) { assertEquals(here, it.place) }
        state.value = state.value.copy(act = null)
        until(s, 6_000, "in there") { s.spot.inside }.isAWay()
    }

    @Test
    fun `where nothing moves it is in there at once and out again`() = runTest {
        val s = stroll()
        s.put(home)
        s.keepUp(within)
        assertEquals(sill to true, s.spot.place to s.spot.inside)
        s.keepUp(within)
        assertEquals(sill to true, s.spot.place to s.spot.inside)
        s.keepUp(within, pauses = true)
        assertTrue(s.spot.inside)
        s.keepUp(home)
        assertFalse(s.spot.inside)
    }

    @Test
    fun `it does not sleep in there`() = runTest {
        val s = stroll()
        s.put(within)
        lives(s, within)
        pass(s, 1_000)
        // What it is at is over as it goes to sleep, and the garden says so.
        state.value = buddy(pose = "asleep")
        lives(s, home)
        pass(s, 1_000)
        assertEquals(home.stand to false, s.spot.place to s.spot.inside)
    }

    // ------------------------------------------------------------ a long way

    /** On the pond in the woods, far outside of all it goes about in at home. */
    private val round = listOf(GardenStretch(1_386 to 236, 2_000, 0, BuddyClips.NOW), GardenStretch(1_440 to 230, 2_000, 0, BuddyClips.NOW))
    private val pond = GardenGround(stand = 1_386 to 236, across = 124..890, down = 226..252, stops = listOf(1_386), right = true, way = round)

    @Test
    fun `whoever goes along to the pond with it is there in no more time than up to its lookout`() = runTest {
        val s = stroll()
        view = 226..346
        s.put(home)
        lives(s, pond)
        val from = currentTime
        val way = until(s, 30_000, "on the ice", look = { view = it.x - 60..it.x + 60 }) { s.spot.leg != null }
        assertTrue(currentTime - from <= GardenStroll.LONG_MS + 500, "${currentTime - from} ms")
        // It hurries, and does not leap.
        way.isAWay(most = 3)
        assertTrue(way.filter { it.leg == null && it.place != pond.stand }.drop(1).all { it.clip == BuddyClips.WALK })
        // And home again.
        val back = currentTime
        lives(s, home)
        until(s, 30_000, "home", look = { view = it.x - 60..it.x + 60 }) { s.spot.x in 200..900 }.isAWay(most = 3)
        assertTrue(currentTime - back <= GardenStroll.LONG_MS + 500, "${currentTime - back} ms")
    }

    @Test
    fun `whoever stays sees it go out of sight and by then it is there`() = runTest {
        val s = stroll()
        view = 226..346
        s.put(home)
        lives(s, pond)
        val way = until(s, 6_000, "there") { s.spot.leg != null }
        val seen = way.filter { it.x in view }
        seen.isAWay(most = 3)
        assertTrue(seen.last().x >= view.last - 3, "to the very edge: ${seen.last()}")
        // It is back in the same way: in at the edge that it would come from.
        lives(s, home)
        val home = until(s, 9_000, "with them") { s.spot.x in 240..330 }.dropWhile { it.x > view.last + GardenStroll.BODY }
        home.isAWay(most = 3)
        assertEquals(view.last + GardenStroll.BODY - 1, home.first().x)
    }

    @Test
    fun `a way that is not that long takes as long as ever`() = runTest {
        val s = stroll()
        view = 226..346
        s.put(home)
        // As far as its lookout is.
        lives(s, home.copy(stand = 926 to 226, stops = listOf(926), right = false))
        val from = currentTime
        until(s, 30_000, "at the foot of that", look = { view = it.x - 60..it.x + 60 }) { s.spot.x == 926 }.isAWay()
        assertTrue(currentTime - from in 13_000..17_000, "${currentTime - from} ms")
        assertNotNull(s.at.value)
    }
}
