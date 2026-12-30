package com.silencelen.huginn.ui.system

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

/*
 * WHERE THE KEYBOARD IS. Whatever can be pressed shows it by one thin line round itself, the same everywhere, once a key has led there.
 * A click shows nothing: whoever clicks knows where they are.
 *
 * It is on the control and not over the window, so it goes along with it: through a list that scrolls, in a dialog, in a menu.
 * The buttons of this package have it by themselves ([Button] and the others in Pressables.kt). What is pressed by a `clickable` of
 * its own says [focusMark] before that.
 */

private val LINE = 1.5.dp

/** A target of less than this is made as large as this by Material, with nothing drawn in what is added. */
private val TOUCH = 48.dp

/** The keys that lead somewhere or press something. Any other says nothing of where somebody is. */
private val LEADS = setOf(
    Key.Tab, Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.MoveHome, Key.MoveEnd, Key.PageUp, Key.PageDown,
    Key.Enter, Key.NumPadEnter, Key.Spacebar,
)

private val PRESSES = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/**
 * The line that shows that the keyboard is here. It belongs BEFORE the `clickable` (or the button's own modifier) it is about.
 *
 * @param inset so far inside its edge. Where the control itself is of the line's colour, that keeps the two apart
 *   Less than nothing is outside it: round words that have no room of their own about them
 * @param drawn how large the control is drawn where Material makes its target larger: the line goes round what is seen
 */
@Composable
fun Modifier.focusMark(
    shape: Shape = RoundedCornerShape(Scale.radiusChip),
    color: Color = MaterialTheme.colorScheme.primary,
    inset: Dp = 0.dp,
    drawn: DpSize = DpSize.Unspecified,
): Modifier = this then FocusMarkElement(shape, color, inset, drawn)

@Composable
internal fun Modifier.roundMark(drawn: Dp = 40.dp): Modifier = focusMark(CircleShape, drawn = DpSize(drawn, drawn))

private data class FocusMarkElement(val shape: Shape, val color: Color, val inset: Dp, val drawn: DpSize) : ModifierNodeElement<FocusMarkNode>() {
    override fun create() = FocusMarkNode(shape, color, inset, drawn)
    override fun update(node: FocusMarkNode) {
        node.shape = shape; node.color = color; node.inset = inset; node.drawn = drawn
        node.invalidateDraw()
    }
    override fun InspectorInfo.inspectableProperties() { name = "focusMark" }
}

private class FocusMarkNode(var shape: Shape, var color: Color, var inset: Dp, var drawn: DpSize) :
    Modifier.Node(), DrawModifierNode, FocusEventModifierNode, PointerInputModifierNode, KeyInputModifierNode {

    private var here = false

    /** A press brought it here. It is over with the next key. */
    private var pressed = false

    /** The keys that went down here. One that went down elsewhere and comes up here presses nothing. */
    private val down = HashSet<Key>()

    private fun change(here: Boolean = this.here, pressed: Boolean = this.pressed) {
        val was = this.here && !this.pressed
        this.here = here; this.pressed = pressed
        if (was != (here && !pressed) && isAttached) invalidateDraw()
    }

    override fun onFocusEvent(focusState: FocusState) =
        change(here = focusState.isFocused.also { if (!it) down.clear() }, pressed = pressed && (focusState.isFocused || !here))

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass == PointerEventPass.Initial && pointerEvent.type == PointerEventType.Press) change(pressed = true)
        // Pressed and drawn away again: it has not come here by that.
        if (pass == PointerEventPass.Final && pointerEvent.type == PointerEventType.Release && !here) change(pressed = false)
    }
    override fun onCancelPointerInput() { if (!here) change(pressed = false) }
    override fun sharePointerInputWithSiblings() = true

    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        if (event.type == KeyEventType.KeyDown && event.key in LEADS) change(pressed = false)
        // ⚠ Compose presses a button by the way UP alone. The dialog that has just closed had the way down, and so had a message.
        if (event.key !in PRESSES) return false
        if (event.type == KeyEventType.KeyDown) down += event.key
        return event.type == KeyEventType.KeyUp && !down.remove(event.key)
    }
    override fun onKeyEvent(event: KeyEvent) = false

    override fun ContentDrawScope.draw() {
        drawContent()
        if (!here || pressed) return
        val line = LINE.toPx()
        val seen = if (drawn == DpSize.Unspecified) size else Size(seen(size.width, drawn.width.toPx(), TOUCH.toPx()), seen(size.height, drawn.height.toPx(), TOUCH.toPx()))
        val off = inset.toPx() + line / 2
        val round = Size(seen.width - 2 * off, seen.height - 2 * off)
        if (round.width <= 0f || round.height <= 0f) return
        translate((size.width - round.width) / 2, (size.height - round.height) / 2) {
            drawOutline(shape.createOutline(round, layoutDirection, this), color, style = Stroke(line))
        }
    }

    private fun seen(all: Float, drawn: Float, touch: Float) = if (all > drawn && all <= touch + 0.5f) drawn else all
}
