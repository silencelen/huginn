package com.silencelen.huginn.ui

import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.TranscriptPage

/**
 * The most events a session's conversation window holds on either client (D3b):
 * the live tail's [MAX_TRANSCRIPT_EVENTS] times [MAX_EXTENDED_FACTOR], 2400, plus
 * at most one page on its way. Past it the window gives up its FAR end, never
 * the rows the reader is on: the oldest part while they follow the tail, the
 * newest part while they read history ([HistoryWindow]).
 */
const val MAX_WINDOW_EVENTS: Int = MAX_TRANSCRIPT_EVENTS * MAX_EXTENDED_FACTOR

/**
 * An agent's stream keeps the tail merge's trim at [MAX_WINDOW_EVENTS] (D3 fix):
 * its walk back stops once it holds this many events, so scrolling up alone never
 * reaches the trim, and a tail that trims anyway (a live agent past the ceiling)
 * ends the walk rather than leave a gap ([AgentHistory]).
 */
const val MAX_AGENT_PAGED_EVENTS: Int = MAX_WINDOW_EVENTS - MAX_TRANSCRIPT_EVENTS

/** The walk back through a picked agent's stream, for both clients. */
object AgentHistory {
    /**
     * Where the next earlier page of an agent's stream ends, or null when none is
     * read: before the first page, at [MAX_AGENT_PAGED_EVENTS], or once the tail
     * merge has [trimmed] the oldest rows (the handle then points above a hole).
     */
    fun start(page: TranscriptPage?, historyStart: Long?, trimmed: Boolean): Long? = when {
        page == null || trimmed -> null
        page.events.size >= MAX_AGENT_PAGED_EVENTS -> null
        else -> historyStart ?: page.windowStart
    }
}

/**
 * Where one page of a window begins: the seq its first event has in the window,
 * and the byte its first record starts at. Pages abut, so a window cut at a seam
 * is exactly the window that page started, and reading `until` [at] refills
 * what was cut off above it with nothing missing and nothing twice.
 */
data class Seam(val seq: Int, val at: Long)

/**
 * The loaded part of a session's conversation and its edges in the daemon's
 * byte space.
 *
 * @param start the byte the oldest page begins at, the handle for reading
 *   further back; null until the first page (and after a restart).
 * @param end null while the window reaches the live tail; once it has given up
 *   its newest part, the byte it stops at. The tail then only keeps the header
 *   current, and "Jump to latest" reads the tail afresh ([HistoryWindow.reattach]).
 * @param seams one per page the window holds, oldest first.
 * @param below where the pages the window gave up below its end began, oldest
 *   first: the exact ends of the next newer pages read back in below it.
 */
data class TranscriptWindow(
    val page: TranscriptPage? = null,
    val start: Long? = null,
    val end: Long? = null,
    val seams: List<Seam> = emptyList(),
    val below: List<Long> = emptyList(),
) {
    /** The window no longer reaches the live tail. */
    val detached: Boolean get() = end != null
}

/**
 * The rules for a session's conversation window, shared by the phone and the
 * desktop. They replace a tail merge that trimmed the OLDEST rows whenever the
 * window passed 2400 events, which after a few automatic pages (or one ruler
 * jump) were the rows being read, and left the history handle pointing before
 * them, so the next earlier page skipped them: a silent gap.
 *
 *  * FOLLOWING the tail, a window past the ceiling drops its oldest part at a
 *    page seam, down to about the tail's own [MAX_TRANSCRIPT_EVENTS], and its
 *    handle moves to that seam, so scrolling up refills exactly.
 *  * READING history (not following), the rows are never trimmed: under the
 *    ceiling the tail still arrives below them; at it the window stops taking
 *    the tail instead (detached), and the header keeps following the session.
 *  * PAGING BACK past the ceiling drops the newest part at a seam (detached).
 *  * A JUMP far back loads a window around the entry ([around]) instead of
 *    every page between, and [reattach] brings the reader back to the tail.
 *  * BELOW A DETACHED WINDOW the next newer page loads as the reader nears its
 *    bottom ([append], ending at [nextBelow]): the oldest part goes at a seam,
 *    and a window whose end reaches the tail's offset follows the tail again.
 */
