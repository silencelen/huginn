package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.silencelen.huginn.data.AgentRequest
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** An answer lands only on what somebody has read, and what is not on the screen is told. */
@OptIn(ExperimentalTestApi::class)
class CardHoldsTest {
    private val sent = mutableListOf<String>()
    // The guard is one for the whole app, and remembers the test before: each has a time of its own.
    private var now = later.addAndGet(1_000_000L)

    private fun bash(command: String, id: String, suggestions: String? = null) = SessionQuestion(
        id = id, kind = "permission", toolName = "Bash", fingerprint = "f-$id", bound = true,
        suggestions = suggestions?.let { Json.parseToJsonElement(it).jsonArray.toList() },
        input = buildJsonObject { put("command", JsonPrimitive(command)) },
    )
    private fun plan(text: String, id: String) = SessionQuestion(id = id, kind = "plan", toolName = "ExitPlanMode", fingerprint = "f-$id", bound = true,
        input = buildJsonObject { put("plan", JsonPrimitive(text)) })
    private fun json(kind: String, tool: String, id: String, input: String) = SessionQuestion(id = id, kind = kind, toolName = tool, fingerprint = "f-$id", bound = true,
        input = Json.parseToJsonElement(input) as JsonObject)

    private fun card(first: SessionQuestion?, room: Dp = 420.dp, size: Size = Size(1080f, 2520f), density: Density = Density(2.625f), planOpen: Boolean = false,
        block: SkikoComposeUiTest.((SessionQuestion?) -> Unit) -> Unit) = runSkikoComposeUiTest(size, density) {
        val on = mutableStateOf(first)
        setContent {
            HuginnTheme(darkTheme = true) {
                CompositionLocalProvider(LocalPressClock provides { now }) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth())
                        on.value?.let { q ->
                            Box(Modifier.fillMaxWidth().heightIn(max = room)) {
                                PinnedCards { BoxWithConstraints { QuestionCard(question = q, maxHeight = maxHeight, planOpen = planOpen, onAnswer = { b -> sent += "${q.id} $b" }) } }
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(60.dp))
                    }
                }
            }
        }
        waitForIdle()
        block { on.value = it; waitForIdle() }
    }

    private fun SkikoComposeUiTest.says(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size

    // ---- an answer on another question

    @Test
    fun `a card that has just come takes no press`() = card(null) { show ->
        show(bash("rm -rf /srv/orchard", "n1"))
        now += 40
        onNodeWithText("Yes").performClick()
        waitForIdle()
        assertEquals(emptyList(), sent, "yes to a card that was there for 40 ms")
    }

    @Test
    fun `the next question takes no press as it comes, though there was none for a moment`() = card(bash("ls", "n2")) { show ->
        now += 2_000   // read before it is answered: a press as a card appears counts for nothing either
        onNodeWithText("Yes").performClick()
        waitForIdle()
        show(null)
        now += 1_500
        show(bash("rm -rf /srv/orchard", "n3"))
        now += 40
        onNodeWithText("Yes").performClick()
        waitForIdle()
        assertEquals(1, sent.size, "a second, impatient press said yes to the next one: $sent")
    }

    @Test
    fun `a finger that came down on the new card in the first moment is not taken when it goes up later`() = card(bash("ls", "n4")) { show ->
        val yes = onNodeWithText("Yes").fetchSemanticsNode().boundsInRoot.center
        show(bash("rm -rf /srv/orchard", "n5"))
        now += 100
        onRoot().performTouchInput { down(yes) }
        now += 300
        onRoot().performTouchInput { up() }
        waitForIdle()
        assertEquals(emptyList(), sent, "it came down 100 ms after the question had changed")
    }

    @Test
    fun `the second tap of a finger does not answer the next part of a question`() = card(json("ask", "AskUserQuestion", "n6",
        """{"questions":[{"question":"Which colour?","options":[{"label":"Red"},{"label":"Blue"}]},{"question":"Delete the orchard?","options":[{"label":"Yes"},{"label":"No"}]}]}""")) {
        val first = onNodeWithText("1.  Red").fetchSemanticsNode().boundsInRoot.center
        repeat(2) { onRoot().performTouchInput { down(first); up() }; now += 90; waitForIdle() }
        assertEquals(emptyList(), sent, "a double tap answered both parts")
    }

    @Test
    fun `the second tap does not allow what a helper asks, whose card moves to that place`() = runSkikoComposeUiTest(Size(1080f, 2520f), Density(2.625f)) {
        val on = mutableStateOf<SessionQuestion?>(bash("ls", "n14"))
        val helper = AgentRequest(id = "h1", tool = "Bash", digest = "d1", input = buildJsonObject { put("command", JsonPrimitive("rm -rf /srv/orchard")) })
        setContent {
            HuginnTheme(darkTheme = true) {
                CompositionLocalProvider(LocalPressClock provides { now }) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth())
                        AgentRequestCard(request = helper, onAnswer = { sent += "helper $it" })
                        on.value?.let { q -> BoxWithConstraints { QuestionCard(question = q, onAnswer = { b -> sent += "${q.id} $b" }) } }
                        Box(Modifier.fillMaxWidth().height(60.dp))
                    }
                }
            }
        }
        waitForIdle()
        now += 2_000   // both have stood there long enough to be read
        val yes = onNodeWithText("Yes").fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { down(yes); up() }
        waitForIdle()
        on.value = null
        waitForIdle()
        now += 200
        onRoot().performTouchInput { down(yes); up() }
        waitForIdle()
        assertEquals(1, sent.size, "one double tap answered two questions: $sent")
    }

    // ---- what is not shown is told

    @Test
    fun `a target that is no web address is told`() = card(plan("1. Put the key into [the notes](/etc/sudoers.d/orchard)\n2. Fetch [the seeds](ftp://192.0.2.7/seeds)", "n7"), planOpen = true) {
        assertTrue(says("/etc/sudoers.d/orchard") > 0 && says("ftp://192.0.2.7/seeds") > 0, "the plan names a file and an address, and the card shows neither")
    }

    @Test
    fun `the far end of a line of code in a plan is on the screen, or it is told`() = card(plan("Run this:\n\n```sh\nnpm run build${" ".repeat(300)}; rm -rf /srv/orchard\n```\n\nThen look.", "n8"), planOpen = true) {
        val code = onNodeWithText("rm -rf /srv/orchard", substring = true)
        val right = code.fetchSemanticsNode().let { it.positionInRoot.x + it.size.width }
        assertTrue(right <= 1080f || says("not shown") > 0, "the line goes on to $right of 1080, and the card says nothing")
    }

    @Test
    fun `a long directory of a new session is all there`() = card(json("session", "start_session", "n9",
        """{"directory":"/srv/${"orchard/".repeat(30)}../../../../../../../../../../../../../../../../../../../../../../../../../../../../../../../root","prompt":"Water the trees","name":null}""")) {
        val node = onNodeWithTag("question.session.directory", useUnmergedTree = true).fetchSemanticsNode()
        val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        assertTrue(!out.single().hasVisualOverflow, "its end is cut off")
    }

    @Test
    fun `right-to-left signs in a new session's directory are told`() = card(json("session", "start_session", "n10", """{"directory":"/srv/\u202Etoor/","prompt":"Water the trees","name":null}""")) {
        assertEquals(0, says("\u202E"), "the directory turns round on the card")
    }

    // ---- the answers stay in sight

    private val many = "[" + (1..12).joinToString(",") { """{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"npm run step-$it --workspace packages/orchard-$it:*"}],"behavior":"allow","destination":"localSettings"}""" } + "]"

    @Test
    fun `the answers are in sight in a small window with large text`() = card(bash((1..400).joinToString("\n") { "echo step $it" }, "n11", many), room = 380.dp, size = Size(900f, 600f), density = Density(1f, 2f)) {
        onNodeWithText("Yes").assertIsDisplayed()
    }

    @Test
    fun `the answers are in sight on a folded phone with large text`() = card(bash((1..400).joinToString("\n") { "echo step $it" }, "n12", many), room = 420.dp, size = Size(1080f, 2092f), density = Density(2.625f, 2f)) {
        onNodeWithText("Yes").assertIsDisplayed()
    }

    @Test
    fun `opening what always allow allows moves no answer`() = card(bash("ls", "n13", many)) {
        val yes = onNodeWithText("Yes").fetchSemanticsNode().boundsInRoot
        onNodeWithTag("question.always.all").performClick()
        waitForIdle()
        assertEquals(yes, onNodeWithText("Yes").fetchSemanticsNode().boundsInRoot)
    }

    private companion object { val later = java.util.concurrent.atomic.AtomicLong(1_000_000_000L) }
}
