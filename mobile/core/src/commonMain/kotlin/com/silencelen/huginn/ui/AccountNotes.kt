package com.silencelen.huginn.ui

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
            // `fresh` is the ordinary state and is left unsaid (as it always was).
            a.freshness?.takeIf { it != "fresh" },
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
        val expiry = a.tokenExpiresAt
        if (expiry != null && expiry > 0L && a.freshness != "expired" && a.freshness != "unrefreshable") {
            HeadroomRules.shortUntilMs(expiry * 1000L, nowMs)?.takeIf { it != "now" && expiry * 1000L > nowMs }
                ?.let { tail += "token expires in $it" }
        }
        val last = a.lastActiveAt
        if (!a.isActive && last != null && last > 0L) {
            tail += "last active ${lastActiveWord(last, nowMs, fmtAt)}"
        }
        if (tail.isNotEmpty()) out += tail.joinToString(" · ")
        return out
    }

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
