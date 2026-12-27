package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenComing
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLeaving
import com.silencelen.huginn.ui.GardenParty
import com.silencelen.huginn.ui.GardenPartying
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The party there is when the buddy grows: the old ones come down from their tree, it grows before them, and they go home. And how it comes home itself. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenPartyTest {
    /** As the garden has them: the foot of the tree, where each of its six nests is from there, and where they sit. */
    private val tree = 232 to 219
    private val nests = listOf(-34 to -33, 31 to -43, -26 to -71, 24 to -81, -29 to -109, 27 to -119)
    private val at = 258 to 238
    private val seats = listOf(290 to 246, 208 to 244, 238 to 251)

    /** [n] of those who live up there come, the youngest first, and that one has the nest number [last]. */
    private fun party(n: Int = 3, last: Int = 4, foot: (Int) -> Pair<Int, Int> = { tree }) = GardenPartying(
        "grown", at, List(n) { i -> foot(i).let { it to nests[(last - i + nests.size) % nests.size] }.let { (foot, nest) -> GardenComing(9 - i, foot.first + nest.first to foot.second + nest.second, foot, seats[i], 52f) } },
    )

    private fun GardenParty.all(): List<GardenParty.Moment> = buildList { var ms = 0L; while (true) { val it = at(ms); add(it); if (it.over) return@buildList; ms += 16 } }
    private fun GardenSpot.high() = y - up

    @Test
    fun `the old ones climb down one after the other and sit round it`() {
        val all = GardenParty(party(), 300 to 240, 34f).all()
        val first = all.first()
        assertEquals(300 to 240, first.child.x to first.child.y)
        assertEquals(emptyMap(), first.old, "all of them are up in their nests")
        val comes = all.mapNotNull { it.old.keys.toList().takeIf { it.isNotEmpty() } }.distinct().take(3)
        assertEquals(listOf(setOf(9), setOf(9, 8), setOf(9, 8, 7)), comes.map { it.toSet() }, "the youngest first")
        for ((i, n) in listOf(9, 8, 7).withIndex()) {
            val it = all.mapNotNull { it.old[n] }
            val nest = tree.first + nests[4 - i].first to tree.second + nests[4 - i].second
            assertTrue(abs(it.first().x - nest.first) <= 2 && abs(it.first().high() - nest.second) <= 2, "$n: out of its own nest: ${it.first()}")
            val down = it.takeWhile { it.clip != BuddyClips.NOW }
            assertTrue(down.any { it.x == tree.first && it.up > 5 } && down.any { it.x == tree.first && it.up == 0 }, "$n: down the trunk")
            assertEquals(GardenSpot(seats[i].first, seats[i].second, mirrored = seats[i].first < at.first), it.first { it.clip == BuddyClips.NOW }, "$n: to its seat, and looks at it")
        }
        val there = all.first { it.glitters != null }
        assertEquals(seats.toSet(), there.old.values.map { it.x to it.y }.toSet(), "it begins when all of them sit there")
        assertTrue(there.old.values.all { it.up == 0 && it.clip == BuddyClips.NOW })
        assertEquals(at, there.child.x to there.child.y)
    }

    @Test
    fun `it hops, holds its breath, and then it has grown and stays so`() {
        val all = GardenParty(party(), 300 to 240, 34f).all()
        val eager = all.dropWhile { it.old.size < 3 || it.old.values.any { it.clip != BuddyClips.NOW } }.takeWhile { it.glitters == null }
        assertTrue(eager.any { it.child.up == 3 } && eager.size * 16 in 1_000..1_300, "it can hardly wait")
        val since = all.dropWhile { it.glitters == null }
        assertEquals(0L, since.first().glitters!! / 16)
        assertTrue(since.zipWithNext().all { (a, b) -> b.glitters!! - a.glitters!! == 16L })
        // Small, and for a blink not, and once more small.
        val sizes = all.map { it.small }.fold(emptyList<Pair<Boolean, Int>>()) { runs, small -> if (runs.lastOrNull()?.first == small) runs.dropLast(1) + (small to runs.last().second + 1) else runs + (small to 1) }
        assertEquals(listOf(true, false, true, false), sizes.map { it.first })
        assertTrue(sizes[1].second * 16 in 140..200 && sizes[2].second * 16 in 140..200, "$sizes")
        assertTrue(all.all { it.grown == (it.glitters != null && it.glitters!! >= GardenParty.HOLDS_MS) }, "after it has held its breath")
        assertTrue(all.filter { it.small }.none { it.grown } && all.dropWhile { !it.grown }.none { it.small })
        assertTrue(since.takeWhile { !it.grown }.all { it.child.up == 0 && it.child.x - at.first in 0..1 })
        assertTrue(all.dropWhile { !it.grown }.first().child.clip == BuddyClips.PETTED)
    }

    @Test
    fun `all of them are glad about that, and climb up again to their own nests`() {
        val all = GardenParty(party(), 300 to 240, 34f).all()
        val after = all.dropWhile { !it.grown }
        for ((i, n) in listOf(9, 8, 7).withIndex()) {
            val it = after.map { it.old[n] }
            assertTrue(it.filterNotNull().filter { it.clip == BuddyClips.PETTED }.let { it.maxOf { it.up } == 5 && it.all { it.x == seats[i].first } }, "$n hops where it sits")
            val climbs = it.filterNotNull().filter { it.x == tree.first && it.up > 0 }
            for ((a, b) in climbs.zipWithNext()) assertTrue(b.up >= a.up, "$n: up the trunk, and not down again")
            val last = it.filterNotNull().last()
            assertTrue(abs(last.x - tree.first - nests[4 - i].first) <= 2 && abs(last.high() - tree.second - nests[4 - i].second) <= 2, "$n: into its nest: $last")
            assertNull(it.last(), "and there it stays")
            assertEquals(1, it.zipWithNext().count { (a, b) -> (a == null) != (b == null) })
        }
        assertTrue(after.all { it.child.x == at.first && it.child.y == at.second })
        val waves = after.dropWhile { it.old.isNotEmpty() }
        assertTrue(waves.all { it.child.clip == BuddyClips.PETTED } && waves.size * 16 in 900..1_100, "it waves after them: ${waves.size}")
        assertTrue(all.size * 16 in 15_000..30_000, "${all.size * 16} ms")
    }

    @Test
    fun `before there are any old ones it has its party by itself`() {
        val all = GardenParty(party(0), 286 to 240, 34f).all()
        assertTrue(all.all { it.old.isEmpty() } && all.any { it.grown } && all.size * 16 in 5_000..9_000, "${all.size * 16} ms")
        assertEquals(at, all.last().child.let { it.x to it.y })
    }

    @Test
    fun `nothing in it jumps, whoever comes and wherever they live, and nobody is in anybody's way on the trunk`() {
        // The seventh of them has the first nest of a tree of its own.
        val another = 362 to 219
        val families = (0..3).flatMap { n -> nests.indices.filter { it >= n - 1 }.map { party(n, it) } } + party(3, 0) { if (it == 0) another else tree } + party(3, 1) { if (it < 2) another else tree }
        for (party in families) for (child in listOf(300 to 240, 160 to 252, 900 to 226)) {
            val all = GardenParty(party, child, 34f).all()
            val who = party.coming.map { it.generation to it.nest }
            assertTrue(all.size * 16 < 32_000, "$who $child: ${all.size * 16} ms")
            assertEquals(child, all.first().child.let { it.x to it.y })
            for ((a, b) in all.zipWithNext()) {
                assertTrue(abs(a.child.x - b.child.x) <= 5 && abs(a.child.high() - b.child.high()) <= 3, "$child: ${a.child} ${b.child}")
                for ((n, was) in a.old) {
                    val now = b.old[n] ?: continue
                    assertTrue(abs(was.x - now.x) <= 4 && abs(was.high() - now.high()) <= 4, "$who, $n: $was $now")
                }
                val up = b.old.entries.filter { (n, it) -> it.up > 0 && it.clip == BuddyClips.WALK && it.x == party.coming.first { it.generation == n }.tree.first }
                for ((i, one) in up.withIndex()) for (other in up.drop(i + 1)) if (one.value.x == other.value.x) {
                    assertTrue(abs(one.value.up - other.value.up) >= 12, "$who: ${one.key} and ${other.key}: ${one.value} ${other.value}")
                }
            }
        }
    }

    // ------------------------------------------------------------ in the garden

    private val sheet = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0))))
    private fun buddy(sign: Int? = null, pose: String = "idle") = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = pose, sign = sign))), sheet = sheet)
    private val state = MutableStateFlow(buddy())
    private val meadow = GardenGround(stand = 286 to 240, across = 160..781, down = 226..252)
    private var view = 181..317
    private var clear = true
    private var next: GardenPartying? = party()
    private var leaving: GardenLeaving? = null
    private var errand: GardenErrand? = null
    private var brings = true
    private val grown = mutableListOf<String>()
    private var stops = 0

    private fun TestScope.stroll(home: Boolean = false, test: (GardenStroll) -> Unit) {
        val s = GardenStroll({ currentTime }, { 0.5f })
        s.looks = { view }
        s.clear = { clear }
        s.party = { next }
        s.partied = { grown += it.to; next = null }
        s.leaving = { leaving }
        s.climbed = { leaving = null }
        s.errand = { errand }
        s.delivered = { errand = null }
        s.stopped = { stops++ }
        s.brings = { brings }
        if (home) s.comesHome(meadow)
        val life = backgroundScope.launch { s.live(state, meadow) }
        runCurrent()
        test(s)
        life.cancel()
    }
    private fun TestScope.pass(ms: Long, look: () -> Unit = {}) { val end = currentTime + ms; while (currentTime < end) { advanceTimeBy(16); runCurrent(); look() } }

    @Test
    fun `its party begins once somebody looks there, and after that it takes what is new to its house`() = runTest {
        errand = GardenErrand("w1", "library", 396 to 215)
        view = 500..636
        stroll { s ->
            // It does what there is to do meanwhile.
            pass(20_000) { assertNull(s.feast.value) }
            assertNull(errand)
            // Behind a card nobody would see any of that.
            errand = GardenErrand("w2", "library", 396 to 215)
            clear = false
            view = 181..317
            pass(10_000) { assertNull(s.feast.value); assertNull(s.at.value!!.carries) }
            assertEquals("w2", errand?.what)
            clear = true
            var ends = 0L
            var told = 0L
            pass(40_000) {
                val it = s.feast.value ?: return@pass
                ends = currentTime
                if (grown.isNotEmpty() && told == 0L) { told = currentTime; assertTrue(it.grown && !it.small, "$it") }
                assertNull(s.at.value!!.carries, "nothing in its hands")
            }
            assertEquals(listOf("grown") to 0, grown.toList() to stops, "once")
            assertTrue(told in 1 until ends - 4_000, "as soon as it has, and then it goes on")
            assertEquals(249, s.feastAt, "in the middle of all of them")
            assertNull(errand)
        }
    }

    @Test
    fun `an old one says goodbye before there is a party, and nobody holds a sign at either`() = runTest {
        view = 218..354
        leaving = GardenLeaving(3, 318 to 226, tree, 206 to 154, town = 356 to 240, pace = 41f)
        state.value = buddy(sign = 1)
        stroll { s ->
            pass(8_000) { assertTrue(s.goodbye.value == null && s.feast.value == null) }
            state.value = buddy()
            pass(1_000)
            assertNotNull(s.goodbye.value)
            pass(60_000) { assertTrue(s.goodbye.value == null || s.feast.value == null) }
            assertEquals(listOf("grown"), grown)
        }
    }

    @Test
    fun `whoever looks away before it has grown has it begin again, and after that it goes on`() = runTest {
        stroll { s ->
            pass(4_000)
            assertTrue(s.feast.value!!.old.isNotEmpty())
            view = 600..736
            pass(700)
            view = 181..317
            pass(700)
            assertNotNull(s.feast.value, "a glance to the side is not that")
            view = 600..736
            pass(20_000)
            assertNull(s.feast.value)
            assertEquals(emptyList<String>() to 1, grown.toList() to stops)
            assertTrue(s.at.value!!.let { it.x in view && it.up == 0 }, "it has come along")
            view = 181..317
            pass(300)
            assertTrue(s.feast.value!!.let { it.small && it.old.isEmpty() && it.glitters == null }, "from the beginning")
            var most = 3_000
            while (grown.isEmpty()) { pass(16); check(most-- > 0) }
            view = 600..736
            pass(3_000)
            assertNotNull(s.feast.value, "they climb home without them")
            pass(30_000)
            assertNull(s.feast.value)
            assertEquals(listOf("grown") to 1, grown.toList() to stops)
        }
    }

    @Test
    fun `where somebody else has seen it meanwhile there is no party any more`() = runTest {
        stroll { s ->
            pass(5_000)
            assertNotNull(s.feast.value)
            next = null
            pass(50)
            assertNull(s.feast.value)
            pass(10_000) { assertEquals(0, s.at.value!!.up) }
            assertEquals(emptyList(), grown)
        }
    }

    // ------------------------------------------------------------ home again

    @Test
    fun `from a journey it comes in at the right end of what they see, with its things over its shoulder`() = runTest {
        next = null
        errand = GardenErrand("w1", "travel-museum", 748 to 215)
        view = 218..354
        brings = false
        stroll(home = true) { s ->
            assertTrue(s.at.value!!.let { it.inside && it.x == 354 + GardenStroll.BODY }, "it is not there yet: ${s.at.value}")
            pass(1_000) { assertTrue(s.at.value!!.inside) }
            brings = true
            pass(300)
            val seen = mutableListOf<GardenSpot>()
            while (s.at.value!!.pack) pass(16) { seen += s.at.value!! }
            assertTrue(seen.dropLast(1).all { it.pack && !it.inside && !it.mirrored && it.carries == null }, "it heads left, and has nothing else in its hands")
            assertTrue(seen.zipWithNext().all { (a, b) -> a.x - b.x in 0..1 }, "one step after the other: $seen")
            assertEquals(286 to 240, s.at.value!!.let { it.x to it.y }, "to where they look")
            // It stands there for a moment, and takes what it has brought to its house.
            pass(1_200) { assertEquals(GardenSpot(286, 240), s.at.value) }
            pass(600)
            assertEquals("w1", s.at.value!!.carries)
        }
    }

    @Test
    fun `what cannot be had is not waited for for ever, and pulled aside it comes to where they are`() = runTest {
        next = null
        view = 218..354
        brings = false
        stroll(home = true) { s ->
            pass(3_900) { assertTrue(s.at.value!!.inside) }
            pass(1_000)
            assertTrue(s.at.value!!.pack)
            // Where nobody looks it is home in no time.
            view = 500..636
            pass(2_000)
            assertFalse(s.at.value!!.let { it.pack || it.inside }, "${s.at.value}")
            pass(12_000)
            assertTrue(s.at.value!!.let { !it.pack && it.x in view }, "${s.at.value}")
        }
    }

    @Test
    fun `before their eyes the sign goes and somebody comes home`() = runTest {
        next = null
        state.value = buddy(pose = "away")
        view = 218..354
        stroll { s ->
            // It stands where the buddy lives, wherever they go.
            pass(10_000) { assertEquals(GardenSpot(286, 240), s.at.value) }
            view = 600..736
            pass(10_000) { assertEquals(GardenSpot(286, 240), s.at.value) }
            state.value = buddy()
            pass(700)
            assertTrue(s.at.value!!.let { it.pack && it.x in 700..736 + GardenStroll.BODY }, "in at the end of what they see: ${s.at.value}")
            pass(12_000)
            assertTrue(s.at.value!!.let { !it.pack && it.x in view })
        }
        // Where nothing moves it is there.
        val s = GardenStroll({ 0L })
        s.looks = { view }
        s.comesHome(meadow)
        s.keepUp(meadow)
        assertFalse(s.at.value!!.let { it.inside || it.pack || it.x !in view }, "${s.at.value}")
        // And so is the sign, at its own place.
        s.keepUp(meadow, stays = true)
        val sign = GardenStroll({ 0L })
        sign.looks = { view }
        sign.keepUp(meadow, stays = true)
        assertEquals(GardenSpot(286, 240), sign.at.value)
    }
}
