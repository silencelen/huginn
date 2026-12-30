package com.silencelen.huginn.desktop.core

import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import com.silencelen.huginn.data.HuginnClient
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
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
import kotlin.test.assertTrue

/**
 * The link to huginn drops in the middle of an answer (#84), seen from the app: a core that writes its bytes by hand, and hangs up
 * where the test says.
 */
class CoreCutAnswerTest {
    /** [answer] gets the request's place in the order they came and its head, and gives the bytes to write and whether to hang up then. */
    private class HandCore(private val answer: (Int, String) -> Pair<ByteArray, Boolean>) : AutoCloseable {
        private val dir: Path = Files.createTempDirectory("hg")
        val path: Path = dir.resolve("s")
        val connections = AtomicInteger()
        /** `<connection> <method>` of every request, in order. */
        val asked = CopyOnWriteArrayList<String>()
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

        private fun serve(c: SocketChannel, n: Int) {
            val one = ByteBuffer.allocate(1)
            while (true) {
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) {
                    one.clear()
                    if (c.read(one) < 0) return
                    head.append(one.array()[0].toInt().toChar())
                }
                repeat(field(head, "content-length")?.toInt() ?: 0) { one.clear(); if (c.read(one) < 0) return }
                asked += "$n ${head.substring(0, head.indexOf(" "))}"
                val (bytes, hangUp) = answer(asked.size, head.toString())
                val b = ByteBuffer.wrap(bytes)
                while (b.hasRemaining()) c.write(b)
                if (hangUp) return
            }
        }

        fun stillOpen() = open.size

