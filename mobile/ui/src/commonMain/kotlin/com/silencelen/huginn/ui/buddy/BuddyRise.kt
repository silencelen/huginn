package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.silencelen.huginn.data.BubblePictures
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.ui.BubbleBox
import kotlin.math.roundToInt

/**
 * The bubbles that rise from the buddy over the list it sits under: whether they are [up], and which of them. For as long as they are, or
 * something is asked over its head, that list steps back ([stepsBack]).
 *
 * @param round they go round itself, where it stands. Else they come up over its home.
 */
@Stable
class BuddyRise(internal val round: Boolean = false) {
    var up: Boolean by mutableStateOf(false)
        private set

    private var at: BubblePart? by mutableStateOf(null)

    /** Which of them are there. Null: the first ones. */
    var part: BubblePart?
        get() = at
        set(to) { at = to; wrong = null }

    /** It was on its way as somebody called for them: they come up as soon as it is there, but for somebody who has turned to something else by then ([leaves]). */
    var wanted = false

    /** Somebody has called for them with the keyboard: then the first of them has that, and the buddy again after them. */
    internal var byKey = false
        private set

    /** What they come up over, and in that the home of the buddy, and itself. */
    internal var whole: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    internal var home: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    internal var itself: LayoutCoordinates? by mutableStateOf(null, neverEqualPolicy())
    /** All that there is round that. */
    internal var around: LayoutCoordinates? = null
    internal val near = NearHand()
    internal var keys: BubbleKeys? = null
    internal val back = FocusRequester()

    /** Something has to be answered first: this is the no to that. */
    internal var asking: (() -> Unit)? by mutableStateOf(null)

    /** One of the two is there, over all that lies here. */
    internal val there: Boolean get() = up || asking != null

    /** There is something to step back from: they, or what is asked. */
    val goesBack: Boolean get() = there

    /** Why nothing has come of the last press on one of them. Null: something has. */
    internal var whyNot: String? by mutableStateOf(null)

    /** The server has not done what the last one of them was to do, and why. */
    private var wrong: String? by mutableStateOf(null)

    /** Either of the two: what there is to read where it stands. */
    val told: String? get() = whyNot ?: wrong

    /** [why] the server has not done what somebody has pressed, or null while they wait for that. False: they are not up any more, and it has to be said elsewhere. */
    fun failed(why: String?): Boolean { if (up) wrong = why; return up }

    /** The last press while they were there. */
    val clicks = LastPress()
    internal fun over(): Any? = if (asking != null) "asked" else if (up) "up" to part else null

    /** Whether the keyboard was in the list as they came, and what has it here instead, once that is [drawn]. */
    internal var inList = false
    internal val all = FocusRequester()
    internal var drawn = false

    fun open(byKey: Boolean = false) {
        wanted = false
        if (up) return
        part = null
        this.byKey = byKey
        up = true
    }

    fun close() { up = false; wrong = null }

    /** A press beside them: the no to what is asked, or away with them. */
    internal fun beside() { asking?.let { it(); return }; close() }

    /** Somebody has turned to something else: that is a no as well, and there is nothing of it any more. */
    fun leaves() { wanted = false; asking?.invoke(); close() }

    /** The no to what is asked, or to the ones before, or away with them. False: there were none. */
    fun back(): Boolean {
        asking?.let { it(); return true }
        if (!up) return false
        if (part != null) part = part?.from else close()
        return true
    }

    private fun boxOf(what: LayoutCoordinates?): BubbleBox? {
        val (all, it) = (whole?.takeIf { it.isAttached } ?: return null) to (what?.takeIf { it.isAttached } ?: return null)
        val at = all.localBoundingBoxOf(it, clipBounds = false)
        return BubbleBox(at.left.roundToInt(), at.top.roundToInt(), at.right.roundToInt(), at.bottom.roundToInt())
    }
    internal fun body(): BubbleBox? = boxOf(itself)

    /** Whether [at], in all that is [around], is in what they rise over. */
    internal fun holds(at: Offset): Boolean {
        val (all, round) = (whole?.takeIf { it.isAttached } ?: return false) to (around?.takeIf { it.isAttached } ?: return false)
        return Rect(Offset.Zero, all.size.toSize()).contains(all.localPositionOf(round, at))
    }

