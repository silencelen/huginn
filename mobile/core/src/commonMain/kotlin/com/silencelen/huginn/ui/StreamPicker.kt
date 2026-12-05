package com.silencelen.huginn.ui

import com.silencelen.huginn.data.AgentRun

/**
 * The rows of the stream picker: the chip strip that switches the Conversation
 * body from the session's own transcript to one subagent's.
 *
 * Pure and shared, because the ORDER is the feature. A picker that lists agents
 * in whatever order the daemon read the directory makes the one that is running
 * right now the hardest thing on the strip to find, and both clients would have
 * had to discover that separately.
 *
 * Four rules, in order of weight:
 *
 * 1. **Only live agents get a chip; the finished FOLD, they do not vanish.** The
 *    strip mirrors the TUI's own agent footer, which drops an agent within
 *    seconds of it going green: a session that has fanned out thirty times over
 *    an afternoon must not answer "which stream am I reading" with thirty chips,
 *    twenty-nine of which are over. But a finished agent's transcript is still
 *    worth reading back through, so everything settled goes behind ONE trailing
 *    `…` pill carrying the count, and expanding it lists them newest first. The
 *    stream being READ is shown either way — yanking a transcript out from under
 *    a reader is worse than one stale chip.
 * 2. **Main is always first.** The session's own transcript is the thing the
 *    reader came for and the thing they need to get back to; it never moves.
 * 3. **Running before settled, newest first inside each.** What is happening now
 *    outranks what happened, and among equals recency is the only ordering that
 *    does not need explaining.
 * 4. **A workflow run is one unit.** Its members sit under a header and travel
 *    with it, so a six-agent run cannot interleave itself through the strip and
 *    bury a direct agent between two of its own members. Collapsed, a header
 *    needs a LIVE member to be worth the line; expanded, a finished-only run
 *    gets one too, under its own key.
 *
 * The strip draws these rows in ONE row, never two: every stream's own chip
 * while they fit, and one chip per run when they do not — see [Fit] and [strip].
 *
 * Keys must be unique or LazyColumn throws — that is not a style rule, it is a
 * crash — so a duplicate agent id is DROPPED rather than rendered twice.
 */
object StreamPicker {

    /**
     * How long after its last write an agent still counts as alive.
     *
     * The daemon's own `ACTIVE_S` (`server/appd/lib/agents.js`), which is what
     * its `active` flag means: the transcript file grew inside this window. We
     * carry the number rather than only trusting the flag because the flag is
     * computed against the HOST's clock at the moment the response was built,
     * and the response carries that clock — so the same rule can be re-applied
     * to a list that has been sitting in a `StateFlow` since.
     */
    const val ACTIVE_S: Long = 90

    /**
     * Outcome words that mean the agent is over whatever else the row says.
     *
     * Only workflow members ever carry one; `orphan`, `running` and null are all
     * "not settled" and are judged on [ACTIVE_S] alone.
     */
    private val SETTLED: Set<String> = setOf("done", "failed")

    /** The main session's row. Constant so both clients key on the same string. */
    const val MAIN_KEY: String = "main"

    /** The row that folds every finished agent away. Not a stream. */
    const val OVERFLOW_KEY: String = "more"

    /**
     * The daemon's exact sentence for a 404 that is about ONE agent — the id is
     * not among the files in this session's agents directory — as opposed to a
     * 404 for the ROUTE, which is what a daemon older than 3.0.0 answers. Both
     * clients see only the status code and this text, so the text is the
     * contract: a 404 carrying it keeps the strip; any other 404 disables it.
     *
     * Seen 2026-10-04: a nested `claude -p` in the same tmux pane rewrote the
     * session's state file, the agent list came from one transcript and the read
     * went to the other, and both clients took "no such agent" for "no such
     * route" and switched the strip off for the rest of the session.
     */
    const val AGENT_GONE: String = "no such agent"

