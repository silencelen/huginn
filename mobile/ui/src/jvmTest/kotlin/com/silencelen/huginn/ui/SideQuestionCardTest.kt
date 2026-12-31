package com.silencelen.huginn.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.SideDismiss
import com.silencelen.huginn.data.SideQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The side-question card, drawn: what it shows of a `/btw` open on the pane, and
 * what its Dismiss does — one call with the card's own id, the card gone when
 * appd says the overlay closed or was not there, kept with a line when it did not.
 */
@OptIn(ExperimentalTestApi::class)
class SideQuestionCardTest {

    private val up = SideQuestion(
        id = "btw-1", question = "what is two plus two? answer in one short sentence",
        answer = "Two plus two is four.",
    )

    @Test
    fun `no side question, nothing drawn - an older appd included`() = runComposeUiTest {
        setContent { HuginnTheme { SideQuestionCard(side = null, onDismiss = { SideDismiss() }, onOpenScreen = {}) } }
        onNodeWithTag(SIDE_CARD_TAG).assertDoesNotExist()
    }

    @Test
    fun `the label, the question and the answer, and a cut one points at the Screen tab`() = runComposeUiTest {
        var opened = 0
        setContent {
            HuginnTheme {
                SideQuestionCard(side = up.copy(cut = true), onDismiss = { SideDismiss() }, onOpenScreen = { opened++ })
            }
        }
        onNodeWithText(SideCard.LABEL).assertExists()
        onNodeWithText(up.question).assertExists()
        onNodeWithText(up.answer).assertExists()
        onNodeWithTag("$SIDE_CARD_TAG.screen").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `while Claude Code is still answering, the card says so and there is no rest-on-screen line`() = runComposeUiTest {
        setContent {
            HuginnTheme { SideQuestionCard(side = up.copy(answer = "", answering = true), onDismiss = { SideDismiss() }, onOpenScreen = {}) }
        }
        onNodeWithTag("$SIDE_CARD_TAG.answering").assertExists()
        onNodeWithTag("$SIDE_CARD_TAG.screen").assertDoesNotExist()
    }

    @Test
    fun `Dismiss sends the card's id once, and the card goes when the overlay closed`() = runComposeUiTest {
        val calls = mutableListOf<String>()
        val answer = CompletableDeferred<SideDismiss>()
        setContent {
            HuginnTheme {
                SideQuestionCard(side = up, onDismiss = { calls += it; answer.await() }, onOpenScreen = {}, key = "s")
            }
        }
        onNodeWithTag("$SIDE_CARD_TAG.dismiss").performClick()
        waitForIdle()
        // In flight: a second press cannot send a second request.
        onNodeWithTag("$SIDE_CARD_TAG.dismiss").assertIsNotEnabled().performClick()
        answer.complete(SideDismiss(ok = true, sent = true, closed = true))
        waitForIdle()
        assertEquals(listOf("btw-1"), calls)
        onNodeWithTag(SIDE_CARD_TAG).assertDoesNotExist()
    }

    @Test
    fun `nothing was open so the card goes, then the Esc went but the screen still shows it so the card stays with a line`() = runComposeUiTest {
        var reply = SideDismiss(reason = "gone")
        var side by mutableStateOf<SideQuestion?>(up)
        setContent { HuginnTheme { SideQuestionCard(side = side, onDismiss = { reply }, onOpenScreen = {}, key = "s") } }
        onNodeWithTag("$SIDE_CARD_TAG.dismiss").performClick()
        waitForIdle()
        onNodeWithTag(SIDE_CARD_TAG).assertDoesNotExist()
        // A NEW side question (another id) is drawn at once.
        side = up.copy(id = "btw-2", question = "what is the capital of France? one word", answer = "Paris")
        waitForIdle()
        onNodeWithText("Paris").assertExists()
        reply = SideDismiss(ok = true, sent = true, closed = false)
        onNodeWithTag("$SIDE_CARD_TAG.dismiss").performClick()
        waitForIdle()
        onNodeWithText("Paris").assertExists()
        onNodeWithText(SideCard.NOT_CLOSED).assertExists()
    }

    @Test
    fun `a Dismiss that fails says so and keeps the card`() = runComposeUiTest {
        setContent {
            HuginnTheme {
                SideQuestionCard(side = up, onDismiss = { throw IllegalStateException("the sessions on the server do not answer right now. Try again in a moment") }, onOpenScreen = {})
            }
        }
        onNodeWithTag("$SIDE_CARD_TAG.dismiss").performClick()
        waitForIdle()
        onNodeWithText(up.answer).assertExists()
        onNodeWithText("the sessions on the server do not answer right now. Try again in a moment").assertExists()
    }
}
