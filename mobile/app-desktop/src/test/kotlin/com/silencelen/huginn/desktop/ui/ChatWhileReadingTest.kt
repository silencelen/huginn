package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.LocalTranscriptMetrics
import com.silencelen.huginn.ui.TranscriptMetrics
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

/** A chat that goes on while somebody reads further up in it, and one with many messages waiting. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class ChatWhileReadingTest {

    private fun WindowRig.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        // What a reader is not told is not there: a control that has no room in the line stands in its menu.
        fun walk(n: SemanticsNode) { out += n; if (!n.config.isClearingSemantics) n.children.forEach(::walk) }
        test.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out
    }
    private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }.orEmpty()
    private fun WindowRig.place(words: String): Rect? = nodes().firstOrNull { words in it.words() }?.let { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

    private class Server(@Volatile var events: String, @Volatile var partial: String = "The answer begins") {
        val stream = ByteChannel()
        /** The conversation, and then what the run has written: each is let through between two frames, see [chat]. */
        val page = CompletableDeferred<Unit>()
        val run = CompletableDeferred<Unit>()
        val reads = AtomicInteger()
        val followed = AtomicInteger()
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath
            val json = headersOf("Content-Type", listOf("application/json"))
            when {
                path.endsWith("/transcript") -> { page.await(); respond("""{"events":[$events],"nextOffset":${40 + reads.incrementAndGet()},"windowStart":0}""", HttpStatusCode.OK, json) }
                path.endsWith("/stream") -> { followed.incrementAndGet(); respond(stream, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream"))) }
                path == "/v1/chats/c1" -> { run.await(); respond("""{"id":"c1","mode":"act","turns":1,"title":"t","running":true,"partialText":"$partial","seq":3}""", HttpStatusCode.OK, json) }
                else -> respond("""{"models":[]}""", HttpStatusCode.OK, json)
            }
        })
        /** The page is read again after every tool. */
        fun says(what: String) = runBlocking { stream.writeStringUtf8(what); stream.flush() }
    }

    private fun chat(server: Server, height: Float = 760f, test: WindowRig.() -> Unit) = inWindow(Size(1000f, height), content = { app ->
        CompositionLocalProvider(LocalTranscriptMetrics provides TranscriptMetrics(userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = 6.dp, rowPadding = 4.dp)) { ChatView(server.client, "c1", app) }
    }) {
        // Nothing is drawn meanwhile, so what another thread writes is the conversation that has come.
        val written = AtomicInteger()
        val writes = Snapshot.registerGlobalWriteObserver { if (!java.awt.EventQueue.isDispatchThread()) written.incrementAndGet() }
        try { lands("the conversation", server.page) { written.get() > 0 } } finally { writes.dispose() }
        // It is followed as soon as what it has written so far is known.
        lands("the run", server.run) { server.followed.get() > 0 }
        test()
    }

    /**
     * ⚠ Lets one answer through while no frame is drawn, and waits for it to arrive. In a real window an answer waits for the window's own thread;
     * here it comes on its own one, and in the middle of a frame it left the list at its beginning, or broke Compose, one opening in four.
     */
    private fun WindowRig.lands(what: String, gate: CompletableDeferred<Unit>, there: () -> Boolean) {
        gate.complete(Unit)
        val end = System.nanoTime() + 20_000_000_000
        while (!there()) { check(System.nanoTime() < end) { "never: $what" }; Thread.sleep(1) }
        frames(5)
    }

    private fun row(seq: Int, i: Int) = when (i % 3) {
        0 -> """{"seq":$seq,"kind":"user","ts":$i,"text":"question $i"}"""
        1 -> """{"seq":$seq,"kind":"tool","ts":$i,"name":"Bash","input":"cat $i.yaml","result":"pears $i\napples 18","ok":true}"""
        else -> """{"seq":$seq,"kind":"assistant","ts":$i,"text":"answer $i"}"""
    }

    @Test
    fun `where one reads stays while an answer is written and the page begins further down with everything new`() {
        fun page(last: Int) = (last - 399..last).mapIndexed { n, i -> row(n + 1, i) }.joinToString(",")
        val server = Server(page(400))
        chat(server) {
            until("the chat") { place("The answer begins") != null }
            repeat(60) { test.runOnUiThread { test.scene.sendPointerEvent(PointerEventType.Scroll, Offset(500f, 300f), scrollDelta = Offset(0f, -6f)) }; frames(2) }
            frames(30)
            val read = nodes().filter { it.words().startsWith("answer ") && it.positionInRoot.y in 150f..500f && it.size.height > 0 }.map { it.words() }.first()
            val was = place(read)!!.top
            for (last in listOf(401, 402, 405, 420, 460)) {
                val before = server.reads.get()
                server.events = page(last)
                server.says("event: delta\ndata: {\"text\":\" and goes on, word by word, for a line or two\"}\n\nevent: tool\ndata: {\"name\":\"Bash\"}\n\n")
                until("page $last") { server.reads.get() > before }
                frames(30); Thread.sleep(30); frames(30)
                val now = place(read)
                assertTrue(now != null && abs(now.top - was) < 1.5f, "$read was at $was and is at ${now?.top} after row $last")
            }
        }
    }

    @Test
    fun `ten that wait keep their order at the end, with one taken back and one changed`() {
        fun page(waits: List<String>) = (listOf("""{"seq":1,"kind":"user","ts":1,"text":"the first question"}""") + waits.mapIndexed { n, w -> """{"seq":${n + 2},"kind":"user","ts":${n + 2},"text":"$w","queued":true,"pendingId":"${w.substringAfterLast(' ')}"}""" }).joinToString(",")
        val ten = (1..10).map { "one more p$it" }
        val server = Server(page(ten))
        chat(server, height = 1500f) {
            fun order(of: List<String>) = of.map { it to (place(it) ?: error("$it is not there")).top }.sortedBy { it.second }.map { it.first }
            until("the chat") { place("The answer begins") != null && place("one more p10") != null }
            frames(8)
            (listOf("the first question", "The answer begins") + ten).filter { place(it) != null }.let { assertEquals(it, order(it)) }
            val then = ten.filter { it != "one more p3" }.map { if (it == "one more p5") "something else p5" else it }
            server.events = page(then)
            server.says("event: tool\ndata: {\"name\":\"Bash\"}\n\n")
            until("the change") { place("something else p5") != null }
            frames(8)
            assertEquals(null, place("one more p3"))
            (listOf("The answer begins") + then).filter { place(it) != null }.let { assertTrue(it.size > 8, "$it"); assertEquals(it, order(it)) }
        }
    }
}
