package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenHandover
import com.silencelen.huginn.ui.GardenLeaving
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

/** An old one leads its child to the family's tree and climbs to its nest, and the child dances it a goodbye. */
@OptIn(ExperimentalCoroutinesApi::class)
class GardenHandoverTest {
    /** As the garden has them: the foot of the tree, and where each of its six nests is from there. */
    private val tree = 232 to 219
    private val nests = listOf(-34 to -27, 31 to -37, -26 to -65, 24 to -75, -29 to -103, 27 to -113)
    private fun leaving(nest: Pair<Int, Int> = nests[2], waits: Pair<Int, Int> = 318 to 226) =
        GardenLeaving(3, waits, tree, tree.first + nest.first to tree.second + nest.second, town = 356 to 240, pace = 41f)

    private fun GardenHandover.all(): List<GardenHandover.Moment> = buildList { var ms = 0L; while (true) { val it = at(ms); add(it); if (it.over) return@buildList; ms += 16 } }
    private fun GardenSpot.high() = y - up

    @Test
    fun `it leads the way to the tree and they hold each other there`() {
        val all = GardenHandover(leaving(), 348 to 224, 34f).all()
        val hug = all.filter { it.child.clip == BuddyClips.PETTED && it.old?.clip == BuddyClips.PETTED }
        assertTrue(hug.size * 16 in 3_000..3_600, "${hug.size * 16} ms")
        for (it in hug) {
            val old = it.old!!
            assertTrue(it.child.x - old.x == 15 && old.x - tree.first in 15..24 && old.y > tree.second, "in each other's arms, before the trunk: $it")
            assertTrue(old.mirrored && !it.child.mirrored, "face to face: the pictures head to the left")
        }
        val before = all.takeWhile { it !in hug }
        for (it in before) {
            val old = it.old!!
            assertTrue(old.x < it.child.x, "the old one goes first: $it")
            assertTrue(old.up == 0 && it.child.up == 0 && old.clip != BuddyClips.PETTED && it.child.clip != BuddyClips.PETTED)
            if (old.clip == BuddyClips.WALK) assertFalse(old.mirrored, "it looks where it goes: $it")
        }
        assertEquals(318 to 226, before.first().old!!.let { it.x to it.y })
    }

    @Test
    fun `it climbs up by itself, to whichever of the nests is its own`() {
        for (nest in nests) {
            val all = GardenHandover(leaving(nest), 348 to 224, 34f).all()
            val climbs = all.dropWhile { it.old?.up == 0 }.takeWhile { it.old != null }
            assertTrue(climbs.isNotEmpty(), "$nest")
            for ((a, b) in climbs.zipWithNext()) assertTrue(b.old!!.high() <= a.old!!.high() + 2 || b.old!!.x != tree.first, "$nest: up the trunk, and not down again: $a $b")
            val last = climbs.last().old!!
            assertTrue(abs(last.x - tree.first - nest.first) <= 2 && abs(last.high() - tree.second - nest.second) <= 2, "$nest: into its nest, and not beside it: $last")
            for (it in climbs) assertTrue(it.child.up == 0 && it.child.clip == BuddyClips.NOW && !it.child.mirrored && it.child.x > tree.first + 20, "$nest: its child stays down there and looks: ${it.child}")
        }
    }

    @Test
    fun `its child dances it a goodbye, and goes back to the houses by itself`() {
        val all = GardenHandover(leaving(), 348 to 224, 34f).all()
        val alone = all.dropWhile { it.old != null }
        assertTrue(alone.all { it.old == null }, "it stays up there")
        val dance = alone.takeWhile { it.child.clip != BuddyClips.PETTED }.map { it.child }
        val here = dance.first().x
        assertTrue(dance.any { it.x < here - 4 } && dance.any { it.x > here + 4 } && dance.maxOf { it.up } >= 8, "to both sides, and up: $dance")
        assertTrue(dance.zipWithNext().count { (a, b) -> a.mirrored != b.mirrored } >= 6, "it turns round and round")
        assertTrue(alone.count { it.child.clip == BuddyClips.PETTED } * 16 in 1_500..2_200)
        val home = alone.dropWhile { it.child.clip != BuddyClips.PETTED }.dropWhile { it.child.clip == BuddyClips.PETTED }.map { it.child }
        assertTrue(home.all { it.mirrored && it.up == 0 }, "to the right")
        assertEquals(GardenSpot(356, 240, mirrored = true), all.last().child)
        assertTrue(all.size * 16 in 15_000..30_000, "${all.size * 16} ms")
    }

