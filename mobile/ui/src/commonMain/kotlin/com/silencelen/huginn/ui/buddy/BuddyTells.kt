package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.BubbleSide
import com.silencelen.huginn.ui.DeskCall
import com.silencelen.huginn.ui.PromptWords
import com.silencelen.huginn.ui.theme.LocalMonoStyle

/** Something that can be said to what the buddy tells, in these [words]. */
class TellAnswer(val words: String, val press: () -> Unit)

/** One thing there is in that window, and how round its corners are: for whoever has to know where there is something to see or to press. */
data class TellPart(val box: BubbleBox, val round: Int)

const val TELL_TAG = "tell"

/**
 * What the buddy at [body] tells, in a window that has nothing else in it: over its head what that is about, beside it the answers in
 * soap bubbles, and over all that a small one for each that is still to come. On whichever side of it there is more room.
 *
 * Short answers are round bubbles beside each other. Where one of them has more to say they are drawn out, and lie on top of each other.
 *
 * @param goes it has been told: all of that bursts
 * @param dark it is dark behind them, as nobody can see through the window
 * @param onOpen a press on what is said
 * @param onFirst one of the small ones, by its key
 * @param onPlaced where all of it is, in pixels, whenever that changes
 * @param onCut there is no room for all that is said, or for all of an answer: so nobody can be asked for a yes to that
 */
@Composable
fun BuddyTells(
    call: DeskCall, answers: List<TellAnswer>, next: List<DeskCall>, body: BubbleBox, pictures: BubblePictures?, still: Boolean, dark: Boolean, goes: Boolean,
    onOpen: () -> Unit, onFirst: (String) -> Unit, onPlaced: (List<TellPart>) -> Unit, modifier: Modifier = Modifier, onCut: () -> Unit = {},
) = AsDrawn {
    val round = answers.all { fitsInOne(it.words) }
    CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty(), LocalNames provides 1f) {
        Layout(
            contents = listOf(
                { Said(call, still, goes, onOpen, onCut) },
                { Tail(BubbleSide.OVER, Modifier.comesUp(0, still, goes)) },
                { for (n in 0 until DROPS) Canvas(Modifier.size(DROP[n]).comesUp(0, still, goes)) { drawCircle(SAID_PAPER) } },
                { answers.forEachIndexed { n, it -> if (round) Answer(it, n + 1, still, goes, dark, onCut) else LongAnswer(it, n + 1, still, goes, dark, onCut) } },
                { next.take(NEXT_MOST).forEachIndexed { n, it -> Waits(it, (next.size - NEXT_MOST).takeIf { more -> n == NEXT_MOST - 1 && more > 0 }, answers.size + 1 + n, still, goes, dark, onFirst) } },
            ),
            modifier.fillMaxSize(),
        ) { all, room ->
            val places = tellPlaces(all, body, BubbleBox(0, 0, room.maxWidth, room.maxHeight), round, wide = call.about.isNotEmpty() || '\n' in call.words)
            layout(room.maxWidth, room.maxHeight) {
                for ((it, at) in places.all) it.place(at.left, at.top)
                onPlaced(places.parts)
            }
        }
    }
}

/** What goes where, and what of that there is to see and to press. */
private class TellPlaces(val all: List<Pair<Placeable, BubbleBox>>, val parts: List<TellPart>)

