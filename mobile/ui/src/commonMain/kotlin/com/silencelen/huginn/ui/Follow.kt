package com.silencelen.huginn.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import com.silencelen.huginn.ui.system.focusMark

/**
 * Whether a conversation is pinned to its newest content — the decision alone,
 * with no Compose in it.
 *
 * Lifted out of [FollowNewest] after the FOURTH bug in this latch, for the same
 * reason [LocalEcho], [TranscriptGroups] and `WatchCycle.finishedSince` were
 * lifted out of their views: while the rule lived inside a composable it could
 * not be tested at all, so every one of those bugs was found by the owner, in a
 * live conversation, one at a time.
 *
 * Each rule below was a failure first:
 *
 *  * **Reaching the tail locks on.** Any route there — a fling, the pill, the
 *    initial jump — arms following.
 *  * **Content arriving measures NOTHING.** Asking "are they at the bottom?" as
 *    content lands asks a question whose answer has already changed: the new rows
 *    are laid out by then, so a reader who WAS at the tail measures as scrolled
 *    away and following silently stops. That is why [arrived] has no geometry in
 *    its signature to be tempted by.
 *  * **Only the reader's own input unlatches.** A programmatic scroll is not an
 *    input, so the follower can never mistake its own scrolling for the reader
 *    leaving.
 *  * **An input that goes nowhere is not leaving.** Ending still at the tail
 *    re-arms at once — a tap that does not move, or a wheel tick at the bottom.
 *  * **Following holds through a re-measure, not only through new content.**
 *    See [relaid].
 *  * **A wheel tick that moves nothing is judged by where it found the reader,**
 *    not by a measure taken after the wait for it to start. See [stoodStill].
 */
object Follow {

    /**
     * @param following locked on: every content change scrolls to the newest.
     * @param unseen something new arrived while the reader was away — the pill.
     * @param atTail the list as last measured: is the end of the content on
     *   screen? Recorded by [settled] on every change, so [away] can be read
     *   without asking the list again.
     * @param passed following, and the end has been off the screen for a while
     *   all the same: under a card they have opened near it, or a page up with
     *   the keyboard. No bar that comes and hides more takes them from there
     *   ([relaid]), only the next words do, so the pill is their way back too.
     * @param open a row is open to be written in ([Written]), and its buttons are
     *   on screen, or some of them.
     */
    data class State(
        val following: Boolean = true, val unseen: Boolean = false, val atTail: Boolean = true, val passed: Boolean = false,
        val open: Boolean = false,
    ) {
        /**
         * Scrolled off the tail: the reader left AND the bottom is out of view —
         * the "Back to bottom" pill; or it is out of view for whoever follows, and
         * not for a moment only ([passed]). Both halves on purpose. The latch alone
         * flips off at the first wheel tick, before the list has moved, so a
         * reader wheeling down AT the bottom would see the pill flash on every
         * tick; the geometry alone goes off-tail for a frame whenever rows land
         * below a following reader, who is about to be scrolled to them.
         *
         * Never where a row that is open for writing has its buttons: it would float over them.
         */
        val away: Boolean get() = !open && (passed || !following && !atTail)
    }

    /**
     * A row that is open to be written in, a message that waits its turn: its [place] in the list, its [key] there,
     * whether the keyboard is in it [now], and how many messages they have [sent] after it.
     *
     * @param seen is told at every measure how high the list is, and whether the edge under it has come up over it: the
     *   row then sees to it that what they need of it is in view still. Only the list knows of that edge, as the line that
     *   says what the session does lies over its end. Whoever has scrolled away and does not write in it stays where they are.
     *
     * It stays right where they have it, until they close it or go on to another. What waits comes last, so nearly
     * everything new goes in above it: followed to the end, the first of several was taken out of sight, and not
     * followed, all of them went down under the edge.
     *
     * ⚠ NEARLY. A window that was open when they sent it has whatever it reads from then on below it, and a chat's
     * running answer is there too: no row under it says that they have gone on, only a message of their own does.
     */
    data class Written(val place: Int, val key: Any, val now: Boolean, val sent: Int = 0, val seen: (Int, Boolean) -> Unit = { _, _ -> })

    /**
     * The reader took the list: a finger on it, or a wheel/trackpad tick.
     *
     * Unconditional, and judged afterwards by [settled] rather than here, because
     * where an input LEAVES the reader is not knowable at the moment it arrives —
     * the list has not moved yet.
     */
    fun tookControl(s: State): State = s.copy(following = false)

    /**
     * The scroll they started has stopped. Still at the tail means they never
     * really left, so following re-arms and the pill goes with it.
     */
    fun settled(s: State, atTail: Boolean): State =
        if (atTail) State(following = true, unseen = false, atTail = true) else s.copy(atTail = false)

    /**
     * A wheel tick that never started a scroll — a wheel-down at the very bottom —
     * moved nothing, so the reader is exactly where the tick found them: [wasAtTail]
     * is that, measured as it arrived. At the tail, following re-arms (and the
     * caller catches up with whatever landed meanwhile); anywhere else nothing
     * changes.
     *
     * ⚠ THE STREAMING TICK. The settle used to measure only after the start window
     * ran out, and while an answer streams the last row grows through that window.
     * More than the tail's slack of new text, and a reader who had moved nothing
     * measured as scrolled away: following stopped under them and the pill came up.
     */
    fun stoodStill(s: State, wasAtTail: Boolean): State =
        if (wasAtTail) State(following = true, unseen = false, atTail = s.atTail) else s

