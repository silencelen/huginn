package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.BubbleRing
import com.silencelen.huginn.ui.BubbleSide
import com.silencelen.huginn.ui.BuddyNotNow
import com.silencelen.huginn.ui.SpeechPlace
import com.silencelen.huginn.ui.edgePlace
import com.silencelen.huginn.ui.signPlace
import com.silencelen.huginn.ui.speechPlace
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.delay

/*
 * What goes round the buddy, over whatever it stands in: the ring of soap bubbles, a speech bubble over somebody's head, and its
 * face at the edge of a window it is not in. Where each of those goes is in [BubbleRing], [speechPlace] and [edgePlace]. A place is
 * asked for while they are put there, so that they go along with whoever they belong to.
 */

/** Where the mouse is over all of this. Null: nowhere, or it is a finger that has been lifted. */
internal class NearHand { var at: Offset? = null }

/** [to] has the keyboard now. After a click nothing in a window takes it before that is told that there is one in use. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun InputModeManager.gives(to: FocusRequester) {
    requestInputMode(InputMode.Keyboard)
    runCatching { to.requestFocus() }
}

/**
 * The bubbles as the keyboard goes from one to the next.
 *
 * @param only there is nothing else to go to while they are there: Tab goes round and round as the arrows do
 */
internal class BubbleKeys(private val input: InputModeManager, private val only: Boolean = false) {
    private val all = HashMap<String, FocusRequester>()
    fun of(id: String): FocusRequester = all.getOrPut(id) { FocusRequester() }

    /** Those that are there, and the one that has the keyboard. */
    var ids = emptyList<String>()
    var on: String? = null

    /** What is in a row, and not round something, has a first one and a last one. */
    var ends = emptyList<String>()

    /** To the one that is [by] further on than the one that has it, round and round. With none of them it is the first, or the last. */
    fun go(by: Int) {
        if (ids.isEmpty()) return
        val at = ids.indexOf(on)
        to(ids[if (at < 0) (if (by > 0) 0 else ids.lastIndex) else (at + by).mod(ids.size)])
    }

    fun to(id: String) = input.gives(of(id))

    /** What the arrow keys do, Home and End, and Tab for whoever is not in here yet. With Alt, Ctrl or Cmd they are somebody else's. */
    fun hears(event: KeyEvent): Boolean {
        if (event.withAnother) return false
        (if (event.key == Key.MoveHome) ends.firstOrNull() else if (event.key == Key.MoveEnd) ends.lastOrNull() else null)?.let { if (event.type == KeyEventType.KeyDown) to(it); return true }
        val by = when (event.key) {
            Key.DirectionRight, Key.DirectionDown -> 1
            Key.DirectionLeft, Key.DirectionUp -> -1
            Key.Tab -> if (!only && on != null) return false else if (event.isShiftPressed) -1 else 1
            else -> return false
        }
        if (event.type == KeyEventType.KeyDown) go(by)
        return true
    }
}

/** With one of these held down a key is the window's, and nobody's in here. */
internal val KeyEvent.withAnother: Boolean get() = isAltPressed || isCtrlPressed || isMetaPressed

/** One that has the keyboard, by its [id], as [keys] go round them. */
internal fun Modifier.walked(keys: BubbleKeys, id: String): Modifier = focusRequester(keys.of(id)).onFocusChanged { if (it.isFocused) keys.on = id else if (keys.on == id) keys.on = null }

/**
 * Those of [now] that are shown. While they are up nothing in there moves, comes or goes: what is not among them any more is dimmed and says
 * why, and what is new is there the next time. Whatever leads [back] still does.
 */
@Composable
private fun asTheyCame(part: Any?, now: List<Bubble>, over: String): List<Bubble> {
    val first = remember(part) { now.map { it.id } }
    val last = remember(part) { HashMap<String, Bubble>() }
    for (it in now) last[it.id] = it
    return first.map { id -> now.firstOrNull { it.id == id } ?: last.getValue(id).let { if (id == BACK) it else it.over(over) } }
}
internal const val BACK = "back"

