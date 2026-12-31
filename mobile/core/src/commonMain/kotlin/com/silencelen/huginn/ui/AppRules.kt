package com.silencelen.huginn.ui

import com.silencelen.huginn.data.App
import com.silencelen.huginn.data.AppAddress
import com.silencelen.huginn.data.AppList
import com.silencelen.huginn.data.RouteGuard
import com.silencelen.huginn.data.RouteKind
import com.silencelen.huginn.data.RouteBook
import com.silencelen.huginn.data.RouteHealth
import io.ktor.http.Url

/**
 * Whether an app is answering, whether the device in your hand can reach it, and
 * the lines that would fix it when it cannot.
 *
 * ⚠⚠ TWO TRI-STATES, AND NEITHER THIRD IS A MISSING BOOLEAN. `up` is the HOST's
 * opinion of a port on the host; `reachable.ok` is whether the app answered on
 * the addresses CLIENTS ARRIVE ON. They are different questions with different
 * answers — a page bound to 127.0.0.1 is genuinely up and genuinely unreachable
 * from the phone reading this row — and the daemon keeps probe state IN MEMORY,
 * so after every restart both are null. Folding either null to `false` draws
 * four outages on a host where nothing is wrong, and a mark that is wrong that
 * often is a mark nobody reads.
 *
 * ⚠ THE DAEMON DECIDES, THIS EXPLAINS. Every rule here mirrors `lib/apps.js` and
 * is asserted as a LITERAL rather than derived from anything, the
 * [ScratchpadRules] precedent: the writer is in another language, so a shared
 * helper would let both sides drift together and stay green.
 */
object AppRules {

    /**
     * The daemon's closed vocabulary for what an app is.
     *
     * ⚠ AND AN UNKNOWN WORD BECOMES `other`, NOT NULL AND NOT ITSELF. A newer
     * daemon inventing a sixth kind must land in a bucket that already has a
     * meaning rather than draw a chip nobody has designed for — and `other` is a
     * real member of the list, so nothing has to special-case it.
     */
    val KINDS: List<String> = listOf("dashboard", "tool", "docs", "lab", "other")

    const val OTHER_KIND: String = "other"

    /** The most rows the registry holds. The daemon's cap, mirrored for the editor. */
    const val MAX_APPS: Int = 32

    /** Where an app's liveness was seen from. */
    enum class Reach { UP, DOWN, UNKNOWN }

    /**
     * The tri-state, resolved once so every caller reads it the same way.
     *
     * ⚠ `null` ⇒ [Reach.UNKNOWN], never [Reach.DOWN]. This is the branch the
     * whole object exists to get right.
     */
    fun reach(up: Boolean?): Reach = when (up) {
        true -> Reach.UP
        false -> Reach.DOWN
        null -> Reach.UNKNOWN
    }

    fun reach(app: App): Reach = reach(app.up)

    /**
     * The reachability line under an app's name.
     *
     * ⚠ THE UNKNOWN BRANCH MUST NOT CONTAIN "not answering", and there is a test
     * that greps for exactly that. "not checked yet" is what a daemon that has
     * just started honestly knows; "no answer yet" is what it knows after a
     * probe that neither answered nor failed. Both are quiet; neither accuses the
     * page.
     *
     * @param retrofitApplied whether the owner has run the retrofit. While it is
     *   false the line says **on the server**, because that is the only place the
     *   page can be reached from and the person reading this is usually somewhere
     *   else. Once it is true the caveat has stopped being true, and repeating it
     *   would be the row arguing with itself.
     */
    fun reachabilityWords(
        up: Boolean?,
        lastProbeAt: Long,
        nowMs: Long,
        retrofitApplied: Boolean = false,
    ): String {
        val where = if (retrofitApplied) "" else " on the server"
        val checked = agoWords(lastProbeAt.takeIf { it > 0 }, nowMs)
            .takeIf { it.isNotBlank() }?.let { "checked $it" }
        val head = when (reach(up)) {
            Reach.UP -> "up$where"
            Reach.DOWN -> "not answering$where"
            // ⚠ NOT A VERDICT. Do not make this branch accuse anything.
            Reach.UNKNOWN -> if (checked == null) DEVICE_UNCHECKED else "no answer yet"
        }
        return listOfNotNull(head, checked).joinToString(" · ")
    }

