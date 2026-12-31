package com.silencelen.huginn.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.system.TextButton
import com.silencelen.huginn.ui.system.focusMark
import com.silencelen.huginn.ui.work.PulseDot
import com.silencelen.huginn.ui.work.SettledDot

// The first screen of Overview: what a session does now, its last day as a picture, and three figures. What it says is made in
// OverviewWords, and what is drawn in OverviewPicture; here it is only put on the screen.

/** What of Overview is open. A shell keeps it beside the list's place, so that whoever comes back finds it as it was. */
@Stable
class OverviewOpen(more: Boolean = false, life: Boolean = false) {
    /** Everything else that is known, below the notes. */
    var more by mutableStateOf(more)

    /** All of the session's time in the picture, and not only its last day. */
    var life by mutableStateOf(life)

    companion object {
        val Saver = listSaver<OverviewOpen, Boolean>({ listOf(it.more, it.life) }, { OverviewOpen(it[0], it[1]) })
    }
}

internal val OVERVIEW_EDGE = 18.dp

/** Lines of text do not run across a wide window. */
internal val OVERVIEW_WIDE = 760.dp

private val INSIDE = Modifier.widthIn(max = OVERVIEW_WIDE).fillMaxWidth().padding(horizontal = OVERVIEW_EDGE)

