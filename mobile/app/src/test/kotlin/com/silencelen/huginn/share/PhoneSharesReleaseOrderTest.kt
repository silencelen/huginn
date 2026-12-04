package com.silencelen.huginn.share

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * R3: every stop is written down where it outlives the process and asked
 * through the latch FIRST, then the projection is released. Releasing it takes
 * the capture service out of the foreground, and Android may end a background
 * process soon after: the stop must already be on its way. The capture itself
 * ends before both, so no look follows the press.
 *
 * Deterministic: the phone's coroutines run on the test's own thread, a
 * cancelled capture runs its end inside the cancel (the worst order a real
 * thread can take), and time moves only when a test moves it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneSharesReleaseOrderTest {
    private val time = TestCoroutineScheduler()
    private val store = KeptStore()
    @Volatile private var hook: (String) -> Unit = {}
    private val r = rig(store, time) { hook(it) }

    @After fun done() = r.close()

    @Test
    fun `the person's Stop asks the stop before it releases the projection`() {
        val p = live(r)
        r.shares.stop("s1")
        assertTrue("the projection ends with the press", p.ended)
        assertAskedFirst(r)
    }

    @Test
    fun `Android's own Stop asks the stop before the projection is released here`() {
        live(r)
        r.host.onStops.getValue("s1").invoke()
        assertAskedFirst(r)
    }

    @Test
    fun `a dead projection's stop is asked before the app lets its projection go`() {
        val p = live(r)
        p.ended = true
        step()
        assertAskedFirst(r)
        assertTrue(r.shares.capturing.value.isEmpty())
    }

    @Test
    fun `the notification's Stop while a look is mid-grab asks the stop before the projection goes`() {
        val p = live(r)
        p.hold = CompletableDeferred()
        step()
        assertTrue("the next look is mid-grab", p.holding.isCompleted)
        r.shares.stop("s1")
        assertAskedFirst(r)
        assertEquals("no look after the press", 1, p.looks.get())
    }

    @Test
    fun `a Stop while a frame upload is in flight asks the stop before the projection goes`() {
        r.calls.frameGate = CompletableDeferred()
        live(r)
        r.shares.stop("s1")
        assertAskedFirst(r)
    }

    /** Guard: an upload that cannot be cancelled answers after the Stop. */
    @Test
    fun `an upload's answer after the Stop brings nothing back - no capture, no frame, no second release`() {
        val gate = CompletableDeferred<Unit>()
        r.calls.frameGate = gate
        r.calls.frameHeld = true
        val p = live(r)
        r.shares.stop("s1")
        assertAskedFirst(r)
        gate.complete(Unit)
        step(60_000)
        assertTrue(r.shares.capturing.value.isEmpty())
        assertTrue(r.shares.banners.value.isEmpty())
        assertEquals(1, r.calls.count("frame:s1"))
        assertEquals(1, p.ends.get())
        assertEquals(1, r.calls.count("stop:s1"))
    }

    @Test
    fun `Stop pressed twice asks one stop, writes it down once, and lets the projection go once`() {
        val p = live(r)
        r.shares.stop("s1")
        r.shares.stop("s1")
        assertAskedFirst(r)
        assertEquals(1, p.ends.get())
        assertEquals(listOf("s1"), store.added)
    }

    @Test
    fun `the notification's Stop and Android's Stop at once ask one stop and let the projection go once`() {
        repeat(40) { i ->
            val s = KeptStore()
            val q = rig(s, TestCoroutineScheduler())
            try {
                val p = live(q)
                val go = CountDownLatch(1)
                val a = thread { go.await(); q.shares.stop("s1") }
                val b = thread { go.await(); q.host.onStops.getValue("s1").invoke() }
                go.countDown()
                a.join(5_000)
                b.join(5_000)
                assertEquals("run $i: one stop", 1, q.calls.count("stop:s1"))
                assertEquals("run $i: one release", 1, p.ends.get())
                assertAskedFirst(q)
            } finally {
                q.close()
            }
        }
    }

    @Test
    fun `a stop that cannot be written down is still asked, the projection still goes once, and nothing crashes`() {
        store.breaks = IOException("disk full")
        val p = live(r)
        r.shares.stop("s1")
        assertEquals(1, p.ends.get())
        assertEquals(1, r.calls.count("stop:s1"))
        assertTrue("the failed write is reported", r.lines.any { "could not be written down" in it })
        assertTrue(r.escaped.isEmpty())
    }

    /** Guard: the latch keeps a stop call that breaks at once to itself. */
    @Test
    fun `a stop call that breaks at once is reported, and the projection still goes once`() {
        r.calls.stopBreaks = IllegalStateException("broken client")
        val p = live(r)
        r.shares.stop("s1")
        assertEquals(1, p.ends.get())
        assertTrue(r.shares.notes.value["s1"].orEmpty().startsWith("Could not stop"))
        assertTrue(r.escaped.isEmpty())
    }

    @Test
    fun `Android's Stop arriving while the capture ends on its dead projection still asks first, once`() {
        val p = live(r)
        // Android's onStop lands between the capture taking itself out and its own stop.
        hook = { if ("ended under it" in it) r.host.onStops.getValue("s1").invoke() }
        p.ended = true
        step()
        assertAskedFirst(r)
        assertEquals(1, p.ends.get())
    }

    @Test
    fun `a 404 on the stop has landed - released once, crossed off, never asked again`() {
        r.calls.stopFailures.set(1)
        r.calls.stopCode = 404
        val p = live(r)
        r.shares.stop("s1")
        step(60_000)
        assertEquals(1, r.calls.count("stop:s1"))
        assertEquals(1, p.ends.get())
        assertTrue(store.pending().isEmpty())
        assertAskedFirst(r)
    }

    @Test
    fun `the service going away writes its stop down before it lets the projection go`() {
        val p = live(r)
        r.shares.endHere("the capture service ended")
        assertEquals(1, p.ends.get())
        assertEquals("written down at the release", listOf(true), written(r))
        runBlocking { withTimeout(5_000) { r.calls.firstStop.await() } }
    }

    private fun step(ms: Long = 10) {
        time.advanceTimeBy(ms)
        time.runCurrent()
    }

    companion object {
        private val seen = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Rig, MutableList<Pair<Boolean, Int>>>())

        fun rig(store: KeptStore, time: TestCoroutineScheduler, line: (String) -> Unit = {}): Rig =
            Rig(context = UnconfinedTestDispatcher(time), store = store, clock = { time.currentTime }, line = line)

        /** A capture of s1, one frame sent; each end of its projection notes what s1's stop was then. */
        fun live(r: Rig): FakeProjection {
            val at = CopyOnWriteArrayList<Pair<Boolean, Int>>()
            seen[r] = at
            r.host.made = { p ->
                p.onEnd = {
                    r.calls.log += "end:s1"
                    at += ("s1" in (r.store as KeptStore).added) to r.calls.count("stop:s1")
                }
            }
            r.calls.listed = listOf(bound())
            r.shares.accept("s1")
            r.shares.consented("s1", r.grant)
            assertEquals("one frame", 1, r.calls.count("frame:s1"))
            return r.projection()
        }

        fun written(r: Rig): List<Boolean> = seen.getValue(r).map { it.first }

        /** The projection went once, and by then the stop was written down and its call made. */
        fun assertAskedFirst(r: Rig) {
            val order = r.calls.log.filter { it == "stop:s1" || it == "end:s1" }
            assertEquals("the stop is asked before the projection goes", listOf("stop:s1", "end:s1"), order.take(2))
            val at = seen.getValue(r)
            assertEquals("one release", 1, at.size)
            assertTrue("written down before the release", at.single().first)
        }
    }
}
