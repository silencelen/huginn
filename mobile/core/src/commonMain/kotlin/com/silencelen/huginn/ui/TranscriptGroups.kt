package com.silencelen.huginn.ui

import com.silencelen.huginn.data.TranscriptEvent

/**
 * Folds a transcript's subagent activity into visible, openable groups.
 *
 * Subagent events used to render inline with a small indent, which was truthful
 * and useless in practice: during a fan-out the sidechain is most of the
 * transcript, so the main thread — the thing being followed — drowned in its own
 * helpers, and there was no way to see "a subagent ran, here is what it did" as a
 * unit. A run of consecutive sidechain events is one unit of delegated work, so it
 * becomes one row: closed, a single line saying what was delegated and how much
 * happened; open, the full play-by-play.
 *
 * Pure and separate from the rendering so the folding rule is testable: getting a
 * boundary wrong here silently swallows events into the wrong card, which is the
 * kind of bug nobody reports because nobody can see it.
 */
object TranscriptGroups {

    sealed interface Row {
        /** An ordinary main-thread event. */
        data class Single(val event: TranscriptEvent) : Row

        /** A consecutive run of subagent events, shown as one openable unit. */
        data class Subagents(val events: List<TranscriptEvent>) : Row {
            /**
             * The task the subagent was given: its first user event, which is the
             * prompt the parent wrote for it. The best possible one-line summary,
             * because it is the parent's own description of the work.
             */
            val task: String? get() = events.firstOrNull { it.kind == "user" }?.text
                ?.trim()?.takeIf { it.isNotEmpty() }

            /** Steps worth counting: what it said and did, not its own prompts. */
            val steps: Int get() = events.count { it.kind != "user" }

            /** A stable identity for expansion state: where the run starts. */
            val key: Int get() = events.first().seq
        }
    }

    /**
     * A row's identity for list keys and saved state.
     *
     * Both conversation lists were POSITIONAL (`items(rows.size)`), so once the
     * retained window hit its cap every poll dropped events off the front and shifted
     * every index — LazyColumn anchors scroll by position, so the content slid under a
     * reader who was scrolled up looking at something. Keyed on the row's first event
     * instead, the viewport stays on the row it was on.
     *
     * The kind is part of the key so a Single and a Subagents run starting at the same
     * seq can never collide.
     */
    private fun keyOf(row: Row): String = when (row) {
        // ⚠ A chat numbers the messages that wait after the events there are, and anew with each of those: only its id
        // is the same row from one page to the next. A session's has a number of its own ([QueuedEdits.withQueued]).
        is Row.Single -> row.event.run { if (pendingId != null && seq >= 0) "q$pendingId" else "s$seq" }
        is Row.Subagents -> "a${row.key}"
    }

    /**
     * Keys for a whole row list, guaranteed distinct.
     *
     * LazyColumn THROWS on a duplicate key, which would take out the entire
     * conversation view — a far worse outcome than the drifting scroll position keys
     * were added to fix. Uniqueness is supposed to hold by construction (the merge
     * renumbers, and one page's seqs are unique), so a collision here means an
     * assumption broke somewhere upstream; that costs one row its anchoring instead
     * of costing the reader the screen.
     */
    fun keys(rows: List<Row>): List<String> {
        val seen = HashSet<String>(rows.size * 2)
        return rows.map { row ->
            val base = keyOf(row)
            if (seen.add(base)) return@map base
            var n = 2
            while (!seen.add("$base#$n")) n++
            "$base#$n"
        }
    }

    /**
     * How many agents the fan-out PLANNED, read off the TUI's own progress row
     * ("0/4 agents done"), or null when no row says so.
     *
     * It has to come from here rather than from the agent files: a planned agent
     * has no file until it starts, so counting files undercounts the total for
     * exactly as long as the fan-out is interesting to look at — and the client's
     * "1 of 2 agents" then sat beside the pane's own "1/6 agents done" and read as
     * a different fan-out. Takes the largest total on screen, since several
     * workflow rows can be present and the widest is the job.
     *
     * Null rather than 0 when nothing reports agents: the caller falls back to the
     * file count, and a 0 would render "3 of 0 agents done".
     */
    fun plannedAgents(statusLines: List<String>): Int? =
        statusLines
            .mapNotNull { AGENTS_DONE.find(it)?.groupValues?.get(2)?.toIntOrNull() }
            .maxOrNull()