    /**
     * The most finished agents the pill will ever unfold.
     *
     * ⚠ 40 UNTIL THE FOLD BECAME SEARCHABLE. The old number's argument — "past a
     * screenful the list stops being a way back into a transcript and becomes a
     * wall" — was about a list that unfolded IN PLACE, pushing the transcript
     * down, with no way to search it. The fold is an overlay with a filter now,
     * and a filter can only find what it is handed: a cap of 40 over a session
     * with 198 settled agents hid exactly the old run somebody was searching for.
     * [Item.count] on the pill still carries the TRUE total.
     */
    const val FOLDED_MAX: Int = 200

    /**
     * The longest a chip label may be; past this it is clipped with an ellipsis.
     *
     * ⚠ THIS IS A LAYOUT NUMBER, not a taste one. At 40 a chip was wider than half
     * a 411dp phone, so the expanded list laid out ONE PER ROW and nine settled
     * agents became nine full-width lines over the transcript. 28 is the widest
     * label that still packs two to a row there, which is what makes an unfolded
     * list readable as a list rather than as a wall.
     */
    const val LABEL_MAX: Int = 28

    /**
     * What a disambiguating id tail costs: `" · "` plus [shortId]'s eight.
     *
     * Subtracted from [LABEL_MAX] before the base is clipped, so a disambiguated
     * chip is still exactly as wide as every other one.
     */
    private const val ID_TAIL: Int = 11

    /** One row of the strip. */
    data class Item(
        /** Stable and unique across the whole list. */
        val key: String,
        /**
         * Null on the Main row and on a workflow header — neither is an agent.
         *
         * ⚠ EXACTLY WHAT THE DAEMON SENT, trimmed and no more. `/agents` emits
         * the BARE hex and the transcript route accepts bare or `agent-`
         * prefixed, so there is nothing to normalise and normalising would make
         * this a second opinion about an id it did not mint. [shortId] shortens
         * a LABEL; it never touches this.
         */
        val agentId: String? = null,
        val label: String,
        /** Draw the live dot. */
        val running: Boolean = false,
        /**
         * This agent is over: it is here because it is being read, or because
         * the reader unfolded the pill.
         *
         * Drawn dimmed with a "finished" hint rather than silently: a chip that
         * looks like every other chip while its agent is gone is a strip that
         * claims work is still arriving.
         */
        val finished: Boolean = false,
        /**
         * The `…` pill. Not an agent and not a header — it is the control that
         * unfolds the settled ones, so it is never SELECTABLE as a stream.
         */
        val overflow: Boolean = false,
        /** How many finished agents the pill stands for. The true total. */
        val count: Int = 0,
        /** The run this row belongs to, or names if [header] is true. */
        val workflowId: String? = null,
        /** This row labels a group rather than being pickable itself. */
        val header: Boolean = false,
        /** Epoch SECONDS of the agent's last write; 0 on Main. */
        val updatedAt: Long = 0,
        /**
         * Epoch SECONDS of the agent's FIRST write; 0 on Main and on a header.
         *
         * ⚠ THIS IS WHAT HOLDS THE STRIP STILL. Ordering live chips by
         * [updatedAt] meant a running agent — which writes every few seconds —
         * jumped to the front on the next poll, and two live chips swapped places
         * while somebody was reaching for one. First-seen never changes.
         */
        val startedAt: Long = 0,
        /**
         * The label BEFORE [clip], for the fold's overlay.
         *
         * A chip is 28 characters wide by layout necessity, which is fine for a
         * strip and useless for a list of 198: the unfolded rows all read
         * `[Workflow harnes… · a85dfc1f`, identical but for an opaque hex tail.
         * The overlay has the width, so it gets the words. Blank on rows that are
         * not agents.
         */
        val fullLabel: String = "",
        val agentType: String? = null,
        val status: String? = null,
    )

