package com.silencelen.huginn.desktop

import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.mockTransport
import com.silencelen.huginn.ui.ChatStops
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An open chat hears of what is done in it on another device, and of the end of a run over a connection that has died. */
class ChatElsewhereTest {

    private class Rig {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        @Volatile var running = false
        @Volatile var turns = 1
        @Volatile var at = 100L
        @Volatile var partial = ""
        @Volatile var said = listOf("user" to "figs", "assistant" to "In July.")
        @Volatile var waits = listOf<String>()
        /** A message that is sent is not answered. */
        @Volatile var mute = false
        /** The link is gone. */
        @Volatile var down = false
        /** And this, that there is no such chat. */
        @Volatile var none = false
        /** What its record says was said. */
        @Volatile var log = ""
        /** And that somebody is asked. */
        @Volatile var asks = ""
        /** What there is to choose from takes until then. */
        @Volatile var models: CompletableDeferred<Unit>? = null
        /** Its record takes until then. */
        @Volatile var record: CompletableDeferred<Unit>? = null
        @Volatile var stream = ByteChannel()
        val seen = CopyOnWriteArrayList<String>()
        val back = CopyOnWriteArrayList<String>()
        val client = HuginnClient(baseUrlProvider = { "http://appd.test" }, tokenProvider = { "t" }, transport = mockTransport { request ->
            val path = request.url.encodedPath; val what = "${request.method.value} $path"
            // When it asks for those is no part of this.
            if (!path.endsWith("/suggestions")) seen += what
            val json = headersOf("Content-Type", listOf("application/json"))
            if (down) throw java.io.IOException("no route to host")
            if (path == "/v1/chats/c1") record?.await()
            if (path == "/v1/models") models?.await()
            if (none) return@mockTransport respond("""{"error":"no such chat"}""", HttpStatusCode.NotFound, json)
            when {
                path.endsWith("/transcript") -> respond("""{"events":[${(said.mapIndexed { i, (kind, t) -> """{"seq":${i + 1},"kind":"$kind","ts":${10 + i},"text":"$t"}""" } +
                    waits.mapIndexed { i, t -> """{"seq":${said.size + i + 1},"kind":"user","ts":${90 + i},"text":"$t","queued":true,"pendingId":"p$i"}""" }).joinToString(",")}],"nextOffset":${said.size}}""", HttpStatusCode.OK, json)
                what == "POST /v1/chats/c1/messages" && mute -> awaitCancellation()
                path.endsWith("/stream") || what == "POST /v1/chats/c1/messages" -> respond(stream, HttpStatusCode.OK, headersOf("Content-Type", listOf("text/event-stream")))
                path == "/v1/chats/c1" -> respond("""{"id":"c1","turns":$turns,"updatedAt":$at,"running":$running,"messages":[$log],"questions":[$asks]${if (running) ""","seq":3,"partialText":"$partial"""" else ""}}""", HttpStatusCode.OK, json)
                else -> respond("""{"models":[{"id":"opus","display":"Opus"}]}""", HttpStatusCode.OK, json)
            }
        })
        val c = ChatController(client, "c1", scope, onRefusedSend = { back += it })

        fun row(pending: Int = waits.size) = Chat("c1", turns = turns, updatedAt = at, running = running, pending = pending)
        fun shown() = c.page.value?.events.orEmpty().joinToString(" | ") { it.text.orEmpty() }
        fun until(what: String, ms: Long = 20_000, so: () -> Boolean) { val end = System.nanoTime() + ms * 1_000_000; while (!so()) { check(System.nanoTime() < end) { "never: $what (${seen.joinToString()})" }; Thread.sleep(2) } }
        fun says(what: String) = runBlocking { stream.writeStringUtf8(what); stream.flush() }
        /** What was asked for before is no part of what comes. */
        fun quiet() { var was = -1; while (was != seen.size) { was = seen.size; Thread.sleep(150) } }
        fun asks(row: Chat): List<String> { quiet(); val before = seen.size; c.heard(row); Thread.sleep(250); return seen.drop(before) }
        fun written() = "${c.written.value.without(ChatStops.conversation(c.page.value, c.detail.value, gone = false)).parts} [${c.partial.value}]"
    }

