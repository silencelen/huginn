package com.silencelen.huginn.ui

import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage

/**
 * How many events a live view keeps. A session left open on a busy day would
 * otherwise grow the list without limit and copy it whole on every poll.
 */
const val MAX_TRANSCRIPT_EVENTS: Int = 600

/**
 * Appends an incremental page to the window already on screen, renumbering it so
 * `seq` is unique across the result.
 *
 * The daemon numbers each tail read from 0, so concatenated pages arrive with
 * REPEATED seqs — and seq is the identity the UI keys row state on. Two rows could
 * claim `seq = 3`, so opening one tool card opened the wrong one, and a row's
 * expansion followed whichever event later inherited its number. Renumbering makes
 * the identity mean what the callers assume it means; nothing client-side reads seq
 * as the server's own numbering.
 *
 * Renumbering is relative to the last KEPT seq rather than to the array's length,
 * so seqs keep climbing across trims and stay unique for as long as the view lives.
 *
 * Moved here from the Android view model in phase 3c: the desktop needs the same
 * identity rule, and two implementations of "which row is this" is exactly the
 * divergence the migration exists to stop.
 */
fun mergeTranscript(
    kept: List<TranscriptEvent>,
    incoming: List<TranscriptEvent>,
    cap: Int = MAX_TRANSCRIPT_EVENTS,
): List<TranscriptEvent> {
    if (kept.isEmpty()) return incoming.takeLast(cap)
    var next = (kept.lastOrNull()?.seq ?: -1) + 1
    val renumbered = incoming.map { it.copy(seq = next++) }
    return (kept + renumbered).takeLast(cap)
}

/**
 * Clears the `queued` badge from messages the daemon has since delivered.
 *
 * A message sent while Claude is mid-turn is written to the transcript only as
 * queue-operation records: an `enqueue` when it is typed, a `remove` when it is
 * delivered. Those two land in different tail windows on nearly every
 * send-while-busy, so by the time the delivery is read the bubble is already on
 * screen wearing a badge that is no longer true.
 *
 * Matching on text is what the daemon's own queue does — it is the only identity
 * these records carry — so a message sent twice while busy is un-badged
 * oldest-first, one per delivery, exactly as the daemon dequeues them.
 */
internal fun clearDelivered(
    events: List<TranscriptEvent>,
    delivered: List<String>,
): List<TranscriptEvent> {
    if (delivered.isEmpty()) return events
    val remaining = delivered.toMutableList()
    return events.map { ev ->
        if (ev.queued && remaining.remove(ev.text)) ev.copy(queued = false) else ev
    }
}

/**
 * Takes out the queued messages the daemon reports PULLED back out of the queue
 * ([TranscriptPage.pulledQueued]): Edit and Delete press Up in the pane, and a
 * pulled message was never sent, so it is neither waiting nor in the
 * conversation. The ones typed back arrive as new messages.
 *
 * By text, one per entry, oldest waiting copy first — the order the queue gives
 * them up. Run after [clearDelivered]: a delivery of the same words in the same
 * page was of the older copy, which the queue handed over before the pull.
 */
internal fun dropPulled(
    events: List<TranscriptEvent>,
    pulled: List<String>,
): List<TranscriptEvent> {
    if (pulled.isEmpty()) return events
    val remaining = pulled.toMutableList()
    return events.filterNot { ev -> ev.queued && remaining.remove(ev.text) }
}

/**
 * Folds a tail page into the page already on screen.
 *
 * A tail read only reports session-level fields whose records happen to fall
 * inside it, so every nullable one has to be CARRIED FORWARD or it reverts to null
 * seconds after the view opens — a dropped `effort` here is exactly why the phone's
 * effort control kept falling back to a placeholder.
 *
 * Three classes of field, and the exceptions are the interesting part:
 *
 *  * carried forward, fresher-non-null wins: the identity and setup fields below;
 *  * taken fresh every time (via `page.copy`): `running`, `pending`, `activity`,
 *    `tasks`, `bgAgents`, `nextOffset`. `activity` is computed by the server on
 *    every response, so null means "nothing in flight" — carrying it forward would
 *    freeze a finished tool row on screen forever;
 *  * sticky from the FIRST page: [TranscriptPage.truncated], because a tail read
 *    says nothing about the head that was dropped.
 */
fun mergeTranscriptPage(
    current: TranscriptPage?,
    page: TranscriptPage,
    cap: Int = MAX_TRANSCRIPT_EVENTS,
): TranscriptPage = mergeTranscriptTail(current, page, cap).page

/**
 * How far past [MAX_TRANSCRIPT_EVENTS] a window the reader has extended by hand
 * may grow before the front is trimmed after all. Four "Load earlier" pages'
 * worth: enough that the trim is never reached by ordinary reading, small enough
 * that a session left open on a busy day still has a bound.
 */
const val MAX_EXTENDED_FACTOR: Int = 4

/**
 * A tail merge and what it COST.
 *
 * @param droppedEarlier how many of the oldest events were trimmed to stay under
 *   the ceiling. ⚠ The caller must advance its own `historyStart` by this many
 *   records, because [TranscriptPage.windowStart] cannot say it: the trim happens
 *   client-side and the byte offset of the events that went is not knowable here.
 *   Zero on every ordinary poll.
 */
data class MergedTail(val page: TranscriptPage, val droppedEarlier: Int)

