package com.silencelen.huginn.desktop.core

import com.silencelen.huginn.data.ByteStream
import com.silencelen.huginn.data.ChatEvent
import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.OkHttpDaemonTransport
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Every change this app makes, on both of its links, with the connection cut at every step of the request and of its answer, by the
 * byte. What the server got whole is counted and held against what the person is told: "sent" is only what arrived once, "not sent"
 * only what did not arrive, and nothing arrives twice.
 */
class CutEverywhereTest {
    private var was = false

    @BeforeTest fun plain() { was = plainOnLoopback(true) }
    @AfterTest fun back() { plainOnLoopback(was) }

    /** The switch is core's own (`DaemonTls.plaintextLoopback`), which this module cannot see. Returns how it stood. */
    private fun plainOnLoopback(on: Boolean): Boolean {
        fun of(what: String) = DaemonTls::class.java.methods.single { it.name.startsWith(what + "PlaintextLoopback") }
        return (of("get").invoke(DaemonTls) as Boolean).also { of("set").invoke(DaemonTls, on) }
    }

    private enum class Cut(val said: String) {
        REFUSED("nothing listens"), STALE("the waiting connection had been closed"),
        R0("before the request's first byte"), R1("after its first byte"), RHEAD_HALF("in its head"), RHEAD("after its head"), RBODY_HALF("in its body"), RLAST("before its last byte"),
        RALL("the request whole, no answer"),
        A1("after the answer's first byte"), AHEAD_HALF("in its head"), AHEAD("after its head"), ABODY_HALF("in its body"), ALAST("before its last byte"),
        AALL("the answer whole, then cut"),
    }

    private class Line(val inp: InputStream, val out: OutputStream, val cut: () -> Unit)

    /** Reads are answered; the first change is cut at [at], and any later request is answered. */
    private inner class Server(unix: Boolean, private val at: Cut, private val reset: Boolean) : AutoCloseable {
        private val dir: Path? = if (unix) Files.createTempDirectory("hc") else null
        val path: Path? = dir?.resolve("s")
        private val tcp = if (unix) null else ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val local = path?.let { ServerSocketChannel.open(StandardProtocolFamily.UNIX).apply { bind(UnixDomainSocketAddress.of(it)) } }
        val port get() = tcp!!.localPort
        /** Changes whose last byte was read. */
        val whole = AtomicInteger()
        private val met = AtomicInteger()
        private val open = CopyOnWriteArrayList<Line>()

        init { thread(isDaemon = true) { while (true) { val l = runCatching { accept() }.getOrNull() ?: break; open += l; thread(isDaemon = true) { runCatching { serve(l) }; runCatching { l.cut() } } } } }

        private fun accept(): Line {
            tcp?.let { val s = it.accept(); return Line(s.getInputStream().buffered(), s.getOutputStream()) { if (reset) s.setSoLinger(true, 0); s.close() } }
            val c = local!!.accept()
            val inp = object : InputStream() {
                override fun read(): Int { val b = ByteBuffer.allocate(1); return if (c.read(b) < 0) -1 else b.array()[0].toInt() and 0xff }
            }
            val out = object : OutputStream() {
                override fun write(b: Int) = write(byteArrayOf(b.toByte()))
                override fun write(b: ByteArray) { val w = ByteBuffer.wrap(b); while (w.hasRemaining()) c.write(w) }
            }
            return Line(inp, out) { c.close() }
        }

        fun hangUp() = open.forEach { runCatching { it.cut() } }

        private fun serve(l: Line) {
            while (true) {
                val head = StringBuilder()
                val first = l.inp.read(); if (first < 0) return
                head.append(first.toChar())
                // "GET" begins like nothing else that is sent here.
                val change = first.toChar() != 'G' && met.incrementAndGet() == 1
                val asChange = first.toChar() != 'G'
                if (change && (at == Cut.R0 || at == Cut.R1)) return
                while (!head.endsWith("\r\n\r\n")) {
                    if (change && at == Cut.RHEAD_HALF && head.length == 30) return
                    val b = l.inp.read(); if (b < 0) return
                    head.append(b.toChar())
                    if (change && at == Cut.RLAST && head.endsWith("\r\n\r") && field(head, "content-length")?.toInt() in listOf(null, 0) && field(head, "transfer-encoding") == null) return
                }
                if (change && at == Cut.RHEAD && (field(head, "content-length")?.toInt() ?: 1) != 0) return
                val long = field(head, "content-length")?.toInt()
                if (long == null && field(head, "transfer-encoding") != null) {
                    val seen = StringBuilder()
                    while (!seen.endsWith("\r\n0\r\n\r\n")) {
                        val b = l.inp.read(); if (b < 0) return
                        seen.append(b.toChar()); if (seen.length > 40) seen.delete(0, 20)
                        if (change && at == Cut.RBODY_HALF && head.append('x').length > 2_000) return
                        if (change && at == Cut.RLAST && seen.endsWith("\r\n0\r\n\r")) return
                    }
                } else repeat(long ?: 0) { i ->
                    if (change && at == Cut.RBODY_HALF && i == long!! / 2) return
                    if (change && at == Cut.RLAST && i == long!! - 1) return
                    if (l.inp.read() < 0) return
                }
                if (asChange) whole.incrementAndGet()
                if (change && at == Cut.RALL) return
                val stream = "stream=1" in head
                val body = if (!asChange) """{"sessions":[]}""" else if (stream) "event: started\ndata: {}\n\nevent: delta\ndata: {\"text\":\"hi\"}\n\nevent: done\ndata: {}\n\n" else """{"ok":true,"delivered":true,"name":"a","path":"/tmp/a"}"""
                val a = ("HTTP/1.1 200 OK\r\nContent-Type: ${if (stream) "text/event-stream" else "application/json"}\r\n" +
                    (field(head, "x-huginn-ask")?.let { "X-Huginn-Ask: $it\r\n" } ?: "") + "Content-Length: ${body.length}\r\n\r\n$body").toByteArray()
                val top = a.size - body.length
                val upTo = if (!change) a.size else when (at) {
                    Cut.A1 -> 1; Cut.AHEAD_HALF -> 20; Cut.AHEAD -> top; Cut.ABODY_HALF -> top + body.length / 2; Cut.ALAST -> a.size - 1; else -> a.size
                }
                l.out.write(a.copyOf(upTo)); l.out.flush()
                if (upTo < a.size || (change && at == Cut.AALL)) return
            }
        }

        fun stop() { runCatching { tcp?.close() }; runCatching { local?.close() }; path?.let { Files.deleteIfExists(it) } }
        override fun close() { stop(); hangUp(); dir?.let { Files.deleteIfExists(it) } }
    }

