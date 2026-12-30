package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionMeta
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** "Not sent" is said only of what was not sent: whoever reads it presses Send again. */
class SaidNotSentTest {
    private fun said(fails: () -> Nothing): String? {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val client = HuginnClient(
            baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" },
            transport = mockTransport { r ->
                if (!r.url.encodedPath.endsWith("/keys")) return@mockTransport respond("""{"error":"nope"}""", HttpStatusCode.NotFound)
                r.body.toByteArray() // huginn has the message, and types it
                fails()
            },
        )
        val c = SessionController(
            client, "build", Presence().apply { setVisible(true) }, PaneLeaseHolder(client, scope),
            SessionMetaSaver(scope, { _, _, _ -> SessionMeta() }), scope,
            sessions = MutableStateFlow(listOf(Session(name = "build", state = null))),
        )
        c.openTab(SessionTab.CONVERSATION)
        try { runBlocking { assertFalse(c.sendLineNow("hello")) } } finally { scope.cancel() }
        return c.draftNotice.value
    }

    @Test
    fun `a message huginn has read is not said to be not sent, on this app's own link either`() {
        val wrong = listOf("the connection broke" to { throw IOException("unexpected end of stream on https://192.0.2.7:8787/...") }, "no answer in time" to { throw SocketTimeoutException("timeout") })
            .map { (what, how) -> what to said(how) }.filter { (_, s) -> s == null || s.startsWith("Not sent") }
        assertEquals(emptyList(), wrong)
    }
}
