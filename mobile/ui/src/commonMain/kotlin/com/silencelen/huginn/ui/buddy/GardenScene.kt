package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenDressing
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenFit
import com.silencelen.huginn.ui.GardenGoing
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLeaving
import com.silencelen.huginn.ui.GardenLighting
import com.silencelen.huginn.ui.GardenPartying
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.GardenRocketing
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenSteps
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.bareWall
import com.silencelen.huginn.ui.brow
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.fit
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.shadeUnder
import com.silencelen.huginn.ui.system.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * A view of the garden or of one of its rooms: a picture that is wider than the view, and what stands in it.
 * Everything in it is placed in the picture's own pixels ([GardenFit]) and goes along together, by a finger, the
 * wheel, the arrow keys, or whatever moves the focus from one thing to the next.
 */

/** Pixels across one of the buddy's pictures. */
private const val ART = 32

/** What is seen of the garden, and where the picture's pixels are in it. [still]: nothing goes anywhere, it is there. */
@Stable
internal class GardenView(fit: GardenFit, val scroll: ScrollState, internal val wide: Int, internal val still: Boolean) {
    /** Its right end goes further along when something new comes there: that is no other view, and nothing in it moves. */
    var fit by mutableStateOf(fit)

    /** The column in the middle of the view. */
    val middle: Float get() = fit.from + (scroll.value + wide / 2f) / fit.pixel

    fun looks(): IntRange = fit.from + scroll.value / fit.pixel..fit.from + (scroll.value + wide - 1) / fit.pixel

    /** Whether all of the buddy is seen where it stands on column [x], and not only the middle of it. */
    fun shows(x: Int): Boolean = looks().let { seen -> x - GardenStroll.BODY in seen && x + GardenStroll.BODY in seen }

    /** What they see, and as much again on both sides of that: they find by themselves what is there. */
    fun near(): IntRange = looks().let { seen -> (seen.last - seen.first).let { seen.first - it..seen.last + it } }

    /** [left], or as near to that as something of this [width] is whole in the view, with [air] on both sides. */
    fun whole(left: Int, width: Int, air: Int): Int = left.coerceAtMost(scroll.value + wide - width - air).coerceAtLeast(scroll.value + air)

    /** Everything under the crown is this many rows further up than it would be. */
    var lifted by mutableIntStateOf(0)
        private set

    /** What a cloud over somebody's head is before, while there is one: no name is written over that. */
    var cloud by mutableStateOf<IntRect?>(null)

    fun across(x: Int): Int = (x - fit.from) * fit.pixel
    fun down(y: Int): Int = (fit.down(y) - if (y < fit.crown) 0 else lifted) * fit.pixel

    /** How far along it has to be for column [x] to be in the middle, or as near to that as it goes. */
    fun centred(x: Float): Int = ((x - fit.from) * fit.pixel - wide / 2f).roundToInt().coerceIn(0, (fit.across * fit.pixel - wide).coerceAtLeast(0))

    /** The last to move it were they themselves: by a finger, the wheel, or a key. */
    var byThem = false

    /** They do that just now, or a flick of theirs goes on still. */
    val led: Boolean get() = byThem && scroll.isScrollInProgress

    /** Goes along until column [x] is in the middle, or somebody takes hold of the garden: then it has not come so far, and says so. */
    suspend fun goTo(x: Float): Boolean {
        val was = led
        byThem = false
        onTheWay++
        try {
            // Whoever had hold of it before has that still.
            if (!unlessHeld { if (still) scroll.scrollTo(centred(x)) else scroll.animateScrollTo(centred(x)) } && was) byThem = true
        } finally { onTheWay-- }
        return abs(scroll.value - centred(x)) <= fit.pixel
    }

    /** So many of those are not there yet. */
    private var onTheWay = 0

    /** Column [x] is about in the middle, or as near to that as it goes. */
    fun sees(x: Float): Boolean = abs(scroll.value - centred(x)) <= wide / 4

    /** A step or two towards that: somebody goes along with what is at column [x] by now. While they are taken somewhere it would end that on the way. */
    suspend fun follow(x: Int) {
        if (onTheWay == 0) unlessHeld { scroll.scrollTo(scroll.value + (centred(x + 0.5f) - scroll.value).coerceIn(-FOLLOWS * fit.pixel, FOLLOWS * fit.pixel)) }
    }

