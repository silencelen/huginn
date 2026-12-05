package com.silencelen.huginn.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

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
 *     key is its first event) or when the first visible item is not a row. So
 *     the rows the reader could see, by the event each began with, and their
 *     offsets are remembered, and after a page lands the first of them still
 *     there is put back where it was.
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

    LaunchedEffect(key, listState) {
        // Not before the open has put the list at its newest: for a frame it sits
        // at row 0, and a page asked for then is one nobody scrolled to. A stream
        // whose loaded part draws no row at all goes on at once: its history is
        // all there is to show.
        snapshotFlow { listState.layoutInfo.totalItemsCount > 0 || (canLoad && rowsNow.isEmpty()) }.first { it }
        withFrameNanos { }
        withFrameNanos { }
        snapshotFlow {
            val near = canLoad && !revealing &&
                EarlierRows.nearTop(listState.firstVisibleItemIndex - leadNow, listState.layoutInfo.visibleItemsInfo.size)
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
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val near = canLater && !revealing &&
                EarlierRows.nearBottom(last - leadNow, rowsNow.size, info.visibleItemsInfo.size)
            // The rows ride along so every landed page is a new value, and a reader
            // still near the bottom asks for the next one.
            Triple(near, rowsNow.size, laterState)
        }.collect { (near) -> if (near) laterNow() }
    }

    LaunchedEffect(key, listState) {
        var seen: List<EarlierRows.Seen> = emptyList()
        var firstKey: Any? = null
        var start = startNow
        snapshotFlow { listState.layoutInfo }.collect { info ->
            val now = startNow
            if (now == start || seen.isEmpty() || revealing) {
                seen = info.seen()
                firstKey = info.visibleItemsInfo.firstOrNull()?.key
                start = now
                return@collect
            }
            start = now
            val was = seen
            val wasFirst = firstKey
            // Out of the layout pass that measured the new page: a scroll from
            // inside it is a re-entrant measure, which Compose refuses.
            withFrameNanos { }
            // Only where the list's own anchoring LOST the row: when its first
            // visible key survived, the place held exactly, and moving the list
            // now would only stop a fling the reader is in the middle of.
            val held = wasFirst != null && listState.layoutInfo.visibleItemsInfo.any { it.key == wasFirst }
            val target = if (held) null else EarlierRows.restore(was, rowsNow)
            if (target != null) {
                val (row, offset) = target
                val index = leadNow + row
                val shown = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                if (shown == null || shown.offset != offset) {
                    try {
                        listState.scrollToItem(index, maxOf(0, -offset))
                        if (offset > 0) listState.scrollBy(-offset.toFloat())
                    } catch (e: CancellationException) {
                        // The reader's own scroll took the list: theirs wins.
                        currentCoroutineContext().ensureActive()
                    }
                }
            }
            seen = listState.layoutInfo.seen()
            firstKey = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key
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
