package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import java.io.IOException
import java.net.ConnectException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A chat's message whose connection broke after huginn had read it: the run may have begun, so nobody is told to send it again. */
class ChatSendBrokeOffTest {
    private val id = "11111111-2222-3333-4444-555555555555"

    private fun waitFor(cond: () -> Boolean): Boolean {
        val end = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < end) { if (cond()) return true; Thread.sleep(10) }
        return cond()
    }

    private class Chat(val c: ChatController, val got: List<String>, val back: List<String>, val scope: CoroutineScope)

    /** A chat whose server reads every message whole and whose connection breaks then, or cannot be made at all. */
    private fun chat(busy: Boolean, reads: Boolean): Chat {
        val got = CopyOnWriteArrayList<String>()
        val back = CopyOnWriteArrayList<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
            transport = mockTransport { r ->
                if (r.method == HttpMethod.Post) {
                    if (!reads) throw ConnectException("Connection refused")
                    got += r.body.toByteArray().decodeToString()
                    throw IOException("unexpected end of stream on http://localhost/...")
                }
                val p = r.url.encodedPath
                if (p.endsWith("/stream")) awaitCancellation()
                val running = busy || got.isNotEmpty()
                val body = when {
                    p.endsWith("/transcript") -> """{"events":[],"nextOffset":0,"windowStart":0}"""
                    p.endsWith("/v1/models") -> """{"models":[]}"""
                    else -> """{"id":"$id","title":"Budget","mode":"ask","turns":${if (running) 1 else 0},"running":$running}"""
                }
                respond(body, HttpStatusCode.OK, headersOf("Content-Type", listOf("application/json")))
            },
        )
        return Chat(ChatController(client, id, scope, onRefusedSend = { back += it }), got, back, scope)
    }

    @Test
    fun `it is not called refused, and it says that it may have arrived`() {
        val x = chat(busy = false, reads = true)
        try {
            x.c.start()
            x.c.send("pay the bill")
            assertTrue(waitFor { x.c.notice.value != null }, "nothing is said")
            val said = x.c.notice.value.orEmpty()
            assertTrue("arrived" in said, "huginn has it (${x.got}), the text is back in the box (${x.back}), and it says: $said")
        } finally { x.scope.cancel() }
    }

    @Test
    fun `one for a chat that is at work comes back to the box when it could not go`() {
        val x = chat(busy = true, reads = false)
        try {
            x.c.start()
            assertTrue(waitFor { x.c.running.value }, "the chat never ran")
            x.c.send("and the other one")
            assertTrue(waitFor { x.c.notice.value != null }, "nothing is said")
            assertEquals(listOf("and the other one"), x.back.toList(), "the box was cleared at Send, and it says: ${x.c.notice.value}")
        } finally { x.scope.cancel() }
    }
}
