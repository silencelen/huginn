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
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray

/** In a low room all of the answers are in sight, or none of them and a line that says so; and they are one scroll away. */
@OptIn(ExperimentalTestApi::class)
class LowRoomTest {
    private val sent = mutableListOf<String>()
    private var now = 1_000_000L
    private val rule = Json.parseToJsonElement("""[{"type":"addRules","rules":[{"toolName":"Bash","ruleContent":"npm run build:*"}],"behavior":"allow","destination":"localSettings"}]""").jsonArray.toList()
    private val question = SessionQuestion(id = "a", kind = "permission", toolName = "Bash", fingerprint = "f", bound = true, suggestions = rule,
        input = buildJsonObject { put("command", JsonPrimitive((1..400).joinToString("\n") { "echo step $it" })) })

    private class Room(val name: String, val wide: Int, val room: Dp, val density: Float, val text: Float)

    /** Phone folded and unfolded, a window of 900 by 600: with the keyboard open and without, in usual and in large text. */
    private val rooms = listOf(1f, 2f).flatMap { text -> listOf(
        Room("folded", 1080, 420.dp, 2.625f, text), Room("folded, keyboard", 1080, 220.dp, 2.625f, text), Room("folded, keyboard, a high composer", 1080, 130.dp, 2.625f, text),
        Room("narrow, keyboard", 840, 200.dp, 2.625f, text), Room("unfolded", 1916, 420.dp, 2.625f, text), Room("unfolded, keyboard", 1916, 180.dp, 2.625f, text),
        Room("window", 640, 300.dp, 1f, text), Room("window, low", 640, 150.dp, 1f, text), Room("nothing but a strip", 640, 70.dp, 1f, text),
    ) }

    private fun at(r: Room, note: String? = null, draft: QuestionDraft.() -> QuestionDraft = { this }, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(Size(r.wide.toFloat(), 2200f), Density(r.density, r.text)) {
            val on = mutableStateOf(QuestionDraft.of(question).draft())
            setContent {
                HuginnTheme(darkTheme = true) { CompositionLocalProvider(LocalPressClock provides { now }) { Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth())
                    Box(Modifier.fillMaxWidth().heightIn(max = r.room)) { PinnedCards { BoxWithConstraints {
                        QuestionCard(question = question, maxHeight = maxHeight, note = note, draft = on.value, onDraft = { on.value = it }, onAnswer = { sent += it.toString() })
                    } } }
                    Box(Modifier.fillMaxWidth().height(60.dp))
                } } }
            }
            waitForIdle()
            now += 2_000
            block()
        }

    /** The line that says so, where it is drawn. */
    private fun SkikoComposeUiTest.lines() = onAllNodesWithTag("card.more", useUnmergedTree = true).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced }

    private val answers = listOf("question.yes", "question.yes.always", "question.no")

    /** Those of the answers that somebody can see: whole, in the card's room, and nothing lies over them. */
    private fun SkikoComposeUiTest.seen(r: Room): List<String> {
        val low = 2200f - 60 * r.density
        val high = low - r.room.value * r.density
        val over = lines().map { it.boundsInRoot }
        return answers.filter { tag ->
            val it = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val at = Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat()))
            at.top >= high - 1 && at.bottom <= low + 1 && over.none { o -> o.top < at.bottom - 1 && o.bottom > at.top + 1 }
        }
    }

    @Test
    fun `all of the answers or none, and then it says so`() {
        val said = ArrayList<String>()
        for (r in rooms) for (note in listOf(null, "The server says no: this question has changed. Read it again.")) at(r, note) {
            val first = seen(r)
            said += "${r.name} at ${r.text}: ${first.size}"
            if (first.size == 3 && note == null) {
                val words = listOf("question.unseen", "question.unseen.brief").flatMap { onAllNodesWithTag(it, useUnmergedTree = true).fetchSemanticsNodes() }.filter { it.layoutInfo.isPlaced }.single()
                assertTrue(words.boundsInRoot.height >= words.size.height - 1, "${r.name} at ${r.text}: a sentence without its end: ${words.boundsInRoot} of ${words.size}")
            }
            if (first.size < 3) {
                assertEquals(emptyList(), first, "${r.name} at ${r.text}: some of the answers stand there without the others")
                assertTrue(lines().isNotEmpty(), "${r.name} at ${r.text}: nothing says that there are answers")
                // A press on that line goes to them.
                onNodeWithTag("card.more", useUnmergedTree = true).performClick()
                waitForIdle()
                if (r.room > 130.dp) assertEquals(3, seen(r).size, "${r.name} at ${r.text}: they are not there after it")
                else assertTrue("question.no" in seen(r), "${r.name} at ${r.text}: a Yes without its No")
            }
        }
        println(said.distinct().joinToString("\n"))
        assertTrue(said.count { it.endsWith(" 3") } >= 2 * 13, "$said")
    }

    @Test
    fun `the answers stay as No is pressed in a low room and what is written can be sent`() = at(Room("folded, keyboard", 1080, 220.dp, 2.625f, 2f)) {
        onNodeWithTag("question.no").performClick()
        waitForIdle()
        now += 2_000
        val send = onNodeWithTag("question.no.send").fetchSemanticsNode().boundsInRoot
        assertTrue(send.height > 40 && send.bottom <= 2200f - 60 * 2.625f, "it is not there: $send")
        onNodeWithTag("question.no.send").performClick()
        waitForIdle()
        assertEquals(1, sent.size)
    }

    @Test
    fun `a card that scrolls as one says that there is more`() = runSkikoComposeUiTest(Size(500f, 900f)) {
        val options = (1..12).joinToString(",") { """{"label":"Colour $it","description":"${"a long word about it ".repeat(6)}"}""" }
        val q = SessionQuestion(id = "c", kind = "ask", toolName = "AskUserQuestion", fingerprint = "f", bound = true, input = Json.parseToJsonElement("""{"questions":[{"question":"Which?","options":[$options]}]}""") as kotlinx.serialization.json.JsonObject)
        setContent { HuginnTheme(darkTheme = true) { Column { QuestionCard(q, maxHeight = 260.dp, onAnswer = {}) } } }
        waitForIdle()
        assertEquals(1, lines().size)
        val drawn = onAllNodes(hasText("Colour", substring = true)).fetchSemanticsNodes().map { it.boundsInRoot }.filter { it.height > 0 }
        assertTrue(drawn.isNotEmpty() && drawn.all { it.bottom <= lines().single().boundsInRoot.top }, "the line lies over an option: it would take the press meant for that")
        repeat(12) { onRoot().performTouchInput { down(Offset(300f, 200f)); repeat(5) { moveBy(Offset(0f, -40f)) }; up() } }
        waitForIdle()
        assertEquals(0, lines().size, "at the end it says so still")
    }
}
