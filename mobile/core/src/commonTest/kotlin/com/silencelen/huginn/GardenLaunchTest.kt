package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Garden
import com.silencelen.huginn.data.GardenBurst
import com.silencelen.huginn.data.GardenRockets
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLaunch
import com.silencelen.huginn.ui.GardenLighting
import com.silencelen.huginn.ui.GardenRocketing
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenStroll
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Something large is done, and the buddy has three rockets: it lights them, goes a few steps away, and hops at each. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenLaunchTest {
    /** As the garden has them. */
    private val rockets = GardenRockets(
        day = "2026-12-24", why = "project", now = true, at = listOf(520, 240), from = listOf(548, 241), stand = listOf(580, 242),
        opens = listOf(
            GardenBurst("flower", listOf(510, 128), 900, listOf("#ffd35a", "#fff4bd")), GardenBurst("heart", listOf(520, 118), 3_150, listOf("#ff8fc8", "#ff8468")),
            GardenBurst("willow", listOf(530, 122), 5_400, listOf("#7acbff", "#fff4bd")),
        ),
    )
    private val all = GardenRocketing(rockets, 520 to 240, 548 to 241, 580 to 242)

    private fun GardenLaunch.all(): List<GardenLaunch.Moment> = buildList { var ms = 0L; while (true) { val it = at(ms); add(it); if (it.over) return@buildList; ms += 16 } }
    private fun GardenSpot.place() = x to y

    @Test
    fun `it goes there and lights them and is a few steps away before the first of them opens`() {
        for ((child, pace) in listOf(400 to 240 to 34f, 600 to 246 to 34f, 40 to 240 to 52f)) {
            val way = GardenLaunch(all, child, pace).all()
            assertEquals(child, way.first().child.place())
            assertNull(way.first().lit)
            val lights = way.first { it.lit != null }
            assertEquals(548 to 241, lights.child.place(), "where they are lit")
            assertFalse(lights.child.mirrored, "it looks at them")
            assertTrue(lights.child.up > 0 && way.indexOf(lights) * 16 <= GardenLaunch.COMES_MS + 600, "it reaches up to them: ${lights.child}, after ${way.indexOf(lights) * 16} ms")
            val first = way.first { it.lit != null && it.lit!! >= 900 + GardenLaunch.UP_MS - 16 }
            assertEquals(580 to 242, first.child.place(), "$child: it is out of the way")
            assertEquals(BuddyClips.NOW, first.child.clip)
            assertFalse(first.child.mirrored, "and looks at them")
            for ((a, b) in way.zipWithNext()) {
                assertTrue(abs(a.child.x - b.child.x) <= 9 && abs(a.child.up - b.child.up) <= 3, "${a.child} ${b.child}")
                if (a.lit != null) assertEquals(16L, b.lit!! - a.lit!!)
            }
        }
    }

    @Test
    fun `it hops as each of them opens and is glad when the last is out`() {
        val way = GardenLaunch(all, 600 to 246, 34f).all()
        val burns = way.filter { it.lit != null }
        fun ups(from: Long, to: Long) = burns.filter { it.lit!! in from until to }.map { it.child.up }
        for (opens in listOf(1_700L, 3_950L, 6_200L)) {
            assertTrue(ups(opens, opens + 500).max() in 3..7, "at $opens: ${ups(opens, opens + 500)}")
            assertTrue(ups(opens - 300, opens).all { it == 0 } && ups(opens + 500, opens + 1_500).all { it == 0 }, "and only then")
        }
        val done = way.first { it.done }
        assertTrue(done.lit!! - (5_400 + GardenLaunch.UP_MS + GardenLaunch.OPENS_MS) in 0..16, "${done.lit}")
        val after = way.dropWhile { !it.done }
        assertTrue(after.all { it.done && it.child.place() == 580 to 242 && it.child.clip == BuddyClips.PETTED } && after.any { it.child.up > 0 })
        assertTrue(after.size * 16 in 1_500..4_000 && way.size * 16 < 18_000, "${way.size * 16} ms")
    }

    @Test
    fun `all there is to see of it is in one narrow view`() {
        assertTrue(480 >= all.all.first && 580 + 16 <= all.all.last, "${all.all}")
        assertTrue(all.all.last - all.all.first <= 120, "${all.all}")
        // Where a server says none of them, and where one of them has no place.
        assertTrue(520 in GardenRocketing(rockets.copy(opens = emptyList()), 520 to 240, 548 to 241, 580 to 242).all)
        assertTrue(520 in GardenRocketing(rockets.copy(opens = listOf(GardenBurst("flower"))), 520 to 240, 548 to 241, 580 to 242).all)
        assertTrue(GardenLaunch(all.copy(of = rockets.copy(opens = emptyList())), 600 to 246, 34f).all().last().done)
    }

    // ------------------------------------------------------------ in the garden

    private val sheet = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0))))
    private val state = MutableStateFlow(BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle"))), sheet = sheet))
    private val meadow = GardenGround(stand = 286 to 240, across = 160..781, down = 226..252)
    private var view = 160..400
    private var clear = true
    private var next: GardenRocketing? = all
    private var lighting: GardenLighting? = null
    private val fired = mutableListOf<String>()
    private var stops = 0

    private fun TestScope.stroll(test: (GardenStroll) -> Unit) {
        val s = GardenStroll({ currentTime }, { 0.5f })
        s.looks = { view }
        s.clear = { clear }
        s.rocketing = { next }
        s.fired = { fired += it.of.day; next = null }
        s.lighting = { lighting }
        s.lit = { lighting = null }
        s.stopped = { stops++ }
        val life = backgroundScope.launch { s.live(state, meadow) }
        runCurrent()
        test(s)
        life.cancel()
    }
    private fun TestScope.pass(ms: Long, look: () -> Unit = {}) { val end = currentTime + ms; while (currentTime < end) { advanceTimeBy(16); runCurrent(); look() } }

    @Test
    fun `they wait until somebody looks there and then it lights them once`() = runTest {
        stroll { s ->
            pass(20_000) { assertNull(s.rockets.value); assertFalse(s.shows) }
            view = 478..598
            var told = 0L
            var out = 0L
            var ends = 0L
            pass(25_000) {
                val now = s.rockets.value ?: return@pass
                ends = currentTime
                assertTrue(s.shows, "nobody plays with it meanwhile")
                assertFalse(s.plays(state.value))
                if (now.done && out == 0L) out = currentTime
                if (fired.isNotEmpty() && told == 0L) told = currentTime
            }
            assertEquals(listOf("2026-12-24") to 0, fired.toList() to stops)
            assertTrue(out > 0 && told == out && ends > told, "as soon as the last is out")
            assertEquals(all.all.let { (it.first + it.last) / 2 }, s.rocketsAt)
            assertFalse(s.shows)
        }
    }

    @Test
    fun `once they are lit they burn to the end whatever the garden says by then`() = runTest {
        view = 478..598
        stroll { s ->
            pass(25_000) { if (s.rockets.value?.lit != null) next = null }
            assertEquals(listOf("2026-12-24") to 0, fired.toList() to stops)
        }
    }

    @Test
    fun `where somebody else has seen them before that it lights none`() = runTest {
        view = 478..598
        stroll { s ->
            pass(200)
            assertNotNull(s.rockets.value)
            next = null
            pass(20_000) { assertNull(s.rockets.value) }
            assertEquals(emptyList<String>() to 1, fired.toList() to stops)
        }
    }

    @Test
    fun `whoever looks away in the middle of that has it begin again`() = runTest {
        view = 478..598
        stroll { s ->
            pass(5_000)
            assertNotNull(s.rockets.value!!.lit)
            view = 160..280
            pass(3_000)
            assertNull(s.rockets.value)
            assertEquals(emptyList<String>() to 1, fired.toList() to stops)
            clear = false
            view = 478..598
            pass(5_000) { assertNull(s.rockets.value) }
            clear = true
            pass(25_000)
            assertEquals(listOf("2026-12-24"), fired.toList())
        }
    }

    @Test
    fun `the lanterns of the longest night are before them`() = runTest {
        view = 160..640
        lighting = GardenLighting(listOf(300, 330, 360), 234)
        stroll { s ->
            pass(3_000) { assertNull(s.rockets.value) }
            assertNotNull(s.lights.value)
            pass(40_000) { assertFalse(s.lights.value != null && s.rockets.value != null, "one after the other") }
            assertEquals(listOf("2026-12-24"), fired.toList())
        }
    }

    // ------------------------------------------------------------ once they can be seen

    @Test
    fun `it can light them once they can be seen and the server says so`() {
        val here = GardenState(garden = Garden(rockets = rockets), rockets = sheet)
        assertEquals(all, here.rocketing())
        for (not in listOf(
            here.copy(rockets = null), here.copy(garden = Garden()), here.copy(garden = Garden(rockets = rockets.copy(now = false))), here.copy(garden = Garden(rockets = rockets.copy(at = emptyList()))),
            here.copy(garden = Garden(rockets = rockets.copy(from = emptyList()))), here.copy(garden = Garden(rockets = rockets.copy(stand = emptyList()))), here.copy(garden = Garden(rockets = rockets.copy(day = ""))),
        )) assertNull(not.rocketing())
    }

    @Test
    fun `they are read as the server says them and an older one says nothing of them`() {
        val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
        val said = """{"day":"2026-12-24","why":"project","now":true,"at":[520,240],"from":[548,241],"stand":[580,242],"opens":[{"into":"flower","at":[510,128],"after":900,"colours":["#ffd35a","#fff4bd"]},{"into":"heart","at":[520,118],"after":3150,"colours":["#ff8fc8","#ff8468"]},{"into":"willow","at":[530,122],"after":5400,"colours":["#7acbff","#fff4bd"]}]}"""
        assertEquals(rockets, json.decodeFromString<Garden>("""{"rockets":$said,"sheets":{"rockets":"r1"}}""").rockets)
        assertEquals("r1", json.decodeFromString<Garden>("""{"sheets":{"rockets":"r1"}}""").sheets.rockets)
        assertNull(json.decodeFromString<Garden>("""{"rockets":null,"sheets":{"rockets":null}}""").rockets)
        assertNull(json.decodeFromString<Garden>("{}").rockets)
    }
}
