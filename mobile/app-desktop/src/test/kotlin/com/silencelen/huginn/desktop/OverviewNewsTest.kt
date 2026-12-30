package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * The map of an open session over the wire: whole once, then only what is new; and what is on screen while the server
 * still counts. The rules themselves are held in core's SessionMapTest; here the controller's own loop asks a server.
 */
class OverviewNewsTest {
    private val base = "https://h:1"

    /** A server that knows revisions. [answer] may take a question over: a path in, a body out, or null for the usual one. */
    private inner class Rig(private val answer: (String) -> Pair<HttpStatusCode, String>?) {
        val seen = CopyOnWriteArrayList<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** How many blocks the session has by now. */
        @Volatile var blocks = 3
        val presence = Presence()
        val meta = SessionMetaSaver(scope, { _, _, _ -> SessionMeta() })
        private val client = HuginnClient(
            baseUrlProvider = { base },
            tokenProvider = { "t" },
            transport = mockTransport { request ->
                val p = request.url.toString().removePrefix(base)
                seen += p
                val (code, body) = answer(p) ?: when {
                    "/transcript/index" in p -> HttpStatusCode.OK to "{}"
                    "/transcript" in p -> HttpStatusCode.OK to """{"events":[{"seq":1,"kind":"assistant","text":"hello"}],"nextOffset":10,"windowStart":0}"""
                    "/agents" in p -> HttpStatusCode.OK to """{"agents":[]}"""
                    "/overview" in p -> HttpStatusCode.OK to """{"name":"s1","sessionId":"c1","generatedAt":100,"totals":{"turns":$blocks},"meta":{"goals":"g"}}"""
                    "/graph" in p -> HttpStatusCode.OK to map(p)
                    "/screen" in p -> HttpStatusCode.OK to """{"hash":"h1","lines":["$ "]}"""
                    else -> HttpStatusCode.NotFound to """{"error":"nope"}"""
                }
                respond(body, code, headersOf("Content-Type", listOf("application/json")))
            },
        )
        val c = SessionController(client, "s1", presence, PaneLeaseHolder(client, scope), meta, scope, overviewSettleMs = 50, overviewBackgroundMs = 100)

        fun nodes(from: Int, to: Int) = (from until to).joinToString(",", "[", "]") { """{"id":"n$it","label":"block $it"}""" }
        fun rest(n: Int) = """"name":"s1","sessionId":"c1","generatedAt":101,"rev":"r-$n","cursor":{"size":$n,"agentBytes":0},"totals":{"turns":$n},"meta":{"goals":"g"}"""
        fun map(p: String): String {
            val n = blocks
            val since = Regex("since=r-(\\d+)").find(p)?.groupValues?.get(1)?.toInt()
            return when {
                "size=$n&" in "$p&" -> """{"unchanged":true,"cursor":{"size":$n,"agentBytes":0},"meta":{"goals":"g"}}"""
                since != null -> """{"delta":true,"since":"r-$since","counts":{"nodes":$n,"agents":0,"workflows":0},"nodes":${nodes(since, n)},${rest(n)}}"""
                else -> """{"nodes":${nodes(0, n)},${rest(n)}}"""
            }
        }

        /** The questions for a map without a cursor. */
        val wholes: Int get() = seen.count { "/graph" in it && "size=" !in it }
        fun open() {
            presence.setVisible(true)
            c.start()
            c.openTab(SessionTab.CONVERSATION)
            assertTrue(waitFor { c.page.value != null }, "no page: $seen")
            c.conversationDrawn()
        }
        fun end() { c.close(); scope.cancel() }
    }

