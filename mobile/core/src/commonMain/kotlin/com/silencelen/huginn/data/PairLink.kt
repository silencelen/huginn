package com.silencelen.huginn.data

/**
 * ─── THE PAIRING LINK: WHAT A QR CODE FROM `huginn pair-phone` SAYS ─────────
 *
 * `huginn://pair?v=1&c=<code>&fp=<64 hex>&u=<https url>[&u=…]` — a one-time code, the
 * daemon's certificate fingerprint and the addresses that reach it. The code is redeemed
 * at `POST /v1/pair/redeem` for the daemon's token; the fingerprint is what makes that
 * safe: the phone has no token yet, so it cannot run the TLS proof, and instead accepts
 * ONLY a server whose leaf certificate hashes to [fp] ([PairRedeemer]).
 *
 * ⚠ THE SAME RULES AS THE GO CORE'S PARSER, held to it by `shared/pair-link-vectors.json`
 * (read by both test suites). Change a rule here and the table changes with it.
 *
 * ⚠ [toString] never prints the code: a link in a log line is a link somebody can redeem
 * for ten minutes.
 */
class PairLink private constructor(
    /** The one-time code, 24 Crockford base32 characters, upper case, no dashes. */
    val code: String,
    /** sha256 of the daemon's leaf certificate, lowercase hex. */
    val fp: String,
    /** The decoded `u` values exactly as the link spells them, in its order (the vectors' `urls`). */
    val urls: List<String>,
    /** The same addresses as they are stored: normalised by [RouteGuard], in order, once each. */
    val routes: List<String>,
) {
    /** The routes' authorities (`192.0.2.10:8787`), for "Connect to …?". */
    val hosts: List<String> get() = routes.map { RouteGuard.authorityOf(it).ifBlank { it } }

    /** The fingerprint's first 8 hex as `ab12 cd34` — what the confirm card shows. */
    val fpShort: String get() = fp.take(4) + " " + fp.substring(4, 8)

    /** The code as people read it: `XXXX-XXXX-…`. */
    val groupedCode: String get() = code.chunked(4).joinToString("-")

    override fun equals(other: Any?): Boolean =
        other is PairLink && other.code == code && other.fp == fp && other.urls == urls

    override fun hashCode(): Int = (code.hashCode() * 31 + fp.hashCode()) * 31 + urls.hashCode()

    override fun toString(): String = "PairLink(fp=$fpShort, routes=$routes)"

    /**
     * Why a text is not a usable link. Finer than the vector table, for the sentence the
     * phone shows; [wire] is the table's word: `unsupported_version` or `invalid`.
     */
    enum class Error {
        NOT_PAIR_LINK, TOO_LONG, MALFORMED, VERSION, CODE, FP, ROUTES, ROUTE_SCHEME, ROUTE;

        val wire: String get() = if (this == VERSION) "unsupported_version" else "invalid"
    }

    sealed interface Parsed {
        data class Ok(val link: PairLink) : Parsed
        data class Refused(val error: Error) : Parsed
    }

    companion object {
        const val PREFIX: String = "huginn://pair?"
        const val VERSION: String = "1"
        const val MAX_LENGTH: Int = 400
        const val MAX_ROUTES: Int = 4
        const val MAX_ROUTE_LENGTH: Int = 200
        const val CODE_LENGTH: Int = 24

        /** Crockford base32: no I, L, O or U. */
        private const val CROCKFORD: String = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private const val HEX: String = "0123456789abcdef"

        /** Whether [text] is worth handing to [parse] at all — what a paste or a scan looks for. */
        fun looksLikeOne(text: String?): Boolean =
            text?.trim()?.lowercase()?.startsWith(PREFIX) == true

        /**
         * [text] as a link, or why not — the rules of `shared/pair-link-vectors.json`'s
         * `_comment`, in its order: the exact lower-case prefix and no fragment; the query
         * (split on `&`, then the first `=`; values percent-decoded, a bad escape refused;
         * `v`, `c`, `fp` at most once); `v` BEFORE anything else (absent or empty is
         * damaged, any value but `1` is "update Huginn"); the length; the code (dashes
         * removed, upper-cased, 24 Crockford base32); the fingerprint (64 LOWER-case hex);
         * 1..4 https origins.
         *
         * Surrounding whitespace is trimmed first — a paste often carries a newline — which
         * changes no vector.
         */
        fun parse(text: String): Parsed {
            val t = text.trim()
            if (!t.startsWith(PREFIX)) return Parsed.Refused(Error.NOT_PAIR_LINK)
            if ('#' in t) return Parsed.Refused(Error.MALFORMED)

            // Unknown keys are ignored so a later link can carry more.
            val singles = mutableMapOf<String, String>()
            val us = mutableListOf<String>()
            for (part in t.substring(PREFIX.length).split('&')) {
                val eq = part.indexOf('=')
                val key = if (eq < 0) part else part.substring(0, eq)
                val value = percentDecode(if (eq < 0) "" else part.substring(eq + 1)) ?: return Parsed.Refused(Error.MALFORMED)
                when (key) {
                    "u" -> us += value
                    "v", "c", "fp" -> if (singles.put(key, value) != null) return Parsed.Refused(Error.MALFORMED)
                }
            }

            val v = singles["v"]
            if (v.isNullOrEmpty()) return Parsed.Refused(Error.MALFORMED)
            if (v != VERSION) return Parsed.Refused(Error.VERSION)

            if (t.length > MAX_LENGTH) return Parsed.Refused(Error.TOO_LONG)

            val code = singles["c"]?.replace("-", "")?.uppercase()
            if (code == null || code.length != CODE_LENGTH || code.any { it !in CROCKFORD }) {
                return Parsed.Refused(Error.CODE)
            }

            val fp = singles["fp"]
            if (fp == null || fp.length != 64 || fp.any { it !in HEX }) return Parsed.Refused(Error.FP)

            if (us.isEmpty() || us.size > MAX_ROUTES) return Parsed.Refused(Error.ROUTES)
            for (u in us) originError(u)?.let { return Parsed.Refused(it) }

            // Stored normalised and once each; the link's own spelling stays in [urls].
            val routes = us.map { RouteGuard.normalize(it) }.distinct()
            return Parsed.Ok(PairLink(code, fp, us.toList(), routes))
        }

        /**
         * Why [u] is not an https origin, or null: `https://`, a host (IPv4, `[IPv6]` or a
         * DNS name — [RouteGuard]'s charset), an optional port 1-65535, at most one trailing
         * `/`, and nothing else; at most [MAX_ROUTE_LENGTH] characters.
         */
        private fun originError(u: String): Error? {
            if (!u.startsWith("https://")) return Error.ROUTE_SCHEME
            if (u.length > MAX_ROUTE_LENGTH) return Error.ROUTE
            val authority = u.substring(8).removeSuffix("/")
            if (authority.isEmpty() || authority.any { it in "/?#@\\" || it.isWhitespace() }) return Error.ROUTE
            val origin = "https://$authority"
            if (!RouteGuard.isAllowed(origin) || !RouteGuard.normalize(origin).startsWith("https://")) return Error.ROUTE
            return null
        }

        /**
         * `%XX` escapes decoded as UTF-8; anything else is taken as written. Null for a
         * `%` that is not followed by two hex digits, or bytes that are not UTF-8.
         */
        private fun percentDecode(s: String): String? {
            if ('%' !in s) return s
            val out = mutableListOf<Byte>()
            var i = 0
            while (i < s.length) {
                val pct = s.indexOf('%', i)
                val end = if (pct < 0) s.length else pct
                if (end > i) out += s.substring(i, end).encodeToByteArray().toList()
                if (pct < 0) break
                if (pct + 2 >= s.length) return null
                val hi = hexValue(s[pct + 1])
                val lo = hexValue(s[pct + 2])
                if (hi < 0 || lo < 0) return null
                out += ((hi shl 4) or lo).toByte()
                i = pct + 3
            }
            return runCatching { out.toByteArray().decodeToString(throwOnInvalidSequence = true) }.getOrNull()
        }

        private fun hexValue(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
    }
}
