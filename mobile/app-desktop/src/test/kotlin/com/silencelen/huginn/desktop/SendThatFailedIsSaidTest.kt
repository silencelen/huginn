package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** A send that failed gives its text back to the box. In the Conversation tab nothing said why: the reason stood on the Screen tab. */
class SendThatFailedIsSaidTest {
    private fun send(status: HttpStatusCode, answer: String, on: SessionTab, twice: String? = null): SessionController {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val answers = ArrayDeque(listOfNotNull(answer, twice))
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
            transport = mockTransport { r ->
                if (r.url.encodedPath.endsWith("/keys")) respond(answers.removeFirst(), status) else respond("""{"error":"nope"}""", HttpStatusCode.NotFound)
            },
        )
        val c = SessionController(
            client, "build", Presence().apply { setVisible(true) }, PaneLeaseHolder(client, scope),
            SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope,
            sessions = MutableStateFlow(listOf(Session(name = "build", state = null))),
        )
        c.openTab(on)
        try {
            runBlocking { repeat(if (twice == null) 1 else 2) { assertFalse(c.sendLineNow("hello")) } }
        } finally {
            scope.cancel()
        }
        return c
    }

    private val down = """{"error":"reaching huginn: POST /v1/sessions/build/keys: EOF","kind":"unreachable"}"""
    private val unknown = """{"error":"${HuginnClient.BROKE_OFF_SENT}","kind":"unreachable"}"""

    @Test
    fun `the reason stands over the box, in words for the person`() {
        assertEquals(
            "Not sent: your server could not be reached. The text is still in the box.",
            send(HttpStatusCode.BadGateway, down, SessionTab.CONVERSATION).draftNotice.value,
        )
        assertEquals("Not sent: text too long", send(HttpStatusCode.PayloadTooLarge, """{"error":"text too long"}""", SessionTab.CONVERSATION).draftNotice.value)
    }

    @Test
    fun `the Screen tab has a line of its own for it, and says it once`() {
        val c = send(HttpStatusCode.PayloadTooLarge, """{"error":"text too long"}""", SessionTab.SCREEN)
        assertEquals("text too long", c.screenError.value)
        assertNull(c.draftNotice.value)
        // That line goes with the next frame of the pane. What may have arrived has to be read before it is sent again, there too, and
        // stands over the box, where it stays.
        val maybe = send(HttpStatusCode.BadGateway, unknown, SessionTab.SCREEN)
        assertEquals(HuginnClient.BROKE_OFF_SENT, maybe.draftNotice.value)
        assertNull(maybe.screenError.value)
    }

    @Test
    fun `that a message may have arrived is not covered by the next one that did not`() {
        val c = send(HttpStatusCode.BadGateway, unknown, SessionTab.CONVERSATION, twice = down)
        assertEquals(HuginnClient.BROKE_OFF_SENT, c.draftNotice.value)
    }
}
