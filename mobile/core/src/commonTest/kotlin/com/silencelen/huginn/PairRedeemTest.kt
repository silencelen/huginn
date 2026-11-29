package com.silencelen.huginn

import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.DaemonTransport
import com.silencelen.huginn.data.HuginnSettings
import com.silencelen.huginn.data.PairController
import com.silencelen.huginn.data.PairLink
import com.silencelen.huginn.data.PairOutcome
import com.silencelen.huginn.data.PairRedeemer
import com.silencelen.huginn.data.PairStage
import com.silencelen.huginn.data.PairWords
import com.silencelen.huginn.data.PinBook
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.data.TlsPins
import com.silencelen.huginn.data.TlsProbeReply
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The phone's half of QR pairing (PAIR-CONTRACT): the redeem request is pinned to the
 * link's fingerprint and carries no bearer, and nothing reaches settings until the token
 * it brings back has passed the ordinary TLS proof.
 */
class PairRedeemTest {

    private val fp = "0123456789abcdef".repeat(4)
    private val otherFp = "fe".repeat(32)
    private val token = "p".repeat(43)
    private val code = "0123456789ABCDEFGHJKMNPQ"

    private fun link(vararg routes: String): PairLink {
        val u = routes.joinToString("") { "&u=$it" }
        return (PairLink.parse("huginn://pair?v=1&c=$code&fp=$fp$u") as PairLink.Parsed.Ok).link
    }

    /** Thrown by the fake pinned channel, as the real trust manager refuses a leaf. */
    private class Unpinned(val fp: String) : Exception("server certificate $fp is not pinned")

    /** Thrown for a host nothing answers on. */
    private class Unreachable(host: String) : Exception("connect timed out: $host")

