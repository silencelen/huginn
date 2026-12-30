package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The top of a conversation that pages backwards BY ITSELF (D3a), for the phone's
 * and the desktop's transcript lists alike. Three jobs, all on [listState]:
 *
 *  1. THE NEXT PAGE, when the first visible row is within [EarlierRows.SCREENS]
 *     screens' worth of rows of the top of what is loaded. [onLoad] is asked on
 *     every change while that holds; the pager folds the asks into one page at a
 *     time and stops on a failure until Retry, so a fling to the top walks the
 *     pages in order and the very top never loops.
 *  2. THE READER'S PLACE. A LazyColumn keeps the first visible row by its key,
 *     which fails when a subagent run merges with the new page's last events (its
 *     key is its first event), when the first visible item is not a row, and when
 *     the page is long: the list looks for the key only among about a hundred
 *     items around the old index ([KEY_REACH]) and otherwise keeps the INDEX, which
 *     then names a row a whole page older. In those cases the row is put back IN
 *     THE FRAME the page lands, before it is drawn; and when the measure that laid
 *     the page out shows none of the rows the reader could see (by the event each
 *     began with), the first of them still there is put back where it was. Both put it
 *     back by a position request (`requestScrollToItem`), which the reader's own
 *     scroll cannot refuse: a wheel's or a finger's scroll holds the list at
 *     UserInput priority, a `scrollToItem` then gave up, and a reader still
 *     wheeling up was left a page further back than they had scrolled.
 *  3. A ROW ASKED FOR ([reveal], from [EarlierPager.loadUntil]): once its page
 *     has landed, scrolled to and handed back to [onRevealed]; a row that is
 *     never found goes to [onMissed] instead, which claims no success (the
 *     list's [JumpMissedLine] says the jump did not land). Once found it is
 *     scrolled to (it counts as the reader taking the list, through
 *     [scrolls], so following the tail does not pull them back down). While the
 *     scroll runs nothing loads by itself (the scroll passes near an edge, and a
 *     page landing mid-scroll renumbered the rows under its target), and each step
 *     aims at the row by its first event, found again before every step.
 *  4. THE NEXT PAGE BELOW, for a window that does not reach the tail ([hasLater]):
 *     the same rules at the bottom ([onLoadLater]); the list keeps the rows on
 *     screen by their keys, and [FollowNewest]'s `appends` keeps it from scrolling.
 *
 * The loading line is [EarlierLoadingLine], laid OVER the list and never a row
 * of it, so the anchor is always a real row; the retry row is [earlierRetryRow].
 *
 * @param rows the rows the list draws after [lead] items of its own.
 * @param windowStart the loaded window's start: it moves only when a page lands above.
 */
@Composable
fun EarlierHistory(
    listState: LazyListState,
    key: Any?,
    rows: List<TranscriptGroups.Row>,
    lead: Int,
    windowStart: Long?,
    hasEarlier: Boolean,
    load: EarlierLoad,
    onLoad: () -> Unit,
    reveal: Reveal? = null,
    onRevealed: (Reveal) -> Unit = {},
    onMissed: (Reveal) -> Unit = onRevealed,
    scrolls: MutableState<Int>? = null,
    hasLater: Boolean = false,
    later: EarlierLoad = EarlierLoad.IDLE,
    onLoadLater: () -> Unit = {},
) {
    val rowsNow by rememberUpdatedState(rows)
    val leadNow by rememberUpdatedState(lead)
    val startNow by rememberUpdatedState(windowStart)
    val canLoad by rememberUpdatedState(hasEarlier && load == EarlierLoad.IDLE)
    val loadState by rememberUpdatedState(load)
    val loadNow by rememberUpdatedState(onLoad)
    // True from a reveal's start until its scroll is done: no automatic page then.
    var revealing by remember(key) { mutableStateOf(false) }
    val canLater by rememberUpdatedState(hasLater && later == EarlierLoad.IDLE)
    val laterState by rememberUpdatedState(later)
    val laterNow by rememberUpdatedState(onLoadLater)
    // Job 2's in-frame half (below) and the loads' hold after a window read afresh.
    val landing = remember(key) { Landing(windowStart, rows) }

    LaunchedEffect(key, listState) {
        // Not before the open has put the list at its newest: for a frame it sits
        // at row 0, and a page asked for then is one nobody scrolled to. A stream
        // whose loaded part draws no row at all goes on at once: its history is
        // all there is to show.
        snapshotFlow { listState.layoutInfo.totalItemsCount > 0 || (canLoad && rowsNow.isEmpty()) }.first { it }
        withFrameNanos { }
        withFrameNanos { }
        snapshotFlow {
            // By the first visible ROW, found by its key in the rows as they are now:
            // between a page landing and the measure that lays it out, the layout's
            // indices still count the rows before the page, and read by its index a
            // reader whose row had just gone a page down looked near the top again,
            // so every page asked for the next one at once.
            val info = listState.layoutInfo
            val near = canLoad && !revealing && landing.replacedAt != startNow &&
                info.firstRow(rowsNow, leadNow)?.let { EarlierRows.nearTop(it, info.visibleItemsInfo.size) } == true
            // The start rides along so every landed page is a new value, and a
            // reader still near the top asks for the next one.
            Triple(near, startNow, loadState)
        }.collect { (near) -> if (near) loadNow() }
    }

    LaunchedEffect(key, listState) {
        snapshotFlow { listState.layoutInfo.totalItemsCount > 0 }.first { it }
        withFrameNanos { }
        withFrameNanos { }
        snapshotFlow {
            // By the last visible ROW's key, as at the top: a page below past the
            // ceiling drops rows above, and the stale index then looked nearer the end.
            val info = listState.layoutInfo
            val near = canLater && !revealing && landing.replacedAt != startNow &&
                info.lastRow(rowsNow, leadNow)?.let { EarlierRows.nearBottom(it, rowsNow.size, info.visibleItemsInfo.size) } == true
            // The rows ride along so every landed page is a new value, and a reader
            // still near the bottom asks for the next one.
            Triple(near, rowsNow.size, laterState)
        }.collect { (near) -> if (near) laterNow() }
    }

    // Job 2 IN THE FRAME the window's start moves (a page landed above the reader, or rows
    // went from the top as a page landed below a detached window): run once this
    // composition is applied and BEFORE its measure, so the layout read there still lays
    // out the rows as they were, and no frame draws rows a page away in their place (nor
    // does such a frame read as near an edge and ask for a page nobody scrolled to).
    SideEffect {
        val was = landing.start
        val wasRows = landing.rows
        // Every composition: the rows the NEXT change is told against are the ones measured now.
        landing.start = windowStart
        landing.rows = rows
        if (was == null || windowStart == null || windowStart == was || revealing) return@SideEffect
        val back = windowStart < was
        val anchored = anchorBeforeMeasure(listState, wasRows, rows, lead, back)
        landing.anchoredAt = if (anchored != null) windowStart else null
        landing.keepBottom = anchored?.keepBottom
        landing.replacedAt = if (anchored?.replaced == true) windowStart else null
    }

    // A window read afresh (every row replaced: a ruler jump far back, "Jump to latest") lies
    // for its first frame where the list's index happens to put it, often by an edge of the new
    // window; what comes next (the reveal's scroll, the pill's, the reader's) says where the
    // reader is. So nothing loads by itself until the list next moves.
    LaunchedEffect(key, listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { landing.replacedAt = null }
    }

    LaunchedEffect(key, listState) {
        var seen: List<EarlierRows.Seen> = emptyList()
        var start = startNow
        snapshotFlow { listState.layoutInfo }.collect { info ->
            val now = startNow
            if (now == start || seen.isEmpty() || revealing) {
                seen = info.seen()
                start = now
                return@collect
            }
            start = now
            val was = seen
            // The in-frame anchor placed the reader for this change itself: theirs stands
            // (by seq alone the net can take a repeated row, or one no longer theirs).
            if (landing.anchoredAt == now) {
                // A run that changed at its top and is the list's last item was placed at its
                // old top: now that its new height is measured, its BOTTOM goes back where it was.
                val keep = landing.keepBottom
                landing.keepBottom = null
                val run = keep?.let { k -> info.visibleItemsInfo.firstOrNull { it.index == k.index } }
                if (keep != null && run != null && run.size != keep.size) {
                    withFrameNanos { }
                    listState.requestScrollToItem(keep.index, run.size - keep.size - keep.offset)
                    seen = was
                    return@collect
                }
                seen = info.seen()
                return@collect
            }
            // Only where the list LOST the reader's rows (the in-frame anchor above
            // puts back every loss it can foresee; this is the net under it). Judged on
            // THIS layout, the measure that laid the page out: a frame later another
            // scroll (a fling, the follower's to the newest) may have taken the rows off
            // screen by itself, and putting them back then pulled the reader back and
            // ended their scroll. Any row they could see still on screen is the list's
            // own anchoring having held.
            if (info.visibleItemsInfo.any { item -> EarlierRows.seqOfKey(item.key).let { s -> s != null && was.any { it.seq == s } } }) {
                seen = info.seen()
                return@collect
            }
            // Out of the layout pass that measured the new page: a request from inside
            // it would move the list in the middle of its own measure.
            withFrameNanos { }
            val target = EarlierRows.restore(was, rowsNow)
            if (target != null) {
                val (row, offset) = target
                val index = leadNow + row
                val shown = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                if (shown == null || shown.offset != offset) {
                    // A request, not a scroll: the reader's own scroll (a wheel, a finger)
                    // holds the list at UserInput priority, a `scrollToItem` then gave up and
                    // left them a page further back. Theirs goes on from this row.
                    listState.requestScrollToItem(index, -offset)
                    // Measured in the next frame, which comes back here (start unchanged) and
                    // reads what the reader then sees; until then they see these rows again.
                    seen = was
                    return@collect
                }
            }
            seen = listState.layoutInfo.seen()
        }
    }

    LaunchedEffect(key, reveal) {
        val r = reveal ?: return@LaunchedEffect
        revealing = true
        var found = false
        try {
            val row = withTimeoutOrNull(REVEAL_WAIT_MS) {
                snapshotFlow { EarlierRows.rowFor(rowsNow, r.at, r.preview) }.first { it != null }
            }
            val seq = row?.let { EarlierRows.seqOfRow(rowsNow[it]) }
            if (seq != null) {
                withFrameNanos { }
                scrolls?.let { it.value++ }
                try {
                    // By the row's first event, found again before each step: an index
                    // taken once names another row after anything lands above it.
                    for (step in 0 until REVEAL_STEPS) {
                        val i = EarlierRows.rowOfSeq(rowsNow, seq) ?: break
                        if (listState.firstVisibleItemIndex == leadNow + i && step > 0) break
                        listState.animateScrollToItem(leadNow + i)
                        withFrameNanos { }
                        val now = EarlierRows.rowOfSeq(rowsNow, seq) ?: break
                        if (listState.firstVisibleItemIndex == leadNow + now || !listState.canScrollForward) break
                    }
                } catch (e: CancellationException) {
                    // The reader took the list mid-scroll: the row is there, theirs to read.
                    currentCoroutineContext().ensureActive()
                }
                found = EarlierRows.rowOfSeq(rowsNow, seq) != null
            }
        } finally {
            revealing = false
        }
        // A frame for the automatic loads held meanwhile to ask, before the reveal is handed back.
        withFrameNanos { }
        if (found) onRevealed(r) else onMissed(r)
    }
}

/** How long a row asked for is waited for after its page landed. */
private const val REVEAL_WAIT_MS: Long = 3_000

/** Scrolls a reveal takes at most to land on its row while rows move under it. */
private const val REVEAL_STEPS: Int = 4

private fun LazyListLayoutInfo.seen(): List<EarlierRows.Seen> =
    visibleItemsInfo.mapNotNull { item -> EarlierRows.seqOfKey(item.key)?.let { EarlierRows.Seen(it, item.offset) } }

/**
 * How far a LazyColumn's first visible item may move and still be found again by its key
 * by the list itself. Compose 1.7 looks a key up only in its nearest-range map: the
 * 30-item window the old first visible index lies in, and 100 items to either side. A
 * move of up to 100 either way always lands inside it; a longer one may not, and the list
 * then keeps the old INDEX, which after a long page names a row a whole page away.
 */
internal const val KEY_REACH: Int = 100

/**
 * Job 2's in-frame half, as of the last applied composition: the window's start and the rows
 * the list was last given (what the next change is told against), and the start the anchor
 * last asked for a place at (the net under it then leaves that place be).
 */
private class Landing(var start: Long?, var rows: List<TranscriptGroups.Row>) {
    var anchoredAt: Long? = null
    /** A run placed at its old top, to be put back by its bottom once measured ([KeepBottom]). */
    var keepBottom: KeepBottom? = null
    /** The start of a window read afresh that the list has not moved in yet: no page loads by itself. */
    var replacedAt: Long? = null
}

/** The item [index] of a run that changed at its top, and where it was ([offset]) and how tall ([size]). */
private class KeepBottom(val index: Int, val offset: Int, val size: Int)

/**
 * What [anchorBeforeMeasure] found when it acted: a place asked for, maybe with a bottom to keep
 * after the measure; or [replaced]: every row on screen was replaced (a window read afresh), so
 * there was no place to keep and nothing was asked for.
 */
private class Anchored(val keepBottom: KeepBottom? = null, val replaced: Boolean = false)

/**
 * Job 2 in the frame the window's start moved ([back]: a page landed above; else rows went
 * from the top): called after the composition that brought the change is applied and before
 * its measure, so [LazyListState.layoutInfo] still lays out [old]. The rows that stayed keep
 * their order and all moved by one shift ([shiftOf]). The reader's place is the first of their
 * rows on screen that stayed and still begins with the event it began with, else the first
 * that stayed at all (a run that merged with a page's last events grew at its top, so a row
 * under it holds the reader's events still), asked back at the offset it had; when none
 * stayed, the first row after theirs that did, at the top. Not by key: a key names another
 * row once a repeated seq's first row goes (`s20#2` becomes `s20`). Nothing is asked where the
 * list keeps the place by itself: a request ends a fling, and moving the list then would only
 * stop the reader. Null when nothing was asked for.
 */
private fun anchorBeforeMeasure(
    listState: LazyListState,
    old: List<TranscriptGroups.Row>,
    rows: List<TranscriptGroups.Row>,
    lead: Int,
    back: Boolean,
): Anchored? {
    val info = listState.layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return null
    // The rows on screen as rows of [old], by the key the list was given each (not by index:
    // the items above the rows may have changed in a composition the list has not laid out).
    val oldKeys = TranscriptGroups.keys(old)
    val oldAt = HashMap<String, Int>(oldKeys.size * 2).also { m -> oldKeys.forEachIndexed { i, k -> m[k] = i } }
    val onScreen = info.visibleItemsInfo.mapNotNull { item -> (item.key as? String)?.let { oldAt[it] }?.let { item to it } }
    if (onScreen.isEmpty()) return null
    // Every row replaced (a window read afresh around a far entry, or back at the tail): nothing to keep.
    val shift = shiftOf(old, rows, onScreen.first().second..onScreen.last().second, back) ?: return Anchored(replaced = true)
    var place: Pair<LazyListItemInfo, Int>? = null
    var changed: Triple<LazyListItemInfo, Int, Int>? = null
    for ((item, i) in onScreen) {
        val j = i + shift
        if (j !in rows.indices || !sameRow(old[i], rows[j])) continue
        if (rows[j].identity() == old[i].identity()) {
            place = item to j
            break
        }
        if (changed == null) changed = Triple(item, i, j)
    }
    if (place == null && changed != null) {
        // Only a run that changed at its TOP is on screen (it merged with a page's last
        // events, or its first events went with the top): what the reader saw in it is
        // kept by its BOTTOM. In this frame by the item under it, put just under where the
        // run ended: the next row, else the items the list keeps after its rows; when the run
        // is the list's last item, after the measure (the net, by [Landing.keepBottom]).
        val (item, i, j) = changed
        // A card that ALSO changed at its bottom (a run longer than the window: its first events
        // went as more of it came below) has no edge that stayed: its top moves by what went or
        // came above the events that stayed, at the card's own height per event.
        topShift(old[i], rows[j], item.size)?.let { moved ->
            listState.requestScrollToItem(lead + j, -(item.offset + moved))
            return Anchored()
        }
        val after = info.totalItemsCount - (item.index - i + old.size)
        val under = when {
            j + 1 < rows.size -> lead + j + 1
            after > 0 -> lead + rows.size
            else -> -1
        }
        if (under >= 0) {
            listState.requestScrollToItem(under, -(item.offset + item.size + info.mainAxisItemSpacing))
            return Anchored()
        }
        listState.requestScrollToItem(lead + j, -item.offset)
        return Anchored(KeepBottom(lead + j, item.offset, item.size))
    }
    if (place != null) {
        val (item, j) = place
        val index = lead + j
        // The list keeps its first visible item by its key only when that item IS this row
        // (not the retry row above it, nor a row that went), it has the same key now and it
        // moved no further than the list looks for a key.
        if (item === first && TranscriptGroups.keys(rows)[j] == item.key && abs(index - item.index) <= KEY_REACH) return null
        listState.requestScrollToItem(index, -item.offset)
        return Anchored()
    }
    for (i in onScreen.last().second + 1 until old.size) {
        val j = i + shift
        if (j in rows.indices && sameRow(old[i], rows[j])) {
            listState.requestScrollToItem(lead + j, 0)
            return Anchored()
        }
    }
    return null
}

/**
 * What tells an event apart across a change of the window, cheaply (this runs in the frame a
 * page lands, so no text is hashed) and only by what never changes in place: a reply still
 * arriving grows its text, a tool row gains its result. Only a repeated event shares a mark.
 */
private data class EventMark(val seq: Int, val kind: String, val ts: Long?, val at: Long?, val sidechain: Boolean)

private fun TranscriptEvent.mark(): EventMark = EventMark(seq, kind, ts, at, sidechain)

/**
 * For a run [was] that became [now] changed at BOTH ends: how far its top moves (in px, from its
 * [size] spread evenly over its events) for what stayed to stay where it was: + for events that
 * went above them, − for events that came above them. Null when its bottom stayed as it was (then
 * the bottom is kept exactly) or when the two share no event.
 */
private fun topShift(was: TranscriptGroups.Row, now: TranscriptGroups.Row, size: Int): Int? {
    val old = was.held().map { it.mark() }
    val new = now.held().map { it.mark() }
    if (old.isEmpty()) return null
    val newAt = HashMap<EventMark, Int>(new.size * 2).also { m -> new.forEachIndexed { k, e -> m.putIfAbsent(e, k) } }
    val first = old.indexOfFirst { it in newAt }
    val last = old.indexOfLast { it in newAt }
    if (first < 0) return null
    val removedBelow = old.size - 1 - last
    val addedBelow = new.size - 1 - newAt.getValue(old[last])
    if (removedBelow == 0 && addedBelow == 0) return null
    val removedAbove = first
    val addedAbove = newAt.getValue(old[first])
    return ((removedAbove - addedAbove) * size.toDouble() / old.size).roundToInt()
}

/** A row's identity across a change of the window: a single's event, or a run's first event. */
private fun TranscriptGroups.Row.identity(): EventMark? = when (this) {
    is TranscriptGroups.Row.Single -> event.mark()
    is TranscriptGroups.Row.Subagents -> events.firstOrNull()?.mark()
}

/**
 * Whether [now] is the row [was] became: the same single, or a run holding any of the old
 * run's events (it merged with a page's last events, or its first events went with the top).
 */
private fun sameRow(was: TranscriptGroups.Row, now: TranscriptGroups.Row): Boolean = when (was) {
    is TranscriptGroups.Row.Single -> now is TranscriptGroups.Row.Single && now.event.mark() == was.event.mark()
    is TranscriptGroups.Row.Subagents -> now is TranscriptGroups.Row.Subagents &&
        now.events.mapTo(HashSet()) { it.mark() }.let { held -> was.events.any { it.mark() in held } }
}

/** The events a row holds. */
private fun TranscriptGroups.Row.held(): List<TranscriptEvent> = when (this) {
    is TranscriptGroups.Row.Single -> listOf(event)
    is TranscriptGroups.Row.Subagents -> events
}

/**
 * How far the rows that stayed moved from [old] to [now] (they keep their order: rows only
 * come and go at the ends, so they move down when a page lands above ([back]) and up when
 * rows go from the top): told by an event that occurs exactly once in each, as a repeated
 * event names no row for sure, by the rows holding it (so a run that merged with a page's
 * last events tells it too), and only by a move that points the way the window moved (a
 * repeated row's copy elsewhere cannot tell it); the rows at [near] first, then outward
 * from them. Null when no row tells (every row was replaced).
 */
private fun shiftOf(old: List<TranscriptGroups.Row>, now: List<TranscriptGroups.Row>, near: IntRange, back: Boolean): Int? {
    // Each event's mark: the row of [now] holding it, or -1 when it is in more than one.
    val nowRow = HashMap<EventMark, Int>(now.size * 2)
    now.forEachIndexed { j, r -> r.held().forEach { e -> val k = e.mark(); val had = nowRow[k]; nowRow[k] = if (had == null || had == j) j else -1 } }
    val oldCount = HashMap<EventMark, Int>(old.size * 2)
    old.forEach { r -> r.held().forEach { e -> val k = e.mark(); oldCount[k] = (oldCount[k] ?: 0) + 1 } }
    fun tells(i: Int): Int? {
        for (e in old[i].held()) {
            val k = e.mark()
            if (oldCount[k] != 1) continue
            val j = nowRow[k] ?: continue
            if (j < 0) continue
            val shift = j - i
            if (if (back) shift >= 0 else shift <= 0) return shift
        }
        return null
    }
    for (i in near) tells(i)?.let { return it }
    var d = 1
    while (near.first - d >= 0 || near.last + d < old.size) {
        if (near.last + d < old.size) tells(near.last + d)?.let { return it }
        if (near.first - d >= 0) tells(near.first - d)?.let { return it }
        d++
    }
    return null
}

/**
 * The row of [rows] that this layout's first visible row is, found by its key: right also
 * while the layout still lays out the rows before a page landed (its indices then count
 * without the page). Null while the layout shows rows and none of them is one of [rows]
 * (every row was replaced, a window read afresh around a far entry or at the tail, and not
 * measured yet): that layout says nothing about an edge. By the index when no visible item
 * is a row at all.
 */
private fun LazyListLayoutInfo.firstRow(rows: List<TranscriptGroups.Row>, lead: Int): Int? {
    var stale = false
    for (item in visibleItemsInfo) {
        val seq = EarlierRows.seqOfKey(item.key) ?: continue
        EarlierRows.rowOfSeq(rows, seq)?.let { return it }
        stale = true
    }
    return if (stale) null else (visibleItemsInfo.firstOrNull()?.index ?: 0) - lead
}

/** As [firstRow], for the last visible row. */
private fun LazyListLayoutInfo.lastRow(rows: List<TranscriptGroups.Row>, lead: Int): Int? {
    var stale = false
    for (item in visibleItemsInfo.asReversed()) {
        val seq = EarlierRows.seqOfKey(item.key) ?: continue
        EarlierRows.rowOfSeq(rows, seq)?.let { return it }
        stale = true
    }
    return if (stale) null else (visibleItemsInfo.lastOrNull()?.index ?: -1) - lead
}

/**
 * The slim line while a page is on its way. Never a row: see [EarlierHistory].
 *
 * Over the top of the list by default (the phone). The desktop draws it at the
 * BOTTOM edge of the session's fixed header instead ([alignment] BottomCenter,
 * over the header's own last pixels), where showing it or not moves nothing (E20).
 */
@Composable
fun BoxScope.EarlierLoadingLine(load: EarlierLoad, alignment: Alignment = Alignment.TopCenter) {
    if (load != EarlierLoad.LOADING) return
    LinearProgressIndicator(Modifier.align(alignment).fillMaxWidth().height(2.dp).testTag(EARLIER_LOADING_TAG))
}

/**
 * The quiet line at the top after a page failed, in place of the old "Load
 * earlier messages" button; nothing at all otherwise. The list's lead is 1 while
 * it shows ([earlierLead]).
 */
fun LazyListScope.earlierRetryRow(load: EarlierLoad, onRetry: () -> Unit) {
    if (load != EarlierLoad.FAILED) return
    item(key = EarlierRows.RETRY_KEY) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                EARLIER_FAILED,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetry, modifier = Modifier.testTag(EARLIER_RETRY_TAG)) { Text(EARLIER_RETRY) }
        }
    }
}