    /**
     * What the probe MEASURED, as opposed to what it concluded — kept out of
     * [reachabilityWords] so the verdict line stays one short sentence.
     *
     * A 401 or a 403 is UP: something answered. That is the daemon's rule
     * (anything under 500 is up) and repeating it here would be a second
     * opinion; this only reports what was seen.
     */
    fun probeDetail(app: App): String? {
        val bits = mutableListOf<String>()
        app.latencyMs?.takeIf { it >= 0 }?.let { bits += "$it ms" }
        app.httpStatus?.takeIf { it > 0 }?.let { bits += "HTTP $it" }
        return bits.joinToString(" · ").takeIf { it.isNotEmpty() }
    }

    // ----------------------------------------- opens on your devices

    /** Whether the app answers where a phone or a laptop would ask for it. */
    enum class DeviceReach { REACHABLE, RETROFIT, UNCHECKED }

    const val DEVICE_REACHABLE: String = "opens on your devices"
    const val DEVICE_RETROFIT: String = "does not open on your devices"
    const val DEVICE_UNCHECKED: String = "not checked yet"

    /**
     * ⚠ `null` ⇒ [DeviceReach.UNCHECKED], never [DeviceReach.RETROFIT]. Same rule
     * as [reach] and for the same reason: "does not open on your devices" about a row nobody has
     * checked is an accusation, and after a daemon restart that is every row.
     */
    fun deviceReach(ok: Boolean?): DeviceReach = when (ok) {
        true -> DeviceReach.REACHABLE
        false -> DeviceReach.RETROFIT
        null -> DeviceReach.UNCHECKED
    }

    fun deviceReach(app: App): DeviceReach = deviceReach(app.reachable.ok)

    fun deviceWords(ok: Boolean?): String = when (deviceReach(ok)) {
        DeviceReach.REACHABLE -> DEVICE_REACHABLE
        DeviceReach.RETROFIT -> DEVICE_RETROFIT
        DeviceReach.UNCHECKED -> DEVICE_UNCHECKED
    }

    /**
     * What a row says about a check that has not run, once the OTHER question has
     * already been answered.
     *
     * ⚠⚠ "not checked yet · opens on your devices" IS TWO OPPOSITE TENSES
     * IN ONE LINE (P-32/D-32), and it is what every freshly added app read. Both
     * halves were true — the add-time probe proved the addresses, the periodic
     * liveness probe had not run yet — but a reader cannot hold "nothing has been
     * checked" and "we checked, it is reachable" at once, and the one they
     * believe is the first.
     *
     * So the proven half LEADS and the pending half says what is pending rather
     * than claiming nothing happened. [DEVICE_UNCHECKED] keeps its own wording
     * for the case it was written for: a row where genuinely nothing is known.
     */
    const val FIRST_CHECK_PENDING: String = "waiting for the first check"

    /**
     * The row's whole status line: the verdict, what the probe measured, and the
     * device answer.
     *
     * ⚠ AND NEVER THE SAME WORDS TWICE. A daemon that has just started has no
     * verdict about either question, and both branches say "not checked yet" —
     * drawn together that reads like a stutter rather than like one fact.
     */
    fun rowWords(app: App, nowMs: Long, retrofitApplied: Boolean = false): String {
        // ⚠ THE JUST-ADDED ROW, and it is its own sentence rather than a reorder
        // of the general one — see [FIRST_CHECK_PENDING]. Narrow on purpose: an
        // unknown verdict that HAS been probed ("no answer yet") is a different
        // fact and keeps the ordinary line.
        if (reach(app) == Reach.UNKNOWN &&
            app.lastProbeAt <= 0 &&
            deviceReach(app) != DeviceReach.UNCHECKED
        ) {
            return listOfNotNull(
                deviceWords(app.reachable.ok),
                probeDetail(app),
                FIRST_CHECK_PENDING,
            ).joinToString(" · ")
        }
        val verdict = reachabilityWords(app.up, app.lastProbeAt, nowMs, retrofitApplied)
        val device = deviceWords(app.reachable.ok).takeIf { it !in verdict }
        return listOfNotNull(verdict, probeDetail(app), device).joinToString(" · ")
    }

    // ------------------------------------------------ the failing row's fix

    /**
     * Whether this row has something wrong worth disclosing.
     *
     * ⚠ ONLY A FAILING ROW OPENS (decision 55). The disclosure holds the
     * addresses that did not answer and the lines that would fix them; on a row
     * where everything answered it is an empty drawer with a chevron on it.
     */
    fun failing(app: App): Boolean =
        app.reachable.ok == false ||
            app.reachable.fix.any { it.isNotBlank() } ||
            // ⚠ AN ADVISORY MISS IS NOT A FAILURE (2026-10-02). A row read
            // "opens on your devices" with a "Why" toggle beside it, because
            // an address the daemon marks `required:false` still counted here. Null
            // is a pre-3.9 daemon, where every address counted, and still does.
            app.reachable.addresses.any { !it.ok && it.required != false }

