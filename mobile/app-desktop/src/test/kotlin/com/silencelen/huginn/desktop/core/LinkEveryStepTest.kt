package com.silencelen.huginn.desktop.core

import com.silencelen.huginn.data.ChatEvent
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Screen
import com.silencelen.huginn.data.WatchEvent
import com.silencelen.huginn.data.asByteStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ByteChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The connection breaks at every step of a request and of its answer, for everything the app sends that changes something. What counts
 * is what the other side got, and what the person is told of it.
 */
class LinkEveryStepTest {
    private enum class Cut { BEFORE_READING, AFTER_HEAD, IN_BODY, BEFORE_ANSWER, IN_ANSWER_HEAD, IN_ANSWER_BODY, WITHOUT_LAST_BYTE }

    /** A core whose every byte is read and written by [serve]. */
    private class Hand(private val serve: Hand.(ByteChannel, Int) -> Unit) : AutoCloseable {
        private val dir: Path = Files.createTempDirectory("he")
        val path: Path = dir.resolve("s")
        private val connections = AtomicInteger()
        /** `<METHOD> <path>` of every request whose head was read. */
        val heads = CopyOnWriteArrayList<String>()
        private val open = CopyOnWriteArrayList<SocketChannel>()
        private val listening = ServerSocketChannel.open(StandardProtocolFamily.UNIX).apply { bind(UnixDomainSocketAddress.of(path)) }

        init {
            thread(isDaemon = true) {
                while (true) {
                    val c = runCatching { listening.accept() }.getOrNull() ?: break
                    val n = connections.incrementAndGet()
                    open += c
                    thread(isDaemon = true) { runCatching { serve(c, n) }; runCatching { c.close() }; open -= c }
                }
            }
        }

        private fun byte(c: ByteChannel): Int { val one = ByteBuffer.allocate(1); return if (c.read(one) < 0) -1 else one.array()[0].toInt() and 0xff }

        fun head(c: ByteChannel): String? {
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) { val b = byte(c); if (b < 0) return null; head.append(b.toChar()) }
            heads += head.substring(0, head.indexOf(" HTTP"))
            return head.toString()
        }

        /** Reads the body, or half of it. */
        fun body(c: ByteChannel, head: String, half: Boolean = false) {
            val long = field(head, "content-length")?.toInt()
            if (long == null && field(head, "transfer-encoding") != null) {
                val seen = StringBuilder()
                while (!seen.endsWith("0\r\n\r\n")) { val b = byte(c); if (b < 0) return; seen.append(b.toChar()); if (half && seen.length > 20) return }
            } else repeat((long ?: 0).let { if (half) it / 2 else it }) { if (byte(c) < 0) return }
        }

        fun write(c: ByteChannel, bytes: ByteArray) { val b = ByteBuffer.wrap(bytes); while (b.hasRemaining()) c.write(b) }

        fun hangUpAll() = open.forEach { runCatching { it.close() } }

