package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Share
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * J4 says AT MOST once. It must not become NEVER.
 *
 * Every stop runs where Quit cannot cancel it, the latch keeps how each call
 * ended (a cancelled or failed one is asked again), and Quit waits for every
 * stop still on its way, inside its one budget, before it returns.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSharesStopOnceTest {

    private fun TestScope.rig(calls: FakeCalls, counter: CountingGrabber = CountingGrabber()) = DesktopShares(
        scope = backgroundScope,
        calls = calls,
        clientId = { ME },
        screens = FakeDesk(listOf(FakeScreen("\\Display0", LEFT))),
        grabber = { counter.grabber() },
        refusal = { null },
        clock = { testScheduler.currentTime },
        log = {},
    )

    /**
     * A look throws, so the capture asks its share's stop through the one-stop
     * latch (captureCalls -> stopNow). appd has not answered yet when the person
     * quits. endAll cancels the capture's job, which cancels that stop on its
     * way, and then skips the share because the latch already says "asked".
     * appd answers 100 ms later, well inside Quit's budget, yet no stop ever
     * lands: the share stays live, bound to this computer, with nothing
     * captured, until some later start's reconcile.
     */
    @Test
    fun `a capture's own stop on its way when Quit begins still lands, once`() = runTest {
        val appd = CompletableDeferred<Unit>()
        val landed = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            stopAnswer = { appd.await(); landed.incrementAndGet(); Share(id = it, state = "ended") }
        }
        var boom = false
        val counter = CountingGrabber { if (boom) throw IllegalStateException("the screen went away") }
        val s = DesktopShares(
            scope = backgroundScope,
            calls = calls,
            clientId = { ME },
            screens = FakeDesk(listOf(FakeScreen("\\Display0", LEFT))),
            grabber = { counter.grabber() },
            refusal = { null },
            clock = { testScheduler.currentTime },
            log = {},
        )
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        boom = true
        advanceTimeBy(1_500); runCurrent()
        assertEquals(listOf(SID), calls.stopped.toList(), "the capture that cannot go on asked its stop")
        assertEquals(0, landed.get(), "appd has not answered that stop yet")

        // Quit now; appd answers 100 ms into Quit's 1 s budget.
        thread { Thread.sleep(100); appd.complete(Unit) }
        s.endAll(totalMs = 1_000)
        advanceTimeBy(5_000); runCurrent()

        assertEquals(1, landed.get(), "no stop ever landed: Quit cancelled the one on its way and made none itself")
    }

    /** The same, read the moment Quit returns: it waited for that stop, it did not just leave it running. */
    @Test
    fun `Quit returns only once a capture's own stop on its way has landed`() = runTest {
        val appd = CompletableDeferred<Unit>()
        val landed = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            stopAnswer = { appd.await(); landed.incrementAndGet(); Share(id = it, state = "ended") }
        }
        var boom = false
        val s = rig(calls, CountingGrabber { if (boom) throw IllegalStateException("the screen went away") })
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        boom = true
        advanceTimeBy(1_500); runCurrent()

        thread { Thread.sleep(100); appd.complete(Unit) }
        s.endAll(totalMs = 1_000)
        assertEquals(1, landed.get(), "Quit returned with the capture's stop still on its way")
        advanceTimeBy(5_000); runCurrent()
        assertEquals(listOf(SID), calls.stopped.toList(), "one call: Quit waited for it and asked no second one")
    }

    /**
     * The person pressed Stop; appd has not answered when Quit begins. Quit waits
     * for that stop inside its budget: the process must not end with the share's
     * only stop still on its way.
     */
    @Test
    fun `the person's Stop on its way when Quit begins is waited for, and lands once`() = runTest {
        val appd = CompletableDeferred<Unit>()
        val landed = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            stopAnswer = { appd.await(); landed.incrementAndGet(); Share(id = it, state = "ended") }
        }
        val counter = CountingGrabber()
        val s = rig(calls, counter)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        s.stop(SID)
        runCurrent()
        assertEquals(listOf(SID), calls.stopped.toList(), "the person's Stop asked")
        val looked = counter.looks

        thread { Thread.sleep(100); appd.complete(Unit) }
        s.endAll(totalMs = 1_000)
        assertEquals(1, landed.get(), "Quit returned with the person's Stop still on its way")
        advanceTimeBy(5_000); runCurrent()
        assertEquals(listOf(SID), calls.stopped.toList(), "one call: Quit waited for it and asked no second one")
        assertEquals(looked, counter.looks, "no look after the person's Stop")
    }

    /** A stop whose call FAILED is asked again: Quit asks it once more, inside its budget, and then never again. */
    @Test
    fun `a stop whose call failed is asked again by Quit, and a landed one never again`() = runTest {
        val tries = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            stopAnswer = {
                if (tries.incrementAndGet() == 1) throw RuntimeException("core unreachable")
                Share(id = it, state = "ended")
            }
        }
        val s = rig(calls)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        s.stop(SID)
        runCurrent()
        assertEquals(1, tries.get(), "the person's Stop was asked and failed")

        s.endAll(totalMs = 1_000)
        assertEquals(2, tries.get(), "Quit left open a share bound here whose stop had failed")
        s.endAll(totalMs = 1_000) // the shutdown hook
        s.stop(SID)
        advanceTimeBy(5_000); runCurrent()
        assertEquals(2, tries.get(), "a stop that landed is never asked again")
    }

    /**
     * The person's Stop is on its way when Quit begins, and appd answers it with
     * an error while Quit waits: Quit asks it again at once, inside the same
     * budget, and waits for that call too.
     */
    @Test
    fun `a stop that fails while Quit waits for it is asked again inside the budget`() = runTest {
        val appd = CompletableDeferred<Unit>()
        val tries = AtomicInteger()
        val landed = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            stopAnswer = {
                if (tries.incrementAndGet() == 1) {
                    appd.await()
                    throw RuntimeException("bad gateway")
                }
                landed.incrementAndGet()
                Share(id = it, state = "ended")
            }
        }
        val s = rig(calls)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        s.stop(SID)
        runCurrent()

        thread { Thread.sleep(100); appd.complete(Unit) }
        s.endAll(totalMs = 1_000)
        assertEquals(2, tries.get(), "the stop that failed while Quit waited was not asked again")
        assertEquals(1, landed.get(), "Quit returned before the stop it asked again landed")
    }

    /**
     * A stop whose call was CANCELLED (a timeout inside the call, here in a
     * capture that cannot go on) is asked again too.
     */
    @Test
    fun `a stop whose call was cancelled is asked again by Quit`() = runTest {
        val tries = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            stopAnswer = {
                if (tries.incrementAndGet() == 1) throw CancellationException("the call timed out")
                Share(id = it, state = "ended")
            }
        }
        var boom = false
        val s = rig(calls, CountingGrabber { if (boom) throw IllegalStateException("the screen went away") })
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        boom = true
        advanceTimeBy(1_500); runCurrent()
        assertEquals(1, tries.get(), "the capture that cannot go on asked its stop, and that call was cancelled")

        s.endAll(totalMs = 1_000)
        assertEquals(2, tries.get(), "Quit left open a share bound here whose stop was cancelled")
        advanceTimeBy(5_000); runCurrent()
        assertEquals(2, tries.get())
    }

    /**
     * J2 holds for the stops Quit ORIGINATES: another device's live share is
     * never stopped by our Quit (nor by the reconcile of the first digest). The
     * person's own Stop is another matter, for any share: one that failed is
     * asked again, by Quit too, until it lands (decided in C2 fix round 4; this
     * test said before that Quit never asks it again).
     */
    @Test
    fun `Quit stops another device's share only when the person pressed its Stop`() = runTest {
        val tries = AtomicInteger()
        val theirs = share("live", client = "phone-9", sid = "0b6f4c1e-0000-4000-8000-0000000000ef", session = "docs")
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = "phone-9"), theirs) }
            stopAnswer = {
                if (tries.incrementAndGet() == 1) throw RuntimeException("core unreachable")
                Share(id = it, state = "ended")
            }
        }
        val s = rig(calls)
        s.onDigest(listOf(share("live", client = "phone-9"), theirs))
        s.stop(SID)
        runCurrent()
        assertEquals(listOf(SID), calls.stopped.toList(), "the person's Stop was asked, and failed")
        s.endAll(totalMs = 1_000)
        assertEquals(
            listOf(SID, SID), calls.stopped.toList(),
            "Quit must ask the person's failed Stop again, and never stop the other share of that device",
        )
    }
}
