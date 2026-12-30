package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.AlwaysAllowed
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.HeldMessage
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.data.ServerClock
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.data.TypingState
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is lost or left unsaid: a long message that is taken back, and an answer after the time. */
@OptIn(ExperimentalTestApi::class)
class AskingReviewCardTest {
    private val book = QueuedDraftBook()
    private val field = mutableListOf<String>()
    private val long = "water the orchard " + "and the roses ".repeat(400)
    private val now = 1_760_000_000_000L

    private fun ComposeUiTest.takenBack(held: HeldMessage, whole: suspend (String) -> String, answer: suspend (String) -> QueueEditResult) {
        val queue = mutableStateOf<CcQueue?>(null)
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                val on = rememberQueuedMessages("s", chat = false, onDelete = answer, onEdit = { _, _ -> error("not asked for") }, polled = queue, book = book,
                    onTakeBack = { _, words -> field += words }, onWhole = whole)
                CompositionLocalProvider(LocalQueuedMessages provides on) {
                    Column(Modifier.width(390.dp)) {
                        QueuedEdits.withQueued(emptyList(), on.queue).forEach { ev -> key(ev.seq) { TranscriptEventItem(ev, onCopy = {}) } }
                        QueuedEditNotes(on, onCopy = {})
                    }
                }
            }
        }
        book.holds("s", TypingState(queued = 1, blockedBy = "attention", held = listOf(held)), now)
        waitForIdle()
        onAllNodesWithText("Take back", useUnmergedTree = true)[0].performClick()
        repeat(40) { mainClock.advanceTimeBy(1_000); waitForIdle() }
    }

    private fun ComposeUiTest.cutWithoutAWord() {
        val said = onAllNodes(SemanticsMatcher("words") { true }, useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        assertTrue(field.none { it.length < long.length } || said.any { "cut" in it || "first part" in it || "beginning" in it || "not all" in it },
            "${field.map { it.length }} of ${long.length} characters came back, the rest is gone, and all that is said is $said")
    }

    /** The list has the first 4,000 characters. The rest is asked for before it is deleted; where that fails it is deleted all the same. */
    @Test fun `a long message is not taken out while only its beginning is here`() = runComposeUiTest {
        val asked = mutableListOf<String>()
        takenBack(HeldMessage(id = "aaaaaaaaaaaa", text = long.take(4_000), textLength = long.length, textCut = true, sentAt = now, canChange = true),
            whole = { error("no answer") },
            // The first one did it, and its answer was lost on the way.
            answer = { asked += it; if (asked.size == 1) error("the connection broke") else QueueEditResult(ok = false, result = "unknown", reason = "taken-back", error = "e") })
        cutWithoutAWord()
    }

    /** Of one that the server is not sure of nobody asks for the rest at all, though only this list has it. */
    @Test fun `nor one that the server is not sure of`() = runComposeUiTest {
        val asked = mutableListOf<String>()
        takenBack(HeldMessage(id = "aaaaaaaaaaaa", text = long.take(4_000), textLength = long.length, textCut = true, sentAt = now, unsure = true),
            whole = { long },
            answer = { asked += it; if (asked.size == 1) error("the connection broke") else QueueEditResult(ok = false, result = "unknown", reason = "taken-back", error = "e") })
        cutWithoutAWord()
    }

    /** "Time is up", and under it a filled "Yes" that can be pressed: the server may take it still, or refuse it. The card says neither. */
    @Test fun `once the time is up the card says what a press does now`() = runComposeUiTest {
        val wall = 1_800_000_000_000L
        val q = SessionQuestion(id = "a", kind = "permission", toolName = "Bash", fingerprint = "fa", bound = true, waitsUntil = wall - 1_000,
            input = buildJsonObject { put("command", JsonPrimitive("npm test")) })
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                CompositionLocalProvider(LocalServerClock provides ServerClock({ wall }, { wall }, sleeps = false)) {
                    Box(Modifier.fillMaxWidth().heightIn(max = 560.dp)) { QuestionCard(question = q, maxHeight = 560.dp, onAnswer = {}) }
                }
            }
        }
        mainClock.advanceTimeBy(200)
        assertTrue(onAllNodesWithText(WaitWords.OVER, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        val said = onAllNodesWithText("", substring = true, useUnmergedTree = true).fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        assertTrue(said.any { Regex("too late|may not count|blocked", RegexOption.IGNORE_CASE).containsMatchIn(it) }, "$said")
    }

    /**
     * Twice the text size in a window 320 dp wide: of the command nothing may be in view. Then the card has to say so over its "Yes", and
     * the same of what "Always allow" allows.
     */
    @Test fun `with large letters in a narrow window nothing is asked for that is neither shown nor said`() {
        val wrong = mutableListOf<String>()
        for (scale in listOf(1.5f, 2f)) for (high in listOf(200, 260, 320, 420, 560)) for (words in listOf("rm -rf old", "echo start\nrm -f \"\$NONE\"/home/*\necho end", "rm -rf \u05D0\u05D1\u05D2 " + "a/".repeat(900))) {
            runSkikoComposeUiTest(Size(640f, 1400f), Density(2f, scale)) {
                val wall = 1_800_000_000_000L
                val q = SessionQuestion(id = "a", kind = "permission", toolName = "Bash", fingerprint = "fa", bound = true, waitsUntil = wall + 100_000,
                    input = buildJsonObject { put("command", JsonPrimitive(words)) },
                    suggestions = listOf(buildJsonObject { put("type", JsonPrimitive("addRules")) }),
                    always = AlwaysAllowed(true, "\u201CAlways allow\u201D also allows, from now on:", listOf("commands that begin with \u201Crm\u201D, until this session ends")))
                mainClock.autoAdvance = false
                setContent {
                    HuginnTheme(darkTheme = true) {
                        CompositionLocalProvider(LocalServerClock provides ServerClock({ wall }, { wall }, sleeps = false)) {
                            Box(Modifier.fillMaxWidth().heightIn(max = high.dp)) { QuestionCard(question = q, maxHeight = high.dp, onAnswer = {}) }
                        }
                    }
                }
                repeat(10) { mainClock.advanceTimeBy(200) }
                val said = onAllNodesWithText("", substring = true, useUnmergedTree = true).fetchSemanticsNodes().filter { it.boundsInRoot.height > 8 }
                    .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString(" | ") { it.text }
                val what = "$high dp, text $scale, ${words.length} characters"
                val hint = Regex("not (all )?shown", RegexOption.IGNORE_CASE).containsMatchIn(said)
                if (onAllNodesWithTag("question.yes").fetchSemanticsNodes().any { it.boundsInRoot.height > 0 } && words.lines().first().take(6) !in said && !hint) wrong += "$what: nothing of the command: $said"
                if (onAllNodesWithTag("question.yes.always").fetchSemanticsNodes().any { it.boundsInRoot.height > 0 } && "until this session ends" !in said && !hint) wrong += "$what: nothing of what always allows: $said"
            }
        }
        assertEquals(emptyList(), wrong.toList())
    }
}
