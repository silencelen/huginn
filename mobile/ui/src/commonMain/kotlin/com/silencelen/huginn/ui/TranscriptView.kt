package com.silencelen.huginn.ui

import com.silencelen.huginn.ui.system.focusMark
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.data.RelayProject
import com.silencelen.huginn.ui.system.shellTint
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import com.silencelen.huginn.ui.theme.StateKind
import com.silencelen.huginn.ui.theme.stateColor

/**
 * The two measurements a transcript row cannot decide for itself, handed down by
 * whichever shell is drawing it.
 *
 * A PARAMETER OBJECT rather than `expect`/`actual` or a `compact` flag: nothing
 * here is a property of the operating system, it is a property of how wide the
 * pane happens to be, and a desktop window narrowed to a phone's width should get
 * the phone's answer. `expect`/`actual` could not express that; a composition
 * local set by the shell can.
 *
 * @param userBubbleFraction how much of the row a user's own message may take.
 *   0.9 on a phone reads as a bubble; 1.0 with a cap reads as a column.
 * @param userBubbleMaxWidth an absolute ceiling, or [Dp.Unspecified] for none.
 *   Unbounded on a 1280pt window, a two-word message becomes a 1200pt bar.
 * @param rowSpacing the gap between transcript rows. The same rhythm that reads
 *   as comfortable under a thumb reads as loose under a mouse, where the eye
 *   travels further per screen and the reader is scanning rather than dwelling.
 *   Defaults to the phone's value, so the phone is unchanged by this existing.
 * @param rowPadding the transcript's own vertical padding, for the same reason.
 */
data class TranscriptMetrics(
    val userBubbleFraction: Float = 0.9f,
    val userBubbleMaxWidth: Dp = Dp.Unspecified,
    val rowSpacing: Dp = 9.dp,
    val rowPadding: Dp = 8.dp,
)

val LocalTranscriptMetrics = staticCompositionLocalOf { TranscriptMetrics() }

/**
 * Where a long-press on a transcript row reports to.
 *
 * THE SEAM, and it is a composition local for the same reason the metrics are:
 * [TranscriptEventItem] is called from four places across two shells, and
 * threading a nullable handler through all of them to reach a gesture only one
 * client offers would change every signature in the module.
 *
 * NULL IS THE DESKTOP'S ANSWER, provided by simply not providing anything. That
 * client already has the gesture — right-click over a selection, with the same
 * four verbs — and adding a long-press to it would put a second, differently
 * shaped entry point on the same text. A default of null therefore means "this
 * shell has its own answer", not "this feature is broken here".
 */
fun interface TranscriptSelectionHost {
    /**
     * The whole row's text, as selected by a long press, and WHEN the row was
     * written — epoch seconds off the wire, null when the daemon had no
     * timestamp for it.
     *
     * THE STAMP TRAVELS RAW, unformatted. The bar the phone raises is where the
     * time is shown (its first line), and formatting it needs a clock, which
     * `:ui` deliberately does not have: every "3 minutes ago" on the phone is
     * drawn from the shell's ticking `screenClock`, not from a fresh read at
     * composition time. So the shell formats, through [TimeWords], with the
     * clock it already owns.
     */
    fun onLongPress(text: String, atSec: Long?)
}

val LocalTranscriptSelection = staticCompositionLocalOf<TranscriptSelectionHost?> { null }

/**
 * The desktop's hover reveal for a row's timestamp — and the seam that keeps it
 * out of `:ui`.
 *
 * `TooltipArea` is `androidx.compose.foundation` DESKTOP, not common, so this
 * module cannot call it. It also cannot format the tip: see
 * [TranscriptSelectionHost.onLongPress] — the clock lives in the shell. Both
 * problems have one answer: hand the shell the raw stamp and let it decide what
 * to wrap the row in.
 *
 * THE DEFAULT IS A NO-OP, which is the phone's answer given by not giving one.
 * A phone has no pointer, so there is nothing to hover; its reveal is the
 * long-press bar, which costs no layout either. That matters more than it
 * sounds: the transcript auto-follows, and a row that grows when the pointer
 * crosses it moves the thing being read.
 */
interface RowTimeTooltip {
    @Composable
    fun Wrap(atSec: Long?, content: @Composable () -> Unit)
}

/** Draws the row and nothing else. See [RowTimeTooltip]. */
object NoRowTimeTooltip : RowTimeTooltip {
    @Composable
    override fun Wrap(atSec: Long?, content: @Composable () -> Unit) = content()
}

val LocalRowTime = staticCompositionLocalOf<RowTimeTooltip> { NoRowTimeTooltip }

/**
 * The host's wrap-up phrase — `/v1/status`'s `softEndPhrase` — or null.
 *
 * ⚠⚠ THE ONE THING THAT TELLS A DAEMON'S INSTRUCTION FROM THE READER'S (P-34/
 * D-28). See [com.silencelen.huginn.ui.TranscriptVoice] for why the match has to
 * be textual and why the text has to come from the host rather than from a
 * literal in here.
 *
 * NULL IS THE DEFAULT AND IT IS THE OLD BEHAVIOUR EXACTLY: a shell that has not
 * wired it, or a daemon too old to send one, draws the phrase as a user bubble
 * as it always did. Nothing is guessed in the absence of the host's own wording.
 */
val LocalWrapUpPhrase = staticCompositionLocalOf<String?> { null }