    /** What there is of [all] over its home: they come up there, and what it says beside itself can be read still. Is that not as high as [least], they have some of its home as well. */
    internal fun over(all: BubbleBox, least: Int): BubbleBox = boxOf(home)?.let { all.copy(bottom = it.top.coerceAtLeast(all.top + least).coerceAtMost(all.bottom)) } ?: all

    /** What they stand round there: a point [up] from the edge of its home, over its head or as far [aside] of that as the middle of all this is. */
    internal fun from(least: Int, up: Int, aside: Int): BubbleBox? = body()?.let {
        val all = whole?.size?.run { BubbleBox(0, 0, width, height) } ?: return null
        val (x, y) = it.x + (all.x - it.x).coerceIn(-aside, aside) to over(all, least).bottom - up
        BubbleBox(x - 1, y - 1, x + 1, y + 1)
    }
}

/** For all that they rise over, with the buddy in it: a click beside them puts them away, and so does Escape. The arrow keys go from one to the next. */
fun Modifier.risesOver(rise: BuddyRise): Modifier = onGloballyPositioned { rise.whole = it }
    .onceOver(rise.clicks, rise::over)
    .onKeyEvent { event ->
        if (!rise.there) return@onKeyEvent false
        if (event.key != Key.Escape) return@onKeyEvent rise.keys?.hears(event) == true
        if (event.type == KeyEventType.KeyDown) rise.back()
        true
    }
    .pointerInput(rise) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Final).let { event ->
                val finger = event.changes.firstOrNull()
                rise.near.at = finger?.position?.takeIf { event.type != PointerEventType.Exit && !(finger.type == PointerType.Touch && !finger.pressed) }
            }
        }
    }
    .pointerInput(rise) {
        awaitEachGesture {
            val on = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
            // Not the press that has called for them.
            val there = rise.there
            if (there && !on.isConsumed && waitForUpOrCancellation(PointerEventPass.Final) != null) rise.beside()
        }
    }

/** For the whole window round that: a press beside what they rise over does there what it does, and puts them away. */
fun Modifier.beside(rise: BuddyRise): Modifier = onGloballyPositioned { rise.around = it }.onceOver(rise.clicks, rise::over).pointerInput(rise) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).let { event ->
            if (event.type == PointerEventType.Press && rise.there && event.changes.none { rise.holds(it.position) }) rise.leaves()
        }
    }
}

/** For the list itself: while they are there it is seen through a mist, nobody finds anything in it, and a press on it is one beside them. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.stepsBack(rise: BuddyRise, still: Boolean): Modifier {
    val there = rise.there
    val seen by animateFloatAsState(if (there) STEPPED_BACK else 1f, if (still) snap() else tween(STEPS_MS), label = "list")
    return graphicsLayer { alpha = seen }.then(
        if (!there) Modifier else Modifier.clearAndSetSemantics { }.pointerInput(rise) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent(PointerEventPass.Initial).let { event ->
                    if (event.changes.any { it.changedToUp() }) rise.beside()
                    event.changes.forEach { it.consume() }
                }
            }
        },
    ).onFocusChanged { rise.inList = it.hasFocus }.focusProperties { enter = { if (!rise.there) FocusRequester.Default else if (rise.drawn) rise.all else FocusRequester.Cancel } }.focusGroup()
}

/** So much is left of the list. */
internal const val STEPPED_BACK = 0.2f
private const val STEPS_MS = 200

/** For the home of the buddy, and for itself in that: the keyboard goes back there after them. */
internal fun Modifier.homeOf(rise: BuddyRise): Modifier = onGloballyPositioned { rise.home = it }
fun Modifier.risesFrom(rise: BuddyRise): Modifier = onGloballyPositioned { rise.itself = it }.focusRequester(rise.back)

/** For its whole home, and for itself wherever it is: the other button of the mouse calls for them as well, where that [can] be. [up] brings them. */
fun Modifier.callsUp(rise: BuddyRise, up: () -> Unit = { rise.open() }, can: () -> Boolean = { true }): Modifier = pointerInput(rise) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type != PointerEventType.Press || !event.buttons.isSecondaryPressed || !can()) continue
            up()
            // Nobody else has anything to do with this one, not even as it is let go.
            event.changes.forEach { it.consume() }
            do { val more = awaitPointerEvent(PointerEventPass.Initial); more.changes.forEach { it.consume() } } while (more.changes.any { it.pressed })
        }
    }
}