    /** A finger that takes hold of the garden just then ends this [step], and not whoever makes them. False: one did. */
    private suspend fun unlessHeld(step: suspend () -> Unit): Boolean =
        try { step(); true } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); false }

    /** [wide] by [tall] of the picture's pixels in one [colour], from column [x] and row [y] on. */
    fun DrawScope.box(x: Int, y: Int, wide: Int, tall: Int, colour: Color, alpha: Float = 1f) =
        drawRect(colour, Offset(across(x).toFloat(), down(y).toFloat()), Size((wide * fit.pixel).toFloat(), (tall * fit.pixel).toFloat()), alpha)

    /** Lifts it as far as it takes for [place] to be whole in the upper [free] pixels of the view, and no further. Null: down again. */
    suspend fun lift(place: GardenPlace?, free: Int) {
        val to = if (place == null) 0 else lifted.coerceAtLeast(fit.down(place.y + place.tall) - free / fit.pixel).coerceAtMost(fit.down(place.y) - fit.crown).coerceAtLeast(0)
        if (still) lifted = to else animate(lifted.toFloat(), to.toFloat(), animationSpec = tween(CARD_MS)) { it, _ -> lifted = it.roundToInt() }
    }
}

/** So many columns a view goes along at once while it follows somebody: more than they do, so that it catches up. */
private const val FOLLOWS = 3

/**
 * @param like the picture its rows go by: the garden, or any part of the room
 * @param columns how wide all of its pictures are together, and [walk] the ones a view goes along
 * @param middle where a view was in this place when it was left, and where it is now
 * @param openAt the column in the middle when nobody has been here yet
 * @param keys has the arrow keys go along here for as long as this is the place that is open
 * @param still whoever goes along is there at once
 * @param onStep the left arrow key (-1) or the right one (1), when it means something else here than going along
 * @param onWalk somebody goes along by themselves
 * @param onTab somebody goes from one thing to the next with the keyboard
 * @param up the highest row of whoever is there besides, and is to be seen as well. Null: nobody is.
 */
@Composable
internal fun GardenScene(
    like: GardenPicture,
    columns: Int,
    walk: IntRange,
    middle: () -> Float?,
    onMiddle: (Float) -> Unit,
    openAt: GardenView.() -> Float,
    keys: GardenKeys,
    still: Boolean,
    modifier: Modifier = Modifier,
    onStep: (Int) -> Boolean = { false },
    onWalk: () -> Unit = {},
    onTab: () -> Unit = onWalk,
    up: Int? = null,
    content: @Composable GardenView.() -> Unit,
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val (wide, tall) = constraints.maxWidth to constraints.maxHeight
        if (wide <= 0 || tall <= 0) return@BoxWithConstraints
        val wanted = with(density) { buddyPixel(BUDDY_SIZE.toPx(), ART) }
        val fit = like.fit(wide, tall, wanted, columns, walk, up)
        // Another size of the window is another view: it opens where the last one was, and not a frame later.
        val view = remember(fit.copy(across = 0), wide, still) {
            val at = GardenView(fit, ScrollState(0), wide, still).run { centred(middle() ?: openAt()) }
            GardenView(fit, ScrollState(at), wide, still)
        }
        view.fit = fit
        LocalGardenLens.current?.let { Among(it.views, view) }
        val walked by rememberUpdatedState(onWalk)
        val walks = remember(view) { { view.byThem = true; walked() } }
        val tabs by rememberUpdatedState(onTab)
        LaunchedEffect(view) {
            // Where somebody has gone to, not where a window of this size can show it: at an end that is not the same.
            if (middle() == null) onMiddle(view.openAt())
            launch { view.scroll.interactionSource.interactions.collect { if (it is DragInteraction) walks() } }
            snapshotFlow { view.scroll.value }.drop(1).collect { onMiddle(view.middle) }
        }
        val scope = rememberCoroutineScope()
        val turning = remember(view) { Turning(view.scroll, scope, still, walks) }
        val notch = with(density) { NOTCH.toPx() }
        Among(keys.places, remember(turning, onStep) {
            { event: KeyEvent ->
                // It is not for this to take that key: whoever has it only goes along with nobody any more.
                if (event.key == Key.Tab && event.type == KeyEventType.KeyDown) tabs()
                turning.onKey(event, wide * KEY_PART, onStep)
            }
        })
        Box(
            Modifier.fillMaxSize()
                .pointerInput(turning, notch) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.type != PointerEventType.Scroll) continue
                            // The wheel has only up and down: here that is along. What goes along by itself is a walk, too.
                            val turned = event.changes.first().scrollDelta
                            if (turned.x != 0f) walks() else if (turned.y != 0f) { turning.by(turned.y * notch); event.changes.forEach { it.consume() } }
                        }
                    }
                }
                .horizontalScroll(view.scroll),
        ) {
            Box(Modifier.requiredSize(with(density) { (fit.across * fit.pixel).toDp() }, with(density) { tall.toDp() })) { view.content() }
        }
    }
}

/**
 * [it] is one of [all] for as long as this is here, and the last of them counts. As a door opens there are two places for a
 * moment: behind it there is the new one, and whoever is out again before the old one has gone has that still.
 */
@Composable
internal fun <T> Among(all: MutableList<T>, it: T) = DisposableEffect(all, it) { all.add(it); onDispose { all.remove(it) } }

