package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the person's own Stop does in a chat: no error, nothing written goes away, and what waited can be had back. */
class ChatStoppedTest {

    /** A server with one run, which ends when [ends] says how; what it answers then is what the real one does. */
    private class Rig(val waits: List<Pair<String, String>> = emptyList(), val delivers: Set<String> = emptySet(), val cancels: HttpStatusCode = HttpStatusCode.OK) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        @Volatile var running = true
        val stream = ByteChannel()
        val seen = CopyOnWriteArrayList<String>()
        private fun user(seq: Int, text: String, pending: String? = null) = """{"seq":$seq,"kind":"user","ts":${100 + seq},"text":"$text"${pending?.let { ""","queued":true,"pendingId":"$it"""" } ?: ""}}"""
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath
            seen += "${request.method.value} $path"
            val json = headersOf("Content-Type", listOf("application/json"))
            when {
                path.endsWith("/transcript") -> {
                    val rest = waits.mapIndexedNotNull { n, (id, text) -> if (running) user(n + 2, text, id) else if (id in delivers) user(n + 2, text) else null }
                    respond("""{"events":[${(listOf(user(1, "a slow one")) + rest).joinToString(",")}],"nextOffset":${if (running) 40 else 41}}""", HttpStatusCode.OK, json)
                }
                path.endsWith("/cancel") -> respond(if (cancels == HttpStatusCode.OK) "{}" else """{"error":"no run to cancel"}""", cancels, json)
                path.endsWith("/stream") -> respond(stream, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream")))
                path == "/v1/chats/c1" -> respond(
                    if (running) """{"id":"c1","turns":1,"running":true,"seq":3,"partialText":"One thing"}"""
                    else """{"id":"c1","turns":1,"running":false,"messages":[{"type":"assistant","text":"One thing","ts":107,"partial":true},{"type":"error","text":"cancelled","ts":107}]}""",
                    HttpStatusCode.OK, json,
                )
                else -> respond("""{"models":[]}""", HttpStatusCode.OK, json)
            }
        })
        val c = ChatController(client, "c1", scope)
        val partials = CopyOnWriteArrayList<Pair<String, Boolean>>()

        fun until(what: String, so: () -> Boolean) {
            val end = System.nanoTime() + 20_000_000_000
            while (!so()) { check(System.nanoTime() < end) { "never: $what (${seen.joinToString()})" }; Thread.sleep(2) }
        }

        fun begin() {
            scope.launch { c.partial.collect { partials += it to (c.detail.value?.messages?.isNotEmpty() == true) } }
            c.start()
            until("the run") { c.partial.value == "One thing" && "GET /v1/chats/c1/stream" in seen && c.page.value != null }
        }

        fun ends(vararg says: String) {
            running = false
            runBlocking { stream.writeStringUtf8(says.joinToString("") + "event: done\ndata: {}\n\n"); stream.flush() }
            until("the end") { !c.running.value && c.page.value?.nextOffset == 41L }
        }
        fun close() { c.close(); scope.cancel() }
    }

    private val cancelled = "event: error\ndata: {\"text\":\"cancelled\"}\n\n"

    @Test
    fun `one's own stop is no error`() {
        val r = Rig()
        try {
            r.begin()
            r.c.cancel()
            r.ends(cancelled)
            assertNull(r.c.notice.value)
            assertEquals(emptyList(), r.c.unsent.value)
        } finally { r.close() }
    }

    @Test
    fun `a failure still says what it was`() {
        val r = Rig()
        try {
            r.begin()
            r.ends("event: error\ndata: {\"text\":\"the machine is offline\"}\n\n")
            assertEquals("the machine is offline", r.c.notice.value)
        } finally { r.close() }
    }

    @Test
    fun `what was written stays until the chat's record has it`() {
        val r = Rig()
        try {
            r.begin()
            r.c.cancel()
            r.ends(cancelled)
            r.until("the end of the stream's words") { r.c.partial.value == "" }
            assertEquals(2, r.c.detail.value?.messages?.size)
        } finally { r.close() }
    }

    @Test
    fun `what waited and was not sent can be had back, and what was sent cannot`() {
        val r = Rig(waits = listOf("p1" to "one more", "p2" to "and this", "p3" to "sent in time"), delivers = setOf("p3"))
        try {
            r.begin()
            r.c.cancel()
            r.until("the stop") { "POST /v1/chats/c1/cancel" in r.seen }
            r.ends(cancelled)
            r.until("the two") { r.c.unsent.value.isNotEmpty() }
            assertEquals(listOf("one more", "and this"), r.c.unsent.value)
            r.c.dismissUnsent()
            assertEquals(emptyList(), r.c.unsent.value)
        } finally { r.close() }
    }

    @Test
    fun `a stop that comes as the answer ends says nothing`() {
        val r = Rig(waits = listOf("p1" to "one more"), delivers = setOf("p1"), cancels = HttpStatusCode.Conflict)
        try {
            r.begin()
            r.running = false
            r.c.cancel()
            r.until("the refusal") { "POST /v1/chats/c1/cancel" in r.seen && !r.c.running.value }
            r.ends()
            assertNull(r.c.notice.value)
            assertEquals(emptyList(), r.c.unsent.value)
        } finally { r.close() }
    }

    @Test
    fun `a stop that is refused while it goes on says so`() {
        val r = Rig(cancels = HttpStatusCode.InternalServerError)
        try {
            r.begin()
            r.c.cancel()
            r.until("the words") { r.c.notice.value != null }
            assertTrue(r.c.notice.value!!.startsWith("Could not stop this"), r.c.notice.value)
        } finally { r.close() }
    }
}