/**
 * The [bubbles] round [body], and what there is to say [under] that. They go along with it. With other ones in their place
 * ([part]) the new ones come up as the first have.
 *
 * @param body where that is in here. Null: it is not to be seen, and then nothing of this is.
 * @param near where the mouse is
 * @param keys is told what the keyboard does here
 * @param only the keyboard goes nowhere else while they are there
 * @param onAway nobody has been near them for a while. Null: they stay.
 * @param over why something that was there as they came up is not possible any more
 * @param onWhy hears why nothing comes of the one that was pressed last. Null: nothing was, or it is possible by now.
 * @param into the part of all there is here that they are to be in
 * @param foot what has to be there too, however long it is: under that as well, or along the upper edge where there is no room for it
 * @param under is told the same as [onWhy]
 */
@Composable
internal fun RoundBubbles(
    bubbles: List<Bubble>, part: Any?, body: () -> BubbleBox?, still: Boolean, modifier: Modifier = Modifier, near: NearHand = NearHand(), keys: ((BubbleKeys?) -> Unit)? = null, only: Boolean = false, onAway: (() -> Unit)? = null,
    over: String = BuddyNotNow.OVER, onWhy: (String?) -> Unit = {}, into: (all: BubbleBox) -> BubbleBox = { it }, foot: @Composable () -> Unit = {}, under: @Composable (whyNot: String?) -> Unit = {},
) = BoxWithConstraints(modifier) {
    val all = asTheyCame(part, bubbles, over)
    // As large as somebody's letters are, as long as there is room for that. It is looked for once: they do not grow and shrink while they are there.
    val density = LocalDensity.current
    val most = LocalDensity.current.fontScale.coerceAtMost(LETTERS_MOST)
    val sizes = remember(most) { generateSequence(most) { (it - 0.1f).takeIf { less -> less > 1f } } + 1f }
    val scale = remember(density, part, constraints) {
        val edge = with(density) { EDGE.roundToPx() }
        val window = into(BubbleBox(edge, edge, constraints.maxWidth - edge, constraints.maxHeight - edge))
        val at = Snapshot.withoutReadObservation { body() }?.within(window)
        mutableFloatStateOf(if (at == null || most <= 1f) most.coerceAtLeast(MIN_NAMES) else sizes.first { it <= 1f || density.ringOf(it).fits(all.size, at, window) })
    }
    // What is said beside it can take the room of some of that.
    val smaller = { at: BubbleBox, window: BubbleBox, sign: BubbleBox -> sizes.firstOrNull { it < scale.floatValue && density.ringOf(it).fits(all.size, at, window, sign) }?.let { scale.floatValue = it } }
    CompositionLocalProvider(LocalNames provides scale.floatValue) { Ringed(all, part, body, still, near, keys, only, onAway, onWhy, into, { at, window, sign -> smaller(at, window, sign) }, foot, under) }
}

/** The same bubbles in rows under each other, for somebody round whom there is no room for them. They are as high as that takes. */
@Composable
internal fun BubblesInRows(
    bubbles: List<Bubble>, part: Any?, still: Boolean, modifier: Modifier = Modifier, near: NearHand = NearHand(), keys: ((BubbleKeys?) -> Unit)? = null, onAway: (() -> Unit)? = null, over: String = BuddyNotNow.OVER, onWhy: (String?) -> Unit = {},
) = Box(modifier) {
    CompositionLocalProvider(LocalNames provides LocalDensity.current.fontScale.coerceIn(MIN_NAMES, LETTERS_MOST)) { AsDrawn { Ringed(asTheyCame(part, bubbles, over), part, null, still, near, keys, only = true, onAway, onWhy, { it }, { _, _, _ -> }, {}) {} } }
}

private const val MIN_NAMES = 0.85f

internal fun Density.ringOf(letters: Float) = BubbleRing(BUBBLE.roundToPx(), (BUBBLE_WIDE * letters).roundToPx(), (BUBBLE + BUBBLE_NAME * letters).roundToPx(), FAR.roundToPx(), HIGH.roundToPx())