    private val AGENTS_DONE = Regex("(\\d+)\\s*/\\s*(\\d+)\\s+agents?\\s+done")

    /** @param cut [events] begin in the middle of the conversation ([com.silencelen.huginn.data.TranscriptPage.cut]). */
    fun group(events: List<TranscriptEvent>, cut: Boolean = false): List<Row> {
        val out = ArrayList<Row>(events.size)
        var run: MutableList<TranscriptEvent>? = null
        for (ev in withTwins(withLateResults(withLateAnswers(events, cut), asked = events, cut = cut))) {
            if (ev.sidechain) {
                (run ?: ArrayList<TranscriptEvent>().also { run = it }).add(ev)
            } else {
                run?.let { out.add(Row.Subagents(it)) }
                run = null
                out.add(Row.Single(ev))
            }
        }
        run?.let { out.add(Row.Subagents(it)) }
        return out
    }

    /**
     * The same command twice within one second, or the same words: all that says which row one is ([TranscriptEvent.twin]) is the same of
     * both, for a transcript's time is in whole seconds. So the second one says that it is the second.
     */
    internal fun withTwins(events: List<TranscriptEvent>): List<TranscriptEvent> {
        var out: MutableList<TranscriptEvent>? = null
        for (i in events.indices) {
            val ev = events[i]
            var at = i - 1
            while (at >= 0 && i - at <= TWINS_WITHIN && events[at].ts == ev.ts && !twins(events[at], ev)) at--
            if (at < 0 || i - at > TWINS_WITHIN || events[at].ts != ev.ts) continue
            val now = out ?: events.toMutableList().also { out = it }
            now[i] = ev.copy(twin = now[at].twin + 1)
        }
        return out ?: events
    }

    private fun twins(a: TranscriptEvent, b: TranscriptEvent) =
        a.kind == b.kind && a.name == b.name && a.text == b.text && a.input == b.input && (a.kind != "tool_result" || a.result == b.result)

    /** No second has so many rows, and rows without a time are not all gone through for each of them. */
    private const val TWINS_WITHIN = 64

    /**
     * An AskUserQuestion's answer, read in a LATER page than the question,
     * put back on the question's card.
     *
     * ⚠⚠ THE PHONE'S CARD SAID "Waiting for your answer" AFTER IT WAS ANSWERED
     * (2026-11-03), with Claude Code's sentence to the model printed under it as
     * a one-line monospace row. A view following a session reads the question in
     * one tail page and the answer in the next, and the daemon pairs a result
     * with its call only inside one page — so the answer arrives as an orphan
     * `tool_result`, carrying no tool-use id to pair it by.
     *
     * The pairing is therefore by order, and narrow on purpose:
     *  - the orphan goes to the NEAREST question on its own thread, and only if
     *    that question has no result yet (questions are answered in order, so
     *    an answered one means this result is not for any question above it);
     *  - an answer-shaped result ([AskAnswers.isAnswer]) may skip past other
     *    tools still waiting — a question asked alongside a Read;
     *  - a FAILED result (Esc, a timeout) has no shape to know it by, so it is
     *    the question's only when nothing else is waiting: not between them, not
     *    called at once with the question, and not above where the page is [cut].
     * Where the daemon says whose it is ([TranscriptEvent.toolId]), that decides.
     * Anything else stays the orphan row it always was. Pure and allocation-free
     * for a window with no orphans, which is nearly every one.
     */
    internal fun withLateAnswers(events: List<TranscriptEvent>, cut: Boolean = false): List<TranscriptEvent> {
        if (events.none { it.kind == "tool_result" }) return events
        val out = ArrayList<TranscriptEvent>(events.size)
        for (ev in events) {
            if (ev.kind == "tool_result") {
                val at = openQuestion(out, ev, cut)
                if (at >= 0) {
                    out[at] = out[at].copy(result = ev.result, ok = ev.ok)
                    continue
                }
            }
            out.add(ev)
        }
        return out
    }

    /** Index in [seen] of the question [orphan] answers, or -1. See [withLateAnswers]. */
    private fun openQuestion(seen: List<TranscriptEvent>, orphan: TranscriptEvent, cut: Boolean): Int {
        val shaped = AskAnswers.isAnswer(orphan.result)
        if (!shaped && orphan.ok != false) return -1
        var question = -1
        for (i in seen.indices.reversed()) {
            val e = seen[i]
            // All that was called at once with the question has been gone through.
            if (question >= 0 && speaks(e)) return question
            if (e.sidechain != orphan.sidechain || e.kind != "tool") continue
            if (question < 0 && e.ask != null) {
                if (!e.result.isNullOrBlank()) return -1
                if (orphan.toolId != null && e.toolId != null) { if (orphan.toolId == e.toolId) return i else continue }
                if (shaped) return i
                question = i
            } else if (!shaped && e.result.isNullOrBlank()) return -1
        }
        return if (cut) -1 else question
    }

