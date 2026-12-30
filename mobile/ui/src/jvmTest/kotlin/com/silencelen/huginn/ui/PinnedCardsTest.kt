package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.AgentRequest
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EVERY CARD ABOVE THE PHONE'S COMPOSER CAN REACH ITS BUTTONS (2026-12-04).
 *
 * On the Fold's cover screen a background agent's request for a 2-line,
 * 855-character command filled the card room down to the composer with no
 * Allow or Deny on screen, and no drag brought them: the card was cut at the
 * room's bottom edge, and only the command's own fold could move.
 *
 * Drawn as the phone draws it: [PinnedCards] inside the room ComposerStack
 * leaves above the composer (its arithmetic is :app's, KeyboardLayoutTest),
 * every card with SessionScreen's padding, on the cover screen's 1080 x 2520 px
 * at 2.625 px/dp. "Reached" means drawn WHOLE inside the room, then clicked.
 */
@OptIn(ExperimentalTestApi::class)
class PinnedCardsTest {

    /**
     * The room ComposerStack left the card on 12-04: the card drew 685 px
     * (y 1438-2123) with its 4 dp padding above and below it, 706 px in all.
     */
    private val deviceRoom = 269.dp

    /** The composer under it, y 2312 to the bottom edge. */
    private val composer = 79.dp

    /** SessionScreen's padding around each card in the slot. */
    private val phonePad = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)

    private val now = 1_000_000L

    private fun request(id: String, command: String) = AgentRequest(
        id = id, agentId = "agent-$id", agentType = "general-purpose", tool = "Bash", command = command,
        askedAt = now - 60_000, expiresAt = now + 330_000, digest = "digest-$id",
    )

    /** A command of exactly [chars] characters on two lines, the shape the device showed. */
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

    /** The AskUserQuestion of 12-04: a 90-word question, three options with ~35-word descriptions. */
    private fun ask1204(): SessionQuestion = SessionQuestion(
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

    private fun cover(block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(Size(1080f, 2520f), Density(2.625f)) { block() }

    /** The conversation's bottom: the transcript, the card room the stack leaves, the composer. */
    private fun SkikoComposeUiTest.phone(room: Dp, cards: @Composable () -> Unit) {
        setContent {
            HuginnTheme(darkTheme = true) { Unhurried {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth())
                    Box(Modifier.fillMaxWidth().heightIn(max = room).testTag(ROOM)) { PinnedCards { cards() } }
                    Box(Modifier.fillMaxWidth().height(composer).testTag(COMPOSER))
                }
            } }
        }
        waitForIdle()
    }

    @Composable
    private fun AgentCard(r: AgentRequest, answers: MutableList<String>) =
        AgentRequestCard(request = r, nowMs = now, modifier = phonePad, onAnswer = { answers += "${r.id} $it" })

    /** The question card as SessionScreen hosts it: the box hands it the room, less the padding, as its cap. */
    @Composable
    private fun AskCard(q: SessionQuestion, asked: MutableList<JsonObject>) =
        BoxWithConstraints(phonePad) {
            QuestionCard(
                question = q,
                maxHeight = if (constraints.hasBoundedHeight) maxHeight else Dp.Unspecified,
                onAnswer = { asked += it },
            )
        }

    private fun SkikoComposeUiTest.room(): Rect = onNodeWithTag(ROOM).fetchSemanticsNode().boundsInRoot

    /** Drawn whole inside the card room: none of it clipped, none of it outside the room. */
    private fun SkikoComposeUiTest.whole(node: SemanticsNodeInteraction): Boolean {
        val n = node.fetchSemanticsNode()
        val seen = n.boundsInRoot
        val r = room()
        return n.size.height > 0 && seen.height >= n.size.height - 1f && seen.top >= r.top - 1f && seen.bottom <= r.bottom + 1f
    }

    /** Enough of it on screen to put a finger on. */
    private fun seen(node: SemanticsNodeInteraction): Boolean = node.fetchSemanticsNode().boundsInRoot.height >= 60f

    private fun SemanticsNodeInteraction.enabled(): Boolean = SemanticsProperties.Disabled !in fetchSemanticsNode().config

    private fun SkikoComposeUiTest.top(tag: String): Float = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

    /** The [i]th command's fold: how far it is scrolled, and how far it can be. */
    private fun SkikoComposeUiTest.fold(i: Int = 0): ScrollAxisRange =
        onAllNodesWithTag(FOLD)[i].fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    /** An ordinary drag up by [by] from the middle of what is seen of [node], released still (no fling). */
    private fun SkikoComposeUiTest.dragUp(node: SemanticsNodeInteraction, by: Dp = 80.dp) {
        node.performTouchInput {
            val px = by.toPx()
            down(center)
            repeat(8) { moveBy(Offset(0f, -px / 8)) }
            advanceEventTime(300)
            up()
        }
        waitForIdle()
    }

    /** A quick swipe up started low on what is seen of [node] (below a card's command), as a thumb does. */
    private fun SkikoComposeUiTest.swipeLow(node: SemanticsNodeInteraction) {
        node.performTouchInput { swipeUp(startY = height * 0.95f, endY = height * 0.05f) }
        waitForIdle()
    }

    private fun SkikoComposeUiTest.swipe(node: SemanticsNodeInteraction) {
        node.performTouchInput { swipeUp() }
        waitForIdle()
    }

    /** [step] until [done], at most [tries] times: whether it got there. */
    private fun until(tries: Int = 30, step: () -> Unit, done: () -> Boolean): Boolean {
        repeat(tries) { if (done()) return true; step() }
        return done()
    }

    /** Nothing drawn past the room: the cards end above the composer, which keeps its whole height. */
    private fun SkikoComposeUiTest.assertComposerClear() {
        val c = onNodeWithTag(COMPOSER).fetchSemanticsNode()
        assertEquals(composer.value * 2.625f, c.size.height.toFloat(), 1f, "the composer was squeezed")
        assertTrue(c.boundsInRoot.top >= room().bottom - 1f, "the cards reach into the composer")
    }

    // ------------------------------------------------------------------ the request of 12-04

    @Test
    fun `an 855-character two-line command reaches Allow and Deny by swiping up on the card`() = cover {
        val answers = mutableListOf<String>()
        phone(deviceRoom) { AgentCard(request("r1", command(855)), answers) }
        // What the device showed: the command folded with "↓ more", the deadline, and no buttons.
        onNodeWithTag("agentRequest.body.more").assertExists()
        onNodeWithTag("agentRequest.expiry").assertTextEquals("Declined automatically in 6 min")
        val allow = onNodeWithTag("agentRequest.allow")
        val deny = onNodeWithTag("agentRequest.deny")
        assertTrue(!whole(allow), "the card fits the room, so this shows nothing")
        assertTrue(
            until(tries = 6, step = { swipeLow(onNodeWithTag(CARD)) }) { whole(allow) && whole(deny) },
            "swiping up on the card never brought Allow and Deny into the card room",
        )
        // Brought there BESIDE the command, never through it: Allow still waits for its end.
        allow.assertIsNotEnabled()
        onNodeWithTag("agentRequest.scroll").assertExists()
        deny.performClick()
        // A swipe over the command scrolls its fold to the end, and Allow is live where it is.
        assertTrue(
            until(tries = 6, step = { swipe(onNodeWithTag(FOLD)) }) { allow.enabled() },
            "swiping over the command never armed Allow",
        )
        assertTrue(whole(allow), "arming Allow took it out of the room")
        allow.performClick()
        assertEquals(listOf("r1 false", "r1 true"), answers)
        assertComposerClear()
    }

    @Test
    fun `drags over the command scroll its fold to the end first, then the card to its buttons`() = cover {
        val answers = mutableListOf<String>()
        phone(deviceRoom) { AgentCard(request("r1", command(855)), answers) }
        val body = onNodeWithTag(FOLD)
        val allow = onNodeWithTag("agentRequest.allow")
        val head = top("agentRequest.headline")
        assertTrue(fold().maxValue() > 0f && fold().value() == 0f, "the command fits its fold, so this shows nothing")
        dragUp(body, 40.dp)
        assertTrue(fold().value() > 0f && fold().value() < fold().maxValue(), "a short drag over the command did not move its fold alone")
        assertEquals(head, top("agentRequest.headline"), 1f, "the card moved before the command's fold reached its end")
        allow.assertIsNotEnabled()
        assertTrue(until(step = { dragUp(body) }) { allow.enabled() }, "drags over the command never armed Allow")
        assertTrue(fold().value() >= fold().maxValue(), "Allow came alive before the command's end was on screen")
        assertTrue(
            until(step = { dragUp(body) }) { whole(allow) && whole(onNodeWithTag("agentRequest.deny")) },
            "further drags over the command never brought the buttons into the room",
        )
        assertTrue(top("agentRequest.headline") < head - 10f, "the buttons came in without the card scrolling")
        allow.performClick()
        assertEquals(listOf("r1 true"), answers)
        assertComposerClear()
    }

    @Test
    fun `a 5000-character command reaches its buttons the same way`() = cover {
        val answers = mutableListOf<String>()
        phone(deviceRoom) { AgentCard(request("r1", command(5_000)), answers) }
        val allow = onNodeWithTag("agentRequest.allow")
        val deny = onNodeWithTag("agentRequest.deny")
        assertTrue(fold().maxValue() > 5 * 180 * 2.625f, "the command is not long: ${fold().maxValue()} px below its fold")
        assertTrue(until(tries = 40, step = { swipe(onNodeWithTag(FOLD)) }) { allow.enabled() }, "Allow never came alive")
        assertTrue(
            until(tries = 6, step = { swipeLow(onNodeWithTag(CARD)) }) { whole(allow) && whole(deny) },
            "Allow and Deny never came into the card room",
        )
        allow.performClick()
        deny.performClick()
        assertEquals(listOf("r1 true", "r1 false"), answers)
        assertComposerClear()
    }

    // --------------------------------------------------------------- several cards at once

    @Test
    fun `two requests and a question in a 300 dp room, the keyboard up, reach every button`() = cover {
        val answers = mutableListOf<String>()
        val asked = mutableListOf<JsonObject>()
        phone(300.dp) {
            AgentCard(request("r1", command(855)), answers)
            AgentCard(request("r2", command(855)), answers)
            AskCard(ask1204(), asked)
        }
        val stack = onNodeWithTag(ROOM)
        for (i in 0..1) {
            val body = onAllNodesWithTag(FOLD)[i]
            val allow = onAllNodesWithTag("agentRequest.allow")[i]
            val deny = onAllNodesWithTag("agentRequest.deny")[i]
            assertTrue(until(step = { dragUp(stack) }) { seen(body) }, "request ${i + 1}'s command never came into the room")
            assertTrue(until(step = { dragUp(body) }) { allow.enabled() }, "request ${i + 1}: drags over its command never armed Allow")
            assertTrue(until(step = { dragUp(stack) }) { whole(allow) && whole(deny) }, "request ${i + 1}: Allow and Deny never came into the room")
            allow.performClick()
            deny.performClick()
        }
        assertEquals(listOf("r1 true", "r1 false", "r2 true", "r2 false"), answers)
        for ((k, label) in optionLabels.withIndex()) {
            val option = onNodeWithText("${k + 1}.  $label")
            assertTrue(until(step = { dragUp(stack) }) { whole(option) }, "the question's option ${k + 1} never came into the room")
            option.performClick()
        }
        assertEquals(3, asked.size, "an option did not answer")
        assertComposerClear()
    }

    // ------------------------------------------------------------------------- guards

    @Test
    fun `a short command needs no scroll and draws as it did`() = cover {
        val answers = mutableListOf<String>()
        phone(deviceRoom) { AgentCard(request("r1", "ls -la /srv/work/app"), answers) }
        val allow = onNodeWithTag("agentRequest.allow")
        onNodeWithTag("agentRequest.body.more").assertDoesNotExist()
        onNodeWithTag("agentRequest.scroll").assertDoesNotExist()
        allow.assertIsEnabled()
        assertTrue(whole(allow) && whole(onNodeWithTag("agentRequest.deny")), "the buttons of a short request are not on screen")
        val card = onNodeWithTag(CARD).fetchSemanticsNode().boundsInRoot
        assertTrue(card.bottom < room().bottom - 4f, "a short request fills the room")
        val head = top("agentRequest.headline")
        swipeLow(onNodeWithTag(CARD))
        assertEquals(head, top("agentRequest.headline"), 1f, "a card that fits moved")
        allow.performClick()
        assertEquals(listOf("r1 true"), answers)
        assertComposerClear()
    }

    @Test
    fun `the AskUserQuestion card of 12-04 reaches every option and its Answer button`() = cover {
        val asked = mutableListOf<JsonObject>()
        phone(deviceRoom) { AskCard(ask1204(), asked) }
        val stack = onNodeWithTag(ROOM)
        for ((k, label) in optionLabels.withIndex()) {
            val option = onNodeWithText("${k + 1}.  $label")
            assertTrue(until(step = { dragUp(stack) }) { whole(option) }, "option ${k + 1} never came into the room")
            option.performClick()
        }
        assertEquals(3, asked.size, "an option did not answer")
        val other = onNodeWithText("Other…")
        assertTrue(until(step = { dragUp(stack) }) { whole(other) }, "Other… never came into the room")
        other.performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextInput("Neither, keep both for now")
        val answer = onNodeWithText("Answer")
        assertTrue(until(step = { dragUp(stack) }) { whole(answer) && answer.enabled() }, "the Answer button never came into the room")
        answer.performClick()
        assertEquals(4, asked.size, "Answer did not answer")
        assertComposerClear()
    }

    private companion object {
        const val ROOM = "test.room"
        const val COMPOSER = "test.composer"
        const val CARD = "agentRequest"

        /** The command's own fold, the scroll inside the card: "over the command" means here. */
        const val FOLD = "agentRequest.body.scroll"
    }
}
