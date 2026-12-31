package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What Claude Code itself says over its question ("Claude's automatic safety check flagged this action…"): the card had the same Yes with and without it. */
@OptIn(ExperimentalTestApi::class)
class WhyItAsksCardTest {
    private val flagged = "Claude's automatic safety check flagged this action, so it hasn't run. Allow it only if you asked Claude to do this."
    private val question = SessionQuestion(id = "a", kind = "permission", toolName = "Bash", fingerprint = "fa", bound = true,
        input = buildJsonObject { put("command", JsonPrimitive("mkdir plums")) })
    private var now = 1_000_000L
    private val sent = mutableListOf<JsonObject>()

    private fun ComposeUiTest.card(low: Boolean = false, shown: () -> SessionQuestion) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                CompositionLocalProvider(LocalPressClock provides { now }) {
                    Box(Modifier.fillMaxWidth().height(600.dp), contentAlignment = if (low) Alignment.BottomStart else Alignment.TopStart) {
                        QuestionCard(question = shown(), maxHeight = 560.dp, onAnswer = { sent += it })
                    }
                }
            }
        }
        goesOn(2_000)
    }

    private fun ComposeUiTest.goesOn(ms: Long) { now += ms; mainClock.advanceTimeBy(ms); waitForIdle() }

    private fun ComposeUiTest.why() = onAllNodesWithTag("question.why", useUnmergedTree = true).fetchSemanticsNodes()

    @Test fun `it stands over the command, and only where there is one`() = runComposeUiTest {
        val shown = mutableStateOf(question.copy(note = flagged))
        card { shown.value }
        val said = why().single()
        assertEquals(flagged, said.config.getOrNull(SemanticsProperties.Text)!!.single().text)
        assertTrue(said.boundsInRoot.bottom <= onNodeWithText("mkdir plums", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top)
        // A look that finds the screen half drawn says nothing of it: what has been said once stays, for as long as it is this request.
        shown.value = question; goesOn(200); assertEquals(1, why().size)
        for (none in listOf(null, " ")) { shown.value = question.copy(id = "b$none", note = none); goesOn(200); assertEquals(0, why().size) }
    }

    /** The server reads it off the screen, a moment after it knows of the request. */
    @Test fun `a press that was made before it came is no answer`() = runComposeUiTest {
        val shown = mutableStateOf(question)
        card { shown.value }
        shown.value = question.copy(note = flagged)
        mainClock.advanceTimeBy(20); waitForIdle()
        onNodeWithTag("question.yes").performClick()
        assertEquals(0, sent.size)
        goesOn(2_000)
        onNodeWithTag("question.yes").performClick()
        assertEquals(1, sent.size)
    }

    /** However long it is held: it went down on a card without that warning. Where nothing comes it is an answer. */
    @Test fun `what is held as it comes is no answer once it is let go`() = runComposeUiTest {
        val shown = mutableStateOf(question)
        // The card stands on what is under it, as in both apps: what comes at its top moves no button.
        card(low = true) { shown.value }
        var n = 0
        for (comes in listOf(null, flagged)) for (finger in listOf(true, false)) for (held in listOf(100L, 440L, 480L, 700L, 1_500L)) {
            shown.value = question.copy(id = "q${n++}"); goesOn(20); goesOn(2_000); sent.clear()
            val yes = onNodeWithTag("question.yes")
            if (finger) yes.performTouchInput { down(center) } else { yes.requestFocus(); goesOn(20); yes.performKeyInput { keyDown(Key.Enter) } }
            goesOn(30)
            shown.value = shown.value.copy(note = comes); goesOn(20)
            assertEquals(if (comes == null) 0 else 1, why().size)
            goesOn(held)
            if (finger) onNodeWithTag("question.yes").performTouchInput { up() } else onNodeWithTag("question.yes").performKeyInput { keyUp(Key.Enter) }
            goesOn(50)
            assertEquals(if (comes == null) 1 else 0, sent.size, "warning: ${comes != null}, finger: $finger, held for $held ms")
            // The next one counts.
            if (comes != null) { goesOn(1_000); onNodeWithTag("question.yes").performClick(); goesOn(50); assertEquals(1, sent.size, "after that, finger: $finger") }
        }
    }

    @Test fun `one that comes and goes with every look leaves the card where it can be answered`() = runComposeUiTest {
        val shown = mutableStateOf(question.copy(note = flagged))
        card(low = true) { shown.value }
        for (i in 0 until 40) {
            shown.value = question.copy(note = flagged.takeIf { i % 2 == 1 }); goesOn(200)
            onNodeWithTag("question.yes").performClick(); goesOn(100)
        }
        assertEquals(40, sent.size)
    }
}
