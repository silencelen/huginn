package com.silencelen.huginn.data

import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking

/**
 * Hostile checks on decoding off the caller's thread.
 *
 * 1. Two reads of the same route used to be decoded on the caller's (UI)
 *    thread in the order their answers arrived, so the last answer to arrive
 *    was the last one applied. Decoded in parallel elsewhere, a big older
 *    answer can finish after a small newer one, and a caller that applies
 *    "last write wins" is left showing the older rows.
 * 2. A `runCatching { decode(...) }` inside the client used to wrap code that
 *    could not suspend. It now wraps a dispatcher hop, so a caller cancelled
 *    while its answer is decoded has the cancellation swallowed and is handed
 *    a made-up answer, which its own `onSuccess`/`onFailure` then writes.
 */
@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class DecodeOrderChecksTest {

    /** [Dispatchers.Default], and says when the next piece of work reaches it. */
    private class Watched : CoroutineDispatcher() {
        @Volatile var next: CompletableDeferred<Unit>? = null
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            Dispatchers.Default.dispatch(context, block)
            next?.let { next = null; it.complete(Unit) }
        }
    }

    /** Cancels [victim] at the moment its answer is handed over to be decoded. */
    private class CancelAtDecode : CoroutineDispatcher() {
        @Volatile var victim: Job? = null
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            victim?.let { victim = null; it.cancel() }
            Dispatchers.Default.dispatch(context, block)
        }
    }

    private fun rows(key: String, n: Int, prefix: String): String = buildString(n * 22) {
        append("{\"").append(key).append("\":[")
        for (i in 0 until n) {
            if (i > 0) append(',')
            append(if (key == "chats") "{\"id\":\"" else "{\"name\":\"").append(prefix).append(i).append("\"}")
        }
        append("]}")
    }

    private fun client(work: CoroutineDispatcher, status: HttpStatusCode, answer: (Int) -> String) =
        AtomicInteger().let { hits ->
            HuginnClient(
                baseUrlProvider = { "http://appd.test" },
                tokenProvider = { "test-token" },
                transport = mockTransport("test-token") { respond(answer(hits.incrementAndGet()), status) },
                workDispatcher = work,
            )
        }

    /**
     * A warm-up read, then an OLDER read whose answer is [BIG] rows, then a
     * NEWER read sent only once the older answer is in (its body is being
     * read off the wire's buffer). Each applies what it got the way the view
     * models do. Returns the sizes in the order they were applied, and how
     * many requests went out.
     */
    private fun race(key: String, share: Boolean, fetch: suspend (HuginnClient) -> Int): Pair<List<Int>, Int> {
        val big = rows(key, BIG, "old")
        val small = rows(key, 1, "new")
        val work = Watched()
        var sent = 0
        val c = client(work, HttpStatusCode.OK) { n -> sent = n; if (n == 2) big else small }
        val main = newSingleThreadContext("fake-main")
        try {
            return runBlocking(main) {
                val applied = mutableListOf<Int>()
                fetch(c)
                // Its own job, not a child of this block: InFlight's supervisor
                // never completes, and runBlocking would wait on it forever.
                val sharedJob = Job()
                val one = InFlight<Int>(CoroutineScope(main + sharedJob))
                val read: suspend () -> Int = { if (share) one.get { fetch(c) } else fetch(c) }
                val olderIn = CompletableDeferred<Unit>().also { work.next = it }
                val older = launch { runCatching { read() }.onSuccess { applied += it } }
                olderIn.await()
                val newer = launch { runCatching { read() }.onSuccess { applied += it } }
                joinAll(older, newer)
                sharedJob.cancel()
                applied.toList() to sent
            }
        } finally {
            main.close()
        }
    }

    // ---------------------------------------------------------------- order

    // DEFECT (red): AppStore.refreshSessions on the desktop has no guard; a
    // poll tick and the refresh after an archive/kill/rename run at once.
    @Test
    fun `session list - an older big answer must not land after a newer small one`() {
        val (applied, _) = race("sessions", share = false) { it.sessions(preview = true).size }
        assertEquals(
            listOf(BIG, 1), applied,
            "answers must land in the order they arrived; last applied = ${applied.lastOrNull()} rows (the older answer)",
        )
    }

    // DEFECT (red): refreshAll's and refreshChats' `client.chats()` on the
    // phone, and the desktop's refreshChats, apply `_chats.value = it` unguarded.
    @Test
    fun `chats - an older big answer must not land after a newer small one`() {
        val (applied, _) = race("chats", share = false) { it.chats().size }
        assertEquals(
            listOf(BIG, 1), applied,
            "answers must land in the order they arrived; last applied = ${applied.lastOrNull()} chats (the older answer)",
        )
    }

    // GUARD (cannot be red): the phone's session list goes through one
    // InFlight, so a second reader joins the read on the wire instead of
    // racing it; there is no newer answer for the older one to overwrite.
    @Test
    fun `guard - a shared in-flight session read cannot land out of order`() {
        val (applied, sent) = race("sessions", share = true) { it.sessions(preview = true).size }
        assertEquals(2, sent, "warm-up plus ONE shared read on the wire")
        assertEquals(listOf(BIG, BIG), applied)
    }

    // ---------------------------------------------------------- cancellation

    // DEFECT (red): HuginnClient.queue (409 branch) swallows the cancellation
    // in `runCatching { decode<Queued>(text) }` and returns reason "busy".
    @Test
    fun `a caller cancelled mid-decode is never handed a made-up busy`() {
        val work = CancelAtDecode()
        val c = client(work, HttpStatusCode.Conflict) {
            """{"queued":false,"reason":"attached","error":"a reader is typing in it"}"""
        }
        var written: Queued? = null
        runBlocking {
            val job = launch(start = CoroutineStart.LAZY) {
                runCatching { c.setSessionFast("s1", true) }.onSuccess { written = it }
            }
            work.victim = job
            job.start()
            job.join()
            assertTrue(job.isCancelled)
        }
        assertTrue(
            written == null || written?.reason == "attached",
            "a caller cancelled while its answer was decoded went on to write $written",
        )
    }

    // DEFECT (red): HuginnClient.restartSession (409 branch) swallows the
    // cancellation, finds no refusal and throws HuginnException(409) instead,
    // which the caller's onFailure reports as a fault.
    @Test
    fun `a caller cancelled mid-decode is told it was cancelled, not refused`() {
        val work = CancelAtDecode()
        val c = client(work, HttpStatusCode.Conflict) {
            """{"queued":false,"reason":"restarting","error":"a restart is already under way"}"""
        }
        var failure: Throwable? = null
        runBlocking {
            val job = launch(start = CoroutineStart.LAZY) {
                runCatching { c.restartSession("s1") }.onFailure { failure = it }
            }
            work.victim = job
            job.start()
            job.join()
            assertTrue(job.isCancelled)
        }
        assertTrue(
            failure == null || failure is CancellationException,
            "a caller cancelled while its answer was decoded was handed $failure",
        )
    }

    private companion object {
        const val BIG = 600_000
    }
}