/**
 * The bubbles themselves, over all of that: [parts] of them, as [buddyBubbles] has them. And what has to be answered before one of
 * them does its work ([question]), in a speech bubble over its head.
 *
 * @param pictures what is in them. Null: this server has none, or they are not here yet.
 * @param ring false: there is no room for them here, and they are somewhere else ([BubblesInRows])
 * @param under what stands under it meanwhile, or beside it where there is no room for that. It is told why nothing has come of the last press.
 */
@Composable
fun BuddyRisen(
    rise: BuddyRise, parts: Map<BubblePart?, List<Bubble>>, question: BuddyConfirm?, pictures: BubblePictures?, still: Boolean, modifier: Modifier = Modifier, ring: Boolean = true, under: @Composable (whyNot: String?) -> Unit = {},
) {
    val no by rememberUpdatedState(question?.onNo)
    DisposableEffect(rise, question != null) { rise.asking = if (question == null) null else { { no?.invoke() } }; onDispose { rise.asking = null } }
    val there = rise.up || question != null
    // As they go this is known still, and what had the keyboard is not there any more a moment later.
    val inside = remember(rise) { booleanArrayOf(false) }
    val gone = remember(there) { !there && inside[0] }
    LaunchedEffect(gone) { if (gone) runCatching { rise.back.requestFocus() } }
    if (!there) return
    DisposableEffect(rise) { rise.drawn = true; onDispose { rise.drawn = false } }
    val takes = remember(question != null) { inside[0] || rise.byKey && question == null }
    // Whoever was in the list with the keyboard is not any more: it is in here, and at none of them yet.
    val had = remember { rise.inList }
    LaunchedEffect(question != null) { if (takes || had) { withFrameNanos { }; if (takes) rise.keys?.go(1) else runCatching { rise.all.requestFocus() } } }
    AsDrawn {
        Box(modifier.fillMaxSize().onFocusChanged { inside[0] = it.hasFocus }.focusRequester(rise.all).focusTarget()) {
            if (question != null) key(question.title) {
                val input = LocalInputModeManager.current
                val answers = remember { BubbleKeys(input, only = true) }
                DisposableEffect(rise, answers) { rise.keys = answers; onDispose { if (rise.keys === answers) rise.keys = null } }
                Speech(rise::body, still, Modifier.fillMaxSize(), Modifier.testTag("$BUDDY_SECTION_TAG.asked").semantics { paneTitle = question.title }) {
                    Asked(question, answers) { if (it) rise.close() }
                }
            } else if (ring) CompositionLocalProvider(LocalBubblePictures provides pictures?.pictures.orEmpty()) {
                val part = rise.part
                val (least, up, aside) = with(LocalDensity.current) { Triple(LEAST.roundToPx(), UP.roundToPx(), ASIDE.roundToPx()) }
                RoundBubbles(
                    parts[part].orEmpty(), part, { if (rise.round) rise.body() else rise.from(least, up, aside) }, still, Modifier.fillMaxSize(), rise.near, keys = remember(rise) { { rise.keys = it } }, only = true, onAway = rise::close,
                    over = parts.over(part), onWhy = { rise.whyNot = it }, into = { all -> if (rise.round) all else rise.over(all, least) }, under = under,
                )
            }
        }
    }
}

/** Three of them one over the other have room there. Their middle is so far over the edge of its home that the lowest just stand on that, and so far to the side of the buddy at the most. */
private val LEAST = BUBBLE_TALL * 3
private val UP = 70.dp
private val ASIDE = 110.dp

/** How it is, in a few lines under it, for whoever has them round it where it stands. [whyNot] nothing has come of the last press is there instead of why it feels so. */
@Composable
fun HowItIs(state: BuddyState, whyNot: String?) {
    val nowMs = remember { kotlin.time.Clock.System.now().toEpochMilliseconds() }
    ItsSign(state, weather = null, today = null, nowMs = nowMs, more = false, whyNot = whyNot)
}
