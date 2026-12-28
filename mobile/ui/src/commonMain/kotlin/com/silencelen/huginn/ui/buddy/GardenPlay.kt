package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.silencelen.huginn.data.BuddySheet
import com.silencelen.huginn.data.GardenPicture
import com.silencelen.huginn.data.GardenPlace
import com.silencelen.huginn.ui.BuddyClips
import com.silencelen.huginn.ui.GardenGame
import com.silencelen.huginn.ui.GardenLift
import com.silencelen.huginn.ui.GardenSeek
import com.silencelen.huginn.ui.GardenThrow
import com.silencelen.huginn.ui.argbOf
import com.silencelen.huginn.ui.pixels
import com.silencelen.huginn.ui.place
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * What somebody plays with the buddy out in the garden: the ball they throw it, the bushes it hides behind, and their hand
 * that picks it up. How each of these goes is in [GardenGame].
 */

// ------------------------------------------------------------ the ball

/** The clip in which it turns on its way. */
private const val ROLLS = "rolls"

/** It is a small thing to touch: this many pixels beside it are on it as well. */
private const val ROUND_IT = 7

/** So far it flies when it is only pressed, and so high. Thrown by hand, no further than this and no lower. */
private const val FAR = 76
private const val HIGH = 44
private const val FURTHEST = 110
private const val LOWEST = 14
private const val HIGHEST = 70

/** So near to where it lay it has not been thrown at all. */
private const val NO_THROW = 14

/** It flies on for this part of a second as fast as their hand was, and up for that. */
private const val FLIES_ON = 0.32f
private const val FLIES_UP = 0.16f

/** So much of the view is kept between where it comes to rest and the edge, in pixels of the picture. */
private const val IN_VIEW = 8

/** It has to have this much room, or it is thrown the other way. */
private const val ROOM = 34

/**
 * The buddy's ball, which [lies] there, or is where [play] says. A press throws it, and a hand can take hold of it and throw
 * it itself.
 *
 * @param from the column the buddy is at: pressed, it goes away from there
 * @param across the columns it can come to rest in
 * @param awake there is somebody to throw it for: else it only lies there
 * @param may whether it can be thrown now
 * @param comes the buddy is in one of its houses, and comes out for this
 * @param onWish somebody wants to throw it while the buddy hides from them, or is in there: that is over first
 */
