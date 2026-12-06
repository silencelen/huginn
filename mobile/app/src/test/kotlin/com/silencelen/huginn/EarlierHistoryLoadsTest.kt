package com.silencelen.huginn

import com.silencelen.huginn.data.PinBook
import com.silencelen.huginn.ui.EarlierLoad
import com.silencelen.huginn.ui.SessionLoads
import com.silencelen.huginn.ui.errorTextFor
import com.silencelen.huginn.ui.gatedClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The phone's history paging now that it runs by itself (D3a), over a fake
 * daemon: H4 (an older daemon with no index still pages), H5 (a failure stops
 * the auto-load until Retry and leaves the screen as it was), and the rule that
 * a page is only ever put on the session that asked for it.
 *
 * NOTE this module is on org.junit: `assertEquals(message, expected, actual)`.
 */
class EarlierHistoryLoadsTest {

    private var indexStatus = HttpStatusCode.OK
    private var earlierStatus = HttpStatusCode.OK
    private var earlierGate: CompletableDeferred<Unit>? = null

    private fun TestScope.transport() = OrderedTransport(StandardTestDispatcher(testScheduler), TOKEN) { request ->
        val path = request.url.encodedPath
        val until = request.url.parameters["until"]
        if (until != null) earlierGate?.await()
        val (status, body) = when {
            path.endsWith("/transcript/index") -> indexStatus to
                """{"messages":[{"at":40,"ts":1,"text":"first ask"}],"size":2000,"dropped":0,"claudeSessionId":"cs-1"}"""
            until != null -> earlierStatus to
                """{"events":[{"seq":1,"kind":"user","text":"older","at":40}],"nextOffset":1000,"windowStart":0,"claudeSessionId":"cs-1"}"""
            else -> HttpStatusCode.OK to
                """{"events":[{"seq":1,"kind":"assistant","text":"tail"}],"nextOffset":2000,"windowStart":1000,"truncated":true,"claudeSessionId":"cs-1"}"""
        }
        respond(content = body, status = status, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private fun TestScope.loads(wire: OrderedTransport) = SessionLoads(
        scope = backgroundScope,
        client = gatedClient({ BASE }, { TOKEN }, { "" }, MutableStateFlow(true), wire, PinBook(), wire.dispatcher),
        errText = ::errorTextFor,
    )

    @Test
    fun `an older daemon has no index and the history still pages`() = runTest {
        indexStatus = HttpStatusCode.NotFound
        val wire = transport()
        val loads = loads(wire)
        loads.startHistory("s1")
        runCurrent()
        assertNull("no index, and no error for it", loads.index.value)
        assertNull(loads.historyError.value)
        loads.loadEarlier("s1")
        runCurrent()
        assertEquals(listOf("older", "tail"), loads.history.value!!.events.map { it.text })
        assertEquals(1, wire.wire.count { it.contains("until=1000") })
        assertEquals(EarlierLoad.IDLE, loads.earlierLoad.value)
    }

    @Test
    fun `the index lands after the history and names the person's messages`() = runTest {
        val wire = transport()
        val loads = loads(wire)
        loads.startHistory("s1")
        runCurrent()
        assertEquals(listOf(40L), loads.index.value!!.messages.map { it.at })
        assertEquals("/v1/sessions/s1/transcript?limit=400", wire.wire.first())
    }

    @Test
    fun `a failed page is one quiet retry line, the auto-load stops, and Retry asks again`() = runTest {
        earlierStatus = HttpStatusCode.ServiceUnavailable
        val wire = transport()
        val loads = loads(wire)
        loads.startHistory("s1")
        runCurrent()
        loads.loadEarlier("s1")
        runCurrent()
        assertEquals(EarlierLoad.FAILED, loads.earlierLoad.value)
        repeat(4) { loads.loadEarlier("s1"); runCurrent() }
        assertEquals("near the top the list keeps asking; the wire hears it once", 1, wire.wire.count { it.contains("until=") })
        assertEquals("the conversation on screen is untouched", listOf("tail"), loads.history.value!!.events.map { it.text })
        assertNull("a failed page is not a history error", loads.historyError.value)
        earlierStatus = HttpStatusCode.OK
        loads.loadEarlier("s1", retry = true)
        runCurrent()
        assertEquals(EarlierLoad.IDLE, loads.earlierLoad.value)
        assertEquals(listOf("older", "tail"), loads.history.value!!.events.map { it.text })
    }

    @Test
    fun `a page that lands after the reader opened another session is dropped`() = runTest {
        earlierGate = CompletableDeferred()
        val wire = transport()
        val loads = loads(wire)
        loads.startHistory("s1")
        runCurrent()
        loads.loadEarlier("s1")
        runCurrent()
        assertEquals(EarlierLoad.LOADING, loads.earlierLoad.value)
        loads.startHistory("s2")
        earlierGate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf("tail"), loads.history.value!!.events.map { it.text })
        assertEquals(EarlierLoad.IDLE, loads.earlierLoad.value)
        // A late ask for the session that was left puts nothing on the wire.
        val before = wire.wire.size
        loads.loadEarlier("s1")
        runCurrent()
        assertEquals(before, wire.wire.size)
    }

    @Test
    fun `loadUntil reaches back to a mark and asks for its row`() = runTest {
        val wire = transport()
        val loads = loads(wire)
        loads.startHistory("s1")
        runCurrent()
        val done = CompletableDeferred<Boolean>()
        backgroundScope.launch { done.complete(loads.loadUntil("s1", 40)) }
        runCurrent()
        assertEquals(true, done.await())
        assertEquals(40L, loads.reveal.value!!.at)
        assertEquals("first ask", loads.reveal.value!!.preview)
        assertEquals(1, wire.wire.count { it.contains("until=") })
    }

    private companion object {
        const val BASE = "http://appd.test"
        const val TOKEN = "tok-1"
    }
}
