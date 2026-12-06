package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.QueuedEdits
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * appd 3.29: the desktop's pane poll echoes the queue hash as `qheld`, and the
 * daemon sends the queued items only when they changed. The queue editor works
 * from the held items on every frame that carried only the hash.
 */
class ScreenQueueHashPollTest {

    private val base = "https://h:1"
    private val items = """{"certain":true,"count":2,"items":[
        {"id":"aaaaaaaaaaaa","text":"use the staging db","at":1000,"editable":true},
        {"id":"bbbbbbbbbbbb","text":"then push","at":2000,"editable":true}]}"""

    private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(10)
        }
        return cond()
    }

    @Test
    fun `the pane poll echoes the hash, holds the items, and Edit and Delete still find them`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val asked = CopyOnWriteArrayList<String>()
        val frame = AtomicInteger()
        val client = HuginnClient(
            baseUrlProvider = { base },
            tokenProvider = { "t" },
            transport = mockTransport { request ->
                val p = request.url.toString().removePrefix(base)
                val (code, body) = when {
                    "/screen" in p -> {
                        asked += p
                        delay(20)
                        val n = frame.incrementAndGet()
                        // The items come only to an ask that does not echo their hash.
                        val q = if (request.url.parameters["qheld"] == "q1") "" else ""","ccQueue":$items"""
                        HttpStatusCode.OK to """{"hash":"h$n","lines":["✻ Working… ($n s)"],"ccQueueHash":"q1"$q}"""
                    }
                    "/v1/sessions" in p && "/v1/sessions/" !in p -> {
                        asked += p
                        HttpStatusCode.OK to """{"sessions":[{"name":"s1","ccQueue":{"certain":true,"count":2}}]}"""
                    }
                    "/transcript" in p -> HttpStatusCode.OK to
                        """{"events":[{"seq":1,"kind":"assistant","text":"hi"}],"nextOffset":10,"windowStart":0,"state":"running"}"""
                    "/agents" in p -> HttpStatusCode.OK to """{"agents":[]}"""
                    "/graph" in p -> HttpStatusCode.OK to """{"name":"s1","cursor":{"size":10,"agentBytes":0}}"""
                    "/overview" in p -> HttpStatusCode.OK to """{"name":"s1"}"""
                    else -> HttpStatusCode.NotFound to """{"error":"nope"}"""
                }
                respond(body, code, headersOf("Content-Type", listOf("application/json")))
            },
        )
        val presence = Presence()
        val meta = SessionMetaSaver(scope, { _, _, _ -> SessionMeta() })
        val c = SessionController(client, "s1", presence, PaneLeaseHolder(client, scope), meta, scope)
        try {
            presence.setVisible(true)
            c.start()
            assertTrue(waitFor(10_000) { frame.get() >= 4 }, "the pane poll stopped at ${frame.get()} frames")
            val screens = asked.filter { "/screen" in it }
            assertTrue("qheld" !in screens[0] && "hash=" !in screens[0], "the first ask is the one it always was: ${screens[0]}")
            assertTrue(screens.drop(1).all { "qheld=q1" in it }, "every later ask echoes the hash: $screens")
            val held = assertNotNull(c.screen.value?.ccQueue, "a frame with only the hash keeps the items")
            assertEquals(listOf("aaaaaaaaaaaa", "bbbbbbbbbbbb"), held.items.map { it.id })
            assertTrue(waitFor(10_000) { frame.get() >= 6 }, "the pane poll stopped at ${frame.get()} frames")
            assertSame(held, c.screen.value?.ccQueue, "the same instance, frame after frame")
            val del = QueuedEdits.sessionActions("bbbbbbbbbbbb", c.screen.value?.ccQueue, QueuedEdits.State())
            assertTrue(del.edit && del.delete && del.enabled, "Edit and Delete act on the held item")
            // The list asks for the count shape.
            val rows = runBlocking { client.sessions(preview = true) }
            assertEquals(2, rows.single().ccQueue?.typedCount)
            assertTrue(asked.any { it.endsWith("/v1/sessions?preview=1&queue=count") }, "list asked as $asked")
        } finally {
            c.close()
            scope.cancel()
        }
    }
}
