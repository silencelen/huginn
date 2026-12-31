package com.silencelen.huginn.desktop.ui.common

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.RowTimeTooltip
import com.silencelen.huginn.ui.SessionNeeds
import com.silencelen.huginn.ui.TimeWords

/**
 * Hover text, and the one desktop affordance with no phone equivalent at all: a
 * pointer can ask a question of a thing without doing anything to it.
 *
 * That is what makes it the right home for STATE. This app draws state as 7px
 * dots and one-letter suffixes on purpose (house rule: subtle in-vernacular marks,
 * never loud badges), and the standing objection to a subtle mark is that nobody
 * can learn what it means. On a phone the answer is a legend, which costs a row of
 * chrome forever. On a desktop the answer is here: the mark stays small and the
 * pointer carries the sentence.
 *
 * EVERYTHING A TIP SAYS COMES OFF THE ROW. The formatters below take only fields
 * the daemon already sent and the current clock; none of them guesses, and a field
 * that is absent produces a shorter sentence rather than a plausible one.
 */
@Composable
fun Tip(
    text: String,
    modifier: Modifier = Modifier,
    /** Whether there is anything to say just now: a name that is cut has its whole self to show, and one that is not says nothing twice. */
    wanted: Boolean = true,
    content: @Composable () -> Unit,
) = Tip({ text }, modifier, wanted, content)

/** The same for words with an age in them: they are said as they are when the tip comes up. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Tip(
    says: () -> String,
    modifier: Modifier = Modifier,
    wanted: Boolean = true,
    content: @Composable () -> Unit,
) {
    // A blank tip must not become an empty popup that flickers under the cursor.
    if (says().isBlank()) {
        Box(modifier) { content() }
        return
    }
    // ⚠ A WINDOW CAN GO FROM UNDER THE POINTER (2026-12-28). Put away with the pointer on the rail, it is never told that the pointer has left,
    // and it came back with the tip over a session's name until the pointer moved in it. So a tip goes when its window loses the keyboard, and
    // comes with the next word of the pointer. Over a window that did not have the keyboard before either, it shows as ever.
    val window = LocalWindowInfo.current
    var gone by remember { mutableStateOf(false) }
    TooltipArea(
        // ⚠⚠ DisableSelection, AND IT IS WHAT STOPS THE CLIENT CRASHING. A
        // tooltip composes in its own layout root but inherits this one's
        // composition locals — including the transcript's `LocalSelectionRegistrar`,
        // because every row this wraps sits inside `SessionView`'s
        // `SelectionContainer`. A `Text` in here therefore registers as a
        // SELECTABLE of that selection, and the next press that starts a drag
        // makes the selection manager sort its selectables by position: one
        // `localPositionOf` across two roots that share no ancestor, which
        // throws "layouts are not part of the same hierarchy" and takes the
        // window with it. Hover a message, then drag — ordinary, and fatal
        // between 1.4.0 and 1.5.1. See OverlaysDisableSelectionTest.
        //
        // Only the TOOLTIP. `content` below is the row being hovered; it is in
        // the transcript's own hierarchy and must stay selectable.
        tooltip = { DisableSelection {
            LaunchedEffect(window) {
                var had = window.isWindowFocused
                snapshotFlow { window.isWindowFocused }.collect { if (had && !it) gone = true; had = it }
            }
            if (wanted && !gone) TipCard(says())
        } },
        modifier = if (!gone) modifier else modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                // Compose says by itself where the pointer was last whenever something under it changes, and that is no word of the pointer.
                var at: Offset? = null
                while (gone) {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    if (e.type != PointerEventType.Move && e.type != PointerEventType.Enter) continue
                    val now = e.changes.first().position
                    if (at != null && now != at) gone = false
                    at = now
                }
            }
        },
        // 400ms: long enough that sweeping the pointer across a list does not
        // trail popups, short enough to feel like an answer rather than a wait.
        delayMillis = 400,
        // ⚠ THE OFFSET IS SHARED WITH THE LINK PEEK'S, and it must differ from
        // it: both popups are reachable at one cursor — this wraps every
        // transcript row, the peek wraps a link inside one — and they used to sit
        // at the same point, so this card covered the URL. See [CursorOverlays].
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = CursorOverlays.ROW_TIP),
        content = content,
    )
}

/** As wide as a tooltip may get before it stops being a tooltip. */
private val TIP_MAX_WIDTH = 320.dp