/** How many items [earlierRetryRow] puts above the rows. */
fun earlierLead(load: EarlierLoad): Int = if (load == EarlierLoad.FAILED) 1 else 0

/** The slim line over the bottom of the list while a page below is on its way. */
@Composable
fun BoxScope.LaterLoadingLine(load: EarlierLoad) {
    if (load != EarlierLoad.LOADING) return
    LinearProgressIndicator(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp).testTag(LATER_LOADING_TAG))
}

/** The quiet line at the bottom of a detached window after a page below failed; nothing otherwise. */
fun LazyListScope.laterRetryRow(load: EarlierLoad, onRetry: () -> Unit) {
    if (load != EarlierLoad.FAILED) return
    item(key = EarlierRows.LATER_RETRY_KEY) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                LATER_FAILED,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = onRetry, modifier = Modifier.testTag(LATER_RETRY_TAG)) { Text(EARLIER_RETRY) }
        }
    }
}

/**
 * The quiet line over the list when a jump did not show its row ([EarlierPager.missed]):
 * a few seconds per miss, never a dialog. Nothing otherwise.
 */
@Composable
fun BoxScope.JumpMissedLine(missed: Reveal?) {
    var shown by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(missed?.id) {
        val id = missed?.id ?: return@LaunchedEffect
        shown = id
        delay(JUMP_MISSED_MS)
        if (shown == id) shown = null
    }
    if (missed == null || shown != missed.id) return
    Surface(
        Modifier.align(Alignment.TopCenter).padding(top = 8.dp, start = 16.dp, end = 16.dp).testTag(JUMP_MISSED_TAG),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(
            JUMP_MISSED,
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** How long [JumpMissedLine] shows for one miss. */
private const val JUMP_MISSED_MS: Long = 4_000

const val JUMP_MISSED: String = "That message did not load."
const val JUMP_MISSED_TAG: String = "jumpMissed"
const val EARLIER_FAILED: String = "Earlier messages did not load."
const val EARLIER_RETRY: String = "Retry"
const val EARLIER_RETRY_TAG: String = "earlierRetry"
const val EARLIER_LOADING_TAG: String = "earlierLoading"
const val LATER_FAILED: String = "Later messages did not load."
const val LATER_RETRY_TAG: String = "laterRetry"
const val LATER_LOADING_TAG: String = "laterLoading"