@Composable
private fun Ringed(
    bubbles: List<Bubble>, part: Any?, body: (() -> BubbleBox?)?, still: Boolean, near: NearHand, keys: ((BubbleKeys?) -> Unit)?, only: Boolean, onAway: (() -> Unit)?, onWhy: (String?) -> Unit, into: (all: BubbleBox) -> BubbleBox,
    onCrowded: (at: BubbleBox, window: BubbleBox, sign: BubbleBox) -> Unit, foot: @Composable () -> Unit, under: @Composable (whyNot: String?) -> Unit,
) {
    val density = LocalDensity.current
    val letters = nameScale()
    val across = BUBBLE_WIDE * letters
    val ring = remember(density, letters) { density.ringOf(letters) }
    val input = LocalInputModeManager.current
    val walk = remember { BubbleKeys(input, only) }
    SideEffect { walk.ids = bubbles.map { it.id } }
    var pressed by remember(part) { mutableStateOf<String?>(null) }
    val why = bubbles.firstOrNull { it.id == pressed }?.whyNot
    val tell by rememberUpdatedState(onWhy)
    DisposableEffect(why) { tell(why); onDispose { tell(null) } }
    if (keys != null) DisposableEffect(keys, walk) { keys(walk); onDispose { keys(null) } }
    val cells = remember { arrayOf(emptyList<BubbleBox>()) }
    // What had the keyboard goes with the ones that go. The first of the new ones has it then, which is the way back as a rule.
    val had = remember(part) { walk.on != null }
    LaunchedEffect(part) { if (had) { withFrameNanos { }; bubbles.firstOrNull()?.let { walk.to(it.id) } } }
    if (onAway != null) {
        val away by rememberUpdatedState(onAway)
        val waits = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(ALONE_MS, containsText = true, containsControls = true) ?: ALONE_MS
        val room = with(density) { NEAR.roundToPx() }
        LaunchedEffect(part, waits) {
            var alone = 0L
            while (alone < waits) {
                delay(LOOKS_MS)
                val hand = near.at
                val here = walk.on != null || hand != null && body == null || hand != null && cells[0].any { hand.x >= it.left - room && hand.x < it.right + room && hand.y >= it.top - room && hand.y < it.bottom + room }
                alone = if (here) 0 else alone + LOOKS_MS
            }
            away()
        }
    }
    Layout(
        contents = listOf({ under(why) }, foot) + bubbles.mapIndexed { n, bubble ->
            @Composable {
                key(part, bubble.id) {
                    DisposableEffect(Unit) { onDispose { if (walk.on == bubble.id) walk.on = null } }
                    // Whatever was pressed before is not asked about any more.
                    val one = if (!bubble.can) bubble else Bubble(bubble.id, bubble.name, bubble.picture, bubble.says, bubble.face, worn = bubble.worn) { pressed = null; bubble.press() }
                    SoapBubble(one, Modifier.walked(walk, bubble.id), nth = n, still = still, onWhy = { pressed = bubble.id })
                }
            }
        },
        modifier = Modifier.then(if (body == null) Modifier.fillMaxWidth() else Modifier.fillMaxSize()).focusGroup(),
    ) { all, room ->
        if (body == null) return@Layout inRows(all.drop(2), across.roundToPx(), room.maxWidth)
        val (wide, tall) = room.maxWidth to room.maxHeight
        val edge = EDGE.roundToPx()
        val full = into(BubbleBox(edge, edge, wide - edge, tall - edge))
        // Of somebody who has gone out of the window they are at the edge of it where that was.
        val of = body()?.within(full)
        val whole = signAt(all[0] + all[1], of, full)
        // Beside them, or over them, it would take the room of the bubbles.
        val top = all[1].takeIf { it.isNotEmpty() && whole != null && of != null && whole.top < of.bottom }?.map { it.measure(Constraints(maxWidth = full.wide, maxHeight = full.tall)) }
        val window = if (top == null) full else full.copy(top = (full.top + top.sumOf { it.height } + edge).coerceAtMost(full.bottom))
        val sign = sign(if (top == null) all[0] + all[1] else all[0], of?.within(window), window)
        val put = all.drop(2).map { some -> some.map { it.measure(Constraints(maxWidth = (across + 8.dp).roundToPx())) } }
        layout(wide, tall) {
            val here = body()?.within(window) ?: return@layout
            val places = ring.places(bubbles.size, here, window, sign?.at)
            if (ring.crowded && sign != null) onCrowded(here, window, sign.at)
            cells[0] = places
            for ((some, at) in put.zip(places)) for (one in some) one.place(at.left + (at.wide - one.width) / 2, at.top)
            sign?.placeIn(this)
            var down = full.top
            top?.forEach { it.place(full.x - it.width / 2, down); down += it.height }
        }
    }
}

