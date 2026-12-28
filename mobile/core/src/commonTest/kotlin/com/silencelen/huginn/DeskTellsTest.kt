package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddyOuting
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskAnswer
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
import com.silencelen.huginn.ui.DeskOut
import com.silencelen.huginn.ui.DeskPress
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.DeskWindow
import com.silencelen.huginn.ui.Desktop
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SECOND = 1_000L
private const val MINUTE = 60_000L

/** The buddy telling its person on the desktop what there is, in virtual time over a desktop of numbers. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskTellsTest {
    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1920f, 1080f))
    private val second = DeskScreen("two", DeskBox(1920f, 0f, 3840f, 1080f))
    private val floor = 1040f
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private fun feels(pose: String = "idle", stroll: Boolean = false, quiet: Boolean = false, trip: String? = null) = BuddyState(
        available = true, sheet = sheet, peek = sheet.copy(key = "p"),
        view = BuddyView(family = "f", hatched = true, hush = BuddyHush(1).takeIf { quiet }, outing = trip?.let { BuddyOuting(1, "woods", it) }, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = pose, stroll = stroll))),
    )

    private inner class World(private val scope: TestScope, first: BuddyState) {
        val state = MutableStateFlow(first)
        val calls = DeskCalls { scope.testScheduler.currentTime }
        val clock = BuddyClock().apply { nextAt = 9 * 60 * MINUTE }
        var on = screen
        var quiet = false
        var ours = false
        var hand: BuddySpot? = null
        var window: DeskWindow? = null
        /** So long the server takes for an answer, and what it says then. */
        var takes = 0L
        var says: BuddyState? = null
        private val desk = object : Desktop {
            override suspend fun look(seat: Long?) = DeskSight(on, on.box.copy(bottom = floor), setOf(screen, second), front = window, seat = window?.takeIf { it.id == seat }, quiet = quiet || ours, ours = ours && !quiet)
            override fun pointer(screen: DeskScreen) = hand.takeIf { screen == on }
            override suspend fun idle(): Long? = null
        }
        val walk = DeskWalk(
            now = { scope.testScheduler.currentTime }, desktop = desk, clock = clock, chance = { 0.5f },
            refresh = { kotlinx.coroutines.delay(takes); says?.let { state.value = it } },
        )
        val out: DeskOut? get() = walk.out.value
        val told: String? get() = walk.tells.value?.call?.key
        fun go(still: Boolean = false) = scope.launch { walk.follow(state, MutableStateFlow(emptySet()), still, calls) }
    }

    private fun world(first: BuddyState = feels(), still: Boolean = false, before: World.() -> Unit = {}, test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this, first).apply(before)
        val going = w.go(still)
        test(w)
        going.cancel()
    }

    private fun asks(key: String, words: String = "Shall I?") = DeskCall(key, key, words, asks = true, answers = listOf(DeskAnswer("1", "Yes"), DeskAnswer("2", "No")))
    private fun news(key: String, words: String = "Your answer is there.") = DeskCall(key, key, words, asks = false)
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private fun TestScope.until(ms: Long, done: () -> Boolean): Long {
        val from = testScheduler.currentTime
        while (!done()) {
            check(testScheduler.currentTime - from < ms) { "not within $ms ms" }
            pass(10)
        }
        return testScheduler.currentTime - from
    }

    @Test
    fun `it comes at once when somebody asks, first its eyes and then all of it, and says who that is`() = world { w ->
        pass(SECOND)
        assertNull(w.out)
        w.calls.post(asks("website"))
        until(SECOND) { w.out != null }
        assertEquals(true, w.walk.telling.value)
        assertTrue(w.out!!.peeks && w.out!!.low > 0, "${w.out}")
        assertEquals(1920f - DeskWalk.RISE_AT, w.out!!.at.x)
        until(SECOND) { w.out!!.low == 0f }
        assertTrue(w.out!!.peeks)
        assertNull(w.told)
        until(2 * SECOND) { !w.out!!.peeks }
        var top = floor
        until(SECOND) { top = minOf(top, w.out!!.at.y); w.told != null }
        assertEquals(floor - DeskWalk.HOP, top, 2f, "it hops")
        assertEquals("website" to BuddySpot(1920f - DeskWalk.RISE_AT, floor), w.told to w.walk.tells.value!!.at)
        pass(DeskWalk.MINDS_MS)
        assertEquals("website", w.told)
        // Nobody has minded it: its eyes are there for as long as somebody waits.
        pass(60 * MINUTE)
        assertNull(w.told)
        assertTrue(w.out!!.peeks && w.out!!.low == 0f, "${w.out}")
        assertEquals(true, w.walk.telling.value)
        w.calls.over(listOf("website"))
        until(SECOND) { w.out == null }
        assertNull(w.walk.telling.value)
    }

    @Test
    fun `it tells one after the other and those who are still to come wait beside it`() = world { w ->
        for (key in listOf("website", "photos", "recipes")) { w.calls.post(asks(key)); pass(10) }
        w.calls.post(news("rome"))
        until(4 * SECOND) { w.told != null }
        val order = mutableListOf<String>()
        while (w.out != null) {
            w.walk.tells.value?.let { t ->
                order += t.call.key
                assertEquals(listOf("website", "photos", "recipes").drop(order.size), t.next.map { it.key })
                if (t.call.asks) w.calls.over(listOf(t.call.key))
            }
            until(20 * SECOND) { w.told != order.last() }
            if (order.size < 4) until(SECOND) { w.told != null } else until(SECOND) { w.out == null }
        }
        assertEquals(listOf("website", "photos", "recipes", "rome"), order)
        assertEquals(setOf(), w.calls.keys)
    }

    @Test
    fun `for news it only looks over the edge, and is gone once that has been read`() = world { w ->
        w.calls.post(news("rome"))
        until(3 * SECOND) { w.told != null }
        val first = testScheduler.currentTime
        while (w.told != null) { assertTrue(w.out!!.peeks && w.out!!.low == 0f); pass(50) }
        assertEquals(DeskWalk.READS_MS + 25 * DeskWalk.LETTER_MS, testScheduler.currentTime - first, 400L)
        until(SECOND) { w.out == null }
        assertEquals(setOf(), w.calls.keys)
        pass(60 * MINUTE)
        assertNull(w.out)
    }

    @Test
    fun `whoever has the pointer on it reads for as long as they like`() = world { w ->
        w.calls.post(news("rome"))
        until(3 * SECOND) { w.told != null }
        w.walk.reads = true
        pass(5 * MINUTE)
        assertEquals("rome", w.told)
        w.walk.reads = false
        until(8 * SECOND) { w.told == null }
    }

    @Test
    fun `later sends it down for a quarter of an hour`() = world { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told != null }
        w.calls.later()
        until(2 * SECOND) { w.out == null }
        pass(DeskCalls.LATER_MS - 5 * SECOND)
        assertNull(w.out)
        until(10 * SECOND) { w.told == "website" }
    }

    @Test
    fun `asleep it comes all the same, slowly and without a hop`() = world(feels(pose = "asleep")) { w ->
        w.calls.post(asks("website"))
        until(SECOND) { w.out != null }
        val rises = until(3 * SECOND) { assertTrue(!w.out!!.peeks && w.out!!.at.y == floor); w.told != null }
        assertTrue(rises > SECOND, "$rises ms")
        w.calls.post(news("rome"))
        w.calls.over(listOf("website"))
        until(2 * SECOND) { w.told == "rome" }
        until(20 * SECOND) { w.out == null }
        // And with news alone no more of it is there than its face.
        w.calls.post(news("oslo"))
        until(4 * SECOND) { w.told == "oslo" }
        assertTrue(w.out!!.peeks)
    }

    @Test
    fun `from a journey or a trip it cannot come, nor while it is to be quiet, and says so`() {
        for (first in listOf(feels(pose = "away"), feels(trip = "there"), feels(trip = "back"), feels(quiet = true), BuddyState(available = true))) world(first) { w ->
            w.calls.post(asks("website"))
            until(4 * SECOND) { w.walk.telling.value == false }
            pass(MINUTE)
            assertNull(w.out)
            assertEquals(false, w.walk.telling.value)
            // With its bundle beside it, it has not gone yet.
            w.state.value = feels(trip = "packed")
            until(21 * SECOND) { w.told == "website" }
            assertEquals(true, w.walk.telling.value)
        }
    }

    @Test
    fun `over a film it says nothing, and what was not told is told after that`() = world { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told != null }
        w.quiet = true
        until(2 * SECOND) { w.out == null }
        until(6 * SECOND) { w.walk.telling.value == false }
        assertNull(w.told)
        pass(10 * MINUTE)
        w.quiet = false
        until(24 * SECOND) { w.told == "website" }
    }

    @Test
    fun `while its person is in huginn itself it comes to tell something and for nothing else`() = world(feels(stroll = true), before = { ours = true; clock.nextAt = 0 }) { w ->
        pass(5 * MINUTE)
        assertNull(w.out)
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told == "website" }
        pass(MINUTE)
        assertEquals("website", w.told)
        w.calls.over(listOf("website"))
        until(2 * SECOND) { w.out == null }
    }

    @Test
    fun `a server that does not answer keeps nobody waiting, and what it says meanwhile is heard`() = world(before = { takes = 8 * SECOND; says = feels(pose = "waiting") }) { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told != null }
        assertEquals("idle", w.state.value.view?.buddy?.mood?.pose)
        until(8 * SECOND) { w.state.value.view?.buddy?.mood?.pose == "waiting" }
        assertEquals("website", w.told)
    }

    @Test
    fun `where nothing is to move it is there and then it is not`() = world(still = true) { w ->
        w.calls.post(asks("website"))
        until(SECOND) { w.out != null }
        until(2 * SECOND) { assertEquals(floor to 0f, w.out!!.at.y to w.out!!.low); w.told != null }
        assertTrue(!w.out!!.peeks)
        w.walk.answered()
        w.calls.over(listOf("website"))
        until(SECOND) { w.out?.let { assertEquals(floor to 0f, it.at.y to it.low) } == null }
    }

    @Test
    fun `on a stroll it comes down from where it sits to tell something`() = world(feels(stroll = true), before = { clock.nextAt = 0; window = DeskWindow(7, DeskBox(300f, 200f, 1300f, 800f)) }) { w ->
        until(3 * MINUTE) { w.out?.let { it.at.y == 200f && it.clip == BuddyClips.NOW } == true }
        w.calls.post(asks("website"))
        until(MINUTE) { w.told != null }
        assertEquals(floor, w.walk.tells.value!!.at.y)
        w.calls.over(listOf("website"))
        until(3 * SECOND) { w.out == null }
    }

    @Test
    fun `it goes to the screen its person is on`() = world { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told != null }
        w.on = second
        until(MINUTE) { w.told != null && w.out?.screen == second }
        assertEquals(3840f - DeskWalk.RISE_AT, w.out!!.at.x)
    }

    @Test
    fun `a press on it is for what it tells, and with an answer it jumps for joy`() = world { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told != null }
        pass(SECOND)
        w.hand = w.out!!.at.let { BuddySpot(it.x, it.y - 20) }
        assertEquals(DeskPress.CALL, w.walk.press(w.hand!!))
        pass(SECOND)
        assertEquals("website", w.told)
        w.walk.answered()
        w.calls.over(listOf("website"))
        var top = floor
        until(3 * SECOND) { w.out?.let { top = minOf(top, it.at.y) }; w.out == null }
        assertEquals(floor - DeskWalk.GLAD, top, 2f)
    }

    @Test
    fun `sent home it takes that along for later, and cannot come for an hour`() = world { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told != null }
        w.walk.sendHome()
        until(2 * SECOND) { w.out == null }
        assertEquals(listOf(), w.calls.due())
        w.calls.post(asks("photos"))
        pass(SECOND)
        assertEquals(false, w.walk.telling.value)
        pass(50 * MINUTE)
        assertNull(w.out)
        until(12 * MINUTE) { w.told != null }
    }

    @Test
    fun `whoever has much to tell goes for a walk all the same`() = world(feels(stroll = true), before = { clock.nextAt = 12 * MINUTE }) { w ->
        repeat(4) { n ->
            w.calls.post(news("chat $n"))
            until(3 * SECOND) { w.told != null }
            until(20 * SECOND) { w.out == null }
            pass(30 * SECOND)
        }
        until(16 * MINUTE) { w.out?.clip == BuddyClips.WALK }
        assertNotNull(w.out)
    }

    private fun assertEquals(is_: Long, was: Long, off: Long) = assertTrue(was - is_ in -off..off, "$was, and not $is_")
}