    /**
     * Content changed: while following this stays following and the caller
     * scrolls; while not, it only records that there is something new below.
     *
     * @param grew a genuinely new ROW, as against text growing into the one that
     *   is already at the bottom — a stream of tokens is not "new messages".
     * @param prepended the rows that arrived landed at the TOP: an earlier page
     *   of history the reader asked for. That is neither news below the fold nor
     *   a reason to move: the state is left exactly as it was, and
     *   [scrollsOnArrival] says no. ⚠ BUG 6 (2026-10-23): "Load earlier
     *   messages" raised the count, the count read as new content, and a reader
     *   at the top got a "New messages" pill for pages above them.
     *
     *   Following is NOT ended by a prepend. The only reader who is following
     *   when history lands is one whose whole transcript fitted the screen, and
     *   the list keeps them at its end (it fills the viewport from the bottom
     *   when the content overflows) — so they are still at the tail, and the
     *   next real message should still come to them rather than raise a pill.
     */
    fun arrived(s: State, grew: Boolean, prepended: Boolean = false): State = when {
        prepended -> s
        !s.following && grew -> s.copy(unseen = true)
        else -> s
    }

    /**
     * Whether the caller scrolls to the newest after [arrived]: while following,
     * and never for a prepend — the rows that landed are above the reader, and
     * the bottom of the list is not where they asked to go.
     */
    fun scrollsOnArrival(s: State, prepended: Boolean): Boolean = s.following && !prepended

    /**
     * Whether the list's `prepends` moving from [before] to [now] is history that
     * landed above the reader. For a window's start in bytes (a [Long]) only a move
     * BACK is: the tail poll that takes a followed window past its ceiling drops its
     * oldest rows and moves the start FORWARD in the same update that brings the
     * newest rows, and reading that as history left a following reader under the
     * fold, with no scroll and no pill. Any other value counts every change.
     */
    fun prepended(before: Any?, now: Any?): Boolean = when {
        before is Long && now is Long -> now < before
        before is Long || now is Long -> false
        else -> before != now
    }

    /**
     * A row the reader could see, by its list key: where it stood and how many
     * items were below it. What arrived since is read off THIS row (rows by
     * identity), never off the window's start in bytes: a page above and the
     * tail's new rows can land in one frame, and the net move of the start then
     * says only "history", hiding the news under the fold.
     */
    data class Anchor(val key: Any, val index: Int, val after: Int)

    /** The first row on screen as an [Anchor], or null for an empty list. */
    fun anchorOf(visible: List<Pair<Any, Int>>, total: Int): Anchor? =
        visible.firstOrNull()?.let { (key, index) -> Anchor(key, index, total - 1 - index) }

    /**
     * What arrived around [a] since it was taken: (rows above it, rows below it),
     * from where its key stands now among the [visible] rows (key, index) of a
     * list of [total] items. Null when it is no longer on screen: the caller
     * cannot tell, and falls back to the start (see [prepended]).
     */
    fun arrivedAround(a: Anchor, visible: List<Pair<Any, Int>>, total: Int): Pair<Boolean, Boolean>? {
        val index = visible.firstOrNull { it.first == a.key }?.second ?: return null
        return (index > a.index) to (total - 1 - index > a.after)
    }

    /**
     * The list as measured, with where it is scrolled to taken out: the
     * viewport, and how tall each row on screen came out, by its key. [end] is
     * the room kept below the last row (the list's after-content padding): the
     * status line's, which exists only while the line shows (F5d).
     */
    data class Shape(val width: Int, val height: Int, val rows: Map<Any, Int>, val end: Int = 0) {
        /**
         * The room at the end counts as the viewport does (F5d, 12-06: "margin only
         * while it shows"): the status line coming takes its height from the end of
         * the list as a bar arriving under it does, and the last line went under it.
         */
        internal fun viewportDiffers(o: Shape) = width != o.width || height != o.height || end != o.end

        /** What there is for the rows to be seen in. */
        internal val room: Int get() = height - end
    }

    /**
     * The list was measured again: whether to put the reader back on the newest.
     *
     * ⚠ THE BUG (owner, 2026-10-23): "when a user opens a conversation they chat
     * correctly starts from the bottom (newest at bottom), but then the status
     * and chat suggestion bars load in causing the user to have to scroll a bit
     * down to lock it in to the bottom." The jump to the newest ran when content
     * changed and at no other time. A strip that arrives under the list a moment
     * later (the work strip, the suggestions, a composer growing a line) takes
     * its height out of the viewport, the list keeps its top where it was, and
     * the newest rows end up underneath — while nothing has scrolled and the
     * latch still says following.
     *
     * So a re-measure scrolls too, while [State.following] and only when there
     * is further to go. And only for a change NO SCROLL CAN MAKE: a scroll
     * changes which rows are on screen, never the viewport and never how tall a
     * row is, so a scroll in progress is never itself mistaken for a re-measure.
     *
     * A row that changes height counts only while [settling] — content arrived,
     * or the conversation opened, a moment ago, so this is that content still
     * laying out (an image decoding, a block measured late). Any later change
     * in a row is somebody opening or closing a card, and putting them at the
     * bottom of what they just opened is not following, it is losing their
     * place. The viewport counts at any time: the bars come when they come.
     *
     * But only for a reader who had the newest on screen before the viewport changed
     * ([atNewest]). Somebody who has opened the last card, or paged up with the
     * keyboard, is following still, as neither of that is a scroll of theirs: a bar
     * that came or went put them at the bottom of what they were reading.
     */
    fun relaid(s: State, before: Shape, after: Shape, canScrollFurther: Boolean, settling: Boolean, atNewest: Boolean = true): Boolean {
        if (!s.following || !canScrollFurther) return false
        if (atNewest && before.viewportDiffers(after)) return true
        return settling && before.rowsDiffer(after)
    }