    private fun waitFor(ms: Long = 5_000, cond: () -> Boolean): Boolean {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) { if (cond()) return true; Thread.sleep(10) }
        return cond()
    }

    private fun rig(answer: (String) -> Pair<HttpStatusCode, String>? = { null }, block: (Rig) -> Unit) {
        val r = Rig(answer)
        try { block(r) } finally { r.end() }
    }

    @Test
    fun `the map is asked for whole once, and after that only what is new comes and is joined`() = rig { r ->
        r.open()
        assertTrue(waitFor { r.c.graph.value?.nodes?.size == 3 }, "no map: ${r.seen}")
        r.blocks = 5
        assertTrue(waitFor { r.c.graph.value?.totals?.turns == 5 }, "nothing new came: ${r.seen}")
        assertEquals(listOf("n0", "n1", "n2", "n3", "n4"), r.c.graph.value?.nodes?.map { it.id }, "what is new was not joined to what was held")
        r.blocks = 6
        assertTrue(waitFor { r.c.graph.value?.nodes?.size == 6 }, "the next question was not asked from the joined map: ${r.seen}")
        assertEquals(1, r.wholes, "the whole map went more than once: ${r.seen}")
        assertTrue(r.seen.any { "since=r-3" in it } && r.seen.any { "since=r-5" in it }, "the whole came where only the news was wanted: ${r.seen}")
    }

    @Test
    fun `a session that is still being counted shows no zeros, and its numbers come by themselves`() {
        val counting = java.util.concurrent.atomic.AtomicBoolean(true)
        val far = """{"name":"s1","claudeSessionId":"c1","sessionId":"c1","pending":true,"readBytes":14,"totalBytes":100,"meta":{"goals":"g"}}"""
        rig({ p -> if (counting.get() && ("/overview" in p || "/graph" in p)) HttpStatusCode.OK to far else null }) { r ->
            r.open()
            assertTrue(waitFor { r.seen.count { "/overview" in it || "/graph" in it } >= 3 }, "it stopped asking: ${r.seen}")
            assertNull(r.c.overview.value, "the header says zeros of a session nobody has counted yet")
            assertNull(r.c.graph.value, "an empty map stands for one that is not counted yet")
            counting.set(false)
            assertTrue(waitFor { r.c.graph.value?.nodes?.size == 3 && r.c.overview.value?.totals?.turns == 3 }, "the numbers did not come by themselves: ${r.seen}")
        }
    }

    @Test
    fun `while the server counts again the last numbers stay`() {
        val again = java.util.concurrent.atomic.AtomicBoolean(false)
        rig({ p -> if (again.get() && ("/overview" in p || "/graph" in p)) HttpStatusCode.OK to """{"name":"s1","sessionId":"c1","pending":true,"readBytes":1,"totalBytes":100,"meta":{"goals":"g"}}""" else null }) { r ->
            r.open()
            assertTrue(waitFor { r.c.graph.value?.nodes?.size == 3 }, "no map: ${r.seen}")
            again.set(true)
            val before = r.seen.size
            assertTrue(waitFor { r.seen.drop(before).count { "/graph" in it } >= 3 }, "it stopped asking: ${r.seen}")
            assertEquals(3, r.c.graph.value?.nodes?.size, "the numbers went while the server counts")
            assertEquals(3, assertNotNull(r.c.overview.value).totals.turns)
            assertTrue(r.seen.drop(before + 1).filter { "/graph" in it }.all { "size=3" in it && "since=r-3" in it }, "it forgot what it holds: ${r.seen.drop(before)}")
        }
    }

    @Test
    fun `an answer that does not fit has the whole map asked for once, not at every look`() {
        rig({ p -> if ("since=" in p) HttpStatusCode.OK to """{"delta":true,"since":"another","counts":{"nodes":9},"nodes":[{"id":"n8"}],"rev":"x-1","cursor":{"size":9}}""" else null }) { r ->
            r.open()
            assertTrue(waitFor { r.c.graph.value?.nodes?.size == 3 }, "no map: ${r.seen}")
            assertTrue(waitFor { r.seen.count { "since=" in it } >= 6 }, "it no longer asks for what is new: ${r.seen}")
            assertEquals(2, r.wholes, "once at the start and once for what did not fit: ${r.seen}")
            assertEquals(3, r.c.graph.value?.nodes?.size, "a piece of a map stands for the whole")
        }
    }
}
