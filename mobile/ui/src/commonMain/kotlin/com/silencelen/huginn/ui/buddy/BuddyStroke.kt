package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

/*
 * A finger that strokes the buddy: it is glad for as long as that goes on, and purrs in the hand of whoever does it.
 */

/** What is felt of its purr, on a device that somebody has in the hand. */
interface BuddyPurr {
    /** It purrs from now on, until it [ends]. */
    fun begins()
    fun ends()
}

/** Null: nothing is to be felt here. */
val LocalBuddyPurr = staticCompositionLocalOf<BuddyPurr?> { null }

/**
 * A finger that only goes over the buddy, on its way to somewhere: what there is behind it goes along [by] so much, until that [ends] as
 * fast as the finger was. [late] it does so as well for one that has stroked it first.
 */
internal class Passing(val late: Boolean, val by: (Offset) -> Unit, val ends: (Velocity) -> Unit)

/** Whoever is off somebody again, or lifted, in less than this from when they set off on them was on the way to somewhere else: that is no stroke. */
internal const val SWIFT_MS = 250L

/** So long at least each answer takes, also where nothing moves and it is over at once: it is heard all the same. */
private const val ANSWERS_MS = 1_000L

/** So far beside it a finger is on it still, and so far once it goes to and fro there. */
private val BESIDE = 12.dp
private val WIDELY = 40.dp

private enum class Finger { LIES, GOES, STROKES, PASSES }

/**
 * Whoever strokes this with a finger has it purr: [onStroke] is asked for as that begins, and again each time the answer to the last
 * one is [over]. A finger that is quickly over it, or lifted at once, only [passes], and one that goes on past it without
 * ever having turned round does so from there. Whoever turns round before they have gone further than it is large strokes it. If something goes
 * along with them by then, that is so once they have come half the way back, for they may only have gone a little too far; and with a sheet
 * that is on its way down or up they go on until they let go of it.
 *
 * @param rests also one that only lies on it strokes it, after a moment. False: something else comes of that here
 * @param onHold from when until when somebody strokes it: it is not to walk away from under their hand
 * @param onLaid that one is lifted where it was: it has been a press as well, on somebody who is petted already
 */
