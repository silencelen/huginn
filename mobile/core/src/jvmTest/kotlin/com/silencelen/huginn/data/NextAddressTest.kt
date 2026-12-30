package com.silencelen.huginn.data

import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Dns

/**
 * A phone that leaves its Wi-Fi for mobile data: the address at home is gone, and huginn is there under the other one. What never left
 * the phone may be sent again, and is; what went out goes nowhere a second time.
 */
class NextAddressTest {
    private var was = false

    @BeforeTest fun plain() { was = DaemonTls.plaintextLoopback; DaemonTls.plaintextLoopback = true }
    @AfterTest fun back() { DaemonTls.plaintextLoopback = was }

    /** huginn as it is reached by one address. */
    private class Address : AutoCloseable {
        private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val open = CopyOnWriteArrayList<Socket>()
        val port: Int get() = ss.localPort
        val url get() = "http://127.0.0.1:$port"
        val got = CopyOnWriteArrayList<String>()

        init { thread(isDaemon = true) { while (true) { val s = runCatching { ss.accept() }.getOrNull() ?: break; open += s; thread(isDaemon = true) { runCatching { serve(s) } } } } }

        private fun serve(s: Socket) = s.use {
            val inp = BufferedInputStream(s.getInputStream())
            while (true) {
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) { val b = inp.read(); if (b < 0) return; head.append(b.toChar()) }
                inp.readNBytes(Regex("(?i)content-length: *(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0)
                if (!head.startsWith("GET")) got += head.substring(0, head.indexOf(" HTTP"))
                val body = if (head.startsWith("GET")) """{"sessions":[]}""" else """{"ok":true,"delivered":true}"""
                s.getOutputStream().apply { write("HTTP/1.1 200 OK\r\n${HuginnClient.APPD_HEADER}: 3.33.0\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray()); flush() }
            }
        }

        /** The network it was on is gone. */
        override fun close() { ss.close(); open.forEach { runCatching { it.close() } } }
    }

    @Test
    fun `a message that never left goes by the next address once the route code has found it`() {
        val home = Address()
        val away = Address()
        var book = RouteBook(listOf(PinnedRoute("h", "Home", home.url), PinnedRoute("a", "Away", away.url)), activeId = "h")
        val c = HuginnClient(baseUrlProvider = { book.active!!.url }, tokenProvider = { "t" }, transport = OkHttpDaemonTransport())
        val failures = RouteFailures()
        suspend fun send() = runCatching { c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) }
        runBlocking {
            withTimeout(60_000) {
                c.sessions()
                home.close()
                // What the phone asks for all the time fails, and after the third the route code looks for another address.
                repeat(RouteFailures().let { n -> var i = 1; while (!n.fail()) i++; i }) { i ->
                    val read = runCatching { c.sessions() }.exceptionOrNull()
                    assertTrue(read != null && read !is HuginnClient.HuginnException, "a route that is gone has to count as one: $read")
                    if (i == 0) {
                        val e = send().exceptionOrNull()
                        assertTrue(e != null && !HuginnClient.arrivalUnknown(e), "nothing can have arrived: $e")
                        assertEquals(HuginnClient.NOT_REACHED_SENT, HuginnClient.notSent(e))
                    }
                    if (failures.fail()) {
                        // Plain http on this computer proves nothing (HuginnClient.probeDaemon), so that it answers has to do here.
                        val now = RouteResolver.resolve(book, now = 1) { r -> c.probeDaemon(r.url).answered }
                        book = book.copy(activeId = assertIs<RouteResolver.Choice.Switched>(now.choice).route.id)
                    }
                }
                assertEquals("a", book.activeId, "the route code never looked")
                assertEquals(emptyList(), away.got.toList(), "nothing goes by the new address by itself")
                assertTrue(send().isSuccess, "sent again by the person, and it did not go")
            }
        }
        assertEquals(emptyList(), home.got.toList())
        assertEquals(1, away.got.size, "${away.got}")
        c.close(); away.close()
    }

    @Test
    fun `of a name with two addresses the second is taken where the first cannot be reached, and it goes there once`() {
        Address().use { huginn ->
            val both = object : Dns {
                override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.2"), InetAddress.getByName("127.0.0.1"))
            }
            val c = HuginnClient(
                baseUrlProvider = { "http://localhost:${huginn.port}" }, tokenProvider = { "t" },
                transport = OkHttpDaemonTransport { config { dns(both) } },
            )
            runBlocking { withTimeout(20_000) { c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) } }
            assertEquals(1, huginn.got.size, "${huginn.got}")
            c.close()
        }
    }

    @Test
    fun `where one connection breaks off the others beside it are given up, so nothing is sent on one that leads nowhere`() {
        val together = CyclicBarrier(3)
        val here = AtomicInteger()
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { ss ->
            val asked = AtomicInteger()
            thread(isDaemon = true) {
                while (true) {
                    val s = runCatching { ss.accept() }.getOrNull() ?: break
                    here.incrementAndGet()
                    thread(isDaemon = true) {
                        s.use {
                            val inp = BufferedInputStream(s.getInputStream())
                            while (true) {
                                val head = StringBuilder()
                                while (!head.endsWith("\r\n\r\n")) { val b = runCatching { inp.read() }.getOrDefault(-1); if (b < 0) break; head.append(b.toChar()) }
                                if (!head.endsWith("\r\n\r\n")) break
                                val n = asked.incrementAndGet()
                                if (n == 4) break // a connection that breaks off in the middle of a read
                                if (n <= 3) together.await()
                                val body = """{"sessions":[]}"""
                                s.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray()); flush() }
                            }
                        }
                        here.decrementAndGet()
                    }
                }
            }
            val c = HuginnClient(baseUrlProvider = { "http://127.0.0.1:${ss.localPort}" }, tokenProvider = { "t" }, transport = OkHttpDaemonTransport())
            runBlocking {
                withTimeout(20_000) {
                    List(3) { async(Dispatchers.IO) { c.sessions() } }.awaitAll()
                    assertEquals(3, here.get(), "three asked at once, and they do not wait side by side: this proves nothing")
                    runCatching { c.sessions() }
                }
            }
            val end = System.nanoTime() + 5_000_000_000L
            while (here.get() > 1 && System.nanoTime() < end) Thread.sleep(10)
            assertTrue(here.get() <= 1, "${here.get()} connections from before the drop still wait to be used")
            c.close()
        }
    }
}
