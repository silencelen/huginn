package com.silencelen.huginn

import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Shares
import com.silencelen.huginn.data.Watch
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.utils.io.ClosedWriteChannelException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.EOFException
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Screen shares on the wire (docs/reference/api.md, "Screen shares").
 *
 * ⚠ A FRAME IS A RAW BODY WITH ITS OWN HEADERS, and the daemon checks each one:
 * the type against the magic bytes, `X-Huginn-Share-Size` against the image,
 * and the `X-Huginn-Client` id against the client that accepted. A frame that
 * loses any of them on the way is refused, so each is asserted here.
 */
class ShareClientTest {

    private val seen = mutableListOf<HttpRequestData>()
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    private fun client(
        respond: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData,
    ) = HuginnClient(
        baseUrlProvider = { "http://appd.test" },
        tokenProvider = { "test-token" },
        clientIdProvider = { "desk-1" },
        transport = mockTransport("test-token") { request -> seen += request; respond(request) },
    )

    private fun lastBody(): String = (seen.last().body as TextContent).text

    private val id = "0b6f4c1e-0000-4000-8000-00000000abcd"
    private fun share(state: String, client: String? = null) =
        """{"id":"$id","session":"main","requestedAt":5,"kind":"watch","reason":"to see the build",""" +
            """"state":"$state","client":${client?.let { """{"id":"$it","kind":"desktop","name":"pc"}""" } ?: "null"},""" +
            """"target":${if (client != null) "\"screen\"" else "null"},"lastFrame":null,"endedAt":null,"endedBy":null}"""

    @Test
    fun `a digest without shares is an older daemon, and an empty list is not`() {
        val old = json.decodeFromString<Watch>("""{"hash":"a","sessions":{}}""")
        assertNull(old.shares, "absent means the daemon has no screen shares: no card, no menu item")
        val none = json.decodeFromString<Watch>("""{"hash":"a","shares":[]}""")
        assertEquals(emptyList(), none.shares)
        val one = json.decodeFromString<Watch>("""{"hash":"a","shares":[${share("live", "desk-1")}]}""")
        val s = one.shares!!.single()
        assertEquals("live", s.state)
        assertEquals("desk-1", s.client?.id)
        assertTrue(s.boundTo("desk-1"))
        assertTrue(!s.boundTo("desk-2"))
    }