@Composable
internal fun Modifier.strokable(on: Any, passes: Passing, rests: Boolean, over: () -> Boolean, onHold: (Boolean) -> Unit = {}, onLaid: () -> Unit = {}, onStroke: () -> Unit): Modifier {
    val purr = LocalBuddyPurr.current
    val stroke by rememberUpdatedState(onStroke)
    val answered by rememberUpdatedState(over)
    val hold by rememberUpdatedState(onHold)
    val laid by rememberUpdatedState(onLaid)
    val passing by rememberUpdatedState(passes)
    var strokes by remember(on) { mutableStateOf(false) }
    if (strokes) {
        DisposableEffect(purr) { purr?.begins(); onDispose { purr?.ends() } }
        DisposableEffect(Unit) { hold(true); onDispose { hold(false) } }
        LaunchedEffect(Unit) { while (true) { snapshotFlow { answered() }.first { it }; stroke(); delay(ANSWERS_MS) } }
    }
    return pointerInput(on, rests) {
        fun isOn(at: Offset, turned: Boolean): Boolean { val beside = (if (turned) WIDELY else BESIDE).toPx(); return Rect(-beside, -beside, size.width + beside, size.height + beside).contains(at) }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (down.type == PointerType.Mouse) return@awaitEachGesture
            var finger = Finger.LIES
            // How far it has come from where it was put down, and how far that was at the most, the way it set off. What it is on can move meanwhile.
            var gone = Offset.Zero
            var way = Offset.Zero
            var most = 0f
            var sideways = true
            var turned = false
            val speed = VelocityTracker().apply { addPosition(down.uptimeMillis, gone) }
            var since = 0L
            // When that was. Null: it lies where it was put down.
            var off: Long? = null
            var lifted = false
            try {
                while (true) {
                    val waits = when (finger) { Finger.LIES -> if (rests) viewConfiguration.longPressTimeoutMillis else null; Finger.GOES -> SWIFT_MS; else -> null }
                    val event = if (waits == null) awaitPointerEvent() else withTimeoutOrNull((waits - (since - (off ?: 0))).coerceAtLeast(1)) { awaitPointerEvent() }
                    if (event == null) { finger = Finger.STROKES; strokes = true; continue }
                    val it = event.changes.firstOrNull { it.id == down.id } ?: break
                    // Somebody else has it, or there is a second one: that is for coming closer.
                    if (it.isConsumed || event.changes.count { it.pressed } > 1) break
                    val by = it.positionChange()
                    lifted = it.changedToUp()
                    gone += by
                    since = it.uptimeMillis - down.uptimeMillis
                    speed.addPosition(it.uptimeMillis, gone)
                    if (off == null) {
                        // By then it has it in the hand, where it can be lifted.
                        if (lifted && finger == Finger.STROKES) { it.consume(); laid() }
                        if (lifted || !rests && since >= viewConfiguration.longPressTimeoutMillis) break
                        val far = gone.getDistance()
                        if (far <= viewConfiguration.touchSlop) continue
                        if (finger == Finger.LIES) finger = Finger.GOES
                        off = since
                        way = gone / far
                        sideways = abs(gone.x) >= abs(gone.y)
                    }
                    val far = gone.x * way.x + gone.y * way.y
                    most = maxOf(most, far)
                    if (most - far > viewConfiguration.touchSlop && most <= maxOf(size.width, size.height)) turned = true
                    val isOn = isOn(it.position, turned)
                    when {
                        finger == Finger.PASSES -> if (turned && isOn && !lifted && (if (passing.late) far <= most / 2 else sideways)) { finger = Finger.STROKES; passing.ends(Velocity.Zero) } else passing.by(by.along(sideways))
                        turned -> finger = Finger.STROKES
                        // As with any other finger, the first of its way was only to see where it goes.
                        finger == Finger.GOES && (lifted || !isOn) -> { finger = Finger.PASSES; passing.by((gone - way * viewConfiguration.touchSlop).along(sideways)) }
                        !isOn && passing.late -> { finger = Finger.PASSES; passing.by(by.along(sideways)) }
                        since - off >= SWIFT_MS -> finger = Finger.STROKES
                    }
                    strokes = finger == Finger.STROKES && !lifted && isOn
                    it.consume()
                    if (lifted) break
                }
            } finally {
                strokes = false
                // One that has not been lifted has only stopped to count, as with a second one beside it.
                if (finger == Finger.PASSES) passing.ends(if (!lifted) Velocity.Zero else speed.calculateVelocity().let { if (sideways) Velocity(it.x, 0f) else Velocity(0f, it.y) })
            }
        }
    }
}

/** Whoever goes over it to the side goes nowhere else on the way, nor who goes up or down. */
private fun Offset.along(sideways: Boolean): Offset = if (sideways) Offset(x, 0f) else Offset(0f, y)

/** The garden goes along with such a finger as with any other, or looks up into the tree. */
internal fun GardenView.passing(scope: CoroutineScope, fling: FlingBehavior): Passing {
    var road: Channel<Float>? = null
    var speed = 0f
    return Passing(
        late = true,
        by = { by ->
            if (by.y != 0f) zooms?.looks(-by.y)
            if (by.x != 0f) (road ?: Channel<Float>(Channel.UNLIMITED).also { new ->
                road = new
                walks()
                scope.launch { scroll.scroll(MutatePriority.UserInput) { for (one in new) scrollBy(-one); with(fling) { performFling(-speed) } } }
            }).trySend(by.x)
        },
        ends = { speed = it.x; road?.close(); road = null },
    )
}

/** A sheet does so by itself, as with all that goes up and down in it. It is not to come down with a hand that has gone over somebody's back. */
internal fun NestedScrollDispatcher.passing(scope: CoroutineScope): Passing = Passing(
    late = false,
    by = { by -> dispatchPreScroll(by, NestedScrollSource.UserInput).let { dispatchPostScroll(it, by - it, NestedScrollSource.UserInput) } },
    ends = { fast -> scope.launch { dispatchPreFling(fast).let { dispatchPostFling(it, fast - it) } } },
)
