package com.silencelen.huginn.ui

import com.silencelen.huginn.data.DaemonTls
import com.silencelen.huginn.data.HuginnClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.io.IOException
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource

/**
 * What a person reads when the server could not be reached: what is the case, and what they can do.
 *
 * The cause as the network gave it ("GET /v1/sessions: dial tcp 192.0.2.10:8787: connect: connection refused") says neither. It goes
 * to the app's log ([log]), and the tip behind the sentence shows it to whoever looks for it ([causeOf]).
 *
 * ⚠ SOMEBODY IN BETWEEN, ANOTHER TOKEN AND A SERVER THAT IS TOO OLD EACH NEED SOMETHING ELSE OF THE PERSON, and none of them may read
 * like a server that is off. Huginn core puts the address in front of those sentences, so they are looked for anywhere in the cause,
 * first of all. What the core really says is in shared/core-link-texts.json, which its tests and this file's are held to.
 */
object LinkWords {
    /** huginn core puts this before what it met on its way to the server. */
    private const val CORE = "reaching huginn: "

    const val AWAY: String = "Huginn on your server does not answer. It may be starting again."
    const val SLOW: String = "Your server did not answer in time. Check the network or the VPN."
    const val NO_WAY: String = "Your server cannot be reached from here. Check the network or the VPN."
    const val BROKE: String = "The connection to your server broke."
    const val NOT_REACHED: String = "Your server cannot be reached."

    /** The proof is of a kind this Huginn does not know: a newer server, or something that only says so. Nothing was sent to it. */
    const val NEWER: String = "Your server seems to be newer than Huginn on this device. Update Huginn here. If it is up to date, something else " +
        "answered in your server's place."
    const val UNSAFE: String = "No safe connection to your server could be made."
    const val TOKEN_REFUSED: String = "Your server does not accept the token. Check it in Settings."
    const val NO_TOKEN: String = "There is no token for your server yet. Add it in Settings."

    /** How the desktop begins what it says of huginn core on this computer: that is not the server, and nothing is known of the server then. */
    const val CORE_GONE: String = "huginn core does not answer"
    const val CORE_AWAY: String = "huginn core, the background service on this computer, does not answer. In a terminal, huginn core status says why."
    const val NOT_CONNECTED: String = "This computer is not connected to your server. Connect it in Settings."

    /** How a cause of the transport's begins, with the exception's name or the request in front of it. An answer of the server's can have the same words IN it. */
    private val TRANSPORT = Regex(
        """^(?:[\w.$]*(?:Exception|Error): )?(?:https?://\S+: )?(?:[A-Z]{3,7} /\S+: )?(?:(?:dial|read|write) (?:tcp|udp)\b|failed to connect to|unable to connect|""" +
            """unable to resolve host|no address associated|connection (?:refused|reset|timed out|closed)|connect(?:ion)? timeout|connect timed out|""" +
            """connecting to \S+ did not finish|tls handshake|remote error: tls|read timed out|i/o timeout|timeout$|""" +
            """(?:connect|socket|request) timeout|socket (?:closed|is closed)|broken pipe|software caused connection abort|no route to host|""" +
            """network is unreachable|no such host|host is unreachable|unexpected end of stream|unexpected eof|eof$|context deadline exceeded)""",
        RegexOption.IGNORE_CASE,
    )
    private val STATUS = Regex("""challenge at \S+ answered \d{3}""")

    /** The sentence for [raw] if it tells of the way to the server, and null for anything else: that is somebody's own sentence. */
    fun said(raw: String): String? = said(raw, From.NOBODY_KNOWS)

    /** Whose words they are: the network's, the server's, or a text of which only the text is left. */
    private enum class From { NETWORK, SERVER, NOBODY_KNOWS }

    /** [kind] is huginn core's own word for what it met. */
    private fun said(raw: String, from: From, kind: String? = null): String? {
        val whole = raw.trim()
        // These two are sentences already, and tell of somebody in between: every word of them counts.
        DaemonTls.refusal(whole)?.let { return it.replaceFirstChar { c -> c.uppercaseChar() } }
        if (DaemonTls.INTERCEPTED in whole || DaemonTls.TOO_OLD in whole) return null
        if (kind == "unpaired" || whole.startsWith("huginn core is not paired with huginn")) return NOT_CONNECTED
        if (whole.startsWith(CORE_GONE)) return CORE_AWAY
        if (whole == HuginnClient.NO_TOKEN) return NO_TOKEN
        if (whole == "unauthorized") return TOKEN_REFUSED
        if (!whole.startsWith(CORE)) when (from) {
            From.NETWORK -> Unit
            From.SERVER -> return null
            From.NOBODY_KNOWS -> if (!TRANSPORT.containsMatchIn(whole)) return null
        }
        val t = whole.removePrefix(CORE).lowercase()
        fun has(vararg parts: String) = parts.any { it in t }
        return when {
            has("tls proof version this client does not know") -> NEWER
            STATUS.containsMatchIn(t) || has("did not answer json", "the answer's header ran past") -> HuginnClient.NOT_HUGINN
            has("no appd token") -> NO_TOKEN
            has("connection refused", "econnrefused") -> AWAY
            has("no such host", "unable to resolve host", "unknownhost", "no route to host", "network is unreachable", "host is unreachable",
                "unreachable host", "no address associated") -> NO_WAY
            has("i/o timeout", "deadline exceeded", "timed out", "connect timeout", "connection timeout", "socket timeout", "request timeout",
                "did not finish within", "did not answer within") || t.endsWith("timeout") -> SLOW
            has("connection reset", "broken pipe", "forcibly closed", "unexpected end of stream", "unexpected eof", "socket closed",
                "connection abort", "connection closed") || t == "eof" || t.endsWith(": eof") -> BROKE
            has("tls: ", "x509: ", "certificate", "handshake", "trust anchor") -> UNSAFE
            has("failed to connect to", "unable to connect", "dial tcp", "dial udp") -> NO_WAY
            kind == "tls" -> UNSAFE
            kind == "auth" -> TOKEN_REFUSED
            else -> NOT_REACHED
        }
    }