    private fun chat(test: Rig.() -> Unit) { val rig = Rig(); try { rig.c.start(); rig.until("the chat") { rig.c.page.value != null && rig.c.detail.value != null }; Thread.sleep(50); rig.test() } finally { rig.c.close(); rig.scope.cancel() } }

    @Test
    fun `what is asked on another device and its answer are here`() = chat {
        assertEquals(emptyList(), asks(row()), "the same as it was"); assertEquals(emptyList(), asks(row().copy(updatedAt = 99, turns = 0, running = true)), "a list that was read before")
        said = said + ("user" to "and plums"); running = true; partial = "Plums ripen"; at = 130; c.heard(row())
        until("what was asked there") { "and plums" in shown() && c.partial.value == "Plums ripen" && c.running.value && "GET /v1/chats/c1/stream" in seen }
        assertEquals(emptyList(), asks(row().copy(updatedAt = 131)), "its run is followed, and that tells of it")
        said = said + ("assistant" to "In August."); running = false; turns = 2; at = 140; says("event: assistant\ndata: {\"text\":\"In August.\"}\n\nevent: done\ndata: {}\n\n")
        until("its end") { !c.running.value && "August" in shown() && c.detail.value?.updatedAt == 140L }; assertEquals(emptyList(), asks(row()))
        // A whole turn between two looks at the list.
        said = said + ("user" to "and pears") + ("assistant" to "In September."); turns = 3; at = 150; c.heard(row()); until("what came and went") { "In September." in shown() }
        assertEquals("[] []", written())
    }

    @Test
    fun `what waits for the end of its run there is here`() = chat {
        running = true; partial = "Plums ripen"; at = 130; c.heard(row()); until("its run") { c.partial.value == "Plums ripen" }; Thread.sleep(150)
        waits = listOf("and pears"); c.heard(row()); until("what waits") { c.page.value?.events.orEmpty().any { it.queued } }
        assertEquals(emptyList(), asks(row()), "it is here"); assertEquals("[] [Plums ripen]", written())
        waits = emptyList(); c.heard(row()); until("that it was taken back") { c.page.value?.events.orEmpty().none { it.queued } }
    }

    @Test
    fun `the end of a run comes though its connection has died`() = chat {
        running = true; partial = "Plums ripen"; at = 130; c.heard(row()); until("its run") { c.partial.value == "Plums ripen" }; Thread.sleep(150)
        // The computer slept, and nobody is told that the connection is none any more.
        said = said + ("user" to "and plums") + ("assistant" to "Plums ripen in August."); running = false; turns = 2; at = 140; c.heard(row())
        until("the answer", 4_000) { "August" in shown() && !c.running.value }; Thread.sleep(100); assertEquals("[] []", written()); assertEquals(null, c.activity.value)
    }

    @Test
    fun `a message on its way is left alone`() = chat {
        mute = true; c.send("and plums"); until("its way") { "POST /v1/chats/c1/messages" in seen }; at = 130; assertEquals(emptyList(), asks(row()))
        c.afresh(); Thread.sleep(150); assertEquals(emptyList(), back.toList()); assertEquals("and plums", c.pendingSend.value)
    }

    @Test
    fun `a list that comes as an answer ends says nothing`() = chat {
        running = true; partial = "Plums ripen"; at = 130; c.heard(row()); until("its run") { c.partial.value == "Plums ripen" }; Thread.sleep(150)
        fun reads() = seen.count { it == "GET /v1/chats/c1" }
        val slow = CompletableDeferred<Unit>(); record = slow; val before = reads()
        said = said + ("user" to "and plums") + ("assistant" to "In August."); running = false; turns = 2; at = 140; says("event: assistant\ndata: {\"text\":\"In August.\"}\n\nevent: done\ndata: {}\n\n")
        until("its record is asked for") { reads() > before }; c.heard(row()); Thread.sleep(200); assertEquals(null, c.notice.value)
        record = null; slow.complete(Unit); until("the answer") { "August" in shown() && !c.running.value && c.detail.value?.updatedAt == 140L }; Thread.sleep(100); assertEquals("[] []", written()); assertEquals(null, c.notice.value)
    }

