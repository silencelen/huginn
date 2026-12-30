package com.silencelen.huginn.data

import io.ktor.client.HttpClient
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
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A screen frame sent after a pause is never lost to a connection the daemon
 * already closed.
 *
 * appd is a Node server with Node's default keep-alive: it closes a connection
 * that sat idle [NODE_KEEP_ALIVE_MS]. OkHttp health-checks a pooled connection
 * only once it has been idle 10 s, so between the two it hands a request a
 * connection the daemon has closed. Every other route is re-sent by OkHttp on a
 * fresh one; a frame is ONE-SHOT ([SentOnce]), so the reuse failed it, and
 * the capture took the failure for a slow link and made the next frames smaller.
 * On a phone, every watch with a pause of 5–10 s lost a size step that way.
 *
 * Through the PRODUCTION engine ([OkHttpDaemonTransport]) against a stand-in
 * that closes idle connections exactly as Node does.
 */
class PoolKeepAliveTest {

    private companion object {
        /** Node's default `server.keepAliveTimeout`, which appd runs with (huginn-appd.js sets none). */
        const val NODE_KEEP_ALIVE_MS = 5_000
    }

    /** Answers every request 201 on a kept-alive connection, and closes one idle [idleCloseMs], as Node does. */
    private class KeepAliveStand(private val idleCloseMs: Int) : AutoCloseable {
        private val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val connections = AtomicInteger()
        val answered = AtomicInteger()
        val port: Int get() = ss.localPort

        init {
            thread(isDaemon = true) {
                while (!ss.isClosed) {
                    val s = try { ss.accept() } catch (e: IOException) { break }
                    connections.incrementAndGet()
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
                // Idle until the next request's first byte: past idleCloseMs the connection is closed
                // (a FIN, like Node's keep-alive timer), whatever the client's pool thinks of it.
                s.soTimeout = idleCloseMs
                val first = try { inp.read() } catch (e: SocketTimeoutException) { return }
                if (first < 0) return
                s.soTimeout = 0
                val h = (first.toChar().toString()) + (head(inp) ?: return)
                val len = Regex("(?i)content-length: *(\\d+)").find(h)?.groupValues?.get(1)?.toInt() ?: 0
                inp.readNBytes(len)
                // Before the answer is out: whoever has it looks at the count at once.
                answered.incrementAndGet()
                out.write("HTTP/1.1 201 Created\r\nContent-Type: application/json\r\nContent-Length: 2\r\n\r\n{}".toByteArray())
                out.flush()
            }
        }

        override fun close() = ss.close()
    }

    @Test
    fun `a frame after a pause longer than the daemon keeps a connection goes up on a fresh one`() {
        KeepAliveStand(idleCloseMs = NODE_KEEP_ALIVE_MS).use { st ->
            val client = HttpClient(OkHttpDaemonTransport().engine { emptyList() })
            val url = "http://127.0.0.1:${st.port}/v1/shares/0b6f4c1e/frames"
            try {
                runBlocking {
                    val first = client.post(url) { setBody(ByteArrayContent(ByteArray(64 * 1024) { 1 }, ContentType.Image.JPEG)) }
                    assertEquals(201, first.status.value)
                    // Past the daemon's keep-alive, short of OkHttp's 10 s health check: the case that failed.
                    Thread.sleep(NODE_KEEP_ALIVE_MS + 1_500L)
                    val second = runCatching {
                        client.post(url) { setBody(ByteArrayContent(ByteArray(64 * 1024) { 2 }, ContentType.Image.JPEG)) }
                    }
                    assertTrue(second.isSuccess, "the frame after the pause failed: ${second.exceptionOrNull()}")
                    assertEquals(201, second.getOrThrow().status.value)
                    assertEquals(2, st.answered.get(), "both frames reached the daemon, each once")
                    assertEquals(2, st.connections.get(), "the second frame rode a fresh connection, not the closed one")
                }
            } finally {
                client.close()
            }
        }
    }

    @Test
    fun `the engine drops an idle connection before appd does`() {
        assertEquals(NODE_KEEP_ALIVE_MS.toLong(), APPD_KEEP_ALIVE_MS, "the stand-in closes as appd does")
        assertTrue(DAEMON_POOL_KEEP_ALIVE_MS < APPD_KEEP_ALIVE_MS, "the pool must give a connection up before appd closes it")
        // A margin for the round trip: appd's clock starts when it wrote the answer, the pool's when it read it.
        assertTrue(APPD_KEEP_ALIVE_MS - DAEMON_POOL_KEEP_ALIVE_MS >= 500, "under appd's keep-alive by a round trip at least")
    }

    @Test
    fun `appd still runs with Node's default keep-alive, which APPD_KEEP_ALIVE_MS copies`() {
        // Nothing else ties the constant to the server: if huginn-appd.js ever sets its own
        // keepAliveTimeout, this fails and says to move DAEMON_POOL_KEEP_ALIVE_MS with it.
        var dir: java.io.File? = java.io.File(System.getProperty("user.dir")).absoluteFile
        var appd: java.io.File? = null
        while (dir != null && appd == null) {
            appd = java.io.File(dir, "server/appd/huginn-appd.js").takeIf { it.isFile }
            dir = dir.parentFile
        }
        val src = requireNotNull(appd) { "server/appd/huginn-appd.js not found above ${System.getProperty("user.dir")}" }.readText()
        val sets = Regex("""keepAliveTimeout\s*[:=]""").containsMatchIn(src)
        assertTrue(!sets, "huginn-appd.js sets keepAliveTimeout now: set APPD_KEEP_ALIVE_MS to it and keep DAEMON_POOL_KEEP_ALIVE_MS under it")
    }

    @Test
    fun `a stream of frames closer together than the keep-alive keeps one connection`() {
        KeepAliveStand(idleCloseMs = NODE_KEEP_ALIVE_MS).use { st ->
            val client = HttpClient(OkHttpDaemonTransport().engine { emptyList() })
            val url = "http://127.0.0.1:${st.port}/v1/shares/0b6f4c1e/frames"
            try {
                runBlocking {
                    repeat(3) { i ->
                        if (i > 0) Thread.sleep(1_000L)
                        val r = client.post(url) { setBody(ByteArrayContent(ByteArray(16 * 1024) { i.toByte() }, ContentType.Image.JPEG)) }
                        assertEquals(201, r.status.value)
                    }
                    assertEquals(3, st.answered.get())
                    assertEquals(1, st.connections.get(), "a watch's frames 1 s apart reuse the one connection")
                }
            } finally {
                client.close()
            }
        }
    }
}
