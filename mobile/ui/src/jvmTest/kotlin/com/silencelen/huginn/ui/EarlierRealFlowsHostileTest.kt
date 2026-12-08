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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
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

private const val FLOW_LIST = "real-flow-list"

private const val T0 = 1_700_000_000_000L

/** The frames of a live reply at which the window drops its oldest rows in the same change. */
private val TRIMS = setOf(3, 12, 24)

/** A plain row, with the `at` a ruler mark finds it by. */
private fun plain(seq: Int, side: Boolean = false) =
    TranscriptEvent(seq = seq, kind = "user", text = "row $seq", ts = T0 + seq, at = 10_000L + seq * 10L, sidechain = side)

/** A reply still arriving: its text grows in place (same seq, kind, ts, at). */
private fun reply(seq: Int, chars: Int, side: Boolean = false) =
    TranscriptEvent(seq = seq, kind = "assistant", text = "x".repeat(chars), ts = T0 + seq, at = 10_000L + seq * 10L, sidechain = side)

/** One fan-out event: grouped with its neighbours into one subagent card. */
private fun fan(seq: Int) =
    TranscriptEvent(seq = seq, kind = "assistant", text = "agent $seq", ts = T0 + seq, at = 10_000L + seq * 10L, sidechain = true)

private fun TranscriptEvent.grown(by: Int) = copy(text = (text ?: "") + "y".repeat(by))

/**
 * [events] numbered above every seq in [shown], as `HistoryWindow.around` numbers a far window and
 * `HistoryWindow.reattach` the tail read afresh ("Jump to latest"): no row of a window read afresh
 * shares a seq with a row shown before it.
 */
private fun renumberedAbove(events: List<TranscriptEvent>, shown: List<TranscriptEvent>): List<TranscriptEvent> {
    val base = shown.maxOf { it.seq } + 1
    return events.mapIndexed { i, e -> e.copy(seq = base + i) }
}

/**
 * Hostile checks on [EarlierHistory]'s in-frame anchor in the flows the apps produce: a live reply
 * followed at the tail while the window trims, a page merging with the subagent card the reader is
 * on, the agent tab's stream, a queued message delivered, a ruler reveal into a far window and
 * "Jump to latest" back to the tail, with the real [FollowNewest] on the list as the shells wire it.
 * A failing test is a finding; a passing one a guard. Frames are stepped by hand (autoAdvance off
 * before every setContent).
 */
@OptIn(ExperimentalTestApi::class)
class EarlierRealFlowsHostileTest {

    private class Stream(val state: LazyListState, events: List<TranscriptEvent>, val agent: Boolean = false) {
        var events by mutableStateOf(events)
        var start by mutableStateOf(1_000_000L)
        var hasEarlier by mutableStateOf(true)
        var load by mutableStateOf(EarlierLoad.IDLE)

        /** Non-null while the window is detached from the tail: the shells' `appends`, and a page below exists. */
        var detached by mutableStateOf<Long?>(null)
        var later by mutableStateOf(EarlierLoad.IDLE)
        var reveal by mutableStateOf<Reveal?>(null)
        var cardOpen by mutableStateOf(true)

        /** The list ends with the apps' queued-notes item (the conversation's list in both apps; cards live there). */
        var queuedNotes = false

        /** [detached] as the last composition saw it: SessionView's pill waits on its `detachedNow` (rememberUpdatedState). */
        var detachedNow: State<Long?>? = null
        val scrolls = mutableStateOf(0)
        var asks = 0
        var asksBelow = 0
        val revealed = mutableListOf<Any>()
        val missed = mutableListOf<Any>()
        var follow: Follow.State? = null
        var scope: CoroutineScope? = null
        var count = 0

        /** What the list is given: on the agent tab every event's sidechain is set false, as the desktop maps them. */
        fun shown(): List<TranscriptEvent> = if (agent) events.map { if (it.sidechain) it.copy(sidechain = false) else it } else events

        fun first(): Pair<Any, Int> = state.layoutInfo.visibleItemsInfo.first().let { it.key to it.offset }
        fun firstSeq(): Int? = EarlierRows.seqOfKey(state.layoutInfo.visibleItemsInfo.first().key)
        fun at(key: String): Int? = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset

