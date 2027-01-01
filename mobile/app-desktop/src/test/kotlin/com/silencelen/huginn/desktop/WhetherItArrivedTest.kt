package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** The link breaks under a message to a chat, and the app has to find out whether the server has it: the words are in the box again only where it has not. */
class WhetherItArrivedTest {
    private class Rig {
        val window = CoroutineScope(Dispatchers.Default.limitedParallelism(1) + SupervisorJob())
        val under = UnderWay(); val drafts = ConcurrentHashMap<String, String>()
        /** The messages that the server has, and what stands in the conversation. */
        val got = CopyOnWriteArrayList<String>(); val events = CopyOnWriteArrayList<String>()
        /** Holds the conversation's page, or the message. */
        @Volatile var page: CompletableDeferred<Unit>? = null
        @Volatile var line: CompletableDeferred<Unit>? = null
        /** Whether the link breaks before the server has the message. */
        @Volatile var before = true
        @Volatile var works = false
        /** What the server adds where it is asked for a message by its name. */
        @Volatile var names: () -> String = { "" }
        /** So many times after that the server is not reached. */
        val away = AtomicInteger(0); val asked = AtomicInteger(0)
        private val json = headersOf("Content-Type", listOf("application/json"))
        private fun says(kind: String, text: String) { events += """{"seq":${events.size + 1},"kind":"$kind","ts":${100 + events.size},"text":"$text"}""" }
        init { says("user", "go on"); says("assistant", "Done.") }
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { r ->
            val path = r.url.encodedPath
            if (r.method == HttpMethod.Post) {
                val words = Regex("\"text\":\"(.*?)\"").find(r.body.toByteArray().decodeToString())!!.groupValues[1]; asked.incrementAndGet(); line?.await()
                if (!before) { got += words; says("user", words); works = true }
                throw IOException("the link broke")
            }
            if (path.endsWith("/stream")) awaitCancellation()
            // As the core says it for a server that it does not reach.
            if (asked.get() > 0 && away.getAndDecrement() > 0) return@mockTransport respond("""{"error":"reaching huginn: connection refused","kind":"unreachable"}""", HttpStatusCode.BadGateway, json)
            respond(when {
                path.endsWith("/transcript") -> { page?.await(); """{"events":[${events.joinToString(",")}],"nextOffset":60,"windowStart":0}""" }
                path == "/v1/chats/c1" -> """{"id":"c1","title":"Budget","mode":"ask","turns":1,"claudeSessionId":"s1","messages":[{"type":"user","text":"go on","ts":90},{"type":"assistant","text":"Done.","ts":91},{"type":"result","ts":92}],"running":$works${if (r.url.parameters["mid"] != null) names() else ""}}"""
                else -> """{"models":[]}"""
            }, HttpStatusCode.OK, json)
        })
        private fun <T> ui(what: () -> T): T = runBlocking(window.coroutineContext) { what() }
        fun until(what: String, so: () -> Boolean) { val end = System.nanoTime() + 20_000_000_000; while (!so()) { check(System.nanoTime() < end) { "never: $what (it has $got, in the boxes $drafts)" }; Thread.sleep(5) } }
        fun opens(): Desk = ui {
            under.desk("chat:c1") { ended -> Desk("c1", "chat:c1", client, window.coroutineContext, says = {}, ended = ended, toDraft = { k, puts -> drafts[k] = puts(drafts[k].orEmpty()) }) }.also { d ->
                d.chat = ChatController(client, "c1", d.scope, onRefusedSend = d::back, saysAway = d::saysAway); d.opens(); d.chat!!.start()
            }
        }
        fun sends(desk: Desk, words: String) = ui { desk.sends(words) { desk.chat!!.send(words).await() } }
        /** What the server has, and what is in the box. */
        fun state() = "$got [${drafts["chat:c1"].orEmpty()}]"
    }
    private fun rig(what: Rig.() -> Unit) { val r = Rig(); try { r.what() } finally { r.window.cancel() } }

    /** “Go on” was said and answered here long ago, and is sent once more before the conversation has been read. What nobody had counted was taken for one more. */
    @Test
    fun `the same words as before, and the conversation was not read yet`() {
        for ((read, names) in listOf(true to "", false to "", false to ""","got":false""")) rig {
            this.names = { names }; line = CompletableDeferred(); if (!read) page = CompletableDeferred()
            val d = opens(); until("its record") { d.chat!!.detail.value != null && (!read || d.chat!!.page.value != null) }
            sends(d, "go on"); until("it is on its way") { asked.get() == 1 }; line!!.complete(Unit); Thread.sleep(200); page?.complete(Unit)
            until("it has an answer") { !d.sending }; assertEquals("[] [go on]", state(), "read $read, the server says [$names]")
        }
    }

    /** The server has it and is at work on it, and is away for a moment longer than the first look. */
    @Test
    fun `the server is not reached at once`() {
        for (times in listOf(0, 1, 2)) rig {
            before = false; names = { ""","got":${got.isNotEmpty()}""" }; away.set(times); val d = opens(); until("its page") { d.chat!!.detail.value != null && d.chat!!.page.value != null }
            sends(d, "prune the pears"); until("it has an answer") { !d.sending }; assertEquals("[prune the pears] []", state(), "away $times times")
        }
    }

    /** Away for longer than it looks: then nobody knows, and the words are in the box again. But they stand in the conversation as soon as that can be read, before somebody sends them twice. */
    @Test
    fun `what is there after all is seen once the server is back`() = rig {
        before = false; names = { ""","got":true""" }; away.set(5); val d = opens(); until("its page") { d.chat!!.detail.value != null && d.chat!!.page.value != null }
        sends(d, "prune the pears"); until("it has an answer") { !d.sending }; assertEquals("[prune the pears] [prune the pears]", state())
        until("it is seen") { d.chat!!.page.value!!.events.any { it.text == "prune the pears" } && d.chat!!.running.value }
    }
}
