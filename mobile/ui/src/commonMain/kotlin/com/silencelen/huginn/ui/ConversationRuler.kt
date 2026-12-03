package com.silencelen.huginn.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.localTimeFormat
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The ruler beside a conversation's scroll bar (D3b; variant A of the owner's
 * mockup): a tick per message of the person at its place in the WHOLE
 * conversation, from the daemon's index, so the parts not loaded yet are marked
 * too; the rows on screen as a band; the tick nearest above the band brighter.
 *
 * A mouse hovers a tick for its first words and clicks to jump. A finger has no
 * hover, so the whole strip is the target: touch, drag along it with a label
 * following, lift to jump. [onJump] loads the entry and reveals its row
 * ([EarlierPager.loadUntil]).
 *
 * The geometry is [RulerMarks]'; the window's bytes are [start] to [end] (the
 * tail's offset, or where a detached window stops).
 *
 * @param touch the phone's strip: wider, with larger ticks.
 */
@Composable
fun ConversationRuler(
    index: PersonIndex,
    rows: List<TranscriptGroups.Row>,
    lead: Int,
    start: Long,
    end: Long,
    listState: LazyListState,
    touch: Boolean,
    onJump: (PersonMark) -> Unit,
    modifier: Modifier = Modifier,
) {
    val marks = index.messages
    val total = RulerMarks.total(index, end)
    val fractions = remember(marks, total) { marks.map { RulerMarks.fraction(it.at, total) } }
    val anchors = remember(rows, start, end) { RulerMarks.anchors(rows, start, end) }
    val leadNow by rememberUpdatedState(lead)
    val rowCount by rememberUpdatedState(rows.size)
    val span by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            RulerMarks.visibleRows(
                info.visibleItemsInfo.map { Triple(it.index, it.offset, it.size) },
                info.viewportStartOffset, info.viewportEndOffset, leadNow, rowCount,
            )
        }
    }
    val band = span?.let { RulerMarks.band(anchors, it.first, it.second, total) }
    val current = span?.let { RulerMarks.current(marks, RulerMarks.byteAt(anchors, it.first)) } ?: -1
    val jumpNow by rememberUpdatedState(onJump)
    // The gesture below runs once for the strip's life. A working session's tail
    // moves [end] on every poll (new fractions) and an index brings new marks;
    // restarting the gesture on those cancelled a drag half-way, so its lift did
    // nothing and its label stayed up. It reads them as they are now instead.
    val marksNow by rememberUpdatedState(marks)
    val fractionsNow by rememberUpdatedState(fractions)
    // The tick a mouse is near; a new index forgets it.
    val hover = remember(marks) { mutableIntStateOf(-1) }
    val hoverNow by rememberUpdatedState(hover)
    // Where a finger is on the strip (0 the top, 1 the bottom), kept a moment after
    // it lifts; -1 none. Its label is the tick nearest it on the ruler as it is
    // now, so one that grows under a still finger moves the label with it.
    var finger by remember { mutableFloatStateOf(-1f) }
    var down by remember { mutableStateOf(false) }
    var lifted by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifted) {
        if (lifted == 0) return@LaunchedEffect
        delay(TIP_HOLD_MS)
        if (!down) finger = -1f
    }
    val tip = if (finger >= 0f) RulerMarks.nearest(fractions, finger) else hover.intValue

    val scheme = MaterialTheme.colorScheme
    val tickColor = scheme.primary.copy(alpha = 0.62f)
    val currentColor = scheme.onPrimaryContainer
    val bandFill = scheme.onSurface.copy(alpha = 0.11f)
    val bandEdge = scheme.onSurface.copy(alpha = 0.22f)
    val count = marks.size + index.dropped
    Box(
        modifier
            .width(if (touch) RULER_TOUCH_WIDTH else RULER_DESK_WIDTH)
            .fillMaxHeight()
            .background(scheme.surfaceContainerLowest)
            .semantics { contentDescription = "$RULER_LABEL: $count" }
            .testTag(RULER_TAG)
            .pointerInput(Unit) {
                val slop = HOVER_SLOP.toPx()
                var pressed = false
                var scrub = false
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull() ?: continue
                            val h = size.height.toFloat()
                            if (h <= 0f) continue
                            val ticks = fractionsNow
                            val f = (c.position.y / h).coerceIn(0f, 1f)
                            val n = RulerMarks.nearest(ticks, f)
                            val near = n >= 0 && abs(ticks[n] - f) * h <= slop
                            when (e.type) {
                                PointerEventType.Press -> {
                                    pressed = true
                                    scrub = c.type != PointerType.Mouse
                                    if (scrub) {
                                        down = true
                                        finger = f
                                    }
                                    c.consume()
                                }
                                PointerEventType.Move, PointerEventType.Enter -> when {
                                    pressed && scrub -> {
                                        finger = f
                                        c.consume()
                                    }
                                    !pressed && c.type == PointerType.Mouse -> hoverNow.intValue = if (near) n else -1
                                }
                                PointerEventType.Release -> if (pressed) {
                                    pressed = false
                                    // A platform cancel arrives as a release already consumed: no lift, no jump.
                                    val pick = if (c.isConsumed) -1 else if (scrub || near) n else -1
                                    c.consume()
                                    val now = marksNow
                                    if (pick in now.indices) jumpNow(now[pick])
                                    if (scrub) {
                                        down = false
                                        if (pick >= 0) {
                                            finger = f
                                            lifted++
                                        } else {
                                            finger = -1f
                                        }
                                    }
                                }
                                PointerEventType.Exit -> if (!pressed) hoverNow.intValue = -1
                            }
                        }
                    }
                } finally {
                    // Cancelled under a finger (the strip left, its density changed):
                    // nothing is left up with no finger on the strip.
                    if (pressed && scrub) {
                        down = false
                        finger = -1f
                    }
                    hoverNow.intValue = -1
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height
            val w = size.width
            if (band != null) {
                val bh = maxOf(BAND_MIN.toPx(), (band.bottom - band.top) * h).coerceAtMost(h)
                val top = (band.top * h).coerceIn(0f, h - bh)
                drawRect(bandFill, Offset(0f, top), Size(w, bh))
                drawRect(bandEdge, Offset(0f, top), Size(w, 1f))
                drawRect(bandEdge, Offset(0f, top + bh - 1f), Size(w, 1f))
            }
            val inset = (if (touch) 5.dp else 3.dp).toPx()
            val th = (if (touch) 5.dp else 3.dp).toPx()
            val radius = CornerRadius(1.dp.toPx())
            fractions.forEachIndexed { i, f ->
                if (i == current) return@forEachIndexed
                drawRoundRect(tickColor, Offset(inset, (f * h).coerceIn(0f, h - th)), Size(w - 2 * inset, th), radius)
            }
            // The current one last, so a neighbour drawn at the same pixel never hides it.
            if (current in fractions.indices) {
                drawRoundRect(currentColor, Offset(inset, (fractions[current] * h).coerceIn(0f, h - th)), Size(w - 2 * inset, th), radius)
            }
        }
        if (tip in marks.indices) {
            val f = fractions[tip]
            val mark = marks[tip]
            val header = remember(mark, count, tip) {
                val nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
                val time = mark.ts?.let { TimeWords.stamp(it, nowMs, localTimeFormat(it * 1000L)) }.orEmpty()
                "Message ${index.dropped + tip + 1} of $count" + if (time.isNotEmpty()) " · $time" else ""
            }
            Box(
                Modifier.layout { measurable, constraints ->
                    val gap = TIP_GAP.roundToPx()
                    val p = measurable.measure(Constraints(maxWidth = TIP_MAX_WIDTH.roundToPx()))
                    val h = constraints.maxHeight
                    layout(0, 0) {
                        val y = (f * h - p.height / 2f).roundToInt().coerceIn(gap, maxOf(gap, h - p.height - gap))
                        p.place(-p.width - gap, y)
                    }
                },
            ) {
                Surface(
                    color = scheme.surfaceContainerHighest,
                    contentColor = scheme.onSurface,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 6.dp,
                    modifier = Modifier.testTag(RULER_TIP_TAG),
                ) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                        Text(header, fontSize = 11.sp, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(mark.text, fontSize = 12.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** The desktop's strip, beside its 8 dp scroll bar. */
val RULER_DESK_WIDTH = 18.dp

/** The phone's strip: a finger's width, the whole of it the target. */
val RULER_TOUCH_WIDTH = 28.dp

/** How near a tick a mouse has to be for its words to show. */
private val HOVER_SLOP = 10.dp
private val BAND_MIN = 8.dp
private val TIP_GAP = 4.dp
private val TIP_MAX_WIDTH = 240.dp

/** How long the label stays after the finger lifts. */
private const val TIP_HOLD_MS = 900L

const val RULER_TAG: String = "conversationRuler"
const val RULER_TIP_TAG: String = "conversationRulerTip"
const val RULER_LABEL: String = "Your messages"