    /**
     * One certificate per host, so a test can put a different server on each route.
     * The pinned channel refuses a host whose certificate is not in the pins handed
     * to [engine] BEFORE the handler runs — the handler running is a request written.
     */
    private inner class Daemons(
        val certs: Map<String, String>,
        val handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { redeemed() },
    ) : DaemonTransport {
        val written = mutableListOf<HttpRequestData>()
        val bodies = mutableListOf<String>()
        val probes = mutableListOf<String>()
        var proofToken: String = token
        var proveOver: String? = null

        override fun engine(pins: () -> Collection<String>): HttpClientEngine = MockEngine { request ->
            val leaf = certs[request.url.host] ?: throw Unreachable(request.url.host)
            if (leaf !in pins()) throw Unpinned(leaf)
            written += request
            bodies += (request.body as? TextContent)?.text
                ?: (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString() ?: ""
            handler(this, request)
        }

        override suspend fun probe(url: String, timeoutMs: Long): TlsProbeReply {
            probes += url
            val host = url.substringAfter("://").substringBefore('/').substringBeforeLast(':').trim('[', ']')
            val leaf = certs[host] ?: throw Unreachable(host)
            val nonce = MockTransport.nonceOf(url)
            val over = proveOver ?: leaf
            val body = """{"proof":"legacy","version":"3.22.0",""" +
                """"tls":{"v":1,"fp":"$over","proof":"${DaemonTls.proof(proofToken, nonce, over)}"}}"""
            return TlsProbeReply(leafFp = leaf, status = 200, body = body, appdHeader = "3.22.0")
        }

        override fun unpinnedLeaf(failure: Throwable): String? {
            var t: Throwable? = failure
            while (t != null) { if (t is Unpinned) return t.fp; t = t.cause }
            return null
        }
    }

    private fun MockRequestHandleScope.redeemed(): HttpResponseData =
        respond("""{"token":"$token","fp":"$fp"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))

    /** Every write recorded; the three values pairing may touch readable back. */
    private class Store(token: String = "", book: RouteBook = RouteBook(), pins: String = "") : HuginnSettings by NoSettings {
        val writes = mutableListOf<String>()
        val tokenNow = MutableStateFlow(token)
        val bookNow = MutableStateFlow(book)
        val pinsNow = MutableStateFlow(pins)
        override val token: Flow<String> get() = tokenNow
        override val routeBook: Flow<RouteBook> get() = bookNow
        override val baseUrl: Flow<String> get() = bookNow.map { it.activeUrl }
        override val tlsPins: Flow<String> get() = pinsNow
        override suspend fun setToken(value: String) { writes += "token"; tokenNow.value = value }
        override suspend fun setRouteBook(value: RouteBook) { writes += "routes"; bookNow.value = value }
        override suspend fun setTlsPins(value: String) { writes += "pins"; pinsNow.value = value }
        fun snapshot() = Triple(tokenNow.value, bookNow.value, pinsNow.value)
    }

    private fun controller(store: Store, daemons: Daemons, configured: Boolean = false): Pair<PairController, PinBook> {
        val pins = PinBook().apply { attach(store) }
        return PairController(
            settings = store,
            pins = pins,
            redeemer = PairRedeemer(daemons),
            now = { 1_000L },
        ) to pins
    }

    // ------------------------------------------------------------ the pin

    @Test
    fun `a server whose certificate is not the link's is never sent the code`() = runTest {
        val d = Daemons(mapOf("192.0.2.10" to otherFp))
        val out = PairRedeemer(d).redeem(link("https://192.0.2.10:8787"))
        assertIs<PairOutcome.Failed>(out)
        assertEquals(PairOutcome.Reason.MISMATCH, out.reason)
        assertEquals("This address is not the server that made the code.", out.message)
        assertTrue(d.written.isEmpty(), "no request may be written past a refused handshake")
        assertTrue(d.probes.isEmpty(), "no proof is attempted either")
    }

    @Test
    fun `a mismatch on the first route stops — the next route is not tried`() = runTest {
        val d = Daemons(mapOf("192.0.2.10" to otherFp, "192.0.2.11" to fp))
        val out = PairRedeemer(d).redeem(link("https://192.0.2.10:8787", "https://192.0.2.11:8787"))
        assertEquals(PairOutcome.Reason.MISMATCH, (out as PairOutcome.Failed).reason)
        assertTrue(d.written.isEmpty(), "the code never went to the second route: ${d.written.map { it.url }}")
    }

    @Test
    fun `a mismatch stores nothing`() = runTest {
        val store = Store()
        val d = Daemons(mapOf("192.0.2.10" to otherFp))
        val (c, _) = controller(store, d)
        assertNull(c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787"))
        val out = c.connect()
        assertEquals(PairOutcome.Reason.MISMATCH, (out as PairOutcome.Failed).reason)
        assertTrue(store.writes.isEmpty(), "settings written: ${store.writes}")
        assertEquals(PairStage.FAILED, c.offer.value?.stage)
        assertEquals(PairWords.MISMATCH, c.offer.value?.message)
    }

    @Test
    fun `the redeem request carries the code and no bearer`() = runTest {
        val d = Daemons(mapOf("192.0.2.10" to fp))
        PairRedeemer(d).redeem(link("https://192.0.2.10:8787"))
        val req = d.written.single()
        assertEquals("POST", req.method.value)
        assertEquals("/v1/pair/redeem", req.url.encodedPath)
        assertEquals("https", req.url.protocol.name)
        assertNull(req.headers[HttpHeaders.Authorization], "the redeem request must not carry a bearer")
        assertEquals("""{"code":"$code"}""", d.bodies.single())
    }

    @Test
    fun `a redirect is not followed`() = runTest {
        val d = Daemons(mapOf("192.0.2.10" to fp)) {
            respond("", HttpStatusCode.TemporaryRedirect, headersOf(HttpHeaders.Location, "http://192.0.2.99/v1/pair/redeem"))
        }
        val out = PairRedeemer(d).redeem(link("https://192.0.2.10:8787"))
        assertEquals(PairOutcome.Reason.REFUSED, (out as PairOutcome.Failed).reason)
        assertEquals(1, d.written.size)
    }

    // -------------------------------------------------------- the answers

    @Test
    fun `404 says the code is spent and stores nothing`() = runTest {
        val store = Store()
        val d = Daemons(mapOf("192.0.2.10" to fp)) { respond("""{"error":"invalid_code"}""", HttpStatusCode.NotFound) }
        val (c, _) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787")
        val out = c.connect() as PairOutcome.Failed
        assertEquals(PairOutcome.Reason.EXPIRED, out.reason)
        assertEquals("This code has expired or was already used — make a new one", out.message)
        assertTrue(store.writes.isEmpty())
    }

    @Test
    fun `429 says wait a minute and stores nothing`() = runTest {
        val store = Store()
        val d = Daemons(mapOf("192.0.2.10" to fp)) { respond("""{"error":"rate"}""", HttpStatusCode.TooManyRequests) }
        val (c, _) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787")
        val out = c.connect() as PairOutcome.Failed
        assertEquals(PairOutcome.Reason.RATE_LIMITED, out.reason)
        assertEquals("Too many tries — wait a minute", out.message)
        assertTrue(store.writes.isEmpty())
    }

    @Test
    fun `nothing reachable is a plain sentence and stores nothing`() = runTest {
        val store = Store()
        val d = Daemons(emptyMap())
        val (c, _) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787&u=https://huginn.example.net")
        val out = c.connect() as PairOutcome.Failed
        assertEquals(PairOutcome.Reason.UNREACHABLE, out.reason)
        assertEquals(PairWords.UNREACHABLE, out.message)
        assertFalse("Exception" in out.message || "timed out" in out.message, "a plain sentence: ${out.message}")
        assertTrue(store.writes.isEmpty())
    }

    @Test
    fun `an answer without a token is refused`() = runTest {
        val d = Daemons(mapOf("192.0.2.10" to fp)) { respond("""{"ok":true}""", HttpStatusCode.OK) }
        val out = PairRedeemer(d).redeem(link("https://192.0.2.10:8787"))
        assertEquals(PairOutcome.Reason.REFUSED, (out as PairOutcome.Failed).reason)
        assertTrue(d.probes.isEmpty())
    }

    // ---------------------------------------------------------- the proof

    @Test
    fun `a token whose proof fails is not stored and says interception`() = runTest {
        val store = Store()
        val d = Daemons(mapOf("192.0.2.10" to fp)).apply { proofToken = "not-the-token" }
        val (c, pins) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787")
        val out = c.connect() as PairOutcome.Failed
        assertEquals(PairOutcome.Reason.INTERCEPTED, out.reason)
        assertTrue(out.message.startsWith(DaemonTls.INTERCEPTED), out.message)
        assertEquals(1, d.probes.size, "the proof was run")
        assertTrue(store.writes.isEmpty(), "settings written: ${store.writes}")
        assertTrue(pins.pinsFor(token).isEmpty(), "no pin seeded by a failed proof")
    }

    @Test
    fun `a proof over a different certificate than the link's is refused`() = runTest {
        // The redeem connection met the link's certificate; the proof channel met
        // another one, whose holder somehow knows the token.
        val inner = Daemons(mapOf("192.0.2.10" to fp))
        val split = object : DaemonTransport {
            override fun engine(pins: () -> Collection<String>) = inner.engine(pins)
            override fun unpinnedLeaf(failure: Throwable) = inner.unpinnedLeaf(failure)
            override suspend fun probe(url: String, timeoutMs: Long): TlsProbeReply =
                MockTransport.provenReply(url, token, otherFp)
        }
        val out = PairRedeemer(split).redeem(link("https://192.0.2.10:8787"))
        assertEquals(PairOutcome.Reason.INTERCEPTED, (out as PairOutcome.Failed).reason)
    }

    // -------------------------------------------------------------- saving

    @Test
    fun `a link with four routes stores all four in order, the token, and the pin`() = runTest {
        val store = Store()
        val routes = listOf(
            "https://192.0.2.10:8787", "https://huginn.example.net", "https://[2001:db8::1]:8787", "https://192.0.2.11",
        )
        val d = Daemons(mapOf("192.0.2.10" to fp))
        val (c, pins) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp" + routes.joinToString("") { "&u=$it" })
        val out = c.connect()
        assertIs<PairOutcome.Paired>(out)
        assertEquals(routes, store.bookNow.value.routes.map { it.url })
        assertEquals("https://192.0.2.10:8787", store.bookNow.value.activeUrl)
        assertEquals(token, store.tokenNow.value)
        assertEquals(listOf(fp), pins.pinsFor(token))
        assertEquals(listOf(fp), TlsPins.decode(store.pinsNow.value).pinsFor(token), "the pin is written through")
        assertEquals(PairStage.PAIRED, c.offer.value?.stage)
    }

    @Test
    fun `an unreachable first route moves to the next, and that one is made active`() = runTest {
        val store = Store()
        val d = Daemons(mapOf("192.0.2.11" to fp))
        val (c, _) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787&u=https://192.0.2.11:8787")
        assertIs<PairOutcome.Paired>(c.connect())
        assertEquals(listOf("https://192.0.2.10:8787", "https://192.0.2.11:8787"), store.bookNow.value.routes.map { it.url })
        assertEquals("https://192.0.2.11:8787", store.bookNow.value.activeUrl)
    }

    @Test
    fun `pairing replaces the old server's routes and token`() = runTest {
        val old = RouteBook().add("old", "https://192.0.2.50:8787", 1)
        val store = Store(token = "old-token", book = old)
        val d = Daemons(mapOf("192.0.2.10" to fp))
        val (c, _) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787", serverConfigured = true)
        c.replace()
        assertIs<PairOutcome.Paired>(c.connect())
        assertEquals(listOf("https://192.0.2.10:8787"), store.bookNow.value.routes.map { it.url })
        assertEquals(token, store.tokenNow.value)
    }

    // ------------------------------------------------------- the confirm

    @Test
    fun `an offer never redeems on its own`() = runTest {
        val store = Store()
        val d = Daemons(mapOf("192.0.2.10" to fp))
        val (c, _) = controller(store, d)
        assertNull(c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787"))
        assertEquals(PairStage.CONFIRM, c.offer.value?.stage)
        assertTrue(d.written.isEmpty() && d.probes.isEmpty())
        assertTrue(store.writes.isEmpty())
    }

    @Test
    fun `with a server configured the offer asks to replace first, and Connect does nothing until it is answered`() = runTest {
        val old = RouteBook().add("old", "https://192.0.2.50:8787", 1)
        val store = Store(token = "old-token", book = old, pins = TlsPins().withPin("old-token", otherFp).encode())
        val d = Daemons(mapOf("192.0.2.10" to fp))
        val (c, _) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787", serverConfigured = true)
        assertEquals(PairStage.REPLACE, c.offer.value?.stage)
        assertNull(c.connect(), "Connect before the replace question is answered does nothing")
        assertTrue(d.written.isEmpty())
    }

    @Test
    fun `Cancel at the replace question leaves settings byte-identical`() = runTest {
        val old = RouteBook().add("old", "https://192.0.2.50:8787", 1)
        val store = Store(token = "old-token", book = old, pins = TlsPins().withPin("old-token", otherFp).encode())
        val before = store.snapshot()
        val d = Daemons(mapOf("192.0.2.10" to fp))
        val (c, _) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787", serverConfigured = true)
        c.cancel()
        assertNull(c.offer.value)
        assertNull(c.connect(), "nothing left to connect")
        assertEquals(before, store.snapshot())
        assertTrue(store.writes.isEmpty(), "settings written: ${store.writes}")
        assertTrue(d.written.isEmpty() && d.probes.isEmpty())
    }

    @Test
    fun `Cancel at the confirm card leaves settings byte-identical`() = runTest {
        val old = RouteBook().add("old", "https://192.0.2.50:8787", 1)
        val store = Store(token = "old-token", book = old)
        val before = store.snapshot()
        val d = Daemons(mapOf("192.0.2.10" to fp))
        val (c, _) = controller(store, d)
        c.offerText("huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787", serverConfigured = true)
        c.replace()
        c.cancel()
        assertEquals(before, store.snapshot())
        assertTrue(store.writes.isEmpty())
    }

    @Test
    fun `text that is not a link is refused with a sentence and no offer`() = runTest {
        val (c, _) = controller(Store(), Daemons(emptyMap()))
        val why = c.offerText("https://example.net/some/page")
        assertNotNull(why)
        assertEquals(PairWords.NOT_A_LINK, why)
        assertNull(c.offer.value)
        assertEquals(PairWords.UPDATE, c.offerText("huginn://pair?v=2&c=$code&fp=$fp&u=https://192.0.2.10:8787"))
    }

    @Test
    fun `the paired outcome never prints its token`() {
        val p = PairOutcome.Paired(token = token, fp = fp, route = "https://192.0.2.10:8787")
        assertFalse(token in p.toString(), p.toString())
    }

    // ------------------------------------------------------------ the link

    @Test
    fun `an http route in a link is refused by the parser`() {
        val got = PairLink.parse("huginn://pair?v=1&c=$code&fp=$fp&u=http://192.0.2.10:8787")
        assertEquals(PairLink.Error.ROUTE_SCHEME, (got as PairLink.Parsed.Refused).error)
    }

    @Test
    fun `a route spelled twice is stored once, normalised`() {
        val l = link("https://h.example.com:443/", "https://h.example.com:443")
        assertEquals(listOf("https://h.example.com:443/", "https://h.example.com:443"), l.urls)
        assertEquals(listOf("https://h.example.com:443"), l.routes)
        val book = PairController.bookFor(l, l.routes.first(), 1L)
        assertEquals(listOf("https://h.example.com:443"), book.routes.map { it.url })
    }

    @Test
    fun `a link is case-exact and refuses a fragment`() {
        val ok = "huginn://pair?v=1&c=$code&fp=$fp&u=https://192.0.2.10:8787"
        assertIs<PairLink.Parsed.Ok>(PairLink.parse(ok))
        assertIs<PairLink.Parsed.Refused>(PairLink.parse(ok.uppercase()))
        assertIs<PairLink.Parsed.Refused>(PairLink.parse("$ok#x"))
        assertIs<PairLink.Parsed.Refused>(PairLink.parse(ok.replace(fp, fp.uppercase())))
    }

    @Test
    fun `the confirm card's short forms`() {
        val l = link("https://192.0.2.10:8787", "https://huginn.example.net")
        assertEquals("0123 4567", l.fpShort)
        assertEquals("0123-4567-89AB-CDEF-GHJK-MNPQ", l.groupedCode)
        assertEquals(listOf("192.0.2.10:8787", "huginn.example.net"), l.hosts)
        assertFalse(code in l.toString(), "a link's toString must not print the code")
    }
}

/** Throws on everything [PairRedeemTest.Store] does not override. */
private object NoSettings : HuginnSettings {
    private fun no(): Nothing = error("not used by pairing")
    override val baseUrl: Flow<String> get() = no()
    override val token: Flow<String> get() = no()
    override val routeBook: Flow<RouteBook> get() = no()
    override suspend fun setToken(value: String) = no()
    override suspend fun setRouteBook(value: RouteBook) = no()
    override suspend fun clientId(): String = no()
    override val fontScale: Flow<Float> get() = no()
    override suspend fun setFontScale(value: Float) = no()
    override val notifyEnabled: Flow<Boolean> get() = no()
    override suspend fun setNotifyEnabled(value: Boolean) = no()
    override val watchEnabled: Flow<Boolean> get() = no()
    override suspend fun setWatchEnabled(value: Boolean) = no()
    override val watchSeeded: Flow<Boolean> get() = no()
    override suspend fun setWatchSeeded(value: Boolean) = no()
    override val notifiedSessions: Flow<Set<String>> get() = no()
    override suspend fun setNotifiedSessions(value: Set<String>) = no()
    override val runningChats: Flow<Set<String>> get() = no()
    override suspend fun setRunningChats(value: Set<String>) = no()
    override val chatRuns: Flow<Map<String, Long>> get() = no()
    override suspend fun setChatRuns(value: Map<String, Long>) = no()
    override val drafts: Flow<Map<String, String>> get() = no()
    override suspend fun setDrafts(value: Map<String, String>) = no()
    override val lastContactAt: Flow<Long> get() = no()
    override val lastAlarmAt: Flow<Long> get() = no()
    override val lastWatchError: Flow<String> get() = no()
    override val lastWatchErrorAt: Flow<Long> get() = no()
    override suspend fun noteContact(atMs: Long) = no()
    override suspend fun noteAlarm(atMs: Long) = no()
    override suspend fun noteWatchError(message: String, atMs: Long) = no()
}