    /**
     * Whether the newest is on screen for [relaid], from whether it was before ([was]) and is in this measure
     * ([inView]). A viewport that got smaller has put it out of view itself, and it takes a frame to get back
     * there: so while only the viewport changes, what was goes on.
     */
    fun atNewest(was: Boolean, inView: Boolean, before: Shape, after: Shape): Boolean =
        if (before.viewportDiffers(after) && (before.width != after.width || !before.rowsDiffer(after))) was else inView

    /**
     * A row came out higher than it was, and not because all of them are in another width. When nothing is arriving,
     * that is a card somebody opens. An empty row that gets its first words was opened by nobody.
     *
     * ⚠ IT OPENS SLOWLY AT FIRST, and until it is a line or two higher the end counts as on screen still. With a bar
     * moving under the list at the same time every frame went back to that end, and the head of the card up and out
     * of sight.
     */
    fun opens(before: Shape, after: Shape): Boolean =
        before.width == after.width && before.rows.any { (key, height) -> height > 0 && (after.rows[key] ?: height) > height }

    /** What there was already is not as high as it was. */
    fun grown(before: Shape, after: Shape): Boolean = before.rowsDiffer(after)

    /** A row that both have came out in another height. */
    private fun Shape.rowsDiffer(o: Shape) = rows.any { (key, height) -> o.rows[key].let { it != null && it != height } }
}

/**
 * Keeps a conversation pinned to its newest content, and reports when there is
 * something new below the fold. The rules are [Follow]; this is the wiring.
 *
 * BOTH CLIENTS FOLLOW WITH THIS ONE. It began as the phone's `AutoScrollToNewest`,
 * moved here for the desktop, and the phone kept its own copy until 2026-10-23 —
 * when that copy missed the fix for bars arriving under the list (see
 * [Follow.relaid]) and was deleted. A chat that renders the real transcript
 * grows thinking blocks and tool cards mid-turn, and a view that jumps to the
 * tail on every one of those cannot be read while a run is live, on either.
 *
 * @param key re-arms the initial jump when the conversation changes.
 * @param scrolls the reader's own scroll input, counted by [onScrollInput] on the
 *   list. A caller that leaves this out gets a latch that only a FINGER can
 *   break, which is correct on the phone and silently wrong anywhere there is a
 *   mouse: a wheel emits no [DragInteraction], so the reader scrolls up to read
 *   something, the next token yanks them back to the tail, and it never stops.
 * @param scrollbar the interaction source of a scrollbar over the list, when
 *   there is one. Dragging its thumb moves the list without a single event the
 *   list sees, so without this a reader who scrolled up by the thumb was still
 *   "following" — and the next token, or a strip arriving under the list, put
 *   them back at the tail. Its drags count exactly as the list's own do.
 * @param prepends changes when rows were added at the TOP — the page's
 *   `windowStart`, which only moves when an earlier page lands. A growth that
 *   arrives with a change here is history, not news: see [Follow.arrived]'s
 *   `prepended`. Leave it null for a list that never pages backwards. Only a
 *   move BACK counts for a byte start: see [Follow.prepended].
 * @param appends changes when a page landed BELOW a window that does not reach
 *   the tail (its end): rows the reader asked for by scrolling down, not news,
 *   so they neither scroll the list nor raise the pill.
 * @param writing the row that is open to be written in. For as long as any of it is
 *   on screen the list stays with it, and not with the newest ([Follow.Written]).
 *   Only another message of theirs after it says that they have gone on, unless
 *   the keyboard is in it. Once it is closed, whoever follows is at the newest again.
 * @param stays the conversation is back as its reader left it, further up than its newest, and the list with it: it
 *   opens where it stands. Read as it opens, and for that one time: a caller says it only with a list that is back too.
 * @param reading which line is at the top, for whoever is not at the newest when every row gets another height. The list has it too ([keepsReading]).
 * @param above so many rows stand over [writing] that its place does not count.
 * @return the latch's state: [Follow.State.away] and [Follow.State.unseen] are
 *   what the pill reads.
 */
