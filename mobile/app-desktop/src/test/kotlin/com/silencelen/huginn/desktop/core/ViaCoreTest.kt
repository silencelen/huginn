package com.silencelen.huginn.desktop.core

import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.EncodedFrame
import com.silencelen.huginn.data.FrameSend
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.PinBook
import com.silencelen.huginn.data.ScreenGrabber
import com.silencelen.huginn.data.ScreenLook
import com.silencelen.huginn.data.ShareCapture
import com.silencelen.huginn.data.ShareGate
import com.silencelen.huginn.data.Shares
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The whole way, for real (docs/design/desktop-via-core.md): this app's own link is
 * handed to a real huginn core (built from this tree), and then a real
 * HuginnClient call goes app -> CoreDaemonTransport -> the core's socket -> its
 * /appd proxy -> a fake appd on loopback. appd must see the CORE'S token and
 * THIS APP'S client id; the app sends no token at all. Skipped without Go.
 *
 * The fake serves TLS and answers the token-bound challenge like a real appd:
 * since 2.6.2 neither the core nor the app sends a token to a loopback daemon
 * that has not proved itself.
 */
class ViaCoreTest {
    private var core: Process? = null
    private lateinit var tmp: Path
    private lateinit var sock: Path
    private lateinit var appd: HttpsServer
    private val seen = ConcurrentLinkedQueue<Map<String, String>>()

    /**
     * The token the challenge is answered for. A real appd has one token; these
     * tests give the core and the app different ones so a request says whose
     * link carried it, so each phase sets the token its challenger holds.
     */
    @Volatile private var proofToken = "app-token"

    private class Cert(val ctx: SSLContext, val fp: String)