    /**
     * The strip, from the rows `/v1/sessions/:name/agents?all=1` returned.
     *
     * Main, then a chip per LIVE agent — see [isAlive] — then, when anything has
     * settled, one `…` pill standing for all of it. `?all=1` is deliberate and
     * stays: the route's own 45-minute window would hide exactly the older runs
     * the pill exists to let somebody drill back into, and the pill's count is
     * only honest if the list behind it is whole.
     *
     * @param nowSec the daemon's clock, not the device's — the rows' timestamps
     *   are the host's, and a device clock a few minutes out would fold a live
     *   fan-out away. Pass 0 for an offline render with no clock, which takes
     *   each row's `active` flag at face value.
     * @param selectedKey the stream being read, as the row key (`agent:<id>`) or
     *   as the bare agent id the client passed to `onPick`; null for Main. That
     *   one agent is ALWAYS on the strip, folded or not, marked [Item.finished]
     *   once it settles — a reader whose transcript vanished mid-scroll has no
     *   way to tell a finished agent from a broken client. It folds away on the
     *   next refresh after they switch back.
     * @param expanded the pill is open: every finished agent follows it, newest
     *   first and capped at [FOLDED_MAX], workflow members under their run.
     */
    fun items(
        agents: List<AgentRun>,
        nowSec: Long,
        selectedKey: String? = null,
        expanded: Boolean = false,
    ): List<Item> {
        val out = ArrayList<Item>(agents.size + 3)
        out += Item(key = MAIN_KEY, label = "Main")

        // Either spelling, normalised once here: the clients hold the selection
        // as the id they were handed by `onPick` while the rows are keyed
        // `agent:<id>`, and reconciling that at two call sites is how the two
        // clients drift.
        val sel = selectedKey?.trim()?.removePrefix("agent:")
            ?.takeIf { it.isNotEmpty() && it != MAIN_KEY }

        val seen = HashSet<String>()
        val rows = ArrayList<Item>(agents.size)
        for (a in agents) {
            val id = a.id.trim()
            if (id.isEmpty()) continue
            // Claimed before the liveness test, so a duplicate of a settled agent
            // cannot come back as a second row behind its own first one.
            if (!seen.add(id)) continue
            val alive = isAlive(a, nowSec)
            rows += Item(
                key = "agent:$id",
                agentId = id,
                label = labelFor(a),
                fullLabel = fullLabelFor(a),
                running = alive,
                finished = !alive,
                workflowId = a.workflowId?.trim()?.takeIf { it.isNotEmpty() },
                updatedAt = a.updatedAt,
                // Falls back to the last write for a daemon that sends no
                // `startedAt`: a stable-ish order beats none, and a row with no
                // clock at all still ties on its id.
                startedAt = a.startedAt.takeIf { it > 0 } ?: a.updatedAt,
                agentType = a.agentType,
                status = a.status,
            )
        }
        // Across the WHOLE list, before the split: a live chip and a folded one
        // that read identically are the same failure, and they are never compared
        // once the two halves have gone their separate ways.
        val labelled = disambiguate(rows)
        val live = labelled.filter { it.running }
        val settled = labelled.filter { !it.running }

        // Collapsed, the one settled agent being READ rides with the live ones —
        // it is the only chip on the strip whose body is already on screen.
        // Expanded it is down in the folded list instead, because appearing in
        // both places is a duplicate key, which is a crash and not a style note.
        val held = if (expanded) null else settled.firstOrNull { it.agentId == sel }
        // ⚠ STABLE, because these are TARGETS. See [Item.startedAt].
        out += lay(live + listOfNotNull(held), headerSuffix = "", headerNeedsLive = true, stable = true)

        if (settled.isEmpty()) return out
        out += Item(key = OVERFLOW_KEY, label = "…", overflow = true, count = settled.size)
        // The fold is a LIST somebody reads top-down rather than a row of targets,
        // and nothing in it is moving any more: newest first is right here.
        if (expanded) out += lay(folded(settled, sel), headerSuffix = ":finished", headerNeedsLive = false, stable = false)
        return out
    }

    /**
     * The finished agents worth unfolding: newest first, capped.
     *
     * The stream being read is never the one the cap cuts — it is the single row
     * whose absence the reader would feel immediately, so it takes the place of
     * the oldest row that made it in rather than the cap taking it.
     */
    private fun folded(settled: List<Item>, sel: String?): List<Item> {
        val byRecency = settled.sortedByDescending { it.updatedAt }
        if (byRecency.size <= FOLDED_MAX) return byRecency
        val capped = byRecency.take(FOLDED_MAX)
        if (sel == null || capped.any { it.agentId == sel }) return capped
        val read = byRecency.firstOrNull { it.agentId == sel } ?: return capped
        return capped.dropLast(1) + read
    }