        override fun close() {
            listening.close()
            open.forEach { runCatching { it.close() } }
            Files.deleteIfExists(path); Files.deleteIfExists(dir)
        }
    }

    private fun client(core: HandCore) = HuginnClient(
        baseUrlProvider = { CoreDaemonTransport.APPD_BASE }, tokenProvider = { "" }, coreTransport = CoreDaemonTransport(core.path), useCore = { true },
    )

    private val list = """{"sessions":[{"name":"orchard","title":"ä€"},{"name":"b"}]}""".toByteArray()

    /** As the core answers: with the number of the request, where it has one. */
    private fun whole(head: String, body: ByteArray, inChunks: Boolean = false): ByteArray {
        val number = field(head, "x-huginn-ask")?.let { "X-Huginn-Ask: $it\r\n" } ?: ""
        val top = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n$number"
        return if (inChunks) "${top}Transfer-Encoding: chunked\r\n\r\n${body.size.toString(16)}\r\n".toByteArray() + body + "\r\n0\r\n\r\n".toByteArray()
        else "${top}Content-Length: ${body.size}\r\n\r\n".toByteArray() + body
    }

    @Test
    fun `a read cut at any byte is asked for once more, on a connection of its own`() {
        for (inChunks in listOf(false, true)) {
            for (cut in 0 until whole("x-huginn-ask: 2\r\n", list, inChunks).size) {
                HandCore { n, head -> if (n == 2) whole(head, list, inChunks).copyOf(cut) to true else whole(head, list, inChunks) to false }.use { core ->
                    val c = client(core)
                    val got = runBlocking { withTimeout(10_000) { runCatching { c.sessions(); c.sessions() } } }
                    val at = "cut after $cut bytes, in chunks: $inChunks"
                    assertEquals(listOf("orchard", "b"), got.getOrElse { throw AssertionError(at, it) }.map { it.name }, at)
                    assertEquals(listOf("1 GET", "1 GET", "2 GET"), core.asked.toList(), at)
                }
            }
        }
    }

    @Test
    fun `a message whose answer is cut at any byte is sent once, and it is not known whether it arrived`() {
        val ok = """{"ok":true,"delivered":true}""".toByteArray()
        for (cut in 0 until whole("x-huginn-ask: 2\r\n", ok).size) {
            HandCore { n, head -> if (n == 2) whole(head, ok).copyOf(cut) to true else whole(head, list) to false }.use { core ->
                val c = client(core)
                val e = runBlocking { withTimeout(10_000) { c.sessions(); runCatching { c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) } } }.exceptionOrNull()
                assertEquals(listOf("GET", "POST"), core.asked.map { it.substringAfter(' ') }, "cut after $cut bytes")
                assertTrue("not known whether this arrived" in assertNotNull(e, "cut after $cut bytes").message.orEmpty(), "cut after $cut bytes: $e")
            }
        }
    }

    @Test
    fun `an answer that belongs to an earlier request is taken by nobody`() {
        // One answer too many after the second: from then on this connection is one behind, for good.
        val late = whole("x-huginn-ask: 0\r\n", """{"sessions":[]}""".toByteArray())
        HandCore { n, head -> (if (n == 2) whole(head, list) + late else whole(head, list)) to false }.use { core ->
            val c = client(core)
            val sizes = runBlocking { List(6) { withTimeout(10_000) { c.sessions().size } } }
            assertEquals(List(6) { 2 }, sizes)
        }
        HandCore { n, head -> (if (n == 1) whole(head, list) + late else whole(head, """{"ok":true}""".toByteArray())) to false }.use { core ->
            val c = client(core)
            val e = runBlocking { withTimeout(10_000) { c.sessions(); runCatching { c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) } } }.exceptionOrNull()
            assertTrue("not known whether this arrived" in e?.message.orEmpty(), "a message took the answer to something else for its own: $e")
            // The answer was there before the message: this core may read that a moment after the app has given up.
            val end = System.nanoTime() + 10_000_000_000
            while (core.asked.none { it.endsWith("POST") } && System.nanoTime() < end) Thread.sleep(3)
            assertEquals(1, core.asked.count { it.endsWith("POST") })
        }
    }

    @Test
    fun `an answer nobody can read is asked for once more, and then said to be huginn's`() {
        HandCore { n, head -> whole(head, if (n == 1) """{"sessions":[{"na""".toByteArray() else list) to false }.use { core ->
            assertEquals(2, runBlocking { client(core).sessions().size })
            assertEquals(listOf("1 GET", "2 GET"), core.asked.toList())
        }
        HandCore { _, head -> whole(head, "<html>secret-page</html>".toByteArray()) to false }.use { core ->
            val c = client(core)
            val read = runBlocking { runCatching { c.sessions() } }.exceptionOrNull()
            assertEquals("Huginn's answer could not be read. Trying again.", read?.message)
            assertEquals(2, core.asked.size)
            val send = runBlocking { runCatching { c.sendKeys("orchard", text = "hello") } }.exceptionOrNull()
            assertTrue("not known whether this arrived" in send?.message.orEmpty(), "$send")
            assertEquals(3, core.asked.size)
        }
    }

    @Test
    fun `a message answered 408 or 503 is not sent again`() {
        for (code in listOf("408 Request Timeout", "503 Service Unavailable\r\nRetry-After: 0")) {
            HandCore { _, _ -> "HTTP/1.1 $code\r\nContent-Length: 2\r\n\r\n{}".toByteArray() to false }.use { core ->
                runBlocking { runCatching { client(core).sendKeys("orchard", text = "hello") } }
                assertEquals(listOf("1 POST"), core.asked.toList(), code)
            }
        }
    }

    /** Three wait side by side before each drop: they lead to the same core, and are given up with the one that broke. */
    @Test
    fun `fifty drops leave no connection and no thread behind`() {
        val together = java.util.concurrent.CyclicBarrier(3)
        HandCore { n, head ->
            when (n % 5) {
                4 -> whole(head, list).copyOf(90) to true
                0 -> whole(head, list) to false // the same read, asked for once more
                else -> { together.await(20, java.util.concurrent.TimeUnit.SECONDS); whole(head, list) to false }
            }
        }.use { core ->
            val c = client(core)
            runBlocking { List(3) { async(kotlinx.coroutines.Dispatchers.IO) { c.sessions() } }.awaitAll() }
            assertEquals(3, core.stillOpen(), "they do not wait side by side: this proves nothing")
            runBlocking { c.sessions() }
            var before = 0
            repeat(49) { drop ->
                if (drop == 10) before = Thread.activeCount() // the engine has made by then what it keeps
                runBlocking { List(3) { async(kotlinx.coroutines.Dispatchers.IO) { c.sessions() } }.awaitAll(); c.sessions() }
                val end = System.nanoTime() + 5_000_000_000L
                while (core.stillOpen() > 1 && System.nanoTime() < end) Thread.sleep(2)
                assertTrue(core.stillOpen() <= 1, "${core.stillOpen()} connections are open after drop ${drop + 2}")
            }
            assertTrue(Thread.activeCount() <= before + 8, "$before threads before, ${Thread.activeCount()} after")
        }
    }

    private companion object {
        fun field(head: CharSequence, name: String): String? = Regex("(?im)^$name: *([^\\r\\n]*)").find(head)?.groupValues?.get(1)
    }
}
