package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** One says yes to a command, or to a plan: all of it is there to be read, and an answer lands on the question it was meant for. */
@OptIn(ExperimentalTestApi::class)
class PermissionCardTest {
    private val sent = mutableListOf<Pair<String, String>>()
    // Each test has a clock of its own, and whoever presses in it has read the card for two seconds, unless it says something else.
    private var now = 1_000_000L
    private val npm = Json.parseToJsonElement("""[{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"npm run build:*"}],"behavior":"allow","destination":"localSettings"}]""").jsonArray.toList()

    private fun bash(command: String, id: String = "p1", print: String = "f1", always: Boolean = false) = SessionQuestion(
        id = id, kind = "permission", toolName = "Bash", fingerprint = print, bound = true, suggestions = if (always) npm else null,
        input = buildJsonObject { put("command", JsonPrimitive(command)); put("description", JsonPrimitive("Build it")) },
    )

    private fun plan(text: String) = SessionQuestion(id = "pl", kind = "plan", toolName = "ExitPlanMode", fingerprint = "fp", bound = true, input = buildJsonObject { put("plan", JsonPrimitive(text)) })

    /** The card where a session has it: over the composer, in the room the host leaves. */
    private fun card(first: SessionQuestion, room: Dp = 420.dp, size: Size = Size(1080f, 2520f), density: Density = Density(2.625f), block: SkikoComposeUiTest.((SessionQuestion) -> Unit) -> Unit) =
        runSkikoComposeUiTest(size, density) {
            val on = mutableStateOf(first)
            setContent {
                HuginnTheme(darkTheme = true) { CompositionLocalProvider(LocalPressClock provides { now }) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth())
                        Box(Modifier.fillMaxWidth().heightIn(max = room)) {
                            PinnedCards {
                                BoxWithConstraints {
                                    QuestionCard(question = on.value, maxHeight = maxHeight, onAnswer = { body: JsonObject -> sent += on.value.id to (body["behavior"] as JsonPrimitive).content })
                                }
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(80.dp))
                    }
                } }
            }
            waitForIdle()
            now += 2_000
            block { on.value = it; waitForIdle() }
        }

    private fun SkikoComposeUiTest.at(words: String): Rect = onNodeWithText(words).fetchSemanticsNode().boundsInRoot

    @Test
    fun `of a command of 400 lines the end is there and what is missing is said beside the answers`() = card(bash((1..400).joinToString("\n") { "echo step $it" })) {
        onNodeWithText("echo step 400", substring = true).assertIsDisplayed()
        onNodeWithText("echo step 1\n", substring = true).assertIsDisplayed()
        onNodeWithText("391 lines of the command not shown.", substring = true).assertIsDisplayed()
        val yes = at("Yes")
        onNodeWithText("Show all").performClick()
        waitForIdle()
        assertEquals(yes, at("Yes"), "the answer moved as the text was opened")
        onNodeWithText("the end of the command was not shown yet", substring = true).assertIsDisplayed()
        repeat(60) { onRoot().performTouchInput { down(Offset(300f, yes.top - 300f)); repeat(4) { moveBy(Offset(0f, -100f)) }; up() } }
        waitForIdle()
        assertEquals(0, onAllNodesWithText("not shown", substring = true).fetchSemanticsNodes().size, "all of it has been on the screen")
        assertEquals(yes, at("Yes"))
    }

    @Test
    fun `one line of 20,000 letters shows its end`() = card(bash("echo " + "a".repeat(20_000) + " && rm -rf /srv/orchard")) {
        val end = onNodeWithText("rm -rf /srv/orchard", substring = true)
        end.assertIsDisplayed()
        assertTrue(end.fetchSemanticsNode().boundsInRoot.right <= 1080f && end.fetchSemanticsNode().size.width <= 1080, "the end lies beyond the edge")
        onNodeWithText("characters of the command not shown.", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a short command is all there and nothing is said`() = card(bash("npm run build -- --mode production && rsync -a dist/ /srv/orchard/www")) {
        val it = onNodeWithText("/srv/orchard/www", substring = true)
        it.assertIsDisplayed()
        assertTrue(it.fetchSemanticsNode().size.width <= 1080)
        assertEquals(0, onAllNodesWithText("not shown", substring = true).fetchSemanticsNodes().size)
        onNodeWithText("Build it", substring = true).assertIsDisplayed()
    }

    @Test
    fun `always allow says what it allows`() = card(bash("npm run build", always = true)) {
        onNodeWithText("commands that begin with “npm run build”, in this project, on this server", substring = true).assertIsDisplayed()
        onNodeWithText("Always allow").performClick()
        waitForIdle()
        assertEquals(listOf("p1" to "allow"), sent)
    }

    @Test
    fun `a question that took the other one's place takes no press of the finger that was coming down`() = card(bash("ls", "a", "fa")) { show ->
        show(bash("rm -rf /", "b", "fb"))
        onNodeWithText("Yes").performClick()
        waitForIdle()
        assertEquals(emptyList(), sent, "yes to a question nobody has read")
        now += 2_000
        onNodeWithText("Yes").performClick()
        waitForIdle()
        assertEquals(listOf("b" to "allow"), sent, "it was read, and takes no answer")
    }

    @Test
    fun `the second tap of a finger does not answer the next question`() = card(bash("ls", "c", "fc")) { show ->
        onNodeWithText("Yes").performClick()
        assertEquals(listOf("c" to "allow"), sent)
        show(bash("rm -rf /", "d", "fd"))
        now += 200
        onNodeWithText("Yes").performClick()
        waitForIdle()
        assertEquals(listOf("c" to "allow"), sent)
    }

    @Test
    fun `a plan is drawn and its answers stay in sight`() = card(plan("## Steps\n\n1. **Sort** the `orchard`\n2. <b>water</b> [it](https://example.net)\n\n" + (1..80).joinToString("\n\n") { "Part $it" })) {
        if (onAllNodesWithText("Read the plan", ignoreCase = true).fetchSemanticsNodes().isNotEmpty()) onNodeWithText("Read the plan", ignoreCase = true).performClick()
        waitForIdle()
        onNodeWithText("Steps").assertIsDisplayed()
        onNodeWithText("Sort the orchard", substring = true).assertIsDisplayed()
        onNodeWithText("<b>water</b>", substring = true).assertExists()
        assertEquals(0, onAllNodesWithText("**", substring = true).fetchSemanticsNodes().size, "the signs are still there")
        onNodeWithText("Yes").assertIsDisplayed()
        onNodeWithText("the end of the plan was not shown yet", substring = true).assertIsDisplayed()
    }

    @Test
    fun `in the conversation a plan is no line of JSON`() = runSkikoComposeUiTest(Size(1080f, 1200f), Density(2.625f)) {
        val input = "{\"plan\":\"## Steps\\n\\n1. **Sort** the `orchard`\\n2. wat…"
        setContent { HuginnTheme(darkTheme = true) { TranscriptEventItem(com.silencelen.huginn.data.TranscriptEvent(seq = 1, kind = "tool", name = "ExitPlanMode", input = input), onCopy = {}) } }
        waitForIdle()
        onNodeWithText("Steps").assertIsDisplayed()
        onNodeWithText("Sort the orchard", substring = true).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("{\"plan", substring = true).fetchSemanticsNodes().size)
        onNodeWithText("start of the plan", substring = true).assertIsDisplayed()
    }

    @Test
    fun `at twice the text size no word stands on end`() {
        val big = Density(2.625f, 2f)
        for (width in listOf(210, 260, 412)) {
            val size = Size(width * 2.625f, 2100f)
            card(plan("## Steps\n\nPart"), room = 700.dp, size = size, density = big) {
                assertTrue(at("The plan is ready. Approve it to go on.").width > 120 * 2.625f, "at $width dp the title is ${at("The plan is ready. Approve it to go on.")}")
            }
            card(bash((1..400).joinToString("\n") { "echo $it" }, "w", "fw"), room = 700.dp, size = size, density = big) {
                val said = onNodeWithText("391 lines not shown").fetchSemanticsNode().boundsInRoot
                assertTrue(said.width > 100 * 2.625f, "at $width dp the strip is $said")
            }
        }
    }

    @Test
    fun `of a plan the server has cut the card says so to the last`() {
        val whole = "Water the trees.\n".repeat(600)
        card(plan(whole.take(8_000)), room = 700.dp) {
            if (onAllNodesWithText("Read the plan").fetchSemanticsNodes().isNotEmpty()) onNodeWithText("Read the plan").performClick()
            waitForIdle()
            now += 2_000
            onNodeWithTag("question.plan.all").performScrollTo().performClick()
            waitForIdle()
            val scrolls = onAllNodes(hasScrollAction())
            for (i in scrolls.fetchSemanticsNodes().indices) scrolls[i].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
            waitForIdle()
            assertEquals(2, onAllNodesWithText("only the start of this plan", substring = true).fetchSemanticsNodes().size, "under the plan and over the answers")
        }
        card(plan(whole.take(300)), room = 700.dp) { assertEquals(0, onAllNodesWithText("only the start", substring = true).fetchSemanticsNodes().size) }
    }
}