object HistoryWindow {

    /** A tail page landed. [reading]: the reader is not following the tail. */
    fun tail(
        w: TranscriptWindow,
        page: TranscriptPage,
        reading: Boolean,
        cap: Int = MAX_TRANSCRIPT_EVENTS,
        ceiling: Int = cap * MAX_EXTENDED_FACTOR,
    ): TranscriptWindow {
        val current = w.page
        // A different Claude session under the same name: nothing on screen is
        // part of it, and the next (cold) page opens the window again.
        if (current != null && isTranscriptRestart(current, page)) {
            return TranscriptWindow(page.copy(events = emptyList(), truncated = false))
        }
        if (current == null || w.start == null) {
            val events = mergeTranscript(current?.events.orEmpty(), page.events, Int.MAX_VALUE)
            val opened = (if (current == null) page else carry(current, page, events))
                .copy(events = events, windowStart = page.windowStart, truncated = page.truncated)
            return TranscriptWindow(opened, page.windowStart, null, seamOf(events, events.size - page.events.size, page.windowStart))
        }
        val kept = clearDelivered(current.events, page.deliveredQueued)
        if (w.end != null) return w.copy(page = carry(current, page, kept))
        if (reading && kept.size + page.events.size > ceiling) {
            // The rows being read stay; the part that would not fit is the newest,
            // and the window now ends where it begins.
            return w.copy(page = carry(current, page, kept), end = current.nextOffset)
        }
        val events = mergeTranscript(kept, page.events, Int.MAX_VALUE)
        val grown = TranscriptWindow(
            carry(current, page, events), w.start, null,
            w.seams + seamOf(events, kept.size, page.windowStart),
        )
        return if (!reading && events.size > ceiling) dropOldest(grown, keep = cap) else grown
    }

    /** An older page landed in front ([EarlierPager]'s put). */
    fun prepend(w: TranscriptWindow, older: TranscriptPage, ceiling: Int = MAX_WINDOW_EVENTS): TranscriptWindow {
        val current = w.page ?: return w
        val merged = prependTranscriptPage(current, older)
        val seams = seamOf(merged.events, 0, older.windowStart).takeIf { older.events.isNotEmpty() }.orEmpty() + w.seams
        return dropNewest(w.copy(page = merged, start = older.windowStart, seams = seams), ceiling)
    }

    /**
     * A window around a far entry in place of the one on screen: [pages], oldest
     * first and abutting, the newest of them ending at [end]. Numbered above
     * every seq shown so far, so no row inherits another's saved state.
     */
    fun around(w: TranscriptWindow, pages: List<TranscriptPage>, end: Long, ceiling: Int = MAX_WINDOW_EVENTS): TranscriptWindow {
        if (pages.isEmpty()) return w
        var next = above(w)
        val seams = ArrayList<Seam>()
        val events = ArrayList<TranscriptEvent>()
        for (p in pages) {
            if (p.events.isNotEmpty()) seams += Seam(next, p.windowStart)
            for (e in p.events) events += e.copy(seq = next++)
        }
        val start = pages.first().windowStart
        val page = (w.page ?: pages.last()).copy(events = events, windowStart = start, truncated = start > 0L)
        return dropNewest(TranscriptWindow(page, start, end, seams), ceiling)
    }

    /**
     * Pages read below a detached window's end ([EarlierPager.loadLater]): [pages],
     * oldest first, the first starting at the window's end, together ending at
     * [end]. Past the ceiling the oldest part goes at a seam (the start moves with
     * it, so scrolling up refills exactly), never the rows just above the new ones;
     * a window that now ends at the tail's offset [tail] follows the tail again.
     * Anything that does not start at the window's end is not put.
     */
    fun append(
        w: TranscriptWindow,
        pages: List<TranscriptPage>,
        end: Long,
        tail: Long?,
        ceiling: Int = MAX_WINDOW_EVENTS,
    ): TranscriptWindow {
        val current = w.page ?: return w
        val from = w.end ?: return w
        if (end < from || (pages.isNotEmpty() && pages.first().windowStart != from)) return w
        var events = current.events
        val seams = ArrayList(w.seams)
        for (p in pages) {
            val kept = clearDelivered(events, p.deliveredQueued)
            events = mergeTranscript(kept, p.events, Int.MAX_VALUE)
            seams += seamOf(events, kept.size, p.windowStart)
        }
        val grown = w.copy(
            page = current.copy(events = events),
            end = if (tail != null && end == tail) null else end,
            seams = seams,
            below = w.below.filter { it > end },
        )
        return dropOldest(grown, keep = ceiling, strict = true)
    }