/** [mergeTranscriptPage], with the trim reported. See [MergedTail.droppedEarlier]. */
fun mergeTranscriptTail(
    current: TranscriptPage?,
    page: TranscriptPage,
    cap: Int = MAX_TRANSCRIPT_EVENTS,
): MergedTail {
    if (current == null) return MergedTail(page, 0)
    // A different Claude session under the same tmux name is a different
    // conversation, not more of this one. Appending would weld them together.
    if (isTranscriptRestart(current, page)) {
        return MergedTail(page.copy(events = emptyList(), truncated = false), 0)
    }
    // A "Load earlier" prepend legitimately grows the window past [cap] (that path
    // must NEVER trim — see prependTranscriptPage). A tail poll fires within 2.5s
    // and would then `takeLast(cap)` the extended window back down, discarding
    // exactly the history the reader just asked for.
    //
    // ⚠ AND "AT LEAST WHAT IS ON SCREEN" IS NOT ENOUGH. A cap of `current.size`
    // still trims the N oldest events whenever the tail carries N new ones — the
    // window SLIDES, `historyStart` still points before the events that went, and
    // the next "Load earlier" prepends the page before them: a hole of N records
    // with no gap marker. The window therefore grows with the incoming events, up
    // to a hard ceiling, and what the ceiling costs is reported rather than lost.
    // A pulled message leaving is not a trim: counted into `room` it would read
    // as records dropped from the front, and the caller's history start would
    // skip that many real ones.
    val kept = dropPulled(clearDelivered(current.events, page.deliveredQueued), page.pulledQueued)
    val room = kept.size + page.events.size
    val ceiling = cap * MAX_EXTENDED_FACTOR
    val effectiveCap = maxOf(cap, minOf(room, ceiling))
    val events = mergeTranscript(kept, page.events, effectiveCap)
    val merged = page.copy(
        events = events,
        // ⚠ CARRIED FORWARD, NOT TAKEN FRESH. The daemon's empty tail result
        // reports `windowStart` as the current offset, so taking it fresh reverted
        // a reader who had paged back to byte 0 to a nonzero start — the "Load
        // earlier" affordance reappeared and was dead, since `historyStart` was 0
        // and the load bailed.
        windowStart = minOf(page.windowStart, current.windowStart),
        title = page.title ?: current.title,
        model = page.model ?: current.model,
        modelDisplay = page.modelDisplay ?: current.modelDisplay,
        effort = page.effort ?: current.effort,
        gitBranch = page.gitBranch ?: current.gitBranch,
        permissionMode = page.permissionMode ?: current.permissionMode,
        cwd = page.cwd ?: current.cwd,
        state = page.state ?: current.state,
        // The reason belongs to the state it came with, and goes when that one goes.
        needs = if (page.state != null) page.needs else current.needs,
        mode = page.mode ?: current.mode,
        claudeSessionId = page.claudeSessionId ?: current.claudeSessionId,
        lastActivityTs = page.lastActivityTs ?: current.lastActivityTs,
        truncated = current.truncated,
    )
    return MergedTail(merged, maxOf(0, room - events.size))
}

/**
 * True when [page] reports a DIFFERENT Claude session than the one on screen.
 *
 * tmux session names are reusable, and the daemon keys a session's state on the
 * name, so a name that changes hands can briefly serve the previous holder's
 * transcript. The daemon has its own guard for that, but this one is what makes
 * the client self-healing: the identity is reported on every page — from the
 * session's state file, so it arrives even when the tail window is empty — and
 * a change in it means everything already on screen belongs to a conversation
 * that has ended.
 *
 * Null on either side is NOT a restart. A session that has not prompted Claude
 * yet reports no id at all, and treating that as a change would clear the view
 * every time a page arrived before the first hook fired.
 *
 * Callers must also drop their read offset: it is a byte position in the OLD
 * transcript file and means nothing in the new one.
 */
fun isTranscriptRestart(current: TranscriptPage?, page: TranscriptPage): Boolean {
    val had = current?.claudeSessionId ?: return false
    val now = page.claudeSessionId ?: return false
    return had != now
}

/**
 * Puts an OLDER page in front of what is already on screen.
 *
 * The mirror of [mergeTranscriptPage], and the two differ in more than direction:
 *
 *  * the retained-window trim is dropped from the FRONT there and must not apply
 *    here at all — trimming the oldest events off a page the reader just asked to
 *    load is the one thing this function must never do;
 *  * every session-level field belongs to the CURRENT page. An older page reports
 *    the model, mode and state as they were minutes or days ago, and letting them
 *    win would make scrolling up rewrite the header.
 *
 * `windowStart` is taken from the older page, because it is now the oldest thing
 * in view and therefore the handle for reading further back.
 */
fun prependTranscriptPage(
    current: TranscriptPage?,
    older: TranscriptPage,
): TranscriptPage {
    if (current == null) return older
    // ⚠ THE ROWS ON SCREEN KEEP THEIR seq. `seq` is the product's only row
    // identity — `TranscriptGroups.keyOf` feeds it to `items(key = …)` in all four
    // shells and ToolCard's expansion is `rememberSaveable(ev.seq)` — so
    // renumbering the combined list from 0 handed every saved per-row state to a
    // different event: the open tool card collapsed and some older row inherited
    // its `open = true`. The older page is numbered BELOW the window instead.
    // Negative seqs are inert; nothing client-side reads seq as the server's
    // numbering and nothing sends one back.
    val base = current.events.firstOrNull()?.seq ?: 0
    var next = base - older.events.size
    val renumbered = older.events.map { it.copy(seq = next++) } + current.events
    return current.copy(
        events = renumbered,
        windowStart = older.windowStart,
        // Sticky in the other direction too: the reader has now seen further
        // back, so "there is more above" is the older page's answer.
        truncated = older.windowStart > 0L,
    )
}
