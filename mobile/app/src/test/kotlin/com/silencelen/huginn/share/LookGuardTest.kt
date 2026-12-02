package com.silencelen.huginn.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * R3: no read of a closed reader. ScreenProjection's release takes the same lock
 * a look holds while it copies a plane ([LookGuard]): a release waits for the
 * look in progress, and a look after the release answers ENDED without touching
 * the reader (nor making a new one: followRotation runs inside the look).
 */
class LookGuardTest {

    @Test
    fun `a release waits for the look that is copying a plane, and closes after it`() {
        val guard = LookGuard()
        val events = CopyOnWriteArrayList<String>()
        val copying = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val look = thread {
            guard.look("ENDED") {
                events += "copy-start"
                copying.countDown()
                finish.await(5, TimeUnit.SECONDS)
                events += "copy-end"
                "look"
            }
        }
        assertTrue(copying.await(5, TimeUnit.SECONDS))
        val release = thread { guard.release { events += "close" } }
        Thread.sleep(150)
        assertEquals("the reader was closed under a look", listOf("copy-start"), events.toList())
        finish.countDown()
        look.join(5_000)
        release.join(5_000)
        assertEquals(listOf("copy-start", "copy-end", "close"), events.toList())
    }

    @Test
    fun `a look after the release answers ENDED without touching the reader`() {
        val guard = LookGuard()
        assertTrue(guard.release {})
        val touched = AtomicInteger()
        assertEquals("ENDED", guard.look("ENDED") { touched.incrementAndGet(); "look" })
        assertEquals("the reader (or a new one) was touched after the release", 0, touched.get())
        assertTrue(guard.released)
    }

    @Test
    fun `the release runs once`() {
        val guard = LookGuard()
        val closes = AtomicInteger()
        assertTrue(guard.release { closes.incrementAndGet() })
        assertFalse(guard.release { closes.incrementAndGet() })
        assertEquals(1, closes.get())
    }

    @Test
    fun `before the release a look runs`() {
        val guard = LookGuard()
        assertEquals("look", guard.look("ENDED") { "look" })
        assertFalse(guard.released)
    }
}
