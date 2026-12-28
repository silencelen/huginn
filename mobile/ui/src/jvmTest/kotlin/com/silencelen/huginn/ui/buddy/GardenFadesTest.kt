package com.silencelen.huginn.ui.buddy

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.PlatformContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What fades from the half of an unfolded phone, with what somebody has opened there under it. */
@OptIn(ExperimentalTestApi::class)
class GardenFadesTest {
    private var there by mutableStateOf(true)
    private val got = mutableListOf<String>()
    private val under = FocusRequester()
    private val over = FocusRequester()
    private var made = 0

    @OptIn(InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
    @BeforeTest
    fun atTheKeyboard() { PlatformContext.Empty.inputModeManager.requestInputMode(InputMode.Keyboard) }

    /** All that somebody does to it reaches it, under the name of [who]. As in the garden there is a keyboard for it only where somebody uses one. */
    @Composable
    private fun Modifier.takes(who: String, colour: Color, keys: FocusRequester, input: InputModeManager = LocalInputModeManager.current) = fillMaxSize().testTag(who).background(colour)
        .onKeyEvent { if (it.type == KeyEventType.KeyDown) got += "key $who"; true }.focusRequester(keys).focusProperties { canFocus = input.inputMode != InputMode.Touch }.focusable()
        .pointerInput(Unit) { awaitPointerEventScope { while (true) if (awaitPointerEvent().type == PointerEventType.Scroll) got += "wheel $who" } }
        .pressable(who, remember { MutableInteractionSource() }) { got += "press $who" }

    private fun shows(test: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.size(300.dp)) {
                Box(Modifier.takes("chat", Color.Blue, under))
                FadesAway(there, 260, Modifier.fillMaxSize()) { remember { made++ }; Box(Modifier.takes("garden", Color.Red, over)) }
            }
        }
        pass(400)
        test()
    }
    private fun ComposeUiTest.pass(ms: Long) { val end = mainClock.currentTime + ms; while (mainClock.currentTime < end) mainClock.advanceTimeByFrame() }
    private val at = Offset(150f, 150f)
    private fun ComposeUiTest.heard(what: ComposeUiTest.() -> Unit): List<String> { got.clear(); what(); waitForIdle(); return got.distinct() }
    private fun ComposeUiTest.press() = heard { onRoot().performTouchInput { click(at) } }
    private fun ComposeUiTest.wheel() = heard { onRoot().performMouseInput { moveTo(at); scroll(1f) } }
    private fun ComposeUiTest.key() = heard { onRoot().performKeyInput { pressKey(Key.DirectionDown) } }
    /** What a finger there has read out, by what a press on it does. */
    private fun ComposeUiTest.read() = onAllNodes(SemanticsMatcher("it is there") { it.boundsInRoot.contains(at) && it.config.getOrNull(SemanticsActions.OnClick) != null }).fetchSemanticsNodes().map { it.config[SemanticsActions.OnClick].label }
    private fun ComposeUiTest.red() = onRoot().captureToImage().toPixelMap()[150, 150].red

    @Test
    fun `from its first moment on whatever is under it is what is pressed, and it is seen to the end`() = shows {
        assertEquals(listOf("press garden"), press())
        assertEquals(listOf("wheel garden"), wheel())
        assertEquals(listOf("chat", "garden"), read())
        assertTrue(red() > 0.99f)
        there = false
        pass(1)
        assertEquals(listOf("press chat"), press())
        assertEquals(listOf("wheel chat"), wheel())
        assertEquals(listOf("chat"), read())
        pass(80)
        assertTrue(red() in 0.2f..0.95f, "${red()}")
        assertEquals(listOf("press chat"), press())
        assertEquals(listOf("wheel chat"), wheel())
        // They have thought better of it: it is the same one still.
        there = true
        pass(1)
        assertEquals(listOf("press garden"), press())
        pass(600)
        assertTrue(red() > 0.99f, "${red()}")
        assertEquals(1, made)
        there = false
        pass(400)
        assertEquals(0f, red())
        assertEquals(listOf("press chat"), press())
    }

    @Test
    fun `as it goes it gives the keyboard back, and does not take it again`() = shows {
        runOnUiThread { over.requestFocus() }
        assertEquals(listOf("key garden"), key())
        there = false
        pass(1)
        assertEquals(listOf(), key())
        runOnUiThread { under.requestFocus() }
        assertEquals(listOf("key chat"), key())
        runOnUiThread { over.requestFocus() }
        assertEquals(listOf("key chat"), key())
        // Where somebody writes meanwhile it is not taken from them either.
        there = true
        pass(400)
        there = false
        pass(1)
        assertEquals(listOf("key chat"), key())
    }
}
