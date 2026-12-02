package com.silencelen.huginn.data

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Hands appd's 408 on a SCREEN FRAME (`POST …/v1/shares/<id>/frames`) back to
 * the caller instead of letting OkHttp send the frame again by itself. Every
 * other route is left exactly as it was: its 408 goes through OkHttp as before.
 *
 * OkHttp re-sends a request answered 408, body and all, once, before the
 * caller sees anything. appd's 408 on a frame is its cut of a slow upload, and
 * it means "send it again SMALLER": re-sent as it was, the same full-size frame
 * went up a second time on the link that was too slow for it, and the capture
 * never learned to shrink (ViaCoreTest shows it through huginn core). OkHttp
 * does not follow a 408 up when it carries a Retry-After above zero, so this
 * network interceptor sets one on a frame's 408 that has none. Nothing reads
 * Retry-After from a 408 here, and a connection that fails before any answer
 * is still recovered by OkHttp as before.
 *
 * The route is matched on the path's last four segments, so it holds under any
 * base path: appd's own, and huginn core's `/appd/…` proxy.
 *
 * In both OkHttp transports: [OkHttpDaemonTransport] and the desktop's
 * transport through huginn core.
 */
object HandBack408 : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val r = chain.proceed(chain.request())
        if (r.code != 408 || !isFrameUpload(chain.request())) return r
        if ((r.header("Retry-After")?.trim()?.toIntOrNull() ?: 0) > 0) return r
        return r.newBuilder().header("Retry-After", "1").build()
    }

    /** `POST …/v1/shares/<id>/frames`: a screen frame's upload, the one route whose 408 is handed back. */
    internal fun isFrameUpload(request: Request): Boolean = request.method == "POST" && isFramesPath(request.url)

    private fun isFramesPath(url: HttpUrl): Boolean {
        val p = url.pathSegments
        val n = p.size
        return n >= 4 && p[n - 4] == "v1" && p[n - 3] == "shares" && p[n - 2].isNotEmpty() && p[n - 1] == "frames"
    }
}
