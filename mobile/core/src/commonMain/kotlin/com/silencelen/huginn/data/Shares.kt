package com.silencelen.huginn.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/*
 * Screen shares (docs/reference/api.md "Screen shares", docs/design/screen-share.md).
 *
 * A session asks to see the person's screen; the person accepts on one client;
 * frames come up from that client until the share ends. See only.
 *
 * ⚠⚠ A CLIENT CAPTURES ONLY FROM ITS OWN ACTION: its own Accept on the card, or
 * its own "Share screen" tap. Never because the digest shows a share accepted
 * for its id: any token holder can send any `X-Huginn-Client`, so "accepted by
 * you" on the wire is not the person's consent on this device.
 */

/** The client a share is bound to (the first Accept, or a "Share screen" tap). */
@Serializable
data class ShareClient(val id: String = "", val kind: String? = null, val name: String? = null)

/** The newest frame a share took. Times are ms. */
@Serializable
data class ShareFrameInfo(
    val seq: Long = 0,
    val at: Long = 0,
    val w: Int = 0,
    val h: Int = 0,
    val mime: String = "",
    val bytes: Long = 0,
)

/** One share, as `GET /v1/shares` and the watch digest's `shares` carry it. */
@Serializable
data class Share(
    val id: String = "",
    val session: String = "",
    val requestedAt: Long = 0,
    /** `screenshot` (one frame) or `watch`. */
    val kind: String = "",
    /** The SESSION's words, never huginn's: show through [Shares.reasonLine]. */
    val reason: String = "",
    /** offered, accepted, live, ended, declined or expired. */
    val state: String = "",
    val client: ShareClient? = null,
    val target: String? = null,
    val lastFrame: ShareFrameInfo? = null,
    val endedAt: Long? = null,
    val endedBy: String? = null,
) {
    /** Accepted or live: frames may come up (from the bound client only). */
    val capturing: Boolean get() = state == "accepted" || state == "live"

    fun boundTo(clientId: String): Boolean = clientId.isNotBlank() && client?.id == clientId
}

@Serializable
internal data class ShareList(val shares: List<Share> = emptyList())

@Serializable
internal data class ShareEnvelope(val share: Share = Share())

/** The wire's numbers and the words every client shows. */
object Shares {
    /** The daemon's cap on a frame's long edge. */
    const val LONG_EDGE: Int = 1568

    /** The daemon's cap on a frame: 1.5 MiB. */
    const val MAX_BYTES: Int = 1536 * 1024

    /** How often a watch looks at the screen. */
    const val LOOK_MS: Long = 1_000

    /**
     * Never two frames closer than this, counted from the END of the previous
     * upload: the daemon takes one per 2.5 s from the end of the last body.
     */
    const val GAP_MS: Long = 3_000

    /** The bound on the one stop a capture that cannot go on makes. */
    const val STOP_MS: Long = 2_000

    /** JPEG quality of a frame. */
    const val QUALITY: Float = 0.8f

    /** The reason of a share the person started themselves ("Share screen"). */
    const val OWN_REASON: String = "started by you"

    /** Why a Wayland desktop cannot share (until the portal piece). */
    const val WAYLAND_REFUSAL: String = "screen sharing from this desktop needs X11 or Windows for now"

    private const val REASON_MAX = 200

    /** How many times a frame may be made smaller after slow uploads. */
    const val MAX_SHRINK: Int = 3

    /**
     * A frame made smaller grows back one step after this many uploads IN A ROW
     * are accepted (201) at its size; any other answer starts the count again.
     */
    const val GROW_AFTER: Int = 3

    /** The long edge after [shrink] slow uploads: three quarters each time. */
    fun longEdgeFor(shrink: Int): Int {
        var edge = LONG_EDGE
        repeat(shrink.coerceIn(0, MAX_SHRINK)) { edge = edge * 3 / 4 }
        return edge
    }

