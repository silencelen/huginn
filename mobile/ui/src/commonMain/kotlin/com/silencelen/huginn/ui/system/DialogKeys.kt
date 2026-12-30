package com.silencelen.huginn.ui.system

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** Whether there is a keyboard to type with at once, as at a computer. On a phone a field that takes it by itself covers half the screen. */
val LocalKeyboardAtHand = staticCompositionLocalOf { false }

/** What is typed between the click that opens a dialog and the dialog's field. Null on a phone, where nobody types into nothing. */
interface TypesAhead {
    /** Said by what is pressed, there and then: something with a field that [takesKeyboard] comes up now. */
    fun opens()

    /** Said by that field: it has the keyboard. */
    fun arrives()

    /** Said when [held] has done its work before it came up again: whether [e], the key that came next, is for what that began. */
    fun goesOn(e: KeyEvent, held: Key): Boolean
}
val LocalTypesAhead = staticCompositionLocalOf<TypesAhead?> { null }

/** The field to begin with: it has the keyboard as soon as it is there. One in a dialog. Nothing on a phone. */
@Composable
fun Modifier.takesKeyboard(): Modifier {
    if (!LocalKeyboardAtHand.current) return this
    val here = remember { FocusRequester() }
    val ahead = LocalTypesAhead.current
    LaunchedEffect(here) {
        runCatching { here.requestFocus() }
        // Drawn once with the keyboard, it takes what has been typed for it since the click.
        withFrameNanos { }
        ahead?.arrives()
    }
    return focusRequester(here)
}

/** Escape in this closes it, and nothing round it: whatever is there hears neither the key going down nor its coming up. */
fun Modifier.escapeDoes(does: () -> Unit): Modifier = onPreviewKeyEvent { e ->
    val escape = e.key == Key.Escape && !e.isShiftPressed && !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed
    if (escape && e.type == KeyEventType.KeyDown) does()
    escape
}

/** Tab in a field of several lines goes on, as from any other. It typed a tab there, and nobody got out without the mouse. */
@Composable
fun Modifier.tabGoesOn(): Modifier {
    val focus = LocalFocusManager.current
    return onPreviewKeyEvent { e ->
        val tab = e.key == Key.Tab && !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed
        if (tab && e.type == KeyEventType.KeyDown) focus.moveFocus(if (e.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
        tab
    }
}

/**
 * Enter in a field of one line does what the main button does. [does] looks for itself whether that can be done, at what the fields hold by
 * then: the button knows only what they held when the window was drawn last.
 *
 * ⚠ It is done as the key comes UP. A dialog that closes on the way down leaves the way up to whatever has the keyboard behind it, and a
 * button there takes that for a press: "New" opened its dialog again by the very Enter that had finished it.
 *
 * Or as the next key goes down, for fast fingers do not wait: the first letters of the message were in the name of the session.
 */
@Composable
fun Modifier.enterDoes(does: () -> Unit): Modifier {
    val now by rememberUpdatedState(does)
    val down = remember { booleanArrayOf(false) }
    val ahead = LocalTypesAhead.current
    return onPreviewKeyEvent { e ->
        val enter = (e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isShiftPressed && !e.isCtrlPressed && !e.isAltPressed && !e.isMetaPressed
        if (enter && e.type == KeyEventType.KeyDown) down[0] = true
        else if (enter && e.type == KeyEventType.KeyUp && down[0]) { down[0] = false; now() }
        else if (e.type == KeyEventType.KeyDown && down[0]) { down[0] = false; now(); return@onPreviewKeyEvent ahead?.goesOn(e, Key.Enter) == true }
        enter
    }
}