@Composable
fun FollowNewest(
    listState: LazyListState,
    itemCount: Int,
    revision: Any?,
    key: Any?,
    scrolls: State<Int> = remember { mutableStateOf(0) },
    scrollbar: InteractionSource? = null,
    prepends: Any? = null,
    appends: Any? = null,
    writing: Follow.Written? = null,
    stays: Boolean = false,
    reading: Reading = remember(key) { Reading(listState) },
    above: Int = 0,
): Follow.State {
    @Suppress("NAME_SHADOWING") val writing = if (above == 0) writing else writing?.run { copy(place = place + above) }
    var opened by remember(key) { mutableStateOf(false) }
    var state by remember(key) { mutableStateOf(Follow.State()) }
    var lastCount by remember(key) { mutableStateOf(0) }
    var lastPrepends by remember(key) { mutableStateOf(prepends) }
    var lastAppends by remember(key) { mutableStateOf(appends) }
    // Content arrived (or the conversation opened) within SETTLE_MS: a row that
    // changes height now is that content still laying out. See Follow.relaid.
    var settling by remember(key) { mutableStateOf(true) }
    // The newest was on screen before the last change of the viewport. See Follow.atNewest.
    var atNewest by remember(key) { mutableStateOf(true) }
    // A picture came in within the last LANDED_FRAMES, or that there is none: a row that changes height now is that one's.
    var landed by remember(key) { mutableStateOf(false) }
    val pictures = LocalAttachmentImages.current
    // Counts the measures in which a card somebody opens has grown, until it has stood still for OPENING_MS.
    val opening = remember(key) { MutableStateFlow(0) }
    fun there() { atNewest = true; opening.value = 0 }
    val count by rememberUpdatedState(itemCount)
    val written by rememberUpdatedState(writing)
    val open by remember(key, listState) { derivedStateOf { listState.layoutInfo.offsetOf(written) != null } }
    val ends = with(LocalDensity.current) { WRITTEN_ENDS.roundToPx() }
    val buttons by remember(key, listState, ends) { derivedStateOf { listState.layoutInfo.shows(written, ends) } }
    // ⚠ BEFORE THE LIST IS MEASURED with what has just arrived, so that the row is not seen to jump and come back: a
    // running answer grows by a line every second.
    val arrival = remember(key) { arrayOf<Any?>(null) }
    // How many of their messages came after that one when something last arrived.
    var sent by remember(key, writing?.key) { mutableStateOf(writing?.sent ?: 0) }
    SideEffect {
        val now = listOf(itemCount, revision, prepends, appends)
        val new = arrival[0] != now
        arrival[0] = now
        // Whoever scrolls it has it where they want it.
        if (new && writing != null && !listState.isScrollInProgress) listState.layoutInfo.offsetOf(writing)?.let { listState.requestScrollToItem(writing.place, -it) }
    }
    // A row on screen as of the last arrival handled or the last scroll that came
    // to rest: what lands next is told apart by it (Follow.arrivedAround).
    var anchor by remember(key) { mutableStateOf<Follow.Anchor?>(null) }
    fun anchorNow(): Follow.Anchor? = listState.layoutInfo.let { info ->
        Follow.anchorOf(info.visibleItemsInfo.map { it.key to it.index }, info.totalItemsCount)
    }

    LaunchedEffect(key, listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { moving -> if (!moving) anchor = anchorNow() }
    }

    LaunchedEffect(key, listState, scrollbar) {
        listOfNotNull(listState.interactionSource, scrollbar).map { it.interactions }.merge().collect { i ->
            when (i) {
                is DragInteraction.Start -> state = Follow.tookControl(state)
                is DragInteraction.Stop, is DragInteraction.Cancel ->
                    state = Follow.settled(state, listState.isAtTail())
                else -> Unit
            }
        }
    }

    // The wheel's drag-start and drag-stop, neither of which the wheel has: it
    // emits no DragInteraction at all, so the latch above is armed-only on a
    // mouse and a live conversation cannot be read — scroll up and the next token
    // puts you back at the tail, every time.
    LaunchedEffect(key, listState, scrolls) {
        snapshotFlow { scrolls.value }.collectLatest { n ->
            if (n == 0) return@collectLatest
            // Where the tick found them, before anything below can grow the list:
            // a tick that turns out to move nothing is judged by this (stoodStill).
            val wasAtTail = state.following || listState.isAtTail()
            state = Follow.tookControl(state)
            // Where that tick left them is only knowable once it has been
            // applied, and the wheel's scroll is both deferred by a frame and
            // animated — measuring on the event itself would measure the position
            // they are in the middle of leaving and re-arm immediately. Waiting
            // for the scroll to stop is the wheel's DragInteraction.Stop.
            //
            // The start window is for the tick that moves nothing at all, a
            // wheel-down at the very bottom: no scroll ever begins, and without a
            // cap the settle would never run and a reader sitting AT the tail
            // would be left unlatched, watching a conversation stop following.
            val started = withTimeoutOrNull(SCROLL_START_MS) {
                snapshotFlow { listState.isScrollInProgress }.first { it }
            }
            if (started == null) {
                state = Follow.stoodStill(state, wasAtTail)
                // Re-armed: catch up with whatever landed while unlatched, which no
                // arrival scrolled to. Out of any layout pass first, as below.
                if (state.following && listState.canScrollForward && !open) {
                    withFrameNanos { }
                    try {
                        listState.scrollToNewest(count, animate = false)
                        there()
                    } catch (e: CancellationException) {
                        // Another scroll took the list; that is not this collector ending.
                        currentCoroutineContext().ensureActive()
                    }
                }
                return@collectLatest
            }
            snapshotFlow { listState.isScrollInProgress }.first { !it }
            state = Follow.settled(state, listState.isAtTail())
        }
    }

    LaunchedEffect(key, listState) {
        snapshotFlow { listState.isAtTail() }.collect { at ->
            // ⚠ BOTH KNOW IT. A keyboard that goes away can bring the newest back into view of somebody who had gone
            // up a little: they follow again, and it takes them along when it comes back.
            if (at && !state.following) atNewest = true
            state = Follow.settled(state, at)
        }
    }

    // ⚠ THE BARS THAT ARRIVE AFTER THE JUMP (owner, 2026-10-23). Every measure,
    // compared with the one before, through Follow.relaid — which is where the
    // reasons live. `collect`, not `collectLatest`: the scroll below re-measures
    // the list, and a collector that cancelled itself on its own re-measure would
    // stop halfway down.
    LaunchedEffect(key, listState) {
        var before: Follow.Shape? = null
        // The first row on screen and where it was, and where the one somebody writes in was.
        var top: Pair<Any, Int>? = null
        var at: Int? = null
        // With whether the newest is in view: a scroll that changes no more than that is told of too.
        snapshotFlow { listState.layoutInfo.run { shape() to newestInView() } }.collect { (after, inView) ->
            val prev = before
            before = after
            val row = written
            val was = at.takeIf { listState.layoutInfo.top() == top }
            top = listState.layoutInfo.top()
            at = listState.layoutInfo.offsetOf(row)
            // ⚠ A PICTURE THAT IS LATE BRINGS BACK ONLY WHO HAD THE NEWEST ON SCREEN. Paging up with the keyboard
            // passes older ones, each of which comes in as it is reached.
            val arriving = settling || landed && atNewest
            if (prev != null && !arriving && Follow.opens(prev, after)) opening.value++
            atNewest = when {
                prev == null -> inView
                // Its reader is at its head. Where that leaves the newest is asked once it is open.
                opening.value > 0 -> false
                // The rows have grown under somebody at the newest, who is taken back there a frame from now. The next size of the text, or the next
                // picture, may come before that: they are at the newest for it.
                landed && state.following && atNewest && Follow.grown(prev, after) -> true
                else -> Follow.atNewest(atNewest, inView, prev, after)
            }
            row?.seen?.invoke(after.height, prev != null && after.room < prev.room && (row.now || state.following))
            if (prev == null || !opened) return@collect
            val here = at
            if (row != null && here != null) {
                // Something above it is only now as high as it is: nobody has scrolled, and it has gone down for that.
                if (was == null || here <= was || !settling && !landed) return@collect
                withFrameNanos { }
                if (!listState.isScrollInProgress && listState.layoutInfo.offsetOf(row) == here) { listState.requestScrollToItem(row.place, -was); at = was }
                return@collect
            }
            if (!Follow.relaid(state, prev, after, listState.canScrollForward, arriving, atNewest)) return@collect
            // ⚠ OUT OF THE LAYOUT PASS FIRST. A LazyColumn sends its snapshot
            // notifications while it places its children, so this can resume
            // inside the very pass that measured `after` — and a scroll from there
            // is a re-entrant measure, which Compose refuses with an exception.
            // The next frame is outside it; whatever moved meanwhile is re-asked.
            withFrameNanos { }
            if (!state.following || !listState.canScrollForward || open) return@collect
            val now = listState.layoutInfo
            // It is there already, and what else there is to scroll to is an empty row. Or a card was opened
            // meanwhile: the next measure tells of that.
            if (now.newestIsWhole(count) || !arriving && Follow.opens(after, now.shape())) return@collect
            try {
                listState.scrollToNewest(count, animate = false)
                there()
            } catch (e: CancellationException) {
                // A scroll that started meanwhile (the reader's, or the arrival
                // effect's) took the list: that is not this collector ending.
                currentCoroutineContext().ensureActive()
            }
        }
    }

    // ⚠ THE TEXT SIZE CHANGES EVERY ROW AT ONCE, and nobody has opened a card: whoever had the newest on screen stays there, and whoever reads
    // further up keeps their line. Before the rows are measured with it, as they are still where they were then.
    val text = LocalDensity.current.run { density * fontScale }
    var textWas by remember(key) { mutableStateOf(text) }
    SideEffect {
        reading.atNewest = { state.following && atNewest }
        reading.onKept = { state = Follow.tookControl(state).copy(atTail = false); atNewest = false }
        reading.before(scale = text)
        // Here as well as in the effect below: that one can come before this, and also after the rows were measured and compared, when each of them
        // had counted as a card somebody opens.
        if (text != textWas) landed = true
    }
    LaunchedEffect(key, text) {
        // Even when it is back at the size it was, before this had its turn: that is one more change of every row.
        if (text == textWas && !landed) return@LaunchedEffect
        textWas = text
        landed = true
        withFrameNanos { }
        reading.after()
        repeat(LANDED_FRAMES - 1) { withFrameNanos { } }
        landed = false
    }

    LaunchedEffect(key, pictures) {
        pictures?.landed?.drop(1)?.collectLatest {
            landed = true
            repeat(LANDED_FRAMES) { withFrameNanos { } }
            landed = false
        }
    }

    LaunchedEffect(key, listState) {
        opening.collectLatest {
            if (it == 0) return@collectLatest
            delay(OPENING_MS)
            atNewest = listState.layoutInfo.newestInView()
            opening.value = 0
        }
    }

    // `prepends` is a key too, so a change there is consumed by THIS run and can
    // never be left over to misread the next real arrival as history.
    LaunchedEffect(key, itemCount, revision, prepends, appends) {
        val before = anchor
        // The frame that lays this arrival out, so the anchor's row stands where it now is.
        if (before != null && opened && itemCount != lastCount) withFrameNanos { }
        val around = before?.let { a ->
            val info = listState.layoutInfo
            Follow.arrivedAround(a, info.visibleItemsInfo.map { it.key to it.index }, info.totalItemsCount)
        }
        // History above the reader, by the rows themselves: rows came in above the
        // anchor and none below it. A page the reader asked for below a detached
        // window (`appends`) is theirs too. Without an anchor on screen, the start.
        val prepended = appends != lastAppends ||
            (around?.let { (above, below) -> above && !below } ?: Follow.prepended(lastPrepends, prepends))
        lastPrepends = prepends
        lastAppends = appends
        if (itemCount <= 0) return@LaunchedEffect
        settling = true
        try {
            if (!opened && stays) {
                opened = true
                lastCount = itemCount
                // ⚠ THEY DO NOT FOLLOW, WHATEVER THE LIST SAYS OF ITSELF NOW. Before it is measured with these rows it has
                // none, and one without rows is at its end: they followed, and after one drawing they were at the newest.
                state = Follow.tookControl(state).copy(atTail = false)
                atNewest = false
                // Once it is measured it may be asked: unfolded, or with a bar less under it, the end can be in view.
                snapshotFlow { listState.layoutInfo.visibleItemsInfo.isNotEmpty() }.first { it }
                state = Follow.settled(state, listState.isAtTail())
                atNewest = state.following
            } else if (!opened) {
                listState.scrollToNewest(itemCount, animate = false)
                opened = true
                there()
                lastCount = itemCount
            } else {
                val grew = itemCount > lastCount
                lastCount = itemCount
                state = Follow.arrived(state, grew, prepended)
                val goneOn = writing != null && !writing.now && writing.sent > sent
                if (writing != null) sent = writing.sent
                if (Follow.scrollsOnArrival(state, prepended) && (!open || goneOn)) {
                    // Animate a genuinely new row; jump for a growing one, where an
                    // animation restarted on every token would never finish.
                    listState.scrollToNewest(itemCount, animate = grew)
                    there()
                }
            }
        } catch (e: CancellationException) {
            // Another scroll took the list (the reader's, or the re-measure
            // collector's); this arrival still has its settling time to run out.
            currentCoroutineContext().ensureActive()
        }
        if (!listState.isScrollInProgress) anchor = anchorNow()
        // Restarted by the next arrival, which is what keeps a live answer
        // settling for as long as it is still arriving.
        delay(SETTLE_MS)
        settling = false
    }

    // ⚠ NOTHING ARRIVES WHEN THAT ROW IS CLOSED, and what came in while it was open went past whoever follows: they were
    // left where it had been, and never saw that a change was refused, as that is said at the end.
    var wrote by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, writing == null) {
        if (writing != null) { wrote = true; return@LaunchedEffect }
        if (!wrote) return@LaunchedEffect
        wrote = false
        withFrameNanos { }
        if (!state.following || !listState.canScrollForward) return@LaunchedEffect
        try {
            listState.scrollToNewest(count, animate = true)
            there()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
        }
    }

    // Not for a moment only: what has just come in puts it off the screen for a frame, and is scrolled to. A scroll on
    // its way may end there too: that puts it off, and takes nothing away that is shown.
    var passed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, listState) {
        snapshotFlow {
            when {
                !state.following || !listState.canScrollForward || listState.layoutInfo.endsInView(count) -> false
                listState.isScrollInProgress -> null
                else -> true
            }
        }.collectLatest { out ->
            if (out == true) delay(PASSED_MS)
            if (out != null) passed = out
        }
    }

    // Nor does the pill say that something is new where it would lie over those buttons.
    return state.copy(unseen = state.unseen && !buttons, passed = passed && state.following, open = buttons)
}