    /**
     * Where the next page below a detached window ends: the start of the next page
     * the window gave up when it can (an exact page), else the person's message
     * about a page's worth of bytes on (by the window's own density), else the
     * next one, else the tail's offset. Never past [tail]; null while attached.
     */
    fun nextBelow(w: TranscriptWindow, index: PersonIndex?, tail: Long?): Long? {
        val end = w.end ?: return null
        val cap = tail ?: Long.MAX_VALUE
        w.below.firstOrNull { it > end }?.let { return minOf(it, cap) }
        val page = w.page
        val start = w.start
        val reach = if (page != null && start != null && page.events.isNotEmpty() && end > start) {
            end + ((end - start).toDouble() / page.events.size * BELOW_PAGE_EVENTS).toLong()
        } else {
            end
        }
        var first: Long? = null
        var best: Long? = null
        for (m in index?.messages.orEmpty()) {
            if (m.at <= end || m.at >= cap) continue
            if (first == null) first = m.at
            if (m.at <= reach) best = m.at else break
        }
        return best ?: first ?: tail
    }

    /** "Jump to latest": a cold tail read replaces the window, which follows the tail again. */
    fun reattach(w: TranscriptWindow, page: TranscriptPage): TranscriptWindow {
        val base = above(w)
        val events = page.events.mapIndexed { i, e -> e.copy(seq = base + i) }
        val fresh = (w.page?.let { carry(it, page, events) } ?: page)
            .copy(events = events, windowStart = page.windowStart, truncated = page.truncated)
        return TranscriptWindow(fresh, page.windowStart, null, seamOf(events, 0, page.windowStart))
    }

    /**
     * Whether reaching [at] page by page would pass the ceiling, estimated from
     * the loaded window's own events per byte. A wrong guess costs time, never
     * rows: a walk that passes the ceiling slides ([prepend]).
     */
    fun isFar(w: TranscriptWindow, at: Long, ceiling: Int = MAX_WINDOW_EVENTS): Boolean {
        val page = w.page ?: return false
        val start = w.start ?: return false
        // Below a window that no longer reaches the tail: a window around it, as for one far back.
        val end = w.end
        if (end != null && at >= end) return true
        if (at >= start) return false
        val span = (w.end ?: page.nextOffset) - start
        if (page.events.isEmpty() || span <= 0L) return false
        val need = (start - at).toDouble() * page.events.size / span
        return page.events.size + need > ceiling
    }

    /**
     * Where a window around the entry at [at] ends: the next message of the
     * person, so the window holds the entry's whole turn and what led up to it;
     * for the newest message, where the index ends. Null without an index.
     */
    fun farEnd(index: PersonIndex?, at: Long): Long? {
        val idx = index ?: return null
        return idx.messages.firstOrNull { it.at > at }?.at ?: idx.size.takeIf { it > at }
    }

    /**
     * Drops the oldest part at the seam nearest to keeping [keep] events, at least
     * that many when it can; [strict] never keeps fewer (the rows just above a page
     * put below are the reader's).
     */
    private fun dropOldest(w: TranscriptWindow, keep: Int, strict: Boolean = false): TranscriptWindow {
        val page = w.page ?: return w
        val events = page.events
        val excess = events.size - keep
        if (excess <= 0) return w
        val cuts = cuts(w)
        val (seam, i) = cuts.lastOrNull { it.second in 1..excess }
            ?: cuts.firstOrNull { !strict && it.second > excess && it.second < events.size }
            ?: return w
        return w.copy(
            page = page.copy(events = events.subList(i, events.size).toList(), windowStart = seam.at, truncated = seam.at > 0L),
            start = seam.at,
            seams = cuts.filter { it.second >= i }.map { it.first },
        )
    }

