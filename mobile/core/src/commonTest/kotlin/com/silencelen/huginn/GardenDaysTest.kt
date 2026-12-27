package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.GardenDay
import com.silencelen.huginn.data.GardenToday
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenComing
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLighting
import com.silencelen.huginn.ui.GardenLights
import com.silencelen.huginn.ui.GardenParty
import com.silencelen.huginn.ui.GardenPartying
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenWords
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The days that are special in its garden: the cake for the day they met, the lanterns of the longest night, and what they are called. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenDaysTest {
    private fun GardenSpot.high() = y - up

    // ------------------------------------------------------------ the cake

    private val tree = 232 to 219
    private val cake = 262 to 236
    private val coming = listOf(GardenComing(5, 206 to 154, tree, 288 to 246, 52f), GardenComing(4, 256 to 138, tree, 212 to 246, 52f))
    private fun party(old: List<GardenComing> = coming) = GardenPartying("", 234 to 234, old, cake = cake, years = 2)
    private fun GardenParty.all(): List<GardenParty.Moment> = buildList { var ms = 0L; while (true) { val it = at(ms); add(it); if (it.over) return@buildList; ms += 16 } }

    @Test
    fun `once all of them sit there it blows the candles out`() {
        val all = GardenParty(party(), 300 to 240, 35f).all()
        assertTrue(all.none { it.small } && all.none { it.glitters != null }, "nobody grows")
        val out = all.first { it.cake!! >= 0 }
        assertTrue(out.cake!! < 16 && out.grown)
        assertEquals(setOf(288 to 246, 212 to 246), out.old.values.map { it.x to it.y }.toSet())
        assertTrue(out.child.mirrored, "it looks at the cake, which is to its right")
        assertEquals(234 to 234, out.child.x to out.child.y)
        assertTrue(all.zipWithNext().all { (a, b) -> b.cake!! - a.cake!! == 16L && (!a.grown || b.grown) })
        assertTrue(all.all { it.grown == it.cake!! >= 0 })
        assertTrue(all.dropWhile { !it.grown }.any { it.old.values.any { it.clip == BuddyClips.PETTED } }, "all of them are glad")
        assertTrue(all.last().old.isEmpty(), "and go home")
        assertTrue(all.size * 16 in 12_000..30_000, "${all.size * 16}")
    }

    @Test
    fun `without an old one it has the cake by itself, and a party for its growing knows of no cake`() {
        val alone = GardenParty(party(emptyList()), 236 to 240, 35f).all()
        assertTrue(alone.any { it.cake!! >= 0 } && alone.size * 16 < 9_000)
        assertTrue(GardenParty(GardenPartying("grown", 258 to 238, coming), 300 to 240, 35f).all().all { it.cake == null })
    }

    // ------------------------------------------------------------ the lanterns

    private val lanterns = GardenLighting(listOf(300, 311, 322, 333, 344), 238)
    private fun GardenLights.all(): List<GardenLights.Moment> = buildList { var ms = 0L; while (true) { val it = at(ms); add(it); if (it.over) return@buildList; ms += 16 } }

    @Test
    fun `it lights one after the other, each from right under it`() {
        for (child in listOf(286 to 240, 344 to 252, 700 to 226)) for (pace in listOf(35f, 52f)) {
            val all = GardenLights(lanterns, child, pace).all()
            assertEquals(child, all.first().child.let { it.x to it.y })
            assertEquals((0..5).toList(), all.map { it.lit }.distinct(), "$child: one by one")
            for ((n, x) in lanterns.columns.withIndex()) all.first { it.lit == n + 1 }.child.let { assertTrue(it.x == x && it.up >= 4 && it.y == 238, "$child, the ${n + 1}.: $it") }
            for ((a, b) in all.zipWithNext()) assertTrue(abs(a.child.x - b.child.x) <= 5 && abs(a.child.high() - b.child.high()) <= 2 || child.first == 700 && a.lit == 0, "$child: ${a.child} ${b.child}")
            assertTrue(all.all { it.done == (it.lit == 5) } && all.last().hearts != null)
            assertTrue(all.size * 16 < 13_000, "${all.size * 16}")
        }
    }

    // ------------------------------------------------------------ in the garden

    private val sheet = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0))))
    private val state = MutableStateFlow(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "lantern"))), sheet = sheet))
    private val meadow = GardenGround(stand = 286 to 240, across = 160..781, down = 226..252)
    private var view = 254..390
    private var clear = true
    private var lighting: GardenLighting? = lanterns
    private var next: GardenPartying? = null
    private var errand: GardenErrand? = null
    private var lit = 0
    private var stops = 0
    private val had = mutableListOf<GardenPartying>()

    private fun TestScope.stroll(test: (GardenStroll) -> Unit) {
        val s = GardenStroll({ currentTime }, { 0.5f })
        s.looks = { view }
        s.clear = { clear }
        s.lighting = { lighting }
        s.lit = { lit++; lighting = null }
        s.party = { next }
        s.partied = { had += it; next = null }
        s.errand = { errand }
        s.delivered = { errand = null }
        s.stopped = { stops++ }
        val life = backgroundScope.launch { s.live(state, meadow) }
        runCurrent()
        test(s)
        life.cancel()
    }
    private fun TestScope.pass(ms: Long, look: () -> Unit = {}) { val end = currentTime + ms; while (currentTime < end) { advanceTimeBy(16); runCurrent(); look() } }

    @Test
    fun `it lights its lanterns once somebody sees that, before it takes anything anywhere, and once`() = runTest {
        errand = GardenErrand("w1", "library", 396 to 215)
        view = 500..636
        stroll { s ->
            pass(20_000) { assertNull(s.lights.value) }
            assertNull(errand, "where they are not to be seen it does what else there is to be done")
            // Behind a card nobody would see any of that.
            errand = GardenErrand("w2", "library", 396 to 215)
            clear = false
            view = 254..390
            pass(10_000) { assertNull(s.lights.value); assertNull(s.at.value!!.carries) }
            assertEquals("w2", errand?.what)
            clear = true
            var ends = 0L
            var told = 0L
            pass(30_000) {
                val it = s.lights.value ?: return@pass
                ends = currentTime
                if (lit > 0 && told == 0L) { told = currentTime; assertEquals(5, it.lit) }
                assertNull(s.at.value!!.carries)
            }
            assertEquals(1 to 0, lit to stops)
            assertTrue(told in 1..ends - 2_800, "as soon as all of them are lit, and then it goes on: $told $ends")
            assertEquals(322, s.lightsAt)
            assertNull(errand)
        }
    }

    @Test
    fun `whoever turns away halfway sees all of it another time`() = runTest {
        stroll { s ->
            while (s.lights.value?.lit != 2) pass(16)
            view = 600..736
            pass(2_000)
            assertNull(s.lights.value)
            assertEquals(0 to 1, lit to stops)
            view = 254..390
            while (s.lights.value == null) pass(16)
            assertEquals(0, s.lights.value!!.lit)
            pass(15_000)
            assertEquals(1, lit)
        }
    }

    @Test
    fun `somebody else has seen it meanwhile, and it does not go on`() = runTest {
        stroll { s ->
            while (s.lights.value?.lit != 1) pass(16)
            lighting = null
            pass(100)
            assertNull(s.lights.value)
            assertEquals(0, lit)
        }
    }

    @Test
    fun `they have the cake, and hear for how many years that was`() = runTest {
        lighting = null
        next = party()
        view = 190..326
        stroll { s ->
            var out = false
            pass(30_000) { s.feast.value?.let { if ((it.cake ?: -1) >= 0) out = true; if (!out) assertEquals(emptyList(), had) } }
            assertTrue(out)
            assertEquals(listOf(2), had.map { it.years })
            assertEquals(250, s.feastAt)
        }
    }

    // ------------------------------------------------------------ in words

    @Test
    fun `what a day is called`() {
        assertNull(GardenWords.today(GardenToday()))
        assertEquals("Christmas Eve", GardenWords.today(GardenToday("Christmas Eve")))
        assertEquals("The longest night of the year", GardenWords.today(GardenToday("the longest night of the year")))
        assertEquals("1 year since you met", GardenWords.today(GardenToday(years = 1)))
        assertEquals("Christmas Day · 3 years since you met", GardenWords.today(GardenToday("Christmas Day", 3)))
        assertEquals("Halloween", GardenWords.special(GardenDay(day = "2026-10-31", name = "Halloween")))
        assertNull(GardenWords.special(GardenDay(day = "2026-10-30", name = " ")))
    }

    @Test
    fun `what was played with it, and what it was given`() {
        fun day(of: GardenDay.() -> GardenDay) = GardenWords.happened(GardenDay(day = "2026-12-24", kind = "calm").of())
        assertTrue("You threw it the ball once." in day { copy(balls = 1.0) })
        assertTrue("You threw it the ball twice and picked it up once." in day { copy(balls = 2.0, lifts = 1.0) })
        assertTrue("You threw it the ball 3 times, found it once at hide and seek, and picked it up twice." in day { copy(balls = 3.0, finds = 1.0, lifts = 2.0) })
        // And on a trip.
        assertTrue("You flew its kite and found a treasure." in day { copy(kites = 2.0, digs = 1.0) })
        assertTrue("You roasted something sweet, skipped stones, and found 2 treasures." in day { copy(roasts = 3.0, stones = 1.0, digs = 2.0) })
        assertTrue("What you held over the fire was golden twice, and burnt once." in day { copy(roasts = 3.0, golden = 2.0, burnt = 1.0) })
        assertTrue("You skipped stones. The best of the stones hopped 6 times." in day { copy(stones = 1.0, hops = 6.0) })
        assertFalse("hopped" in day { copy(stones = 1.0, hops = 1.0) }, "that is hardly one")
        assertTrue("You gave it a treat." in day { copy(fed = 1.0) } && "You gave it 2 treats." in day { copy(fed = 2.0) })
        assertTrue(day { this }.let { "ball" !in it && "treat" !in it })
    }

    @Test
    fun `what waits in the garden is said, and a word nobody knows is not`() {
        assertEquals("There is a cake in the garden", BuddyWords.waits(BuddyView(waits = BuddyView.CAKE)))
        assertEquals("It wants to light the lanterns in the garden", BuddyWords.waits(BuddyView(waits = BuddyView.LANTERNS)))
        assertNull(BuddyWords.waits(BuddyView(waits = "a parade")))
        assertNotNull(BuddyWords.waits(BuddyView(waits = BuddyView.PARTY)))
    }
}
