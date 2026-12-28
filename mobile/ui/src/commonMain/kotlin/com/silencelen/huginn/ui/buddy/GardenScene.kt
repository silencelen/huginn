package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.ScrollableDefaults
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.BuddyState
import com.silencelen.huginn.data.GardenAir
import com.silencelen.huginn.data.GardenBehind
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenState
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.BuddyWords
import com.silencelen.huginn.ui.GardenDressing
import com.silencelen.huginn.ui.GardenErrand
import com.silencelen.huginn.ui.GardenFit
import com.silencelen.huginn.ui.GardenFrame
import com.silencelen.huginn.ui.GardenGoing
import com.silencelen.huginn.ui.GardenGround
import com.silencelen.huginn.ui.GardenLeaving
import com.silencelen.huginn.ui.GardenLighting
import com.silencelen.huginn.ui.GardenPartying
import com.silencelen.huginn.ui.GardenPlayed
import com.silencelen.huginn.ui.GardenRocketing
import com.silencelen.huginn.ui.GardenSight
import com.silencelen.huginn.ui.GardenSpot
import com.silencelen.huginn.ui.GardenSteps
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.GardenTreetops
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.bareWall
import com.silencelen.huginn.ui.brow
import com.silencelen.huginn.ui.buddyPixel
import com.silencelen.huginn.ui.fit
import com.silencelen.huginn.ui.inTheLightOf
import com.silencelen.huginn.ui.ground
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.place
import com.silencelen.huginn.ui.shadeUnder
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.treetops
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/*
 * A view of the garden or of one of its rooms: a picture that is wider than the view, and what stands in it.
 * Everything in it is placed in the picture's own pixels ([GardenFit]) and goes along together, by a finger, the
 * wheel, the arrow keys, or whatever moves the focus from one thing to the next.
 */

/** Pixels across one of the buddy's pictures. */
private const val ART = 32

/** What is seen of the garden, and where the picture's pixels are in it. [still]: nothing goes anywhere, it is there. [frame] is what it can be seen like, closer and from further away. Null: only like this. */
@Stable
internal class GardenView(fit: GardenSight, val scroll: ScrollState, internal val wide: Int, internal val still: Boolean, frame: GardenFrame? = null) {
    constructor(fit: GardenFit, scroll: ScrollState, wide: Int, still: Boolean) : this(GardenSight(fit), scroll, wide, still)

    /** Its right end goes further along when something new comes there, and somebody goes closer to it: that is no other view. */
    var fit by mutableStateOf(fit)
    var frame by mutableStateOf(frame)

    /** What goes closer to it, and the highest row that is to be seen because somebody is there. */
    var zooms: Zooming? = null
    var up: Int? = null

    /** What goes on in it higher up than where they look, each with its column and its highest row. */
    val high = mutableStateListOf<() -> Pair<Int, Int>?>()

    /** The clouds in it, and how much of the way of the land they stay behind: they come nearer with that. */
    var clouds: Pair<Drift, Float>? = null

    /** So far along it is to be once it is as wide as at this scale: there is no moment in which it is somewhere else. */
    private var aim by mutableStateOf<Int?>(null)
    val gone: Int get() = aim ?: scroll.value

    /** As wide as all of it is. */
    val long: Int get() = long(fit.across).coerceAtLeast(wide)

    /** [sight] of it from now on, with column [left] at the left edge of the view, or as near to that as it goes. */
    fun shows(sight: GardenSight, left: Float) {
        val was = long
        fit = sight
        aim = ((left - sight.from) * sight.pixel).roundToInt().coerceIn(0, long - wide)
        if (long == was) comes()
    }

    /** It is as wide as that by now. */
    fun comes() {
        val to = aim ?: return
        if (scroll.value != to) scroll.dispatchRawDelta((to - scroll.value).toFloat())
        aim = null
    }

    /** The column in the middle of the view, and the one that is so many of the screen's pixels from its left edge. */
    val middle: Float get() = columnAt(wide / 2f)
    fun columnAt(x: Float): Float = fit.from + (gone + x) / fit.pixel

    fun looks(): IntRange = floor(columnAt(0f)).toInt()..floor(columnAt(wide - 1f)).toInt()