    /**
     * Rows into units, units into order.
     *
     * A unit is either a whole workflow run or a single direct agent. Runs keep
     * the order of first appearance among themselves before sorting, so the
     * result is stable when every timestamp is equal.
     *
     * @param headerSuffix keeps a run's two headers apart when the SAME run has a
     *   live member up top and settled members down in the folded list. Two rows
     *   under one key is a LazyColumn crash.
     * @param headerNeedsLive collapsed, a header earns its line only by having
     *   something running under it; a lone held-open member is just a chip.
     */
    private fun lay(
        rows: List<Item>,
        headerSuffix: String,
        headerNeedsLive: Boolean,
        stable: Boolean,
    ): List<Item> {
        val groups = LinkedHashMap<String, MutableList<Item>>()
        val direct = ArrayList<Item>()
        for (r in rows) {
            val wf = r.workflowId
            if (wf == null) direct += r else groups.getOrPut(wf) { ArrayList() } += r
        }

        data class Unit(
            val running: Boolean,
            val updatedAt: Long,
            val startedAt: Long,
            val key: String,
            val rows: List<Item>,
        )

        // Inside a run, the same question as between them: a strip of targets
        // orders by when each one appeared, a read-through list by recency.
        val within = if (stable) {
            compareByDescending<Item> { it.running }.thenBy { it.startedAt }.thenBy { it.key }
        } else {
            compareByDescending<Item> { it.running }.thenByDescending { it.updatedAt }
        }

        val units = ArrayList<Unit>(groups.size + direct.size)
        for ((wf, members) in groups) {
            val sorted = members.sortedWith(within)
            val running = sorted.any { it.running }
            val updatedAt = sorted.maxOf { it.updatedAt }
            val startedAt = sorted.minOf { it.startedAt }
            if (headerNeedsLive && !running) {
                for (m in sorted) units += Unit(m.running, m.updatedAt, m.startedAt, m.key, listOf(m))
                continue
            }
            val header = Item(
                key = "workflow:$wf$headerSuffix",
                label = clip(runLabel(wf)),
                fullLabel = runLabel(wf),
                running = running,
                workflowId = wf,
                header = true,
                updatedAt = updatedAt,
                startedAt = startedAt,
            )
            units += Unit(running, updatedAt, startedAt, header.key, listOf(header) + sorted)
        }
        for (d in direct) units += Unit(d.running, d.updatedAt, d.startedAt, d.key, listOf(d))

        // ⚠ FIRST-SEEN FOR THE STRIP. Running still outranks settled — the one
        // settled chip the strip holds open is the transcript on screen and
        // belongs at the end, not in the middle of the live ones — but among
        // equals the order is the one that does not change under a pointer. The
        // id breaks a tie so the daemon's listing order cannot leak through.
        units.sortWith(
            if (stable) {
                compareByDescending<Unit> { it.running }.thenBy { it.startedAt }.thenBy { it.key }
            } else {
                compareByDescending<Unit> { it.running }.thenByDescending { it.updatedAt }
            },
        )
        return units.flatMap { it.rows }
    }

    /**
     * Whether this agent is still working, and therefore whether it belongs on
     * the strip at all.
     *
     * Three independent facts, all of which must agree, because each one alone
     * has been wrong:
     *
     * - the daemon's `active` flag — its reading, but computed when the response
     *   was built and stale by however long the list has been held since;
     * - that flag re-derived against the clock the response CARRIED, so a list
     *   that stopped refreshing cannot keep claiming a live fan-out;
     * - the settled outcome word, which is the only one of the three that can
     *   say an agent finished the same second it last wrote — the case where
     *   [ACTIVE_S] alone would still call it alive.
     */
    private fun isAlive(a: AgentRun, nowSec: Long): Boolean {
        if (!a.active) return false
        if (a.status?.trim()?.lowercase() in SETTLED) return false
        if (nowSec <= 0 || a.updatedAt <= 0) return true
        return nowSec - a.updatedAt <= ACTIVE_S
    }

