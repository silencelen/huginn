package com.silencelen.huginn.ui

import com.silencelen.huginn.data.PlanLimit
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.SavedAccount
import kotlin.math.roundToInt

/**
 * The words under a saved login in Settings. Pure, so the phone and the desktop
 * cannot say different things and the bands can be asserted without a composable.
 *
 * The first line is today's line (weekly figure, plan, freshness, "active") with
 * the weekly reset folded into its figure; a daemon that sends none of the newer
 * fields therefore produces exactly the line it always did. Every other note
 * exists only when its data does.
 */
object AccountNotes {

    /** After a switch by hand: what new work is signed in with, and what becomes of the sessions that run. */
    fun switched(email: String?): String =
        "Now signed in as ${email?.takeIf { it.isNotBlank() } ?: "another account"}. " +
            "Running sessions stop at one of their next steps, and then ask how to go on."

    /**
     * [a] with the figures that Status has for it, if it is the login in use: the server reads the plan of that one all the time, and what it
     * keeps for each saved login may be from yesterday. Any other login, and a [plan] without a week in it or of another login, change nothing.
     */
    fun asInUse(a: SavedAccount, plan: Plan?, nowMs: Long): SavedAccount {
        val whose = plan?.account
        val other = whose != null && (whose.slug?.let { it != a.slug } ?: whose.email?.let { !it.equals(a.email, ignoreCase = true) } ?: false)
        val week = plan?.limits?.let { all -> all.firstOrNull { it.kind == "weekly_all" } ?: all.firstOrNull { it.group == "weekly" } }
        if (!a.isActive || other || week == null) return a
        val session = plan.limits.firstOrNull { it.kind == "session" }
        fun resets(limit: PlanLimit?) = PlanFormat.parseIsoToEpochMs(limit?.resetsAt)?.div(1000)
        return a.copy(
            weeklyPercent = week.percent, weeklyResetsAt = resets(week), sessionPercent = session?.percent, sessionResetsAt = resets(session),
            planLive = false, planAgeSec = plan.fetchedAt?.let { ((nowMs - it) / 1000).coerceAtLeast(0) },
        )
    }

    /** A reset instant as the calendar says it; see [TimeWords.calendarWord]. */
    fun resetClock(atSec: Long?, nowMs: Long, fmt: TimeFormat): String =
        TimeWords.calendarWord(atSec?.times(1000L), nowMs, fmt)

    /**
     * @param fmtAt the zone/12-24h rules in force AT the instant being drawn
     *   (the offset differs across a DST edge); the shells pass `localTimeFormat`.
     */
    fun lines(a: SavedAccount, nowMs: Long, fmtAt: (Long) -> TimeFormat): List<String> {
        val out = mutableListOf<String>()

        val weekly = buildString {
            a.weeklyPercent?.let { append("${it.roundToInt()}% of week") }
            resetPhrase(a.weeklyResetsAt, nowMs, fmtAt)?.let {
                if (isNotEmpty()) append(" · ")
                append(if (isEmpty()) "week $it" else it)
            }
        }
        val head = listOfNotNull(
            weekly.ifEmpty { null },
            a.subscriptionType,
            freshWords(a, nowMs),
            if (a.isActive) "active" else null,
        )
        if (head.isNotEmpty()) out += head.joinToString(" · ")

        val session = buildString {
            a.sessionPercent?.let { append("5h ${it.roundToInt()}%") }
            resetPhrase(a.sessionResetsAt, nowMs, fmtAt)?.let {
                if (isNotEmpty()) append(" · ")
                append(if (isEmpty()) "5h $it" else it)
            }
        }
        if (session.isNotEmpty()) out += session

        val tail = mutableListOf<String>()
        val age = a.planAgeSec
        if (!a.planLive && age != null && age >= 60L && (a.weeklyPercent != null || a.sessionPercent != null)) {
            tail += "as of ${TimeWords.agoMs(nowMs - age * 1000L, nowMs)}"
        }
        renewal(a, nowMs)?.let { tail += it }
        val last = a.lastActiveAt
        if (!a.isActive && last != null && last > 0L) {
            tail += "last active ${lastActiveWord(last, nowMs, fmtAt)}"
        }
        if (tail.isNotEmpty()) out += tail.joinToString(" · ")
        return out
    }

    /**
     * How a saved login stands, in words that say whether somebody must do something. The daemon's own words did not:
     * "unrefreshable" is a login to sign in to again, and "expiring" is one that needs nothing. `fresh` is the ordinary state and
     * is left unsaid. A word this app does not know is shown as it came.
     */
    private fun freshWords(a: SavedAccount, nowMs: Long): String? = when (a.freshness) {
        null, "", "fresh" -> null
        // The time under it says the same, while there is one: it may have passed since the server was last asked.
        "expiring" -> if (renewal(a, nowMs) != null) null else "renews itself soon"
        "refreshing" -> "renewing now"
        // The login in use is Claude Code's to renew, which it does with its next request; Refresh leaves that one alone.
        "expired" -> if (a.isActive) "ran out, renews itself with the next message" else "ran out, Refresh renews it"
        "unrefreshable" -> "ran out, sign in again"
        else -> a.freshness
    }

    /** "renews itself within 5h": not "expires", for nobody has to do anything. Null without a time that is still to come. */
    private fun renewal(a: SavedAccount, nowMs: Long): String? {
        val at = (a.tokenExpiresAt ?: 0L) * 1000L
        if (at <= nowMs || a.freshness == "expired" || a.freshness == "unrefreshable") return null
        return HeadroomRules.shortUntilMs(at, nowMs)?.takeIf { it != "now" }?.let { "renews itself within $it" }
    }

    /**
     * For a login that Claude did not vouch for when huginn asked just now, or null. Every login is asked each time, so this is one
     * of two things: Claude could not be reached, which passes, or it refused the login (revoked, the account closed), which takes a
     * sign-in. The server does not say which, so neither is claimed. One that has run out says so in its own words above.
     */
    fun unchecked(a: SavedAccount): String? =
        if (a.verified || a.freshness == "unrefreshable" || a.freshness == "expired" || a.freshness == "refreshing") null
        else "Claude did not confirm this login just now. If that stays so, sign in again."

    /** "resets Tue 2:00 pm (in 3d 2h)", or null when there is no future reset. */
    private fun resetPhrase(atSec: Long?, nowMs: Long, fmtAt: (Long) -> TimeFormat): String? {
        if (atSec == null || atSec <= 0L) return null
        val atMs = atSec * 1000L
        if (atMs <= nowMs) return null
        val until = HeadroomRules.shortUntilMs(atMs, nowMs) ?: return null
        return "resets ${resetClock(atSec, nowMs, fmtAt(atMs))} (in $until)"
    }

    private fun lastActiveWord(atSec: Long, nowMs: Long, fmtAt: (Long) -> TimeFormat): String {
        val atMs = atSec * 1000L
        val fmt = fmtAt(atMs)
        return when (TimeWords.dayDelta(atMs, nowMs, fmt)) {
            0L -> "today"
            -1L -> "yesterday"
            else -> TimeWords.calendarWord(atMs, nowMs, fmt, withClock = false)
        }
    }
}
