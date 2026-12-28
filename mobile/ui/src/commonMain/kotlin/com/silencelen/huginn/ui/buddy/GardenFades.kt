package com.silencelen.huginn.ui.buddy

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager

/**
 * [content] over something else while it is [there], and it fades in [ms] as it comes and as it goes. From the moment it goes it is only
 * seen any more: a finger, a wheel and a reader find what is under it, and the keyboard is given back.
 */
@Composable
fun FadesAway(there: Boolean, ms: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shows = remember { MutableTransitionState(false) }
    shows.targetState = there
    val focus = LocalFocusManager.current
    val has = remember { booleanArrayOf(false) }
    LaunchedEffect(there) { if (!there && has[0]) focus.clearFocus(force = true) }
    val input = LocalInputModeManager.current
    val here = rememberUpdatedState(there)
    val keys = remember(input) { KeysWhile(here, input) }
    AnimatedVisibility(shows, modifier.onFocusChanged { has[0] = it.hasFocus }.then(if (there) Modifier else OnlySeen), enter = fadeIn(tween(ms)), exit = fadeOut(tween(ms))) {
        CompositionLocalProvider(LocalInputModeManager provides keys, content = content)
    }
}

/** While something is not [here] any more no key is for it, whatever [real] says: then nothing in it that can be pressed can have the keyboard, nor asks for it. */
private class KeysWhile(here: State<Boolean>, private val real: InputModeManager) : InputModeManager {
    private val here by here
    override val inputMode by derivedStateOf { if (this.here) real.inputMode else InputMode.Touch }
    @OptIn(ExperimentalComposeUiApi::class)
    override fun requestInputMode(inputMode: InputMode) = here && real.requestInputMode(inputMode)
}

/**
 * ⚠ IT LIES FAR AWAY, AND IS DRAWN WHERE IT WAS. What takes a press and leaves it to others as well would still have taken it, and whatever is under it
 * does nothing with one that somebody has taken.
 */
private val OnlySeen = Modifier
    .drawWithContent { translate(top = -AWAY) { this@drawWithContent.drawContent() } }
    .layout { all, room -> all.measure(room).let { layout(it.width, it.height) { it.place(0, AWAY.toInt()) } } }

private const val AWAY = 100_000f
