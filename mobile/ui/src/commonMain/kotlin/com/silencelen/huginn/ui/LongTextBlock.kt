package com.silencelen.huginn.ui

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.silencelen.huginn.ui.system.focusMark
import com.silencelen.huginn.ui.system.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.ui.theme.LocalHuginnColors
import com.silencelen.huginn.ui.theme.stripGround
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import com.silencelen.huginn.ui.theme.StateKind
import com.silencelen.huginn.ui.theme.stateColor
import kotlinx.coroutines.launch

/**
 * What of a card has not been on the screen yet, for the line beside its buttons. Each long text says that of itself ([LongTextBlock]);
 * once all of one has been there, that stays so.
 */
@Stable
internal class Unseen {
    private val parts = mutableStateMapOf<String, String>()

    /** [words] for what is missing of [part], [END] where it is its end; null: all of it has been seen. */
    fun tell(part: String, words: String?) { if (words == null) parts.remove(part) else parts[part] = words }

    /** What is left out first. The ends are one sentence: a low room has none for three. */
    val words: String? get() {
        val (ends, rest) = parts.entries.sortedBy { it.key }.partition { it.value == END }
        val scroll = if (ends.isEmpty()) null else "Scroll down: the end of ${ends.joinToString(" and of ") { it.key }} was not shown yet."
        return (rest.map { it.value } + listOfNotNull(scroll)).joinToString(" ").takeIf { it.isNotEmpty() }
    }

    companion object { const val END = "end" }
}

/**
 * A long text one says yes to: its first [head] and last [tail] rows, how much is not shown between them in the card's own words, and
 * "Show all", which opens it right here. Open, it is as tall as it is, and the card around it scrolls.
 *
 * ⚠ THE CARD'S WORDS NEVER STAND IN THE TEXT'S BOX: the strip between start and end has another ground and another font, so a command
 * that says "391 lines not shown" is still seen to be a command.
 *
 * @param text as it is to be drawn ([PromptDisplay.command]).
 * @param name what it is, in the middle of a sentence: "the command".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LongTextBlock(text: String, name: String, unseen: Unseen, onChange: () -> Unit, head: Int = 5, tail: Int = 4, tag: String = "long") {
    val style = LocalMonoStyle.current.copy(textDirection = TextDirection.Ltr)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cell = remember(style, density) { measurer.measure("0".repeat(40), style, softWrap = false).size.width / 40f }
        val columns = ((constraints.maxWidth - with(density) { 16.dp.toPx() }) / cell).toInt().coerceAtLeast(8)
        val fold = remember(text, columns, head, tail) { LongText.fold(text, columns, head, tail) }
        var open by remember(text) { mutableStateOf(false) }
        // Null: not laid out yet, and nothing is said before that. Once it has been there, it has been seen.
        var end by remember(text) { mutableStateOf<Boolean?>(null) }
        var seen by remember(text) { mutableStateOf(false) }
        LaunchedEffect(text, fold, open, end) {
            if ((fold == null || open) && end == true) seen = true
            unseen.tell(name, when {
                seen || end == null -> null
                fold != null && !open -> "${LongText.size(fold)} of $name not shown."
                else -> Unseen.END
            })
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                val ink = MaterialTheme.colorScheme.onSurfaceVariant
                Text(PromptDisplay.inOrder(if (fold == null || open) text else if (fold.headTorn) "${fold.head}…" else fold.head), style = style, color = ink,
                    modifier = Modifier.fillMaxWidth().padding(8.dp).testTag("$tag.text"))
                if (fold != null) {
                    HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth().testTag("$tag.strip")) {
                        // The button goes below where both have no room side by side: large text in a narrow pane.
                        FlowRow(Modifier.fillMaxWidth().padding(start = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (open) "All of $name" else "${LongText.size(fold)} not shown", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.align(Alignment.CenterVertically))
                            TextButton(onClick = { onChange(); open = !open; end = null }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.testTag("$tag.all").semantics { contentDescription = if (open) "Show less of $name" else "Show all of $name" }) {
                                Text(if (open) "Show less" else "Show all", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    if (!open) {
                        HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
                        Text(PromptDisplay.inOrder(if (fold.tailTorn) "…${fold.tail}" else fold.tail), style = style, color = ink, modifier = Modifier.fillMaxWidth().padding(8.dp).testTag("$tag.end"))
                    }
                }
                EndMark { end = it }
            }
        }
    }
}

/** A thread at the end of something that scrolls: tells whether it is on the screen. */
@Composable
internal fun EndMark(onScreen: (Boolean) -> Unit) = Box(Modifier.fillMaxWidth().height(1.dp).onGloballyPositioned { onScreen(it.boundsInWindow().height > 0f) })

/**
 * A card whose answers stay where they are: [body], all that is to be read, scrolls over [answers], which stand at the card's lower edge.
 * The cards stand on the composer, so a body that grows pushes the card's TOP up, and no button moves under a finger that is coming down.
 * [said] is what is said over the answers: what of the body was not shown yet, or the server's refusal. Where it has no room, [brief] says
 * it in three words; where that is nothing, [said] scrolls.
 *
 * ⚠ IN A LOW ROOM (large letters, a keyboard, half of a folded phone) THE ANSWERS COME FIRST: [said] gets what is left beside a strip of
 * the body. Where even all of the answers have no room, everything scrolls as one, and a line at the lower edge says that there are
 * answers below. It lies over them until all of them are in sight: a Yes never stands there alone.
 */
