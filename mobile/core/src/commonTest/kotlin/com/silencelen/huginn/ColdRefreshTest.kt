package com.silencelen.huginn

import com.silencelen.huginn.data.COLD_REFRESH_LIMIT
import com.silencelen.huginn.data.runBounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A cold start asks for the session list at once, beside `status`, and not
 * behind it. kotlin.test order: `assertEquals(expected, actual, message)`.
 */
class ColdRefreshTest {

    @Test
    fun `the list's request starts at once while status takes 600 ms`() = runTest {
        val startedAt = mutableMapOf<String, Long>()
        val steps = listOf<suspend () -> Unit>(
            { startedAt["sessions"] = currentTime; delay(300) },
            { startedAt["status"] = currentTime; delay(600) },
            { startedAt["chats"] = currentTime; delay(80) },
        )
        runBounded(COLD_REFRESH_LIMIT, steps)
        assertEquals(0L, startedAt["sessions"], "the list waited behind another call")
        assertEquals(0L, startedAt["status"])
        assertEquals(0L, startedAt["chats"])
        assertEquals(600L, currentTime, "all ran side by side, so the whole takes as long as the slowest")
    }

    @Test
    fun `never more than four in flight, and it returns only when all have ended`() = runTest {
        var now = 0
        var peak = 0
        var done = 0
        val gates = List(10) { CompletableDeferred<Unit>() }
        val steps = gates.map { gate ->
            val s: suspend () -> Unit = { now++; peak = maxOf(peak, now); gate.await(); now--; done++ }
            s
        }
        val whole = async { runBounded(COLD_REFRESH_LIMIT, steps) }
        runCurrent()
        assertEquals(4, now, "four at once, the rest queued")
        assertEquals(4, peak)
        for (g in gates) { g.complete(Unit); runCurrent() }
        whole.await()
        assertEquals(10, done)
        assertEquals(4, peak, "peak in flight")
        assertTrue(COLD_REFRESH_LIMIT <= 4)
    }

    @Test
    fun `the end is not reported while a step is still running`() = runTest {
        val slow = CompletableDeferred<Unit>()
        val whole = async { runBounded(COLD_REFRESH_LIMIT, listOf({ }, { slow.await() })) }
        runCurrent()
        assertFalse(whole.isCompleted, "returned before the slow call ended")
        slow.complete(Unit)
        whole.await()
    }

    @Test
    fun `one step failing cancels none of the others`() = runTest {
        var ran = 0
        val steps = listOf<suspend () -> Unit>(
            { throw IllegalStateException("the list failed") },
            { delay(50); ran++ },
            { ran++ },
            { delay(10); ran++ },
            { delay(10); ran++ },
            { ran++ },
        )
        runBounded(COLD_REFRESH_LIMIT, steps)
        assertEquals(5, ran)
    }

    @Test
    fun `a cancelled refresh still cancels`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val whole = async { runBounded(COLD_REFRESH_LIMIT, listOf({ gate.await() })) }
        runCurrent()
        whole.cancel()
        assertFailsWith<CancellationException> { whole.await() }
    }
}
