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

    const val NEEDS_DAEMON: String = "To change a waiting message, the server needs huginn-appd 3.22.0 or newer"
    const val ALREADY_TOOK: String = "Claude already took this message"
    const val GONE: String = "This message is not waiting any more"
    const val BUSY: String = "Couldn't edit right now — try again"
    const val UNKNOWN: String = "Couldn't tell what's queued; nothing was changed"
    const val PARTLY: String = "This stopped part-way. What could not be put back is at the end"
    const val BANG: String = "This message starts with !, so it cannot be changed here"
    const val NOT_EDITABLE: String = "This message cannot be changed here"
    const val UNSENT_LEAD: String = "Some waiting messages could not be put back:"
    const val LEFT_LEAD: String = "Your change to a waiting message was not made. What you had written:"
    const val LOST_LEAD: String = "This was still waiting when the session ended:"
    const val FAILED_LEAD: String = "The server could not send this:"
    const val KEPT: String = "what you have written is kept"
    const val CHANGED: String = "This message was changed somewhere else. Save puts yours in its place"
    const val TAKEN_BACK: String = "This message was taken back on another device"
    const val UNSURE: String = "The server stopped while it was typing this message. It may not have arrived, and is not sent again"
    const val MAY_HAVE_GONE: String = "This message may have been sent as well. Look at the conversation before you send it again"
    const val NOT_WHOLE: String = "Not taken back: Huginn could not read all of this message. Try again"
    const val SAVING: String = "Saving…"
    const val DELETING: String = "Deleting…"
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
         *
         * ⚠ A REFUSAL BRINGS THE QUEUE THAT IS SHOWN ALREADY, or one that somebody else is changing just then. Neither is
         * news: taken for that, it stood in the way of the next change made elsewhere, and while that typed the messages
         * back each of them was there twice.
         */
        fun finish(id: String, r: QueueEditResult, text: String?, polled: CcQueue?): State {
            val line = noteFor(r, text)
            val shown = copy(inFlight = null).queue(polled)
            val news = r.ccQueue?.takeIf { r.supported && !it.changing && (it.items != shown?.items || it.certain != shown.certain) }
            return copy(
                supported = supported && r.supported,
                inFlight = null,
                note = line?.let { Note(id, it) },
                unsent = r.unsent.orEmpty().filter { it.isNotEmpty() },
                fresh = news ?: fresh,
                freshOver = if (news != null) polled else freshOver,
                hasFresh = hasFresh || news != null,
            )
        }

        /** The request never got an answer: say so, and free the actions. */
        fun failed(id: String, message: String?): State = copy(
            inFlight = null,
            note = Note(id, "It is not known whether this was changed: nothing was confirmed." + (message?.let { " $it" } ?: "")),
        )

        /**
         * The queue to draw: the answer's while the poll it was answered against is still the latest, and [polled] marked as
         * [CcQueue.changing] is still that one. The same mark is on it for as long as a request is out: the poll that brings
         * it may come later than the transcript that has the first of them typed back.
         */
        fun queue(polled: CcQueue?): CcQueue? {
            val same = polled === freshOver || polled?.changing == true && polled.items == freshOver?.items
            val queue = if (hasFresh && same) fresh else polled
            return if (inFlight == null || queue == null || queue.changing) queue else queue.copy(changing = true)
        }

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
     * [queue] with the messages the server itself still holds for the session behind it ([held], from this app's own sends): they wait
     * like the others, and are changed and taken out through the same two routes. One that has just gone from there into Claude Code's
     * own queue is in both for a moment, and is shown once.
     */
    fun withHeld(queue: CcQueue?, held: List<CcQueueItem>): CcQueue? {
        if (held.isEmpty()) return queue
        val there = queue?.items.orEmpty()
        val more = held.filter { h -> there.none { it.id == h.id || it.text.trim() == h.text.trim() && (it.at ?: Long.MAX_VALUE) >= (h.at ?: 0L) - TAKEN_SLACK_MS } }
        if (more.isEmpty()) return queue
        return (queue ?: CcQueue(certain = true)).let { it.copy(certain = it.certain || there.isEmpty(), items = there + more) }
    }

    /** [words] that are taken back into a text field in which [draft] is: they were written before that. */
    fun intoField(words: String, draft: String?): String = if (draft.isNullOrBlank()) words else if (draft.trim() == words.trim()) draft else "$words\n\n$draft"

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
     * milliseconds), the k-th such copy for the k-th such item ([ownCopies]). Never
     * the words alone: twins sent in one second stay two, and an older message with
     * the same words is never taken for a newer one. A waiting copy found that way becomes
     * the one bubble, where the transcript has it, carrying the item's
     * [CcQueueItem.key] and the item's own row ([queuedSeq]), so an Edit opened
     * before the copy landed stays open. A copy the merge has already un-badged
     * accounts for its item the same way; then a delivered message no earlier than
     * the item does ([takenBy] — a cold open draws a delivery at its drain point).
     * An item nothing accounts for is drawn after the last event, as the queue is
     * often read first.
     *
     * A copy the queue no longer holds stays as the transcript has it — `queued`,
     * no actions — until the transcript reports the delivery: Claude can take a
     * message a poll before the transcript says so, and dropping the copy would
     * blink the message out and back in.
     *
     * ⚠ BUT NOT WHERE AN EDIT HAS TYPED IT BACK: all that wait are typed anew then,
     * each with a copy of its own. While that is at work ([CcQueue.changing]) a
     * copy no item accounts for is one of the items as it is typed back; once it
     * is over, one from before the first that was typed back ([CcQueueItem.first])
     * is one of them as it was. The transcript tells of either a poll before or
     * after the queue does, and both were drawn: each message twice. And what
     * was delivered before the first of them was typed back is none of them
     * ([typing]): of two that say the same, the one that waits went out of view
     * for as long as the change took, with whatever somebody was writing in it.
     */
    fun withQueued(events: List<TranscriptEvent>, queue: CcQueue?): List<TranscriptEvent> {
        val view = events
        val changing = queue?.changing == true
        val items = queue?.items?.filter { !it.system }.orEmpty()
        if (items.isEmpty() && !changing) return view
        val back = items.mapNotNull { item -> item.at?.takeIf { item.first != null } }.minOrNull()?.floorDiv(1000L)
        val used = BooleanArray(view.size)
        val bound = arrayOfNulls<CcQueueItem>(view.size)
        val alone = ArrayList<CcQueueItem>()
        val own = ownCopies(view, items)
        val typing = if (!changing) null else view.indices.filter { it !in own && view[it].queued && isCopy(view[it]) }.mapNotNull { view[it].ts }.minOrNull() ?: Long.MAX_VALUE
        items.forEachIndexed { n, item ->
            val i = own[n].takeIf { it >= 0 && !used[it] } ?: view.indices.firstOrNull { !used[it] && it !in own && takenBy(view[it], item, typing) }
            if (i == null) { alone += item; return@forEachIndexed }
            used[i] = true
            if (view[i].queued) bound[i] = item
        }
        fun isRetyped(i: Int): Boolean = view[i].queued && isCopy(view[i]) && (changing || back != null && view[i].ts?.let { it < back } == true)
        val twice = view.indices.filter { !used[it] && isRetyped(it) }
        if (alone.isEmpty() && twice.isEmpty() && bound.all { it == null }) return view
        val rows = HashSet<Int>()
        val out = ArrayList<TranscriptEvent>(view.size + alone.size)
        view.forEachIndexed { i, ev ->
            val item = bound[i]
            if (item != null) out += ev.copy(seq = queuedSeq(item.key, rows), pendingId = item.key)
            else if (i !in twice) out += ev
        }
        alone.forEach { item ->
            out += TranscriptEvent(
                seq = queuedSeq(item.key, rows),
                kind = "user",
                ts = item.at?.floorDiv(1000L),
                text = item.text,
                queued = true,
                pendingId = item.key,
            )
        }
        return out
    }

    /**
     * Which row of [view] is the copy of each of [items], or -1.
     *
     * ⚠ THE FIRST OF THEM LEAVES FIRST. What an edit types back can say the same several times in one second: once
     * Claude has taken one there are more copies than items, and those of the ones that wait still are the LAST. Counted
     * from the front the one behind was taken for the one that had left, and its bubble went, with whatever somebody was
     * writing in it. With fewer copies than items it is the transcript that is late, for the last of them.
     */
    private fun ownCopies(view: List<TranscriptEvent>, items: List<CcQueueItem>): IntArray {
        val own = IntArray(items.size) { -1 }
        val used = HashSet<Int>()
        for (twins in items.indices.groupBy { n -> items[n].run { Triple(text.trim(), truncated, at?.floorDiv(1000L)) } }.values) {
            val copies = view.indices.filter { it !in used && sameEnqueue(view[it], items[twins.first()]) }
            val left = (copies.size - twins.size).coerceAtLeast(0)
            twins.zip(copies.drop(left)).forEach { (n, i) -> own[n] = i; used += i }
        }
        return own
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

    /** Whether [ev] is [item] as it was delivered: one that is [typing] back now was not before that. */
    private fun takenBy(ev: TranscriptEvent, item: CcQueueItem, typing: Long?): Boolean {
        if (ev.kind != "user" || ev.queued || ev.sidechain) return false
        if (!sameWords(ev, item)) return false
        val ts = ev.ts ?: return typing == null
        if (typing != null && ts < typing - TAKEN_SLACK_MS / 1000L) return false
        val at = item.at ?: return true
        return ts * 1000L >= at - TAKEN_SLACK_MS
    }

    /**
     * The row a queued bubble is drawn as, from its item's [CcQueueItem.key]: the
     * item drawn on its own and then on the transcript's copy is ONE row (an Edit
     * open on it survives the copy landing, and any other edit), and another item
     * leaving does not renumber it.
     * Far below any seq a "Load earlier" page takes (those count down from the
     * window's first), and never one of the transcript's own.
     */
    private fun queuedSeq(key: String, taken: MutableSet<Int>): Int {
        var seq = QUEUED_SEQ_TOP - (key.hashCode() and 0x0FFFFFFF)
        while (!taken.add(seq)) seq -= 1
        return seq
    }

    private const val QUEUED_SEQ_TOP: Int = -1_000_000_000

    /**
     * A session bubble's actions, by its pendingId, which is the item's
     * [CcQueueItem.key]. None for a system item, an uncertain queue, an item the
     * daemon does not call editable, or a server without the route; Edit is
     * withheld from a truncated item (saving a cut text would lose the rest),
     * Delete is not. All wait while one is changed, by whomever.
     */
    fun sessionActions(id: String?, queue: CcQueue?, state: State): Actions {
        if (id == null || queue == null || !queue.certain || !state.supported) return Actions.NONE
        val item = queue.items.firstOrNull { it.key == id } ?: return Actions.NONE
        if (item.system || !item.editable) return Actions.NONE
        return Actions(edit = !item.truncated, delete = true, enabled = state.inFlight == null && !queue.changing)
    }

    /** A chat bubble's actions: only a queued event that carries its pendingId. */
    fun chatActions(ev: TranscriptEvent, state: State): Actions {
        if (!ev.queued || ev.pendingId == null || !state.supported) return Actions.NONE
        return Actions(edit = true, delete = true, enabled = state.inFlight == null)
    }

    /** Of a message that the server is not sure of: does [why], its own sentence, say that it was not sent? Any other leaves it open. */
    fun wasNotSent(why: String?): Boolean = why != null && NOT_SENT.containsMatchIn(why)
    private val NOT_SENT = Regex("(was|were) not (sent|typed)|did not send")

    /** The one line an answer leaves; null when the change itself is the answer. */
    fun noteFor(r: QueueEditResult, text: String?): String? = when (r.result) {
        "deleted" -> if (r.unsure) MAY_HAVE_GONE else null
        "edited" -> null
        QueueEditResult.NOT_WHOLE -> NOT_WHOLE
        "already_delivered" -> ALREADY_TOOK
        "gone" -> GONE
        "busy" -> BUSY
        "changed" -> CHANGED
        "unknown" -> if (r.reason == QueueEditResult.TAKEN_BACK) TAKEN_BACK else if (r.unsent.isNullOrEmpty()) UNKNOWN else PARTLY
        "not_editable" -> if (text?.trimStart()?.startsWith("!") == true) BANG else NOT_EDITABLE
        QueueEditResult.UNSUPPORTED -> NEEDS_DAEMON
        else -> "It is not known what became of this message. Look at it before you go on." + (r.error?.let { " $it" } ?: "")
    }
}
