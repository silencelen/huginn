package com.silencelen.huginn.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.work.PulseDot
import com.silencelen.huginn.ui.work.SettledDot

// ⚠ OPENING A SESSION NEVER MOVES ITS CONVERSATION (F3, the phone's port of the
// desktop's E20). "flickering/ui shifting when navigating to a session ... we should
// have the loading bar live inside the top predefined header, so wether its there or
// not it doesnt effect the chat." The phone's session screen opened through three
// shifts: the pills and the work line arriving in a band ABOVE the list (pushing
// every row down), the ruler's column arriving after the first page (narrowing the
// list and re-wrapping every row), and the history loading line over the list's top.
// These pieces lay the conversation area out so that none of that moves it; the
// phone's screen is in `:app`, which has no Compose test runner, so they live here
// and PhoneSessionShiftTest measures them in the phone's arrangement.
//
// ⚠ THE WORK LINE SITS ABOVE THE INPUT BOX (F3c, 12-06: "lets also move the status
// line on mobile back to above the chat input box like it is on desktop"). F3 laid it
// in the band over the top edge, under the pills; it is over the BOTTOM edge now,
// just above the suggestion chips and the composer, as the desktop's status line since
// F5b, in a fixed room of its own below the list's last row. The pills keep the top,
// in a room of their own height. PhoneStatusLineTest measures it.

/**
 * A session's fixed header (the tabs and the context strip) with the history
 * loading line ON its bottom edge, over the header's own last pixels: the header
 * is the same height with the line or without it, and the line never lies over
 * the conversation it is loading.
 */
@Composable
fun SessionHeaderFrame(load: EarlierLoad, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth(), content = content)
        EarlierLoadingLine(load, Alignment.BottomCenter)
    }
}

/**
 * The conversation area: [content] (the list, or the spinner or empty state
 * before it) beside the ruler's lane.
 *
 * The lane is [rulerRoom] wide from the FIRST FRAME, whether or not the [ruler]
 * has arrived: the person index lands after the first page, and a lane that
 * opened then took its width out of the list under the reader. Zero where no
 * ruler is ever drawn (an agent's stream). [ruler] draws at that same width
 * ([RULER_TOUCH_WIDTH] on a phone).
 */
@Composable
fun ConversationFrame(
    ruler: (@Composable () -> Unit)?,
    rulerRoom: Dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Row(modifier) {
        Box(Modifier.weight(1f).fillMaxHeight(), content = content)
        when {
            ruler != null -> ruler()
            rulerRoom > 0.dp -> Spacer(Modifier.width(rulerRoom).fillMaxHeight())
        }
    }
}

/**
 * The band of pills, laid OVER the conversation's top edge, never above it: it
 * comes and goes with the agents list, and in a row above the list each arrival
 * pushed every row down under the reader. The list keeps [conversationBandRoom]
 * above its first row at all times, so at the very top of a conversation the band
 * never covers a row. The work line is not in it since F3c: see [ConversationFoot].
 */
@Composable
fun BoxScope.ConversationBand(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.align(Alignment.TopStart).fillMaxWidth().testTag(CONVERSATION_BAND_TAG), content = content)
}

/**
 * The work line's place (F3c): OVER the conversation's BOTTOM edge, just above the
 * suggestion chips and the input box, as the desktop draws its status line. The
 * list keeps [workLineRoom] below its last row only while the line is drawn (F5d,
 * 12-06: "margin only while it shows"; idle, the last row sits right above the
 * chips): at the end it never covers the last row (FollowNewest keeps the end as
 * it comes), and higher up the conversation scrolls under it, so it is drawn on an
 * opaque strip. The caller draws it only while there is something to say.
 *
 * A background, not a Surface: a Surface takes the pointer, and a drag that starts
 * on the line belongs to the list (the line is not a control).
 */
@Composable
fun BoxScope.ConversationFoot(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .testTag(CONVERSATION_FOOT_TAG),
        content = content,
    )
}

/**
 * What the session is doing, as ONE sentence on ONE line ([WorkSummary.sentence]):
 * the spinner's words while a turn runs, "background work" after it. Not a
 * control: the agents and shells behind it are the pills' and the Screen tab's.
 * The phone draws it in [ConversationFoot].
 *
 * @param live whether the dot breathes: background work alone gets the quiet dot.
 */
@Composable
fun WorkLine(sentence: String, live: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = WORK_LINE_PAD_V).testTag(WORK_LINE_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (live) PulseDot(MaterialTheme.colorScheme.primary) else SettledDot()
        Spacer(Modifier.width(8.dp))
        Text(
            sentence,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The room the conversation keeps above its first row for [ConversationBand]: the
 * pills' one row (E14), and since F3c nothing else (the work line has its own room
 * at the bottom, [workLineRoom]). Kept whether or not a band is shown, so the band
 * coming or going moves nothing.
 *
 * The row's line is MEASURED, the way a Text in that style lays out here: a single
 * line follows the font's own metrics on one platform and the style's line height
 * on another, and the font scale moves both.
 */
@Composable
fun conversationBandRoom(): Dp {
    val type = MaterialTheme.typography
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    return remember(measurer, type, density) {
        with(density) { measurer.lineOf(type.labelSmall).toDp() + STRIP_ROW_PADS }
    }
}

/**
 * The room the conversation keeps below its last row for [ConversationFoot]: the
 * work line's one line and its padding, measured as [conversationBandRoom]'s row
 * is. The caller keeps it only while the line is drawn (F5d), so an idle
 * conversation's last row sits right above the chips.
 */
@Composable
fun workLineRoom(): Dp {
    val type = MaterialTheme.typography
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    return remember(measurer, type, density) {
        with(density) { measurer.lineOf(type.labelMedium).toDp() + WORK_LINE_PAD_V * 2 }
    }
}

/** One line of [style], in pixels. */
private fun TextMeasurer.lineOf(style: TextStyle): Int = measure(AnnotatedString(LINE_SAMPLE), style, maxLines = 1).size.height

private const val LINE_SAMPLE = "Main"

/** The pills' row around its text ([StreamPickerRow]): 6 dp above and below the row, 4 dp inside each chip. */
private val STRIP_ROW_PADS = 20.dp

/** The work line's padding above and below its one line. */
private val WORK_LINE_PAD_V = 6.dp

/** The band laid over the conversation's top edge. */
const val CONVERSATION_BAND_TAG: String = "conversationBand"

/** The strip laid over the conversation's bottom edge, holding the work line. */
const val CONVERSATION_FOOT_TAG: String = "conversationFoot"

/** The one-sentence work line. */
const val WORK_LINE_TAG: String = "workLine"