/**
 * The text a long-press on this row selects — the WHOLE row, not a word.
 *
 * A long press on a phone is a blunt instrument: it lands wherever the thumb did,
 * and the toolkit's own word-and-drag selection is the thing it is worse than.
 * What it is better at is "this message" — which is a unit the reader can see the
 * boundaries of before pressing, and the unit every quick action actually wants.
 *
 * Empty for a row with nothing to quote (a tool card whose result has not arrived,
 * a spinner), and an empty selection offers no verbs at all — [SelectionMode]
 * already holds that rule.
 */
fun rowSelectionText(ev: TranscriptEvent): String = when (ev.kind) {
    // An answered question quotes its answers, as the card draws them — never
    // Claude Code's sentence to the model.
    "tool", "tool_result" -> answeredQuote(ev) ?: listOfNotNull(
        // The command and its output are one row on screen and one quote off it.
        ev.text?.takeIf { it.isNotBlank() },
        ev.result?.takeIf { it.isNotBlank() },
    ).joinToString("\n\n")
    // A shell-mode record quotes the command or what it printed, not its tags;
    // anything else quotes the pasted words, not the tags around them.
    "user" -> if (ChatStops.isInterruption(ev)) ChatStops.YOU else ShellRecords.parse(ev.text)?.let { ShellRecords.plain(it) } ?: WrappedText.plain(ev.text.orEmpty())
    // A folded note quotes what it holds, not its clipped headline.
    "system" -> ev.body?.takeIf { it.isNotBlank() } ?: ev.text.orEmpty()
    else -> ev.text.orEmpty()
}.trim()

/** An answered question's lines, joined, or null for any other row. */
private fun answeredQuote(ev: TranscriptEvent): String? {
    val ask = ev.ask
    val outcome = when {
        ev.kind == "tool" && ask != null -> AskAnswers.outcome(ev.result, ask.questions, ev.ok)
        ev.kind == "tool_result" && AskAnswers.isAnswer(ev.result) -> AskAnswers.outcome(ev.result, emptyList(), ev.ok)
        else -> null
    } ?: return null
    return (listOf(outcome.heading) + outcome.lines).joinToString("\n")
}

