package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The desktop's conversation window (D3b) on the real controller over a mock
 * daemon: a ruler tick far back loads a window around it in a few reads rather
 * than every page between, the tail adds no rows to that window (it keeps the
 * header), and "Jump to latest" reads the tail afresh.
 */
class HistoryWindowControllerTest {

    @Volatile private var size = 5_000
    private val users = setOf(100, 130, 4_995)
    private val untils = mutableListOf<Long>()

    private fun ev(i: Int, seq: Int): String {
        val user = i in users
        return """{"seq":$seq,"kind":"${if (user) "user" else "assistant"}","text":"e$i"${if (user) ",\"at\":${100L * i}" else ""}}"""
    }

    private fun page(from: Int, to: Int, windowStart: Long, next: Long) =
        """{"events":[${(from until to).mapIndexed { k, i -> ev(i, k + 1) }.joinToString(",")}],"nextOffset":$next,"windowStart":$windowStart,"claudeSessionId":"cs-1"}"""

    private fun controller(scope: CoroutineScope): SessionController {
        val client = HuginnClient(
            baseUrlProvider = { BASE },
            tokenProvider = { "t" },
            transport = mockTransport { request ->
                val until = request.url.parameters["until"]?.toLong()
                val offset = request.url.parameters["offset"]?.toLong()
                val body = when {
                    request.url.encodedPath.endsWith("/transcript/index") ->
                        """{"messages":[${users.sorted().joinToString(",") { """{"at":${100L * it},"text":"e$it"}""" }}],"size":${100L * size},"claudeSessionId":"cs-1"}"""
                    until != null && offset != null -> {
                        synchronized(untils) { untils += until }
                        // As appd reads between two offsets: the newest whole records, ending at the last whole one.
                        val first = ((offset + 99) / 100).toInt()
                        val end = maxOf(first, (until / 100).toInt().coerceAtMost(size))
                        val from = maxOf(first, end - 10)
                        page(from, end, 100L * from, 100L * end)
                    }
                    until != null -> {
                        synchronized(untils) { untils += until }
                        val end = (until / 100).toInt().coerceAtMost(size)
                        page(maxOf(0, end - 10), end, 100L * maxOf(0, end - 10), until)
                    }
                    offset != null -> page((offset / 100).toInt(), size, offset, 100L * size)
                    else -> page(size - 10, size, 100L * (size - 10), 100L * size)
                }
                respond(body, HttpStatusCode.OK, io.ktor.http.headersOf("Content-Type", listOf("application/json")))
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

    @Test
    fun `a far tick loads a window around it, the tail adds nothing to it, and Jump to latest reads the tail afresh`() = runBlocking {
        val c = controller(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        c.pollMainOnce()
        withTimeout(5_000) { c.personIndex.first { it != null } }
        assertTrue(withTimeout(5_000) { c.loadUntil(100L * 100) })
        // The page that starts at the entry, read forward toward the next message (D3 fix 2).
        assertEquals(2, synchronized(untils) { untils.size }, "two reads, not the 489 pages between")
        assertEquals(100L * 107, c.historyDetachedAt.value, "the window ends where appd ended the page")
        assertEquals((100 until 107).map { "e$it" }, c.page.value!!.events.map { it.text })
        assertEquals(100L * 100, c.historyReveal.value!!.at)
        size += 3
        c.pollMainOnce()
        assertEquals(7, c.page.value!!.events.size, "detached: the tail adds no rows")
        c.backToLatest()
        c.pollMainOnce()
        assertNull(c.historyDetachedAt.value)
        assertEquals((4_993 until 5_003).map { "e$it" }, c.page.value!!.events.map { it.text })
    }

    /**
     * A ruler jump whose row the list has not shown yet, and the person picks an
     * agent: only the conversation's list takes that row, and the agent's list held
     * its `reading` report until it was taken, so a live agent trimmed the rows
     * under a reader who had scrolled up.
     */
    @Test
    fun `picking an agent ends a conversation jump still landing`() = runBlocking {
        val c = controller(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        c.pollMainOnce()
        withTimeout(5_000) { c.personIndex.first { it != null } }
        assertTrue(withTimeout(5_000) { c.loadUntil(100L * 100) })
        assertEquals(100L * 100, c.historyReveal.value?.at, "premise: the row waits for the conversation's list")
        c.selectStream("agent-aaa")
        assertNull(c.historyReveal.value, "the jump's row still waits while an agent is on screen")
        assertNull(c.historyMissed.value, "a jump the person left is no miss")
    }

    private companion object {
        const val BASE = "http://appd.test"
    }
}
