package com.silencelen.huginn.desktop.ui.common

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp

/**
 * The bar that says how much more there is — and lets a mouse go and get it.
 *
 * THERE WAS NOT ONE IN THE WHOLE DESKTOP APP. Settings, Status, Devices, Rounds,
 * both list panes and both transcripts were bare `verticalScroll`/`LazyColumn`,
 * which on a phone is right and on a desk is a pane with no position, no extent,
 * no drag — and, on the two panes where content routinely runs off the bottom, no
 * signal that there is anything below at all. Compose Desktop ships the control;
 * this is one call site per pane rather than eleven hand-placed ones.
 *
 * It does NOT change scroll behaviour. The adapter reads the same state the
 * content is already scrolled by, so the wheel, the keyboard, the follow-the-tail
 * effects and every `animateScrollToItem` in the app keep working exactly as they
 * did — the bar is a second way to drive the same number, never a second number.
 */
@Composable
fun BoxScope.PaneScrollbar(state: ScrollState) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        style = deskScrollbar(),
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
    )
}

/**
 * The same bar, over a lazy list.
 *
 * @param interactionSource where the thumb's drags are reported. A transcript
 *   hands its follow latch the same one (`FollowNewest(scrollbar = …)`): the
 *   list itself sees nothing when the thumb moves it, and a reader who dragged
 *   the thumb up to read was otherwise still "following".
 */
@Composable
fun BoxScope.PaneScrollbar(
    state: LazyListState,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    modifier: Modifier = Modifier,
) {
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(state),
        style = deskScrollbar(),
        modifier = modifier.align(Alignment.CenterEnd).fillMaxHeight(),
        interactionSource = interactionSource,
    )
}

/** The bar of a list of rows. Where all of them are to be seen a bar draws nothing, and yet it took the pointer from the end of each row. */
@Composable
fun BoxScope.ListScrollbar(state: LazyListState) {
    if (state.canScrollForward || state.canScrollBackward) PaneScrollbar(state)
}

/** The same, over rows that are all composed. */
@Composable
fun BoxScope.ListScrollbar(state: ScrollState) {
    if (state.canScrollForward || state.canScrollBackward) PaneScrollbar(state)
}

/**
 * ⚠ THE DEFAULT SCROLLBAR IS INVISIBLE IN THIS APP. Compose Desktop's default
 * thumb is `Color.Black` at 50% — right on a light desktop, and on this dark
 * theme a slightly-darker smudge on a dark ground. First screenshot of the fix
 * showed the bar present and unreadable, which is a control nobody will find.
 *
 * So the thumb is drawn from the THEME instead: the same `onSurfaceVariant` every
 * other quiet mark in the frame uses, fainter at rest than under the pointer
 * ([com.silencelen.huginn.ui.theme.Faint]). 8dp rather than Material's 12: this rides the inside edge of panes
 * that already have their own gutter.
 */
@Composable
private fun deskScrollbar(): ScrollbarStyle {
    val scheme = MaterialTheme.colorScheme
    return ScrollbarStyle(
        minimalHeight = 24.dp,
        thickness = 8.dp,
        shape = RoundedCornerShape(4.dp),
        hoverDurationMillis = 300,
        unhoverColor = scheme.onSurfaceVariant.copy(alpha = com.silencelen.huginn.ui.theme.Faint.THUMB),
        hoverColor = scheme.onSurfaceVariant.copy(alpha = com.silencelen.huginn.ui.theme.Faint.THUMB_HELD),
    )
}