    /** Drops the newest part at a seam, keeping at most [ceiling] events when a seam allows. */
    private fun dropNewest(w: TranscriptWindow, ceiling: Int): TranscriptWindow {
        val page = w.page ?: return w
        val events = page.events
        if (events.size <= ceiling) return w
        val cuts = cuts(w)
        val (seam, i) = cuts.lastOrNull { it.second in 1..ceiling }
            ?: cuts.firstOrNull { it.second > ceiling && it.second < events.size }
            ?: return w
        val given = cuts.filter { it.second > i }.map { it.first.at } + listOfNotNull(w.end) + w.below
        return w.copy(
            page = page.copy(events = events.subList(0, i).toList()),
            end = seam.at,
            seams = cuts.filter { it.second < i }.map { it.first },
            below = given.filter { it > seam.at }.distinct().sorted(),
        )
    }

    /** Each seam still in the window, with the index of its event. */
    private fun cuts(w: TranscriptWindow): List<Pair<Seam, Int>> {
        val at = HashMap<Int, Int>()
        w.page?.events?.forEachIndexed { i, e -> at[e.seq] = i }
        return w.seams.mapNotNull { s -> at[s.seq]?.let { s to it } }.sortedBy { it.second }
    }

    private fun seamOf(events: List<TranscriptEvent>, from: Int, at: Long): List<Seam> =
        if (from in events.indices) listOf(Seam(events[from].seq, at)) else emptyList()

    /**
     * A first seq above everything the window holds, with room to spare: a new
     * window's rows must not take a key a row of the old one had (a list keeps a
     * row's saved state by its key), and pages read back into it count DOWN.
     */
    private fun above(w: TranscriptWindow): Int = (w.page?.events?.maxOfOrNull { it.seq } ?: 0) + RENUMBER_GAP

    /** Room below a renumbered window for the pages read back into it before the next renumbering. */
    private const val RENUMBER_GAP = 1 shl 20

    /** About how many events a page read below a detached window brings. */
    private const val BELOW_PAGE_EVENTS = 400

    /** [page]'s live fields over [current]'s, as the tail merge carries them, with the window's [events] and start. */
    private fun carry(current: TranscriptPage, page: TranscriptPage, events: List<TranscriptEvent>): TranscriptPage =
        page.copy(
            events = events,
            windowStart = current.windowStart,
            title = page.title ?: current.title,
            model = page.model ?: current.model,
            modelDisplay = page.modelDisplay ?: current.modelDisplay,
            effort = page.effort ?: current.effort,
            gitBranch = page.gitBranch ?: current.gitBranch,
            permissionMode = page.permissionMode ?: current.permissionMode,
            cwd = page.cwd ?: current.cwd,
            state = page.state ?: current.state,
            mode = page.mode ?: current.mode,
            claudeSessionId = page.claudeSessionId ?: current.claudeSessionId,
            lastActivityTs = page.lastActivityTs ?: current.lastActivityTs,
            truncated = current.truncated,
        )
}

/**
 * The ruler's geometry (D3b), pure so it can be tested: a tick per message of
 * the person at its place in the WHOLE conversation (its byte over the
 * conversation's size, so parts not loaded yet are marked too), the visible rows
 * as a band in the same bytes, and the tick nearest above the band.
 */
object RulerMarks {

    /** A row position (a row index, plus how far into that row) whose byte is known. */
    data class Anchor(val row: Double, val at: Long)

    /** The visible part, as fractions of the ruler from the top. */
    data class Band(val top: Float, val bottom: Float)

    /** Whether a ruler is drawn: the session's own stream, with an index (an older daemon has none) that marks something. */
    fun shows(index: PersonIndex?, onAgent: Boolean): Boolean = !onAgent && !index?.messages.isNullOrEmpty()

    /** The bytes the ruler stands for: the conversation as far as the index or the window has seen it. */
    fun total(index: PersonIndex, end: Long): Long =
        maxOf(1L, index.size, end, (index.messages.lastOrNull()?.at ?: -1L) + 1L)

