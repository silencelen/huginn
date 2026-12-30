package com.silencelen.huginn.data

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.content.ByteArrayContent
import io.ktor.http.ContentType
import kotlinx.coroutines.runBlocking
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * On the DIRECT path (the phone straight to appd) a screen frame is never sent
 * again by the engine itself. OkHttp's `retryOnConnectionFailure` re-sends a
 * request whose pooled connection reset mid-body; for a frame that is the same
 * full-size frame again on the link that just failed, so the capture never hears
 * "slower" (a reset is `Retry(slow)`: wait, re-encode smaller, retry).
 *
 * Through the PRODUCTION engine ([OkHttpDaemonTransport]): a first call opens the
 * connection the pool keeps, the second rides it and the stand-in resets it after
 * part of the body. A read is the baseline: OkHttp still recovers it as before
 * (the stand-in answers the re-send), which also proves the reset here is one the
 * engine would have re-sent.
 */
class OneShotFramesTest {

    /** Counts requests (by their headers); the [resetAt]-th has its connection reset mid-body. */
    private class Stand(private val resetAt: Int) : AutoCloseable {
        private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val asked = AtomicInteger()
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
            while (true) {
                val c = inp.read()
                if (c < 0) return null
                b.write(c)
                val a = b.toByteArray()
                if (a.size >= 4 && a[a.size - 4] == 13.toByte() && a[a.size - 3] == 10.toByte() &&
                    a[a.size - 2] == 13.toByte() && a[a.size - 1] == 10.toByte()
                ) return String(a)
            }
        }

        private fun serve(s: Socket) = s.use {
            val inp = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            while (true) {
                val h = head(inp) ?: return
                val n = asked.incrementAndGet()
                val len = Regex("(?i)content-length: *(\\d+)").find(h)?.groupValues?.get(1)?.toInt() ?: 0
                if (n == resetAt) {
                    inp.readNBytes(minOf(len, 1024))
                    s.setSoLinger(true, 0)
                    s.close()
                    return
                }
                inp.readNBytes(len)
                out.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}".toByteArray())
                out.flush()
            }
        }

        override fun close() = ss.close()
    }

    /** How many requests the stand-in saw, and whether the second call failed at the caller. */
    private fun run(path: String): Pair<Int, Boolean> = Stand(resetAt = 2).use { st ->
        val client = HttpClient(OkHttpDaemonTransport().engine { emptyList() })
        try {
            runBlocking {
                client.post("http://127.0.0.1:${st.port}/v1/opens-the-connection") {
                    setBody(ByteArrayContent(ByteArray(16), ContentType.Application.Json))
                }
                val failed = runCatching {
                    client.post("http://127.0.0.1:${st.port}$path") {
                        setBody(ByteArrayContent(ByteArray(1_000_000) { 7 }, ContentType.Image.JPEG))
                    }
                }.isFailure
                st.asked.get() to failed
            }
        } finally {
            client.close()
        }
    }

    @Test
    fun `a frame whose connection resets mid-body is never sent again by the engine`() {
        for (path in listOf("/v1/shares/0b6f4c1e/frames", "/appd/v1/shares/0b6f4c1e/frames")) {
            val (asked, failed) = run(path)
            assertEquals(2, asked, "$path: the frame went up again by itself")
            assertTrue(failed, "$path: the reset reaches the caller (HuginnClient makes it Retry(slow))")
        }
    }

    /** What stood here until #84 was the opposite: that OkHttp sends every other route again. A message went twice that way. */
    @Test
    fun `whatever else changes something is not sent again by the engine either`() {
        for (path in listOf("/v1/attachments", "/v1/shares/0b6f4c1e/stop", "/v1/shares", "/v1/sessions/orchard/keys")) {
            assertEquals(2 to true, run(path), path)
        }
    }

    @Test
    fun `a read is still recovered by the engine as before`() = Stand(resetAt = 2).use { st ->
        val client = HttpClient(OkHttpDaemonTransport().engine { emptyList() })
        try {
            runBlocking { repeat(2) { client.get("http://127.0.0.1:${st.port}/v1/sessions") } }
            assertEquals(3, st.asked.get())
        } finally {
            client.close()
        }
    }
}
