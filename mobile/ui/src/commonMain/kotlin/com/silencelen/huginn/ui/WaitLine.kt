package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Constraints
import com.silencelen.huginn.data.ServerClock
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.system.TextButton
import com.silencelen.huginn.ui.theme.StateKind
import com.silencelen.huginn.ui.theme.stateColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge

/** The clock that says how long a question still waits: the server's. A test brings its own. */
val LocalServerClock = staticCompositionLocalOf { ServerClock.app }

/** Whether anybody can see the screen now: nothing counts on behind one that is off. The phone says so; a window is there. */
val LocalScreenShown = staticCompositionLocalOf<StateFlow<Boolean>> { MutableStateFlow(true) }

/** What [says] of a question that waits until [untilMs], at each time when it says something else ([next]: in so many ms, null for never). */
@Composable
private fun <T> rememberWaiting(untilMs: Long?, next: (now: Long) -> Long?, says: (now: Long) -> T): T {
    val clock = LocalServerClock.current
    val shown = LocalScreenShown.current
    val on = remember(untilMs, clock) { mutableStateOf(says(clock.nowMs())) }
    if (untilMs != null) LaunchedEffect(untilMs, clock, shown) {
        while (true) {
            shown.first { it }
            val put = clock.put.value
            on.value = says(clock.nowMs())
            val left = next(clock.nowMs())
            // Once its time is up that changes only if the clock turns out to be wrong. Sooner than the words do where it is put right meanwhile.
            val right = clock.put.filter { it != put }
            if (left == null) right.first() else merge(right, flow { delay(left.coerceAtMost(LOOK_MS)); emit(put) }).first()
        }
    }
    return on.value
}

/** Whether the time of a question that waits until [untilMs] is up. */
@Composable
internal fun rememberTimeIsUp(untilMs: Long?): Boolean =
    rememberWaiting(untilMs, next = { now -> untilMs?.minus(now)?.takeIf { it > 0 } }) { now -> untilMs != null && now >= untilMs }

private data class Waits(val line: String, val short: String, val spoken: String, val soon: Boolean)

/**
 * Until when a question waits, and how much of that is left.
 *
 * ⚠ IT TAKES THE SAME ROOM FROM THE FIRST FRAME ON, whatever it says: that of the longest it can say, also where nothing is known yet.
 * The end is known a moment after the question, and a line that came or grew then would make the card higher, which is a card that has
 * moved to whatever guards its answers ([PressGround]), and would do so again with every row the countdown takes or leaves.
 *
 * A screen reader is told until when, once, and once that the time is up. The seconds are for the eye.
 */
@Composable
internal fun WaitLine(untilMs: Long?, modifier: Modifier = Modifier) {
    val clock = LocalServerClock.current
    val fmt = remember(untilMs) { localTimeFormat(untilMs ?: clock.nowMs()) }
    val on = rememberWaiting(untilMs, next = { WaitWords.nextIn(untilMs, it) }) { now ->
        Waits(WaitWords.line(untilMs, now, fmt), WaitWords.short(untilMs, now), WaitWords.spoken(untilMs, now, fmt), untilMs != null && untilMs - now < 60_000)
    }
    val style = MaterialTheme.typography.labelMedium
    val all = remember(fmt) { WaitWords.all(fmt) }
    val color = if (on.soon) stateColor(StateKind.NEEDS_YOU) else MaterialTheme.colorScheme.onSurfaceVariant
    Layout({
        (all + WaitWords.allShort).forEach { Text(it, style = style) }
        Text(on.line, style = style, color = color)
        Text(on.short, style = style, color = color)
    }, modifier.fillMaxWidth().testTag("question.waits").clearAndSetSemantics { text = AnnotatedString(on.spoken); liveRegion = LiveRegionMode.Polite }) { them, room ->
        fun high(of: List<Measurable>) = of.maxOf { it.maxIntrinsicHeight(room.maxWidth) }
        val whole = them.subList(0, all.size)
        // With large letters, or in a very narrow window, it would push what it is about out of view.
        val fits = high(whole) <= maxOf(ROOM.roundToPx(), them[0].maxIntrinsicHeight(Constraints.Infinity))
        val line = them[them.size - if (fits) 2 else 1].measure(room.copy(minWidth = 0, minHeight = 0))
        layout(room.maxWidth, maxOf(high(if (fits) whole else them.subList(all.size, them.size - 2)), line.height)) { line.placeRelative(0, 0) }
    }
}

/** Two rows of ordinary letters. */
private val ROOM = 36.dp

private const val LOOK_MS = 5_000L

/** In the place of a question that has ended by itself: what became of it, until somebody has read that or the next one is asked. */
@Composable
fun QuestionEndCard(end: QuestionEnd, compact: Boolean = true, onClose: () -> Unit) = Grounded(end) { ground ->
    CardSurface(promptCardMetrics(compact), ground) {
        Column(Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 4.dp).testTag("question.end")) {
            Text(WaitWords.ended(end, remember(end) { localTimeFormat(end.untilMs) }), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (end.asked.isNotEmpty()) {
                Text(end.asked, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp))
            }
            TextButton(onClick = { ground.answer(onClose) }, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.align(Alignment.End).testTag("question.end.close")) { Text("Close") }
        }
    }
}
