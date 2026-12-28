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
import com.silencelen.huginn.ui.DeskAnswer
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskCalls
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

/** The buddy on the desktop of this computer with something to tell there, in virtual time and without a window. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskBuddyTellsTest {
    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1000f, 800f))
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )
    private fun feels(sign: Int? = null) = BuddyState(
        available = true, sheet = sheet, view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = if (sign != null) "waiting" else "idle", sign = sign, stroll = true))),
    )

    private inner class World(scope: TestScope, able: DeskAble) {
        val state = MutableStateFlow(feels())
        val may = MutableStateFlow(true)
        /** Another program is in use, and not huginn's own window. */
        val elsewhere = MutableStateFlow(true)
        val answered = mutableListOf<String>()
        val opened = mutableListOf<String?>()
        val pets = mutableListOf<Long>()
        val clock = BuddyClock().apply { nextAt = Long.MAX_VALUE }
        private val now = { scope.testScheduler.currentTime }
        val inside = BuddyWalk(now = now, chance = { 0.5f }, clock = clock).apply { home.value = BuddySpot(113f, 752f); ledge.value = BuddyLedge(381f, 1181f, 688f) }
        private val host = object : DeskHost {
            override val state = this@World.state
            override suspend fun refresh() {}
            override suspend fun motion() {}
            override fun pet() { pets += now() }
            override fun acted(id: Long) {}
            override fun longest(waiting: Set<String>) = waiting.maxOrNull()
            override fun letOut(may: Boolean) {}
            override fun calls() { called++ }
        }
        var called = 0

        /** So long ago somebody was last there. */
        var gone: Long? = null
        private val desktop = object : Desktop {
            override suspend fun look(seat: Long?) = DeskSight(screen, DeskBox(0f, 0f, 1000f, 760f), quiet = !elsewhere.value || gone != null, ours = !elsewhere.value && gone == null, nobody = gone)
            override fun pointer(screen: DeskScreen): BuddySpot? = null
            override suspend fun idle(): Long? = gone
        }
        val buddy = DeskBuddy(
            scope.backgroundScope, host, inside, clock, able, may, elsewhere, MutableStateFlow(false), now = now, desktop = desktop, thread = StandardTestDispatcher(scope.testScheduler), log = {}, stage = { awaitCancellation() },
        ).apply {
            onOpen = { opened += it }
            onAnswer = { call, answer -> answered += "${call.key} ${answer ?: "open"}"; calls.over(call.of) }
        }
        val out get() = buddy.walk.out.value
        fun asks(name: String, vararg answers: String) = buddy.calls.post(DeskCall("sess:$name", "$name needs you", "Shall I?", asks = true, answers = answers.map { DeskAnswer("a:$it", it) }, name = name))
        fun news(chat: String) = buddy.calls.post(DeskCall("chat:$chat", chat, "It has answered.", asks = false))
    }

    private fun world(able: DeskAble = DeskAble.YES, test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this, able)
        backgroundScope.launch { w.buddy.live() }
        runCurrent()
        test(w)
    }
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private fun TestScope.until(ms: Long, done: () -> Boolean) {
        val from = testScheduler.currentTime
        while (!done()) { check(testScheduler.currentTime - from < ms) { "not within $ms ms" }; pass(10) }
    }

    @Test
    fun `it comes at once and tells it, whichever program is in use`() {
        for (other in listOf(true, false)) world { w ->
            w.elsewhere.value = other
            pass(SECOND)
            assertEquals(null to other, w.buddy.telling.value to w.buddy.turn.value)
            w.asks("website", "Yes", "No")
            until(5 * SECOND) { w.buddy.tells.value != null }
            assertEquals(true, w.buddy.telling.value)
            assertTrue(w.buddy.turn.value)
            assertEquals(listOf("Yes", "No", "Later"), w.buddy.answers(w.buddy.tells.value!!.call).map { it.words })
            pass(MINUTE)
            assertNotNull(w.buddy.tells.value, "there is time to answer")
            w.buddy.answers(w.buddy.tells.value!!.call)[1].press()
            assertEquals(listOf("sess:website a:No"), w.answered)
            until(3 * SECOND) { w.out == null }
            pass(SECOND)
            // It went down, and was not gone at once.
            assertEquals(null to other, w.buddy.telling.value to w.buddy.turn.value)
        }
    }

    @Test
    fun `it goes down behind the edge again also where huginn's own window is in front`() = world { w ->
        w.elsewhere.value = false
        w.asks("website")
        until(5 * SECOND) { w.buddy.tells.value != null }
        w.buddy.calls.over(listOf("sess:website"))
        val low = mutableListOf<Float>()
        until(3 * SECOND) { w.out?.let { low += it.low }; w.out == null }
        assertTrue(low.count { it > 10f } > 3, "$low")
    }

    @Test
    fun `a press on it opens what it tells and is no pet, and what can be said is what there is to say`() = world { w ->
        w.asks("website")
        until(5 * SECOND) { w.buddy.tells.value != null }
        pass(SECOND)
        assertEquals(listOf("Show me", "Later"), w.buddy.answers(w.buddy.tells.value!!.call).map { it.words })
        w.buddy.press(w.out!!.at.let { BuddySpot(it.x, it.y - 24) })
        assertEquals(listOf("sess:website open") to 0, w.answered to w.pets.size)
        assertEquals(emptyList(), w.opened)
        w.news("rome")
        until(5 * SECOND) { w.buddy.tells.value?.call?.key == "chat:rome" }
        assertEquals(listOf("Show me"), w.buddy.answers(w.buddy.tells.value!!.call).map { it.words })
        until(MINUTE) { w.out == null }
        assertEquals(emptySet(), w.buddy.calls.keys)
    }

    @Test
    fun `later is later, and until then it does not come for them with its sign either`() = world { w ->
        w.state.value = feels(sign = 1)
        w.buddy.onDigest(Watch(sessions = mapOf("website" to "attention")))
        w.asks("website")
        until(5 * SECOND) { w.buddy.tells.value != null }
        w.buddy.answers(w.buddy.tells.value!!.call).last().press()
        until(3 * SECOND) { w.out == null }
        val from = testScheduler.currentTime
        until(DeskCalls.LATER_MS + 5 * SECOND) { w.out != null }
        assertTrue(testScheduler.currentTime - from > DeskCalls.LATER_MS - 5 * SECOND, "after ${testScheduler.currentTime - from}")
        until(5 * SECOND) { w.buddy.tells.value != null }
    }

    @Test
    fun `for one of whom it has nothing to tell it comes with its sign as before`() = world { w ->
        w.state.value = feels(sign = 1)
        w.buddy.onDigest(Watch(sessions = mapOf("website" to "attention")))
        pass(55 * SECOND)
        assertNull(w.out)
        until(30 * SECOND) { w.out != null }
        pass(5 * SECOND)
        assertNull(w.buddy.tells.value)
    }

    @Test
    fun `it is called home from its walk in the window for that`() = world { w ->
        w.elsewhere.value = false
        w.clock.nextAt = 0
        backgroundScope.launch { w.inside.follow(w.state) }
        until(MINUTE) { w.inside.out.value != null }
        pass(3 * SECOND)
        w.asks("website")
        until(15 * SECOND) { w.buddy.tells.value != null }
        assertNull(w.inside.out.value, "there is one of it")
    }

    @Test
    fun `where it may not come, or cannot, it says so at once`() {
        for (able in listOf(DeskAble.NO, DeskAble.WAYLAND)) world(able) { w -> w.asks("website"); pass(1); assertEquals(false, w.buddy.telling.value) }
        world { w ->
            w.asks("website")
            until(5 * SECOND) { w.buddy.tells.value != null }
            w.may.value = false
            pass(1)
            assertEquals(false, w.buddy.telling.value)
            assertNull(w.out)
            assertNull(w.buddy.tells.value)
            w.may.value = true
            until(5 * SECOND) { w.buddy.tells.value != null }
        }
    }

    @Test
    fun `while its own bubbles are open what it tells is out of the way, and comes back after that`() = world { w ->
        w.asks("website", "Yes")
        until(5 * SECOND) { w.buddy.tells.value != null }
        pass(SECOND)
        w.buddy.openMenu(w.out!!.at.let { BuddySpot(it.x, it.y - 24) })
        assertNotNull(w.buddy.menu.value)
        assertNull(w.buddy.tells.value)
        w.buddy.closeMenu()
        assertNotNull(w.buddy.tells.value)
        // Sent home it is quiet for an hour. That is a quarter of an hour in which nobody has to hear of them, and then it says that it cannot come.
        w.buddy.rows[1].press()
        until(3 * SECOND) { w.out == null }
        pass(SECOND)
        assertEquals(null to setOf("sess:website"), w.buddy.telling.value to w.buddy.calls.keys)
        pass(DeskCalls.LATER_MS)
        assertEquals(false to null, w.buddy.telling.value to w.out)
        assertFalse(w.buddy.outside.value)
    }

    @Test
    fun `it calls through the app, and to whoever comes back it shows a paper that has been put away once somebody has chosen`() = world { w ->
        w.asks("website", "Yes", "No")
        until(5 * SECOND) { w.buddy.tells.value != null }
        assertEquals(1, w.called)
        w.buddy.calls.over(listOf("sess:website"))
        until(3 * SECOND) { w.out == null }
        assertFalse(w.buddy.keeps.value)
        w.gone = 30 * MINUTE
        w.asks("photos", "Yes")
        w.news("rome")
        w.news("oslo")
        pass(10 * SECOND)
        assertEquals(false to true, w.buddy.telling.value to w.buddy.keeps.value)
        // Where it may not go there it keeps nothing back.
        w.may.value = false
        pass(SECOND)
        assertFalse(w.buddy.keeps.value)
        w.may.value = true
        pass(SECOND)
        assertTrue(w.buddy.keeps.value)
        w.gone = null
        until(30 * SECOND) { w.buddy.tells.value != null }
        assertFalse(w.buddy.keeps.value)
        assertEquals(listOf("sess:photos", "chat:rome", "chat:oslo"), w.buddy.tells.value!!.paper.map { it.key })
        assertEquals(2, w.called)
        pass(SECOND)
        w.buddy.walk.choose("chat:oslo")
        until(3 * SECOND) { w.buddy.tells.value?.call?.key == "chat:oslo" }
        assertEquals(listOf(), w.buddy.tells.value!!.paper)
        assertEquals(setOf("sess:photos", "chat:oslo"), w.buddy.calls.keys)
        assertEquals(listOf(), w.answered)
    }
}