    /**
     * The daemon's own sentence about the check, or null.
     *
     * ⚠ IT IS WHY A VERDICT IS MISSING. `ok = null` on this daemon means the
     * PROBE SET WAS EMPTY — no usable bind address and no tailnet address to try
     * — and "not checked yet" alone leaves the reader waiting for a check that
     * is never going to run.
     */
    fun reachNote(app: App): String? = app.reachable.note.trim().takeIf { it.isNotEmpty() }

    /**
     * Whether the row has a disclosure worth opening at all.
     *
     * Wider than [failing] by exactly one case: a row that is not failing but
     * carries a [reachNote] still has something to say, and a note with nowhere
     * to be drawn is a note nobody reads. [failing] keeps its narrow meaning,
     * because that is what the dot and the counts are about.
     */
    fun expandable(app: App): Boolean = failing(app) || reachNote(app) != null

    /** What the disclosure's toggle says: an accusation, or an explanation. */
    fun expandVerb(app: App): String = if (failing(app)) "Why" else "Details"

    /** One probed address, said so a reader can tell which one and why. */
    fun addressWords(address: AppAddress): String {
        val why = if (address.ok) "answered"
        else address.error?.trim()?.takeIf { it.isNotEmpty() } ?: "no answer"
        // An ADVISORY address says so, because a reader of a red row needs to know
        // which lines are the reason and which are merely news (appd 3.9).
        val tag = if (address.required == false) " · not required" else ""
        return "${address.addr} — $why$tag${savedOnWords(address)}"
    }

    /** " · saved on DATATREEX" for a failing address a device saved, or "". */
    fun savedOnWords(address: AppAddress): String {
        if (address.ok || address.pinnedBy.isEmpty()) return ""
        val names = address.pinnedBy.map { it.name?.trim()?.takeIf { n -> n.isNotEmpty() } ?: "a device" }.distinct()
        return " · saved on ${names.joinToString(", ")}"
    }

    /**
     * Whether this address may be forgotten from the Apps page: it failed, and
     * devices SAVED it. Forgetting removes it from huginn's own list of reported
     * routes. It runs none of the fix lines; those stay copy-only.
     */
    fun forgettable(address: AppAddress): Boolean = !address.ok && address.pinnedBy.isNotEmpty()

    /** How many addresses one row may list for itself — the daemon's `MAX_APP_ADDRS`, mirrored. */
    const val MAX_APP_ADDRS: Int = 8

    /**
     * The "Also check from" field, as a list: split, trimmed, de-duplicated.
     *
     * ⚠ THE DAEMON'S SEPARATORS AND THE DAEMON'S IDEA OF "THE SAME" (2026-10-02).
     * This split on four ASCII characters, so a no-break space pasted from a web
     * page or a chat left two addresses glued into one, refused with a 400 that
     * looked like nonsense on screen. Any whitespace now separates, as JS `\s`
     * does in `lib/apps.js`. And "FD00::1 fd00::1 [fd00::1]" was three entries here
     * and one there, so the 8-address limit disagreed; duplicates are judged by
     * [addressKey], the first spelling kept.
     */
    fun splitAddresses(text: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        fun flush() {
            val t = sb.toString().trim()
            if (t.isNotEmpty()) out += t
            sb.clear()
        }
        for (c in text) if (c == ',' || c.isWhitespace()) flush() else sb.append(c)
        flush()
        return out.distinctBy { addressKey(it) }
    }

    /**
     * One key per address however it was spelled: case folded, brackets, zone
     * and the `::ffff:` prefix dropped, an IPv6 literal written out in full. A
     * mirror of the daemon's canonical form for de-duplicating, not a validator.
     */
    fun addressKey(raw: String): String {
        var a = raw.trim().substringBefore('%').lowercase()
        if (a.startsWith("[") && a.endsWith("]")) a = a.substring(1, a.length - 1)
        if (a.startsWith("::ffff:") && '.' in a) a = a.removePrefix("::ffff:")
        if (':' !in a) return a
        val halves = a.split("::")
        if (halves.size > 2) return a
        val head = halves[0].split(':').filter { it.isNotEmpty() }
        val tail = if (halves.size == 2) halves[1].split(':').filter { it.isNotEmpty() } else emptyList()
        val zeros = if (halves.size == 2) 8 - head.size - tail.size else 0
        if (zeros < 0) return a
        val groups = head + List(zeros) { "0" } + tail
        return groups.joinToString(":") { g -> g.toIntOrNull(16)?.toString(16) ?: g }
    }