    @Test
    fun `accept names the target and carries this client's id`() = runTest {
        val c = client { respond("""{"share":${share("accepted", "desk-1")}}""", HttpStatusCode.OK) }
        val s = c.acceptShare(id, target = "screen", name = "pc", kind = "desktop")
        assertEquals("accepted", s.state)
        val r = seen.last()
        assertEquals(HttpMethod.Post, r.method)
        assertEquals("/v1/shares/$id/accept", r.url.encodedPath)
        assertEquals("desk-1", r.headers["X-Huginn-Client"])
        val body = lastBody()
        assertTrue(""""target":"screen"""" in body && """"name":"pc"""" in body && """"kind":"desktop"""" in body, body)
    }

    @Test
    fun `stop is the person's stop and says nothing else`() = runTest {
        val c = client { respond("""{"share":${share("ended", "desk-1")}}""", HttpStatusCode.OK) }
        c.stopShare(id)
        assertEquals("/v1/shares/$id/stop", seen.last().url.encodedPath)
        assertTrue("\"by\"" !in lastBody(), "no by:client - a stop from here is always the person's")
        c.declineShare(id)
        assertEquals("/v1/shares/$id/decline", seen.last().url.encodedPath)
    }

    @Test
    fun `share screen starts a watch of this client, accepted at once, in the contract's words`() = runTest {
        val c = client { respond("""{"share":${share("accepted", "desk-1")}}""", HttpStatusCode.Created) }
        c.startShare("main", target = "screen", name = "pc", kind = "desktop")
        val r = seen.last()
        assertEquals("/v1/shares", r.url.encodedPath)
        assertEquals("desk-1", r.headers["X-Huginn-Client"])
        val body = json.parseToJsonElement(lastBody()).toString()
        assertTrue(""""session":"main"""" in body && """"kind":"watch"""" in body, body)
        assertTrue(""""reason":"${Shares.OWN_REASON}"""" in body && Shares.OWN_REASON == "started by you", body)
        assertTrue(""""client":{"name":"pc","kind":"desktop"}""" in body && """"target":"screen"""" in body, body)
    }

    @Test
    fun `a frame goes up raw with the share headers and this client's id`() = runTest {
        val c = client { respond("""{"seq":7}""", HttpStatusCode.Created) }
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3)
        val r = c.sendShareFrame(id, EncodedFrame(bytes, "image/jpeg", 1568, 882), seq = 7, at = 1_700_000_000_123)
        assertIs<FrameSend.Sent>(r)
        val q = seen.last()
        assertEquals("/v1/shares/$id/frames", q.url.encodedPath)
        assertEquals("image/jpeg", q.body.contentType?.toString())
        assertEquals("7", q.headers["X-Huginn-Share-Seq"])
        assertEquals("1700000000123", q.headers["X-Huginn-Share-At"])
        assertEquals("1568x882", q.headers["X-Huginn-Share-Size"])
        assertEquals("desk-1", q.headers["X-Huginn-Client"])
        assertContentEquals(bytes, (q.body as OutgoingContent.ByteArrayContent).bytes(), "the body is the image itself, not multipart")
    }

    @Test
    fun `408 and 429 are retries, a closed share is a refusal, anything else is a failure`() = runTest {
        var code = HttpStatusCode.RequestTimeout
        val c = client { respond("""{"error":"x"}""", code) }
        val f = EncodedFrame(byteArrayOf(1), "image/jpeg", 10, 10)
        assertEquals(FrameSend.Retry(slow = true), c.sendShareFrame(id, f, 1, 1))
        code = HttpStatusCode.TooManyRequests
        assertEquals(FrameSend.Retry(slow = false), c.sendShareFrame(id, f, 2, 1))
        for (closed in listOf(HttpStatusCode.Conflict, HttpStatusCode.Forbidden, HttpStatusCode.NotFound)) {
            code = closed
            assertEquals(FrameSend.Refused, c.sendShareFrame(id, f, 3, 1), "$closed")
        }
        code = HttpStatusCode.BadGateway
        assertIs<FrameSend.Failed>(c.sendShareFrame(id, f, 4, 1))
    }

    /**
     * C2-fix2 8(d): a connection reset or closed in the middle of a frame is that
     * frame lost, exactly like appd's own 408 cut (which answers and then destroys
     * the socket, so the reset can arrive first): wait, re-encode smaller, retry.
     * Never Failed, and never an exception the capture would end the share over.
     */
    @Test
    fun `a connection reset or close during an upload is a slow retry, never a failure`() = runTest {
        var failure: Throwable = IOException("Connection reset")
        val c = client { throw failure }
        val f = EncodedFrame(byteArrayOf(1), "image/jpeg", 10, 10)
        val drops = listOf(
            IOException("Connection reset"),
            IOException("Broken pipe"),
            EOFException("unexpected end of stream on http://appd.test/..."),
            ClosedWriteChannelException(IOException("Socket closed")),
        )
        for (e in drops) {
            failure = e
            assertEquals(FrameSend.Retry(slow = true), c.sendShareFrame(id, f, 1, 1), "${e::class.simpleName}: ${e.message}")
        }
    }

    /**
     * Through huginn core, a reset between the core and appd reaches this app as
     * the core's own 502 with `kind: "unreachable"`: the same lost frame. Any
     * other 502 (no kind, or the core's TLS refusal) is still a failure.
     */
    @Test
    fun `huginn core's word that its link broke while carrying the frame is the same slow retry`() = runTest {
        var body = """{"error":"reaching huginn: POST /v1/shares/x/frames: read tcp 192.0.2.1:50000->192.0.2.2:8787: """ +
            """read: connection reset by peer","kind":"unreachable"}"""
        val c = client { respond(body, HttpStatusCode.BadGateway) }
        val f = EncodedFrame(byteArrayOf(1), "image/jpeg", 10, 10)
        assertEquals(FrameSend.Retry(slow = true), c.sendShareFrame(id, f, 1, 1))
        body = """{"error":"reaching huginn: the certificate changed","kind":"tls"}"""
        assertIs<FrameSend.Failed>(c.sendShareFrame(id, f, 2, 1))
        body = """{"error":"bad gateway"}"""
        assertIs<FrameSend.Failed>(c.sendShareFrame(id, f, 3, 1))
    }

    /**
     * A cancellation thrown from inside the engine while the capture still wants
     * the frame is a lost upload, not the capture's own end: rethrown, it would
     * reach ShareCapture as a failure, which stops the share. The capture's own
     * cancellation (Stop, quit) still goes through untouched.
     */
    @Test
    fun `a cancellation from inside the engine is a lost frame, the capture's own is not swallowed`() = runTest {
        val f = EncodedFrame(byteArrayOf(1), "image/jpeg", 10, 10)
        val c = client { throw CancellationException("the link closed the channel") }
        val r = runCatching { c.sendShareFrame(id, f, 1, 1) }
        assertEquals(FrameSend.Retry(slow = true), r.getOrNull(), "it threw ${r.exceptionOrNull()}")

        val entered = CompletableDeferred<Unit>()
        val hang = client { entered.complete(Unit); awaitCancellation() }
        var returned: FrameSend? = null
        val job = launch { returned = hang.sendShareFrame(id, f, 2, 1) }
        entered.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertNull(returned, "a stopped capture's upload ends with it, it is not turned into a retry")
    }

    @Test
    fun `an older daemon's list is a 404, not a crash`() = runTest {
        val c = client { respond("""{"error":"not found"}""", HttpStatusCode.NotFound) }
        val e = assertFailsWith<HuginnClient.HuginnException> { c.shares() }
        assertEquals(404, e.code)
    }
}
