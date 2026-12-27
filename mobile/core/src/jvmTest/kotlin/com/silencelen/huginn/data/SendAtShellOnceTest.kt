package com.silencelen.huginn.data

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * A line for a shell is a text and then its Enter, and each of the two goes out ONCE, over the PRODUCTION engine
 * ([OkHttpDaemonTransport]) and real sockets. OkHttp sends a request again by itself when its connection breaks, though it may
 * have arrived by then: a text that is typed twice is another command, and an Enter answers whatever that command asks.
 */
class SendAtShellOnceTest {

    /** A server with a shell in its session. It takes the [cutAt]-th request whole, and hangs up instead of an answer. */
    private class Stand(private val cutAt: Int) : AutoCloseable {
        private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val asked = CopyOnWriteArrayList<String>()
        /** What stands at the prompt, and what has run. */
        @Volatile var prompt = ""
        val ran = CopyOnWriteArrayList<String>()
        val port: Int get() = ss.localPort

        init {
            thread(isDaemon = true) {
                while (!ss.isClosed) {
                    val s = try { ss.accept() } catch (e: IOException) { break }
                    thread(isDaemon = true) { runCatching { serve(s) } }
                }
            }
        }

        private fun head(inp: InputStream): String? {
            val b = ByteArrayOutputStream()
            while (!b.toString().endsWith("\r\n\r\n")) b.write(inp.read().also { if (it < 0) return null })
            return b.toString()
        }

        private fun serve(s: Socket) = s.use {
            val inp = BufferedInputStream(s.getInputStream())
            while (true) {
                val h = head(inp) ?: return
                val length = Regex("(?i)content-length: *(\\d+)").find(h)?.groupValues?.get(1)?.toInt() ?: 0
                val body = String(inp.readNBytes(length))
                asked += body.ifEmpty { h.substringBefore(" HTTP") }
                val text = Regex("\"text\":\"([^\"]*)\"").find(body)?.groupValues?.get(1)
                val refused = text != null && "Enter" in body
                if (!refused) {
                    if (text != null) prompt += text
                    if ("Enter" in body) { ran += prompt; prompt = "" }
                }
                if (asked.size == cutAt) { s.setSoLinger(true, 0); return }
                val answer = if (refused) """{"error":"claude is not running in this session","reason":"shell"}""" else """{"ok":true,"delivered":true}"""
                s.getOutputStream().run {
                    write("HTTP/1.1 ${if (refused) "409 Conflict" else "200 OK"}\r\nContent-Type: application/json\r\nContent-Length: ${answer.length}\r\n\r\n$answer".toByteArray())
                    flush()
                }
            }
        }

        override fun close() = ss.close()
    }

    private val shell = Screen(lines = listOf("$"), cursorX = 2, cursorY = 0)
    private val whole = """{"text":"ls -la","keys":["Enter"]}"""
    private val alone = """{"text":"ls -la"}"""
    private val enter = """{"keys":["Enter"]}"""

    /** What [call] came to, against a server that hangs up at the [cutAt]-th request. */
    private fun <T> cut(cutAt: Int, call: suspend (HuginnClient) -> T, look: (Stand, Result<T>) -> Unit) = Stand(cutAt).use { server ->
        // Plain http goes the way of the desktop's core, which has the same engine.
        val client = HuginnClient(
            baseUrlProvider = { "http://127.0.0.1:${server.port}" }, tokenProvider = { "t" },
            transport = OkHttpDaemonTransport(), coreTransport = OkHttpDaemonTransport(), useCore = { true },
        )
        try { look(server, runBlocking { runCatching { call(client) } }) } finally { client.close() }
    }

    @Test
    fun `a line that goes through is typed and run once`() = cut(0, { it.sendLine("build", "ls -la", shell) }) { server, over ->
        assertTrue(over.isSuccess, "$over")
        assertEquals(listOf(whole, alone, enter), server.asked.toList())
        assertEquals(listOf("ls -la"), server.ran.toList())
    }

    @Test
    fun `a text whose answer is lost is typed once, and nothing runs it`() = cut(2, { it.sendLine("build", "ls -la", shell) }) { server, over ->
        assertEquals(listOf(whole, alone), server.asked.toList(), "$over")
        assertEquals("ls -la" to emptyList(), server.prompt to server.ran.toList())
        assertTrue(over.isFailure, "it is said to have gone through")
    }

    @Test
    fun `an Enter whose answer is lost is pressed once`() = cut(3, { it.sendLine("build", "ls -la", shell) }) { server, over ->
        assertEquals(listOf(whole, alone, enter), server.asked.toList(), "$over")
        assertEquals(listOf("ls -la"), server.ran.toList())
        assertTrue(over.isFailure, "it is said to have gone through")
    }

    /** The baseline: what only asks something is asked again, so the line was cut in a way that the engine mends by itself. */
    @Test
    fun `whatever may be asked twice still is`() = cut(2, { client -> client.sendKeys("build", keys = listOf("Up")); client.typingStatus("build") }) { server, over ->
        assertEquals(3, server.asked.size, "${server.asked}")
        assertTrue(over.isSuccess, "$over")
    }
}