/**
 * Renders one normalized transcript event. Shared by the session view and the
 * chat view: both read the same Claude Code transcript, so both get thinking,
 * tool calls, subagent output and workflow runs from the same code. Adding a new
 * event kind means changing this file only.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TranscriptEventItem(
    ev: TranscriptEvent,
    onCopy: (String) -> Unit,
) {
    // Subagent output is indented under a marker rather than hidden: during a
    // fan-out it is most of what is happening, but it is not the main thread.
    val indent = if (ev.sidechain) 14.dp else 0.dp
    // The phone's long-press. Wrapped here, once, rather than on each row kind —
    // and only when a shell provided a host, so the desktop gains no gesture and
    // its right-click keeps being the only one.
    //
    // ⚠ It lives INSIDE the shell's SelectionContainer, so the toolkit's own
    // word-drag selection is still there for anyone who wants a phrase; this is
    // the coarser, faster answer for "this message", and it raises the action bar
    // the toolkit has no room to offer. No ripple and no onClick: the rows below
    // own their own taps (a tool card expands) and a
    // clickable parent would take the indication for gestures it never handles.
    val host = LocalTranscriptSelection.current
    val selectable = remember(ev.seq, ev.text, ev.result, ev.body) {
        if (host == null) "" else rowSelectionText(ev)
    }
    val press = if (host == null || selectable.isEmpty()) Modifier else Modifier.combinedClickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        onLongClickLabel = "Select this message",
        onLongClick = { host.onLongPress(selectable, ev.ts) },
        onClick = {},
    )
    // WHICH ROWS CARRY A TIME, decided here rather than row by row: the two that
    // are somebody SAYING something. A tool card, a thinking block, an ask card
    // and a system note are plumbing inside a turn — "when did that tool run" is
    // not a question anyone has, and their taps are already taken by the expand.
    val reveal = LocalRowTime.current
    Box(Modifier.padding(start = indent).then(press)) {
        when (ev.kind) {
            // ⚠⚠ M1. A RELAY IS NEVER THE READER'S OWN WORDS. The Projects
            // "send to member" button pastes a frame into the pane, so the
            // record it leaves is a plain `user` one — and this drew the owner's
            // relay as the MEMBER'S own bubble, safety paragraph and all. appd
            // 3.6.0 re-kinds it `system`; the check here is the backstop for a
            // transcript, a cache or a daemon that does not, because a row that
            // names a project came from somewhere else by definition.
            // ⚠⚠ AND A WRAP-UP IS NEVER THE READER'S WORDS EITHER (P-34/D-28).
            // `/v1/sessions/:name/soft-end` TYPES the phrase into the pane, so
            // the record carries nothing structural — no origin, no isMeta — and
            // both shells drew the daemon's instruction as a right-aligned user
            // bubble. On an archived transcript that bubble is the only account
            // of how the session ended. Same class as the relay above and the
            // skill body before it. See [TranscriptVoice].
            // ⚠⚠ AND A SHELL-MODE COMMAND IS NOT A MESSAGE (2026-11-03). Claude
            // Code writes `!pwd` as two plain user records of tags — the command
            // in `<bash-input>`, the output in `<bash-stdout>`/`<bash-stderr>` —
            // and both shells drew them as bubbles of markup. See [ShellRecords].
            "user" -> if (ev.project != null) ProjectRelayNote(ev) else {
                val phrase = LocalWrapUpPhrase.current
                val shell = remember(ev.text) { ShellRecords.parse(ev.text) }
                if (TranscriptVoice.isWrapUp(ev, phrase)) {
                    SystemNote(TranscriptVoice.wrapUpNote(phrase.orEmpty()))
                } else if (ChatStops.isInterruption(ev)) {
                    // Claude Code writes a stop as if the person had typed it.
                    SystemNote(ChatStops.YOU)
                } else if (shell is ShellRecords.Input) {
                    reveal.Wrap(ev.ts) { ShellCommandRow(shell.command) }
                } else if (shell is ShellRecords.Output) {
                    ShellOutputBlock(shell, ev.openMark())
                } else {
                    val host = LocalQueuedMessages.current.takeIf { ev.queued }
                    reveal.Wrap(ev.ts) { UserBubble(host?.words(ev) ?: ev.text.orEmpty(), ev.queued, ev) }
                }
            }
            // A usage limit arrives AS an assistant record — Claude Code writes its
            // own error into the transcript the same way it writes an answer — so
            // the kind cannot separate them and the flag has to. See [isLimitNotice].
            "assistant" -> reveal.Wrap(ev.ts) {
                if (isLimitNotice(ev)) LimitNotice(ev) else AssistantBlock(ev, onCopy)
            }
            "thinking" -> ThinkingBlock(ev.text.orEmpty(), ev.openMark())
            // A file Claude sent the person (send_file) replaces its tool row: the
            // file is the message, the call that carried it is not.
            "tool" -> when {
                ev.ask != null -> AskCard(ev)
                ev.file != null -> SentFileCard(ev.file!!)
                else -> ToolCard(ev)
            }
            // A question's answer whose question is above the window: still the
            // answers, not the sentence written for the model. One whose question
            // IS in the window never gets here — TranscriptGroups puts it back on
            // the card.
            "tool_result" -> if (AskAnswers.isAnswer(ev.result)) AnsweredNote(ev) else ToolResultOrphan(ev)
            "command" -> CommandNote(ev.text.orEmpty(), isResult = false)
            "command_result" -> CommandNote(ev.text.orEmpty(), isResult = true)
            // The peer's own name is passed, never parsed out of the text: the
            // `@handle` preview slugifies the slash (`sensor-board/docs` →
            // `@sensor-board-docs`), so the rendered line cannot be read back into
            // an addressable name. See TranscriptEvent.peer.
            // A note with a body is a headline over something long — another
            // session's report, the summary after a compaction — and opens like
            // a thinking block instead of printing the whole thing inline.
            "system" -> if (ev.project != null) ProjectRelayNote(ev) else {
                val body = ev.body
                if (!body.isNullOrBlank()) {
                    FoldCard(
                        label = foldLabel(ev),
                        body = body,
                        icon = if (ev.fold == "compact") Icons.Filled.Summarize else Icons.Filled.Forum,
                        row = ev.openMark(),
                        markdown = true,
                        onCopy = onCopy,
                        // The /context card previews the total, the one line a
                        // reader opens it for; its body's first line is a heading
                        // that repeats the label.
                        previewLine = if (ev.fold == "context") ContextFormat.foldPreview(body) else null,
                    )
                } else {
                    SystemNote(systemNoteText(ev.text.orEmpty(), ev.peer?.name))
                }
            }
            else -> Unit
        }
    }
}

/**
 * Renders one grouped row: an ordinary event, or a run of subagent work as a
 * single openable card. Both conversation surfaces (session and chat) render
 * through this, so subagents and workflows read the same everywhere.
 */
@Composable
fun TranscriptRowItem(row: TranscriptGroups.Row, onCopy: (String) -> Unit) {
    when (row) {
        is TranscriptGroups.Row.Single -> TranscriptEventItem(row.event, onCopy)
        is TranscriptGroups.Row.Subagents -> SubagentsCard(row, onCopy)
    }
}

/**
 * Which subagent cards are open, held ABOVE the conversation's list. A card's own state lived under
 * its list key, which is its FIRST event: a page landing above that merges with the card, or the
 * window dropping the card's first events, gives it a new key, and the card came back closed under
 * the reader (and with the reader's place kept by its open height, the rows above it showed instead).
 *
 * One record per card the reader opened: the marks ([cardMark]) of the events it held, taking in the
 * events it gains while open ([keep]), so it stays open across a merge, a drop of its first events and
 * its own growth. Closing it drops every record it touches, the marks of events that have left it since
 * included, so nothing of it is left to reopen it. A mark holds the event's time as well as its seq, so
 * a conversation read afresh, numbered anew, cannot open a card the reader never opened.
 */
@Stable
class OpenCards(saved: List<LongArray> = emptyList()) {
    /** One record per opened card: the SORTED marks of its events (binary search, no boxing per look-up). */
    private val records = mutableStateListOf<LongArray>().apply { saved.forEach { add(it.copyOf().also { a -> a.sort() }) } }

    /** Every record's marks in one sorted array, rebuilt when the records change: one search per event. */
    private var index = LongArray(0)
    private var indexed: List<LongArray>? = null

    private fun index(): LongArray {
        val now = records.toList()
        if (indexed != now) {
            index = LongArray(now.sumOf { it.size }).also { out ->
                var k = 0
                now.forEach { r -> r.copyInto(out, k); k += r.size }
                out.sort()
            }
            indexed = now
        }
        return index
    }

    fun isOpen(card: TranscriptGroups.Row.Subagents): Boolean {
        val all = index()
        if (all.isEmpty()) return false
        for (e in card.events) if (all.binarySearch(e.cardMark()) >= 0) return true
        return false
    }

