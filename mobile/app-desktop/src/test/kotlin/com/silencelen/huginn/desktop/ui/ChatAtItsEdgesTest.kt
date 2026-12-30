package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.DraftBook
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Scratchpad
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A chat at its edges: a very long draft in a window that changes, a run that was going on before the app was started, and outputs that are errors. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class ChatAtItsEdgesTest {
    private class Server(@Volatile var events: String, val detail: String) {
        val asked = CopyOnWriteArrayList<String>()
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath
            asked += "${request.method.value} $path"
            val json = headersOf("Content-Type", listOf("application/json"))
            when {
                path.endsWith("/pending/$WAITING/delete") -> { events = events.substringBefore(",{\"seq\":3"); respond("""{"ok":true}""", HttpStatusCode.OK, json) }
                path.endsWith("/transcript") -> respond("""{"events":[$events],"nextOffset":40,"windowStart":0}""", HttpStatusCode.OK, json)
                // A run goes on: its stream stays open and says nothing.
                path.endsWith("/stream") -> respond(ByteChannel(), HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream")))
                path == "/v1/chats/c1" -> respond("""{"id":"c1","mode":"act","turns":1,$detail}""", HttpStatusCode.OK, json)
                else -> respond("""{"models":[]}""", HttpStatusCode.OK, json)
            }
        })
    }

    private fun WindowRig.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) { out += n; if (!n.config.isClearingSemantics) n.children.forEach(::walk) }
        test.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty() + config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("").orEmpty()
    private fun WindowRig.place(words: String, whole: Boolean = false): Rect? = nodes().firstOrNull { if (whole) it.words() == words else words in it.words() }?.let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    @Test
    fun `two hundred lines in the message box leave room for all else at every size of the window`() {
        val server = Server("""{"seq":1,"kind":"user","ts":100,"text":"a question"}""", """"title":"The greenhouse","running":false""")
        val words = (1..200).joinToString("\n") { "line $it of what somebody has written" }
        val size = mutableStateOf(Triple(1000, 700, 1f))
        inWindow(Size(1700f, 1000f), content = { app ->
            CompositionLocalProvider(LocalDensity provides Density(1f, size.value.third)) {
                Box { Box(Modifier.size(size.value.first.dp, size.value.second.dp)) { ChatView(server.client, "c1", app) } }
            }
        }) {
            store.drafts.set(DraftBook.chatKey("c1"), words)
            until("the chat") { place("a question") != null }
            val bad = mutableListOf<String>()
            for (text in listOf(1f, 1.5f)) for (high in listOf(700, 420, 320, 1000)) for (wide in listOf(1700, 900, 428, 900)) {
                test.runOnUiThread { size.value = Triple(wide, high, text) }; frames(6)
                val box = test.onNode(hasSetTextAction()).fetchSemanticsNode()
                val field = Rect(box.positionInRoot, Size(box.size.width.toFloat(), box.size.height.toFloat()))
                val at = "$wide by $high at $text"
                val send = place("Send", whole = true); val name = place("The greenhouse")
                if (send == null || send.bottom > high || send.right > wide) bad += "$at: Send is at $send"
                if (name == null || name.top < 0 || name.width < 40) bad += "$at: the name is at $name"
                if (field.top < (name?.bottom ?: 0f) || field.bottom > high || field.height < 16) bad += "$at: the box is at $field"
                if (box.config.getOrNull(SemanticsProperties.EditableText)?.text != words) bad += "$at: the words are others"
            }
            assertTrue(bad.isEmpty(), bad.joinToString("\n"))
        }
    }

    @Test
    fun `an app that is started while a message waits shows it under what is being written, and it can be taken back`() {
        val server = Server(
            """{"seq":1,"kind":"user","ts":100,"text":"a slow one"},{"seq":2,"kind":"tool","ts":101,"name":"Bash","input":"make"},{"seq":3,"kind":"user","ts":103,"text":"and then the pears","queued":true,"pendingId":"$WAITING"}""",
            """"title":"t","running":true,"seq":3,"partialText":"The first half"""",
        )
        inWindow(Size(900f, 700f), content = { app -> ChatView(server.client, "c1", app) }) {
            until("the chat") { place("and then the pears") != null && place("The first half") != null }
            frames(20)
            assertTrue(place("The first half")!!.top < place("and then the pears")!!.top, "it stands before what it waits for")
            test.onNodeWithText("Delete").performClick()
            until("it asks") { place("Delete this queued message?") != null }
            assertTrue(server.asked.none { "/pending/" in it && it.endsWith("delete") }, "not before it is sure: ${server.asked}")
            test.onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
            until("it is taken back") { server.asked.any { it == "POST /v1/chats/c1/pending/$WAITING/delete" } }
            until("its row to go") { place("and then the pears") == null }
            assertTrue(place("The first half") != null && place("a slow one") != null)
        }
    }

    @Test
    fun `an output that is an error is folded like the others and says so`() {
        val long = "make: *** [all] Error 2" + "\\nsee the log".repeat(40)
        val server = Server(
            """{"seq":1,"kind":"user","ts":100,"text":"go"},{"seq":2,"kind":"tool","ts":101,"name":"Bash","input":"make all"},{"seq":3,"kind":"tool_result","ts":102,"result":"$long","ok":false},{"seq":4,"kind":"assistant","ts":103,"text":"It failed."}""",
            """"title":"t","running":false""",
        )
        inWindow(Size(900f, 700f), content = { app -> ChatView(server.client, "c1", app) }) {
            until("the chat") { place("It failed.") != null }
            frames(10)
            assertTrue(place("see the log") == null, "it lies open")
            assertTrue(place("failed", whole = true) != null || place("Failed") != null, "nothing says that it failed: ${nodes().map { it.words() }.filter { it.isNotBlank() }}")
            test.onNodeWithText("make all", substring = true).performClick(); frames(10)
            assertTrue(place("see the log") != null, "it does not open")
        }
    }
}

private const val WAITING = "0123456789ab"
