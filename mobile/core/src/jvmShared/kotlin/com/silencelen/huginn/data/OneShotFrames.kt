package com.silencelen.huginn.data

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * A SCREEN FRAME (`POST …/v1/shares/<id>/frames`) is never sent again by OkHttp
 * itself. Every other route is left exactly as it was.
 *
 * With `retryOnConnectionFailure` (OkHttp's default, which the phone's direct
 * path to appd keeps for every other call), a request whose pooled connection
 * reset mid-body goes up again on a fresh connection before the caller hears
 * anything. For a frame that is the same full-size frame again on the link that
 * just failed, and the capture never learns to make the next one smaller: a
 * reset is `Retry(slow)` in [HuginnClient.sendShareFrame] (wait, re-encode
 * smaller, retry), as it is through huginn core.
 *
 * OkHttp never sends a ONE-SHOT body twice (and never follows a 408 up for
 * one), so this application interceptor hands the frame's body on as one-shot.
 * Only a failure to CONNECT is still recovered for it: a route that could not
 * be reached, where nothing of the request left (and, on HTTP/2, a connection
 * that had already shut down before the request's stream opened). Every failure
 * on a connection that was made, a stale pooled one too, even before the first
 * byte of the body, reaches [HuginnClient.sendShareFrame] as it is.
 */
object OneShotFrames : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val body = req.body
        if (body == null || body.isOneShot() || !HandBack408.isFrameUpload(req)) return chain.proceed(req)
        return chain.proceed(req.newBuilder().method(req.method, Once(body)).build())
    }

    private class Once(private val body: RequestBody) : RequestBody() {
        override fun contentType(): MediaType? = body.contentType()
        override fun contentLength(): Long = body.contentLength()
        override fun isOneShot(): Boolean = true
        override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
    }
}
