package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.DeskCall
import kotlin.math.roundToInt

/** What stands over all that the buddy shows to whoever comes back. */
const val PAPER_TITLE = "While you were away"

/** What is said on the paper of one thing: who that is, and what, with the beginning of what that is about. */
fun paperLine(call: DeskCall): Pair<String, String> {
    val rows = call.about.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val about = if (rows.size > 1 && KIND.matches(rows[0])) rows.drop(1) else rows
    return (if (call.asks) call.name else call.title) to listOf(call.words, about.take(2).joinToString(" · ")).filter { it.isNotBlank() }.joinToString(" ")
}

/** A name that is no longer than leaves room for what is said after it. */
private fun shortly(name: String): String = if (name.length <= NAME_MOST) name else name.take(NAME_MOST - 1).trimEnd { it.isWhitespace() || it.isHighSurrogate() } + "\u2026"

/** "Bash command" over the command itself: there is no room for that here. */
private val KIND = Regex("[A-Z][a-z]+( [a-z]+){0,2}")

/**
 * The sheet of paper that the buddy at [body] holds up to whoever comes back after a long time, in a window that has nothing else in it: a
 * line for each of [calls], first those of whoever waits, and beside the buddy what else can be said to that ([answers]).
 *
 * @param goes one of them has been chosen, or it is put away: all of that goes
 * @param dark it is dark behind them, as nobody can see through the window
 * @param onPick somebody wants to be told of this one first, by its key
 * @param onPlaced where all of it is, in pixels, whenever that changes: [answers] first, then the lines, then the paper
 */
@Composable
fun BuddyPaper(
    calls: List<DeskCall>, answers: List<TellAnswer>, body: BubbleBox, still: Boolean, dark: Boolean, goes: Boolean,
    onPick: (String) -> Unit, onPlaced: (List<TellPart>) -> Unit, modifier: Modifier = Modifier,
) = AsDrawn {
    /** Where its lines are on it, from the last time it was measured. */
    val lines = remember { ArrayList<BubbleBox>() }
    Layout(
        contents = listOf(
            // It is held by its lower edge, over the head of whoever holds it.
            { AsRead { Sheet(calls, lines, onPick, Modifier.comesUp(0, still, goes, TransformOrigin(0.5f, 1f))) } },
            { answers.forEachIndexed { n, it -> Answer(it, n + 1, still, goes, dark, onCut = {}) } },
        ),
        modifier.fillMaxSize(),
    ) { (paper, said), room ->
        val edge = AT_EDGE.roundToPx()
        val gap = TELLS_BETWEEN.roundToPx()
        val foot = body.bottom - FOOT.roundToPx()
        val turned = body.x < room.maxWidth - body.x
        val round = said.map { it.measure(Constraints(maxWidth = BUBBLE.roundToPx())) }
        val low = minOf(body.top + HELD.roundToPx(), foot - (round.maxOfOrNull { it.height } ?: 0) - gap)
        val sheet = paper.first().measure(Constraints(maxWidth = minOf(PAPER_WIDE.roundToPx(), room.maxWidth - 2 * edge), maxHeight = (low - edge).coerceAtLeast(0)))
        val left = (body.x - (sheet.width * if (turned) 0.2f else 0.8f).roundToInt()).coerceIn(edge, maxOf(edge, room.maxWidth - edge - sheet.width))
        val parts = ArrayList<TellPart>()
        var x = if (turned) body.right + gap else body.left - gap - round.sumOf { it.width + gap } + gap
        val at = round.map { BubbleBox(x, foot - it.height, x + it.width, foot).also { b -> x += it.width + gap; parts += TellPart(b, it.height / 2) } }
        for (it in lines) parts += TellPart(it.by(left, low - sheet.height), 0)
        parts += TellPart(BubbleBox(left, low - sheet.height, left + sheet.width, low), PAPER_ROUND.roundToPx())
        layout(room.maxWidth, room.maxHeight) {
            sheet.place(left, low - sheet.height)
            round.forEachIndexed { n, it -> it.place(at[n].left, at[n].top) }
            onPlaced(parts)
        }
    }
}

