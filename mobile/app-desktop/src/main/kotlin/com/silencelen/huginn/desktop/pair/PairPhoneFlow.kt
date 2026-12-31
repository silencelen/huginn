package com.silencelen.huginn.desktop.pair

import com.silencelen.huginn.desktop.core.CoreClient
import com.silencelen.huginn.desktop.core.PairPhone
import com.silencelen.huginn.ui.LinkWords
import com.silencelen.huginn.ui.pair.QrMatrix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException

/**
 * "Pair a phone" (Settings → Host, and the end of setup): one code at a time,
 * minted by huginn through this computer's core, shown as a QR until it expires.
 *
 * ⚠ NEVER A DEAD QR. A code lives ten minutes and is good once; a QR left up
 * past that sends a phone to a 404 that reads like a broken server. At zero the
 * QR goes and "This code expired" takes its place, with New code beside it.
 *
 * ⚠ NEVER A DOUBTFUL QR either: an answer whose rows are not a square of '0'/'1'
 * with a clean quiet zone, whose code or fingerprint is the wrong shape, or whose
 * link is not a pairing link, is "Couldn't make a code" — not a picture that may
 * or may not scan, and not the parser's own message (it quotes the input, and the
 * input holds the code).
 *
 * Closing does not revoke: appd has no revoke, and the code dies on its own.
 * Nothing here logs; the states' [toString]s hold no code.
 */
class PairPhoneFlow(
    private val scope: CoroutineScope,
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 },
    private val mint: suspend () -> PairPhone,
) {
    sealed interface State {
        data object Idle : State
        data object Minting : State

        /** A live code. [deadlineSec] is on THIS computer's clock (see [accept]). */
        class Showing(
            val groupedCode: String,
            val hosts: List<String>,
            val fpShort: String,
            val qr: QrMatrix,
            val deadlineSec: Long,
        ) : State {
            override fun toString(): String = "Showing(hosts=$hosts, fp=$fpShort, until=$deadlineSec)"
        }

        data object Expired : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * Mint a code, replacing whatever is shown. A press while one is being
     * minted does nothing: a double click is one code, not two (and not a
     * second outstanding code at appd, which keeps at most three).
     */
    fun newCode() {
        if (_state.value == State.Minting) return
        _state.value = State.Minting
        scope.launch {
            _state.value = try {
                accept(mint(), nowSec()) ?: State.Failed(MALFORMED)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                State.Failed(describe(e))
            }
        }
    }

    /** Asked once a second while the dialog is open: a live code past its deadline is gone. */
    fun tick() {
        val s = _state.value
        if (s is State.Showing && nowSec() >= s.deadlineSec) _state.value = State.Expired
    }

    /** "expires in 9:41" for a live code; null for anything else. */
    fun countdown(): String? {
        val s = _state.value as? State.Showing ?: return null
        val left = (s.deadlineSec - nowSec()).coerceAtLeast(0)
        return "expires in ${left / 60}:${(left % 60).toString().padStart(2, '0')}"
    }

    companion object {
        const val MALFORMED = "Couldn't make a code"
        const val NOT_PAIRED = "Pair this computer with the server first"

        /** The life appd gives a code. */
        const val TTL_SEC = 600L

        private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private val HEX64 = Regex("[0-9a-f]{64}")

        /** What the dialog says for a refusal. A parser's message is never shown: it quotes the answer. */
        fun describe(e: Throwable): String = when {
            e is CoreClient.CoreError && e.status == 409 -> NOT_PAIRED
            e is CoreClient.CoreError -> LinkWords.of(e, MALFORMED)
            e is SerializationException || e is IllegalArgumentException -> MALFORMED
            else -> "huginn core, the background service on this computer, did not answer. Try again. In a terminal, huginn core status says why."
        }

        /**
         * The answer as something to show, or null when any part of it is the
         * wrong shape. The deadline is the server's `expiresAt` but never more
         * than [TTL_SEC] from now here: a server clock running ahead must not
         * keep a QR up after its code has died.
         */
        fun accept(p: PairPhone, now: Long): State.Showing? {
            val code = p.code
            if (code.length != 24 || code.any { it !in CROCKFORD }) return null
            if (!HEX64.matches(p.fp)) return null
            if (!p.link.startsWith("huginn://pair?") || "c=$code" !in p.link) return null
            val qr = QrMatrix.parse(p.qr.size, p.qr.rows) ?: return null
            val deadline = minOf(p.expiresAt, now + TTL_SEC)
            if (deadline <= now) return null
            return State.Showing(
                groupedCode = code.chunked(4).joinToString("-"),
                hosts = p.hosts,
                fpShort = p.fp.take(4) + " " + p.fp.substring(4, 8),
                qr = qr,
                deadlineSec = deadline,
            )
        }
    }
}