    /**
     * A session's words, safe to draw as one plain line: line breaks and tabs
     * become spaces, every other control, format (bidi, zero-width) and
     * private-use character goes, a base character keeps at most two combining
     * marks (a stack of them grows out of its line), runs of spaces become one,
     * at most 200 characters. The daemon cleans the reason too; this is the
     * client's own guard, so an older or foreign daemon cannot steer the card.
     * Used for the reason and for the session's name alike.
     *
     * Marks are told by their code point's Unicode category ([codePointKind]),
     * in EVERY plane: Musical Symbols, Glagolitic Supplement and Adlam hold
     * marks outside the BMP. A character that draws nothing (a control, a
     * format or a private-use character) is dropped and never starts a new
     * count, so it cannot be slipped between marks to stack more of them on
     * one base; every other character, of any plane, is a base of its own.
     *
     * Marks are counted on the canonical decomposition ([nfd]), because a
     * precomposed letter carries its own: U+01D8 is u with a diaeresis and an
     * acute, so it takes no more marks at all. The words come back composed
     * ([nfc]): real words keep their accents (U+00E9, U+00F1, U+00FC, and
     * Vietnamese U+1EC7 with its two), and the 200 characters are counted
     * composed.
     */
    fun words(raw: String): String {
        val text = nfd(raw)
        val out = StringBuilder()
        // Marks kept on the current base character.
        var marks = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            // One code point: a surrogate pair is read whole, a lone surrogate alone (and dropped).
            val pair = c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()
            val cp = if (pair) 0x10000 + ((c.code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00) else c.code
            val end = if (pair) i + 2 else i + 1
            when {
                c == '\n' || c == '\r' || c == '\t' || c == '\u2028' || c == '\u2029' || c == '\u0085' -> {
                    out.append(' ')
                    marks = 0
                }
                // Tag characters and the supplementary private-use planes are invisible ink,
                // whatever a platform's own tables say.
                cp in 0xE0000..0xE007F || cp >= 0xF0000 -> Unit
                else -> when (codePointKind(cp)) {
                    CodePointKind.DROPPED -> Unit
                    CodePointKind.MARK -> if (marks < MARKS_PER_BASE) {
                        out.appendRange(text, i, end)
                        marks++
                    }
                    CodePointKind.BASE -> {
                        out.appendRange(text, i, end)
                        marks = 0
                    }
                }
            }
            i = end
        }
        val one = nfc(out.toString()).replace(SPACES, " ").trim()
        if (one.length <= REASON_MAX) return one
        val cut = if (one[REASON_MAX - 1].isHighSurrogate()) REASON_MAX - 1 else REASON_MAX
        return one.substring(0, cut).trimEnd()
    }

    private val SPACES = Regex("\\s+")

    /** Enough for real words (Vietnamese puts two on one letter), never a tower. */
    private const val MARKS_PER_BASE = 2

    /** The card's title: who asks. */
    fun cardTitle(session: String): String = "${words(session)} wants to see your screen"

    /** The reason as a labelled line of the session's words, never inside quote marks. */
    fun reasonLine(reason: String): String = "Its reason: " + words(reason).ifEmpty { "(none given)" }

    /** The banner's line for [share], seen from the client [me]. */
    fun bannerLine(share: Share, me: String): String {
        val session = words(share.session)
        if (share.client == null || share.boundTo(me)) return "Sharing your screen with $session"
        val from = share.client.name?.let(::words)?.takeIf { it.isNotEmpty() } ?: "another device"
        return "Sharing a screen with $session, from $from"
    }

    /** The cards: shares waiting for an answer. Null (an older daemon) is none. */
    fun offers(shares: List<Share>?): List<Share> = shares.orEmpty().filter { it.state == "offered" }

    /** The banners: shares whose frames may come up, from any client; each has a Stop. */
    fun banners(shares: List<Share>?): List<Share> = shares.orEmpty().filter { it.capturing }

    /** FNV-1a, 64 bit: the offset basis 0xcbf29ce484222325 and the prime. */
    private const val FNV_BASIS = -0x340d631b7bdddcdbL
    private const val FNV_PRIME = 0x100000001b3L

    /**
     * Whether the screen changed: a 64-bit hash of EVERY pixel of a
     * [width]x[height] frame of ARGB pixels in [argb], exactly, row y starting at
     * `offset + y * stride` (the padding after a row is never read). Both clients
     * hash every look with it; the phone's PlaneHash folds its RGBA plane into the
     * same hash with [hashStart] and [hashPixels], so the same pixels give the
     * same hash on either. (The name is older than this hash: it was once taken of
     * a small thumbnail, which missed changes. There is no thumbnail any more.)
     *
     * FNV-1a over the frame's size, then over each pixel's colour in turn:
     * - an identical screen keeps its hash: nothing but the pixels and the size
     *   goes in;
     * - any ONE changed pixel always changes it: for a given hash each step gives
     *   a different result for a different colour, and every later step is a
     *   bijection, so one difference can never cancel out;
     * - several changed pixels leave it as it was only through a chance collision
     *   of a 64-bit hash; two pixels side by side in a row that both change never
     *   do. Ink that moves inside a small area ("12" becomes "21", a clock 12:21
     *   becomes 12:12) and a colour turning into another of the same grey are
     *   changes like any other.
     *
     * The colour is the low 24 bits (R, G, B). Alpha is left out: a screen is
     * opaque, the top byte of an int-RGB raster is not defined, and the JPEG sent
     * has none.
     */
    fun thumbHash(argb: IntArray, width: Int, height: Int, offset: Int = 0, stride: Int = width): Long {
        var hash = hashStart(width, height)
        if (width > 0) for (y in 0 until height) hash = hashPixels(hash, argb, offset + y * stride, width)
        return hash
    }