private fun Density.tellPlaces(all: List<List<Measurable>>, body: BubbleBox, room: BubbleBox, round: Boolean, wide: Boolean): TellPlaces {
    val (said, tail, drops, answers, next) = all
    val edge = AT_EDGE.roundToPx()
    val gap = TELLS_BETWEEN.roundToPx()
    val (left, right) = edge to room.right - edge
    // On the side of it that has more room.
    val turned = body.x - room.left < room.right - body.x
    val at = ArrayList<Pair<Placeable, BubbleBox>>()
    val parts = ArrayList<TellPart>()
    fun put(it: Placeable, x: Int, y: Int, round: Int) { val box = BubbleBox(x, y, x + it.width, y + it.height); at += it to box; parts += TellPart(box, round) }

    // Beside it, as they are read.
    var over = body.top - HEAD_ROOM.roundToPx()
    val beside = if (turned) right - body.right - gap else body.left - gap - left
    if (answers.isNotEmpty()) {
        val put = answers.map { it.measure(Constraints(maxWidth = if (round) BUBBLE.roundToPx() else minOf(beside, LONG_MOST.roundToPx()))) }
        val foot = body.bottom - FOOT.roundToPx()
        if (round) {
            var x = if (turned) body.right + gap else body.left - gap - put.sumOf { it.width + gap } + gap
            for (it in put) { put(it, x, foot - it.height, it.height / 2); x += it.width + gap }
        } else {
            var y = foot - put.sumOf { it.height + gap } + gap
            over = minOf(over, y - gap)
            for (it in put) { put(it, if (turned) body.right + gap else body.left - gap - it.width, y, minOf(it.height / 2, LONG_ROUND.roundToPx())); y += it.height + gap }
        }
    }

    // Over its head, or over the answers where those are higher, and always in the window.
    val small = next.map { it.measure(Constraints(maxWidth = BUBBLE_WIDE.roundToPx())) }
    val above = small.maxOfOrNull { it.height + gap } ?: 0
    var top = over
    for (it in said.map { it.measure(Constraints(maxWidth = minOf((if (wide) ABOUT_WIDE else SAID_WIDE).roundToPx(), right - left), maxHeight = (over - edge - above).coerceAtLeast(0))) }) {
        // Its tail is never at a corner of it.
        val corner = CORNER_ROOM.roundToPx()
        val from = (body.x - it.width / 2).coerceIn(minOf(left, right - it.width), maxOf(left, right - it.width)).coerceIn(minOf(body.x + corner - it.width, body.x - corner), maxOf(body.x + corner - it.width, body.x - corner))
        top = over - it.height
        put(it, from, top, SAID_ROUND.roundToPx())
    }
    val far = body.top - over
    if (far <= (HEAD_ROOM * 2).roundToPx()) for (it in tail) it.measure(Constraints()).let { t -> put(t, body.x - t.width / 2, over - 1.dp.roundToPx(), 0) }
    else drops.forEachIndexed { n, it -> it.measure(Constraints()).let { d -> put(d, body.x - d.width / 2 + (if (n % 2 == 0) 2 else -2).dp.roundToPx(), over + far * (2 * n + 1) / (2 * drops.size) - d.height / 2, d.height / 2) } }

    // And whoever is still to come over that, the next one nearest to it.
    var x = if (turned) maxOf(left, body.x - BUBBLE.roundToPx() / 2) else minOf(right, body.x + BUBBLE.roundToPx() / 2)
    for (it in small) {
        put(it, if (turned) x else x - it.width, top - gap - it.height, NEXT_ROUND.roundToPx())
        x += if (turned) it.width + gap else -it.width - gap
    }
    return TellPlaces(at, parts)
}

/** Whether these [words] have room in a round bubble: in two lines at most. */
fun fitsInOne(words: String): Boolean = words.split(' ').let { all -> all.all { it.length <= WORD_MOST } && (all.size == 1 || words.length <= 2 * WORD_MOST + 1 && (1 until all.size).any { n -> all.take(n).joinToString(" ").length <= WORD_MOST && all.drop(n).joinToString(" ").length <= WORD_MOST }) }

@Composable
private fun Said(call: DeskCall, still: Boolean, goes: Boolean, onOpen: () -> Unit, onCut: () -> Unit) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    AsRead {
        Column(
            Modifier.comesUp(0, still, goes).shadow(5.dp, ROUND).background(if (pointed) SAID_LIT else SAID_PAPER, ROUND).hoverable(hand).pointerHoverIcon(PointerIcon.Hand).pressable(call.title, hand, onOpen).testTag("$TELL_TAG.said")
                .padding(horizontal = 16.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(call.title, style = MaterialTheme.typography.titleSmall.merge(NAMED), color = SAID_INK, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val ends = { it: TextLayoutResult -> if (it.hasVisualOverflow) onCut() }
            // What is asked has its room first: of what that is about there may be more than anybody reads here.
            if (call.about.isNotEmpty()) Column(Modifier.weight(1f, fill = false).padding(vertical = 4.dp).background(ABOUT_PAPER, ABOUT_ROUND).padding(horizontal = 9.dp, vertical = 6.dp)) {
                var goesOn by remember(call.about) { mutableStateOf(false) }
                Text(call.about, Modifier.weight(1f, fill = false).wholeRows(ABOUT.lineHeight), style = LocalMonoStyle.current.merge(ABOUT), color = SAID_INK, overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) goesOn = true; ends(it) })
                if (goesOn) Text(PromptWords.MORE, style = LocalMonoStyle.current.merge(ABOUT), color = SAID_INK, maxLines = 1)
            }
            if (call.words.isNotBlank()) Text(call.words, style = MaterialTheme.typography.bodyMedium, color = SAID_INK, maxLines = SAID_LINES, overflow = TextOverflow.Ellipsis, onTextLayout = ends)
        }
    }
}

/** Where there is room for a part of a row only, that row is not begun. */
private fun Modifier.wholeRows(row: TextUnit): Modifier = layout { of, room ->
    val tall = row.roundToPx()
    val it = of.measure(if (room.hasBoundedHeight && tall > 0) room.copy(minHeight = 0, maxHeight = room.maxHeight / tall * tall) else room)
    layout(it.width, it.height) { it.place(0, 0) }
}

