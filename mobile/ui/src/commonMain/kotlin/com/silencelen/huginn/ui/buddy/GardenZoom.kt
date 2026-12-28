package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import com.silencelen.huginn.data.GardenBurst
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.BubbleBox
import com.silencelen.huginn.ui.GardenFlight
import com.silencelen.huginn.ui.GardenFrame
import com.silencelen.huginn.ui.GardenStroll
import com.silencelen.huginn.ui.place
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow

/*
 * How somebody comes closer to the land of the garden and goes further away from it, looks up into its tree, and flies over it. The land
 * itself is painted once, and only drawn larger or smaller.
 */

/**
 * How close somebody is to the garden on this device.
 *
 * @param kept what they have chosen, in dp for one of its own pixels: 0 is all of the land in one view. Null: nothing, and it is as close as is right for their window
 * @param keep remembers that
 */
@Stable
class GardenClose(internal val kept: StateFlow<Float?>, internal val keep: (Float?) -> Unit) {
    /** As close as it has been last where nobody had chosen anything: that stays for as long as it is about right. */
    private var was: Float? = null

    /** Where it rests in this [frame], with so many of the screen's pixels to a dp. */
    internal fun rest(frame: GardenFrame, density: Float, chosen: Float? = kept.value): Float = when (chosen) {
        null -> usual(frame, density)
        ALL -> frame.whole
        else -> frame.rest(chosen * density)
    }

    internal fun usual(frame: GardenFrame, density: Float): Float = frame.usual(was?.let { it * density }).also { was = it / density }

    companion object {
        /** All of the land in one view, whatever scale that is. */
        internal const val ALL = 0f

        /** Kept for as long as this is there. */
        fun here(chosen: Float? = null): GardenClose = MutableStateFlow(chosen).let { GardenClose(it) { now -> it.value = now } }
    }
}

/**
 * A view of the land in this [frame], as close as somebody has chosen, or as is right for it. In a window of another size it is another view, which opens with [column]
 * in its middle.
 *
 * @param up the highest row of whoever is there besides, and is to be seen as well: they go back a few steps for that, for as long as it is there
 */
@Composable
internal fun closeTo(close: GardenClose, frame: GardenFrame, still: Boolean, up: Int?, column: GardenView.() -> Float): GardenView {
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val chosen by close.kept.collectAsState()
    val rest = remember(close, frame, density, chosen) { close.rest(frame, density, chosen) }
    val last = remember { arrayOfNulls<Float>(1) }
    val view = remember(frame.wide, frame.tall, still, density) {
        val to = if (up == null) rest else frame.seeing(up, rest)
        // While a window grows it goes on from where it was, and not from one step to the next.
        val pixel = last[0]?.takeIf { !still && it != to && abs(ln(it / to)) < ln(NEAR_BY) }?.coerceIn(frame.whole, frame.closest) ?: to
        val sight = frame.sight(pixel, up = up)
        val at = GardenView(sight, ScrollState(0), frame.wide, still, frame).run { centred(column()) }
        GardenView(sight, ScrollState(at), frame.wide, still, frame).also { it.zooms = Zooming(it, close, density, scope); it.up = up }
    }
    val zooms = view.zooms ?: return view
    val goesOn by remember(view) { derivedStateOf { view.near().let { near -> view.high.mapNotNull { it() }.filter { (x) -> x in near }.minOfOrNull { (_, row) -> row } } } }
    val lens = LocalGardenLens.current
    zooms.itself = { lens?.itself(out = true) }
    // Something has been built, or the tree has grown: it goes on where it is.
    if (view.frame !== frame) {
        val usual = view.frame?.top(view.fit.pixel, view.up) == view.fit.top
        view.frame = frame
        view.fit = frame.sight(view.fit.pixel.coerceIn(frame.whole, frame.closest), view.fit.top.takeIf { !usual }, view.up)
    }
    val highest = listOfNotNull(up, goesOn).minOrNull()
    if (highest == null) zooms.alone = false
    val high = highest.takeIf { !zooms.alone }
    val to = if (high == null) rest else frame.seeing(high, rest)
    LaunchedEffect(zooms, to, high) { zooms.goes(to, high) }
    last[0] = view.fit.pixel
    return view
}