/** Each of [all] as wide as [across] and in the middle of that, as many beside each other as there are [wide], and no row much shorter than another. */
private fun MeasureScope.inRows(all: List<List<Measurable>>, across: Int, wide: Int): MeasureResult {
    val put = all.map { some -> some.map { it.measure(Constraints(maxWidth = across + 8.dp.roundToPx())) } }
    val tall = (put.maxOfOrNull { some -> some.maxOf { it.height } } ?: 0) + Scale.s4.roundToPx()
    val most = (wide / across).coerceAtLeast(1)
    val down = (put.size + most - 1) / most
    val rows = if (down == 0) emptyList() else put.chunked((put.size + down - 1) / down)
    return layout(wide, rows.size * tall) {
        rows.forEachIndexed { at, row ->
            val from = (wide - row.size * across) / 2
            row.forEachIndexed { n, some -> for (one in some) one.place(from + n * across + (across - one.width) / 2, at * tall) }
        }
    }
}

/** A few words that have their place [at] somebody. */
private class Sign(private val words: List<Placeable>, val at: BubbleBox) {
    fun placeIn(scope: Placeable.PlacementScope) = with(scope) {
        var down = at.top
        for (one in words) { one.place(at.x - one.width / 2, down); down += one.height }
    }
}

/** Where they go, as wide as there is room for there ([signPlace]). Null: there are none, or nobody is there. */
private fun MeasureScope.signAt(words: List<Measurable>, of: BubbleBox?, window: BubbleBox): BubbleBox? {
    if (of == null || words.isEmpty()) return null
    val most = words.maxOf { it.maxIntrinsicWidth(Constraints.Infinity) }.coerceAtMost(SIGN_WIDE.roundToPx())
    return signPlace(of, most, window, UNDER.roundToPx(), SIGN_LEAST.roundToPx()) { wide -> words.sumOf { it.minIntrinsicHeight(wide) } }
}

private fun MeasureScope.sign(words: List<Measurable>, of: BubbleBox?, window: BubbleBox): Sign? = signAt(words, of, window)?.let { at ->
    Sign(words.map { it.measure(Constraints(maxWidth = at.wide, maxHeight = window.tall.coerceAtLeast(0))) }, at)
}

