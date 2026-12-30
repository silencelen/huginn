package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.AgentRequest
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.AgentRequestCard
import com.silencelen.huginn.ui.PinnedCards
import com.silencelen.huginn.ui.QuestionCard
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * THE DESKTOP'S CARDS ABOVE THE COMPOSER, AT A 600 PX TALL WINDOW (2026-12-04).
 *
 * The phone's report checked where the same cards sit on the desktop: in the
 * session column under the tab body, measured before the composer. A tall
 * request took the column's height first, a second one or the question card
 * under it got what was left, and the composer under them all was squeezed.
 *
 * Drawn as SessionView lays the column out (the header, the tab body, the cards
 * in [PinnedCards] with 0.7 of what is left, the composer), at 1000 x 600 px.
 * The mouse wheel is the desktop's drag. "Reached" means drawn whole above the
 * composer, then clicked.
 */
@OptIn(ExperimentalTestApi::class)
class PinnedCardsDesktopTest {

    private val header = 49.dp
    private val composer = 96.dp
    private val now = 1_000_000L

    private fun request(id: String, command: String) = AgentRequest(
        id = id, agentId = "agent-$id", agentType = "general-purpose", tool = "Bash", command = command,
        askedAt = now - 60_000, expiresAt = now + 330_000, digest = "digest-$id",
    )

    private fun command(chars: Int): String {
        val words = "git -C /srv/work/app log --oneline --stat --since=2026-11-01 -- src/main/kotlin " +
            "| grep -v test | sort | uniq -c | head -200 && "
        val s = StringBuilder().apply { while (length < chars) append(words) }.substring(0, chars)
        val mid = s.lastIndexOf(' ', chars / 2)
        return s.substring(0, mid) + "\n" + s.substring(mid + 1)
    }

    private val proseWords = ("the ruler band reads as one thumb now and the chips beside it are gone so a long " +
        "conversation is crossed with one drag while the earlier and newer pages load as the band reaches them").split(' ')

    private fun prose(words: Int): String = List(words) { proseWords[it % proseWords.size] }.joinToString(" ")

    private val optionLabels = listOf("Keep the ruler", "Drop the chips", "Ask again later")

    private fun ask(): SessionQuestion = SessionQuestion(
        id = "q-1204", kind = "ask", toolName = "AskUserQuestion", fingerprint = "fp-1204", bound = true,
        input = buildJsonObject {
            putJsonArray("questions") {
                addJsonObject {
                    put("question", prose(90))
                    put("header", "Next step")
                    put("multiSelect", false)
                    putJsonArray("options") {
                        optionLabels.forEach { label -> addJsonObject { put("label", label); put("description", prose(35)) } }
                    }
                }
            }
        },
    )

