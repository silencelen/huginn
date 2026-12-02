package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Backoff
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Share
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * P1: "No share bound here stays open after a Quit when appd answers within 2 s."
 *
 * The latch asked a failed stop again only when it was marked `ours`, and stop()
 * marked it ours only while the share was ARMED here (`ours = a != null`). A
 * screenshot share bound to this computer whose one frame went up is no longer
 * armed, yet it is live and bound here until the session takes that frame, and
 * the person's Stop is exactly what withholds it. When that Stop's call failed,
 * Quit treated the share as another device's and never asked again: appd
 * answered Quit at once, yet the share stayed live.
 *
 * The rule decided after it: the person's explicit Stop is asked again until it
 * lands, for ANY share, this computer's or another device's, and Quit waits for
 * it inside its 2 s. Stops that Quit, a capture that cannot go on or the
 * start-up reconcile ORIGINATE still go only to shares bound here (J2).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSharesBoundHereStopTest {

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

    @Test
    fun `a failed Stop of a screenshot bound here, its frame sent, is asked again by Quit`() = runTest {
        val tries = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME, kind = "screenshot")) }
            acceptAnswer = { share("accepted", client = ME, kind = "screenshot", sid = it) }
            stopAnswer = {
                if (tries.incrementAndGet() == 1) throw RuntimeException("core unreachable")
                Share(id = it, state = "ended")
            }
        }
        val s = DesktopShares(
            scope = backgroundScope,
            calls = calls,
            clientId = { ME },
            screens = FakeDesk(listOf(FakeScreen("Display0", LEFT))),
            grabber = { CountingGrabber().grabber() },
            refusal = { null },
            clock = { testScheduler.currentTime },
            log = {},
        )
        s.onDigest(listOf(share("offered", kind = "screenshot")))
        s.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        assertEquals(1, calls.frames.size, "the screenshot's one frame went up")
        assertEquals(emptySet(), s.capturing.value, "its capture ended after that frame, with no stop call")
        assertEquals(0, tries.get())

        // Live and bound here: the frame is not handed to the session yet. The person presses Stop; the call fails.
        s.onDigest(listOf(share("live", client = ME, kind = "screenshot")))
        s.stop(SID)
        runCurrent()
        assertEquals(1, tries.get(), "the person's Stop was asked and failed")

        s.endAll(totalMs = 1_000)
        assertEquals(
            2, tries.get(),
            "Quit left live a share bound to this computer whose Stop had failed: stop() marked it another device's",
        )
    }

    /** The person's Stop of ANOTHER device's share fails; the retry lands, with no Quit and no second press. */
    @Test
    fun `a failed Stop of another device's share lands on the retry`() = runTest {
        val tries = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = PHONE)) }
            stopAnswer = {
                if (tries.incrementAndGet() == 1) throw RuntimeException("core unreachable")
                Share(id = it, state = "ended")
            }
        }
        val s = rig(calls)
        s.onDigest(listOf(share("live", client = PHONE)))
        s.stop(SID)
        runCurrent()
        assertEquals(1, tries.get(), "the person's Stop was asked and failed")

        advanceTimeBy(Backoff.screen(1) - 1); runCurrent()
        assertEquals(1, tries.get(), "asked again before the first step of the retry ladder")
        advanceTimeBy(1); runCurrent()
        assertEquals(2, tries.get(), "the person's failed Stop of another device's share was never asked again")

        advanceTimeBy(120_000); runCurrent()
        s.endAll(totalMs = 300)
        assertEquals(2, tries.get(), "a Stop that landed was asked again")
    }

    /**
     * Quit begins with the person's Stop of another device's share failed and
     * its retry not due yet: Quit asks it again at once, and returns only once
     * that call has landed (appd answers 100 ms into a 1 s budget).
     */
    @Test
    fun `Quit asks a failed Stop of another device's share again at once, and waits for it`() = runTest {
        val appd = CompletableDeferred<Unit>()
        val tries = AtomicInteger()
        val landed = AtomicInteger()
        val calls = FakeCalls().apply {
            stopAnswer = {
                if (tries.incrementAndGet() == 1) throw RuntimeException("core unreachable")
                appd.await()
                landed.incrementAndGet()
                Share(id = it, state = "ended")
            }
        }
        val s = rig(calls)
        s.onDigest(listOf(share("live", client = PHONE)))
        s.stop(SID)
        runCurrent()
        assertEquals(1, tries.get())

        thread { Thread.sleep(100); appd.complete(Unit) }
        val asked = s.endAll(totalMs = 1_000)
        assertEquals(2, tries.get(), "Quit left the person's failed Stop of another device's share unasked")
        assertEquals(1, landed.get(), "Quit returned before the Stop it asked again had landed")
        assertEquals(setOf(SID), asked)
    }

    /**
     * An Accept whose answer was lost: appd bound the share here, this computer
     * never armed it, and the banner shows it. The person's Stop of it fails
     * twice; it is asked again until it lands, and never after.
     */
    @Test
    fun `the Stop of a share whose Accept answer was lost is asked again until it lands`() = runTest {
        val tries = AtomicInteger()
        val calls = FakeCalls().apply {
            acceptAnswer = { throw RuntimeException("connection reset") }
            list = { listOf(share("accepted", client = ME)) }
            stopAnswer = {
                if (tries.incrementAndGet() <= 2) throw RuntimeException("core unreachable")
                Share(id = it, state = "ended")
            }
        }
        val s = rig(calls)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        runCurrent()
        s.onDigest(listOf(share("accepted", client = ME)))
        assertEquals(emptySet(), s.capturing.value, "the lost answer armed nothing")

        s.stop(SID)
        runCurrent()
        assertEquals(1, tries.get())
        advanceTimeBy(Backoff.screen(1)); runCurrent()
        assertEquals(2, tries.get(), "the failed Stop was not asked again")
        advanceTimeBy(Backoff.screen(2)); runCurrent()
        assertEquals(3, tries.get(), "the Stop that failed twice was not asked again")
        advanceTimeBy(120_000); runCurrent()
        assertEquals(3, tries.get(), "a Stop that landed was asked again")
    }

    /** "Until it lands" is not a hammer: the retries keep the shared backoff ladder, never faster. */
    @Test
    fun `a Stop that keeps failing is asked again on the backoff ladder`() = runTest {
        val at = Collections.synchronizedList(mutableListOf<Long>())
        val calls = FakeCalls().apply {
            stopAnswer = { at += testScheduler.currentTime; throw RuntimeException("core unreachable") }
        }
        val s = rig(calls)
        s.onDigest(listOf(share("live", client = PHONE)))
        s.stop(SID)
        advanceTimeBy(60_000); runCurrent()
        val gaps = at.toList().zipWithNext { a, b -> b - a }
        assertEquals((1..6).map { Backoff.screen(it) }, gaps.take(6), "asked at $at")
        assertEquals(emptyList(), gaps.filter { it < Backoff.SCREEN_MIN_MS }, "asked at $at")
    }

    /** appd answering "no such share" has nothing left to stop: that answer is the end of it. */
    @Test
    fun `a Stop that appd answers with no such share is not asked again`() = runTest {
        val calls = FakeCalls().apply { stopAnswer = { throw HuginnClient.HuginnException(404, "no such share") } }
        val s = rig(calls)
        s.onDigest(listOf(share("live", client = PHONE)))
        s.stop(SID)
        advanceTimeBy(120_000); runCurrent()
        s.endAll(totalMs = 300)
        assertEquals(listOf(SID), calls.stopped.toList(), "a stop appd answered was asked again")
    }

    private companion object {
        const val PHONE = "phone-9"
    }
}
