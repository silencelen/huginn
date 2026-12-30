package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.HuginnClient
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionAsks
import com.silencelen.huginn.data.SessionQuestion
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.desktop.ui.common.SessionEndedCard
import com.silencelen.huginn.desktop.ui.common.sessionEndedCopy
import com.silencelen.huginn.ui.QueuedEdits
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.IOException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a session asks, in its row; and what a session that ended had not got yet. */
@OptIn(ExperimentalTestApi::class)
class RowQuestionTest {
    private val verbs = SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {})
    private fun bash(command: String) = SessionQuestion(id = command, kind = "permission", toolName = "Bash", fingerprint = command, bound = true,
        input = buildJsonObject { put("command", JsonPrimitive(command)) })

    private fun ComposeUiTest.count(words: String) = onAllNodesWithText(words, substring = true, useUnmergedTree = true).fetchSemanticsNodes().size

    private val session = mutableStateOf(Session(name = "orchard", state = "attention", stateSince = 5, activityAt = 7, preview = listOf("3. Tell Claude")))

    private fun ComposeUiTest.row(asks: suspend (String) -> List<SessionQuestion>) {
        // It asks again for as long as it is there: the clock goes only as far as it is told.
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                Box(Modifier.width(300.dp)) { SessionsList(listOf(session.value), true, null, Selection(), {}, {}, {}, verbs, asks = asks) }
            }
        }
        mainClock.advanceTimeBy(100)
    }

    @Test
    fun `the row follows from one question to the next`() = runComposeUiTest {
        var now = listOf(bash("npm run build"))
        var calls = 0
        row { calls++; now }
        assertEquals(1, count("Bash: npm run build"))
        mainClock.advanceTimeBy(60_000)
        assertEquals(1, calls, "it is asked again and again for the same question")
        now = listOf(bash("rm -rf dist"))
        // The list has read the session again: since the last question its terminal has moved on.
        session.value = session.value.copy(activityAt = 9)
        mainClock.advanceTimeBy(100)
        assertEquals(2, calls)
        assertEquals(0, count("npm run build"))
        assertEquals(1, count("Bash: rm -rf dist"))
    }

    @Test
    fun `an older server is asked once and a silent one again`() = runComposeUiTest {
        var calls = 0
        row { calls++; throw HuginnClient.HuginnException(404, "no such route") }
        mainClock.advanceTimeBy(60_000)
        assertEquals(1, calls)
        assertEquals(1, count("Waiting for your answer"))
    }

    @Test
    fun `one that did not answer is asked again`() = runComposeUiTest {
        var calls = 0
        row { if (++calls == 1) throw IOException("reset") else listOf(bash("ls")) }
        assertEquals(1, count("Waiting for your answer"))
        mainClock.advanceTimeBy(9_000)
        assertEquals(1, count("Bash: ls"))
    }

    @Test
    fun `the list of a newer server says it itself and nobody is asked`() = runComposeUiTest {
        var calls = 0
        val at = 1_760_000_000_000L
        session.value = session.value.copy(asks = SessionAsks(text = "Wants to run a command: npm run build", since = System.currentTimeMillis() - 60_000))
        row { calls++; listOf(bash("not this")) }
        mainClock.advanceTimeBy(60_000)
        assertEquals(listOf(0, 1, 0, 0), listOf(calls, count("Wants to run a command: npm run build"), count("not this"), count("3. Tell Claude")))
        assertEquals(1, count("since "))
        // Another one, before its terminal has moved on.
        session.value = session.value.copy(asks = SessionAsks(text = "Which database?", since = at + 9_000))
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(0, 1, 0), listOf(calls, count("Which database?"), count("npm run build")))
        // Its dialog counts down: till when is what matters then.
        session.value = session.value.copy(asks = SessionAsks(text = "Which database?", since = at, waitsUntil = System.currentTimeMillis() + 3_600_000))
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(1, 0), listOf(count("until "), count("since ")))
    }

    @Test
    fun `thirty that wait at once cost no question to the server`() = runComposeUiTest {
        var calls = 0
        mainClock.autoAdvance = false
        val all = (1..30).map { Session(name = "s$it", state = "attention", stateSince = 5, activityAt = 7, preview = listOf("3. Tell Claude"), asks = SessionAsks(text = "Asks for $it.", since = 1_760_000_000_000L + it)) }
        setContent { HuginnTheme(darkTheme = true) { Box(Modifier.width(300.dp)) { SessionsList(all, true, null, Selection(), {}, {}, {}, verbs, asks = { calls++; emptyList() }) } } }
        mainClock.advanceTimeBy(60_000)
        assertEquals(0, calls)
        assertEquals(1, count("Asks for 1."))
        assertEquals(0, count("3. Tell Claude"))
    }

    @Test
    fun `a session that ended says what it had not got`() = runComposeUiTest {
        var copied = 0
        setContent {
            HuginnTheme(darkTheme = true) {
                SessionEndedCard(sessionEndedCopy("orchard", null, null), {}, {}, {}, waiting = listOf("water the orchard"), onCopyWaiting = { copied++ })
            }
        }
        waitForIdle()
        assertEquals(1, count(QueuedEdits.LOST_LEAD))
        assertEquals(1, count("water the orchard"))
        onNodeWithText("Copy the message").performClick()
        assertEquals(1, copied)
    }
}
