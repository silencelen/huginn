package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.MapShelf
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** Back at a session that was open before: another controller, the shelf they share, and what is asked then. */
class OverviewShelfReviewTest {
    private fun waitFor(ms: Long = 5_000, cond: () -> Boolean): Boolean {
        val end = System.nanoTime() + ms * 1_000_000
        while (System.nanoTime() < end) { if (cond()) return true; Thread.sleep(10) }
        return cond()
    }

    @Test
    fun `back at a session the desktop asks for the news only, on its tab and behind another`() {
        for (tab in listOf(SessionTab.CONVERSATION, SessionTab.OVERVIEW)) {
            val seen = CopyOnWriteArrayList<String>()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val meta = SessionMetaSaver(scope, { _, _, _ -> SessionMeta() })
            val client = HuginnClient(baseUrlProvider = { "https://h:1" }, tokenProvider = { "t" }, transport = mockTransport { r ->
                val p = r.url.toString().removePrefix("https://h:1"); seen += p
                val body = when {
                    "/transcript/index" in p -> "{}"
                    "/transcript" in p -> """{"events":[{"seq":1,"kind":"assistant","text":"hello"}],"nextOffset":10,"windowStart":0}"""
                    "/agents" in p -> """{"agents":[]}"""
                    "/overview" in p -> """{"name":"s1","sessionId":"c1","generatedAt":100,"totals":{"turns":1},"meta":{"goals":"g"}}"""
                    "size=" in p -> """{"unchanged":true,"cursor":{"size":1},"meta":{"goals":"g"}}"""
                    "/graph" in p -> """{"name":"s1","sessionId":"c1","generatedAt":101,"rev":"r-1","cursor":{"size":1},"nodes":[{"id":"n0"}],"totals":{"turns":1},"meta":{"goals":"g"}}"""
                    else -> "{}"
                }
                respond(body, HttpStatusCode.OK, headersOf("Content-Type", listOf("application/json")))
            })
            val shelf = MapShelf()
            val rows = MutableStateFlow(listOf(Session("s1", claudeSessionId = "c1"), Session("s2", claudeSessionId = "c2")))
            try {
                repeat(2) { visit ->
                    val presence = Presence()
                    val c = SessionController(client, "s1", presence, PaneLeaseHolder(client, scope), meta, scope, sessions = rows, overviewSettleMs = 20, overviewBackgroundMs = 100, mapShelf = shelf)
                    // Another session's goals were open in between.
                    meta.open("s2", SessionMeta())
                    val before = seen.count { "/graph" in it }
                    presence.setVisible(true); c.start(); c.openTab(tab)
                    if (tab == SessionTab.CONVERSATION) { assertTrue(waitFor { c.page.value != null }); c.conversationDrawn() }
                    assertTrue(waitFor { seen.count { "/graph" in it } > before && c.graph.value != null }, "visit $visit, $tab: no map: $seen")
                    c.close()
                }
                assertEquals(1, seen.count { "/graph" in it && "size=" !in it }, "$tab: the whole map again: $seen")
            } finally { scope.cancel() }
        }
    }
}