/** A few words right under the feet of whoever is at [of], or beside them where there is no room for that. A click goes through it. */
@Composable
internal fun Under(of: () -> BubbleBox?, modifier: Modifier = Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { all, room ->
    val edge = EDGE.roundToPx()
    val sign = sign(all, of(), BubbleBox(edge, edge, room.maxWidth - edge, room.maxHeight - edge))
    layout(room.maxWidth, room.maxHeight) { sign?.placeIn(this) }
}

/** From the middle to those at the sides, and to the one over it. */
private val FAR = 116.dp
private val HIGH = 100.dp

/** Nothing of them is nearer to the edge than this, what is under it begins so far under its feet, and is no wider than that. */
private val EDGE = 4.dp
private val UNDER = 6.dp
private val SIGN_WIDE = 300.dp
private val SIGN_LEAST = 110.dp

/** With nobody near them for so long they go by themselves; and so often that is looked for. A hand is near from so far on. */
internal const val ALONE_MS = 14_000L
private const val LOOKS_MS = 250L
private val NEAR = 56.dp

// ------------------------------------------------------------ what is said

/** The paper of what is said, and the ink on it: the same by day and by night, as all that is out there. */
internal val SAID_PAPER = Color(0xFFFFFDF4)
internal val SAID_INK = Color(0xFF2A2F45)
internal val SAID_FAINT = Color(0xFF666A80)

/**
 * A round speech bubble that belongs to whoever or whatever is at [of], and points at that with its tail. It is over that, or
 * where there is room for it, and always inside. Null: it stands at the foot, and points at nothing.
 *
 * @param most this part of the height is the most it takes
 * @param through nothing in it can be pressed: a cursor is on what is under it
 * @param onPlace hears where the bubble is, without its tail
 */
@Composable
internal fun Speech(of: () -> BubbleBox?, still: Boolean, modifier: Modifier = Modifier, bubble: Modifier = Modifier, most: Float = 0.6f, through: Boolean = false, onPlace: (BubbleBox) -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    val up = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { up.animateTo(1f, tween(COMES_MS, easing = CubicBezierEasing(0.2f, 1.4f, 0.45f, 1f))) }
    fun Modifier.comes() = graphicsLayer { val f = up.value; alpha = f.coerceIn(0f, 1f); scaleX = 0.7f + 0.3f * f; scaleY = 0.7f + 0.3f * f }
    Layout(
        contents = listOf<@Composable () -> Unit>(
            {
                // A press on it is not one beside it.
                Column(Modifier.comes().shadow(5.dp, ROUND).background(SAID_PAPER, ROUND).then(if (through) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { } }).then(bubble)) {
                    CompositionLocalProvider(LocalContentColor provides SAID_INK) { AsRead { content() } }
                }
            },
        ) + BubbleSide.entries.map { side -> @Composable { Tail(side, Modifier.comes()) } },
        modifier = modifier,
    ) { all, room ->
        val (wide, tall) = room.maxWidth to room.maxHeight
        val edge = Scale.s8.roundToPx()
        val it = all[0].map { it.measure(Constraints(maxWidth = (wide - 2 * edge).coerceIn(0, SAYS_WIDE.roundToPx()), maxHeight = maxOf((tall * most).toInt(), (SAYS_LEAST * fontScale).roundToPx()).coerceAtMost((tall - 2 * edge).coerceAtLeast(0)))) }.first()
        val tails = all.drop(1).map { some -> some.map { tail -> tail.measure(Constraints()) } }
        layout(wide, tall) {
            val window = BubbleBox(edge, edge, wide - edge, tall - edge)
            val gap = TAIL.roundToPx()
            val at = of()?.let { on -> speechPlace(on, it.width, it.height, window, gap, CORNER.roundToPx()) }
                ?: SpeechPlace(BubbleBox((wide - it.width) / 2, window.bottom - it.height, (wide - it.width) / 2 + it.width, window.bottom), null, 0)
            // Under the bubble, and that lies a little over it: the two are one.
            for (tail in at.side?.let { side -> tails[side.ordinal] }.orEmpty()) at.box.let { box ->
                val lies = 1.dp.roundToPx()
                when (at.side) {
                    BubbleSide.OVER -> tail.place(box.left + at.tail - tail.width / 2, box.bottom - lies)
                    BubbleSide.UNDER -> tail.place(box.left + at.tail - tail.width / 2, box.top - tail.height + lies)
                    BubbleSide.LEFT -> tail.place(box.right - lies, box.top + at.tail - tail.height / 2)
                    BubbleSide.RIGHT -> tail.place(box.left - tail.width + lies, box.top + at.tail - tail.height / 2)
                    null -> Unit
                }
            }
            it.place(at.box.left, at.box.top, zIndex = 1f)
            onPlace(at.box)
        }
    }
}