/** What the arrow keys do: the place that is open says so, and the whole page hears them, whatever in it has the keyboard. */
internal class GardenKeys {
    /** The places that are there just now. */
    val places = mutableListOf<(KeyEvent) -> Boolean>()
    fun on(event: KeyEvent): Boolean = places.lastOrNull()?.invoke(event) == true

    /** Up and down on the card, for as long as there is more of that. */
    var read: (KeyEvent) -> Boolean = { false }

    /** What somebody plays with the buddy hears of them before the place does. */
    var plays: (KeyEvent) -> Boolean = { false }
    var still = false
}

internal val LocalGardenKeys = staticCompositionLocalOf<GardenKeys?> { null }

/** What is on the card and longer than that is read on with the arrow keys up and down as well, wherever in the page the keyboard is. */
@Composable
internal fun ReadByKey(down: ScrollState) {
    val keys = LocalGardenKeys.current ?: return
    val scope = rememberCoroutineScope()
    val turning = remember(down, keys.still) { Turning(down, scope, keys.still) {} }
    val line = with(LocalDensity.current) { LINE.toPx() }
    DisposableEffect(keys, turning, line) {
        val here = { event: KeyEvent -> turning.onRead(event, line) }
        keys.read = here
        onDispose { if (keys.read === here) keys.read = { false } }
    }
}

/** So far goes a key up or down on a card, and what part of what is seen of it the ones for a page. */
private val LINE = 56.dp
private const val PAGE_PART = 0.85f

/** One notch of the wheel, and what part of the view an arrow key goes. */
private val NOTCH: Dp = 96.dp
private const val KEY_PART = 0.4f

/** Goes along by steps that follow each other faster than each of them takes. */
internal class Turning(private val scroll: ScrollState, private val scope: CoroutineScope, private val still: Boolean, private val onWalk: () -> Unit) {
    private var going: Job? = null
    private var goal = 0f

    fun by(px: Float) {
        onWalk()
        goal = ((if (going?.isActive == true) goal else scroll.value.toFloat()) + px).coerceIn(0f, scroll.maxValue.toFloat())
        going?.cancel()
        going = scope.launch { goal.roundToInt().let { if (still) scroll.scrollTo(it) else scroll.animateScrollTo(it, tween(180, easing = LinearOutSlowInEasing)) } }
    }

    /** False: there is no more of it that way, and the key is somebody else's. */
    fun onRead(event: KeyEvent, line: Float): Boolean {
        val px = when (event.key) {
            Key.DirectionUp -> -line
            Key.DirectionDown -> line
            Key.PageUp -> -scroll.viewportSize * PAGE_PART
            Key.PageDown -> scroll.viewportSize * PAGE_PART
            else -> return false
        }
        if (if (px < 0) !scroll.canScrollBackward else !scroll.canScrollForward) return false
        if (event.type == KeyEventType.KeyDown) by(px)
        return true
    }

    fun onKey(event: KeyEvent, step: Float, onStep: (Int) -> Boolean): Boolean {
        val px = when (event.key) {
            Key.DirectionLeft -> -step
            Key.DirectionRight -> step
            Key.MoveHome -> -scroll.maxValue.toFloat()
            Key.MoveEnd -> scroll.maxValue.toFloat()
            else -> return false
        }
        val one = event.key == Key.DirectionLeft || event.key == Key.DirectionRight
        if (event.type == KeyEventType.KeyDown && !(one && onStep(if (px < 0) -1 else 1))) by(px)
        return true
    }
}

// ------------------------------------------------------------ the pictures

/** Pictures that have been painted, by their keys: a room is not painted again each time somebody comes back. */
@Stable
class GardenPaint {
    private val made = LinkedHashMap<String, ImageBitmap>()
    private var many = 0

    internal operator fun get(key: String): ImageBitmap? = made[key]

    internal suspend fun of(picture: GardenPicture): ImageBitmap = made[picture.key] ?: run {
        val image = withContext(Dispatchers.Default) { bitmapOf(picture.pixels(), picture.wide, picture.tall) }
        // Another one may have painted it as well meanwhile.
        if (made.put(picture.key, image) == null) many += image.width * image.height
        while (many > KEEP && made.size > 1) made.remove(made.keys.first())?.let { many -= it.width * it.height }
        image
    }

    internal fun clear() { made.clear(); many = 0 }

    /** So many pixels of them: five times all of the land, or more parts of rooms than anybody goes along. */
    private companion object { const val KEEP = 4_000_000 }
}

/** [picture], whose first column is column [at] of the whole. The one before it stays until this one is painted, which [onPainted] hears of. */
@Composable
internal fun GardenView.Painted(picture: GardenPicture, at: Int, paint: GardenPaint, onPainted: () -> Unit = {}) {
    var image by remember { mutableStateOf(paint[picture.key]) }
    LaunchedEffect(picture.key) { image = paint.of(picture); onPainted() }
    Canvas(Modifier.fillMaxSize()) { image?.let { draw(it, 0, it.width, at, it.width, this@Painted) } }
}