@Composable
private fun TipCard(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(6.dp),
        tonalElevation = 8.dp,
        modifier = Modifier
            .widthIn(max = TIP_MAX_WIDTH)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)),
    ) {
        Text(
            text,
            style = DeskType.rowMeta,
            color = MaterialTheme.colorScheme.onSurface,
            // ⚠ THE CAP GOES ON THE TEXT, NOT ONLY ON THE CARD. A tooltip composes
            // in a Popup, which measures its content against the WINDOW rather
            // than against the anchor — so the `Text` laid out at its full
            // single-line intrinsic width and the card's `widthIn` then clipped
            // it. The rail's Pages tip rendered as "…and the one you hand to",
            // with no ellipsis and no second line: a sentence cut mid-phrase,
            // which is worse than no tooltip. Capped here it has to WRAP.
            modifier = Modifier
                .widthIn(max = TIP_MAX_WIDTH - Space.wide * 2)
                .padding(horizontal = Space.wide, vertical = Space.unit),
        )
    }
}

// --------------------------------------------------------------- formatters
//
// Pure, and tested. A tooltip is the one surface where a wrong sentence is worse
// than no sentence — it is read as an explanation of a mark the reader could not
// otherwise decode, so it gets asserted like a parser.

/**
 * Seconds as a person says them: "just now", "4m", "2h 10m", "3d".
 *
 * ⚠ THIS IS A DURATION, AND IT STAYS. [TimeWords] absorbed every wall-clock
 * formatter on both clients, and this one looks like one from the outside — but
 * it measures an ELAPSED SPAN ("Working · for 2h 10m"), not an instant, and its
 * two-unit precision is exactly what makes "waiting on you · for 3d 2h" worth
 * reading. A timestamp never wants that shape and a span always does. Folding it
 * in would be finishing a job that was not started.
 *
 * Its one remaining caller is [sessionStateTip], which asks how long a state has
 * HELD. Everything here that asks WHEN instead goes through [TimeWords].
 */
fun humanDuration(sec: Long): String = when {
    // ⚠ NO "just now" BAND, AND NEVER "0m". The band cut over at 45 seconds —
    // a lone outlier, every sibling formatter cuts over at 60 — and the 15
    // seconds past it fell through to "${sec / 60}m", drawing "Working · for 0m"
    // on the state tooltip. The band's own side was a wart too: a SPAN read
    // back as "Waiting on you · for just now". A span that has been held at all
    // has been held for a minute as far as a person reading a tooltip cares.
    sec < 3600 -> "${maxOf(1L, sec / 60)}m"
    sec < 86_400 -> {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        if (m == 0L) "${h}h" else "${h}h ${m}m"
    }
    else -> {
        val d = sec / 86_400
        val h = (sec % 86_400) / 3600
        if (h == 0L) "${d}d" else "${d}d ${h}h"
    }
}

/**
 * The session dot. Which state, and how long it has been in it — the second half
 * is the part a dot cannot carry and the part that decides whether "waiting on
 * you" is a glance or an interruption.
 *
 * @param stateSince epoch SECONDS, as the daemon reports it, or null/0 when it has
 *   recorded no transition. A missing timestamp shortens the sentence; it never
 *   invents a duration.
 * @param needs why it needs somebody, where that is no question: see [SessionNeeds].
 */
fun sessionStateTip(state: String?, stateSince: Long?, nowSec: Long, needs: String? = null): String {
    val what = when (state) {
        "running" -> "Working"
        "attention" -> listOfNotNull("Needs you", SessionNeeds.why(state, needs)).joinToString(" · ")
        "idle" -> "At rest"
        null, "" -> return "Nothing known about this session yet"
        else -> state.replaceFirstChar { it.uppercase() }
    }
    val since = stateSince ?: 0
    if (since <= 0) return what
    val elapsed = (nowSec - since).coerceAtLeast(0)
    return "$what · for ${humanDuration(elapsed)}"
}

/**
 * The chat dot and its queued suffix. Both marks on one row answer the same
 * question — "is anything happening here" — so they get one sentence.
 */
fun chatStateTip(running: Boolean, pending: Int, turns: Int, updatedAt: Long, nowSec: Long): String {
    val head = when {
        running && pending > 0 ->
            "Working · $pending message${plural(pending)} waiting until Claude has finished"
        running -> "Working"
        pending > 0 -> "$pending message${plural(pending)} waiting"
        else -> "Waiting"
    }
    val parts = mutableListOf(head)
    if (turns > 0) parts += "$turns answer${plural(turns)}"
    // WHEN, not for how long — so the shared vocabulary, the same words the row
    // itself and the phone's chats list draw.
    TimeWords.ago(updatedAt, nowSec * 1000L).takeIf { it.isNotBlank() }
        ?.let { parts += "last activity $it" }
    return parts.joinToString(" · ")
}