    /** What the person is told: null is "sent". */
    private suspend fun told(what: suspend () -> Unit): String = runCatching { what() }.exceptionOrNull().let { if (it == null) "sent" else if (HuginnClient.arrivalUnknown(it)) "not known" else "not sent" }

    private suspend fun chat(c: HuginnClient): String {
        val events = c.sendMessage("c", "hello").toList()
        val broke = events.firstOrNull() as? ChatEvent.Failure ?: return "sent"
        return when (broke.sent) { ChatEvent.Sent.YES -> "sent"; ChatEvent.Sent.MAYBE -> "not known"; ChatEvent.Sent.NO -> "not sent" }
    }

    private val changes: Map<String, suspend (HuginnClient) -> String> = mapOf(
        "a message" to { c -> told { c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) } },
        "an answer" to { c -> told { c.answerPrompt("orchard", 1, "f") } },
        "a new session" to { c -> told { c.createSession("new") } },
        "an end" to { c -> told { c.killSession("orchard") } },
        "a file" to { c -> told { c.upload(ByteArray(30_000) { 7 }, "image/jpeg", "a.jpg") } },
        "a file, its length not known" to { c -> told { c.uploadStream("image/jpeg", "a.jpg", unknownLength(30_000)) } },
        "a chat's message" to { c -> chat(c) },
        "a message for a busy chat" to { c -> told { c.queueMessage("c", "hello") } },
        "a word taken out of the queue" to { c -> told { c.deleteQueued("orchard", "0123456789ab") } },
    )

    @Test
    fun `what the person is told of it is true, wherever the connection is cut, and nothing arrives twice`() {
        val wrong = mutableListOf<String>()
        val table = StringBuilder()
        for (unix in listOf(false, true)) for (cut in Cut.entries) {
            val seen = sortedMapOf<String, Int>()
            for ((what, send) in changes) for (warm in listOf(true, false)) for (reset in if (unix) listOf(false) else listOf(false, true)) {
                if (cut == Cut.STALE && !warm) continue
                Server(unix, cut, reset).use { s ->
                    val c = if (unix) HuginnClient(baseUrlProvider = { CoreDaemonTransport.APPD_BASE }, tokenProvider = { "" }, coreTransport = CoreDaemonTransport(s.path!!), useCore = { true })
                    else HuginnClient(baseUrlProvider = { "http://127.0.0.1:${s.port}" }, tokenProvider = { "t" }, transport = OkHttpDaemonTransport())
                    val said = runBlocking {
                        withTimeout(20_000) {
                            if (warm) c.sessions()
                            if (cut == Cut.STALE) { s.hangUp(); Thread.sleep(40) }
                            if (cut == Cut.REFUSED) { s.stop(); s.hangUp(); Thread.sleep(40) }
                            send(c)
                        }
                    }
                    c.close()
                    Thread.sleep(5)
                    val got = s.whole.get()
                    val key = "arrived $got, told \"$said\""
                    seen[key] = (seen[key] ?: 0) + 1
                    // What nobody can know is "not known"; what can be known is said.
                    val known = when {
                        cut == Cut.AALL || (unix && cut == Cut.STALE) -> "sent"
                        cut == Cut.REFUSED && (unix || !warm) -> "not sent"
                        else -> said
                    }
                    if (said != known || got > 1 || (said == "sent" && got != 1) || (said == "not sent" && got != 0)) wrong += "${if (unix) "core" else "direct"}, $what, ${cut.name}, warm $warm, reset $reset: $key"
                }
            }
            table.append("${if (unix) "core  " else "direct"} | ${cut.said} | $seen\n")
        }
        System.getenv("CUT_TABLE")?.let { Files.writeString(Path.of(it), table) }
        assertEquals(emptyList(), wrong)
    }

    private companion object {
        /** A file whose length nobody could say: it goes up in chunks. */
        fun unknownLength(n: Int): ByteStream = object : ByteStream {
            private var left = n
            override val contentLength = -1L
            override suspend fun read(into: ByteArray): Int = if (left == 0) -1 else minOf(left, into.size).also { left -= it }
        }

        fun field(head: CharSequence, name: String): String? = Regex("(?im)^$name: *([^\\r\\n]*)").find(head)?.groupValues?.get(1)
    }
}
