package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddyLedge
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskOut
import com.silencelen.huginn.ui.DeskPress
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.DeskWindow
import com.silencelen.huginn.ui.Desktop
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SECOND = 1_000L
private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/** The buddy out on the desktop, walked through in virtual time over a desktop of numbers. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskWalkTest {
    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1920f, 1080f))
    private val second = DeskScreen("two", DeskBox(1920f, 0f, 3200f, 1024f))
    private val editor = DeskWindow(7, DeskBox(300f, 200f, 1300f, 800f))
    private val mail = DeskWindow(8, DeskBox(900f, 400f, 1700f, 900f))

    /** The upper edge of the taskbar. */
    private val floor = 1040f

    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private fun feels(sign: Int? = null, stroll: Boolean = false, lonely: Boolean = false, pose: String = "idle", generation: Int = 1) = BuddyState(
        available = true, sheet = sheet,
        view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", generation, "grown", mood = BuddyMood(pose = pose, sign = sign, stroll = stroll, wander = lonely))),
    )

    private inner class Numbers(private val scope: TestScope) : Desktop {
        var on = screen
        var screens = setOf(screen)
        var work = DeskBox(0f, 0f, 1920f, floor)
        var windows = listOf(editor)
        var front: Long? = editor.id
        var door: BuddySpot? = null
        var clockLeft = false
        var quiet = false
        var says = true
        var hand: BuddySpot? = null
        var usedAt: Long? = null
        var looks = 0

        override suspend fun look(seat: Long?): DeskSight? {
            looks++
            if (!says) return null
            return DeskSight(
                screen = on, work = work, screens = screens, front = windows.firstOrNull { it.id == front }, seat = windows.firstOrNull { it.id == seat },
                door = door, clockLeft = clockLeft, quiet = quiet,
            )
        }

        override fun pointer(screen: DeskScreen): BuddySpot? = hand.takeIf { screen == on }
        override suspend fun idle(): Long? = usedAt?.let { scope.testScheduler.currentTime - it }

        /** Its person moves the pointer there. */
        fun point(x: Float, y: Float) { hand = BuddySpot(x, y); usedAt = scope.testScheduler.currentTime }
        fun put(w: DeskWindow, box: DeskBox) { windows = windows.map { if (it.id == w.id) it.copy(box = box) else it } }
    }

    private inner class World(private val scope: TestScope, first: BuddyState, chance: Float) {
        val state = MutableStateFlow(first)
        val waits = MutableStateFlow<Set<String>>(emptySet())
        val desk = Numbers(scope)
        val clock = BuddyClock()
        var reads = 0
        val walk = DeskWalk(now = { scope.testScheduler.currentTime }, desktop = desk, clock = clock, chance = { chance }, refresh = { reads++ })
        val out get() = walk.out.value
        val x get() = out!!.at.x
        val y get() = out!!.at.y
        val stands get() = out?.let { it.clip == BuddyClips.NOW && it.low == 0f } == true

        fun go(still: Boolean = false): Job = scope.launch { walk.follow(state, waits, still) }

        /** Its person moves the pointer to it, and presses. */
        fun press(): DeskPress { desk.point(x, y - 20); return walk.press(desk.hand!!) }
    }

    /** Another program has the keyboard, and it may go for a walk as soon as it likes. */
    private fun world(first: BuddyState, chance: Float = 0f, still: Boolean = false, before: World.() -> Unit = {}, test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this, first, chance).apply { clock.nextAt = 0; before() }
        val going = w.go(still)
        test(w)
        going.cancel()
    }

    /** Something waits, and it is at its place with its sign. */
    private fun signed(names: Set<String> = setOf("a"), before: World.() -> Unit = {}, test: suspend TestScope.(World) -> Unit) =
        world(feels(sign = 1, pose = "waiting"), before = { waits.value = names; before() }) { w ->
            // Not where it has come up, which is as far from either end.
            until(2 * MINUTE) { w.stands && abs(w.x - 88) > 2 && abs(w.x - 1832) > 2 }
            pass(SECOND)
            assertTrue(w.stands)
            test(w)
        }

    /** It is on the window its person works in, and has come to rest there. */
    private fun seated(before: World.() -> Unit = {}, test: suspend TestScope.(World) -> Unit) = world(feels(stroll = true), chance = 0.5f, before = before) { w ->
        until(MINUTE) { w.out?.let { it.at.y == 200f && it.clip == BuddyClips.WALK } == true }
        until(MINUTE) { w.stands && w.y == 200f }
        test(w)
    }

    /** On the lower edge with nothing to sit on, standing. */
    private fun strolling(test: suspend TestScope.(World) -> Unit) = world(feels(stroll = true), chance = 0.5f, before = { desk.windows = emptyList(); desk.point(960f, 300f) }) { w ->
        until(MINUTE) { w.out?.clip == BuddyClips.WALK }
        until(MINUTE) { w.stands }
        test(w)
    }

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    /** Lets it go for up to [ms], and says after how long [done] was true. */
    private fun TestScope.until(ms: Long, done: () -> Boolean): Long {
        val from = testScheduler.currentTime
        while (!done()) {
            check(testScheduler.currentTime - from < ms) { "not within $ms ms" }
            pass(10)
        }
        return testScheduler.currentTime - from
    }

    private fun DeskOut.head() = at.y - 62f

    // ---- when it goes out

    @Test
    fun `another program has had the keyboard for twenty seconds before it goes, and it is at home at once when that is over`() = runTest {
        val w = World(this, feels(stroll = true), 0f).apply { clock.nextAt = 0 }
        var going = w.go()
        pass(19_900)
        assertNull(w.out)
        assertEquals(0, w.desk.looks, "nothing is asked before")
        pass(200)
        assertNotNull(w.out)
        going.cancel()
        runCurrent()
        assertNull(w.out)
        // A look into huginn's window begins that anew.
        w.clock.nextAt = 0
        going = w.go()
        pass(15 * SECOND)
        going.cancel()
        going = w.go()
        pass(15 * SECOND)
        assertNull(w.out)
        until(6 * SECOND) { w.out != null }
        going.cancel()
    }

    @Test
    fun `what has waited for a minute fetches it, by a fresh word of the server`() = world(feels(sign = 1, pose = "waiting"), before = { clock.nextAt = 5 * HOUR; waits.value = setOf("a") }) { w ->
        pass(59_900)
        assertNull(w.out)
        assertEquals(0 to 0, w.reads to w.desk.looks)
        until(300) { w.out != null }
        assertEquals(1, w.reads)
    }

    @Test
    fun `what began to wait later has its own minute, and what is over before that fetches nobody`() = world(feels(sign = 1, pose = "waiting"), before = { clock.nextAt = 5 * HOUR }) { w ->
        pass(3 * MINUTE)
        w.waits.value = setOf("a")
        pass(50 * SECOND)
        w.waits.value = emptySet()
        pass(10 * MINUTE)
        assertNull(w.out)
        w.waits.value = setOf("b")
        val after = until(2 * MINUTE) { w.out != null }
        assertTrue(after in 60 * SECOND..61 * SECOND, "$after ms")
    }

    @Test
    fun `without its sign it does not come for what waits, and looks again more and more rarely`() = world(feels(), before = { clock.nextAt = 99 * HOUR; waits.value = setOf("a") }) { w ->
        pass(SECOND)
        for ((minutes, reads) in listOf(1 to 1, 1 to 2, 2 to 3, 4 to 4, 8 to 5, 10 to 6, 10 to 7)) {
            pass(minutes * MINUTE)
            assertEquals(reads, w.reads)
        }
        pass(8 * HOUR)
        assertNull(w.out)
        assertTrue(w.reads in 50..57, "${w.reads} reads in a night")
        w.state.value = feels(sign = 1, pose = "waiting")
        until(10 * MINUTE + SECOND) { w.out != null }
    }

    @Test
    fun `a computer that stands still for a moment as it comes up does not cut that short`() = runTest {
        // Its window is made then, which can take longer than coming up does.
        var stood = 0L
        val lows = mutableListOf<Float>()
        val walk = DeskWalk(now = { testScheduler.currentTime + stood }, desktop = Numbers(this), clock = BuddyClock().apply { nextAt = 0 }, chance = { 0f })
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            walk.out.collect { o -> if (o != null) { if (lows.isEmpty()) stood = SECOND; lows += o.low } }
        }
        val going = launch { walk.follow(MutableStateFlow(feels(stroll = true)), MutableStateFlow(emptySet())) }
        pass(25 * SECOND)
        assertEquals(DeskWalk.TALL, lows.first())
        assertTrue(lows.count { it > 0 && it < DeskWalk.TALL } >= 20, "$lows")
        going.cancel()
    }

    @Test
    fun `it looks as often as at first again when it has been out, and when its person was in huginn's window`() = runTest {
        val w = World(this, feels(), 0f).apply { clock.nextAt = 99 * HOUR; waits.value = setOf("a") }
        var going = w.go()
        pass(HOUR)
        going.cancel()
        val reads = w.reads
        going = w.go()
        pass(2 * MINUTE + SECOND)
        assertEquals(reads + 2, w.reads)
        w.state.value = feels(sign = 1, pose = "waiting")
        until(3 * MINUTE) { w.out != null }
        pass(10 * SECOND)
        w.state.value = feels()
        until(MINUTE) { w.out == null }
        val after = w.reads
        // It has shown its sign for that, and leaves it alone for ten minutes first.
        pass(SECOND)
        for ((minutes, more) in listOf(9 to 0, 1 to 1, 1 to 2, 2 to 3, 4 to 4, 8 to 5)) {
            pass(minutes * MINUTE)
            assertEquals(after + more, w.reads, "$more")
        }
        going.cancel()
    }

    @Test
    fun `at home it asks nobody anything`() = world(feels(stroll = true), chance = 0.5f, before = { clock.nextAt = null }) { w ->
        pass(59 * MINUTE)
        assertEquals(0 to 0, w.reads to w.desk.looks)
        until(2 * MINUTE) { w.out != null }
    }

    @Test
    fun `its walks in the window and on the desktop go by one clock`() = runTest {
        val w = World(this, feels(stroll = true), 0.5f)
        val inside = BuddyWalk(now = { testScheduler.currentTime }, chance = { 0.5f }, clock = w.clock)
        inside.home.value = BuddySpot(113f, 752f)
        inside.ledge.value = BuddyLedge(381f, 1181f, 688f)
        var going = launch { inside.follow(w.state) }
        val first = until(2 * HOUR) { inside.out.value != null }
        assertTrue(first in 59 * MINUTE..61 * MINUTE, "$first ms")
        until(5 * MINUTE) { inside.out.value == null }
        going.cancel()
        going = w.go()
        val then = until(2 * HOUR) { w.out != null }
        assertTrue(then in 59 * MINUTE..61 * MINUTE, "$then ms after its walk in the window")
        until(6 * MINUTE) { w.out == null }
        going.cancel()
        going = launch { inside.follow(w.state) }
        val again = until(2 * HOUR) { inside.out.value != null }
        assertTrue(again in 59 * MINUTE..61 * MINUTE, "$again ms after its walk on the desktop")
        going.cancel()
    }

    @Test
    fun `lonely, it goes for a stroll too`() = world(feels(lonely = true)) { w -> until(21 * SECOND) { w.out != null } }

    @Test
    fun `it stays five minutes at most, comes again for the same after ten, and then more and more rarely`() = signed { w ->
        val stayed = until(6 * MINUTE) { w.out == null }
        assertTrue(stayed in 4 * MINUTE..5 * MINUTE + 30 * SECOND, "$stayed ms")
        for (minutes in listOf(10, 20, 40, 80, 80)) {
            val rested = until(2 * HOUR) { w.out != null }
            assertTrue(rested in minutes * MINUTE..(minutes + 1) * MINUTE, "$rested ms and not $minutes minutes")
            until(6 * MINUTE) { w.out == null }
        }
    }

    @Test
    fun `something else that begins to wait fetches it before that`() = signed { w ->
        until(6 * MINUTE) { w.out == null }
        pass(MINUTE)
        w.waits.value = setOf("a", "b")
        val after = until(2 * MINUTE) { w.out != null }
        assertTrue(after in 60 * SECOND..61 * SECOND, "$after ms")
        until(6 * MINUTE) { w.out == null }
        val rested = until(HOUR) { w.out != null }
        assertTrue(rested in 10 * MINUTE..11 * MINUTE, "for both it begins with ten minutes again: $rested ms")
    }

    @Test
    fun `it goes home as soon as nothing waits any more`() = signed { w ->
        w.state.value = feels()
        w.waits.value = emptySet()
        until(30 * SECOND) { w.out == null }
    }

    @Test
    fun `what stands against a walk keeps it in, and what comes up on the way sends it home`() {
        val against = listOf<Pair<String, (BuddyState) -> BuddyState>>(
            "quiet" to { it.copy(view = it.view!!.copy(hush = BuddyHush(until = 5))) },
            "server away" to { it.copy(away = true) },
            "asleep" to { s -> s.copy(view = s.view!!.copy(buddy = s.view!!.buddy!!.copy(mood = BuddyMood(pose = "asleep")))) },
            "on a journey" to { s -> s.copy(view = s.view!!.copy(buddy = s.view!!.buddy!!.copy(mood = BuddyMood(pose = "away", stroll = true)))) },
            "no legs" to { it.copy(sheet = sheet.copy(clips = sheet.clips - BuddyClips.WALK)) },
        )
        for ((what, change) in against) for (first in listOf(feels(stroll = true), feels(sign = 1, pose = "waiting"))) {
            world(change(first), before = { waits.value = setOf("a") }) { w -> pass(3 * HOUR); assertNull(w.out, what) }
            world(first, before = { waits.value = setOf("a") }) { w ->
                until(2 * MINUTE) { w.stands }
                w.state.value = change(first)
                until(30 * SECOND) { w.out == null }
                pass(20 * MINUTE)
                assertNull(w.out, what)
            }
        }
    }

    @Test
    fun `for another buddy, or an egg that opens, it is not out for a moment longer`() {
        for (next in listOf(feels(sign = 1, generation = 2), BuddyState(), feels(sign = 1).copy(act = BuddyAct(1, BuddyClips.HATCHING, sheet)))) signed { w ->
            w.state.value = next
            pass(1)
            assertNull(w.out)
        }
    }

    @Test
    fun `a server that says nothing of signs and walks, or has no buddy, has it stay in`() {
        for (old in listOf(feels(), BuddyState(available = false), BuddyState())) world(old, before = { waits.value = setOf("a") }) { w ->
            repeat(12) { pass(HOUR); assertNull(w.out) }
        }
    }

    // ---- what the desktop has to say to that

    @Test
    fun `it does not come before a film, and is gone at once when one begins`() {
        signed { w ->
            w.desk.quiet = true
            pass(600)
            assertNull(w.out)
        }
        seated { w ->
            w.desk.quiet = true
            pass(260)
            assertNull(w.out)
        }
        world(feels(sign = 1, stroll = true, pose = "waiting"), before = { waits.value = setOf("a"); desk.quiet = true }) { w ->
            pass(2 * HOUR)
            assertNull(w.out)
            assertTrue(w.desk.looks in 20..32, "it looks more and more rarely: ${w.desk.looks}")
            assertEquals(0, w.reads, "and bothers no server for that")
            w.desk.quiet = false
            until(10 * MINUTE + SECOND) { w.out != null }
        }
    }

    @Test
    fun `where nobody can say how the desktop looks it stays in, or is at home`() {
        world(feels(stroll = true), before = { desk.says = false }) { w -> pass(2 * HOUR); assertNull(w.out) }
        signed { w -> w.desk.says = false; pass(600); assertNull(w.out) }
    }

    @Test
    fun `a stroll that cannot be now is put off, and not asked about every minute`() = world(feels(stroll = true), before = { desk.quiet = true }) { w ->
        pass(2 * HOUR)
        assertTrue(w.desk.looks in 10..14, "${w.desk.looks} looks in two hours")
    }

    @Test
    fun `its screen is gone, and it is at home`() = signed { w ->
        w.desk.screens = setOf(second)
        w.desk.on = second
        w.desk.work = second.box
        pass(600)
        assertNull(w.out)
    }

    @Test
    fun `the taskbar moves, and it stands right`() = signed { w ->
        w.desk.work = DeskBox(0f, 40f, 1920f, 1080f)
        pass(600)
        assertEquals(1080f, w.y)
        // One at the side, where it stood.
        w.desk.work = DeskBox(0f, 0f, 1500f, 1080f)
        pass(600)
        assertTrue(w.x <= 1500 - 40, "${w.x}")
    }

    // ---- how it comes and goes

    @Test
    fun `out of huginn's window it leaps from its place there, and back into it`() = world(feels(stroll = true), before = { desk.door = BuddySpot(200f, 900f); desk.windows = emptyList() }) { w ->
        until(21 * SECOND) { w.out != null }
        assertEquals(0f, w.out!!.low)
        assertTrue(abs(w.x - 200) < 20 && abs(w.y - 900) < 20, "${w.out}")
        var highest = 2000f
        until(1_500) { highest = minOf(highest, w.y); w.y == floor }
        assertTrue(highest in 800f..890f, "over the edge of the window first: $highest")
        val last = mutableListOf<BuddySpot>()
        until(3 * MINUTE) { w.out?.let { last += it.at }; w.out == null }
        assertTrue(last.last().let { abs(it.x - 200) < 20 && abs(it.y - 900) < 20 }, "${last.last()}")
    }

    @Test
    fun `else it comes up from behind the lower edge, at the side of the clock, and goes down there again`() {
        for (left in listOf(false, true)) world(feels(stroll = true), before = { desk.clockLeft = left; desk.windows = emptyList() }) { w ->
            until(21 * SECOND) { w.out != null }
            val at = if (left) 88f else 1832f
            assertEquals(BuddySpot(at, floor), w.out!!.at)
            assertTrue(w.out!!.low in 50f..62f, "${w.out!!.low}")
            var before = 62f
            until(700) { assertTrue(w.out!!.low <= before); before = w.out!!.low; before == 0f }
            var last: DeskOut? = null
            until(3 * MINUTE) { w.out?.let { last = it }; w.out == null }
            assertTrue(last!!.low > 50, "$last")
            assertTrue(if (left) last!!.at.x < 300 else last!!.at.x > 1620, "$last")
        }
    }

    @Test
    fun `its tail is behind it, and its sign is never back to front`() {
        fun ways(first: BuddyState): Set<Pair<Boolean, Boolean>> {
            val seen = mutableSetOf<Pair<Boolean, Boolean>>()
            world(first, chance = 0.9f, before = { waits.value = setOf("a"); desk.point(400f, 1000f) }) { w ->
                until(2 * MINUTE) { w.out?.low == 0f }
                var last = w.x
                until(8 * MINUTE) { w.out?.let { if (abs(it.at.x - last) in 1f..3f && it.clip == BuddyClips.WALK) seen += (it.at.x > last) to it.mirrored; last = it.at.x }; w.out == null }
            }
            return seen
        }
        assertEquals(setOf(true to true, false to false), ways(feels(stroll = true)))
        assertEquals(setOf(true to false, false to false), ways(feels(sign = 2, pose = "waiting")))
    }

    // ---- on a window

    @Test
    fun `on a stroll it goes up onto the window in use, stays two or three minutes, and comes home`() = world(feels(stroll = true), chance = 0.5f) { w ->
        until(MINUTE) { w.out?.at?.y == 200f && w.stands }
        assertTrue(w.x in 340f..1260f, "${w.x}")
        var walked = false
        val sat = until(4 * MINUTE) {
            val at = w.out!!
            if (at.at.y == 200f) { assertTrue(at.at.x in 340f..1260f, "$at"); walked = walked || at.clip == BuddyClips.WALK }
            at.at.y > 205
        }
        assertTrue(walked, "it walks a little there")
        assertTrue(sat in 110 * SECOND..200 * SECOND, "$sat ms")
        until(MINUTE) { w.out == null }
    }

    @Test
    fun `from the lower edge it takes off beside the window, where there is room for that`() = world(feels(stroll = true), chance = 0.5f) { w ->
        until(MINUTE) { w.out?.let { it.clip == BuddyClips.WALK && it.at.y == floor } == true }
        until(MINUTE) { w.y < floor }
        assertTrue(w.x > 1300, "the window ends at 1300: ${w.x}")
    }

    @Test
    fun `it needs room for all of it above the edge, and an edge to walk on`() {
        for (box in listOf(DeskBox(300f, 40f, 1300f, 800f), DeskBox(300f, 200f, 500f, 800f), DeskBox(0f, 0f, 1920f, floor), DeskBox(300f, 1000f, 1300f, 1400f), DeskBox(-900f, 200f, 100f, 800f))) {
            world(feels(stroll = true), chance = 0.5f, before = { desk.windows = listOf(editor.copy(box = box)) }) { w ->
                until(21 * SECOND) { w.out != null }
                val out = until(5 * MINUTE) { w.out?.let { assertEquals(floor, it.at.y, "$box") }; w.out == null }
                assertTrue(out < 90 * SECOND, "with nothing to sit on it is soon home: $out ms")
            }
        }
    }

    @Test
    fun `it rides along when the window is moved`() = seated { w ->
        val x = w.x
        w.desk.point(700f, 210f)
        pass(SECOND)
        w.desk.point(820f, 270f)
        w.desk.put(editor, DeskBox(420f, 260f, 1420f, 860f))
        pass(120)
        assertEquals(BuddySpot(x + 120, 260f), w.out!!.at)
        // Dragged, it is never far behind.
        for (i in 1..60) {
            w.desk.point(820f + 5 * i, 270f + 2 * i)
            w.desk.put(editor, DeskBox(420f + 5 * i, 260f + 2 * i, 1420f + 5 * i, 860f + 2 * i))
            pass(16)
            assertTrue(abs(w.x - (x + 120 + 5 * i)) <= 10 && abs(w.y - (260 + 2 * i)) <= 4, "after $i steps: ${w.out}")
        }
        pass(200)
        assertEquals(BuddySpot(x + 420, 380f), w.out!!.at)
        assertTrue(w.stands)
        // Moved by a key, a while after that: it has noticed before anybody wonders.
        pass(5 * SECOND)
        w.desk.put(editor, DeskBox(300f, 200f, 1300f, 800f))
        pass(260)
        assertEquals(BuddySpot(x, 200f), w.out!!.at)
    }

    @Test
    fun `on a window it looks round four times a second, and oftener only while the pointer moves`() = seated { w ->
        w.desk.point(900f, 500f)
        pass(5 * SECOND)
        var from = w.desk.looks
        pass(10 * SECOND)
        assertTrue(w.desk.looks - from in 38..42, "${w.desk.looks - from} looks in ten seconds")
        from = w.desk.looks
        repeat(100) { w.desk.point(900f + it, 500f); pass(100) }
        assertTrue(w.desk.looks - from in 90..110, "${w.desk.looks - from} looks in ten seconds, with the pointer on its way")
    }

    @Test
    fun `made larger or smaller, the window leaves it where it is, as long as there is an edge under it`() = seated { w ->
        val x = w.x
        w.desk.put(editor, DeskBox(300f, 200f, 1700f, 900f))
        pass(260)
        assertEquals(BuddySpot(x, 200f), w.out!!.at)
        w.desk.put(editor, DeskBox(100f, 200f, 1700f, 900f))
        pass(260)
        assertEquals(BuddySpot(x, 200f), w.out!!.at)
        w.desk.put(editor, DeskBox(100f, 200f, 500f, 900f))
        pass(260)
        assertEquals(200f, w.y)
        assertTrue(w.x in 400f..460f, "${w.x}")
    }

    @Test
    fun `closed under it, the window lets it down to the lower edge, and it goes home`() = seated { w ->
        val x = w.x
        w.desk.windows = emptyList()
        w.desk.front = null
        var before = 200f
        val fell = until(1_500) { val y = w.y; assertTrue(y in before..floor, "it only falls: $before, $y"); assertEquals(x, w.x); before = y; y == floor }
        assertTrue(fell > 300, "it does not vanish and appear: $fell ms")
        until(MINUTE) { w.out == null }
    }

    @Test
    fun `as large as the screen, or up at its upper edge, the window has no room for it any more`() {
        for (box in listOf(DeskBox(0f, 0f, 1920f, floor), DeskBox(300f, 10f, 1300f, 610f))) seated { w ->
            w.desk.put(editor, box)
            until(1_500) { w.y == floor }
            until(MINUTE) { w.out == null }
        }
    }

    @Test
    fun `another window is in front for some seconds, and it goes there`() = seated(before = { desk.windows = listOf(editor, mail) }) { w ->
        w.desk.front = mail.id
        pass(2 * SECOND)
        assertEquals(200f, w.y)
        w.desk.front = editor.id
        pass(8 * SECOND)
        assertEquals(200f, w.y, "that was only a glance")
        w.desk.front = mail.id
        until(25 * SECOND) { w.y == 400f && w.stands }
        assertTrue(w.x in 940f..1660f, "${w.x}")
    }

    @Test
    fun `what begins to wait meanwhile fetches it down with its sign`() = seated { w ->
        w.state.value = feels(sign = 1, pose = "waiting")
        w.waits.value = setOf("a")
        pass(30 * SECOND)
        assertEquals(200f, w.y)
        until(MINUTE) { w.y == floor && w.stands }
        pass(4 * MINUTE)
        assertTrue(w.stands && w.y == floor, "it stays for that")
    }

    // ---- with its sign

    @Test
    fun `with its sign it stops on its side of the lower edge`() {
        signed(before = { desk.point(900f, 300f) }) { w ->
            assertEquals(floor, w.y)
            assertTrue(w.x in 1280f..1832f, "${w.x}")
            val x = w.x
            w.desk.point(600f, 1000f)
            pass(MINUTE)
            assertEquals(x, w.x, "and stays there")
        }
        signed(before = { desk.clockLeft = true }) { w -> assertTrue(w.x in 88f..640f, "${w.x}") }
    }

    @Test
    fun `where the pointer is low it stops beside that`() = signed(before = { desk.point(1200f, 1000f) }) { w ->
        assertTrue(w.x - 1200 in 40f..56f, "${w.x}")
    }

    @Test
    fun `it is never in front of what is pointed at`() {
        // On its way, where it would come up, and where it would go.
        for (x in listOf(1700f, 1832f, 1440f)) world(feels(stroll = true), chance = 0.5f, before = { desk.windows = emptyList(); desk.point(x, 1010f) }) { w ->
            until(21 * SECOND) { w.out != null }
            until(5 * MINUTE) { w.out?.let { assertTrue(abs(it.at.x - x) >= 47.9f, "$x: $it") }; w.out == null }
        }
    }

    @Test
    fun `its person goes to another screen, and it shows its sign there`() = signed { w ->
        w.desk.screens = setOf(screen, second)
        w.desk.on = second
        w.desk.work = second.box
        pass(2 * SECOND)
        assertEquals(screen, w.out!!.screen)
        assertEquals(floor, w.y, "where it stands is still that screen's lower edge")
        until(30 * SECOND) { w.out?.screen == second && w.stands && w.x < 3100 }
        assertEquals(1024f, w.y)
        assertTrue(w.x in 1920f + 853f..3200f, "${w.x}")
    }

    @Test
    fun `on a stroll it goes home from there`() = seated(before = { desk.screens = setOf(screen, second) }) { w ->
        w.desk.windows = listOf(editor, DeskWindow(9, DeskBox(2000f, 100f, 3000f, 800f)))
        w.desk.front = 9
        w.desk.on = second
        w.desk.work = second.box
        until(30 * SECOND) { w.out?.let { assertEquals(screen, it.screen) }; w.out == null }
    }

    // ---- pressed

    @Test
    fun `pressed with its sign up it says that somebody wants to see what waits, and goes home`() = signed { w ->
        assertEquals(DeskPress.SIGN, w.press())
        until(10 * SECOND) { w.out == null }
    }

    @Test
    fun `sent home, it goes down where it is, nothing fetches it for an hour, and the same not for longer`() = signed { w ->
        val x = w.x
        w.walk.sendHome()
        var before = 0f
        until(SECOND) { w.out?.let { assertEquals(x, it.at.x); assertTrue(it.low >= before); before = it.low }; w.out == null }
        assertTrue(before > 50, "$before")
        pass(75 * MINUTE)
        assertNull(w.out)
        w.waits.value = setOf("a", "b")
        until(2 * MINUTE) { w.out != null }
        // Sent home again: also what begins to wait then, and a stroll, have to wait.
        w.walk.sendHome()
        until(3 * SECOND) { w.out == null }
        w.state.value = feels(sign = 3, stroll = true, pose = "waiting")
        w.waits.value = setOf("a", "b", "c")
        w.clock.nextAt = 0
        val rested = until(2 * HOUR) { w.out != null }
        assertTrue(rested in 59 * MINUTE..61 * MINUTE, "$rested ms")
    }

    @Test
    fun `that hour goes on while its person is in huginn's window`() = runTest {
        val w = World(this, feels(stroll = true), 0f).apply { clock.nextAt = 0 }
        var going = w.go()
        until(21 * SECOND) { w.out != null }
        w.walk.sendHome()
        until(3 * SECOND) { w.out == null }
        going.cancel()
        w.clock.nextAt = 0
        going = w.go()
        pass(58 * MINUTE)
        assertNull(w.out)
        until(3 * MINUTE) { w.out != null }
        going.cancel()
    }

    @Test
    fun `sent home from a window it is not long about it`() = seated { w ->
        w.walk.sendHome()
        until(2_500) { w.out == null }
    }

    @Test
    fun `while its menu is open it stands`() = seated { w ->
        w.walk.held = true
        val at = w.out!!.at
        pass(10 * MINUTE)
        assertEquals(at, w.out!!.at)
        w.walk.held = false
        until(MINUTE) { w.out == null }
    }

    @Test
    fun `petted, it answers that first and then runs after the pointer, a little behind, and has it when it stops`() = strolling { w ->
        val x = w.x
        assertEquals(DeskPress.PET, w.press())
        w.state.value = w.state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, sheet))
        w.desk.point(x, 1010f)
        pass(SECOND)
        assertEquals(x, w.x)
        w.state.value = w.state.value.copy(act = null)
        // Away to the left as fast as a hand goes that wants to be followed.
        var at = x - 60
        for (i in 1..60) {
            at -= 8
            w.desk.point(at, 1010f)
            pass(20)
            assertTrue(w.x - at >= 32, "not under it: $at, ${w.out}")
        }
        assertTrue(w.x - at < 260, "it comes after: $at, ${w.out}")
        assertEquals(BuddyClips.WALK, w.out!!.clip)
        until(1_500) { w.x - at <= 40 }
        pass(SECOND)
        assertTrue(w.x - at in 28f..40f, "right beside it: $at, ${w.out}")
        assertEquals(floor, w.y)
        // Back over it: it makes way.
        for (i in 1..40) {
            at += 5
            w.desk.point(at, 1010f)
            pass(20)
            if (i > 5) assertTrue(abs(w.x - at) >= 24, "not under it: $at, ${w.out}")
        }
    }

    @Test
    fun `it is glad when it has it`() = strolling { w ->
        w.press()
        w.desk.point(w.x - 150, 1010f)
        until(3 * SECOND) { w.x - w.desk.hand!!.x <= 40 }
        until(SECOND) { w.y < floor - 8 }
        until(SECOND) { w.y == floor }
        pass(2 * SECOND)
        assertEquals(floor, w.y, "once")
    }

    @Test
    fun `it jumps when the pointer is above it, and stays under that`() = strolling { w ->
        w.press()
        val x = w.x
        var jumps = 0
        var up = false
        for (i in 1..200) {
            w.desk.point(x - 100 + (i % 5), floor - 170)
            pass(20)
            val high = w.y < floor - 8
            if (high && !up) jumps++
            up = high
            assertTrue(w.out!!.head() >= floor - 170 + 4, "never up to it: ${w.out}")
        }
        assertTrue(abs(w.x - (x - 100)) < 12, "it is right under it: ${w.x}")
        assertTrue(jumps in 2..5, "$jumps jumps in four seconds")
    }

    @Test
    fun `it plays along the edge of a window too, and that may be moved meanwhile`() = seated { w ->
        w.press()
        w.desk.point(w.x - 200, 180f)
        until(3 * SECOND) { w.x - w.desk.hand!!.x <= 40 }
        assertEquals(200f, w.y)
        w.desk.put(editor, DeskBox(320f, 240f, 1320f, 840f))
        pass(260)
        // On it, or up in the air over it: it has the pointer, and is glad.
        assertTrue(w.y in 240f - DeskWalk.GLAD..240f, "${w.y}")
        until(SECOND) { w.y == 240f }
        w.desk.windows = emptyList()
        until(1_500) { w.y == floor }
    }

    @Test
    fun `after a minute it has played enough`() = strolling { w ->
        w.press()
        val played = until(3 * MINUTE) { w.desk.point(1000f + (testScheduler.currentTime / 10 % 400), 1000f); w.out == null }
        assertTrue(played in 55 * SECOND..95 * SECOND, "$played ms")
    }

    @Test
    fun `it lets a pointer be that does not come near it`() = strolling { w ->
        w.press()
        val played = until(MINUTE) { w.desk.point(900f + (testScheduler.currentTime / 10 % 400), 400f); w.out == null }
        assertTrue(played in 4 * SECOND..45 * SECOND, "$played ms")
    }

    @Test
    fun `it lets somebody work who uses the keyboard`() = strolling { w ->
        w.press()
        w.desk.point(w.x - 120, 1000f)
        until(3 * SECOND) { w.x - w.desk.hand!!.x <= 40 }
        pass(2 * SECOND)
        val x = w.x
        // Somebody types: something is used, and the pointer rests.
        repeat(10) { w.desk.usedAt = testScheduler.currentTime; pass(150) }
        // It does not come after the next move any more.
        for (i in 1..50) { w.desk.point(x - 40 - 6 * i, 1000f); pass(20) }
        assertTrue(w.out == null || w.x > x - 200, "${w.out}")
    }

    @Test
    fun `with its sign up a press is no game`() = signed { w ->
        val x = w.x
        w.press()
        w.desk.point(x - 300, 1000f)
        until(10 * SECOND) { w.out?.let { assertEquals(x, it.at.x) }; w.out == null }
    }

    // ---- where nothing moves

    @Test
    fun `where nothing moves it does not stroll, and shows its sign standing at its place`() {
        world(feels(stroll = true), still = true) { w -> pass(5 * HOUR); assertNull(w.out); assertEquals(0, w.desk.looks) }
        world(feels(sign = 1, pose = "waiting"), still = true, before = { waits.value = setOf("a"); desk.point(400f, 1000f); desk.door = BuddySpot(200f, 900f) }) { w ->
            until(61 * SECOND) { w.out != null }
            val there = w.out!!
            assertEquals(0f, there.low)
            assertEquals(BuddyClips.NOW, there.clip)
            assertEquals(floor, there.at.y)
            assertTrue(there.at.x in 1280f..1832f, "$there")
            repeat(200) { pass(SECOND); assertEquals(there, w.out) }
            w.state.value = feels()
            w.waits.value = emptySet()
            pass(300)
            assertNull(w.out, "gone, and not on its way")
        }
    }
}
