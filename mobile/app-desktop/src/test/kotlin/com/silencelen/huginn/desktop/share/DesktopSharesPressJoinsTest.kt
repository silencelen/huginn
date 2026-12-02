package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Share
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * R1: a press of Stop made while a stop this computer ORIGINATED (the start-up
 * reconcile, a capture that cannot go on, Quit) is on its way joins that call,
 * and the call becomes the person's. When it fails, the person's ladder takes
 * over at once: asked again until it lands, with no Quit needed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSharesPressJoinsTest {

    private fun TestScope.rig(calls: FakeCalls) = DesktopShares(
        scope = backgroundScope,
        calls = calls,
        clientId = { ME },
        screens = FakeDesk(listOf(FakeScreen("Display0", LEFT))),
        grabber = { CountingGrabber().grabber() },
        refusal = { null },
        clock = { testScheduler.currentTime },
        log = {},
    )

    /** Real time for the IO thread the stop call fails on, virtual time for the ladder's wait. */
    private fun TestScope.until(what: () -> Boolean) {
        val by = System.currentTimeMillis() + 5_000
        while (!what() && System.currentTimeMillis() < by) {
            Thread.sleep(5)
            advanceTimeBy(100); runCurrent()
        }
    }

    @Test
    fun `a Stop pressed while the reconcile's stop is on its way lands after that call fails, with no Quit`() = runTest {
        val firstFails = CompletableDeferred<Unit>()
        val tries = AtomicInteger()
        val calls = FakeCalls().apply {
            stopAnswer = {
                if (tries.incrementAndGet() == 1) {
                    firstFails.await()
                    throw RuntimeException("core unreachable")
                }
                Share(id = it, state = "ended")
            }
        }
        val s = rig(calls)
        // After a crash: the first digest shows a live share bound here, and this run stops it (ORIGINATED).
        s.onDigest(listOf(share("live", client = ME)))
        runCurrent()
        assertEquals(1, tries.get(), "the reconcile's stop is on its way")
        // The person presses Stop on its banner meanwhile: one call on its way, so the press joins it.
        s.stop(SID)
        runCurrent()
        assertEquals(1, tries.get(), "the press joined the call on its way")
        firstFails.complete(Unit)
        until { tries.get() >= 2 }
        assertEquals(2, tries.get(), "the person's Stop was dropped when the originated call it joined failed")
        advanceTimeBy(120_000); runCurrent()
        Thread.sleep(50); runCurrent()
        assertEquals(2, tries.get(), "a Stop that landed was asked again")
    }

    @Test
    fun `a Stop pressed while a dead capture's stop is on its way lands after that call fails`() = runTest {
        val firstFails = CompletableDeferred<Unit>()
        val tries = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            stopAnswer = {
                if (tries.incrementAndGet() == 1) {
                    firstFails.await()
                    throw RuntimeException("core unreachable")
                }
                Share(id = it, state = "ended")
            }
        }
        val broken = AtomicInteger()
        val s = DesktopShares(
            scope = backgroundScope,
            calls = calls,
            clientId = { ME },
            screens = FakeDesk(listOf(FakeScreen("Display0", LEFT))),
            grabber = { com.silencelen.huginn.data.ScreenGrabber { broken.incrementAndGet(); error("the screen device is gone") } },
            refusal = { null },
            clock = { testScheduler.currentTime },
            log = {},
        )
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        until { tries.get() >= 1 }
        assertEquals(1, tries.get(), "the capture that cannot go on asked its stop (ORIGINATED)")
        s.onDigest(listOf(share("live", client = ME)))
        s.stop(SID)
        runCurrent()
        assertEquals(1, tries.get(), "the press joined the call on its way")
        firstFails.complete(Unit)
        until { tries.get() >= 2 }
        assertEquals(2, tries.get(), "the person's Stop was dropped when the dead capture's call it joined failed")
    }
}
