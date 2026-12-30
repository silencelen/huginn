package com.silencelen.huginn.data

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * ─── REDEEMING A PAIRING CODE, PINNED TO THE LINK ───────────────────────────
 *
 * The phone holds no token yet, so the TLS proof (`docs/dev/protocol-tls.md`), which is keyed
 * on the token, cannot vouch for whoever answers. The link carries the daemon's certificate
 * fingerprint instead, and the redeem request goes over a connection that accepts the server's
 * certificate ONLY if its leaf hashes to that fingerprint — [DaemonTransport.engine] seeded with
 * nothing else. An interceptor must show its own certificate, so its handshake is refused before
 * a byte of the request (the code) is written.
 *
 * Then the token that came back is put through the ORDINARY proof on the same route, and only a
 * proof over the link's own fingerprint lets anything be stored ([PairController]).
 *
 * ⚠ NO Authorization HEADER, EVER, on the redeem request: it is built on a fresh client of its own,
 * not on [HuginnClient]'s bearer channel, and redirects are not followed.
 */
class PairRedeemer(
    private val transport: DaemonTransport = huginnTransport(),
    private val timeoutMs: Long = 10_000,
) {

    @Serializable
    private data class Answer(val token: String = "", val fp: String = "")

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Redeems [link]'s code: each route in the link's order until one answers. A route that
     * cannot be reached moves on to the next; a route that answers with the WRONG certificate
     * stops everything — the code is not offered to anyone else.
     */
    suspend fun redeem(link: PairLink): PairOutcome {
        val http = HttpClient(transport.engine { setOf(link.fp) }) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = timeoutMs
                socketTimeoutMillis = timeoutMs
                requestTimeoutMillis = timeoutMs
            }
        }
        // A route that broke off with the code on its way: the code works once, and may have been taken there.
        var lost = false
        try {
            for (route in link.routes) {
                // Every route is https by the parser; re-checked where the request leaves.
                if (!route.startsWith("https://")) continue
                val resp = try {
                    http.post("$route$REDEEM_PATH") {
                        setBody(TextContent("""{"code":"${link.code}"}""", ContentType.Application.Json))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (transport.unpinnedLeaf(e) != null) return PairOutcome.Failed(PairOutcome.Reason.MISMATCH, PairWords.MISMATCH)
                    if (transport.brokeOff(e)) lost = true
                    continue
                }
                val status = resp.status.value
                val body = runCatching { resp.bodyAsText() }.getOrDefault("")
                return when (status) {
                    200 -> {
                        val token = runCatching { json.decodeFromString<Answer>(body) }.getOrNull()?.token?.trim().orEmpty()
                        if (!plausibleToken(token)) PairOutcome.Failed(PairOutcome.Reason.REFUSED, PairWords.NOT_AN_ANSWER)
                        else prove(route, link, token)
                    }
                    404 -> if (lost) PairOutcome.Failed(PairOutcome.Reason.UNREACHABLE, PairWords.LOST_BEFORE_PROOF)
                    else PairOutcome.Failed(PairOutcome.Reason.EXPIRED, PairWords.EXPIRED)
                    429 -> PairOutcome.Failed(PairOutcome.Reason.RATE_LIMITED, PairWords.TOO_MANY)
                    else -> PairOutcome.Failed(PairOutcome.Reason.REFUSED, PairWords.refused(status))
                }
            }
            return PairOutcome.Failed(PairOutcome.Reason.UNREACHABLE, PairWords.UNREACHABLE)
        } finally {
            http.close()
        }
    }

    /**
     * The ordinary proof with the token the daemon just handed over: a fresh trust-anything
     * probe of `/v1/challenge` on [route], judged as an address where TLS is known to be.
     * Proven over [PairLink.fp] and nothing else.
     */
    private suspend fun prove(route: String, link: PairLink, token: String): PairOutcome {
        val nonce = DaemonChallenge.newNonce()
        val reply = try {
            transport.probe("$route${DaemonChallenge.PATH}?nonce=$nonce", timeoutMs)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return PairOutcome.Failed(PairOutcome.Reason.UNREACHABLE, PairWords.LOST_BEFORE_PROOF)
        }
        val v = DaemonTls.judge(
            token, nonce, reply.leafFp, reply.status, reply.body, reply.appdHeader, reply.notTls, tlsRequired = true,
        )
        return if (v is DaemonTls.Verdict.Proven && v.fp == link.fp) PairOutcome.Paired(token, v.fp, route)
        else PairOutcome.Failed(PairOutcome.Reason.INTERCEPTED, DaemonTls.INTERCEPTED)
    }

    /** A bearer is printable ASCII of sane length; anything else is not one. */
    private fun plausibleToken(t: String): Boolean = t.length in 16..512 && t.all { it in '!'..'~' }

    companion object {
        const val REDEEM_PATH: String = "/v1/pair/redeem"
    }
}

