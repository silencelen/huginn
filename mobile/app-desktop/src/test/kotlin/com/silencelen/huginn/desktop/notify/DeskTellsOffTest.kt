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
import com.silencelen.huginn.ui.DeskScreen
import com.silencelen.huginn.ui.DeskSight
import com.silencelen.huginn.ui.DeskWalk
import com.silencelen.huginn.ui.Desktop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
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

/**
 * "Tells you who waits", switched while there is something to tell. Off, the buddy is silent at once and one ordinary notification says it.
 * On again, the buddy has that back. Whoever waits is told of by one of the two, and never by both.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskTellsOffTest {
    private fun asks(q: String, print: String, vararg o: String) = PanePrompt(q, o.mapIndexed { n, it -> PromptOption(n + 1, it) }, fingerprint = print)

    private class Record : Notifier {
        val up = linkedMapOf<String, NotifyRequest>()
        val did = mutableListOf<String>()
        override val name = "record"
        override val supportsActions get() = true
        override fun post(request: NotifyRequest) { up[request.key] = request; did += "+${request.key}" }
        override fun withdraw(key: String) { if (up.remove(key) != null) did += "-$key" }
    }

    private val screen = DeskScreen("one", DeskBox(0f, 0f, 1000f, 800f))
    private val sheet = BuddySheet(
        key = "k", size = 32, palette = mapOf("b" to "#445566"), frames = listOf(List(32) { "b".repeat(32) }),
        clips = mapOf(BuddyClips.NOW to listOf(listOf(0.0, 500.0)), BuddyClips.WALK to listOf(listOf(0.0, 240.0), listOf(0.0, 240.0))),
    )

    /** The buddy, the notifier and the router as Main has them, without a window. [front]: huginn's own window is the one in use, as it is for whoever is at that switch. */
    private inner class All(private val scope: TestScope, front: Boolean = true) {
        val on = mutableMapOf<String, PanePrompt>()
        val elsewhere = MutableStateFlow(!front)
        /** What somebody has said, and what comes of that a moment later, once huginn core has been told. */
        val wanted = MutableStateFlow(true)
        val stands = MutableStateFlow(true)
        var gone: Long? = null
        val called = mutableListOf<Long>()
        val answered = mutableListOf<ActivationStep>()
        private val now = { scope.testScheduler.currentTime }
        val nonces = ActivationNonces(now = now)
        private val state0 = MutableStateFlow(
            BuddyState(available = true, sheet = sheet, peek = sheet.copy(key = "p"), view = BuddyView(family = "f", hatched = true, buddy = Buddy("Skaii", 1, "grown", mood = BuddyMood(pose = "waiting", sign = 1)))),
        )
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
            override fun calls() { called += now() }
        }
        private val desktop = object : Desktop {
            override suspend fun look(seat: Long?) = DeskSight(screen, DeskBox(0f, 0f, 1000f, 760f), quiet = !elsewhere.value || gone != null, ours = !elsewhere.value && gone == null, nobody = gone)
            override fun pointer(screen: DeskScreen): BuddySpot? = BuddySpot(300f, 300f)
            override suspend fun idle(): Long? = gone ?: 0
        }
        val buddy = DeskBuddy(
            scope.backgroundScope, host, inside, clock, DeskAble.YES, MutableStateFlow(true), elsewhere, MutableStateFlow(false),
            now = now, wall = now, desktop = desktop, thread = StandardTestDispatcher(scope.testScheduler), log = {}, stage = { awaitCancellation() }, wanted = wanted, stands = stands,
        )
        val ordinary = Record()
        val desk = DeskNotifier(ordinary, buddy.calls, stands, buddy.telling, nonces, buddy.keeps, beside = { it.run() })
        val router = NotifyRouter(scope.backgroundScope, { desk }, { delay(40); on[it] }, { true }, { null }, nonces, now)
        private val of = mutableMapOf<String, String>()
        init {
            buddy.onAnswer = { call, answer -> desk.link(call, answer)?.let { answered += Activations.resolve(it, nonces) } }
            scope.backgroundScope.launch { buddy.live() }
            scope.backgroundScope.launch { desk.live() }
            scope.backgroundScope.launch { desk.unread.collect { router.read(it) } }
            scope.backgroundScope.launch { desk.looksAgain(router::looksAgain) }
        }
        fun digest(vararg s: Pair<String, String>) { of += s; Watch(hash = "h", sessions = of.toMap()).let { router.onDigest(it); buddy.onDigest(it) } }

        /** [who] asks this, and nothing that is told of it is over. */
        fun waits(who: String, what: String = "May I list the folder?") { on[who] = asks(what, "print of $what", "Yes", "No"); digest(who to "attention") }

        fun switch(on: Boolean, after: Long = 0) {
            wanted.value = on
            if (after == 0L) stands.value = on else scope.backgroundScope.launch { delay(after); stands.value = on }
        }

        /** Whose session the ordinary notifications are about, each as often as it is in one. */
        val noticed: List<String> get() = ordinary.up.values.flatMap { if (it.key == DeskNotifier.ALL) it.body.split(", ") else listOf(it.target.id) }.sorted()
        val told: List<String> get() = buddy.tells.value?.let { t -> (t.paper.ifEmpty { listOf(t.call) + t.next }).map { it.name }.sorted() }.orEmpty()
        val silent get() = buddy.tells.value == null && buddy.walk.out.value == null
    }

    private fun TestScope.pass(w: All, ms: Long) {
        val end = testScheduler.currentTime + ms
        while (testScheduler.currentTime < end) {
            advanceTimeBy(minOf(10, end - testScheduler.currentTime)); runCurrent()
            assertTrue(w.told.none { it in w.noticed }, "both say it at ${testScheduler.currentTime}: ${w.told} and ${w.noticed}")
        }
    }
    private fun TestScope.until(w: All, ms: Long, done: () -> Boolean) {
        val from = testScheduler.currentTime
        while (!done()) { check(testScheduler.currentTime - from < ms) { "not within $ms ms" }; pass(w, 10) }
    }
    private fun starts(front: Boolean = true, test: suspend TestScope.(All) -> Unit) = runTest {
        val w = All(this, front)
        w.digest("website" to "running", "photos" to "running")
        pass(w, 100)
        test(w)
    }

    @Test
    fun `off while it tells a question it is gone at once, and one notification says it for as long as that waits`() {
        for (front in listOf(true, false)) starts(front) { w ->
            w.waits("website")
            until(w, 10_000) { w.told == listOf("website") }
            pass(w, 3_000)
            assertEquals(listOf(), w.noticed)
            w.switch(false)
            pass(w, 10)
            assertTrue(w.silent, "front $front: ${w.buddy.walk.out.value}")
            pass(w, DeskNotifier.SETTLE_MS + 10)
            repeat(10) { assertEquals(listOf("website") to true, w.noticed to w.silent, "front $front, minute $it"); pass(w, 60_000) }
            assertEquals(listOf("+sess:website") to 1, w.ordinary.did to w.called.size)
            w.digest("website" to "running")
            pass(w, 1_000)
            assertEquals(listOf(), w.noticed)
        }
    }

    @Test
    fun `off it takes its paper with it, and its eyes, and one notification is about all who wait`() {
        for (eyes in listOf(false, true)) starts(front = false) { w ->
            w.gone = 10 * 60_000L
            w.waits("website"); pass(w, 1_000)
            w.waits("photos"); pass(w, 1_000)
            repeat(20) { pass(w, 60_000); w.gone = w.gone!! + 60_000 }
            w.gone = null
            until(w, 30_000) { w.told.size == 2 && w.buddy.tells.value!!.paper.size == 2 }
            if (eyes) until(w, 5 * 60_000) { w.buddy.tells.value == null && w.buddy.walk.out.value?.peeks == true } else pass(w, 1_000)
            w.switch(false)
            pass(w, 10)
            assertTrue(w.silent)
            assertEquals(false, w.buddy.calls.laidOut.value)
            pass(w, DeskNotifier.SETTLE_MS + 10)
            assertEquals(listOf(DeskNotifier.ALL) to listOf("photos", "website"), w.ordinary.up.keys.toList() to w.noticed)
            // And on again it is there with all of it, and not with no more than its eyes.
            w.switch(true)
            until(w, 10_000) { w.told == listOf("photos", "website") }
            assertEquals(listOf(), w.noticed)
        }
    }

    @Test
    fun `off at any moment while it climbs up, or as somebody begins to ask`() {
        for (at in 0L..4_000L step 100L) starts { w ->
            w.waits("website")
            pass(w, at)
            w.switch(false)
            pass(w, 10)
            assertTrue(w.silent, "$at")
            pass(w, 1_000)
            assertEquals(listOf("website"), w.noticed, "$at")
            pass(w, 60_000)
            assertEquals(listOf("website") to true, w.noticed to w.silent, "$at")
            assertEquals(1, w.ordinary.did.count { it.startsWith("+") }, "$at: ${w.ordinary.did}")
        }
    }

    @Test
    fun `on again it has them back, and calls for nobody a second time`() {
        for (front in listOf(true, false)) starts(front) { w ->
            w.waits("website")
            until(w, 10_000) { w.told == listOf("website") }
            pass(w, 30_000)
            w.switch(false)
            pass(w, 5_000)
            assertEquals(listOf("website"), w.noticed)
            w.switch(true)
            until(w, 10_000) { w.told == listOf("website") }
            assertEquals(listOf(), w.noticed)
            pass(w, 5_000)
            assertEquals(listOf("+sess:website", "-sess:website") to 1, w.ordinary.did to w.called.size)
            // And its answers act.
            w.buddy.answers(w.buddy.tells.value!!.call)[0].press()
            assertEquals(listOf<ActivationStep>(ActivationStep.Answer("website", 1, "print of May I list the folder?")), w.answered)
        }
    }

    @Test
    fun `to and fro as fast as anybody can, nobody is told of twice and nobody is lost`() {
        for (seed in 1..40) starts(front = seed % 2 == 0) { w ->
            val chance = Random(seed)
            w.waits("website")
            pass(w, chance.nextLong(6_000))
            repeat(2 + chance.nextInt(8)) { n ->
                w.switch(n % 2 == 1, after = if (chance.nextBoolean()) 0 else chance.nextLong(1, 60))
                if (n == 1) w.waits("photos")
                pass(w, chance.nextLong(100, 900))
            }
            w.switch(false)
            pass(w, 2_000)
            assertEquals(listOf("photos", "website") to true, w.noticed to w.silent, "$seed, off")
            w.switch(true)
            pass(w, 10_000)
            // Whoever began to ask while it was off is in an ordinary notification until that is over.
            assertEquals(listOf("photos", "website"), (w.told + w.noticed).sorted(), "$seed, on: ${w.told} ${w.noticed}")
            assertTrue("website" in w.told, "$seed")
        }
    }

    @Test
    fun `an answer that is on its way as it is switched off is not asked for again, and what comes after it is told by a notification`() = starts { w ->
        w.waits("website")
        until(w, 10_000) { w.told == listOf("website") }
        pass(w, 2_000)
        w.buddy.answers(w.buddy.tells.value!!.call)[0].press()
        w.switch(false)
        pass(w, 1_000)
        assertEquals(listOf<ActivationStep>(ActivationStep.Answer("website", 1, "print of May I list the folder?")) to listOf(), w.answered to w.noticed)
        // It asks the next thing before a digest has seen it go on.
        w.on["website"] = asks("May I delete the folder?", "print-delete", "Yes", "No")
        w.router.answered("website")
        pass(w, 10_000)
        assertEquals(listOf("May I delete the folder?") to true, w.ordinary.up.values.map { it.body } to w.silent)
    }

    @Test
    fun `the next question of a session that was told of goes to the notification alone`() = starts { w ->
        w.waits("website")
        until(w, 10_000) { w.told == listOf("website") }
        w.switch(false)
        pass(w, 5_000)
        w.on["website"] = asks("May I delete the folder?", "print-delete", "Yes", "No")
        w.router.looksAgain("website") { true }
        pass(w, 60_000)
        assertEquals(listOf("May I delete the folder?") to true, w.ordinary.up.values.map { it.body } to w.silent)
        assertEquals(1, w.called.size)
    }

    @Test
    fun `off it does not come with its sign for whoever waits either`() {
        for (front in listOf(true, false)) starts(front) { w ->
            w.switch(false)
            w.waits("website")
            repeat(20 * 60) { pass(w, 1_000); assertNull(w.buddy.walk.out.value, "second $it") }
            assertEquals(listOf("website") to 0, w.noticed to w.called.size)
        }
    }

    @Test
    fun `where huginn core takes its time to hear of it, nobody is told of twice meanwhile`() {
        for (after in listOf(30L, 300L, 3_000L)) starts { w ->
            w.waits("website")
            until(w, 10_000) { w.told == listOf("website") }
            w.switch(false, after)
            pass(w, 10)
            assertTrue(w.silent)
            until(w, 2 * DeskNotifier.SETTLE_MS) { w.noticed == listOf("website") }
            pass(w, 10_000)
            assertEquals(listOf("+sess:website"), w.ordinary.did, "$after")
        }
        assertTrue(DeskWalk.TELL_AGAIN_MS > DeskNotifier.SETTLE_MS)
    }
}