    /** Where the byte [at] sits on the ruler: 0 at the top, 1 at the bottom. */
    fun fraction(at: Long, total: Long): Float = (at.toDouble() / maxOf(1L, total)).coerceIn(0.0, 1.0).toFloat()

    /**
     * The rows whose bytes the window knows: its start (row 0), each of the
     * person's bubbles (their `at`), and its end (after the last row). A queued
     * bubble carries its ENQUEUE byte and floats below later rows, so it is no
     * anchor; nor is anything that would run backwards.
     */
    fun anchors(rows: List<TranscriptGroups.Row>, start: Long, end: Long): List<Anchor> {
        val out = ArrayList<Anchor>()
        out += Anchor(0.0, start)
        rows.forEachIndexed { i, row ->
            val e = (row as? TranscriptGroups.Row.Single)?.event ?: return@forEachIndexed
            val at = e.at ?: return@forEachIndexed
            if (e.kind != "user" || e.queued || at < out.last().at || at > end) return@forEachIndexed
            if (i.toDouble() == out.last().row) out[out.lastIndex] = Anchor(i.toDouble(), at) else out += Anchor(i.toDouble(), at)
        }
        if (end >= out.last().at) out += Anchor(rows.size.toDouble(), end)
        return out
    }

    /** The byte at a row position, straight between the anchors around it. */
    fun byteAt(anchors: List<Anchor>, row: Double): Double {
        if (anchors.isEmpty()) return 0.0
        val r = row.coerceIn(anchors.first().row, anchors.last().row)
        for (k in 1 until anchors.size) {
            val a = anchors[k - 1]
            val b = anchors[k]
            if (r <= b.row) {
                val span = b.row - a.row
                return if (span <= 0.0) b.at.toDouble() else a.at + (b.at - a.at) * (r - a.row) / span
            }
        }
        return anchors.last().at.toDouble()
    }

    /** The band for the rows from [topRow] to [bottomRow]. */
    fun band(anchors: List<Anchor>, topRow: Double, bottomRow: Double, total: Long): Band {
        val t = maxOf(1L, total).toDouble()
        val top = (byteAt(anchors, topRow) / t).coerceIn(0.0, 1.0).toFloat()
        val bottom = (byteAt(anchors, bottomRow) / t).coerceIn(0.0, 1.0).toFloat()
        return Band(top, maxOf(top, bottom))
    }

    /** The message nearest above the band, the one the reader is under (one at the very top counts): -1 for none. */
    fun current(marks: List<PersonMark>, topByte: Double): Int {
        var lo = 0
        var hi = marks.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (marks[mid].at <= topByte + 0.5) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /** The tick nearest to [f] (ticks sorted from the top), -1 when there are none. */
    fun nearest(fractions: List<Float>, f: Float): Int {
        if (fractions.isEmpty()) return -1
        var lo = 0
        var hi = fractions.size - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (fractions[mid] < f) lo = mid + 1 else hi = mid
        }
        return if (lo > 0 && f - fractions[lo - 1] <= fractions[lo] - f) lo - 1 else lo
    }

    /**
     * The visible rows as positions, from a list's measure: the item at the top
     * edge and how far into it the edge is, the same at the bottom edge. Items
     * before [lead] or after the rows (the retry row, the queued notes) clamp to
     * the rows' ends.
     */
    fun visibleRows(
        items: List<Triple<Int, Int, Int>>,
        viewportStart: Int,
        viewportEnd: Int,
        lead: Int,
        rowCount: Int,
    ): Pair<Double, Double>? {
        if (items.isEmpty() || rowCount <= 0) return null
        fun pos(item: Triple<Int, Int, Int>, edge: Int): Double {
            val (index, offset, size) = item
            val into = ((edge - offset).toDouble() / maxOf(1, size)).coerceIn(0.0, 1.0)
            return (index - lead + into).coerceIn(0.0, rowCount.toDouble())
        }
        val top = items.firstOrNull { it.second + it.third > viewportStart } ?: items.first()
        val bottom = items.lastOrNull { it.second < viewportEnd } ?: items.last()
        return pos(top, viewportStart) to maxOf(pos(top, viewportStart), pos(bottom, viewportEnd))
    }
}
