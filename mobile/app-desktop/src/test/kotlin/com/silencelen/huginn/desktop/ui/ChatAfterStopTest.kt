package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertTrue

/** What a chat says after a Stop, once somebody goes on with it. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class ChatAfterStopTest {
    private class Server(@Volatile var begun: Boolean, @Volatile var messages: String, @Volatile var running: Boolean = false) {
        val asked = CopyOnWriteArrayList<String>()
        val stream = ByteChannel()
        @Volatile var mode = "ask"
        fun says(what: String) = kotlinx.coroutines.runBlocking { stream.writeStringUtf8(what); stream.flush() }
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath; val json = headersOf("Content-Type", listOf("application/json"))
            asked += "${request.method.value} $path"
            when {
                // As the server says it: a chat whose run named no session yet has no page.
                path.endsWith("/transcript") -> if (begun) respond("""{"events":[{"seq":1,"kind":"user","ts":100,"text":"a slow one"}],"nextOffset":40,"windowStart":0}""", HttpStatusCode.OK, json)
                    else respond("""{"error":"chat has not run yet"}""", HttpStatusCode.Conflict, json)
                path.endsWith("/messages") || path.endsWith("/stream") -> respond(stream, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream")))
                path.endsWith("/cancel") -> respond("""{"ok":true}""", HttpStatusCode.OK, json)
                // A change answers the chat's settings, without its messages: those are only in what is asked for.
                path == "/v1/chats/c1" && request.method.value == "PATCH" -> { mode = "act"; respond("""{"id":"c1","mode":"act","turns":1,"title":"t","running":false}""", HttpStatusCode.OK, json) }
                path == "/v1/chats/c1" -> respond("""{"id":"c1","mode":"$mode","turns":${if (begun) 1 else 0},"title":"t","running":$running,"messages":[$messages]}""", HttpStatusCode.OK, json)
                else -> respond("""{"models":[]}""", HttpStatusCode.OK, json)
            }
        })
    }

    private fun WindowRig.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        // What a reader is not told is not there: a control that has no room in the line stands in its menu.
        fun walk(n: SemanticsNode) { out += n; if (!n.config.isClearingSemantics) n.children.forEach(::walk) }
        test.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty() + config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("").orEmpty()
    private fun WindowRig.place(words: String, whole: Boolean = false): Rect? = nodes().firstOrNull { if (whole) it.words() == words else words in it.words() }?.let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    private fun WindowRig.all() = nodes().map { it.words() }.filter { it.isNotBlank() }

    @Test
    fun `a change of Ask and Act after a stop takes nothing out of the conversation`() {
        val server = Server(true, """{"type":"user","text":"a slow one","ts":100},{"type":"assistant","text":"One thing after","ts":107,"partial":true},{"type":"error","text":"cancelled","ts":107}""")
        inWindow(Size(900f, 700f), content = { app -> ChatView(server.client, "c1", app) }) {
            until("the stop") { place("You stopped this") != null && place("One thing after") != null }
            click(place("Ask", whole = true)!!.center)
            until("the choices") { place("Act: also") != null }
            click(place("Act: also")!!.center)
            until("the change") { "PATCH /v1/chats/c1" in server.asked && place("Act", whole = true) != null }
            frames(10)
            assertTrue(place("You stopped this") != null, "nothing says it any more: ${all()}")
            assertTrue(place("One thing after") != null, "what was written is gone")
        }
    }

    @Test
    fun `the first message of a chat that is stopped at once is not lost without a word`() {
        val server = Server(false, "")
        inWindow(Size(900f, 700f), content = { app -> ChatView(server.client, "c1", app) }) {
            until("the chat") { "GET /v1/chats/c1" in server.asked && "GET /v1/chats/c1/transcript" in server.asked }
            frames(30)
            test.onNode(hasSetTextAction()).performClick(); frames(6)
            type("water the pears")
            click(place("Send", whole = true)!!.center)
            until("the run") { "POST /v1/chats/c1/messages" in server.asked }
            server.says("event: started\ndata: {}\n\n")
            frames(20)
            server.messages = """{"type":"user","text":"water the pears","ts":100},{"type":"error","text":"cancelled","ts":101}"""
            val reads = server.asked.count { it == "GET /v1/chats/c1" }
            server.says("event: error\ndata: {\"text\":\"cancelled\"}\n\nevent: done\ndata: {}\n\n")
            until("the end") { server.asked.count { it == "GET /v1/chats/c1" } > reads }
            repeat(30) { frames(2); Thread.sleep(5) }
            assertTrue(listOf("water the pears", "You stopped this", "cancelled").any { place(it) != null }, "nothing on the page says what became of it: ${all()}")
        }
    }

    private fun WindowRig.click(at: Offset) {
        test.runOnUiThread {
            for (type in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) {
                test.scene.sendPointerEvent(
                    type, at,
                    buttons = PointerButtons(isPrimaryPressed = type == PointerEventType.Press),
                    button = PointerButton.Primary.takeIf { type != PointerEventType.Move },
                )
            }
        }
        frames(6)
    }
}
