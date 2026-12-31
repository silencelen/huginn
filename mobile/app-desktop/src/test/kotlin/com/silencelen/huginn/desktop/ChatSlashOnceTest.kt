package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** The page has a slash command as one, not as a message: it stood in the chat a second time, as on its way, for as long as its run went on. */
class ChatSlashOnceTest {
    @Test
    fun `a slash command stands in the chat once while it runs`() = sends(before = emptyList())

    /** It was run before. That one on the page is not this one, which is on its way and nowhere else. */
    @Test
    fun `sent again it stands there until the page has the second`() = sends(before = listOf("/review it"))

    private fun sends(before: List<String>) {
        val stream = ByteChannel(); var reads = 0
        val json = headersOf("Content-Type", listOf("application/json"))
        var sent = false; var written = false
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath
            when {
                path.endsWith("/transcript") -> {
                    reads++
                    val said = listOf("user" to "Hello") + (before + listOf("/review it").filter { written }).map { "command" to it }
                    val rows = said.mapIndexed { n, (kind, text) -> """{"seq":${n + 1},"kind":"$kind","ts":${n + 1},"text":"$text"}""" }
                    respond("""{"events":[${rows.joinToString(",")}],"nextOffset":${rows.size},"windowStart":0}""", HttpStatusCode.OK, json)
                }
                path.endsWith("/messages") -> { sent = true; respond(stream, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream"))) }
                path == "/v1/chats/c1" -> respond("""{"id":"c1","turns":1,"running":$sent,"messages":[]}""", HttpStatusCode.OK, json)
                else -> respond("""{"models":[]}""", HttpStatusCode.OK, json)
            }
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val chat = ChatController(client, "c1", scope)
        fun until(what: String, so: () -> Boolean) {
            val end = System.nanoTime() + 20_000_000_000
            while (!so()) { check(System.nanoTime() < end) { "never: $what; on its way: ${chat.pendingSend.value}, page: ${chat.page.value?.events}" }; Thread.sleep(5) }
        }
        try {
            chat.start()
            until("the chat") { chat.page.value?.events?.size == 1 + before.size }
            chat.send("/review it")
            runBlocking { stream.writeStringUtf8("event: started\ndata: {}\n\n"); stream.flush() }
            until("the run") { sent && chat.running.value }
            // It is read as the run begins, and Claude Code has not written it yet.
            val had = reads; chat.loadTranscript()
            until("a look at the page") { reads > had }; Thread.sleep(100)
            assertEquals("/review it", chat.pendingSend.value)
            written = true; chat.loadTranscript()
            until("the command on the page") { chat.page.value?.events?.size == 2 + before.size }
            until("nothing on its way beside it") { chat.pendingSend.value == null }
            assertTrue(chat.running.value)
        } finally { chat.close(); scope.cancel() }
    }
}
