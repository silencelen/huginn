package com.silencelen.huginn.ui

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.TranscriptEvent

/**
 * Queued messages as bubbles a person can edit or delete (appd 3.22.0).
 *
 * A session's queued messages live in Claude Code's own input queue
 * ([CcQueue]) and are not in the transcript until Claude Code takes them, so
 * [withQueued] draws them after the last event. A chat's are already in its
 * transcript as [TranscriptEvent.queued] events carrying a pendingId. Both get
 * the same two actions, gated here so both shells agree on when they appear.
 *
 * ⚠ NEVER A CLAIMED SUCCESS. A bubble leaves because the daemon's fresh queue
 * (or the transcript) no longer has it; a refusal is said in one plain line
 * ([noteFor]); a failed request says it failed and nothing more.
 */
object QueuedEdits {

    const val NEEDS_DAEMON: String = "Editing queued messages needs huginn-appd 3.22.0 or newer"
    const val ALREADY_TOOK: String = "Claude already took this message"
    const val BUSY: String = "Couldn't edit right now — try again"
    const val UNKNOWN: String = "Couldn't tell what's queued; nothing was changed"
    const val BANG: String = "This message can't be edited here — it starts with !"
    const val NOT_EDITABLE: String = "This message can't be edited here"
    const val UNSENT_LEAD: String = "Some queued messages could not be put back:"
    const val DELETE_ASK: String = "Delete this queued message?"
    const val EMPTY_ASK: String = "An empty message deletes it. Delete this queued message?"

    /**
     * Slack between Claude Code stamping the queue record (ms) and the user
     * record it writes when it takes the message (whole seconds).
     */
    private const val TAKEN_SLACK_MS: Long = 2_000L

    /** Which actions a queued bubble offers, and whether they can be pressed now. */
    data class Actions(val edit: Boolean, val delete: Boolean, val enabled: Boolean) {
        val any: Boolean get() = edit || delete

        companion object {
            val NONE: Actions = Actions(edit = false, delete = false, enabled = false)
        }
    }

    /** One line under a bubble (or where it was), for the message [id]. */
    data class Note(val id: String, val text: String)

    /**
     * The edits of ONE target (a session or a chat) as the shell holds them.
     *
     * @property supported false once this server answered it has no such route.
     * @property inFlight the id whose request is out; every action waits for it.
     * @property fresh the queue the last session answer carried, shown in place
     *   of [freshOver] — the polled queue it was answered against — until a
     *   newer poll replaces that one.
     */
    data class State(
        val supported: Boolean = true,
        val inFlight: String? = null,
        val note: Note? = null,
        val unsent: List<String> = emptyList(),
        val fresh: CcQueue? = null,
        val freshOver: CcQueue? = null,
        val hasFresh: Boolean = false,
    ) {
        /** The request for [id] may go; null when one is already out or the server has no route. */
        fun begin(id: String): State? =
            if (!supported || inFlight != null) null else copy(inFlight = id, note = null, unsent = emptyList())

        /**
         * The daemon answered [r] for [id], whose text was [text]. [polled] is
         * the session's polled queue right now (null for a chat).
         */
        fun finish(id: String, r: QueueEditResult, text: String?, polled: CcQueue?): State {
            val line = noteFor(r, text)
            return copy(
                supported = supported && r.supported,
                inFlight = null,
                note = line?.let { Note(id, it) },
                unsent = r.unsent.orEmpty().filter { it.isNotEmpty() },
                fresh = if (r.supported && r.ccQueue != null) r.ccQueue else fresh,
                freshOver = if (r.supported && r.ccQueue != null) polled else freshOver,
                hasFresh = hasFresh || (r.supported && r.ccQueue != null),
            )
        }

        /** The request never got an answer: say so, and free the actions. */
        fun failed(id: String, message: String?): State = copy(
            inFlight = null,
            note = Note(id, "Couldn't reach huginn — nothing was confirmed" + (message?.let { ": $it" } ?: "")),
        )

        /** The queue to draw: the answer's while the poll it was answered against is still the latest. */
        fun queue(polled: CcQueue?): CcQueue? = if (hasFresh && polled === freshOver) fresh else polled

        fun dismiss(): State = copy(note = null, unsent = emptyList())
    }