/** Up there is what goes on just now: where its rockets open, and hang the lanterns it lights, the nest that one of them climbs to, and the buddy up its ladder. */
@Composable
internal fun GardenView.HighUp(stroll: GardenStroll, land: GardenPicture, bursts: () -> List<GardenBurst>) {
    val opens by rememberUpdatedState(bursts)
    Among(high, remember(this, stroll, land) {
        {
            val its = stroll.at.value
            when {
                stroll.rockets.value != null -> opens().mapNotNull { it.at.place() }.let { all -> all.minOfOrNull { it.second }?.let { all[0].first to it - OPENS } }
                stroll.lights.value != null -> land.lanterns.minOfOrNull { it.y }?.let { (stroll.lightsAt ?: land.lanterns[0].x) to it - OVER_IT }
                stroll.goodbye.value != null -> stroll.leaving()?.nest?.let { (x, y) -> x to y - ITS_HEAD }
                its?.ladder != null -> its.x to minOf(its.y, its.ladder?.top?.second ?: its.y) - ITS_HEAD
                else -> null
            }
        }
    })
}

/** So many rows over where one opens it is as wide as it gets, and so many are over a lantern and over the head of one in its nest. The buddy is so high. */
private const val OPENS = 14
private const val OVER_IT = 6
private const val ITS_HEAD = 34

/** Whoever comes to what is at [place] with the keyboard sees it, however high up that is, and for as long as they are at it. */
@Composable
internal fun GardenView.Reveals(keyboard: InteractionSource, place: GardenPlace) {
    val focused by keyboard.collectIsFocusedAsState()
    LaunchedEffect(this, focused, place) { if (focused) shown(place) }
}

/** What is at [place] is in the view for as long as this lasts, and they look where they did before that. */
internal suspend fun GardenView.shown(place: GardenPlace) {
    val zooms = zooms ?: return
    zooms.reveals(place)
    try { awaitCancellation() } finally { zooms.leaves(place) }
}

/** So many times as close is no other place: it goes there step by step. */
private const val NEAR_BY = 1.6f

/** So many of the screen's pixels what they have hold of can be beside their hand: it lies on whole ones. */
private const val SLIPS = 1.5f

/** At [pixel], with column [column] and row [row] where [x] and [y] in the view are, or as near to that as it goes. Without a row it stays as far up as it is. */
internal fun GardenView.at(pixel: Float, x: Float, column: Float, y: Float = 0f, row: Float? = null) {
    val frame = frame ?: return
    val (was, first) = fit to columnAt(0f)
    val top = if (row != null) row - y / pixel + frame.crown else frame.top(pixel, up) + lifted
    shows(frame.sight(pixel, top, up), column - x / pixel)
    // The clouds go by the edge of the view else: here they come nearer with the land.
    if (was.pixel != pixel) clouds?.let { (drift, lags) -> drift.gone += x / skies(fit) - x / skies(was) + (columnAt(0f) - first) * (1 - lags) }
}

/** The row that is so many of the screen's pixels under the upper edge of the view. */
internal fun GardenView.rowAt(y: Float): Float = y / fit.pixel - fit.crown + fit.top

/** So many rows further up it is than where nobody has looked up. Less than one is nothing: at any scale but whole pixels it lies on the nearest of the screen's, and that would add up on the way. */
private val GardenView.lifted: Float get() = frame?.let { fit.top - it.top(fit.pixel, up) }?.takeIf { abs(it) >= 1f } ?: 0f