/**
 * A full-width pane that is actually READ: capped to a measure, LEFT-SNAPPED,
 * scrolled, and with a bar saying how far down it is.
 *
 * `Frame.prose` has existed since the frame did and was applied to EMPTY STATES
 * ONLY — so the one place the app set a reading measure was the place with the
 * least to read. Status, Devices, Rounds and Settings ran to the pane edge:
 * >90 characters a line from about 1000px of window onward, and the Headroom
 * intro set ~135 characters on one line at 1440. The phone had already solved
 * this (`MainActivity` caps Rounds/Status/Settings/Devices at `widthIn(max =
 * 840.dp)`); this is that constant, arrived at from the same direction.
 *
 * ⚠ CAPPED, NOT CENTRED — THE OWNER REPORTED THE CENTRED VERSION: *"the status
 * page is looking much better on mobile and small horizontal windows, it scales
 * well but now i notice that it hits a limit. the limit is a good idea so that we
 * dont have a situation with a really wide monitor and row content being really
 * far apart across the screen. instead of it hitting its limit and staying
 * centered, lets have it stay snapped on the left."*
 *
 * The cap is the right idea and stays. What centring adds is a column that TRACKS
 * THE WINDOW: drag a 1500px window wider and every label slides right, so the eye
 * has to find `host` again after a resize. Left-snapped, the pane grows to the
 * right and nothing the reader is looking at moves. The gutter it leaves at 1500px
 * is one gutter instead of two, which is also the shape the rail and the list pane
 * on the left already commit this frame to.
 *
 * ONE alignment for Status, Devices and Rounds, because it is one pane composable
 * — the cap they share is the cap the owner is describing, and three panes that
 * disagree about which edge they hang from is the drift this file exists to stop.
 *
 * ⚠ CAP BEFORE FILL. The cap is on the OUTSIDE of the `fillMaxWidth`, because
 * `fillMaxWidth` hands down fixed constraints and a `widthIn` inside fixed
 * constraints can only coerce into them. The other order compiles, reads as a
 * capped column, and spans the window — twice in this tree already, which is why
 * `CapBeforeFillTest` now greps for it.
 *
 * @param padding the pane's own inset. Each pane has a different one and always
 *   did; it is passed rather than unified because Settings' 24dp gutter and the
 *   Devices cards' 12dp are two different decisions about two different contents.
 */
@Composable
fun ReadingPane(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(Space.section),
    /**
     * Where the capped column hangs. CENTRED unless a page says otherwise — and
     * only Status does (owner, 10-01: the left-snap "extended to all pages and
     * body elements, no bueno"). See [Frame.statusReading].
     */
    snap: Alignment.Horizontal = Alignment.CenterHorizontally,
    maxWidth: Dp = Frame.reading,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    Box(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll),
            horizontalAlignment = snap,
        ) {
            Column(
                Modifier.widthIn(max = maxWidth).fillMaxWidth().padding(padding),
                content = content,
            )
        }
        PaneScrollbar(scroll)
    }
}

/**
 * One transcript row, held to the conversation's reading measure (D-24).
 *
 * ⚠ ON THE ROW, NOT ON THE LIST. The cap has to be inside the `LazyColumn` for
 * two reasons the pane would lose if it were outside: the scrollbar hangs off
 * the pane's right EDGE (a bar floating 800px in from the window edge is a bar
 * nobody reaches for), and the wheel target stays the whole pane rather than a
 * column in the middle of it. What is capped is the text, which is the thing
 * that was 1840px wide.
 *
 * ⚠ CAP BEFORE FILL. `fillMaxWidth` hands down fixed constraints and a `widthIn`
 * inside them can only coerce into them — `CapBeforeFillTest` greps the tree for
 * the other order.
 *
 * A `Box` rather than a `Column`: the rows decide their own alignment (a user
 * bubble hangs off the right, an answer starts at the left), and this only tells
 * them how much room that alignment applies to.
 */
@Composable
fun TranscriptColumn(content: @Composable () -> Unit) {
    // Centred in the pane (owner, 10-01): the left-snap was the Status page's and
    // only its. The outer Box is the full row, so the scrollbar and the wheel
    // target stay the pane's; the inner one is the capped measure.
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = Frame.transcript).fillMaxWidth()) { content() }
    }
}

/**
 * The same column for what belongs to a conversation and is not in its list: the message box, the cards and suggestions over it, and the lines
 * that come and go. What stands behind it, a ground or a place to drop a file on, comes before this and keeps the whole width.
 *
 * ⚠ ONE COLUMN (2026-12-28). The rows stood in the middle of the pane and everything under them began at its left edge: in a window of a
 * full-HD screen the eye went 270 pixels to the left, from the last line of an answer to the box to answer in.
 *
 * @param lane what the list leaves free at its right edge for the ruler: the middle of the one is the middle of the other then.
 */
fun Modifier.conversationColumn(lane: Dp = 0.dp): Modifier = this
    .fillMaxWidth()
    .padding(start = Space.gutter, end = Space.gutter + lane)
    .wrapContentWidth(Alignment.CenterHorizontally)
    .widthIn(max = Frame.transcript)
    .fillMaxWidth()
