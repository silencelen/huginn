package com.silencelen.huginn.data

import com.sun.net.httpserver.HttpServer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [HandBack408] hands appd's 408 on a SCREEN FRAME back to the caller (send it
 * again smaller), and touches nothing else: every other route's 408 goes
 * through OkHttp exactly as it did without it (OkHttp sends it again once by
 * itself). Each case runs twice, with and without the interceptor, against a
 * server that answers every first ask 408 (no Retry-After) and the next 200.
 */
class HandBack408Test {

    private val asked = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0).apply {
        createContext("/") { ex ->
            ex.requestBody.readAllBytes()
            val code = if (asked.incrementAndGet() == 1) 408 else 200
            ex.sendResponseHeaders(code, -1)
            ex.close()
        }
        start()
    }

    @AfterTest
    fun stop() = server.stop(0)

    /** What the caller saw: the status, the Retry-After it got, and how many times the server was asked. */
    private data class Seen(val code: Int, val retryAfter: String?, val asked: Int)

    private fun call(handBack: Boolean, method: String, path: String): Seen {
        asked.set(0)
        val client = OkHttpClient.Builder().apply { if (handBack) addNetworkInterceptor(HandBack408) }.build()
        val body = if (method == "POST") ByteArray(64).toRequestBody("image/jpeg".toMediaType()) else null
        val url = "http://127.0.0.1:${server.address.port}$path"
        return client.newCall(Request.Builder().url(url).method(method, body).build()).execute().use { r ->
            Seen(r.code, r.header("Retry-After"), asked.get())
        }
    }

    @Test
    fun `a frame's 408 comes back to the caller once, never sent again by OkHttp`() {
        for (path in listOf("/v1/shares/0b6f4c1e/frames", "/appd/v1/shares/0b6f4c1e/frames")) {
            assertEquals(Seen(408, "1", 1), call(handBack = true, "POST", path), path)
        }
    }

    @Test
    fun `every other route's 408 behaves exactly as it does without the interceptor`() {
        val others = listOf(
            "POST" to "/v1/sessions/main/input",
            "POST" to "/v1/attachments",
            "POST" to "/v1/shares",
            "POST" to "/v1/shares/0b6f4c1e/stop",
            "GET" to "/v1/shares",
            "GET" to "/v1/shares/0b6f4c1e/frames/latest",
            "POST" to "/appd/v1/shares/0b6f4c1e/accept",
            "POST" to "/v1/frames",
        )
        for ((method, path) in others) {
            val without = call(handBack = false, method, path)
            assertEquals(Seen(200, null, 2), without, "the baseline: OkHttp sends a 408 again by itself ($method $path)")
            assertEquals(without, call(handBack = true, method, path), "$method $path")
        }
    }
}