/** The wall and the floor of a part that is not here yet, [wide] columns from column [at] on, as they are in [like]. */
@Composable
internal fun GardenView.Bare(like: GardenPicture, at: Int, wide: Int) {
    val image = remember(like.key) { bitmapOf(like.bareWall(), 1, like.tall) }
    Canvas(Modifier.fillMaxSize()) { draw(image, 0, 1, at, wide, this@Bare) }
}

/** [many] columns of [image] from [from] on, over [wide] of them in the view from [at] on. */
private fun DrawScope.draw(image: ImageBitmap, from: Int, many: Int, at: Int, wide: Int, view: GardenView) {
    val fit = view.fit
    fun rows(first: Int, some: Int, to: Int, high: Int = some) {
        if (some > 0 && high > 0) drawImage(
            image,
            srcOffset = IntOffset(from, first), srcSize = IntSize(many, some),
            dstOffset = IntOffset(view.across(at), to * fit.pixel), dstSize = IntSize(wide * fit.pixel, high * fit.pixel),
            filterQuality = FilterQuality.None,
        )
    }
    rows(0, fit.crown, 0)
    val top = fit.top + view.lifted
    val need = fit.rows - fit.crown
    val some = need.coerceAtMost(image.height - top)
    rows(top, some, fit.crown)
    // Lifted further than there is ground under it: more of the last of that.
    rows(image.height - 1, 1, fit.crown + some, high = need - some)
}

// ------------------------------------------------------------ what stands in them

/** Over what is at [place] in the picture, and exactly that. */
@Composable
internal fun GardenView.over(place: GardenPlace, at: Int = 0): Modifier {
    val density = LocalDensity.current
    return Modifier.offset { IntOffset(across(at + place.x), down(place.y)) }
        .requiredSize(with(density) { (place.wide * fit.pixel).toDp() }, with(density) { (place.tall * fit.pixel).toDp() })
}

/**
 * Something that can be gone to: its [name] is what a screen reader calls it, and stands over it while a cursor or
 * the keyboard is on it.
 *
 * @param verb what a press does
 * @param chosen it is what the card at the foot is about
 * @param sign false: its name does not stand over it
 * @param hold what else a hand can do with it
 * @param up its name stands so many rows higher than right over it
 */
@Composable
internal fun GardenView.Touch(
    place: GardenPlace, name: String, verb: String, ring: Color, tag: String, at: Int = 0, chosen: Boolean = false, sign: Boolean = true, hold: Modifier = Modifier, on: Boolean = true, up: Int = 0, onPress: () -> Unit,
) {
    val hand = remember { MutableInteractionSource() }
    val pointed by hand.collectIsHoveredAsState()
    val focused by hand.collectIsFocusedAsState()
    val points = points()
    Box(
        over(place, at)
            .then(if (on && points && (chosen || focused)) Modifier.ringed(ring, Scale.radiusChip) else Modifier)
            .hoverable(hand).pointerHoverIcon(if (on) PointerIcon.Hand else PointerIcon.Default)
            .semantics { contentDescription = name; if (!on) disabled() }
            .pressable(verb, hand, onPress).then(hold)
            .testTag(tag),
    )
    if (sign && on && points && (pointed || focused)) Sign(name, at + place.x + place.wide / 2, place.y - 1 - up, above = true)
}

/**
 * A small sign with [words], its middle at column [x], or further to the right when it would begin before column [from]. It hangs
 * from row [y] or stands on it, [shown] so far. As a [letter] it is on paper, and is told as soon as it is there.
 */
