package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** After Stop the way back for a message that waited is in sight, without a scroll. */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class)
class ChatStopSeenTest {
    @Volatile private var stopped = false
    private val asked = CopyOnWriteArrayList<String>()
    private val stream = ByteChannel()
    private val said = (1..40).joinToString(",") { """{"seq":$it,"kind":"${if (it % 2 == 1) "user" else "text"}","ts":$it,"text":"line $it of the orchard"}""" }
    private val waits = """,{"seq":41,"kind":"user","ts":41,"text":"one more","queued":true,"pendingId":"p1"}"""
    private val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
        val path = request.url.encodedPath; val json = headersOf("Content-Type", listOf("application/json"))
        asked += "${request.method.value} $path"
        when {
            path.endsWith("/transcript") -> respond("""{"events":[$said${if (stopped) "" else waits}],"nextOffset":${if (stopped) 41 else 40},"windowStart":0}""", HttpStatusCode.OK, json)
            path.endsWith("/stream") -> respond(stream, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream")))
            path.endsWith("/cancel") -> { stopped = true; respond("""{"ok":true}""", HttpStatusCode.OK, json) }
            path == "/v1/chats/c1" -> respond("""{"id":"c1","mode":"ask","turns":1,"title":"t","running":${!stopped},"messages":[${if (stopped) """{"type":"error","text":"cancelled","ts":60}""" else ""}]}""", HttpStatusCode.OK, json)
            else -> respond("""{"models":[]}""", HttpStatusCode.OK, json)
        }
    })

    private fun afterStop(height: Float, up: Boolean) = inWindow(Size(960f, height), content = { app -> ChatView(client, "c1", app) }) {
        until("the message that waits") { test.onAllNodesWithText("one more").fetchSemanticsNodes().isNotEmpty() }
        frames(120)
        if (up) {
            repeat(3) { test.runOnUiThread { test.scene.sendPointerEvent(PointerEventType.Scroll, Offset(400f, 300f), scrollDelta = Offset(0f, -6f)) }; frames(4) }
            frames(60); assertTrue(test.onAllNodesWithText("one more").fetchSemanticsNodes().none { it.boundsInRoot.height > 0 }, "it has not scrolled")
        }
        test.onAllNodes((hasContentDescription("Stop") or hasText("Stop")) and hasClickAction()).onFirst().performMouseInput { click() }
        until("the stop") { "POST /v1/chats/c1/cancel" in asked }
        kotlinx.coroutines.runBlocking { stream.writeStringUtf8("event: error\ndata: {\"text\":\"cancelled\"}\n\nevent: done\ndata: {}\n\n"); stream.flush() }
        until("the way back") { test.onAllNodesWithText("Put it back in the message box", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() || !test.onAllNodesWithText("one more").fetchSemanticsNodes().isNotEmpty() }
        repeat(60) { frames(3); Thread.sleep(5) }
        val row = test.onAllNodesWithText("Put it back in the message box", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(1, row.size, "it is not on the page")
        assertTrue(row[0].boundsInRoot.height >= row[0].size.height - 1, "${row[0].boundsInRoot} of ${row[0].size}")
    }

    @Test fun `whoever is at the end sees it`() = afterStop(796f, up = false)
    @Test fun `in a low window as well`() = afterStop(560f, up = false)
    @Test fun `and whoever is a little further up, who has just pressed Stop`() = afterStop(796f, up = true)
}