/** How long a wheel tick is given to actually start scrolling before it counts as one that moved nothing. */
private const val SCROLL_START_MS: Long = 120

/**
 * How long after content arrives a row changing height is still that content
 * laying out (an image decoding, a block measured late) rather than the reader
 * opening or closing a card. See [Follow.relaid].
 */
private const val SETTLE_MS: Long = 1_500

/**
 * For how many frames after a picture came in a row changing height is that one's: it is drawn with the next one or
 * the one after. In frames, not in time, as a busy phone can take long over each and one in a pocket has none.
 */
private const val LANDED_FRAMES = 8

/** The newest has been off the screen of somebody who follows for this long: they are not about to be scrolled to it. */
private const val PASSED_MS: Long = 500

/** A card that has not grown for this long is open. It opens in a third of a second, a few pixels to a frame at both ends. */
private const val OPENING_MS: Long = 200

/** Content padding and sub-pixel rounding: that many pixels short of the end is the end. */
private const val TAIL_SLACK = 48

/** This measure's [Follow.Shape]: the viewport, each row on screen by key, and the room at the end. */
private fun LazyListLayoutInfo.shape(): Follow.Shape =
    Follow.Shape(viewportSize.width, viewportSize.height, visibleItemsInfo.associate { it.key to it.size }, afterContentPadding)

