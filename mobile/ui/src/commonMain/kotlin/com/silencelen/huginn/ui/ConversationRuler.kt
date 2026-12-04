package com.silencelen.huginn.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The ruler beside a conversation (D3b): a tick per message of the person, from
 * the daemon's index, so the parts not loaded yet are marked too; the rows on
 * screen as a band; the tick nearest above the band brighter. It stands where the
 * conversation's scroll bar was: the screens draw no bar of their own beside it.
 *
 * On a long session (D3c, variant A of the owner's mockup "Ruler on long
 * sessions") it shows a STRETCH of the person's messages at a usable spacing
 * ([RulerStretch]), the newest at first. The stretch follows the conversation: as
 * the conversation scrolls, it moves so the band stays inside it. It scrolls back
 * for more WITHOUT moving the conversation: a mouse's wheel or drag, a finger
 * held at either end, or the chips beside it, "↑ N earlier" and "↓ N newer".
 *
 * A mouse hovers a tick for its first words and clicks to jump. A finger has no
 * hover, so the whole strip is the target: touch, drag along it with a label
 * following, lift to jump. [onJump] loads the entry and reveals its row
 * ([EarlierPager.loadUntil]).
 *
 * The window's bytes are [start] to [end] (the tail's offset, or where a detached
 * window stops).
 *
 * @param touch the phone's strip: wider, with larger ticks and slots.
 * @param following the conversation follows its tail (`FollowNewest`): its own
 *   scrolling as the tail grows leaves a stretch the person moved where it is.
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
    following: Boolean = false,
) {
    val marks = index.messages
    val total = RulerMarks.total(index, end)
    val stretch = remember(marks, total) { RulerStretch(marks.map { it.at }, total) }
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
    val topByte = span?.let { RulerMarks.byteAt(anchors, it.first) }
    val bottomByte = span?.let { RulerMarks.byteAt(anchors, it.second) }
    val current = topByte?.let { RulerMarks.current(marks, it) } ?: -1

    val density = LocalDensity.current
    var height by remember { mutableIntStateOf(0) }
    val geo = with(density) {
        RulerGeometry(stretch, height.toFloat(), STRETCH_PAD.toPx(), (if (touch) TOUCH_SLOT else DESK_SLOT).toPx())
    }
    val zone = with(density) { (if (touch) TOUCH_EDGE else DESK_EDGE).toPx() }
    // The gesture and the follower below run for the strip's life. A working
    // session's tail moves [end] on every poll and an index brings new marks;
    // restarting the gesture on those cancelled a drag half-way (D3 strip fix), so
    // they read the ruler as it is now instead.
    val geoNow by rememberUpdatedState(geo)
    val anchorsNow by rememberUpdatedState(anchors)
    val marksNow by rememberUpdatedState(marks)
    val followingNow by rememberUpdatedState(following)
    val jumpNow by rememberUpdatedState(onJump)
    val view = remember(listState) { StretchView() }
    val scope = rememberCoroutineScope()

    fun setStart(v: Float) {
        view.glide?.cancel()
        view.glide = null
        view.target = Float.NaN
        view.start = v.coerceIn(0f, geoNow.maxStart)
    }
    fun glideTo(t: Float) {
        val to = t.coerceIn(0f, geoNow.maxStart)
        val from = if (view.start.isNaN()) to else view.start
        view.glide?.cancel()
        view.target = to
        view.glide = scope.launch {
            val t0 = withFrameMillis { it }
            while (true) {
                val k = ((withFrameMillis { it } - t0) / GLIDE_MS.toFloat()).coerceIn(0f, 1f)
                val left = 1f - k
                view.start = from + (to - from) * (1f - left * left * left)
                if (k >= 1f) break
            }
            view.target = Float.NaN
        }
    }
    // Where follow would put a stretch starting at [at] (RulerStretch.follow): [at]
    // itself while the band lies inside it, a few messages from its ends.
    fun followFrom(at: Float): Float {
        val g = geoNow
        val rowsOnScreen = span
        if (g.n <= 0 || rowsOnScreen == null || at.isNaN()) return at
        val a = anchorsNow
        val top = g.stretch.orderOf(RulerMarks.byteAt(a, rowsOnScreen.first))
        val bottom = g.stretch.orderOf(RulerMarks.byteAt(a, rowsOnScreen.second))
        return RulerStretch.follow(at.toDouble(), top, bottom, g.n, g.maxStart.toDouble()).toFloat()
    }
    // A stretch at [at] is where following would keep it: around the band, or at the
    // newest end while the conversation follows the newest.
    // Both compare as the chips do, rounded to a whole message: a stretch half a message
    // short of the newest end shows no "newer" chip, so it is at the end.
    fun atNewest(at: Float): Boolean = followingNow && at.roundToInt() >= geoNow.maxStart.roundToInt()
    fun settled(at: Float): Boolean = atNewest(at) || followFrom(at).roundToInt() == at.roundToInt()
    // The person moves the stretch. It counts as moved away only when it did move,
    // and not when it lands where following would put it.
    fun browse(v: Float) {
        val was = view.start
        setStart(v)
        if (view.start != was) view.browsed = true
        if (settled(view.start)) {
            view.browsed = false
            if (atNewest(view.start)) setStart(geoNow.maxStart)
        }
    }
    // A chip pages the stretch [by] messages, gliding.
    fun page(by: Int) {
        val to = (view.start + by).coerceIn(0f, geoNow.maxStart)
        view.browsed = !settled(to)
        glideTo(to)
    }
    // The stretch goes where the band stays inside it; a move of more than a few
    // messages glides there.
    fun follow(glide: Boolean) {
        if (view.start.isNaN()) return
        val base = if (view.target.isNaN()) view.start else view.target
        val t = followFrom(base)
        if (t == base) return
        if (glide && abs(t - view.start) > GLIDE_OVER) glideTo(t) else setStart(t)
    }
    fun jump(k: Int) {
        val now = marksNow
        if (k !in now.indices) return
        view.browsed = false
        jumpNow(now[k])
    }

    // First measured: the newest stretch, then wherever the band is. A new size
    // keeps a stretch the person moved; otherwise it follows again.
    LaunchedEffect(view, geo.n) {
        if (geo.n <= 0) return@LaunchedEffect
        view.start = if (view.start.isNaN()) geoNow.maxStart else view.start.coerceIn(0f, geoNow.maxStart)
        if (!view.browsed) follow(glide = false)
    }
    LaunchedEffect(view, stretch) {
        if (!view.start.isNaN()) view.start = view.start.coerceIn(0f, geoNow.maxStart)
    }
    // The conversation scrolled: the stretch follows, unless it is the tail moving
    // by itself under a stretch the person moved. The rows on screen tell a scroll
    // (the first one's key and place): an earlier page landing above them moves only
    // their index in the list.
    LaunchedEffect(view, listState) {
        var seen = emptySet<Any>()
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { Pair(it.key, it.offset) } }.map { rowsNow ->
            // None of the rows seen before still on screen: a jump, or another conversation
            // in this list (a session switch keeps the list's state). Either way it is the
            // reader's, not the tail's own scrolling, so a stretch held for the tail lets go.
            val keys = rowsNow.mapTo(HashSet()) { it.first }
            val fresh = seen.isNotEmpty() && keys.isNotEmpty() && keys.none { it in seen }
            seen = keys
            fresh to rowsNow.firstOrNull()
        }.distinctUntilChanged().collect { (fresh, _) ->
            if (fresh) view.browsed = false
            if (followingNow && view.browsed) return@collect
            view.browsed = false
            follow(glide = true)
        }
    }
    // While the conversation follows the newest, a stretch at the newest end is where
    // following keeps it: the tail's own scrolling carries it on again.
    LaunchedEffect(view) {
        snapshotFlow { followingNow && view.start >= geoNow.maxStart }.collect { if (it) view.browsed = false }
    }

    // The tick a mouse is near; a new index forgets it.
    val hover = remember(marks) { mutableIntStateOf(-1) }
    val hoverNow by rememberUpdatedState(hover)
    // Where a finger is on the strip (pixels from its top); -1 none. Its label is the
    // tick nearest it on the ruler as it is now, so one that moves under a still
    // finger moves the label with it.
    var finger by remember { mutableFloatStateOf(-1f) }
    var down by remember { mutableStateOf(false) }
    // The finger has left the end zone it landed in, or landed in none.
    var roamed by remember { mutableStateOf(false) }
    // The message a lift jumped to, by its byte, its label held a moment; -1 none.
    var picked by remember { mutableLongStateOf(-1L) }
    var lifted by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifted) {
        if (lifted == 0) return@LaunchedEffect
        delay(TIP_HOLD_MS)
        picked = -1L
    }
    val s = view.start
    val shown = !s.isNaN() && geo.n > 0
    // A finger held in an end zone rolls the stretch on, faster nearer the edge: at
    // once when dragged there, after a rest when it landed there, so a tap near an
    // end jumps to the tick it touched. The rest is counted on the frames' clock, as
    // the roll is, and the roll covers only the time after it.
    val roll = if (down && finger >= 0f && shown) RulerStretch.edgeSpeed(finger, geo.h, zone) else 0f
    val rolling = (roll < 0f && s > 0f) || (roll > 0f && s < geo.maxStart)
    LaunchedEffect(rolling, roamed) {
        if (!rolling) return@LaunchedEffect
        var last = withFrameNanos { it }
        val from = if (roamed) last else last + EDGE_HOLD_MS * 1_000_000L
        while (true) {
            val now = withFrameNanos { it }
            val speed = if (down && finger >= 0f) RulerStretch.edgeSpeed(finger, geoNow.h, zone) else 0f
            if (speed == 0f) break
            if (now > from) browse(view.start + speed * ROLL_PER_FRAME * (now - maxOf(last, from)) / FRAME_NANOS)
            last = now
        }
    }
    val tip = when {
        finger >= 0f -> if (shown) geo.nearest(finger, s) else -1
        picked >= 0L -> marks.binarySearchBy(picked) { it.at }.coerceAtLeast(-1)
        else -> hover.intValue
    }
    val band = if (shown && topByte != null && bottomByte != null) geo.y(topByte, s) to geo.y(bottomByte, s) else null
    val bandAbove = band != null && band.second < 0f
    val bandBelow = band != null && band.first > geo.h

    val scheme = MaterialTheme.colorScheme
    val strip = scheme.surfaceContainerLowest
    val tickColor = scheme.primary.copy(alpha = 0.62f)
    val tipTickColor = scheme.primary
    val currentColor = scheme.onPrimaryContainer
    val bandFill = scheme.onSurface.copy(alpha = 0.11f)
    val bandEdge = scheme.onSurface.copy(alpha = 0.22f)
    val count = marks.size + index.dropped
    Box(
        modifier
            .width(if (touch) RULER_TOUCH_WIDTH else RULER_DESK_WIDTH)
            .fillMaxHeight()
            .background(strip)
            .onSizeChanged { height = it.height }
            .semantics { contentDescription = "$RULER_LABEL: $count" }
            .testTag(RULER_TAG)
            .pointerInput(Unit) {
                val slop = HOVER_SLOP.toPx()
                val dragStart = DRAG_START.toPx()
                val notch = WHEEL_NOTCH.toPx()
                val edge = (if (touch) TOUCH_EDGE else DESK_EDGE).toPx()
                // Which end zone [y] is in on a strip [h] tall: -1 the top, 1 the bottom, 0 neither.
                fun side(y: Float, h: Float): Int = RulerStretch.edgeSpeed(y, h, edge).let { if (it < 0f) -1 else if (it > 0f) 1 else 0 }
                var pressed = false
                var scrub = false
                // The end zone a finger landed in.
                var landed = 0
                // A mouse press: where it began, the stretch then, and whether it became a drag.
                var from = 0f
                var fromStart = 0f
                var dragged = false
                try {
                    awaitPointerEventScope {
                        while (true) {
                            val e = awaitPointerEvent()
                            val c = e.changes.firstOrNull() ?: continue
                            val g = geoNow
                            if (g.h <= 0f) continue
                            val y = c.position.y.coerceIn(0f, g.h)
                            val at = view.start
                            val ready = !at.isNaN() && g.n > 0
                            when (e.type) {
                                PointerEventType.Press -> {
                                    val mouse = c.type == PointerType.Mouse
                                    // A mouse takes only its main button: a right or middle click neither jumps nor drags.
                                    if (mouse && (!e.buttons.isPrimaryPressed || (pressed && !scrub))) continue
                                    pressed = true
                                    scrub = !mouse
                                    if (scrub) {
                                        down = true
                                        finger = y
                                        picked = -1L
                                        landed = side(y, g.h)
                                        roamed = landed == 0
                                    } else {
                                        from = c.position.y
                                        fromStart = at
                                        dragged = false
                                    }
                                    c.consume()
                                }
                                PointerEventType.Move, PointerEventType.Enter -> when {
                                    pressed && scrub -> {
                                        finger = y
                                        if (side(y, g.h) != landed) roamed = true
                                        c.consume()
                                    }
                                    // A mouse drag scrolls the ruler, not the conversation.
                                    pressed -> {
                                        val dy = c.position.y - from
                                        if (!dragged && abs(dy) > dragStart) {
                                            dragged = true
                                            hoverNow.intValue = -1
                                        }
                                        if (dragged && ready) browse(fromStart - dy / g.step)
                                        c.consume()
                                    }
                                    c.type == PointerType.Mouse -> hoverNow.intValue = if (ready) g.nearest(y, at, slop) else -1
                                }
                                // A mouse's press ends when its main button is up.
                                PointerEventType.Release -> if (pressed && (scrub || !e.buttons.isPrimaryPressed)) {
                                    pressed = false
                                    // A platform cancel arrives as a release already consumed: no lift, no jump.
                                    val cancelled = c.isConsumed
                                    c.consume()
                                    if (scrub) {
                                        down = false
                                        finger = -1f
                                        val pick = if (cancelled || !ready) -1 else g.nearest(y, at)
                                        // The label stays a moment on the message picked, wherever the stretch then goes.
                                        val mark = marksNow.getOrNull(pick)
                                        if (mark != null) {
                                            jump(pick)
                                            picked = mark.at
                                            lifted++
                                        }
                                    } else if (!dragged && !cancelled && ready) {
                                        val pick = g.nearest(y, at, slop)
                                        if (pick >= 0) jump(pick)
                                    }
                                }
                                PointerEventType.Exit -> if (!pressed) hoverNow.intValue = -1
                                // The wheel over the ruler scrolls the ruler, not the conversation.
                                PointerEventType.Scroll -> if (ready && c.scrollDelta.y != 0f) {
                                    hoverNow.intValue = -1
                                    browse(at + c.scrollDelta.y * notch / g.step * WHEEL_PACE)
                                    c.consume()
                                }
                            }
                        }
                    }
                } finally {
                    // Cancelled under a finger (the strip left, its density changed):
                    // nothing is left up with no finger on the strip.
                    if (pressed && scrub) {
                        down = false
                        finger = -1f
                        picked = -1L
                    }
                    hoverNow.intValue = -1
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            if (!shown) return@Canvas
            val h = size.height
            val w = size.width
            // The band only while the rows on screen lie in the stretch; a chip
            // says which way they are otherwise.
            if (band != null && band.second >= 0f && band.first <= h) {
                val bh = maxOf(BAND_MIN.toPx(), band.second - band.first)
                val top = (band.first + band.second) / 2f - bh / 2f
                drawRect(bandFill, Offset(0f, top), Size(w, bh))
                drawRect(bandEdge, Offset(0f, top), Size(w, 1f))
                drawRect(bandEdge, Offset(0f, top + bh - 1f), Size(w, 1f))
            }
            val inset = (if (touch) 5.dp else 3.dp).toPx()
            val th = (if (touch) 5.dp else 3.dp).toPx()
            val grow = 2.dp.toPx()
            val radius = CornerRadius(1.dp.toPx())
            val range = geo.stretch.range(s.toDouble(), geo.n)
            for (i in range) {
                if (i == current || i == tip) continue
                drawRoundRect(tickColor, Offset(inset, geo.tickY(i, s) - th / 2f), Size(w - 2 * inset, th), radius)
            }
            if (tip in range && tip != current) {
                drawRoundRect(
                    tipTickColor, Offset(inset - grow, geo.tickY(tip, s) - th / 2f - grow / 2f),
                    Size(w - 2 * inset + 2 * grow, th + grow), CornerRadius(1.5.dp.toPx()),
                )
            }
            // The current one last, so a neighbour drawn at the same pixel never hides it.
            if (current in range) {
                val x = if (tip == current) inset - grow else inset
                drawRoundRect(currentColor, Offset(x, geo.tickY(current, s) - th / 2f), Size(w - 2 * x, th), radius)
            }
            // More lies beyond an end: it fades out there.
            val fade = FADE.toPx()
            if (s > 0.05f) drawRect(Brush.verticalGradient(listOf(strip, strip.copy(alpha = 0f)), 0f, fade), Offset.Zero, Size(w, fade))
            if (s < geo.maxStart - 0.05f) {
                drawRect(Brush.verticalGradient(listOf(strip.copy(alpha = 0f), strip), h - fade, h), Offset(0f, h - fade), Size(w, fade))
            }
        }
        if (shown) {
            val earlier = s.roundToInt()
            val newer = maxOf(0, (marks.size - s - geo.n).roundToInt())
            // A chip pages the stretch by all but two of its messages; the one toward
            // rows on screen that lie beyond the stretch brings the stretch back to them.
            if (earlier > 0) {
                RulerChip("↑ $earlier earlier", here = bandAbove, top = true) {
                    if (bandAbove) {
                        view.browsed = false
                        follow(glide = true)
                    } else {
                        page(-(geoNow.n - 2))
                    }
                }
            }
            if (newer > 0) {
                RulerChip("↓ $newer newer", here = bandBelow, top = false) {
                    if (bandBelow) {
                        view.browsed = false
                        follow(glide = true)
                    } else {
                        page(geoNow.n - 2)
                    }
                }
            }
        }
        if (shown && tip in marks.indices && tip < geo.stretch.count) {
            val ty = geo.tickY(tip, s)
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
                        val y = (ty - p.height / 2f).roundToInt().coerceIn(gap, maxOf(gap, h - p.height - gap))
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

/**
 * A chip beside the ruler, on the conversation's side, so it never covers a tick:
 * at the top for earlier messages, at the bottom for newer. [here]: the rows on
 * screen lie that way, beyond the stretch, and a small mark says so.
 */
@Composable
private fun RulerChip(text: String, here: Boolean, top: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val accent = scheme.primary
    Box(
        Modifier.layout { measurable, constraints ->
            val gap = CHIP_GAP.roundToPx()
            val p = measurable.measure(Constraints())
            val h = constraints.maxHeight
            layout(0, 0) { p.place(-p.width - gap, if (top) gap else maxOf(gap, h - p.height - gap)) }
        },
    ) {
        Surface(
            color = scheme.surfaceContainerHighest,
            contentColor = scheme.onSurface,
            shape = CircleShape,
            border = BorderStroke(1.dp, LocalHuginnColors.current.outlineHairline),
            shadowElevation = 2.dp,
            modifier = Modifier.clip(CircleShape).clickable(onClick = onClick),
        ) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, fontSize = 12.sp, lineHeight = 18.sp, maxLines = 1)
                if (here) {
                    Spacer(Modifier.width(6.dp))
                    Canvas(
                        Modifier.size(8.dp, 6.dp)
                            .testTag(RULER_HERE_TAG)
                            .semantics { contentDescription = RULER_HERE_LABEL },
                    ) {
                        val p = Path()
                        if (top) {
                            p.moveTo(0f, size.height)
                            p.lineTo(size.width, size.height)
                            p.lineTo(size.width / 2f, 0f)
                        } else {
                            p.moveTo(0f, 0f)
                            p.lineTo(size.width, 0f)
                            p.lineTo(size.width / 2f, size.height)
                        }
                        p.close()
                        drawPath(p, accent)
                    }
                }
            }
        }
    }
}