/** What one redeem came to. */
sealed interface PairOutcome {
    /** Redeemed and proved: [token] is the daemon's, behind [fp], reached on [route]. */
    class Paired(val token: String, val fp: String, val route: String) : PairOutcome {
        override fun toString(): String = "Paired(fp=$fp, route=$route)"
    }

    data class Failed(val reason: Reason, val message: String) : PairOutcome

    enum class Reason { MISMATCH, EXPIRED, RATE_LIMITED, UNREACHABLE, INTERCEPTED, REFUSED }
}

/** Every sentence pairing says, in one place. */
object PairWords {
    /** PAIR-CONTRACT phone rule 2, verbatim. */
    const val MISMATCH: String = "This address is not the server that made the code."
    const val EXPIRED: String = "This code has expired or was already used — make a new one"
    const val TOO_MANY: String = "Too many tries — wait a minute"
    const val UNREACHABLE: String =
        "Could not reach the server at any address in the code. Check that this phone is on the same " +
            "network or VPN as the server, then try again."
    const val LOST_BEFORE_PROOF: String =
        "The server stopped answering halfway. Make a new code and try again."
    const val NOT_AN_ANSWER: String = "The server gave an answer this app does not know. Make a new code and try again."
    fun refused(status: Int): String = "The server did not accept the code (HTTP $status). Make a new one."

    const val NOT_A_LINK: String = "That is not a Huginn pairing link. It has to start with huginn://pair"
    const val UPDATE: String = "Update Huginn to use this code"
    const val DAMAGED: String = "This pairing link is damaged. Make a new one."
    const val NOT_HTTPS: String = "This pairing link has an address without https. Make a new one."

    /** Why a parsed text cannot be offered. */
    fun refusal(error: PairLink.Error): String = when (error) {
        PairLink.Error.NOT_PAIR_LINK -> NOT_A_LINK
        PairLink.Error.VERSION -> UPDATE
        PairLink.Error.ROUTE_SCHEME -> NOT_HTTPS
        else -> DAMAGED
    }

    const val REPLACE_TITLE: String = "Replace your current server?"
    const val REPLACE_BODY: String =
        "This phone already has a server. Pairing replaces its addresses and token with the new server's."
    const val REPLACE: String = "Replace"
    fun confirmTitle(link: PairLink): String = "Connect to ${link.hosts.first()}?"
    const val CONNECT: String = "Connect"
    const val CANCEL: String = "Cancel"
    const val CONNECTING: String = "Connecting…"
    const val PAIRED: String = "Paired. This phone now talks to the new server."

    const val SCAN: String = "Scan QR code"
    const val PASTE: String = "Paste pairing link"
    const val PAIR_WITH_QR: String = "Pair with QR"
    const val PASTE_EMPTY: String = "The clipboard holds no Huginn pairing link — copy the link first"
    const val SCAN_NO_PLAY_SERVICES: String =
        "This phone has no Google Play services, so it cannot scan here — paste the pairing link instead."
    const val SCAN_DOWNLOADING: String =
        "The QR scanner is still being installed by Google Play services — try again in a minute, or paste the pairing link."
    const val SCAN_FAILED: String = "The QR scanner could not start — paste the pairing link instead."
}