    @Test
    fun `nothing in it jumps, wherever they begin, and it has an end`() {
        for (nest in nests) for (waits in listOf(318 to 226, 180 to 250, 700 to 230)) for (child in listOf(348 to 224, 160 to 252, 900 to 226)) {
            val it = GardenHandover(leaving(nest, waits), child, 34f)
            val all = it.all()
            // Whoever was far away is quicker, so that nobody has to wait long.
            assertTrue(all.size * 16 < 40_000, "$waits $child: ${all.size * 16} ms")
            for ((a, b) in all.zipWithNext()) {
                val what = "$nest $waits $child: $a $b"
                assertTrue(abs(a.child.x - b.child.x) <= 5 && abs(a.child.high() - b.child.high()) <= 3, what)
                val (was, now) = (a.old ?: continue) to (b.old ?: continue)
                assertTrue(abs(was.x - now.x) <= 3 && abs(was.high() - now.high()) <= 3, what)
            }
            assertEquals(child, all.first().child.let { it.x to it.y })
        }
    }

    // ------------------------------------------------------------ in the garden

    private val sheet = BuddySheet(key = "a", size = 2, frames = listOf(listOf("..", "..")), clips = mapOf("now" to listOf(listOf(0.0, 500.0)), "walk" to listOf(listOf(0.0, 280.0), listOf(0.0, 280.0))))
    private fun buddy(sign: Int? = null) = BuddyState(available = true, view = BuddyView(buddy = Buddy(name = "Skaii", mood = BuddyMood(pose = "idle", sign = sign))), sheet = sheet)
    private val state = MutableStateFlow(buddy())
    private val meadow = GardenGround(stand = 286 to 240, across = 160..781, down = 226..252)
    private var view = 218..354
    private var clear = true
    private var next: GardenLeaving? = leaving()
    private val climbed = mutableListOf<Int>()
    private var errand: GardenErrand? = null

    private fun TestScope.stroll(from: Pair<Int, Int>? = null, test: (GardenStroll) -> Unit) {
        val s = GardenStroll({ currentTime }, { 0.5f })
        s.looks = { view }
        s.clear = { clear }
        s.leaving = { next }
        s.climbed = { climbed += it; next = null }
        s.errand = { errand }
        s.delivered = { errand = null }
        from?.let(s::hatched)
        val life = backgroundScope.launch { s.live(state, meadow) }
        runCurrent()
        test(s)
        life.cancel()
    }
    private fun TestScope.pass(ms: Long, look: () -> Unit = {}) { val end = currentTime + ms; while (currentTime < end) { advanceTimeBy(16); runCurrent(); look() } }

    @Test
    fun `out of its egg it looks round, says goodbye, and only then takes something to its house`() = runTest {
        errand = GardenErrand("w1", "library", 396 to 215)
        stroll(from = 348 to 224) { s ->
            pass(1_300) { assertNull(s.goodbye.value) }
            var held = false
            var ends = 0L
            pass(29_000) {
                if (s.goodbye.value != null) { held = held || s.goodbye.value?.old?.clip == BuddyClips.PETTED; assertNull(s.at.value!!.carries); ends = currentTime }
            }
            assertTrue(held)
            assertTrue(ends < currentTime - 100, "it has an end")
            assertEquals(listOf(3), climbed, "once")
            pass(12_000)
            assertNull(errand)
        }
    }

    @Test
    fun `it waits until somebody looks there, and until its child has no sign to hold up`() = runTest {
        view = 500..636
        state.value = buddy(sign = 1)
        stroll { s ->
            pass(8_000) { assertNull(s.goodbye.value) }
            view = 250..386
            pass(8_000) { assertNull(s.goodbye.value) }
            state.value = buddy()
            pass(1_000)
            assertNotNull(s.goodbye.value)
        }
    }

