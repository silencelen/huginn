package com.silencelen.huginn.data

import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The look at a chat after a message whose link broke: huginn has it, or it is as unknown as before. */
class ChatArrivalTest {
    private fun said(vararg texts: String) = texts.withIndex().joinToString(",", """{"total":${texts.size},"events":[""", "]}") { (i, t) -> """{"i":$i,"kind":"user","text":"$t"}""" }

    /** [answers] in their order, the last one for ever; null is a link that is down. */
    private fun client(running: Boolean, vararg answers: String?): HuginnClient {
        var n = 0
        return HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { r ->
            if (!r.url.encodedPath.endsWith("/transcript")) return@mockTransport respond("""{"id":"c","running":$running}""", headers = headersOf("Content-Type", "application/json"))
            val a = answers[minOf(n++, answers.size - 1)] ?: throw IOException("unexpected end of stream")
            if (a.isEmpty()) respond("""{"error":"no transcript"}""", HttpStatusCode.NotFound) else respond(a, headers = headersOf("Content-Type", "application/json"))
        })
    }

    // By the clock of the wall: the look has a time limit, and the client answers on threads of its own.
    private suspend fun look(c: HuginnClient, wasRunning: Boolean, before: Int): Boolean {
        val began = System.nanoTime()
        return ChatArrival.look(c, "c", "hello", wasRunning, before).also {
            val ms = (System.nanoTime() - began) / 1_000_000
            assertTrue(ms <= 14_000, "the person waited $ms ms")
        }
    }

    @Test
    fun `what stands there now and did not before has arrived`() = runBlocking {
        assertTrue(look(client(false, said("one", "hello")), wasRunning = false, before = 0))
        assertTrue(look(client(true, said("hello", "hello")), wasRunning = true, before = 1))
    }

    @Test
    fun `the same words from before are not this message`() = runBlocking {
        assertFalse(look(client(false, said("hello")), wasRunning = false, before = 1))
        assertFalse(look(client(true, said("one", "two")), wasRunning = true, before = 0), "that it is at work says nothing where it was before")
    }

    @Test
    fun `a chat that has begun to work since then has it`() = runBlocking {
        assertTrue(look(client(true, said()), wasRunning = false, before = 0))
    }

    @Test
    fun `a link that comes back within seconds is waited for, one that does not is not`() = runBlocking {
        assertTrue(look(client(false, null, null, said("hello")), wasRunning = false, before = 0))
        assertFalse(look(client(false, null), wasRunning = false, before = 0))
    }

    @Test
    fun `a chat with nothing written yet, or none, is no proof`() = runBlocking {
        assertFalse(look(client(false, ""), wasRunning = false, before = 0))
        assertEquals(0, ChatArrival.times(null, "hello"))
    }
}
