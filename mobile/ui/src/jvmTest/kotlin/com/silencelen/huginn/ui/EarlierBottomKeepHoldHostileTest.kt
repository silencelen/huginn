package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertTrue

private const val KEEP_LIST = "keep-hold-list"

private const val K0 = 1_700_000_000_000L

/** The frames of a live run at which the window drops its oldest events in the same change. */
private val CUTS = setOf(3, 12, 24)

/** A plain row, with the `at` a ruler mark finds it by. */
private fun row(seq: Int) =
    TranscriptEvent(seq = seq, kind = "user", text = "row $seq", ts = K0 + seq, at = 10_000L + seq * 10L)

/** One fan-out event: grouped with its neighbours into one subagent card (open: a 60 px line per event). */
private fun agent(seq: Int) =
    TranscriptEvent(seq = seq, kind = "assistant", text = "agent $seq", ts = K0 + seq, at = 10_000L + seq * 10L, sidechain = true)

/** [events] numbered above every seq in [shown], as a window read afresh is (a far window; the tail on "Jump to latest"). */
private fun afresh(events: List<TranscriptEvent>, shown: List<TranscriptEvent>): List<TranscriptEvent> {
    val base = shown.maxOf { it.seq } + 1
    return events.mapIndexed { i, e -> e.copy(seq = base + i) }
}

/**
 * Hostile checks on [EarlierHistory]'s bottom keep (a subagent card that changed at its top, alone among the rows on
 * screen) and on the hold of the automatic pages after a window read afresh (a far reveal, "Jump to latest"), in the
 * flows the apps produce: the conversation's list ends with the queued notes, windows read afresh are renumbered
 * above every seq shown, the pill waits on the composed `detachedNow`. A failing test is a finding; a passing one a
 * guard. Frames are stepped by hand (autoAdvance off before every setContent).
 */
@OptIn(ExperimentalTestApi::class)
class EarlierBottomKeepHoldHostileTest {

    private class Stream(val state: LazyListState, events: List<TranscriptEvent>) {
        var events by mutableStateOf(events)
        var start by mutableStateOf(1_000_000L)
        var hasEarlier by mutableStateOf(true)
        var load by mutableStateOf(EarlierLoad.IDLE)
        var detached by mutableStateOf<Long?>(null)
        var later by mutableStateOf(EarlierLoad.IDLE)
        var reveal by mutableStateOf<Reveal?>(null)
        var cardOpen by mutableStateOf(true)

        /** The list ends with the apps' queued-notes item (no height while nothing is queued). */
        var queuedNotes = false

        /** The phone's lead: an item of its own above the rows (the retry row, 60 px). */
        var retry = false
        var detachedNow: State<Long?>? = null
        val scrolls = mutableStateOf(0)
        var asks = 0
        var asksBelow = 0
        val revealed = mutableListOf<Any>()
        val missed = mutableListOf<Any>()
        var follow: Follow.State? = null
        var scope: CoroutineScope? = null
        var count = 0

        fun visible() = state.layoutInfo.visibleItemsInfo
        fun where() = visible().map { it.key to it.offset }
        fun at(key: String): Int? = visible().firstOrNull { it.key == key }?.offset
        fun firstSeq(): Int? = visible().firstNotNullOfOrNull { EarlierRows.seqOfKey(it.key) }
        fun shows(seq: Int): Boolean = visible().any { EarlierRows.seqOfKey(it.key) == seq }
        fun card() = visible().firstOrNull { (it.key as? String)?.startsWith("a") == true }

        /** Where the open card's line for event [seq] lies on screen (the card's key is `a` and its first event's seq). */
        fun line(seq: Int): Int? {
            val c = card() ?: return null
            val first = (c.key as String).drop(1).toIntOrNull() ?: return null
            return if (seq < first) null else c.offset + 60 * (seq - first)
        }

        fun gap(): Int? {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return null
            if (last.index != info.totalItemsCount - 1) return null
            return last.offset + last.size - info.viewportEndOffset
        }

        fun atEnd(): Boolean = !state.canScrollForward && gap() != null
        fun pages(): Pair<Int, Int> = asks to asksBelow
    }

