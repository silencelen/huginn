package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyAct
import com.silencelen.huginn.data.BuddyHush
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyExtent
import com.silencelen.huginn.ui.BuddyGround
import com.silencelen.huginn.ui.BuddyLedge
import com.silencelen.huginn.ui.BuddyOut
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.BuddyWay
import com.silencelen.huginn.ui.extent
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MINUTE = 60_000L

private val BuddyOut.onLedge get() = on == BuddyGround.LEDGE

/** The buddy's outings, walked through in virtual time over a window of numbers. */
@OptIn(ExperimentalCoroutinesApi::class)
class BuddyWalkTest {
    private val home = BuddySpot(113f, 752f)
    private val ledge = BuddyLedge(381f, 1181f, 688f)
    private val sheet = BuddySheet(
        key = "k", size = 4, palette = mapOf("b" to "#445566"), frames = listOf(listOf("....", ".bb.", ".bb.", "....")),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private fun feels(popOut: Boolean = false, lonely: Boolean = false, stroll: Boolean = false, sign: Int? = null, generation: Int = 1, family: String = "f") = BuddyState(
        available = true, sheet = sheet,
        view = BuddyView(family = family, hatched = true, buddy = Buddy("Skaii", generation, "grown", mood = BuddyMood(popOut = popOut, wander = popOut || lonely, stroll = stroll, sign = sign))),
    )

    private inner class Window(scope: TestScope, first: BuddyState, chance: Float = 0f, given: BuddyWalk? = null) {
        val state = MutableStateFlow(first)
        val walk = given ?: BuddyWalk(now = { scope.testScheduler.currentTime }, chance = { chance }).also { it.home.value = home; it.ledge.value = ledge }
        val out get() = walk.out.value
        val x get() = out!!.at.x

        /** The cursor goes there: into the message box, unless said otherwise. */
        fun point(x: Float, y: Float = ledge.y + 30) { walk.cursor = BuddySpot(x, y) }

        /** Whether it is on the ledge and stands. */
        val stands get() = out?.let { it.onLedge && it.clip == BuddyClips.NOW } == true
    }

    private fun window(first: BuddyState, chance: Float = 0f, test: suspend TestScope.(Window) -> Unit) = runTest {
        val w = Window(this, first, chance)
        val going = launch { w.walk.follow(w.state) }
        test(w)
        going.cancel()
    }

    /** A phone: no place of its own beside the conversation, no cursor, and its picture two dp to a pixel. */
    private fun phone(first: BuddyState, chance: Float = 0f, test: suspend TestScope.(Window) -> Unit) = runTest {
        val walk = BuddyWalk(now = { testScheduler.currentTime }, chance = { chance }, way = BuddyWay.RISE, pixel = 2f)
        walk.ledge.value = screen
        val w = Window(this, first.copy(peek = sheet, sheet = sheet.copy(clips = sheet.clips - BuddyClips.WALK)), given = walk)
        val going = launch { walk.follow(w.state) }
        test(w)
        going.cancel()
    }

    private val screen = BuddyLedge(0f, 411f, 730f)

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    /** Lets it go for up to [ms], and says after how long [done] was true. */
    private fun TestScope.until(ms: Long, done: () -> Boolean): Long {
        val from = testScheduler.currentTime
        while (!done()) {
            check(testScheduler.currentTime - from < ms) { "not within $ms ms" }
            pass(20)
        }
        return testScheduler.currentTime - from
    }

    @Test
    fun `it stays at home as long as nothing calls it out`() = window(feels()) { w ->
        repeat(24) { pass(60 * MINUTE); assertNull(w.out) }
    }

    @Test
    fun `a prompt that has waited long brings it out after the cursor, and it goes home when petted`() = window(feels(popOut = true, sign = 1)) { w ->
        w.point(900f)
        pass(1_900)
        assertNull(w.out, "the window comes to rest first")
        assertFalse(w.walk.room.value)
        pass(150)
        assertTrue(assertNotNull(w.out).at.x < ledge.left, "it takes off from its place")
        assertTrue(w.walk.room.value, "and the room for it opens before it lands")
        until(1_300) { w.out!!.onLedge }
        assertEquals(ledge.y, w.out!!.place(ledge)!!.y)
        assertTrue(w.x - (ledge.left + BuddyWalk.MARGIN) in 0f..2 * BuddyWalk.STEP, "it begins at the near end: ${w.x}")
        // As fast as its feet: 41 dp for every 480 ms of its clip.
        val far = 900f - BuddyWalk.BESIDE - w.x
        val took = until(8_000) { w.out!!.clip == BuddyClips.NOW && abs(w.x - (900f - BuddyWalk.BESIDE)) < 3 }
        assertTrue(took in (far / 41 * 480 * 0.85).toLong()..(far / 41 * 480 * 1.1).toLong(), "$far dp in $took ms")
        pass(20_000)
        assertEquals(BuddyClips.NOW, w.out!!.clip, "it stands beside the cursor")
        // The cursor stirs, and it stays; the cursor leaves, and it follows.
        val stood = w.x
        w.point(960f)
        pass(2_000)
        assertEquals(stood, w.x)
        w.point(500f)
        until(8_000) { w.out!!.clip == BuddyClips.NOW && abs(w.x - (500f + BuddyWalk.BESIDE)) < 3 }
        w.walk.call()
        until(400) { w.out!!.clip == BuddyClips.WALK }
        until(5_000) { !w.out!!.onLedge }
        assertTrue(w.walk.room.value, "it is still in its room")
        until(400) { w.out!!.on == BuddyGround.AIR }
        assertFalse(w.walk.room.value, "the room closes as soon as it has left it")
        until(1_000) { w.out == null }
    }

    @Test
    fun `on its way out and home it is beside the conversation, and before it only where it has its room`() = window(feels(popOut = true)) { w ->
        w.point(900f)
        val ways = mutableListOf<BuddyGround>()
        fun watch(done: () -> Boolean) = until(30_000) {
            w.out?.let {
                if (ways.lastOrNull() != it.on) ways += it.on
                val at = it.place(ledge)!!
                if (it.on == BuddyGround.AIR) assertTrue(at.x + BuddyWalk.HALF <= ledge.left, "in the air before it: $at")
                else assertEquals(ledge.y, at.y, "off the ledge: $at")
                if (at.x + BuddyWalk.HALF > ledge.left) assertTrue(w.walk.room.value, "no room for it at $at")
            }
            done()
        }
        watch { w.stands && w.x > 800 }
        w.walk.call()
        watch { w.out == null }
        assertEquals(listOf(BuddyGround.AIR, BuddyGround.END, BuddyGround.LEDGE, BuddyGround.END, BuddyGround.AIR), ways)
    }

    @Test
    fun `it waits beside the conversation until its room is there`() = window(feels(popOut = true)) { w ->
        w.point(900f)
        var high = false
        w.walk.roomy = { high }
        until(4_000) { w.out?.at?.x == ledge.brink }
        repeat(100) { pass(20); assertEquals(BuddyOut(BuddySpot(ledge.brink, ledge.y), BuddyClips.NOW, mirrored = true, on = BuddyGround.AIR), w.out) }
        high = true
        until(500) { w.out!!.onLedge }
    }

    @Test
    fun `its answer to the pet comes first, and only then does it go`() = window(feels(lonely = true)) { w ->
        w.point(800f)
        until(20_000) { w.stands && w.x > 700 }
        w.walk.call()
        w.state.value = w.state.value.copy(act = BuddyAct(1, BuddyClips.PETTED, sheet))
        val stood = w.x
        pass(3_000)
        assertEquals(stood, w.x)
        assertEquals(BuddyClips.NOW, w.out!!.clip)
        w.state.value = w.state.value.copy(act = null)
        until(1_000) { w.x < stood }
        until(15_000) { w.out == null }
    }

    @Test
    fun `touched on its way it stops, and then goes on`() = window(feels(popOut = true)) { w ->
        w.point(1_100f)
        until(8_000) { w.out?.onLedge == true && w.x > 500 }
        w.state.value = w.state.value.copy(act = BuddyAct(1, BuddyClips.POKED, sheet))
        pass(300)
        val stood = w.x
        pass(1_000)
        assertEquals(stood, w.x)
        w.state.value = w.state.value.copy(act = null)
        until(10_000) { w.x > 1_040 }
    }

    @Test
    fun `a hand that goes to it finds it standing still, and when it leaves again it is followed`() = window(feels(popOut = true)) { w ->
        w.point(1_100f)
        until(8_000) { w.out?.onLedge == true && w.x > 600 }
        w.point(w.x + 30, ledge.y - 40)
        pass(60)
        val stood = w.x
        pass(3_000)
        assertEquals(stood, w.x)
        assertTrue(w.stands)
        // Past it to something in the conversation right above it.
        w.point(stood + 400, ledge.y - 200)
        until(10_000) { w.x > stood + 300 }
        // On its way home it is let go.
        w.walk.call()
        until(2_000) { w.x < stood + 200 }
        w.point(w.x, ledge.y - 40)
        until(15_000) { w.out == null }
    }

    @Test
    fun `also on a stroll it stands still for a hand`() = window(feels(stroll = true), chance = 0.9f) { w ->
        until(2 * 60 * MINUTE) { w.out?.onLedge == true && w.x > 600 }
        w.point(w.x, ledge.y - 40)
        pass(60)
        val stood = w.x
        pass(3_000)
        assertEquals(stood, w.x)
    }

    @Test
    fun `while its menu is open it stands, and only then goes home from what is over`() = window(feels(popOut = true)) { w ->
        w.point(900f)
        until(20_000) { w.stands && w.x > 800 }
        w.walk.held = true
        val stood = w.x
        w.point(500f)
        pass(MINUTE)
        w.state.value = feels()
        pass(10 * MINUTE)
        assertEquals(stood, w.x)
        assertTrue(w.stands)
        w.walk.held = false
        until(20_000) { w.out == null }
    }

    @Test
    fun `it goes home when the prompt is answered, and when nobody has looked for five minutes`() = window(feels(popOut = true)) { w ->
        w.point(700f)
        until(10_000) { w.stands && w.x > 600 }
        w.state.value = feels()
        until(10_000) { w.out == null }
        // The next one waits long, much later. Nobody comes.
        pass(20 * MINUTE)
        w.state.value = feels(popOut = true)
        until(3_000) { w.out != null }
        val stayed = until(6 * MINUTE) { w.out == null }
        assertTrue(stayed in 5 * MINUTE..5 * MINUTE + 15_000, "$stayed ms")
    }

    @Test
    fun `it comes once for a thing, and again after about an hour if that still stands`() = window(feels(popOut = true), chance = 0.5f) { w ->
        w.point(700f)
        until(3_000) { w.out != null }
        w.walk.call()
        until(20_000) { w.out == null }
        val stayedIn = until(2 * 60 * MINUTE) { w.out != null }
        assertTrue(stayedIn in 59 * MINUTE..61 * MINUTE, "$stayedIn ms")
    }

    @Test
    fun `what comes and goes does not fetch it every time`() = window(feels(popOut = true)) { w ->
        until(3_000) { w.out != null }
        w.walk.call()
        until(20_000) { w.out == null }
        w.state.value = feels()
        pass(MINUTE)
        w.state.value = feels(popOut = true)
        val again = until(20 * MINUTE) { w.out != null }
        assertTrue(again in 8 * MINUTE..10 * MINUTE, "$again ms after a minute's rest")
    }

    @Test
    fun `lonely again after every look away from the window, it still comes about once an hour`() = window(feels(), chance = 0.5f) { w ->
        var outings = 0
        var was = false
        repeat(4 * 60) { minute ->
            w.state.value = feels(lonely = minute % 15 < 9)
            repeat(30) {
                pass(2_000)
                val out = w.out != null
                if (out && !was) outings++
                was = out
            }
        }
        assertTrue(outings in 3..5, "$outings in four hours")
    }

    @Test
    fun `cut off in the middle, an outing is not started over each time its person is back`() {
        for (why in listOf(feels(stroll = true), feels(popOut = true), feels(lonely = true))) runTest {
            val w = Window(this, feels(), 0.5f)
            var going = launch { w.walk.follow(w.state) }
            // Open for so long that any outing is due as soon as there is something to go for.
            pass(3 * 60 * MINUTE)
            w.state.value = why
            until(5_000) { w.out?.onLedge == true }
            pass(3_000)
            going.cancel()
            pass(MINUTE)
            assertNull(w.out)
            going = launch { w.walk.follow(w.state) }
            val again = until(2 * 60 * MINUTE) { w.out != null }
            assertTrue(again in 57 * MINUTE..60 * MINUTE, "$again ms after it was back")
            going.cancel()
        }
    }

    @Test
    fun `on the word of a server that does not answer any more it goes nowhere, and what has begun goes on`() = window(feels(popOut = true).copy(away = true)) { w ->
        repeat(12 * 60) { pass(MINUTE); assertNull(w.out) }
        w.state.value = feels(popOut = true)
        until(5_000) { w.out?.onLedge == true }
        w.state.value = w.state.value.copy(away = true)
        pass(MINUTE)
        assertNotNull(w.out)
    }

    @Test
    fun `about once an hour it strolls to a few places and comes home`() = window(feels(stroll = true), chance = 0.5f) { w ->
        val first = until(2 * 60 * MINUTE) { w.out != null }
        assertTrue(first in 59 * MINUTE..61 * MINUTE, "$first ms")
        val stands = mutableSetOf<Float>()
        val out = until(3 * MINUTE) {
            w.out?.let { if (it.onLedge && it.clip == BuddyClips.NOW) stands += it.at.x }
            w.out == null
        }
        assertTrue(out in 10_000..2 * MINUTE, "$out ms")
        assertTrue(781f in stands || stands.any { abs(it - 781f) < 3 }, "$stands")
        assertTrue(stands.all { it in ledge.left + BuddyWalk.MARGIN..ledge.right - BuddyWalk.MARGIN }, "$stands")
        val next = until(2 * 60 * MINUTE) { w.out != null }
        assertTrue(next in 59 * MINUTE..61 * MINUTE, "$next ms")
    }

    @Test
    fun `a prompt cuts a stroll short, and it goes to the cursor instead`() = window(feels(stroll = true), chance = 0.9f) { w ->
        until(2 * 60 * MINUTE) { w.out?.onLedge == true }
        w.point(640f)
        w.state.value = feels(popOut = true)
        until(15_000) { w.out!!.clip == BuddyClips.NOW && abs(w.x - 640f) <= BuddyWalk.FOLLOW_FROM && w.out!!.onLedge }
        pass(4 * MINUTE)
        assertNotNull(w.out, "it stays for that")
    }

    @Test
    fun `asked for quiet, it keeps to its place, and goes back to it`() = window(feels(popOut = true)) { w ->
        val hush = { s: BuddyState -> s.copy(view = s.view!!.copy(hush = BuddyHush(until = 5))) }
        until(5_000) { w.out?.onLedge == true }
        w.state.value = hush(w.state.value)
        until(10_000) { w.out == null }
        pass(3 * 60 * MINUTE)
        assertNull(w.out)
        w.state.value = feels(popOut = true)
        until(3_000) { w.out != null }
    }

    @Test
    fun `with nothing to walk on it does not go, and it is home at once when that goes`() = window(feels(popOut = true)) { w ->
        w.walk.ledge.value = null
        pass(60 * MINUTE)
        assertNull(w.out)
        w.walk.ledge.value = ledge
        until(5_000) { w.out?.onLedge == true }
        // From one conversation to the next, which has another ledge.
        w.walk.ledge.value = null
        assertNull(w.out!!.place(null), "it is not drawn over what has no room for it")
        pass(100)
        w.walk.ledge.value = ledge.copy(y = 600f)
        pass(1_000)
        assertEquals(600f, w.out!!.place(w.walk.ledge.value)!!.y)
        w.walk.ledge.value = null
        pass(BuddyWalk.LOST_MS + 20)
        assertNull(w.out)
        assertFalse(w.walk.room.value)
    }

    @Test
    fun `the list is folded, an egg opens, or another server's buddy lives there now, and it is not out any more`() {
        for ((within, ends) in listOf<Pair<Long, (Window) -> Unit>>(
            BuddyWalk.LOST_MS to { it.walk.home.value = null },
            // One that is not there, or is not the one on the screen, is not out for a moment longer.
            0L to { it.state.value = it.state.value.copy(act = BuddyAct(1, BuddyClips.HATCHING, sheet)) },
            0L to { it.state.value = feels(popOut = true, generation = 2) },
            0L to { it.state.value = feels(popOut = true, family = "g") },
            0L to { it.state.value = BuddyState() },
        )) window(feels(popOut = true)) { w ->
            until(5_000) { w.out?.onLedge == true }
            ends(w)
            pass(within + 1)
            assertNull(w.out)
        }
    }

    @Test
    fun `it is at home as soon as the window cannot be seen`() = runTest {
        val w = Window(this, feels(popOut = true))
        val going = launch { w.walk.follow(w.state) }
        until(5_000) { w.out?.onLedge == true }
        going.cancel()
        runCurrent()
        assertNull(w.out)
        assertFalse(w.walk.room.value)
        // And it has not forgotten that it came out for this.
        val again = launch { w.walk.follow(w.state) }
        pass(30 * MINUTE)
        assertNull(w.out)
        again.cancel()
    }

    @Test
    fun `its tail is behind it, and its sign is never back to front`() {
        fun ways(sign: Int?): Set<Pair<Boolean, Boolean>> {
            val seen = mutableSetOf<Pair<Boolean, Boolean>>()
            window(feels(popOut = true, sign = sign)) { w ->
                w.point(900f)
                var last = home.x
                fun watch(until: () -> Boolean) = until(20_000) {
                    w.out?.let { if (it.at.x != last) seen += (it.at.x > last) to it.mirrored; last = it.at.x }
                    until()
                }
                watch { w.stands && w.x > 800 }
                w.walk.call()
                watch { w.out == null }
            }
            return seen
        }
        assertEquals(setOf(true to true, false to false), ways(null))
        assertEquals(setOf(true to false, false to false), ways(2))
    }

    @Test
    fun `without legs it does not go`() = window(feels(popOut = true).let { it.copy(sheet = sheet.copy(clips = sheet.clips - BuddyClips.WALK)) }) { w ->
        pass(60 * MINUTE)
        assertNull(w.out)
    }

    @Test
    fun `on a phone it comes up from behind the edge, looks round, and walks to where it is in full view`() = phone(feels(popOut = true, sign = 1)) { w ->
        pass(1_900)
        assertNull(w.out)
        pass(150)
        assertTrue(w.walk.room.value, "its room opens as it comes")
        val rising = assertNotNull(w.out)
        assertEquals(88f, rising.at.x)
        assertTrue(rising.low > 50, "nearly all of it is still behind the edge: ${rising.low}")
        assertTrue(rising.low <= 62, "and no more of it than there is: ${rising.low}")
        var before = rising.low
        until(600) { val low = w.out!!.low; assertTrue(low <= before, "it only comes up: $before, $low"); before = low; low == 0f }
        assertEquals(BuddyClips.NOW, w.out!!.clip)
        val round = until(3_000) { w.out!!.clip == BuddyClips.WALK }
        assertTrue(round in 1_400..1_800, "it looks round first: $round")
        assertFalse(w.out!!.mirrored, "its sign would be back to front")
        // 168 dp at 41 of its own size, two thirds of that here, for every 480 ms of its clip.
        val took = until(6_000) { w.stands }
        assertTrue(abs(w.x - 411 * 5 / 8f) < 2.1f, "${w.x}")
        assertTrue(took in 2_500..3_600, "$took ms")
        pass(60_000)
        assertTrue(w.stands)
        assertTrue(abs(w.x - 411 * 5 / 8f) < 2.1f, "it stays there: ${w.x}")
    }

    @Test
    fun `on a phone it goes down where it is, and its room closes after it`() = phone(feels(lonely = true)) { w ->
        until(9_000) { w.stands && w.out!!.low == 0f && w.x > 250 }
        val x = w.x
        w.walk.call()
        until(400) { w.out!!.low > 0 }
        var before = 0f
        until(700) {
            assertEquals(x, w.x)
            val low = w.out!!.low
            assertTrue(low >= before)
            assertTrue(w.walk.room.value || low >= 62f, "it still needs its room at $low")
            before = low
            low >= 62f
        }
        until(40) { !w.walk.room.value }
        assertNotNull(w.out, "it is out of sight, and nothing jumps while its room closes")
        until(500) { w.out == null }
    }

    @Test
    fun `on a phone a tap right as it comes up sends it down again, and it does not come back for the same`() = phone(feels(popOut = true)) { w ->
        until(2_700) { w.out?.low == 0f }
        w.walk.call()
        until(2_000) { w.out == null }
        assertTrue(w.state.value.view!!.buddy!!.mood!!.popOut)
        pass(40 * MINUTE)
        assertNull(w.out)
    }

    @Test
    fun `on a phone it strolls along the edge too, and keeps its patience`() {
        phone(feels(stroll = true), chance = 0.5f) { w ->
            pass(59 * MINUTE)
            assertNull(w.out)
            until(2 * MINUTE) { w.out != null }
            var least = 1000f
            var most = 0f
            until(2 * MINUTE) { w.out?.let { least = minOf(least, it.at.x); most = maxOf(most, it.at.x) }; w.out == null }
            assertTrue(least >= BuddyWalk.MARGIN && most in 180f..411f - BuddyWalk.MARGIN, "$least to $most")
        }
        phone(feels(lonely = true)) { w ->
            until(3_000) { w.out != null }
            pass(4 * MINUTE)
            assertNotNull(w.out)
            until(2 * MINUTE) { w.out == null }
        }
    }

    @Test
    fun `on a phone it needs its picture over an edge, and something to look over`() {
        phone(feels(popOut = true)) { w ->
            w.state.value = w.state.value.copy(peek = null)
            pass(10 * MINUTE)
            assertNull(w.out, "it has no picture for that")
            w.state.value = w.state.value.copy(peek = sheet)
            until(3_000) { w.out != null }
            // The keyboard opens, or another tab does.
            w.walk.ledge.value = null
            pass(BuddyWalk.LOST_MS + 50)
            assertNull(w.out)
            assertFalse(w.walk.room.value)
        }
    }

    @Test
    fun `a ledge that shrinks takes it along, and a short one has only its middle`() {
        val out = BuddyOut(BuddySpot(1_100f, 688f), BuddyClips.NOW)
        assertEquals(BuddySpot(844f, 500f), out.place(BuddyLedge(381f, 900f, 500f)))
        assertEquals(436f, BuddyLedge(380f, 440f, 0f).clamp(900f), "never off its left end")
        assertEquals(out.at, out.copy(on = BuddyGround.AIR).place(null), "in the air it needs none")
        assertEquals(BuddySpot(1_100f, 500f), out.copy(on = BuddyGround.END).place(BuddyLedge(381f, 900f, 500f)), "over its end it is on its way")
    }

    @Test
    fun `how much of its picture it fills counts every step of what it does`() {
        val s = sheet.copy(clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 100.0), listOf(0.0, 100.0, 1.0, -1.0)), BuddyClips.WALK to listOf(listOf(0.0, 100.0, 0.0, 1.0))))
        assertEquals(BuddyExtent(1, 0, 4, 3), s.extent(BuddyClips.NOW))
        assertEquals(BuddyExtent(1, 0, 4, 4), s.extent(BuddyClips.NOW, BuddyClips.WALK))
        assertNull(s.extent("nothing"))
        assertNull(s.copy(palette = emptyMap()).extent(BuddyClips.NOW))
    }
}
