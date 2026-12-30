package com.silencelen.huginn.desktop.look

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.Popup
import com.silencelen.huginn.ui.theme.DarkGround
import com.silencelen.huginn.ui.theme.DarkLook
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.PaperLook
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** What a change of the theme or of the text size reaches while things are open, and what it must not take away. */
@OptIn(ExperimentalTestApi::class)
class LookKeepsTest {
    private var dark by mutableStateOf(true)
    private var scale by mutableStateOf(1f)

    @Test
    fun `an open menu, dialog and tip follow at once`() = runComposeUiTest {
        val seen = mutableMapOf<String, Pair<Color, Float>>()
        @androidx.compose.runtime.Composable fun see(name: String) {
            val at = MaterialTheme.colorScheme.background to LocalDensity.current.fontScale
            SideEffect { seen[name] = at }
        }
        setContent {
            HuginnTheme(darkTheme = dark, light = PaperLook, textScale = scale) {
                see("page")
                DropdownMenu(expanded = true, onDismissRequest = {}) { see("menu") }
                AlertDialog(onDismissRequest = {}, confirmButton = {}, text = { see("dialog") })
                Popup { see("tip") }
                DarkGround { see("terminal") }
            }
        }
        val open = listOf("page", "menu", "dialog", "tip")
        waitForIdle()
        assertEquals(open.associateWith { DarkLook.scheme.background to 1f }, seen - "terminal")
        dark = false; scale = 1.5f; waitForIdle()
        assertEquals(open.associateWith { PaperLook.scheme.background to 1.5f }, seen - "terminal")
        assertEquals(DarkLook.scheme.background to 1.5f, seen["terminal"])
        dark = true; scale = .85f; waitForIdle()
        assertEquals(open.associateWith { DarkLook.scheme.background to .85f }, seen - "terminal")
    }

    /** Android's own makes large text larger by less than small text; one made from its two numbers does not. */
    @Test
    fun `where nobody has chosen a size the machine's own scale is left as it is`() = runComposeUiTest {
        val own = object : Density by Density(2f, 1.3f) {}
        var seen: Density? = null
        setContent { CompositionLocalProvider(LocalDensity provides own) { HuginnTheme(darkTheme = dark) { seen = LocalDensity.current } } }
        waitForIdle()
        assertSame(own, seen)
    }

    @Test
    fun `on a second screen of another scale the letters are as large as there`() = runComposeUiTest {
        var screen by mutableStateOf(Density(1f))
        var seen: Density? = null
        setContent { CompositionLocalProvider(LocalDensity provides screen) { HuginnTheme(darkTheme = dark, textScale = 1.5f) { seen = LocalDensity.current } } }
        waitForIdle()
        assertEquals(1f to 1.5f, seen!!.density to seen!!.fontScale)
        screen = Density(2f, 1.1f)
        waitForIdle()
        assertEquals(2f to 1.1f * 1.5f, seen!!.density to seen!!.fontScale)
    }

    @Test
    fun `what somebody is writing is still there`() = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = dark, light = PaperLook, textScale = scale) { BasicTextField(rememberTextFieldState(), Modifier.testTag("field")) }
        }
        onNodeWithTag("field").performTextInput("half a mess")
        for ((d, s) in listOf(false to 1f, false to 1.05f, true to 1.5f, true to 1f)) {
            dark = d; scale = s; waitForIdle()
            onNodeWithTag("field").assertTextEquals("half a mess")
        }
        onNodeWithTag("field").performTextInput("age")
        onNodeWithTag("field").assertTextEquals("half a message")
    }
}