/** Where that row is, counted from the list's own upper edge. Null: none of it is on screen. */
private fun LazyListLayoutInfo.offsetOf(row: Follow.Written?): Int? = if (row == null) null else visibleItemsInfo.firstOrNull { it.key == row.key }?.offset

/** Whether any of the last [ends] pixels of that row can be seen. */
private fun LazyListLayoutInfo.shows(row: Follow.Written?, ends: Int): Boolean {
    val it = visibleItemsInfo.firstOrNull { it.key == row?.key } ?: return false
    return it.offset + it.size - ends < viewportEndOffset - afterContentPadding
}

/** So much of a row that is open to be written in, from its end up, is its buttons and what is under them. */
private val WRITTEN_ENDS = 64.dp

/** The first row on screen and where it is: whatever comes under it leaves that as it was, and every scroll changes it. */
private fun LazyListLayoutInfo.top(): Pair<Any, Int>? = visibleItemsInfo.firstOrNull()?.let { it.key to it.offset }

/** Whether a card was being opened between the measure [before] and this one: nobody is to be taken from its head. See [Follow.opens]. */
fun LazyListLayoutInfo.cardOpenedSince(before: LazyListLayoutInfo): Boolean = Follow.opens(before.shape(), shape())

/**
 * Counts real scroll input — a wheel detent, a trackpad glide — on the list it
 * decorates, for [FollowNewest]'s `scrolls`.
 *
 * A POINTER event on purpose: it exists only because a device sent one, so no
 * amount of programmatic scrolling can produce one. Any signal derived from the
 * list's own position could not make that promise — content arriving below the
 * fold moves the position too, and mistaking that for the reader leaving is this
 * file's oldest bug.
 */