    /** Whether all of the buddy is seen where it stands on column [x], and not only the middle of it. */
    fun shows(x: Int): Boolean = looks().let { seen -> x - GardenStroll.BODY in seen && x + GardenStroll.BODY in seen }

    /** What they see, and as much again on both sides of that: they find by themselves what is there. */
    fun near(): IntRange = looks().let { seen -> (seen.last - seen.first).let { seen.first - it..seen.last + it } }

    /** [left], or as near to that as something of this [width] is whole in the view, with [air] on both sides. */
    fun whole(left: Int, width: Int, air: Int): Int = left.coerceAtMost(gone + wide - width - air).coerceAtLeast(gone + air)

    /** What a cloud over somebody's head is before, while there is one: no name is written over that. */
    var cloud by mutableStateOf<IntRect?>(null)

    /** Where the buddy is over and over for as long as it gets up to something by itself: no name is written over that all the while, and not only when it is there. */
    var ways by mutableStateOf(emptyList<IntRect>())

    fun across(x: Int): Int = ((x - fit.from) * fit.pixel).roundToInt()
    fun down(y: Int): Int = (fit.down(y) * fit.pixel).roundToInt()

    /** So many of the screen's pixels are so many of its own. */
    fun long(many: Int): Int = (many * fit.pixel).roundToInt()
    fun long(many: Float): Int = (many * fit.pixel).roundToInt()

    /** How far along it has to be for column [x] to be in the middle, or as near to that as it goes. */
    fun centred(x: Float): Int = ((x - fit.from) * fit.pixel - wide / 2f).roundToInt().coerceIn(0, long - wide)

    /** The last to move it were they themselves: by a finger, the wheel, or a key. */
    var byThem = false

    /** They walk along it, and whoever has to hear of that does. */
    var walks: () -> Unit = {}

    /** They do that just now, or a flick of theirs goes on still. */
    val led: Boolean get() = byThem && scroll.isScrollInProgress

    /**
     * Flies over the land until column [x] is in the middle, or somebody takes hold of the garden: then it has not come so far, and says so.
     * [after] somebody who is on the way there it does not begin slowly, or that one would be out of view.
     */
    suspend fun goTo(x: Float, after: Boolean = false): Boolean {
        val was = led
        byThem = false
        onTheWay++
        try {
            // Whoever had hold of it before has that still.
            if (!unlessHeld { scroll.scroll { flies(x, after) } } && was) byThem = true
        } finally { onTheWay-- }
        return abs(gone - centred(x)) <= fit.pixel
    }

    /** So many of those are not there yet. */
    private var onTheWay by mutableIntStateOf(0)
    val taken: Boolean get() = onTheWay > 0

    /** Column [x] is about in the middle, or as near to that as it goes. */
    fun sees(x: Float): Boolean = abs(gone - centred(x)) <= wide / 4

    /** A step or two towards that: somebody goes along with what is at column [x] by now. While they are taken somewhere it would end that on the way. */
    suspend fun follow(x: Int) {
        if (!taken && zooms?.follows(x + 0.5f, FOLLOWS) != true) unlessHeld { zooms?.comesDown(FOLLOWS); scroll.scrollTo(scroll.value + (centred(x + 0.5f) - scroll.value).coerceIn(-long(FOLLOWS), long(FOLLOWS).coerceAtLeast(1))) }
    }

    /** A finger that takes hold of the garden just then ends this [step], and not whoever makes them. False: one did. */
    private suspend fun unlessHeld(step: suspend () -> Unit): Boolean =
        try { step(); true } catch (e: CancellationException) { currentCoroutineContext().ensureActive(); false }

