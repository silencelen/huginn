package com.silencelen.huginn.desktop.ui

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

/** A whole chat as it stands in windows of every width and at every text size: what is there, where, and in what order. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class ChatLayoutTest {

    private val long = "a question that is long enough to fill the whole of a message's own measure, so that its right edge is the column's right edge, too, in every window there is"

    private class Server(val events: String, val detail: String) {
        val posted = CopyOnWriteArrayList<String>()
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath
            if (request.method.value == "POST") posted += "$path ${(request.body as? TextContent)?.text}"
            val (code, body) = when {
                path.endsWith("/transcript") -> HttpStatusCode.OK to """{"events":[$events],"nextOffset":40,"windowStart":0}"""
                path == "/v1/chats/c1" -> HttpStatusCode.OK to """{"id":"c1","mode":"act","turns":1,$detail}"""
                path == "/v1/models" -> HttpStatusCode.OK to """{"models":[]}"""
                path.endsWith("/stream") -> HttpStatusCode.OK to ""
                else -> HttpStatusCode.NotFound to """{"error":"nope"}"""
            }
            // A run goes on: its stream stays open and says nothing.
            if (path.endsWith("/stream")) respond(ByteChannel(), code, headersOf("Content-Type", listOf("text/event-stream")))
            else respond(body, code, headersOf("Content-Type", listOf("application/json")))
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

    private fun chat(server: Server, width: Int, text: Float = 1f, store: (AppStore) -> Unit = {}, test: WindowRig.() -> Unit) = inWindow(
        Size(width.toFloat(), 760f),
        content = { app ->
            CompositionLocalProvider(
                LocalDensity provides Density(1f, text),
                LocalTranscriptMetrics provides TranscriptMetrics(userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = 6.dp, rowPadding = 4.dp),
            ) { ChatView(server.client, "c1", app) }
        },
    ) { store(this.store); test() }

    @Test
    fun `at every width and text size its name, Act and its menu are there, and nothing lies over another`() {
        val names = listOf("A chat about the greenhouse", "n".repeat(200), "שיחה על החממה ועל הצמחים שבה ".repeat(7).trim())
        val bad = mutableListOf<String>()
        for (name in names) for (text in listOf(0.85f, 1f, 1.5f)) for (width in listOf(560, 640, 848, 1280, 3440)) {
            val server = Server("""{"seq":1,"kind":"user","ts":100,"text":"$long"}""", """"title":"$name","running":true,"partialText":"The answer begins","seq":3""")
            chat(server, width, text) {
                until("the chat") { place("The answer begins") != null }
                frames(4)
                val here = "$width at $text, ${name.take(12)}"
                val title = place(name.take(8))
                val act = place("Act")
                val menu = place("Chat actions")
                val doing = place("working…")
                if (title == null || title.width < 60f) bad += "$here: the name has ${title?.width}"
                if (act == null || act.right > width || act.width < 10) bad += "$here: Act is at $act"
                if (menu == null || menu.right > width || menu.width < 10) bad += "$here: the menu is at $menu"
                if (doing == null || doing.right > width || doing.width < 10) bad += "$here: what it is doing is at $doing"
                val line = nodes().filter { n -> n.words().isNotEmpty() && n.positionInRoot.y < 50f && n.size.width > 0 && n.positionInRoot.x < 100_000f }
                    .map { it.words() to Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }.sortedBy { it.second.left }
                line.zipWithNext { a, b -> if (a.second.right > b.second.left + 1f && a.first != b.first) bad += "$here: ${a.first.take(20)} ${a.second} lies over ${b.first.take(20)} ${b.second}" }
            }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test
    fun `the message box stands under the conversation at every width`() {
        val bad = mutableListOf<String>()
        for (width in listOf(560, 848, 1228, 1868, 3388)) {
            val server = Server("""{"seq":1,"kind":"user","ts":100,"text":"$long"},{"seq":2,"kind":"assistant","ts":101,"text":"An answer."}""", """"title":"t","running":false""")
            chat(server, width) {
                until("the chat") { place("An answer.") != null }
                frames(4)
                val answer = place("An answer.")!!
                val question = place(long.take(20))!!
                val clip = place("Attach")!!
                val send = place("Send", whole = true)!!
                if (abs(clip.left - answer.left) > 16f) bad += "$width: the box begins at ${clip.left}, the answer at ${answer.left}"
                if (abs(send.right - question.right) > 24f) bad += "$width: the box ends at ${send.right}, the question at ${question.right}"
            }
        }
        assertTrue(bad.isEmpty(), bad.joinToString("\n"))
    }

    @Test
    fun `what waits stands under the answer that is being written`() {
        val server = Server(
            """{"seq":1,"kind":"user","ts":100,"text":"the first question"},{"seq":2,"kind":"user","ts":103,"text":"and one more","queued":true,"pendingId":"p1"}""",
            """"title":"t","running":true,"partialText":"The answer begins","seq":3""",
        )
        chat(server, 900) {
            until("the chat") { place("The answer begins") != null && place("and one more") != null }
            frames(4)
            val order = listOf("the first question", "The answer begins", "and one more").sortedBy { place(it)!!.top }
            assertEquals(listOf("the first question", "The answer begins", "and one more"), order)
        }
    }

    @Test
    fun `a stop is said in the conversation with what was written by then, and is no error`() {
        val server = Server(
            """{"seq":1,"kind":"user","ts":100,"text":"a slow one"}""",
            """"title":"t","running":false,"messages":[{"type":"user","text":"a slow one","ts":100},{"type":"assistant","text":"One thing after","ts":107,"partial":true},{"type":"error","text":"cancelled","ts":107}]""",
        )
        chat(server, 900) {
            until("the chat") { place("a slow one") != null }
            frames(20)
            assertTrue(place("You stopped this") != null, "nothing says it")
            assertTrue(place("One thing after") != null, "what was written is gone")
            assertTrue(place("cancelled") == null)
        }
    }

    @Test
    fun `a page goes alone`() {
        val server = Server("""{"seq":1,"kind":"user","ts":100,"text":"a"}""", """"title":"t","running":false""")
        chat(server, 900, store = { app ->
            fun flow(name: String) = AppStore::class.java.getDeclaredField(name).apply { isAccessible = true }.get(app) as MutableStateFlow<*>
            @Suppress("UNCHECKED_CAST")
            (flow("_pads") as MutableStateFlow<List<Scratchpad>>).value = listOf(Scratchpad(id = "p9", name = "Plants", content = "tomatoes"))
            @Suppress("UNCHECKED_CAST")
            (flow("_padsAvailable") as MutableStateFlow<Boolean?>).value = true
            app.setPadRef(com.silencelen.huginn.ui.ScratchpadRules.chatRefKey("c1"), "p9")
        }) {
            until("the page's mark") { place("Plants") != null }
            frames(4)
            val send = place("Send", whole = true)!!
            click(send.center)
            until("what is sent") { server.posted.any { "/messages" in it } }
            val sent = server.posted.first { "/messages" in it }
            assertTrue("p9" in sent && "Read this page." in sent, sent)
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