    /** [raw] as a person reads it. */
    fun plain(raw: String): String = said(raw) ?: raw

    /** A file that is not there or may not be read is an [IOException] as well, and its text is a path. */
    private fun ofFiles(e: IOException) = e::class.simpleName.orEmpty().let { "File" in it || it == "AccessDeniedException" }

    /**
     * What went wrong in [e], or [otherwise] when it says nothing. The cause behind the sentence goes to the log, and is there for the tip.
     * Not every failure is of the way to the server: with [asked] false something on this device was asked, and only the words of a
     * network are taken for one.
     */
    fun of(e: Throwable, otherwise: String, asked: Boolean = true): String {
        val raw = e.message?.trim()?.ifEmpty { null }
        val answered = e as? HuginnClient.HuginnException
        val network = asked && answered == null && e is IOException && e !is InOwnWords && !ofFiles(e) && e !is HuginnClient.BrokeOffException && !HuginnClient.arrivalUnknown(e)
        val said = when {
            raw == null -> null
            answered?.code == 401 && raw != HuginnClient.NO_TOKEN -> TOKEN_REFUSED
            else -> said(raw, if (network) From.NETWORK else if (answered != null) From.SERVER else From.NOBODY_KNOWS, answered?.kind ?: (e as? InOwnWords)?.kind)
        }
        if (raw == null && network) heard(e::class.simpleName ?: "no reason given")
        if (said == null || raw == null) return raw ?: otherwise
        heard(raw)
        behind.update { it + (said to raw) }
        return said
    }

    // ---- What was behind it ----

    private val behind = MutableStateFlow<Map<String, String>>(emptyMap())

    /** What the network said when the sentence in [text] was made last; null where there is no such sentence in it. */
    fun causeOf(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return behind.value.entries.filter { it.key in text }.maxByOrNull { it.key.length }?.value
    }

    /** Where the causes are written down: the desktop's log. Nobody listens on the phone, whose log no person sees. */
    @Volatile var log: CauseLog? = null

    private fun heard(raw: String) { log?.heard(raw) }
}

/** An exception whose words somebody chose: they are no network's, though it is an [IOException]. [kind] is huginn core's word for what it met. */
interface InOwnWords { val kind: String? }

/**
 * The causes behind [LinkWords]' sentences, one line for each: a server that is off is asked every few seconds by several polls, and what is
 * heard again within [QUIET_MS] is the same trouble. One that comes back later is written again.
 */
class CauseLog(
    private val nowMs: () -> Long = TimeSource.Monotonic.markNow().let { start -> { start.elapsedNow().inWholeMilliseconds } },
    private val write: (String) -> Unit,
) {
    private val last = MutableStateFlow<Map<String, Long>>(emptyMap())

    fun heard(raw: String) {
        val now = nowMs()
        val line = raw.trim().replace(QUERY, "").take(MAX_LENGTH)
        // Which request met it, and from which port, differs from one to the next.
        val same = line.replace(REQUEST, "").replace(PORT, "->").replace(WHERE, "")
        val before = last.getAndUpdate { old -> old.filterValues { now - it < QUIET_MS }.let { if (it.size < MAX_KEPT) it else emptyMap() } + (same to now) }
        if (before[same].let { it == null || now - it >= QUIET_MS }) write(line)
    }

    companion object {
        const val QUIET_MS: Long = 5 * 60_000L
        private const val MAX_KEPT = 50
        private const val MAX_LENGTH = 600
        private val QUERY = Regex("""\?[^\s\],]*?(?=:?(?:[\s\],]|$))""")
        private val REQUEST = Regex("""\b[A-Z]{3,7} /\S+: """)
        private val PORT = Regex(""":\d+->""")
        private val WHERE = Regex("""\[url=[^\]]*\]""")
    }
}
