package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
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
import io.ktor.utils.io.close
import io.ktor.utils.io.writeStringUtf8
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

/** What is finished of an answer stands where it is until the conversation has it: it was gone for as long as the call after it took to write and to run, and the list sprang back. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class WrittenStaysTest {
    private class Server {
        /** What its page has, and what it has written down of the chat itself. */
        @Volatile var events = user
        @Volatile var record = ""
        @Volatile var partial = "Plums ripen"
        @Volatile var running = true
        /** Whoever reads the page waits for this. False: it is not to be had. */
        @Volatile var page: CompletableDeferred<Boolean>? = null
        @Volatile var stream = ByteChannel()
        val reads = AtomicInteger()
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath
            val json = headersOf("Content-Type", listOf("application/json"))
            when {
                path.endsWith("/transcript") -> {
                    val has = events; reads.incrementAndGet()
                    if (page?.await() == false) respond("{}", HttpStatusCode.BadGateway, json)
                    else respond("""{"events":[$has],"nextOffset":${40 + has.length},"windowStart":0}""", HttpStatusCode.OK, json)
                }
                path.endsWith("/stream") -> respond(stream, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream")))
                path == "/v1/chats/c1" -> respond("""{"id":"c1","mode":"act","turns":1,"title":"t","running":$running,"partialText":"$partial","seq":3,"messages":[$record]}""", HttpStatusCode.OK, json)
                else -> respond("""{"models":[]}""", HttpStatusCode.OK, json)
            }
        })
        /** And the page is asked for. */
        fun WindowRig.says(vararg what: Pair<String, String>) {
            val before = reads.get(); runBlocking { what.forEach { (event, data) -> stream.writeStringUtf8("event: $event\ndata: $data\n\n") }; stream.flush() }
            until("the page is asked for") { reads.get() > before }
        }
        companion object { const val user = """{"seq":1,"kind":"user","ts":1,"text":"When do plums ripen?"}""" }
    }

    private fun said(seq: Int, text: String) = """,{"seq":$seq,"kind":"assistant","ts":$seq,"text":"$text"}"""

    /** What of the talk is on the screen, from above. */
    private fun WindowRig.texts(): List<String> {
        val out = mutableListOf<Pair<Float, String>>()
        fun walk(n: SemanticsNode) {
            n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }?.let { if (listOf("When do", "Plums", "And figs", "You stopped").any(it::startsWith)) out += n.positionInRoot.y to it }
            n.children.forEach(::walk)
        }
        test.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walk)
        return out.sortedBy { it.first }.map { it.second }
    }

    /** A chat at work, with the first words of its answer. */
    private fun chat(test: WindowRig.(Server) -> Unit) { val server = Server(); inWindow(Size(1000f, 760f), content = { app ->
        CompositionLocalProvider(LocalTranscriptMetrics provides TranscriptMetrics(userBubbleFraction = 1f, userBubbleMaxWidth = 640.dp, rowSpacing = 6.dp, rowPadding = 4.dp)) { ChatView(server.client, "c1", app) }
    }, test = { until("the chat") { texts() == listOf(ask, "Plums ripen") }; test(server) }) }

    /** In every picture of the next while. */
    private fun WindowRig.stands(what: String, vararg texts: String) = repeat(25) { assertEquals(texts.toList(), texts(), what); frames(1); Thread.sleep(8) }

    private val ask = "When do plums ripen?"
    private val first = "Plums ripen in August."
    private val finishes = arrayOf("delta" to """{"text":" in August."}""", "assistant" to """{"text":"$first"}""")

    @Test
    fun `a part that is finished stays until the page has it, and the next one is written under it`() = chat { server -> with(server) {
        says(*finishes); stands("the page is read, and has nothing of it yet", ask, first)
        page = CompletableDeferred(); events += said(2, first)
        says("tool" to """{"name":"Bash","input":"ls plums"}"""); stands("the page that has it is on its way", ask, first)
        runBlocking { stream.writeStringUtf8("event: delta\ndata: {\"text\":\"And figs\"}\n\n"); stream.flush() }
        until("the next part") { texts().last() == "And figs" }; stands("and is still on its way", ask, first, "And figs")
        page!!.complete(true); stands("it is there", ask, first, "And figs")
    } }

    @Test
    fun `and so does the last one as the run ends, also where the page is not to be had`() {
        for (has in listOf(true, false)) chat { server -> with(server) {
            page = CompletableDeferred(); events += said(2, first); running = false; partial = ""
            says(*finishes, "result" to "{}", "done" to "{}"); stands("the page is on its way", ask, first)
            page!!.complete(has); stands("it was read: $has", ask, first)
        } }
    }

    /** Claude Code writes none of that message down, and the chat's record has all of it. */
    @Test
    fun `what was finished by a Stop stands there with what was not`() = chat { server -> with(server) {
        says(*finishes); stands("it is finished", ask, first)
        running = false; partial = ""; record = """{"type":"user","text":"$ask","ts":1},{"type":"assistant","text":"$first","ts":2},{"type":"assistant","text":"And figs","ts":3,"partial":true},{"type":"error","text":"cancelled","ts":3}"""
        says("delta" to """{"text":"And figs"}""", "error" to """{"text":"cancelled"}""", "done" to "{}")
        until("the Stop is said") { texts().last() == "You stopped this" }; stands("once each", ask, first, "And figs", "You stopped this")
    } }

    /** The link went away in the middle of it, and it is over by the time the app is back. */
    @Test
    fun `half of one stands until the page has the whole`() = chat { server -> with(server) {
        page = CompletableDeferred(); events += said(2, first); running = false; partial = ""
        val before = reads.get(); stream.close(); until("the page is asked for") { reads.get() > before }
        stands("the page is on its way", ask, "Plums ripen")
        page!!.complete(true); until("the whole of it") { texts() == listOf(ask, first) }; stands("it is there", ask, first)
    } }

    /** By the time the app is back that part is finished, and its call runs: nothing more is told of it, and the page was not read. */
    @Test
    fun `half of one stands until the page has the whole, also where the run goes on`() = chat { server -> with(server) {
        page = CompletableDeferred(); events += said(2, first); partial = ""
        val before = reads.get(); val gone = stream; stream = ByteChannel(); gone.close(); until("the page is asked for") { reads.get() > before }
        stands("the page is on its way", ask, "Plums ripen")
        page!!.complete(true); until("the whole of it") { texts() == listOf(ask, first) }; stands("it is there", ask, first)
        runBlocking { stream.writeStringUtf8("event: delta\ndata: {\"text\":\"And figs\"}\n\n"); stream.flush() }
        until("the next part") { texts().last() == "And figs" }; stands("and it goes on", ask, first, "And figs")
    } }

    /** A message waited, and its run began while the link was away. */
    @Test
    fun `what was finished does not stand under the next question`() = chat { server -> with(server) {
        says(*finishes); stands("it is finished, and the page does not have it", ask, first)
        page = CompletableDeferred(); events += said(2, first) + """,{"seq":3,"kind":"user","ts":5,"text":"And figs?"}"""; partial = ""; record = """{"type":"user","text":"$ask","ts":1},{"type":"user","text":"And figs?","ts":4}"""
        val before = reads.get(); val gone = stream; stream = ByteChannel(); gone.close(); until("the page is asked for") { reads.get() > before }
        stands("the page is on its way", ask, first)
        page!!.complete(true); until("the next question") { texts().last() == "And figs?" }; stands("once", ask, first, "And figs?")
    } }

    @Test
    fun `and of a run that is over and wrote nothing down it goes`() = chat { server -> with(server) {
        says(*finishes); stands("it is finished", ask, first); running = false; partial = ""
        says("result" to "{}", "done" to "{}"); until("nothing of it comes") { texts() == listOf(ask) }
    } }
}
