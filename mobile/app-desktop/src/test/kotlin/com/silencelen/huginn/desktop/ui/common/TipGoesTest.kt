package com.silencelen.huginn.desktop.ui.common

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/** A tip goes with the pointer, also where the window goes from under it. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class TipGoesTest {
    private class Info : WindowInfo { override var isWindowFocused by mutableStateOf(true) }

    private fun SkikoComposeUiTest.pointer(type: PointerEventType, at: Offset) { runOnUiThread { scene.sendPointerEvent(type, at) }; mainClock.advanceTimeBy(1_000) }
    private fun SkikoComposeUiTest.tips() = onAllNodesWithText("Chats, and how many").fetchSemanticsNodes().size

    @Test
    fun `a window that is put away under the pointer comes back without the tip`() = runSkikoComposeUiTest {
        val window = Info()
        setContent { CompositionLocalProvider(LocalWindowInfo provides window) { Box(Modifier.padding(20.dp)) { Tip("Chats, and how many") { Box(Modifier.size(60.dp)) } } } }
        pointer(PointerEventType.Enter, Offset(40f, 40f))
        pointer(PointerEventType.Move, Offset(41f, 40f))
        assertEquals(1, tips(), "it shows")
        runOnUiThread { window.isWindowFocused = false }
        mainClock.advanceTimeBy(500)
        assertEquals(0, tips(), "it stays over a window that is not looked at")
        runOnUiThread { window.isWindowFocused = true }
        mainClock.advanceTimeBy(500)
        assertEquals(0, tips(), "it is back without a pointer")
        pointer(PointerEventType.Move, Offset(44f, 40f))
        pointer(PointerEventType.Move, Offset(45f, 41f))
        assertEquals(1, tips(), "the pointer is there again")
    }

    @Test
    fun `over a window in the background a tip shows as ever`() = runSkikoComposeUiTest {
        val window = Info().apply { isWindowFocused = false }
        setContent { CompositionLocalProvider(LocalWindowInfo provides window) { Box(Modifier.padding(20.dp)) { Tip("Chats, and how many") { Box(Modifier.size(60.dp)) } } } }
        pointer(PointerEventType.Enter, Offset(40f, 40f))
        pointer(PointerEventType.Move, Offset(41f, 40f))
        assertEquals(1, tips())
    }
}