/** From where they are to column [x] in the middle, down again from wherever they have looked up to, and, where they had all of the land before them, as close as usual again. */
internal suspend fun GardenView.flies(x: Float, after: Boolean = false) {
    val frame = frame
    val from = middle
    val (first, last) = fit.pixel to (zooms?.lands() ?: fit.pixel)
    val lift = lifted
    fun GardenView.on(k: Float) {
        // The end of it is where that can be in the middle, and not what lies beyond.
        val pixel = if (k == 1f) last else first * (last / first).pow(k)
        val to = if (frame == null) (centred(x) + wide / 2f) / fit.pixel + fit.from else x.coerceIn(half(frame, last), (frame.sight(last).run { this.from + across } - wide / 2f / last).coerceAtLeast(half(frame, last)))
        val mid = from + (to - from) * k
        if (frame == null) shows(fit, mid - wide / 2f / fit.pixel)
        else shows(frame.sight(pixel, (frame.top(pixel, up) + lift * (1 - k)).takeIf { k < 1f && lift != 0f }, up), mid - wide / 2f / pixel)
    }
    if (still) return on(1f)
    if (first == last && lift == 0f && abs(gone - centred(x)) <= 1) return
    val ms = GardenFlight.ms(x - from).let { if (first == last && lift == 0f) it else it.coerceAtLeast(COMES_DOWN_MS) }
    val since = withFrameNanos { it }
    while (true) {
        val t = (withFrameNanos { it } - since) / 1e6f / ms
        on(if (after) GardenFlight.after(t) else GardenFlight.along(t))
        if (t >= 1f) break
    }
}

private fun GardenView.half(frame: GardenFrame, pixel: Float): Float = frame.sight(pixel).from + wide / 2f / pixel
private const val COMES_DOWN_MS = 900

/**
 * Goes closer to the garden, and further away: by the wheel and Ctrl, by two fingers, and by keys. What somebody points at stays under their hand. While it goes on it is at any
 * scale, and rests at whole pixels.
 */
internal class Zooming(private val view: GardenView, private val close: GardenClose, private val density: Float, private val scope: CoroutineScope) {
    /** Where the buddy is in what they see. */
    var itself: () -> BubbleBox? = { null }

    /** They have chosen for themselves while somebody was to be seen up there: nothing moves for that one any more. */
    var alone by mutableStateOf(false)
    private var going: Job? = null

    /** That is the wheel, and it goes on for as long as somebody turns it. */
    private var turns = false

    /** Where it was as they began, and where they want to be. */
    private var began = 0f
    private var goal = 0f

    /** What is under their hand, and where in the view that is. */
    private var hand = Offset.Zero
    private var column = 0f
    private var row: Float? = null
    private var idle = 0f
    private val frame: GardenFrame get() = view.frame!!

    private fun holds(at: Offset) { hand = at; column = view.columnAt(at.x); row = view.rowAt(at.y) }

    /** They go on, with their hand [at] this place: what they had hold of they have still, but where it could go along no further. */
    private fun holdsOn(at: Offset) {
        val much = SLIPS / view.fit.pixel
        hand = at
        view.columnAt(at.x).let { if (abs(it - column) > much) column = it }
        view.rowAt(at.y).let { now -> if (row?.let { abs(it - now) > much } != false) row = now }
    }

    /** Where it is with a [pixel] like that and the same under their hand. */
    private fun shows(pixel: Float) = view.at(pixel, hand.x, column, hand.y, row)

    /** This instead of whatever went on, which goes no further. What it has come to by then is where this begins. */
    private fun does(byWheel: Boolean = false, what: suspend () -> Unit) {
        val before = going
        going = null
        before?.cancel()
        turns = byWheel
        going = scope.launch { what() }
    }