    /**
     * Why the daemon would refuse [host] as an address — for a row's "Also check
     * from" and for a reported route alike — or null.
     *
     * The daemon's rule, mirrored: a BARE host (no port, path, query, fragment or
     * user — 2026-10-02, `127.0.0.3#` used to be stored and probed on port 80),
     * in a class [urlProblem] allows. So `*.ts.net` and single-label names pass and
     * `huginn.home.arpa` does not.
     */
    fun addressProblem(host: String): String? {
        val h = host.trim()
        if (h.isEmpty()) return "Write an address, such as 192.0.2.20."
        if (h.any { it == '/' || it == '?' || it == '#' || it == '@' || it == '\\' || it.isWhitespace() }) {
            return "Only the address itself: no port, no path, no user."
        }
        val inner = if (h.startsWith("[") && h.endsWith("]")) h.substring(1, h.length - 1) else h
        if (inner.isEmpty() || '[' in inner || ']' in inner) return "Only the address itself: no port, no path, no user."
        // One colon is host:port; a v6 literal has at least two.
        if (inner.count { it == ':' } == 1) return "Only the address itself: no port, no path, no user."
        val authority = if (':' in inner) "[$inner]" else inner
        return urlProblem("http://$authority/")
    }

    /**
     * The hosts of the routes this device USES — what [HuginnClient.reportRoutes]
     * sends. Hosts only: the app's own port is what the daemon probes.
     *
     * ⚠⚠ NOT EVERY PIN (2026-10-02). The migration appends both built-ins to every
     * upgraded book as `byHand = false` seeds, so an install that only ever talked
     * on the LAN reported huginn's old Tailscale literal too — an address gone from
     * the host since 09-30 — and the daemon required every app to answer there:
     * every add a 422. The rule, each half for a reason:
     * - a route a PERSON put in the book ([PinnedRoute.byHand]) — they chose it, so
     *   they mean to dial it, even before it has answered once;
     * - the ACTIVE route — the device is dialling it now;
     * - any route that WORKS from this device: it has worked ([RouteHealth.lastWorkedAt])
     *   and its newest news is not a failure ([RouteHealth.reachable]). A seed that
     *   answered once before the 09-30 Tailscale cut and has failed ever since is
     *   history, not a route (verifier, 2026-10-02).
     * A seed nobody chose and the device does not reach is none of these.
     *
     * Lower-case, IPv6 without brackets: the daemon's spelling.
     */
    fun routeHosts(book: RouteBook, health: Map<String, RouteHealth>): List<String> =
        book.routes
            .filter { r ->
                val h = health[r.id]
                r.byHand || r.id == book.activeId || (h != null && h.lastWorkedAt > 0L && h.reachable == true)
            }
            .mapNotNull { r ->
                runCatching { Url(r.url).host }.getOrNull()
                    ?.trim()?.removePrefix("[")?.removeSuffix("]")?.lowercase()
                    ?.takeIf { it.isNotBlank() }
            }
            .distinct()

    /** What a device reports: [hosts] the daemon will take, and the [refused] ones it would 400. */
    data class RouteReport(val hosts: List<String>, val refused: List<String>)

    /**
     * [routeHosts], split by [addressProblem] BEFORE the round trip.
     *
     * ⚠ A REFUSED HOST IS HELD BACK AND NAMED, NOT SENT TO BE DROPPED (2026-10-02).
     * The daemon applies the valid rest and names a refused host in its 200 (it
     * used to drop it from a 200 that nobody read). Held back here as well, so the
     * notice is right even against a daemon that predates `refused`.
     */
    fun routeReport(book: RouteBook, health: Map<String, RouteHealth>): RouteReport {
        val all = routeHosts(book, health)
        val refused = all.filter { addressProblem(it) != null }
        return RouteReport(hosts = all.filter { it !in refused }, refused = refused)
    }

    /**
     * The Apps page's line about routes the daemon does not check, or null.
     *
     * Without it a device pinned only to `huginn.home.arpa` reads every row as
     * "opens on your devices" while the address it actually dials was never
     * asked.
     */
    fun routeNotice(refused: List<String>): String? {
        val hosts = refused.filter { it.isNotBlank() }.distinct()
        if (hosts.isEmpty()) return null
        return "Not checked from ${hosts.joinToString(", ")}: Huginn checks apps only at addresses at home, in your VPN and on the server itself, so an app need not answer at " +
            "this device's address there."
    }