    /** The real EarlierHistory (and, with [follow], the real FollowNewest as SessionView wires it) on one LazyColumn. */
    private fun ComposeUiTest.open(s: Stream, follow: Boolean, viewport: Int = 240) {
        mainClock.autoAdvance = false
        setContent {
            s.scope = rememberCoroutineScope()
            s.detachedNow = rememberUpdatedState(s.detached)
            val events = s.events
            val rows = remember(events) { TranscriptGroups.group(events) }
            val keys = remember(rows) { TranscriptGroups.keys(rows) }
            s.count = rows.size
            if (follow) {
                s.follow = FollowNewest(
                    s.state, itemCount = rows.size,
                    revision = Triple(events.size, events.lastOrNull()?.text?.length, events.count { it.queued == true }),
                    key = "s", scrolls = s.scrolls, prepends = s.start, appends = s.detached,
                )
            }
            EarlierHistory(
                listState = s.state, key = "s", rows = rows, lead = if (s.retry) 1 else 0, windowStart = s.start,
                hasEarlier = s.hasEarlier, load = s.load,
                onLoad = { if (s.load == EarlierLoad.IDLE) { s.asks++; s.load = EarlierLoad.LOADING } },
                reveal = s.reveal,
                onRevealed = { r -> s.revealed += r.id; if (s.reveal?.id == r.id) s.reveal = null },
                onMissed = { r -> s.missed += r.id; if (s.reveal?.id == r.id) s.reveal = null },
                scrolls = s.scrolls,
                hasLater = s.detached != null, later = s.later,
                onLoadLater = { if (s.later == EarlierLoad.IDLE) { s.asksBelow++; s.later = EarlierLoad.LOADING } },
            )
            val input = if (follow) Modifier.onScrollInput { s.scrolls.value++ } else Modifier
            LazyColumn(Modifier.height(viewport.dp).testTag(KEEP_LIST).then(input), state = s.state) {
                if (s.retry) item(key = "retry") { Box(Modifier.fillMaxWidth().height(60.dp)) }
                items(rows.size, key = { keys[it] }) { i ->
                    val h = when (val r = rows[i]) {
                        is TranscriptGroups.Row.Subagents -> if (s.cardOpen) 60 * r.events.size else 72
                        is TranscriptGroups.Row.Single -> maxOf(60, (r.event.text?.length ?: 0) / 2)
                        else -> 60
                    }
                    Box(Modifier.fillMaxWidth().height(h.dp))
                }
                if (s.queuedNotes) item(key = "queued-notes") { Box(Modifier.fillMaxWidth()) }
            }
        }
        frames(5)
    }

    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }

    // ---------------------------------------------------------------- attack 1: the bottom keep

    /**
     * The conversation's list scrolled to item [index] by [offset]; the reader reads event [watch]'s line in the open
     * card (closed: the card itself). [change] lands; per frame for six frames that line and the item [under] (null
     * off screen). Want both where they were.
     */
    private fun keepMiss(
        name: String, window: List<TranscriptEvent>, index: Int, offset: Int, watch: Int, under: String?,
        retry: Boolean = false, cardOpen: Boolean = true, detached: Boolean = false, change: (Stream) -> Unit,
    ): String? {
        var miss: String? = null
        runComposeUiTest {
            val s = Stream(LazyListState(index, offset), window)
            s.queuedNotes = true
            s.retry = retry
            s.cardOpen = cardOpen
            s.hasEarlier = detached
            if (detached) s.detached = 1L
            open(s, follow = false)
            fun read() = (if (cardOpen) s.line(watch) else s.card()?.offset) to under?.let { s.at(it) }
            val was = read()
            check(was.first != null && was.first!! in -100 until 240) { "premise ($name): the line (or the closed card) on screen: ${s.where()}" }
            change(s)
            val per = (1..6).map { mainClock.advanceTimeByFrame(); read() }
            if (per.any { it != was }) {
                miss = "$name: (line of $watch, $under) was $was, per frame ${per.distinct()}; on screen ${s.where()}"
            }
        }
        return miss
    }

    /** A page lands above: events 1-10, then 11-15 of the card's own fan-out, which merge into it at its top. */
    private val merge: (Stream) -> Unit = { s ->
        s.events = (1..10).map { row(it) } + (11..15).map { agent(it) } + s.events
        s.start -= 500_000L
    }

    /** A page lands below a detached window and the window drops its oldest six events: three rows and the card's first three. */
    private val below: (Stream) -> Unit = { s ->
        s.events = s.events.drop(6) + (301..340).map { row(it) }
        s.start += 600_000L
    }

    @Test
    fun `attack 1 - a page merges with the open card the reader is in - its lines stay - a sliver of the row under it, its very end, the list's end, the phone's lead`() {
        val card = (16..27).map { agent(it) }
        val under = (28..307).map { row(it) }
        val misses = listOfNotNull(
            keepMiss("10 px of the row under the card on screen", card + under, 0, 490, watch = 25, under = "s28", change = merge),
            keepMiss("the card's end at the screen's end, the row under it just off", card + under, 0, 480, watch = 26, under = "s28", change = merge),
            keepMiss("the card the window's last row, the list at its end", card, 0, 480, watch = 26, under = null, change = merge),
            keepMiss("the phone's lead (60 px) above the card", card + under, 0, 0, watch = 17, under = null, retry = true, change = merge),
            keepMiss("the phone's lead half in the frame", card + under, 0, 30, watch = 16, under = null, retry = true, change = merge),
        )
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 1 - rows go from the top through the card the reader is in as a page lands below a detached window - its lines stay`() {
        val window = (1..3).map { row(it) } + (4..15).map { agent(it) } + (16..300).map { row(it) }
        val misses = listOfNotNull(
            keepMiss("open card alone on screen, deep in it", window, 3, 400, watch = 12, under = "s16", detached = true, change = below),
            keepMiss("open card at its very end", window, 3, 480, watch = 14, under = "s16", detached = true, change = below),
            keepMiss("open card, 10 px of the row under it", window, 3, 490, watch = 14, under = "s16", detached = true, change = below),
            // (Not with a row above the card on screen: that row goes with the drop, nothing can fill above the window's
            // first row, and the list puts the card at 0 whatever the anchor asks.)
            keepMiss("closed card at the screen's top, rows under it", window, 3, 30, watch = 0, under = "s16", cardOpen = false, detached = true, change = below),
        )
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    /**
     * A subagent run still arriving at the tail is the window (300 events, one open card); the reader scrolled up into
     * it. Every frame its next event comes; at the [CUTS] frames the window drops its oldest [drop] events in that same
     * change (they are the card's first ones). The line the reader had in the viewport's middle, per frame.
     */
    private fun runningCard(drop: Int): Pair<Int, List<Int?>> {
        var out: Pair<Int, List<Int?>>? = null
        runComposeUiTest {
            val s = Stream(LazyListState(), (1..300).map { agent(it) })
            s.queuedNotes = true
            open(s, follow = true)
            frames(120)
            check(s.follow!!.following) { "premise: open at the newest, following: ${s.where()}" }
            onNodeWithTag(KEEP_LIST).performTouchInput { swipeDown(startY = top + 20f, endY = top + 200f, durationMillis = 400) }
            frames(150)
            val c = s.card()
            check(c != null && s.visible().count { it.key != "queued-notes" } == 1 && !s.follow!!.following && !s.state.isScrollInProgress) {
                "premise: up inside the running card, alone on screen, not following: ${s.where()}, following ${s.follow!!.following}"
            }
            val watch = 1 + (120 - c!!.offset) / 60
            val was = s.line(watch)!!
            var next = 301
            val per = (1..40).map { f ->
                val grown = s.events + agent(next++)
                if (drop > 0 && f in CUTS) {
                    s.events = grown.drop(drop)
                    s.start += 400_000L
                } else {
                    s.events = grown
                }
                mainClock.advanceTimeByFrame()
                s.line(watch)
            }
            frames(30)
            out = was to per
        }
        return out!!
    }

    @Test
    fun `attack 1 - a running card the reader scrolled up into - the window drops its first events as its next one comes - its lines stay`() {
        val (was0, control) = runningCard(0)
        val (was, cut) = runningCard(50)
        assertTrue(
            control.all { it == was0 } && cut.all { it == was },
            "the reader's line was at $was; per frame with drops of 50 at frames $CUTS: ${cut.distinct()} " +
                "(first moved at frame ${cut.indexOfFirst { it != was } + 1}); without drops (was $was0): ${control.distinct()}",
        )
    }

    // ---------------------------------------------------------------- attack 2: the hold after a window read afresh

    /**
     * Following at the tail, the ruler asks for row [target]: the far window [far] is read afresh (renumbered above the
     * tail, detached: a page below exists) and the reveal set, in one change ([together]) or a frame apart. Steps until
     * the reveal is handed back and 60 frames more; returns the target row's seq.
     */
    private fun ComposeUiTest.revealFar(s: Stream, target: Int, far: IntRange, together: Boolean): Int {
        val r = Reveal(at = 10_000L + target * 10L, preview = "row $target", id = 7)
        val targetSeq = s.events.maxOf { it.seq } + 1 + (target - far.first)
        s.events = afresh(far.map { row(it) }, s.events)
        s.start = 100_000L + far.first
        s.detached = 1L
        if (!together) frames(1)
        s.reveal = r
        var guard = 0
        while (s.revealed.isEmpty() && s.missed.isEmpty() && guard++ < 600) mainClock.advanceTimeByFrame()
        frames(60)
        return targetSeq
    }

    /**
     * SessionView's pill: `backToLatest()` reads [tail] afresh (it lands [readFrames] frames later, and the pager's
     * page in flight for the old window is dropped with it); the pill's coroutine waits for the window to attach, a
     * frame, then lands with the follower's own scroll.
     */
    private fun ComposeUiTest.jump(s: Stream, tail: List<TranscriptEvent>, readFrames: Int = 4) {
        val detached = s.detached != null
        s.scope!!.launch {
            if (detached) withTimeoutOrNull(3_000L) { snapshotFlow { s.detachedNow!!.value }.first { it == null } }
            withFrameNanos { }
            s.state.scrollToNewest(s.count, animate = !detached)
        }
        frames(readFrames)
        s.events = afresh(tail, s.events)
        s.start = 1_000_000L
        s.later = EarlierLoad.IDLE
        s.load = EarlierLoad.IDLE
        s.detached = null
    }

    @Test
    fun `attack 2 - a far reveal landing within three screens of the far window's top or bottom - the page needed there comes, once, after the reveal`() {
        val cases = listOf(
            Triple(104, true, 1 to 0), Triple(104, false, 1 to 0), Triple(101, true, 1 to 0),
            Triple(397, true, 0 to 1), Triple(397, false, 0 to 1), Triple(400, true, 0 to 1),
        )
        val misses = cases.mapNotNull { (target, together, want) ->
            var miss: String? = null
            runComposeUiTest {
                val s = Stream(LazyListState(), (1001..1300).map { row(it) })
                open(s, follow = true)
                frames(120)
                check(s.atEnd() && s.follow!!.following) { "premise: following at the newest" }
                val seq = revealFar(s, target, 101..400, together)
                if (s.revealed.size != 1 || !s.shows(seq) || s.pages() != want) {
                    miss = "row $target in 101..400 (${if (together) "one change" else "reveal a frame later"}): revealed ${s.revealed}, " +
                        "missed ${s.missed}, its row on screen ${s.shows(seq)}, pages asked (above, below) ${s.pages()}, want $want"
                }
            }
            miss
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 2 - Jump to latest while the far window's page above is in flight - no page at the tail, nor after the reader's first scroll there`() {
        val misses = listOf(true, false).mapNotNull { together ->
            var miss: String? = null
            runComposeUiTest {
                val tail = (1001..1300).map { row(it) }
                val s = Stream(LazyListState(), tail)
                open(s, follow = true)
                frames(120)
                check(s.atEnd() && s.follow!!.following) { "premise: following at the newest" }
                // Row 104 is the far window's fourth: the reveal leaves the reader by its top, its page above in flight.
                revealFar(s, 104, 101..400, together)
                val before = s.pages()
                val inFlight = s.load
                jump(s, tail)
                val firsts = (1..90).map { mainClock.advanceTimeByFrame(); s.firstSeq() }
                val atTail = s.atEnd() && s.follow!!.following
                val afterJump = s.pages()
                onNodeWithTag(KEEP_LIST).performTouchInput { swipeDown(startY = top + 20f, endY = top + 200f, durationMillis = 400) }
                frames(120)
                if (!atTail || afterJump != before || s.pages() != before) {
                    miss = "${if (together) "one change" else "reveal a frame later"}: pages asked (above, below) by the reveal $before " +
                        "(load then $inFlight), after the jump $afterJump, after a swipe up at the tail ${s.pages()}; at the newest and " +
                        "following after the jump $atTail; first row per frame ${firsts.distinct().take(8)}"
                }
            }
            miss
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 2 - after Jump to latest into a short tail, the reader's first scroll up - a swipe, a wheel - brings the page above, once`() {
        val misses = listOf("swipe", "wheel").mapNotNull { input ->
            var miss: String? = null
            runComposeUiTest {
                val s = Stream(LazyListState(), (1001..1300).map { row(it) })
                open(s, follow = true)
                frames(120)
                check(s.atEnd() && s.follow!!.following) { "premise: following at the newest" }
                revealFar(s, 250, 101..400, together = true)
                val revealPages = s.pages()
                // The newest 300 events are mostly one long fan-out: 11 rows, so the reader at their end is within
                // three screens of their top and the page above is needed as soon as they move.
                jump(s, (1001..1290).map { agent(it) } + (1291..1300).map { row(it) })
                frames(90)
                val atTail = s.atEnd() && s.follow!!.following
                val p0 = s.pages()
                if (input == "swipe") {
                    onNodeWithTag(KEEP_LIST).performTouchInput { swipeDown(startY = top + 20f, endY = top + 200f, durationMillis = 400) }
                } else {
                    onNodeWithTag(KEEP_LIST).performMouseInput { scroll(-1f) }
                }
                frames(60)
                val p1 = s.pages()
                var more: Pair<Int, Int>? = null
                if (input == "wheel" && p1 == p0) {
                    repeat(2) {
                        onNodeWithTag(KEEP_LIST).performMouseInput { scroll(-1f) }
                        frames(30)
                    }
                    more = s.pages()
                }
                val want = revealPages.first + 1 to revealPages.second
                if (!atTail || p1 != want) {
                    miss = "$input: at the newest and following after the jump $atTail; pages asked (above, below) by the reveal " +
                        "$revealPages, after the jump $p0, after the first $input up $p1${more?.let { ", after two more notches $it" } ?: ""}, " +
                        "want $want; first row then ${s.firstSeq()}, scrolling ${s.state.isScrollInProgress}"
                }
            }
            miss
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }
}