@Composable
internal fun GardenView.TheBall(
    sheet: BuddySheet, lies: Pair<Int, Int>, play: State<GardenGame.Moment?>, from: () -> Int?, across: IntRange, awake: Boolean, playing: StateFlow<Boolean>, may: () -> Boolean, comes: Boolean, onThrow: (GardenThrow) -> Unit, onWish: () -> Unit,
) {
    val density = LocalDensity.current
    // How far it has gone with their hand, and how far along the garden was as that took it: whoever turns the wheel meanwhile has it still.
    var held by remember(lies) { mutableStateOf<Offset?>(null) }
    var since by remember { mutableIntStateOf(0) }
    fun goneTo(by: Offset) = lies.first + (by.x + gone - since) / fit.pixel
    val can by rememberUpdatedState(may)
    val throws by rememberUpdatedState(onThrow)
    val at: () -> Pair<Float, Float> = {
        val ball = play.value?.ball
        val hand = held
        if (ball != null) ball.x.toFloat() to (ball.y - ball.up).toFloat() else if (hand == null) lies.first.toFloat() to lies.second.toFloat() else goneTo(hand) to (lies.second + hand.y / fit.pixel).coerceAtMost(lies.second.toFloat())
    }
    val (footX, footY) = sheet.foot.place() ?: (sheet.size / 2 to sheet.size - 1)
    val rolls by remember(play) { derivedStateOf { play.value?.ball?.rolls == true } }
    BuddySprite(
        sheet, if (rolls && sheet.clips.containsKey(ROLLS)) ROLLS else BuddyClips.NOW,
        Modifier.offset { at().let { (x, y) -> IntOffset(((x - footX - fit.from) * fit.pixel).roundToInt(), down(y.toInt() - footY) + ((y - y.toInt()) * fit.pixel).roundToInt()) } }.testTag("$GARDEN_TAG.ball.it"),
        size = with(density) { (sheet.size * fit.pixel).toDp() }, playing = playing, pixel = fit.pixel,
    )
    if (!awake) return
    // One game at a time. A keyboard that has thrown it is still there when it is back.
    val rests by remember(play) { derivedStateOf { play.value == null } }
    val hides by remember(play) { derivedStateOf { play.value?.hides == true } }
    // On its way it is in front of whatever it flies over, and a tap on it is not for that.
    if (!rests) Box(
        Modifier.over({ at().let { (x, y) -> IntOffset(((x - footX - ROUND_IT - fit.from) * fit.pixel).roundToInt(), down(y.toInt() - footY - ROUND_IT)) } }) { long(sheet.size + 2 * ROUND_IT).let { IntSize(it, it) } }.pointerInput(Unit) { detectTapGestures { } }.testTag("$GARDEN_TAG.ball.flies"),
    )
    // ⚠ THIS STAYS WHERE IT LAY while they have it in their hand: how fast that goes is reckoned from here.
    Touch(
        GardenPlace(x = lies.first - footX - ROUND_IT, y = lies.second - footY - ROUND_IT, wide = sheet.size + 2 * ROUND_IT, tall = sheet.size + 2 * ROUND_IT), "A ball", "Throw it", "$GARDEN_TAG.ball", on = rests || hides,
        hold = Modifier.pointerInput(this, lies) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val speed = VelocityTracker()
                speed.addPointerInputChange(down)
                var gone = Offset.Zero
                val first = awaitTouchSlopOrCancellation(down.id) { change, over -> if (can()) { change.consume(); gone = over } } ?: return@awaitEachGesture
                speed.addPointerInputChange(first)
                since = this@TheBall.gone
                held = gone
                val let = try {
                    drag(first.id) { change -> speed.addPointerInputChange(change); gone += change.positionChange(); held = gone; change.consume() }
                } finally { held = null }
                if (!let) return@awaitEachGesture
                // It hears of that as well: a hand that has been still by then throws nothing.
                currentEvent.changes.forEach { if (it.changedToUp()) { speed.addPointerInputChange(it); it.consume() } }
                val v = speed.calculateVelocity()
                val (x, up) = goneTo(gone) to (-gone.y / fit.pixel).roundToInt().coerceAtLeast(0)
                val to = rests(lies, across, x + (v.x / fit.pixel * FLIES_ON).coerceIn(-FURTHEST.toFloat(), FURTHEST.toFloat()))
                if (abs(to - lies.first) < NO_THROW || !can()) return@awaitEachGesture
                throws(GardenThrow(x.roundToInt(), up, to, (-v.y / fit.pixel * FLIES_UP).roundToInt().coerceIn(LOWEST, HIGHEST)))
            }
        },
    ) { if (can()) throws(thrown(lies, from(), across)) else if (hides || comes) onWish() }
}

/** Where a ball comes to rest that lay at [lies] and flies as far as column [x]: in view, and among those [across] which it can. */
private fun GardenView.rests(lies: Pair<Int, Int>, across: IntRange, x: Float): Int {
    val seen = looks()
    val (first, last) = maxOf(across.first, seen.first + IN_VIEW) to minOf(across.last, seen.last - IN_VIEW)
    return if (first > last) lies.first else x.roundToInt().coerceIn(first, last)
}

/** Thrown by nobody's hand: away from column [from], where the buddy is, or the other way where there is no room for that. */
internal fun GardenView.thrown(lies: Pair<Int, Int>, from: Int?, across: IntRange): GardenThrow {
    val away = if (lies.first >= (from ?: lies.first)) 1 else -1
    val to = listOf(away, -away).map { rests(lies, across, (lies.first + it * FAR).toFloat()) }
    return GardenThrow(lies.first, 0, to.firstOrNull { abs(it - lies.first) >= ROOM } ?: to.maxBy { abs(it - lies.first) }, HIGH)
}

// ------------------------------------------------------------ hide and seek

private val BUSHES = listOf("The first bush", "The second bush", "The third bush", "The fourth bush")

/** Where the feet of so many bushes are that all of them are in view, in whole columns, each [wide]. */
internal fun GardenView.bushes(wide: Int, row: Int, across: IntRange): List<Pair<Int, Int>> {
    val seen = looks().let { maxOf(it.first, across.first)..minOf(it.last, across.last) }
    val many = GardenSeek.bushes(seen.last - seen.first + 1, wide)
    val each = (seen.last - seen.first + 1) / many.toFloat()
    // Not in one line: they have come up where there was room.
    return List(many) { n -> (seen.first + each * (n + 0.5f)).roundToInt() to row + if (n % 2 == 0) 0 else 3 }
}

