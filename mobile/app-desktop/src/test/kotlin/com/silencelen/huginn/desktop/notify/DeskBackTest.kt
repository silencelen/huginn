package com.silencelen.huginn.desktop.notify

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.data.Watch
import com.silencelen.huginn.data.WatchHeadroom
import com.silencelen.huginn.desktop.desk.DeskAble
import com.silencelen.huginn.desktop.desk.DeskBuddy
import com.silencelen.huginn.desktop.desk.DeskHost
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyClock
import com.silencelen.huginn.ui.BuddyLedge
import com.silencelen.huginn.ui.BuddySpot
import com.silencelen.huginn.ui.BuddyWalk
import com.silencelen.huginn.ui.DeskBox
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.Desktop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first

/** Buddy, notifier and router together, where somebody goes away and comes back, and where the server takes its time. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskBackTest {
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private fun asks(q: String, print: String, vararg o: String) = PanePrompt(q, o.mapIndexed { n, it -> PromptOption(n + 1, it) }, fingerprint = print)

    private inner class Record : Notifier {
        val did = mutableListOf<String>()
        override val name = "record"
        override val supportsActions get() = true
        override fun post(request: NotifyRequest) { did += "+${request.key} (${request.title})" }
        override fun withdraw(key: String) { did += "-$key" }
    }

    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1000f, 800f))
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    private inner class All(val scope: TestScope) {
        var ask: suspend (String) -> PanePrompt? = { delay(40); asks("Shall I go on in $it?", "print of $it", "Yes", "No") }
        /** So long ago somebody was last there, and so long the server takes to say how the buddy feels. */
        var gone: Long? = null
        var hand: BuddySpot? = BuddySpot(300f, 300f)
        val opened = mutableListOf<String?>()
        var takes = 0L
        val called = mutableListOf<Long>()
        val answered = mutableListOf<ActivationStep>()
        private val now = { scope.testScheduler.currentTime }
        val nonces = ActivationNonces(now = now)
        private val state0 = MutableStateFlow(BuddyState(available = true, sheet = sheet, peek = sheet.copy(key = "p"), view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = "waiting", sign = 1)))))
        private val clock = BuddyClock().apply { nextAt = Long.MAX_VALUE }
        private val inside = BuddyWalk(now = now, chance = { 0.5f }, clock = clock).apply { home.value = BuddySpot(113f, 752f); ledge.value = BuddyLedge(381f, 1181f, 688f) }
        private val host = object : DeskHost {
            override val state = state0
            override suspend fun refresh() { delay(takes) }
            override suspend fun motion() {}
            override fun pet() {}
            override fun acted(id: Long) {}
            override fun longest(waiting: Set<String>) = waiting.maxOrNull()
            override fun letOut(may: Boolean) {}
            override fun calls() { called += now() }
        }
        private val desktop = object : Desktop {
            override suspend fun look(seat: Long?) = DeskSight(screen, DeskBox(0f, 0f, 1000f, 760f), quiet = gone != null, nobody = gone)
            override fun pointer(screen: DeskScreen): BuddySpot? = hand
            override suspend fun idle(): Long? = gone ?: 0
        }
        val buddy = DeskBuddy(scope.backgroundScope, host, inside, clock, DeskAble.YES, MutableStateFlow(true), MutableStateFlow(true), MutableStateFlow(false), now = now, wall = now, desktop = desktop, thread = StandardTestDispatcher(scope.testScheduler), log = {}, stage = { awaitCancellation() })
        val ordinary = Record()
        val desk = DeskNotifier(ordinary, buddy.calls, MutableStateFlow(true), buddy.telling, nonces, buddy.keeps, beside = { it.run() })
        val router = NotifyRouter(scope.backgroundScope, { desk }, { ask(it) }, { true }, { null }, nonces, now)
        val of = mutableMapOf<String, String>()
        init {
            buddy.onOpen = { opened += it }
            buddy.onAnswer = { call, answer -> desk.link(call, answer)?.let { answered += Activations.resolve(it, nonces) } }
            scope.backgroundScope.launch { buddy.live() }
            scope.backgroundScope.launch { desk.live() }
            scope.backgroundScope.launch { desk.unread.collect { router.read(it) } }
            scope.backgroundScope.launch { desk.looksAgain(router::looksAgain) }
        }
        fun digest(vararg s: Pair<String, String>, limit: List<String> = emptyList()) { of += s; router.onDigest(Watch(hash = "h", sessions = of.toMap(), headroom = WatchHeadroom(stalled = limit))) }
        fun news(chat: String) = desk.post(router.stamped(desk, NotifyRequest("chat:$chat", chat, "huginn has answered", urgent = false, NavTarget(TargetKind.CHATS, chat))))
        val eyes get() = buddy.walk.out.value?.peeks == true && buddy.tells.value == null
    }
    private fun TestScope.until(ms: Long, done: () -> Boolean) {
        val from = testScheduler.currentTime
        while (!done()) { check(testScheduler.currentTime - from < ms) { "not within $ms ms" }; pass(10) }
    }

    @Test
    fun `what has been kept for whoever is back is on the paper, however long the server takes`() {
        for (takes in listOf(0L, 200L, 390L, 450L, 700L, 2_000L)) runTest {
            val w = All(this)
            w.digest("website" to "running", "photos" to "running"); pass(100)
            w.gone = 10 * 60_000L
            w.digest("website" to "attention"); pass(1_000)
            w.digest("photos" to "attention"); pass(1_000)
            for (n in 1..3) w.news("chat$n")
            repeat(20) { pass(60_000); w.gone = w.gone!! + 60_000 }
            w.ordinary.did.clear()
            w.takes = takes
            w.gone = null
            until(30_000) { w.buddy.tells.value != null }
            pass(1_000)
            assertEquals(5 to listOf(), w.buddy.tells.value!!.paper.size to w.ordinary.did.filter { it.startsWith("+") }, "$takes ms")
        }
    }

    @Test
    fun `a chat that is done and two questions, all at once as the computer wakes, are on one paper`() {
        for (reads in listOf(60L, 150L, 300L)) for (takes in listOf(40L, 120L, 250L)) runTest {
            val w = All(this)
            w.digest("website" to "running", "photos" to "running"); pass(100)
            w.gone = 30 * 60_000L
            w.news("early"); pass(60_000)
            w.desk.withdraw("chat:early")
            w.gone = null
            w.takes = takes
            w.ask = { delay(if (it == "website") reads else reads + 80); asks("Shall I go on in $it?", "print of $it", "Yes", "No") }
            w.news("rome")
            w.digest("website" to "attention", "photos" to "attention")
            until(10_000) { w.buddy.tells.value?.paper.orEmpty().size == 3 }
        }
    }

    @Test
    fun `it calls once for a question, also where that is read only as its turn comes`() {
        // Six at the same moment, and each is answered after a while.
        runTest {
            val w = All(this)
            val six = listOf("a", "b", "c", "d", "e", "f")
            w.digest(*six.map { it to "running" }.toTypedArray()); pass(100)
            w.digest(*six.map { it to "attention" }.toTypedArray())
            for (n in six) {
                until(10_000) { w.buddy.tells.value != null }
                pass(20_000)
                val name = w.buddy.tells.value!!.call.name
                assertTrue(w.buddy.tells.value!!.call.answers.isNotEmpty(), name)
                w.digest(name to "running")
                until(10_000) { w.buddy.tells.value?.call?.name != name }
            }
            assertEquals(1, w.called.size, "${w.called}")
        }
        // Only its eyes are there, and one of them is answered elsewhere.
        runTest {
            val w = All(this)
            val five = listOf("a", "b", "c", "d", "e")
            w.digest(*five.map { it to "running" }.toTypedArray()); pass(100)
            w.digest(*five.map { it to "attention" }.toTypedArray())
            until(10_000) { w.buddy.tells.value != null }
            until(120_000) { w.eyes }
            w.digest(w.buddy.calls.due().first().name to "running")
            pass(30_000)
            assertEquals(1 to true, w.called.size to w.eyes)
        }
        // Nobody could say what it was at first.
        runTest {
            val w = All(this)
            w.digest("a" to "running"); pass(100)
            val can = w.ask
            w.ask = { null }
            w.digest("a" to "attention")
            until(10_000) { w.buddy.tells.value != null }
            assertEquals(listOf(), w.buddy.tells.value!!.call.answers)
            w.ask = can
            pass(40_000)
            assertEquals(2, w.buddy.tells.value!!.call.answers.size)
            assertEquals(1, w.called.size)
        }
        // With a clock in it.
        runTest {
            val w = All(this)
            var n = 0
            w.ask = { n++; asks("Shall I go on? $n s", "print $n", "Yes", "No") }
            w.digest("a" to "running"); pass(100)
            w.digest("a" to "attention")
            until(10_000) { w.buddy.tells.value != null }
            until(120_000) { w.eyes }
            pass(60 * 60_000)
            assertEquals(1 to true, w.called.size to w.eyes)
        }
    }

    @Test
    fun `the next question of the same session is called for, whether the digests have had it as something else in between or not`() {
        // Its first one is answered somewhere else, and nobody has been told of that.
        runTest {
            val w = All(this)
            w.digest("a" to "running"); pass(100)
            w.digest("a" to "attention")
            until(10_000) { w.buddy.tells.value != null }
            until(120_000) { w.eyes }
            w.ask = { delay(40); asks("May I delete all of the pictures?", "print two", "Yes, all", "No") }
            until(15_000) { w.buddy.tells.value?.call?.words == "May I delete all of the pictures?" }
            assertEquals(2, w.called.size)
        }
        // Nobody could say what the first one was, and an hour later there is another one.
        runTest {
            val w = All(this)
            w.digest("a" to "running"); pass(100)
            w.ask = { null }
            w.digest("a" to "attention")
            until(10_000) { w.buddy.tells.value != null }
            until(120_000) { w.eyes }
            pass(60 * 60_000)
            w.ask = { delay(40); asks("May I delete all of the pictures?", "print two", "Yes, all", "No") }
            until(15_000) { w.buddy.tells.value?.call?.answers.orEmpty().size == 2 }
            assertEquals(2, w.called.size)
        }
    }

    @Test
    fun `a session that asks is told of also where its limit was put off a moment before`() = runTest {
        val w = All(this)
        w.digest("a" to "running", "b" to "running"); pass(100)
        w.digest("b" to "attention"); pass(3_000)
        w.digest("b" to "attention", limit = listOf("a")); pass(500)
        until(10_000) { w.buddy.tells.value != null }
        assertEquals(setOf("sess:a", "sess:b"), w.buddy.calls.keys)
        w.buddy.answers(w.buddy.tells.value!!.call).last().press()
        pass(20_000)
        assertEquals(null, w.buddy.tells.value)
        w.digest("a" to "attention", limit = listOf("a"))
        until(5_000) { w.buddy.tells.value?.call?.asks == true }
        assertEquals("a" to 2, w.buddy.tells.value!!.call.name to w.called.size)
    }

    @Test
    fun `a session that seems to go on for a moment and asks the very same is not called for again`() = runTest {
        val w = All(this)
        w.digest("a" to "running"); pass(100)
        w.digest("a" to "attention")
        until(10_000) { w.buddy.tells.value != null }
        for (n in 1..10) {
            pass(20_000)
            w.digest("a" to "running"); pass(2_000)
            w.digest("a" to "attention"); pass(1_000)
        }
        assertEquals(setOf("sess:a") to 1, w.buddy.calls.keys to w.called.size)
        // Put off it stays so.
        w.buddy.walk.later()
        pass(20_000)
        w.digest("a" to "running"); pass(2_000)
        w.digest("a" to "attention"); pass(60_000)
        assertEquals(null to 1, w.buddy.walk.out.value to w.called.size)
        // But some time after it was over it is asked anew.
        w.digest("a" to "running"); pass(40_000)
        w.digest("a" to "attention")
        until(10_000) { w.buddy.tells.value != null }
        assertEquals(2, w.called.size)
    }

    @Test
    fun `a question that takes the place of one nobody could read has only its own answers`() = runTest {
        val w = All(this)
        fun asks(body: String, print: String?) = w.desk.post(
            w.router.stamped(w.desk, NotifyRequest("sess:a", "a needs you", body, urgent = true, NavTarget(TargetKind.SESSIONS, "a"), options = if (print == null) listOf() else listOf(AnswerOption(1, "Yes"), AnswerOption(2, "No")), fingerprint = print),
                if (print == null) ActivationNonces.Grant.Notice else ActivationNonces.Grant.Answer("a", print, setOf(1, 2))),
        )
        fun now() = w.buddy.calls.due().single()
        asks("Shall I go on?", "one")
        val first = now()
        asks("It waits for you", null)
        val between = now()
        asks("May I delete all of it?", "two")
        assertEquals(listOf(2, 0, 2), listOf(first, between, now()).map { it.answers.size })
        // The bubbles of the first one may still be there.
        w.buddy.answers(first)[0].press()
        pass(100)
        assertEquals(listOf<ActivationStep>(), w.answered.filterIsInstance<ActivationStep.Answer>())
        w.buddy.answers(now())[0].press()
        pass(100)
        assertEquals(listOf("two"), w.answered.filterIsInstance<ActivationStep.Answer>().map { it.fingerprint })
    }

    @Test
    fun `a press on its eyes opens nothing`() = runTest {
        for (ms in 0L..700L step 100) {
            val w = All(this)
            w.digest("website" to "running", "photos" to "running"); pass(100)
            w.digest("website" to "attention"); w.buddy.onDigest(Watch(hash = "h", sessions = w.of.toMap()))
            until(10_000) { w.buddy.tells.value != null }
            until(120_000) { w.eyes }
            pass(60_000)
            w.hand = w.buddy.walk.out.value!!.at.let { it.copy(y = it.y - 24) }
            pass(ms)
            w.buddy.press(w.hand!!)
            pass(3_000)
            assertEquals(listOf<String?>() to listOf<ActivationStep>(), w.opened.toList() to w.answered.toList(), "$ms ms after the pointer")
            assertEquals("website", w.buddy.tells.value?.call?.name)
        }
    }

    @Test
    fun `on a paper with news alone there is nothing to put off`() = runTest {
        val w = All(this)
        w.gone = 30 * 60_000L
        w.news("rome"); w.news("oslo"); pass(60_000)
        w.gone = null
        until(10_000) { w.buddy.tells.value?.paper.orEmpty().size == 2 }
        val told = w.buddy.answers(w.buddy.tells.value!!.paper)
        assertEquals(listOf("Got it"), told.map { it.words })
        told[0].press()
        until(5_000) { w.buddy.walk.out.value == null }
        assertEquals(setOf(), w.buddy.calls.keys)
        assertEquals(listOf("Later"), w.buddy.answers(listOf(DeskCall("a", "a", "Shall I?", asks = true), DeskCall("b", "b", "Done.", asks = false))).map { it.words })
    }
}
