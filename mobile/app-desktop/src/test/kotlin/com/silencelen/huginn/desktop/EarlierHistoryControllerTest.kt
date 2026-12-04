package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.EarlierLoad
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The desktop's history paging now that it runs by itself (D3a), on the real
 * controller over a mock daemon: H5 (a failed page is the retry row and the
 * auto-load stops until Retry, the banner untouched) and H4 (an older daemon
 * with no index still pages; a restart forgets the index).
 */
class EarlierHistoryControllerTest {

    private val asked = mutableListOf<String>()

    @Volatile private var earlierCode = HttpStatusCode.ServiceUnavailable
    @Volatile private var indexCode = HttpStatusCode.OK
    @Volatile private var session = "cs-1"

    private fun controller(scope: CoroutineScope): SessionController {
        val client = HuginnClient(
            baseUrlProvider = { BASE },
            tokenProvider = { "t" },
            transport = mockTransport { request ->
                val path = request.url.toString().removePrefix(BASE)
                synchronized(asked) { asked += path }
                val (code, body) = when {
                    path.contains("/transcript/index") -> indexCode to
                        """{"messages":[{"at":40,"ts":1,"text":"first ask"}],"size":2000,"claudeSessionId":"$session"}"""
                    path.contains("until=") -> earlierCode to
                        """{"events":[{"seq":1,"kind":"user","text":"older","at":40}],"nextOffset":1000,"windowStart":0,"claudeSessionId":"$session"}"""
                    else -> HttpStatusCode.OK to
                        """{"events":[{"seq":1,"kind":"assistant","text":"tail"}],"nextOffset":2000,"windowStart":1000,"claudeSessionId":"$session"}"""
                }
                respond(body, code, io.ktor.http.headersOf("Content-Type", listOf("application/json")))
            },
        )
        return SessionController(
            client = client,
            name = "jotter",
            presence = Presence(),
            lease = PaneLeaseHolder(client, scope),
            meta = com.silencelen.huginn.data.SessionMetaSaver(
                scope = scope,
                save = { _, _, _ -> com.silencelen.huginn.data.SessionMeta() },
            ),
            appScope = scope,
        )
    }

    private fun earlierAsks() = synchronized(asked) { asked.count { it.contains("until=") } }

    @Test
    fun `a failed page is the retry row, the auto-load stops, and Retry asks again`() = runBlocking {
        val c = controller(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        c.pollMainOnce()
        c.loadEarlier()
        withTimeout(5_000) { c.historyLoad.first { it == EarlierLoad.FAILED } }
        repeat(4) { c.loadEarlier() }
        delay(200)
        assertEquals(1, earlierAsks(), "near the top the list keeps asking; the daemon hears it once")
        assertEquals(EarlierLoad.FAILED, c.historyLoad.value, "no spinner left behind")
        assertNull(c.transcriptError.value, "a failed page is not the refresh banner")
        assertEquals(listOf("tail"), c.page.value!!.events.map { it.text })
        earlierCode = HttpStatusCode.OK
        c.loadEarlier(retry = true)
        withTimeout(5_000) { c.page.first { it!!.events.size == 2 } }
        assertEquals(listOf("older", "tail"), c.page.value!!.events.map { it.text })
        // The pager emits the page before it settles; wait for the settled state itself.
        withTimeout(5_000) { c.historyLoad.first { it == EarlierLoad.IDLE } }
        assertEquals(EarlierLoad.IDLE, c.historyLoad.value)
    }

    @Test
    fun `an older daemon has no index and still pages, and a restart forgets the index`() = runBlocking {
        earlierCode = HttpStatusCode.OK
        val c = controller(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        c.pollMainOnce()
        withTimeout(5_000) { c.personIndex.first { it != null } }
        assertEquals(listOf(40L), c.personIndex.value!!.messages.map { it.at })
        // Another Claude session under the same name: its marks are not these.
        session = "cs-2"
        c.pollMainOnce()
        assertNull(c.personIndex.value)
        indexCode = HttpStatusCode.NotFound
        c.pollMainOnce()
        delay(200)
        assertNull(c.personIndex.value, "an older daemon: no index, no error")
        c.loadEarlier()
        withTimeout(5_000) { c.page.first { it!!.events.any { e -> e.text == "older" } } }
        withTimeout(5_000) { c.historyLoad.first { it == EarlierLoad.IDLE } }
        assertEquals(EarlierLoad.IDLE, c.historyLoad.value)
    }

    private companion object {
        const val BASE = "http://appd.test"
    }
}