    private companion object {
        /** One certificate for the class, as one appd keeps one across restarts. */
        val cert: Cert by lazy {
            val dir = Files.createTempDirectory("via-core-tls").toFile()
            val ks = File(dir, "appd.p12")
            val keytool = File(System.getProperty("java.home"), "bin/keytool").takeIf { it.exists() }?.path ?: "keytool"
            val p = ProcessBuilder(
                keytool, "-genkeypair", "-alias", "appd", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=huginn-appd", "-validity", "3650", "-storetype", "PKCS12",
                "-keystore", ks.path, "-storepass", "changeit", "-keypass", "changeit",
            ).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "keytool failed: $out" }
            val store = KeyStore.getInstance("PKCS12").apply { ks.inputStream().use { load(it, "changeit".toCharArray()) } }
            val leaf = store.getCertificate("appd") as X509Certificate
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, "changeit".toCharArray()) }
            val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
            dir.deleteRecursively()
            Cert(ctx, MessageDigest.getInstance("SHA-256").digest(leaf.encoded).joinToString("") { "%02x".format(it) })
        }
    }

    private fun HttpExchange.json(body: String) {
        responseHeaders.add(HuginnClient.APPD_HEADER, "3.13.2")
        responseHeaders.add("Content-Type", "application/json")
        val bytes = body.toByteArray()
        sendResponseHeaders(200, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun repoRoot(): File? {
        var d: File? = File(System.getProperty("user.dir")).absoluteFile
        while (d != null && !File(d, "core/go.mod").isFile) d = d.parentFile
        return d
    }

    @BeforeTest
    fun start() {
        val root = repoRoot()
        val go = listOf("/usr/local/go/bin/go", "/usr/bin/go").firstOrNull { File(it).canExecute() }
        if (root == null || go == null || !System.getProperty("os.name").startsWith("Linux")) return
        appd = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(cert.ctx)
            createContext("/v1/challenge") { ex ->
                val nonce = ex.requestURI.rawQuery.substringAfter("nonce=").substringBefore('&')
                val proof = DaemonTls.proof(proofToken, nonce, cert.fp)
                ex.json("""{"proof":"legacy","version":"3.13.2","tls":{"v":1,"fp":"${cert.fp}","proof":"$proof"}}""")
            }
            createContext("/") { ex ->
                val body = ex.requestBody.readBytes()
                seen += mapOf(
                    "path" to ex.requestURI.path,
                    "auth" to (ex.requestHeaders.getFirst("Authorization") ?: ""),
                    "client" to (ex.requestHeaders.getFirst("X-Huginn-Client") ?: ""),
                    // A screen frame's own headers and body (ShareClientTest has the wire;
                    // this is the same frame after the core carried it).
                    "type" to (ex.requestHeaders.getFirst("Content-Type") ?: ""),
                    "seq" to (ex.requestHeaders.getFirst("X-Huginn-Share-Seq") ?: ""),
                    "at" to (ex.requestHeaders.getFirst("X-Huginn-Share-At") ?: ""),
                    "size" to (ex.requestHeaders.getFirst("X-Huginn-Share-Size") ?: ""),
                    "body" to body.joinToString("") { "%02x".format(it) },
                )
                ex.json("""{"host":"fakehost","appdVersion":"9.9.9"}""")
            }
            start()
        }
        tmp = Files.createTempDirectory("via-core-test")
        val bin = tmp.resolve("huginn").toString()
        val build = ProcessBuilder(go, "build", "-o", bin, "./cmd/huginn").directory(File(root, "core"))
            .redirectErrorStream(true).start()
        val out = build.inputStream.bufferedReader().readText()
        check(build.waitFor(300, TimeUnit.SECONDS) && build.exitValue() == 0) { "go build failed:\n$out" }
        val run = tmp.resolve("run").also { Files.createDirectories(it) }
        sock = run.resolve("huginn/core.sock")
        core = ProcessBuilder(bin, "core", "run").apply {
            environment().apply {
                put("HOME", tmp.toString()); put("XDG_CONFIG_HOME", tmp.resolve("cfg").toString())
                put("XDG_STATE_HOME", tmp.resolve("state").toString()); put("XDG_RUNTIME_DIR", run.toString())
                // A from-source core reports 2.0.0-dev; this test is about 2.5.1's contract.
                remove("HUGINN_APPD_TOKEN")
            }
            redirectErrorStream(true); redirectOutput(tmp.resolve("core.log").toFile())
        }.start()
        // 30 s, not 5: on a loaded build host (other sessions' Gradle runs) a cold
        // core took longer than 5 s to open its socket and failed a release gate
        // (2026-11-01). A core that EXITS is still reported at once.
        val started = core!!
        repeat(600) {
            if (Files.exists(sock)) return
            if (!started.isAlive) fail("the core exited (${started.exitValue()}) before opening its socket: " + tmp.resolve("core.log").toFile().readText())
            Thread.sleep(50)
        }
        fail("the core never opened its socket: " + tmp.resolve("core.log").toFile().readText())
    }

    @AfterTest
    fun stop() {
        core?.destroy(); core?.waitFor(5, TimeUnit.SECONDS)
        if (::appd.isInitialized) appd.stop(0)
        if (::tmp.isInitialized) tmp.toFile().deleteRecursively()
    }

    @Test
    fun `this app's link moves into the core, and every call then goes through it`() = runBlocking {
        if (core == null) return@runBlocking // no Go here: nothing to prove against
        val url = "http://127.0.0.1:${appd.address.port}"
        // The core under test is a from-source build (2.0.0-dev); the version gate
        // is CoreBootTest's job, so this one hands decide() a core that reports 2.5.1.
        val real = CoreBoot.opsFor(sock)
        val ops = object : CoreBoot.Ops by real {
            override suspend fun status() = real.status().copy(version = "2.5.1")
        }
        var cleared = false
        val out = CoreBoot.decide(ops, CoreBoot.OwnLink(baseUrl = url, token = "app-token", routes = emptyList())) { cleared = true }
        assertIs<CoreBoot.Outcome.ViaCore>(out, "$out")
        assertTrue(cleared, "the app's own token goes once a request through the core worked")

        // Wired as production wires it: the core as the client's core transport,
        // in use, rather than handed in as a plain transport with no token.
        val client = HuginnClient(
            baseUrlProvider = { CoreDaemonTransport.APPD_BASE },
            tokenProvider = { "" },
            clientIdProvider = { "desktop-kt-test" },
            pins = PinBook(),
            coreTransport = CoreDaemonTransport(sock),
            useCore = { true },
        )
        seen.clear()
        val st = client.status()
        assertEquals("9.9.9", st.appdVersion)
        val req = seen.last()
        assertEquals("/v1/status", req["path"])
        assertEquals("Bearer app-token", req["auth"], "appd sees the token the CORE now holds")
        assertEquals("desktop-kt-test", req["client"], "and this app's own client id")
    }

    @Test
    fun `one client moves onto the core mid-run, with no restart`() = runBlocking {
        if (core == null) return@runBlocking
        val url = "http://127.0.0.1:${appd.address.port}"
        // The core holds a token of its own; this app starts on its own link with another.
        proofToken = "core-token"
        CoreClient(sock).pair(url, "core-token")
        var onCore = false
        val client = HuginnClient(
            baseUrlProvider = { if (onCore) CoreDaemonTransport.APPD_BASE else url },
            tokenProvider = { if (onCore) "" else "app-token" },
            clientIdProvider = { "desktop-kt-test" },
            pins = PinBook(),
            coreTransport = CoreDaemonTransport(sock),
            useCore = { onCore },
        )
        seen.clear()
        proofToken = "app-token"
        client.status()
        assertEquals("Bearer app-token", seen.last()["auth"], "before: this app's own link")
        proofToken = "core-token"
        onCore = true
        client.status()
        assertEquals("Bearer core-token", seen.last()["auth"], "after: the very next call goes through the core")
        assertEquals("desktop-kt-test", seen.last()["client"])
    }

    /**
     * C2 attack E4: a screen frame goes up through the core, raw, with this app's
     * client id and the share headers, and the app holds no token - the bearer
     * appd sees is the core's.
     */
    @Test
    fun `a screen frame goes up through the core, raw, with the share headers and no token of this app`() = runBlocking {
        if (core == null) return@runBlocking
        val url = "http://127.0.0.1:${appd.address.port}"
        proofToken = "core-token"
        CoreClient(sock).pair(url, "core-token")
        val client = HuginnClient(
            baseUrlProvider = { CoreDaemonTransport.APPD_BASE },
            tokenProvider = { "" },
            clientIdProvider = { "desktop-kt-test" },
            pins = PinBook(),
            coreTransport = CoreDaemonTransport(sock),
            useCore = { true },
        )
        seen.clear()
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16, 1, 2, 3)
        val sent = client.sendShareFrame(
            "0b6f4c1e-0000-4000-8000-00000000abcd",
            com.silencelen.huginn.data.EncodedFrame(jpeg, "image/jpeg", 1568, 882),
            seq = 3, at = 1_700_000_000_123,
        )
        assertIs<com.silencelen.huginn.data.FrameSend.Sent>(sent)
        val req = seen.last()
        assertEquals("/v1/shares/0b6f4c1e-0000-4000-8000-00000000abcd/frames", req["path"])
        assertEquals("Bearer core-token", req["auth"], "the token is the core's; this app sent none")
        assertEquals("desktop-kt-test", req["client"])
        assertEquals("image/jpeg", req["type"])
        assertEquals("3", req["seq"])
        assertEquals("1700000000123", req["at"])
        assertEquals("1568x882", req["size"])
        assertEquals(jpeg.joinToString("") { "%02x".format(it) }, req["body"], "the body arrives as it was sent")
    }

    /**
     * C2-fix2 8(d), through the real core: appd answers a frame 408 after reading
     * only part of its body (as its slow-upload cut does). The core must hand that
     * 408 to the app as a 408, and the capture's next frame is smaller.
     */
    @Test
    fun `a 408 answered mid-body comes through the core as a 408, and the next frame is smaller`() = runBlocking {
        if (core == null) return@runBlocking
        RawAppd(cert.ctx, cert.fp).use { raw ->
            raw.mode = RawAppd.Mode.ANSWER_408_EARLY
            val run = captureThroughCore(raw)
            val seen = "the app saw ${run.codes}; appd saw ${raw.frames} in ${raw.requests}; the capture got ${run.results}"
            // A connection to the core that drops before appd saw anything is OkHttp's to
            // recover; what appd answered reaches the app once each, the 408 included.
            assertEquals(listOf("408", "201"), run.codes.filterNot { it.startsWith("dropped") }, seen)
            assertEquals(1, raw.frames.count { it.startsWith("1 ") }, "the frame answered 408 is never sent again as it was: $seen")
            assertEquals(listOf(FrameSend.Retry(slow = true), FrameSend.Sent), run.results, seen)
            assertEquals(listOf(Shares.LONG_EDGE, Shares.longEdgeFor(1)), run.edges, "the next frame is smaller: $seen")
            assertEquals("2 ${Shares.longEdgeFor(1)}x${Shares.longEdgeFor(1) * 9 / 16} taken", raw.frames.last(), seen)
            assertTrue(raw.requests.none { it.endsWith("/stop") }, "a slow frame never stops the share: ${raw.requests}")
            assertEquals(ShareCapture.End.CLOSED, run.end, seen)
        }
    }

    /**
     * C2-fix2 8(d), through the real core: appd's link resets in the middle of a
     * frame's body. The app gets the same slow retry as a 408 (the core answers its
     * own 502 "unreachable", or the socket to the core drops), the next frame is
     * smaller, and the share is NOT ended: a capture that took this as a failure
     * would call stop, and the stand-in would see it. CUT is appd's own cut: a
     * 408 and then the socket destroyed at once, where the reset can beat the 408
     * inside the core; either way it is the same retry.
     */
    @Test
    fun `a reset mid-body is the same slow retry through the core, and the share is never stopped`() = runBlocking {
        if (core == null) return@runBlocking
        RawAppd(cert.ctx, cert.fp).use { raw ->
            for (mode in listOf(RawAppd.Mode.RESET, RawAppd.Mode.CUT)) {
                raw.mode = mode
                raw.frames.clear()
                raw.requests.clear()
                val run = captureThroughCore(raw)
                val seen = "$mode: the app saw ${run.codes}; appd saw ${raw.frames} in ${raw.requests}; the capture got ${run.results}"
                assertTrue(raw.frames.first().startsWith("1 ${Shares.LONG_EDGE}x"), "the first frame met the $mode: $seen")
                assertEquals(FrameSend.Retry(slow = true), run.results.first(), seen)
                assertEquals(FrameSend.Sent, run.results.last(), seen)
                assertEquals(Shares.longEdgeFor(1), run.edges[1], "the next frame is smaller: $seen")
                assertTrue(raw.requests.none { it.endsWith("/stop") }, "the share is not stopped: ${raw.requests}; $seen")
                assertEquals(ShareCapture.End.CLOSED, run.end, seen)
            }
        }
    }

    private class CaptureRun(val end: ShareCapture.End, val results: List<FrameSend>, val edges: List<Int>, val codes: List<String>)

    /**
     * The core paired with [raw], then one watch capture through it as the desktop
     * runs one: the real HuginnClient on the core's socket, the capture's stop
     * going through that same client. The same screen every look, so a frame is
     * sent again only after a retry; the capture ends once a frame was taken.
     */
    private suspend fun captureThroughCore(raw: RawAppd): CaptureRun {
        CoreClient(sock).pair("http://127.0.0.1:${raw.port}", "core-token")
        val codes = ConcurrentLinkedQueue<String>()
        val client = HuginnClient(
            baseUrlProvider = { CoreDaemonTransport.APPD_BASE },
            tokenProvider = { "" },
            clientIdProvider = { "desktop-kt-test" },
            pins = PinBook(),
            coreTransport = CoreDaemonTransport(sock) {
                // What reached the app from the core, per attempt.
                addNetworkInterceptor { chain ->
                    val frame = chain.request().url.encodedPath.endsWith("/frames")
                    try {
                        chain.proceed(chain.request()).also { if (frame) codes += "${it.code}" }
                    } catch (e: IOException) {
                        if (frame) codes += "dropped: ${e.message}"
                        throw e
                    }
                }
            },
            useCore = { true },
        )
        val results = CopyOnWriteArrayList<FrameSend>()
        val edges = CopyOnWriteArrayList<Int>()
        val look = object : ScreenLook {
            override val thumbHash = 7L
            override val at = 1_700_000_000_123L
            override fun encode(longEdge: Int, maxBytes: Int): EncodedFrame {
                edges += longEdge
                val body = ByteArray(RawAppd.FRAME_BYTES).also { b ->
                    byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()).copyInto(b)
                }
                return EncodedFrame(body, "image/jpeg", longEdge, longEdge * 9 / 16)
            }
        }
        val end = withTimeout(60_000) {
            ShareCapture(
                kind = "watch",
                grabber = ScreenGrabber { look },
                gate = { if (FrameSend.Sent in results || results.size >= 4) ShareGate.CLOSED else ShareGate.OPEN },
                send = { f, seq, at -> client.sendShareFrame(RawAppd.SHARE, f, seq, at).also { results += it } },
                clock = { System.nanoTime() / 1_000_000 },
                lookMs = 20,
                gapMs = 0,
                calls = client,
                shareId = RawAppd.SHARE,
            ).run()
        }
        return CaptureRun(end, results.toList(), edges.toList(), codes.toList())
    }

    /**
     * A stand-in appd on a raw TLS socket, for what an HttpsServer cannot do:
     * answer a frame after reading only part of its body, and reset the TCP
     * connection mid-body (an RST, with no TLS close_notify first). It proves
     * itself like a real appd for the core's token, answers one request per
     * connection (Connection: close), and records every request line. [mode] is
     * what the FIRST frame (seq 1) of a capture meets; every later frame is taken.
     */
    private class RawAppd(private val ctx: SSLContext, private val fp: String) : AutoCloseable {
        enum class Mode { ANSWER_408_EARLY, RESET, CUT }

        companion object {
            const val SHARE = "0b6f4c1e-0000-4000-8000-00000000abcd"

            /** Larger than the part read, so most of the body is still to come. */
            const val FRAME_BYTES = 96 * 1024
            const val PART = 1024
            const val CUT_BODY = """{"error":"this frame sent nothing for 15 s and was dropped; send it again (smaller, if the link is slow)"}"""
        }

        @Volatile var mode = Mode.RESET
        val requests = ConcurrentLinkedQueue<String>()
        val frames = ConcurrentLinkedQueue<String>()
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort

        init {
            thread(isDaemon = true, name = "raw-appd") {
                while (!server.isClosed) {
                    val plain = try { server.accept() } catch (_: IOException) { break }
                    thread(isDaemon = true) {
                        try { serve(plain) } catch (_: Exception) { } finally { runCatching { plain.close() } }
                    }
                }
            }
        }

        override fun close() = server.close()

        private fun serve(plain: Socket) {
            plain.soTimeout = 20_000
            val tls = (ctx.socketFactory.createSocket(plain, "127.0.0.1", plain.port, false) as SSLSocket)
                .apply { useClientMode = false }
            tls.startHandshake()
            val input = BufferedInputStream(tls.inputStream)
            val out = tls.outputStream
            val head = readHead(input) ?: return
            val lines = head.split("\r\n")
            val method = lines[0].substringBefore(' ')
            val target = lines[0].substringAfter(' ').substringBefore(' ')
            val headers = lines.drop(1).filter { ':' in it }
                .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            val path = target.substringBefore('?')
            requests += "$method $path"
            when {
                path == "/v1/challenge" -> {
                    val nonce = target.substringAfter("nonce=").substringBefore('&')
                    val proof = DaemonTls.proof("core-token", nonce, fp)
                    respond(out, 200, """{"proof":"legacy","version":"3.13.2","tls":{"v":1,"fp":"$fp","proof":"$proof"}}""")
                }
                method == "POST" && path.endsWith("/frames") -> frame(plain, input, out, headers)
                else -> {
                    readBody(input, headers)
                    respond(out, 200, """{"host":"fakehost","appdVersion":"9.9.9"}""")
                }
            }
            if (!plain.isClosed) tls.close()
        }

        private fun frame(plain: Socket, input: InputStream, out: OutputStream, headers: Map<String, String>) {
            val seq = headers["x-huginn-share-seq"].orEmpty()
            val size = headers["x-huginn-share-size"].orEmpty()
            if (seq != "1") {
                readBody(input, headers)
                frames += "$seq $size taken"
                respond(out, 201, """{"seq":$seq}""")
                return
            }
            val part = input.readNBytes(PART)
            frames += "$seq $size ${mode.name} after ${part.size} bytes"
            when (mode) {
                // Answered while the rest of the body is still coming; then the rest
                // is read and dropped, so nothing races the answer inside the core.
                Mode.ANSWER_408_EARLY -> {
                    respond(out, 408, CUT_BODY)
                    plain.soTimeout = 5_000
                    try { input.copyTo(OutputStream.nullOutputStream()) } catch (_: IOException) { }
                }
                Mode.CUT -> { respond(out, 408, CUT_BODY); reset(plain) }
                Mode.RESET -> reset(plain)
            }
        }

        /** An RST: the TCP socket closed with no linger and the TLS layer never told. */
        private fun reset(plain: Socket) {
            plain.setSoLinger(true, 0)
            plain.close()
        }

        private fun respond(out: OutputStream, code: Int, body: String) {
            val bytes = body.toByteArray()
            val reason = when (code) { 200 -> "OK"; 201 -> "Created"; 408 -> "Request Timeout"; else -> "Status" }
            val head = "HTTP/1.1 $code $reason\r\nContent-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n${HuginnClient.APPD_HEADER}: 3.13.2\r\nConnection: close\r\n\r\n"
            out.write(head.toByteArray())
            out.write(bytes)
            out.flush()
        }

        private fun readHead(input: InputStream): String? {
            val buf = ByteArrayOutputStream()
            var last4 = 0
            while (buf.size() < 65_536) {
                val b = input.read()
                if (b < 0) return null
                buf.write(b)
                last4 = (last4 shl 8) or b
                if (last4 == 0x0D0A0D0A) return buf.toString(Charsets.ISO_8859_1).removeSuffix("\r\n\r\n")
            }
            return null
        }

        private fun readBody(input: InputStream, headers: Map<String, String>) {
            if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
                while (true) {
                    val n = readLine(input).substringBefore(';').trim().toInt(16)
                    if (n == 0) {
                        while (readLine(input).isNotEmpty()) Unit
                        return
                    }
                    input.readNBytes(n)
                    readLine(input)
                }
            }
            headers["content-length"]?.toIntOrNull()?.let { input.readNBytes(it) }
        }

        private fun readLine(input: InputStream): String {
            val b = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) return b.toString().removeSuffix("\r")
                b.append(c.toChar())
            }
        }
    }
}
