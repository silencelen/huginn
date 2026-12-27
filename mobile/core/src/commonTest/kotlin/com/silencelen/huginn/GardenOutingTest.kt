package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenGoing
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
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
import kotlin.test.assertTrue

/** How it leaves on foot for a trip, what it does out there, and how it comes home. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenOutingTest {
    private val awake = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0)), "petted" to listOf(listOf(0.0, 300.0))))
    private val state = MutableStateFlow(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle"))), sheet = awake))

    /** Its home at the left end of a long land, and its place by the sea, where it does something. */
    private val home = GardenGround(stand = 390 to 234, across = 124..842, down = 223..246)
    private val sea = GardenGround(stand = 2010 to 232, across = 1940..2290, down = 223..246, stops = listOf(2010), right = true, away = true)
    private val atHome = 322..458
    private val atSea = 1942..2078
    private var view = atHome
    private var going: GardenGoing? = null
    private var homes = false
    private val gone = mutableListOf<GardenGoing>()
    private var came = 0
    private var life: Job? = null

    /** They go along with it. */
    private val along: (GardenSpot) -> Unit = { view = it.x - 68..it.x + 68 }

    /** Where it is at home for whoever looks at none of that. */
    private val GardenGround.near get() = across.last - GardenStroll.BODY to stand.second

    private fun TestScope.stroll(): GardenStroll = GardenStroll({ currentTime }, { 0.5f }).also { s ->
        s.looks = { view }
        s.going = { going }
        s.gone = { gone += it; going = null }
        s.homes = { homes }
        s.came = { came++; homes = false }
    }

    /** From here on it lives in that. */
    private fun TestScope.lives(s: GardenStroll, ground: GardenGround) {
        life?.cancel()
        runCurrent()
        life = backgroundScope.launch { s.live(state, ground) }
        runCurrent()
    }

    private fun TestScope.pass(s: GardenStroll, ms: Long, look: (GardenSpot) -> Unit = {}) {
        val end = currentTime + ms
        while (currentTime < end) { advanceTimeBy(16); runCurrent(); look(s.at.value!!) }
    }
    private fun TestScope.until(s: GardenStroll, most: Long, what: String, look: (GardenSpot) -> Unit = {}, done: () -> Boolean): Long {
        val from = currentTime
        while (!done()) { assertTrue(currentTime - from < most, "$what: not within $most ms, ${s.at.value}"); pass(s, 16, look) }
        return currentTime - from
    }

    @Test
    fun `it takes up its bundle, is glad once more, and goes away to the right until nobody sees it`() = runTest {
        val s = stroll()
        lives(s, home)
        pass(s, 3_000) { assertFalse(it.pack) }
        going = GardenGoing(1, 2065)
        until(s, 400, "it takes it up") { s.at.value!!.pack }
        pass(s, 1_500) { assertEquals(GardenSpot(390, 234, pack = true), it) }
        until(s, 300, "it is glad") { s.at.value!!.clip == BuddyClips.PETTED }
        until(s, 1_400, "it goes") { s.at.value!!.clip == BuddyClips.WALK }
        val way = mutableListOf(s.at.value!!)
        val took = until(s, 10_000, "it is gone", { if (it != way.last()) way += it }) { gone.isNotEmpty() }
        val seen = way.filter { it.x <= atHome.last }
        assertTrue(seen.all { it.pack && it.mirrored && !it.inside } && seen.last().x == atHome.last, "with its face to where it goes: ${seen.last()}")
        assertTrue(seen.zipWithNext().all { (a, b) -> b.x - a.x == 1 }, "one step after the other")
        // It sets off at its ease: 560 ms for 41 / 3 columns.
        assertTrue(took >= GardenStroll.EASE * 40, "$took ms")
        assertEquals(listOf(GardenGoing(1, 2065)), gone, "once")
        assertTrue(s.at.value!!.inside && s.at.value!!.x == 2065)
    }

    @Test
    fun `whoever goes along with it sees it all the way, until it goes in at its door there`() = runTest {
        val s = stroll()
        going = GardenGoing(1, 2065)
        lives(s, home)
        val way = mutableListOf(s.at.value!!)
        until(s, 36_000, "it is there", { if (it != way.last()) way += it; view = it.x - 68..it.x + 68 }) { gone.isNotEmpty() }
        val walks = way.filter { it.clip == BuddyClips.WALK }
        assertEquals((391..2065).toList(), walks.map { it.x }, "it is not anywhere all at once")
        assertTrue(walks.all { it.pack && !it.inside })
    }

    @Test
    fun `once it is out of its garden it has left, whenever they stop looking`() = runTest {
        val s = stroll()
        going = GardenGoing(1, 2065)
        lives(s, home)
        until(s, 20_000, "it goes", along) { s.at.value!!.x > 800 }
        life?.cancel()
        s.letsGo()
        runCurrent()
        assertTrue(gone.isEmpty(), "it sets out anew when they come back")
        lives(s, home)
        until(s, 20_000, "it is in the woods", along) { s.at.value!!.x > 900 }
        assertTrue(gone.isEmpty())
        // Either of these can be first.
        s.letsGo()
        assertTrue(gone.isEmpty())
        life?.cancel()
        runCurrent()
        assertEquals(1, gone.size)
        // But not when something has come between: it is at home.
        going = GardenGoing(2, 2065)
        view = atHome
        s.put(home)
        lives(s, home)
        until(s, 20_000, "it is in the woods again", along) { s.at.value!!.x > 900 }
        going = null
        pass(s, 1_000)
        assertEquals(1, gone.size)
    }

    @Test
    fun `it leaves before the eyes of somebody, and not with a sign in its hands`() = runTest {
        val s = stroll()
        view = 700..836
        going = GardenGoing(1, 2065)
        // It has a sign to hold up, and that would be back to front as it goes.
        state.value = state.value.copy(view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle", sign = 1))))
        lives(s, home)
        pass(s, 20_000) { assertFalse(it.pack) }
        // They look at the other end of the land.
        state.value = state.value.copy(view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle"))))
        view = atSea
        pass(s, 40_000) { assertFalse(it.pack) }
        assertTrue(gone.isEmpty())
        view = atHome
        until(s, 60_000, "it has left") { gone.isNotEmpty() }
    }

    @Test
    fun `when something comes between it stays, and sets out anew after that`() = runTest {
        val s = stroll()
        going = GardenGoing(1, 2065)
        lives(s, home)
        until(s, 6_000, "it is on its way") { s.at.value!!.x > 400 }
        // A storm comes up.
        going = null
        pass(s, 500)
        assertFalse(s.at.value!!.pack)
        assertTrue(gone.isEmpty())
        pass(s, 20_000) { assertTrue(!it.pack && it.x in atHome) }
        going = GardenGoing(1, 2065)
        until(s, 20_000, "it has left") { gone.isNotEmpty() }
    }

    @Test
    fun `out there it stays where it does what it does, whatever they look at, and looks at that`() = runTest {
        val s = stroll()
        going = GardenGoing(1, 2065)
        lives(s, home)
        until(s, 20_000, "it has left") { gone.isNotEmpty() }
        // It has gone in at its door, and the garden says now where it is.
        view = atSea
        lives(s, sea)
        assertTrue(s.at.value!!.let { !it.inside && !it.pack && it.x in 2063..2065 }, "it comes out: ${s.at.value}")
        until(s, 5_000, "it goes there") { s.at.value == GardenSpot(2010, 232, mirrored = true) }
        for (x in listOf(1900, 2100, 390)) { view = x..x + 136; pass(s, 5_000) { assertEquals(GardenSpot(2010, 232, mirrored = true), it) } }
        // Whoever comes later finds it like that.
        val other = stroll()
        view = atSea
        lives(other, sea)
        assertEquals(GardenSpot(2010, 232, mirrored = true), other.at.value)
    }

    @Test
    fun `where it looks for things it goes about, and no further than there are any`() = runTest {
        val s = stroll()
        view = atSea
        lives(s, sea.copy(stops = emptyList(), right = false))
        val seen = mutableSetOf<Int>()
        for (x in listOf(1800, 1942, 2200, 2249)) { view = x..x + 136; pass(s, 20_000) { seen += it.x } }
        assertTrue(seen.min() >= 1940 && seen.max() <= 2290 && seen.max() - seen.min() > 200, "${seen.min()}..${seen.max()}")
    }

    @Test
    fun `it comes home at the right end of what they see, with its bundle, and that is told once it is there`() = runTest {
        val s = stroll()
        homes = true
        lives(s, home)
        assertTrue(s.at.value!!.let { it.pack && !it.inside && it.x in atHome.last..atHome.last + GardenStroll.BODY }, "${s.at.value}")
        until(s, 8_000, "it is home", { assertTrue(came > 0 || it.pack && !it.inside) }) { came > 0 }
        assertTrue(s.at.value!!.x in atHome)
        pass(s, 10_000) { assertTrue(!it.pack && !it.inside) }
        assertEquals(1, came)
    }

    @Test
    fun `whoever is with it out there sees it set off, and it is home when they are`() = runTest {
        val s = stroll()
        view = atSea
        lives(s, sea)
        pass(s, 1_000)
        homes = true
        lives(s, home)
        assertTrue(s.sets.value, "nobody is taken away from that")
        assertEquals(2010 to true, s.at.value!!.let { it.x to it.pack })
        val way = mutableListOf(s.at.value!!)
        until(s, 12_000, "it is out of their sight", { if (it != way.last()) way += it }) { !s.sets.value }
        val seen = way.filter { it.x in atSea }
        assertTrue(seen.zipWithNext().all { (a, b) -> a.x - b.x in 0..1 } && seen.last().x == atSea.first && seen.last().pack && !seen.last().mirrored, "it goes to the left: ${seen.last()}")
        // It waits there for them.
        pass(s, 30_000) { assertTrue(it.inside && came == 0) }
        view = atHome
        until(s, 6_000, "it comes in") { !s.at.value!!.inside }
        assertTrue(s.at.value!!.let { it.x in atHome.last..atHome.last + GardenStroll.BODY && it.pack }, "${s.at.value}")
        until(s, 8_000, "it is home") { came > 0 }
        pass(s, 5_000) { assertTrue(!it.inside) }
        assertEquals(1, came)
    }

    @Test
    fun `it may hear that it goes home before its garden does`() = runTest {
        val s = stroll()
        view = atSea
        lives(s, sea)
        homes = true
        // It is where it was until that is so here as well, and sets off from there.
        pass(s, 2_000) { assertEquals(GardenSpot(2010, 232, mirrored = true), it) }
        lives(s, home)
        assertTrue(s.sets.value && s.at.value!!.let { it.x == 2010 && it.pack && !it.inside }, "${s.at.value}")
    }

    @Test
    fun `whoever goes home with it sees it all the way, and it is home at once`() = runTest {
        val s = stroll()
        view = atSea
        lives(s, sea)
        homes = true
        lives(s, home)
        val way = mutableListOf(s.at.value!!)
        until(s, 36_000, "it is home", { if (it != way.last()) way += it; view = it.x - 68..it.x + 68 }) { came > 0 }
        assertEquals((824..2009).toList(), way.filter { it.clip == BuddyClips.WALK }.map { it.x }.reversed(), "it is not anywhere all at once")
        // The first of what it is there without its bundle is what follows on that.
        assertTrue(way.dropLast(1).all { it.pack && !it.inside })
        pass(s, 10_000) { assertTrue(!it.pack && !it.inside && it.x in home.across) }
        assertEquals(1, came)
        assertFalse(s.sets.value)
    }

    @Test
    fun `whoever goes home with it sees it all the way also when others have seen it come home by then`() = runTest {
        val s = stroll()
        view = atSea
        lives(s, sea)
        homes = true
        lives(s, home)
        pass(s, 3_000, along)
        assertTrue(s.sets.value)
        homes = false
        val way = mutableListOf(s.at.value!!)
        until(s, 36_000, "it is home", { if (it != way.last()) way += it; along(it) }) { !s.at.value!!.pack }
        assertTrue(way.zipWithNext().all { (a, b) -> a.x - b.x in 0..4 } && way.dropLast(1).all { it.pack && !it.inside }, "it is not anywhere all at once")
        pass(s, 5_000) { assertTrue(!it.inside && !it.pack && it.x in home.across) }
        assertEquals(0, came, "that is known")
    }

    @Test
    fun `whoever does not go along finds it at home, though others have seen it come there`() = runTest {
        val s = stroll()
        view = atSea
        lives(s, sea)
        homes = true
        lives(s, home)
        until(s, 12_000, "it is out of their sight") { s.unseen }
        homes = false
        until(s, 1_000, "it is where it belongs") { !s.unseen }
        assertEquals(home.near, s.at.value!!.run { x to y })
        view = atHome
        pass(s, 5_000)
        assertTrue(s.at.value!!.run { !inside && !pack && x in atHome }, "${s.at.value}")
    }

    @Test
    fun `put away in the middle of its way home it goes on from there hours later, or is at home`() = runTest {
        val s = stroll()
        view = atSea
        lives(s, sea)
        homes = true
        lives(s, home)
        pass(s, 6_000, along)
        assertTrue(s.sets.value && s.at.value!!.x in 900..1_900)
        life?.cancel()
        runCurrent()
        // In a moment it goes on from where it was, and with its bundle.
        val here = s.at.value!!
        lives(s, home)
        assertTrue(s.at.value!!.run { pack && !inside && here.x - x in 0..4 }, "${s.at.value}")
        life?.cancel()
        runCurrent()
        homes = false
        val now = s.at.value!!.x
        s.keepUp(home, pauses = true)
        assertEquals(now, s.at.value!!.x)
        lives(s, home)
        pass(s, 500, along)
        assertTrue(s.at.value!!.run { pack && !inside && x in now - 80..now }, "${s.at.value}")
        life?.cancel()
        runCurrent()
        s.keepUp(home, pauses = true)
        // They look at something else in the woods by then.
        view = 1_400..1_536
        assertFalse(s.at.value!!.x in view)
        lives(s, home)
        assertTrue(s.at.value!!.run { !pack && !inside && x in home.across }, "${s.at.value}")
        // And by night it is in its bed.
        view = atSea
        homes = true
        lives(s, sea)
        lives(s, home)
        pass(s, 4_000, along)
        life?.cancel()
        runCurrent()
        s.keepUp(home, pauses = true)
        homes = false
        state.value = state.value.copy(view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "asleep"))))
        lives(s, home)
        assertEquals(GardenSpot(390, 234), s.at.value)
    }

    @Test
    fun `put away as it leaves it has left, and goes on from there when they look again`() = runTest {
        val s = stroll()
        going = GardenGoing(1, 2065)
        lives(s, home)
        until(s, 20_000, "it is in the woods", along) { s.at.value!!.x > 1_000 }
        life?.cancel()
        runCurrent()
        val here = s.at.value!!.x
        s.keepUp(home, pauses = true)
        assertEquals(1, gone.size)
        assertEquals(here, s.at.value!!.x)
        // That is known everywhere by then.
        s.keepUp(sea, pauses = true)
        assertEquals(here, s.at.value!!.x)
        val way = mutableListOf(s.at.value!!)
        lives(s, sea)
        until(s, 40_000, "it is there", { if (it != way.last()) way += it; along(it) }) { s.at.value!!.x == 2_010 && !s.at.value!!.pack }
        assertTrue(way.zipWithNext().all { (a, b) -> b.x - a.x in 0..4 } && way.none { it.inside }, "it is not anywhere all at once")
        assertEquals(1, gone.size)
        // Where nothing ever moves it is there at once.
        going = GardenGoing(2, 2065)
        view = atHome
        s.put(home)
        lives(s, home)
        until(s, 20_000, "it is in the woods again", along) { s.at.value!!.x > 1_000 }
        life?.cancel()
        runCurrent()
        s.keepUp(sea)
        assertEquals(2_010, s.at.value!!.x)
    }

    @Test
    fun `where night falls on its way home it is in its place`() = runTest {
        val s = stroll()
        view = atSea
        lives(s, sea)
        homes = true
        lives(s, home)
        pass(s, 4_000, along)
        homes = false
        state.value = state.value.copy(view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "asleep"))))
        until(s, 1_000, "it is there") { s.at.value == GardenSpot(390, 234) }
        view = atHome
        pass(s, 3_000) { assertEquals(GardenSpot(390, 234), it) }
    }

    @Test
    fun `in a window of another size it goes on from where it is, and has left once`() = runTest {
        val s = stroll()
        going = GardenGoing(1, 2065)
        lives(s, home)
        until(s, 20_000, "it is in the woods", along) { s.at.value!!.x > 1_000 }
        val from = currentTime
        life?.cancel()
        runCurrent()
        val way = mutableListOf(s.at.value!!)
        lives(s, home)
        until(s, 25_000, "it is there", { if (it != way.last()) way += it; along(it) }) { gone.isNotEmpty() }
        val walks = way.filter { !it.inside }
        assertTrue(walks.all { it.pack } && walks.zipWithNext().all { (a, b) -> b.x - a.x in 0..4 } && walks.last().x == 2065, "${walks.first()} ${walks.last()}")
        // It has not to begin at its ease again: 30 s are for all of the way.
        assertTrue(currentTime - from < 21_000, "${currentTime - from} ms")
        pass(s, 1_000)
        assertEquals(1, gone.size)
    }

    @Test
    fun `when others have seen it leave it goes on out there, for whoever is on the way with it`() = runTest {
        val s = stroll()
        going = GardenGoing(1, 2065)
        lives(s, home)
        until(s, 20_000, "it is in the woods", along) { s.at.value!!.x > 1_000 }
        going = null
        val way = mutableListOf(s.at.value!!)
        lives(s, sea)
        until(s, 30_000, "it is there", { if (it != way.last()) way += it; along(it) }) { s.at.value!!.x == 2010 && !s.at.value!!.pack }
        assertTrue(way.zipWithNext().all { (a, b) -> b.x - a.x in 0..4 } && way.dropLast(1).all { it.pack } && way.none { it.inside }, "it is not anywhere all at once")
        assertTrue(gone.isEmpty(), "that is known")
        pass(s, 3_000) { assertEquals(2010, it.x) }
    }

    @Test
    fun `nobody can pick it up on its way, or throw it anything`() = runTest {
        val s = stroll()
        lives(s, home)
        pass(s, 100)
        assertTrue(s.plays(state.value))
        going = GardenGoing(1, 2065)
        until(s, 20_000, "it is on its way", along) { s.at.value!!.x > 500 }
        assertFalse(s.plays(state.value))
        going = null
        pass(s, 1_000, along)
        assertTrue(s.plays(state.value))
    }

    @Test
    fun `in a window that is wider than its home it comes in from the side as well`() = runTest {
        val s = stroll()
        view = 200..1_100
        homes = true
        lives(s, home)
        assertTrue(s.at.value!!.x in 1_100..1_100 + GardenStroll.BODY, "${s.at.value}")
        until(s, 30_000, "it is home", { assertTrue(came > 0 || it.pack && !it.inside) }) { came > 0 }
        assertTrue(s.at.value!!.x in home.across)
    }

    @Test
    fun `where they see its home from its fire it goes there on foot`() = runTest {
        val s = stroll()
        view = 780..1_229
        lives(s, home.copy(stand = 1_078 to 226, across = 975..1_225, stops = listOf(1_078), right = false, away = true))
        pass(s, 1_000)
        homes = true
        lives(s, home)
        val way = mutableListOf(s.at.value!!)
        until(s, 20_000, "it is home", { if (it != way.last()) way += it }) { came > 0 }
        assertTrue(way.first().x == 1_078 && way.zipWithNext().all { (a, b) -> a.x - b.x in 0..4 } && way.none { it.inside }, "it is not anywhere all at once: ${way.first()}")
        assertTrue(s.at.value!!.x in home.across)
    }

    @Test
    fun `behind a card it does not come home, and puts nothing down`() = runTest {
        val s = stroll()
        var clear = false
        s.clear = { clear }
        homes = true
        lives(s, home)
        pass(s, 20_000) { assertTrue(it.inside) }
        assertEquals(0, came)
        clear = true
        until(s, 1_000, "it comes in") { !s.at.value!!.inside }
        until(s, 8_000, "it is home") { came > 0 }
        clear = false
        val shell = GardenErrand("find 1", null, 420 to 236)
        var errand: GardenErrand? = shell
        s.errand = { errand }
        s.delivered = { errand = null }
        pass(s, 20_000) { assertEquals(null, it.carries) }
        clear = true
        until(s, 10_000, "it has put it there") { errand == null }
    }

    @Test
    fun `where nothing moves it is not where it was any more`() = runTest {
        val s = stroll()
        view = atSea
        s.keepUp(sea)
        // It is home before they have seen that, and they look at its place there still.
        s.keepUp(home)
        assertTrue(s.at.value!!.x in home.across, "${s.at.value}")
        view = atHome
        s.keepUp(home)
        assertEquals(GardenSpot(390, 234), s.at.value)
    }

    @Test
    fun `however far a house is, with something new it does not take longer than that`() = runTest {
        val s = stroll()
        val far = GardenErrand("w1", "library", 396 to 215)
        var errand: GardenErrand? = far
        s.errand = { errand }
        s.delivered = { errand = null }
        view = 700..836
        lives(s, home.copy(stand = 1_600 to 234, across = 124..1_700))
        view = 1_532..1_668
        val way = mutableListOf<GardenSpot>()
        val took = until(s, 14_000, "it is there", { way += it; view = it.x - 68..it.x + 68 }) { errand == null }
        assertTrue(took <= GardenStroll.SHOW_MS + GardenStroll.WAY_MS + 3_000, "$took ms")
        assertTrue(way.filter { !it.inside }.zipWithNext().all { (a, b) -> abs(a.x - b.x) <= 3 }, "it is not anywhere all at once")
    }

    @Test
    fun `where nothing moves it is where it belongs`() {
        val s = GardenStroll({ 0L })
        s.looks = { view }
        view = atSea
        s.keepUp(sea)
        assertEquals(GardenSpot(2010, 232, mirrored = true), s.at.value)
        view = atHome
        s.keepUp(home)
        assertEquals(GardenSpot(390, 234), s.at.value)
    }
}