@Composable
internal fun FootedCard(metrics: PromptCardMetrics, maxHeight: Dp, ground: PressGround, body: @Composable ColumnScope.() -> Unit,
    said: @Composable ColumnScope.() -> Unit, brief: @Composable ColumnScope.() -> Unit, answers: @Composable ColumnScope.() -> Unit) {
    val bounded = maxHeight != Dp.Unspecified
    val inner = rememberScrollState()
    val outer = rememberScrollState()
    var asOne by remember { mutableStateOf(false) }
    var stood by remember { mutableStateOf(false) }
    // The answers stood there, and now they have no room (their field was opened, the keyboard came): they stay in sight.
    LaunchedEffect(asOne) { if (asOne && stood) outer.scrollTo(outer.maxValue) else stood = true }
    CardSurface(metrics, ground) {
        Layout(
            contents = listOf(
                { Column((if (bounded) Modifier.verticalScroll(inner) else Modifier).fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 12.dp), content = body) },
                { Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, top = 6.dp, end = 12.dp), content = said) },
                { Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp), content = brief) },
                { Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 12.dp), content = answers) },
                { MoreBelow("The answers are below", outer) },
            ),
            modifier = if (bounded) Modifier.heightIn(max = maxHeight).verticalScroll(outer) else Modifier,
        ) { (over, between, short, under, more), constraints ->
            val free = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
            val below = under.single().measure(free)
            val room = if (bounded) maxHeight.roundToPx() else Constraints.Infinity
            val left = if (bounded) room - below.height else room
            val words = between.single().maxIntrinsicHeight(constraints.maxWidth)
            val one = bounded && left < LOW_BODY.roundToPx() + 1
            val some = if (!bounded || one || left - words >= LEAST_BODY.roundToPx()) words else minOf(words, (left * SAID_SHARE).toInt())
            val less = if (some < words) short.single().measure(free).takeIf { it.height > 0 } else null
            val saying = less?.height ?: some
            val middle = less ?: between.single().measure(free.copy(minHeight = saying, maxHeight = saying))
            val above = over.single().measure(free.copy(maxHeight = if (one || !bounded) room else left - saying))
            asOne = one
            val height = above.height + saying + below.height
            val shown = if (one) outer.value + room else height
            val strip = if (shown < height) more.single().let {
                val least = it.maxIntrinsicHeight(constraints.maxWidth)
                val top = minOf(above.height + saying, shown - least)
                top to it.measure(free.copy(minHeight = (shown - top).coerceIn(least, maxOf(least, room)), maxHeight = Constraints.Infinity))
            } else null
            layout(maxOf(above.width, below.width).coerceIn(constraints.minWidth, constraints.maxWidth), height) {
                above.placeRelative(0, 0)
                middle.placeRelative(0, above.height)
                below.placeRelative(0, above.height + saying)
                strip?.let { (top, p) -> p.placeRelative(0, top, 1f) }
            }
        }
    }
}

/**
 * A card that scrolls as one where it has no room for all of it, and says so under it while there is more below. That line has a place of
 * its own, also when there is no more: over a button it would take the press meant for that.
 */
@Composable
internal fun ScrollingCard(metrics: PromptCardMetrics, maxHeight: Dp, ground: PressGround, content: @Composable () -> Unit) {
    val bounded = maxHeight != Dp.Unspecified
    val scroll = rememberScrollState()                       // unconditional: Compose call-site rule
    var tall by remember { mutableStateOf(false) }
    val room = with(LocalDensity.current) { if (bounded) maxHeight.roundToPx() else Constraints.Infinity }
    CardSurface(metrics, ground) {
        Column(if (bounded) Modifier.heightIn(max = maxHeight) else Modifier) {
            Column((if (bounded) Modifier.weight(1f, fill = false).verticalScroll(scroll) else Modifier).onSizeChanged { tall = it.height > room }.padding(12.dp)) { content() }
            // A finger or a wheel on it moves the card as well.
            if (tall) Box(Modifier.scrollable(scroll, Orientation.Vertical, reverseDirection = true)) {
                MoreBelow("More below", scroll, Modifier.layout { line, c -> line.measure(c).run { layout(width, height) { if (scroll.canScrollForward) placeRelative(0, 0) } } })
            }
        }
    }
}

/** The line at the lower edge of a card that goes on below it. A press on it goes there. */
@Composable
private fun MoreBelow(words: String, scroll: ScrollState, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    Surface(color = stripGround(MaterialTheme.colorScheme), modifier = modifier.fillMaxWidth().testTag("card.more")
        .focusMark(inset = 2.dp).clickable(onClickLabel = "Scroll down") { scope.launch { scroll.animateScrollTo(scroll.maxValue) } }) {
        Column {
            HorizontalDivider(color = LocalHuginnColors.current.outlineHairline)
            Text("↓ $words", style = MaterialTheme.typography.labelMedium, color = stateColor(StateKind.NEEDS_YOU), maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}

/** Less than this over the answers and what is said there is no room to read in: then less is said. */
private val LEAST_BODY = 96.dp

/** The least there is of it before all of it scrolls as one. */
private val LOW_BODY = 64.dp

/** So much of a low room is for what is said over the answers. */
private const val SAID_SHARE = 0.45f
