package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Share
import com.silencelen.huginn.data.ShareCalls
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Quit ([DesktopShares.endAll], also the update install and the shutdown hook)
 * while a press of this computer is still on its way, and the one stop each
 * share gets whatever the path.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSharesQuitTest {

    private fun shares(scope: TestScope, calls: ShareCalls, counter: CountingGrabber) = DesktopShares(
        scope = scope.backgroundScope,
        calls = calls,
        clientId = { ME },
        screens = FakeDesk(listOf(FakeScreen("\\Display0", LEFT))),
        grabber = { counter.grabber() },
        refusal = { null },
        clock = { scope.testScheduler.currentTime },
        log = {},
    )

    /** "Share screen" whose answer waits for [answer]. */
    private class SlowStart(val inner: FakeCalls, val answer: CompletableDeferred<Unit>) : ShareCalls by inner {
        override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share {
            answer.await()
            return inner.startShare(session, target, name, kind)
        }
    }

    /**
     * The phone won the Accept race; this computer's Accept is still on its way
     * (it will be answered 409), and the digest already shows the phone's live
     * share. Quit must not end the phone's share: this computer never captured
     * it (a Decline in the same spot already stops nothing).
     */
    @Test
    fun `quit during an Accept that another device won does not stop that device's share`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val calls = FakeCalls().apply {
            acceptAnswer = { answer.await(); throw HuginnClient.HuginnException(409, "taken: another client accepted this share") }
            list = { listOf(share("live", client = "phone-9")) }
        }
        val counter = CountingGrabber()
        val s = shares(this, calls, counter)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        runCurrent()
        s.onDigest(listOf(share("live", client = "phone-9")))
        s.endAll()
        answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, counter.looks)
        assertEquals(emptyList(), calls.stopped.toList(), "Quit ended the phone's live share")
    }

    /**
     * Quit while this computer's own "Share screen" is on its way: the daemon
     * binds that share here the moment it takes it. Quit must leave nothing
     * captured after it (no look once endAll returned) and nothing open (one stop).
     */
    @Test
    fun `quit during a Share screen tap on its way - no look after quit, and the share is stopped`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val inner = FakeCalls().apply { list = { listOf(share("live", client = ME, sid = "own-1", session = "build")) } }
        val counter = CountingGrabber()
        val s = shares(this, SlowStart(inner, answer), counter)
        s.onDigest(emptyList())
        s.startOwn("build")
        runCurrent()
        s.endAll()
        answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, counter.looks, "the screen was read after Quit")
        assertEquals(listOf("own-1"), inner.stopped.toList(), "the share started here is left open after Quit")
    }

    /** J1: once Quit has begun nothing arms again; a press then calls nothing and reads nothing. */
    @Test
    fun `after quit has begun a press arms nothing and calls nothing`() = runTest {
        val calls = FakeCalls()
        val counter = CountingGrabber()
        val s = shares(this, calls, counter)
        s.onDigest(listOf(share("offered")))
        s.endAll(totalMs = 300)
        s.accept(SID)
        s.startOwn("build")
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, counter.looks)
        assertEquals(emptyList(), calls.accepted.toList())
        assertEquals(emptyList(), calls.started.toList())
        assertEquals(emptyList(), s.captures.value)
    }

    /**
     * J1/J2: the server cannot say whether this computer's Accept landed, so Quit
     * leaves it alone; when its answer lands bound here after all, the share is
     * stopped once and never read.
     */
    @Test
    fun `an Accept answering after quit began, bound here, is stopped once and never read`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val calls = FakeCalls().apply {
            acceptAnswer = { answer.await(); share("accepted", client = ME) }
            list = { throw RuntimeException("core unreachable") }
        }
        val counter = CountingGrabber()
        val s = shares(this, calls, counter)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        runCurrent()
        assertEquals(emptySet(), s.endAll(totalMs = 300), "nothing was confirmed bound here")
        assertEquals(emptyList(), calls.stopped.toList())
        answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, counter.looks, "the screen was read after Quit")
        assertEquals(listOf(SID), calls.stopped.toList())
    }

    /** J1: the same for a "Share screen" tap whose answer comes after Quit. */
    @Test
    fun `a Share screen tap answering after quit began is stopped once and never read`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val inner = FakeCalls().apply { list = { throw RuntimeException("core unreachable") } }
        val counter = CountingGrabber()
        val s = shares(this, SlowStart(inner, answer), counter)
        s.onDigest(emptyList())
        s.startOwn("build")
        runCurrent()
        assertEquals(emptySet(), s.endAll(totalMs = 300))
        answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, counter.looks)
        assertEquals(listOf("own-1"), inner.stopped.toList())
    }

    /** J4: one stop call per share, whatever the paths: a throw in a look, Stop, Quit and the hook. */
    @Test
    fun `a share is stopped once whatever the paths`() = runTest {
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
        var boom = false
        val counter = CountingGrabber { if (boom) throw IllegalStateException("the screen went away") }
        val s = shares(this, calls, counter)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        assertTrue(counter.looks > 0)
        boom = true
        advanceTimeBy(2_000); runCurrent()
        assertEquals(listOf(SID), calls.stopped.toList(), "the capture that cannot go on stops its share")
        s.stop(SID)
        s.endAll(totalMs = 300)
        s.endAll(totalMs = 300)
        advanceTimeBy(5_000); runCurrent()
        assertEquals(listOf(SID), calls.stopped.toList(), "one stop call for one share")
    }

    /**
     * J4: Quit and the shutdown hook share ONE budget, and the hook skips what
     * Quit already asked: an Accept that never answers, with appd down.
     */
    @Test
    fun `quit and the hook stay within one budget together, with appd down`() = runTest {
        val never = CompletableDeferred<Unit>()
        val link = CountDownLatch(1)
        val calls = FakeCalls().apply {
            acceptAnswer = { never.await(); share("accepted", client = ME) }
            list = { link.await(); emptyList() }
            stopAnswer = { link.await(); Share(id = it, state = "ended") }
        }
        val s = shares(this, calls, CountingGrabber())
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        runCurrent()
        try {
            val t0 = System.nanoTime()
            s.endAll(totalMs = 400)
            s.endAll(totalMs = 400)
            val took = (System.nanoTime() - t0) / 1_000_000
            assertTrue(took < 700, "Quit and the hook took $took ms of one 400 ms budget")
            assertEquals(emptyList(), calls.stopped.toList(), "nothing was confirmed bound here, so nothing is stopped")
        } finally {
            link.countDown()
            never.complete(Unit)
        }
    }

    /** J6: with no screen to pin, Accept and "Share screen" are refused at the press, with the reason; nothing binds. */
    @Test
    fun `with no screen to pin a press is refused with the reason and nothing binds`() = runTest {
        val calls = FakeCalls()
        val counter = CountingGrabber()
        val s = DesktopShares(
            scope = backgroundScope,
            calls = calls,
            clientId = { ME },
            screens = FakeDesk(emptyList()),
            grabber = { counter.grabber() },
            refusal = { null },
            clock = { testScheduler.currentTime },
            log = {},
        )
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        s.startOwn("build")
        advanceTimeBy(10_000); runCurrent()
        assertEquals("No screen to share", s.notes.value[SID])
        assertEquals("No screen to share", s.notes.value["own:build"])
        assertEquals(emptyList(), calls.accepted.toList())
        assertEquals(emptyList(), calls.started.toList())
        assertEquals(0, counter.looks)
        assertEquals(listOf(SID), s.offers.value.map { it.id }, "the card stays up and says why")
    }
}
