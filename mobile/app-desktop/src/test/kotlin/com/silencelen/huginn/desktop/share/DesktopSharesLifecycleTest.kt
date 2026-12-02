package com.silencelen.huginn.desktop.share

import com.silencelen.huginn.data.Share
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The person ends a capture without pressing Stop (Quit, an update's install,
 * the shutdown hook, a crash), and the press made while this computer's Accept
 * is on its way (CONTRACT "Client rules added 12-01").
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DesktopSharesLifecycleTest {

    private class Rig(scope: TestScope, val calls: FakeCalls = FakeCalls()) {
        val counter = CountingGrabber { firstLookAfterList = firstLookAfterList ?: calls.listCalls }
        val shares = DesktopShares(
            scope = scope.backgroundScope,
            calls = calls,
            clientId = { ME },
            screens = FakeDesk(listOf(FakeScreen("\\Display0", LEFT))),
            grabber = { counter.grabber() },
            refusal = { null },
            clock = { scope.testScheduler.currentTime },
            log = {},
        )
        /** How many times the server had been asked when the first look was taken. */
        var firstLookAfterList: Int? = null
    }

    private fun live(vararg ids: String) = ids.map { share("live", client = ME, sid = it) }

    @Test
    fun `quit stops every share this computer captures, once each, and nothing is read after`() = runTest {
        val rig = Rig(this, FakeCalls().apply { list = { live(SID, "own-1") } })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        rig.shares.startOwn("build")
        advanceTimeBy(5_500); runCurrent()
        assertEquals(setOf(SID, "own-1"), rig.shares.capturing.value)
        val looked = rig.counter.looks
        assertTrue(looked > 0)

        val ended = rig.shares.endAll()
        assertEquals(setOf(SID, "own-1"), ended)
        assertEquals(listOf(SID, "own-1"), rig.calls.stopped.sorted(), "one stop per captured share")
        assertEquals(emptyList(), rig.shares.captures.value)
        advanceTimeBy(30_000); runCurrent()
        assertEquals(looked, rig.counter.looks, "no look after quit")

        assertEquals(emptySet(), rig.shares.endAll(), "the shutdown hook after quit finds nothing left")
        assertEquals(2, rig.calls.stopped.size)
        assertEquals(2_000L, DesktopShares.QUIT_MS)
    }

    @Test
    fun `quit with appd unreachable never hangs`() = runTest {
        val link = CountDownLatch(1)
        val rig = Rig(this, FakeCalls().apply { list = { live(SID) } })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        assertTrue(SID in rig.shares.capturing.value)
        // The stop never comes back: a dead link that does not even honour cancellation.
        rig.calls.stopAnswer = { link.await(); Share(id = it, state = "ended") }
        try {
            val t0 = System.nanoTime()
            rig.shares.endAll(totalMs = 300)
            val took = (System.nanoTime() - t0) / 1_000_000
            assertTrue(took < 1_500, "quit waited $took ms")
            assertEquals(listOf(SID), rig.calls.stopped.toList())
            assertFalse(SID in rig.shares.capturing.value)
        } finally {
            link.countDown()
        }
    }

    @Test
    fun `quit during an Accept on its way stops that share too, and it is never armed`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val rig = Rig(this, FakeCalls().apply {
            acceptAnswer = { answer.await(); share("accepted", client = ME) }
            list = { live(SID) }
        })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        runCurrent()
        assertEquals(setOf(SID), rig.shares.endAll())
        answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, rig.counter.looks)
        assertEquals(listOf(SID), rig.calls.stopped.toList(), "one stop, not one more when the answer lands")
    }

    @Test
    fun `at start-up the first digest stops this id's live shares that this run does not capture, and never resumes one`() = runTest {
        val rig = Rig(this)
        rig.shares.onDigest(
            listOf(
                share("accepted", client = ME, sid = "a"),
                share("live", client = ME, sid = "b"),
                share("live", client = "phone-9", sid = "c"),
                share("offered", sid = "d"),
            ),
        )
        runCurrent()
        assertEquals(listOf("a", "b"), rig.calls.stopped.sorted(), "only the ones bound to this id")
        rig.shares.onDigest(listOf(share("live", client = ME, sid = "a"), share("live", client = ME, sid = "b")))
        advanceTimeBy(30_000); runCurrent()
        assertEquals(2, rig.calls.stopped.size, "once, at start-up")
        assertEquals(0, rig.counter.looks, "never resumed")
        assertEquals(emptyList(), rig.shares.captures.value)
        assertEquals(emptyList(), rig.calls.accepted)
    }

    @Test
    fun `a later digest never stops a share this run captures`() = runTest {
        val rig = Rig(this, FakeCalls().apply { list = { live(SID) } })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        rig.shares.onDigest(live(SID))
        advanceTimeBy(5_000); runCurrent()
        assertEquals(emptyList(), rig.calls.stopped)
        assertTrue(SID in rig.shares.capturing.value)
    }

    @Test
    fun `the card's buttons are held while this computer's Accept is on its way`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val rig = Rig(this, FakeCalls().apply {
            acceptAnswer = { answer.await(); share("accepted", client = ME) }
            list = { live(SID) }
        })
        rig.shares.onDigest(listOf(share("offered")))
        assertEquals(emptySet(), rig.shares.accepting.value)
        rig.shares.accept(SID)
        assertEquals(setOf(SID), rig.shares.accepting.value, "held from the press")
        runCurrent()
        assertEquals(setOf(SID), rig.shares.accepting.value)
        answer.complete(Unit)
        runCurrent()
        assertEquals(emptySet(), rig.shares.accepting.value)
    }

    @Test
    fun `Decline during the flight is one stop once the share is bound here, and no decline call`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val rig = Rig(this, FakeCalls().apply {
            acceptAnswer = { answer.await(); share("accepted", client = ME) }
            list = { live(SID) }
        })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        runCurrent()
        rig.shares.decline(SID)
        runCurrent()
        assertEquals(emptyList(), rig.shares.offers.value, "the card closes on the press")
        answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(listOf(SID), rig.calls.stopped.toList(), "bound to this computer now: the Decline is its stop")
        assertEquals(emptyList(), rig.calls.declined.toList(), "a decline of an accepted share is a 409")
        assertEquals(0, rig.counter.looks)
    }

    @Test
    fun `a Decline that lands after the Accept armed is its Stop`() = runTest {
        val rig = Rig(this, FakeCalls().apply { list = { live(SID) } })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        val looked = rig.counter.looks
        assertTrue(looked > 0)
        rig.shares.decline(SID) // a click that raced the card closing
        advanceTimeBy(10_000); runCurrent()
        assertEquals(looked, rig.counter.looks, "no look after the press")
        assertEquals(listOf(SID), rig.calls.stopped.toList())
        assertEquals(emptyList(), rig.calls.declined.toList(), "a decline of an accepted share is a 409")
        assertFalse(SID in rig.shares.capturing.value)
    }

    @Test
    fun `Decline during a flight that another device won stops nothing`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val rig = Rig(this, FakeCalls().apply {
            acceptAnswer = { answer.await(); throw com.silencelen.huginn.data.HuginnClient.HuginnException(409, "taken: another client accepted this share") }
        })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        runCurrent()
        rig.shares.decline(SID)
        answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(emptyList(), rig.calls.stopped.toList(), "the phone's share is not this card's to end")
        assertEquals(0, rig.counter.looks)
    }

    @Test
    fun `Stop during the flight is one stop call, not two`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val rig = Rig(this, FakeCalls().apply {
            acceptAnswer = { answer.await(); share("accepted", client = ME) }
            list = { live(SID) }
        })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        runCurrent()
        rig.shares.onDigest(listOf(share("accepted", client = ME)))
        rig.shares.stop(SID)
        runCurrent()
        answer.complete(Unit)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(listOf(SID), rig.calls.stopped.toList())
        assertEquals(0, rig.counter.looks)
    }

    @Test
    fun `the first capture comes only after the server confirms the share`() = runTest {
        val rig = Rig(this, FakeCalls().apply { list = { live(SID) } })
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        advanceTimeBy(4_500); runCurrent()
        assertTrue(rig.counter.looks > 0)
        assertTrue((rig.firstLookAfterList ?: 0) > 0, "the server was asked before the first look")
    }

    @Test
    fun `a server that cannot confirm is a pause, and one that says ended is no capture at all`() = runTest {
        val rig = Rig(this)
        rig.calls.list = { throw RuntimeException("core unreachable") }
        rig.shares.onDigest(listOf(share("offered")))
        rig.shares.accept(SID)
        rig.shares.onDigest(listOf(share("accepted", client = ME))) // the digest is not the confirm
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, rig.counter.looks)
        assertTrue(SID in rig.shares.capturing.value, "armed, waiting: the bar is up with its Stop")
        rig.calls.list = { listOf(share("ended", client = ME)) }
        advanceTimeBy(5_000); runCurrent()
        assertEquals(0, rig.counter.looks)
        assertFalse(SID in rig.shares.capturing.value)
    }

    @Test
    fun `a press made on the banner during a Share screen tap wins over the tap`() = runTest {
        val rig = Rig(this, FakeCalls().apply { list = { live("own-1") } })
        rig.shares.onDigest(emptyList())
        rig.shares.startOwn("main")
        // The digest outruns the start's own answer, and the person presses Stop at once.
        rig.shares.onDigest(live("own-1"))
        rig.shares.stop("own-1")
        advanceTimeBy(10_000); runCurrent()
        assertEquals(0, rig.counter.looks)
        assertEquals(listOf("own-1"), rig.calls.stopped.toList())
    }
}