    @Test
    fun `an answer goes on after the computer has slept`() = chat {
        running = true; partial = "Plums ripen"; at = 130; c.heard(row()); until("its run") { c.partial.value == "Plums ripen" }; Thread.sleep(150)
        // Nothing comes over that connection any more.
        stream = ByteChannel(); partial = "Plums ripen in Au"; c.afresh(); until("what was written meanwhile") { c.partial.value == "Plums ripen in Au" }
        says("event: delta\ndata: {\"text\":\"gust.\"}\n\n"); until("the rest") { c.partial.value == "Plums ripen in August." }; assertEquals("[] [Plums ripen in August.]", written()); assertTrue(c.running.value)
        said = said + ("user" to "and plums") + ("assistant" to "Plums ripen in August."); running = false; turns = 2; at = 140; c.afresh()
        until("its end") { "August" in shown() && !c.running.value }; Thread.sleep(100); assertEquals("[] []", written()); assertEquals(null, c.notice.value)
        val before = seen.size; c.afresh(); Thread.sleep(150); assertEquals(before, seen.size, "a chat that rests")
    }

    @Test
    fun `after a stop nothing stands there twice though the connection has died`() = chat {
        said = said + ("user" to "and plums"); running = true; partial = "Plums ripen"; at = 130; c.heard(row()); until("its run") { c.partial.value == "Plums ripen" && "and plums" in shown() }; Thread.sleep(150)
        // The stop gets there over another one.
        running = false; at = 140; log = """{"type":"user","ts":12,"text":"and plums"},{"type":"assistant","ts":13,"text":"Plums ripen","partial":true},{"type":"error","ts":13,"text":"cancelled"}"""; c.cancel()
        until("that it is over", 8_000) { !c.running.value && c.partial.value.isEmpty() }; quiet()
        assertEquals("[] []", written()); assertEquals(1, ChatStops.conversation(c.page.value, c.detail.value, gone = false).count { "Plums ripen" in it.text.orEmpty() }); assertEquals(null, c.notice.value)
    }

    @Test
    fun `a stop that did not get there cuts nothing off`() = chat {
        c.send("and plums"); until("its way") { "POST /v1/chats/c1/messages" in seen }
        says("event: started\ndata: {\"chatId\":\"c1\"}\n\nevent: delta\ndata: {\"text\":\"Plums ripen\"}\n\n"); until("its run") { c.running.value && c.partial.value == "Plums ripen" }; quiet()
        // For a moment nothing new gets through, and the connection that is there goes on.
        down = true; c.cancel(); until("that it is said") { c.notice.value.orEmpty().startsWith("Could not stop this") }; Thread.sleep(2_600)
        says("event: delta\ndata: {\"text\":\" in August.\"}\n\n"); until("the rest", 2_000) { c.partial.value == "Plums ripen in August." }; assertTrue(c.running.value)
    }

    @Test
    fun `a stop that is there before the message is cuts nothing off`() = chat {
        c.send("and plums"); until("its way") { "POST /v1/chats/c1/messages" in seen }; c.cancel(); until("the stop") { "POST /v1/chats/c1/cancel" in seen }; quiet()
        says("event: started\ndata: {\"chatId\":\"c1\"}\n\nevent: delta\ndata: {\"text\":\"Plums ripen\"}\n\n"); until("its run") { c.partial.value == "Plums ripen" }; Thread.sleep(2_600)
        says("event: delta\ndata: {\"text\":\" in August.\"}\n\n"); until("the rest", 2_000) { c.partial.value == "Plums ripen in August." }; assertTrue(c.running.value)
    }

    @Test
    fun `however it is found out that a chat was deleted, nothing of it is at work`() {
        for (breaks in listOf(true, false)) chat {
            c.send("and plums"); until("its way") { "POST /v1/chats/c1/messages" in seen }
            says("event: started\ndata: {\"chatId\":\"c1\"}\n\nevent: delta\ndata: {\"text\":\"Plums ripen\"}\n\n"); until("its run") { c.partial.value == "Plums ripen" }; quiet(); none = true
            // Its connection breaks. Or that is dead, and they press Stop.
            if (breaks) stream.close() else c.cancel()
            until("that nothing is at work, it breaks $breaks", 5_000) { !c.running.value }; quiet()
            assertEquals("This chat has been deleted. [Plums ripen] []", "${c.notice.value} ${written()}", "it breaks $breaks"); assertEquals(emptyList(), back.toList(), "the message was there")
        }
    }