/** Where a pairing offer stands. */
enum class PairStage {
    /** A server is configured already: "Replace your current server?" comes first. */
    REPLACE,

    /** The confirm card: host(s), fingerprint, Connect / Cancel. Nothing sent yet. */
    CONFIRM,
    WORKING,
    FAILED,
    PAIRED,
}

data class PairOffer(val link: PairLink, val stage: PairStage, val message: String? = null)

/**
 * A pairing link from a scan, a paste or a `huginn://pair` deep link, carried to the confirm
 * card and — only when the person taps Connect — redeemed and stored.
 *
 * ⚠ AN OFFER NEVER REDEEMS ON ITS OWN. A deep link can come from any app; it lands here as
 * [PairStage.CONFIRM] (or [PairStage.REPLACE] over an existing server) and nothing is sent
 * until [connect]. [cancel] at any stage writes nothing.
 *
 * ⚠ NOTHING IS STORED UNTIL THE PROOF HAS PASSED ([PairRedeemer]): then the pin, all the
 * link's routes in its order (the one that answered made active) and the token, in that order.
 */
class PairController(
    private val settings: HuginnSettings,
    private val pins: PinBook = PinBook.process,
    private val redeemer: PairRedeemer = PairRedeemer(),
    private val now: () -> Long,
) {
    private val _offer = MutableStateFlow<PairOffer?>(null)
    val offer: StateFlow<PairOffer?> = _offer.asStateFlow()

    /**
     * Offers [text] if it is a pairing link; otherwise the sentence saying why not (and the
     * current offer, if any, is left alone).
     */
    fun offerText(text: String, serverConfigured: Boolean = false): String? =
        when (val p = PairLink.parse(text)) {
            is PairLink.Parsed.Refused -> PairWords.refusal(p.error)
            is PairLink.Parsed.Ok -> { offer(p.link, serverConfigured); null }
        }

    fun offer(link: PairLink, serverConfigured: Boolean) {
        _offer.value = PairOffer(link, if (serverConfigured) PairStage.REPLACE else PairStage.CONFIRM)
    }

    /** "Replace" answered: on to the confirm card. */
    fun replace() {
        _offer.value?.takeIf { it.stage == PairStage.REPLACE }?.let { _offer.value = it.copy(stage = PairStage.CONFIRM) }
    }

    /** Cancel, or close after the outcome. Writes nothing. */
    fun cancel() {
        if (_offer.value?.stage != PairStage.WORKING) _offer.value = null
    }

    /**
     * Connect tapped: redeems, proves and stores. Null — and nothing sent — unless the offer
     * is on the confirm card (or showing a failure, to try again).
     */
    suspend fun connect(): PairOutcome? {
        val o = _offer.value ?: return null
        if (o.stage != PairStage.CONFIRM && o.stage != PairStage.FAILED) return null
        _offer.value = o.copy(stage = PairStage.WORKING, message = null)
        val out = try {
            redeemer.redeem(o.link)
        } catch (e: CancellationException) {
            _offer.value = o
            throw e
        }
        when (out) {
            is PairOutcome.Failed -> _offer.value = o.copy(stage = PairStage.FAILED, message = out.message)
            is PairOutcome.Paired -> {
                save(o.link, out)
                _offer.value = o.copy(stage = PairStage.PAIRED, message = PairWords.PAIRED)
            }
        }
        return out
    }

    private suspend fun save(link: PairLink, paired: PairOutcome.Paired) {
        pins.add(paired.token, paired.fp)
        settings.setRouteBook(bookFor(link, paired.route, now()))
        settings.setToken(paired.token)
    }

    companion object {
        /**
         * The route book for a paired server: every route in [link], in its order, with
         * [active] (the one that answered) in use. The old server's routes are not kept —
         * they reach a server this phone no longer holds a token for.
         */
        fun bookFor(link: PairLink, active: String, nowMs: Long): RouteBook {
            var book = RouteBook()
            for (r in link.routes) book = book.add("", r, nowMs)
            val id = book.routes.firstOrNull { it.url == RouteGuard.normalize(active) }?.id
            return if (id != null) book.activate(id) else book
        }
    }
}