@Composable
internal fun GardenView.Sign(words: String, x: Int, y: Int, above: Boolean = false, letter: Boolean = false, shown: Float = 1f, from: Int? = null) {
    // The nests stay as far apart as they are: with larger letters than these one name would be in front of the next.
    val letters = LocalDensity.current.fontScale.let { it.coerceAtMost(SIGN_MOST) / it }
    Text(
        words,
        color = SIGN_INK, fontSize = 12.5.sp * letters, lineHeight = 14.sp * letters, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic.takeIf { letter }, maxLines = 1,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .layout { it, _ ->
                val sign = it.measure(Constraints())
                layout(0, 0) {
                    val left = maxOf(across(x) - sign.width / 2, from?.let(::across) ?: Int.MIN_VALUE)
                    // A name under its nest goes out of the view with that. What somebody is pointing at is read whole.
                    sign.place(if (above) whole(left, sign.width, Scale.s4.roundToPx()) else left, down(y) - if (above) sign.height else 0)
                }
            }
            // Whoever is asked by a screen reader says the same.
            .clearAndSetSemantics {
                testTag = if (letter) "$GARDEN_TAG.letter" else "$GARDEN_TAG.sign.$words"
                if (letter) { contentDescription = words; liveRegion = LiveRegionMode.Polite }
            }
            .alpha(shown).then(if (letter) Modifier.rotate(-2f).border(1.dp, PAPER_EDGE).background(SIGN) else Modifier.background(SIGN, RoundedCornerShape(7.dp))).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

private const val SIGN_MOST = 1.15f

/**
 * Whoever cannot see what goes on is told these [words]. They lie in the upper corner of what is in view: what has no size, or
 * is out of view, a screen reader passes over.
 */
@Composable
internal fun GardenView.Says(words: String, tag: String) =
    Box(Modifier.offset { IntOffset(scroll.value, 0) }.size(SAYS).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = words }.testTag("$GARDEN_TAG.$tag"))
private val SAYS = 48.dp

/** So high is a sign, and so many rows there are for one from a nest to those in the next one. */
private val SIGN_HIGH = 22.dp
private const val SIGN_ROWS = 12

/** About so many columns has half of one. */
private const val SIGN_HALF = 14

/** The [name] of whoever is in this [nest], where the picture has room for that, but for as long as a cloud is up there. */
@Composable
internal fun GardenView.Name(name: String, nest: GardenPlace) {
    val (x, y) = nest.sign.place() ?: (nest.x + nest.wide / 2 to nest.y + nest.tall + 2)
    val hides by remember(this, x, y) { derivedStateOf { cloud?.overlaps(IntRect(x - SIGN_HALF, y, x + SIGN_HALF, y + SIGN_ROWS)) == true } }
    val shown by animateFloatAsState(if (hides) 0f else 1f, tween(CLOUD_COMES_MS))
    // One that stands beside its nest does not lie over who sits there, however long it is and however small the pixels are.
    if (shown > 0f) Sign(name, x, y, shown = shown, from = (x - SIGN_HALF).takeIf { it > nest.x + nest.wide / 2 })
}

/** Whether the names of those in the tree have room under their nests: in a view that is very low they would hide the next ones. */
@Composable
internal fun GardenView.roomForNames(): Boolean = with(LocalDensity.current) { (SIGN_HIGH * fontScale.coerceIn(1f, SIGN_MOST)).toPx() } <= SIGN_ROWS * fit.pixel
private val SIGN = Color(0xFFFFFAF0)
private val PAPER_EDGE = Color(0xFFC9B48E)
private val SIGN_INK = Color(0xFF1D2A2A)

/**
 * What the buddy has to do out there: what it takes to where that belongs, whom it goes to the tree with, its party, the
 * lanterns and the rockets it lights, what is played with it, and how it leaves and comes home.
 *
 * @param next what it is to take there now
 * @param held what that looks like
 * @param done it is there
 * @param leaving who climbs to its nest now, and the elder of which generation has [climbed] there
 * @param party what there is because it grows, or with a cake, and which of them somebody has [partied] at
 * @param attends they look at nothing else than what an old one tells them
 * @param lighting the lanterns it is to light now, and all of them are [lit]
 * @param rocketing the same with its rockets, and the last of them has been [fired]
 * @param played somebody has played this with it
 * @param going the trip it leaves for now, and it has [gone]
 * @param comes it comes home from a journey or a trip, and [brings] all that can be seen of what it has with it: its [pack] too
 * @param homes that is from a trip, and it [came]
 * @param stopped something has come between before one of these, while somebody went along
 * @param reads whether the card tells of something that is out there: nobody is taken away from that
 * @param attended somebody is there to see it: nothing that is to be seen once begins before an empty desk
 */
internal class Errands(
    private val visit: GardenVisit,
    val next: () -> GardenErrand?, val held: (String) -> GardenPicture?, val done: (GardenErrand) -> Unit, val leaving: () -> GardenLeaving?, val climbed: (Int) -> Unit,
    val party: () -> GardenPartying?, val partied: (GardenPartying) -> Unit, val attends: () -> Boolean, val lighting: () -> GardenLighting?, val lit: () -> Unit, val played: (GardenPlayed) -> Unit,
    val rocketing: () -> GardenRocketing?, val fired: (GardenRocketing) -> Unit,
    val going: () -> GardenGoing?, val gone: (GardenGoing) -> Unit,
    val dressing: () -> GardenDressing?, val dresses: (GardenDressing) -> Unit,
    val comes: () -> Boolean, val brings: () -> Boolean, val pack: () -> GardenPicture?, val homes: () -> Boolean, val came: () -> Unit,
    private val stopped: () -> Unit, val reads: () -> Boolean,
    /** The pixels of the view, from its upper edge down, that nothing lies over. */
    val free: () -> Int,
    private val now: () -> Long,
    val attended: () -> Boolean,
) {
    /** Whoever sees it set off goes along with it, until they go somewhere themselves. */
    var along: Boolean by visit::along

    /** They are being taken somewhere else, for what they would like to do there: one step after the buddy would end that. */
    val taken: Boolean get() = visit.taken != null || visit.wish != null
    private var walked: Long? = null

    fun walks() { along = false; walked = now() }

    /** With the keyboard they go from one thing to the next: what has that stays in view, and nobody is taken along again. */
    fun tabs() { along = false; walked = Long.MAX_VALUE }

    /** They have not gone anywhere by themselves yet. */
    val stays: Boolean get() = walked == null

    /** They have let go of the garden for a while. */
    fun rests(): Boolean = walked.let { it == null || now() - it > RESTS_MS }

    /** Whoever has gone somewhere by themselves meanwhile stays there. */
    fun stops() { if (along) stopped() }

    private companion object { const val RESTS_MS = 1_000L }
}

/** It goes in at a door, and comes out again. */
private const val IN_MS = 160

/** For so many pixels it is up in the air its shade is one narrower on each side. */
private const val SHADE_LESS = 7

/**
 * The buddy on [ground], where it comes along with whoever goes for a walk here, as [stroll] says.
 *
 * @param from where it has just come out of its egg. Null: it was here.
 * @param shade the colour of the ground under its feet
 * @param music whether there is some just now: it dances to that
 * @param errands what it has to do here first. Null: nothing.
 * @param small how it looks here for as long as nobody has seen that it has grown. Null: as it does everywhere.
 * @param lifted how it looks in somebody's hand, and [hold] is what takes it into that
 * @param onStep it sets down a foot, where they can see that
 * @param umbrella it has that over it wherever it is out here: not in somebody's hand, nor behind something, nor up a ladder. Null: it has none.
 * @param over what is to be seen over its head, or over its umbrella: where it is, and how many pixels that is over the ground
 */
@Composable
internal fun GardenView.Living(
    buddy: StateFlow<BuddyState>,
    stroll: GardenStroll,
    ground: GardenGround,
    from: Pair<Int, Int>?,
    shade: String,
    ring: Color,
    playing: StateFlow<Boolean>,
    onPet: () -> Unit,
    onActed: (Long) -> Unit,
    music: () -> Boolean = { false },
    errands: Errands? = null,
    small: BuddySheet? = null,
    lifted: BuddySheet? = null,
    hold: Modifier = Modifier,
    onStep: (() -> Unit)? = null,
    umbrella: Umbrella? = null,
    over: @Composable GardenView.(at: () -> GardenSpot?, high: Int) -> Unit = { _, _ -> },
) {
    val now by buddy.collectAsState()
    val play = stroll.play.collectAsState()
    val air by remember(stroll) { derivedStateOf { play.value?.air == true } }
    // It is behind something: there is nothing of it to be touched, nor to be told where it is.
    val hides by remember(stroll) { derivedStateOf { play.value?.under != null } }
    val state = when {
        air && lifted != null -> now.copy(sheet = lifted, act = null)
        small == null || now.travels -> now
        else -> now.copy(sheet = small, act = now.act?.copy(sheet = small))
    }
    val view = state.view ?: return
    val sheet = state.sheet ?: return
    // Before it is drawn for the first time: it is there with the picture, and does not come into it.
    remember(stroll, this, errands) {
        stroll.looks = ::looks
        stroll.music = music
        if (errands != null) {
            stroll.dressing = errands.dressing
            stroll.dresses = errands.dresses
            stroll.errand = errands.next; stroll.delivered = errands.done; stroll.leaving = errands.leaving; stroll.climbed = errands.climbed; stroll.stopped = errands::stops
            stroll.party = errands.party; stroll.partied = errands.partied; stroll.brings = errands.brings
            // It sets out where they see it, and does not begin as the view goes past it.
            stroll.going = { errands.going()?.takeIf { stroll.at.value?.pack == true || !scroll.isScrollInProgress } }; stroll.gone = errands.gone; stroll.homes = errands.homes; stroll.came = errands.came
            stroll.lighting = errands.lighting; stroll.lit = errands.lit; stroll.played = errands.played
            stroll.attends = errands.attends; stroll.rocketing = errands.rocketing; stroll.fired = errands.fired
            stroll.clear = { errands.attended() && down(ground.down.first) <= errands.free() }
        }
        if (stroll.at.value == null) {
            val stays = state.asleep || state.travels
            if (errands?.comes?.invoke() == true && !ground.away && !stays && playing.value) stroll.comesHome(ground) else if (from != null) stroll.hatched(from) else stroll.put(ground, stays)
        }
    }
    LaunchedEffect(stroll, this, ground) {
        playing.collectLatest { moves ->
            if (moves) stroll.live(buddy, ground)
            // Once they are where they wanted to go: it is there as well.
            else combine(snapshotFlow { looks().takeIf { !scroll.isScrollInProgress } }, buddy.map { it.asleep || it.travels }.distinctUntilChanged(), ::Pair).collect { (seen, stays) -> if (seen != null) stroll.keepUp(ground, stays, pauses = !still) }
        }
    }
    val at = stroll.at.collectAsState()
    LocalGardenLens.current?.let { lens -> Among(lens.spots, remember(at) { { at.value } }) }
    if (onStep != null) LaunchedEffect(stroll, this, onStep) {
        val steps = GardenSteps()
        snapshotFlow { at.value }.collect { if (steps.at(it) && it != null && it.x in looks()) onStep() }
    }
    val clip by remember(stroll) { derivedStateOf { at.value?.clip ?: BuddyClips.NOW } }
    val mirrored by remember(stroll) { derivedStateOf { at.value?.mirrored == true } }
    val carries by remember(stroll) { derivedStateOf { at.value?.carries } }
    val inside by remember(stroll) { derivedStateOf { at.value?.inside == true } }
    val pack by remember(stroll) { derivedStateOf { at.value?.pack == true } }
    // On a wave or on its skis it is not on the ground, nor up a ladder. At home its own way is over the grass.
    val stands by remember(stroll, ground.away) { derivedStateOf { at.value?.let { it.ladder == null && (it.leg == null || !ground.away || it.clip == BuddyClips.WALK) } != false } }
    val climbs by remember(stroll) { derivedStateOf { at.value?.let { it.ladder != null && it.clip == BuddyClips.WALK } == true } }
    // Whoever is there when its party begins sees all of it.
    if (errands != null) LaunchedEffect(stroll, this) {
        stroll.feast.map { it != null }.distinctUntilChanged().collect { on -> if (on && !errands.reads()) stroll.feastAt?.let { errands.along = true; goTo(it + 0.5f) } }
    }
    // The same with the lanterns: there all of them are in view.
    if (errands != null) LaunchedEffect(stroll, this) {
        stroll.lights.map { it != null }.distinctUntilChanged().collect { on -> if (on && !errands.reads()) stroll.lightsAt?.let { errands.along = true; goTo(it + 0.5f) } }
    }
    // And with its rockets: where they stand, where they open, and where it looks at them from.
    if (errands != null) LaunchedEffect(stroll, this) {
        stroll.rockets.map { it != null }.distinctUntilChanged().collect { on -> if (on && !errands.reads()) stroll.rocketsAt?.let { errands.along = true; goTo(it + 0.5f) } }
    }
    // They go to the tree together: whoever sees them set off goes along, and with the young one back again. Who has pulled
    // the garden a little to the side, and has them in view still, is watching them all the same.
    if (errands != null) LaunchedEffect(stroll, this) {
        stroll.goodbye.map { it?.look }.distinctUntilChanged().runningFold(null as Int? to null as Int?) { (_, was), look -> was to look }.collect { (was, look) ->
            if (look == null) return@collect
            if (was == null || errands.rests() && !scroll.isScrollInProgress && look in looks()) errands.along = true
            // Where they set off from can be at the very edge of the view.
            if (errands.along && !errands.reads()) if (was == null) goTo(look + 0.5f) else follow(look)
        }
    }
    // The same on its long way out there, or home.
    val far by stroll.sets.collectAsState()
    if (errands != null) LaunchedEffect(stroll, this, carries != null || far, inside) {
        val it = at.value ?: return@LaunchedEffect
        // Whoever sees it set off goes along, and to the end of its way, unless they begin to read of something else meanwhile.
        if ((carries != null || far) && !errands.reads() && it.x in looks()) errands.along = true
        if (inside && errands.along) goTo(it.x + 0.5f)
        if (carries != null || far) snapshotFlow { at.value?.x }.collect { x ->
            if (errands.reads()) errands.along = false
            if (x != null && errands.along && !errands.taken) follow(x)
        }
    }
    val density = LocalDensity.current
    val dark = Color(argbOf(shade))
    // From the ground to the top of its head.
    val high = remember(sheet) { sheet.ground() - sheet.brow() }
    val spot = remember(at) { { at.value } }
    // In a house it is only not to be seen: what has the keyboard here keeps it.
    val shown by animateFloatAsState(if (inside) 0f else 1f, tween(IN_MS))
    // Where it has gone in to stay there is nothing of it out here, for no hand and for no key.
    val gone by remember(stroll, ground.door) { derivedStateOf { ground.door && inside && shown == 0f } }
    if (gone) return
    val grounded by remember(stroll) { derivedStateOf { at.value?.ladder == null } }
    val its = umbrella?.takeIf { !air && !hides && grounded }
    Box(
        // ⚠ NO LAYER OF ITS OWN: that would be as large as the whole land.
        Modifier.fillMaxSize().graphicsLayer { alpha = shown; compositingStrategy = CompositingStrategy.ModulateAlpha }
            .drawWithContent { play.value?.under?.let { row -> clipRect(bottom = down(row).toFloat().coerceAtLeast(0f)) { this@drawWithContent.drawContent() } } ?: drawContent() },
    ) {
        if (!hides && stands) Canvas(Modifier.offset { at.value?.let { IntOffset(across(it.x), down(it.y)) } ?: IntOffset.Zero }) {
            val px = fit.pixel.toFloat()
            // The higher it is in the air the less there is of that.
            val less = if (air) (at.value?.up ?: 0) / SHADE_LESS else 0
            for ((row, column, columns) in shadeUnder(0, 0)) (columns - 2 * less).takeIf { it > 0 }?.let { drawRect(dark, Offset((column + less) * px, row * px), Size(it * px, px)) }
        }
        if (its != null) Over(its, walks = clip == BuddyClips.WALK, mirrored, playing, spot)
        // Behind it, and up and down with every other step, as what it has over its head.
        if (pack) errands?.pack?.invoke()?.let { Small(it, "$GARDEN_TAG.pack", mirrored = mirrored) { at.value?.let { it.x to it.y - it.x / 5 % 2 } } }
        BuddyStanding(
            state, sheet, if (climbs && BuddyClips.CLIMB in sheet.clips) BuddyClips.CLIMB else clip.takeIf { it in sheet.clips } ?: BuddyClips.NOW, playing, onActed,
            feet = { at.value?.let { IntOffset(across(it.x), down(it.y) - it.up * fit.pixel) } },
            hand = if (hides) Modifier.testTag("$GARDEN_TAG.it") else Modifier.pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = BuddyWords.picture(view) }
                .pressable("Pet ${view.buddy?.name.orEmpty()}", ring, onPet).then(hold).testTag("$GARDEN_TAG.it"),
            size = with(density) { (ART * fit.pixel).toDp() }, mirrored = mirrored, air = ring,
        )
        // On its head, and up and down with every other step.
        carries?.let { errands?.held?.invoke(it) }?.let { thing -> Small(thing, "$GARDEN_TAG.held") { at.value?.let { it.x to it.y - high - it.x / 5 % 2 } } }
        over(spot, if (its == null) high else maxOf(high, its.high))
    }
}

