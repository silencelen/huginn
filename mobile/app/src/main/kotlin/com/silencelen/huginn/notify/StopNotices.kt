package com.silencelen.huginn.notify

import com.silencelen.huginn.data.SessionProject

/**
 * The phone's notice of sessions that stopped because the server's account changed, decided without a Context. When it comes
 * and what it says is [AccountStops]; here is where it stands on this phone, and the server's push of the same.
 *
 * It has ONE place ([KEY]), whether it is about one session or thirty, and whoever tells of them, the server's push or this
 * phone where none comes: the later one replaces the earlier. A tap opens the only one of them, or else the list of sessions.
 * It is under "Needs you", and there is nothing to answer yet, so there are no buttons: what they ask comes with the next
 * message to them, and then a session's question has that session's own place, as ever.
 */
object StopNotices {

    /** The server's push of them (appd 3.31.0). Its subject is the only one of them; of several it names nobody to a program. */
    const val KIND: String = "sessions_stopped"

    /** No session's place can be this one: a tmux name has no colon. */
    const val KEY: String = "sessions:stopped"

    /** How it is handed to [SessionWatchWorker.post]. What the last four leave out is left out on purpose. */
    data class PostArgs(
        val title: String,
        val text: String,
        val session: String? = null,
        val key: String = KEY,
        val openSessions: Boolean = session == null,
        val answers: List<SessionWatchWorker.Companion.AnswerOption> = emptyList(),
        val fingerprint: String? = null,
        val replyChat: String? = null,
        val isResult: Boolean = false,
    )

    /** This phone's own, about [names]. [project]: whose member the only one of them is. */
    fun postArgs(names: List<String>, project: SessionProject? = null): PostArgs =
        PostArgs(AccountStops.title(names, project), AccountStops.text(names), session = names.singleOrNull())

    /** The server's push of them, in its own words; null for any other kind. */
    fun fromPush(kind: String, title: String, text: String, subject: String? = null): PostArgs? =
        if (kind != KIND) null
        else PostArgs(title.ifBlank { subject?.let { AccountStops.title(listOf(it)) } ?: "Sessions need you" }, text, session = subject)

    /** So long after the last of them the next one rings again, though the notice still stands. */
    private const val JOIN_MS = 15 * 60_000L

    /** Whether one posted now only joins the notice that is up, posted at [upSince], and so rings no more than that did. */
    fun joins(upSince: Long?, nowMs: Long): Boolean = upSince != null && nowMs - upSince in 0 until JOIN_MS
}