    fun set(card: TranscriptGroups.Row.Subagents, value: Boolean) {
        val marks = card.marks()
        records.removeAll { r -> r.meets(marks) }
        if (value && marks.isNotEmpty()) records.add(marks)
    }

    /** An open card's record takes in the events it gained, so it stays open once its first ones go. */
    fun keep(card: TranscriptGroups.Row.Subagents) {
        val marks = card.marks()
        val i = records.indexOfFirst { r -> r.meets(marks) }
        if (i < 0) return
        val r = records[i]
        if (marks.all { r.binarySearch(it) >= 0 }) return
        records[i] = (r + marks).distinct().toLongArray().also { it.sort() }
    }

    companion object {
        /** Marks saved per record at most: any of them names the card again, and a Bundle stays small. */
        private const val SAVED_PER_RECORD = 256

        /** Saved as one array of marks per record, spread over the record when it holds more (rotation, process death). */
        val Saver: Saver<OpenCards, Any> = listSaver(
            save = { it.records.map { r -> if (r.size <= SAVED_PER_RECORD) r.copyOf() else LongArray(SAVED_PER_RECORD) { k -> r[k * r.size / SAVED_PER_RECORD] } } },
            restore = { OpenCards(it) },
        )
    }
}

/** The SORTED marks of a card's events. */
private fun TranscriptGroups.Row.Subagents.marks(): LongArray = LongArray(events.size) { events[it].cardMark() }.also { it.sort() }

/** Whether two SORTED arrays share a mark. */
private fun LongArray.meets(other: LongArray): Boolean {
    var i = 0
    var j = 0
    while (i < size && j < other.size) {
        when {
            this[i] == other[j] -> return true
            this[i] < other[j] -> i++
            else -> j++
        }
    }
    return false
}

/** An event's mark in [OpenCards]: its seq, its time, its kind and whether it is a subagent's, in one number. */
private fun TranscriptEvent.cardMark(): Long {
    var h = seq.toLong()
    h = h * -7046029254386353131L + (ts ?: Long.MIN_VALUE)
    h = h * -7046029254386353131L + kind.hashCode()
    h = h * -7046029254386353131L + (if (sidechain) 1 else 0)
    return h
}

/** The plan that waits for an answer beside this conversation, where its card can show all of it; null for none. */
val LocalPlanOnCard = compositionLocalOf<String?> { null }

/** The open cards of the conversation on screen; null outside one (a card then keeps its own state). */
val LocalOpenCards = staticCompositionLocalOf<OpenCards?> { null }

/**
 * Delegated work as one unit. Closed, it answers "what was farmed out and how
 * much happened"; open, it is the full play-by-play — thinking, tools, results —
 * rendered by the same code as the main thread. Closed by default because during
 * a fan-out the sidechain outweighs the main thread, and the main thread is what
 * is being followed.
 */