    /** [thumbHash]'s start for a [width]x[height] frame: the size is part of the hash (a turned frame is a change). */
    fun hashStart(width: Int, height: Int): Long = (((FNV_BASIS xor width.toLong()) * FNV_PRIME) xor height.toLong()) * FNV_PRIME

    /** [hash] with the [count] pixels of [argb] from [from] folded in, in order, by their colour (the low 24 bits). */
    fun hashPixels(hash: Long, argb: IntArray, from: Int, count: Int): Long {
        var h = hash
        for (i in from until from + count) h = (h xor (argb[i] and 0xFFFFFF).toLong()) * FNV_PRIME
        return h
    }
}

/** What the capture loop knows about its share right now. */
enum class ShareGate {
    /** Open and bound to this client: a look may be taken. */
    OPEN,

    /** Ended, declined, expired, or bound to another client: stop for good. */
    CLOSED,

    /** Cannot be confirmed (the link is down): pause, look at nothing. */
    UNKNOWN,
}

/** A frame ready to send: [bytes] is the whole image, [width]x[height] its own size. */
class EncodedFrame(val bytes: ByteArray, val mime: String, val width: Int, val height: Int)

/** One look at the screen. */
interface ScreenLook {
    /** The 64-bit hash of every pixel ([Shares.thumbHash]): equal means "the screen did not change". */
    val thumbHash: Long

    /** When the look was taken, wall-clock ms (the frame's `X-Huginn-Share-At`). */
    val at: Long

    /** The frame: long edge at most [longEdge], at most [maxBytes]; null when it cannot be made to fit. */
    fun encode(longEdge: Int, maxBytes: Int): EncodedFrame?
}

/** Reads the screen. Called ONLY by [ShareCapture], only while its share is [ShareGate.OPEN]. */
fun interface ScreenGrabber {
    /**
     * A look; null when there is nothing to read now (no change, a pause: look
     * again later); [ENDED] once what it reads has ended for good (Android's
     * projection stopped), which is not "no change": the capture ends.
     */
    suspend fun look(): ScreenLook?

    companion object {
        /** A grabber's answer once its screen source has ended for good: [ShareCapture] ends with [ShareCapture.End.ENDED]. */
        val ENDED: ScreenLook = object : ScreenLook {
            override val thumbHash: Long = 0
            override val at: Long = 0
            override fun encode(longEdge: Int, maxBytes: Int): EncodedFrame? = null
        }
    }
}

/** How one frame upload went. */
sealed interface FrameSend {
    data object Sent : FrameSend

    /** 408 (slow: the next frame goes smaller) or 429 (busy, or too soon). Nothing but this frame is lost. */
    data class Retry(val slow: Boolean) : FrameSend

    /** 403, 404 or 409: the share takes no frames from this client. The capture ends. */
    data object Refused : FrameSend

    /** Anything else (the link, the core): look again later. */
    data class Failed(val message: String) : FrameSend
}

/** The daemon calls a capturing client makes. [HuginnClient] is the real one. */
interface ShareCalls {
    suspend fun shares(): List<Share>
    suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share
    suspend fun declineShare(id: String): Share

    /** The person's Stop. Never called for a client's own end (a screenshot's frame sent). */
    suspend fun stopShare(id: String): Share
    suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share
    suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend
}

/**
 * The capture loop of one share: look about once a second, send only a
 * CHANGED frame (by its hash of every pixel), never two closer than [gapMs] (from
 * the end of the previous upload), one frame for a screenshot, and nothing
 * while [gate] is not [ShareGate.OPEN].
 *
 * The gate is asked before EVERY look and again before every upload, so a share
 * that stops being open is never looked at again, whatever closed it. A
 * screenshot's loop ends after its one frame WITHOUT a stop call: a stop is the
 * person's, and it would withhold that frame from the session.
 *
 * A slow upload (408) makes the frames one step smaller ([Shares.longEdgeFor],
 * at most [Shares.MAX_SHRINK] steps); [Shares.GROW_AFTER] uploads accepted in
 * a row at a size grow them back one step, so the size never climbs faster
 * than that.
 *
 * ⚠ A CAPTURE THAT CANNOT GO ON ENDS ITS SHARE. An exception in a look or an
 * upload (Robot on a vanished device, a revoked MediaProjection) ends the loop,
 * is logged, and makes ONE stop call through [calls], bounded by
 * [Shares.STOP_MS]: the person did not press Stop, but a share nobody captures
 * must not stay open. It never escapes [run]. A cancellation (Stop, the share
 * closing, quit) is not a failure: it is rethrown, and whoever cancelled the
 * capture owns the stop.
 *
 * ⚠ AN ENDED SOURCE IS NOT "NO CHANGE". A grabber that answers
 * [ScreenGrabber.ENDED] (Android's projection stopped) ends the loop at once
 * with [End.ENDED] and no stop call here: whoever runs the capture decides what
 * that end means (on the phone, an end it did not make is the system's Stop,
 * which is the person's).
 */