    /** [wide] by [tall] of the picture's pixels in one [colour], from column [x] and row [y] on. */
    fun DrawScope.box(x: Int, y: Int, wide: Int, tall: Int, colour: Color, alpha: Float = 1f) =
        drawRect(colour, Offset(across(x).toFloat(), down(y).toFloat()), Size(wide * fit.pixel, tall * fit.pixel), alpha)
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
 * @param comes how much of it is there while it comes in, all of it alike: 1 when it has
 * @param close how close somebody is to it, and whether they can come closer and go further away. Null: it is a room.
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
    comes: () -> Float = { 1f },
    close: GardenClose? = null,
    content: @Composable GardenView.() -> Unit,
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val (wide, tall) = constraints.maxWidth to constraints.maxHeight
        if (wide <= 0 || tall <= 0) return@BoxWithConstraints
        // Another size of the window is another view: it opens where the last one was, and not a frame later.
        val view = if (close != null) closeTo(close, remember(like.key, wide, tall, columns, walk) { GardenFrame(like, wide, tall, columns, walk) }, still, up) { middle() ?: openAt() } else {
            val fit = like.fit(wide, tall, with(density) { buddyPixel(BUDDY_SIZE.toPx(), ART) }, columns, walk, up)
            remember(fit.copy(across = 0), wide, still) {
                val at = GardenView(fit, ScrollState(0), wide, still).run { centred(middle() ?: openAt()) }
                GardenView(fit, ScrollState(at), wide, still)
            }.also { it.fit = GardenSight(fit) }
        }
        LocalGardenLens.current?.let { Among(it.views, view) }
        val walked by rememberUpdatedState(onWalk)
        val walks = remember(view) { { view.byThem = true; walked() } }
        SideEffect { view.walks = walks }
        val tabs by rememberUpdatedState(onTab)
        LaunchedEffect(view) {
            // Where somebody has gone to, not where a window of this size can show it: at an end that is not the same.
            if (middle() == null) onMiddle(view.openAt())
            launch { view.scroll.interactionSource.interactions.collect { if (it is DragInteraction) walks() } }
            snapshotFlow { view.middle }.drop(1).collect { onMiddle(it) }
        }
        val scope = rememberCoroutineScope()
        val turning = remember(view) { Turning(view.scroll, scope, still, walks) }
        val notch = with(density) { NOTCH.toPx() }
        val zooms = view.zooms
        Among(keys.places, remember(turning, onStep) {
            { event: KeyEvent ->
                // It is not for this to take that key: whoever has it only goes along with nobody any more.
                if (event.key == Key.Tab && event.type == KeyEventType.KeyDown) tabs()
                zooms?.onKey(event) == true || turning.onKey(event, wide * KEY_PART, onStep)
            }
        })
        if (zooms != null) Among(keys.zooms, zooms)
        Among(keys.wheels, remember(turning, notch) { { by: Float -> turning.by(by * notch) } })
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = comes() }.then(if (zooms == null) Modifier else Modifier.zoomed(zooms).looked(zooms))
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
                // As wide as it is at this scale, and where it is to be then: both in the same frame.
                .layout { it, limits -> view.long; it.measure(limits).let { all -> view.comes(); layout(all.width, all.height) { all.place(0, 0) } } }
                .horizontalScroll(view.scroll),
        ) {
            Box(Modifier.layout { it, _ -> it.measure(Constraints.fixed(view.long, tall)).let { all -> layout(all.width, all.height) { all.place(0, 0) } } }) { view.content() }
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
    /** With Ctrl it is only closer and further away: all else that is pressed together with another key is not for the garden. */
    fun on(event: KeyEvent): Boolean = if (event.withAnother) zooms.lastOrNull()?.onKey(event) == true else places.lastOrNull()?.invoke(event) == true

    /** What the wheel does in each of them, by so many notches: also where something that belongs to nobody in there is over it. */
    val wheels = mutableListOf<(Float) -> Unit>()

    /** The same with Ctrl, which goes closer to it and further away. */
    val zooms = mutableListOf<Zooming>()

    /** Up and down on the card, for as long as there is more of that. */
    var read: (KeyEvent) -> Boolean = { false }

    /** The bubbles round the buddy, while they are there, hear of them before all else: they go from one to the next. */
    var rings: BubbleKeys? = null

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

/**
 * A [picture] as it is painted: its own [image], what falls over that, and what is behind it. Null: nothing is. All of it is there before any of it
 * is shown, so that one gives way to the next in one frame. The letters it came in are not kept beside its pixels.
 *
 * @param tops where its woods end
 */
internal class Painting(val picture: GardenPicture, val image: ImageBitmap, val falls: List<Pair<GardenAir, ImageBitmap>>, val back: Backdrop?, val tops: GardenTreetops? = null) {
    val many: Int get() = image.width * image.height + falls.sumOf { (_, it) -> it.width * it.height } + (back?.many ?: 0)
    /** Somebody has seen it already. Else it fades in, however long ago it was painted. */
    var shown = false
}

private fun GardenAir.unwritten() = copy(rows = emptyList())
private fun GardenPicture.unwritten(): GardenPicture = copy(rows = emptyList(), air = air.map { it.unwritten() }, behind = behind?.unwritten())
internal fun GardenBehind.unwritten() = copy(
    sky = sky.unwritten(), moon = moon?.unwritten(), sun = sun?.unwritten(), bow = bow?.unwritten(), way = way?.unwritten(),
    clouds = clouds?.let { all -> all.copy(pictures = all.pictures.map { it.unwritten() }) }, far = far.map { it.copy(rows = emptyList()) },
)

/** Pictures that have been painted, by their keys: a room is not painted again each time somebody comes back. */
@Stable
class GardenPaint {
    private val made = LinkedHashMap<String, Painting>()
    private var many = 0
    /** Those that are being painted: whoever wants one of them as well waits for it. */
    private val busy = HashMap<String, Mutex>()

    /** The land that was seen last, how the garden was by then, and whose that is. */
    private class Seen(val whose: String, val land: Painting, val garden: GardenState)
    private var last: Seen? = null

    internal operator fun get(key: String): Painting? = made[key]

    /** The land called [key]. Until that is painted it is the one that was seen last in the same garden: whoever comes back to it does not stand in the dark. */
    internal fun land(key: String, whose: String): Painting? = made[key] ?: last?.takeIf { it.whose == whose }?.land

    /** This [garden] as it is seen over [land], the painting that is there: with all of it in the light of that. */
    internal fun lit(garden: GardenState, whose: String, land: Painting?): GardenState {
        if (land != null && land.picture.key == garden.land?.key) last = Seen(whose, land, garden.copy(land = land.picture, parts = emptyMap())) else last?.takeIf { it.land === land }?.let { return garden.inTheLightOf(it.garden) }
        return garden
    }

    internal suspend fun of(picture: GardenPicture): Painting {
        made[picture.key]?.let { return it }
        val alone = busy.getOrPut(picture.key) { Mutex() }
        try { return alone.withLock { made[picture.key] ?: painted(picture) } } finally { if (!alone.isLocked && busy[picture.key] === alone) busy.remove(picture.key) }
    }

    private suspend fun painted(picture: GardenPicture): Painting {
        val painting = withContext(Dispatchers.Default) {
            val image = async { bitmapOf(picture.pixels(), picture.wide, picture.tall) }
            val falls = async { picture.air.unpacked().map { (air, falls) -> air.unwritten() to falls } }
            val back = picture.behind?.let { painted(it) }
            Painting(picture.unwritten(), image.await(), falls.await(), back, picture.treetops())
        }
        made[picture.key] = painting
        many += painting.many
        while (many > KEEP && made.size > 1) made.remove(made.keys.first())?.let { many -= it.many }
        return painting
    }

    internal fun clear() { made.clear(); many = 0; last = null }

    /** So many pixels of them: some four times all of the land with what is behind it, or more parts of rooms than anybody goes along. */
    private companion object { const val KEEP = 5_000_000 }
}

/** [picture], whose first column is column [at] of the whole. The one before it stays until this one is painted, which [onPainted] hears of. */
@Composable
internal fun GardenView.Painted(picture: GardenPicture, at: Int, paint: GardenPaint, onPainted: () -> Unit = {}) {
    var image by remember { mutableStateOf(paint[picture.key]?.image) }
    LaunchedEffect(picture.key) { image = paint.of(picture).image; onPainted() }
    Laid(at) { image }
}

/** This [image], whose first column is column [at] of the whole. */
@Composable
internal fun GardenView.Laid(at: Int, image: () -> ImageBitmap?) = Canvas(Modifier.fillMaxSize()) { image()?.let { draw(it, 0, it.width, at, it.width, this@Laid) } }

/** The wall and the floor of a part that is not here yet, [wide] columns from column [at] on, as they are in [like]. */
@Composable
internal fun GardenView.Bare(like: GardenPicture, at: Int, wide: Int) {
    val image = remember(like.key) { bitmapOf(like.bareWall(), 1, like.tall) }
    Canvas(Modifier.fillMaxSize()) { draw(image, 0, 1, at, wide, this@Bare) }
}

/** [many] columns of [image] from [from] on, over [wide] of them in the view from [at] on. [more]: its first row goes on over it, and its last one under it. */
internal fun DrawScope.draw(image: ImageBitmap, from: Int, many: Int, at: Int, wide: Int, view: GardenView, more: Boolean = true) {
    val fit = view.fit
    fun rows(first: Int, some: Int, to: Int, high: Int) {
        if (some > 0 && high > 0) drawImage(
            image,
            srcOffset = IntOffset(from, first), srcSize = IntSize(many, some),
            dstOffset = IntOffset(view.across(at), to), dstSize = IntSize(view.across(at + wide) - view.across(at), high),
            filterQuality = view.softly,
        )
    }
    // Rows that lie in the picture.
    val top = floor(fit.top).toInt().coerceIn(fit.crown, image.height)
    val end = ceil(fit.top + fit.rows - fit.crown).toInt().coerceIn(top, image.height)
    rows(top, end - top, view.down(top), view.down(end) - view.down(top))
    if (fit.crown > 0) rows(0, fit.crown, 0, view.long(fit.crown))
    if (more && view.down(top) > view.long(fit.crown)) rows(top, 1, view.long(fit.crown), view.down(top) - view.long(fit.crown))
    if (more && view.down(end) < size.height) rows(image.height - 1, 1, view.down(end), size.height.toInt() - view.down(end))
}

/** Where its own pixels are smaller than the screen's some of them would go missing: then they are blended. */
internal val GardenView.softly: FilterQuality get() = if (fit.pixel < 1) FilterQuality.Medium else FilterQuality.None

// ------------------------------------------------------------ what stands in them

/** Over what is at [place] in the picture, and exactly that. */
@Composable
internal fun GardenView.over(place: GardenPlace, at: Int = 0): Modifier {
    return remember(this, place, at) { Modifier.over({ IntOffset(across(at + place.x), down(place.y)) }) { IntSize(long(place.wide), long(place.tall)) } }
}

/** At a place, and as large, as is said while it is laid out: whoever goes closer has none of it composed anew. */
internal fun Modifier.over(at: () -> IntOffset, size: () -> IntSize): Modifier =
    layout { it, _ -> size().let { (w, h) -> it.measure(Constraints.fixed(w, h)) }.let { all -> layout(all.width, all.height) { all.place(at()) } } }

/**
 * Something that can be gone to: its [name] is what a screen reader calls it, and stands over it while a cursor or
 * the keyboard is on it. A cursor on its way to the bubbles round somebody has no names in its way.
 *
 * @param verb what a press does
 * @param chosen it is what they are told of now
 * @param sign false: its name does not stand over it
 * @param hold what else a hand can do with it
 * @param up its name stands so many rows higher than right over it
 * @param picture the one it is in: with that, there is a line along its own shape while it is chosen, or the keyboard is on it, and else a soft light
 * @param onTap what a press by hand does, where that is something else than any other one
 */
@Composable
internal fun GardenView.Touch(
    place: GardenPlace, name: String, verb: String, tag: String, at: Int = 0, chosen: Boolean = false, sign: Boolean = true, hold: Modifier = Modifier, on: Boolean = true, up: Int = 0,
    picture: GardenPicture? = null, hand: MutableInteractionSource = remember { MutableInteractionSource() }, onTap: (() -> Unit)? = null, onPress: () -> Unit,
) {
    val pointed by hand.collectIsHoveredAsState()
    val focused by hand.collectIsFocusedAsState()
    Reveals(hand, place)
    val points = points()
    val lit = on && points && (chosen || focused)
    val shape = picture.shapeOf(place, asked = lit)
    Box(
        over(place, at).then(if (lit) Modifier.outlined(shape) { fit.pixel } else Modifier)
            .hoverable(hand).pointerHoverIcon(if (on) PointerIcon.Hand else PointerIcon.Default)
            .semantics { contentDescription = name; if (!on) disabled() }
            .pressable(verb, hand, onTap, onPress).then(hold)
            .testTag(tag),
    )
    if (sign && on && points && !chosen && (focused || pointed && LocalGardenLens.current?.ringed != true)) Sign(name, at + place.x + place.wide / 2, place.y - 1 - up, above = true)
}

/**
 * A small sign with [words], its middle at column [x], or further to the right when it would begin before column [from]. It hangs
 * from row [y] or stands on it, [shown] so far. As a [letter] it is on paper, and is told as soon as it is there.
 */
@Composable
internal fun GardenView.Sign(words: String, x: Int, y: Int, above: Boolean = false, letter: Boolean = false, shown: Float = 1f, from: Int? = null) {
    // The nests stay as far apart as they are: with larger letters than these one name would be in front of the next.
    val letters = LocalDensity.current.fontScale.let { it.coerceAtMost(SIGN_MOST) / it }
    val rightwards = reading() == LayoutDirection.Ltr
    val lens = LocalGardenLens.current
    Text(
        words,
        color = SIGN_INK, fontSize = 12.5.sp * letters, lineHeight = 14.sp * letters, fontWeight = FontWeight.SemiBold, fontStyle = FontStyle.Italic.takeIf { letter }, maxLines = 1,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .layout { it, _ ->
                val sign = it.measure(Constraints())
                layout(0, 0) {
                    val left = maxOf(across(x) - sign.width / 2, from?.let(::across) ?: Int.MIN_VALUE)
                    // A name under its nest goes out of the view with that. What somebody is pointing at is read whole, also where that is taller than what they see.
                    if (!above) sign.place(left, down(y)) else {
                        val edge = Scale.s4.roundToPx()
                        val from = whole(left, sign.width, edge)
                        // What is in the upper corner is in front of it: there it is under that.
                        val (broad, high) = (lens?.corner ?: DpSize.Zero).run { width.roundToPx() to height.roundToPx() }
                        val cornered = if (rightwards) from + sign.width > gone + wide - broad else from < gone + broad
                        sign.place(from, (down(y) - sign.height).coerceAtLeast(if (cornered) maxOf(high, edge) else edge))
                    }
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
    Box(Modifier.offset { IntOffset(gone, 0) }.size(SAYS).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = words }.testTag("$GARDEN_TAG.$tag"))
private val SAYS = 48.dp

/** So high is a sign, and so many rows there are for one from a nest to those in the next one. */
private val SIGN_HIGH = 22.dp
private const val SIGN_ROWS = 12

/** About so many columns has half of one. */
private const val SIGN_HALF = 14

/** The [name] of whoever is in this [nest], where the picture has room for that, but for as long as a cloud or the buddy is up there, something is said or done down here, or all is dark. */
@Composable
internal fun GardenView.Name(name: String, nest: GardenPlace) {
    val (x, y) = nest.sign.place() ?: (nest.x + nest.wide / 2 to nest.y + nest.tall + 2)
    val lens = LocalGardenLens.current
    val sign = IntRect(x - SIGN_HALF, y, x + SIGN_HALF, y + SIGN_ROWS)
    val hides by remember(this, sign) { derivedStateOf { lens?.hushed == true || lens?.dark == true || cloud?.overlaps(sign) == true || ways.any(sign::overlaps) } }
    val shown by animateFloatAsState(if (hides) 0f else 1f, tween(CLOUD_COMES_MS))
    // One that stands beside its nest does not lie over who sits there, however long it is and however small the pixels are.
    if (shown > 0f) Sign(name, x, y, shown = shown, from = (x - SIGN_HALF).takeIf { it > nest.x + nest.wide / 2 })
}

/** Whether the names of those in the tree have room under their nests: in a view that is very low they would hide the next ones. */
@Composable
internal fun GardenView.roomForNames(): Boolean {
    val high = with(LocalDensity.current) { (SIGN_HIGH * fontScale.coerceIn(1f, SIGN_MOST)).toPx() }
    val room by remember(this, high) { derivedStateOf { high <= SIGN_ROWS * fit.pixel } }
    return room
}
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

/** So wide is it to each side of its feet: what is beside it does not touch it. */
private const val HALF = 13

/** It goes in at a door, and comes out again. */
private const val IN_MS = 160

/** For so many pixels it is up in the air its shade is one narrower on each side. */
private const val SHADE_LESS = 7

/**
 * The buddy on [ground], where it comes along with whoever goes for a walk here, as [stroll] says.
 *
 * @param from where it has just come out of its egg. Null: it was here.
 * @param shade the colour of the ground under its feet
 * @param onPet somebody pets it, with a press or a finger that strokes it, and [onPressed] is what else comes of a press
 * @param music whether there is some just now: it dances to that
 * @param errands what it has to do here first. Null: nothing.
 * @param small how it looks here for as long as nobody has seen that it has grown. Null: as it does everywhere.
 * @param lifted how it looks in somebody's hand, and [hold] is what takes it into that
 * @param onStep it sets down a foot, where they can see that
 * @param umbrella it has that over it wherever it is out here: not in somebody's hand, nor behind something, nor up a ladder. Null: it has none.
 * @param looked as [playing], and also while it only stands still for a while, wherever it is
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
    onPressed: () -> Unit,
    onActed: (Long) -> Unit,
    music: () -> Boolean = { false },
    errands: Errands? = null,
    small: BuddySheet? = null,
    lifted: BuddySheet? = null,
    hold: Modifier = Modifier,
    onStep: (() -> Unit)? = null,
    umbrella: Umbrella? = null,
    looked: StateFlow<Boolean> = playing,
    told: (BuddyState) -> BuddyState = { it },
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
            if (errands?.comes?.invoke() == true && !ground.away && !stays && looked.value) stroll.comesHome(ground) else if (from != null) stroll.hatched(from) else stroll.put(ground, stays)
        }
    }
    LaunchedEffect(stroll, this, ground) {
        // Once they are where they wanted to go: it is there as well.
        val there = combine(snapshotFlow { looks().takeIf { !scroll.isScrollInProgress } }, buddy.map { it.asleep || it.travels }.distinctUntilChanged(), ::Pair)
        // Null: for a while only, and it stays where it is. Whoever comes while that is so finds it where it is by now, or on its way still.
        var here = false
        combine(playing, looked) { moves, looks -> if (looks && !moves) null else looks }.distinctUntilChanged().collectLatest { lives ->
            val come = !here
            here = true
            when (lives) {
                true -> stroll.live(buddy, ground)
                false -> there.collect { (seen, stays) -> if (seen != null) stroll.keepUp(ground, stays, pauses = !still) }
                null -> if (come && !stroll.comes) there.first { (seen) -> seen != null }.let { (_, stays) -> stroll.keepUp(ground, stays, pauses = true) }
            }
        }
    }
    val at = stroll.at.collectAsState()
    // From the ground to the top of its head.
    val high = remember(sheet) { sheet.ground() - sheet.brow() }
    val lens = LocalGardenLens.current
    if (lens != null) Among(lens.spots, remember(at) { { at.value } })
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
            if (errands.along && !errands.reads()) if (was == null) goTo(look + 0.5f, after = true) else follow(look)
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
    val spot = remember(at) { { at.value } }
    // In a house it is only not to be seen: what has the keyboard here keeps it.
    val shown by animateFloatAsState(if (inside) 0f else 1f, tween(IN_MS))
    // Where it has gone in to stay there is nothing of it out here, for no hand and for no key.
    val gone by remember(stroll, ground.door) { derivedStateOf { ground.door && inside && shown == 0f } }
    val grounded by remember(stroll) { derivedStateOf { at.value?.ladder == null } }
    val its = umbrella?.takeIf { !air && !hides && grounded }
    val scope = rememberCoroutineScope()
    val fling = ScrollableDefaults.flingBehavior()
    // Where nobody can lift it a finger that lies on it strokes it. Its sign is not stroked.
    val strokes = if (state.travels) Modifier else Modifier.strokable(stroll, remember(this, fling) { passing(scope, fling) }, rests = hold === Modifier, over = { now.act == null }, onHold = { stroll.held = it }, onLaid = onPressed, onStroke = onPet)
    val held = carries?.let { errands?.held?.invoke(it) }
    if (lens != null) {
        // With what it has over its head: nothing that is said is before that.
        val all = maxOf(high + (held?.tall ?: 0), its?.high ?: 0)
        Among(lens.bodies, remember(this, at, all) { { out -> at.value?.takeIf { !(out && it.inside) }?.let { seenAt(it.x - HALF, it.y - it.up - all, it.x + HALF + 1, it.y - it.up + 1) } } })
    }
    if (gone) return
    Box(
        // ⚠ NO LAYER OF ITS OWN: that would be as large as the whole land.
        Modifier.fillMaxSize().graphicsLayer { alpha = shown; compositingStrategy = CompositingStrategy.ModulateAlpha }
            .drawWithContent { play.value?.under?.let { row -> clipRect(bottom = down(row).toFloat().coerceAtLeast(0f)) { this@drawWithContent.drawContent() } } ?: drawContent() },
    ) {
        if (!hides && stands) Canvas(Modifier.offset { at.value?.let { IntOffset(across(it.x), down(it.y)) } ?: IntOffset.Zero }) {
            val px = fit.pixel
            // The higher it is in the air the less there is of that.
            val less = if (air) (at.value?.up ?: 0) / SHADE_LESS else 0
            for ((row, column, columns) in shadeUnder(0, 0)) (columns - 2 * less).takeIf { it > 0 }?.let { drawRect(dark, Offset((column + less) * px, row * px), Size(it * px, px)) }
        }
        if (its != null) Over(its, walks = clip == BuddyClips.WALK, mirrored, playing, spot)
        // Behind it, and up and down with every other step, as what it has over its head.
        if (pack) errands?.pack?.invoke()?.let { Small(it, "$GARDEN_TAG.pack", mirrored = mirrored) { at.value?.let { it.x to it.y - it.x / 5 % 2 } } }
        BuddyStanding(
            state, sheet, if (climbs && BuddyClips.CLIMB in sheet.clips) BuddyClips.CLIMB else clip.takeIf { it in sheet.clips } ?: BuddyClips.NOW, playing, onActed,
            feet = { at.value?.let { IntOffset(across(it.x), down(it.y) - long(it.up)) } },
            hand = if (hides) Modifier.testTag("$GARDEN_TAG.it") else Modifier.pointerHoverIcon(PointerIcon.Hand).semantics { contentDescription = BuddyWords.picture(told(state).view ?: view) }
                .isAsked().pressable("Pet ${view.buddy?.name.orEmpty()}", null, { fit.pixel }) { onPet(); onPressed() }.then(hold).then(strokes).testTag("$GARDEN_TAG.it"),
            size = with(density) { (ART * fit.pixel).toDp() }, mirrored = mirrored, air = ring, pixel = fit.pixel,
        )
        // On its head, and up and down with every other step.
        held?.let { thing -> Small(thing, "$GARDEN_TAG.held") { at.value?.let { it.x to it.y - high - it.x / 5 % 2 } } }
        over(spot, if (its == null) high else maxOf(high, its.high))
    }
}

/** A small [picture], with its foot, or else the middle of its lower edge, where [at] says: that is read while it is drawn. [mirrored] it is so about its foot. */
@Composable
internal fun GardenView.Small(picture: GardenPicture, tag: String, modifier: Modifier = Modifier, mirrored: Boolean = false, at: () -> Pair<Int, Int>?) {
    val image = remember(picture) { bitmapOf(picture.pixels(), picture.wide, picture.tall) }
    val (x, y) = picture.foot.place() ?: (picture.wide / 2 to picture.tall - 1)
    Canvas(
        Modifier.over({ at()?.let { (column, row) -> IntOffset(across(column - x), down(row - y)) } ?: IntOffset.Zero }) { IntSize(long(picture.wide), long(picture.tall)) }.then(modifier).testTag(tag),
    ) {
        scale(if (mirrored) -1f else 1f, 1f, pivot = Offset((x + 0.5f) * fit.pixel, 0f)) {
            drawImage(image, dstSize = IntSize(long(picture.wide), long(picture.tall)), filterQuality = softly)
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

/** The weather of the land that is painted, over all that is seen of it. */
@Composable
internal fun GardenView.Weather(of: Painting, playing: StateFlow<Boolean>, land: GardenPicture = of.picture) = Falls(
    of.falls, { fit.pixel }, land.line - HILLS, remember(land) { land.places.filter { it.of != GardenPlace.FLOWER }.map { it.x until it.x + it.wide } }, playing, Modifier.fillMaxSize(),
    // Of a view that is less high some rows of the sky are left out: it falls onto the land, and goes by that.
    corner = { IntOffset(across(0), down(land.line) - long(land.line)) },
    seen = { Rect(Offset(gone.toFloat(), 0f), Size(minOf(wide.toFloat(), size.width - gone), size.height)) },
)

/** So far over the first grass are the hills that are the nearest. */
internal const val HILLS = 6
