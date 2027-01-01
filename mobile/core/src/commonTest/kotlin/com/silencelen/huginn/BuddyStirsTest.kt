package com.silencelen.huginn

import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyStance
import com.silencelen.huginn.ui.BuddyStirs
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskInside
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the buddy does in huginn's window to be looked at, as it tells its person something there. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddyStirsTest {
    private val sheet = BuddySheet(key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }), clips = mapOf("pet" to listOf(listOf(0.0, 500.0))))

    private inner class World(private val scope: TestScope) {
        val home = MutableStateFlow<BuddySpot?>(BuddySpot(60f, 700f))
        val stirs = BuddyStirs(now = { scope.testScheduler.currentTime }, home = home).apply { end.value = 240f }
        val inside = MutableStateFlow<DeskInside?>(null)
        val state = MutableStateFlow(BuddyState(available = true))
        fun tells(rang: Int, asks: Boolean = true) { inside.value = DeskInside(DeskCall("garden", "garden", "Shall I?", asks), emptyList(), rang) }
    }

    private fun world(test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this)
        val going = launch { w.stirs.follow(w.inside, w.state) }
        pass(50); test(w); going.cancel(); runCurrent()
        assertNull(w.stirs.at.value, "it is in its place again")
    }

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    /** All there is to be seen until it is at home again, a picture every 16 ms. */
    private fun TestScope.all(w: World, most: Long = 12_000, each: (ms: Long) -> Unit = {}): List<BuddyStance> {
        val seen = mutableListOf<BuddyStance>()
        var ms = 0L
        while (ms < most) { pass(16); ms += 16; each(ms); seen += w.stirs.at.value ?: break }
        // It goes from one place to the next, and is nowhere else meanwhile.
        for ((a, b) in seen.zipWithNext()) assertTrue(abs(a.at.x - b.at.x) <= 12f && abs(a.at.y - b.at.y) <= 9f && abs(a.lean - b.lean) <= 0.04f, "$a, and then $b")
        seen.firstOrNull()?.let { assertTrue(abs(it.at.x - 60f) <= 3f, "it begins at home: $it") }
        seen.lastOrNull()?.let { assertTrue(abs(it.at.x - 60f) <= 3f && it.lean == 0f, "and ends there: $it") }
        return seen
    }

    @Test
    fun it_runs_to_whoever_is_asked_and_goes_home() = world { w ->
        assertNull(w.stirs.at.value)
        w.tells(1)
        val seen = all(w)
        val there = seen.indexOfFirst { it.at.x == 240f }
        assertTrue(there * 16 in 400..700, "it is there in half a second: ${there * 16}")
        assertTrue(seen.take(there).all { it.clip == BuddyClips.WALK && it.lean == 0f }, "on foot")
        val stays = seen.drop(there).takeWhile { it.at.x == 240f }
        assertEquals(12f, 700f - stays.minOf { it.at.y }, "it hops, by pixels of its own")
        assertEquals(2, stays.zipWithNext().count { (a, b) -> a.at.y == 700f && b.at.y < 700f }, "twice")
        assertEquals(BuddyStirs.LEAN, stays.maxOf { it.lean }); assertTrue(stays.size * 16 in 3_500..4_500, "and stays for a while: ${stays.size * 16}")
        assertTrue(seen.all { (it.at.x - 60f) % 3f == 0f && (700f - it.at.y) % 3f == 0f }, "by whole pixels of its own")
        pass(60_000); assertNull(w.stirs.at.value, "once")
    }

    @Test
    fun it_goes_home_sooner_when_that_is_answered() {
        for (at in listOf(200L, 700L, 1_500L, 3_500L)) world { w ->
            w.tells(1)
            val seen = all(w) { if (it / 16 == at / 16) w.inside.value = null }
            assertTrue(seen.size * 16 in at..at + 1_300, "answered after $at ms, and at home after ${seen.size * 16}")
        }
    }

    @Test
    fun for_news_it_hops_where_it_is() = world { w ->
        w.tells(1, asks = false)
        val seen = all(w)
        assertTrue(seen.all { it.at.x == 60f && it.along == 0f && it.lean == 0f && it.clip == BuddyClips.NOW }); assertTrue(seen.any { it.at.y < 700f }); assertTrue(seen.size * 16 in 700..1_100)
    }

    /** There is something beside it that can be pressed, or nothing that says where its floor ends. */
    @Test
    fun without_room_it_hops_where_it_is() {
        for (end in listOf(null, 100f, 20f)) world { w ->
            w.stirs.end.value = end; w.tells(1)
            assertTrue(all(w).run { isNotEmpty() && all { it.at.x == 60f } }, "$end")
        }
    }

    @Test
    fun whoever_asks_meanwhile_comes_after_that() = world { w ->
        w.tells(1); pass(1_000); w.tells(2); pass(5_000)
        assertNotNull(w.stirs.at.value, "it runs once more")
        pass(5_600); assertNull(w.stirs.at.value)
        // It holds up its sign and no more for what it had called for on the desktop.
        w.inside.value = null; pass(500); w.tells(0); pass(500); assertNull(w.stirs.at.value)
        w.tells(3, asks = false); pass(300); assertNotNull(w.stirs.at.value); pass(2_000); assertNull(w.stirs.at.value)
    }

    @Test
    fun its_answer_to_a_touch_comes_between() = world { w ->
        w.tells(1); pass(900)
        val there = w.stirs.at.value!!
        w.state.value = w.state.value.copy(act = BuddyAct(1, "pet", sheet)); pass(20); val stands = w.stirs.at.value!!; pass(3_000)
        assertEquals(stands, w.stirs.at.value); assertEquals(there.at.x, stands.at.x)
        w.state.value = w.state.value.copy(act = null); pass(6_000); assertNull(w.stirs.at.value)
    }

    @Test
    fun it_is_at_home_for_what_can_be_done_with_it() = world { w ->
        w.tells(1); pass(1_500); w.stirs.held = true; pass(1_300); assertNull(w.stirs.at.value)
        w.tells(2); pass(1_000); assertNull(w.stirs.at.value, "it does not run away from that either")
        w.stirs.held = false; w.home.value = null; w.tells(3); pass(500); assertNull(w.stirs.at.value, "its place is not to be seen")
    }

    /** Whoever turns movement on again while somebody waits is not called once more. */
    @Test
    fun what_it_had_called_for_before_is_no_news() = runTest {
        val w = World(this); w.tells(4)
        val going = launch { w.stirs.follow(w.inside, w.state) }
        pass(1_000); assertNull(w.stirs.at.value); w.tells(5); pass(300); assertNotNull(w.stirs.at.value); going.cancel(); runCurrent(); assertNull(w.stirs.at.value)
    }
}