    /**
     * What the queued bubbles at the tail look like to a follower: each one's id
     * and text length, in order. The follow latch is keyed on the transcript's
     * `nextOffset`, which a queued bubble (appended after the last event, never
     * read from the transcript) does not move; the row count misses a bubble
     * swapped for another, and the last event's text misses an edit. This is the
     * part of the tail only the queue changes. Empty when nothing is queued.
     */
    fun followMark(events: List<TranscriptEvent>): List<Any?> =
        events.filter { it.queued }.map { it.pendingId to it.text.orEmpty().length }

    /**
     * The transcript with the session's queued messages drawn after it: every
     * non-system item, as a `user` event marked queued whose pendingId is the
     * item id, minus any item the transcript already shows (Claude took it and
     * the queue record lags). Each delivered event accounts for ONE item, and
     * only one queued no earlier than it, so two identical queued texts stay two
     * bubbles and an older identical message never hides a new one.
     */
    fun withQueued(events: List<TranscriptEvent>, queue: CcQueue?): List<TranscriptEvent> {
        val items = queue?.items?.filter { !it.system }.orEmpty()
        if (items.isEmpty()) return events
        val used = BooleanArray(events.size)
        val shown = items.filter { item ->
            val i = events.indices.firstOrNull { !used[it] && takenBy(events[it], item) }
            if (i != null) used[i] = true
            i == null
        }
        if (shown.isEmpty()) return events
        return events + shown.mapIndexed { k, item ->
            TranscriptEvent(
                seq = -(k + 1),
                kind = "user",
                ts = item.at?.div(1000L),
                text = item.text,
                queued = true,
                pendingId = item.id,
            )
        }
    }

    private fun takenBy(ev: TranscriptEvent, item: CcQueueItem): Boolean {
        if (ev.kind != "user" || ev.queued || ev.sidechain) return false
        val said = ev.text?.trim() ?: return false
        val queued = item.text.trim()
        val same = said == queued || (item.truncated && queued.isNotEmpty() && said.startsWith(queued.trimEnd('…')))
        if (!same) return false
        val at = item.at ?: return true
        val ts = ev.ts ?: return true
        return ts * 1000L >= at - TAKEN_SLACK_MS
    }

    /**
     * A session bubble's actions, by its pendingId. None for a system item, an
     * uncertain queue, an item the daemon does not call editable, or a server
     * without the route; Edit is withheld from a truncated item (saving a cut
     * text would lose the rest), Delete is not.
     */
    fun sessionActions(id: String?, queue: CcQueue?, state: State): Actions {
        if (id == null || queue == null || !queue.certain || !state.supported) return Actions.NONE
        val item = queue.items.firstOrNull { it.id == id } ?: return Actions.NONE
        if (item.system || !item.editable) return Actions.NONE
        return Actions(edit = !item.truncated, delete = true, enabled = state.inFlight == null)
    }

    /** A chat bubble's actions: only a queued event that carries its pendingId. */
    fun chatActions(ev: TranscriptEvent, state: State): Actions {
        if (!ev.queued || ev.pendingId == null || !state.supported) return Actions.NONE
        return Actions(edit = true, delete = true, enabled = state.inFlight == null)
    }

    /** The one line an answer leaves; null when the change itself is the answer. */
    fun noteFor(r: QueueEditResult, text: String?): String? = when (r.result) {
        "deleted", "edited" -> null
        "already_delivered" -> ALREADY_TOOK
        "busy" -> BUSY
        "unknown" -> UNKNOWN
        "not_editable" -> if (text?.trimStart()?.startsWith("!") == true) BANG else NOT_EDITABLE
        QueueEditResult.UNSUPPORTED -> NEEDS_DAEMON
        else -> "Huginn didn't say what happened — check the message" + (r.error?.let { ": $it" } ?: "")
    }
}