/** Words in as many lines as they need anyway, and those as long as each other: not one word alone in the last of them. */
internal fun Modifier.evenly(): Modifier = layout { words, room ->
    val most = words.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(room.maxWidth)
    val high = words.minIntrinsicHeight(most)
    var (less, wide) = most / 2 to most
    while (wide - less > 1) ((less + wide) / 2).let { if (words.minIntrinsicHeight(it) > high) less = it else wide = it }
    val placed = words.measure(room.copy(minWidth = 0, maxWidth = wide))
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

/** The tail of one that is on that [side] of what it is about. */
@Composable
internal fun Tail(side: BubbleSide, modifier: Modifier) {
    val upright = side == BubbleSide.OVER || side == BubbleSide.UNDER
    Canvas(modifier.size(if (upright) TAIL_WIDE else TAIL, if (upright) TAIL else TAIL_WIDE)) {
        val (w, h) = size
        // It ends in a round tip, a little to one side as if it had been drawn by hand.
        val path = Path().apply {
            when (side) {
                BubbleSide.OVER -> { moveTo(0f, 0f); quadraticTo(w * 0.42f, h * 0.35f, w * 0.44f, h * 0.94f); quadraticTo(w * 0.5f, h * 1.06f, w * 0.56f, h * 0.94f); quadraticTo(w * 0.66f, h * 0.35f, w, 0f) }
                BubbleSide.UNDER -> { moveTo(0f, h); quadraticTo(w * 0.42f, h * 0.65f, w * 0.44f, h * 0.06f); quadraticTo(w * 0.5f, -h * 0.06f, w * 0.56f, h * 0.06f); quadraticTo(w * 0.66f, h * 0.65f, w, h) }
                BubbleSide.LEFT -> { moveTo(0f, 0f); quadraticTo(w * 0.35f, h * 0.42f, w * 0.94f, h * 0.44f); quadraticTo(w * 1.06f, h * 0.5f, w * 0.94f, h * 0.56f); quadraticTo(w * 0.35f, h * 0.66f, 0f, h) }
                BubbleSide.RIGHT -> { moveTo(w, 0f); quadraticTo(w * 0.65f, h * 0.42f, w * 0.06f, h * 0.44f); quadraticTo(-w * 0.06f, h * 0.5f, w * 0.06f, h * 0.56f); quadraticTo(w * 0.65f, h * 0.66f, w, h) }
            }
            close()
        }
        drawPath(path, SAID_PAPER)
    }
}

internal val ROUND = RoundedCornerShape(24.dp)
private val CORNER = 34.dp
private val TAIL = 15.dp
private val TAIL_WIDE = 24.dp
private val SAYS_WIDE = 300.dp

/** With less room than this nobody could read it, and with larger letters that is more: then it is over what it is about. */
private val SAYS_LEAST = 200.dp
private const val COMES_MS = 220

/** One of the answers in a speech bubble. The [first] is the one that does it. [snug]: there is little room for both beside each other. */
@Composable
internal fun SaidButton(words: String, tag: String, first: Boolean, modifier: Modifier = Modifier, snug: Boolean = false, onPress: () -> Unit) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val focused by hand.collectIsFocusedAsState()
    val paper = if (first) (if (pointed) YES_LIT else YES) else if (pointed) NO_LIT else NO
    Box(
        modifier.heightIn(min = 48.dp).hoverable(hand).pointerHoverIcon(PointerIcon.Hand).semantics(mergeDescendants = true) { }.pressable(words, hand, onPress).testTag(tag).padding(vertical = 5.dp)
            .then(if (focused) Modifier.border(2.dp, SAID_INK, CircleShape) else Modifier).background(paper, CircleShape).padding(horizontal = if (snug) Scale.s12 else Scale.s16),
        contentAlignment = Alignment.Center,
    ) { Text(words, color = if (first) Color.White else SAID_INK, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1) }
}

private val YES = Color(0xFF2E6B45)
private val YES_LIT = Color(0xFF3A8156)
private val NO = Color(0xFFECE4CD)
private val NO_LIT = Color(0xFFE0D5B6)

/** The answers to a question, beside each other, and with large letters under each other. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Answers(modifier: Modifier = Modifier, content: @Composable () -> Unit) = FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(Scale.s8)) { content() }

/** What puts it away, small in its corner: a click beside it, or Escape, does the same. */
@Composable
internal fun SaidAway(tag: String, modifier: Modifier = Modifier, onPress: () -> Unit) {
    val hand = remember { MutableInteractionSource() }
    val on = hand.collectIsHoveredAsState().value || hand.collectIsFocusedAsState().value
    Box(
        modifier.size(48.dp).hoverable(hand).pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = "Close" }.pressable("Put it away", hand, onPress).testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(26.dp).background(if (on) NO else Color.Transparent, CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Close, contentDescription = null, tint = if (on) SAID_INK else SAID_FAINT, modifier = Modifier.size(16.dp)) }
    }
}

// ------------------------------------------------------------ at the edge of the window

/**
 * Something that is out of the window, in a bubble at the edge of it on the side where that is ([at]), with a small point outwards.
 * With something to ask it has a mark on it, and nudges.
 *
 * @param at where that is in here, also far outside. Null: nowhere.
 * @param says what a press does, or what it wants: for whoever has it read out, or points at it
 */