    private fun window(block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(Size(1000f, 600f), Density(1f)) { block() }

    private fun SkikoComposeUiTest.desk(cards: @Composable () -> Unit) {
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) { Unhurried {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxWidth().height(header))
                    Box(Modifier.weight(1f).fillMaxWidth())
                    PinnedCards(Modifier.testTag(CARDS), share = 0.7f) { cards() }
                    Box(Modifier.fillMaxWidth().height(composer).testTag(COMPOSER))
                }
            } }
        }
        waitForIdle()
    }

    @Composable
    private fun AgentCard(r: AgentRequest, answers: MutableList<String>) = AgentRequestCard(
        request = r, nowMs = now, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        onAnswer = { answers += "${r.id} $it" },
    )

    @Composable
    private fun AskCard(asked: MutableList<JsonObject>) =
        BoxWithConstraints(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            QuestionCard(
                question = ask(),
                maxHeight = if (constraints.hasBoundedHeight) maxHeight else Dp.Unspecified,
                onAnswer = { asked += it },
            )
        }

    private fun SkikoComposeUiTest.composerTop(): Float = onNodeWithTag(COMPOSER).fetchSemanticsNode().boundsInRoot.top

    /** Drawn whole, above the composer. */
    private fun SkikoComposeUiTest.whole(node: SemanticsNodeInteraction): Boolean {
        val n = node.fetchSemanticsNode()
        val seen = n.boundsInRoot
        return n.size.height > 0 && seen.height >= n.size.height - 1f && seen.top >= header.value - 1f && seen.bottom <= composerTop() + 1f
    }

    private fun seen(node: SemanticsNodeInteraction): Boolean = node.fetchSemanticsNode().boundsInRoot.height >= 24f

    private fun SemanticsNodeInteraction.enabled(): Boolean = SemanticsProperties.Disabled !in fetchSemanticsNode().config

    /** Three notches of the wheel toward the end, the mouse at [y] of what is seen of [node]. */
    private fun SkikoComposeUiTest.wheel(node: SemanticsNodeInteraction, y: Float = 0.5f) {
        node.performMouseInput { moveTo(percentOffset(0.5f, y)); scroll(3f) }
        waitForIdle()
    }

    private fun until(tries: Int = 30, step: () -> Unit, done: () -> Boolean): Boolean {
        repeat(tries) { if (done()) return true; step() }
        return done()
    }

    private fun SkikoComposeUiTest.assertComposerClear() {
        val c = onNodeWithTag(COMPOSER).fetchSemanticsNode()
        assertEquals(composer.value, c.size.height.toFloat(), 1f, "the composer was squeezed")
        assertTrue(onNodeWithTag(CARDS).fetchSemanticsNode().boundsInRoot.bottom <= c.boundsInRoot.top + 1f, "the cards reach into the composer")
    }

    /** Wheel over the [i]th request's command until Allow is live, then on the card until both buttons are whole. */
    private fun SkikoComposeUiTest.reach(i: Int) {
        val body = onAllNodesWithTag("agentRequest.body.scroll")[i]
        val allow = onAllNodesWithTag("agentRequest.allow")[i]
        val deny = onAllNodesWithTag("agentRequest.deny")[i]
        assertTrue(until(step = { wheel(onNodeWithTag(CARDS)) }) { seen(body) }, "request ${i + 1}'s command never came into view")
        assertTrue(until(step = { wheel(body) }) { allow.enabled() }, "request ${i + 1}: the wheel over its command never armed Allow")
        assertTrue(
            until(step = { wheel(onAllNodesWithTag(CARD)[i], y = 0.95f) }) { whole(allow) && whole(deny) },
            "request ${i + 1}: Allow and Deny never came into view above the composer",
        )
    }

    @Test
    fun `one long request at a 600 px window reaches Allow and Deny, and the composer keeps its height`() = window {
        val answers = mutableListOf<String>()
        desk { AgentCard(request("r1", command(855)), answers) }
        assertComposerClear()
        reach(0)
        onNodeWithTag("agentRequest.allow").performClick()
        onNodeWithTag("agentRequest.deny").performClick()
        assertEquals(listOf("r1 true", "r1 false"), answers)
        assertComposerClear()
    }

    @Test
    fun `two requests and a question at a 600 px window reach every button, the composer never squeezed`() = window {
        val answers = mutableListOf<String>()
        val asked = mutableListOf<JsonObject>()
        desk {
            AgentCard(request("r1", command(855)), answers)
            AgentCard(request("r2", command(5_000)), answers)
            AskCard(asked)
        }
        assertComposerClear()
        for (i in 0..1) {
            reach(i)
            onAllNodesWithTag("agentRequest.allow")[i].performClick()
            onAllNodesWithTag("agentRequest.deny")[i].performClick()
        }
        assertEquals(listOf("r1 true", "r1 false", "r2 true", "r2 false"), answers)
        for ((k, label) in optionLabels.withIndex()) {
            val option = onNodeWithText("${k + 1}.  $label")
            assertTrue(until(step = { wheel(onNodeWithTag(CARDS), y = 0.95f) }) { whole(option) }, "option ${k + 1} never came into view")
            option.performClick()
        }
        assertEquals(3, asked.size, "an option did not answer")
        assertComposerClear()
    }

    /** The column above is SessionView's: the cards in one [PinnedCards] with 0.7 of what is left, before the composer. */
    @Test
    fun `the session view stacks its cards the way this test draws them`() {
        val view = File("src/main/kotlin/com/silencelen/huginn/desktop/ui/SessionView.kt").readText()
        assertTrue(view.length > 20_000, "SessionView.kt read as ${view.length} chars: the wrong file")
        val slot = view.indexOf("PinnedCards(share = 0.7f)")
        val composerAt = view.indexOf("        Composer(", slot)
        assertTrue(slot > 0, "the session's cards are not stacked in PinnedCards with 0.7 of the room")
        for (card in listOf("AgentRequestCard(", "QuestionCard(", "QuestionLinkBar(")) {
            assertTrue(view.indexOf(card, slot) in (slot + 1) until composerAt, "$card is not inside the cards' PinnedCards")
        }
        assertTrue(!view.contains("maxHeight * 0.7f"), "the question card takes 0.7 of the room again inside a stack that already did")
    }

    private companion object {
        const val CARDS = "test.cards"
        const val COMPOSER = "test.composer"
        const val CARD = "agentRequest"
    }
}
