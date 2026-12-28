package com.silencelen.huginn.desktop.notify

import com.silencelen.huginn.data.PanePrompt
import com.silencelen.huginn.data.PromptHeader
import com.silencelen.huginn.data.PromptOption
import com.silencelen.huginn.data.Watch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a session asks right after it was answered from a notification: no digest tells of that, as it was waiting all the time. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotifyAfterAnswerTest {

    private inner class World(scope: TestScope) {
        val posted = mutableListOf<NotifyRequest>()
        var on: PanePrompt? = asks("server.js")
        var focused: NavTarget? = null
        var enabled = true
        var looks = 0
        val nonces = ActivationNonces()
        val router = NotifyRouter(
            scope.backgroundScope,
            { object : Notifier { override val name = "recorder"; override val supportsActions = true; override fun post(request: NotifyRequest) { posted += request }; override fun withdraw(key: String) = Unit } },
            { looks++; on }, { enabled }, { focused }, nonces, { scope.testScheduler.currentTime },
        )
        fun digest(state: String) = router.onDigest(Watch(hash = state, sessions = mapOf("website" to state)))
        fun said() = posted.map { it.body }.also { posted.clear() }
    }

    private fun asks(file: String) = PanePrompt("Do you want to make this edit to $file?", listOf(PromptOption(1, "Yes"), PromptOption(2, "No")), fingerprint = "print of $file")

    /** Somebody is told of the first question, and answers it. */
    private fun world(test: suspend TestScope.(World) -> Unit) = runTest {
        val w = World(this)
        w.digest("running")
        w.digest("attention")
        runCurrent()
        assertEquals(listOf("Do you want to make this edit to server.js?"), w.said())
        w.on = null
        w.looks = 0
        w.router.answered("website")
        test(w)
    }

    private fun TestScope.pass(ms: Long) { advanceTimeBy(ms); runCurrent() }

    @Test
    fun `the next question is told of when no digest has had it as anything else than waiting`() = world { w ->
        pass(NotifyRouter.ANSWERED_MS + 1)
        w.digest("attention")
        pass(1_000)
        w.on = asks("page.css")
        pass(NotifyRouter.ANSWERED_MS)
        w.posted.single().let {
            assertEquals("Do you want to make this edit to page.css?", it.body)
            assertEquals(ActivationStep.Answer("website", 2, "print of page.css"), Activations.resolve(Activations.answerUrl("website", 2, it.fingerprint!!, it.nonce!!), w.nonces))
        }
        // And once only.
        pass(60_000)
        w.digest("attention")
        pass(60_000)
        assertEquals(1, w.said().size)
        assertEquals(2, w.looks)
    }

    @Test
    fun `where a digest has seen it go on, that tells of it, and nothing else does`() = world { w ->
        w.digest("running")
        w.on = asks("page.css")
        w.digest("attention")
        runCurrent()
        assertEquals(1, w.said().size)
        pass(60_000)
        assertEquals(listOf(), w.said())
        assertEquals(1, w.looks)
    }

    @Test
    fun `one that goes on is left alone, and one that still waits after a while is told of though nothing can be read of it`() = world { w ->
        w.digest("running")
        pass(60_000)
        assertEquals(0, w.looks)
        // Waiting still, by the digests, with nothing on its pane that could be read.
        w.digest("attention")
        runCurrent()
        w.said()
        w.looks = 0
        w.router.answered("website")
        pass(60 * 60_000)
        assertEquals(NotifyRouter.ANSWERED_LOOKS to 1, w.looks to w.said().size)
        // Once, and not for as long as it waits.
        pass(60 * 60_000)
        assertEquals(NotifyRouter.ANSWERED_LOOKS to 0, w.looks to w.said().size)
    }

    @Test
    fun `nothing is said to somebody who has it before them, nor with notifications off`() {
        for (quiet in listOf<(World) -> Unit>({ it.focused = NavTarget(TargetKind.SESSIONS, "website") }, { it.enabled = false })) world { w ->
            quiet(w)
            w.on = asks("page.css")
            pass(60_000)
            assertEquals(listOf(), w.said())
        }
    }

    @Test
    fun `several questions in one, read off the pane, have no answers beside them`() = runTest {
        val w = World(this)
        w.on = asks("server.js").copy(headers = listOf(PromptHeader("Colour"), PromptHeader("Size")))
        w.digest("running")
        w.digest("attention")
        runCurrent()
        assertEquals(listOf(), w.posted.single().options)
        w.on = w.on!!.copy(source = "hook")
        w.digest("running")
        w.digest("attention")
        runCurrent()
        assertEquals(2, w.posted.last().options.size)
    }
}
