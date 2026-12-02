package com.silencelen.huginn.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Checker (C3, the latch moved into :core). C2-fix4's rule: the person's
 * explicit Stop is asked again until it lands, for ANY share. A press made while
 * a stop this client ORIGINATED (the start-up reconcile, a capture that cannot go
 * on, the capture service going away, Quit) is on its way joins that call; the
 * call used to fix `person` when it was made, so when it failed nothing asked
 * again and the person's Stop was dropped. The call becomes the person's: if it
 * fails, their ladder takes over at once, with no Quit (the phone has none).
 */
class ShareStopsPressTest {
    /** The first stop call waits for [first] and then answers as [firstAnswer] says; every later one lands. */
    private class Calls(
        private val first: CompletableDeferred<Unit>,
        private val firstAnswer: () -> Share = { throw HuginnClient.HuginnException(500, "no answer") },
    ) : ShareCalls {
        val stops = AtomicInteger()

        override suspend fun stopShare(id: String): Share {
            if (stops.incrementAndGet() == 1) {
                first.await()
                return firstAnswer()
            }
            return Share(id = id, state = "ended")
        }

        override suspend fun shares(): List<Share> = emptyList()
        override suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share = error("unused")
        override suspend fun declineShare(id: String): Share = error("unused")
        override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share = error("unused")
        override suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend = error("unused")
    }

    private fun waitFor(ms: Long = 2_000, check: () -> Boolean) {
        val until = System.currentTimeMillis() + ms
        while (!check() && System.currentTimeMillis() < until) Thread.sleep(10)
    }

    @Test
    fun `a Stop pressed while an originated stop is on its way is asked again when that call fails`() {
        val firstFails = CompletableDeferred<Unit>()
        val calls = Calls(firstFails)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val stops = ShareStops(calls, scope, log = {}, ladder = { 20L })
            // Originated: the reconcile, a dead capture or the service going away.
            stops.ask("s1")
            // The person presses Stop (banner, notification) while that call is on its way.
            stops.press("s1")
            assertNull(stops.ask("s1"), "one call on its way: the press joins it")
            assertTrue(stops.call("s1")!!.person, "the call on its way became the person's")
            // The call the press joined fails.
            firstFails.complete(Unit)
            waitFor { calls.stops.get() >= 2 }
            assertEquals(2, calls.stops.get(), "the person's Stop was never asked again after the call it joined failed")
            waitFor { stops.call("s1")?.landed == true }
            Thread.sleep(100)
            assertEquals(2, calls.stops.get(), "a Stop that landed was asked again")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a press that joins an originated stop which lands asks nothing more`() {
        val lands = CompletableDeferred<Unit>()
        val calls = Calls(lands, firstAnswer = { Share(id = "s1", state = "ended") })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val stops = ShareStops(calls, scope, log = {}, ladder = { 20L })
            stops.ask("s1")
            stops.press("s1")
            assertNull(stops.ask("s1"))
            lands.complete(Unit)
            waitFor { stops.call("s1")?.landed == true }
            Thread.sleep(150)
            assertEquals(1, calls.stops.get(), "the joined call landed: nothing is asked again")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a 404 on the joined call has landed - nothing left to stop`() {
        val gone = CompletableDeferred<Unit>()
        val calls = Calls(gone, firstAnswer = { throw HuginnClient.HuginnException(404, "no such share") })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val stops = ShareStops(calls, scope, log = {}, ladder = { 20L })
            stops.ask("s1")
            stops.press("s1")
            gone.complete(Unit)
            waitFor { stops.call("s1")?.landed == true }
            Thread.sleep(150)
            assertEquals(1, calls.stops.get(), "a 404 is appd's answer: not asked again")
        } finally {
            scope.cancel()
        }
    }
}