/** What it does at this moment. */
@Composable
internal fun NowLine(facts: OverviewFacts, nowMs: Long) = Row(INSIDE.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
    val goesOn = facts.goesOn(nowMs)
    // Until the first answer nobody knows whether it waits or rests: its place is kept, and nothing is said for that moment.
    val yet = facts.awaited && !facts.standing.unanswered && !facts.asks && facts.runs != true
    Row(if (yet) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier, verticalAlignment = Alignment.CenterVertically) {
        if (!facts.asks && (facts.runs == true || goesOn?.now == true && goesOn.helpers > 0)) PulseDot(MaterialTheme.colorScheme.primary) else SettledDot()
        Spacer(Modifier.width(9.dp))
        Text(OverviewWords.now(facts, nowMs), Modifier.testTag("overview.now"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ------------------------------------------------------------------- the picture

private val HELPERS_TALL = 44.dp
private val STRIP_TALL = 28.dp
private val GAP = 4.dp
private val TICK = 4.dp

/** One helper alone is no tower. */
private const val FEW = 3

/** Beside four hundred of them one is still seen. */
private val LEAST_TALL = 2.dp

/**
 * The last day of a session, or all of it. While it is counted for the first time its place is kept free. A session that ever had
 * helpers keeps the room for them on a day without; its first one makes the picture taller, but not while somebody writes ([held]).
 */
@Composable
internal fun TimeBlock(facts: OverviewFacts, nowMs: Long, open: OverviewOpen, held: () -> Boolean) = BoxWithConstraints(INSIDE.padding(top = 12.dp)) {
    val maxWidth = maxWidth
    val wide = maxWidth.value.toInt()
    val goesOn = facts.goesOn(nowMs)
    val startedAt = facts.startedAt
    val hasDay = goesOn == null || OverviewPicture.hasDay(startedAt, goesOn.toS)
    val drawn = remember(facts.picture, goesOn, startedAt, open.life, wide) {
        facts.picture?.let { p -> goesOn?.let { OverviewPicture.of(p, it, startedAt, open.life, wide) } }
    }
    val helped = facts.agents.let { it == null || it > 0 } || (drawn?.most ?: 0) > 0
    val room = remember { booleanArrayOf(helped) }
    if (!held()) room[0] = helped
    // By its moment, and not by its place: the parts change with every answer.
    var shownAt by remember(open.life) { mutableStateOf<Long?>(null) }
    val shown = shownAt?.let { drawn?.partAt(it) }
    val title = if (drawn?.whole == true) OverviewWords.sinceItBegan(drawn, startedAt) else OverviewWords.DAY
    Column {
        val other = @Composable { if (drawn != null && hasDay) TextButton(onClick = { open.life = !open.life }) { Text(if (open.life) "Last 24 hours" else "Since it began") } }
        // Large letters have no room for both in one line.
        val large = maxWidth / LocalDensity.current.fontScale < 280.dp
        if (large) Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Box(Modifier.offset(x = (-12).dp)) { other() }
        } else Row(Modifier.fillMaxWidth().heightIn(min = maxOf(40.dp, LocalMinimumInteractiveComponentSize.current)), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            other()
        }
        Spacer(Modifier.height(6.dp))
        // Time goes from left to right, also where the writing does not.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            if (drawn == null) {
                val line = MaterialTheme.colorScheme.outlineVariant
                Canvas(Modifier.fillMaxWidth().height((if (room[0]) HELPERS_TALL + GAP else 0.dp) + STRIP_TALL + TICK)) { drawRect(line, Offset(0f, size.height - (TICK + 1.dp).toPx()), Size(size.width, 1.dp.toPx())) }
                // Where the hours come.
                Text(" ", style = MaterialTheme.typography.bodySmall)
            }
            else Picture(drawn, title, room[0], shown, onShow = { shownAt = it })
        }
        Spacer(Modifier.height(10.dp))
        Legend(helpers = facts.agents.let { it == null || it > 0 })
        Spacer(Modifier.height(8.dp))
        Box {
            val style = MaterialTheme.typography.bodyMedium
            val longest = remember(drawn) { OverviewWords.longest(drawn) }
            for (line in longest) Text(line, Modifier.alpha(0f).clearAndSetSemantics { }, style = style)
            if (drawn != null) Text(
                shown?.let { OverviewWords.part(it, drawn) } ?: OverviewWords.sentence(drawn, goesOn?.takeIf { it.rests }?.restsAt),
                Modifier.testTag("overview.said"), style = style,
            )
        }
    }
}

/** What waits is as tall as what works, and lighter; rest is a line at the foot, in the same grey. */
@Composable
private fun waiting(): Color = MaterialTheme.colorScheme.outline
private val REST_TALL = 2.dp

/** As much of the picture as the tip of a finger covers to each side, and the point of an arrow. */
private val FINGER = 20.dp
private val POINTER = 3.dp

@Composable
private fun Picture(p: TimePicture, title: String, helped: Boolean, shown: PicturePart?, onShow: (Long?) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (work, wait, helpers) = Triple(scheme.primary, waiting(), scheme.secondary)
    val line = scheme.outlineVariant
    val picture by rememberUpdatedState(p)
    val now by rememberUpdatedState(shown)
    val show by rememberUpdatedState(onShow)
    /** The next part to the one that is shown, or the last one of all. */
    fun step(by: Int) {
        val at = now?.let { s -> picture.parts.indexOfFirst { it.from == s.from } } ?: -1
        show(picture.parts.getOrNull(if (at < 0) picture.parts.lastIndex else (at + by).coerceIn(picture.parts.indices))?.from)
    }
    val room = if (helped) HELPERS_TALL + GAP else 0.dp
    // Of a longer time the columns are the picture, and helpers stand over them; of one day it is the other way round.
    val tall = if (!helped) 0.dp else if (p.columns) 26.dp else HELPERS_TALL
    Column(
        Modifier.fillMaxWidth().testTag("overview.picture")
            .onFocusChanged { if (it.isFocused) step(0) else if (now != null) show(null) }
            .onKeyEvent { e ->
                val by = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> return@onKeyEvent false }
                if (e.type == KeyEventType.KeyDown) step(by)
                true
            }
            .focusable()
            .pointerInput(Unit) {
                fun at(x: Float) = picture.near(x, size.width, POINTER.toPx())?.middle
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent()
                        val c = e.changes.first()
                        if (c.type == PointerType.Mouse) when (e.type) {
                            PointerEventType.Enter, PointerEventType.Move -> show(at(c.position.x))
                            PointerEventType.Exit -> show(null)
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                fun at(x: Float) = picture.near(x, size.width, FINGER.toPx())
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (down.type == PointerType.Mouse) return@awaitEachGesture
                    // A finger is wider than a quarter of an hour: moved to the side it goes through all of them.
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (drag != null) {
                        show(at(drag.position.x)?.middle)
                        horizontalDrag(drag.id) { show(at(it.position.x)?.middle); it.consume() }
                    } else currentEvent.changes.firstOrNull { it.id == down.id }?.takeIf { !it.pressed && !it.isConsumed }?.let { up ->
                        up.consume()
                        val to = at(up.position.x)
                        show(to?.takeIf { it.from != now?.from }?.middle)
                    }
                }
            }
            .semantics {
                contentDescription = "$title, as a picture"
                stateDescription = shown?.let { OverviewWords.part(it, p) }.orEmpty()
                customActions = listOf(CustomAccessibilityAction("Earlier part") { step(-1); true }, CustomAccessibilityAction("Later part") { step(1); true })
            },
    ) {
        Canvas(Modifier.fillMaxWidth().height(room + STRIP_TALL + TICK)) {
            val span = (p.to - p.from).toFloat()
            fun x(at: Long) = (at - p.from) / span * size.width
            val foot = size.height - TICK.toPx()
            val high = tall.toPx()
            fun Color.lit(yes: Boolean) = if (yes) this else copy(alpha = alpha * 0.35f)
            fun Color.of(from: Long, to: Long) = lit(shown == null || (from < shown.to && to > shown.from))
            if (helped) for (h in p.helpers) column(helpers.lit(shown == null || h.within(shown)), x(h.from), x(h.to), high, maxOf(LEAST_TALL.toPx(), high * h.most / maxOf(p.most, FEW)), split = !p.columns)
            // Nothing but this line: it is at rest, or nothing is known of the time.
            drawRect(line, Offset(0f, foot - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
            val strip = foot - (if (helped) high + GAP.toPx() else 0f)
            for (bar in p.bars(size.width / density, strip / density)) {
                val color = (if (bar.doing == Doing.WORK) work else wait).of(bar.part.from, bar.part.to)
                val (a, b) = bar.from * size.width to bar.to * size.width
                if (bar.doing == Doing.REST) drawRect(color, Offset(a, foot - REST_TALL.toPx()), Size(b - a, REST_TALL.toPx()))
                else block(color, a, b, foot - strip * bar.foot, strip * (bar.top - bar.foot), if (p.columns) 0.5.dp.toPx() else 0f)
            }
            for (m in p.marks) drawRect(line, Offset(x(m.at), foot), Size(1.dp.toPx(), TICK.toPx()))
        }
        Hours(p)
    }
}

private fun TimePicture.near(x: Float, wide: Int, reach: Float): PicturePart? {
    val each = (to - from).toDouble() / maxOf(1, wide)
    return partNear(from + (each * x.coerceIn(0f, wide.toFloat())).toLong(), (each * reach).toLong())
}
private val PicturePart.middle: Long get() = from + (to - from) / 2

/** [air]: what is left free of it before the next one. */
private fun DrawScope.block(color: Color, from: Float, to: Float, foot: Float, tall: Float, air: Float = 0f) =
    drawRect(color, Offset(from, foot - tall), Size(maxOf((to - from) / 2, to - from - air), tall))

/** With a little air to the next one. A wide one is drawn as several ([split]): one helper for an hour is no wall. */
private fun DrawScope.column(color: Color, from: Float, to: Float, foot: Float, tall: Float, split: Boolean) {
    if (tall <= 0) return
    val n = if (split) maxOf(1, ((to - from) / 9.dp.toPx()).toInt()) else 1
    val each = (to - from) / n
    val air = minOf(1.dp.toPx(), each / 4)
    for (i in 0 until n) drawRoundRect(color, Offset(from + i * each, foot - tall), Size(each - air, tall), CornerRadius(minOf(1.dp.toPx(), each / 4)))
}

/** The words of time under the picture, each at its place, as many as there is room for. */
@Composable
private fun Hours(p: TimePicture) {
    val end = if (p.now) "now" else TimeWords.time(p.to * 1000, localTimeFormat(p.to * 1000))
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Layout({ (p.marks.map { it.word } + end).forEach { Text(it, style = style, color = color, maxLines = 1) } }, Modifier.fillMaxWidth().clearAndSetSemantics { }) { texts, room ->
        val laid = texts.map { it.measure(room.copy(minWidth = 0)) }
        val wide = room.maxWidth
        layout(wide, laid.maxOf { it.height }) {
            val last = laid.last()
            last.place(wide - last.width, 0)
            var free = 0
            p.marks.forEachIndexed { i, m ->
                val word = laid[i]
                val at = ((m.at - p.from).toFloat() / (p.to - p.from) * wide - word.width / 2f).toInt().coerceAtLeast(0)
                if (at >= free && at + word.width + 10.dp.roundToPx() <= wide - last.width) { word.place(at, 0); free = at + word.width + 10.dp.roundToPx() }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(helpers: Boolean) = FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val scheme = MaterialTheme.colorScheme
    val wait = waiting()
    Sign("Working") { block(scheme.primary, 0f, size.width, size.height, size.height) }
    Sign("Waiting for you") { block(wait, 0f, size.width, size.height, size.height) }
    // Its line stands where it stands in the picture.
    Sign("Resting") { block(wait, 0f, size.width, size.height, REST_TALL.toPx()) }
    if (helpers) Sign("Helpers") { listOf(0.5f, 1f, 0.75f).forEachIndexed { i, h -> val w = size.width / 3; column(scheme.secondary, i * w, (i + 1) * w, size.height, size.height * h, split = false) } }
}

@Composable
private fun Sign(what: String, draw: DrawScope.() -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Canvas(Modifier.size(11.dp), draw)
    Spacer(Modifier.width(7.dp))
    Text(what, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ------------------------------------------------------------------- the figures

/** How much of the week, what it cost, how many helpers: side by side, or in lines where there is no room for that. Their place is kept free until they come. */
@Composable
internal fun FiguresBlock(facts: OverviewFacts, nowMs: Long) = BoxWithConstraints(INSIDE.padding(top = 14.dp, bottom = 10.dp).testTag("overview.figures").then(if (facts.awaited) Modifier.alpha(0f).clearAndSetSemantics { } else Modifier)) {
    val all = OverviewWords.figures(facts, nowMs)
    val room = maxWidth / LocalDensity.current.fontScale
    // The picture over them is of the last day, and they are not.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(OverviewWords.WHOLE, style = MaterialTheme.typography.titleMedium)
    if (room < 320.dp) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { all.forEach { InLine(it) } }
    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // The money needs the most room; in a wide window all have enough.
        all.zip(if (room < 560.dp) listOf(1f, 1.3f, 0.8f) else listOf(1f, 1f, 1f)).forEach { (figure, share) -> Standing(figure, if (figure === all.first()) OverviewWords.WEEK_WHY else "", Modifier.weight(share)) }
    }
    }
}

@Composable
private fun Standing(f: OverviewFigure, longest: String, modifier: Modifier) = Column(modifier.clearAndSetSemantics { text = AnnotatedString(f.said) }) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    Row {
        // As tall as a figure, also where there is none.
        Text("", Modifier.alignByBaseline(), style = MaterialTheme.typography.titleLarge)
        f.about?.let { Text("$it ", Modifier.alignByBaseline(), style = small, color = quiet) }
        Text(f.value, Modifier.alignByBaseline(), style = if (f.known) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall, color = if (f.known) MaterialTheme.colorScheme.onSurface else quiet)
    }
    Box {
        Text(longest, Modifier.alpha(0f), style = small)
        Text(f.words, style = small, color = quiet)
    }
}

@Composable
private fun InLine(f: OverviewFigure) {
    val big = MaterialTheme.typography.titleMedium.toSpanStyle().copy(color = if (f.known) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    Text(
        buildAnnotatedString { f.about?.let { append("$it ") }; withStyle(big) { append(f.value) }; append(f.said.substringAfter(f.value)) },
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ------------------------------------------------------------------- the rest

@Composable
internal fun MoreRow(open: Boolean, onClick: () -> Unit) = Row(
    Modifier.widthIn(max = OVERVIEW_WIDE).fillMaxWidth().focusMark(inset = 2.dp).clickable(role = Role.Button, onClick = onClick).semantics { stateDescription = if (open) "Open" else "Closed" }
        .heightIn(min = 56.dp).padding(horizontal = OVERVIEW_EDGE, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(if (open) "Less" else "More", style = MaterialTheme.typography.titleMedium)
        Text(OverviewWords.MORE_HINT, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.width(12.dp))
    Icon(if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Everything that is counted, each with what it is. */
@Composable
internal fun MoreFacts(all: List<Pair<String, String>>) = BoxWithConstraints(INSIDE.padding(top = 4.dp, bottom = 14.dp).testTag("overview.more")) {
    val beside = maxWidth / LocalDensity.current.fontScale >= 300.dp
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        all.forEach { (what, value) ->
            val name = @Composable { m: Modifier -> Text(what, m, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (beside) Row(Modifier.semantics(mergeDescendants = true) { }) { name(Modifier.weight(0.45f)); Spacer(Modifier.width(14.dp)); Text(value, Modifier.weight(0.55f), style = MaterialTheme.typography.bodyMedium) }
            else Column(Modifier.semantics(mergeDescendants = true) { }) { name(Modifier); Text(value, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