    /** The page's bottom note: the retrofit line and the route notice, whichever there are. */
    fun pageNote(list: AppList, routeNotice: String?): String? =
        listOfNotNull(retrofitNote(list), routeNotice?.takeIf { it.isNotBlank() })
            .joinToString("\n").takeIf { it.isNotEmpty() }

    /**
     * Whether this daemon keeps a row's own addresses (appd 3.9+). Its list
     * always carries `requiredAddresses` — loopback at least — and an older one
     * has no such key, which decodes as empty.
     */
    fun supportsRowAddresses(list: AppList): Boolean = list.requiredAddresses.isNotEmpty()

    /**
     * Whether a saved row came back WITHOUT the addresses that were sent.
     *
     * ⚠ appd 3.8 ignores the key and still answers 201/200 (2026-10-02), so a form
     * that trusted the status told the person a list was saved when it was thrown
     * away. The row that comes back is the evidence; [ADDRESSES_DROPPED] says it.
     */
    fun addressesDropped(sent: List<String>, row: App): Boolean = sent.isNotEmpty() && row.addresses.isEmpty()

    const val ADDRESSES_DROPPED: String =
        "Saved, but without “Also check from”: that needs Huginn 3.9 or newer on the server."

    /**
     * Every fix line, VERBATIM and in order.
     *
     * Blank entries are dropped and nothing else is touched: no reformatting, no
     * shell quoting, no joining into a one-liner. A person is going to read these
     * and then run them, and every transformation between here and their terminal
     * is a chance to change what they run.
     */
    fun fixLines(app: App): List<String> = app.reachable.fix.filter { it.isNotBlank() }

    /**
     * ⚠⚠ THE SENTENCE THE DISCLOSURE EXISTS TO CARRY, and it is asserted as a
     * literal.
     *
     * The lines rebind a systemd unit on this host and sometimes add firewall
     * lines on a different machine entirely. No route applies them — by design,
     * on both sides — so the panel has one control, Copy, and without this
     * sentence a panel with one control reads as one somebody forgot to wire up.
     * Somebody would eventually wire it up.
     */
    const val FIX_NEVER_RUN: String =
        "Huginn never runs these. Copy them and run them yourself on the server."

    /**
     * The whole fix as one block of text, for the copy control.
     *
     * It leads with the app's own name because a clipboard full of `systemctl
     * edit` lines with no subject is four lines nobody can place — and the reader
     * has, by then, left the screen that said which row they came from.
     */
    fun fixText(app: App): String =
        fixTextOf(label(app), app.unit, app.reachable.addresses, fixLines(app))

