package com.silencelen.huginn

import com.silencelen.huginn.data.ChatArrival
import com.silencelen.huginn.data.ChatEvent
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A message for a chat that is at work without this client knowing it: another device has started that. The server keeps it for later and says so
 * in JSON, where a stream was asked for.
 */
class ChatQueuedAnswerTest {

    private fun client(status: HttpStatusCode, body: String) = HuginnClient(
        baseUrlProvider = { "http://appd.test" },
        tokenProvider = { "test-token" },
        transport = mockTransport("test-token") { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8")) },
    )

    @Test
    fun `an answer that says it waits is no stream that broke off`() = runTest {
        val events = client(HttpStatusCode.Accepted, """{"ok":true,"queued":true,"position":1,"pendingId":"p1"}""").sendMessage("c1", "plums").toList()
        assertEquals(listOf<ChatEvent>(ChatEvent.Queued), events, "read as a stream it broke off in the middle, and the words came back into the box while the server had them")
    }

    @Test
    fun `a refusal is still one`() = runTest {
        val events = client(HttpStatusCode.Conflict, """{"error":"this chat is stopping — send again in a moment"}""").sendMessage("c1", "plums").toList()
        assertEquals(listOf<ChatEvent>(ChatEvent.Failure("this chat is stopping — send again in a moment")), events)
    }

    /**
     * The link broke under the message, and the chat is at work. That was taken for its proof, also where the run was there before and answers something else: the message was
     * neither at the server nor in the box, and the app said that it had arrived.
     */
    @Test
    fun `a run is only a message's own where the chat's record says so`() = runTest {
        for ((on, there) in listOf("an older thing" to false, "plums" to true, "plums\\n\\n[file]" to true, null to true)) {
            val record = """{"id":"c1","running":true${if (on == null) "" else ""","messages":[{"type":"user","text":"plums"},{"type":"assistant","text":"plums"},{"type":"user","text":"$on"},{"type":"assistant","text":"plums"}]"""}}"""
            val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" }, transport = mockTransport("test-token") { r ->
                respond(if (r.url.encodedPath.endsWith("/transcript")) """{"events":[],"nextOffset":0,"windowStart":0}""" else record, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            })
            // By the clock of the wall: the look has a time limit, and the client answers on threads of its own.
            val found = withContext(Dispatchers.Default) { ChatArrival.look(client, "c1", "plums", wasRunning = false, before = 0) }
            assertEquals(there, found, "at work on $on")
        }
    }

    /**
     * The link broke under [words], which had stood there [before] times. Says whether they are taken for arrived, in a chat that is at work on [on] and shows [page].
     * [got] is what a server says that knows a message by its name.
     */
    private suspend fun arrived(words: String, on: String, page: List<String>, before: Int? = 0, got: Boolean? = null): Boolean {
        fun said(text: String) = JsonPrimitive(text).toString()
        var mid: String? = null
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" }, transport = mockTransport("test-token") { r ->
            if (r.method == HttpMethod.Post) { mid = Regex("\"mid\":\"([0-9a-f]{24})\"").find(r.body.toByteArray().decodeToString())?.groupValues?.get(1); throw IOException("the link is away") }
            val asks = r.url.parameters["mid"]; if (asks != null) assertEquals(mid, asks, "asked for by the name that it went with")
            respond(
                if (r.url.encodedPath.endsWith("/transcript")) """{"events":[${page.withIndex().joinToString(",") { (i, t) -> """{"seq":${i + 1},"kind":"user","text":${said(t)}}""" }}],"nextOffset":0,"windowStart":0}"""
                else """{"id":"c1","running":true,"messages":[{"type":"user","text":${said(on)}}]${if (asks != null && got != null) ""","got":$got""" else ""}}""",
                HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"),
            )
        })
        return withContext(Dispatchers.Default) {
            val name = ChatArrival.newId(); client.sendMessage("c1", words, mid = name).toList()
            ChatArrival.look(client, "c1", words, wasRunning = false, before = before, mid = name)
        }
    }

    /** “Ok” is in “look at this”. It was called arrived for that, and was neither at the server nor in the box. */
    @Test
    fun `a message is not there because another one has its words inside`() = runTest {
        assertEquals(false, arrived("ok", on = "look at this", page = listOf("look at this")))
        assertEquals(true, arrived("ok", on = "ok", page = emptyList()))
        // What waited goes as one, a page rides before it, and a file after it.
        for (whole in listOf("look at this\n\nok", "ok\n\nlook at this", "[Scratchpad \"Main\"]\nmilk\n[End scratchpad]\n\nok")) assertEquals(true, arrived("ok", on = whole, page = emptyList()), whole)
        assertEquals(true, arrived("first this\nand then that", on = "ok\n\nfirst this\nand then that", page = emptyList()))
    }

    /** The same words were said before, and it is at work on those. */
    @Test
    fun `the same words once more are not the ones it is at work on`() = runTest {
        assertEquals(false, arrived("go on", on = "go on", page = listOf("go on"), before = 1))
        assertEquals(true, arrived("go on", on = "go on", page = listOf("go on", "go on"), before = 1))
    }

    /** A server that knows a message by its name is asked for that, and no words are compared. */
    @Test
    fun `the server's own word for it decides`() = runTest {
        assertEquals(false, arrived("go on", on = "go on", page = listOf("go on", "go on"), got = false), "another device has sent the same words")
        assertEquals(true, arrived("go on", on = "look at this", page = emptyList(), before = 1, got = true))
    }

    /** Sent before the chat had been read. What nobody had counted was taken for one more, and the words were neither at the server nor in the box. */
    @Test
    fun `what stood there before nobody has counted proves nothing`() = runTest {
        assertEquals(false, arrived("go on", on = "go on", page = listOf("go on"), before = null))
        assertEquals(true, arrived("go on", on = "go on", page = listOf("go on"), before = null, got = true), "the server's word does")
        assertEquals("null, 0, 1", "${ChatArrival.before(null, "go on")}, ${ChatArrival.before(null, "go on", new = true)}, ${ChatArrival.before(TranscriptPage(events = listOf(TranscriptEvent(seq = 1, kind = "user", text = "go on"))), "go on")}")
    }

    /** The link is away for a moment longer than the first look. The core says so in an answer of its own, and a proxy does: that was taken for the server's word. */
    @Test
    fun `an answer that the server has not given is no look at all`() = runTest {
        for ((code, body, looks, there) in listOf(
            listOf(502, """{"error":"reaching huginn: connection refused","kind":"unreachable"}""", 2, true), listOf(503, "<html>", 2, true), listOf(404, """{"error":"no such chat"}""", 1, false),
        )) {
            var asked = 0
            val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "test-token" }, transport = mockTransport("test-token") { r ->
                if (++asked == 1) respond(body as String, HttpStatusCode.fromValue(code as Int), headersOf(HttpHeaders.ContentType, "application/json"))
                else respond("""{"id":"c1","running":false,"got":true}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            })
            val found = withContext(Dispatchers.Default) { ChatArrival.look(client, "c1", "plums", wasRunning = false, before = 0, mid = ChatArrival.newId()) }
            assertEquals("$there $looks", "$found $asked", "$code")
        }
    }
}