/** A small [picture], with its foot, or else the middle of its lower edge, where [at] says: that is read while it is drawn. [mirrored] it is so about its foot. */
@Composable
internal fun GardenView.Small(picture: GardenPicture, tag: String, modifier: Modifier = Modifier, mirrored: Boolean = false, at: () -> Pair<Int, Int>?) {
    val density = LocalDensity.current
    val image = remember(picture) { bitmapOf(picture.pixels(), picture.wide, picture.tall) }
    val (x, y) = picture.foot.place() ?: (picture.wide / 2 to picture.tall - 1)
    Canvas(
        Modifier.offset { at()?.let { (column, row) -> IntOffset(across(column - x), down(row - y)) } ?: IntOffset.Zero }
            .requiredSize(with(density) { (picture.wide * fit.pixel).toDp() }, with(density) { (picture.tall * fit.pixel).toDp() }).then(modifier).testTag(tag),
    ) {
        scale(if (mirrored) -1f else 1f, 1f, pivot = Offset((x + 0.5f) * fit.pixel, 0f)) {
            drawImage(image, dstSize = IntSize(picture.wide * fit.pixel, picture.tall * fit.pixel), filterQuality = FilterQuality.None)
        }
    }
}

/** The same as a cloud over somebody's head, whose place is told to whatever else is written up there. */
@Composable
internal fun GardenView.Cloud(picture: GardenPicture, tag: String, modifier: Modifier = Modifier, at: () -> Pair<Int, Int>?) {
    val where by rememberUpdatedState(at)
    LaunchedEffect(this, picture) {
        val (x, y) = picture.foot.place() ?: (picture.wide / 2 to picture.tall - 1)
        try { snapshotFlow { where()?.let { (column, row) -> IntRect(column - x, row - y, column - x + picture.wide, row - y + picture.tall) } }.collect { cloud = it } } finally { cloud = null }
    }
    Small(picture, tag, modifier, at = at)
}

/** The weather of this picture, over all that is seen of it. */
@Composable
internal fun GardenView.Weather(land: GardenPicture, playing: StateFlow<Boolean>) = Air(
    land.air, fit.pixel, land.line - HILLS, remember(land) { land.places.filter { it.of != GardenPlace.FLOWER }.map { it.x until it.x + it.wide } }, playing, Modifier.fillMaxSize(),
    // Of a view that is less high some rows of the sky are left out: it falls onto the land, and goes by that.
    corner = { IntOffset(across(0), down(land.line) - land.line * fit.pixel) },
    seen = { Rect(Offset(scroll.value.toFloat(), 0f), Size(minOf(wide.toFloat(), size.width - scroll.value), size.height)) },
)

/** So far over the first grass are the hills that are the nearest. */
internal const val HILLS = 6
