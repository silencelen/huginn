package com.silencelen.huginn.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.settings.SetupFlow
import com.silencelen.huginn.settings.SetupState
import com.silencelen.huginn.settings.SetupStep
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Setup under the hands: Enter in a field, and where the buttons are when the step under them changes. */
@OptIn(ExperimentalTestApi::class)
class SetupHandsTest {
    @Test
    fun `Enter in a field does what the step's button does`() = runComposeUiTest {
        var entered = 0
        var value by mutableStateOf("192.0.2.7")
        setContent { HuginnTheme(darkTheme = true) { SettingsFieldRow(id = "a", title = "Address", value = value, onValueChange = { value = it }, onEnter = { entered++ }) } }
        onNode(hasSetTextAction()).performClick()
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(1, entered)
        assertEquals("192.0.2.7", value)
    }

    @Test
    fun `Close setup stays where it is, away from the step's own buttons`() = runComposeUiTest {
        val asked = SetupState(current = SetupStep.DEVICE)
        var state by mutableStateOf(asked)
        setContent {
            HuginnTheme(darkTheme = true) {
                Box(Modifier.requiredSize(1200.dp, 700.dp)) {
                    SetupScaffold(state = state, onPrimary = {}, onSkip = {}, onMoveOn = {}, onBack = {}, onClose = {}, onOpenStep = {}) { Text("step body") }
                }
            }
        }
        waitForIdle()
        val before = onNodeWithText(SetupScaffoldRules.CLOSE).getUnclippedBoundsInRoot()
        val button = onNodeWithText(SetupScaffoldRules.primaryLabel(asked)).getUnclippedBoundsInRoot()
        state = SetupFlow.pass(asked, "enrolled, waiting for work").copy(current = SetupStep.DEVICE)
        waitForIdle()
        val after = onNodeWithText(SetupScaffoldRules.CLOSE).getUnclippedBoundsInRoot()
        assertEquals(before.left, after.left)
        assertTrue(after.right < button.left, "Close setup ($after) is where the step's button was ($button)")
        // And on a wide window the column stands in the middle, not at the far left.
        val title = onNodeWithText(SetupScaffoldRules.TITLE).getUnclippedBoundsInRoot()
        val body = onNodeWithText("step body").getUnclippedBoundsInRoot()
        assertTrue(abs(title.left.value - body.left.value) < 40f, "$title $body")
        assertTrue(title.left > 100.dp, "$title")
    }
}
