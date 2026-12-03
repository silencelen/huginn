package com.silencelen.huginn.desktop.share

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

/**
 * The watch every capture asks (M3, M6): the probe behind it is a native call
 * (Windows) or process calls (Linux). It runs off the UI thread, not more often
 * than its gap, its answer is shared inside the gap, it never throws, and a
 * "cannot tell" is logged once for the life of the watch, never per look.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LockWatchTest {

    @Test
    fun `the probe is asked at most once per gap, every question inside it sharing the answer`() = runTest {
        val at = Collections.synchronizedList(mutableListOf<Long>())
        val w = LockWatch(
            probe = { at += testScheduler.currentTime; LockReading(LockState.UNLOCKED) },
            gapMs = 2_000,
            io = EmptyCoroutineContext,
            clock = { testScheduler.currentTime },
            log = {},
        )
        repeat(20) {
            assertEquals(LockState.UNLOCKED, w.state(fresh = false))
            advanceTimeBy(100)
        }
        assertEquals(listOf(0L), at.toList(), "asked more often than every 2 s")
        w.state(fresh = false) // 2 s after the first: due
        assertEquals(listOf(0L, 2_000L), at.toList())
        advanceTimeBy(10_000)
        w.state(fresh = false)
        assertEquals(listOf(0L, 2_000L, 12_000L), at.toList())
    }

    /** A capture's first question: the answer must come from a probe made after it was asked, and the gap still holds. */
    @Test
    fun `a fresh question waits for the gap, then asks - never an older answer, never sooner`() = runTest {
        val at = Collections.synchronizedList(mutableListOf<Long>())
        var now = LockState.UNLOCKED
        val w = LockWatch(
            probe = { at += testScheduler.currentTime; LockReading(now) },
            gapMs = 2_000,
            io = EmptyCoroutineContext,
            clock = { testScheduler.currentTime },
            log = {},
        )
        assertEquals(LockState.UNLOCKED, w.state(fresh = false))
        advanceTimeBy(500)
        now = LockState.LOCKED
        assertEquals(LockState.UNLOCKED, w.state(fresh = false), "inside the gap a plain question shares the last answer")
        val fresh = async { w.state(fresh = true) }
        advanceTimeBy(1_499); runCurrent()
        assertFalse(fresh.isCompleted, "a fresh question took the answer of a probe made before it was asked")
        advanceTimeBy(1); runCurrent()
        assertEquals(LockState.LOCKED, fresh.await())
        assertEquals(listOf(0L, 2_000L), at.toList(), "the probe was asked sooner than its gap")
    }

    @Test
    fun `a fresh question after the gap asks at once`() = runTest {
        val at = Collections.synchronizedList(mutableListOf<Long>())
        val w = LockWatch(
            probe = { at += testScheduler.currentTime; LockReading(LockState.UNLOCKED) },
            gapMs = 2_000,
            io = EmptyCoroutineContext,
            clock = { testScheduler.currentTime },
            log = {},
        )
        w.state(fresh = true)
        advanceTimeBy(2_500)
        w.state(fresh = true)
        assertEquals(listOf(0L, 2_500L), at.toList())
    }

    @Test
    fun `a probe that throws is UNKNOWN, never thrown, and logged once`() = runTest {
        for (fault in listOf<Throwable>(
            IllegalStateException("loginctl said nothing"),
            UnsatisfiedLinkError("Unable to load library 'Wtsapi32'"),
            NoClassDefFoundError("java/util/logging/Logger"),
            ExceptionInInitializerError("com.sun.jna.Native"),
        )) {
            val logs = Collections.synchronizedList(mutableListOf<String>())
            val asked = AtomicInteger()
            val w = LockWatch(
                probe = { asked.incrementAndGet(); throw fault },
                gapMs = 0,
                io = EmptyCoroutineContext,
                clock = { testScheduler.currentTime },
                log = { logs += it },
            )
            repeat(50) { assertEquals(LockState.UNKNOWN, w.state(fresh = it == 0)) }
            assertTrue(asked.get() >= 1)
            assertEquals(1, logs.size, "${fault::class.simpleName}: logged ${logs.size} times: $logs")
        }
    }

    @Test
    fun `cannot tell is logged once for the watch's life, even when it comes and goes`() = runTest {
        val logs = Collections.synchronizedList(mutableListOf<String>())
        var n = 0
        val w = LockWatch(
            probe = { if (n++ % 2 == 0) LockReading(LockState.UNKNOWN, "no loginctl; no session bus") else LockReading(LockState.UNLOCKED) },
            gapMs = 0,
            io = EmptyCoroutineContext,
            clock = { testScheduler.currentTime },
            log = { logs += it },
        )
        repeat(40) { w.state(fresh = false) }
        assertEquals(1, logs.size, "logged ${logs.size} times: $logs")
        assertTrue("no loginctl" in logs.single(), "the line does not say why: ${logs.single()}")
    }

    /** The probe blocks (a process call, a native call): never on the UI thread, never on the thread that asks. */
    @Test
    fun `the probe runs off the UI thread and off the caller's thread`() {
        val onEdt = AtomicBoolean(true)
        val probeThread = AtomicReference<Thread>()
        val w = LockWatch(
            probe = {
                onEdt.set(SwingUtilities.isEventDispatchThread())
                probeThread.set(Thread.currentThread())
                LockReading(LockState.UNLOCKED)
            },
            gapMs = 0,
            log = {},
        )
        val caller = AtomicReference<Thread>()
        val answer = AtomicReference<LockState>()
        SwingUtilities.invokeAndWait {
            caller.set(Thread.currentThread())
            answer.set(runBlocking { w.state(fresh = true) })
        }
        assertEquals(LockState.UNLOCKED, answer.get())
        assertFalse(onEdt.get(), "the probe ran on the UI thread")
        assertNotSame(caller.get(), probeThread.get(), "the probe ran on the caller's thread")
    }

    /** Two captures asking at once make one probe, not two. */
    @Test
    fun `questions at the same time make one probe`() {
        val probes = AtomicInteger()
        val w = LockWatch(
            probe = { probes.incrementAndGet(); Thread.sleep(200); LockReading(LockState.UNLOCKED) },
            gapMs = 2_000,
            log = {},
        )
        val answers = runBlocking {
            (1..5).map { async(Dispatchers.Default) { w.state(fresh = false) } }.awaitAll()
        }
        assertEquals(List(5) { LockState.UNLOCKED }, answers)
        assertEquals(1, probes.get(), "${probes.get()} probes for questions asked together")
    }
}