@Composable
internal fun EdgeBubble(at: () -> BubbleBox?, says: String, tag: String, still: Boolean, modifier: Modifier = Modifier, face: BuddySheet? = null, picture: String = "home", asks: Boolean = false, onPress: () -> Unit) {
    val hand = remember { MutableInteractionSource() }
    val on = hand.collectIsHoveredAsState().value || hand.collectIsFocusedAsState().value
    val focused by hand.collectIsFocusedAsState()
    val nudges = swings(with(LocalDensity.current) { NUDGES.roundToPx() }, NUDGE_MS, still = still || !asks)
    val up = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) { up.animateTo(1f, tween(COMES_MS, easing = CubicBezierEasing(0.2f, 1.4f, 0.45f, 1f))) }
    BoxWithConstraints(modifier) {
        val size = with(LocalDensity.current) { EDGE_SIZE.roundToPx() }
        val window = BubbleBox(0, 0, constraints.maxWidth, constraints.maxHeight)
        val where by rememberUpdatedState(at)
        val side by remember(window, size) { derivedStateOf { where()?.let { edgePlace(it, size, window) }?.second } }
        side?.let { edge ->
            Box(
                Modifier.offset { where()?.let { edgePlace(it, size, window) }?.first?.let { IntOffset(it.left, it.top) } ?: IntOffset.Zero }.graphicsLayer {
                    alpha = up.value.coerceIn(0f, 1f); scaleX = 0.5f + 0.5f * up.value; scaleY = scaleX
                    val by = nudges.intValue.toFloat()
                    translationX = if (edge == BubbleSide.LEFT) by else if (edge == BubbleSide.RIGHT) -by else 0f
                    translationY = if (edge == BubbleSide.OVER) by else if (edge == BubbleSide.UNDER) -by else 0f
                }
                    .size(EDGE_SIZE).hoverable(hand).pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = says }.pressable(says, hand, onPress)
                    .testTag(tag).padding(POINT).drawBehind { points(edge) }.soapy(bright = on, ringed = focused),
                contentAlignment = Alignment.Center,
            ) {
                InBubble(Bubble(tag, says, picture, face = face) {})
                if (asks) Mark(Modifier.align(Alignment.TopEnd))
            }
            if (on) where()?.let { edgePlace(it, size, window) }?.let { (it, _) -> Beside({ it }, says, "$tag.says") }
        }
    }
}

/** What a bubble at the edge of a window says, beside it on the side where there is room. */
@Composable
private fun Beside(of: () -> BubbleBox, says: String, tag: String) = Layout({ Lined(says, MaterialTheme.typography.labelLarge, Modifier.testTag(tag)) }, Modifier.fillMaxSize()) { all, room ->
    val (gap, it) = Scale.s4.roundToPx() to of()
    val words = all.first().measure(Constraints(maxWidth = (maxOf(it.left, room.maxWidth - it.right) - 2 * gap).coerceIn(0, SIGN_WIDE.roundToPx())))
    layout(room.maxWidth, room.maxHeight) {
        val left = if (room.maxWidth - it.right >= it.left) it.right + gap else it.left - gap - words.width
        words.place(left, (it.y - words.height / 2).coerceIn(0, (room.maxHeight - words.height).coerceAtLeast(0)))
    }
}

private val EDGE_SIZE = 84.dp
private val POINT = 10.dp
private val NUDGES = 6.dp
private const val NUDGE_MS = 750

/** The small point outwards, on its edge of the bubble. */
private fun DrawScope.points(side: BubbleSide) {
    val (long, half) = 9.dp.toPx() to 8.dp.toPx()
    val (w, h) = size
    val path = Path().apply {
        when (side) {
            BubbleSide.LEFT -> { moveTo(-long, h / 2); lineTo(2f, h / 2 - half); lineTo(2f, h / 2 + half) }
            BubbleSide.RIGHT -> { moveTo(w + long, h / 2); lineTo(w - 2f, h / 2 - half); lineTo(w - 2f, h / 2 + half) }
            BubbleSide.OVER -> { moveTo(w / 2, -long); lineTo(w / 2 - half, 2f); lineTo(w / 2 + half, 2f) }
            BubbleSide.UNDER -> { moveTo(w / 2, h + long); lineTo(w / 2 - half, h - 2f); lineTo(w / 2 + half, h - 2f) }
        }
        close()
    }
    drawPath(path, NIGHT.copy(alpha = 0.45f), style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
    drawPath(path, SAID_PAPER)
}

/** It has something to ask. */
@Composable
private fun Mark(modifier: Modifier) = Box(modifier.size(20.dp).background(SAID_PAPER, CircleShape).padding(2.dp).background(Color(0xFFE2543A), CircleShape), contentAlignment = Alignment.Center) {
    Text("?", color = Color.White, fontSize = 11.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold)
}
