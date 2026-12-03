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
import androidx.compose.runtime.mutableIntStateOf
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
    var tip by remember(marks) { mutableIntStateOf(-1) }
    var lifted by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifted) {
        if (lifted == 0) return@LaunchedEffect
        delay(TIP_HOLD_MS)
        tip = -1
    }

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
            .pointerInput(fractions) {
                val slop = HOVER_SLOP.toPx()
                awaitPointerEventScope {
                    var pressed = false
                    var scrub = false
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.firstOrNull() ?: continue
                        val h = size.height.toFloat()
                        if (h <= 0f || fractions.isEmpty()) continue
                        val f = (c.position.y / h).coerceIn(0f, 1f)
                        val n = RulerMarks.nearest(fractions, f)
                        val near = n >= 0 && abs(fractions[n] - f) * h <= slop
                        when (e.type) {
                            PointerEventType.Press -> {
                                pressed = true
                                scrub = c.type != PointerType.Mouse
                                if (scrub) tip = n
                                c.consume()
                            }
                            PointerEventType.Move, PointerEventType.Enter -> when {
                                pressed && scrub -> {
                                    tip = n
                                    c.consume()
                                }
                                !pressed && c.type == PointerType.Mouse -> tip = if (near) n else -1
                            }
                            PointerEventType.Release -> if (pressed) {
                                pressed = false
                                val pick = if (scrub) tip else if (near) n else -1
                                c.consume()
                                if (pick in marks.indices) jumpNow(marks[pick])
                                if (scrub) lifted++
                            }
                            PointerEventType.Exit -> if (!pressed) tip = -1
                        }
                    }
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