@Composable
fun Modifier.onScrollInput(onScroll: () -> Unit): Modifier {
    // The gesture loop below is started once and captures whatever it is given;
    // without this it would keep calling the FIRST composition's lambda.
    val scrolled by rememberUpdatedState(onScroll)
    return this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                // Initial, so the report happens whether or not the list goes on
                // to consume the scroll.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Scroll) scrolled()
            }
        }
    }
}

/**
 * True when the end of the content is on screen. Slack absorbs content padding
 * and sub-pixel rounding, so "one pixel short" still counts as the bottom.
 */
internal fun LazyListState.isAtTail(slackPx: Int = TAIL_SLACK): Boolean {
    val info = layoutInfo
    if (info.totalItemsCount == 0) return true
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    if (last.index < info.totalItemsCount - 1) return false
    return last.offset + last.size <= info.viewportEndOffset + slackPx
}

/**
 * Scrolls to the very end of the content. `scrollToItem(last)` alone lands on the
 * TOP of the last item, which hides the newest text whenever that item is taller
 * than the viewport; the trailing [scrollBy] walks the remainder and is clamped
 * by the list, so it cannot overshoot.
 *
 * ⚠ THE REMAINDER IS ASKED OF THE LIST, NOT OF [isAtTail]. Its 48 px of slack is
 * right for judging whether a READER is at the bottom and wrong for landing
 * there: a last row up to 48 px taller than the viewport counted as "at the
 * tail" and kept its last lines below the fold.
 *
 * Public because the pill needs the SAME landing: a bare `animateScrollToItem`
 * there leaves the reader at the top of a long answer and — worse — `isAtTail`
 * stays false, so the latch never re-arms and the pill sticks on screen while the
 * conversation moves on beneath it.
 */
suspend fun LazyListState.scrollToNewest(itemCount: Int, animate: Boolean) {
    if (itemCount <= 0) return
    val last = itemCount - 1
    if (animate) animateScrollToItem(last) else scrollToItem(last)
    if (canScrollForward) scrollBy(1_000_000f)
}

/**
 * Takes the reader of [list] up together with the edge under it, for something that takes height from the list a
 * little at a time. [FollowNewest] gets them back to the newest by itself, but one frame later, and in a glide every
 * frame would show the last line cut.
 *
 * Nothing at all for a reader who does not have the newest on screen, or who scrolls meanwhile.
 *
 * ⚠ AS FAR AS THE EDGE MOVES, NOT TO THE END. A card that is opened meanwhile grows from its head down: with every
 * frame going to the end, its head went up and out of sight.
 */
class NewestInGlide(private val list: LazyListState) {
    // As it is when the glide begins: a card can be opened before its first step.
    private var before = list.layoutInfo.shape()
    private var along = list.layoutInfo.run { totalItemsCount > 0 && newestInView() }
    private var card = false

    /** Right before each step of it, which is of [px] pixels. */
    fun step(px: Int) {
        val now = list.layoutInfo.shape()
        if (Follow.opens(before, now)) card = true
        before = now
        // Only a card that is being opened may put the newest under the edge. Whoever else has it there has gone from
        // it, or something new has just arrived, and that is brought into view as it always is.
        if (list.isScrollInProgress || !card && !list.layoutInfo.newestInView()) along = false
        if (along) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset + px)
    }
}

/**
 * Whether the end of the content is on screen to the last pixel, right above the list's own room under it. An empty row may follow: one that the
 * list has besides the [count] rows of the conversation. Without such a one, what follows is the newest itself, and all of it is under the edge.
 */
