package com.silencelen.huginn.ui.system

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.Test

/** Whether a field has the keyboard as its dialog comes up: at a computer always, on a phone where the dialog is nothing but that field. */
@OptIn(ExperimentalTestApi::class)
class TakesKeyboardTest {
    private class Window : WindowInfo { override var isWindowFocused by mutableStateOf(false) }

    private fun field(atHand: Boolean, onPhoneToo: Boolean, window: Window, then: androidx.compose.ui.test.ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalKeyboardAtHand provides atHand, LocalWindowInfo provides window) {
                BasicTextField("", {}, Modifier.testTag("name").takesKeyboard(onPhoneToo))
            }
        }
        then()
    }

    /** A phone gives its keyboard to the window that has the focus, and a dialog's has it a moment after it is there. */
    @Test
    fun `on a phone the field waits for its window and has the keyboard then`() {
        val window = Window()
        field(atHand = false, onPhoneToo = true, window) {
            waitForIdle(); onNodeWithTag("name").assertIsNotFocused()
            window.isWindowFocused = true
            waitForIdle(); onNodeWithTag("name").assertIsFocused()
        }
    }

    @Test
    fun `any other field on a phone leaves the screen free`() = field(atHand = false, onPhoneToo = false, Window().apply { isWindowFocused = true }) { waitForIdle(); onNodeWithTag("name").assertIsNotFocused() }

    @Test
    fun `at a computer it is as it was`() {
        for (too in listOf(false, true)) field(atHand = true, onPhoneToo = too, Window()) { waitForIdle(); onNodeWithTag("name").assertIsFocused() }
    }
}