    /** Claude's next words, or the person's: what was called before them is over. A helper's say nothing of others, and what is queued is not said yet. */
    private fun speaks(ev: TranscriptEvent) = !ev.sidechain && when (ev.kind) { "assistant", "thinking" -> true; "user" -> !ev.queued; else -> false }

    /**
     * What a tool gave back, read in a LATER page than the call, put into the call's own row.
     *
     * ⚠ THE SAME CONVERSATION LOOKED DIFFERENT WHILE ONE WATCHED (2026-12-28). A view that follows a session reads the call in one page
     * and its output in the next, and the daemon pairs the two only inside one page: every output was a row of its own then, lying open,
     * and after reopening it was folded into the call.
     *
     * By the call's id ([TranscriptEvent.toolId]) where the daemon sends one. One that sends none leaves the order to go by, and that is
     * enough only while a single call waits on that thread: with more of them it would be a guess, and somebody would read one command's
     * output under another. Such an output keeps its row, which is folded like the others. What was called before somebody's message or
     * Claude's next words is over by then, whatever came of it. And so is what was called at once, when as many outputs have come as there
     * were calls: whose is whose stays open, but the next call has its own again.
     *
     * Nor does the order say it where the conversation is [cut]: until somebody has said something in what is there, an output may be of a call
     * above it. And where more outputs come than calls wait for one, before the next call: one of them is of a call that is not there, or
     * was thought to be over.
     */
    internal fun withLateResults(events: List<TranscriptEvent>, asked: List<TranscriptEvent> = events, cut: Boolean = false): List<TranscriptEvent> {
        if (events.none { it.kind == "tool_result" }) return events
        // A question whose answer came later, too, was waiting beside them, and in [events] it has its answer already.
        val questions = asked.filter { it.ask != null && it.result.isNullOrBlank() }.mapTo(HashSet()) { it.seq }
        val out = ArrayList<TranscriptEvent>(events.size)
        val byId = HashMap<String, Int>()
        val waits = ArrayList<Int>()
        val waitsAside = ArrayList<Int>()
        // How many outputs came for those that wait, without a word on whose they are.
        var loose = 0
        var looseAside = 0
        var sure = !cut
        for ((n, ev) in events.withIndex()) {
            val here = if (ev.sidechain) waitsAside else waits
            when (ev.kind) {
                "tool" -> {
                    ev.toolId?.let { byId[it] = out.size }
                    if ((ev.ok == null && ev.result == null) || ev.seq in questions) here += out.size
                }
                "tool_result" -> {
                    val id = ev.toolId
                    val at = if (id != null) byId[id] ?: -1 else here.singleOrNull()?.takeIf { sure && out[it].ask == null && out[it].toolId == null && !moreCome(events, n) } ?: -1
                    if (at >= 0 && out[at].result == null) {
                        out[at] = out[at].copy(result = ev.result.orEmpty(), ok = ev.ok)
                        waits.remove(at)
                        waitsAside.remove(at)
                        continue
                    }
                    if (id == null && here.isNotEmpty()) {
                        val came = if (ev.sidechain) ++looseAside else ++loose
                        // A question whose answer is known is none of those an output could still be of.
                        if (came >= here.count { out[it].ask == null || out[it].result == null }) {
                            here.clear()
                            if (ev.sidechain) looseAside = 0 else loose = 0
                        }
                    }
                }
                // Several helpers write side by side: there one's words say nothing about another's calls.
                else -> if (speaks(ev)) { waits.clear(); loose = 0; sure = true }
            }
            out.add(ev)
        }
        return out
    }

    /** Whether after the output at [n] another one without an id comes on its thread, with no call and no words before it. */
    private fun moreCome(events: List<TranscriptEvent>, n: Int): Boolean {
        for (i in n + 1 until events.size) {
            val e = events[i]
            if (speaks(e)) return false
            if (e.sidechain != events[n].sidechain) continue
            if (e.kind == "tool") return false
            if (e.kind == "tool_result" && e.toolId == null) return true
        }
        return false
    }
}
