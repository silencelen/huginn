package com.silencelen.huginn.ui.buddy

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp

/**
 * The last press while something stood over what lies here: when that was, where in the window, and what it was that stood there. The second click of
 * two at once goes to whatever comes to light where the first one was, and nobody has seen that yet: for so long nothing there hears one.
 */
class LastPress {
    internal var at = -10_000L
    internal var on: Any? = null
    internal var where = Offset.Zero

    /** What lies here now has come up with the press [last] has heard of. */
    fun follows(last: LastPress) { at = last.at; on = last.on; where = last.where }
}

/** Two clicks at once are no further from each other. */
private val AT_ONCE = 32.dp

/**
 * For all that something can stand over, with that in it.
 *
 * @param over what stands there now. Null: nothing. As long as that is the same one can press there as fast as one likes.
 */
internal fun Modifier.onceOver(last: LastPress, over: () -> Any?): Modifier = composed {
    val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
    onGloballyPositioned { here[0] = it }.pointerInput(last) {
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.changedToDown() } ?: continue
                val (now, where) = over() to (here[0]?.takeIf { it.isAttached }?.localToRoot(down.position) ?: down.position)
                val twice = last.on != null && last.on != now && down.uptimeMillis - last.at < viewConfiguration.doubleTapTimeoutMillis && (where - last.where).getDistance() < AT_ONCE.toPx()
                last.at = down.uptimeMillis
                last.where = where
                if (!twice) { last.on = now; continue }
                down.consume()
                do { val event = awaitPointerEvent(PointerEventPass.Initial); event.changes.forEach { it.consume() } } while (event.changes.any { it.pressed })
            }
        }
    }
}
