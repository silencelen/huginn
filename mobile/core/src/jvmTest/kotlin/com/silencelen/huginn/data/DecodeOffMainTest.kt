package com.silencelen.huginn.data

import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Answers are read and decoded off the caller's thread. The caller here is a
 * single-thread dispatcher standing in for the UI thread.
 */
@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class DecodeOffMainTest {

    /** Total collector time so far, every collector of this JVM (ms). */
    private fun gcMillis(): Long =
        java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().sumOf { maxOf(0L, it.collectionTime) }

    private fun bigList(n: Int): String =
        buildString(n * 24) {
            append("""{"sessions":[""")
            for (i in 0 until n) {
                if (i > 0) append(',')
                append("""{"name":"s""").append(i).append("\"}")
            }
            append("]}")
        }

    private fun client(status: HttpStatusCode = HttpStatusCode.OK, body: () -> String) = HuginnClient(
        baseUrlProvider = { "http://appd.test" },
        tokenProvider = { "test-token" },
        transport = mockTransport("test-token") { respond(body(), status) },
    )

    private inline fun <T> onMain(block: (kotlinx.coroutines.CoroutineDispatcher) -> T): T {
        val main = newSingleThreadContext("fake-main")
        try {
            return block(main)
        } finally {
            main.close()
        }
    }

    @Test
    fun `a large body does not stall the caller's thread`() = onMain { main ->
        val body = bigList(1_500_000)
        val c = client { body }
        // What decoding this body costs when nothing else is going on.
        val lenient = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        // Twice, and the faster counts: the first run pays for a cold JIT, which
        // would make the stall look small next to it.
        val decodeMs = (0 until 2).minOf {
            val t0 = System.nanoTime()
            lenient.decodeFromString<SessionList>(body)
            (System.nanoTime() - t0) / 1_000_000
        }
        runBlocking(main) {
            var last = System.nanoTime()
            var maxGap = 0L
            val ticker = launch {
                while (isActive) {
                    val now = System.nanoTime()
                    maxGap = maxOf(maxGap, now - last)
                    last = now
                    delay(1)
                }
            }
            delay(20)
            maxGap = 0
            last = System.nanoTime()
            val started = System.nanoTime()
            // A stop-the-world collection pauses EVERY thread, the caller's too, and a 36 MB body
            // on a loaded box can take seconds of them (seen: a 5.7 s gap under a full suite run).
            // That is not the decode holding the caller's thread, so it is measured and taken out.
            val gcBefore = gcMillis()
            val got = c.sessions()
            // the ticker may not have run since the call began: count that wait too
            maxGap = maxOf(maxGap, System.nanoTime() - last)
            val gcMs = gcMillis() - gcBefore
            val total = (System.nanoTime() - started) / 1_000_000
            ticker.cancelAndJoin()
            assertEquals(1_500_000, got.size)
            val gapMs = maxGap / 1_000_000
            assertTrue(decodeMs > 150, "the body must be big enough to matter, a bare decode took $decodeMs ms")
            assertTrue(
                gapMs - gcMs < decodeMs / 3,
                "the caller's thread was blocked $gapMs ms ($gcMs ms of it collector pauses, call $total ms); a decode takes $decodeMs ms",
            )
        }
    }

    @Test
    fun `the caller resumes on its own thread and calls resolve in order`() = onMain { main ->
        val c = client { """{"sessions":[{"name":"a"}]}""" }
        runBlocking(main) {
            val seen = mutableListOf<String>()
            val first = c.sessions()
            seen += Thread.currentThread().name
            val second = c.sessions(preview = true)
            seen += Thread.currentThread().name
            assertTrue(seen.all { it.startsWith("fake-main") }, "resumed on $seen")
            assertEquals("a", first.single().name)
            assertEquals("a", second.single().name)
        }
    }

    @Test
    fun `a bad 2xx body is still NotHuginnException`() = onMain { main ->
        val c = client { "<html>not huginn</html>" }
        runBlocking(main) {
            val e = assertFailsWith<HuginnClient.NotHuginnException> { c.sessions() }
            assertFalse(e.message.orEmpty().contains("html"))
        }
    }

    @Test
    fun `a non-2xx carries the daemon's message`() = onMain { main ->
        val c = client(HttpStatusCode.Conflict) { """{"error":"nope, busy"}""" }
        runBlocking(main) {
            val e = assertFailsWith<HuginnClient.HuginnException> { c.sessions() }
            assertEquals(409, e.code)
            assertEquals("nope, busy", e.message)
        }
    }

    @Test
    fun `cancelling the caller mid-decode delivers nothing`() = onMain { main ->
        val body = bigList(1_500_000)
        val c = client { body }
        runBlocking(main) {
            val result = CompletableDeferred<List<Session>>()
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                result.complete(c.sessions())
            }
            delay(30)
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertFalse(result.isCompleted, "no result may be delivered after cancel")
            // the client still works afterwards
            val again = async { client { """{"sessions":[]}""" }.sessions() }.await()
            assertEquals(0, again.size)
        }
    }
}