    @Test
    fun `whoever looks away in the middle of it has it begin again, and after it has climbed not any more`() = runTest {
        stroll { s ->
            pass(6_000)
            assertNotNull(s.goodbye.value?.old)
        }
        assertEquals(emptyList(), climbed)
        stroll { s ->
            assertEquals(318 to 226, s.goodbye.value?.old?.let { it.x to it.y }, "from the beginning")
            pass(20_000)
            assertEquals(listOf(3), climbed)
        }
        stroll { s ->
            assertEquals(0, s.at.value!!.up)
            pass(3_000) { assertNull(s.goodbye.value) }
        }
    }

    @Test
    fun `out of everybody's sight nobody climbs, and it begins anew when somebody is back`() = runTest {
        stroll { s ->
            pass(5_000)
            assertNotNull(s.goodbye.value?.old)
            view = 600..736
            pass(700)
            view = 218..354
            pass(700)
            assertNotNull(s.goodbye.value?.old, "a glance to the side is not that")
            view = 600..736
            pass(30_000)
            assertNull(s.goodbye.value)
            assertEquals(emptyList(), climbed)
            assertTrue(s.at.value!!.let { it.x in view && it.up == 0 }, "its child has come along")
            view = 218..354
            pass(400)
            assertTrue(s.goodbye.value!!.old!!.x > 300, "from the beginning: ${s.goodbye.value}")
            pass(40_000)
            assertEquals(listOf(3), climbed)
        }
    }

    @Test
    fun `pulled a little to the side, or in a very narrow view, it goes on and has one end`() = runTest {
        // Those show where they stood and the way to the houses, and not the tree.
        for ((first, then) in listOf(218..354 to 273..410, 298..338 to 298..338)) {
            view = first
            next = leaving()
            climbed.clear()
            stroll { s ->
                pass(3_000)
                assertNotNull(s.goodbye.value?.old)
                view = then
                var again = 0
                var was = true
                pass(60_000) { val on = s.goodbye.value != null; if (on && !was) again++; was = on }
                assertEquals(0 to listOf(3), again to climbed, "$then")
                assertNull(s.goodbye.value)
            }
        }
    }

    @Test
    fun `the server hears of it once somebody has seen the old one up there, or its child without it`() = runTest {
        stroll { s ->
            pass(3_000)
            view = 290..427
            var most = 2_000
            while (s.goodbye.value?.old != null) { pass(16); check(most-- > 0) }
            assertNotNull(s.goodbye.value)
            while (s.at.value!!.x < view.first) { assertEquals(emptyList(), climbed); pass(16); check(most-- > 0) }
            assertEquals(listOf(3), climbed)
        }
    }

    @Test
    fun `behind a card nobody climbs, and it begins anew once that is gone`() = runTest {
        clear = false
        stroll { s ->
            pass(8_000) { assertNull(s.goodbye.value) }
            clear = true
            pass(5_000)
            assertNotNull(s.goodbye.value?.old)
            clear = false
            pass(700)
            clear = true
            pass(700)
            assertNotNull(s.goodbye.value?.old, "one that is closed again at once")
            clear = false
            pass(30_000)
            assertNull(s.goodbye.value)
            assertEquals(emptyList(), climbed)
            clear = true
            pass(400)
            assertTrue(s.goodbye.value!!.old!!.x > 300, "from the beginning: ${s.goodbye.value}")
            pass(40_000)
            assertEquals(listOf(3), climbed)
        }
    }

    @Test
    fun `where it has been seen on another device meanwhile, its child says goodbye to nobody`() = runTest {
        stroll { s ->
            pass(5_000)
            assertNotNull(s.goodbye.value?.old)
            next = null
            pass(50)
            assertNull(s.goodbye.value)
            pass(20_000) { assertEquals(0, s.at.value!!.up, "it dances for nobody") }
            assertEquals(emptyList(), climbed)
        }
    }

    @Test
    fun `with its egg it stays where that is while somebody looks there, and else it comes along`() = runTest {
        next = null
        val nook = GardenGround(stand = 318 to 226, across = 160..781, down = 226..252)
        val s = GardenStroll({ currentTime }, { 0.9f })
        s.looks = { view }
        s.sits = { true }
        val life = backgroundScope.launch { s.live(state, nook) }
        pass(60_000) { assertEquals(GardenSpot(318, 226), s.at.value) }
        view = 600..736
        pass(12_000)
        assertTrue(s.at.value!!.x in view)
        view = 250..386
        pass(15_000)
        assertEquals(318 to 226, s.at.value!!.let { it.x to it.y }, "back to its egg")
        life.cancel()
    }
}
