package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.AlwaysAllowed
import com.silencelen.huginn.data.ServerClock
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.data.WholePlan
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Until when a question waits, a plan that came cut, and what "Always allow" allows, on the card. */
@OptIn(ExperimentalTestApi::class)
class CardWaitTest {
    private val sent = mutableListOf<String>()
    private var now = 1_000_000L
    private var wall = 1_800_000_000_000L
    private val until = 1_800_000_110_000L
    private var looks = 0
    private val shown = MutableStateFlow(true)
    private val clock = ServerClock({ looks++; wall }, { looks++; wall }, sleeps = false)
    private var on by mutableStateOf<SessionQuestion?>(null)
    private var end by mutableStateOf<QuestionEnd?>(null)
    private var whole: suspend (SessionQuestion) -> WholePlan = { error("nobody asked for that") }

    private fun bash(id: String = "a", waits: Long? = null) = SessionQuestion(id = id, kind = "permission", toolName = "Bash", fingerprint = "f$id", bound = true, waitsUntil = waits,
        input = buildJsonObject { put("command", JsonPrimitive("npm test $id")) })
    private fun plan(text: String, length: Int) = SessionQuestion(id = "p", kind = "plan", toolName = "ExitPlanMode", fingerprint = "fp", bound = true, planCut = true, planLength = length,
        input = buildJsonObject { put("plan", JsonPrimitive(text)) })

