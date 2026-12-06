package com.silencelen.huginn.share

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** pending() read while another thread crosses the same line off must never throw (a set copied while it empties). */
class MemoryStopStoreRaceTest {
    @Test
    fun `pending beside a thread adding and removing one id never throws`() {
        val store = MemoryStopStore()
        val stop = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)
        val writer = Thread {
            while (!stop.get()) {
                store.add("s1")
                store.remove("s1")
            }
        }
        val reader = Thread {
            try {
                var n = 0
                while (n < 3_000_000 && !stop.get()) {
                    val p = store.pending()
                    check(p.size <= 1)
                    n++
                }
            } catch (t: Throwable) {
                failure.set(t)
            }
        }
        writer.start()
        reader.start()
        reader.join(60_000)
        stop.set(true)
        writer.join(10_000)
        assertNull("pending() threw: ${failure.get()}", failure.get())
        assertTrue(!reader.isAlive)
    }
}