/** The bushes it hides behind, as [play] says: those it is behind are before it, and one it has come out of is not. */
@Composable
internal fun GardenView.Bushes(bush: GardenPicture, play: State<GardenGame.Moment?>) {
    val some by remember(play) { derivedStateOf { play.value?.bushes.orEmpty().isNotEmpty() } }
    if (!some) return
    // No two that stand side by side are the same, where this server has more than one.
    val kinds = remember(bush) { (listOf(bush) + bush.more.map { bush.copy(palette = it.palette, rows = it.rows, leaves = it.leaves) }).map { bitmapOf(it.pixels(), it.wide, it.tall) to it.leaves.map { Color(argbOf(it)) }.ifEmpty { LEAVES } } }
    val (footX, footY) = bush.foot.place() ?: (bush.wide / 2 to bush.tall - 1)
    Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.bushes")) {
        val all = play.value?.bushes.orEmpty()
        // Which ones they are goes by where that is.
        val first = all.firstOrNull()?.let { it.x / bush.wide } ?: 0
        for ((n, it) in all.withIndex()) {
            // What of it has come up out of the grass is the upper part of it.
            val rows = ((footY + 1) * it.grown).roundToInt()
            if (rows <= 0) continue
            val shakes = it.shaken?.takeIf { ms -> ms < GardenSeek.SHAKE_MS }?.let { ms -> if (ms / 60 % 2 == 1L) 1 else -1 } ?: 0
            drawImage(
                kinds[(first + n).mod(kinds.size)].first, srcSize = IntSize(bush.wide, rows), dstOffset = IntOffset(across(it.x - footX + shakes), down(it.y - rows + 1)), dstSize = IntSize(long(bush.wide), long(rows)),
                filterQuality = softly,
            )
        }
        for ((n, it) in all.withIndex()) it.leaves?.let { ms ->
            val leaves = kinds[(first + n).mod(kinds.size)].second
            val k = ms / GardenSeek.LEAVES_MS.toFloat()
            for (i in 0 until 9) {
                val way = PI + i / 8.0 * PI
                val far = 10 + k * (12 + i % 3 * 5)
                box(it.x + (cos(way) * far).roundToInt(), it.y - 16 + (sin(way) * far * 0.8 + 16 * k * k).roundToInt(), 2, 1, leaves[(i + 1) % leaves.size])
            }
        }
    }
}

/** What can be touched of them while it is behind one of them. Whoever cannot see it is told what became of that. [onGone]: one of them had the keyboard, and they are not there any more. */
@Composable
internal fun GardenView.BushesToTouch(bush: GardenPicture, play: State<GardenGame.Moment?>, onGone: () -> Unit, onTouch: (Int) -> Unit) {
    val hides by remember(play) { derivedStateOf { play.value?.hides == true } }
    val found by remember(play) { derivedStateOf { play.value?.before == true } }
    val at = remember(play) { derivedStateOf { play.value?.bushes.orEmpty().map { it.x to it.y } } }.value
    var said by remember { mutableStateOf("") }
    val (footX, footY) = bush.foot.place() ?: (bush.wide / 2 to bush.tall - 1)
    val focused = remember { booleanArrayOf(false) }
    // While this is asked those that go are still there.
    val lost = remember(hides) { !hides && focused[0] }
    val gone by rememberUpdatedState(onGone)
    LaunchedEffect(lost) { if (lost) gone() }
    if (hides) Box(Modifier.fillMaxSize().onFocusChanged { focused[0] = it.hasFocus }) {
        at.forEachIndexed { n, (x, y) ->
            // It looks out over one of them: that is on it as well.
            val name = BUSHES[n % BUSHES.size]
            Touch(GardenPlace(x = x - footX, y = y - footY - OVER_IT, wide = bush.wide, tall = bush.tall + OVER_IT), name, "Look behind it", "$GARDEN_TAG.bush$n", sign = false) {
                said = ""
                onTouch(n)
                said = "It is not behind ${name.replaceFirstChar(Char::lowercase)}"
            }
        }
    }
    val words = if (found) "There it is" else said.takeIf { hides }.orEmpty()
    if (words.isNotEmpty()) Says(words, "seek")
}

/** So many rows over a bush its head comes up. */
private const val OVER_IT = 12

// ------------------------------------------------------------ in somebody's hand

/** The part of the view at each end where whoever carries it goes on along the garden, and how fast at the most, in pixels of the picture a second. */
private const val EDGE = 0.16f
private const val ALONG = 90f

/**
 * Whoever holds on to this picks the buddy up: a finger once it has been still on it for a moment, as it could be about to
 * go along the garden, and a cursor as soon as it goes somewhere. [onHold] hears from when until when there is one on it,
 * [onLift] says whether it can be picked up, [onMove] hears how far they have gone since, in pixels of the glass, and
 * [onDrop] when they let go.
 */
