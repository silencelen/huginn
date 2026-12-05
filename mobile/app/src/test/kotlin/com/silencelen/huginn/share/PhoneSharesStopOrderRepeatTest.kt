package com.silencelen.huginn.share

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext

/**
 * The phone's coroutines on a pool of their own. The thread [hold] names is
 * paused in its next dispatch, right after it handed that coroutine to the
 * pool, until [go]: as if the system paused that thread there.
 */
private class Pausing : CoroutineDispatcher() {
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "pausing").apply { isDaemon = true } }
    @Volatile var hold: Thread? = null
    val paused = CountDownLatch(1)
    val go = CountDownLatch(1)

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        pool.execute(block)
        if (Thread.currentThread() === hold) {
            hold = null
            paused.countDown()
            go.await(EVENT_MS, TimeUnit.MILLISECONDS)
        }
    }
}

/**
 * The three release orders of PhoneSharesReleaseOrderTest on REAL threads,
 * many times over: the capture's own end runs on another thread than the
 * press, as on a phone. Every wait is on a latch, never on a clock. Each run
 * checks what is promised ([verdict]).
 */
class PhoneSharesStopOrderRepeatTest {

    private class Live(val r: Rig, val p: FakeProjection, val released: CompletableDeferred<Unit>, val writtenFirst: CopyOnWriteArrayList<Boolean>)

    private fun live(): Live {
        val store = KeptStore()
        val r = Rig(store = store)
        val released = CompletableDeferred<Unit>()
        val writtenFirst = CopyOnWriteArrayList<Boolean>()
        r.host.made = { p ->
            p.onEnd = {
                r.calls.log += "end:s1"
                writtenFirst += "s1" in store.added
                released.complete(Unit)
            }
        }
        r.calls.listed = listOf(bound())
        r.shares.accept("s1")
        r.shares.consented("s1", r.grant)
        runBlocking { withTimeout(EVENT_MS) { r.calls.firstFrame.await() } }
        return Live(r, r.projection(), released, writtenFirst)
    }

    /**
     * What a run must show once its projection went (null: all of it), which is
     * what the phone promises: the stop written down before the release, the
     * projection released once, one stop call. Which of the call and the release
     * comes first is not promised: when another path's call for the share is on
     * its way (the Accept's own, below), the release joins it, and the call is
     * made a moment later on that path's thread. The order of the two is checked
     * where the code makes it deterministic, in PhoneSharesReleaseOrderTest.
     */
    private fun verdict(l: Live): String? {
        val landed = runCatching {
            eventually(EVENT_MS, "the stop call to land") { l.r.store.pending().isEmpty() && l.r.calls.count("stop:s1") >= 1 }
        }
        val o = l.r.calls.log.filter { it == "stop:s1" || it == "end:s1" }
        return when {
            l.writtenFirst.toList() != listOf(true) -> "$o written first ${l.writtenFirst}"
            l.p.ends.get() != 1 -> "$o: ${l.p.ends.get()} releases"
            landed.isFailure -> "$o: ${landed.exceptionOrNull()}"
            o.count { it == "stop:s1" } != 1 -> "$o: not one stop call"
            else -> null
        }
    }

    @Test
    fun `the three release orders hold twenty-five times each`() {
        val bad = ArrayList<String>()
        repeat(25) { i ->
            for (case in 0..2) {
                val l = live()
                try {
                    when (case) {
                        0 -> l.r.shares.stop("s1")
                        1 -> l.r.host.onStops.getValue("s1").invoke()
                        else -> l.p.ended = true
                    }
                    runBlocking { withTimeout(EVENT_MS) { l.released.await() } }
                    verdict(l)?.let { bad += "run $i case $case: $it" }
                } catch (e: Throwable) {
                    bad += "run $i case $case: ${e.message}"
                } finally {
                    l.r.close()
                }
            }
        }
        assertEquals("", bad.joinToString("; "))
    }

    /**
     * Deterministic, every step on a latch: the desktop 2.19.0 gate's run 19
     * case 1. The Accept's thread is paused right after it started the capture;
     * Android's Stop marks the share stopped and is paused where it publishes;
     * the Accept goes on, sees the press and asks the stop itself, and that call
     * is paused on its way. The Stop then finds a call on its way: the stop is
     * written down and asked, so it lets the projection go, and the call is made
     * a moment later on the Accept's thread. Written down first, released once,
     * one call: what is promised.
     */
    @Test
    fun `Android's Stop while the Accept's own stop is on its way - written first, released once, one call`() {
        val pausing = Pausing()
        val store = KeptStore()
        val r = Rig(context = pausing, store = store)
        val released = CompletableDeferred<Unit>()
        val writtenFirst = CopyOnWriteArrayList<Boolean>()
        val inCall = CountDownLatch(1)
        val callGo = CountDownLatch(1)
        val publishing = CountDownLatch(1)
        val letPublish = CountDownLatch(1)
        try {
            r.host.made = { p -> p.onEnd = { r.calls.log += "end:s1"; writtenFirst += "s1" in store.added; released.complete(Unit) } }
            r.calls.listed = listOf(bound())
            // The capture stays in its first upload, so only the Stop lets the projection go.
            r.calls.frameGate = CompletableDeferred()
            r.calls.accept = { id -> pausing.hold = Thread.currentThread(); bound(id) }
            r.calls.beforeStop = { inCall.countDown(); callGo.await(EVENT_MS, TimeUnit.MILLISECONDS) }
            r.shares.accept("s1")
            r.shares.consented("s1", r.grant)
            runBlocking { withTimeout(EVENT_MS) { r.calls.firstFrame.await() } }
            assertTrue("the Accept is paused after it started the capture", pausing.paused.await(EVENT_MS, TimeUnit.MILLISECONDS))
            val holder = thread(name = "holder") { synchronized(r.shares) { publishing.countDown(); letPublish.await(EVENT_MS, TimeUnit.MILLISECONDS) } }
            assertTrue(publishing.await(EVENT_MS, TimeUnit.MILLISECONDS))
            val binder = thread(name = "huginn-share") { r.host.onStops.getValue("s1").invoke() }
            eventually(EVENT_MS, "the Stop waits to publish") {
                binder.state == Thread.State.BLOCKED && binder.stackTrace.any { it.methodName == "publish" }
            }
            assertEquals("nothing asked yet", 0, r.calls.count("stop:s1"))
            pausing.go.countDown()
            assertTrue("the Accept's stop is on its way", inCall.await(EVENT_MS, TimeUnit.MILLISECONDS))
            letPublish.countDown()
            runBlocking { withTimeout(EVENT_MS) { released.await() } }
            callGo.countDown()
            binder.join(EVENT_MS)
            holder.join(EVENT_MS)
            assertNull(verdict(Live(r, r.projection(), released, writtenFirst)))
            assertTrue(r.escaped.isEmpty())
        } finally {
            letPublish.countDown()
            callGo.countDown()
            pausing.go.countDown()
            r.close()
        }
    }
}
