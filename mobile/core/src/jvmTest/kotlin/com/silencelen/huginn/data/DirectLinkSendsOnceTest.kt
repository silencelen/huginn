package com.silencelen.huginn.data

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The link without huginn core: the phone's, always, and a desktop's that has a token of its own. The server reads a request to its
 * last byte, as one that has typed the text or ended the session has, and the connection breaks before the answer.
 */
class DirectLinkSendsOnceTest {
    private var was = false

    @BeforeTest fun plain() { was = DaemonTls.plaintextLoopback; DaemonTls.plaintextLoopback = true }
    @AfterTest fun back() { DaemonTls.plaintextLoopback = was }

    private class Server : AutoCloseable {
        private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = ss.localPort
        /** Every request that is no read and was read to its last byte. */
        val done = CopyOnWriteArrayList<String>()

        init { thread(isDaemon = true) { while (true) { val s = runCatching { ss.accept() }.getOrNull() ?: break; thread(isDaemon = true) { runCatching { serve(s) } } } } }

        private fun serve(s: Socket) = s.use {
            val inp = BufferedInputStream(s.getInputStream())
            while (true) {
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) { val b = inp.read(); if (b < 0) return; head.append(b.toChar()) }
                val long = Regex("(?i)content-length: *(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                inp.readNBytes(long)
                if (!head.startsWith("GET")) {
                    done += head.substring(0, head.indexOf(" HTTP"))
                    if (done.size == 1) return
                }
                val body = if (head.startsWith("GET")) """{"sessions":[]}""" else """{"ok":true,"delivered":true}"""
                s.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray()); flush() }
            }
        }

        override fun close() = ss.close()
    }

    @Test
    fun `what huginn has read whole is not sent to it again by the engine`() {
        val changes: Map<String, suspend (HuginnClient) -> Any?> = mapOf(
            "a message" to { c -> c.sendKeys("orchard", text = "hello", keys = listOf("Enter")) },
            "the Enter key" to { c -> c.sendKeys("orchard", keys = listOf("Enter")) },
            "an answer to a question" to { c -> c.answerPrompt("orchard", 1, "f") },
            "a new session" to { c -> c.createSession("new") },
            "an end" to { c -> c.killSession("orchard") },
        )
        val twice = mutableListOf<String>()
        for ((what, send) in changes) Server().use { s ->
            val c = HuginnClient(baseUrlProvider = { "http://127.0.0.1:${s.port}" }, tokenProvider = { "t" }, transport = OkHttpDaemonTransport())
            runBlocking { withTimeout(20_000) { c.sessions(); runCatching { send(c) } } }
            if (s.done.size != 1) twice += "$what: ${s.done}"
        }
        assertEquals(emptyList(), twice)
    }
}
