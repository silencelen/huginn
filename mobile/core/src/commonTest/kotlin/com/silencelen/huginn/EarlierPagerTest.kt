package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.EarlierPager
import com.silencelen.huginn.ui.PersonIndexFeed
import com.silencelen.huginn.ui.prependTranscriptPage
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The walk back through a transcript that now runs by itself as the reader nears
 * the top (D3a): H2 (one load at a time, nothing at the start, a fling walks the
 * pages in order), H5 (a failure stops the auto-load until Retry, no spinner
 * forever), H4 (an older daemon has no index and the history still pages), and
 * `loadUntil`, the call the ruler's tick uses.
 */
class EarlierPagerTest {

    private fun page(start: Long, vararg texts: String) = TranscriptPage(
        events = texts.mapIndexed { i, t -> TranscriptEvent(seq = i + 1, kind = "assistant", text = t) },
        windowStart = start,
    )

    /** The transcript in pages: `until` -> the page that ends there. */
    private val book = mapOf(
        1000L to page(600, "c1", "c2"),
        600L to page(200, "b1", "b2"),
        200L to page(0, "a1", "a2"),
    )

    private inner class Walk(scope: CoroutineScope, var gate: CompletableDeferred<Unit>? = null) {
        val asked = mutableListOf<Long>()
        var inFlight = 0
        var most = 0
        var fail: Throwable? = null
        var answer: ((Long) -> TranscriptPage)? = null
        var shown: TranscriptPage? = page(1000, "d1", "d2")
        var start: Long? = 1000
        var index: PersonIndex? = null
        val pager = EarlierPager(
            scope = scope,
            start = { start },
            read = { until ->
                asked += until
                inFlight++; most = maxOf(most, inFlight)
                try {
                    gate?.await()
                    fail?.let { throw it }
                    // As appd answers an `until` read: the page ends where it was asked to.
                    (answer?.invoke(until) ?: book.getValue(until)).copy(nextOffset = until)
                } finally { inFlight-- }
            },
            put = { older -> start = older.windowStart; shown = prependTranscriptPage(shown, older) },
            index = { index },
        )
        val texts get() = shown!!.events.map { it.text }
    }

    @Test
    fun `a burst of asks while a page is in flight puts ONE request on the wire`() = runTest {
        val w = Walk(this, CompletableDeferred())
        repeat(6) { w.pager.loadEarlier() }
        runCurrent()
        assertEquals(listOf(1000L), w.asked)
        assertEquals(EarlierLoad.LOADING, w.pager.load.value)
        w.gate!!.complete(Unit)
        runCurrent()
        assertEquals(EarlierLoad.IDLE, w.pager.load.value)
        assertEquals(listOf("c1", "c2", "d1", "d2"), w.texts)
    }

    @Test
    fun `a fast fling to the top walks the pages in order, one at a time, and stops at the start`() = runTest {
        val w = Walk(this)
        // The list asks on every frame it is near the top; most of the asks land
        // while a page is still on its way.
        repeat(12) { w.pager.loadEarlier(); runCurrent() }
        assertEquals(listOf(1000L, 600L, 200L), w.asked, "each page from the one before it, never twice")
        assertEquals(1, w.most, "never two loads at once")
        assertEquals(listOf("a1", "a2", "b1", "b2", "c1", "c2", "d1", "d2"), w.texts, "no row twice, none missing at a seam")
        assertFalse(w.pager.loadEarlier(), "nothing more at the start of history")
        assertEquals(3, w.asked.size)
    }

    @Test
    fun `nothing is asked when the start of history is already on screen`() = runTest {
        val w = Walk(this)
        w.start = 0
        assertFalse(w.pager.loadEarlier())
        assertFalse(w.pager.loadEarlier(retry = true))
        runCurrent()
        assertTrue(w.asked.isEmpty())
    }

    @Test
    fun `a failure stops the auto-load until Retry and never leaves a spinner`() = runTest {
        val w = Walk(this)
        w.fail = HuginnClient.HuginnException(503, "busy")
        w.pager.loadEarlier(); runCurrent()
        assertEquals(EarlierLoad.FAILED, w.pager.load.value, "a failure is the retry line, not a spinner")
        // The list keeps asking as long as the reader sits near the top: that
        // must not become a request per frame against a daemon that is failing.
        repeat(5) { w.pager.loadEarlier(); runCurrent() }
        assertEquals(1, w.asked.size)
        assertEquals(listOf("d1", "d2"), w.texts, "the rest of the view is untouched")
        w.fail = null
        assertTrue(w.pager.loadEarlier(retry = true))
        runCurrent()
        assertEquals(EarlierLoad.IDLE, w.pager.load.value)
        assertEquals(listOf("c1", "c2", "d1", "d2"), w.texts)
    }

    @Test
    fun `a page that makes no progress stops and shows the retry line instead of looping`() = runTest {
        val w = Walk(this)
        w.answer = { until -> page(until, "same again") }
        repeat(5) { w.pager.loadEarlier(); runCurrent() }
        assertEquals(listOf(1000L), w.asked)
        assertEquals(EarlierLoad.FAILED, w.pager.load.value)
        assertEquals(listOf("d1", "d2"), w.texts, "a page that does not reach back is not welded on")
    }