/** Where the stretch starts and how it got there; one per list. */
private class StretchView {
    /** The stretch's first message (fractional while it moves); NaN until the ruler is measured. */
    var start by mutableFloatStateOf(Float.NaN)

    /** Where a glide is going; NaN when none. */
    var target = Float.NaN
    var glide: Job? = null

    /**
     * The person moved the stretch (wheel, drag, chip, an end held) away from where following would
     * put it: the tail's own scrolling leaves it there.
     */
    var browsed = false
}

/** The ruler's geometry as of one composition, in pixels. */
private class RulerGeometry(val stretch: RulerStretch, val h: Float, val pad: Float, slot: Float) {
    /** How many messages the stretch shows; 0 before the ruler is measured or with no messages. */
    val n: Int = if (h > 0f && stretch.count > 0) RulerStretch.size(h, pad, slot, stretch.count) else 0
    val maxStart: Float = stretch.maxStart(n).toFloat()

    /** Pixels a message, on average. */
    val step: Float = if (n > 0) ((h - 2 * pad) / n).coerceAtLeast(1f) else 1f

    fun y(b: Double, s: Float): Float = stretch.y(b, s.toDouble(), n, h, pad)

    fun tickY(k: Int, s: Float): Float = y(stretch.byteOfMessage(k).toDouble(), s)