@Composable
private fun SubagentsCard(group: TranscriptGroups.Row.Subagents, onCopy: (String) -> Unit) {
    // Held by the conversation where there is one ([LocalOpenCards]); else the card's own.
    val cards = LocalOpenCards.current
    var own by rememberSaveable(group.key) { mutableStateOf(false) }
    val open = cards?.isOpen(group) ?: own
    // Open, the card's record takes in the events it gains (OpenCards.keep).
    if (cards != null && open) SideEffect { cards.keep(group) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().focusMark().clickable { if (cards != null) cards.set(group, !open) else own = !own },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.AccountTree,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "Helper",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${group.steps} step${if (group.steps == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Icon(
                    if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (open) "Collapse" else "Expand",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // The parent's own words for the task: the best one-line summary there is.
            group.task?.let { task ->
                Spacer(Modifier.height(3.dp))
                Text(
                    task,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (open) 4 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AnimatedVisibility(open) {
                Column(
                    Modifier.padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    group.events.forEach { ev ->
                        // Inside the card the sidechain indent is redundant.
                        TranscriptEventItem(ev.copy(sidechain = false), onCopy)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserBubble(text: String, queued: Boolean = false, ev: TranscriptEvent? = null) {
    val row = ev?.openMark() ?: text
    val metrics = LocalTranscriptMetrics.current
    // A queued bubble being edited in place: its words are in the editor then.
    val host = LocalQueuedMessages.current.takeIf { queued && ev != null }
    val open = host != null && ev != null && host.draft(ev) != null
    // Its buttons are higher than they look, to be pressed: that is air enough under them.
    val buttons = !open && host != null && ev != null && host.actions(ev).let { it.edit || it.delete }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
            // ORDER IS LOAD-BEARING, and the wrong way round fails silently:
            // `fillMaxWidth` hands DOWN fixed constraints, and a `widthIn` inside
            // fixed constraints can only coerce into them — so the cap is ignored
            // and the bubble spans the whole window. Measured on the desktop
            // client, which is exactly where the cap is the only thing stopping a
            // two-word message from becoming a 1200pt bar. Cap first, fill second.
            modifier = Modifier
                .then(
                    if (metrics.userBubbleMaxWidth == Dp.Unspecified) Modifier
                    else Modifier.widthIn(max = metrics.userBubbleMaxWidth)
                )
                .fillMaxWidth(metrics.userBubbleFraction),
        ) {
            Column(Modifier.padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = if (buttons) 0.dp else 10.dp)) {
                // The photos the message attached, as actual thumbnails when the
                // shell provided a loader and the files are still on the host.
                // Until ONE of them loads (and on every failure: pruned, offline,
                // undecodable, old daemon, no loader) the bubble shows the pill
                // displayText renders - the behavior it always had.
                //
                // ⚠ EVERY PHOTO, not the first (2026-10-30): this took
                // `imagePaths(text).firstOrNull()` while stripping ALL the markers,
                // so a message with three photos showed one and the other two
                // vanished. Each loads on its own; one still loading keeps a
                // placeholder in its slot rather than disappearing.
                val loader = LocalAttachmentImages.current
                val imagePaths = remember(text) { AttachmentText.imagePaths(text) }
                val thumbs = remember(text) { mutableStateMapOf<String, ImageBitmap>() }
                if (loader != null) {
                    imagePaths.forEach { path ->
                        LaunchedEffect(path) { loader.load(path)?.let { thumbs[path] = it } }
                    }
                }
                if (thumbs.isNotEmpty()) {
                    val viewer = remember { ImageViewerState() }
                    val size = if (imagePaths.size == 1) 220.dp else 120.dp
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        imagePaths.forEach { path ->
                            val shown = thumbs[path]
                            if (shown != null) {
                                Image(
                                    bitmap = shown,
                                    contentDescription = "Photo attachment",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .heightIn(max = size)
                                        .widthIn(max = size)
                                        .clip(RoundedCornerShape(10.dp))
                                        .focusMark().clickable { viewer.open(path, shown) },
                                )
                            } else {
                                Box(
                                    Modifier.size(size / 2).clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Photo", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    FullImageViewer(viewer)
                    // The words beside the photos, if the message had any; the
                    // thumbnails already say "photo attached".
                    val remainder = remember(text) {
                        AttachmentText.displayText(AttachmentText.stripImageMarkers(text.trim()))
                    }
                    if (remainder.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        UserWords(remainder, row)
                    }
                } else if (!open) {
                    UserWords(text.trim(), row)
                }
                // Sent while Claude was mid-turn: it is waiting its turn, which is
                // worth saying so the message does not look ignored. Edit and
                // Delete ride beside the label when the shell's host offers them
                // (QueuedEdits decides when); otherwise it is the label alone.
                if (queued) {
                    if (ev != null) {
                        QueuedBubbleFooter(ev)
                    } else {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "queued",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * What the person sent, as they should read it back: attachment markers as what
 * they mean, and a paste (or a raw message from another session) folded into a
 * card with its first line showing, instead of the markup around it.
 */
@Composable
private fun UserWords(text: String, row: String) {
    if (!WrappedText.hasWrapped(text)) {
        Text(AttachmentText.displayText(text), style = MaterialTheme.typography.bodyMedium)
        return
    }
    val segments = remember(text) { WrappedText.segments(text) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        segments.forEachIndexed { i, seg ->
            val label = seg.label
            if (label == null) {
                Text(AttachmentText.displayText(seg.text), style = MaterialTheme.typography.bodyMedium)
            } else {
                FoldCard(
                    label = label,
                    body = seg.text,
                    icon = if (label.startsWith("Pasted")) Icons.Filled.ContentPaste else Icons.Filled.Forum,
                    row = "$row:$i",
                    markdown = !label.startsWith("Pasted"),
                    onCopy = null,
                )
            }
        }
    }
}

/**
 * A long block drawn closed: its label and first line, opened by a tap. The same
 * shape as [ThinkingBlock], for the same reason — the block is worth having and
 * not worth the screen it would take.
 *
 * @param markdown true for text Claude wrote (a report, a summary), false for a
 *   paste, which is whatever the person copied and is drawn as typed. A
 *   Markdown body previews its first line as words ([WrappedText.markdownPreview]);
 *   it read "## Context Usage" beside the label it repeats (2026-11-03).
 * @param previewLine the closed card's line when the caller knows better than
 *   the body's first line — the /context total.
 */
@Composable
private fun FoldCard(
    label: String,
    body: String,
    icon: ImageVector,
    row: String,
    markdown: Boolean,
    onCopy: ((String) -> Unit)?,
    previewLine: String? = null,
) {
    var open by rememberOpened(row)
    val preview = remember(body, markdown, label, previewLine) {
        previewLine ?: if (markdown) WrappedText.markdownPreview(body, label) else WrappedText.preview(body)
    }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().focusMark().clickable { open = !open },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = muted)
                Spacer(Modifier.width(6.dp))
                // One line, label first: a long sender name shortens the preview
                // rather than pushing the chevron off the card.
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(label) }
                        if (!open && preview.isNotEmpty()) append("   $preview")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (open) "Collapse" else "Expand",
                    modifier = Modifier.size(16.dp),
                    tint = muted,
                )
            }
            AnimatedVisibility(open) {
                Box(Modifier.padding(top = 6.dp)) {
                    if (markdown) MarkdownText(body, onCopy = onCopy)
                    else Text(body, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/**
 * A folded note's label: who sent it, or what it is. Never the clipped headline
 * the daemon wrote for clients that cannot fold, which already repeats the body.
 */
fun foldLabel(ev: TranscriptEvent): String {
    val who = ev.peer?.name?.trim()?.takeIf { it.isNotEmpty() }
    if (ev.fold == "peer" || who != null) return "Message from ${who ?: "another session"}"
    return ev.text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.take(80) ?: "Details"
}

@Composable
private fun AssistantBlock(ev: TranscriptEvent, onCopy: (String) -> Unit) {
    val text = ev.text.orEmpty()
    Column(Modifier.fillMaxWidth()) {
        if (ev.sidechain) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.AccountTree,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    "helper",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(3.dp))
        }
        MarkdownText(text, onCopy = onCopy)
    }
}

/**
 * Thinking is collapsed by default and expandable. It is the single most useful
 * thing to have on a phone when a session is mid-turn ("what is it actually
 * doing?"), and also the longest, so it must not push the answer off-screen.
 */
@Composable
private fun ThinkingBlock(text: String, row: String) {
    var open by rememberOpened(row)
    val firstLine = remember(text) {
        text.trim().lineSequence().firstOrNull { it.isNotBlank() }?.take(110).orEmpty()
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().focusMark().clickable { open = !open },
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Psychology,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "thinking",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                if (!open) {
                    Text(
                        firstLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Icon(
                    if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (open) "Collapse" else "Expand",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(open) {
                Text(
                    text.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/**
 * A tool call and its outcome as one card, with the output collapsed. Folding the
 * result into the call is what keeps a long tool-heavy turn readable: the
 * alternative is two cards per tool and a screen that is 90% plumbing.
 */
@Composable
private fun ToolCard(ev: TranscriptEvent) {
    var open by rememberOpened(ev.openMark())
    val hasResult = !ev.result.isNullOrBlank()
    val failed = ev.ok == false
    // Bound to locals: these are public properties of another module (:core), so
    // the compiler will not smart-cast them inside a null check. A local also
    // guarantees the null test and the read see the same value, which is what
    // the smart-cast rule is protecting against.
    val detail = ev.detail
    val input = ev.input
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (hasResult) Modifier.focusMark().clickable { open = !open } else Modifier),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (failed) Icons.Filled.ErrorOutline
                    else if (ev.name == "Workflow" || ev.name == "Agent" || ev.name == "Task") Icons.Filled.AccountTree
                    else Icons.Filled.Build,
                    // The colour and the picture say it to whoever sees them.
                    contentDescription = if (!failed) null else if (AskAnswers.refused(ev.result)) "Refused" else "Failed",
                    modifier = Modifier.size(13.dp),
                    tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    ev.name.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!detail.isNullOrBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Spacer(Modifier.weight(1f))
                // Its place is there before the output is: with small text it is what the line is as high as, and the row grew as the tool ended.
                Box(Modifier.size(15.dp)) {
                    if (hasResult) Icon(
                        if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val plan = if (ev.name == PlanStart.TOOL) remember(input) { PlanStart.of(input) } else null
            if (plan != null) {
                Spacer(Modifier.height(3.dp))
                MarkdownText(remember(plan) { PromptDisplay.marked(plan.text) })
                // Not where the whole of it can be read on its card.
                val onCard = LocalPlanOnCard.current
                if (plan.cut && !remember(plan, onCard) { plan.startsIn(onCard) }) Text(PlanStart.CUT, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
            } else if (!input.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                // A command must not wrap into ambiguity: scroll it instead.
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    Text(
                        highlighted(input, langForTool(ev.name)),
                        style = LocalMonoStyle.current,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                    )
                }
            }
            AnimatedVisibility(open && hasResult) {
                Column {
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.horizontalScroll(rememberScrollState())) {
                        Text(
                            highlighted(ev.result.orEmpty(), resultLang(ev.result.orEmpty())),
                            style = LocalMonoStyle.current,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * An AskUserQuestion, as a question rather than as JSON. The options here are a
 * RECORD of what was asked — the live, tappable version is the prompt card fed
 * from the pane, which appears while the dialog is actually up. Once answered,
 * the chosen reply arrives in the result and is shown in place of the choices.
 */
@Composable
private fun AskCard(ev: TranscriptEvent) {
    val ask = ev.ask ?: return
    // Bound once: `result` is a public property of another module (:core) and so
    // will not smart-cast, and this card tests it three times — a local keeps all
    // three questions about the same value.
    val result = ev.result
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        // An open question is needs-you (BRAND.md section 4); once answered it is quiet.
        val askInk = if (result.isNullOrBlank()) LocalHuginnColors.current.stateAttention else MaterialTheme.colorScheme.onSurfaceVariant
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = askInk,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    ask.questions.firstOrNull()?.header ?: "Question",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = askInk,
                )
            }
            ask.questions.forEach { q ->
                Spacer(Modifier.height(5.dp))
                Text(q.question, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                if (result.isNullOrBlank() && q.options.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    q.options.forEach { opt ->
                        Text(
                            "•  $opt",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 1.dp),
                        )
                    }
                }
            }
            // Answered: what came back matters more than what was offered — and
            // it is read from the answers (AskAnswers), one line each. This used
            // to print "Answered · " and the first 120 characters of Claude Code's
            // sentence to the model, cut mid-word (2026-11-03).
            val outcome = remember(result, ask, ev.ok) { AskAnswers.outcome(result, ask.questions, ev.ok) }
            if (outcome != null) {
                Spacer(Modifier.height(6.dp))
                AnswerLines(outcome)
            } else {
                Spacer(Modifier.height(6.dp))
                Text(
                    "Waiting for your answer — the card below, or the Screen tab",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * An answered question's heading and its lines, `<header> → <answer>`, each on
 * ONE line cut at a word ([OneLineWords]). [showHeading] is off where the card
 * around them already says it.
 */
@Composable
private fun AnswerLines(outcome: AskAnswers.Outcome, showHeading: Boolean = true) {
    if (showHeading) {
        Text(
            outcome.heading,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val lineStyle = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
    outcome.lines.forEach { line ->
        Spacer(Modifier.height(2.dp))
        OneLineWords(line, lineStyle, MaterialTheme.colorScheme.onSurface)
    }
}

/**
 * One line of words, cut at a WORD when it is wider than the room it is given
 * ([WordFit]) — measured, because the Fold's cover screen and a desktop window
 * fit different amounts of the same line. Compose's own ellipsis cuts at a
 * character, which is how "they may request c" reached the screen. It stays
 * as the backstop for a first word wider than the line.
 */
@Composable
private fun OneLineWords(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val room = constraints.maxWidth
        val bounded = constraints.hasBoundedWidth
        val shown = remember(text, style, room, bounded) {
            if (!bounded) text
            else WordFit.fit(text) { s -> measurer.measure(s, style, maxLines = 1, softWrap = false).size.width <= room }
        }
        Text(shown, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A question's answer whose question has scrolled out of the window: the
 * answers against the questions they answer, in a card shaped like the one it
 * would have completed. Claude Code's sentence to the model is never shown.
 */
@Composable
private fun AnsweredNote(ev: TranscriptEvent) {
    val outcome = remember(ev.result, ev.ok) { AskAnswers.outcome(ev.result, emptyList(), ev.ok) }
    if (outcome == null) { ToolResultOrphan(ev); return }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.AutoMirrored.Filled.HelpOutline,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    outcome.heading,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (outcome.lines.isNotEmpty()) Spacer(Modifier.height(4.dp))
            AnswerLines(outcome, showHeading = false)
        }
    }
}

/** How many lines of a command's output show before the fold. */
private const val SHELL_OUTPUT_LINES = 12

/**
 * A command run in Claude Code's shell mode ([ShellRecords]), drawn the way the
 * composer drew it: the `!` in the shell ink ([shellTint]) and the command in
 * mono, on the reader's side of the conversation — it is what they ran. The
 * outline is the composer's tinted one, not an accent bar.
 */
@Composable
private fun ShellCommandRow(command: String) {
    val tint = shellTint()
    val metrics = LocalTranscriptMetrics.current
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        // Cap first, fill second: see UserBubble.
        Box(
            Modifier
                .then(
                    if (metrics.userBubbleMaxWidth == Dp.Unspecified) Modifier
                    else Modifier.widthIn(max = metrics.userBubbleMaxWidth)
                )
                .fillMaxWidth(metrics.userBubbleFraction),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp),
                border = BorderStroke(1.dp, tint),
            ) {
                // A command must not wrap into ambiguity: scroll it instead.
                Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).horizontalScroll(rememberScrollState())) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = tint, fontWeight = FontWeight.SemiBold)) { append("! ") }
                            append(command)
                        },
                        style = LocalMonoStyle.current,
                        color = MaterialTheme.colorScheme.onSurface,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * What a shell-mode command printed: stdout in mono, stderr under it in the
 * error ink and only when there is some, a quiet "no output" when there was
 * nothing, and a long output folded to its first lines until it is opened —
 * an install log must not bury the conversation it sits in.
 */
@Composable
private fun ShellOutputBlock(out: ShellRecords.Output, row: String) {
    if (out.empty) {
        Text(
            "no output",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        )
        return
    }
    var open by rememberOpened(row)
    val lines = if (open) Int.MAX_VALUE else SHELL_OUTPUT_LINES
    val stdout = remember(out.stdout, lines) { ShellRecords.fold(out.stdout, lines) }
    val stderr = remember(out.stderr, lines) { ShellRecords.fold(out.stderr, lines) }
    val mono = LocalMonoStyle.current
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            if (stdout.shown.isNotEmpty()) {
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    Text(stdout.shown, style = mono, color = MaterialTheme.colorScheme.onSurface, softWrap = false)
                }
            }
            if (stderr.shown.isNotEmpty()) {
                if (stdout.shown.isNotEmpty()) Spacer(Modifier.height(4.dp))
                Box(Modifier.horizontalScroll(rememberScrollState())) {
                    Text(stderr.shown, style = mono, color = stateColor(StateKind.ERROR), softWrap = false)
                }
            }
            val hidden = stdout.hidden + stderr.hidden
            if (hidden > 0 || open) {
                Spacer(Modifier.height(4.dp))
                Text(
                    if (open) "Show less" else "$hidden more line${if (hidden == 1) "" else "s"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.focusMark().clickable { open = !open },
                )
            }
        }
    }
}

/**
 * An output whose call is above the loaded window: folded, as it is in its call's row, with its first line to know it by. Lying open while one
 * watched and folded after reopening, one conversation looked like two (2026-12-28).
 */
@Composable
private fun ToolResultOrphan(ev: TranscriptEvent) = ToolCard(
    remember(ev) { ev.copy(name = "Output", detail = WrappedText.preview(ev.result.orEmpty()).ifEmpty { "nothing" }, input = null) },
)

/**
 * A slash command and its output. Shown as a compact centred note because it is
 * something that happened to the session, not something anyone said — which is
 * exactly how the raw `<command-name>` records misread before.
 */
@Composable
private fun CommandNote(text: String, isResult: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Surface(
            color = if (isResult) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(
                text,
                // The output reads as prose (Plex Sans), the command as code.
                style = if (isResult) MaterialTheme.typography.bodySmall else LocalMonoStyle.current,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

/**
 * Whether an event is the wall a session ran into rather than something it said.
 *
 * `apiError` is the daemon lifting `isApiErrorMessage` off the raw record; 429 is
 * the only status that means "out of usage" rather than "something broke", and
 * the distinction matters because the two want opposite things from the reader:
 * a 500 is worth retrying now, a 429 is worth waiting for.
 *
 * Absent on a daemon older than 3.0.0, which is the compat answer this file
 * needs: the event falls through to an ordinary assistant bubble showing the
 * error text, exactly as it does today.
 */
fun isLimitNotice(ev: TranscriptEvent): Boolean = ev.apiError == LIMIT_STATUS

/** The one API status that means headroom rather than failure. */
const val LIMIT_STATUS: Int = 429

/**
 * The clock time Claude Code itself printed, lifted out of its own error text.
 *
 * ⚠ NEVER FORMATTED HERE. `:ui` is common code with no timezone database, and the
 * one time a shell turned an instant into a wall clock by hand it printed UTC as
 * if it were local. The only wall clock this surface may show is the one that
 * arrived as text, which is what this reads — and null, meaning "say nothing", is
 * a perfectly good answer.
 *
 * Delegates to [HeadroomRules.resetClockOf], which is the one implementation:
 * the session mark reads the same clock out of the same sentence, and two copies
 * of this parse are two sets of words for one reading.
 */
fun limitResetClock(text: String?): String? = HeadroomRules.resetClockOf(text)

/** The notice's headline. */
fun limitNoticeTitle(ev: TranscriptEvent): String {
    val clock = limitResetClock(ev.text)
    return if (clock == null) "Usage limit hit" else "Usage limit hit · resets $clock"
}

/**
 * A session sitting on a usage limit, drawn as what it is.
 *
 * NOT an assistant bubble. The error text renders as prose — it is prose — and as
 * a bubble it reads as Claude answering a question, which is how a session that
 * stopped hours ago looks like one that is still working. The second line is what
 * the reader actually needs: whether anything is going to pick it back up.
 */
@Composable
private fun LimitNotice(ev: TranscriptEvent) {
    val session = LocalSessionHeadroom.current
    val resume = HeadroomRules.resumeWords(
        stalled = true,
        // Without a session's own headroom (a chat transcript, an older daemon)
        // the global default is the honest guess, and the daemon's default is on.
        autoResume = session?.autoResume ?: true,
        resetClock = limitResetClock(ev.text),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Surface(
            color = LocalHuginnColors.current.stateAttention.copy(alpha = 0.12f),
            contentColor = LocalHuginnColors.current.stateAttention,
            shape = RoundedCornerShape(10.dp),
        ) {
            Column(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    limitNoticeTitle(ev),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                if (resume != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        resume,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
    )
}

/**
 * A message another member's session sent through a PROJECT (M1).
 *
 * ⚠ THE ATTRIBUTION IS A LINE OF ITS OWN, above the message. The note's text
 * already begins "Message from <peer>: …", which says who — and on a Projects
 * screen, where several members talk at once, "who" without "which project"
 * leaves a reader holding half an address. The project's name is the daemon's,
 * off the frame's header, and absent on a transcript written before that header
 * carried one — in which case the line shortens to the sender rather than
 * inventing a project.
 */
@Composable
private fun ProjectRelayNote(ev: TranscriptEvent) {
    Column(Modifier.fillMaxWidth()) {
        relayAttribution(ev.project)?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
        }
        SystemNote(systemNoteText(ev.text.orEmpty(), ev.peer?.name))
    }
}

/**
 * "sensor-board · from sensor-board/lead" — which project relayed this, and who sent
 * it.
 *
 * Pure so both the line and its absence can be asserted. Null when there is no
 * project row at all; the sender alone when the transcript predates the header
 * clause that names the project, because a made-up project name on an
 * attribution line is worse than a short one.
 */
fun relayAttribution(project: RelayProject?): String? {
    val p = project ?: return null
    val from = p.from.trim()
    val name = p.name?.trim()?.takeIf { it.isNotEmpty() }
    if (from.isEmpty()) return name
    return if (name == null) "from $from" else "$name · from $from"
}

/**
 * A system note's line, with the sender named when another SESSION sent it.
 *
 * ⚠⚠ THE ONE THING THAT STOPS A TEAMMATE READING AS THE OWNER. A `SendMessage`
 * between two Claude sessions lands in the receiver's transcript as an ordinary
 * user record; the daemon re-kinds it `system` and hangs the sender on `peer`
 * (decision 50), and a reader that drew only the text would put a teammate's
 * instruction on screen as a note from nobody. On a Projects surface, where the
 * sessions talk constantly, that is the whole screen losing its attribution.
 *
 * A blank name adds nothing rather than an empty prefix, so an idle notice — which
 * carries no peer — is unchanged.
 */
fun systemNoteText(text: String, peerName: String?): String {
    val who = peerName?.trim()?.takeIf { it.isNotEmpty() } ?: return text
    return if (text.isBlank()) "$who sent a message" else "$who: $text"
}

/** What a tool's input is written in, for colouring purposes. */
fun langForTool(name: String?): String = when (name) {
    "Bash", "BashOutput" -> "shell"
    "Read", "Glob", "Grep", "Edit", "Write", "NotebookEdit" -> "plain"
    else -> "plain"
}

/** Tool output that looks like a diff gets diff colouring; everything else plain. */
fun resultLang(result: String): String =
    if (result.lineSequence().take(6).any { it.startsWith("+") || it.startsWith("-") || it.startsWith("@@") })
        "diff" else "plain"
