package com.silencelen.huginn.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.silencelen.huginn.ui.theme.Faint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.data.localTimeFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The ruler beside a conversation (D3b): a tick per message of the person, from
 * the daemon's index, so the parts not loaded yet are marked too; the rows on
 * screen as a band; the tick nearest above the band brighter. It stands where the
 * conversation's scroll bar was: the screens draw no bar of their own beside it.
 *
 * On a long session (D3c, variant A of the mockup "Ruler on long sessions") it
 * shows a STRETCH of the person's messages at a usable spacing ([RulerStretch]),
 * the newest at first. The stretch follows the conversation: as the conversation
 * scrolls, it moves so the band stays inside it. It scrolls back for more WITHOUT
 * moving the conversation: a mouse's wheel or drag, or a finger held at either end.
 *
 * The band (D3d) is a tinted thumb, never shorter than [BAND_MIN]. A mouse drag
 * that starts on it scrolls the CONVERSATION, as a scroll bar's thumb does: the
 * band's middle follows the mouse, and pushed to an end of the strip it stops
 * there while the stretch rolls on. A drag that starts off it scrolls the stretch.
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
 * @param bandDrags where a dragged band's drags are reported. A transcript hands
 *   its follow latch the same one (`FollowNewest(scrollbar = …)`): the list sees
 *   no event when the band moves it, and a reader who dragged the band up to read
 *   was otherwise still "following".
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
    bandDrags: MutableInteractionSource? = null,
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
    val dragsNow by rememberUpdatedState(bandDrags)
    val view = remember(listState) { StretchView() }
    val scope = rememberCoroutineScope()
    // A band dragged by the mouse: where its middle is asked to be, pixels from the
    // strip's top (beyond either end when pushed there); NaN while none is.
    var grab by remember { mutableFloatStateOf(Float.NaN) }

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
    // Both compare rounded to a whole message: a stretch half a message short of the
    // newest end has no newer message left below it, so it is at the end.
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
            // A dragged band moves the conversation; the stretch stays put under it until
            // it is let go (an end pushed rolls it on).
            if (!grab.isNaN()) return@collect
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
    val dragging = !grab.isNaN()
    // The band as drawn: never shorter than BAND_MIN, kept inside the strip while the
    // rows on screen lie in the stretch or it is dragged; none while they lie wholly
    // beyond the stretch (the person scrolled the ruler away from them).
    val bandMin = with(density) { BAND_MIN.toPx() }
    val place = band?.let { (y0, y1) ->
        if (!dragging && (y1 < 0f || y0 > geo.h)) return@let null
        val bh = maxOf(bandMin, y1 - y0)
        var top = (y0 + y1) / 2f - bh / 2f
        if ((y0 >= 0f && y1 <= geo.h) || dragging) top = top.coerceIn(1f, maxOf(1f, geo.h - 1f - bh))
        BandPlace((y0 + y1) / 2f, top, bh)
    }
    val placeNow by rememberUpdatedState(place)

    // The conversation follows a dragged band (the mockup's scrollFor): the first row
    // on screen, as a row position, that puts the band's middle at [y] on the stretch
    // as it is now, found by halving over the rows as the list lays them out now.
    suspend fun scrollBandTo(y: Float) {
        val g = geoNow
        val on = span ?: return
        val at = view.start
        val laid = listState.layoutInfo.visibleItemsInfo
        if (g.n <= 0 || at.isNaN() || laid.isEmpty()) return
        val a = anchorsNow
        val len = on.second - on.first
        val p = RulerStretch.scrollFor(y, 0.0, maxOf(0.0, rowCount - len)) { first ->
            // The band as drawn: never shorter than BAND_MIN, kept inside the strip.
            val y0 = g.y(RulerMarks.byteAt(a, first), at)
            val y1 = g.y(RulerMarks.byteAt(a, first + len), at)
            val bh = maxOf(bandMin, y1 - y0)
            ((y0 + y1) / 2f).coerceIn(1f + bh / 2f, maxOf(1f + bh / 2f, g.h - 1f - bh / 2f))
        }
        val row = floor(p).toInt().coerceIn(0, maxOf(0, rowCount - 1))
        val item = leadNow + row
        // A row off screen has no height yet: the rows on screen say what one is like.
        val size = laid.firstOrNull { it.index == item }?.size?.toDouble() ?: (laid.sumOf { it.size }.toDouble() / laid.size)
        if (abs(p - on.first) * size < 1.0) return
        try {
            listState.scrollToItem(item, ((p - row) * size).roundToInt())
        } catch (e: CancellationException) {
            // Another scroll took the list; the drag goes on with the next move.
            currentCoroutineContext().ensureActive()
        }
    }
    // While a band is dragged the conversation follows the mouse, the rolling stretch and
    // the rows as they lay out; once the mouse rests, a few passes settle it.
    LaunchedEffect(dragging) {
        if (!dragging) return@LaunchedEffect
        var asked: Triple<Float, Float, Pair<Any, Float>>? = null
        var passes = 0
        snapshotFlow { Pair(Triple(grab, view.start, span), Pair(anchorsNow, geoNow.step)) }.collect { (now, scale) ->
            val (to, at, _) = now
            if (to.isNaN()) return@collect
            val ask = Triple(to, at, scale)
            if (ask != asked) {
                asked = ask
                passes = 0
            } else if (++passes > SETTLE_PASSES) {
                return@collect
            }
            val b = placeNow ?: return@collect
            // The band as drawn stops at BAND_MIN / 2 from an end at the least.
            val lim = minOf(b.h, bandMin) / 2f + 1f
            scrollBandTo(to.coerceIn(lim, maxOf(lim, geoNow.h - lim)))
        }
    }
    // A dragged band pushed to an end of the strip stops there, and the stretch rolls on.
    val pushNear = with(density) { BAND_PUSH.toPx() }
    val pushOver = with(density) { BAND_PUSH_RAMP.toPx() }
    val push = if (dragging && place != null) RulerStretch.pushSpeed(grab, place.h, geo.h, pushNear, pushOver) else 0f
    val pushing = (push < 0f && s > 0f) || (push > 0f && s < geo.maxStart)
    LaunchedEffect(pushing) {
        if (!pushing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val b = placeNow
            val speed = if (b == null || grab.isNaN()) 0f else RulerStretch.pushSpeed(grab, b.h, geoNow.h, pushNear, pushOver)
            if (speed == 0f) break
            setStart(view.start + speed * ROLL_PER_FRAME * (now - last) / FRAME_NANOS)
            last = now
        }
    }

    val scheme = MaterialTheme.colorScheme
    val strip = rulerTrack(touch, scheme)
    val tickColor = scheme.primary.copy(alpha = Faint.TICK)
    val tipTickColor = scheme.primary
    val currentColor = scheme.onPrimaryContainer
    // The band: the brand green, tinted over the strip, with an edge of its own.
    val bandColor = scheme.primary
    val count = marks.size + index.dropped
    // The messages before the stretch and after it, counted whole.
    val earlier = if (shown) s.roundToInt() else 0
    val newer = if (shown) maxOf(0, (marks.size - s - geo.n).roundToInt()) else 0
    // The mouse is over the band: it can be taken, as a scroll bar's thumb is.
    var overBand by remember { mutableStateOf(false) }
    Box(
        modifier
            .width(if (touch) RULER_TOUCH_WIDTH else RULER_DESK_WIDTH)
            .fillMaxHeight()
            .background(strip)
            .onSizeChanged { height = it.height }
            .semantics {
                contentDescription = "$RULER_LABEL: $count"
                if (shown) {
                    this[RulerEarlierKey] = earlier
                    this[RulerNewerKey] = newer
                }
                if (place != null) this[RulerBandKey] = place.top to place.h
            }
            .testTag(RULER_TAG)
            .pointerHoverIcon(if (overBand || dragging) PointerIcon.Hand else PointerIcon.Default)
            .pointerInput(Unit) {
                val slop = HOVER_SLOP.toPx()
                val dragStart = DRAG_START.toPx()
                val notch = WHEEL_NOTCH.toPx()
                val edge = (if (touch) TOUCH_EDGE else DESK_EDGE).toPx()
                val bandSlop = BAND_SLOP.toPx()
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
                // A mouse press on the band takes it (a drag then scrolls the conversation):
                // how far from the band's middle it took hold, and the drag as reported.
                var grabbed = false
                var hold = 0f
                var held: DragInteraction.Start? = null
                // The band let go: the stretch follows the conversation again, unless the
                // gesture itself is being torn down.
                fun letGo(cancelled: Boolean, follows: Boolean) {
                    if (grab.isNaN()) return
                    grab = Float.NaN
                    held?.let { dragsNow?.tryEmit(if (cancelled) DragInteraction.Cancel(it) else DragInteraction.Stop(it)) }
                    held = null
                    if (follows) {
                        view.browsed = false
                        follow(glide = true)
                    }
                }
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
                                        val b = placeNow
                                        grabbed = ready && b != null && y >= b.top - bandSlop && y <= b.top + b.h + bandSlop
                                        hold = if (b != null) y - b.mid else 0f
                                    }
                                    c.consume()
                                }
                                PointerEventType.Move, PointerEventType.Enter -> when {
                                    pressed && scrub -> {
                                        finger = y
                                        if (side(y, g.h) != landed) roamed = true
                                        c.consume()
                                    }
                                    // A mouse drag that took the band scrolls the conversation, its
                                    // middle following the mouse; any other scrolls the ruler only.
                                    pressed -> {
                                        val dy = c.position.y - from
                                        if (!dragged && abs(dy) > dragStart) {
                                            dragged = true
                                            hoverNow.intValue = -1
                                            if (grabbed) {
                                                if (ready) setStart(at)
                                                val start = DragInteraction.Start()
                                                held = start
                                                dragsNow?.tryEmit(start)
                                            }
                                        }
                                        if (dragged && grabbed) {
                                            grab = c.position.y - hold
                                        } else if (dragged && ready) {
                                            browse(fromStart - dy / g.step)
                                        }
                                        c.consume()
                                    }
                                    c.type == PointerType.Mouse -> {
                                        hoverNow.intValue = if (ready) g.nearest(y, at, slop) else -1
                                        val b = placeNow
                                        overBand = ready && b != null && y >= b.top - bandSlop && y <= b.top + b.h + bandSlop
                                    }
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
                                    } else if (grabbed && dragged) {
                                        letGo(cancelled, follows = true)
                                    } else if (!dragged && !cancelled && ready) {
                                        // A click jumps, on the band as anywhere else.
                                        val pick = g.nearest(y, at, slop)
                                        if (pick >= 0) jump(pick)
                                    }
                                    grabbed = false
                                }
                                PointerEventType.Exit -> if (!pressed) {
                                    hoverNow.intValue = -1
                                    overBand = false
                                }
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
                    letGo(cancelled = true, follows = false)
                    hoverNow.intValue = -1
                    overBand = false
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize().clipToBounds()) {
            if (!shown) return@Canvas
            val h = size.height
            val w = size.width
            val inset = (if (touch) 5.dp else 3.dp).toPx()
            val th = (if (touch) 5.dp else 3.dp).toPx()
            val grow = 2.dp.toPx()
            val radius = CornerRadius(1.dp.toPx())
            val range = geo.stretch.range(s.toDouble(), geo.n)
            fun ticks() {
                for (i in range) {
                    if (i == current || i == tip) continue
                    drawRoundRect(tickColor, Offset(inset, geo.tickY(i, s) - th / 2f), Size(w - 2 * inset, th), radius)
                }
            }
            // Outside the band, the ticks; more lies beyond an end, so it fades out there.
            fun outside() {
                ticks()
                val fade = FADE.toPx()
                if (s > 0.05f) drawRect(Brush.verticalGradient(listOf(strip, strip.copy(alpha = 0f)), 0f, fade), Offset.Zero, Size(w, fade))
                if (s < geo.maxStart - 0.05f) {
                    drawRect(Brush.verticalGradient(listOf(strip.copy(alpha = 0f), strip), h - fade, h), Offset(0f, h - fade), Size(w, fade))
                }
            }
            if (place == null) {
                outside()
            } else {
                // The band, a tinted thumb the full width of the strip: its ticks keep
                // their colour over the tint, and a thin edge in the same green outlines it.
                clipRect(0f, place.top, w, place.top + place.h, ClipOp.Difference) { outside() }
                val line = BAND_BORDER.toPx()
                val corner = CornerRadius(BAND_RADIUS.toPx())
                val at = Offset(line / 2f, place.top + line / 2f)
                val box = Size(w - line, place.h - line)
                drawRoundRect(bandColor.copy(alpha = BAND_ALPHA), at, box, corner)
                clipRect(0f, place.top, w, place.top + place.h) { ticks() }
                drawRoundRect(bandColor, at, box, corner, style = Stroke(line))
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

/** Where the stretch starts and how it got there; one per list. */
private class StretchView {
    /** The stretch's first message (fractional while it moves); NaN until the ruler is measured. */
    var start by mutableFloatStateOf(Float.NaN)

    /** Where a glide is going; NaN when none. */
    var target = Float.NaN
    var glide: Job? = null

    /**
     * The person moved the stretch (wheel, drag, an end held) away from where following would
     * put it: the tail's own scrolling leaves it there.
     */
    var browsed = false
}

/**
 * The band as drawn, in pixels from the strip's top: [mid] the middle of the rows on
 * screen on the ruler, [top] and [h] the band drawn for them (at least [BAND_MIN]).
 */
private class BandPlace(val mid: Float, val top: Float, val h: Float)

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
private val TIP_GAP = 4.dp

/**
 * The band, a tinted thumb: the brand green at [BAND_ALPHA] over the strip, a
 * [BAND_BORDER] edge in the same green, [BAND_RADIUS] corners, the full width of
 * the strip and never shorter than [BAND_MIN], in light and dark.
 */
internal val BAND_MIN = 24.dp
internal const val BAND_ALPHA = 0.28f
internal val BAND_BORDER = 1.dp
internal val BAND_RADIUS = 5.dp

/** How near the band a mouse press takes it. */
internal val BAND_SLOP = 3.dp

/**
 * A dragged band stops this near an end of the strip, and pushed on toward it the
 * stretch rolls, at full speed this much further.
 */
private val BAND_PUSH = 16.dp
private val BAND_PUSH_RAMP = 32.dp

/** Passes the conversation takes to settle under a resting dragged band, as rows lay out. */
private const val SETTLE_PASSES = 3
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

const val RULER_TAG: String = "conversationRuler"
const val RULER_TIP_TAG: String = "conversationRulerTip"
const val RULER_LABEL: String = "Your messages"

/** For tests: the messages before the ruler's stretch and after it, counted whole. */
internal val RulerEarlierKey = SemanticsPropertyKey<Int>("RulerEarlier")
internal val RulerNewerKey = SemanticsPropertyKey<Int>("RulerNewer")

/** For tests: the band as drawn, its top and height in pixels; absent while it is not drawn. */
internal val RulerBandKey = SemanticsPropertyKey<Pair<Float, Float>>("RulerBand")

/**
 * The track the band runs on, as a scroll bar's: a shade darker than the conversation, by night and by day. By day the lowest tier is pure white, and
 * that stood as a white strip down the side of every conversation. On a phone it is the conversation's own ground.
 */
internal fun rulerTrack(touch: Boolean, scheme: ColorScheme): Color = when {
    touch -> scheme.surface
    scheme.surface.luminance() > 0.5f -> scheme.surfaceContainerLow
    else -> scheme.surfaceContainerLowest
}
