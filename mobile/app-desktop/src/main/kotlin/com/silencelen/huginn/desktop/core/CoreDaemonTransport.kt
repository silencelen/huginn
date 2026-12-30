package com.silencelen.huginn.desktop.core

import com.silencelen.huginn.data.DaemonTransport
import com.silencelen.huginn.data.HandBack408
import com.silencelen.huginn.data.TlsProbeReply
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.engine.okhttp.OkHttpConfig
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.Proxy
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Everything this app asks huginn goes THROUGH huginn core (owner decision
 * 2026-10-16, docs/design/desktop-via-core.md): `HuginnClient` keeps every call it
 * makes, and this transport carries them to the core's `/appd/…` proxy over the
 * core's AF_UNIX socket instead of to appd over TLS.
 *
 * So this app holds no token and pins no certificate. The core adds its own
 * token on its own proven, pinned link, picks the address from its route book
 * and answers with appd's status, headers and body as appd sent them. The
 * socket admits only this user (the core checks the peer per connection).
 *
 * The base URL is [APPD_BASE]: plain http to a loopback name, so
 * `HuginnClient`'s pinning step (https only) never engages, and its host is
 * never dialled: [CoreSocketFactory] connects every socket to the core.
 */
internal class CoreDaemonTransport(
    private val socket: Path,
    private val configure: OkHttpConfig.() -> Unit = {},
) : DaemonTransport {

    companion object {
        /** What `HuginnClient` is pointed at while this transport carries it. */
        const val APPD_BASE = "http://127.0.0.1/appd"

        /** Numbers a request; the core puts the same number on its answer ([InStep]). */
        const val ASK = "X-Huginn-Ask"
    }

    // Its own: OkHttp's shared one tells two sockets apart by host and port, and here every one of them is 127.0.0.1.
    private val pool = ConnectionPool()

    // One for all engines of this client, as the pool is: a chat's stream takes a connection that another engine has made.
    private val sockets = CoreSocketFactory(socket)

    override fun brokeOff(failure: Throwable): Boolean = failure is IOException && failure !is ConnectException

    override fun forgetConnections() = pool.evictAll()

    /**
     * ⚠⚠ AN ANSWER IS TAKEN ONLY BY THE REQUEST IT BELONGS TO (#84).
     *
     * HTTP/1.1 tells requests on one connection apart by their order alone. OkHttp calls a pooled connection healthy when bytes wait on
     * it, so one answer too many puts it out of step for as long as it is in use: every request on it gets the answer to the one
     * before, whole and well-formed. The app then said "that address answered, but not like huginn does" now and then, in every
     * session, and sends failed, until it was started again. A core before 2.25.0 names no number, and nothing is checked.
     *
     * And nothing that changes something goes out twice: OkHttp repeats a request answered 408, or 503 with nothing to wait for, body
     * and all, unless the answer says to wait.
     */
    private inner class InStep : Interceptor {
        private val asked = AtomicLong()

        override fun intercept(chain: Interceptor.Chain): Response {
            val n = asked.incrementAndGet().toString()
            val r = chain.proceed(chain.request().newBuilder().header(ASK, n).build())
            val of = r.header(ASK)
            if (of != null && of != n) {
                chain.connection()?.socket()?.close()
                pool.evictAll()
                throw IOException("huginn core's answer belongs to another request")
            }
            if (chain.request().method == "GET" || (r.code != 408 && r.code != 503)) return r
            return r.newBuilder().header("Retry-After", "1").build()
        }
    }

    /** One connection that broke says nothing good of the others: they lead to the same core. */
    private inner class Drops : EventListener() {
        override fun callFailed(call: Call, ioe: IOException) {
            if (!call.isCanceled()) pool.evictAll()
        }
    }

    override fun engine(pins: () -> Collection<String>): HttpClientEngine = OkHttp.create {
        configure()
        // A screen frame's 408 (appd's "send it again smaller") reaches HuginnClient, never OkHttp's own re-send.
        addNetworkInterceptor(HandBack408)
        addNetworkInterceptor(InStep())
        config {
            connectionPool(pool)
            eventListener(Drops())
            // By itself OkHttp sends a request again when its connection breaks, a message included. HuginnClient does that for reads.
            retryOnConnectionFailure(false)
            // What waited here while the core was started again leads nowhere, and of a change that goes out on it nobody could say
            // whether it arrived.
            addInterceptor { if (it.request().method != "GET" && sockets.hungUp()) pool.evictAll(); it.proceed(it.request()) }
            socketFactory(sockets)
            dns { listOf(InetAddress.getLoopbackAddress()) } // the host name is never resolved
            proxy(Proxy.NO_PROXY)
            addInterceptor {
                try {
                    it.proceed(it.request().newBuilder().header("X-Huginn-Core-Proto", CoreClient.PROTO).build())
                } catch (e: ConnectException) {
                    throw CoreClient.Away(e)
                }
            }
        }
    }

    /**
     * There is nothing for this app to probe: the core proves huginn's
     * certificate itself. Nothing calls this on this transport (the setup and
     * route screens are the core's while it carries the app); a caller that did
     * gets a plain refusal rather than a silent pass.
     */
    override suspend fun probe(url: String, timeoutMs: Long): TlsProbeReply =
        throw IOException("huginn core holds the link to huginn; this app does not probe it directly")

    override fun unpinnedLeaf(failure: Throwable): String? = null
}
