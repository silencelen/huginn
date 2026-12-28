package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskAbsence
import com.silencelen.huginn.ui.DeskAnswer
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
import com.silencelen.huginn.ui.DeskPress
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.Desktop
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SECOND = 1_000L
private const val MINUTE = 60_000L

/** The buddy calls its person, waits with only its eyes there where nobody answers, and holds up a paper to whoever has been away. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskEyesTest {
    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1920f, 1080f))
    private val second = DeskScreen("two", DeskBox(1920f, 0f, 3840f, 1080f))
    private val floor = 1040f
    private val place = BuddySpot(1920f - DeskWalk.RISE_AT, floor)
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private fun feels(pose: String = "idle", peeks: Boolean = true, sign: Int? = null) = BuddyState(
        available = true, sheet = sheet, peek = sheet.copy(key = "p").takeIf { peeks },
        view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = pose, sign = sign))),
    )

    private inner class World(private val scope: TestScope, first: BuddyState) {
        val now get() = scope.testScheduler.currentTime
        val state = MutableStateFlow(first)
        val calls = DeskCalls { now }
        var on = screen
        var quiet = false
        var hand: BuddySpot? = BuddySpot(600f, 400f)

        /** When somebody last touched anything there. Null: they are at it all the time. And what the clock on the wall has gone on for while the computer slept. */
        var left: Long? = null
        var locked = false
        var slept = 0L

        /** So long the server takes to say how it feels. And nobody can say how it looks there. */
        var takes = 0L
        var blind = false
        val rang = mutableListOf<Long>()

        /** This happens while somebody asks how long ago anything was touched. */
        var asked: suspend () -> Unit = {}
        val absence = DeskAbsence({ now }, { now + slept })
        private val desk = object : Desktop {
            override suspend fun look(seat: Long?): DeskSight? {
                if (blind) return null
                val nobody = untouched().takeIf { locked || it >= 5 * MINUTE && !quiet }
                return DeskSight(on, on.box.copy(bottom = floor), setOf(screen, second), quiet = quiet || nobody != null, nobody = nobody)
            }
            override fun pointer(screen: DeskScreen) = hand.takeIf { screen == on }
            override suspend fun idle(): Long { asked(); return untouched() }
        }
        private fun untouched() = left?.let { now - it } ?: 0
        val walk = DeskWalk(now = { now }, desktop = desk, clock = BuddyClock().apply { nextAt = 999 * 60 * MINUTE }, chance = { 0.5f }, refresh = { delay(takes) }, absence = absence, voice = { rang += now })
        val out get() = walk.out.value
        val told: String? get() = walk.tells.value?.takeIf { it.paper.isEmpty() }?.call?.key
        val paper: List<String> get() = walk.tells.value?.paper.orEmpty().map { it.key }

        /** No more of it is there than its eyes, and it says nothing. */
        val eyes get() = out.let { it != null && (it.peeks && it.low == 0f || it.low == DeskWalk.EYES) } && walk.tells.value == null
        fun go(still: Boolean = false) = scope.launch { walk.follow(state, MutableStateFlow(emptySet()), still, calls) }
    }

    private fun world(first: BuddyState = feels(), still: Boolean = false, before: World.() -> Unit = {}, test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this, first).apply(before)
        val going = w.go(still)
        val watch = launch { w.absence.watch() }
        test(w)
        going.cancel()
        watch.cancel()
    }

    private fun asks(key: String, nth: Long = 0) = DeskCall(key, key, "Shall I?", asks = true, answers = listOf(DeskAnswer("1", "Yes"), DeskAnswer("2", "No")), nth = nth)
    private fun news(key: String) = DeskCall(key, key, "Your answer is there.", asks = false)
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private fun TestScope.until(ms: Long, done: () -> Boolean): Long {
        val from = testScheduler.currentTime
        while (!done()) {
            check(testScheduler.currentTime - from < ms) { "not within $ms ms" }
            pass(10)
        }
        return testScheduler.currentTime - from
    }

    // ---- it calls

    @Test
    fun `it calls as all of it comes up for somebody who waits, once for all who ask at that moment`() = world { w ->
        pass(SECOND)
        w.calls.post(asks("website"))
        pass(300)
        w.calls.post(asks("photos"))
        assertEquals(listOf(), w.rang)
        until(3 * SECOND) { w.rang.isNotEmpty() }
        assertTrue(w.out!!.let { it.peeks || it.low > 0 }, "with the hop and not after it: ${w.out}")
        until(SECOND) { w.told == "website" }
        // Whoever is next has been called for.
        w.calls.over(listOf("website"))
        until(2 * SECOND) { w.told == "photos" }
        pass(20 * SECOND)
        assertEquals(1, w.rang.size)
        // And the next question is another one, also of the same session.
        w.calls.over(listOf("photos"))
        w.calls.post(asks("photos", nth = 1))
        until(2 * SECOND) { w.rang.size == 2 }
        w.calls.post(asks("recipes"))
        pass(SECOND)
        assertEquals(2, w.rang.size, "within a few seconds they are one")
        pass(DeskWalk.CALLS_MS)
        w.calls.post(asks("travel"))
        pass(SECOND)
        assertEquals(3, w.rang.size)
    }

    @Test
    fun `news is silent, and what was put off is called for again`() = world { w ->
        w.calls.post(news("rome"))
        until(3 * SECOND) { w.told == "rome" }
        until(MINUTE) { w.out == null }
        assertEquals(listOf(), w.rang)
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told == "website" }
        w.walk.later()
        until(3 * SECOND) { w.out == null }
        pass(DeskCalls.LATER_MS - 5 * SECOND)
        assertEquals(1, w.rang.size)
        until(20 * SECOND) { w.told == "website" }
        assertEquals(2, w.rang.size)
    }

    // ---- nobody answers

    @Test
    fun `after a minute only its eyes are there, and it comes up again as soon as somebody points at them`() {
        for (still in listOf(false, true)) world(still = still) { w ->
            w.calls.post(asks("website"))
            until(4 * SECOND) { w.told == "website" }
            pass(DeskWalk.MINDS_MS - 3 * SECOND)
            assertEquals("website", w.told)
            until(7 * SECOND) { w.eyes }
            assertEquals(place, w.out!!.at)
            assertEquals(true, w.walk.telling.value, "it is at that all the time: nobody else has to say it")
            pass(10 * MINUTE)
            assertTrue(w.eyes)
            // Past them on the way to something else.
            w.hand = place.copy(y = floor - 20)
            pass(120)
            w.hand = place.copy(x = 1900f, y = floor + 20)
            pass(2 * SECOND)
            assertTrue(w.eyes)
            w.hand = place.copy(y = floor - 24)
            until(2 * SECOND) { w.told == "website" }
            assertTrue(w.out!!.let { !it.peeks && it.low == 0f })
            assertEquals(1, w.rang.size, "they have come to it, and are not called")
            // Nobody answers this time either.
            w.hand = BuddySpot(600f, 400f)
            pass(DeskWalk.AGAIN_MS - 2 * SECOND)
            assertEquals("website", w.told)
            until(5 * SECOND) { w.eyes }
            w.calls.over(listOf("website"))
            until(2 * SECOND) { w.out == null }
        }
    }

    @Test
    fun `a pointer that was left where its eyes come up does not fetch it, but one that moves there does`() = world(before = { hand = BuddySpot(1920f - DeskWalk.RISE_AT, 1040f - 30) }) { w ->
        w.calls.post(asks("website"))
        until(5 * SECOND) { w.told == "website" }
        until(2 * MINUTE) { w.eyes }
        w.hand = w.out!!.at.copy(y = floor - 30)
        pass(100)
        val at = w.hand!!
        until(3 * SECOND) { w.told != null }
        w.hand = at
        until(MINUTE) { w.eyes }
        pass(MINUTE)
        assertTrue(w.eyes, "it lies there")
        w.hand = at.copy(x = at.x + 12)
        until(2 * SECOND) { w.told == "website" }
    }

    @Test
    fun `whoever has the pointer on what it tells is not left, and a press on its eyes only brings it up`() = world { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told == "website" }
        w.walk.reads = true
        pass(5 * MINUTE)
        assertEquals("website", w.told)
        w.walk.reads = false
        until(DeskWalk.MINDS_MS + 3 * SECOND) { w.eyes }
        // On a screen that is touched no pointer comes first.
        assertEquals(DeskPress.NONE, w.walk.press(place.copy(y = floor - 20)))
        until(2 * SECOND) { w.told == "website" }
        // Also while it is on its way down.
        w.hand = BuddySpot(600f, 400f)
        until(MINUTE) { w.told == null }
        pass(100)
        assertEquals(DeskPress.NONE, w.walk.press(place.copy(y = floor - 20)))
        until(3 * SECOND) { w.told == "website" }
    }

    @Test
    fun `somebody else who asks brings it up again, and the one that has waited for longest is still first`() = world { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told == "website" }
        until(2 * MINUTE) { w.eyes }
        w.calls.post(news("rome"))
        pass(MINUTE)
        assertTrue(w.eyes, "news is no reason")
        w.calls.post(asks("photos"))
        until(2 * SECOND) { w.told == "website" }
        assertEquals(2, w.rang.size)
        assertEquals(listOf("photos"), w.walk.tells.value!!.next.map { it.key })
        until(DeskWalk.MINDS_MS + 3 * SECOND) { w.eyes }
        // One of the two is answered somewhere else: the other one it has called for already.
        w.calls.over(listOf("website"))
        pass(MINUTE)
        assertTrue(w.eyes)
        // Then it is news, and that is told as ever.
        w.calls.over(listOf("photos"))
        until(2 * SECOND) { w.told == "rome" }
        until(MINUTE) { w.out == null }
        assertEquals(2, w.rang.size)
    }

    @Test
    fun `after a film only its eyes come where nobody minded it before, and on the other screen as well`() = world { w ->
        w.calls.post(asks("website"))
        until(6 * SECOND) { w.told == "website" }
        until(2 * MINUTE) { w.eyes }
        w.quiet = true
        until(2 * SECOND) { w.out == null }
        assertEquals(false, w.walk.telling.value)
        pass(20 * MINUTE)
        w.quiet = false
        until(30 * SECOND) { w.eyes }
        pass(MINUTE)
        assertTrue(w.eyes)
        w.on = second
        until(8 * SECOND) { w.out?.screen == second && w.eyes }
        assertEquals(1, w.rang.size)
        w.hand = BuddySpot(3840f - DeskWalk.RISE_AT, floor - 20)
        until(2 * SECOND) { w.told == "website" }
    }

    @Test
    fun `asleep, and where it has no picture of looking over the edge, it waits there too`() {
        for (it in listOf(feels(pose = "asleep"), feels(peeks = false), feels(pose = "asleep", peeks = false))) world(it) { w ->
            w.calls.post(asks("website"))
            until(6 * SECOND) { w.told == "website" }
            until(DeskWalk.MINDS_MS + 5 * SECOND) { w.eyes }
            pass(MINUTE)
            assertTrue(w.eyes)
            w.hand = place.copy(y = floor - 20)
            until(3 * SECOND) { w.told == "website" }
        }
    }

    @Test
    fun `sent home from there it takes that along for later`() = world { w ->
        w.calls.post(asks("website"))
        until(4 * SECOND) { w.told == "website" }
        until(2 * MINUTE) { w.eyes }
        w.walk.sendHome()
        until(2 * SECOND) { w.out == null }
        assertEquals(listOf(), w.calls.due())
        assertEquals(setOf("website"), w.calls.keys)
    }

    // ---- somebody has been away

    /** They go after some minutes at it, and this comes while they are gone. */
    private fun TestScope.away(w: World, long: Long, vararg what: DeskCall) {
        pass(3 * MINUTE)
        w.left = w.now
        pass(long / 2)
        what.forEach(w.calls::post)
        pass(long / 2)
        assertNull(w.out)
        assertTrue(w.absence.gone.value)
        w.left = null
    }

    @Test
    fun `whoever comes back after an hour is shown all of it on a paper, and is there again within seconds`() = world { w ->
        away(w, 60 * MINUTE, asks("website"), news("rome"), asks("photos"), asks("recipes"))
        assertTrue(until(20 * SECOND) { w.paper.isNotEmpty() } < 6 * SECOND)
        assertFalse(w.absence.gone.value)
        assertEquals(listOf("website", "photos", "recipes", "rome"), w.paper)
        assertTrue(w.calls.laidOut.value, "the question of each is read for that")
        assertEquals(1, w.rang.size)
        assertTrue(w.out!!.let { !it.peeks && it.low == 0f })
        // Somebody else, and one that was answered somewhere else meanwhile.
        w.calls.post(asks("travel"))
        w.calls.over(listOf("website"))
        pass(SECOND)
        assertEquals(listOf("photos", "recipes", "travel", "rome"), w.paper)
        w.walk.choose("recipes")
        until(2 * SECOND) { w.told == "recipes" }
        assertFalse(w.calls.laidOut.value)
        // The news on it have been read there, and then it goes on as ever.
        w.calls.over(listOf("recipes"))
        until(2 * SECOND) { w.told == "photos" }
        w.calls.over(listOf("photos"))
        until(2 * SECOND) { w.told == "travel" }
        w.calls.over(listOf("travel"))
        until(3 * SECOND) { w.out == null }
        assertEquals(setOf(), w.calls.keys)
    }

    @Test
    fun `also news can be told first, and whoever waits comes after that`() = world { w ->
        away(w, 30 * MINUTE, news("rome"), news("oslo"), asks("website"))
        until(10 * SECOND) { w.paper.size == 3 }
        w.walk.choose("oslo")
        until(2 * SECOND) { w.told == "oslo" }
        assertTrue(w.out!!.let { !it.peeks && it.low == 0f })
        until(MINUTE) { w.told == "website" }
        assertEquals(setOf("website"), w.calls.keys)
    }

    @Test
    fun `a paper that nobody minds goes down with it, and comes up with it`() = world { w ->
        away(w, 30 * MINUTE, asks("website"), asks("photos"), news("rome"))
        until(10 * SECOND) { w.paper.size == 3 }
        until(DeskWalk.MINDS_MS + 6 * SECOND) { w.eyes }
        w.hand = place.copy(y = floor - 20)
        until(2 * SECOND) { w.paper.size == 3 }
        w.walk.later()
        until(3 * SECOND) { w.out == null }
        assertEquals(setOf("website", "photos"), w.calls.keys, "the news on it have been read")
        // A quarter of an hour later they are told one after the other.
        w.hand = BuddySpot(600f, 400f)
        until(DeskCalls.LATER_MS + 20 * SECOND) { w.told == "website" }
        assertEquals(listOf(), w.paper)
    }

    @Test
    fun `where nobody asks anything the paper is there for a minute, and then all of it has been read`() = world { w ->
        away(w, 30 * MINUTE, *Array(5) { news("chat $it") })
        until(10 * SECOND) { w.paper.size == 5 }
        assertEquals(listOf(), w.rang)
        pass(DeskWalk.MINDS_MS)
        assertEquals(5, w.paper.size, "so long, and as long again as it takes to read all of that")
        until(10 * SECOND) { w.out == null }
        assertEquals(setOf(), w.calls.keys)
    }

    @Test
    fun `after a short while, or for one thing alone, there is no paper`() {
        world { w ->
            away(w, 8 * MINUTE, asks("website"), asks("photos"))
            until(20 * SECOND) { w.told == "website" }
        }
        world { w ->
            away(w, 60 * MINUTE, asks("website"))
            until(20 * SECOND) { w.told == "website" }
            w.calls.post(asks("photos"))
            pass(5 * SECOND)
            assertEquals("website", w.told)
        }
        // Somebody is at a film: that is no absence, however long it is.
        world(before = { quiet = true }) { w ->
            w.calls.post(asks("website"))
            w.calls.post(asks("photos"))
            pass(90 * MINUTE)
            w.quiet = false
            until(30 * SECOND) { w.told == "website" }
        }
    }

    @Test
    fun `whoever unlocks it has been away as well, and typing the password is not being back`() = world { w ->
        pass(MINUTE)
        w.locked = true
        w.left = w.now
        w.calls.post(asks("website"))
        w.calls.post(asks("photos"))
        pass(40 * MINUTE)
        w.left = null
        pass(20 * SECOND)
        assertNull(w.out)
        assertTrue(w.absence.gone.value)
        w.locked = false
        assertTrue(until(20 * SECOND) { w.paper.size == 2 } < 7 * SECOND)
    }

    @Test
    fun `a computer that has slept is told of only once it is awake, and hours later that is no absence any more`() = world { w ->
        pass(5 * MINUTE)
        w.slept += 60 * MINUTE
        pass(40 * SECOND)
        w.calls.post(asks("website"))
        w.calls.post(asks("photos"))
        until(10 * SECOND) { w.paper.size == 2 }
        w.walk.later()
        w.calls.over(w.calls.keys)
        w.slept += 60 * MINUTE
        pass(30 * MINUTE)
        w.calls.post(asks("recipes"))
        w.calls.post(asks("travel"))
        until(10 * SECOND) { w.told == "recipes" }
    }

    @Test
    fun `where a film begins over the paper it is held up again after that`() = world { w ->
        away(w, 30 * MINUTE, asks("website"), asks("photos"))
        until(10 * SECOND) { w.paper.size == 2 }
        w.quiet = true
        until(2 * SECOND) { w.out == null }
        assertFalse(w.calls.laidOut.value)
        w.quiet = false
        until(30 * SECOND) { w.paper.size == 2 }
        assertEquals(1, w.rang.size)
        // It goes down with that, and by the time somebody points at it only one of them is left.
        until(DeskWalk.MINDS_MS + 4 * SECOND) { w.eyes }
        w.calls.over(listOf("photos"))
        pass(SECOND)
        assertTrue(w.eyes)
        w.hand = place.copy(y = floor - 20)
        until(2 * SECOND) { w.told == "website" }
    }

    @Test
    fun `the paper is for whoever was away, and not for somebody who has been there for hours`() {
        // One of two is answered, and hours later somebody else asks.
        world { w ->
            away(w, 30 * MINUTE, asks("website"), asks("photos"))
            until(20 * SECOND) { w.paper.size == 2 }
            until(3 * MINUTE) { w.eyes }
            w.calls.over(listOf("photos"))
            pass(3 * 60 * MINUTE)
            w.calls.post(asks("recipes"))
            until(5 * SECOND) { w.told == "website" }
        }
        // It could not be there for hours, and nothing of what was on it is left.
        runTest {
            val w = World(this, feels())
            val watch = launch { w.absence.watch() }
            val first = w.go()
            away(w, 30 * MINUTE, asks("website"), asks("photos"))
            until(20 * SECOND) { w.paper.size == 2 }
            first.cancel()
            pass(SECOND)
            w.calls.over(listOf("website", "photos"))
            pass(4 * 60 * MINUTE)
            w.calls.post(asks("recipes"))
            w.calls.post(asks("travel"))
            val then = w.go()
            until(5 * SECOND) { w.told == "recipes" }
            then.cancel()
            watch.cancel()
        }
    }

    @Test
    fun `an absence begins with the end of a film and not with the film`() {
        for ((after, long) in listOf(40 * SECOND to false, 12 * MINUTE to true)) world { w ->
            w.calls.post(asks("website"))
            w.calls.post(asks("photos"))
            until(6 * SECOND) { w.told == "website" }
            w.quiet = true
            w.left = w.now
            pass(100 * MINUTE)
            w.quiet = false
            pass(after)
            assertNull(w.out)
            w.left = null
            until(20 * SECOND) { w.walk.tells.value != null }
            assertEquals((if (long) 2 else 0) to (if (long) 2 else 1), w.paper.size to w.rang.size, "$after ms after the film")
        }
    }

    // ---- a short while is none

    @Test
    fun `whoever has only not touched anything for some minutes is not called again, and finds its eyes where they were`() = world { w ->
        w.calls.post(asks("website"))
        until(6 * SECOND) { w.told == "website" }
        until(2 * MINUTE) { w.eyes }
        repeat(6) {
            w.left = w.now
            pass(6 * MINUTE)
            assertNull(w.out)
            w.left = null
            until(8 * SECOND) { w.eyes }
        }
        // Nor after it has been locked for a moment.
        repeat(3) {
            pass(10 * MINUTE)
            w.locked = true
            w.left = w.now
            pass(30 * SECOND)
            w.locked = false
            w.left = null
            pass(10 * SECOND)
            assertTrue(w.eyes)
        }
        assertEquals(1, w.rang.size, "${w.rang}")
        // But after a long time.
        w.left = w.now
        pass(20 * MINUTE)
        w.left = null
        until(8 * SECOND) { w.told == "website" }
        assertEquals(2, w.rang.size)
    }

    @Test
    fun `whoever has gone for some minutes has not heard what it called for meanwhile`() {
        world { w ->
            pass(3 * MINUTE)
            w.left = w.now
            pass(20 * SECOND)
            w.calls.post(asks("website"))
            pass(30 * SECOND)
            w.calls.post(asks("photos"))
            pass(8 * MINUTE)
            assertEquals(2, w.rang.size)
            w.left = null
            until(20 * SECOND) { w.told == "website" }
            pass(MINUTE)
            assertEquals(3, w.rang.size, "once for both of them")
        }
        // Something has bumped into the table, and only then they come.
        for ((after, calls) in listOf(3 * MINUTE to 0, 5 * MINUTE + 30 * SECOND to 1, 9 * MINUTE to 1)) world { w ->
            away(w, 60 * MINUTE, asks("website"), asks("photos"), news("rome"))
            w.left = w.now
            pass(after)
            assertNull(w.walk.tells.value)
            val before = w.rang.size
            w.left = null
            pass(20 * SECOND)
            assertEquals((calls == 0) to calls, w.eyes to w.rang.size - before, "$after ms")
            if (calls > 0) assertEquals(3, w.paper.size)
        }
    }

    @Test
    fun `an absence is over once somebody has been there, whether it looked then or not`() {
        // Away at noon, and nothing waits any more when they are back.
        world { w ->
            pass(3 * MINUTE)
            w.left = w.now
            pass(30 * MINUTE)
            w.calls.post(asks("website"))
            pass(MINUTE)
            w.calls.over(listOf("website"))
            pass(10 * MINUTE)
            w.left = null
            pass(3 * 60 * MINUTE)
            locksIt(w)
        }
        // And after a night in which the computer slept.
        for (after in listOf(5, 90)) world { w ->
            pass(5 * MINUTE)
            w.slept += 8 * 60 * MINUTE
            pass(after * MINUTE)
            locksIt(w)
        }
    }

    /** For a minute, and two ask meanwhile. */
    private fun TestScope.locksIt(w: World) {
        w.locked = true
        w.left = w.now
        w.calls.post(asks("photos"))
        w.calls.post(asks("recipes"))
        pass(MINUTE)
        w.locked = false
        w.left = null
        until(20 * SECOND) { w.told == "photos" }
    }

    @Test
    fun `it had slept for the last minutes of a long absence`() {
        // By a clock that goes on while it sleeps, and by one that does not.
        for (goes in listOf(true, false)) {
            var now = 0L
            var wall = 0L
            val absence = DeskAbsence({ now }, { wall })
            for (ago in 5L..30L) { now = ago * MINUTE; wall = now; assertFalse(absence.saw(ago * MINUTE)) }
            wall += 5 * MINUTE
            if (goes) now += 5 * MINUTE
            now += SECOND
            wall += SECOND
            assertTrue(absence.saw(null), "the clock goes on: $goes")
            assertFalse(absence.saw(null), "that is said once")
            assertTrue(absence.back)
        }
    }

    @Test
    fun `it sleeps for some minutes, and an absence that was over before that is none again`() = world { w ->
        pass(3 * MINUTE)
        w.left = w.now
        pass(28 * MINUTE)
        w.calls.post(asks("website"))
        pass(MINUTE)
        w.calls.over(listOf("website"))
        // They are back, nothing waits, and nobody has looked. Its clock stands still while it sleeps.
        w.left = null
        pass(4 * MINUTE + 30 * SECOND)
        w.slept += 6 * MINUTE
        pass(35 * SECOND)
        w.calls.post(asks("photos"))
        w.calls.post(asks("recipes"))
        until(5 * SECOND) { w.told == "photos" }
    }

    @Test
    fun `news that has been shown twice is over, however rarely somebody touches anything`() {
        for (every in listOf(5, 8, 12, 20, 60)) world { w ->
            pass(3 * MINUTE)
            w.left = w.now
            pass(6 * MINUTE)
            w.calls.post(news("rome"))
            pass(MINUTE)
            var came = 0
            val counts = launch { w.walk.tells.map { it != null }.distinctUntilChanged().collect { if (it) came++ } }
            repeat(20 * 60 / every) { w.left = w.now; pass(every * SECOND) }
            counts.cancel()
            assertTrue(came in 1..2 && w.calls.keys.isEmpty(), "every $every s: $came times, ${w.calls.keys}")
        }
    }

    @Test
    fun `something bumps into the table, and what has only happened is still there for whoever comes`() {
        for (many in listOf(1, 3)) for (after in listOf(0, 1, 4, 25)) world { w ->
            pass(3 * MINUTE)
            w.left = w.now
            pass(30 * MINUTE)
            for (n in 1..many) w.calls.post(news("chat $n"))
            pass(MINUTE)
            w.left = w.now
            until(20 * SECOND) { w.walk.tells.value != null }
            until(3 * MINUTE) { w.out == null }
            assertEquals(many, w.calls.keys.size)
            pass(20 * SECOND)
            assertTrue(w.absence.gone.value && w.out == null, "until somebody touches something nobody is there")
            pass(after * MINUTE)
            w.left = null
            until(20 * SECOND) { w.walk.tells.value != null }
            assertEquals(if (many == 1) 0 else many, w.paper.size, "$after minutes")
            until(3 * MINUTE) { w.out == null }
            assertEquals(setOf(), w.calls.keys)
        }
    }

    @Test
    fun `where nobody can say any more how it looks there nothing is kept back for long`() = world { w ->
        pass(3 * MINUTE)
        w.left = w.now
        pass(10 * MINUTE)
        w.calls.post(news("rome"))
        pass(MINUTE)
        w.blind = true
        pass(MINUTE)
        assertTrue(w.absence.gone.value, "that may be for a moment")
        pass(3 * MINUTE)
        assertFalse(w.absence.gone.value)
    }

    // ---- what is on the paper

    @Test
    fun `what the paper has no room for is told after it`() {
        fun World.shows() { walk.drawn = paper.take(6).toSet() }
        world { w ->
            away(w, 60 * MINUTE, asks("website"), *Array(10) { news("chat $it") })
            until(20 * SECOND) { w.paper.size == 11 }
            w.shows()
            w.walk.choose("website")
            assertEquals(setOf("website") + (5..9).map { "chat $it" }, w.calls.keys)
            until(3 * SECOND) { w.told == "website" }
            w.calls.over(listOf("website"))
            until(3 * SECOND) { w.told == DeskCalls.NEWS }
            assertEquals("5 things have happened", w.walk.tells.value!!.call.title)
            until(MINUTE) { w.out == null }
            assertEquals(setOf(), w.calls.keys)
        }
        // Also where nobody chooses anything, and where somebody has read it and says so.
        for (reads in listOf(false, true)) world { w ->
            away(w, 60 * MINUTE, *Array(12) { news("chat $it") })
            until(20 * SECOND) { w.paper.size == 12 }
            w.shows()
            if (reads) w.walk.putsAway()
            until(3 * MINUTE) { w.told == DeskCalls.NEWS }
            assertEquals((6..11).map { "chat $it" }.toSet(), w.calls.keys)
        }
    }

    @Test
    fun `whoever hears of one thing a moment after the other holds up all of them`() {
        for (takes in listOf(50L, 150L, 300L, 600L)) for (gap in listOf(0L, 100L, 400L, 800L, 3_000L)) world { w ->
            w.takes = takes
            pass(5 * MINUTE)
            w.slept += 60 * MINUTE
            pass(40 * SECOND)
            w.calls.post(news("rome"))
            pass(gap)
            w.calls.post(asks("website"))
            w.calls.post(asks("photos"))
            until(10 * SECOND) { w.paper.size == 3 }
            assertEquals(1, w.rang.size)
        }
    }

    @Test
    fun `a paper is not kept for the next time once nothing of it is left`() = world { w ->
        away(w, 30 * MINUTE, asks("website"), asks("photos"))
        until(20 * SECOND) { w.paper.size == 2 }
        w.quiet = true
        until(2 * SECOND) { w.out == null }
        w.calls.over(listOf("website", "photos"))
        pass(20 * MINUTE)
        w.quiet = false
        pass(3 * 60 * MINUTE)
        w.calls.post(asks("recipes"))
        w.calls.post(asks("travel"))
        until(10 * SECOND) { w.told == "recipes" }
    }

    @Test
    fun `a question that has come in the place of news is not over with that`() {
        for (how in listOf("read", "later", "another one")) for (ms in listOf(0L, 100L, 200L)) world { w ->
            away(w, 30 * MINUTE, news("website"), news("rome"))
            until(20 * SECOND) { w.paper.size == 2 }
            pass(5 * SECOND)
            w.calls.post(asks("website", nth = 7))
            pass(ms)
            when (how) { "read" -> w.walk.putsAway(); "later" -> w.walk.later(); else -> w.walk.choose("rome") }
            assertTrue("website" in w.calls.keys, "$how, $ms ms after it was asked")
        }
        // It comes just as somebody asks whether anything has been touched since that was shown.
        world { w ->
            away(w, 30 * MINUTE, news("website"))
            until(20 * SECOND) { w.told == "website" }
            var asks = true
            w.asked = { if (asks && w.told == "website") { asks = false; w.calls.post(asks("website", nth = 7)); delay(5) } }
            until(20 * SECOND) { !asks }
            until(5 * SECOND) { w.told == "website" }
            assertEquals(setOf("website") to 1, w.calls.keys to w.rang.size)
        }
    }

    // ---- a press on its eyes, and the same question in other words

    @Test
    fun `a press on its eyes only fetches it, and so does another one right after that`() {
        for (sign in listOf(null, 1)) for (first in 0L..1_500L step 100) for (gap in listOf(100L, 200L, 300L, 600L)) world(feels(sign = sign)) { w ->
            w.calls.post(asks("website"))
            until(6 * SECOND) { w.told == "website" }
            until(2 * MINUTE) { w.eyes }
            pass(MINUTE)
            w.hand = place.copy(y = floor - 24)
            pass(first)
            // Once it has been up for a moment a press on it opens what it tells.
            val up = w.told != null
            val one = w.walk.press(w.hand!!)
            assertTrue(one == DeskPress.NONE || up && one == DeskPress.CALL, "$first ms after the pointer: $one")
            pass(gap)
            if (!up) assertEquals(DeskPress.NONE, w.walk.press(w.hand!!), "$first and $gap ms")
            until(3 * SECOND) { w.told == "website" }
        }
    }

    @Test
    fun `a press in the moment after one question follows another opens nothing`() {
        for (ms in 0L..900L step 100) world { w ->
            w.calls.post(asks("website"))
            pass(500)
            w.calls.post(asks("photos"))
            until(6 * SECOND) { w.told == "website" }
            w.hand = place.copy(y = floor - 24)
            pass(5 * SECOND)
            assertEquals(DeskPress.CALL, w.walk.press(w.hand!!))
            w.calls.over(listOf("website"))
            until(3 * SECOND) { w.told == "photos" }
            pass(ms)
            assertEquals(if (ms < DeskWalk.MEANT_MS) DeskPress.NONE else DeskPress.CALL, w.walk.press(w.hand!!), "$ms ms")
        }
    }

    @Test
    fun `the next question of the same session is called for, and the same one with another number in it is not`() {
        // No digest has had it as something else than waiting in between.
        world { w ->
            w.calls.post(asks("website", nth = 1))
            until(6 * SECOND) { w.told == "website" }
            until(2 * MINUTE) { w.eyes }
            pass(5 * SECOND)
            w.calls.post(asks("website", nth = 2).copy(words = "May I delete the whole folder?"))
            until(3 * SECOND) { w.told == "website" }
            assertEquals(2, w.rang.size)
        }
        // A clock in it goes on for an hour.
        world { w ->
            fun after(n: Long) = asks("website", nth = n).copy(words = "Shall I? You have ${900 - n} s", about = "npm test, for ${n * 10} s")
            w.calls.post(after(0))
            until(6 * SECOND) { w.told == "website" }
            for (n in 1L..360L) { pass(10 * SECOND); w.calls.post(after(n)) }
            assertEquals(true to 1, w.eyes to w.rang.size)
        }
    }

    @Test
    fun `one session calls once a minute at most, but for a question that comes after the last one was over`() {
        fun other(n: Int) = asks("website", nth = n.toLong()).copy(words = "Shall I go on with ${"it ".repeat(n)}?")
        world { w ->
            w.calls.post(other(1))
            until(6 * SECOND) { w.told == "website" }
            for (n in 2..31) { pass(10 * SECOND); w.calls.post(other(n)) }
            assertTrue(w.rang.size in 5..6 && w.rang.zipWithNext().all { (a, b) -> b - a >= MINUTE }, "${w.rang}")
            pass(10 * SECOND)
            val before = w.rang.size
            w.calls.over(listOf("website"))
            pass(60)
            w.calls.post(other(40))
            until(3 * SECOND) { w.rang.size == before + 1 }
        }
        // What came sooner than that is called for later, if it still stands.
        for (stands in listOf(true, false)) world { w ->
            w.calls.post(other(1))
            until(6 * SECOND) { w.told == "website" }
            pass(20 * SECOND)
            w.calls.post(other(2))
            pass(20 * SECOND)
            assertEquals(1, w.rang.size)
            if (!stands) w.calls.over(listOf("website"))
            pass(25 * SECOND)
            assertEquals(if (stands) 2 else 1, w.rang.size)
        }
    }

    @Test
    fun `a question that reads another way each time is called for once, and it sinks for that as for any other`() = world { w ->
        w.calls.post(asks("website"))
        until(6 * SECOND) { w.told == "website" }
        for (n in 1L..60L) { pass(10 * SECOND); w.calls.post(asks("website", nth = n)) }
        assertTrue(w.eyes)
        assertEquals(1, w.rang.size)
        w.calls.over(listOf("website"))
        pass(60)
        w.calls.post(asks("website", nth = 80))
        until(6 * SECOND) { w.told == "website" }
        assertEquals(2, w.rang.size, "that is the next one")
    }
}
