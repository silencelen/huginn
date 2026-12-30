package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.ChatStops
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is sent while a chat's first message is at work and Claude has not named its session yet: seen where it waits, and not gone after a Stop. */
class ChatUnnamedQueueTest {

    /** A chat without a session. [knows]: a server that gives its own record for a page, to an app that asks for it. Another says there is none. */
    private class Server(val knows: Boolean) {
        private val messages = CopyOnWriteArrayList<String>()
        private val waits = CopyOnWriteArrayList<Pair<String, String>>()
        private val notes = CopyOnWriteArrayList<String>()
        @Volatile var running = false
            private set
        @Volatile private var clock = 100
        val seen = CopyOnWriteArrayList<String>()
        private val stream = ByteChannel()
        private val json = headersOf("Content-Type", listOf("application/json"))
        private fun words(body: Any) = Regex("\"text\":\"([^\"]*)\"").find((body as TextContent).text)!!.groupValues[1]
        private fun says(what: String) = runBlocking { stream.writeStringUtf8(what); stream.flush() }

        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath
            seen += "${request.method.value} $path"
            when {
                path.endsWith("/transcript") -> if (knows && messages.isNotEmpty() && request.headers["X-Huginn-Chat-Record"] == "1") {
                    val rows = messages.filter { "\"system\"" !in it }.map { it.replace("\"type\":\"error\"", "\"kind\":\"system\"").replace("\"type\"", "\"kind\"") } + notes +
                        waits.map { (id, text) -> """{"kind":"user","ts":$clock,"text":"$text","queued":true,"pendingId":"$id"}""" }
                    respond("""{"events":[${rows.mapIndexed { n, row -> row.replaceFirst("{", "{\"seq\":${n + 1},") }.joinToString(",")}],"nextOffset":0,"windowStart":0}""", HttpStatusCode.OK, json)
                } else respond("""{"error":"chat has not run yet"}""", HttpStatusCode.Conflict, json)
                path.endsWith("/messages") -> if (running) {
                    val id = "00000000000${waits.size + 1}"
                    waits += id to words(request.body)
                    respond("""{"ok":true,"queued":true,"position":${waits.size},"pendingId":"$id"}""", HttpStatusCode.Accepted, json)
                } else {
                    messages += """{"type":"user","ts":$clock,"text":"${words(request.body)}"}"""
                    running = true
                    respond(stream, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream")))
                }
                path.endsWith("/cancel") -> {
                    clock++
                    if (waits.isNotEmpty()) {
                        val note = "A message you sent was not delivered, because the run was cancelled. ${waits.joinToString { it.second }}"
                        messages += """{"type":"system","ts":$clock,"text":"$note"}"""
                        notes += """{"kind":"system","ts":$clock,"text":"$note"}"""
                        waits.clear()
                    }
                    messages += """{"type":"error","ts":$clock,"text":"cancelled"}"""
                    running = false
                    says("event: error\ndata: {\"text\":\"cancelled\"}\n\nevent: done\ndata: {}\n\n")
                    respond("""{"ok":true}""", HttpStatusCode.OK, json)
                }
                path.endsWith("/delete") -> { waits.removeAll { it.first == path.split('/').let { p -> p[p.size - 2] } }; respond("""{"ok":true,"result":"deleted"}""", HttpStatusCode.OK, json) }
                path == "/v1/chats/c1" -> respond("""{"id":"c1","turns":0,"running":$running,"pending":${waits.size},"messages":[${messages.joinToString(",")}]}""", HttpStatusCode.OK, json)
                else -> respond("""{"models":[]}""", HttpStatusCode.OK, json)
            }
        })

        fun started() = says("event: started\ndata: {}\n\n")
    }

    private fun inChat(knows: Boolean, look: ChatController.(Server, shown: () -> List<String>, until: (String, () -> Boolean) -> Unit) -> Unit) {
        val server = Server(knows)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val c = ChatController(server.client, "c1", scope)
        // As the view draws it.
        val shown = {
            val page = c.page.value
            val sending = c.pendingSend.value
            ChatStops.withStops(
                page?.events.orEmpty(), c.detail.value?.messages.orEmpty(),
                whole = page != null && page.windowStart == 0L && !c.messagesGone.value, sending = sending,
            ).map { "${it.kind}${if (it.queued) " (waits)" else ""}: ${it.text}" } + listOfNotNull(sending?.let { "user (on its way): $it" })
        }
        val until = { what: String, so: () -> Boolean ->
            val end = System.nanoTime() + 20_000_000_000
            while (!so()) { check(System.nanoTime() < end) { "never: $what. There: ${shown()}. Asked: ${server.seen}" }; Thread.sleep(2) }
        }
        try {
            c.start()
            until("the chat") { c.page.value != null && c.detail.value != null }
            c.send("pears")
            // Not only asked for: a second message that came before it ran would be a first one as well.
            until("the run") { server.running }
            server.started()
            c.look(server, shown, until)
        } finally { c.close(); scope.cancel() }
    }

    @Test
    fun `it is seen where it waits, and can be taken back`() = inChat(knows = true) { server, shown, until ->
        send("apples")
        until("the one that waits") { shown() == listOf("user: pears", "user (waits): apples") }
        val id = page.value!!.events.last().pendingId!!
        runBlocking { assertTrue(server.client.deleteChatPending("c1", id).ok) }
        loadTranscript()
        until("it is taken back") { shown() == listOf("user: pears") }
        assertTrue(running.value)
    }

    @Test
    fun `after a stop it says that it was not sent, and can be had back`() = inChat(knows = true) { _, shown, until ->
        send("apples")
        until("the one that waits") { "user (waits): apples" in shown() }
        cancel()
        until("the end") { !running.value && unsent.value.isNotEmpty() }
        assertEquals(listOf("apples"), unsent.value)
        until("the words") { shown().any { "not delivered" in it } }
        assertEquals(setOf("user: pears", "system: You stopped this", "system: A message you sent was not delivered, because the run was cancelled. apples"), shown().toSet())
        assertEquals(3, shown().size, "each once: ${shown()}")
        assertNull(notice.value)
    }

    @Test
    fun `an older server has the words in its record`() = inChat(knows = false) { server, shown, until ->
        send("apples")
        until("it is with the server") { server.seen.count { it == "POST /v1/chats/c1/messages" } == 2 }
        cancel()
        until("the end") { !running.value && pendingSend.value == null }
        until("the words") { shown().any { "not delivered" in it && "apples" in it } }
        assertEquals(setOf("user: pears", "system: You stopped this", "system: A message you sent was not delivered, because the run was cancelled. apples"), shown().toSet())
    }
}