    /** The tick on the ruler nearest [y], within [slop] of it; -1 for none. */
    fun nearest(y: Float, s: Float, slop: Float = Float.POSITIVE_INFINITY): Int {
        if (n <= 0) return -1
        var best = -1
        var bd = Float.MAX_VALUE
        for (i in stretch.range(s.toDouble(), n)) {
            val t = tickY(i, s)
            if (t < 0f || t > h) continue
            val d = abs(t - y)
            if (d < bd) {
                bd = d
                best = i
            }
        }
        return if (bd <= slop) best else -1
    }
}

/** The desktop's strip, where the conversation's scroll bar was. */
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

/** How long a finger that landed in an end zone rests there before it rolls the stretch: longer than a tap. */
private const val EDGE_HOLD_MS = 300L

/** A message's slot on a long session's stretch: a mouse's, a finger's. */
private val DESK_SLOT = 14.dp
private val TOUCH_SLOT = 20.dp
private val STRETCH_PAD = 8.dp

/** The end zones where a held finger rolls the stretch on. */
private val DESK_EDGE = 24.dp
private val TOUCH_EDGE = 36.dp

/** Messages a frame (at 60 a second) a finger at the very edge rolls the stretch. */
private const val ROLL_PER_FRAME = 0.45f
private const val FRAME_NANOS = 16_666_667f

/** How far a mouse moves before a press is a drag rather than a click. */
private val DRAG_START = 4.dp

/** A wheel notch, and how much of it the ruler takes: about 3 messages a notch. */
private val WHEEL_NOTCH = 100.dp
private const val WHEEL_PACE = 0.4f

/** A move of the stretch longer than this many messages glides, over this long. */
private const val GLIDE_OVER = 3f
private const val GLIDE_MS = 240
private val FADE = 12.dp
private val CHIP_GAP = 6.dp

const val RULER_TAG: String = "conversationRuler"
const val RULER_TIP_TAG: String = "conversationRulerTip"
const val RULER_HERE_TAG: String = "conversationRulerHere"
const val RULER_LABEL: String = "Your messages"
const val RULER_HERE_LABEL: String = "You are here"
