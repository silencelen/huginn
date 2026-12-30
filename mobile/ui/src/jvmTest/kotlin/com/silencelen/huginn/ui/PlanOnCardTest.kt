package com.silencelen.huginn.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.data.TranscriptEvent
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** That a plan is cut in the conversation is said only where the whole of it cannot be shown. */
@OptIn(ExperimentalTestApi::class)
class PlanOnCardTest {
    private val plan = "# Water the orchard\n\n1. Look at the soil\n2. Open the \"small\" valve\n" + "Then wait.\n".repeat(800)
    private val sent = "{\"plan\":\"" + plan.replace("\"", "\\\"").replace("\n", "\\n").take(500) + "…"
    private fun question(text: String = plan, cut: Boolean = false, length: Int? = plan.length) = SessionQuestion(
        id = "q1", kind = SessionQuestion.KIND_PLAN, toolName = "ExitPlanMode", bound = true, planCut = cut, planLength = length, input = buildJsonObject { put("plan", JsonPrimitive(text)) },
    )

    private fun ComposeUiTest.says() = onAllNodesWithText(PlanStart.CUT, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `the line is there only while no card shows the plan`() = runComposeUiTest {
        val card = mutableStateOf<String?>(null)
        val row = TranscriptGroups.group(listOf(TranscriptEvent(kind = "tool", name = "ExitPlanMode", input = sent, toolId = "t1")))
        setContent { HuginnTheme { CompositionLocalProvider(LocalPlanOnCard provides card.value) { row.forEach { TranscriptRowItem(it) {} } } } }
        assertEquals(1, says())
        card.value = question().planShownWhole(ask = true)
        waitForIdle()
        assertEquals(0, says())
        card.value = question("# Paint the barn\n").planShownWhole(ask = true)
        waitForIdle()
        assertEquals(1, says(), "another plan waits")
        card.value = null
        waitForIdle()
        assertEquals(1, says(), "it was answered, and the server keeps no more")
    }

    @Test
    fun `a card shows the whole plan if it has it or can ask for it`() {
        assertEquals(plan, question().planShownWhole(ask = false))
        val start = plan.take(8_000)
        assertEquals(start, question(start, cut = true).planShownWhole(ask = true))
        assertNull(question(start, cut = true).planShownWhole(ask = false), "this app cannot ask for the rest here")
        assertNull(question(start, length = null).planShownWhole(ask = true), "an older server has cut it and has no more to give")
        assertNull(question().copy(kind = SessionQuestion.KIND_ASK).planShownWhole(ask = true))
        assertNull(question("").planShownWhole(ask = true))
    }

    @Test
    fun `a plan is known by its start`() {
        val start = PlanStart.of(sent)!!
        assertEquals(listOf(true, true, false, false), listOf(start.startsIn(plan), start.startsIn(plan.replace("\n", "\r\n")), start.startsIn("# Water the"), start.startsIn(null)))
    }
}