    /** So many [times] as close, by a wheel at this place. It goes there softly, and once that turns no more it comes to rest. */
    fun by(times: Float, at: Offset) {
        val goesOn = going?.isActive == true
        val turned = goesOn && turns
        if (!goesOn) goal = view.fit.pixel
        if (!turned) began = view.fit.pixel
        goal = (goal * times).coerceIn(frame.whole, frame.closest)
        if (turned) holdsOn(at) else holds(at)
        idle = 0f
        alone = true
        // Where nothing is to move it is only ever at rest. What they have turned adds up all the same.
        if (view.still) shows(frame.settles(began, goal))
        if (turned) return
        does(byWheel = true) {
            held {
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    val ms = ((now - last) / 1e6f).coerceAtMost(50f)
                    last = now
                    idle += ms
                    if (view.still) if (idle > PAUSE_MS) break else continue
                    if (idle > PAUSE_MS) goal = frame.settles(began, goal)
                    val left = ln(goal / view.fit.pixel)
                    val there = abs(left) < 0.004f
                    shows(if (there) goal else view.fit.pixel * exp(left * (1 - exp(-ms / SOFT_MS))))
                    if (there && idle > PAUSE_MS) break
                }
            }
            rests()
        }
    }

    /** Two fingers go from around [from] to around [to], and so many [times] as far apart. */
    fun pinches(times: Float, from: Offset, to: Offset) {
        if (!pinched) { pinched = true; began = view.fit.pixel; goal = began; alone = true; holds(from); does { held { awaitCancellation() } } }
        holdsOn(from)
        hand = to
        goal = (goal * times).coerceIn(frame.whole, frame.closest)
        shows(goal)
    }
    private var pinched = false

    /** They have let go of it. */
    fun lets() {
        if (!pinched) return
        pinched = false
        holdsOn(hand)
        does { eases(frame.settles(began, goal)); rests() }
    }

    /** One step closer, or back: towards the buddy where they see that, or else the middle. */
    fun steps(by: Int) {
        val from = if (going?.isActive == true) goal else view.fit.pixel
        goal = frame.step(from, by)
        if (goal == from) return
        beside()
        alone = true
        does { eases(goal); rests() }
    }

    /** As close as it is where nobody has chosen anything, and what they had chosen is forgotten. */
    fun usual() {
        goal = close.usual(frame, density)
        beside()
        alone = true
        does { eases(goal, down = true); close.keep(null) }
    }

    /** Where it belongs by now, and is not yet. */
    private var due: Pair<Float, Int?>? = null

    /** It goes there just now, and whoever they go along with goes on meanwhile. */
    private var eases = false

    /**
     * It goes to where it belongs by itself: a window has another size by now, or there is somebody up there, and that is over again.
     * ⚠ NOT WHILE THEY ARE TAKEN SOMEWHERE. Each of the two would end the other one and begin anew, without a frame between: whoever
     * is taken somewhere lands there as close as it is to be. Nor does it take the garden out of somebody's hand.
     */
    suspend fun goes(to: Float, up: Int?) {
        val now = to to up
        due = now
        try {
            var down = false
            while (true) {
                snapshotFlow { view.scroll.isScrollInProgress || view.taken }.first { !it }
                if (view.up != up) { view.up = up; down = true }
                if (view.fit.pixel == to && (!down || view.fit.top == frame.top(to, up))) return
                try { beside(); eases = true; view.scroll.scroll { eased(to, down) }; return } catch (e: CancellationException) { currentCoroutineContext().ensureActive() } finally { eases = false }
            }
        } finally { if (due === now) due = null }
    }

    /** By no more than so many columns nearer to having column [x] in the middle, while it goes to another scale by itself. False: it does not. */
    fun follows(x: Float, most: Int): Boolean {
        if (eases) column += ((view.centred(x) - view.gone) / view.fit.pixel).coerceIn(-most.toFloat(), most.toFloat())
        return eases
    }

    /** As close as they land from a flight: where it belongs, and where they had all of it before them as usual again. */
    fun lands(): Float {
        due?.let { (to) -> if (to != frame.whole) return to }
        if (view.fit.pixel != frame.whole || frame.whole >= close.usual(frame, density)) return view.fit.pixel
        close.keep(null)
        return close.usual(frame, density).let { usual -> view.up?.let { frame.seeing(it, usual) } ?: usual }
    }

    /** What stays where it is: the buddy, or else the middle, and as far up as they look. */
    private fun beside() {
        val x = itself()?.takeIf { it.x in 0 until view.wide }?.x?.toFloat() ?: (view.wide / 2f)
        hand = Offset(x, 0f)
        column = view.columnAt(x)
        row = null
    }

    private fun rests() { close.keep(if (view.fit.pixel == frame.whole) GardenClose.ALL else view.fit.pixel / density) }

    private suspend fun eases(to: Float, down: Boolean = false) = held { eased(to, down) }

    /** [down]: from wherever they have looked up to as well. */
    private suspend fun eased(to: Float, down: Boolean) {
        val (from, top) = view.fit.pixel to view.fit.top
        val rests = frame.top(to, view.up)
        fun on(k: Float) {
            val pixel = if (k == 1f) to else from * (to / from).pow(k)
            if (!down) return shows(pixel)
            // Where it goes closer the same row stays the same: one over the other that is by the size of a pixel, and not of the view.
            val part = if (from == to) k else (1 / pixel - 1 / from) / (1 / to - 1 / from)
            view.at(pixel, hand.x, column, 0f, top + (rests - top) * part - frame.crown)
        }
        if (!view.still) {
            val since = withFrameNanos { it }
            while (true) {
                val t = (withFrameNanos { it } - since) / 1e6f / EASES_MS
                if (t >= 1f) break
                on(GardenFlight.along(t))
            }
        }
        on(1f)
    }

    /**
     * Whoever does this has the garden to themselves for so long. If somebody takes hold of it, it rests where it is by then, and that is what they have chosen.
     * ⚠ NOT WHERE THEY ONLY GO ON WITH IT: that begins from where it is, at any scale, and has hold of something else by now.
     */
    private suspend fun held(what: suspend () -> Unit) {
        val me = currentCoroutineContext()[Job]
        try { view.scroll.scroll(MutatePriority.UserInput) { what() } } catch (e: CancellationException) {
            if (going === me && !pinched) {
                val to = frame.rest(view.fit.pixel)
                if (to != view.fit.pixel) { column = view.columnAt(hand.x); if (row != null) row = view.rowAt(hand.y); shows(to) }
                rests()
            }
            throw e
        }
    }

    // ------------------------------------------------------------ up and down

    private var looks: Job? = null

    /** By a few rows from wherever they have looked up to: they go along with somebody who walks on the ground. */
    fun comesDown(rows: Int) {
        val usual = frame.top(view.fit.pixel, view.up)
        if (view.fit.top < usual) view.fit = frame.sight(view.fit.pixel, (view.fit.top + rows).coerceAtMost(usual), view.up)
    }

    /** They look up into the tree (less than nothing), or down again, by so many of the screen's pixels. False: there is no more of it that way. */
    fun looks(by: Float): Boolean {
        val tops = frame.tops(view.fit.pixel)
        val to = (view.fit.top + by / view.fit.pixel).coerceIn(tops)
        if (abs(to - view.fit.top) < 0.5f / view.fit.pixel) return false
        view.fit = frame.sight(view.fit.pixel, to, view.up)
        return true
    }

    /** The same by a key, softly. */
    private fun looksBy(part: Float): Boolean {
        val tops = frame.tops(view.fit.pixel).let { it.start..minOf(it.endInclusive, frame.top(view.fit.pixel, view.up).coerceAtLeast(view.fit.top)) }
        val to = (view.fit.top + part * frame.tall / view.fit.pixel).coerceIn(tops)
        if (abs(to - view.fit.top) < 0.5f) return false
        looksTo(to)
        return true
    }

    private fun looksTo(top: Float) {
        looks?.cancel()
        val from = view.fit.top
        looks = scope.launch {
            val since = if (view.still) 0L else withFrameNanos { it }
            while (true) {
                val t = if (view.still) 1f else (withFrameNanos { it } - since) / 1e6f / LOOKS_MS
                view.fit = frame.sight(view.fit.pixel, from + (top - from) * GardenFlight.along(t), view.up)
                if (t >= 1f) break
            }
        }
    }

    /** What they are shown up there, and where they have looked before that. */
    private var shown: GardenPlace? = null
    private var before = 0f

    /** What is at [place] is in the view, where they do not see most of it already: somebody has come to it with the keyboard, or is told of it. */
    fun reveals(place: GardenPlace) {
        val many = frame.tall / view.fit.pixel
        val now = view.fit.top - frame.crown
        val (first, end) = place.y.toFloat() to (place.y + place.tall).toFloat()
        if (minOf(end, now + many) - maxOf(first, now) >= MOST_OF_IT * minOf(place.tall.toFloat(), many)) return
        val air = (many - place.tall).coerceIn(0f, AIR)
        if (shown == null) before = view.fit.top
        shown = place
        looksTo((if (first < now) first - air / 2 else end - many).plus(frame.crown).coerceIn(frame.tops(view.fit.pixel)))
    }

    /** They are not shown that any more. */
    fun leaves(place: GardenPlace) {
        if (shown != place) return
        shown = null
        looksTo(before.coerceIn(frame.tops(view.fit.pixel)))
    }

    /** Ctrl and + or -, and 0 for as it was; up and down without. */
    fun onKey(event: KeyEvent): Boolean {
        if (event.isAltPressed) return false
        val down = event.type == KeyEventType.KeyDown
        if (!event.isCtrlPressed && !event.isMetaPressed) return when (event.key) {
            Key.DirectionUp -> !down || looksBy(-LOOKS_PART)
            Key.DirectionDown -> !down || looksBy(LOOKS_PART)
            else -> false
        }
        when (event.key) {
            Key.Equals, Key.Plus, Key.NumPadAdd -> if (down) steps(1)
            Key.Minus, Key.NumPadSubtract -> if (down) steps(-1)
            Key.Zero, Key.NumPad0 -> if (down) usual()
            else -> return false
        }
        return true
    }

    /** One turn of a wheel, with Ctrl, at this place in the view. */
    fun wheel(turned: Float, at: Offset) = by(exp(-turned.coerceIn(-MOST_TURNS, MOST_TURNS) * TURN), at)

    private companion object {
        /** Nobody turns it any more. */
        const val PAUSE_MS = 170f
        /** It is so far behind the wheel. */
        const val SOFT_MS = 70f
        const val EASES_MS = 380f
        const val LOOKS_MS = 260f
        const val LOOKS_PART = 0.35f
        /** So much closer it is after one notch. */
        const val TURN = 0.2f
        const val MOST_TURNS = 4f
        /** So many rows of air are over what they have come to, where there is room for that. */
        const val AIR = 24f
        const val MOST_OF_IT = 0.6f
    }
}