@Composable
internal fun Modifier.liftable(on: Any, onHold: (Boolean) -> Unit, onLift: () -> Boolean, onMove: (Offset) -> Unit, onDrop: () -> Unit): Modifier {
    val touched = LocalHapticFeedback.current
    val hold by rememberUpdatedState(onHold)
    val lift by rememberUpdatedState(onLift)
    val move by rememberUpdatedState(onMove)
    val drop by rememberUpdatedState(onDrop)
    return pointerInput(on) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val mouse = down.type == PointerType.Mouse
            var gone = Offset.Zero
            hold(true)
            val first = try {
                if (mouse) awaitTouchSlopOrCancellation(down.id) { change, over -> change.consume(); gone = over } else awaitLongPressOrCancellation(down.id)
            } finally { hold(false) }
            if (first == null || !lift()) return@awaitEachGesture
            if (!mouse) touched.performHapticFeedback(HapticFeedbackType.LongPress)
            try {
                move(gone)
                drag(first.id) { change -> val by = change.positionChange(); change.consume(); move(by) }
                // Or it would be petted as well.
                currentEvent.changes.forEach { if (it.changedToUp()) it.consume() }
            } finally { drop() }
        }
    }
}

/** [lift] stays under the hand that has it, whatever goes along under that, or comes closer: the wheel does that, and an arrow key. Whoever carries it to an end of the view goes along as well. */
@Composable
internal fun GardenView.CarriesAlong(lift: GardenLift?, at: () -> Pair<Int, Int>?) {
    if (lift != null) LaunchedEffect(this, lift) {
        var last = withFrameNanos { it }
        // Where it hangs on the glass, and what was behind it there.
        var hand = Offset.Zero
        fun behind() = Offset(columnAt(hand.x), rowAt(hand.y))
        var was = behind()
        fun comes() {
            (behind() - was).let { if (it != Offset.Zero) lift.by(it.x, it.y) }
            at()?.let { (x, y) -> hand = Offset((across(x) - gone).toFloat(), down(y).toFloat()) }
            was = behind()
        }
        while (true) {
            val now = withFrameNanos { it }
            val seconds = ((now - last) / 1e9f).coerceAtMost(0.1f)
            last = now
            comes()
            val x = (across((at() ?: continue).first) - gone) / wide.toFloat()
            // The nearer to the edge the faster.
            val fast = if (x < EDGE) (x - EDGE) / EDGE else if (x > 1 - EDGE) (x - 1 + EDGE) / EDGE else 0f
            if (fast != 0f) { scroll.scrollBy(fast.coerceIn(-1f, 1f) * ALONG * fit.pixel * seconds); comes() }
        }
    }
}

// ------------------------------------------------------------ in the air

private val LEAVES = listOf(Color(0xFFB9E27A), Color(0xFF437F3B))
private val DUST = Color(0xFFDFF3D0)

/** What there is round it while they play: hearts over it, dust at its feet, leaves that whirl. */
@Composable
internal fun GardenView.PlayAir(play: State<GardenGame.Moment?>, leaves: List<Color>) {
    val on by remember(play) { derivedStateOf { play.value?.run { hearts != null || dust != null || whirl != null } == true } }
    if (on) Canvas(Modifier.fillMaxSize().testTag("$GARDEN_TAG.playing")) {
        val now = play.value ?: return@Canvas
        val (x, y) = now.child.x to now.child.y
        now.whirl?.let { ms ->
            val k = ms / GardenSeek.WHIRL_MS.toFloat()
            val colours = leaves.ifEmpty { LEAVES }
            for (i in 0 until WHIRLS) {
                val way = 2 * PI * (i / WHIRLS.toDouble() + k * 1.6)
                val far = 6 + 13 * sin(PI * k)
                // They are there in the middle of it, and few at both ends.
                if ((i * 7 % WHIRLS) / WHIRLS.toFloat() > sin(PI * k) * 1.3) continue
                box(x + (cos(way) * far).roundToInt(), y - 3 - i * 5 % 27 + (sin(way) * 4).roundToInt(), 3, 2, colours[i % colours.size])
            }
        }
        now.dust?.let { ms -> for (d in listOf(-1, 1)) for (i in 0 until 3) box(x + d * (10 + i * 3 + (ms / 70).toInt()) - if (d < 0) 1 else 0, y - 1 - i, 2, 1, DUST, 1 - ms / GardenGame.DUST_MS.toFloat()) }
        now.hearts?.let { hearts(this@PlayAir, x, y, it) }
    }
}
private const val WHIRLS = 26
