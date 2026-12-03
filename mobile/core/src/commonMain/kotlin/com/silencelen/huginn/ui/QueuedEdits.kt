package com.silencelen.huginn.ui

import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.TranscriptEvent

/**
 * Queued messages as bubbles a person can edit or delete (appd 3.22.0).
 *
 * A session's queued messages live in Claude Code's own input queue
 * ([CcQueue]), and the daemon's transcript reader ALSO draws each one while it
 * waits: a `user` event marked [TranscriptEvent.queued], with no pendingId (its
 * "copy"), read from the same `enqueue` record the queue is replayed from.
 * [withQueued] lays the queue over the transcript, one bubble per message. A
 * chat's are in its transcript as [TranscriptEvent.queued] events carrying a
 * pendingId. Both get the same two actions, gated here so both shells agree on
 * when they appear.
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
     * The transcript with the session's queue laid over it: ONE bubble per message.
     *
     * ⚠⚠ A WAITING MESSAGE IS ALREADY IN THE TRANSCRIPT, as its copy (see the
     * class note). Drawing every item no DELIVERED message accounted for drew each
     * one twice — the copy footed `queued`, then the item footed `queued · Edit ·
     * Delete` (2026-12-02).
     *
     * So each item first finds its OWN enqueue: the copy with the same words
     * stamped in the same second (the copy's `ts` is seconds, the item's `at`
     * milliseconds), the k-th such copy for the k-th such item. Never the words
     * alone: twins sent in one second stay two, and an older message with the same
     * words is never taken for a newer one. A waiting copy found that way becomes
     * the one bubble, where the transcript has it, carrying the item's id and the
     * item's own row ([queuedSeq]), so an Edit opened before the copy landed stays
     * open. A copy the merge has already un-badged accounts for its item the same
     * way; then a delivered message no earlier than the item does ([takenBy] — a
     * cold open draws a delivery at its drain point). An item nothing accounts for
     * is drawn after the last event, as the queue is often read first.
     *
     * A copy the queue no longer holds stays as the transcript has it — `queued`,
     * no actions — until the transcript reports the delivery: Claude can take a
     * message a poll before the transcript says so, and dropping the copy would
     * blink the message out and back in.
     */
    fun withQueued(events: List<TranscriptEvent>, queue: CcQueue?): List<TranscriptEvent> {
        val view = events
        val items = queue?.items?.filter { !it.system }.orEmpty()
        if (items.isEmpty()) return view
        val used = BooleanArray(view.size)
        val bound = arrayOfNulls<CcQueueItem>(view.size)
        val alone = ArrayList<CcQueueItem>()
        for (item in items) {
            val i = view.indices.firstOrNull { !used[it] && sameEnqueue(view[it], item) }
                ?: view.indices.firstOrNull { !used[it] && takenBy(view[it], item) }
            if (i == null) { alone += item; continue }
            used[i] = true
            if (view[i].queued) bound[i] = item
        }
        if (alone.isEmpty() && bound.all { it == null }) return view
        val rows = HashSet<Int>()
        val out = ArrayList<TranscriptEvent>(view.size + alone.size)
        view.forEachIndexed { i, ev ->
            val item = bound[i]
            out += if (item == null) ev else ev.copy(seq = queuedSeq(item.id, rows), pendingId = item.id)
        }
        alone.forEach { item ->
            out += TranscriptEvent(
                seq = queuedSeq(item.id, rows),
                kind = "user",
                ts = item.at?.floorDiv(1000L),
                text = item.text,
                queued = true,
                pendingId = item.id,
            )
        }
        return out
    }

    /** A person's own message as the transcript draws it: a session copy carries no pendingId. */
    private fun isCopy(ev: TranscriptEvent): Boolean = ev.kind == "user" && !ev.sidechain && ev.pendingId == null

    /** The same `enqueue` record: the same words, stamped in the same second (the cheap test first). */
    private fun sameEnqueue(ev: TranscriptEvent, item: CcQueueItem): Boolean =
        isCopy(ev) && ev.ts == item.at?.floorDiv(1000L) && sameWords(ev, item)

    private fun sameWords(ev: TranscriptEvent, item: CcQueueItem): Boolean {
        val said = ev.text?.trim() ?: return false
        val queued = item.text.trim()
        return said == queued || (item.truncated && queued.isNotEmpty() && said.startsWith(queued.trimEnd('…')))
    }

    private fun takenBy(ev: TranscriptEvent, item: CcQueueItem): Boolean {
        if (ev.kind != "user" || ev.queued || ev.sidechain) return false
        if (!sameWords(ev, item)) return false
        val at = item.at ?: return true
        val ts = ev.ts ?: return true
        return ts * 1000L >= at - TAKEN_SLACK_MS
    }

    /**
     * The row a queued bubble is drawn as, from its item's id: the item drawn on
     * its own and then on the transcript's copy is ONE row (an Edit open on it
     * survives the copy landing), and another item leaving does not renumber it.
     * Far below any seq a "Load earlier" page takes (those count down from the
     * window's first), and never one of the transcript's own.
     */
    private fun queuedSeq(id: String, taken: MutableSet<Int>): Int {
        var seq = QUEUED_SEQ_TOP - (id.hashCode() and 0x0FFFFFFF)
        while (!taken.add(seq)) seq -= 1
        return seq
    }

    private const val QUEUED_SEQ_TOP: Int = -1_000_000_000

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
