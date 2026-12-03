package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The side question's Dismiss call on the wire.
 *
 * Nothing in the commit pins `HuginnClient.dismissSide`: the card tests call a
 * lambda, so a client that posted somewhere else (or posted an Escape to the
 * unchecked `/keys` route) would leave every Kotlin test green. This pins the
 * path, the method, the body, and the answers (409 decoded, 503 thrown).
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class SideDismissCallTest {

    private val seen = mutableListOf<HttpRequestData>()

    private fun client(
        respond: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ) = HuginnClient(
        baseUrlProvider = { "http://appd.test" },
        tokenProvider = { "test-token" },
        transport = mockTransport("test-token") { request -> seen += request; respond(request) },
    )

    @Test
    fun `Dismiss is one POST of the card's id to the session's side dismiss route`() = runTest {
        val c = client { respond("""{"ok":true,"sent":true,"closed":true}""", HttpStatusCode.OK) }
        val r = c.dismissSide("w1", "btw-1a2b")
        assertEquals(1, seen.size)
        assertEquals("/v1/sessions/w1/side/dismiss", seen.single().url.encodedPath)
        assertEquals(HttpMethod.Post, seen.single().method)
        assertEquals("""{"id":"btw-1a2b"}""", (seen.single().body as TextContent).text)
        assertTrue(r.ok && r.sent && r.closed)
    }

    @Test
    fun `a 409 is an answer, decoded with the overlay that is up now`() = runTest {
        val c = client {
            respond(
                """{"ok":false,"reason":"changed","error":"the session shows a different side question now",""" +
                    """"side":{"id":"btw-9","question":"what is the capital of France? one word","answer":"Paris"}}""",
                HttpStatusCode.Conflict,
            )
        }
        val r = c.dismissSide("w1", "btw-1a2b")
        assertFalse(r.ok)
        assertEquals("changed", r.reason)
        assertEquals("btw-9", r.side?.id)
    }

    @Test
    fun `a 503 throws with the daemon's sentence`() = runTest {
        val c = client { respond("""{"ok":false,"reason":"failed","error":"tmux did not take the key"}""", HttpStatusCode.ServiceUnavailable) }
        val e = assertFailsWith<HuginnClient.HuginnException> { c.dismissSide("w1", "btw-1a2b") }
        assertEquals(503, e.code)
    }
}