    @Test
    fun `a reset drops the late answer of the stream that was left`() = runTest {
        val w = Walk(this, CompletableDeferred())
        w.pager.loadEarlier(); runCurrent()
        w.pager.reset()
        w.gate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("d1", "d2"), w.texts)
        assertEquals(EarlierLoad.IDLE, w.pager.load.value)
        assertEquals(1000L, w.start)
    }

    @Test
    fun `loadUntil walks back to the mark, one page at a time, and asks for its row`() = runTest {
        val w = Walk(this, CompletableDeferred())
        w.index = PersonIndex(listOf(PersonMark(at = 300, ts = 1, text = "look at the build")))
        w.pager.loadEarlier() // an auto-load already in flight
        runCurrent()
        val done = async { w.pager.loadUntil(300) }
        runCurrent()
        assertEquals(listOf(1000L), w.asked, "it waits for the page in flight rather than asking beside it")
        w.gate!!.complete(Unit)
        runCurrent()
        assertTrue(done.await())
        assertEquals(listOf(1000L, 600L), w.asked, "200 <= 300: the mark is loaded, nothing more is read")
        assertEquals(1, w.most)
        val r = w.pager.reveal.value!!
        assertEquals(300L, r.at)
        assertEquals("look at the build", r.preview)
        w.pager.revealed(r)
        assertNull(w.pager.reveal.value)
        // Already loaded: no request, the row is shown again.
        assertTrue(w.pager.loadUntil(250))
        assertEquals(2, w.asked.size)
        assertEquals(250L, w.pager.reveal.value!!.at)
    }

    @Test
    fun `loadUntil retries a failed walk once, and a second failure is the retry line`() = runTest {
        val w = Walk(this)
        w.fail = HuginnClient.HuginnException(503, "busy")
        w.pager.loadEarlier(); runCurrent()
        assertEquals(EarlierLoad.FAILED, w.pager.load.value)
        // A tap on a tick is a request: it tries again even after a failure.
        val done = async { w.pager.loadUntil(100) }
        runCurrent()
        assertFalse(done.await())
        assertEquals(2, w.asked.size)
        assertEquals(EarlierLoad.FAILED, w.pager.load.value)
        assertNull(w.pager.reveal.value)
    }

    // ---------------------------------------------------------- the index (H4)

    private fun TestScope.feed(answers: MutableList<PersonIndex?>, calls: IntArray) =
        PersonIndexFeed(this) { calls[0]++; answers.removeFirstOrNull() }

    @Test
    fun `an older daemon has no index, says nothing, and is not asked again`() = runTest {
        val calls = intArrayOf(0)
        val f = feed(mutableListOf(null), calls)
        f.refresh(); runCurrent()
        assertNull(f.index.value)
        f.refresh(); f.refresh(); runCurrent()
        assertEquals(1, calls[0], "a 404 is a fact about the daemon, not a blip to retry")
        // A new conversation under the name is asked afresh.
        f.reset(); f.refresh(); runCurrent()
        assertEquals(2, calls[0])
    }

    @Test
    fun `the index refreshes once per burst and a reset forgets the old conversation`() = runTest {
        val calls = intArrayOf(0)
        val one = PersonIndex(listOf(PersonMark(10, 1, "first")), size = 50, claudeSessionId = "cs-1")
        val two = one.copy(messages = one.messages + PersonMark(60, 2, "second"), size = 90)
        val f = feed(mutableListOf(one, two, two), calls)
        f.refresh(); runCurrent()
        assertEquals(one, f.index.value)
        f.refresh(); f.refresh(); f.refresh(); runCurrent()
        assertEquals(two, f.index.value)
        assertTrue(calls[0] <= 3, "asks fold while one is in flight")
        f.reset()
        assertNull(f.index.value, "the old conversation's marks are not shown over the new one")
    }

    @Test
    fun `the client reads the index, and a daemon without the route is null`() = runTest {
        var code = HttpStatusCode.OK
        val asked = mutableListOf<String>()
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" },
            tokenProvider = { "t" },
            transport = mockTransport { request ->
                asked += request.url.encodedPath
                respond(
                    if (code == HttpStatusCode.OK) {
                        """{"messages":[{"at":4096,"ts":1700000000,"text":"run the tests"}],"size":9000,"dropped":0,"claudeSessionId":"cs-9"}"""
                    } else """{"error":"not found"}""",
                    code,
                    io.ktor.http.headersOf("Content-Type", listOf("application/json")),
                )
            },
        )
        val idx = client.sessionTranscriptIndex("jotter")!!
        assertEquals(listOf(PersonMark(4096, 1700000000, "run the tests")), idx.messages)
        assertEquals(9000L, idx.size)
        assertEquals("cs-9", idx.claudeSessionId)
        assertEquals("/v1/sessions/jotter/transcript/index", asked.single())
        code = HttpStatusCode.NotFound
        assertNull(client.sessionTranscriptIndex("jotter"))
    }

    @Test
    fun `a user bubble carries its at`() {
        val ev = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(TranscriptEvent.serializer(), """{"seq":3,"kind":"user","text":"hi","at":12345}""")
        assertEquals(12345L, ev.at)
    }
}
