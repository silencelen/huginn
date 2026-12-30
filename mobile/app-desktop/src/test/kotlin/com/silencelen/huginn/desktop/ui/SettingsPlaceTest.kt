package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import com.silencelen.huginn.desktop.ui.settings.SettingsPaneState
import com.silencelen.huginn.settings.SettingsCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every page of the settings stays where somebody left it. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class SettingsPlaceTest {
    private fun WindowRig.top(words: String) = test.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().first().positionInRoot.y
    private fun WindowRig.there(words: String) = test.onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun WindowRig.wheel(by: Float) { test.runOnUiThread { test.scene.sendPointerEvent(PointerEventType.Scroll, Offset(300f, 150f), scrollDelta = Offset(0f, by)) }; frames(40) }

    @Test
    fun `a look at another page or at a conversation does not lose the place`() {
        val state = SettingsPaneState("appearance") {}
        var open by mutableStateOf(true)
        inWindow(Size(700f, 260f), content = { store -> if (open) SettingsView(store, state) }) {
            val title = "Appearance & behaviour"
            val other = SettingsCatalog.category("host")!!.title
            until("the page") { there(title) }
            val from = top(title)
            wheel(4f)
            val down = top(title)
            assertTrue(down < from - 30f, "it does not scroll here: $from, then $down")
            test.runOnUiThread { state.open("host") }
            frames(40)
            assertEquals(from, top(other), "another page begins at its top")
            test.runOnUiThread { state.open("appearance") }
            frames(40)
            assertEquals(down, top(title), "back from another page")
            test.runOnUiThread { open = false }
            frames(10)
            test.runOnUiThread { open = true }
            frames(40)
            assertEquals(down, top(title), "back from a conversation")
        }
    }
}