    /**
     * The same payload, built from what the ADD FORM was handed by a 422.
     *
     * There is no [App] yet at that point — the add was refused, so nothing was
     * stored — and the person still has to run the same lines. One builder, so
     * the two paths cannot copy different text.
     */
    fun fixTextOf(
        title: String?,
        unit: String?,
        addresses: List<AppAddress>,
        fix: List<String>,
    ): String {
        val lines = fix.filter { it.isNotBlank() }
        if (lines.isEmpty()) return ""
        val out = StringBuilder()
        title?.trim()?.takeIf { it.isNotEmpty() }?.let { out.append("# ").append(it) }
        unit?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (out.isNotEmpty()) out.append(" — ") else out.append("# ")
            out.append(it)
        }
        if (out.isNotEmpty()) out.append("\n")
        addresses.filterNot { it.ok }.forEach { out.append("# ").append(addressWords(it)).append("\n") }
        lines.forEach { out.append(it).append("\n") }
        return out.toString().trim()
    }

    // --------------------------------------------------------------- the icon

    /** Whether the daemon holds a favicon for this row at all. */
    fun hasIcon(app: App): Boolean = app.icon

    /**
     * The letter the tile draws when there is no icon.
     *
     * Taken from [label] rather than from `name`, so a row with no name shows the
     * first letter of whatever the row actually leads with. A label that starts
     * with something that is not a letter gets `#`, because a tile with a bracket
     * on it reads as a rendering bug.
     */
    fun iconInitial(app: App): String {
        val first = label(app).trimStart().firstOrNull() ?: return "#"
        return if (first.isLetter()) first.uppercaseChar().toString() else "#"
    }

    // ---------------------------------------------------------------- words

    /** The row's own sub-line: what kind of page it is, its unit, and the note. */
    fun subtitle(app: App): String {
        val bits = mutableListOf(kindWords(app.kind))
        app.unit?.trim()?.takeIf { it.isNotEmpty() }?.let { bits += it }
        app.notes?.trim()?.takeIf { it.isNotEmpty() }?.let { bits += it }
        return bits.joinToString(" · ")
    }

    /**
     * The app's kind, always one of [KINDS].
     *
     * ⚠ UNKNOWN ⇒ [OTHER_KIND]. Null, blank and a word from a newer daemon all
     * land in the same real bucket, so no caller has to hold a fourth case.
     */
    fun kindWords(raw: String?): String {
        val word = raw?.trim()?.lowercase().orEmpty()
        return if (word in KINDS) word else OTHER_KIND
    }

    /**
     * What the kind picker offers.
     *
     * ⚠ THE DAEMON'S LIST WINS. [KINDS] is the client's mirror for rendering a
     * row whose kind arrived from somewhere; the editor must offer what THIS
     * daemon will accept, which is `kinds` on the wire — otherwise a newer
     * daemon's sixth kind is one nobody can ever choose.
     */
    fun kindChoices(list: AppList): List<String> =
        list.kinds.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() } ?: KINDS

    /** What an app row leads with. */
    fun label(app: App): String =
        app.name.replace(WHITESPACE_RUN, " ").trim().takeIf { it.isNotEmpty() }
            ?: app.id.takeIf { it.isNotBlank() }
            ?: app.url

    private val WHITESPACE_RUN = Regex("""\s+""")

    // --------------------------------------------------------------- the url

    /**
     * Why this address cannot be used, or null. A mirror of the daemon's rules,
     * so a typo is answered in the field rather than by a round trip.
     *
     * ⚠⚠ HTTPS IS NOT A FREE PASS HERE, AND THAT IS THE ONE PLACE THIS RULE
     * DELIBERATELY DIVERGES FROM [RouteGuard.isAllowed]. A pinned route's guard
     * may stop caring about the host once TLS is present, because TLS is what
     * makes it safe to send the bearer. An app carries no bearer — it is a link
     * the shell hands to a browser — so TLS buys nothing, and what actually
     * matters is that the registry cannot become a list of links to anywhere.
     * So this reuses RouteGuard's HOST CLASSES (via [RouteGuard.kindOf], which
     * is `classify` with a public name) and never its scheme shortcut.
     *
     * One addition RouteGuard has no use for: a SINGLE-LABEL name is allowed.
     * `http://huginn:8088/` is how every row in this registry is written, and a
     * name with no dot in it cannot resolve past the local search domain.
     *
     * ⚠⚠ THE HOST JUDGED IS THE HOST A BROWSER WILL VISIT.
     * This used to judge the host as written, but a browser — and the
     * daemon, through `new URL` in lib/apps.js — first percent-decodes it, maps
     * IDNA full stops to `.` and reads a numeric host as IPv4 in any of its
     * spellings. So `evil%2ecom`, `evil。com`, `0x08080808` or a decimal past
     * 2^31 had no dot, passed as a single-label name, and opened a public page. The host
     * is now put through those same steps first ([browserHost]); what cannot be
     * put through them faithfully is refused rather than guessed at.
     */
    fun urlProblem(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty()) return "Enter the app's address."
        if (url.length > URL_MAX) return "This address is too long."
        // The daemon's own first refusal, mirrored: a browser drops tabs and
        // newlines from inside a host and reads `\` as `/`, so either one makes
        // the address it visits differ from the text judged here.
        if (url.any { it.code <= 0x20 || it.code in 0x7f..0x9f || it == '\\' }) {
            return "An address has no spaces and no backslashes."
        }
        val scheme = url.substringBefore("://", missingDelimiterValue = "").lowercase()
        // ⚠ THE SCHEME IS REQUIRED, unlike the client's convenience upgrade of a
        // bare address: `huginn:8088` reads as a scheme called "huginn", and a
        // guard that silently made it http would be judging something other than
        // what was typed.
        if (scheme !in SCHEMES) return "The address has to start with http:// or https://"
        val rest = url.substringAfter("://")
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty()) return "This address is not complete: the name or number after http:// is missing."
        if ('@' in authority) return "Leave out the user name and the password."
        // Refused outright rather than normalised away: a path a client resolves
        // differently from the daemon is a link that goes somewhere else.
        if (".." in url) return "An address cannot contain .."
        val host = when (val h = browserHost(authority)) {
            is BrowserHost.Refused -> return h.why
            is BrowserHost.Name -> h.host
        }
        if (host.isEmpty()) return "This address is not complete: the name or number after http:// is missing."
        if (host.length > HOST_MAX) return "an app address's host is too long"
        // Single-label names first: `huginn` cannot leave the local search domain
        // and is what the whole seeded registry is written with.
        if (singleLabel(host)) return null
        // ⚠ kindOf, NOT isAllowed — see the KDoc. Judged as http on purpose, so
        // https cannot buy a public host a pass it has not earned. On the host
        // as the browser reads it, never on the text as written.
        val asUrl = if (':' in host) "http://[$host]" else "http://$host"
        if (RouteGuard.kindOf(asUrl) != RouteKind.CUSTOM) return null
        return "An app has to be on the server, at home or in your VPN."
    }

    /**
     * A name with no dot: it cannot resolve past the search domain. Letters,
     * digits, `-` and `_` only — and never a number, which [browserHost] has
     * already turned into a dotted IPv4 address.
     */
    private fun singleLabel(host: String): Boolean =
        host.isNotEmpty() && host.all { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }

    private val SCHEMES = setOf("http", "https")
    private const val HOST_MAX: Int = 253
    private const val URL_MAX: Int = 2000

    private const val NOT_AN_ADDRESS = "This is not an address."
    private const val NOT_ASCII = "Write the name in this address with plain letters only (a name with umlauts in its xn-- form)."

    /** What [browserHost] made of an authority. */
    private sealed interface BrowserHost {
        /** Lowercase; a dotted quad for any IPv4 spelling; an IPv6 literal without its brackets. */
        data class Name(val host: String) : BrowserHost
        data class Refused(val why: String) : BrowserHost
    }

    /**
     * The host a browser visits for [authority] (`host[:port]`, no userinfo):
     * the WHATWG URL host parser, as far as an app address needs it.
     *
     * - The port must be ASCII digits up to 65535, or the browser refuses the
     *   whole address.
     * - Percent-escapes are decoded, as the browser does before anything else.
     * - ⚠ ANYTHING NOT ASCII IS REFUSED, not mapped. A browser maps it through
     *   the full IDNA table — `。` `．` `｡` become `.`, fullwidth letters become
     *   ASCII — and a partial copy of that table here is a copy that disagrees
     *   on whichever character it lacks. Nothing is lost: the daemon stores the
     *   ASCII form `new URL` gives it, so a host it accepted never arrives
     *   spelled any other way.
     * - A host that ends in a number is IPv4 in every spelling a browser
     *   accepts — hex, octal, fewer than four parts, one 32-bit number — and is
     *   returned dotted; one the browser cannot read is refused.
     */
    private fun browserHost(authority: String): BrowserHost {
        val hostText: String
        val portText: String?
        if (authority.startsWith("[")) {
            val close = authority.indexOf(']')
            if (close < 0) return BrowserHost.Refused(NOT_AN_ADDRESS)
            hostText = authority.substring(1, close)
            val tail = authority.substring(close + 1)
            portText = when {
                tail.isEmpty() -> null
                tail.startsWith(":") -> tail.substring(1)
                else -> return BrowserHost.Refused(NOT_AN_ADDRESS)
            }
        } else {
            hostText = authority.substringBefore(':')
            portText = if (':' in authority) authority.substringAfter(':') else null
        }
        if (portText != null && portText.isNotEmpty() &&
            (portText.any { it !in '0'..'9' } || (portText.trimStart('0').length > 5) ||
                portText.toInt() > 65535)
        ) {
            return BrowserHost.Refused(NOT_AN_ADDRESS)
        }
        if (authority.startsWith("[")) {
            // An IPv6 literal is not percent-decoded or IDNA-mapped; RouteGuard
            // judges its characters and its class.
            return BrowserHost.Name(hostText.lowercase())
        }
        val decoded = StringBuilder(hostText.length)
        var i = 0
        while (i < hostText.length) {
            val c = hostText[i]
            if (c.code >= 0x80) return BrowserHost.Refused(NOT_ASCII)
            if (c != '%') { decoded.append(c); i++; continue }
            val hi = if (i + 1 < hostText.length) hexValue(hostText[i + 1]) else -1
            val lo = if (i + 2 < hostText.length) hexValue(hostText[i + 2]) else -1
            if (hi < 0 || lo < 0) return BrowserHost.Refused(NOT_AN_ADDRESS)
            val byte = hi * 16 + lo
            if (byte >= 0x80) return BrowserHost.Refused(NOT_ASCII)
            decoded.append(byte.toChar())
            i += 3
        }
        val host = decoded.toString().lowercase()
        if (host.isEmpty()) return BrowserHost.Refused("This address is not complete: the name or number after http:// is missing.")
        // What no host may contain, decoded or not (WHATWG's forbidden domain
        // code points): the browser refuses the whole address.
        if (host.any { it.code < 0x20 || it in FORBIDDEN_IN_HOST }) return BrowserHost.Refused(NOT_AN_ADDRESS)
        if (!endsInNumber(host)) return BrowserHost.Name(host)
        return ipv4(host)?.let { BrowserHost.Name(it) } ?: BrowserHost.Refused(NOT_AN_ADDRESS)
    }

    private val FORBIDDEN_IN_HOST: Set<Char> =
        setOf(' ', '#', '%', '/', ':', '<', '>', '?', '@', '[', '\\', ']', '^', '|', '\u007f')

    private fun hexValue(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    /** WHATWG "ends in a number": whether a browser will read [host] as IPv4. */
    private fun endsInNumber(host: String): Boolean {
        val parts = host.split('.').toMutableList()
        if (parts.last().isEmpty()) {
            if (parts.size == 1) return false
            parts.removeAt(parts.lastIndex)
        }
        val last = parts.last()
        if (last.isNotEmpty() && last.all { it in '0'..'9' }) return true
        return ipv4Number(last) != null
    }

    /**
     * WHATWG's IPv4 parser: [host] as a dotted quad, or null where a browser
     * refuses it. `0x7f.1`, `0177.0.0.1`, `127.1` and `2130706433` are all
     * `127.0.0.1`.
     */
    private fun ipv4(host: String): String? {
        val parts = host.split('.').toMutableList()
        if (parts.last().isEmpty() && parts.size > 1) parts.removeAt(parts.lastIndex)
        if (parts.size > 4) return null
        val numbers = parts.map { ipv4Number(it) ?: return null }
        if (numbers.dropLast(1).any { it > 255 }) return null
        val last = numbers.last()
        if (last >= 1L shl (8 * (5 - numbers.size))) return null
        var v = last
        numbers.dropLast(1).forEachIndexed { k, n -> v += n shl (8 * (3 - k)) }
        return "${(v shr 24) and 255}.${(v shr 16) and 255}.${(v shr 8) and 255}.${v and 255}"
    }

    /**
     * WHATWG's IPv4 number: decimal, `0x` hex or leading-zero octal, or null.
     * Saturates at 2^32 — anything that large is refused by [ipv4] anyway, and
     * a browser accepts any number of leading zeros, so the digits are not.
     */
    private fun ipv4Number(part: String): Long? {
        if (part.isEmpty()) return null
        var digits = part
        var radix = 10
        if (digits.length >= 2 && (digits.startsWith("0x") || digits.startsWith("0X"))) {
            digits = digits.substring(2)
            radix = 16
        } else if (digits.length >= 2 && digits[0] == '0') {
            digits = digits.substring(1)
            radix = 8
        }
        var v = 0L
        for (c in digits) {
            val d = hexValue(c)
            if (d < 0 || d >= radix) return null
            v = minOf(v * radix + d, 1L shl 32)
        }
        return v
    }

    /**
     * Whether pressing this row may hand its address to a browser.
     *
     * ⚠⚠ THE ROW IS THE LINK NOW. The whole row is the control — there is no
     * separate Open verb to disable — so a row whose address the rules refuse
     * must not be pressable at all, rather than pressable and silently inert.
     */
    fun openable(app: App): Boolean = urlProblem(app.url) == null

    // ------------------------------------------------------ the transition

    /**
     * The one line at the bottom of the page while the retrofit is outstanding,
     * or null.
     *
     * It names the addresses the daemon probes from, because "opens on the server only"
     * with no addresses beside it is a verdict with no way to check it — and
     * those addresses are the whole content of the rule the owner set: if a
     * device can reach huginn to read this page, it must be able to reach the
     * app.
     */
    fun retrofitNote(list: AppList): String? {
        if (list.retrofitApplied) return null
        val needs = list.apps.count { deviceReach(it.reachable.ok) == DeviceReach.RETROFIT }
        if (needs == 0) return null
        val parts = mutableListOf("Opens on the server only: $needs of ${list.apps.size}")
        list.clientAddresses.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
            ?.let { parts += "your devices reach the server at ${it.joinToString(", ")}" }
        return parts.joinToString(" · ")
    }
}