        /** How far the newest row's end lies past the viewport's end (0 or less: at the end); null when it is off screen. */
        fun gap(): Int? {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return null
            if (last.index != info.totalItemsCount - 1) return null
            return last.offset + last.size - info.viewportEndOffset
        }

        fun atEnd(): Boolean = !state.canScrollForward && gap() != null
        fun pages(): Pair<Int, Int> = asks to asksBelow
    }

    private class Trace(val gaps: List<Int?>, val following: List<Boolean>, val endsFollowing: Boolean, val pages: Pair<Int, Int>) {
        fun worst(): Int = gaps.maxOf { it ?: Int.MAX_VALUE }
    }

    /** The real EarlierHistory (and, with [follow], the real FollowNewest as SessionView wires it) on one LazyColumn. */
    private fun ComposeUiTest.open(s: Stream, follow: Boolean, viewport: Int = 240) {
        mainClock.autoAdvance = false
        setContent {
            s.scope = rememberCoroutineScope()
            s.detachedNow = rememberUpdatedState(s.detached)
            val events = remember(s.events) { s.shown() }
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
                listState = s.state, key = "s", rows = rows, lead = 0, windowStart = s.start,
                hasEarlier = s.hasEarlier, load = s.load,
                onLoad = { if (s.load == EarlierLoad.IDLE) { s.asks++; s.load = EarlierLoad.LOADING } },
                // The agent tab has no reveal (SessionView passes null there).
                reveal = if (s.agent) null else s.reveal,
                onRevealed = { r -> s.revealed += r.id; if (s.reveal?.id == r.id) s.reveal = null },
                onMissed = { r -> s.missed += r.id; if (s.reveal?.id == r.id) s.reveal = null },
                scrolls = s.scrolls,
                hasLater = s.detached != null, later = s.later,
                onLoadLater = { if (s.later == EarlierLoad.IDLE) { s.asksBelow++; s.later = EarlierLoad.LOADING } },
            )
            val input = if (follow) Modifier.onScrollInput { s.scrolls.value++ } else Modifier
            LazyColumn(Modifier.height(viewport.dp).testTag(FLOW_LIST).then(input), state = s.state) {
                items(rows.size, key = { keys[it] }) { i ->
                    // Heights follow the events: an open card is a line per event, a closed one a header; a reply grows with its text.
                    val h = when (val r = rows[i]) {
                        is TranscriptGroups.Row.Subagents -> if (s.cardOpen) 60 * r.events.size else 72
                        is TranscriptGroups.Row.Single -> maxOf(60, (r.event.text?.length ?: 0) / 2)
                        else -> 60
                    }
                    Box(Modifier.fillMaxWidth().height(h.dp))
                }
                // Both apps end the conversation's list with the queued notes (no height while nothing is queued):
                // SessionView and SessionScreen add `item("queued-notes")` after the rows, except on an agent's tab.
                if (s.queuedNotes) item(key = "queued-notes") { Box(Modifier.fillMaxWidth()) }
            }
        }
        frames(5)
    }

    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }

    /**
     * SessionView's "Jump to latest" pill while detached: `backToLatest()` reads the tail afresh (it lands
     * [readFrames] frames later), and the pill's coroutine waits for the window to attach, a frame, then
     * lands with the follower's own scroll.
     */
    private fun ComposeUiTest.jumpToLatest(s: Stream, tail: List<TranscriptEvent>, tailStart: Long, readFrames: Int = 4) {
        val detached = s.detached != null
        s.scope!!.launch {
            if (detached) withTimeoutOrNull(3_000L) { snapshotFlow { s.detachedNow!!.value }.first { it == null } }
            withFrameNanos { }
            s.state.scrollToNewest(s.count, animate = !detached)
        }
        frames(readFrames)
        s.events = renumberedAbove(tail, s.events)
        s.start = tailStart
        s.later = EarlierLoad.IDLE
        s.detached = null
    }

    // ---------------------------------------------------------------- attack 1: a live reply at the tail

    /**
     * Following at the tail of 600 rows and a reply ([tall]: 2000 characters, 1000 px; else one line) that grows by 20
     * characters (10 px) every frame for 40 frames; at the [TRIMS] frames the window drops [drop] of its oldest rows in
     * that same change (its start moves forward). Per frame: the newest row's gap at the end, and the latch.
     */
    private fun followGrowing(drop: Int, tall: Boolean, agent: Boolean = false): Trace {
        var out: Trace? = null
        runComposeUiTest {
            val s = Stream(LazyListState(), (1..600).map { plain(it, side = agent) } + reply(601, if (tall) 2_000 else 40, side = agent), agent)
            open(s, follow = true)
            frames(120)
            check(s.atEnd() && s.follow!!.following) { "premise: open at the newest, following (gap ${s.gap()})" }
            val gaps = ArrayList<Int?>()
            val following = ArrayList<Boolean>()
            for (f in 1..40) {
                val grown = s.events.dropLast(1) + s.events.last().grown(20)
                if (drop > 0 && f in TRIMS) {
                    s.events = grown.drop(drop)
                    s.start += 400_000L
                } else {
                    s.events = grown
                }
                mainClock.advanceTimeByFrame()
                gaps += s.gap()
                following += s.follow!!.following
            }
            frames(90)
            out = Trace(gaps, following, s.atEnd() && s.follow!!.following, s.pages())
        }
        return out!!
    }

    private fun followMisses(agent: Boolean): List<String> = listOf(true, false).flatMap { tall ->
        val control = followGrowing(drop = 0, tall = tall, agent = agent)
        listOf(150, 50).mapNotNull { drop ->
            val t = followGrowing(drop, tall, agent)
            val ok = t.gaps.none { it == null } && t.worst() <= control.worst().coerceIn(0, 1_000_000) + 10 &&
                t.following.all { it } && t.endsFollowing && t.pages == (0 to 0)
            if (ok) {
                null
            } else {
                "${if (tall) "tall" else "one-line"} reply, trims of $drop at frames $TRIMS: gap at the end per frame ${t.gaps} " +
                    "(no trims: ${control.gaps}); following per frame ${t.following.distinct()}; " +
                    "at the end and following after ${t.endsFollowing}; pages asked (above, below) ${t.pages}"
            }
        }
    }

    @Test
    fun `attack 1 - following a reply that grows every frame through trims of 150 and 50 - at the end every frame and following`() {
        val misses = followMisses(agent = false)
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 1 - a reader who scrolled up into the growing reply stays where they are through trims of 150 and 50`() {
        val misses = mutableListOf<String>()
        for (drop in listOf(150, 50)) runComposeUiTest {
            val s = Stream(LazyListState(), (1..600).map { plain(it) } + reply(601, 2_000))
            open(s, follow = true)
            frames(120)
            check(s.atEnd()) { "premise: open at the newest" }
            onNodeWithTag(FLOW_LIST).performTouchInput { swipeDown(startY = top + 20f, endY = top + 200f, durationMillis = 400) }
            frames(150)
            val was = s.first()
            check(was.first == "s601" && !s.follow!!.following && !s.state.isScrollInProgress) {
                "premise: up inside the reply, not following: ${s.first()}, following ${s.follow!!.following}"
            }
            val shown = (1..40).map { f ->
                val grown = s.events.dropLast(1) + s.events.last().grown(20)
                if (f in TRIMS) {
                    s.events = grown.drop(drop)
                    s.start += 400_000L
                } else {
                    s.events = grown
                }
                mainClock.advanceTimeByFrame()
                s.first()
            }
            frames(60)
            if (shown.any { it != was } || s.first() != was || s.follow!!.following || s.pages() != (0 to 0)) {
                misses += "trims of $drop: the reply was at $was, per frame ${shown.distinct()}, after ${s.first()}; " +
                    "following ${s.follow!!.following}; pages asked (above, below) ${s.pages()}"
            }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    // ---------------------------------------------------------------- attack 2: a page merging with the card

    /**
     * The window begins with a fan-out's card (events 16..[runTo]) and has [after] rows under it (none: the card is the
     * window). The reader has the card at [offset]. The page above lands: events 1-10, then 11-15 of the same fan-out,
     * which merge into the card (open, it grows at its top by five lines; closed, it keeps its height).
     */
    private fun mergeMiss(cardOpen: Boolean, runTo: Int, after: Int, offset: Int): String? {
        var miss: String? = null
        runComposeUiTest {
            val window = (16..runTo).map { fan(it) } + (runTo + 1..runTo + after).map { plain(it) }
            val s = Stream(LazyListState(0, offset), window)
            // A subagent card lives in the conversation's list, which both apps end with the queued notes.
            s.queuedNotes = true
            s.hasEarlier = false
            s.cardOpen = cardOpen
            open(s, follow = false)
            val under = "s${runTo + 1}"
            val card0 = s.at("a16")
            val under0 = s.at(under)
            check(card0 != null) { "premise: the card on screen: ${s.state.layoutInfo.visibleItemsInfo.map { it.key to it.offset }}" }
            s.events = (1..10).map { plain(it) } + (11..15).map { fan(it) } + window
            s.start -= 500_000L
            val per = (1..6).map { mainClock.advanceTimeByFrame(); s.at("a11") to s.at(under) }
            val grow = if (cardOpen) 300 else 0
            val heightAfter = if (cardOpen) 60 * (runTo - 10) else 72
            // A card that is the window's last row cannot sit higher than the list's end allows.
            val wantCard = if (after == 0) maxOf(card0!! - grow, 240 - heightAfter) else card0!! - grow
            val want = wantCard to under0
            if (per.any { it != want }) {
                miss = "card ${if (cardOpen) "open" else "closed"} (16-$runTo), " +
                    "${if (under0 != null) "rows under it on screen" else "no row under it on screen"}, card at $card0: " +
                    "per frame (card, $under) ${per.distinct()}, want $want; on screen ${s.state.layoutInfo.visibleItemsInfo.map { it.key to it.offset }}"
            }
        }
        return miss
    }

    @Test
    fun `attack 2 - a page whose last events merge with the card the reader is on - open and closed, with and without rows under it`() {
        val misses = listOfNotNull(
            mergeMiss(cardOpen = true, runTo = 19, after = 280, offset = 100),
            mergeMiss(cardOpen = true, runTo = 27, after = 280, offset = 200),
            mergeMiss(cardOpen = true, runTo = 27, after = 0, offset = 200),
            mergeMiss(cardOpen = false, runTo = 19, after = 280, offset = 30),
            mergeMiss(cardOpen = false, runTo = 40, after = 0, offset = 0),
        )
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    // ---------------------------------------------------------------- attack 3: agent stream, queue, reveal, jump

    @Test
    fun `attack 3 - agent stream with sidechain set false - following its growing reply through trims - at the end every frame, no page asked`() {
        val misses = followMisses(agent = true)
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    /** Following at the end of 600 rows, a reply and a queued bubble; the bubble is delivered (it goes, its message comes in as row 602) as [drop] rows go from the top. */
    private fun queuedDelivered(drop: Int): Trace {
        var out: Trace? = null
        runComposeUiTest {
            val bubble = TranscriptEvent(seq = -1_000_000_000, kind = "user", text = "queued words", queued = true)
            val s = Stream(LazyListState(), (1..600).map { plain(it) } + reply(601, 400) + bubble)
            open(s, follow = true)
            frames(120)
            check(s.atEnd() && s.follow!!.following) { "premise: following at the newest (the bubble)" }
            s.events = s.events.dropLast(1).drop(drop) + TranscriptEvent(seq = 602, kind = "user", text = "queued words", ts = T0 + 602, at = 16_020L)
            if (drop > 0) s.start += 400_000L
            val gaps = (1..40).map { mainClock.advanceTimeByFrame(); s.gap() }
            val following = s.follow!!.following
            frames(60)
            out = Trace(gaps, listOf(following), s.atEnd() && s.follow!!.following, s.pages())
        }
        return out!!
    }

    @Test
    fun `attack 3 - a queued message delivered as 150 rows go from the top - a following reader stays at the end, no page asked`() {
        val control = queuedDelivered(0)
        val t = queuedDelivered(150)
        val ok = t.gaps.none { it == null } && t.worst() <= control.worst().coerceIn(0, 1_000_000) + 10 &&
            t.following.all { it } && t.endsFollowing && t.pages == (0 to 0)
        assertTrue(
            ok,
            "delivered as 150 rows go: gap per frame ${t.gaps} (delivered alone: ${control.gaps}); following ${t.following}; " +
                "at the end and following after ${t.endsFollowing}; pages asked (above, below) ${t.pages}",
        )
    }

    /**
     * Following at the tail (rows 1001-1300), the ruler asks for row [target]: the window is read afresh as [far]
     * (detached: a page below exists) and the reveal set, in one change ([together]) or a frame after the window.
     * With [jump], "Jump to latest" then reads the tail afresh and lands as SessionView's pill does.
     */
    private fun revealThenJump(target: Int, far: IntRange, together: Boolean, jump: Boolean): String? {
        val problems = mutableListOf<String>()
        runComposeUiTest {
            val tail = (1001..1300).map { plain(it) }
            val s = Stream(LazyListState(), tail)
            open(s, follow = true)
            frames(120)
            check(s.atEnd() && s.follow!!.following) { "premise: following at the newest" }
            val r = Reveal(at = 10_000L + target * 10L, preview = "row $target", id = 7)
            // The far window is numbered above the tail (HistoryWindow.around): the target row's seq there.
            val targetSeq = s.events.maxOf { it.seq } + 1 + (target - far.first)
            fun land() {
                s.events = renumberedAbove(far.map { plain(it) }, s.events)
                s.start = 100_000L + far.first
                s.detached = 1L
            }
            // The window and its reveal in one change, or the reveal a frame after the window. (A reveal set BEFORE its
            // window lands is not a flow: it resolves against the old window at once, by the nearest row there.)
            land()
            if (!together) frames(1)
            s.reveal = r
            var guard = 0
            while (s.revealed.isEmpty() && s.missed.isEmpty() && guard++ < 600) mainClock.advanceTimeByFrame()
            frames(60)
            val revealPages = s.pages()
            if (s.revealed.size != 1 || s.missed.isNotEmpty() || s.firstSeq() != targetSeq) {
                problems += "the reveal: revealed ${s.revealed}, missed ${s.missed}, first row ${s.firstSeq()} (want $targetSeq, row $target)"
            }
            if (!jump && revealPages != (0 to 0)) problems += "pages asked by the reveal (above, below) $revealPages"
            if (jump) {
                // Only the jump's own asks count here: pages the reveal asked are taken as landed.
                s.load = EarlierLoad.IDLE
                s.later = EarlierLoad.IDLE
                val followingBefore = s.follow!!.following
                if (followingBefore) problems += "premise: still following after the reveal"
                jumpToLatest(s, tail, 1_000_000L)
                val firsts = (1..90).map { mainClock.advanceTimeByFrame(); s.firstSeq() }
                val end = s.atEnd()
                val following = s.follow!!.following
                val pages = s.pages()
                val nextSeq = s.events.maxOf { it.seq } + 1
                s.events = s.events + plain(1301).copy(seq = nextSeq)
                frames(60)
                val next = s.atEnd() && EarlierRows.seqOfKey(s.state.layoutInfo.visibleItemsInfo.lastOrNull { EarlierRows.seqOfKey(it.key) != null }?.key) == nextSeq
                if (!end || !following || pages != revealPages || !next) {
                    problems += "Jump to latest: at the newest $end, following $following, pages asked (above, below) $pages " +
                        "(before it $revealPages), first row per frame ${firsts.distinct().take(8)}, next row followed $next"
                }
            }
        }
        return if (problems.isEmpty()) {
            null
        } else {
            "row $target in $far (${if (together) "window and reveal in one change" else "window first, reveal a frame later"}): " +
                problems.joinToString("; ")
        }
    }

    @Test
    fun `attack 3 - a ruler reveal landing a far window - lands on its row, no page asked`() {
        val misses = listOf(true, false).mapNotNull { revealThenJump(250, 101..400, together = it, jump = false) }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `attack 3 - Jump to latest from a detached window - ends at the newest and follows again, no page asked`() {
        val misses = listOf(true, false).flatMap { together ->
            listOfNotNull(
                // Far back: nothing shared with the tail window.
                revealThenJump(250, 101..400, together, jump = true),
                // The reader's rows are in the tail window too.
                revealThenJump(1020, 851..1150, together, jump = true),
                // The tail window shares rows with the detached one, not the reader's.
                revealThenJump(950, 851..1150, together, jump = true),
            )
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }
}
