package com.silencelen.huginn.desktop.desk

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddyLedge
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.Desktop
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SECOND = 1_000L
private const val MINUTE = 60 * SECOND

/** When the buddy may be on the desktop of this computer, and what a press on it does there, in virtual time and without a window. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskBuddyTest {
    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1000f, 800f))
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private fun feels(sign: Int? = null, stroll: Boolean = false) = BuddyState(
        available = true, sheet = sheet,
        view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = if (sign != null) "waiting" else "idle", sign = sign, stroll = stroll))),
    )

    private inner class World(scope: TestScope, able: DeskAble, private val shows: suspend () -> Unit) {
        val state = MutableStateFlow(feels(stroll = true))
        val may = MutableStateFlow(true)
        val elsewhere = MutableStateFlow(true)
        val still = MutableStateFlow(false)
        val opened = mutableListOf<String?>()
        val pets = mutableListOf<Long>()
        val words = mutableListOf<Boolean>()
        val shown = mutableListOf<String>()
        val said = mutableListOf<String>()
        val asked = mutableListOf<Long>()
        /** What this computer says when it is asked whether nothing is to move. */
        var stops: Boolean? = null
        val clock = BuddyClock().apply { nextAt = 0 }
        private val now = { scope.testScheduler.currentTime }
        val inside = BuddyWalk(now = now, chance = { 0.5f }, clock = clock).apply {
            home.value = BuddySpot(113f, 752f)
            ledge.value = BuddyLedge(381f, 1181f, 688f)
        }
        private val host = object : DeskHost {
            override val state = this@World.state
            override suspend fun refresh() {}
            override suspend fun motion() { asked += now(); stops?.let { still.value = it } }
            override fun pet() { pets += now() }
            override fun acted(id: Long) {}
            override fun longest(waiting: Set<String>) = waiting.maxOrNull()
            override fun letOut(may: Boolean) { words += may }
        }
        private val desktop = object : Desktop {
            override suspend fun look(seat: Long?) = DeskSight(screen, DeskBox(0f, 0f, 1000f, 760f))
            override fun pointer(screen: DeskScreen): BuddySpot? = null
            override suspend fun idle(): Long? = null
        }
        val buddy = DeskBuddy(
            scope.backgroundScope, host, inside, clock, able, may, elsewhere, still, now = now, desktop = desktop, thread = StandardTestDispatcher(scope.testScheduler),
            log = { said += it }, stage = { on -> shown += on.name; shows() },
        ).apply { onOpen = { opened += it } }
        val out get() = buddy.walk.out.value

        /** On its breast. */
        val spot get() = out!!.at.let { BuddySpot(it.x, it.y - 24) }
    }

    private fun world(able: DeskAble = DeskAble.YES, shows: suspend () -> Unit = { awaitCancellation() }, test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this, able, shows)
        backgroundScope.launch { w.buddy.live() }
        test(w)
    }

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    private fun TestScope.until(ms: Long, done: () -> Boolean) {
        val from = testScheduler.currentTime
        while (!done()) {
            check(testScheduler.currentTime - from < ms) { "not within $ms ms" }
            pass(10)
        }
    }

    @Test
    fun `it goes out while another program is in use, and is home at once when that is over`() = world { w ->
        until(21 * SECOND) { w.out != null }
        pass(20)
        assertTrue(w.buddy.outside.value)
        assertEquals(listOf("one"), w.shown)
        w.elsewhere.value = false
        pass(1)
        assertNull(w.out)
        assertFalse(w.buddy.outside.value)
        pass(10 * MINUTE)
        assertNull(w.out)
    }

    @Test
    fun `it does not where its person has not said yes, or something is against it`() = world { w ->
        w.may.value = false
        pass(10 * MINUTE)
        assertNull(w.out)
        w.may.value = true
        until(21 * SECOND) { w.out != null }
        w.may.value = false
        pass(1)
        assertNull(w.out)
    }

    @Test
    fun `it does not where the desktop is none for it`() {
        for (able in listOf(DeskAble.WAYLAND, DeskAble.NO)) world(able) { w ->
            pass(10 * MINUTE)
            assertNull(w.out)
            assertFalse(w.buddy.turn.value, "its walks are the window's")
        }
    }

    @Test
    fun `a walk that has begun in the window is walked to its end first, and then the desktop has its turn`() = world { w ->
        w.elsewhere.value = false
        val inside = backgroundScope.launch { w.inside.follow(w.state) }
        until(MINUTE) { w.inside.out.value != null }
        w.elsewhere.value = true
        pass(SECOND)
        assertFalse(w.buddy.turn.value)
        until(10 * MINUTE) { w.inside.out.value == null }
        pass(1)
        assertTrue(w.buddy.turn.value)
        inside.cancel()
        w.clock.nextAt = 0
        until(21 * SECOND) { w.out != null }
        assertTrue(w.buddy.turn.value, "and keeps it while it is out there")
        w.elsewhere.value = false
        pass(1)
        assertFalse(w.buddy.turn.value)
    }

    @Test
    fun `a press while something waits opens what the app says has waited longest, and is no pet`() = world { w ->
        w.state.value = feels(sign = 2)
        w.buddy.onDigest(Watch(sessions = mapOf("a" to "attention", "b" to "attention", "c" to "running", "d" to null)))
        until(2 * MINUTE) { w.out != null }
        pass(2 * SECOND)
        w.buddy.press(w.spot)
        assertEquals(listOf<String?>("b"), w.opened)
        assertEquals(emptyList(), w.pets)
        w.buddy.onDigest(Watch(sessions = mapOf("a" to "running")))
        until(MINUTE) { w.out == null }
    }

    @Test
    fun `else it is a pet, and opens nothing`() = world { w ->
        until(21 * SECOND) { w.out != null }
        pass(2 * SECOND)
        w.buddy.press(w.spot)
        assertEquals(1, w.pets.size)
        assertEquals(emptyList(), w.opened)
    }

    @Test
    fun `in its first moment there no press is for it, with neither button`() {
        for (sign in listOf(null, 2)) world { w ->
            w.state.value = feels(sign = sign, stroll = true)
            if (sign != null) w.buddy.onDigest(Watch(sessions = mapOf("a" to "attention")))
            until(2 * MINUTE) { w.out != null }
            pass(200)
            w.buddy.press(w.spot)
            w.buddy.openMenu(w.spot)
            pass(300)
            w.buddy.press(w.spot)
            assertEquals(emptyList(), w.pets)
            assertEquals(emptyList(), w.opened)
            assertNull(w.buddy.menu.value)
            assertFalse(w.buddy.walk.held)
        }
    }

    @Test
    fun `whether things are to move is asked before it goes, and every ten seconds while it is out`() = world { w ->
        w.clock.nextAt = Long.MAX_VALUE
        w.state.value = feels(sign = 1)
        w.buddy.onDigest(Watch(sessions = mapOf("a" to "attention")))
        pass(59 * SECOND)
        assertEquals(emptyList(), w.asked)
        until(2 * SECOND) { w.out != null }
        assertEquals(1, w.asked.size)
        pass(31 * SECOND)
        assertEquals(4, w.asked.size)
        // That is turned off while it is out.
        w.stops = true
        until(11 * SECOND) { w.out == null }
        val times = w.asked.size
        pass(9 * MINUTE)
        assertNull(w.out)
        assertEquals(times, w.asked.size, "at home it asks nothing")
    }

    @Test
    fun `where that was turned off since it asked last it does not stroll, and stands there with its sign`() = world { w ->
        w.stops = true
        pass(10 * MINUTE)
        assertEquals(emptyList(), w.shown, "not for a moment")
        assertEquals(1, w.asked.size)
        w.state.value = feels(sign = 1)
        w.buddy.onDigest(Watch(sessions = mapOf("a" to "attention")))
        until(2 * MINUTE) { w.out != null }
        val at = w.out
        assertEquals(0f, at!!.low)
        pass(MINUTE)
        assertEquals(at, w.out)
    }

    @Test
    fun `its menu opens huginn, sends it home, and keeps it off the desktop`() = world { w ->
        until(21 * SECOND) { w.out != null }
        pass(2 * SECOND)
        val at = w.spot
        // Pointed at a little beside its middle, they are round itself all the same.
        w.buddy.openMenu(BuddySpot(at.x + 9, at.y))
        assertEquals(BuddySpot(at.x, 760f), w.buddy.menu.value, "at its feet")
        pass(8 * MINUTE)
        assertNotNull(w.out, "it waits while that is open")
        assertEquals(listOf("Open Huginn", "Send it home", "Keep it off the desktop"), w.buddy.rows.map { it.words })
        w.buddy.rows[0].press()
        assertEquals(listOf<String?>(null), w.opened)
        w.buddy.rows[2].press()
        assertEquals(listOf(false), w.words)
        w.buddy.closeMenu()
        assertNull(w.buddy.menu.value)
        w.buddy.rows[1].press()
        until(2 * SECOND) { w.out == null }
    }

    @Test
    fun `a menu goes with it`() = world { w ->
        until(21 * SECOND) { w.out != null }
        pass(2 * SECOND)
        w.buddy.openMenu(w.spot)
        assertNotNull(w.buddy.menu.value)
        w.elsewhere.value = false
        pass(1)
        assertNull(w.buddy.menu.value)
        assertFalse(w.buddy.walk.held)
    }

    @Test
    fun `a computer that cannot show it is asked to again after an hour, and nothing else comes of that`() {
        for (wrong in listOf({ throw java.awt.HeadlessException() }, { throw UnsatisfiedLinkError("no such library") }, { throw NullPointerException() })) world(shows = { wrong() }) { w ->
            until(21 * SECOND) { w.shown.isNotEmpty() }
            pass(20)
            assertNull(w.out)
            assertFalse(w.buddy.turn.value)
            w.clock.nextAt = 0
            pass(10 * MINUTE)
            assertEquals(1, w.shown.size)
            assertEquals(1, w.said.size, "and that is written down, once: ${w.said}")
            until(51 * MINUTE) { w.shown.size == 2 }
            pass(MINUTE)
            assertEquals(2 to 2, w.shown.size to w.said.size)
            assertNull(w.out)
        }
    }

    @Test
    fun `where nothing is to move it does not stroll`() = world { w ->
        w.still.value = true
        pass(10 * MINUTE)
        assertNull(w.out)
    }

    @Test
    fun `it can go out on Windows and on X11, and not on Wayland, also not over an X server beside that`() {
        assertEquals(DeskAble.YES, DeskAble.of("Windows 11", emptyMap()))
        assertEquals(DeskAble.YES, DeskAble.of("Linux", mapOf("DISPLAY" to ":0")))
        assertEquals(DeskAble.YES, DeskAble.of("Linux", mapOf("DISPLAY" to ":0", "XDG_SESSION_TYPE" to "x11", "WAYLAND_DISPLAY" to "")))
        assertEquals(DeskAble.WAYLAND, DeskAble.of("Linux", mapOf("DISPLAY" to ":0", "WAYLAND_DISPLAY" to "wayland-0")))
        assertEquals(DeskAble.WAYLAND, DeskAble.of("Linux", mapOf("DISPLAY" to ":0", "XDG_SESSION_TYPE" to "wayland")))
        assertEquals(DeskAble.NO, DeskAble.of("Linux", emptyMap()))
        assertEquals(DeskAble.NO, DeskAble.of("Mac OS X", mapOf("DISPLAY" to ":0")))
    }
}
