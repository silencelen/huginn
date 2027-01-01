package com.silencelen.huginn.data

import com.silencelen.huginn.ui.PanePreview
import com.silencelen.huginn.ui.SendQueue
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodedPath
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.http.fromHttpToGmtDate
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.concurrent.Volatile

/**
 * Talks to huginn-appd. Every call carries the bearer token; a non-2xx response
 * is surfaced as [HuginnException] carrying the server's own error text, because
 * "unauthorized" vs "no such session" is exactly what the user needs to see.
 *
 * Multiplatform: the phone and the desktop client speak to the same daemon, and
 * a second hand-written copy of these routes is a second place for them to drift
 * from it. The one thing that is not common is the HTTP engine — see
 * [huginnHttpEngine].
 */
/**
 * What an unauthenticated probe said about the host at [address].
 *
 * A boolean was enough for route RESOLUTION — pick the first address that is
 * huginn — and not enough for the first-run flow, which has to tell the reader
 * what answered. See [HuginnClient.probeDaemon].
 *
 * ⚠⚠ [proven] AND [answered] ARE DIFFERENT QUESTIONS AND ONLY ONE OF THEM MAY
 * MOVE THE BEARER (D-1, decision 58). `answered` is a fingerprint: the
 * `X-Huginn-Appd` header, or a 401 in the daemon's own JSON shape. Both are
 * free-text response fields, and a thirty-line Python server printing them was
 * adopted by auto-switch and handed 129 authenticated requests in two minutes on
 * the review bench. `proven` is the token-proving challenge in [DaemonChallenge]
 * — an answer an impostor without the token cannot compute. **Adoption reads
 * `proven`. Nothing else may.**
 *
 * `proven` means the CHANNEL-BOUND proof of `docs/dev/protocol-tls.md` (appd 3.11+):
 * the token holder is behind the certificate this client's own handshake saw.
 * ⚠ The legacy proof (an HMAC over the bare nonce) NEVER counts, a loopback
 * address included: the daemon hands it to anybody who asks,
 * so whatever holds a loopback port can relay it from the daemon's own address.
 *
 * @param version the PROVED daemon's own, from the challenge body (or the header
 *   it stamps) on the connection the proof just bound, and only if it is shaped
 *   like a release number ([DaemonTls.versionShape]). ⚠ Null whenever [proven] is
 *   false: before a proof the far end's version is a claim anybody can print, and
 *   it used to lead the setup flow's sentence.
 * @param answered something huginn-SHAPED is at that address. Useful to SAY
 *   (a pre-3.6 daemon 404s the challenge and is still a real daemon); never
 *   sufficient to adopt.
 * @param secure the probe ran over TLS: every address, a loopback one included,
 *   unless [DaemonTls.plaintextLoopback] kept a loopback route plain.
 * @param tooOld what answered says it is a daemon older than 3.11 — no TLS to
 *   prove over. Only ever set for an address off this machine whose token has
 *   proved nothing yet; anywhere TLS is known to be, that answer is [intercepted].
 * @param intercepted a huginn-shaped answer whose bound proof FAILED under a real
 *   token, or a plain-HTTP (or "too old") answer where TLS is known to be: TLS.md's
 *   interception case. Never adoptable, and said as such.
 */
data class DaemonProbe(
    val proven: Boolean,
    val version: String?,
    val address: String,
    val answered: Boolean = proven,
    val secure: Boolean = false,
    val tooOld: Boolean = false,
    val intercepted: Boolean = false,
)

class HuginnClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    /**
     * Stable per-installation id, sent so the HOST can record that this phone is
     * still listening. That record is the only way to answer "did my phone keep
     * checking in overnight?", because the phone cannot report having gone quiet
     * and waking it to ask ends the very state under investigation.
     *
     * Blank for the ordinary UI client: a foreground screen is not evidence of
     * background delivery and should not be counted as such.
     */
    private val clientIdProvider: () -> String = { "" },
    /**
     * Whether Android will actually display what this app posts. Null means "not
     * saying". The host holds Telegram back when a phone is listening, so a
     * listening app that cannot show anything must not claim to be a route.
     */
    private val canNotifyProvider: () -> Boolean? = { null },
    /**
     * The two channels TLS.md asks for — a pinned one for every request that
     * carries the bearer, and a trust-anything probe that carries nothing.
     *
     * ⚠⚠ THIS REPLACED AN `engine` PARAMETER, AND THE REPLACEMENT IS THE POINT.
     * A bare engine argument was how the desktop added its route-witness
     * interceptor, and it was also a door any caller could hand an ordinary
     * OkHttp engine through — one that trusts the system CAs, verifies nothing
     * about huginn, and would carry the bearer anywhere. Now the only way to
     * reach the network is a [DaemonTransport], whose one production
     * implementation builds the pinning trust manager itself; the desktop's
     * interceptor goes in through that implementation's `configure` hook, which
     * runs BEFORE the TLS settings are applied so it cannot undo them. Tests
     * hand in a transport over a mock engine.
     */
    private val transport: DaemonTransport = huginnTransport(),
    /** Where proved fingerprints live. The process's book unless a test isolates one. */
    private val pins: PinBook = PinBook.process,
    /**
     * The desktop's second way to huginn: through huginn core on this machine
     * (docs/design/desktop-via-core.md). Null on the phone, which has no core.
     */
    private val coreTransport: DaemonTransport? = null,
    /**
     * Read per request: true sends it through [coreTransport]. A desktop whose
     * setup pairs the core moves onto it at once, mid-run, without a restart -
     * the base url and token providers follow the same answer.
     */
    private val useCore: () -> Boolean = { false },
    /** A line for the app's log about an answer that could not be read: its route, status, lengths and type, never a byte of it. */
    private val note: (String) -> Unit = {},
    /**
     * Suspends until the providers above are worth reading: the base url, the
     * route it comes from and the token have been loaded from storage.
     *
     * ⚠ AWAITED HERE, ONCE, BEFORE EVERY REQUEST AND EVERY PROBE (see [http] and
     * [probeDaemon]), so no caller can go round it. The phone loads its settings
     * asynchronously and its screens start calling the moment they compose: a
     * session or chat opened from a notification, or restored after Android
     * killed the process, asked before the token or the address had been read,
     * failed on the spot ("no token set" or [NO_ROUTE]) and drew "Rejected by
     * huginn" or "No route yet" for seconds over a session that was fine. A call
     * made early now waits for the settings and then goes out with them; a token
     * or an address that is still missing once they have loaded fails exactly as
     * it always has.
     *
     * The default does not wait: a client built from values already read (the
     * desktop, the phone's receivers and workers) has nothing to wait for.
     */
    private val settingsLoaded: suspend () -> Unit = {},
    /**
     * What [decodeLane] runs on: a body's text and its decode, one at a time.
     * [Dispatchers.Default] everywhere real; a test that runs on virtual time
     * passes its own dispatcher so the work is part of the time it advances.
     */
    private val workDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ShareCalls {
    class HuginnException(
        val code: Int,
        override val message: String,
        /** Why, in a word for a program, where the daemon gives one; see [ApiReason]. */
        val reason: String? = null,
        /** The text of a refused send stands in the pane already, and must not be typed again. */
        val typed: Boolean = false,
        /** The session is still being counted, and this far. */
        val counting: Counting? = null,
        /** Huginn core's word for what kept it from reaching the server ("tls", "auth", "unpaired", "unreachable"); null in an answer of the server's. */
        val kind: String? = null,
    ) : Exception(message)

    /**
     * [sendLine] is not through, and its text is at the shell's prompt, or may be: [how] says what is known of it, and [message]
     * why. Not a send that failed: whoever put the text back into its box would have it typed there twice.
     */
    class LeftAtPromptException(val how: Left, cause: Exception) : Exception(cause.message, cause) {
        // Of a link that broke only that: what is known of the text is said already, by whoever shows this (`SendQueue.leftAtPrompt`).
        override val message: String get() =
            ((cause as? BrokeOffException)?.cause ?: cause)?.message?.substringBefore(" on http")?.ifBlank { null } ?: "no answer came"
    }

    /** What is known of a line for a shell that is not through. */
    enum class Left {
        /** Its text went out and no answer came: it may be at the prompt. There is no Enter behind it. */
        MAYBE,

        /** Its text is there, and its Enter is not. */
        WITHOUT_ENTER,

        /** Its text is there. Its Enter went out as well, and no answer came: it may have run. */
        MAYBE_RUN,
    }

    /**
     * Something answered at this address, and it was not huginn.
     *
     * ⚠ DELIBERATELY NOT A [HuginnException]. Both shells classify a failure as
     * network-vs-server with `it !is HuginnException`, and the whole point of
     * this case is that the address is wrong — a captive portal, a proxy
     * interstitial, a stranger's web page, a stale RFC1918 pin on a foreign LAN.
     * Wrapping it as a server error would stop the client re-resolving away from
     * exactly the host it should be leaving.
     *
     * And the message is a SENTENCE, not the body. kotlinx appends the input it
     * choked on to its own exception unconditionally, and nothing in `mobile/`
     * caught it, so `errorTextFor`'s fallback printed
     * `Unexpected JSON token at offset 0: … JSON input: <the page>` onto the
     * Status screen, untruncated.
     */
    class NotHuginnException(override val message: String = NOT_HUGINN) : Exception(message)

    /**
     * The connection was up, and broke before the answer was whole. [message] is a sentence for the person: a read is asked for
     * again, and of anything else it is not known whether it arrived. Nothing here sends that a second time.
     */
    class BrokeOffException(override val message: String, cause: Throwable) : IOException(message, cause)

    /**
     * FOUR TIMEOUT TIERS, and they are a contract rather than a detail — each one
     * is a production failure that went unnoticed until it had a number. Change
     * one only against the behaviour described beside it.
     */
    companion object {
        /** A queued message's id on the wire: twelve lowercase hex (appd 3.22.0). */
        private val QUEUE_ID = Regex("^[0-9a-f]{12}$")

        /** The daemon's own words where a name could stand in a path; see [routeOnly]. */
        private val ROUTE_WORDS = setOf("claude", "image", "login", "register", "routes", "scan", "delete", "transcripts", "settings", "index", "dismiss", "sheet", "book", "birth")

        /** What a call says when nothing is pinned yet. A first run, not a fault. */
        const val NO_ROUTE: String = "No address yet. Add your server's address in Settings."

        /**
         * The message of the 401 THIS CLIENT makes up when it has no token to
         * send: nothing left the device, so nothing was rejected. Named so a shell
         * can tell it from a 401 the daemon sent ("unauthorized").
         */
        const val NO_TOKEN: String = "no token set"

        /** What a call says when the address answered and the answer was not huginn's. */
        const val NOT_HUGINN: String = "Something answers at this address, but it is not Huginn."

        /**
         * The same through huginn core, which proved who answers before it passed anything on: no other server is at that address, and
         * the address is no place to look for the fault (#84).
         */
        const val CANNOT_READ: String = "Huginn's answer could not be read."

        /** [CANNOT_READ], of something that is asked for again and again anyway. */
        const val UNREADABLE: String = "$CANNOT_READ Trying again."

        /** [CANNOT_READ], of a message, an answer to a question, or anything else that changes something. */
        const val UNREADABLE_SENT: String = "Huginn's answer could not be read, so it is not known whether this arrived. Look before you send it again."

        /** Whether [e] says that it is not known if what was sent has arrived, in this client's words or in huginn core's. */
        fun arrivalUnknown(e: Throwable): Boolean = arrivalUnknown(e.message)

        fun arrivalUnknown(said: String?): Boolean = said == BROKE_OFF_SENT || said == UNREADABLE_SENT || said == NO_ANSWER_SENT

        /**
         * What is said of a message that did not go, and that is back in its box. An [IOException] that does not say that it is not
         * known came before anything had left; its own words name an address, or a route, which is nobody's to read.
         */
        fun notSent(e: Throwable): String {
            val said = e.message.orEmpty().trim()
            return when {
                arrivalUnknown(e) || said.startsWith("Not sent") -> said
                said.isEmpty() || e is IOException || said.startsWith("reaching huginn: ") -> NOT_REACHED_SENT
                else -> notSent(said)
            }
        }

        /** The same with what has been [said] of it already. */
        fun notSent(said: String): String = if (arrivalUnknown(said) || said.startsWith("Not sent")) said else "Not sent: $said"

        /** Of something that a shell of this client's gave up waiting for. */
        const val NO_ANSWER_SENT: String = "Huginn did not answer in time, so it is not known whether this arrived. Look before you send it again."

        /** No connection could be made that it could have gone out on. */
        const val NOT_REACHED_SENT: String = "Not sent: your server could not be reached. The text is still in the box."

        /** The link broke, and a look has found the message where it belongs. */
        const val ARRIVED: String = "The link to huginn broke, but the message arrived."

        /** What went out and was never answered. The core says the same when the break is on its side. */
        const val BROKE_OFF_SENT: String = "The link to huginn broke before it answered, so it is not known whether this arrived. Look before you send it again."

        /** Establishing the connection. Short: a route that does not answer must fail fast enough for the resolver to try the next one. */
        const val CONNECT_TIMEOUT_MS: Long = 8_000

        /** Ordinary request/response. */
        const val READ_TIMEOUT_MS: Long = 30_000

        /**
         * Chat streams stay open for a whole Claude turn, so the timeout cannot be
         * short — but it must EXIST. With none, a socket black-holed mid-turn never
         * failed, the flow never completed, and the chat sat with `sending` true and
         * a composer that would not send until the app was restarted. The daemon now
         * emits a keepalive comment every 20s, so silence for a minute means the
         * path is genuinely gone rather than that Claude is thinking.
         */
        const val STREAM_READ_TIMEOUT_MS: Long = 60_000

        /**
         * Screen long polls are DIFFERENT: the server answers within its `wait`
         * window, so a silent connection is a dead one. With no timeout at all a
         * black-holed socket (network change, NAT expiry) blocked the poll forever —
         * the screen froze with no error and no retry, and nothing rearmed it.
         * Sized for the longest server-side hold (the watch parks for up to two
         * minutes) plus slack, so a live connection is never cut mid-wait — while a
         * genuinely dead socket still fails instead of hanging forever.
         */
        const val POLL_READ_TIMEOUT_MS: Long = 150_000

        /** The whole long-poll call, end to end. OkHttp's `callTimeout`, kept. */
        const val POLL_CALL_TIMEOUT_MS: Long = 180_000

        /**
         * The watch stream is a THIRD kind of timeout, and the distinction is the point
         * of the stream existing. Chat streams may be silent for a whole Claude turn, so
         * they get a full minute. The watch stream is contractually never silent — the
         * server sends a keepalive every 25 seconds — so silence beyond a minute means
         * the socket is dead, which is exactly the failure that used to go unnoticed
         * while the phone slept and the app went on believing it was watching.
         */
        const val WATCH_READ_TIMEOUT_MS: Long = 60_000

        /** By then the daemon has typed a text whose answer is lost ([sendLine]): that takes it some 200 ms. */
        private const val TYPED_BY_THEN_MS: Long = 500

        /** Of what did not go through in one session, so much is known for the lines that wait. */
        private const val STOPS_KEPT = 50

        /**
         * Route probing. Not one of the four tiers: this one is a question about
         * whether a path exists at all, asked of every candidate in turn, so it
         * has to give up faster than a real call would.
         */
        const val PROBE_TIMEOUT_MS: Long = 3_000

        /**
         * The daemon stamps its version on EVERY response, the 401 included, so a
         * client can tell huginn from whatever else is listening on that address
         * without sending it anything. Preferred over the body shape below when
         * present; absent from daemons older than the release that added it,
         * which is why the body rule still exists.
         */
        const val APPD_HEADER: String = "X-Huginn-Appd"

        private val probeJson = Json { ignoreUnknownKeys = true }

        /**
         * Whether a probe reply looks like huginn — A FINGERPRINT, NOT PROOF.
         *
         * ⚠⚠ RENAMED FROM `provesDaemon`, AND THE RENAME IS THE FIX. It returned
         * true for any non-blank [APPD_HEADER], and `RouteResolver` adopted the
         * address on that answer and sent it the real bearer on the next request.
         * The D-1 bench proved exactly how cheap that is to forge: a thirty-line
         * Python server answering `401` + `X-Huginn-Appd: 9.9.9` collected 129
         * authenticated requests in about two minutes. Both markers below are
         * free-text response fields; anybody can print them.
         *
         * So this now answers only the weaker question it could ever answer —
         * *is something huginn-shaped here* — and [DaemonChallenge] answers the
         * one adoption reads. Two markers, neither requiring the token:
         *
         *  - [APPD_HEADER] on the response, whatever the status.
         *  - a `401` whose body is the daemon's own JSON error shape. `/v1/ping`
         *    is token-gated, so this is what an unauthenticated probe gets from
         *    a real daemon, and the shape is narrow enough that a stranger's
         *    plain-text or HTML 401 does not pass.
         *
         * Still worth computing: it separates "nothing is there" from "a daemon
         * too old to answer the challenge is there", which is a sentence the
         * setup flow has to be able to say.
         */
        fun answersLikeDaemon(appdHeader: String?, status: Int, body: String): Boolean {
            if (!appdHeader.isNullOrBlank()) return true
            if (status != 401) return false
            val error = runCatching { probeJson.decodeFromString<ApiError>(body).error }.getOrNull()
            return !error.isNullOrBlank()
        }

        /**
         * What an unauthenticated probe PROVED, in the words a reader gets.
         *
         * The version is the daemon's own, off [APPD_HEADER] or the challenge's
         * body; a daemon older than the release that added the header has none to
         * give, so the sentence shortens rather than inventing one. Pure, because
         * this is the line the first-run flow prints and a sentence nobody can
         * assert is a sentence that quietly says the wrong thing at 11sp under a
         * green dot.
         *
         * ⚠ THREE OUTCOMES NOW, NOT TWO (decision 58). An address that answers
         * like huginn but cannot produce the challenge proof is a REAL STATE — a
         * daemon older than 3.6.0 — and it is also exactly what an impostor looks
         * like. The sentence says so and stops there; whether that is enough to
         * connect is the reader's call in the setup flow, and never auto-switch's.
         */
        fun probeWords(probe: DaemonProbe): String {
            if (probe.address.isBlank()) return NO_ROUTE
            val where = probe.address.removePrefix("https://").removePrefix("http://").trimEnd('/')
            // ⚠⚠ THE VERDICT LEADS, AND ONLY A PROVED DAEMON IS NAMED BY ITS VERSION
            //. These words used to open with
            // "appd <version>" whatever the verdict, and the version is what the
            // far end SAYS — so an unproved answer chose the first words of the
            // sentence the reader decides on. Everything below is built from the
            // verdict and the address the reader typed; the version appears only
            // beside a proof, and only shaped like one (DaemonTls.versionShape).
            if (probe.proven) {
                val what = DaemonTls.versionShape(probe.version)?.let { "appd $it" } ?: "huginn"
                return "$what answered at $where, and proved it"
            }
            if (probe.intercepted) return "$where could not prove it is your huginn daemon — someone may be intercepting the connection"
            if (probe.tooOld) {
                return "$where has no TLS — update the daemon to 3.11 or newer; if it already is, something else answered in its place"
            }
            // Over TLS an unproved answer is a daemon asked before a token was
            // given — the setup flow's address step — not an old one.
            // So it is said as what it is - an answer waiting for the token - and not
            // as a failure: "cannot prove it is huginn" read as broken on a correct
            // address (PC01, 2026-10-16).
            if (probe.answered && probe.secure) return "huginn answers at $where; the token (next) proves it is yours"
            // Plain http, which only HUGINN_APPD_PLAINTEXT=local leaves to a
            // loopback route: no certificate to bind a proof to, and the legacy
            // proof is relayable, so nothing here can be proved at all.
            if (probe.answered) {
                return "huginn at $where ${DaemonChallenge.NOT_PROVEN} — plain http (${DaemonTls.PLAINTEXT_ENV}=local) has nothing to prove it with"
            }
            return "Nothing at $where answered as Huginn."
        }
    }

    // `coerceInputValues`: a JSON null on a non-nullable field with a default reads
    // as that default. appd 3.14.0 serves `context.window: null` for a status
    // record without a numeric window size, and nulls for `breakdown.asOf`,
    // `totalTokens`, `maxTokens` and a row's `tokens` when a `/context` table
    // did not fully parse (observed 2026-10-24); without this one such value
    // failed the WHOLE session list as "not huginn".
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }

    /** Spelled out rather than `Json.withCharset`, to keep the header byte-identical to what the daemon has always been sent. */
    private val jsonMedia = ContentType.parse("application/json; charset=utf-8")

    /**
     * ONE client, not four.
     *
     * OkHttp needed a separate instance per timeout tier because its timeouts are
     * per-client; Ktor's are per-request, so the tiers below are applied by
     * [applyTier] and the connection pool is shared instead of split four ways.
     * `expectSuccess = false` because this client reads the server's own error
     * text out of a non-2xx body rather than letting the plugin throw over it.
     *
     * ⚠ A FUNCTION THAT SUSPENDS, NOT A PROPERTY: it is the one door every request
     * goes through, and it waits for [settingsLoaded] before handing out a client.
     * Every request builds its url and bearer AFTER this returns, so none of them
     * can read a provider before the settings behind it have loaded.
     */
    private suspend fun http(): HttpClient {
        settingsLoaded()
        return if (viaCoreNow()) viaCore else direct
    }

    /** Whether a request made now goes through huginn core (the desktop's [coreTransport]). */
    private fun viaCoreNow(): Boolean = coreTransport != null && useCore()

    /**
     * Through huginn core: plain http over the core's local socket, so no pins
     * and no proof here - the core proves huginn on its own link. Built the
     * first time it is needed.
     */
    private val viaCore: HttpClient by lazy {
        HttpClient(requireNotNull(coreTransport).engine { emptyList() }) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                socketTimeoutMillis = READ_TIMEOUT_MS
            }
        }
    }

    private val direct = HttpClient(transport.engine { pins.pinsFor(tokenProvider().trim()) }) {
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = CONNECT_TIMEOUT_MS
            socketTimeoutMillis = READ_TIMEOUT_MS
            // requestTimeoutMillis deliberately unset — infinite. Only the POLL
            // tier caps a whole call; a chat stream legitimately runs for as long
            // as Claude does.
        }
    }.also { client ->
        // ⚠⚠ EVERY REQUEST PASSES HERE, so the TLS rules are applied ONCE rather
        // than at each of the two dozen call sites below — the shape that let the
        // desktop's route witness go stale (see AppStore). HttpSend is the hook
        // because it may execute the same request twice, which is exactly what a
        // re-proof needs: the handshake that refused an unpinned certificate
        // fails before a byte of the body is written, so even a one-shot upload
        // stream is still unread when it is retried.
        client.plugin(HttpSend).intercept { request ->
            if (request.url.protocol != URLProtocol.HTTPS) {
                // ⚠ PLAIN HTTP CARRIES THE BEARER ONLY UNDER THE SWITCH, AND ONLY TO
                // LOOPBACK. withScheme() dials every other
                // http:// as https://, a loopback one included, so this is the
                // re-check where the request leaves: refused before a byte of it
                // is written, never sent and then regretted.
                DaemonTls.plainRefusal(request.url.host)?.let {
                    throw DaemonTlsException(DaemonTlsException.Kind.PLAINTEXT, it)
                }
                return@intercept execute(request)
            }
            val origin = originOf(request.url.host, request.url.port)
            ensurePinned(origin)
            try {
                execute(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val unpinned = transport.unpinnedLeaf(e) ?: throw e
                // TLS.md rule 5: a changed certificate is re-proved, never
                // accepted on sight. A proof that fails throws INTERCEPTED out of
                // here and the request is never sent.
                reprove(origin, unpinned)
                try {
                    execute(request)
                } catch (e2: CancellationException) {
                    throw e2
                } catch (e2: Throwable) {
                    // Proved on the probe, refused again on the very next
                    // connection: the address hands different certificates to
                    // different connections. Never a third try, never a pin for
                    // what was refused — the contract's sentence instead.
                    if (transport.unpinnedLeaf(e2) == null) throw e2
                    throw DaemonTlsException(DaemonTlsException.Kind.INTERCEPTED, DaemonTls.INTERCEPTED)
                }
            }
        }
    }

    /** `https://host:port` with an IPv6 literal bracketed — where the proof is asked. */
    private fun originOf(host: String, port: Int): String {
        val h = if (':' in host && !host.startsWith("[")) "[$host]" else host
        return "https://$h:$port"
    }

    /** The bearer, as the requests send it. */
    private fun bearer(): String = tokenProvider().trim()

    /**
     * Makes sure there is a pin for the current token before anything carrying
     * the bearer leaves the device (TLS.md rule 4: pin, then send).
     *
     * ⚠ A BLANK TOKEN PROVES NOTHING and sends nothing. The proof is an HMAC
     * under the token, so with none every daemon on earth fails it — and the
     * honest sentence for that state is the one a 401 already earns, not
     * "someone may be intercepting the connection".
     */
    private suspend fun ensurePinned(origin: String) {
        val token = bearer()
        if (token.isEmpty()) throw HuginnException(401, NO_TOKEN)
        pins.load()
        if (pins.pinsFor(token).isNotEmpty()) return
        pins.proving.withLock {
            if (pins.pinsFor(token).isNotEmpty()) return
            prove(origin, token, CONNECT_TIMEOUT_MS)
        }
    }

    /**
     * The pinned channel refused [unpinned]. Either another coroutine has
     * already proved it (a cold start's parallel calls all hit the same rotated
     * certificate), or this one proves it now.
     */
    private suspend fun reprove(origin: String, unpinned: String) {
        val token = bearer()
        pins.proving.withLock {
            if (unpinned.lowercase() in pins.pinsFor(token)) return
            // ⚠ THE PROBE'S CERTIFICATE IS WHAT GETS PROVED AND PINNED, NOT THE
            // ONE THE FAILED HANDSHAKE SAW. If they differ the address is handing
            // different certificates to different connections — a load balancer
            // at best, a selective interceptor at worst — and the single retry
            // either meets the proved pin or fails closed again. [unpinned] itself
            // is never added: nothing proved it.
            prove(origin, token, CONNECT_TIMEOUT_MS)
        }
    }

    /**
     * Runs the bound proof against [origin] on a fresh probe connection and pins
     * what it proved. Returns the fingerprint pinned; throws [DaemonTlsException]
     * when the address cannot prove it, [NotHuginnException] when it is not
     * huginn-shaped at all, and the transport's own exception when nothing
     * answered — each a different sentence for the reader.
     */
    private suspend fun prove(origin: String, token: String, timeoutMs: Long): String {
        val nonce = DaemonChallenge.newNonce()
        // The proof comes before the request it is for, and nothing of that has left when the proof breaks off.
        val reply = try {
            transport.probe("$origin${DaemonChallenge.PATH}?nonce=$nonce", timeoutMs)
        } catch (e: IOException) {
            throw NeverLeftException(e.message, e)
        }
        val loopback = DaemonTls.dialsLoopback(origin)
        // ⚠ TLS IS KNOWN TO BE THERE when this token's daemon has proved itself
        // before (a re-proof always has pins) or the port is this machine's: a
        // plain-HTTP answer, or a claim to predate TLS, is then the interception
        // case and never "update it" (DaemonTls.judge).
        val tlsRequired = loopback || pins.pinsFor(token).isNotEmpty()
        val v = DaemonTls.judge(
            token, nonce, reply.leafFp, reply.status, reply.body, reply.appdHeader, reply.notTls, tlsRequired,
        )
        return when (v) {
            is DaemonTls.Verdict.Proven -> { pins.add(token, v.fp); v.fp }
            is DaemonTls.Verdict.TooOld -> throw DaemonTlsException(
                DaemonTlsException.Kind.TOO_OLD,
                DaemonTls.TOO_OLD + DaemonTls.TOO_OLD_HINT,
            )
            is DaemonTls.Verdict.Downgraded -> throw DaemonTlsException(
                DaemonTlsException.Kind.INTERCEPTED,
                DaemonTls.INTERCEPTED + if (v.plain && loopback) DaemonTls.LOOPBACK_HINT else "",
            )
            is DaemonTls.Verdict.Unproven -> throw DaemonTlsException(
                DaemonTlsException.Kind.INTERCEPTED,
                DaemonTls.INTERCEPTED + if (v.echoedOurFp) DaemonTls.TOKEN_HINT else "",
            )
            DaemonTls.Verdict.NotHuginn -> throw NotHuginnException()
        }
    }

    /** Releases the engine. Optional on Android (the process owns it); the desktop client should call it. */
    fun close() {
        direct.close()
        if (viaCoreNow()) viaCore.close()
    }

    /**
     * ONE path segment, from a name or id: percent-encoded, slash included.
     *
     * ⚠ 2026-10-02: every path used to interpolate the raw name, so a session
     * called `VICTIM?x=` made `releaseSize` send `DELETE /v1/sessions/VICTIM?x=/size`
     * — appd routes on the pathname alone, so that WAS `killSession("VICTIM")`,
     * and the name is reachable from any app through the exported activity's
     * `session` extra. A `/` or `..` walked the bearer to another route the same
     * way. Encoding cannot rescue a segment that IS `.` or `..` (a URL parser
     * resolves those before routing) and an empty one collapses the path, so
     * those never leave the device: no real session, chat or id is spelled so.
     */
    private fun seg(part: String): String {
        if (part.isEmpty() || part == "." || part == "..") throw HuginnException(0, "Not a valid name: '$part'")
        return part.encodeURLPathPart()
    }

    /**
     * Named `absolute`, not `url`: inside a Ktor request block `url(...)` is the
     * builder's own extension, and a helper by that name resolves to the wrong
     * one there — silently, since both take a String.
     */
    private fun absolute(path: String): String {
        val base = baseUrlProvider()
        // ⚠ AN EMPTY BASE URL IS A STATE, NOT A URL. A fresh install pins no
        // route, so this is what every call makes on first launch — and
        // `withScheme("")` produces `http:///v1/status`, whose parse failure
        // surfaced in the status bar as the word "v1". Said plainly instead, and
        // said here so both shells say the same thing.
        if (base.isBlank()) throw HuginnException(0, NO_ROUTE)
        return withScheme(base, viaCore = viaCoreNow()) + path
    }

    /**
     * ⚠ CASE-INSENSITIVELY. A scheme is a scheme however it is spelled, and 2.x's
     * setter only trimmed — so `HTTP://192.168.1.20:8787` was storable, and this
     * helper used to build `http://HTTP//192.168.1.20:8787/v1/ping` out of it.
     *
     * [viaCore]: the request goes through huginn core, whose transport never
     * dials the host — it hands the request to the core over the core's local
     * socket, and the core proves the daemon on its own link. Its loopback base
     * stays plain http; nothing that dials an address takes this branch.
     */
    private fun withScheme(base: String, viaCore: Boolean = false): String {
        val b = base.trim().trimEnd('/')
        val schemed = b.startsWith("http://", ignoreCase = true) || b.startsWith("https://", ignoreCase = true)
        // ⚠⚠ AND UPGRADED, HERE, FOR EVERY CALLER (TLS.md rule 6). The stores
        // already hold the https form, but ten background call sites hand this
        // client whatever string they read, and an older settings file — or a
        // rolled-back one — still says `http://192.168.x.y` or
        // `http://127.0.0.1:8787`. Upgrading at the last point before the socket
        // means no path can put the bearer on the wire in cleartext, to this
        // machine's loopback included, unless
        // HUGINN_APPD_PLAINTEXT=local says so.
        val full = if (schemed) b else "http://$b"
        return if (viaCore) DaemonTls.secureUrl(full, plaintext = true) else DaemonTls.secureUrl(full)
    }

    private enum class Tier { NORMAL, POLL, STREAM, WATCH }

    private fun HttpRequestBuilder.applyTier(tier: Tier) {
        // Unset fields fall back to the plugin-level configuration above, so each
        // of these overrides exactly what it names and nothing else.
        when (tier) {
            Tier.NORMAL -> Unit
            Tier.POLL -> timeout {
                socketTimeoutMillis = POLL_READ_TIMEOUT_MS
                requestTimeoutMillis = POLL_CALL_TIMEOUT_MS
            }
            Tier.STREAM -> timeout { socketTimeoutMillis = STREAM_READ_TIMEOUT_MS }
            Tier.WATCH -> timeout { socketTimeoutMillis = WATCH_READ_TIMEOUT_MS }
        }
    }

    /**
     * This install's id, exactly as it goes out in `X-Huginn-Client`.
     *
     * Exposed because the daemon now answers with the id of whoever holds a
     * session's pane-size lease, and "is that us?" is a question the UI has to be
     * able to answer without keeping a second copy of the id.
     */
    val clientId: String get() = clientIdProvider().trim()

    private fun HttpRequestBuilder.build(path: String, method: HttpMethod, tier: Tier, body: Any?) {
        this.method = method
        url(absolute(path))
        header("Authorization", "Bearer ${tokenProvider().trim()}")
        val id = clientIdProvider().trim()
        if (id.isNotEmpty()) header("X-Huginn-Client", id)
        canNotifyProvider()?.let { header("X-Huginn-Notify", if (it) "1" else "0") }
        // See [TranscriptPage.toolIds]: this app puts pages together. An older daemon does not know it, and answers as ever.
        if (path.substringBefore('?').endsWith("/transcript")) {
            header("X-Huginn-Tool-Ids", "1")
            // And while a chat has no transcript yet, the server's own record of it: what waits there stands nowhere else.
            if (path.startsWith("/v1/chats/")) header("X-Huginn-Chat-Record", "1")
        }
        applyTier(tier)
        when (body) {
            null -> Unit
            is JsonObject -> {
                contentType(jsonMedia)
                setBody(json.encodeToString(JsonObject.serializer(), body))
            }
            // A stream (uploads) or any other content that already knows its own
            // type. Nothing else is accepted: there is no ContentNegotiation
            // plugin on this client, so a bare Map or data class would reach
            // Ktor with no serializer and no Content-Type and fail at send time
            // with a message that names neither the call nor the fix. Fail here,
            // and say what to pass instead.
            is OutgoingContent -> setBody(body)
            else -> error(
                "HuginnClient: unsupported request body ${body::class.simpleName} for $path; " +
                    "pass a JsonObject (buildJsonObject / jsonBody) or an OutgoingContent",
            )
        }
    }

    /**
     * A 2xx body into a model — or [NotHuginnException] if it is not one. The
     * raw text is never carried into the message; see that type for why.
     *
     * Decoded on [decodeLane], not on the caller's thread: a call made
     * from a view model runs on the UI thread, and a session list or a graph is
     * megabytes of JSON. The result comes back on the caller's context, so the
     * caller still writes its own state from where it was.
     */
    private suspend inline fun <reified T> decode(answer: Answer): T {
        read<T>(answer)?.let { return it.value }
        val second = askAgain(answer)
        read<T>(second)?.let { return it.value }
        throw unreadable(second)
    }

    /**
     * The same of a text that was taken from its answer by hand: what it was asked with is not known here, so it is not asked for
     * again. [read]: nothing was changed with it; of anything else it is not known then whether it was done.
     */
    private suspend inline fun <reified T> decode(text: String, read: Boolean = false): T =
        withContext(decodeLane) {
            try {
                json.decodeFromString<T>(text)
            } catch (e: SerializationException) {
                if (viaCoreNow()) coreTransport?.forgetConnections()
                throw NotHuginnException(if (!read) UNREADABLE_SENT else if (viaCoreNow()) CANNOT_READ else NOT_HUGINN)
            }
        }

    private class Read<T>(val value: T)

    private suspend inline fun <reified T> read(answer: Answer): Read<T>? =
        withContext(decodeLane) {
            try {
                Read(json.decodeFromString<T>(answer.text))
            } catch (e: SerializationException) {
                null
            }
        }

    /**
     * An answer as it came, with what may be said of one that cannot be read. [again] asks for it once more; null where that must not
     * be done: for anything but a read, for a second try, and on this client's own link, where it is the address that is wrong.
     */
    private class Answer(
        val text: String,
        val method: HttpMethod,
        val path: String,
        val status: Int,
        val declared: String?,
        val type: String?,
        val viaCore: Boolean,
        val again: (suspend () -> Answer)?,
    )

    /** The second try at [answer], which could not be read, on a connection of its own; or that it could not be read, where there is none. */
    private suspend fun askAgain(answer: Answer): Answer {
        val again = answer.again ?: throw unreadable(answer)
        unreadable(answer)
        return again()
    }

    private fun unreadable(answer: Answer): NotHuginnException {
        note(
            "${answer.method.value} ${routeOnly(answer.path)}: answered ${answer.status}, and it could not be read " +
                "(length said ${answer.declared ?: "nothing"}, received ${answer.text.encodeToByteArray().size}, ${answer.type ?: "no type"})",
        )
        // The connection it came on may be out of step, and then the next answer on it is as wrong as this one.
        if (answer.viaCore) coreTransport?.forgetConnections()
        return NotHuginnException(if (answer.method != HttpMethod.Get) UNREADABLE_SENT else if (answer.viaCore) UNREADABLE else NOT_HUGINN)
    }

    /**
     * ONE lane for every answer's text and decode, in the order the answers
     * came in.
     *
     * ⚠ NOT [workDispatcher] itself. On the UI thread answers were decoded one
     * at a time, in the order they arrived, so the last answer in was the last
     * one a caller applied, and the session and chat lists are applied "last
     * write wins". Decoded in parallel, a big older answer finishes after a
     * small newer one and puts the older rows back (an archived session
     * returns). On one lane each finishes in the order it was queued, and a
     * caller on one thread (the UI's) gets them back in that order.
     *
     * The cost: one big decode (a graph, a long session list) holds every other
     * answer's decode behind it until it is done. The UI thread stays free.
     *
     * The wire is not read on the lane: `request` returns once the whole body
     * is in memory (Ktor saves a body that is not streamed), so a slow body holds
     * its own call, never the lane.
     */
    private val decodeLane: CoroutineDispatcher = workDispatcher.limitedParallelism(1)

    /**
     * [runCatching] for a [decode]: a body that is not that model is a failure,
     * and a cancelled caller STAYS cancelled. [decode] hops to [decodeLane], and
     * the hop is where a cancelled caller hears it; [runCatching] caught that
     * too and handed the cancelled caller a made-up answer ([queue]'s "busy",
     * [restartSession]'s 409) for its own onSuccess or onFailure to write.
     */
    private inline fun <R> decodeCatching(block: () -> R): Result<R> =
        try {
            Result.success(block())
        } catch (e: NotHuginnException) {
            Result.failure(e)
        } catch (e: IllegalArgumentException) {
            // A SerializationException is one; a CancellationException is not.
            Result.failure(e)
        }

    private fun errorFrom(code: Int, body: String): HuginnException {
        val msg = runCatching { json.decodeFromString<ApiError>(body).error }.getOrNull()
        val why = runCatching { json.decodeFromString<ApiReason>(body) }.getOrNull()
        return HuginnException(code, msg ?: "HTTP $code", why?.reason, why?.typed == true, why?.takeIf { it.pending }?.let { Counting(it.readBytes, it.totalBytes) },
            kind = if (code == 502 || code == 503) coreKind(body) else null)
    }

    /** The link that a request made now goes over. */
    private fun link(): DaemonTransport = coreTransport.takeIf { viaCoreNow() } ?: transport

    /**
     * One request, and its answer whole.
     *
     * ⚠⚠ A READ WHOSE CONNECTION BROKE IS ASKED FOR ONCE MORE, AND NOTHING ELSE EVER IS (#84), WHICHEVER WAY IT GOES. What was on its
     * way when the connection broke may have arrived: sent again by itself it is the same message twice, or a question answered twice.
     * The person is told that it is not known; whoever sends it again is met by the daemon's own check for a message it already has.
     *
     * On this client's own link it is the engine that asks for a read again, and that tries the next address of a name that has more
     * than one: nothing has left then (SentOnce, jvmShared).
     */
    private suspend fun fetch(block: HttpRequestBuilder.() -> Unit): HttpResponse {
        val core = viaCoreNow()
        val link = link()
        var route = ""
        var isRead = false
        val noted: HttpRequestBuilder.() -> Unit = {
            block()
            route = "${method.value} ${routeOnly(url.encodedPath)}"
            isRead = method == HttpMethod.Get
        }
        return try {
            http().request(noted).also(::hearsClock)
        } catch (e: IOException) {
            // Nothing had left yet, or the answer did not come in time: waiting for it a second time helps nobody.
            val late = e is SocketTimeoutException || e is HttpRequestTimeoutException
            if (!link.brokeOff(e) || (isRead && (late || !core))) throw e
            note("$route: ${if (late) "no answer in time" else "the connection broke before the answer was whole"}")
            link.forgetConnections()
            if (!isRead) throw BrokeOffException(BROKE_OFF_SENT, e)
            try {
                http().request(block)
            } catch (e: IOException) {
                throw if (link.brokeOff(e)) BrokeOffException(UNREADABLE, e) else e
            }
        }
    }

    /** Only the daemon's own answers: what huginn core says by itself has this computer's time. */
    private fun hearsClock(answer: HttpResponse) {
        if (answer.headers[APPD_HEADER].isNullOrBlank()) return
        runCatching { answer.headers[HttpHeaders.Date]?.fromHttpToGmtDate()?.timestamp }.getOrNull()?.let(ServerClock.app::heard)
    }

    private suspend fun call(
        path: String,
        method: HttpMethod = HttpMethod.Get,
        tier: Tier = Tier.NORMAL,
        body: Any? = null,
    ): Answer {
        val again: suspend () -> Answer = { callOnce(path, method, tier, body, again = null) }
        return callOnce(path, method, tier, body, again.takeIf { viaCoreNow() && method == HttpMethod.Get })
    }

    private suspend fun callOnce(path: String, method: HttpMethod, tier: Tier, body: Any?, again: (suspend () -> Answer)?): Answer {
        val viaCore = viaCoreNow()
        val resp = fetch { build(path, method, tier, body) }
        // The answer is in: its place on the lane is taken now. Its text is
        // built there too, or a small newer answer overtakes a big one before
        // the big one's decode is even queued.
        return withContext(decodeLane) {
            val text = resp.bodyAsText()
            if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
            Answer(text, method, path, resp.status.value, resp.headers[HttpHeaders.ContentLength], resp.headers[HttpHeaders.ContentType], viaCore, again)
        }
    }

    /**
     * [path] as it may stand in a log: no query, and "…" where a session, a chat or anything else is named. Such a name stands in every
     * second place behind the first word; what is a word of the daemon's there is kept.
     */
    private fun routeOnly(path: String): String {
        val parts = path.substringBefore('?').split('/')
        val from = parts.indexOf("v1")
        return parts.mapIndexed { i, part -> if (i > from + 1 && (i - from) % 2 == 0 && part !in ROUTE_WORDS) "…" else part }.joinToString("/")
    }

    private suspend fun post(path: String, tier: Tier = Tier.NORMAL, body: Any? = null) =
        call(path, HttpMethod.Post, tier, body)

    /**
     * Has HUGINN PROVED it is at [candidate]? Not "is anything answering", and
     * since decision 58 not "does anything here look like huginn" either — see
     * [answersLikeDaemon] for why those questions were the wrong ones and what
     * they cost.
     *
     * Unauthenticated, and deliberately: a probe that carried the bearer would
     * disclose it to exactly the stranger this is trying to detect. The challenge
     * route is unauthenticated by design at the daemon, ahead of its own auth
     * check, for precisely this exchange.
     *
     * Lives on the client rather than in the UI so route resolution works the
     * same way from the desktop client, and so this module owns every socket the
     * app opens.
     */
    suspend fun probe(candidate: String): Boolean = probeDaemon(candidate).proven

    /**
     * The same probe, keeping the middle state — for `RouteResolver.resolveProving`,
     * so a row can say "answers, cannot prove it is huginn" instead of the false
     * and actionable-looking "could not be reached".
     */
    suspend fun probeProof(candidate: String): RouteResolver.RouteProof {
        val p = probeDaemon(candidate)
        return when {
            p.proven -> RouteResolver.RouteProof.PROVEN
            p.answered -> RouteResolver.RouteProof.ANSWERED
            else -> RouteResolver.RouteProof.NONE
        }
    }

    /**
     * The same probe, ANSWERING RATHER THAN NODDING.
     *
     * ⚠⚠ THE FIRST-RUN FLOW'S ADDRESS STEP CANNOT USE `ping()`. `/v1/ping` is
     * token-gated — the daemon authorizes before the handler — so the step that
     * exists to separate "nothing answers at that address" from "something
     * answers and does not like your bearer" failed with the word *unauthorized*
     * against a correct address on every fresh install, pointing the reader at a
     * token the flow had not asked for yet. The 401 IS the proof, and the version
     * header rides on it, so everything the step wanted to print was already
     * there — [probe]'s boolean simply could not carry it.
     *
     * Unauthenticated, like [probe] and for the same reason: a probe that carried
     * the bearer would disclose it to exactly the stranger this is detecting.
     */
    suspend fun probeDaemon(candidate: String): DaemonProbe {
        // The other door to the network, behind the same gate as [http]: the
        // proof below is computed under the token, and with the settings not yet
        // read there is no token to prove with — every route would come back
        // "unproved", and route resolution would act on that.
        settingsLoaded()
        val address = AppdRoutes.normalize(candidate)
        if (address.isBlank()) return DaemonProbe(proven = false, version = null, address = "")
        val root = withScheme(address)
        // ⚠⚠ OVER HTTPS THE PROBE IS A DIFFERENT CONNECTION, NOT A DIFFERENT
        // REQUEST. `http` below is the PINNED client: it refuses any certificate
        // not yet proved, which is every certificate at a candidate this client
        // has never talked to — and it is the channel the bearer rides, which a
        // stranger must never see a handshake on. The TLS path asks on a fresh
        // trust-anything probe connection and proves the channel (TLS.md).
        if (root.startsWith("https://")) return probeTls(root, address)

        // ⚠⚠ PLAIN HTTP PROVES NOTHING, SO NOTHING IS ASKED TO PROVE IT.
        // Only HUGINN_APPD_PLAINTEXT=local leaves a route here, and
        // only a loopback one. This used to ask the challenge in plain http and
        // adopt the route on the LEGACY proof — an HMAC over the bare nonce,
        // which the real daemon hands to anybody, so whatever held the port
        // could relay it from the daemon's own address and read as proved. With
        // no certificate there is nothing to bind a proof to: the route is
        // never `proven`, and auto-switch never moves the bearer onto it.
        //
        // The only question left is what to SAY: an address where nothing is
        // listening and one where something huginn-shaped answers are different
        // facts, and the setup flow prints the difference. Never an input to
        // adoption — see `DaemonProbe`. `direct`, because a probe dials the
        // candidate itself, as probeTls does, whichever way requests now go.
        val fingerprint = runCatching {
            val resp = direct.request {
                method = HttpMethod.Get
                url("$root/v1/ping")
                timeout {
                    connectTimeoutMillis = PROBE_TIMEOUT_MS
                    socketTimeoutMillis = PROBE_TIMEOUT_MS
                    requestTimeoutMillis = PROBE_TIMEOUT_MS
                }
            }
            val version = resp.headers[APPD_HEADER]?.trim()?.takeIf { it.isNotEmpty() }
            // Bounded by the probe timeouts above: a host that dribbles a body
            // at a probe fails the same way one that never answers does.
            answersLikeDaemon(version, resp.status.value, resp.bodyAsText())
        }.getOrElse { false }

        // No version: nothing here is proved, so whatever the far end calls
        // itself is not repeated (see DaemonProbe.version).
        return DaemonProbe(
            proven = false,
            version = null,
            address = address,
            answered = fingerprint,
        )
    }

    /**
     * [probeDaemon] for an https address: the bound proof on a probe connection.
     *
     * ⚠ THE LEGACY PROOF IS NOT CONSULTED (TLS.md rule 2) — [DaemonTls.judge]
     * never reads it. A daemon that can only produce the legacy proof is a
     * daemon that cannot do TLS, and is reported as such rather than adopted.
     *
     * A proof that succeeds here pins its fingerprint straight away: it is the
     * same proof the pinned channel would run before its first request, so
     * auto-switch landing on this route costs no second round trip.
     */
    private suspend fun probeTls(root: String, address: String): DaemonProbe {
        val token = bearer()
        val nonce = DaemonChallenge.newNonce()
        val reply = runCatching {
            transport.probe(root + DaemonChallenge.PATH + "?nonce=" + nonce, PROBE_TIMEOUT_MS)
        }.getOrElse { e ->
            if (e is CancellationException) throw e
            return DaemonProbe(proven = false, version = null, address = address, answered = false, secure = true)
        }
        // ⚠ READ ONLY ONCE THE PROOF HAS PASSED. Before that the body and the
        // header are whatever answered, and a version from them would lead the
        // setup flow's sentence (see DaemonProbe.version).
        fun provedVersion(): String? {
            val bodyVersion = if (reply.status in 200..299) {
                runCatching { probeJson.decodeFromString<ChallengeAnswer>(reply.body).version }.getOrNull()
            } else null
            return DaemonTls.versionShape(bodyVersion?.takeIf { it.isNotBlank() } ?: reply.appdHeader)
        }
        // As in prove(): TLS is known to be there for a daemon this token has
        // proved, and on this machine. No token, no pins to consult.
        val tlsRequired = DaemonTls.dialsLoopback(root) || (token.isNotEmpty() && pins.pinsFor(token).isNotEmpty())
        val v = DaemonTls.judge(
            token, nonce, reply.leafFp, reply.status, reply.body, reply.appdHeader, reply.notTls, tlsRequired,
        )
        return when (v) {
            is DaemonTls.Verdict.Proven -> {
                pins.add(token, v.fp)
                DaemonProbe(proven = true, version = provedVersion(), address = address, answered = true, secure = true)
            }
            is DaemonTls.Verdict.TooOld -> DaemonProbe(
                proven = false, version = null, address = address, answered = true,
                secure = true, tooOld = true,
            )
            // A plain answer (or a claim to predate TLS) where TLS is known to
            // be: never the daemon, whether or not a token was there to prove with.
            is DaemonTls.Verdict.Downgraded -> DaemonProbe(
                proven = false, version = null, address = address, answered = true,
                secure = true, intercepted = true,
            )
            // With no token there was nothing to prove WITH: a real daemon read
            // before the setup flow has asked for one. Only a proof that failed
            // under a real token is the interception sentence.
            is DaemonTls.Verdict.Unproven -> DaemonProbe(
                proven = false, version = null, address = address, answered = true,
                secure = true, intercepted = token.isNotEmpty(),
            )
            DaemonTls.Verdict.NotHuginn -> {
                // What to SAY only, as on the http path: a huginn-shaped 401 on
                // the ping, still with no bearer and still on a probe connection.
                val ping = runCatching { transport.probe("$root/v1/ping", PROBE_TIMEOUT_MS) }.getOrNull()
                val pv = ping?.appdHeader?.trim()?.takeIf { it.isNotEmpty() }
                val answered = ping != null && answersLikeDaemon(pv, ping.status, ping.body)
                DaemonProbe(proven = false, version = null, address = address, answered = answered, secure = true)
            }
        }
    }

    /** The `GET /v1/challenge` body (appd 3.6.0). */
    @Serializable
    private data class ChallengeAnswer(val proof: String = "", val version: String = "")

    // ------------------------------------------------------------ status

    suspend fun ping(): Ping = decode(call("/v1/ping"))

    suspend fun status(): Status = decode(call("/v1/status"))

    suspend fun alerts(): Alerts = decode(call("/v1/alerts"))

    suspend fun setAlerts(enabled: Boolean? = null, mode: String? = null): Alerts {
        val body = buildJsonObject {
            enabled?.let { put("enabled", JsonPrimitive(it)) }
            mode?.let { put("mode", JsonPrimitive(it)) }
        }
        return decode(post("/v1/alerts", body = body))
    }

    /**
     * Rewrites the host's quick-action wording — the text a selection verb puts in
     * the composer on BOTH clients.
     *
     * A PATCH, and every field optional, because the editor saves what it was
     * shown: sending only what changed is what keeps two people editing different
     * fields from overwriting each other. [rev] is the copy the editor was opened
     * on; the daemon 409s a stale one rather than silently taking the older text.
     *
     * The daemon owns the refusals (a template must carry `{selection}` exactly
     * once, `quote` must not carry it at all, 400 characters each) and this
     * surfaces its words rather than guessing at them here.
     */
    suspend fun setQuickActions(
        explain: String? = null,
        execute: String? = null,
        askInNewChat: String? = null,
        quote: String? = null,
        rev: Int? = null,
    ): QuickActions {
        val body = buildJsonObject {
            explain?.let { put("explain", JsonPrimitive(it)) }
            execute?.let { put("execute", JsonPrimitive(it)) }
            askInNewChat?.let { put("askInNewChat", JsonPrimitive(it)) }
            quote?.let { put("quote", JsonPrimitive(it)) }
            rev?.let { put("rev", JsonPrimitive(it)) }
        }
        return decode(call("/v1/quick-actions", HttpMethod.Patch, body = body))
    }

    /**
     * What the host has seen of this phone. Read from the host on purpose: asking
     * the phone whether it stayed awake is asking the witness to alibi itself.
     */
    suspend fun clients(): ClientsInfo = decode(call("/v1/clients"))

    /**
     * Hands this device's FCM registration token to huginn.
     *
     * Keyed by the installation id rather than by the token, because Firebase rotates
     * tokens: keyed the other way, every reinstall would leave a dead token behind for
     * the host to retry forever.
     */
    suspend fun registerPush(installId: String, token: String, model: String? = null): PushRegistration {
        val body = buildJsonObject {
            put("installId", JsonPrimitive(installId))
            put("token", JsonPrimitive(token))
            model?.let { put("model", JsonPrimitive(it)) }
        }
        return decode(post("/v1/push/register", body = body))
    }

    /**
     * Answers a session's numbered question.
     *
     * [fingerprint] identifies the question being answered, and the host refuses the
     * answer if the pane has moved on. Checked there rather than here because this app
     * cannot hold the pane still between looking at it and typing into it — and a digit
     * delivered to the wrong prompt could accept something never seen.
     */
    suspend fun answerPrompt(session: String, option: Int, fingerprint: String? = null): AnswerResult {
        val body = buildJsonObject {
            put("option", JsonPrimitive(option))
            fingerprint?.let { put("fingerprint", JsonPrimitive(it)) }
        }
        return answerCall(session, body)
    }

    /**
     * Answers a multi-select question with the full DESIRED set. The host diffs
     * against the dialog's current checkboxes and does the toggle-review-submit
     * dance, so a question half-answered in tmux still ends up exactly as asked.
     */
    suspend fun answerPromptMulti(session: String, options: List<Int>, fingerprint: String? = null): AnswerResult {
        val body = buildJsonObject {
            put("options", JsonArray(options.map { JsonPrimitive(it) }))
            fingerprint?.let { put("fingerprint", JsonPrimitive(it)) }
        }
        return answerCall(session, body)
    }

    /**
     * The /answer route speaks in 409s — "changed", "gone", "undetected" — and
     * each body is a full AnswerResult whose `reason` the UI steers on (an
     * undetected answer opens the Screen tab). Throwing on the 409, as the plain
     * `call` path does, reduced all of that to an error STRING: `ok=false`
     * results were unreachable and every caller's reason handling was dead code.
     * So the answer routes decode the 409 body instead of throwing; every other
     * status still throws like any request.
     */
    private suspend fun answerCall(session: String, body: JsonObject): AnswerResult {
        val resp = fetch { build("/v1/sessions/${seg(session)}/answer", HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.isSuccess() || resp.status.value == 409) {
            decodeCatching { decode<AnswerResult>(text) }.getOrNull()?.let { return it }
        }
        if (resp.status.isSuccess()) throw NotHuginnException(UNREADABLE_SENT)
        throw errorFrom(resp.status.value, text)
    }

    /**
     * What the session is asking, as requests (the daemon's registry). A daemon
     * older than 3.15 has no such route: the 404 arrives as a [HuginnException]
     * and the caller keeps the link bar.
     */
    suspend fun sessionQuestions(session: String): List<SessionQuestion> =
        decode<SessionQuestions>(call("/v1/sessions/${seg(session)}/questions")).questions

    /**
     * Answers one registry question by its id, through Claude Code's own hook.
     *
     * [body] comes from [QuestionAnswers]; [fingerprint] is the question's own,
     * REQUIRED: it is what lets the daemon refuse an answer meant for a request
     * that has since changed. A 409 (`gone`, `changed`, `unbound`) decodes into
     * the result rather than throwing, like [answerPrompt]'s; every other status
     * throws as usual.
     */
    suspend fun answerQuestion(session: String, id: String, body: JsonObject, fingerprint: String): QuestionAnswerResult =
        answerAt("/v1/sessions/${seg(session)}/questions/${seg(id)}", body, fingerprint)

    /**
     * Answers one of a CHAT's questions (only `session` requests arrive there):
     * `POST /v1/chats/:id/questions/:qid`, the same body and the same answers as
     * a session's, fingerprint included (appd 3.17).
     */
    suspend fun answerChatQuestion(chatId: String, id: String, body: JsonObject, fingerprint: String): QuestionAnswerResult =
        answerAt("/v1/chats/${seg(chatId)}/questions/${seg(id)}", body, fingerprint)

    /** `GET /v1/chats/:id/questions`: the chat's waiting `session` requests. */
    suspend fun chatQuestions(chatId: String): List<SessionQuestion> =
        decode<SessionQuestions>(call("/v1/chats/${seg(chatId)}/questions")).questions

    /**
     * The session's background agents' waiting permission requests
     * (`GET /v1/sessions/:name/agent-requests`, appd 3.20). A daemon older than
     * the route answers 404, which is read as "none" — silently, since nothing
     * a person can do changes it.
     */
    suspend fun agentRequests(session: String): List<AgentRequest> = try {
        decode<AgentRequestList>(call("/v1/sessions/${seg(session)}/agent-requests")).requests
    } catch (e: HuginnException) {
        if (e.code == 404) emptyList() else throw e
    }

    /**
     * Answers one background agent's request by its id. 404 is [AgentRequestAnswer.GONE]
     * (answered elsewhere, lapsed, the agent moved on) and 409 is
     * [AgentRequestAnswer.ON_PANE] (its dialog is on the pane, so it is answered
     * there); 412 is [AgentRequestAnswer.CHANGED] (an Allow whose [digest] does
     * not name the waiting request); every other failure throws as usual. An
     * Allow carries the digest of the request the card showed (appd refuses one
     * without it); a Deny needs none.
     */
    suspend fun answerAgentRequest(session: String, id: String, allow: Boolean, digest: String? = null): AgentRequestAnswer {
        val body = buildJsonObject {
            put("decision", JsonPrimitive(if (allow) "allow" else "deny"))
            if (allow && digest != null) put("digest", JsonPrimitive(digest))
        }
        val resp = fetch {
            build("/v1/sessions/${seg(session)}/agent-requests/${seg(id)}", HttpMethod.Post, Tier.NORMAL, body)
        }
        val code = resp.status.value
        return when {
            resp.status.isSuccess() -> AgentRequestAnswer.OK
            code == 404 -> AgentRequestAnswer.GONE
            code == 409 -> AgentRequestAnswer.ON_PANE
            code == 412 -> AgentRequestAnswer.CHANGED
            else -> throw errorFrom(code, resp.bodyAsText())
        }
    }

    /**
     * The one answer route. A 409 (`gone`, `changed`, `unbound`) decodes into the
     * result rather than throwing; so does a session request's create refusal —
     * a 400 or 409 carrying `{error, question}`, where the question is STILL
     * WAITING and the card keeps itself up to try another name. Any other
     * status, and a body that is not the result's shape, throws as usual.
     */
    private suspend fun answerAt(path: String, body: JsonObject, fingerprint: String): QuestionAnswerResult {
        val full = buildJsonObject {
            body.forEach { (k, v) -> put(k, v) }
            put("fingerprint", JsonPrimitive(fingerprint))
        }
        val resp = fetch { build(path, HttpMethod.Post, Tier.NORMAL, full) }
        val text = resp.bodyAsText()
        val code = resp.status.value
        if (resp.status.isSuccess() || code == 409 || code == 400) {
            val decoded = decodeCatching { decode<QuestionAnswerResult>(text) }.getOrNull()
            if (decoded != null) {
                // A create refusal has no `reason` and no `ok`; its `question`
                // is the fact that keeps the card up.
                if (resp.status.isSuccess() || decoded.reason != null || decoded.question != null) return decoded
            }
        }
        if (resp.status.isSuccess()) throw NotHuginnException(UNREADABLE_SENT)
        throw errorFrom(code, text)
    }

    suspend fun autoswitch(): Autoswitch = decode(call("/v1/autoswitch"))

    suspend fun setAutoswitch(enabled: Boolean): Autoswitch {
        val body = buildJsonObject { put("enabled", JsonPrimitive(enabled)) }
        return decode(post("/v1/autoswitch", body = body))
    }

    /** Whether the HOST can push at all, and which devices it would reach. */
    suspend fun push(): PushStatus = decode(call("/v1/push"))

    /**
     * Parks until something an alert depends on changes, or [waitMs] elapses.
     * Uses the long-poll tier: the server holds this open deliberately.
     */
    suspend fun watch(knownHash: String?, waitMs: Int): Watch {
        val q = buildList {
            if (knownHash != null) add("hash=$knownHash")
            if (waitMs > 0) add("wait=$waitMs")
        }.joinToString("&")
        val path = "/v1/watch" + if (q.isEmpty()) "" else "?$q"
        return decode(call(path, tier = if (waitMs > 0) Tier.POLL else Tier.NORMAL))
    }

    /**
     * The watching connection: state when something changes, and a heartbeat when
     * nothing does.
     *
     * A separate reader from [sse] rather than a shared one, because the two want
     * opposite things from a comment frame. A chat stream treats `:` as noise to
     * skip; here it is the entire payload — proof the path is still open in both
     * directions. Collapsing them would mean the reader that most needs to notice
     * silence being written by the code that ignores it.
     */
    fun watchStream(knownHash: String?): Flow<WatchEvent> = flow {
        val path = "/v1/watch?stream=1" + if (knownHash != null) "&hash=$knownHash" else ""
        try {
            http().prepareRequest { build(path, HttpMethod.Get, Tier.WATCH, null) }.execute { resp ->
                if (!resp.status.isSuccess()) {
                    emit(WatchEvent.Failure(errorFrom(resp.status.value, resp.bodyAsText()).message))
                    return@execute
                }
                val lines = SseLines(resp.bodyAsChannel())
                var event: String? = null
                val data = StringBuilder()
                while (true) {
                    val line = lines.next() ?: break
                    when {
                        line.startsWith(":") -> emit(WatchEvent.Alive)
                        line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> data.appendSseData(line.removePrefix("data:").trim())
                        line.isEmpty() -> {
                            when (event) {
                                "state" -> decodeCatching { decode<Watch>(data.toString(), read = true) }
                                    .getOrNull()?.let { emit(WatchEvent.State(it)) }
                                // The server rotates a long-lived stream. Not
                                // an error, and must not be treated as one:
                                // backing off after a clean rotation would
                                // leave the phone unwatched for no reason.
                                "bye" -> { emit(WatchEvent.Rotated); return@execute }
                            }
                            event = null; data.setLength(0)
                        }
                    }
                }
                // Ran out of body without a `bye`: the socket closed under us.
                emit(WatchEvent.Failure("stream ended"))
            }
        } catch (e: CancellationException) {
            // The collector went away (screen closed, service stopped). Not a
            // failure, and reporting it as one would put an error on a screen
            // nobody is looking at and rearm a watcher that was told to stop.
            throw e
        } catch (e: Throwable) {
            emit(WatchEvent.Failure(e.message ?: "network error"))
        }
        // UNLIMITED for the same reason as [sse] — read the note there before
        // changing either. This stream is the quieter of the two, but it is also
        // the one that must never stall: it is what notices the socket is dead.
    }.buffer(Channel.UNLIMITED).flowOn(huginnIoDispatcher)

    /** Where an in-progress sign-in has got to. */
    suspend fun loginState(): LoginState = decode(call("/v1/account/login/state"))

    /** Hands the pasted code to the waiting sign-in and reports the outcome. */
    suspend fun submitLoginCode(code: String): LoginState =
        decode(post("/v1/account/login/code", Tier.POLL, jsonBody("code" to code)))

    /** Models the installed CLI offers, so the picker cannot go stale. */
    // ?local=1 is the OPT-IN for family:"local" rows: this client knows to keep
    // them out of session pickers and to treat picking one as a machine choice,
    // so it asks for them. An older daemon ignores the unknown parameter.
    // Pending rows (models the installed CLI predates) ride along marked by
    // `needs`; ModelLabels keeps them unpickable. See ModelList.choices.
    suspend fun models(): List<ModelChoice> = decode<ModelList>(call("/v1/models?local=1")).choices()

    // ------------------------------------------------- account + usage

    suspend fun account(): Account = decode(call("/v1/account"))

    /**
     * Starts a sign-in. Naming the account aims the authorize page at it, which
     * matters because that page otherwise uses whatever session the browser is
     * already carrying.
     */
    suspend fun startLogin(email: String? = null): LoginSession {
        val body = buildJsonObject { if (!email.isNullOrBlank()) put("email", JsonPrimitive(email.trim())) }
        return decode(post("/v1/account/login", Tier.POLL, body))
    }

    suspend fun logout(): Account =
        decode(post("/v1/account/logout", body = jsonBody("confirm" to "logout")))

    suspend fun usage(): Usage = decode(call("/v1/usage"))

    /** Saved logins on the host; `withPlan` also reads each one's headroom. */
    suspend fun savedAccounts(withPlan: Boolean = false): List<SavedAccount> =
        decode<SavedAccounts>(call("/v1/accounts${if (withPlan) "?plan=1" else ""}")).accounts

    /** The same for the page of the logins: the one in use has what `/v1/plan` says now, as Status has. Without an answer to that it keeps its own. */
    suspend fun savedAccountsNow(nowMs: Long): List<SavedAccount> {
        val all = savedAccounts(withPlan = true)
        val plan = if (all.none { it.isActive }) null else runCatching { plan() }.onFailure { if (it is CancellationException) throw it }.getOrNull()
        return all.map { com.silencelen.huginn.ui.AccountNotes.asInUse(it, plan, nowMs) }
    }

    suspend fun activateAccount(slug: String): Account = decode(post("/v1/accounts/${seg(slug)}/activate"))

    suspend fun forgetAccount(slug: String) {
        call("/v1/accounts/${seg(slug)}", HttpMethod.Delete)
    }

    /**
     * Refreshes one saved profile's token in the background, now.
     *
     * Returns the daemon's status WORD rather than a boolean, because the
     * failures need different things from the reader: `refresh_token_expired`
     * means only a re-login helps, `lock_busy` means try again in a moment, and
     * `refresh_failed` means the network. A bare false said the same thing to
     * all of them, and that was the bug the expired-token switch has had since
     * it shipped. Two of the words are not failures at all — `not_needed` and
     * `active_skipped` — which is the other half of why this is not a boolean.
     *
     * ⚠ THIS ROUTE NEVER REFUSES. Asking it to refresh the ACTIVE login answers
     * `200 {ok:true, status:"active_skipped"}`; the route that refuses is
     * `/activate`, with a 409 whose text names the date.
     *
     * The whole vocabulary is on [AccountRefreshed.status].
     */
    suspend fun refreshAccount(slug: String): String =
        decode<AccountRefreshed>(post("/v1/accounts/${seg(slug)}/refresh")).status

    /** The same call, whole — for a caller that needs more than the word. */
    suspend fun refreshAccountFull(slug: String): AccountRefreshed =
        decode(post("/v1/accounts/${seg(slug)}/refresh"))

    /** Plan utilization: the same numbers Claude Code's /usage shows. */
    suspend fun plan(): Plan = decode(call("/v1/plan"))

    // --------------------------------------------------------- headroom

    /**
     * The whole headroom picture: every account's windows, the laddered
     * sessions, held spawns, sentinels and the arbiter's own reasoning.
     *
     * 404s on a daemon older than 3.0.0 — callers treat the throw as "this host
     * has no headroom subsystem" and hide the surface, rather than showing it
     * empty, which would read as "nothing is wrong".
     */
    suspend fun headroom(): Headroom = decode(call("/v1/headroom"))

    /**
     * Patches the owner-editable settings.
     *
     * ⚠ THE FORM SENDS THE WHOLE OBJECT, every field, every save — see
     * `SettingsView.patchOf`, whose own kdoc says so ("Whole rather than a diff,
     * deliberately"). The route ACCEPTS a partial body, and this kdoc used to
     * claim the form sent one and that two open settings screens therefore could
     * not clobber each other's untouched thresholds. They can, and they do: the
     * last save wins outright. The daemon validates and answers with the full
     * settings; a rule broken comes back as a 400 whose text names it.
     */
    suspend fun setHeadroomSettings(patch: JsonObject): HeadroomSettings =
        decode(call("/v1/headroom/settings", HttpMethod.Patch, body = patch))

    /**
     * Puts a session back on the model the daemon moved it off.
     *
     * Also stamps the session as human-decided, which is what keeps the arbiter
     * from laddering it straight back down on the next tick — an Undo that gets
     * silently undone is worse than no Undo.
     */
    suspend fun undoLadder(name: String): UndoResult =
        decode(post("/v1/sessions/${seg(name)}/headroom/undo"))

    // ---------------------------------------------------------- sessions

    /**
     * @param preview include per-session titles and activity previews (costlier).
     *
     * Always asks `queue=count` (appd 3.29): a row's [Session.ccQueue] is then the
     * count and `certain` with no items — the row draws a count, and the queued
     * bodies were most of the list's bytes. The queue editor reads the items from
     * [screen]. An older daemon ignores the flag and sends the items.
     */
    suspend fun sessions(preview: Boolean = false): List<Session> =
        decode<SessionList>(call("/v1/sessions?${if (preview) "preview=1&" else ""}queue=count")).sessions.also { all -> begins = all.associate { it.name to it.createdAt } }

    /**
     * Creates a tmux session and returns the name it ACTUALLY got, which is not
     * necessarily the one asked for.
     *
     * tmux rewrites some characters and still reports success — a '.' becomes
     * '_' — and the route's own name rule allows them through. Opening the
     * requested name rather than the returned one is a 404 on everything the
     * client does next, which is why the host reads the name back from tmux
     * instead of echoing the request.
     */
    suspend fun createSession(name: String, cwd: String? = null): String {
        val body = buildJsonObject {
            put("name", JsonPrimitive(name))
            // OMITTED, NOT SENT EMPTY: an absent `cwd` is the server default; a
            // blank one would be a path that does not exist and a 400.
            cwd?.trim()?.takeIf { it.isNotEmpty() }?.let { put("cwd", JsonPrimitive(it)) }
        }
        return decode<CreatedSession>(post("/v1/sessions", body = body)).name
    }

    /**
     * The directories recent sessions started in, the server default first, for
     * the New Session dialog. A daemon older than 3.17 has no route: the 404
     * arrives as a [HuginnException] and the dialog draws no dropdown.
     */
    suspend fun recentDirs(): RecentDirs = decode(call("/v1/sessions/recent-dirs"))

    suspend fun killSession(name: String, createdAt: Long? = null) {
        call(meant("/v1/sessions/${seg(name)}", createdAt), HttpMethod.Delete)
        // Another one can have the name from now on, and waits for nothing that was to be typed into this one.
        synchronized(turnsIn) { turnsIn.remove(name) }
    }

    /**
     * Which session is meant, by the `createdAt` its row had: another one can be called the same by now, and then the server does nothing and
     * says so (409). A server before that looks at the name alone, and so does a call without it.
     */
    private fun meant(path: String, createdAt: Long?): String =
        if (createdAt == null || createdAt <= 0) path else "$path${if ('?' in path) '&' else '?'}createdAt=$createdAt"

    /**
     * A session's ledger without its map: cheap enough to open a screen with.
     *
     * 409 when the Claude hook has not fired yet (a plain shell, or a session
     * whose first prompt is still being typed) — the caller shows the empty
     * state rather than an error, because neither is a fault.
     *
     * A long session that is still being counted answers [SessionOverview.pending] within two seconds, and is
     * counted on for as long as somebody asks.
     */
    suspend fun sessionOverview(name: String): SessionOverview =
        decode(call("/v1/sessions/${seg(name)}/overview?progress=1"))

    /**
     * The map: whole without a [cursor]; with one, what is new since, "unchanged", or the whole again. What to make
     * of the answer is [SessionMap]'s.
     *
     * Both halves of the cursor are sent. Passing only the parent size would
     * report a fan-out as unchanged for as long as it runs, because the parent
     * transcript does not grow while its agents do.
     *
     * The whole is asked for without `progress`: that goes once the header has said that the session is counted. When it is
     * not after all, the server says so with a 409.
     */
    suspend fun sessionGraph(name: String, cursor: GraphCursor? = null): SessionGraph {
        val q = cursor?.let { c ->
            "?size=${c.size}&agentBytes=${c.agentBytes}" + c.rev?.let { "&since=${it.encodeURLParameter()}" }.orEmpty() + "&progress=1"
        }.orEmpty()
        val body = try {
            call("/v1/sessions/${seg(name)}/graph$q")
        } catch (e: HuginnException) {
            val far = e.counting ?: throw e
            return SessionGraph(name = name, pending = true, readBytes = far.readBytes, totalBytes = far.totalBytes)
        }
        return decode(body)
    }

    /**
     * The goals and notes a person keeps against a run.
     *
     * Fields are sent INDIVIDUALLY — two editors on one screen autosave on their
     * own debounces, and a save carrying both would write whatever the other
     * field held when this one was last read.
     */
    suspend fun saveSessionMeta(name: String, goals: String? = null, notes: String? = null): SessionMeta =
        decode<SessionMetaSaved>(post("/v1/sessions/${seg(name)}/meta", body = buildJsonObject {
            goals?.let { put("goals", JsonPrimitive(it)) }
            notes?.let { put("notes", JsonPrimitive(it)) }
        })).meta

    /**
     * Per-session auto-resume, on the same meta record as goals and notes.
     *
     * [value] has three states and null is one of them — "follow the global" —
     * so it is sent as an EXPLICIT JSON null rather than omitted. Omitting it is
     * how the other two fields say "do not touch me", and the two meanings would
     * be indistinguishable on the wire otherwise.
     */
    suspend fun setSessionAutoResume(name: String, value: Boolean?): SessionMeta =
        decode<SessionMetaSaved>(post("/v1/sessions/${seg(name)}/meta", body = buildJsonObject {
            put("autoResume", if (value == null) JsonNull else JsonPrimitive(value))
        })).meta

    /**
     * Soft end: the host types its wrap-up phrase into the pane so Claude can
     * finish and commit; with auto-end on (the host default) the session then
     * ends itself once it settles. Returns what was actually sent — the phrase
     * is the HOST's, never a client copy. 409s when a question is waiting or
     * when the pane has no recorded Claude state (it may be a plain shell).
     */
    suspend fun softEndSession(name: String, auto: Boolean? = null, createdAt: Long? = null): SoftEndResult =
        decode(post(meant("/v1/sessions/${seg(name)}/soft-end", createdAt), body = buildJsonObject {
            if (auto != null) put("auto", JsonPrimitive(auto))
        }))

    /**
     * Compact the session's context (the "context manager" action): the host
     * types "/compact" into the pane so the owner can reclaim context from a
     * phone/desktop. 409s when a question is waiting or the pane has no recorded
     * Claude state (a plain shell would run "/compact" as a command).
     */
    suspend fun compactSession(name: String, createdAt: Long? = null): CompactResult =
        decode(post(meant("/v1/sessions/${seg(name)}/compact", createdAt), body = buildJsonObject {}))

    // ---- the context window and fast mode (appd 3.14.0)

    /**
     * The session's context window: the live status-line reading, the model,
     * and the last `/context` table the daemon parsed from the transcript —
     * `breakdown` is null until the session has run `/context` once.
     */
    suspend fun sessionContext(name: String): SessionContext =
        decode(call("/v1/sessions/${seg(name)}/context"))

    /**
     * Asks the daemon to type `/context` into the pane at the next turn
     * boundary. 202 queues it; a 409 is an ANSWER carrying why it could not be
     * queued (`busy`, `shell`, `dialog`), returned as [Queued.reason] rather
     * than thrown — the reason is the whole message a card has to show.
     */
    suspend fun refreshSessionContext(name: String): Queued =
        queue("/v1/sessions/${seg(name)}/context/refresh", buildJsonObject {})

    /**
     * Fast mode for one session: the daemon types `/fast on|off` through the
     * send queue, so like [refreshSessionContext] this is 202 queued or a 409
     * with its reason. The install sets Claude Code's per-session opt-in, so this
     * never changes another session.
     */
    suspend fun setSessionFast(name: String, on: Boolean): Queued =
        queue("/v1/sessions/${seg(name)}/fast", buildJsonObject { put("on", JsonPrimitive(on)) })

    private suspend fun queue(path: String, body: JsonObject): Queued {
        val resp = fetch { build(path, HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) {
            val refusal = decodeCatching { decode<Queued>(text) }.getOrNull()
            // The daemon's own sentence rides along: it is the whole note a card shows.
            return Queued(queued = false, reason = refusal?.reason ?: "busy", error = refusal?.error)
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return decode<Queued>(text).copy(queued = true)
    }

    /**
     * Asks the daemon to restart [name]'s Claude Code process so it picks up what
     * a launch loads at start — MCP servers, hooks, settings, the `claude` binary
     * — resuming the same Claude session in the same tmux session. A send-queue
     * JOB like [refreshSessionContext]: 202 queues it, [RestartResult.blockedBy]
     * naming what holds it. ⚠ A 409 `restarting` IS NOT A REFUSAL here, unlike
     * [queue]'s: one is already queued or running, which is the outcome asked
     * for, so it comes back queued with its reason. Any other code (404; 503
     * when tmux cannot be observed; a 409 with any other reason) throws with the
     * daemon's text, like every other route.
     *
     * [force] skips the `attached` hold ONLY, never the others, and the key is
     * sent only when it is true, so an unforced call puts the same empty body
     * on the wire as every other queue route.
     */
    suspend fun restartSession(name: String, force: Boolean = false, createdAt: Long? = null): RestartResult {
        val body = buildJsonObject { if (force) put("force", JsonPrimitive(true)) }
        val resp = fetch { build(meant("/v1/sessions/${seg(name)}/restart", createdAt), HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) {
            val refusal = decodeCatching { decode<RestartResult>(text) }.getOrNull()
            if (refusal?.alreadyQueued == true) return refusal.copy(queued = true)
            throw errorFrom(resp.status.value, text)
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return decode<RestartResult>(text).copy(queued = true)
    }

    /**
     * The sessions account's Claude Code settings the daemon exposes, or NULL
     * when this daemon has no such route (pre-3.14.0) — the feature probe the
     * Settings row and the chat's fast option are gated on, in the same shape as
     * [projects] and [apps]: absent and present are different answers.
     */
    suspend fun claudeSettings(): ClaudeSettings? =
        probeGet("/v1/settings/claude")?.let { decode<ClaudeSettings>(it, read = true) }

    /**
     * Writes `fastMode` in the sessions account's settings.json (the daemon
     * does it atomically and mode-preserving) and answers with the whole block.
     */
    suspend fun setClaudeSettings(fastModeDefault: Boolean): ClaudeSettings =
        decode(call("/v1/settings/claude", HttpMethod.Patch, body = buildJsonObject {
            put("fastModeDefault", JsonPrimitive(fastModeDefault))
        }))

    // ---- the buddy (lib/buddy on the server, `/v1/buddy`)

    /**
     * This server's buddy, or NULL when the server has none: an older daemon, or one
     * with it switched off. [visitor] is what this client is (`desktop`, `android`) while
     * its person is there to see the buddy: such a read is a visit, which is how the buddy
     * knows that somebody is about. Null reads without visiting.
     */
    suspend fun buddy(visitor: String?): BuddyView? =
        probeGet("/v1/buddy" + visitor?.let { "?client=${seg(it)}" }.orEmpty())?.let { decode<BuddyView>(it, read = true) }

    /** The pictures to show now: `buddy`, the same one looking over an edge (`peek`), or `egg`. Fetched when a view names a key not held. */
    suspend fun buddySheet(of: String = "buddy"): BuddySheet = decode(call("/v1/buddy/sheet?of=${seg(of)}"))

    suspend fun buddyMeadow(): BuddyMeadow = decode(call("/v1/buddy/sheet?of=meadow"))

    suspend fun buddyHatch(client: String, zone: String): BuddyView =
        decode(post("/v1/buddy/hatch", body = buildJsonObject {
            put("client", JsonPrimitive(client))
            put("tz", JsonPrimitive(zone))
        }))

    /** Somebody has seen the first egg come. */
    suspend fun buddyCame(): BuddyView = decode(post("/v1/buddy/came", body = JsonObject(emptyMap())))

    /** `pet` or `poke`. */
    suspend fun buddyTouch(verb: String): BuddyView = decode(post("/v1/buddy/${seg(verb)}", body = JsonObject(emptyMap())))

    /** No talk for [minutes]; null ends the quiet. */
    suspend fun buddyHush(minutes: Int?): BuddyView = decode(post("/v1/buddy/hush", body = buildJsonObject {
        if (minutes == null) put("off", JsonPrimitive(true)) else put("minutes", JsonPrimitive(minutes))
    }))

    suspend fun buddyDress(outfit: String?): BuddyView =
        decode(post("/v1/buddy/dress", body = buildJsonObject { put("outfit", JsonPrimitive(outfit ?: "none")) }))

    /** The zone its person is in now: its days and nights go by that. */
    suspend fun buddyZone(zone: String): BuddyView =
        decode(post("/v1/buddy/settings", body = buildJsonObject { put("tz", JsonPrimitive(zone)) }))

    /** The towns of that [name], ten at most, and whose data they are. */
    suspend fun buddyPlaces(name: String): BuddyPlaces = decode(call("/v1/buddy/places?name=${name.encodeURLParameter()}"))

    /** Its garden is in [place], one of [buddyPlaces], from now on; or in no town when null. */
    suspend fun buddyPlace(place: BuddyPlace?): BuddyView = decode(post("/v1/buddy/settings", body = buildJsonObject {
        put("place", if (place == null) JsonNull else buildJsonObject {
            // All of it, by hand: [json] leaves out what is null, and a degree that is zero.
            put("name", JsonPrimitive(place.name))
            put("area", JsonPrimitive(place.area))
            put("country", JsonPrimitive(place.country))
            put("north", JsonPrimitive(place.north))
            put("east", JsonPrimitive(place.east))
            put("tz", JsonPrimitive(place.tz))
        })
    }))

    /**
     * Gives it a treat (`snack`, `meal`, `feast`), which spends model time. Without
     * [confirm] the daemon starts nothing when there is a warning to read first: it
     * answers with the warning.
     */
    suspend fun buddyTreat(size: String, confirm: Boolean): BuddyTreatAnswer =
        decode(post("/v1/buddy/treat", body = buildJsonObject {
            put("size", JsonPrimitive(size))
            if (confirm) put("confirm", JsonPrimitive(true))
        }))

    /** Answers its idea, the one with this [seq]. With [go] it makes that now, and may ask for the same yes first as [buddyTreat]. */
    suspend fun buddyIdea(seq: Long, go: Boolean, confirm: Boolean): BuddyTreatAnswer =
        decode(post("/v1/buddy/idea", body = buildJsonObject {
            put("seq", JsonPrimitive(seq))
            put("go", JsonPrimitive(go))
            if (confirm) put("confirm", JsonPrimitive(true))
        }))

    /** The buddy's garden: who lives there, and the keys of its pictures. Null on a server that has none. */
    suspend fun garden(): Garden? = probeGet("/v1/garden")?.let { decode<Garden>(it, read = true) }

    /** The garden itself, one of the elders in its tree, and one part of the room behind a door. */
    suspend fun gardenLand(): GardenPicture = decode(call("/v1/buddy/sheet?of=garden"))

    /** The same with the sky and what is far off [behind][GardenPicture.behind] it. A server that has no layers answers with the one picture. */
    suspend fun gardenInLayers(): GardenPicture = decode(call("/v1/buddy/sheet?of=garden&layers=1"))
    suspend fun gardenElder(generation: Int): BuddySheet = decode(call("/v1/buddy/sheet?of=elder&generation=$generation"))
    suspend fun gardenRoom(house: String, part: Int): GardenPicture = decode(call("/v1/buddy/sheet?of=room&house=${seg(house)}&part=$part"))

    suspend fun gardenWork(id: String): GardenWorkView = decode(call("/v1/garden/works/${seg(id)}"))

    /** A flag for a roof, and what a work looks like in somebody's hands. */
    suspend fun gardenFlag(): BuddySheet = decode(call("/v1/buddy/sheet?of=flag"))
    suspend fun gardenHeld(id: String): GardenPicture = decode(call("/v1/buddy/sheet?of=work&id=${seg(id)}"))

    /** The buddy has brought a work to its house, or somebody has [seen] it there: it is no news after that. */
    suspend fun gardenTold(id: String, seen: Boolean) { post("/v1/garden/works/${seg(id)}/${if (seen) "seen" else "carried"}") }

    /** What is round an egg (`cosy`), those that come by (`guests`), the one that hands over to its child (`parent`), or the buddy as it was `before` it grew. */
    suspend fun gardenSheet(of: String): BuddySheet = decode(call("/v1/buddy/sheet?of=${seg(of)}"))

    /** A work in a cloud, for whoever tells of it, and something that is on the buddy's mind. */
    suspend fun gardenTale(id: String): GardenPicture = decode(call("/v1/buddy/sheet?of=tale&id=${seg(id)}"))
    suspend fun gardenThought(id: String): GardenPicture = decode(call("/v1/buddy/sheet?of=thought&id=${seg(id)}"))

    /** The small pictures for the bubbles round it. An older server has none, and says so. */
    suspend fun buddyBubbles(): BubblePictures = decode(call("/v1/buddy/sheet?of=bubbles"))

    /** Something the buddy brings home, in its hands; and that it has put that where it belongs. */
    suspend fun gardenThing(thing: String): GardenPicture = decode(call("/v1/buddy/sheet?of=thing&id=${seg(thing)}"))
    suspend fun gardenPlaced(thing: String) { post("/v1/garden/things/${seg(thing)}/placed") }

    /** Somebody has seen the elder of this [generation] climb to its nest. */
    suspend fun gardenClimbed(generation: Int) { post("/v1/garden/elders/$generation/home") }

    /** One of those who come down to a party; and that somebody has been at the one for the buddy's growing [to] that stage. */
    suspend fun gardenOld(generation: Int): BuddySheet = decode(call("/v1/buddy/sheet?of=old&generation=$generation"))
    suspend fun gardenPartied(to: String) { post("/v1/garden/party/${seg(to)}/seen") }

    /** What the buddy has over its shoulder when it comes home, and what it hides behind. */
    suspend fun gardenBundle(): GardenPicture = decode(call("/v1/buddy/sheet?of=bundle"))
    suspend fun gardenBush(): GardenPicture = decode(call("/v1/buddy/sheet?of=bush"))

    /** Somebody has been there when they had the cake, and when it lit the lanterns. */
    suspend fun gardenCakeHad() { post("/v1/garden/cake/had") }
    suspend fun gardenLanternsLit() { post("/v1/garden/lanterns/lit") }

    /** One of its clothes as it hangs on the line. */
    suspend fun gardenHanging(id: String): BuddySheet = decode(call("/v1/buddy/sheet?of=hanging&id=${seg(id)}"))

    /** One of the things that are with the buddy on its trip, and something it found there. */
    suspend fun gardenOutside(id: String): BuddySheet = decode(call("/v1/buddy/sheet?of=outside&id=${seg(id)}"))
    /** One of those that move out there by themselves. */
    suspend fun gardenMoving(id: String): BuddySheet = decode(call("/v1/buddy/sheet?of=moving&id=${seg(id)}"))
    suspend fun gardenFind(find: String): GardenPicture = decode(call("/v1/buddy/sheet?of=find&id=${seg(find)}"))

    /** Somebody has seen it leave on its trip number [seq], or come [home] from that. */
    suspend fun gardenOuting(seq: Long, home: Boolean) { post("/v1/garden/outing/$seq/${if (home) "home" else "left"}") }
    suspend fun gardenFindPlaced(n: Long) { post("/v1/garden/finds/$n/placed") }

    /** All that the buddy of this [generation] has made, bound: the cover of that, and the book itself, a PDF. That is made as it is asked for, and may take a while. */
    suspend fun gardenCover(generation: Int): GardenPicture = decode(call("/v1/buddy/sheet?of=cover&generation=$generation"))
    suspend fun gardenBook(generation: Int): ByteArray {
        val resp = fetch { build("/v1/garden/book?generation=$generation", HttpMethod.Get, Tier.POLL, null) }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, resp.bodyAsText())
        return resp.bodyAsBytes()
    }

    /** The birth certificate of the buddy of this [generation]. Null where there is none: on an older server, and of whoever has not hatched. */
    suspend fun gardenBirth(generation: Int): Birth? = probeGet("/v1/garden/birth?generation=$generation")?.let { decode<Birth>(it, read = true) }

    /** How it looked on the day it hatched, and its [parent] on that day. */
    suspend fun gardenNewborn(generation: Int, parent: Boolean = false): BuddySheet =
        decode(call("/v1/buddy/sheet?of=${if (parent) "newborn-parent" else "newborn"}&generation=$generation"))

    /** Somebody has heard what it had to tell of that. */
    suspend fun gardenHeard(seq: Long) { post("/v1/garden/stories/$seq/heard") }

    /** The same with an old one, on the evening of that [day], and with the rockets the buddy had for that one: the last of them is out. */
    suspend fun gardenListened(day: String) { post("/v1/garden/telling", body = buildJsonObject { put("day", JsonPrimitive(day)) }) }
    suspend fun gardenRocketsLit(day: String) { post("/v1/garden/rockets", body = buildJsonObject { put("day", JsonPrimitive(day)) }) }

    /** Somebody has seen Huginn come for the evening of that [day]: how it is there from then on. Null: it is not, or has left by now. */
    suspend fun gardenHuginnCame(day: String): GardenHuginn? =
        decode<Garden>(post("/v1/garden/huginn", body = buildJsonObject { put("day", JsonPrimitive(day)) })).huginn

    /** One of the signs the two tell each other about the day in ([GardenSaid]), on a small sheet of paper. */
    suspend fun gardenSaid(id: String): GardenPicture = decode(call("/v1/buddy/sheet?of=said&id=${seg(id)}"))

    /** Somebody has played this with it: `ball`, `hide` or `lift` at home, and `kite`, `roast`, `stones` or `treasure` on its trip. How that [went] is a word, or how often a stone hopped. */
    suspend fun buddyPlay(game: String, went: JsonPrimitive? = null): BuddyView =
        decode(post("/v1/buddy/play", body = buildJsonObject { put("game", JsonPrimitive(game)); went?.let { put("went", it) } }))

    // ---- server storage (appd 3.23.0): the cleanup report and its approvals

    /**
     * One cleanup route. A 404 is handed back rather than thrown, because it is
     * two different answers — see [cleanupLoad] — and every other failure
     * (a 409 on a scan already running among them) throws as usual.
     */
    private suspend fun cleanupCall(path: String, method: HttpMethod, tier: Tier, body: JsonObject? = null): Pair<Int, String> {
        val resp = fetch { build(path, method, tier, body) }
        val text = resp.bodyAsText()
        val code = resp.status.value
        if (code != 404 && !resp.status.isSuccess()) throw errorFrom(code, text)
        return code to text
    }

    /**
     * ⚠ TWO 404s. `{"error":"no_report"}` is a daemon that has the feature and
     * has not scanned yet — an empty state with a Scan button. Any other 404 is
     * a daemon without the route, whose page says which version it needs.
     */
    private suspend fun cleanupLoad(code: Int, text: String): CleanupLoad {
        if (code == 404) {
            val body = runCatching { json.decodeFromString<CleanupNoReportBody>(text) }.getOrNull()
            return if (body?.error == "no_report") {
                CleanupLoad.NoReport(body.settings ?: CleanupSettings(), body.scanning, body.scanStartedAt, body.scanError)
            } else {
                CleanupLoad.Unsupported
            }
        }
        val report = decode<CleanupReport>(text, read = true)
        return CleanupLoad.Ready(report, report.settings ?: CleanupSettings())
    }

    /** `GET /v1/cleanup`: the last report and the settings beside it. */
    suspend fun cleanup(): CleanupLoad =
        cleanupCall("/v1/cleanup", HttpMethod.Get, Tier.NORMAL).let { (c, t) -> cleanupLoad(c, t) }

    /**
     * `POST /v1/cleanup/scan`: STARTS a scan in the background (no rules applied)
     * and answers 202 at once; the scan itself takes minutes on a real host, and
     * `GET /v1/cleanup` says `scanning` until it is done. One at a time: a second
     * one is a [HuginnException] with code 409. Null: no such route.
     */
    suspend fun cleanupScan(): CleanupScanStart? {
        val (code, text) = cleanupCall("/v1/cleanup/scan", HttpMethod.Post, Tier.NORMAL)
        return if (code == 404) null else decode<CleanupScanStart>(text.ifBlank { "{}" })
    }

    /** `POST /v1/cleanup/delete`: one result per id, each re-validated by the server. Null: no such route. */
    suspend fun cleanupDelete(ids: List<String>): CleanupDeleteAnswer? {
        val (code, text) = cleanupCall("/v1/cleanup/delete", HttpMethod.Post, Tier.STREAM, buildJsonObject {
            put("ids", JsonArray(ids.map { JsonPrimitive(it) }))
        })
        return if (code == 404) null else decode<CleanupDeleteAnswer>(text)
    }

    /**
     * `POST /v1/cleanup/transcripts`: delete or compress the transcripts of ended
     * sessions older than [olderThanDays]. Live ones are skipped by the server and
     * counted in `skippedLive`. Null: no such route.
     */
    suspend fun cleanupTranscripts(olderThanDays: Int, action: String): CleanupTranscriptsAnswer? {
        val (code, text) = cleanupCall("/v1/cleanup/transcripts", HttpMethod.Post, Tier.STREAM, buildJsonObject {
            put("olderThanDays", JsonPrimitive(olderThanDays))
            put("action", JsonPrimitive(action))
        })
        return if (code == 404) null else decode<CleanupTranscriptsAnswer>(text)
    }

    /**
     * `PATCH /v1/cleanup/settings` with only the fields given. The answer is read
     * as `{"settings":{…}}` or as the settings themselves; either way the page
     * shows the daemon's values, never a local flip. Null: no such route.
     */
    suspend fun setCleanupSettings(autoEnabled: Boolean? = null, compressTranscripts: Boolean? = null): CleanupSettings? {
        val (code, text) = cleanupCall("/v1/cleanup/settings", HttpMethod.Patch, Tier.NORMAL, buildJsonObject {
            autoEnabled?.let { put("autoEnabled", JsonPrimitive(it)) }
            compressTranscripts?.let { put("compressTranscripts", JsonPrimitive(it)) }
        })
        if (code == 404) return null
        return decode<CleanupSettingsAnswer>(text).settings ?: decode<CleanupSettings>(text)
    }

    // ---- archive: sessions ended on purpose, and the way back into them

    /**
     * Every archived session, newest first.
     *
     * ALSO THE FEATURE PROBE. A daemon older than archive answers 404 here and
     * both clients hide the Archived section and the Archive action on that,
     * rather than showing a door that leads to an error — the same shape as
     * [scratchpads] and the silent-404 refreshRounds precedent.
     */
    suspend fun archives(): List<ArchivedSession> =
        decode<ArchiveList>(call("/v1/archive")).archives

    /**
     * End a session for good and keep the card that brings it back.
     *
     * GRACEFUL by default: the host types its wrap-up phrase, lets the turn
     * finish, and writes the card in the instant before the kill — so the 202
     * says `pending`, not `archived`, and the row appears when the session
     * settles. [now] is the escape hatch for a session with nothing to wrap up.
     *
     * ⚠ 409 ON A WAITING QUESTION, and the message is the point. "answer the
     * waiting question first, then archive the session" tells somebody exactly
     * what to do, so it is thrown as a [HuginnException] whose message the UI
     * shows verbatim rather than replacing with a summary of its own.
     */
    suspend fun archiveSession(name: String, now: Boolean = false, createdAt: Long? = null): ArchiveResult =
        decode(post(meant("/v1/sessions/${seg(name)}/archive", createdAt), body = buildJsonObject {
            put("mode", JsonPrimitive(if (now) "now" else "graceful"))
        }))

    /**
     * Bring one back: the host recreates the tmux session, restores its kept
     * transcript if Claude Code has swept its own, and resumes into it.
     *
     * [name] is a REQUEST, not a promise — the old name is taken when free, a
     * numbered one when not, and the result carries what tmux actually called it.
     */
    suspend fun reviveArchive(id: String, name: String? = null): ReviveResult =
        decode(post("/v1/archive/${seg(id)}/revive", body = buildJsonObject {
            name?.let { put("name", JsonPrimitive(it)) }
        }))

    /** Forgets the row AND the transcript copy it was keeping. There is no undo. */
    suspend fun deleteArchive(id: String) {
        call("/v1/archive/${seg(id)}", HttpMethod.Delete)
    }

    /**
     * The CONVERSATION of an archived session, read from the kept copy — or NULL
     * when there is no such thing to read.
     *
     * ⚠ NULL IS TWO ANSWERS AT ONCE AND THAT IS DELIBERATE. A daemon older than
     * this route 404s, and so does an archive the daemon does not have; both mean
     * "there is nothing here to open", and both must leave a row that simply does
     * not offer the door rather than one that offers an error. The feature probe
     * pattern this client already uses twice over — see [projects] and the block
     * comment above it.
     *
     * ⚠ A 409 IS A DIFFERENT ANSWER AND IT THROWS, so its sentence can be shown
     * verbatim: *"no transcript was kept for this archive, and Claude Code no
     * longer has one"* is the one state this whole feature exists to be honest
     * about, and a summary of our own would lose which of the two copies went.
     *
     * ⚠ NO SESSION GATE, AND THAT IS THE POINT OF THE ROUTE. Every other
     * transcript route begins by checking the tmux session is live and reads
     * state keyed on its NAME; both are gone by the time a session is archived.
     * The daemon reads the archive's own file instead — so [id] here is the
     * Claude session uuid, never a tmux name.
     *
     * Paged exactly like [sessionTranscript]: [until] reads BACKWARDS, returning
     * the page that ends where the given one began.
     */
    suspend fun archiveTranscript(
        id: String,
        offset: Long? = null,
        limit: Int = 400,
        until: Long? = null,
    ): TranscriptPage? = probeGet(
        "/v1/archive/${seg(id)}/transcript?limit=$limit" +
            (offset?.let { "&offset=$it" } ?: "") + (until?.let { "&until=$it" } ?: ""),
    )?.let { decode<TranscriptPage>(it, read = true).withToolIds() }

    /**
     * ⚠⚠ A PROJECT MEMBER'S NAME IS NOT ITS OWN, and the daemon says so with a
     * 409 (appd 3.5.2). A project stores its members BY TMUX NAME, their
     * `claudeName` was minted from the slug and the role when `claude --name`
     * launched them, and the native peer registry is joined back through that
     * pair — so renaming one here orphans the session from its cluster silently:
     * the record goes on naming a session that is gone, the dashboard row reads
     * "not present" forever, and `/message` answers 409 about a session sitting
     * right there.
     *
     * The refusal NAMES the project and says to drop the member first, so it is
     * shown VERBATIM — [errorFrom] lifts the daemon's `error` string, both shells
     * print a HuginnException's message unchanged, and a summary of our own would
     * lose the half that is the instruction. A no-op rename (the desktop's field
     * answering with what is already in it) is left alone by the daemon.
     *
     * @return the name the daemon ACTUALLY gave the session, which is not always
     *   the one asked for: tmux silently rewrites '.' to '_' and still exits 0,
     *   so the daemon reads the name back off tmux and answers with that. A
     *   caller that assumed its own string won addressed a session that does not
     *   exist — the desktop closed the pane it had just renamed and took the
     *   unsent draft in it with it. Falls back to [to] for a daemon too old to
     *   answer with a name.
     */
    suspend fun renameSession(from: String, to: String, createdAt: Long? = null): String {
        val body = post(meant("/v1/sessions/${seg(from)}/rename", createdAt), body = jsonBody("name" to to))
        val actual = runCatching {
            json.decodeFromString<JsonObject>(body.text)["name"]?.jsonPrimitive?.content
        }.getOrNull()
        val now = actual?.takeIf { it.isNotBlank() } ?: to
        // What is still to be typed there goes on waiting for what was to be typed before it, and nothing of another one that had this name is before it.
        if (now != from) synchronized(turnsIn) {
            val its = turnsIn.remove(from); if (its != null) turnsIn[now] = its else turnsIn.remove(now)
            begins = begins - from - now + listOfNotNull(begins[from]?.let { now to it })
        }
        return now
    }

    /**
     * @param cols/rows  this client's real geometry. DESCRIPTIVE ONLY unless
     *   [live] is set: the daemon captures the pane as it is and reshapes nothing.
     * @param live       this client is in LIVE VIEW — the mode that sends keys —
     *   and is therefore entitled to lease the tmux window at [cols] x [rows] so
     *   Claude Code re-wraps to fit. DEFAULTS TO FALSE, and the default is the
     *   safety property: every call site that has not thought about it reports
     *   its size without claiming somebody else's terminal (owner decision 52).
     *   A second live client does not take the lease off the first; the answer's
     *   `leaseHeldBy` names whoever has it.
     * @param knownHash  long-poll: return only once the screen differs from this.
     * @param waitMs     how long the server may hold the request.
     * @param force      resize even though another client is attached.
     * @param queueHash  the [Screen.ccQueueHash] whose items this poll holds
     *   ([ScreenQueueFeed.echo]), sent as `qheld`: appd 3.29+ then leaves
     *   [Screen.ccQueue] out while the queue is unchanged. Null (nothing held) asks
     *   as before: the items on every frame.
     * @param body       the question is to be shown somewhere else than on this
     *   screen: what it is about comes with it ([PanePrompt.body]).
     */
    suspend fun screen(
        name: String,
        cols: Int? = null,
        rows: Int? = null,
        history: Int = 0,
        knownHash: String? = null,
        waitMs: Int = 0,
        force: Boolean = false,
        live: Boolean = false,
        queueHash: String? = null,
        body: Boolean = false,
    ): Screen {
        val q = buildList {
            if (cols != null && rows != null) { add("cols=$cols"); add("rows=$rows") }
            if (history > 0) add("history=$history")
            if (knownHash != null) add("hash=$knownHash")
            // Not `qhash`: a name with `hash=` inside reads as the long poll's
            // `hash=` to anything that looks for that (a test's fake daemon did).
            if (queueHash != null) add("qheld=${queueHash.encodeURLParameter()}")
            if (waitMs > 0) add("wait=$waitMs")
            if (force) add("force=1")
            // ABSENT, not `live=0`, for the negative case: absent is what every
            // client built before this sends, so one spelling covers both.
            if (live) add("live=1")
            if (body) add("body=1")
        }.joinToString("&")
        val path = "/v1/sessions/${seg(name)}/screen" + if (q.isEmpty()) "" else "?$q"
        // A long poll outlives the normal read timeout but must still time out.
        return decode(call(path, tier = if (waitMs > 0) Tier.POLL else Tier.NORMAL))
    }

    /** Hands the pane size back to tmux so an attached laptop re-fits at once. */
    suspend fun releaseSize(name: String) {
        call("/v1/sessions/${seg(name)}/size", HttpMethod.Delete)
    }

    /**
     * Suggested next messages. The server generates on a turn boundary and
     * caches; this can take several seconds the first time, so it rides the
     * long-poll tier rather than the 30s default.
     */
    suspend fun sessionSuggestions(name: String): Suggestions =
        decode(call("/v1/sessions/${seg(name)}/suggestions", tier = Tier.POLL))

    suspend fun chatSuggestions(id: String): Suggestions =
        decode(call("/v1/chats/${seg(id)}/suggestions", tier = Tier.POLL))

    /**
     * Lands a file on huginn where a chat's Read tool can see it, STREAMING it.
     *
     * Raw bytes, not multipart: one file needs no parts, and the server names it
     * so nothing sent here decides where it is written. The body is pulled from
     * [stream] a chunk at a time straight onto the socket — a router or NVR
     * backup is tens of megabytes, and buffering one whole on a phone means
     * holding it twice. See [ByteStream] for why the source is an interface
     * rather than one platform's stream type.
     */
    suspend fun uploadStream(mime: String, name: String?, stream: ByteStream): UploadResult =
        // Closed HERE rather than inside StreamBody.writeTo, so the handle is
        // released exactly once and also when the request fails BEFORE a byte is
        // written — a connect timeout must not leave a content-provider handle
        // open on the phone.
        try {
            decode(post("/v1/uploads" + uploadQuery(name), body = StreamBody(mime, stream)))
        } finally {
            stream.close()
        }

    suspend fun upload(bytes: ByteArray, mime: String, name: String? = null): UploadResult =
        uploadStream(mime, name, bytes.asByteStream())

    /**
     * Reads a stored upload back by its server-assigned basename — the chat
     * history thumbnail path. 404 after a manual delete is expected; callers
     * fall back to the "photo attached" placeholder.
     */
    suspend fun uploadBytes(name: String): ByteArray {
        val resp = fetch { build("/v1/uploads/" + name.encodeURLParameter(), HttpMethod.Get, Tier.NORMAL, null) }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, resp.bodyAsText())
        return resp.bodyAsBytes()
    }

    /**
     * A file Claude sent the person (appd 3.16.0's send_file), by its outbox id.
     * Whole, in memory: the daemon caps a send at 50 MB. A 404 is a file the
     * outbox has since pruned (non-images go after the retention window).
     */
    suspend fun outboxBytes(id: String): ByteArray {
        val resp = fetch { build("/v1/outbox/" + id.encodeURLParameter(), HttpMethod.Get, Tier.NORMAL, null) }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, resp.bodyAsText())
        return resp.bodyAsBytes()
    }

    /**
     * Reads an image file the assistant NAMED — a rendered chart, a screenshot —
     * so the transcript can draw it instead of printing a path nobody can open
     * from here. Distinct from [uploadBytes], which reads back a file this client
     * itself uploaded and addresses it by the server-minted basename.
     *
     * ⚠ CONTAINMENT IS THE DAEMON'S, NOT THIS CLIENT'S. `GET /v1/files/image`
     * resolves the path against its own allowlisted roots (uploads, the
     * scratchpad render dir, the session's cwd when [session] is given) and
     * answers 403 for everything else, plus 415 for a non-image type and 413 for
     * an oversized one. This side must never grow its own copy of that rule: two
     * opinions about what is readable is how one of them gets it wrong. Passing
     * [session] asks the daemon to consider that session's working directory —
     * it does not widen anything here.
     *
     * Throws like every other call on a non-2xx; the thumbnail loader turns that
     * into a remembered miss and a placeholder.
     */
    suspend fun imageBytes(path: String, session: String? = null): ByteArray {
        val q = StringBuilder("/v1/files/image?path=").append(path.encodeURLParameter())
        session?.takeIf { it.isNotBlank() }?.let { q.append("&session=").append(it.encodeURLParameter()) }
        val resp = fetch { build(q.toString(), HttpMethod.Get, Tier.NORMAL, null) }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, resp.bodyAsText())
        return resp.bodyAsBytes()
    }

    private fun uploadQuery(name: String?) = name?.let { "?name=" + it.encodeURLParameter() } ?: ""

    // --------------------------------------------------------- screen shares

    /** The open shares and those that ended in the last 24 h. A 404 is a daemon without them. */
    override suspend fun shares(): List<Share> = decode<ShareList>(call("/v1/shares")).shares

    /** The person's Accept: binds the share to this client (`X-Huginn-Client`). 409 when taken or ended. */
    override suspend fun acceptShare(id: String, target: String, name: String?, kind: String?): Share =
        decode<ShareEnvelope>(
            post("/v1/shares/${seg(id)}/accept", body = buildJsonObject {
                put("target", JsonPrimitive(target))
                name?.let { put("name", JsonPrimitive(it)) }
                kind?.let { put("kind", JsonPrimitive(it)) }
            }),
        ).share

    override suspend fun declineShare(id: String): Share =
        decode<ShareEnvelope>(post("/v1/shares/${seg(id)}/decline", body = JsonObject(emptyMap()))).share

    /**
     * The person's Stop, from any client. It never says `by: "client"`: every stop
     * withholds the frames the session was not handed yet, so a client calls it
     * only when the person asks, never at its own end (a screenshot's frame).
     */
    override suspend fun stopShare(id: String): Share =
        decode<ShareEnvelope>(post("/v1/shares/${seg(id)}/stop", body = JsonObject(emptyMap()))).share

    /** "Share screen": a watch of THIS client, accepted at once (no card), for [session]. */
    override suspend fun startShare(session: String, target: String, name: String?, kind: String?): Share =
        decode<ShareEnvelope>(
            post("/v1/shares", body = buildJsonObject {
                put("session", JsonPrimitive(session))
                put("kind", JsonPrimitive("watch"))
                put("reason", JsonPrimitive(Shares.OWN_REASON))
                put("client", buildJsonObject {
                    name?.let { put("name", JsonPrimitive(it)) }
                    kind?.let { put("kind", JsonPrimitive(it)) }
                })
                put("target", JsonPrimitive(target))
            }),
        ).share

    /**
     * One frame, raw (`image/jpeg` or `image/png`), with the share's headers. The
     * daemon checks the type against the magic bytes and the size against the
     * image, and takes it only from the client that accepted. Errors are an
     * answer here, not an exception: the capture loop decides on them.
     *
     * ⚠ A FRAME LOST ON THE WAY IS A SLOW RETRY, never a failure. appd cuts a
     * slow frame with a 408 and then destroys the socket, so a connection reset
     * or closed mid-body (here, or between huginn core and appd, which the core
     * answers with its own 502 `kind: "unreachable"`) is that same cut: wait,
     * re-encode smaller, retry. Nothing here may throw at the capture either: it
     * ends a share over an exception.
     *
     * ⚠ OkHttp would re-send a request answered 408 by itself, so the capture
     * never heard "smaller": both OkHttp transports hand the 408 back
     * (`HandBack408`, jvmShared).
     */
    override suspend fun sendShareFrame(id: String, frame: EncodedFrame, seq: Long, at: Long): FrameSend {
        val path = "/v1/shares/${seg(id)}/frames"
        val type = runCatching { ContentType.parse(frame.mime) }.getOrDefault(ContentType.Image.JPEG)
        return try {
            val resp = fetch {
                build(path, HttpMethod.Post, Tier.NORMAL, ByteArrayContent(frame.bytes, type))
                header("X-Huginn-Share-Seq", seq.toString())
                header("X-Huginn-Share-At", at.toString())
                header("X-Huginn-Share-Size", "${frame.width}x${frame.height}")
            }
            val code = resp.status.value
            when {
                resp.status.isSuccess() -> FrameSend.Sent
                code == 408 -> FrameSend.Retry(slow = true)
                code == 429 -> FrameSend.Retry(slow = false)
                code == 403 || code == 404 || code == 409 || code == 410 -> FrameSend.Refused
                else -> {
                    val text = resp.bodyAsText()
                    if (code == 502 && coreKind(text) == "unreachable") FrameSend.Retry(slow = true)
                    else FrameSend.Failed(errorFrom(code, text).message)
                }
            }
        } catch (e: CancellationException) {
            // The capture's own end (Stop, quit) goes through. One thrown from
            // inside the engine while the frame is still wanted is the link's.
            if (!currentCoroutineContext().isActive) throw e
            FrameSend.Retry(slow = true)
        } catch (e: IOException) {
            FrameSend.Retry(slow = true)
        } catch (e: Throwable) {
            FrameSend.Failed(e.message ?: "network error")
        }
    }

    /** The `kind` huginn core puts on its own error answers ("unreachable", "tls", ...), or null. */
    private fun coreKind(body: String): String? = runCatching {
        (json.parseToJsonElement(body) as? JsonObject)?.get("kind")?.let { (it as? JsonPrimitive)?.contentOrNull }
    }.getOrNull()

    /** Renames a chat; the title is the only field this touches. */
    suspend fun renameChat(id: String, title: String) {
        call("/v1/chats/${seg(id)}", HttpMethod.Patch, body = buildJsonObject { put("title", JsonPrimitive(title)) })
    }

    /**
     * The individual agents behind a fan-out, for the work detail sheet.
     *
     * @param all lifts the daemon's 45-minute recent-activity filter. The stream
     * picker passes it: its live chips would not need it, but the `…` pill folds
     * the SETTLED agents away rather than dropping them, and the whole point of
     * unfolding it is to reach a run that ended an hour ago. Off by default —
     * the work sheet asks "what is happening", which is a different question
     * with a much longer answer.
     */
    suspend fun sessionAgents(name: String, all: Boolean = false): AgentsInfo =
        decode(call("/v1/sessions/${seg(name)}/agents${if (all) "?all=1" else ""}"))

    /**
     * One agent's own transcript, paged exactly like the parent session's.
     *
     * A second stream needs its own cursor pair — the parent's offsets describe
     * a different file and a fan-out makes the parent's size lie about progress
     * — so this is deliberately a separate call rather than a filter on
     * [sessionTranscript].
     *
     * ⚠ [agentId] GOES THROUGH VERBATIM (url-encoded, nothing else). The list
     * route emits the BARE hex and the transcript route accepts it bare or
     * `agent-` prefixed; a client that "helpfully" added or stripped the prefix
     * would be a third opinion about an id it did not mint. `StreamPicker`'s
     * `shortId` is display only — it never reaches a URL.
     */
    suspend fun agentTranscript(
        name: String,
        agentId: String,
        offset: Long? = null,
        limit: Int = 400,
        until: Long? = null,
    ): TranscriptPage = decode<TranscriptPage>(call(
        "/v1/sessions/${seg(name)}/agents/${seg(agentId)}/transcript?limit=$limit" +
            (offset?.let { "&offset=$it" } ?: "") + (until?.let { "&until=$it" } ?: ""),
    )).withToolIds()

    /**
     * [offset] tails forward from a byte already read; [until] reads BACKWARDS,
     * returning the page that ends where the given one began.
     *
     * Pass a previous page's [TranscriptPage.windowStart] as [until] to walk into
     * history. Consecutive pages abut exactly — a windowStart is always a record
     * boundary — so nothing arrives twice and nothing falls between them.
     */
    suspend fun sessionTranscript(
        name: String,
        offset: Long? = null,
        limit: Int = 400,
        until: Long? = null,
    ): TranscriptPage = decode<TranscriptPage>(call(
        "/v1/sessions/${seg(name)}/transcript?limit=$limit" +
            (offset?.let { "&offset=$it" } ?: "") + (until?.let { "&until=$it" } ?: ""),
    )).withToolIds()

    /**
     * The person's own messages over the whole transcript, for the scroll ruler,
     * or NULL from a daemon older than the route: it answers 404 there, and the
     * history still pages without it (the ruler simply has nothing to mark).
     */
    suspend fun sessionTranscriptIndex(name: String): PersonIndex? = try {
        decode<PersonIndex>(call("/v1/sessions/${seg(name)}/transcript/index"))
    } catch (e: HuginnException) {
        if (e.code == 404) null else throw e
    }

    /** The same, for a chat: a headless run writes an ordinary transcript too. */
    suspend fun chatTranscript(
        id: String,
        offset: Long? = null,
        limit: Int = 400,
        until: Long? = null,
    ): TranscriptPage = decode<TranscriptPage>(call(
        "/v1/chats/${seg(id)}/transcript?limit=$limit" +
            (offset?.let { "&offset=$it" } ?: "") + (until?.let { "&until=$it" } ?: ""),
    )).withToolIds()

    /**
     * Literal text, then named keys (tmux send-keys names, server-validated).
     *
     * A [scratchpadId] reaches the pane as a PATH rather than as the page: the
     * daemon materialises it beside the store and names the file, because a pane
     * takes 8,000 characters and a page holds 100,000.
     */
    suspend fun sendKeys(
        name: String,
        text: String? = null,
        keys: List<String> = emptyList(),
        scratchpadId: String? = null,
        /**
         * Run [text] as a Claude Code shell-mode (`!`) command, on purpose (appd
         * 3.17): the server types the `!`, the command and Enter itself. One line,
         * no scratchpad — [com.silencelen.huginn.ui.ShellMode] is the rule that
         * decides it. The flag is sent only when true, so an older daemon sees the
         * body it always saw.
         *
         * ⚠ AND THE ENTER GOES WITH IT, whatever [keys] says (2026-11-03). This
         * dropped `keys` for a shell send ("Enter implied"), and the daemon reads
         * text that arrives WITHOUT an Enter as somebody typing in the live view:
         * it stamped the session and the draft guard held the command for five
         * seconds ("Queued · unsent text in the live view"). A shell command is
         * always run, so its body is always a composer send: text plus `Enter`,
         * and no other key.
         */
        shell: Boolean = false,
        /** See [meant]. */
        createdAt: Long? = null,
        /** Press nothing at a question (409 `asking`): an Interrupt by somebody who sees none, and Esc says no to it. */
        unlessAsking: Boolean = false,
    ): SendKeysResult {
        val sent = if (shell) listOf("Enter") else keys
        val payload = buildJsonObject {
            if (text != null) put("text", JsonPrimitive(text))
            if (sent.isNotEmpty()) put("keys", JsonArray(sent.map { JsonPrimitive(it) }))
            if (!shell) scratchpadId?.let { put("scratchpadId", JsonPrimitive(it)) }
            if (shell) put("shell", JsonPrimitive(true))
            if (unlessAsking) put("unlessAsking", JsonPrimitive(true))
        }
        val message = text != null || scratchpadId != null
        // A message goes with its Enter in one request, and the daemon types none where a shell is: it needs no turn.
        if ("Enter" in sent && message) return type(name, payload, createdAt)
        // Nor does Esc, which has to stop a run whatever hangs before it. Only the Enter of a text goes first: behind Esc it would be another key.
        if (!message && sent == listOf("Escape") && !turnsOf(name).enterComes) return type(name, payload, createdAt)
        return inTurn(linesNow(name)) { _, born -> type(name, payload, createdAt ?: born) }
    }

    private suspend fun type(name: String, body: Any, createdAt: Long? = null): SendKeysResult = decode(post(meant("/v1/sessions/${seg(name)}/keys", createdAt), body = body))

    /** What this app types into one session goes one after the other. */
    internal class Turns {
        val turn = Mutex()

        /** A line that may stand at the shell's prompt, as it is not through. */
        @Volatile var left: String? = null

        /** A text goes to the shell alone now, and its Enter comes after it. */
        @Volatile var enterComes = false

        /** How many presses there were, and each has its number. */
        private var presses = 0L

        /** The press [of] did not go through, when there had been [by] of them; [said] of those that waited behind it. */
        private class Stop(val of: Long, val by: Long, val said: HuginnException)
        private val stops = ArrayDeque<Stop>()

        fun press(): Long = synchronized(stops) { ++presses }

        fun stop(of: Long) = synchronized(stops) {
            if (stops.size == STOPS_KEPT) stops.removeFirst()
            stops += Stop(of, presses, HuginnException(0, SendQueue.notBehind(atPrompt = left != null)))
        }

        /** The press [of] is tried once more, for its session has another name by now ([SentTo.sends]): what came of it the first time holds nothing up. */
        fun goesAgain(of: Long) = synchronized(stops) { stops.removeAll { it.of == of }; Unit }

        /** What stopped in front of the press [mine] after that was made: nobody had seen it by then. One that came after it does not hold it up. */
        fun stopsBefore(mine: Long): HuginnException? = synchronized(stops) { stops.lastOrNull { it.of < mine && mine <= it.by }?.said }
    }

    /** One press for a session, in the order of all of them there, whatever the session is called by the time it is typed. That session began at [born], as the last list had it. */
    class LinesThen internal constructor(internal val turns: Turns, internal val press: Long, internal val born: Long?)

    /** As Send is pressed, for a line that has to wait before it comes to [sendLine]: what stops meanwhile has stopped in front of it all the same. */
    fun linesNow(name: String): LinesThen = turnsOf(name).let { LinesThen(it, it.press(), begins[name]) }

    private val turnsIn = HashMap<String, Turns>()

    /** When each session began, as the last list had it. */
    @Volatile private var begins: Map<String, Long> = emptyMap()

    private fun turnsOf(name: String): Turns = synchronized(turnsIn) { turnsIn.getOrPut(name) { Turns() } }

    /**
     * Types when everything that was to be typed into the session before it is through, in the order of the calls.
     *
     * Not when one of those stopped while this one waited for it: behind a text that stands at a shell's prompt the two would be
     * one command, and what is typed after a line is mostly meant to follow it.
     *
     * @param types is told when the session began that it is for, where it had to wait: ⚠ that one can have ended meanwhile, and another one
     *   have its name ([meant])
     */
    private suspend fun <T> inTurn(pressed: LinesThen, types: suspend (Turns, born: Long?) -> T): T {
        val turns = pressed.turns
        val waits = !turns.turn.tryLock()
        if (waits) turns.turn.lock()
        try {
            // It has stopped in front of the next ones by that, too.
            turns.stopsBefore(pressed.press)?.let { turns.stop(of = pressed.press); throw it }
            turns.goesAgain(pressed.press)
            try {
                return types(turns, pressed.born.takeIf { waits || turns.left != null })
            } catch (e: Exception) {
                if (e !is CancellationException) turns.stop(of = pressed.press)
                throw e
            }
        } finally {
            turns.turn.unlock()
        }
    }

    /**
     * A line from the Screen tab, for whatever reads the pane there: [text] and its Enter, in one request.
     *
     * Where only a shell is left in the pane the daemon refuses that (409, reason `shell`): a message for Claude would run as a
     * command. Whoever saw the shell when they pressed Send ([seen], what the tab showed then) means it, so the text goes once
     * more, alone, and then its Enter: once, and for that reason only. Claude Code can end in the moment of the press: what was
     * sent to it stays refused. So does what was typed before the refusal ([HuginnException.typed]), or it would stand there
     * twice, and there is no Enter while it is still held ([SendKeysResult.landed]). Nothing else that is typed into the session
     * from here gets between the two ([inTurn]). Where they are not both through it is a [LeftAtPromptException], but for a text
     * that is certainly not there: that is a send that failed.
     *
     * No line is typed behind one that still stands at the prompt, whenever it is sent: the two would be one command. Whoever
     * sends it can have seen nothing yet of what became of the last one, so the pane is looked at for that. The daemon can still
     * be about to type that one when this app is told that the connection broke: so the next one waits a moment, and the look
     * comes after its refusal, as the daemon goes by the order in which it is asked.
     */
    suspend fun sendLine(
        name: String, text: String, seen: Screen?, /** See [meant]. */ createdAt: Long? = null, /** See [linesNow]. */ pressed: LinesThen? = null,
    ): SendKeysResult = (pressed ?: linesNow(name)).let { mine -> inTurn(mine) { turns, born ->
        if (turns.left != null) delay(TYPED_BY_THEN_MS)
        val enter = JsonArray(listOf(JsonPrimitive("Enter"))); val since = createdAt ?: born
        try {
            type(name, buildJsonObject { put("text", JsonPrimitive(text)); put("keys", enter) }, since).also { if (it.landed) turns.left = null }
        } catch (refused: HuginnException) {
            if (refused.typed) turns.left = text
            if (refused.code != 409 || refused.reason != "shell" || refused.typed || !PanePreview.showsShell(seen)) throw refused
            turns.left?.let { if (PanePreview.standsAtCursor(screen(name), it)) throw HuginnException(0, SendQueue.notBehind(atPrompt = true)) }
            turns.left = null
            // Both or neither: whoever leaves the view in between would leave a command at the prompt that never runs.
            withContext(NonCancellable) {
                turns.enterComes = true
                try {
                    val typed = typeOnce(name, buildJsonObject { put("text", JsonPrimitive(text)) }, since, refused = null, lost = Left.MAYBE)
                    if (typed.landed) typeOnce(name, buildJsonObject { put("keys", enter) }, since, refused = Left.WITHOUT_ENTER, lost = Left.MAYBE_RUN)
                    else { turns.left = text; turns.stop(of = mine.press) }
                    typed
                } catch (left: LeftAtPromptException) {
                    turns.left = text
                    throw left
                } finally {
                    turns.enterComes = false
                }
            }
        }
    } }

    /** One half of a line for a shell. Where it is not through the text is where [refused] says, or [lost] if it went out and no answer came. */
    private suspend fun typeOnce(name: String, half: JsonObject, since: Long?, refused: Left?, lost: Left): SendKeysResult {
        val body = OnceBody(json.encodeToString(JsonObject.serializer(), half), jsonMedia)
        return try {
            type(name, body, since)
        } catch (e: Exception) {
            val left = when {
                // The core says it in an answer of its own when the break is on its side of the link.
                e is HuginnException -> if (arrivalUnknown(e)) lost else refused
                // A request without its text does nothing, however its connection ended.
                !body.asked -> refused
                else -> lost
            }
            if (left != null) throw LeftAtPromptException(left, e)
            throw if (e is BrokeOffException) NeverLeftException(e.cause?.message, e) else e
        }
    }

    /**
     * What the daemon is still holding for this session, and what it is waiting
     * on. Cheap: the in-memory queue and a cached gate result, no transcript.
     *
     * A poll rather than a stream on purpose — the send outlives the socket, and
     * two clients can have the same session open.
     */
    suspend fun typingStatus(name: String): TypingState =
        decode(call("/v1/sessions/${seg(name)}/typing"))

    // ---- queue edits (appd 3.22.0): one queued message, deleted or reworded

    /**
     * Deletes one queued message of a session: a send appd still holds (the send
     * answer's [SendKeysResult.sendId]) or an item of Claude Code's own queue
     * ([CcQueueItem.id]). The answer is the daemon's word for what happened, plus
     * the fresh [CcQueue]; see [QueueEditResult]. An older daemon answers
     * [QueueEditResult.unsupported] instead of throwing.
     */
    suspend fun deleteQueued(name: String, id: String): QueueEditResult =
        queueEdit("/v1/sessions/${seg(name)}/queued/${queueId(id)}/delete", null)

    /**
     * Rewords one queued message of a session; empty [text] deletes it (the daemon's rule). [was]: what it said when somebody began
     * to change it; if another device has changed it since, nothing is changed and the answer is `changed`, with what it says now.
     */
    suspend fun editQueued(name: String, id: String, text: String, was: String? = null): QueueEditResult =
        queueEdit("/v1/sessions/${seg(name)}/queued/${queueId(id)}/edit", text, was)

    /** All of one message the server holds, for changing it. A 404 says with its `result` that it does not wait here any more. */
    suspend fun heldMessage(name: String, id: String): HeldMessage = decode(call("/v1/sessions/${seg(name)}/queued/${queueId(id)}"))

    /** The whole of a plan that came cut. A 404: it is not waiting any more, or the server is older than the route. */
    suspend fun wholePlan(name: String, id: String): WholePlan = decode(call("/v1/sessions/${seg(name)}/questions/${seg(id)}/plan"))

    /**
     * Closes the side question (`/btw`) [id] names on session [name]: appd sends
     * Esc only when a read of the pane taken right before the send still shows that
     * overlay. A 409 is an answer, not a failure ([SideDismiss.reason]).
     */
    suspend fun dismissSide(name: String, id: String): SideDismiss {
        val body = buildJsonObject { put("id", JsonPrimitive(id)) }
        val resp = fetch { build("/v1/sessions/${seg(name)}/side/dismiss", HttpMethod.Post, Tier.NORMAL, body) }
        val raw = resp.bodyAsText()
        if (!resp.status.isSuccess() && resp.status.value != 409) throw errorFrom(resp.status.value, raw)
        return decode(raw)
    }

    /** Deletes one message waiting in a chat's queue, by its [TranscriptEvent.pendingId]. */
    suspend fun deleteChatPending(chatId: String, pendingId: String): QueueEditResult =
        queueEdit("/v1/chats/${seg(chatId)}/pending/${queueId(pendingId)}/delete", null)

    /** Rewords one message waiting in a chat's queue; empty [text] deletes it. */
    suspend fun editChatPending(chatId: String, pendingId: String, text: String): QueueEditResult =
        queueEdit("/v1/chats/${seg(chatId)}/pending/${queueId(pendingId)}/edit", text)

    /** The daemon's ids are twelve lowercase hex; anything else is a bug here, never a path. */
    private fun queueId(id: String): String {
        require(QUEUE_ID.matches(id)) { "not a queue id: $id" }
        return id
    }

    /**
     * ⚠ A 404 MEANS TWO THINGS HERE. The route answers `no such session` /
     * `no such chat` for a target that is gone — a real failure, thrown with the
     * daemon's sentence. An older daemon has no route and falls through to its
     * generic `not found`; that is [QueueEditResult.unsupported], so the caller
     * can stop offering the actions for this server.
     */
    private suspend fun queueEdit(path: String, text: String?, was: String? = null): QueueEditResult {
        val body = buildJsonObject { if (text != null) put("text", JsonPrimitive(text)); if (was != null) put("was", JsonPrimitive(was)) }
        val resp = fetch { build(path, HttpMethod.Post, Tier.NORMAL, body) }
        val raw = resp.bodyAsText()
        if (resp.status.value == 404) {
            val err = errorFrom(404, raw)
            if (err.message.startsWith("no such")) throw err
            return QueueEditResult.unsupported()
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, raw)
        return decode(raw)
    }

    // ⚠ NO `cancelTyping`. `/v1/sessions/:name/typing` is GET-only — there has
    // never been a DELETE — so the method that used to sit here 404'd on every
    // daemon it was ever shipped against. It had no call site, which is the only
    // reason nobody found out. Do not re-add it without the route.

    // ------------------------------------------------------------- chats

    // ---- devices: other machines that can run a chat in their context

    suspend fun devices(): List<Device> = decode<DeviceList>(call("/v1/devices")).devices

    suspend fun device(id: String): Device = decode(call("/v1/devices/${seg(id)}"))

    suspend fun deleteDevice(id: String) {
        call("/v1/devices/${seg(id)}", HttpMethod.Delete)
    }

    /**
     * Enrols this machine, or re-enrols it.
     *
     * Passing the id back is what keeps a restart from leaving a ghost in the
     * list; the daemon keeps the original enrolment date and updates the rest.
     */
    suspend fun registerDevice(
        name: String,
        platform: String,
        scope: String,
        id: String? = null,
        root: String? = null,
        version: String? = null,
        locked: Boolean = false,
        machine: String? = null,
        /**
         * Whether a lock withdraws anything on this machine — the "Keep act mode
         * while locked" setting, so the daemon's pre-check reaches the verdict
         * the runner would.
         *
         * ⚠ NULL IS "DID NOT SAY", NOT "NO". Every client older than the setting
         * sends nothing, and the daemon keeps what it already knew rather than
         * labelling those machines as having chosen the default. `false` is a
         * real answer and has to travel: it is how turning the setting back OFF
         * reaches the pre-check.
         */
        actWhileLocked: Boolean? = null,
    ): Device = decode(
        post("/v1/devices", body = buildJsonObject {
            put("name", JsonPrimitive(name))
            put("platform", JsonPrimitive(platform))
            put("scope", JsonPrimitive(scope))
            put("locked", JsonPrimitive(locked))
            actWhileLocked?.let { put("actWhileLocked", JsonPrimitive(it)) }
            if (id != null) put("id", JsonPrimitive(id))
            if (root != null) put("root", JsonPrimitive(root))
            if (version != null) put("version", JsonPrimitive(version))
            // The box this row belongs to, so a renamed device still folds
            // into one machine object with its serving sibling.
            if (machine != null) put("machine", JsonPrimitive(machine))
        }),
    )

    /** Still here, and this is what I am willing to do now. */
    suspend fun deviceBeat(
        id: String,
        locked: Boolean? = null,
        scope: String? = null,
        version: String? = null,
        /**
         * Rides the beat for the same reason the scope does: both are edited on
         * the machine, and the only thing that re-registers is a restart. A
         * narrowing that waited for one would leave the daemon offering act on a
         * box whose owner revoked it, for as long as the client stayed open.
         */
        actWhileLocked: Boolean? = null,
    ): BeatResult = decode(
        post("/v1/devices/${seg(id)}/beat", body = buildJsonObject {
            locked?.let { put("locked", JsonPrimitive(it)) }
            scope?.let { put("scope", JsonPrimitive(it)) }
            version?.let { put("version", JsonPrimitive(it)) }
            actWhileLocked?.let { put("actWhileLocked", JsonPrimitive(it)) }
        }),
    )

    /**
     * Waits for the next job, up to [waitS] seconds. Null means nothing came.
     *
     * Tier.WATCH, because this connection is SUPPOSED to be silent for most of its
     * life — the normal read timeout would tear down a healthy poll and make the
     * device look like it kept dropping off.
     */
    suspend fun pollWork(id: String, waitS: Int = 25, locked: Boolean? = null): DeviceWork? {
        val q = StringBuilder("/v1/devices/${seg(id)}/work?wait=$waitS")
        if (locked != null) q.append("&locked=").append(if (locked) "1" else "0")
        return decode<WorkEnvelope>(call(q.toString(), tier = Tier.WATCH)).work
    }

    /**
     * Posts results for a run.
     *
     * Batches, not one long chunked upload: a home network drops, and a dropped
     * stream is indistinguishable from a finished run. Short posts with an explicit
     * terminal frame make the ending something this device states.
     */
    suspend fun postWorkEvents(
        deviceId: String,
        workId: String,
        lines: List<String>,
        done: Boolean = false,
        exitCode: Int? = null,
        error: String? = null,
        locked: Boolean? = null,
    ): EventsAck = decode(
        post("/v1/devices/${seg(deviceId)}/work/${seg(workId)}/events", body = buildJsonObject {
            put("lines", JsonArray(lines.map { JsonPrimitive(it) }))
            if (done) put("done", JsonPrimitive(true))
            exitCode?.let { put("exitCode", JsonPrimitive(it)) }
            error?.let { put("error", JsonPrimitive(it)) }
            locked?.let { put("locked", JsonPrimitive(it)) }
        }),
    )

    // ---- rounds: work the host does on a schedule

    suspend fun rounds(): List<Round> = decode<RoundList>(call("/v1/rounds")).rounds

    suspend fun round(id: String): Round = decode(call("/v1/rounds/${seg(id)}"))

    /**
     * Sent field by field rather than by serialising [RoundSchedule] whole: the
     * daemon validates the shape per kind, and an `interval` carrying a stray
     * `days: []` or a `weekly` carrying a null `everyMinutes` is a request that
     * says more than it means.
     */
    private fun scheduleJson(s: RoundSchedule): JsonObject = buildJsonObject {
        put("kind", JsonPrimitive(s.kind))
        s.at?.let { put("at", JsonPrimitive(it)) }
        s.tz?.let { put("tz", JsonPrimitive(it)) }
        if (s.days.isNotEmpty()) put("days", JsonArray(s.days.map { JsonPrimitive(it) }))
        if (s.dates.isNotEmpty()) put("dates", JsonArray(s.dates.map { JsonPrimitive(it) }))
        s.everyMinutes?.let { put("everyMinutes", JsonPrimitive(it)) }
    }

    /**
     * @param goal what "done" means, as a completion test the run is asked to
     *   answer. Empty is legitimate — a Round that reports on something has no
     *   finish line — but it is the difference between a report and a verdict,
     *   so it is second in the list rather than buried at the end.
     * @param host a device id, or null for the huginn host. Checked at CREATION
     *   rather than at 3am on a Sunday: an `act` Round pinned to a look-only
     *   machine is refused now instead of failing every week with nobody watching.
     */
    suspend fun createRound(
        title: String,
        prompt: String,
        schedule: RoundSchedule,
        goal: String = "",
        mode: String = "ask",
        notifyWhen: String = "attention",
        model: String? = null,
        effort: String? = null,
        catchUp: Boolean = false,
        host: String? = null,
    ): Round = decode(
        post("/v1/rounds", body = buildJsonObject {
            put("title", JsonPrimitive(title))
            put("prompt", JsonPrimitive(prompt))
            put("schedule", scheduleJson(schedule))
            if (goal.isNotBlank()) put("goal", JsonPrimitive(goal))
            put("mode", JsonPrimitive(mode))
            put("notifyWhen", JsonPrimitive(notifyWhen))
            if (model != null) put("model", JsonPrimitive(model))
            if (effort != null) put("effort", JsonPrimitive(effort))
            if (catchUp) put("catchUp", JsonPrimitive(true))
            if (host != null) put("host", JsonPrimitive(host))
        }),
    )

    /** Only what is passed is changed; anything omitted is left alone. */
    suspend fun updateRound(
        id: String,
        enabled: Boolean? = null,
        title: String? = null,
        prompt: String? = null,
        schedule: RoundSchedule? = null,
        goal: String? = null,
        mode: String? = null,
        notifyWhen: String? = null,
        catchUp: Boolean? = null,
        host: String? = null,
        // The daemon's PATCH accepted these all along; the client never offered
        // them, so a Round's model and effort were unchangeable for its whole
        // life. Null leaves each alone; an empty string clears back to the host
        // default (the goal-clearing precedent: blank is the only way to say
        // "no particular model any more").
        model: String? = null,
        effort: String? = null,
    ): Round = decode(
        call("/v1/rounds/${seg(id)}", HttpMethod.Patch, body = buildJsonObject {
            enabled?.let { put("enabled", JsonPrimitive(it)) }
            title?.let { put("title", JsonPrimitive(it)) }
            prompt?.let { put("prompt", JsonPrimitive(it)) }
            schedule?.let { put("schedule", scheduleJson(it)) }
            // Sent even when blank, unlike create: clearing a goal is a real edit,
            // and "omit what you do not mean to change" makes blank the only way
            // to say "this Round no longer has a finish line".
            goal?.let { put("goal", JsonPrimitive(it)) }
            mode?.let { put("mode", JsonPrimitive(it)) }
            notifyWhen?.let { put("notifyWhen", JsonPrimitive(it)) }
            catchUp?.let { put("catchUp", JsonPrimitive(it)) }
            host?.let { put("host", JsonPrimitive(it)) }
            model?.let { put("model", JsonPrimitive(it)) }
            effort?.let { put("effort", JsonPrimitive(it)) }
        }),
    )

    suspend fun deleteRound(id: String) {
        call("/v1/rounds/${seg(id)}", HttpMethod.Delete)
    }

    /**
     * A better draft of one Round field, written by a model and returned as a
     * PROPOSAL — this never saves anything, and there is no id because the Round
     * may not exist yet.
     *
     * The whole draft is sent, not just the field being rewritten: the goal only
     * makes sense next to the prompt, and both only make sense next to the mode,
     * which decides whether the run may change anything at all.
     *
     * Tier.POLL, like suggestions: the host runs a real model call for this and it
     * can take several seconds, which the 30s default would sometimes clip into a
     * timeout that looks like a broken button.
     *
     * @param field "prompt" or "goal". The daemon refuses anything else with a 400 —
     *   the one case here that IS an exception rather than a [PolishResult.error].
     */
    suspend fun polishRound(
        field: String,
        title: String = "",
        prompt: String = "",
        goal: String = "",
        mode: String = "ask",
    ): PolishResult = decode(
        post("/v1/rounds/polish", Tier.POLL, buildJsonObject {
            put("field", JsonPrimitive(field))
            put("title", JsonPrimitive(title))
            put("prompt", JsonPrimitive(prompt))
            put("goal", JsonPrimitive(goal))
            put("mode", JsonPrimitive(mode))
        }),
    )

    /** Fires the Round now. The report arrives the same way a scheduled one does. */
    suspend fun runRound(id: String): RoundRunStarted = decode(post("/v1/rounds/${seg(id)}/run"))

    /**
     * "I have read this and dealt with it" — or, with false, "no I have not".
     *
     * Marks the RUN, never the Round, so firing again produces a report nobody
     * has answered yet. The report itself is untouched: this records that
     * somebody saw it, and never edits what it said.
     */
    suspend fun ackRound(id: String, acknowledged: Boolean = true): Round =
        // ⚠ A JsonObject, never a Map. This was the one call that passed a Kotlin
        // Map, and [build] has no serializer for one: Ktor refused it before it
        // left the device ("Fail to prepare request body … Content-Type: null"),
        // so Mark done had never once reached the daemon (found 2026-10-01).
        decode(post("/v1/rounds/${seg(id)}/ack", body = buildJsonObject { put("acknowledged", JsonPrimitive(acknowledged)) }))

    // ---- scratchpads: the user's own pages, quoted into a message on request

    /**
     * Every page, without any of their text.
     *
     * ALSO THE FEATURE PROBE. A daemon older than scratchpads has no such route
     * and answers 404, and both clients hide every scratchpad control on that
     * rather than parsing a version — same shape as the silent-404 refreshRounds
     * precedent, and for the same reason: a version string is a claim about what
     * a build contains, while a 404 is the route itself answering.
     */
    suspend fun scratchpads(): List<Scratchpad> = decode<ScratchpadList>(call("/v1/scratchpads")).pads

    /** One page, with its content and the rev a save must carry back. */
    suspend fun scratchpad(id: String): Scratchpad = decode(call("/v1/scratchpads/${seg(id)}"))

    suspend fun createScratchpad(name: String, content: String = ""): Scratchpad = decode(
        post("/v1/scratchpads", body = buildJsonObject {
            put("name", JsonPrimitive(name))
            if (content.isNotEmpty()) put("content", JsonPrimitive(content))
        }),
    )

    /**
     * The autosave, and the one call here that treats a non-2xx as an answer.
     *
     * A 409 means the other device saved first. It is not a failure — it arrives
     * carrying the current text and its rev, which is everything the editor needs
     * to adopt it — so it comes back as [ScratchpadSave.conflict] rather than as a
     * throw. Every other status still throws, because a 400 about a name IS a
     * refusal and belongs on the failure path.
     */
    suspend fun saveScratchpad(
        id: String,
        rev: Int,
        name: String? = null,
        content: String? = null,
    ): ScratchpadSave {
        val body = buildJsonObject {
            put("rev", JsonPrimitive(rev))
            name?.let { put("name", JsonPrimitive(it)) }
            content?.let { put("content", JsonPrimitive(it)) }
        }
        val resp = fetch { build("/v1/scratchpads/${seg(id)}", HttpMethod.Patch, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) return ScratchpadSave(decode(text), conflict = true)
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return ScratchpadSave(decode(text), conflict = false)
    }

    suspend fun deleteScratchpad(id: String) {
        call("/v1/scratchpads/${seg(id)}", HttpMethod.Delete)
    }

    suspend fun chats(): List<Chat> = decode<ChatList>(call("/v1/chats")).chats

    /**
     * @param host a device id, or null for this host. Checked at CREATION rather
     *   than at the first message, so "that machine is asleep" is answered by the
     *   button that made the chat instead of by a message that seems to vanish.
     */
    suspend fun createChat(
        mode: String,
        model: String? = null,
        effort: String? = null,
        host: String? = null,
    ): Chat {
        val body = buildJsonObject {
            put("mode", JsonPrimitive(mode))
            if (model != null) put("model", JsonPrimitive(model))
            if (effort != null) put("effort", JsonPrimitive(effort))
            if (host != null) put("host", JsonPrimitive(host))
        }
        return decode(post("/v1/chats", body = body))
    }

    /**
     * Model, effort, mode and fast mode apply to the chat's NEXT turn.
     *
     * @param fast tri-state: null leaves the chat's choice alone; [ChatFast.DEFAULT]
     *   sends an explicit JSON null, which is how the host default is restored
     *   (an absent key would mean "no change", so it cannot be the same thing).
     */
    suspend fun updateChat(
        id: String,
        model: String? = null,
        effort: String? = null,
        mode: String? = null,
        fast: ChatFast? = null,
    ): ChatDetail {
        val body = buildJsonObject {
            if (model != null) put("model", JsonPrimitive(model))
            if (effort != null) put("effort", JsonPrimitive(effort))
            if (mode != null) put("mode", JsonPrimitive(mode))
            if (fast != null) put("fast", fast.wire?.let { JsonPrimitive(it) } ?: JsonNull)
        }
        return decode(call("/v1/chats/${seg(id)}", HttpMethod.Patch, body = body))
    }

    /** @param mid asks whether the chat has had the message that was sent with this name ([ChatDetail.got]) */
    suspend fun chat(id: String, mid: String? = null): ChatDetail = decode(call("/v1/chats/${seg(id)}${mid?.let { "?mid=${seg(it)}" }.orEmpty()}"))

    suspend fun deleteChat(id: String) {
        call("/v1/chats/${seg(id)}", HttpMethod.Delete)
    }

    /**
     * Delete this chat only if nothing was ever sent in it: what leaving an
     * empty chat does. The daemon decides (appd 3.13.1) and answers 409 when
     * the chat is not empty, which this reports as a [HuginnError] like any
     * refusal; an older daemon ignores the query and would delete regardless,
     * so callers check [com.silencelen.huginn.ui.ChatRules.leftEmpty] first.
     */
    suspend fun deleteChatIfEmpty(id: String) {
        call("/v1/chats/${seg(id)}?ifEmpty=1", HttpMethod.Delete)
    }

    suspend fun cancelChat(id: String) {
        post("/v1/chats/${seg(id)}/cancel")
    }

    /**
     * Posts a message and streams the run. Emits until the run ends; collecting
     * side cancellation aborts the HTTP call but NOT the server-side run, which
     * is deliberate: locking the phone must not kill Claude mid-task. Reattach
     * with [streamChat].
     *
     * @param mid a name for this message, by which [chat] finds it where no answer came ([ChatArrival])
     */
    fun sendMessage(id: String, text: String, scratchpadId: String? = null, mid: String? = null): Flow<ChatEvent> =
        sse("/v1/chats/${seg(id)}/messages?stream=1", HttpMethod.Post, messageBody(text, scratchpadId, mid))

    /**
     * Posts a message to a chat that is already running. The server queues it and
     * delivers it when the current run ends; there is no stream to follow because
     * the reply belongs to a future run.
     *
     * A [scratchpadId] here is composed by the daemon AT RECEIPT and stored
     * already-composed, so the queued message quotes the page as it read when Send
     * was pressed rather than as it reads whenever the queue happens to drain.
     *
     * @param mid see [sendMessage]
     */
    suspend fun queueMessage(id: String, text: String, scratchpadId: String? = null, mid: String? = null) {
        post("/v1/chats/${seg(id)}/messages", body = messageBody(text, scratchpadId, mid))
    }

    /**
     * ABSENT means no page at all, which is not the same as naming Main.
     *
     * The daemon falls back to Main only for a reference it was actually asked
     * for; omitting the field is how a message says it carries none. Sending
     * `null` explicitly would read the same way to `explicitNulls = false`, so the
     * field is simply not built.
     */
    private fun messageBody(text: String, scratchpadId: String?, mid: String?): JsonObject = buildJsonObject {
        put("text", JsonPrimitive(text))
        scratchpadId?.let { put("scratchpadId", JsonPrimitive(it)) }
        mid?.let { put("mid", JsonPrimitive(it)) }
    }

    /** Reattaches to an in-flight run, replaying events after [since] (0 = all). */
    fun streamChat(id: String, since: Long = 0): Flow<ChatEvent> =
        sse("/v1/chats/${seg(id)}/stream?since=$since", HttpMethod.Get, null)

    private fun jsonBody(vararg pairs: Pair<String, String>) =
        buildJsonObject { pairs.forEach { (k, v) -> put(k, JsonPrimitive(v)) } }

    /**
     * Minimal SSE reader. Frames are `event:`/`data:` lines terminated by a blank
     * line; `: ping` comment frames (the server heartbeat) are skipped.
     *
     * Hand-rolled over the response's byte channel rather than Ktor's SSE plugin.
     * The plugin joins multi-line `data:` with newlines, surfaces comments as a
     * field on an event rather than as an event, and — the deciding one — hides
     * whether the body ended on a frame boundary or mid-line, which is precisely
     * how these readers tell a finished stream from a dropped link. See
     * [SseLines]; the shape below is the same loop the app has run since 2.0.
     */
    private fun sse(path: String, method: HttpMethod, body: JsonObject?): Flow<ChatEvent> = flow {
        // Whether huginn has said that it took what this carries.
        var taken = false
        val link = link()
        try {
            http().prepareRequest { build(path, method, Tier.STREAM, body) }.execute { resp ->
                if (!resp.status.isSuccess()) {
                    val said = errorFrom(resp.status.value, resp.bodyAsText()).message
                    emit(ChatEvent.Failure(said, if (arrivalUnknown(said)) ChatEvent.Sent.MAYBE else ChatEvent.Sent.NO))
                    return@execute
                }
                taken = true
                // Not a stream: the chat is at work, by another device's doing, and the message waits there.
                if (resp.status == HttpStatusCode.Accepted) { emit(ChatEvent.Queued); return@execute }
                val lines = SseLines(resp.bodyAsChannel())
                var event: String? = null
                val data = StringBuilder()
                while (true) {
                    val line = lines.next() ?: break
                    when {
                        line.startsWith(":") -> Unit                 // heartbeat comment
                        line.startsWith("event:") -> event = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> data.appendSseData(line.removePrefix("data:").trim())
                        line.startsWith("id:") -> Unit
                        line.isEmpty() -> {
                            if (event != null) {
                                parse(event, data.toString())?.let { emit(it) }
                                if (event == "done") return@execute
                            }
                            event = null; data.setLength(0)
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (method == HttpMethod.Get || e !is IOException) emit(ChatEvent.Failure(e.message ?: "stream ended"))
            else if (taken) emit(ChatEvent.Failure(e.message ?: "stream ended", ChatEvent.Sent.YES))
            else if (link.brokeOff(e)) {
                note("${method.value} ${routeOnly(path)}: the connection broke before the answer began")
                link.forgetConnections()
                emit(ChatEvent.Failure(BROKE_OFF_SENT, ChatEvent.Sent.MAYBE))
            } else emit(ChatEvent.Failure(notSent(e)))
        }
        // UNLIMITED because the producer is the socket reader and the collector is
        // the main thread. This started as a callbackFlow whose default capacity is
        // 64 and whose trySend DROPS silently when full: reattaching to a running
        // chat replays up to 4000 buffered events in one burst, so deltas — and even
        // the `done` frame that triggers the transcript reload — were being
        // discarded during a single 16ms frame, leaving a half-rendered answer that
        // only a screen change fixed.
        //
        // The Ktor port changed the FAILURE MODE, not the need. `flow` + `buffer`
        // suspends the producer instead of dropping, so a bounded buffer would now
        // cost frames' worth of latency rather than the frames themselves — but the
        // producer here is the socket reader, and stalling it behind a Compose
        // recomposition backs the pressure all the way up to the daemon's writer.
        // Unbounded keeps the socket draining at the socket's pace. Pinned by
        // SseTest's two burst tests; do not shrink it without reading them.
    }.buffer(Channel.UNLIMITED).flowOn(huginnIoDispatcher)

    private fun parse(event: String, data: String): ChatEvent? {
        val obj = runCatching { json.decodeFromString<JsonObject>(data) }.getOrNull()
        // `content` on a primitive gives the raw lexeme for numbers/booleans too,
        // which is what the toLongOrNull/toDoubleOrNull conversions below want.
        fun str(k: String) = runCatching { obj?.get(k)?.jsonPrimitive?.content }.getOrNull()
        return when (event) {
            "started" -> ChatEvent.Started(str("chatId") ?: "")
            "delta" -> ChatEvent.Delta(str("text") ?: return null)
            "assistant" -> ChatEvent.Assistant(str("text") ?: return null)
            "tool_start" -> ChatEvent.ToolStart(str("name") ?: "tool")
            "tool" -> ChatEvent.Tool(str("name") ?: "tool", str("input"))
            "result" -> ChatEvent.Result(
                ok = str("ok") != "false",
                durationMs = str("durationMs")?.toLongOrNull(),
                costUsd = str("costUsd")?.toDoubleOrNull(),
            )
            "error" -> ChatEvent.Failure(str("text") ?: "error")
            "questions" -> ChatEvent.Questions(
                runCatching { obj?.let { json.decodeFromJsonElement(SessionQuestions.serializer(), it).questions } }
                    .getOrNull().orEmpty(),
            )
            "done" -> ChatEvent.Done
            else -> null
        }
    }


    // ---- projects: a cluster of sessions with roles, and the pages this host serves
    //
    // ⚠ TWO ROUTES HERE ANSWER A 404 WITH NULL RATHER THAN A THROW, and that is
    // the feature probe. Both branches shipped after a lot of daemons were
    // already installed, and a client that greeted every one of them with a red
    // error would be reporting the absence of something nobody asked for. Null
    // means "this daemon has never heard of projects"; an EMPTY LIST means the
    // feature is there and you have none. The shells hide every control on the
    // first and draw an empty state on the second — the same shape as
    // [scratchpads]'s silent 404, made explicit because there are two of them
    // now and "it threw" is a poor way to carry a fact this load-bearing.
    //
    // ⚠⚠ AND THREE MORE ANSWER A 409 WITH A VALUE. An untrusted working
    // directory, a spawn under the headroom arbiter's STOP, a save that lost a
    // race: each arrives with the whole fix or the whole current state inside
    // it, and each is a state of the house rather than a fault in the request.

    /** A GET whose 404 is an answer: null, not an exception. */
    private suspend fun probeGet(path: String): String? {
        val resp = fetch { build(path, HttpMethod.Get, Tier.NORMAL, null) }
        val text = resp.bodyAsText()
        if (resp.status.value == 404) return null
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return text
    }

    /**
     * Every project and the host's cap, or NULL when this daemon has no projects
     * feature at all.
     *
     * ⚠ NULL AND EMPTY ARE DIFFERENT ANSWERS. See the block comment above.
     *
     * @param all include archived projects. The daemon leaves them out otherwise,
     *   because `archived` is terminal and a tree that kept them would only grow.
     */
    suspend fun projects(all: Boolean = false): ProjectList? =
        probeGet(if (all) "/v1/projects?all=1" else "/v1/projects")?.let { decode<ProjectList>(it, read = true) }

    /**
     * One project: the record, the row the tree draws, and every member's live
     * state.
     *
     * ONE DECODE OF ONE BODY. The route answers the `{project, row, live}`
     * envelope — it used to spread the record into the top level, which cost two
     * passes over the same text and would have let a project field called `row`
     * or `live` overwrite the daemon's own.
     */
    suspend fun project(id: String): ProjectDetail = decode(call("/v1/projects/${seg(id)}"))

    /** The members' overviews, summed. Polled while the dashboard is on screen. */
    suspend fun projectDashboard(id: String): ProjectDashboard =
        decode(call("/v1/projects/${seg(id)}/dashboard"))

    /**
     * Start a project: the daemon launches its lead session and types the brief
     * into it.
     *
     * [brief] is not optional and is not a description — it is the WHOLE first
     * message the lead receives, and the thing it sizes the project from.
     *
     * ⚠ THE 409 IS AN ANSWER, NOT A THROW. The commonest refusal is a working
     * directory Claude Code has not been trusted in, and the daemon's sentence
     * about it IS the fix — so it comes back as [ProjectCreated.refusal] for the
     * sheet to show under the field, with everything the person typed still in
     * it. Every other status still throws, because a 400 about a name is a
     * refusal of the request rather than a state of the house.
     */
    suspend fun createProject(
        name: String,
        kind: String,
        brief: String,
        cwd: String? = null,
    ): ProjectCreated {
        val body = buildJsonObject {
            put("name", JsonPrimitive(name))
            put("kind", JsonPrimitive(kind))
            put("brief", JsonPrimitive(brief))
            cwd?.takeIf { it.isNotBlank() }?.let { put("cwd", JsonPrimitive(it)) }
        }
        val resp = fetch { build("/v1/projects", HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) {
            // ⚠ THREE REFUSALS SHARE THIS STATUS. `reason` is the discriminator —
            // trust the directory, pick another name, or end the tmux session
            // squatting the lead's name — and it is nullable because an older
            // daemon sends the sentence alone, which is still the whole fix.
            val refusal = decodeCatching { decode<ProjectRefusal>(text) }.getOrNull()
            return ProjectCreated(
                null,
                refusal?.error ?: "The project could not be created.",
                refusal?.reason,
            )
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return ProjectCreated(decode<Project>(text), null)
    }

    /**
     * Rename, re-brief, pause/resume, archive, or replace the manifest.
     *
     * [rev] is what the editor last read, and it is what makes the save safe.
     *
     * ⚠ THE 409 HAS TWO SHAPES. A stale rev comes back as the CURRENT PROJECT,
     * bare, to be adopted — the saveScratchpad contract, which both shells
     * already know. An illegal status move comes back as an `{error}` with no
     * project in it, which is a refusal rather than a race. Told apart by whether
     * the body carries an id, because the status code cannot tell them apart.
     */
    suspend fun saveProject(
        id: String,
        rev: Int,
        name: String? = null,
        brief: String? = null,
        status: String? = null,
        manifest: ProjectManifest? = null,
    ): ProjectSave {
        val body = buildJsonObject {
            put("rev", JsonPrimitive(rev))
            name?.let { put("name", JsonPrimitive(it)) }
            brief?.let { put("brief", JsonPrimitive(it)) }
            status?.let { put("status", JsonPrimitive(it)) }
            // The daemon re-validates an edited manifest with the SAME parser the
            // lead's own block goes through, so this travels as the parsed shape
            // rather than as a fence.
            manifest?.let { put("manifest", json.encodeToJsonElement(ProjectManifest.serializer(), it)) }
        }
        val resp = fetch { build("/v1/projects/${seg(id)}", HttpMethod.Patch, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) {
            val current = decodeCatching { decode<Project>(text) }.getOrNull()?.takeIf { it.id.isNotBlank() }
            if (current != null) return ProjectSave(current, conflict = true)
            val why = runCatching { json.decodeFromString<ApiError>(text).error }.getOrNull()
            return ProjectSave(null, conflict = false, refusal = why ?: "that change was refused")
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return ProjectSave(decode<Project>(text), conflict = false)
    }

    /**
     * Create the members the owner approved.
     *
     * ⚠⚠ THE BODY IS THE APPROVAL AND THE REV, AND NOTHING ELSE. The client does
     * not say which members to make — the manifest already does, and a client
     * that re-sent the roles would be a second opinion about the plan the owner
     * has just looked at. [manifestRev] is what the card was drawn from, so a
     * notification that has been sitting on a lock screen while the lead revised
     * its plan cannot spawn the revision.
     *
     * ⚠ AND THE 200 IS NOT A VERDICT. Spawning is a loop over tmux, so a partial
     * result comes back as `ok:false` with both lists inside a 200 — see
     * [SpawnResult]. The 409s are the STOP sentinel and the stale rev, and both
     * are answers.
     */
    suspend fun spawnProject(id: String, manifestRev: Int): SpawnOutcome {
        val body = buildJsonObject {
            put("approve", JsonPrimitive(true))
            put("manifestRev", JsonPrimitive(manifestRev))
        }
        val resp = fetch { build("/v1/projects/${seg(id)}/spawn", HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) {
            val why = decodeCatching { decode<ApiError>(text).error }.getOrNull()
            // A stale rev carries the CURRENT project, so the card can redraw
            // itself around the plan that is actually on offer.
            val current = decodeCatching { decode<SpawnResult>(text).project }.getOrNull()
            return SpawnOutcome(null, why ?: "The server is not starting sessions right now.", current)
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return SpawnOutcome(decode<SpawnResult>(text), null)
    }

    /**
     * Turn the proposal down. The manifest is KEPT at its rev so an editor can
     * still open it; only the status moves back to drafting, and the lead is told
     * so it does not wait forever for an approval that is not coming.
     */
    suspend fun discardProposal(id: String): Project = decode(post("/v1/projects/${seg(id)}/discard"))

    /**
     * ADOPT a session the owner already has open into this project.
     *
     * ⚠ IT LAUNCHES NOTHING. This is an edit to a RECORD — [spawnProject] is the
     * route that creates sessions — so the session named keeps running exactly as
     * it was and simply joins the cluster: the dashboard, the peer relay, and the
     * graceful end.
     *
     * @param role the project-side name for the job, and the key everything else
     *   addresses it by. 400 when it is taken, when it is `lead`, or when it is
     *   not a name.
     * @param name the TMUX session to adopt. Null means the name this project
     *   WOULD have given the role — so re-adopting a member that was spawned here
     *   and then dropped needs nothing but the role.
     *
     * ⚠ A 409 IS AN ANSWER (see [MemberOutcome]): the session already belongs to
     * another project, and the daemon NAMES it — knowing which one is the entire
     * fix — or the twelve-member cap has been reached. Everything else throws
     * with the daemon's sentence: 404 for no such project or no such session,
     * 503 when tmux is not answering.
     */
    suspend fun adoptMember(id: String, role: String, name: String? = null): MemberOutcome {
        val body = buildJsonObject {
            put("role", JsonPrimitive(role))
            // ⚠ OMITTED, NOT SENT EMPTY. The daemon reads an absent `name` as
            // "the name this project would have given the role"; `""` would be
            // read the same way today, but the difference is the contract and a
            // client that sends a blank is asserting something it does not mean.
            name?.takeIf { it.isNotBlank() }?.let { put("name", JsonPrimitive(it)) }
        }
        val resp = fetch { build("/v1/projects/${seg(id)}/members", HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) return MemberOutcome(null, null, refusalOf(text))
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        val added = decode<ProjectMemberAdded>(text)
        return MemberOutcome(added.member, added.project, null)
    }

    /**
     * DROP a member from the project. ⚠ THE SESSION KEEPS RUNNING.
     *
     * The record loses the row and the member loses its rendered persona — a
     * readable copy of a project's instructions for a session no longer in it is
     * the same "orders from a ghost" the delete route unlinks for — and nothing
     * else happens. `DELETE /v1/projects/:id` is the route that ends sessions.
     *
     * ⚠ 409 FOR THE LEAD, and it is an answer rather than a fault: *"the lead is
     * the project — delete the project instead"* says what to do. 404 for a role
     * this project does not have.
     */
    suspend fun dropMember(id: String, role: String): MemberOutcome {
        val resp = fetch { build("/v1/projects/${seg(id)}/members/${seg(role)}", HttpMethod.Delete, Tier.NORMAL, null) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) return MemberOutcome(null, null, refusalOf(text))
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        val body = decode<ProjectMemberDropped>(text)
        return MemberOutcome(body.dropped, body.project, null)
    }

    /**
     * ASK a member to wrap up and end: `DELETE …/members/:role?end=1`. ⚠ `end=1`
     * IS THE WHOLE DIFFERENCE from [dropMember]: without it the delete is the
     * record-only drop and the session keeps running, unadopted. The member stays
     * in the record with `endedAt` set ("winding down") until its session is gone.
     * `end=now` is never sent: a member is never ended outright from here.
     */
    suspend fun endMember(id: String, role: String, createdAt: Long? = null): MemberOutcome {
        val resp = fetch {
            build(meant("/v1/projects/${seg(id)}/members/${seg(role)}?end=1", createdAt), HttpMethod.Delete, Tier.NORMAL, null)
        }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) return MemberOutcome(null, null, refusalOf(text))
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        val body = decode<ProjectMemberDropped>(text)
        return MemberOutcome(body.dropped, body.project, null)
    }

    /**
     * Create a NEW member in a running project, the way an approved manifest
     * does: `POST …/members {role, description, spawn: true, cwd?, model?,
     * effort?}`. [description] is the member's whole first message. The optional
     * fields are OMITTED when blank, never sent empty. A 409 (the cap, the
     * headroom STOP) is an answer, like [adoptMember]'s.
     */
    suspend fun addMember(
        id: String,
        role: String,
        description: String,
        model: String? = null,
        effort: String? = null,
        cwd: String? = null,
    ): MemberOutcome {
        val body = buildJsonObject {
            put("role", JsonPrimitive(role))
            put("description", JsonPrimitive(description))
            put("spawn", JsonPrimitive(true))
            model?.trim()?.takeIf { it.isNotEmpty() }?.let { put("model", JsonPrimitive(it)) }
            effort?.trim()?.takeIf { it.isNotEmpty() }?.let { put("effort", JsonPrimitive(it)) }
            cwd?.trim()?.takeIf { it.isNotEmpty() }?.let { put("cwd", JsonPrimitive(it)) }
        }
        val resp = fetch { build("/v1/projects/${seg(id)}/members", HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) return MemberOutcome(null, null, refusalOf(text))
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        val added = decode<ProjectMemberAdded>(text)
        return MemberOutcome(added.member, added.project, null)
    }

    /**
     * Set a member's DISPLAY NAME: `PATCH …/members/:role {label}`. Null or blank
     * sends `""`, which clears it. Only the apps' name moves: the tmux name and the
     * peer name stay what they were.
     *
     * ⚠ EVERY REFUSAL IS AN ANSWER, SHOWN WORD FOR WORD. A 400 says what is wrong
     * with the name (the daemon caps it at 40 characters); an older daemon, with no
     * such field, answers 400 or 404 in its own words; a 409 is the member's state.
     * The rename dialog stays open on each, with the daemon's sentence under it.
     */
    suspend fun labelMember(id: String, role: String, label: String?): MemberOutcome {
        val body = buildJsonObject { put("label", JsonPrimitive(label?.trim().orEmpty())) }
        val resp = fetch {
            build("/v1/projects/${seg(id)}/members/${seg(role)}", HttpMethod.Patch, Tier.NORMAL, body)
        }
        val text = resp.bodyAsText()
        val code = resp.status.value
        if (code == 400 || code == 404 || code == 409) {
            return MemberOutcome(null, null, refusalOf(text, "the server refused the name (HTTP $code)"))
        }
        if (!resp.status.isSuccess()) throw errorFrom(code, text)
        val added = decodeCatching { decode<ProjectMemberAdded>(text) }.getOrNull()
        return MemberOutcome(added?.member, added?.project, null)
    }

    /**
     * Give a member a new task: `PATCH …/members/:role {description}`. The words
     * are typed into the member, framed as owner-approved. The role word itself
     * cannot change while the session runs (409, an answer).
     */
    suspend fun reroleMember(id: String, role: String, description: String, createdAt: Long? = null): MemberOutcome {
        val body = buildJsonObject { put("description", JsonPrimitive(description)) }
        val resp = fetch {
            build(meant("/v1/projects/${seg(id)}/members/${seg(role)}", createdAt), HttpMethod.Patch, Tier.NORMAL, body)
        }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) return MemberOutcome(null, null, refusalOf(text))
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        val added = decodeCatching { decode<ProjectMemberAdded>(text) }.getOrNull()
        return MemberOutcome(added?.member, added?.project, null)
    }

    /**
     * Carry out the roster change the lead proposed: `POST …/approve-change
     * {rev, token}`. THE REV AND THE TOKEN, NOT THE PLAN: the token is the
     * daemon's digest of the words on the card, so a card left open while the
     * lead rewrote its block cannot approve the rewrite — the daemon answers 409
     * `{error, project}` and the card redraws from the project it was handed.
     */
    suspend fun approveChange(id: String, rev: Int, token: String): ChangeOutcome {
        val body = buildJsonObject { put("rev", JsonPrimitive(rev)); put("token", JsonPrimitive(token)) }
        val resp = fetch { build("/v1/projects/${seg(id)}/approve-change", HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) {
            val refusal = decodeCatching { decode<ChangeRefusal>(text) }.getOrNull()
            return ChangeOutcome(refusal?.error?.takeIf { it.isNotBlank() } ?: "This change is no longer there to approve.", refusal?.project)
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return ChangeOutcome(null, decodeCatching { decode<ChangeRefusal>(text).project }.getOrNull())
    }

    /**
     * Drop the pending roster change and tell the lead: `POST …/decline-change
     * {token}`. The token says which change is being declined; the daemon
     * refuses (409) one that is not the change on offer, so a stale card does not
     * decline a proposal nobody read. Null sends no token (an older card).
     */
    suspend fun declineChange(id: String, token: String? = null) {
        val body = token?.let { t -> buildJsonObject { put("token", JsonPrimitive(t)) } }
        post("/v1/projects/${seg(id)}/decline-change", body = body)
    }

    /** The daemon's own sentence out of an error body, or a plain fallback. */
    private fun refusalOf(text: String, fallback: String = "that change was refused"): String =
        runCatching { json.decodeFromString<ApiError>(text).error }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback

    /**
     * Type a line into one member, from another.
     *
     * ⚠ THIS IS NOT PEER MESSAGING. A `SendMessage` between two Claude sessions
     * travels their own socket and triggers a turn with no keypress; the daemon
     * routes none of it. This route is the daemon TYPING into a pane, so it rides
     * the send queue and its gates — which is why the answer carries
     * [ProjectMessageResult.queued] and [ProjectMessageResult.blockedBy] exactly
     * as an ordinary send does.
     *
     * [from] and [to] each name a role, a tmux name or a `<slug>/<role>` peer
     * name; the daemon resolves all three.
     */
    suspend fun messageProject(id: String, from: String, to: String, text: String): ProjectMessageResult =
        decode(
            post(
                "/v1/projects/${seg(id)}/message",
                body = buildJsonObject {
                    put("from", JsonPrimitive(from))
                    put("to", JsonPrimitive(to))
                    put("text", JsonPrimitive(text))
                },
            ),
        )

    /**
     * Forget the project, and optionally end its sessions.
     *
     * ⚠ THE DEFAULT ENDS NOTHING. `graceful` puts the wind-down phrase in each
     * composer and lets the settle timer close them; `now` kills them. Anything
     * else deletes the record and leaves twelve live sessions alone, which is the
     * safe reading of a button labelled Delete.
     */
    suspend fun deleteProject(id: String, end: String? = null): ProjectDeleted =
        decode(
            call(
                "/v1/projects/${seg(id)}",
                HttpMethod.Delete,
                body = buildJsonObject { end?.let { put("end", JsonPrimitive(it)) } },
            ),
        )

    // ---- apps: the things huginn makes and hosts itself

    /**
     * The registry, its caps, the retrofit marker and the addresses clients
     * arrive on — or NULL when this daemon has no apps feature at all.
     *
     * ⚠⚠ BOTH NAMES HAVE TO 404 BEFORE THE FEATURE IS ABSENT. `/v1/consoles` is
     * kept as an alias for ONE release (decision 56), and a daemon older than the
     * rename still only serves that one — hiding the page against one of those
     * would take four working rows off the screen. So the new name is asked for
     * first, the old one only when it 404s, and null means neither answered.
     *
     * The same probe contract as [projects] otherwise: null means absent, an
     * empty `apps` list means present and empty.
     */
    suspend fun apps(): AppList? {
        probeGet("/v1/apps")?.let { return decode<AppList>(it, read = true) }
        val legacy = probeGet("/v1/consoles") ?: return null
        return decode<LegacyAppList>(legacy).asAppList()
    }

    /**
     * The body the pre-rename daemon serves.
     *
     * Decoded EXPLICITLY rather than through a `@JsonNames` alias on [AppList]:
     * an alias would make the two shapes one type and leave nothing to delete
     * when the fallback comes out next release. This is a separate, visibly
     * temporary translation — the rows themselves need none, because every field
     * the old daemon omits is one [App] already defaults.
     */
    @Serializable
    private data class LegacyAppList(
        val consoles: List<App> = emptyList(),
        val max: Int = 0,
        val kinds: List<String> = emptyList(),
        val approval: LegacyApproval? = null,
    ) {
        fun asAppList(): AppList = AppList(
            apps = consoles,
            max = max,
            kinds = kinds,
            // The marker file's one surviving fact, under its new name.
            retrofitApplied = approval?.applied == true,
        )
    }

    @Serializable
    private data class LegacyApproval(val applied: Boolean = false)

    /**
     * Add an app.
     *
     * ⚠⚠ A 422 IS AN ANSWER, NOT A FAILURE (decision 54). The daemon probes the
     * address on every address huginn itself answers on and REFUSES the add until
     * the app answers on all of them — and the body carries the fix lines that
     * would make it. Letting that throw would drop the form and the typed address
     * with it, and flatten the lines into one exception message.
     *
     * ⚠ AND SO IS THE 409 — an app with that id already exists, and it arrives
     * carrying the row that has it. The form keeps what was typed for that one
     * too: renaming is one keystroke, and emptying the box to say "that name is
     * taken" makes the person type the address again as well.
     *
     * A 400 IS a refusal of the request and still throws: an address this
     * registry may not hold is not a state of the world the form can wait out.
     * [AppRules.urlProblem] mirrors that rule so the field can answer it before
     * the round trip.
     */
    suspend fun createApp(
        name: String,
        url: String,
        kind: String? = null,
        notes: String? = null,
        unit: String? = null,
        /** The row's own required addresses (appd 3.9). Null leaves the field out. */
        addresses: List<String>? = null,
    ): AppCreate {
        val body = buildJsonObject {
            put("name", JsonPrimitive(name))
            put("url", JsonPrimitive(url))
            kind?.let { put("kind", JsonPrimitive(it)) }
            notes?.let { put("notes", JsonPrimitive(it)) }
            unit?.let { put("unit", JsonPrimitive(it)) }
            addresses?.let { put("addresses", JsonArray(it.map { a -> JsonPrimitive(a) })) }
        }
        val resp = fetch { build("/v1/apps", HttpMethod.Post, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 422) {
            val r = decodeCatching { decode<AppRefusal>(text) }.getOrNull()
            return AppCreate(
                app = null,
                refusal = r?.error ?: "This app cannot be opened from your devices yet.",
                reachable = r?.reachable,
            )
        }
        if (resp.status.value == 409) {
            // `{error, app}`: the refusal AND the row that already holds the id.
            val c = decodeCatching { decode<AppConflict>(text) }.getOrNull()
            return AppCreate(
                app = null,
                refusal = c?.error ?: "There is an app with this name already.",
                existing = c?.app,
            )
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return AppCreate(app = decode<App>(text))
    }

    /**
     * Edit one app. [version] is the copy this edit was made against.
     *
     * ⚠ THE 409 IS AN ANSWER, carrying the row as the daemon now holds it — the
     * [saveScratchpad] shape, for the same reason: the other client having saved
     * first is the ordinary outcome of two devices on one registry, and it
     * arrives with everything needed to adopt it. A 400 about a bad address IS a
     * refusal of the request and still throws.
     */
    suspend fun saveApp(
        id: String,
        version: Int,
        name: String? = null,
        url: String? = null,
        kind: String? = null,
        notes: String? = null,
        unit: String? = null,
        /** The row's own required addresses (appd 3.9). Null leaves them as they are. */
        addresses: List<String>? = null,
    ): AppSave {
        val body = buildJsonObject {
            put("version", JsonPrimitive(version))
            name?.let { put("name", JsonPrimitive(it)) }
            url?.let { put("url", JsonPrimitive(it)) }
            kind?.let { put("kind", JsonPrimitive(it)) }
            notes?.let { put("notes", JsonPrimitive(it)) }
            unit?.let { put("unit", JsonPrimitive(it)) }
            addresses?.let { put("addresses", JsonArray(it.map { a -> JsonPrimitive(a) })) }
        }
        val resp = fetch { build("/v1/apps/${seg(id)}", HttpMethod.Patch, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        if (resp.status.value == 409) {
            // The body is `{error, app}`: the refusal AND the current row. The row
            // is what the editor adopts; the sentence is the daemon's, kept so a
            // caller that wants to say why can.
            val c = decodeCatching { decode<AppConflict>(text) }.getOrNull()
            return AppSave(c?.app ?: App(id = id), conflict = true, refusal = c?.error)
        }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, text)
        return AppSave(decode(text), conflict = false, refusal = null)
    }

    /**
     * Tell the daemon which routes this device uses (appd 3.9). Every host the
     * daemon's address rule accepts becomes an address every app is REQUIRED to
     * answer on; the daemon keeps them a month and says who reported each.
     *
     * ⚠ THE REPORT IS THIS DEVICE'S WHOLE SET (appd 3.9.1, 2026-10-02): what it
     * named before and does not name now is withdrawn, so a caller sends the full
     * list every time it changes, never a delta. Pass [AppRules.routeReport]'s
     * hosts, which already holds back what the daemon would refuse.
     *
     * The ANSWER is returned, not thrown away: a 400 names the hosts the daemon
     * refused (`refused`), and a 404 is an older daemon with nothing to report to
     * (`supported = false`) — both are answers a caller has something to say about.
     */
    suspend fun reportRoutes(hosts: List<String>, deviceName: String? = null): RouteReportAnswer {
        // The device's own name rides along (appd 3.13.2), so a saved route that
        // stops answering can be shown as "saved on DATATREEX" instead of as an id.
        val body = buildJsonObject {
            put("addrs", JsonArray(hosts.map { JsonPrimitive(it) }))
            deviceName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("name", JsonPrimitive(it.take(40))) }
        }
        val resp = fetch { build("/v1/apps/routes", HttpMethod.Put, Tier.NORMAL, body) }
        val text = resp.bodyAsText()
        return when {
            resp.status.value == 404 -> RouteReportAnswer(supported = false)
            resp.status.value == 400 -> {
                val r = decodeCatching { decode<RouteRefusal>(text) }.getOrNull()
                if (r == null || r.refused.isEmpty()) throw errorFrom(400, text)
                RouteReportAnswer(supported = true, refused = r.refused.map { it.addr })
            }
            !resp.status.isSuccess() -> throw errorFrom(resp.status.value, text)
            // A refused host does not fail the report: the daemon applies the
            // valid rest and names the refused ones in the 200.
            else -> RouteReportAnswer(
                supported = true,
                refused = decodeCatching { decode<RouteRefusal>(text) }.getOrNull()?.refused?.map { it.addr }.orEmpty(),
            )
        }
    }

    @Serializable
    private data class RouteRefusal(val error: String = "", val refused: List<RefusedRoute> = emptyList())

    @Serializable
    private data class RefusedRoute(val addr: String = "", val why: String = "")

    /** Remove an app from the registry. A second delete is a 404, not a second success. */
    suspend fun deleteApp(id: String) {
        call("/v1/apps/${seg(id)}", HttpMethod.Delete)
    }

    /**
     * Probe one app now and answer with the refreshed row.
     *
     * The daemon awaits the probe (bounded at 2 s) rather than answering
     * optimistically, so the row this returns is the verdict rather than a
     * promise of one.
     */
    suspend fun probeApp(id: String): App = decode(post("/v1/apps/${seg(id)}/probe"))

    /**
     * Forget a route devices reported (appd 3.13.2): it stops being required of
     * every app. For a retired address; a device that still saves it reports it
     * again at its next launch, which is why the Apps page names that device.
     */
    suspend fun forgetRoute(addr: String) {
        call("/v1/apps/routes/${seg(addr)}", HttpMethod.Delete)
    }

    /**
     * The app's favicon, as the daemon cached it on probe.
     *
     * ⚠ IT RIDES THE BEARER, like `/v1/files/image`. This is not a public URL a
     * browser could be pointed at, so a row cannot draw it by handing an address
     * to an image loader — it fetches the bytes the way the transcript fetches a
     * thumbnail, through the same cache. A row whose `icon` is false has none and
     * this would 404; the tile is drawn instead, without spending the request to
     * find that out.
     *
     * Throws like every other call on a non-2xx; the loader turns that into a
     * remembered miss and the initial-letter tile.
     */
    suspend fun appIconBytes(id: String): ByteArray {
        val resp = fetch { build("/v1/apps/${seg(id)}/icon", HttpMethod.Get, Tier.NORMAL, null) }
        if (!resp.status.isSuccess()) throw errorFrom(resp.status.value, resp.bodyAsText())
        return resp.bodyAsBytes()
    }

    /**
     * A body that is handed out ONCE, so its request cannot go out twice: OkHttp sends one again by itself when its connection
     * breaks, though it may have arrived by then, but never one whose body is a stream (SentOnce has the same for all that
     * changes something). [asked] says whether it was handed out: before that nothing of it has left.
     */
    private class OnceBody(text: String, override val contentType: ContentType) : OutgoingContent.WriteChannelContent() {
        private val bytes = text.encodeToByteArray()
        @Volatile var asked = false
            private set

        override val contentLength: Long = bytes.size.toLong()

        override suspend fun writeTo(channel: ByteWriteChannel) {
            asked = true
            channel.writeFully(bytes)
        }
    }

    /**
     * A request body that is written, not held.
     *
     * A null [contentLength] makes Ktor send the upload chunked, which is what an
     * OkHttp `RequestBody` returning -1 did, so a file whose provider would not
     * report a size still uploads.
     */
    private class StreamBody(mime: String, private val stream: ByteStream) : OutgoingContent.WriteChannelContent() {
        override val contentType: ContentType =
            runCatching { ContentType.parse(mime) }.getOrDefault(ContentType.Application.OctetStream)

        override val contentLength: Long? = stream.contentLength.takeIf { it >= 0 }

        /** Does NOT close [stream] — [uploadStream] owns that, so it happens once and always. */
        override suspend fun writeTo(channel: ByteWriteChannel) {
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                if (n > 0) channel.writeFully(buf, 0, n)
            }
            channel.flush()
        }
    }
}
