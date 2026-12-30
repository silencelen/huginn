package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.silencelen.huginn.data.Chat
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.desktop.ui.common.ChatVerbs
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** In the desktop's lists the name wins as well, and a row keeps its height while the words around the name change. */
@OptIn(ExperimentalTestApi::class)
class ListRowNamesDesktopTest {
    private val now = System.currentTimeMillis() / 1000
    private val sessionVerbs = SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {})
    private val chatVerbs = ChatVerbs({}, {}, {}, {}, {})
    private fun session(name: String) = Session(name = name, state = "running", title = "Seeds for the spring", activityAt = now - 720, contextPercent = 48)

    private fun ComposeUiTest.pane(width: Int, content: @Composable () -> Unit) {
        setContent { HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) { Box { Box(Modifier.width(width.dp).height(700.dp)) { content() } } } }
        waitForIdle()
    }

    private fun ComposeUiTest.at(text: String): Pair<Rect, TextLayoutResult> {
        val n = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val got = mutableListOf<TextLayoutResult>()
        n.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(got)
        return Rect(n.positionInRoot, n.size.toSize()) to got.first()
    }

    @Test
    fun `a session's name is cut only when it is longer than the whole row`() {
        for (width in listOf(230, 260, 320)) for (letters in listOf(6, 20, 24, 28, 60)) for (what in listOf("plain", "compacting", "restarting")) runComposeUiTest {
            val name = "n".repeat(letters)
            val row = session(name).let {
                when (what) { "compacting" -> it.copy(compacting = true); "restarting" -> it.copy(runtime = SessionRuntime(restarting = true)); else -> it }
            }
            pane(width) { SessionsList(listOf(row), true, null, Selection(), {}, {}, {}, sessionVerbs) }
            val (place, layout) = at(name)
            val room = width - 24f - 16f
            assertTrue(!layout.isLineEllipsized(0) || place.width > room - 12f, "$width, $letters letters, $what: cut to ${place.width} of $room")
            val (age, whole) = at("12m")
            assertTrue(!age.overlaps(place) && !whole.isLineEllipsized(0) && whole.getLineRight(0) <= age.width + 1f && age.right <= width - 11f, "$width, $letters, $what: the age at $age, the name at $place")
        }
    }

    @Test
    fun `the row below stays where it is while the one above compacts, restarts and grows older`() {
        for (width in listOf(230, 320)) for (letters in listOf(6, 26, 30, 34, 60)) runComposeUiTest {
            var top by mutableStateOf(session("n".repeat(letters)))
            val first = top
            pane(width) { SessionsList(listOf(top, session("orchard")), true, null, Selection(), {}, {}, {}, sessionVerbs) }
            val seen = mutableMapOf<String, Float>()
            fun look(what: String, s: Session) { top = s; waitForIdle(); seen[what] = at("orchard").first.top }
            look("12m", first)
            look("now", first.copy(activityAt = now + 60))
            look("a year", first.copy(activityAt = now - 364 * 86_400L))
            look("no context", first.copy(contextPercent = null))
            look("full", first.copy(contextPercent = 100))
            look("waiting", first.copy(state = "idle"))
            look("compacting", first.copy(compacting = true))
            look("restarting", first.copy(runtime = SessionRuntime(restarting = true)))
            assertEquals(1, seen.values.toSet().size, "$width, $letters letters: $seen")
        }
    }

    @Test
    fun `nothing on the line under a name is cut in the middle of a figure`() {
        for (width in listOf(230, 260, 320)) for (letters in listOf(6, 30)) for (what in listOf("plain", "compacting", "restarting")) runComposeUiTest {
            val row = session("n".repeat(letters)).let {
                when (what) { "compacting" -> it.copy(compacting = true); "restarting" -> it.copy(runtime = SessionRuntime(restarting = true)); else -> it }
            }
            pane(width) { SessionsList(listOf(row), true, null, Selection(), {}, {}, {}, sessionVerbs) }
            for (n in onAllNodesWithText("ctx 48%", useUnmergedTree = true).fetchSemanticsNodes()) {
                val got = mutableListOf<TextLayoutResult>()
                n.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(got)
                val needs = got.first().multiParagraph.maxIntrinsicWidth
                assertTrue(needs <= n.size.width + 1f, "$width, $letters letters, $what: ${n.size.width} for $needs")
            }
        }
    }

    @Test
    fun `a chat's title has the row to itself when it needs it, and its age stands with what was said`() = runComposeUiTest {
        val title = "Seeds for the spring and for the summer after it"
        val chats = listOf(Chat(id = "c1", title = title, lastSnippet = "The beans go in after the frost", updatedAt = now - 720, mode = "act", host = "d1", hostName = "garden"))
        pane(320) { ChatsList(chats, true, null, Selection(), {}, {}, {}, verbs = chatVerbs) }
        val (place, _) = at(title)
        assertTrue(place.width > 320f - 40f - 12f, "$place")
        assertTrue(at("12m").first.top >= place.bottom - 1f)
        assertTrue(!at("12m").first.overlaps(at("act").first))
    }
}
