package com.silencelen.huginn

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.DeskBox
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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SECOND = 1_000L
private const val MINUTE = 60_000L

/**
 * The buddy on the desktop, and the pointer of somebody who works there: where that rests they are about to press what
 * is there, and that is not the buddy.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskHandTest {
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private fun feels(sign: Int? = null, stroll: Boolean = false) = BuddyState(
        available = true, sheet = sheet,
        view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = if (sign == null) "idle" else "waiting", sign = sign, stroll = stroll))),
    )

    /** A desktop with one window on it, or none, and a pointer that is where its person has put it. */
    private class Table(private val scope: TestScope, val wide: Float, val floor: Float, var window: DeskBox?, val door: BuddySpot? = null, val clockLeft: Boolean = false, var hand: BuddySpot? = null) : Desktop {
        private val screen = DeskScreen("one", DeskBox(0f, 0f, wide, floor + 40))
        val state = MutableStateFlow(BuddyState())
        val waits = MutableStateFlow<Set<String>>(emptySet())

        override suspend fun look(seat: Long?): DeskSight {
            val on = window?.let { DeskWindow(7, it) }
            return DeskSight(screen, DeskBox(0f, 0f, wide, floor), front = on, seat = on?.takeIf { seat == 7L }, door = door, clockLeft = clockLeft)
        }

        override fun pointer(screen: DeskScreen): BuddySpot? = hand

        // Somebody types: the last key was a moment ago.
        override suspend fun idle(): Long = 300

        fun walk(chance: () -> Float = { 0.5f }) = DeskWalk(now = { scope.testScheduler.currentTime }, desktop = this, clock = BuddyClock().apply { nextAt = 0 }, chance = chance)
    }

    // ---- over a few hundred outings

    /** Where the pointer rests: in the middle of one of these. */
    private enum class Way { RISES, LANDS, STANDS, WALKS }

    /** One outing on a desktop that [seed] makes up, with the pointer at [hand] all the time: what there was of it, and when. */
    private fun outing(seed: Int, hand: BuddySpot? = null, each: (Table, DeskWalk, DeskOut) -> Unit = { _, _, _ -> }): Pair<Table, List<Pair<Long, DeskOut>>> {
        val dice = Random(seed)
        val wide = listOf(1024f, 1280f, 1366f, 1536f, 1920f, 2560f).random(dice)
        val floor = (wide * 9 / 16).toInt() - 40f * dice.nextInt(2)
        val left = dice.nextInt(-100, wide.toInt() / 2).toFloat()
        val top = dice.nextInt(70, floor.toInt() - 200).toFloat()
        val window = DeskBox(left, top, left + dice.nextInt(400, wide.toInt()), floor - dice.nextInt(0, 100)).takeIf { dice.nextInt(4) > 0 }
        val door = BuddySpot(dice.nextInt(60, wide.toInt() - 60).toFloat(), floor - dice.nextInt(80, 300)).takeIf { dice.nextInt(3) == 0 }
        val signs = dice.nextBoolean()
        val still = signs && dice.nextInt(3) == 0
        val seen = mutableListOf<Pair<Long, DeskOut>>()
        lateinit var table: Table
        runTest {
            table = Table(this, wide, floor, window, door, clockLeft = dice.nextInt(4) == 0, hand = hand)
            table.state.value = if (signs) feels(sign = 1) else feels(stroll = true)
            if (signs) table.waits.value = setOf("a")
            val chances = Random(seed)
            val walk = table.walk { chances.nextFloat() }
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { walk.out.collect { o -> if (o != null) { seen += testScheduler.currentTime to o; each(table, walk, o) } } }
            val going = launch { walk.follow(table.state, table.waits, still) }
            advanceTimeBy(2 * MINUTE)
            // What waited is answered.
            if (signs) { table.waits.value = emptySet(); table.state.value = feels() }
            advanceTimeBy(5 * MINUTE)
            assertNull(walk.out.value, "seed $seed: it is home by now")
            going.cancel()
        }
        return table to seen
    }

    /** The edge it is on, as high as that is. Null: it is in the air, or in huginn's window. */
    private fun Table.under(o: DeskOut): Float? = listOfNotNull(floor, window?.top).firstOrNull { it == o.at.y }

    /** Walks through outings and puts the pointer into the middle of one [way] of each: what it would do there it does beside it. */
    private fun rests(way: Way) {
        var outings = 0
        for (seed in 1..60) {
            val (desk, path) = outing(seed)
            val dice = Random(seed * 31)
            val spots = path.indices.filter { i ->
                val o = path[i].second
                val before = path.getOrNull(i - 1)?.second
                desk.under(o) != null && when (way) {
                    Way.RISES -> o.low > 0 && i < 5
                    Way.LANDS -> before != null && desk.under(before) == null
                    Way.STANDS -> o.clip == BuddyClips.NOW && o.low == 0f && path.getOrNull(i + 1)?.let { it.first - path[i].first >= 200 } == true
                    Way.WALKS -> o.clip == BuddyClips.WALK
                }
            }
            val o = path[(spots.takeIf { it.isNotEmpty() } ?: continue).random(dice)].second
            val hand = BuddySpot(o.at.x + dice.nextInt(-20, 21), o.at.y - dice.nextInt(4, 56))
            outings++
            val what = "$way, seed $seed: the pointer rests at $hand"
            var over = 0
            val (_, then) = outing(seed, hand) { table, walk, at ->
                if (table.under(at) != null) {
                    if (at.at.y - hand.y in 0f..62f) assertTrue(abs(at.at.x - hand.x) >= 47.9f, "$what, and it is at $at")
                } else if (abs(at.at.x - hand.x) < 32 && at.at.y - hand.y in 0f..62f) {
                    // On its way through the air, or in huginn's window.
                    assertEquals(DeskPress.NONE, walk.press(hand), "$what, and what is pressed there is not for it at $at")
                    over++
                }
            }
            assertTrue(then.isNotEmpty(), "$what, and it comes all the same")
            assertTrue(over < 60, "$what, and it is over that for $over moments")
        }
        assertTrue(outings >= 20, "$outings outings")
    }

    @Test
    fun `it comes up beside a pointer that rests where it would`() = rests(Way.RISES)

    @Test
    fun `it lands beside a pointer that rests where it would`() = rests(Way.LANDS)

    @Test
    fun `it stands beside a pointer that rests where it would, also where nothing moves`() = rests(Way.STANDS)

    @Test
    fun `it stops short of a pointer that rests on its way`() = rests(Way.WALKS)

    // ---- and one by one

    private fun table(window: DeskBox? = null, sign: Boolean = true, still: Boolean = false, wide: Float = 1920f, hand: BuddySpot? = null, door: BuddySpot? = null, test: suspend TestScope.(Table, DeskWalk) -> Unit) = runTest {
        val table = Table(this, wide, 1040f, window, door, hand = hand)
        table.state.value = if (sign) feels(sign = 1) else feels(stroll = true)
        if (sign) table.waits.value = setOf("a")
        val walk = table.walk()
        val going = launch { walk.follow(table.state, table.waits, still) }
        test(table, walk)
        going.cancel()
    }

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    private fun TestScope.until(ms: Long, done: () -> Boolean) {
        val from = testScheduler.currentTime
        while (!done()) {
            check(testScheduler.currentTime - from < ms) { "not within $ms ms" }
            pass(10)
        }
    }

    private val DeskWalk.at get() = out.value!!.at

    /** On its breast. */
    private fun DeskWalk.breast(dx: Float = 0f) = BuddySpot(at.x + dx, at.y - 24)

    private val editor = DeskBox(300f, 200f, 1300f, 800f)

    @Test
    fun `where there is no room beside the pointer it does not come`() {
        for (still in listOf(false, true)) for (sign in listOf(true, false)) if (sign || !still) table(sign = sign, still = still, wide = 190f, hand = BuddySpot(95f, 1020f)) { t, walk ->
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { walk.out.collect { assertTrue(it == null || t.hand!!.y < 1000, "$it") } }
            pass(15 * MINUTE)
            // The pointer has gone from there.
            t.hand = BuddySpot(95f, 300f)
            if (sign) until(11 * MINUTE) { walk.out.value != null }
        }
    }

    @Test
    fun `what is pressed in its first moment at a place is not for it`() {
        // It has come up; it stands there all at once, where nothing moves; it has come down from huginn's window.
        for ((still, door) in listOf(false to null, true to null, false to BuddySpot(700f, 900f))) for (ms in listOf(20L, 300L, 580L)) table(still = still, door = door) { t, walk ->
            until(2 * MINUTE) { walk.out.value?.let { it.low == 0f && it.at.y == 1040f } == true }
            pass(ms)
            // Somebody was on their way to what is there.
            t.hand = walk.breast()
            assertEquals(DeskPress.NONE, walk.press(t.hand!!), "after $ms ms")
            // And again, as it did not do anything.
            pass(700)
            assertEquals(DeskPress.NONE, walk.press(t.hand!!), "nor is the next one there")
            until(3 * SECOND) { abs(walk.at.x - t.hand!!.x) >= 48 }
            assertNotNull(walk.out.value, "it is still there")
        }
    }

    @Test
    fun `nor on a window it has only just come up to`() = table(window = editor, sign = false) { t, walk ->
        until(MINUTE) { walk.out.value?.at?.y == 200f }
        pass(300)
        t.hand = walk.breast()
        assertEquals(DeskPress.NONE, walk.press(t.hand!!))
    }

    @Test
    fun `a press is for it once the pointer has come to it`() {
        for (still in listOf(false, true)) table(still = still) { t, walk ->
            until(2 * MINUTE) { walk.out.value?.low == 0f }
            pass(10 * SECOND)
            t.hand = walk.breast()
            assertEquals(DeskPress.SIGN, walk.press(t.hand!!))
        }
        table(window = editor, sign = false) { t, walk ->
            until(MINUTE) { walk.out.value?.at?.y == 200f }
            pass(700)
            t.hand = walk.breast(-10f)
            pass(200)
            t.hand = walk.breast()
            assertEquals(DeskPress.PET, walk.press(t.hand!!))
            pass(50)
            assertEquals(DeskPress.PET, walk.press(t.hand!!), "and once more")
        }
    }

    @Test
    fun `also while it walks`() = table(hand = BuddySpot(300f, 1000f)) { t, walk ->
        until(2 * MINUTE) { walk.out.value?.clip == BuddyClips.WALK }
        pass(SECOND)
        t.hand = walk.breast()
        assertEquals(DeskPress.SIGN, walk.press(t.hand!!))
    }

    @Test
    fun `where it has come to the pointer a press is not for it, and it makes way`() = table(window = editor, sign = false) { t, walk ->
        until(MINUTE) { walk.out.value?.at?.y == 200f }
        pass(5 * SECOND)
        until(30 * SECOND) { walk.out.value?.clip == BuddyClips.NOW }
        // A key moves the window with it to where the pointer rests.
        val hand = BuddySpot(walk.at.x + 300, 160f)
        t.hand = hand
        pass(SECOND)
        t.window = DeskBox(600f, 200f, 1600f, 800f)
        until(SECOND) { abs(walk.at.x - hand.x) < 10 }
        assertEquals(DeskPress.NONE, walk.press(hand))
        t.hand = hand.copy(x = hand.x + 3)
        assertEquals(DeskPress.NONE, walk.press(t.hand!!), "a hand that trembles")
        until(3 * SECOND) { abs(walk.at.x - hand.x) >= 44 }
        assertEquals(200f, walk.at.y, "on that window")
        // Now the pointer comes to it.
        pass(SECOND)
        t.hand = walk.breast()
        assertEquals(DeskPress.PET, walk.press(t.hand!!))
    }

    @Test
    fun `it makes way for a pointer that somebody has left on it`() {
        for (still in listOf(false, true)) table(still = still) { t, walk ->
            until(2 * MINUTE) { walk.out.value?.low == 0f }
            pass(10 * SECOND)
            val at = walk.at
            t.hand = walk.breast(6f)
            pass(4 * SECOND)
            assertEquals(at, walk.at, "somebody may want to press it")
            pass(4 * SECOND)
            assertEquals(48f, abs(walk.at.x - t.hand!!.x), 2f, "it is right beside that")
            pass(MINUTE)
            assertEquals(48f, abs(walk.at.x - t.hand!!.x), 2f, "and stays there")
        }
    }

    @Test
    fun `at the end of the edge it goes past the pointer for that`() = table(window = editor, sign = false) { t, walk ->
        // It lands right at the end, and stands there for a while first.
        until(MINUTE) { walk.out.value?.let { it.at.y == 200f && it.at.x == 1244f } == true }
        t.hand = walk.breast(-14f)
        pass(3 * SECOND)
        assertEquals(1244f, walk.at.x)
        until(6 * SECOND) { walk.at.x == 1182f }
    }

    @Test
    fun `it does not fly to a window from afar over a pointer that rests on its way, and walks on when that goes`() = table(window = editor, sign = false, hand = BuddySpot(1600f, 1000f)) { t, walk ->
        until(30 * SECOND) { walk.out.value?.at == BuddySpot(1648f, 1040f) }
        repeat(60) { pass(100); assertEquals(BuddySpot(1648f, 1040f), walk.at, "right beside that") }
        t.hand = BuddySpot(1000f, 500f)
        until(10 * SECOND) { walk.at.y < 1040f }
        assertEquals(1348f, walk.at.x, 4f, "from beside the window it goes up")
        until(SECOND) { walk.at.y == 200f }
    }

    @Test
    fun `however far it has walked by then it waits for that`() = table(window = DeskBox(100f, 200f, 700f, 800f), sign = false, hand = BuddySpot(900f, 1000f)) { t, walk ->
        until(60 * SECOND) { walk.out.value?.at == BuddySpot(948f, 1040f) }
        repeat(70) { pass(100); assertEquals(BuddySpot(948f, 1040f), walk.at) }
        t.hand = null
        until(10 * SECOND) { walk.at.y < 1040f }
        assertEquals(748f, walk.at.x, 4f)
    }

    @Test
    fun `where that stays there it goes home before long`() = table(window = editor, sign = false, hand = BuddySpot(1600f, 1000f)) { _, walk ->
        until(30 * SECOND) { walk.out.value?.at == BuddySpot(1648f, 1040f) }
        until(40 * SECOND) { walk.out.value.also { if (it != null) assertEquals(1040f, it.at.y) } == null }
    }

    @Test
    fun `a pointer that rests right beside the window does not keep it from going up`() = table(window = editor, sign = false, hand = BuddySpot(1340f, 1000f)) { _, walk ->
        until(40 * SECOND) { walk.out.value?.at?.y == 200f }
    }

    @Test
    fun `with its sign it goes to the side of the pointer where there is room`() = table(hand = BuddySpot(1845f, 1000f)) { _, walk ->
        until(2 * MINUTE) { walk.out.value != null }
        repeat(100) { pass(300); assertTrue(1845 - walk.at.x >= 47.9f, "${walk.at}") }
    }
}