    /**
     * Openers that mean the text is the PROMPT an agent was handed rather than a
     * name for it.
     *
     * The daemon's `task` is literally the first line of the agent's first user
     * record (`lib/agents.js:agentTask`), and its own comment admits as much:
     * "prompts often open with a boilerplate CONTEXT block; the first line is
     * still the best available one-line label". On this host it usually is not.
     * Nine read-only recon agents were dispatched with nine prompts that all open
     * "You are a READ-ONLY reconnaissance agent on huginn (LXC 117)…", so the
     * strip drew nine chips saying the same twenty-eight characters — a picker
     * that cannot be picked from.
     *
     * A prompt is written TO the agent, so it opens in the second person. That is
     * the signal, and it is the only one available without the daemon minting a
     * title. When it fires the label falls back to what does identify the row:
     * the agent's type and its own short id.
     */
    private val DIRECTIVE_OPENERS: List<String> = listOf(
        "you are", "you're", "you will", "you must", "you have", "your task", "your job", "act as",
    )

    /** First line only, whitespace-trimmed; "" for null or blank. */
    private fun firstLine(s: String?): String =
        s.orEmpty().lineSequence().firstOrNull()?.trim().orEmpty()

    private fun readsAsPrompt(s: String): Boolean {
        val t = s.lowercase()
        return DIRECTIVE_OPENERS.any { t.startsWith(it) }
    }

    /**
     * What a chip says.
     *
     * In order of how well it identifies the agent TO A PERSON:
     *
     * 1. its own short description, as Claude Code recorded it in the meta file —
     *    the few words its parent gave the spawn ("Read the changelog"), which is
     *    exactly a name for it. "general-purpose · a5d71968" tells two agents
     *    apart only to somebody holding both ids;
     * 2. the agent's own summary — the one string on an `AgentRun` that was
     *    written as an account of the work rather than as instructions for it;
     * 3. its task, but only when that does not read as a prompt body — see
     *    [DIRECTIVE_OPENERS]. A chip must never be the prompt: it is the same
     *    boilerplate on every sibling of a fan-out;
     * 4. its type and short id, which are never the same for two rows.
     *
     * Never nothing, because a blank chip cannot be picked on purpose. Two rows
     * that end up saying the same words are told apart by [disambiguate].
     */
    private fun labelFor(a: AgentRun): String {
        val description = firstLine(a.description)
        if (description.isNotEmpty()) return clip(description)
        val summary = firstLine(a.summary)
        if (summary.isNotEmpty()) return clip(summary)
        val task = firstLine(a.task)
        if (task.isNotEmpty() && !readsAsPrompt(task)) return clip(task)
        val type = a.agentType?.trim().orEmpty()
        val short = shortId(a.id)
        return clip(if (type.isEmpty()) short else "$type · $short")
    }

    /**
     * Two chips that say the same words are, to a reader, one chip drawn twice.
     *
     * The keys are already unique — that is a crash rule and is enforced above —
     * but uniqueness the LazyColumn can see is not uniqueness a thumb can. Any
     * label shared by more than one row gets the row's own short id appended, and
     * the base is clipped shorter first so the chip keeps its width.
     */
    private fun disambiguate(rows: List<Item>): List<Item> {
        val counts = HashMap<String, Int>(rows.size)
        for (r in rows) counts[r.label] = (counts[r.label] ?: 0) + 1
        if (counts.values.none { it > 1 }) return rows
        return rows.map { r ->
            if ((counts[r.label] ?: 0) <= 1) r
            else r.copy(label = clip(r.label, LABEL_MAX - ID_TAIL) + " · " + shortId(r.agentId.orEmpty()))
        }
    }

    /** `wf_01H9…` → `Run 01H9…`, so a header reads as one. */
    private fun runLabel(workflowId: String): String {
        val bare = workflowId.removePrefix("wf_").trim().ifEmpty { workflowId }
        return "Run " + bare.takeLast(8)
    }