/**
 * Background work: shells the session left running and subagents it fanned out.
 * Empty when there is none, so the caller can skip the tip rather than hover a
 * mark that says "0".
 */
fun bgWorkTip(bgShells: Int, bgAgents: Int, bgTask: String?): String {
    val parts = mutableListOf<String>()
    if (bgShells > 0) parts += "$bgShells command${plural(bgShells)} running in the background"
    if (bgAgents > 0) parts += "$bgAgents helper${plural(bgAgents)} working"
    if (parts.isEmpty()) return ""
    val task = bgTask?.trim()?.takeIf { it.isNotEmpty() }
    return parts.joinToString(" · ") + (task?.let { "\nLongest: $it" } ?: "")
}

/**
 * The one liveness mark in the frame, and the only one whose meaning is about
 * something OTHER than what is on screen: whether alerts from this daemon reach
 * this machine, or fall through to the household's Telegram.
 */
fun connectionTip(
    connected: Boolean,
    route: String,
    notifyEnabled: Boolean,
    routeName: String = "",
): String {
    val address = route.removePrefix("https://").removePrefix("http://").trimEnd('/')
    // THE OWNER'S NAME FOR THE PATH FIRST. "Yggdrasil" is the fact that explains
    // a dead stream; the address is the detail under it. An unnamed route — or
    // an install that has not pinned one yet — falls back to the address alone
    // rather than to an empty phrase.
    val where = if (routeName.isBlank()) address else "$routeName · $address"
    return when {
        !connected ->
            "Not connected to your server ($where).\n" +
                "Nothing new comes in here; what needs you goes to your other devices."
        !notifyEnabled ->
            "Connected to your server ($where).\n" +
                "Notifications are off in Settings, so what needs you goes to your other devices."
        else ->
            "Connected to your server ($where).\n" +
                "While you are at this window, what needs you is shown here, otherwise on your other devices."
    }
}

/**
 * A relative timestamp, spelled out. "3d" on the row, the sentence on hover —
 * the same bands in two registers, which is precisely what [TimeWords] is for.
 * Empty for a missing stamp, so [Tip] draws no popup rather than an empty one.
 */
fun timeTip(label: String, epochSec: Long, nowSec: Long): String {
    val words = TimeWords.ago(epochSec, nowSec * 1000L)
    return if (words.isBlank()) "" else "$label $words"
}

/**
 * The transcript's hover reveal: the exact date and time a message was written,
 * or nothing at all.
 *
 * EXACT RATHER THAN RELATIVE, and the two clients differ here on purpose. A
 * reader who hovers a message is asking the one question the row cannot already
 * answer — "2h ago" is what they could see without hovering. A tooltip has room
 * for the whole sentence, and an absolute one cannot go stale between being
 * composed and being read. The phone's long-press bar is one tight line above
 * the composer, so it gets [TimeWords.stamp] instead.
 *
 * The zone is read AT THE STAMP'S OWN INSTANT: a message sent in July, read in
 * December, had July's clock time.
 */
fun rowTimeReveal(atSec: Long?): String =
    TimeWords.full(atSec, localTimeFormat((atSec ?: 0L) * 1000L))

/**
 * The desktop's answer to [RowTimeTooltip]: hover a message, get its time.
 *
 * Installed once, at the window root in `Main.kt`, so every surface that draws
 * transcript rows — chat, session, the subagent card's innards — reveals times
 * the same way. `Tip` already declines to draw for blank text, which is how a
 * row with no stamp costs nothing at all.
 */
val DesktopRowTime: RowTimeTooltip = object : RowTimeTooltip {
    @Composable
    override fun Wrap(atSec: Long?, content: @Composable () -> Unit) {
        Tip(rowTimeReveal(atSec)) { content() }
    }
}

/** What the counts in the nav rail mean, spelled out rather than badged. */
fun railCountTip(what: String, total: Int, marked: Int, markedWord: String): String {
    if (total == 0) return "No $what"
    val head = "$total $what"
    return if (marked > 0) "$head · $marked $markedWord" else head
}

private fun plural(n: Int) = if (n == 1) "" else "s"
