package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Backoff
import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.Share
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * L1: locking this computer ends every share it captures, as the person's Stop,
 * as on Android (attack list M1-M4, and M6's "only while sharing").
 *
 * The device check of 2.17.0 on Windows 11: Win+L during a watch, and the
 * share carried on sending the LOCK SCREEN (clock, date, wallpaper; it can also
 * show notification previews). A UAC prompt gave black frames, which is right
 * and stays so. The lock here is a fake the test turns; the grabber counts its
 * looks, so "no look" is "nothing was read off the screen".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSharesLockTest {

    /** The session lock, turned by the test. Records each question and whether it had to be fresh. */
    private class FakeLock(@Volatile var now: LockState = LockState.UNLOCKED) : SessionLock {
        val asks = AtomicInteger()
        val fresh: MutableList<Boolean> = Collections.synchronizedList(mutableListOf())

        /** Answers given before [now], first in first out (one sighting, then something else). */
        val next = ArrayDeque<LockState>()

        /** Each answer as it is given: a test notes the moment the lock is seen. */
        @Volatile var onAnswer: (LockState) -> Unit = {}

        /** Thrown instead of answering, when set. */
        @Volatile var fault: Throwable? = null

        override suspend fun state(fresh: Boolean): LockState {
            asks.incrementAndGet()
            this.fresh += fresh
            fault?.let { throw it }
            val s = synchronized(next) { next.removeFirstOrNull() } ?: now
            onAnswer(s)
            return s
        }
    }

    private fun TestScope.rig(
        calls: FakeCalls,
        lock: SessionLock,
        grabber: () -> ScreenGrabber = { CountingGrabber().grabber() },
        log: (String) -> Unit = {},
    ) = DesktopShares(
        scope = backgroundScope,
        calls = calls,
        clientId = { ME },
        screens = FakeDesk(listOf(FakeScreen("Display0", LEFT))),
        grabber = { grabber() },
        refusal = { null },
        clock = { testScheduler.currentTime },
        log = log,
        lock = lock,
    )

    // ------------------------------------------------------------------ M1

    @Test
    fun `locked - every share captured here ends as the person's Stop, and nothing is looked at after`() = runTest {
        val lock = FakeLock()
        val grab = CountingGrabber()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME), share("live", client = ME, sid = SID2), share("live", client = PHONE, sid = PHONE_SID)) }
        }
        val s = rig(calls, lock, grabber = { grab.grabber() })
        s.onDigest(listOf(share("offered"), share("offered", sid = SID2), share("live", client = PHONE, sid = PHONE_SID)))
        s.accept(SID)
        s.accept(SID2)
        advanceTimeBy(7_000); runCurrent()
        assertEquals(setOf(SID, SID2), s.capturing.value)
        assertTrue(grab.looks > 0 && calls.frames.isNotEmpty(), "both captures ran before the lock")
        assertEquals(emptyList(), calls.stopped.toList())

        var looksAtLock = -1
        var framesAtLock = -1
        lock.onAnswer = { if (it == LockState.LOCKED && looksAtLock < 0) { looksAtLock = grab.looks; framesAtLock = calls.frames.size } }
        lock.now = LockState.LOCKED
        advanceTimeBy(30_000); runCurrent()

        assertTrue(looksAtLock >= 0, "the lock was never asked while two shares were captured here")
        assertEquals(looksAtLock, grab.looks, "a look ran after the lock was seen")
        assertEquals(framesAtLock, calls.frames.size, "a frame went up after the lock was seen")
        assertEquals(emptySet(), s.capturing.value, "a capture outlived the lock")
        assertEquals(emptyList(), s.captures.value, "the share bar still shows a capture")
        assertEquals(setOf(SID, SID2), calls.stopped.toSet(), "every share captured here is stopped, and only those")
        assertEquals(2, calls.stopped.size, "each share is stopped once: ${calls.stopped}")
    }

    @Test
    fun `the lock's stop is the person's - a failed call is asked again on the ladder until it lands`() = runTest {
        val tries = AtomicInteger()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            stopAnswer = {
                if (tries.incrementAndGet() <= 2) throw RuntimeException("core unreachable")
                Share(id = it, state = "ended")
            }
        }
        val lock = FakeLock()
        val s = rig(calls, lock)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(2_500); runCurrent()
        lock.now = LockState.LOCKED
        // The next look is at 3 s: the lock is seen there, and the first retry is due at 4 s.
        advanceTimeBy(1_000); runCurrent()
        assertEquals(1, tries.get(), "the lock did not stop the share captured here")
        advanceTimeBy(Backoff.screen(1)); runCurrent()
        assertEquals(2, tries.get(), "the lock's failed stop was not asked again: it is the person's Stop")
        advanceTimeBy(Backoff.screen(2)); runCurrent()
        assertEquals(3, tries.get(), "the lock's stop that failed twice was not asked again")
        advanceTimeBy(120_000); runCurrent()
        assertEquals(3, tries.get(), "a stop that landed was asked again")

        // Quit after it: nothing left to ask.
        s.endAll(totalMs = 300)
        assertEquals(3, tries.get())
    }

    @Test
    fun `the lock never stops a share bound to another device`() = runTest {
        val lock = FakeLock(LockState.LOCKED)
        val calls = FakeCalls().apply { list = { listOf(share("live", client = PHONE, sid = PHONE_SID)) } }
        val s = rig(calls, lock)
        // The phone shares; this computer shows its banner and captures nothing.
        s.onDigest(listOf(share("live", client = PHONE, sid = PHONE_SID)))
        advanceTimeBy(60_000); runCurrent()
        assertEquals(listOf(PHONE_SID), s.banners.value.map { it.id })
        assertEquals(emptyList(), calls.stopped.toList(), "this computer's lock stopped another device's share")
    }

    /** One sighting is enough: the next answer saying "cannot tell" does not keep the other capture going. */
    @Test
    fun `one sighting of the lock ends every capture here, whatever the next answer says`() = runTest {
        val lock = FakeLock(LockState.UNKNOWN)
        val grab = CountingGrabber()
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME), share("live", client = ME, sid = SID2)) } }
        val s = rig(calls, lock, grabber = { grab.grabber() })
        s.onDigest(listOf(share("offered"), share("offered", sid = SID2)))
        s.accept(SID)
        s.accept(SID2)
        advanceTimeBy(5_000); runCurrent()
        assertEquals(setOf(SID, SID2), s.capturing.value, "cannot tell is not a lock")

        var looksAtLock = -1
        lock.onAnswer = { if (it == LockState.LOCKED) looksAtLock = grab.looks }
        synchronized(lock.next) { lock.next.addLast(LockState.LOCKED) }
        advanceTimeBy(30_000); runCurrent()
        assertTrue(looksAtLock >= 0, "the sighting was never asked for")
        assertEquals(emptySet(), s.capturing.value, "a capture went on after the other one saw the lock")
        assertEquals(looksAtLock, grab.looks, "a look ran after the lock was seen")
        assertEquals(setOf(SID, SID2), calls.stopped.toSet())
    }

    /** An Accept on its way when the computer locks: its capture is armed, and never looks. */
    @Test
    fun `an Accept answered while the computer is locked arms a capture that never looks`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val calls = FakeCalls().apply {
            list = { listOf(share("live", client = ME)) }
            acceptAnswer = { answer.await(); share("accepted", client = ME, sid = it) }
        }
        val lock = FakeLock()
        val grab = CountingGrabber()
        val s = rig(calls, lock, grabber = { grab.grabber() })
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        runCurrent()
        lock.now = LockState.LOCKED
        answer.complete(Unit)
        advanceTimeBy(30_000); runCurrent()
        assertEquals(0, grab.looks, "a capture armed while the computer was locked read the screen")
        assertEquals(0, calls.frames.size)
        assertEquals(listOf(SID), calls.stopped.toList(), "the share bound here by that Accept was not stopped")
        assertEquals(true, lock.fresh.firstOrNull(), "a capture's first lock question took an answer older than the capture")
    }

    /** A reading taken before a capture was armed is not about it: each capture's first question is fresh. */
    @Test
    fun `each capture's first lock question is fresh, the ones after it are not`() = runTest {
        val lock = FakeLock()
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME), share("live", client = ME, sid = SID2)) } }
        val s = rig(calls, lock)
        s.onDigest(listOf(share("offered"), share("offered", sid = SID2)))
        s.accept(SID)
        advanceTimeBy(5_000); runCurrent()
        val one = lock.fresh.toList()
        assertTrue(one.size >= 3, "the lock was asked before each look: $one")
        assertEquals(listOf(true) + List(one.size - 1) { false }, one)
        s.accept(SID2)
        runCurrent()
        assertEquals(true, lock.fresh.drop(one.size).firstOrNull(), "the second capture's first question was not fresh")
    }

    // ------------------------------------------------------------------ M2

    /** A UAC prompt: Windows switches to the secure desktop, the session stays UNLOCKED, the screen reads black. */
    @Test
    fun `a UAC prompt is not a lock - black frames go on and the share is not stopped`() = runTest {
        var black = false
        var n = 0L
        var looks = 0
        val uac = ScreenGrabber {
            looks++
            val h = if (black) 0L else ++n
            object : ScreenLook {
                override val thumbHash = h
                override val at = 1L
                override fun encode(longEdge: Int, maxBytes: Int) = EncodedFrame(ByteArray(10), "image/jpeg", 16, 9)
            }
        }
        val lock = FakeLock(LockState.UNLOCKED)
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
        val s = rig(calls, lock, grabber = { uac })
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(4_000); runCurrent()
        val framesBefore = calls.frames.size
        black = true
        advanceTimeBy(4_000); runCurrent()
        val looksAtBlack = looks
        advanceTimeBy(30_000); runCurrent()
        assertEquals(emptyList(), calls.stopped.toList(), "a UAC prompt ended the share")
        assertEquals(setOf(SID), s.capturing.value)
        assertTrue(calls.frames.size > framesBefore, "the black frame of the secure desktop did not go up")
        assertTrue(looks > looksAtBlack, "the capture stopped looking during the UAC prompt")
        black = false
        advanceTimeBy(4_000); runCurrent()
        assertTrue(calls.frames.size > framesBefore + 1, "the share did not carry on after the prompt")
    }

    // ------------------------------------------------------------------ M3

    @Test
    fun `a lock that cannot tell never ends a share`() = runTest {
        val lock = FakeLock(LockState.UNKNOWN)
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
        val s = rig(calls, lock)
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(60_000); runCurrent()
        assertEquals(emptyList(), calls.stopped.toList(), "a share was ended on a guess")
        assertEquals(setOf(SID), s.capturing.value)
        assertTrue(calls.frames.size >= 15, "frames stopped going up: ${calls.frames.size}")
    }

    @Test
    fun `a lock check that throws never ends a share, never reaches the capture loop, and is logged once`() = runTest {
        for (fault in listOf<Throwable>(
            RuntimeException("wtsapi32 said no"),
            UnsatisfiedLinkError("jnidispatch could not be unpacked"),
            NoClassDefFoundError("java/util/logging/Logger"),
            CancellationException("a probe's own timeout, not the capture's"),
        )) {
            val logs = Collections.synchronizedList(mutableListOf<String>())
            val lock = FakeLock().apply { this.fault = fault }
            val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
            val s = rig(calls, lock, log = { logs += it })
            s.onDigest(listOf(share("offered")))
            s.accept(SID)
            advanceTimeBy(60_000); runCurrent()
            val name = fault::class.simpleName
            assertTrue(lock.asks.get() >= 30, "$name: the lock was not asked before each look (${lock.asks.get()})")
            assertEquals(emptyList(), calls.stopped.toList(), "$name: a failing lock check ended the share")
            assertEquals(setOf(SID), s.capturing.value, "$name: the capture did not go on")
            assertTrue(calls.frames.size >= 15, "$name: frames stopped going up: ${calls.frames.size}")
            assertEquals(emptyList(), logs.filter { "cannot go on" in it }, "$name: the failure reached the capture loop")
            assertEquals(1, logs.count { "lock" in it.lowercase() }, "$name: not logged exactly once: $logs")
            s.stop(SID)
            runCurrent()
        }
    }

    // ------------------------------------------------------------------ M4

    @Test
    fun `unlocking resumes nothing - the share stays ended and its capture never comes back`() = runTest {
        val lock = FakeLock()
        val grab = CountingGrabber()
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
        val s = rig(calls, lock, grabber = { grab.grabber() })
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(3_000); runCurrent()
        lock.now = LockState.LOCKED
        advanceTimeBy(3_000); runCurrent()
        assertEquals(emptySet(), s.capturing.value)
        val looks = grab.looks

        lock.now = LockState.UNLOCKED
        // appd has not caught up yet: its digest still says live, bound here.
        s.onDigest(listOf(share("live", client = ME)))
        s.accept(SID)
        advanceTimeBy(60_000); runCurrent()
        assertEquals(looks, grab.looks, "unlocking resumed the capture")
        assertEquals(emptySet(), s.capturing.value)
        assertEquals(listOf(SID), calls.accepted.toList(), "the share was accepted again")
        assertEquals(listOf(SID), calls.stopped.toList())
    }

    @Test
    fun `a request that arrives while locked shows its card after unlock, and nothing accepts it by itself`() = runTest {
        val lock = FakeLock()
        val grab = CountingGrabber()
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
        val s = rig(calls, lock, grabber = { grab.grabber() })
        s.onDigest(listOf(share("offered")))
        s.accept(SID)
        advanceTimeBy(3_000); runCurrent()
        lock.now = LockState.LOCKED
        advanceTimeBy(3_000); runCurrent()
        assertEquals(emptySet(), s.capturing.value)

        // A new request while the computer is locked.
        s.onDigest(listOf(share("live", client = ME), share("offered", sid = SID2)))
        advanceTimeBy(30_000); runCurrent()
        assertEquals(listOf(SID2), s.offers.value.map { it.id }, "the request's card does not show")
        lock.now = LockState.UNLOCKED
        advanceTimeBy(30_000); runCurrent()
        assertEquals(listOf(SID2), s.offers.value.map { it.id }, "after unlock the card is gone")
        assertEquals(listOf(SID), calls.accepted.toList(), "a request was accepted by itself")
        val looks = grab.looks

        // The person's own Accept after unlock: a new share, captured as any is.
        calls.list = { listOf(share("live", client = ME, sid = SID2)) }
        s.accept(SID2)
        advanceTimeBy(3_000); runCurrent()
        assertEquals(setOf(SID2), s.capturing.value)
        assertTrue(grab.looks > looks, "the new share accepted after unlock was not captured")
    }

    // ------------------------------------------------------------------ M6

    @Test
    fun `the lock is asked only while a share is captured here`() = runTest {
        val lock = FakeLock()
        val calls = FakeCalls().apply { list = { listOf(share("live", client = ME)) } }
        val s = rig(calls, lock)
        // Cards, another device's banner, digests: nothing captured here, nothing asked.
        s.onDigest(listOf(share("offered"), share("live", client = PHONE, sid = PHONE_SID)))
        advanceTimeBy(30_000); runCurrent()
        assertEquals(0, lock.asks.get(), "the lock was asked with no share captured here")

        s.accept(SID)
        advanceTimeBy(10_000); runCurrent()
        assertTrue(lock.asks.get() > 0, "the lock was never asked while capturing")

        s.stop(SID)
        runCurrent()
        val asked = lock.asks.get()
        advanceTimeBy(60_000); runCurrent()
        assertEquals(asked, lock.asks.get(), "the lock was still asked after the share ended")
    }

    private companion object {
        const val SID2 = "0b6f4c1e-0000-4000-8000-00000000abce"
        const val PHONE = "phone-9"
        const val PHONE_SID = "0b6f4c1e-0000-4000-8000-00000000abcf"
    }
}
