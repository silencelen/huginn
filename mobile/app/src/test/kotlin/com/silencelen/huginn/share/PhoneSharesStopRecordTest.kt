package com.silencelen.huginn.share

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Stop outlives the process that took it: Android may end the process right
 * after the projection goes, before the stop call has left it. The stop was
 * written down first, so the next process (a new PhoneShares over the same
 * record) asks it again at its start, until it lands, once per process.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PhoneSharesStopRecordTest {
    private val store = KeptStore()
    private val rigs = ArrayList<Rig>()

    @After fun done() = rigs.forEach { it.close() }

    /** A process whose stop calls never leave it: it ends with them on their way. */
    private fun dying(): Rig = PhoneSharesReleaseOrderTest.rig(store, TestCoroutineScheduler()).also {
        rigs += it
        it.calls.stopGate = CompletableDeferred()
    }

    private fun next(time: TestCoroutineScheduler = TestCoroutineScheduler(), firstDigest: Boolean = false): Rig =
        Rig(context = kotlinx.coroutines.test.UnconfinedTestDispatcher(time), store = store, clock = { time.currentTime }, firstDigest = firstDigest)
            .also { rigs += it }

    @Test
    fun `a Stop whose call never left is sent by the next process, even when its start-up list has no answer`() {
        val old = dying()
        PhoneSharesReleaseOrderTest.live(old)
        old.shares.stop("s1")
        assertEquals(setOf("s1"), store.pending())
        old.close()
        val r = next()
        r.calls.sharesFail = true
        runBlocking { r.shares.reconcileAtStart() }
        assertEquals(1, r.calls.count("stop:s1"))
        assertTrue("landed: crossed off", store.pending().isEmpty())
    }

    @Test
    fun `the person's Stop of another device's share is sent by the next process too, on its first digest`() {
        val old = dying()
        old.shares.onDigest(listOf(bound("s9", to = "laptop-9", state = "live")))
        old.shares.stop("s9")
        old.close()
        val r = next()
        // Not bound here: the start-up reconcile alone would never stop it.
        r.shares.onDigest(listOf(bound("s9", to = "laptop-9", state = "live")))
        assertEquals(1, r.calls.count("stop:s9"))
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun `the next process asks it again until it lands, and only once per process`() {
        val old = dying()
        PhoneSharesReleaseOrderTest.live(old)
        old.shares.stop("s1")
        old.close()
        val time = TestCoroutineScheduler()
        val r = next(time)
        r.calls.stopFailures.set(1)
        runBlocking { r.shares.reconcileAtStart() }
        assertEquals(1, r.calls.count("stop:s1"))
        assertEquals("not landed: still written down", setOf("s1"), store.pending())
        time.advanceTimeBy(1_000)
        time.runCurrent()
        assertEquals(2, r.calls.count("stop:s1"))
        assertTrue(store.pending().isEmpty())
        r.shares.onDigest(listOf(bound()))
        time.advanceTimeBy(60_000)
        assertEquals("not asked again by the digest", 2, r.calls.count("stop:s1"))
    }

    /** Guard: a stop that landed (its 404 too) leaves nothing for the next process. */
    @Test
    fun `a stop that landed is crossed off - the next process asks nothing`() {
        val old = PhoneSharesReleaseOrderTest.rig(store, TestCoroutineScheduler()).also { rigs += it }
        PhoneSharesReleaseOrderTest.live(old)
        old.shares.stop("s1")
        assertTrue(store.pending().isEmpty())
        old.close()
        val r = next(firstDigest = true)
        runBlocking { r.shares.reconcileAtStart() }
        assertEquals(0, r.calls.count("stop:"))
    }
}
