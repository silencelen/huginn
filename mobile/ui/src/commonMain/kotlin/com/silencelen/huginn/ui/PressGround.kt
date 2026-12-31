package com.silencelen.huginn.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val systemClock: () -> Long = ::pressNow

/** The clock presses are judged by ([PressGuard]), in ms. A test brings its own. */
val LocalPressClock = staticCompositionLocalOf { systemClock }

/** How far the cards around this one were scrolled: what somebody moves with their own finger is not somewhere else for them. */
internal val LocalCardScroll = compositionLocalOf<ScrollState?> { null }

/**
 * What everything on a card that can be pressed stands on. It lets no press through to any of it that was made before the card had been
 * on the screen for a moment ([PressGuard]): not to what a card gets one day, either, since no button has to ask for it.
 *
 * - A touch or a click counts by the time it was made, when it came down, for each finger. Kept from it is only the coming down, so
 *   that one can still scroll. One that was down as what is asked became new does nothing as it goes up, however long it was held.
 * - A key counts by the time it went down. One that went down somewhere else, or before the card was new, does nothing here as it goes up.
 * - A click by a screen reader says no time. It counts by its place in the queue: after the timer that runs from the drawing of the card.
 *   That is for the answers alone, which all go through [answers].
 *
 * Two things make a card new: another question on it ([shows]), and, for a finger, another place ([moved]).
 */
@Stable
internal class PressGround(private var clock: () -> Long) {
    private inner class Stand {
        val guard = PressGuard()
        var ripe = false
        var timer: Job? = null

        fun renew() { guard.renew(); ripe = false; timer?.cancel(); node?.invalidateDraw() }

        fun drawn() {
            if (!guard.waits) return
            guard.drawn(clock())
            timer = node?.coroutineScope?.launch { delay(PressGuard.SETTLE_MS); ripe = true }
        }

        /** ⚠ One that was made in good time shows that the moment is over: its answer may not wait for a timer that a late thread has not come to. */
        fun takes(stamp: Long): Boolean =
            (guard.takes(PressGuard.madeAt(stamp, clock())) || pressesInTurn && ripe && clock === systemClock).also { if (it) ripe = true }
    }

    private val question = Stand()
    private val place = Stand()
    private var part: Any? = null
    internal var node: PressGroundNode? = null
    private val held = mutableSetOf<Key>()
    private val refused = mutableSetOf<Key>()
    private val fingers = mutableSetOf<PointerId>()
    private val stale = mutableSetOf<PointerId>()

    fun reads(clock: () -> Long) { this.clock = clock }

    /** The card shows [part] of what it asks from now on: another one is another question. */
    fun shows(part: Any?) {
        if (part == this.part) return
        this.part = part
        renew()
    }

    /** All of it is new. */
    fun renew() {
        question.renew()
        place.renew()
        refused += held
        held.clear()
        stale += fingers
        fingers.clear()
    }

    /** The same card, but what is on it is somewhere else now. */
    fun moved() = place.renew()

    fun drawn() { question.drawn(); place.drawn() }

    fun takesTouch(stamp: Long): Boolean = question.takes(stamp) && place.takes(stamp)

    /** Whether what the finger of [change] does goes no further. */
    fun keeps(change: PointerInputChange): Boolean = when {
        change.changedToDownIgnoreConsumed() -> { stale -= change.id; !takesTouch(change.uptimeMillis).also { if (it) fingers += change.id } }
        change.changedToUpIgnoreConsumed() -> { fingers -= change.id; stale.remove(change.id) }
        else -> false
    }

    /** The system has taken all fingers for itself. */
    fun lost() { fingers.clear(); stale.clear() }

    /** Whether the key of [event] goes no further. */
    fun keeps(event: KeyEvent): Boolean {
        val key = event.key
        if (key !in PRESSING) return false
        return when (event.type) {
            KeyEventType.KeyDown -> when {
                key in held -> false
                key !in refused && question.takes(keyMadeAt(event)) -> { held += key; false }
                else -> { refused += key; true }
            }
            KeyEventType.KeyUp -> { refused -= key; !held.remove(key) }
            else -> false
        }
    }

    /** [then], for a press that can have been meant for what is on the card now. */
    fun <T> answers(then: (T) -> Unit): (T) -> Unit = { if (if (clock === systemClock) question.ripe else question.guard.takes(clock())) then(it) }

    /** The same for a [then] that is given nothing. */
    fun answer(then: () -> Unit) = answers<Unit> { then() }(Unit)

    private companion object { val PRESSING = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter) }
}

/** A card on a [PressGround] of its own. Another [question] is another card: nothing of the one before stays, no finger that is down on it either. */
@Composable
internal fun Grounded(question: Any?, part: Any? = null, card: @Composable (PressGround) -> Unit) = key(question) {
    val clock = LocalPressClock.current
    val ground = remember { PressGround(clock) }
    ground.reads(clock)
    ground.shows(part)
    card(ground)
}

internal fun Modifier.pressGround(ground: PressGround): Modifier = this then PressGroundElement(ground)

private data class PressGroundElement(val ground: PressGround) : ModifierNodeElement<PressGroundNode>() {
    override fun create() = PressGroundNode(ground)
    override fun update(node: PressGroundNode) { if (node.ground !== ground) { node.leave(); node.ground = ground; node.enter() } }
}

internal class PressGroundNode(var ground: PressGround) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode,
    PointerInputModifierNode, KeyInputModifierNode, CompositionLocalConsumerModifierNode {
    private var at: Rect? = null

    fun enter() { ground.node = this; at = null; ground.renew() }
    fun leave() { if (ground.node === this) ground.node = null; ground.renew() }

    override fun onAttach() {
        enter()
        if (newWhenBack) coroutineScope.launch {
            val window = currentValueOf(LocalWindowInfo)
            snapshotFlow { window.isWindowFocused }.drop(1).collect { if (it) ground.renew() }
        }
    }

    override fun onDetach() = leave()

    override fun ContentDrawScope.draw() {
        drawContent()
        ground.drawn()
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val scrolled = currentValueOf(LocalCardScroll)?.value ?: 0
        val from = coordinates.positionInWindow()
        val now = Rect(from.x, from.y + scrolled, from.x + coordinates.size.width, from.y + scrolled + coordinates.size.height)
        val far = with(requireDensity()) { 4.dp.toPx() }
        val was = at
        if (was != null && abs(was.left - now.left) < far && abs(was.top - now.top) < far && abs(was.right - now.right) < far && abs(was.bottom - now.bottom) < far) return
        at = now
        ground.moved()
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Initial) return
        for (c in pointerEvent.changes) if (ground.keeps(c)) c.consume()
    }

    override fun onCancelPointerInput() = ground.lost()
    override fun onPreKeyEvent(event: KeyEvent): Boolean = ground.keeps(event)
    override fun onKeyEvent(event: KeyEvent): Boolean = false
}