    @Test
    fun `what goes on elsewhere is heard of while the models are still being read`() {
        val slow = CompletableDeferred<Unit>(); val rig = Rig().apply { down = true; models = slow }
        try {
            rig.c.start(); rig.until("that it could not be read") { rig.c.error.value != null && rig.c.notice.value != null }
            rig.down = false; rig.until("the chat") { rig.c.page.value != null && rig.c.detail.value != null && rig.seen.count { it == "GET /v1/models" } == 2 }; Thread.sleep(150)
            rig.said = rig.said + ("user" to "and plums"); rig.running = true; rig.partial = "Plums ripen"; rig.at = 130; rig.c.heard(rig.row()); rig.until("its run", 4_000) { rig.c.partial.value == "Plums ripen" }
            slow.complete(Unit); rig.until("what there is to choose from") { rig.c.models.value.isNotEmpty() }
        } finally { rig.scope.cancel() }
    }

    @Test
    fun `an answer that was given up goes on`() = chat {
        running = true; partial = "Plums ri"; at = 130; c.heard(row()); until("its run") { c.partial.value == "Plums ri" }; Thread.sleep(150)
        says("event: assistant\ndata: {\"text\":\"Plums ripen in August.\"}\n\nevent: delta\ndata: {\"text\":\"And fi\"}\n\n"); until("the next part") { c.partial.value == "And fi" }; Thread.sleep(150)
        down = true; stream.close(); until("nobody tries any more", 40_000) { !c.running.value }; Thread.sleep(150); assertEquals("[Plums ripen in August., And fi] []", written())
        // The call after the first part is still being written, and the conversation has nothing of this answer. Nor has the list anything new to say of it.
        down = false; stream = ByteChannel(); partial = "And figs"; until("that it goes on") { c.running.value && c.partial.value == "And figs" }; Thread.sleep(200)
        assertEquals("[Plums ripen in August.] [And figs]", written())
        says("event: delta\ndata: {\"text\":\" in July.\"}\n\n"); until("the rest") { c.partial.value == "And figs in July." }
    }

    @Test
    fun `a chat that could not be read as it was opened is here once the link is back`() {
        val rig = Rig().apply { down = true; running = true; partial = "Plums ri" }
        try {
            rig.c.start(); rig.until("that it could not be read") { rig.c.error.value != null && rig.c.notice.value != null }
            rig.down = false; rig.until("the chat") { rig.c.page.value != null && rig.c.partial.value == "Plums ri" }; Thread.sleep(100)
            assertEquals(null, rig.c.notice.value, "it has been read"); assertEquals(null, rig.c.error.value); assertTrue(rig.c.running.value)
            rig.until("the models to choose from") { rig.c.models.value.isNotEmpty() }
        } finally { rig.scope.cancel() }
    }

    @Test
    fun `a chat that was deleted while the computer slept is not at work for ever`() = chat {
        running = true; partial = "Plums ripen"; at = 130; asks = """{"id":"q1","kind":"permission","toolName":"Bash","fingerprint":"fp","since":1,"bound":true,"input":{"command":"ls"}}"""
        c.heard(row()); until("its run") { c.partial.value == "Plums ripen" && c.questions.value.size == 1 }; Thread.sleep(150)
        none = true; c.afresh(); until("that nothing is at work", 5_000) { !c.running.value }; until("that it is said") { c.notice.value == "This chat has been deleted." }; quiet()
        assertEquals("[Plums ripen] []", written(), "what was written can be read"); assertEquals(null, c.activity.value); assertEquals(0, c.questions.value.size, "nobody can answer that any more")
        val before = seen.size; Thread.sleep(3_000); assertEquals(before, seen.size, "nobody goes on asking")
        // What they write there then is back in the box, and nothing is at work for that either.
        c.send("and figs"); until("that it is back") { back.toList() == listOf("and figs") }; quiet(); assertTrue(!c.running.value)
    }

    @Test
    fun `nobody goes on asking for a chat that there is none of`() {
        val rig = Rig().apply { none = true }
        try {
            rig.c.start(); rig.until("the answer") { rig.c.notice.value != null }; Thread.sleep(4_000); assertEquals(1, rig.seen.count { it == "GET /v1/chats/c1" })
        } finally { rig.scope.cancel() }
    }
}