/** So many of its lines as there is room for, and how many there are besides. */
@Composable
private fun Sheet(calls: List<DeskCall>, lines: MutableList<BubbleBox>, onPick: (String) -> Unit, modifier: Modifier) = Layout(
    contents = listOf(
        { Text(PAPER_TITLE, Modifier.padding(horizontal = MARGIN).padding(top = 12.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium, color = NOTE_INK, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        { calls.take(LINES_MOST).forEach { Line(it, onPick) } },
        { for (n in 1..minOf(calls.size, LINES_MOST)) More(calls.size - n) },
    ),
    modifier.shadow(6.dp, SHEET).background(NOTE_PAPER, SHEET).testTag("$TELL_TAG.paper"),
) { (title, each, more), room ->
    val wide = Constraints(minWidth = room.maxWidth, maxWidth = room.maxWidth)
    val head = title.first().measure(Constraints(maxWidth = room.maxWidth))
    val all = each.map { it.measure(wide) }
    val rest = more.map { it.measure(wide) }
    // One is there in any case.
    val shown = (all.size downTo 2).firstOrNull { n -> head.height + all.take(n).sumOf { it.height } + rest[n - 1].height <= room.maxHeight } ?: minOf(1, all.size)
    var y = head.height
    lines.clear()
    for (it in all.take(shown)) { lines += BubbleBox(0, y, it.width, y + it.height); y += it.height }
    val tall = (y + (rest.getOrNull(shown - 1)?.height ?: 0)).coerceAtMost(maxOf(room.maxHeight, y))
    layout(room.maxWidth, tall) {
        head.place(0, 0)
        lines.forEachIndexed { n, it -> all[n].place(0, it.top) }
        rest.getOrNull(shown - 1)?.place(0, y)
    }
}

/** One thing on it. Whoever waits is in ink, and what has only happened is fainter. */
@Composable
private fun Line(of: DeskCall, onPick: (String) -> Unit) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val (who, what) = paperLine(of)
    Box(
        Modifier.fillMaxWidth().background(if (pointed) PAPER_LIT else Color.Transparent).ruled().heightIn(min = 36.dp).hoverable(hand).pointerHoverIcon(PointerIcon.Hand)
            .semantics(mergeDescendants = true) { contentDescription = "$who. $what" }.pressable(who, hand) { onPick(of.key) }.testTag("$TELL_TAG.line.${of.key}").padding(horizontal = MARGIN, vertical = 8.dp),
        Alignment.CenterStart,
    ) {
        Text(
            buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(shortly(who)) }; append("  "); append(what) },
            style = MaterialTheme.typography.bodyMedium, color = if (of.asks) NOTE_INK else NOTE_SOFT, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun More(more: Int) = Box(Modifier.fillMaxWidth().then(if (more > 0) Modifier.ruled().padding(horizontal = MARGIN, vertical = 8.dp) else Modifier.padding(bottom = 4.dp))) {
    if (more > 0) Text("and $more more", style = MaterialTheme.typography.bodyMedium, color = NOTE_SOFT)
}

/** A line of the paper itself, over what is written there. */
private fun Modifier.ruled() = drawBehind { drawLine(NOTE_LINE, Offset(MARGIN.toPx(), 0f), Offset(size.width - MARGIN.toPx(), 0f), 1.dp.toPx()) }

private val PAPER_LIT = Color(0xFFFFEDC2)
private val PAPER_ROUND = 5.dp
private val SHEET = RoundedCornerShape(PAPER_ROUND)
private val PAPER_WIDE = 316.dp
private val MARGIN = 14.dp

/** Its lower edge is so far under the top of the room that is kept for the buddy: it has it in its hands. */
private val HELD = 14.dp
private const val LINES_MOST = 6
private const val NAME_MOST = 32