    /** `agent-a85dfc1f22…` → `a85dfc1f`. The tail a person can actually compare. */
    fun shortId(id: String): String {
        val bare = id.trim().removePrefix("agent-")
        return if (bare.length <= 8) bare else bare.take(8)
    }

    /** [labelFor] without the chip's width budget, for the overlay list: the whole description. */
    private fun fullLabelFor(a: AgentRun): String {
        val description = firstLine(a.description)
        if (description.isNotEmpty()) return description
        val summary = firstLine(a.summary)
        if (summary.isNotEmpty()) return summary
        val task = firstLine(a.task)
        if (task.isNotEmpty() && !readsAsPrompt(task)) return task
        val type = a.agentType?.trim().orEmpty()
        val short = shortId(a.id)
        return if (type.isEmpty()) short else "$type · $short"
    }

    /**
     * One row of the fold's overlay: the whole title, then the id.
     *
     * ⚠ THE CHIP'S 28 CHARACTERS ARE A LAYOUT BUDGET, NOT A LABEL. Unfolded in
     * place, 198 settled agents read as dozens of rows of the same clipped
     * twenty-eight characters and one opaque hex tail — a picker that cannot be
     * picked from. The overlay has the width, so it says the words; the id stays
     * because two runs of the same workflow legitimately share a title.
     */
    fun sheetLabel(item: Item): String {
        val words = item.fullLabel.ifBlank { item.label }
        val id = item.agentId?.let { shortId(it) }.orEmpty()
        return if (id.isEmpty()) words else "$words · $id"
    }

    /** The overlay's filter, over everything the row shows. Blank matches everything. */
    fun matchesFilter(item: Item, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        return sheetLabel(item).lowercase().contains(q) || item.agentId.orEmpty().lowercase().contains(q)
    }

    // ------------------------------------------------------ one row, always

    /**
     * How the strip is drawn. ONE ROW, ALWAYS, on the phone and the desktop alike.
     *
     * ⚠⚠ IT WAS A FLOW OF CHIPS THAT WRAPPED. One chip per running agent made a
     * big fan-out three, five, eight rows tall — on a phone, the top third of the
     * screen gone before the conversation started. Every chip is shown while they
     * all fit, and the moment they do not the strip groups by run: a desktop window
     * mostly shows [ALL], a phone mostly [BY_RUN]. Decided by [fit] from the chips'
     * measured widths, never by a breakpoint, so a narrow desktop window and a
     * wide tablet both get the answer their own width gives.
     */
    enum class Fit {
        /** Main, every stream's own chip, the pill: it all fits. */
        ALL,

        /** Main, one chip per run, the lone agents' own chips, the pill: [ALL] did not fit, this does. */
        BY_RUN,

        /** [BY_RUN], and even that does not fit: the row scrolls sideways, Main pinned first. */
        BY_RUN_SCROLLS,
    }

    /**
     * One chip of the strip when it is drawn [by run][Fit.BY_RUN].
     *
     * A single row — Main, a lone agent, the only running member of its run, the
     * pill — is [item] as it is, with no [members]. A run with TWO OR MORE running
     * members on the strip is one chip: [item] is the run's own ("Run 9030-31f · 3
     * running", keyed `run:<id>`, never an agent and never a header, so it can never
     * be the stream on screen) and [members] are the streams it stands for, running
     * first and in the strip's own order — the list it opens.
     */
    data class StripChip(val item: Item, val members: List<Item> = emptyList()) {
        val isRun: Boolean get() = members.isNotEmpty()
    }

    /**
     * The strip's pieces, from [items]' rows.
     *
     * @property main pinned first, always: the way back to the session's own
     *   transcript is never a scroll away.
     * @property all every stream on the strip in its order — WITHOUT the run
     *   headers: a label in a one-row strip is width spent on something nobody can
     *   pick, and a run's members sit next to each other anyway.
     * @property byRun the same streams as [StripChip]s, a run of two or more
     *   running as one chip.
     * @property pill the `…` pill, or null when nothing has settled.
     * @property folded what the pill unfolds: every row after it.
     */
    data class Strip(
        val main: Item,
        val all: List<Item>,
        val byRun: List<StripChip>,
        val pill: Item?,
        val folded: List<Item>,
    )