    private fun card(first: SessionQuestion?, room: Dp = 560.dp, density: Density = Density(2.625f), light: Boolean = false, planOpen: Boolean = true, block: SkikoComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(1080f, 2520f), density) {
        on = first
        // A countdown looks at the clock for as long as it is there: the time goes only as far as it is told, or nothing is ever idle.
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = !light) {
                CompositionLocalProvider(LocalPressClock provides { now }, LocalServerClock provides clock, LocalScreenShown provides shown) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth())
                        Box(Modifier.fillMaxWidth().heightIn(max = room)) {
                            PinnedCards {
                                end?.let { QuestionEndCard(it) { end = null } }
                                on?.let { q -> BoxWithConstraints { QuestionCard(question = q, maxHeight = maxHeight, planOpen = planOpen, wholePlan = whole, onAnswer = { b -> sent += "${q.id} $b" }) } }
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(60.dp))
                    }
                }
            }
        }
        frames()
        block()
    }

    private fun SkikoComposeUiTest.count(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun SkikoComposeUiTest.says(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun SkikoComposeUiTest.said() = onNodeWithTag("question.waits", useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
    private fun SkikoComposeUiTest.place(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun SkikoComposeUiTest.frames() = mainClock.advanceTimeBy(100)
    private fun SkikoComposeUiTest.goes(ms: Long) { wall += ms; now += ms; mainClock.advanceTimeBy(ms) }

    @Test fun `it says until when it waits and a reader hears it twice in all`() = card(bash(waits = until)) {
        val heard = mutableListOf(said())
        repeat(24) { goes(5_000); heard += said() }
        assertEquals(2, heard.distinct().size, "$heard")
        assertTrue(heard.first().startsWith("Waits until ") && "left" !in heard.first(), heard.first())
        assertEquals(WaitWords.OVER_BUT, heard.last())
    }

    @Test fun `the end that is known later and the countdown move nothing and hold no press up`() {
        for (d in listOf(Density(2.625f), Density(2.625f, 1.3f), Density(2.625f, 2f))) {
            sent.clear(); wall = 1_800_000_000_000L
            card(bash(), density = d) {
                goes(1_000)
                val was = place("question.yes")
                val top = place("question.waits").top
                on = bash(waits = until)
                frames()
                assertEquals(was, place("question.yes"))
                now += 20                                    // the finger was on its way
                onNodeWithTag("question.yes").performTouchInput { down(center); up() }
                frames()
                assertEquals(1, sent.size, "font ${d.fontScale}: the new line took the press")
                repeat(23) {
                    goes(5_000)
                    assertEquals(was, place("question.yes"))
                    assertEquals(top, place("question.waits").top)
                    onNodeWithTag("question.yes").performTouchInput { down(center); up() }
                    frames()
                }
                assertEquals(24, sent.size)
                assertEquals(WaitWords.OVER_BUT, said())
            }
        }
    }

    @Test fun `a device that is five minutes behind shows the right rest`() {
        clock.startsWith(-300_000)
        card(bash(waits = until - 300_000)) {
            goes(105_000)
            assertTrue(said().startsWith("Waits until"), said())
            goes(10_000)
            assertEquals(WaitWords.OVER_BUT, said())
        }
    }

    /** A card can stand there for hours after its time, and behind a screen that is off. */
    @Test fun `it looks at the clock only while that can change what it says and somebody sees it`() = card(bash(waits = until)) {
        fun looksIn(ms: Long): Int { val was = looks; repeat((ms / 1_000).toInt()) { goes(1_000) }; return looks - was }
        assertTrue(looksIn(10_000) > 0)
        shown.value = false
        looksIn(1_000)
        assertEquals(0, looksIn(60_000), "with the screen off")
        val was = said()
        shown.value = true
        frames()
        assertTrue(was != said() || was.startsWith("Waits until"), said())
        assertTrue(looksIn(10_000) > 0, "it did not go on once the screen was on again")
        looksIn(60_000)
        assertEquals(WaitWords.OVER_BUT, said())
        assertEquals(0, looksIn(120_000), "after its end")
    }

    /** The clock was wrong, and the next answer of the server says so. */
    @Test fun `time that was up too soon is given back`() = card(bash(waits = until)) {
        clock.heard(until + 5_000)
        frames()
        assertEquals(WaitWords.OVER_BUT, said())
        repeat(2) { goes(2_000); clock.heard(wall) }
        frames()
        assertTrue(said().startsWith("Waits until"), said())
    }

    @Test fun `once its time is up a filled yes no longer says that all is well`() {
        for (font in listOf(1f, 2f)) {
            wall = 1_800_000_000_000L
            card(bash(waits = until), density = Density(2.625f, font)) {
                fun inside() = onNodeWithTag("question.yes").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 6] }
                val filled = inside()
                val was = listOf("question.yes", "question.no", "question.waits").map { place(it) }
                goes(111_000); frames(); frames()
                assertTrue(filled != inside(), "font $font: it is as it was")
                assertEquals(was, listOf("question.yes", "question.no", "question.waits").map { place(it) }, "font $font: something moved")
                sent.clear()
                onNodeWithTag("question.yes").performClick()
                frames()
                assertEquals(1, sent.size, "it can still be pressed")
            }
        }
    }

    @Test fun `what became of it stands in its place until it is closed`() = card(null) {
        end = QuestionEnd("a", "Bash: npm test", until, QuestionEnd.How.UNANSWERED)
        frames()
        assertEquals(1, says("it did not run"))
        assertEquals(1, says("Bash: npm test"))
        onNodeWithTag("question.end.close").performClick()   // meant for what stood here before
        frames()
        assertEquals(1, count("question.end"))
        goes(1_000)
        onNodeWithTag("question.end.close").performClick()
        frames()
        assertEquals(0, count("question.end"))
    }

    @Test fun `a plan that is cut says how long it is and offers all of it before a yes`() {
        val start = "# Plan\n\nMove the orchard."
        val all = "$start\n\n" + (1..60).joinToString("\n\n") { "Step $it: dig." } + "\n\nThe very end."
        whole = { q -> assertEquals("p", q.id); WholePlan("p", "fp", all, 23_456, false) }
        card(plan(start, 23_456)) {
            goes(1_000)
            assertEquals(2, says("about 12 pages"), "under the plan and over the answers")
            val yes = place("question.yes")
            assertTrue(place("question.plan.whole").let { w -> w.top < yes.top || w.left < yes.left })
            onNodeWithTag("question.plan.whole").performClick()
            frames()
            assertEquals(1, says("The very end."))
            // It has done its work and stays: without it "Yes" would come to where "No" was.
            onNodeWithTag("question.plan.whole").assertIsNotEnabled()
            assertEquals(yes, place("question.yes"))
            // Not read to its end yet, and a tap that was on its way when it came is no answer.
            assertEquals(1, says("Scroll down"))
            onNodeWithTag("question.yes").performTouchInput { down(center); up() }
            frames()
            assertEquals(emptyList(), sent)
            goes(1_000)
            onNodeWithTag("question.yes").performTouchInput { down(center); up() }
            frames()
            assertEquals(1, sent.size)
        }
    }

    @Test fun `a plan that lay closed and is long is not read once it is there`() {
        val all = "# Move the orchard\n\n" + (1..240).joinToString("\n") { "$it. Dig out row $it, water it, and carry it over before the frost comes back." } + "\n\nThe very end."
        whole = { WholePlan("p", "fp", all, all.length, false) }
        card(plan(all.take(8_000), all.length), planOpen = false) {
            goes(1_000)
            onNodeWithTag("question.plan.whole").performClick()
            repeat(20) { frames() }
            assertEquals(1, says("The very end."))
            assertEquals(1, says("the end of the plan was not shown yet"))
        }
    }

    @Test fun `with large letters the wait takes one row or the command has none`() = card(bash(waits = until), density = Density(2.625f, 2f)) {
        frames()
        assertTrue(place("question.waits").height <= 40 * 2.625f, "${place("question.waits")}")
    }

    @Test fun `the rest of a plan that does not come or is another plan's`() {
        var answers: () -> WholePlan = { throw IllegalStateException("reset") }
        whole = { answers() }
        card(plan("# Plan", 9_000)) {
            fun press() { goes(1_000); onNodeWithTag("question.plan.whole").performClick(); frames() }
            press()
            assertEquals(1, says("could not be read"))
            assertEquals(1, count("question.plan.whole"))
            answers = { WholePlan("p", "another", "# Another plan", 9_000, false) }
            press()
            assertEquals(0, says("Another plan"))
            assertEquals(1, says("has just changed"))
            // Longer than the server gives: it still says so.
            answers = { WholePlan("p", "fp", "# Plan and more", 400_000, true) }
            press()
            assertEquals(1, says("# Plan and more") + says("Plan and more"))
            assertTrue(says("about 200 pages") >= 1)
        }
    }

    @Test fun `always allow in the words of the server`() {
        val offered = listOf(buildJsonObject { put("type", JsonPrimitive("addRules")) })
        card(bash().copy(suggestions = offered, always = AlwaysAllowed(true, "It allows, until the session ends:", listOf("npm test", "npm run build")))) {
            assertEquals(1, says("It allows, until the session ends:"))
            assertEquals(1, says("npm run build"))
            assertEquals(0, says("addRules"))
            on = bash("b").copy(suggestions = offered, always = AlwaysAllowed(false, "It is not known what this allows:", listOf("""{"type":"addRules"}""")))
            frames()
            assertEquals(1, says("It is not known what this allows:"))
            on = bash("c").copy(suggestions = offered)
            frames()
            assertEquals(1, says(AlwaysAllow.UNKNOWN))
        }
    }

    @Test fun `with large text in a low room the answers are still there`() = card(bash(waits = until), room = 260.dp, density = Density(2.625f, 2f), light = true) {
        onNodeWithTag("question.yes").assertIsDisplayed()
        onNodeWithTag("question.no").assertIsDisplayed()
    }
}
