package com.silencelen.huginn.ui.settings

import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.settings.SetupFlow
import com.silencelen.huginn.settings.SetupState
import com.silencelen.huginn.settings.SetupStep
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The finish card's extra: the desktop hangs "Pair a phone" there. It is drawn
 * on the finish line only, never beside a step that is still to answer.
 */
@OptIn(ExperimentalTestApi::class)
class SetupFinishExtraTest {

    private fun finished(): SetupState {
        var s = SetupState()
        for (step in SetupFlow.STEPS) s = SetupFlow.pass(s.copy(current = step), "ok")
        return s.copy(finished = true)
    }

    private fun drawn(state: SetupState): Int {
        var n = -1
        runComposeUiTest {
            setContent {
                HuginnTheme(darkTheme = true) {
                    SetupScaffold(
                        state = state, onPrimary = {}, onSkip = {}, onMoveOn = {}, onBack = {}, onClose = {},
                        onOpenStep = {}, finishedExtra = { Text("Pair a phone") },
                    ) { Text("step body") }
                }
            }
            waitForIdle()
            n = onAllNodesWithText("Pair a phone").fetchSemanticsNodes().size
        }
        return n
    }

    @Test
    fun `the finish line draws the extra`() = assertEquals(1, drawn(finished()))

    @Test
    fun `a step still to answer does not`() = assertEquals(0, drawn(SetupState(current = SetupStep.ROUTE)))
}