private fun LazyListLayoutInfo.newestIsWhole(count: Int): Boolean {
    val last = visibleItemsInfo.lastOrNull() ?: return true
    val end = last.offset + last.size
    val floor = viewportEndOffset - afterContentPadding
    return end <= floor + 1 && (last.index == totalItemsCount - 1 || last.index == totalItemsCount - 2 && totalItemsCount > count && end + mainAxisItemSpacing >= floor)
}

/**
 * Whether the end of the content is on screen, give or take [TAIL_SLACK].
 *
 * ⚠ A LIST THAT ENDS ON AN EMPTY ROW LEAVES THAT OUT AT ITS VERY END (a session's notes on what is queued, which
 * is mostly nothing), and says it can go further. So one item more, that would begin right at the edge, counts
 * as seen.
 */
private fun LazyListLayoutInfo.newestInView(): Boolean {
    val last = visibleItemsInfo.lastOrNull() ?: return true
    val end = last.offset + last.size
    return when (totalItemsCount - 1 - last.index) {
        0 -> end <= viewportEndOffset + TAIL_SLACK
        1 -> end <= viewportEndOffset && end + mainAxisItemSpacing >= viewportEndOffset
        else -> false
    }
}

/**
 * Whether there is nothing to read under the edge, give or take [TAIL_SLACK], also where one more row follows that has
 * nothing in it: a list has it besides the [count] rows of the conversation. What is under the edge can be no more than
 * the last bubble's own margin, for somebody who writes in it.
 */
private fun LazyListLayoutInfo.endsInView(count: Int): Boolean {
    val last = visibleItemsInfo.lastOrNull() ?: return true
    val after = totalItemsCount - 1 - last.index
    // Should the last one on screen be the empty one, the one after it is not.
    return last.offset + last.size <= viewportEndOffset + TAIL_SLACK && (after == 0 || after == 1 && last.size > 0 && totalItemsCount > count)
}

/**
 * The way back to the newest, floating over the bottom of the list — one pill
 * for both apps, chats and sessions.
 *
 * It reads "Back to bottom" while the reader is [away] (scrolled off the tail)
 * and "New messages" once something arrived below them ([unseen]), and shows
 * nothing while they are following and see it. Without the first the reader cannot tell
 * "nothing new" from "not following"; without the second a deliberate scroll
 * up to re-read looked like the app had stopped.
 *
 * FLOATING, in a [BoxScope] over the list, not a row in the column under it: a
 * row took its height out of the viewport when it appeared, which moved the
 * very rows the reader was looking at. Lands with [scrollToNewest] — the same
 * landing the follower uses, or the latch never re-arms and the pill sticks.
 *
 * A routine pill, not the one filled button on the screen (that is Send):
 * tier 4 with a hairline, the house arrow, label type.
 */
@Composable
fun BoxScope.BackToBottomPill(
    away: Boolean,
    unseen: Boolean,
    modifier: Modifier = Modifier,
    detached: Boolean = false,
    onClick: () -> Unit,
) {
    AnimatedVisibility(
        visible = away || unseen || detached,
        modifier = modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
        // BRAND.md section 6: arrivals cubic-bezier(0.2, 0, 0, 1), departures
        // ease-in, both inside the 150–400 ms band, no overshoot.
        enter = fadeIn(tween(PILL_IN_MS, easing = ARRIVE)) + slideInVertically(tween(PILL_IN_MS, easing = ARRIVE)) { it / 2 },
        exit = fadeOut(tween(PILL_OUT_MS, easing = DEPART)) + slideOutVertically(tween(PILL_OUT_MS, easing = DEPART)) { it / 2 },
    ) {
        // The label is frozen while the pill animates out: a click clears `unseen`
        // and `away` in the same frame, and a "New messages" pill must not flip to
        // "Back to bottom" for its 150 ms exit. A plain holder, not state — the
        // exit frames recompose anyway, and only a visible pill may rewrite it.
        val label = when {
            unseen -> NEW_MESSAGES
            detached -> JUMP_TO_LATEST
            else -> BACK_TO_BOTTOM
        }
        val shown = remember { arrayOf(label) }
        if (away || unseen || detached) shown[0] = label
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = CircleShape,
            border = BorderStroke(1.dp, LocalHuginnColors.current.outlineHairline),
            modifier = Modifier.clip(CircleShape).focusMark(CircleShape).clickable(role = Role.Button, onClick = onClick).testTag(BACK_TO_BOTTOM_TAG),
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.ArrowDownward,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    shown[0],
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** The pill's testTag and its two readings, for the shells' tests. */
const val BACK_TO_BOTTOM_TAG: String = "backToBottom"
const val BACK_TO_BOTTOM: String = "Back to bottom"
const val NEW_MESSAGES: String = "New messages"

/**
 * The pill while the window no longer reaches the live tail (D3b: a ruler jump far
 * back, or history read past the window's ceiling): shown even at the window's
 * own bottom, and the tap reads the tail afresh before landing there.
 */
const val JUMP_TO_LATEST: String = "Jump to latest"

private const val PILL_IN_MS = 200
private const val PILL_OUT_MS = 150
private val ARRIVE = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val DEPART = CubicBezierEasing(0.4f, 0f, 1f, 1f)
