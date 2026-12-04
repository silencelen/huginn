package com.silencelen.huginn.share

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The three release orders of PhoneSharesReleaseOrderTest on REAL threads,
 * many times over: the capture's own end runs on another thread than the
 * press, as on a phone. Every wait is on a latch, never on a clock.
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
        runBlocking { withTimeout(5_000) { r.calls.firstFrame.await() } }
        return Live(r, r.projection(), released, writtenFirst)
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
                    runBlocking { withTimeout(5_000) { l.released.await() } }
                    val o = l.r.calls.log.filter { it == "stop:s1" || it == "end:s1" }
                    if (o.take(2) != listOf("stop:s1", "end:s1") || l.writtenFirst.toList() != listOf(true)) {
                        bad += "run $i case $case: $o written first ${l.writtenFirst}"
                    }
                } catch (e: Throwable) {
                    bad += "run $i case $case: ${e.message}"
                } finally {
                    l.r.close()
                }
            }
        }
        assertEquals("", bad.joinToString("; "))
    }
}
