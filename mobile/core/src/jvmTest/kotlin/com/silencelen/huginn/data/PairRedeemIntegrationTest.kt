package com.silencelen.huginn.data

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The pairing redeem over REAL sockets: the production [OkHttpDaemonTransport]'s pinning
 * trust manager, seeded with nothing but the link's fingerprint, against a JDK HttpsServer
 * (same shape as [TlsTransportIntegrationTest]; nothing here leaves 127.0.0.1).
 */
class PairRedeemIntegrationTest {

    private val token = "q".repeat(43)
    private val code = "0123456789ABCDEFGHJKMNPQ"
    private val servers = mutableListOf<HttpsServer>()
    private val redeems = CopyOnWriteArrayList<String>()
    private val redeemAuth = CopyOnWriteArrayList<String>()

    @AfterTest
    fun stop() = servers.forEach { it.stop(0) }

    private class Cert(val ctx: SSLContext, val fp: String)

    private fun cert(name: String): Cert {
        val dir = Files.createTempDirectory("huginn-pair-test").toFile()
        val ks = File(dir, "$name.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").takeIf { it.exists() }?.path ?: "keytool"
        val p = ProcessBuilder(
            keytool, "-genkeypair", "-alias", name, "-keyalg", "EC", "-groupname", "secp256r1",
            "-dname", "CN=huginn-appd", "-validity", "3650", "-storetype", "PKCS12",
            "-keystore", ks.path, "-storepass", "changeit", "-keypass", "changeit",
        ).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "keytool failed: $out" }
        val store = KeyStore.getInstance("PKCS12").apply { ks.inputStream().use { load(it, "changeit".toCharArray()) } }
        val leaf = store.getCertificate(name) as X509Certificate
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, "changeit".toCharArray()) }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        dir.deleteRecursively()
        return Cert(ctx, MessageDigest.getInstance("SHA-256").digest(leaf.encoded).joinToString("") { "%02x".format(it) })
    }

    private fun HttpExchange.send(status: Int, body: String) {
        responseHeaders.add("Content-Type", "application/json")
        val bytes = body.toByteArray()
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    /** A daemon serving [cert] that hands out [token] for [code] and proves itself under it. */
    private fun daemon(cert: Cert): Int {
        val s = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.httpsConfigurator = HttpsConfigurator(cert.ctx)
        s.createContext("/v1/pair/redeem") { ex ->
            ex.requestHeaders.getFirst("Authorization")?.let { redeemAuth += it }
            redeems += ex.requestBody.readBytes().decodeToString()
            ex.send(200, """{"token":"$token","fp":"${cert.fp}"}""")
        }
        s.createContext("/v1/challenge") { ex ->
            val nonce = ex.requestURI.rawQuery.substringAfter("nonce=").substringBefore('&')
            ex.send(200, """{"proof":"legacy","version":"3.22.0","tls":{"v":1,"fp":"${cert.fp}","proof":"${DaemonTls.proof(token, nonce, cert.fp)}"}}""")
        }
        s.start()
        servers += s
        return s.address.port
    }

    private fun link(fp: String, port: Int): PairLink =
        (PairLink.parse("huginn://pair?v=1&c=$code&fp=$fp&u=https%3A%2F%2F127.0.0.1%3A$port") as PairLink.Parsed.Ok).link

    @Test
    fun `a server with another certificate never receives the code`() = runBlocking {
        val real = cert("real")
        val other = cert("other")
        val port = daemon(other)
        val out = PairRedeemer(OkHttpDaemonTransport()).redeem(link(real.fp, port))
        assertIs<PairOutcome.Failed>(out)
        assertEquals(PairOutcome.Reason.MISMATCH, out.reason)
        assertEquals(PairWords.MISMATCH, out.message)
        assertTrue(redeems.isEmpty(), "the redeem body reached a server the link did not name: $redeems")
    }

    @Test
    fun `the link's own server is redeemed without a bearer and then proved`() = runBlocking {
        val real = cert("real")
        val port = daemon(real)
        val out = PairRedeemer(OkHttpDaemonTransport()).redeem(link(real.fp, port))
        assertIs<PairOutcome.Paired>(out)
        assertEquals(token, out.token)
        assertEquals(real.fp, out.fp)
        assertEquals(listOf("""{"code":"$code"}"""), redeems.toList())
        assertTrue(redeemAuth.isEmpty(), "the redeem request carried a bearer: $redeemAuth")
    }
}