        override fun close() { listening.close(); hangUpAll(); Files.deleteIfExists(path); Files.deleteIfExists(dir) }
    }

    private fun viaCore(h: Hand, note: (String) -> Unit = {}) = HuginnClient(
        baseUrlProvider = { CoreDaemonTransport.APPD_BASE }, tokenProvider = { "" }, coreTransport = CoreDaemonTransport(h.path), useCore = { true }, note = note,
    )

    private val list = """{"sessions":[{"name":"orchard"},{"name":"b"}]}"""

    private fun answer(head: String, body: String, status: String = "200 OK"): ByteArray {
        val number = field(head, "x-huginn-ask")?.let { "X-Huginn-Ask: $it\r\n" } ?: ""
        return "HTTP/1.1 $status\r\nContent-Type: application/json\r\n${number}Content-Length: ${body.toByteArray().size}\r\n\r\n$body".toByteArray()
    }

    /** Reads are answered; the first thing that is no read is cut at [cut], and any later one is answered. */
    private fun cutting(cut: Cut): Hand.(ByteChannel, Int) -> Unit = { c, _ ->
        var go = true
        while (go) {
            val h = head(c) ?: break
            val change = !h.startsWith("GET")
            if (!change || heads.count { !it.startsWith("GET") } > 1) {
                body(c, h)
                write(c, answer(h, if (change) """{"ok":true,"delivered":true}""" else list))
                continue
            }
            go = false
            val a = answer(h, """{"ok":true,"delivered":true,"name":"a","queued":true}""")
            val top = String(a).indexOf("\r\n\r\n") + 4
            when (cut) {
                Cut.BEFORE_READING, Cut.AFTER_HEAD -> Unit
                Cut.IN_BODY -> body(c, h, half = true)
                else -> {
                    body(c, h)
                    when (cut) {
                        Cut.IN_ANSWER_HEAD -> write(c, a.copyOf(30))
                        Cut.IN_ANSWER_BODY -> write(c, a.copyOf(top + 5))
                        Cut.WITHOUT_LAST_BYTE -> write(c, a.copyOf(a.size - 1))
                        else -> Unit
                    }
                }
            }
        }
    }

    private val changes: Map<String, suspend (HuginnClient) -> Any?> = mapOf(
        "a message" to { c -> c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) },
        "an answer to a question" to { c -> c.answerPrompt("orchard", 1, "f") },
        "a kill, which has no body" to { c -> c.killSession("orchard") },
        "an account, a POST with no body" to { c -> c.activateAccount("a") },
        "a page" to { c -> c.saveScratchpad("p", 1, content = "x".repeat(20_000)) },
        "a new session" to { c -> c.createSession("new") },
        "a file, its length known" to { c -> c.upload(ByteArray(300_000) { 7 }, "image/jpeg", "a.jpg") },
        "a message for a chat" to { c -> c.queueMessage("c", "hello") },
        "fast mode" to { c -> c.setSessionFast("orchard", true) },
        "a removal from the queue" to { c -> c.deleteQueued("orchard", "0123456789ab") },
    )

    @Test
    fun `whatever changes something goes out once, wherever the connection breaks, and is not said to have failed`() {
        val wrong = mutableListOf<String>()
        for (cut in Cut.entries) for ((what, send) in changes) for (warm in listOf(true, false)) {
            Hand(serve = cutting(cut)).use { h ->
                val c = viaCore(h)
                val e = runBlocking { withTimeout(20_000) { if (warm) c.sessions(); runCatching { send(c) } } }.exceptionOrNull()
                val times = h.heads.count { !it.startsWith("GET") }
                if (times != 1) wrong += "$what, $cut, warm $warm: went out $times times"
                if (e == null || "not known whether this arrived" !in e.message.orEmpty()) wrong += "$what, $cut, warm $warm: $e"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `a message that starts a chat's run goes out once, and it is said that it is not known whether it arrived`() {
        val wrong = mutableListOf<String>()
        for (cut in Cut.entries.take(5)) {
            Hand(serve = cutting(cut)).use { h ->
                val c = viaCore(h)
                val events = runBlocking { withTimeout(20_000) { c.sessions(); c.sendMessage("c", "hello").toList() } }
                assertEquals(1, h.heads.count { it.startsWith("POST") }, "$cut")
                val said = (events.singleOrNull() as? ChatEvent.Failure)?.text
                if (said == null || "not known whether this arrived" !in said) wrong += "$cut: $said"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `an answer nobody can read to something that changed is not a failure`() {
        val wrong = mutableListOf<String>()
        for ((what, send) in changes - "a kill, which has no body" - "a message for a chat") {
            Hand(serve = { c, _ -> while (true) { val h = head(c) ?: break; body(c, h); write(c, answer(h, """{"ok":tr""")) } }).use { h ->
                val e = runBlocking { withTimeout(20_000) { runCatching { send(viaCore(h)) } } }.exceptionOrNull()
                assertEquals(1, h.heads.size, what)
                if (e == null || "not known whether this arrived" !in e.message.orEmpty()) wrong += "$what: ${e?.message}"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    /** The core says it in its own answer, a 502, when the break is on its side of the link. */
    @Test
    fun `a line for a shell that huginn core knows nothing of may stand at the prompt`() {
        val shell = Screen(lines = listOf("alex@example:~$ "), cursorX = 16, cursorY = 0)
        val refusal = """{"error":"claude is not running in this session","reason":"shell"}"""
        val unknown = """{"error":"${HuginnClient.BROKE_OFF_SENT}","kind":"unreachable"}"""
        for (lost in listOf(2, 3)) {
            val typed = AtomicInteger()
            Hand(serve = { c, _ ->
                while (true) {
                    val h = head(c) ?: break
                    body(c, h)
                    if (h.startsWith("GET")) { write(c, answer(h, """{"lines":["alex@example:~$ rm -r build"],"cursorX":27,"cursorY":0}""")); continue }
                    val n = typed.incrementAndGet()
                    write(c, when (n) { 1 -> answer(h, refusal, "409 Conflict"); lost -> answer(h, unknown, "502 Bad Gateway"); else -> answer(h, """{"ok":true,"delivered":true}""") })
                }
            }).use { h ->
                val c = viaCore(h)
                val e = runBlocking { withTimeout(20_000) { runCatching { c.sendLine("orchard", "rm -r build", shell) } } }.exceptionOrNull()
                val how = (e as? HuginnClient.LeftAtPromptException)?.how
                assertEquals(if (lost == 2) HuginnClient.Left.MAYBE else HuginnClient.Left.MAYBE_RUN, how, "request $lost was lost: $e")
            }
        }
    }

    // ------------------------------------------------------------ what is slow and honest

    @Test
    fun `a slow answer, a slow stream and a big file live through fifty reads that fail beside them, and are asked for once`() {
        val big = ByteArray(6_000_000) { (it * 31).toByte() }
        Hand(serve = { c, _ ->
            while (true) {
                val h = head(c) ?: break
                body(c, h)
                val number = "X-Huginn-Ask: ${field(h, "x-huginn-ask")}\r\n"
                when {
                    "/v1/watch?hash" in h -> { Thread.sleep(35_000); write(c, answer(h, """{"hash":"new"}""")) }
                    "stream=1" in h -> {
                        write(c, "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n$number\r\n".toByteArray())
                        repeat(7) { Thread.sleep(5_000); write(c, ": ping\n\n".toByteArray()) }
                        write(c, "event: bye\ndata: {}\n\n".toByteArray()); return@Hand
                    }
                    "/v1/uploads/" in h -> {
                        write(c, "HTTP/1.1 200 OK\r\n${number}Content-Length: ${big.size}\r\n\r\n".toByteArray())
                        for (i in 0 until 30) { write(c, big.copyOfRange(big.size / 30 * i, big.size / 30 * (i + 1))); Thread.sleep(1_000) }
                    }
                    "/v1/account" in h -> { Thread.sleep(25_000); write(c, answer(h, """{"loggedIn":true}""")) }
                    "/v1/sessions" in h -> return@Hand // hangs up on everybody
                    else -> write(c, answer(h, "{}"))
                }
            }
        }).use { h ->
            val c = viaCore(h)
            runBlocking(Dispatchers.Default) {
                withTimeout(90_000) {
                    val poll = async { runCatching { c.watch("old", 60_000) } }
                    val stream = async { c.watchStream(null).toList() }
                    val file = async { runCatching { c.uploadBytes("a.bin") } }
                    val slow = async { runCatching { c.account() } }
                    delay(1_500)
                    repeat(5) { round -> List(10) { async { runCatching { c.sessions() } } }.awaitAll().forEach { assertTrue(it.isFailure, "round $round") }; delay(1_000) }
                    assertEquals("new", poll.await().getOrThrow().hash)
                    assertEquals(7, stream.await().count { it == WatchEvent.Alive })
                    assertTrue(big.contentEquals(file.await().getOrThrow()))
                    assertTrue(slow.await().isSuccess, "$slow")
                }
            }
            val asked = h.heads.groupingBy { it.substringAfter(' ').substringBefore('?').substringBefore("&") }.eachCount()
            assertEquals(1, h.heads.count { "/v1/watch?hash" in it }, "$asked")
            assertEquals(1, h.heads.count { "stream=1" in it }, "$asked")
            assertEquals(1, asked["/appd/v1/uploads/a.bin"], "$asked")
            assertEquals(1, asked["/appd/v1/account"], "$asked")
            assertEquals(100, asked["/appd/v1/sessions"], "each of the fifty once more, no oftener: $asked")
        }
    }

    @Test
    fun `an upload of unknown length whose connection breaks is not read from its end`() {
        Hand(serve = cutting(Cut.IN_BODY)).use { h ->
            val c = viaCore(h)
            val e = runBlocking { withTimeout(20_000) { runCatching { c.uploadStream("image/jpeg", "a.jpg", ByteArray(300_000).asByteStream()) } } }.exceptionOrNull()
            assertEquals(1, h.heads.size)
            assertTrue("not known whether this arrived" in e?.message.orEmpty(), "$e")
        }
    }

    @Test
    fun `a core that is away is said to be away at once, and after a restart the next message goes`() {
        val h = Hand(serve = { c, _ -> while (true) { val h = head(c) ?: break; body(c, h); write(c, answer(h, if (h.startsWith("GET")) list else """{"ok":true}""")) } })
        val c = viaCore(h)
        runBlocking { withTimeout(10_000) { c.sessions(); List(20) { async { runCatching { c.sessions() } } }.awaitAll() } }
        h.close()
        val began = System.nanoTime()
        runBlocking { withTimeout(10_000) { List(50) { async { runCatching { c.sessions() } } }.awaitAll().forEach { assertTrue(it.isFailure) } } }
        val took = (System.nanoTime() - began) / 1_000_000
        assertTrue(took < 5_000, "$took ms until fifty reads knew")
        val e = runBlocking { runCatching { c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) } }.exceptionOrNull()
        assertNotNull(e)
        assertTrue("not known" !in e.message.orEmpty(), "nothing can have arrived where nobody listens: $e")
    }

    /** The core was restarted behind the app's back: what waits in the pool leads nowhere, and nothing of a message has left. */
    @Test
    fun `a message after a restart of the core is sent, or is not said to have maybe arrived`() {
        Hand(serve = { c, _ -> while (true) { val h = head(c) ?: break; body(c, h); write(c, answer(h, if (h.startsWith("GET")) list else """{"ok":true,"delivered":true}""")) } }).use { h ->
            val c = viaCore(h)
            runBlocking { withTimeout(10_000) { c.sessions() } }
            h.hangUpAll()
            Thread.sleep(300)
            val got = runBlocking { withTimeout(10_000) { runCatching { c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) } } }
            assertNull(got.exceptionOrNull())
            assertEquals(1, h.heads.count { it.startsWith("POST") })
        }
    }

    // ------------------------------------------------------------ what is logged

    @Test
    fun `the log line holds no byte of the answer, no query and no name of a session`() {
        val notes = CopyOnWriteArrayList<String>()
        Hand(serve = { c, _ -> while (true) { val h = head(c) ?: break; body(c, h); if (heads.size > 3) break; write(c, answer(h, """{"secret-content":"tok_12345""")) } }).use { h ->
            val c = viaCore(h) { notes += it }
            runBlocking {
                runCatching { c.sessions() }
                runCatching { c.screen("orchard-of-alex", knownHash = "h4sh") }
                runCatching { c.sendKeys("orchard-of-alex", text = "a private text") }
                runCatching { c.imageBytes("/home/alex/private.png", "orchard-of-alex") }
                runCatching { c.reportRoutes(listOf("192.0.2.7")) }
            }
        }
        assertTrue(notes.isNotEmpty())
        for (n in notes) for (bad in listOf("secret-content", "tok_", "?", "h4sh", "private", "192.0.2", "orchard-of-alex")) assertTrue(bad !in n, "'$bad' is in the log: $n")
    }

    private companion object {
        fun field(head: CharSequence, name: String): String? = Regex("(?im)^$name: *([^\\r\\n]*)").find(head)?.groupValues?.get(1)
    }
}