    /** [items], cut into the pieces the one-row strip draws. */
    fun strip(items: List<Item>): Strip {
        val pillAt = items.indexOfFirst { it.overflow }
        val head = if (pillAt >= 0) items.subList(0, pillAt) else items
        return Strip(
            main = head.firstOrNull { it.key == MAIN_KEY } ?: Item(key = MAIN_KEY, label = "Main"),
            all = head.filter { it.key != MAIN_KEY && !it.header },
            byRun = byRun(head),
            pill = if (pillAt >= 0) items[pillAt] else null,
            folded = if (pillAt >= 0) items.drop(pillAt + 1) else emptyList(),
        )
    }

    /**
     * A header and the members that follow it — [lay] keeps a run together under
     * its header — become one chip when two or more of them are running. One
     * running member is just that member's chip: a run of one says nothing a
     * chip does not, and it would hide the agent's own words behind a tap.
     */
    private fun byRun(head: List<Item>): List<StripChip> {
        val out = ArrayList<StripChip>(head.size)
        var i = 0
        while (i < head.size) {
            val row = head[i++]
            if (row.key == MAIN_KEY) continue
            if (!row.header) {
                out += StripChip(row)
                continue
            }
            val wf = row.workflowId
            val members = ArrayList<Item>()
            while (i < head.size && !head[i].header && head[i].agentId != null && head[i].workflowId == wf) {
                members += head[i++]
            }
            val running = members.count { it.running }
            if (wf == null || running < 2) {
                for (m in members) out += StripChip(m)
                continue
            }
            val name = runLabel(wf)
            out += StripChip(
                item = Item(
                    key = "run:$wf",
                    label = clip("$name · $running running"),
                    fullLabel = name,
                    running = true,
                    count = running,
                    workflowId = wf,
                    updatedAt = row.updatedAt,
                    startedAt = row.startedAt,
                ),
                members = members,
            )
        }
        return out
    }

    /**
     * Which way the strip is drawn, from widths measured in one unit.
     *
     * The row is [main], then the middle chips, then [tail], with [gap] between
     * every two neighbours. [ALL][Fit.ALL] when that row with [all] in the middle
     * fits [width]; else [BY_RUN][Fit.BY_RUN] when it fits with [byRun]; else
     * [BY_RUN_SCROLLS][Fit.BY_RUN_SCROLLS]. An exact fit fits.
     *
     * @param main Main's chip, pinned first.
     * @param all every stream's own chip ([Strip.all]).
     * @param byRun the chips drawn by run ([Strip.byRun]).
     * @param tail what follows the chips: the pill, the note.
     * @param width the room inside the strip's padding. `Int.MAX_VALUE` is a row
     *   with no width limit, which every row fits.
     */
    fun fit(main: Int, all: List<Int>, byRun: List<Int>, tail: List<Int>, gap: Int, width: Int): Fit {
        if (width == Int.MAX_VALUE) return Fit.ALL
        // Long: two hundred chips of a wide label must not wrap negative and "fit".
        fun row(middle: List<Int>): Long {
            var sum = main.toLong()
            for (w in middle) sum += gap.toLong() + w
            for (w in tail) sum += gap.toLong() + w
            return sum
        }
        return when {
            row(all) <= width -> Fit.ALL
            row(byRun) <= width -> Fit.BY_RUN
            else -> Fit.BY_RUN_SCROLLS
        }
    }

    /**
     * Clipped to [LABEL_MAX] INCLUDING the ellipsis, so the longest label is
     * exactly the stated width rather than one character over it. A strip whose
     * chips each run a character past the budget is how a FlowRow ends up one
     * row taller than the layout was measured for.
     */
    fun clip(s: String, max: Int = LABEL_MAX): String {
        val t = s.trim()
        if (t.length <= max) return t
        if (max <= 1) return "…"
        var cut = t.take(max - 1)
        // Never leave half a surrogate pair at the cut.
        if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut = cut.dropLast(1)
        return cut.trimEnd() + "…"
    }
}
