package com.silencelen.huginn.data

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * ⚠⚠ WHAT CHANGES SOMETHING GOES TO HUGINN ONCE (#84): a message, an answer, a new session, an end, an upload, a screen's frame.
 *
 * OkHttp sends a request again by itself when its connection breaks (`retryOnConnectionFailure`, its default), after the server has
 * read all of it, too: the same message twice in a session, and nobody hears of it. It never does that for a ONE-SHOT body, nor
 * follows a 408, a 503 or a redirect up with one, so every request but a read is handed on with one. For a read nothing changes.
 *
 * What is still recovered for both is a connection that could not be MADE: the next address of a name that has several, where nothing
 * of the request has left. And where none could be made, the failure says so: [NeverLeftException], unless its own type does
 * already ([neverLeft]). A TLS handshake that broke off looks like a request that broke off otherwise.
 *
 * The caller decides what a break means: [HuginnClient] says that it is not known whether it arrived, and a lost frame is
 * `Retry(slow)`, re-encoded smaller.
 */
object SentOnce {
    /** Whether [failure] is of a kind that only comes before a request has left. */
    fun neverLeft(failure: Throwable): Boolean =
        failure is NeverLeftException || failure is ConnectException || failure is UnknownHostException ||
            failure is SSLHandshakeException || failure is SSLPeerUnverifiedException

    fun OkHttpClient.Builder.changesGoOnce(): OkHttpClient.Builder = addInterceptor(Once).addNetworkInterceptor(Leaves)

    private class Left { @Volatile var left = false }

    internal object Once : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            if (req.method == "GET" || req.method == "HEAD") return chain.proceed(req)
            val body = req.body ?: ByteArray(0).toRequestBody()
            val of = Left()
            val once = req.newBuilder().method(req.method, if (body.isOneShot()) body else OneShot(body)).tag(Left::class.java, of).build()
            try {
                return chain.proceed(once)
            } catch (e: IOException) {
                // A connection that was not made in time is told from an answer that was late by its words (Ktor does so, too).
                val known = neverLeft(e) || (e is SocketTimeoutException && "connect" in e.message.orEmpty().lowercase())
                throw if (of.left || known) e else NeverLeftException(e.message, e)
            }
        }
    }

    /** Runs only when a connection is up, and before a byte of the request is written to it. */
    internal object Leaves : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            chain.request().tag(Left::class.java)?.left = true
            return chain.proceed(chain.request())
        }
    }

    private class OneShot(private val body: RequestBody) : RequestBody() {
        override fun contentType(): MediaType? = body.contentType()
        override fun contentLength(): Long = body.contentLength()
        override fun isOneShot(): Boolean = true
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }
}