/** One answer, in a round bubble. */
@Composable
internal fun Answer(of: TellAnswer, nth: Int, still: Boolean, goes: Boolean, dark: Boolean, onCut: () -> Unit) = InSoap(of, nth, still, goes, Modifier.size(BUBBLE)) { bright, on -> Box(on.size(BUBBLE).soapy(bright, dark = dark), Alignment.Center) { Lined(of.words, MaterialTheme.typography.bodySmall.merge(ANSWER), rows = 2, onCut = onCut) } }

/** And one that needs more room. */
@Composable
private fun LongAnswer(of: TellAnswer, nth: Int, still: Boolean, goes: Boolean, dark: Boolean, onCut: () -> Unit) = InSoap(of, nth, still, goes, Modifier) { bright, on ->
    Box(on.widthIn(min = 84.dp).soapyLong(LONG_ROUND, bright, dark).padding(horizontal = 18.dp, vertical = 9.dp), Alignment.Center) { Lined(of.words, MaterialTheme.typography.bodySmall.merge(ANSWER), rows = 4, onCut = onCut) }
}

@Composable
private fun InSoap(of: TellAnswer, nth: Int, still: Boolean, goes: Boolean, modifier: Modifier, bubble: @Composable (bright: Boolean, on: Modifier) -> Unit) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val pressed by hand.collectIsPressedAsState()
    Box(modifier.comesUp(nth, still, goes).hoverable(hand).pointerHoverIcon(PointerIcon.Hand).semantics(mergeDescendants = true) { contentDescription = of.words }.pressable(of.words, hand, of.press).testTag("$TELL_TAG.${of.words}"), Alignment.Center) {
        bubble(pointed || pressed, Modifier)
    }
}

/** Somebody who is still to come. [more] have no bubble of their own any more. */
@Composable
private fun Waits(call: DeskCall, more: Int?, nth: Int, still: Boolean, goes: Boolean, dark: Boolean, onFirst: (String) -> Unit) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val name = if (more == null) call.name else "${more + 1} more"
    Column(
        Modifier.comesUp(nth, still, goes).hoverable(hand).pointerHoverIcon(PointerIcon.Hand).semantics(mergeDescendants = true) { contentDescription = "$name first" }.pressable(name, hand) { onFirst(call.key) }.testTag("$TELL_TAG.next.${call.key}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(SMALL).soapy(pointed, dark = dark), Alignment.Center) { InBubble(Bubble("talk", name, "talk") {}, SMALL) }
        Written(name, Modifier.widthIn(max = BUBBLE_WIDE))
    }
}

/** The [nth] of some that come up one after the other, and all go at once. It grows from where [from] is on it. */
@Composable
internal fun Modifier.comesUp(nth: Int, still: Boolean, goes: Boolean, from: TransformOrigin = TransformOrigin.Center): Modifier {
    val up = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(goes) {
        if (still) up.snapTo(if (goes) 0f else 1f)
        else if (goes) up.animateTo(0f, tween(TELL_GOES_MS))
        else { kotlinx.coroutines.delay(nth * 55L); up.animateTo(1f, tween(230, easing = CubicBezierEasing(0.2f, 1.5f, 0.45f, 1f))) }
    }
    return graphicsLayer {
        val f = up.value
        transformOrigin = from
        alpha = f.coerceIn(0f, 1f)
        // They come up small, and burst as large as they are.
        (if (goes) 1.18f - 0.18f * f else 0.4f + 0.6f * f).let { scaleX = it; scaleY = it }
    }
}

/** So long it takes until all of it has burst. */
const val TELL_GOES_MS = 140

internal val NAMED = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
private val ANSWER = TextStyle(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
private val SAID_LIT = androidx.compose.ui.graphics.Color(0xFFFFF7DC)
private const val SAID_LINES = 14
private val ABOUT = TextStyle(fontSize = 11.5.sp, lineHeight = 15.sp)
private val ABOUT_PAPER = androidx.compose.ui.graphics.Color(0x14000000)
private val ABOUT_ROUND = RoundedCornerShape(12.dp)
private const val WORD_MOST = 7
private const val NEXT_MOST = 3

/** The largest of them is the nearest to what is said. */
private const val DROPS = 3
private val DROP = listOf(13.dp, 10.dp, 7.dp)
private val SMALL = 44.dp
private val SAID_WIDE = 300.dp
private val ABOUT_WIDE = 400.dp
private val SAID_ROUND = 24.dp
private val LONG_MOST = 280.dp
private val LONG_ROUND = 22.dp
private val NEXT_ROUND = 18.dp
internal val TELLS_BETWEEN = 6.dp
internal val AT_EDGE = 8.dp
private val HEAD_ROOM = 13.dp
private val CORNER_ROOM = 34.dp
internal val FOOT = 12.dp