class ShareCapture(
    private val kind: String,
    private val grabber: ScreenGrabber,
    private val gate: suspend () -> ShareGate,
    private val send: suspend (frame: EncodedFrame, seq: Long, at: Long) -> FrameSend,
    /** Monotonic ms, for the gap between sends. */
    private val clock: () -> Long,
    private val lookMs: Long = Shares.LOOK_MS,
    private val gapMs: Long = Shares.GAP_MS,
    /** The daemon calls this capture stops its share through when it cannot go on (null: no stop). */
    private val calls: ShareCalls? = null,
    private val shareId: String = "",
    /** Where a capture that cannot go on is written down. */
    private val log: (String) -> Unit = { println(it) },
) {
    /** How the loop ended. ENDED: its grabber's source ended for good ([ScreenGrabber.ENDED]). */
    enum class End { CLOSED, SHOT_SENT, FAILED, ENDED }

    suspend fun run(): End = try {
        loop()
    } catch (e: CancellationException) {
        // Our own cancellation is rethrown. One thrown from inside a look while
        // this capture is still wanted (a timeout in a grabber) is a failure.
        if (!currentCoroutineContext().isActive) throw e
        fail(e)
    } catch (e: Throwable) {
        fail(e)
    }

    private suspend fun fail(e: Throwable): End {
        log("[huginn] share $shareId: the capture cannot go on (${e::class.simpleName}: ${e.message}); it ends and the share is stopped")
        val c = calls ?: return End.FAILED
        try {
            if (withTimeoutOrNull(Shares.STOP_MS) { c.stopShare(shareId) } == null) {
                log("[huginn] share $shareId: no answer to its stop in ${Shares.STOP_MS} ms")
            }
        } catch (s: CancellationException) {
            throw s
        } catch (s: Throwable) {
            log("[huginn] share $shareId: its stop failed: ${s.message}")
        }
        return End.FAILED
    }

    private suspend fun loop(): End {
        var lastHash: Long? = null
        // When the previous upload RETURNED: appd's 2.5 s counts from the end of
        // the last body, so a gap counted from the start of a slow upload would
        // turn every other frame into a 429.
        var lastEnd: Long? = null
        var seq = 0L
        var shrink = 0
        // Uploads accepted in a row at this shrink level: GROW_AFTER of them grow the frame back one step.
        var accepted = 0
        while (true) {
            when (gate()) {
                ShareGate.CLOSED -> return End.CLOSED
                ShareGate.UNKNOWN -> { delay(lookMs); continue }
                ShareGate.OPEN -> Unit
            }
            val look = grabber.look()
            if (look === ScreenGrabber.ENDED) return End.ENDED
            val due = lastEnd.let { it == null || clock() - it >= gapMs }
            if (look != null && look.thumbHash != lastHash && due) {
                val frame = look.encode(Shares.longEdgeFor(shrink), Shares.MAX_BYTES)
                    ?.takeIf { it.bytes.size in 1..Shares.MAX_BYTES && maxOf(it.width, it.height) <= Shares.LONG_EDGE }
                val g = if (frame != null) gate() else ShareGate.UNKNOWN
                if (g == ShareGate.CLOSED) return End.CLOSED
                if (frame != null && g == ShareGate.OPEN) {
                    val r = send(frame, ++seq, look.at)
                    lastEnd = clock()
                    when (r) {
                        FrameSend.Sent -> {
                            lastHash = look.thumbHash
                            if (kind == "screenshot") return End.SHOT_SENT
                            if (shrink > 0 && ++accepted >= Shares.GROW_AFTER) {
                                shrink--
                                accepted = 0
                            }
                        }
                        is FrameSend.Retry -> {
                            accepted = 0
                            if (r.slow) shrink = (shrink + 1).coerceAtMost(Shares.MAX_SHRINK)
                        }
                        FrameSend.Refused -> return End.CLOSED
                        is FrameSend.Failed -> accepted = 0
                    }
                }
            }
            delay(lookMs)
        }
    }
}
