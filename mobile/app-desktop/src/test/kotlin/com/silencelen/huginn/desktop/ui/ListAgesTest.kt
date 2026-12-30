package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ArchivedSession
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.ui.AgeClock
import com.silencelen.huginn.ui.LocalAgeClock
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** The ages in the desktop's lists go on while nothing comes from the server, and no row moves for it. */
@OptIn(ExperimentalTestApi::class)
class ListAgesTest {
    private val verbs = SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {})
    private val chatVerbs = ChatVerbs({}, {}, {}, {}, {})
    private val start = 1_760_000_000L

    private fun ComposeUiTest.count(words: String) = onAllNodesWithText(words, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun ComposeUiTest.box(words: String) = onNodeWithText(words, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun ComposeUiTest.pass(sec: Int) { repeat(sec) { mainClock.advanceTimeBy(1_000) } }

    private fun list(content: @androidx.compose.runtime.Composable () -> Unit, test: ComposeUiTest.(AgeClock) -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        val clock = AgeClock { start * 1000 + mainClock.currentTime }
        setContent {
            LaunchedEffect(clock) { clock.runs() }
            CompositionLocalProvider(LocalAgeClock provides clock) { HuginnTheme(darkTheme = true) { Box(Modifier.width(300.dp)) { content() } } }
        }
        mainClock.advanceTimeBy(100)
        test(clock)
    }

    private val sessions = listOf(
        Session(name = "orchard", title = "Trees", state = "running", activityAt = start - 130),
        Session(name = "meadow", title = "Grass", state = "idle", activityAt = start - 3 * 3600 - 60),
        Session(name = "pond", state = "idle", activityAt = start - 9 * 86_400),
    )

    @Test
    fun `a session's age goes on and no row moves`() = list({ SessionsList(sessions, true, null, Selection(), {}, {}, {}, verbs) }) { clock ->
        assertEquals(listOf(1, 1, 1), listOf("2m", "3h", "9d").map { count(it) })
        val before = listOf("orchard", "Trees", "meadow", "Grass", "pond").map { box(it) }
        val looked = clock.looked
        pass(40)
        assertEquals(listOf(1, looked), listOf(count("2m"), clock.looked), "nothing to say yet")
        pass(15)
        assertEquals(listOf(0, 1, 1, 1), listOf("2m", "3m", "3h", "9d").map { count(it) })
        pass(600)
        assertEquals(listOf(1, 1, 1), listOf("13m", "3h", "9d").map { count(it) })
        assertEquals(before, listOf("orchard", "Trees", "meadow", "Grass", "pond").map { box(it) })
        assertEquals(looked + 11, clock.looked, "once for each minute that is said")
    }

    @Test
    fun `a chat's age and that of an archived session go on`() {
        list({ ChatsList(listOf(Chat(id = "c1", title = "Seeds", updatedAt = start - 50)), true, null, Selection(), {}, {}, {}, verbs = chatVerbs) }) {
            assertEquals(1, count("now"))
            pass(20)
            assertEquals(1, count("1m"))
        }
        val kept = ArchivedSession(id = "a1", tmuxName = "barn", title = "Barn", archivedAt = start - 100)
        list({ com.silencelen.huginn.ui.ArchivedSessionsSection(rows = listOf(kept), nowMs = start * 1000, expanded = true, onToggle = {}, onRevive = {}, onCopyResume = {}, onDelete = {}, onOpenLive = {}) }) {
            assertEquals(1, onAllNodesWithText("archived 1m ago", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
            pass(30)
            assertEquals(1, onAllNodesWithText("archived 2m ago", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }
}