/** With Ctrl a turn of the wheel is one closer to it, or back. */
internal fun PointerEvent.zooms(): Boolean = type == PointerEventType.Scroll && keyboardModifiers.let { it.isCtrlPressed || it.isMetaPressed }

/** One finger that goes up or down looks down again, or up into the tree. Whatever is touched there, and whoever goes along with it, hears of it first. */
internal fun Modifier.looked(zooms: Zooming): Modifier = pointerInput(zooms) {
    awaitEachGesture {
        val finger = awaitFirstDown(requireUnconsumed = false)
        if (finger.type != PointerType.Touch) return@awaitEachGesture
        val first = awaitVerticalTouchSlopOrCancellation(finger.id) { change, over -> if (zooms.looks(-over)) change.consume() } ?: return@awaitEachGesture
        verticalDrag(first.id) { change -> zooms.looks(-change.positionChange().y); change.consume() }
    }
}

/** Hears the wheel with Ctrl, and two fingers, before anything in here does. */
internal fun Modifier.zoomed(zooms: Zooming): Modifier = pointerInput(zooms) {
    awaitPointerEventScope {
        // There have been two of them, and one of those may be there still.
        var two = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.zooms()) {
                val on = event.changes.first()
                val turned = on.scrollDelta.let { if (it.y != 0f) it.y else it.x }
                if (turned != 0f) zooms.wheel(turned, on.position)
                event.changes.forEach { it.consume() }
                continue
            }
            val fingers = event.changes.filter { it.type == PointerType.Touch && (it.pressed || it.previousPressed) }
            val both = fingers.filter { it.pressed && it.previousPressed }
            if (both.size > 1) {
                val (from, to) = both.map { it.previousPosition }.middle() to both.map { it.position }.middle()
                val (wide, now) = both.sumOf { (it.previousPosition - from).long().toDouble() } to both.sumOf { (it.position - to).long().toDouble() }
                if (both.any { it.positionChange() != Offset.Zero }) zooms.pinches(if (wide > 1 && now > 1) (now / wide).toFloat() else 1f, from, to)
            }
            // The one that is still there after that has not touched anything.
            if (fingers.size > 1) two = true
            if (two) event.changes.forEach { it.consume() }
            if (fingers.count { it.pressed } < 2) zooms.lets()
            if (event.changes.none { it.pressed }) two = false
        }
    }
}

private fun List<Offset>.middle(): Offset = fold(Offset.Zero) { all, it -> all + it } / size.toFloat()
private fun Offset.long(): Float = hypot(x, y)
