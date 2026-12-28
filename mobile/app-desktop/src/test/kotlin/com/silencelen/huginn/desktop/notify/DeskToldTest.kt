package com.silencelen.huginn.desktop.notify

import com.silencelen.huginn.data.Buddy
import com.silencelen.huginn.data.BuddyMood
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.BuddyView
import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.data.Watch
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
import com.silencelen.huginn.ui.DeskCalls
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

/** From what a session asks to what the buddy has over it, and from a press there to the answer: all of it together, without a window. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskToldTest {
    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }
    private fun asks(q: String, print: String, vararg o: String) = PanePrompt(q, o.mapIndexed { n, it -> PromptOption(n + 1, it) }, fingerprint = print)

    private open class Record : Notifier {
        val up = linkedMapOf<String, NotifyRequest>()
        override val name = "record"
        override val supportsActions get() = true
        override fun post(request: NotifyRequest) { up[request.key] = request }
        override fun withdraw(key: String) { up -= key }
    }

    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1000f, 800f))
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    /** The buddy, the notifier, the router and the nonces as Main has them, without a window. [looks]: so long this computer takes to say how its desktop looks. */
    private inner class All(scope: TestScope, looks: () -> Long) {
        var on: PanePrompt? = null
        val answered = mutableListOf<ActivationStep>()
        private val now = { scope.testScheduler.currentTime }
        val nonces = ActivationNonces(now = now)
        private val state0 = MutableStateFlow(BuddyState(available = true, sheet = sheet, view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = "idle", stroll = true)))))
        private val clock = BuddyClock().apply { nextAt = Long.MAX_VALUE }
        private val inside = BuddyWalk(now = now, chance = { 0.5f }, clock = clock).apply { home.value = BuddySpot(113f, 752f); ledge.value = BuddyLedge(381f, 1181f, 688f) }
        private val host = object : DeskHost {
            override val state = state0
            override suspend fun refresh() {}
            override suspend fun motion() {}
            override fun pet() {}
            override fun acted(id: Long) {}
            override fun longest(waiting: Set<String>) = waiting.maxOrNull()
            override fun letOut(may: Boolean) {}
        }
        private val desktop = object : Desktop {
            override suspend fun look(seat: Long?): DeskSight { delay(looks()); return DeskSight(screen, DeskBox(0f, 0f, 1000f, 760f)) }
            override fun pointer(screen: DeskScreen): BuddySpot? = null
            override suspend fun idle(): Long? = null
        }
        val buddy = DeskBuddy(scope.backgroundScope, host, inside, clock, DeskAble.YES, MutableStateFlow(true), MutableStateFlow(true), MutableStateFlow(false), now = now, desktop = desktop, thread = StandardTestDispatcher(scope.testScheduler), log = {}, stage = { awaitCancellation() })
        val ordinary = Record()
        val desk = DeskNotifier(ordinary, buddy.calls, MutableStateFlow(true), buddy.telling, nonces, beside = { it.run() })
        val router = NotifyRouter(scope.backgroundScope, { desk }, { delay(40); on }, { true }, { null }, nonces, now)
        init {
            buddy.onAnswer = { call, answer -> desk.link(call, answer)?.let { answered += Activations.resolve(it, nonces) } }
            scope.backgroundScope.launch { buddy.live() }
            scope.backgroundScope.launch { desk.live() }
        }
        fun digest(vararg s: Pair<String, String>) = router.onDigest(Watch(hash = "h", sessions = mapOf(*s)))
    }

    /** It tells what "x" asks, and has done so for [ms]. */
    private fun TestScope.told(w: All, prompt: PanePrompt, ms: Long): DeskCall {
        w.digest("x" to "running"); runCurrent()
        w.on = prompt
        w.digest("x" to "attention")
        while (w.buddy.tells.value == null) pass(10)
        pass(ms)
        return w.buddy.tells.value!!.call
    }

    @Test
    fun `a press on the bubbles that are still there never answers the next question`() {
        // At several moments, as it looks round every quarter of a second, and where this computer takes two seconds to say how its desktop looks.
        for (looks in listOf(0L, 2_000L)) for (phase in listOf(0L, 120L, 200L)) for (press in 0L..3_000L step 100L) for (next in listOf("May I delete the folder?", "May I list the folder?")) runTest {
            var slow = 0L
            val w = All(this) { slow }
            val shown = told(w, asks("May I list the folder?", "print-list", "Yes", "No"), 3_000 + phase)
            slow = looks
            // Answered in the terminal, and it asks the next thing at once.
            w.digest("x" to "running")
            pass(60)
            w.on = asks(next, "print-next", "Yes", "No")
            w.digest("x" to "attention")
            pass(41 + press)
            w.buddy.answers(shown)[0].press()
            assertEquals(listOf(), w.answered, "$press ms after \"$next\" was there")
        }
    }

    @Test
    fun `the next question has bubbles of its own, also where it is in the same words`() = runTest {
        val w = All(this) { 0 }
        told(w, asks("Do you want to proceed?", "print-ls", "Yes", "No"), 3_010)
        var gone = false
        w.digest("x" to "running"); pass(10)
        w.on = asks("Do you want to proceed?", "print-rm", "Yes", "No")
        w.digest("x" to "attention")
        repeat(300) { pass(10); gone = gone || w.buddy.tells.value == null }
        assertTrue(gone, "whoever was about to press sees that it is another one")
        w.buddy.answers(w.buddy.tells.value!!.call)[0].press()
        assertEquals(listOf<ActivationStep>(ActivationStep.Answer("x", 1, "print-rm")), w.answered)
    }

    @Test
    fun `it shows what the question is about, and has no yes to what it cannot show`() = runTest {
        val it = asks("Do you want to proceed?", "p", "Yes", "No").copy(bodyDigest = "d")
        fun TestScope.answers(prompt: PanePrompt): Pair<String, List<String>> {
            val w = All(this) { 0 }
            return told(w, prompt, 100).let { call -> call.about to w.buddy.answers(call).map { it.words } }
        }
        val said = "Bash command\nEmpty it\n\nrm -rf build\n\nDo you want to proceed?"
        assertEquals("Bash command\nEmpty it\n\nrm -rf build" to listOf("Yes", "No", "Later"), answers(it.copy(body = said)))
        assertEquals("Bash command\nEmpty it\n\nrm -rf build\n… and more" to listOf("Show me", "Later"), answers(it.copy(body = said, bodyCut = true)))
        assertEquals("" to listOf("Show me", "Later"), answers(it), "by a server that cannot say it")
    }

    @Test
    fun `a request that is over in two minutes is told of in that time though somebody else waits`() = runTest {
        val w = All(this) { 0 }
        told(w, asks("Shall I?", "p", "Yes"), 60_000)
        w.desk.post(NotifyRequest("share:1", "website asks to see your screen", "Its reason: to see the page", urgent = true, NavTarget(TargetKind.SESSIONS, "website"), ends = true))
        pass(5_000)
        assertEquals("website asks to see your screen" to listOf("x"), w.buddy.tells.value!!.let { t -> t.call.title to t.next.map { it.name } })
        w.desk.withdraw("share:1")
        pass(5_000)
        assertEquals("Shall I?", w.buddy.tells.value!!.call.words)
    }

    @Test
    fun `of many who ask at once each is read when its turn comes`() = runTest {
        val w = All(this) { 0 }
        backgroundScope.launch { w.desk.unread.collect { w.router.read(it) } }
        val all = listOf("a", "b", "c", "d", "e")
        w.digest(*all.map { it to "running" }.toTypedArray()); runCurrent()
        w.on = asks("Shall I?", "p", "Yes", "No")
        w.digest(*all.map { it to "attention" }.toTypedArray())
        pass(10_000)
        for (n in all.indices) {
            val call = w.buddy.tells.value!!.call
            assertEquals("Shall I?" to listOf("Yes", "No", "Later"), call.words to w.buddy.answers(call).map { it.words }, "$n: ${call.name}")
            w.buddy.answers(call)[0].press()
            pass(10_000)
        }
        assertEquals(all.toSet(), w.answered.map { (it as ActivationStep.Answer).session }.toSet())
    }

    @Test
    fun `a question that is being read while the app stands down is told of by somebody`() = runTest {
        val calls = DeskCalls { testScheduler.currentTime }
        val stands = MutableStateFlow(true)
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val ordinary = Record()
        val desk = DeskNotifier(ordinary, calls, stands, MutableStateFlow(null), nonces, beside = { it.run() })
        backgroundScope.launch { desk.live() }
        // As Main has it, with the core's tray there.
        val router = NotifyRouter(backgroundScope, { if (!stands.value) desk.leaves else desk }, { delay(800); asks("Shall I?", "p", "Yes") }, { true }, { null }, nonces, { testScheduler.currentTime })
        router.onDigest(Watch(hash = "1", sessions = mapOf("x" to "running")))
        router.onDigest(Watch(hash = "2", sessions = mapOf("x" to "attention")))
        pass(300)
        // Switched off, and the core has let go of what it had left to the app.
        stands.value = false
        pass(60 * 60_000)
        assertEquals(setOf("sess:x"), ordinary.up.keys)
    }

    @Test
    fun `an answer that did not get through leaves the question told of by somebody`() = runTest {
        val calls = DeskCalls { testScheduler.currentTime }
        val nonces = ActivationNonces(now = { testScheduler.currentTime })
        val desk = DeskNotifier(Record(), calls, MutableStateFlow(true), MutableStateFlow(true), nonces, beside = { it.run() })
        backgroundScope.launch { desk.live() }
        var away = false
        val router = NotifyRouter(backgroundScope, { desk }, { if (away) throw java.io.IOException("no route") else asks("Shall I?", "p", "Yes", "No") }, { true }, { null }, nonces, { testScheduler.currentTime })
        router.onDigest(Watch(hash = "1", sessions = mapOf("x" to "running")))
        router.onDigest(Watch(hash = "2", sessions = mapOf("x" to "attention")))
        pass(100)
        val call = calls.due().single()
        away = true
        assertEquals<ActivationStep>(ActivationStep.Answer("x", 1, "p"), Activations.resolve(desk.link(call, call.answers[0].id)!!, nonces))
        router.answered("x") // as answerFromActivation does when the call has failed
        pass(25_000)
        away = false
        router.onDigest(Watch(hash = "3", sessions = mapOf("x" to "attention")))
        pass(60_000)
        assertEquals(setOf("sess:x"), calls.keys)
    }
}
