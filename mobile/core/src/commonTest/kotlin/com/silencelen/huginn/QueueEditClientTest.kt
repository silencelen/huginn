package com.silencelen.huginn

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.SendKeysResult
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.QueuedEdits
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The four queue-edit calls (appd 3.22.0): `POST /v1/sessions/<name>/queued/<id>/delete|edit`
 * and `POST /v1/chats/<id>/pending/<pid>/delete|edit` — the path and body on the
 * wire, the 200 answer decoded whole (result, fresh ccQueue, blockedBy, unsent),
 * and an older daemon's 404 read as "not supported" rather than as a failure.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class QueueEditClientTest {

    private val seen = mutableListOf<HttpRequestData>()

    private fun client(
        respond: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ) = HuginnClient(
        baseUrlProvider = { "http://appd.test" },
        tokenProvider = { "test-token" },
        transport = mockTransport("test-token") { request -> seen += request; respond(request) },
    )

    private fun lastBody(): String = (seen.last().body as TextContent).text

    @Test
    fun `a session delete is a POST to the queued id and decodes the fresh queue`() = runTest {
        val c = client {
            respond(
                """{"ok":true,"result":"deleted","ccQueue":{"certain":true,"items":[
                   {"id":"bbbbbbbbbbbb","text":"second","at":1,"system":false,"editable":true,"truncated":false}]}}""",
                HttpStatusCode.OK,
            )
        }
        val r = c.deleteQueued("w1", "aaaaaaaaaaaa")
        assertEquals("/v1/sessions/w1/queued/aaaaaaaaaaaa/delete", seen.single().url.encodedPath)
        assertEquals(HttpMethod.Post, seen.single().method)
        assertTrue(r.ok)
        assertEquals("deleted", r.result)
        assertTrue(r.supported)
        val q = assertNotNull(r.ccQueue)
        assertEquals(listOf("bbbbbbbbbbbb"), q.items.map { it.id })
    }

    @Test
    fun `a session edit sends the new text and carries unsent and blockedBy back`() = runTest {
        val c = client {
            respond(
                """{"ok":false,"result":"busy","blockedBy":"modal","unsent":["one","two"],"ccQueue":null}""",
                HttpStatusCode.OK,
            )
        }
        val r = c.editQueued("w1", "aaaaaaaaaaaa", "reworded")
        assertEquals("/v1/sessions/w1/queued/aaaaaaaaaaaa/edit", seen.single().url.encodedPath)
        assertEquals("""{"text":"reworded"}""", lastBody())
        assertFalse(r.ok)
        assertEquals("busy", r.result)
        assertEquals("modal", r.blockedBy)
        assertEquals(listOf("one", "two"), r.unsent)
    }

    @Test
    fun `chat pending calls go to the chat route by pending id`() = runTest {
        val c = client { respond("""{"ok":false,"result":"already_delivered"}""", HttpStatusCode.OK) }
        val d = c.deleteChatPending("c1", "cccccccccccc")
        assertEquals("/v1/chats/c1/pending/cccccccccccc/delete", seen.last().url.encodedPath)
        assertEquals("already_delivered", d.result)
        c.editChatPending("c1", "cccccccccccc", "new words")
        assertEquals("/v1/chats/c1/pending/cccccccccccc/edit", seen.last().url.encodedPath)
        assertEquals("""{"text":"new words"}""", lastBody())
    }

    /** An older daemon has no such route: its fall-through 404 is "not found". */
    @Test
    fun `an older daemon's 404 is unsupported, with a sentence naming the version`() = runTest {
        val c = client { respond("""{"error":"not found"}""", HttpStatusCode.NotFound) }
        val r = c.deleteQueued("w1", "aaaaaaaaaaaa")
        assertFalse(r.supported)
        assertFalse(r.ok)
        assertEquals(QueueEditResult.UNSUPPORTED, r.result)
        assertTrue(r.error!!.contains("3.22.0"), r.error)
        val chat = c.editChatPending("c1", "cccccccccccc", "x")
        assertFalse(chat.supported)
    }

    /** A 404 that names a gone session or chat is the route answering, not an old daemon. */
    @Test
    fun `a 404 for a gone session or chat is a real failure, not unsupported`() = runTest {
        val s = client { respond("""{"error":"no such session"}""", HttpStatusCode.NotFound) }
        val e = assertFailsWith<HuginnClient.HuginnException> { s.deleteQueued("w1", "aaaaaaaaaaaa") }
        assertEquals(404, e.code)
        val chat = client { respond("""{"error":"no such chat"}""", HttpStatusCode.NotFound) }
        assertFailsWith<HuginnClient.HuginnException> { chat.deleteChatPending("c1", "cccccccccccc") }
    }

    @Test
    fun `400 and 413 throw with the daemon's sentence`() = runTest {
        val c = client { respond("""{"error":"text too long"}""", HttpStatusCode.PayloadTooLarge) }
        val e = assertFailsWith<HuginnClient.HuginnException> { c.editQueued("w1", "aaaaaaaaaaaa", "x") }
        assertEquals(413, e.code)
        assertEquals("text too long", e.message)
    }

    @Test
    fun `an id that is not twelve hex never reaches the wire`() = runTest {
        val c = client { respond("""{"ok":true,"result":"deleted"}""", HttpStatusCode.OK) }
        assertFailsWith<IllegalArgumentException> { c.deleteQueued("w1", "../keys") }
        assertFailsWith<IllegalArgumentException> { c.editChatPending("c1", "ABC", "x") }
        assertTrue(seen.isEmpty())
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `sendId and pendingId decode, and are null on an older daemon`() {
        assertEquals("dddddddddddd", json.decodeFromString<SendKeysResult>("""{"ok":true,"queued":1,"position":1,"sendId":"dddddddddddd"}""").sendId)
        assertNull(json.decodeFromString<SendKeysResult>("""{"ok":true}""").sendId)
        assertEquals("eeeeeeeeeeee", json.decodeFromString<TranscriptEvent>("""{"seq":1,"kind":"user","text":"x","queued":true,"pendingId":"eeeeeeeeeeee"}""").pendingId)
        assertNull(json.decodeFromString<TranscriptEvent>("""{"seq":1,"kind":"user","text":"x"}""").pendingId)
    }

    @Test
    fun `the unsupported sentence is the shared one`() {
        assertTrue(QueuedEdits.NEEDS_DAEMON.contains("huginn-appd 3.22.0 or newer"))
    }
}
