package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionAsks
import com.silencelen.huginn.desktop.ui.common.Selection
import com.silencelen.huginn.desktop.ui.common.SessionVerbs
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The row of a session that asks says what it asks, in the narrowest list, too. */
@OptIn(ExperimentalTestApi::class)
class AskingRowTest {
    private val verbs = SessionVerbs(open = {}, rename = {}, interrupt = {}, copyName = {}, compact = {}, softEnd = {}, archive = {}, kill = {})
    private val title = "Watering schedule for the greenhouse and the orchard"
    private val question = "Bash: node tools/check-watering.js --all"
    private val asks = SessionAsks(text = question, since = System.currentTimeMillis() - 60_000)
    private fun session(asks: SessionAsks? = this.asks, state: String = "attention") =
        Session(name = "greenhouse", title = title, state = state, activityAt = System.currentTimeMillis() / 1000 - 120, contextPercent = 91, bgShells = 1, bgAgents = 2, asks = asks, preview = listOf("node"))

    private fun rows(wide: Int, scale: Float, vararg of: Session, look: ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent {
            HuginnTheme(darkTheme = true, textScale = scale) {
                Box(Modifier.width(wide.dp)) { SessionsList(of.toList(), true, null, Selection(), {}, {}, {}, verbs) }
            }
        }
        waitForIdle()
        look()
    }

    /** How many letters of [text] are seen. */
    private fun ComposeUiTest.seen(text: String): Int {
        val n = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val drawn = mutableListOf<TextLayoutResult>().also { n.config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(it) }.first()
        assertEquals(1, drawn.lineCount)
        return if (drawn.isLineEllipsized(0)) drawn.getLineEnd(0, visibleEnd = true) else text.length
    }
    private fun ComposeUiTest.count(text: String) = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().count { it.layoutInfo.isPlaced }
    private fun ComposeUiTest.top(text: String) = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `the question has the line and the title gives way`() {
        for ((wide, scale) in listOf(240 to 1f, 300 to 1f, 300 to 1.5f, 420 to 1f)) rows(wide, scale, session()) {
            assertEquals(0, count(title), "$wide dp at $scale")
            val letters = seen(question)
            assertTrue(letters >= if (scale > 1f || wide < 300) 14 else 24, "$letters letters of the question in $wide dp at $scale")
            assertTrue(top("greenhouse") < top(question), "the name comes first")
        }
    }

    @Test
    fun `where there is room for both, both are there`() {
        rows(900, 1f, session()) { assertEquals(title.length to question.length, seen(title) to seen(question)) }
        // The question whole, and of the title what fits.
        rows(480, 1f, session()) { assertEquals(question.length, seen(question)); assertTrue(count(title) == 0 || seen(title) >= 10, "${seen(title)}") }
        rows(300, 1f, session(), session(SessionAsks(text = "Bash: ls", since = asks.since)).copy(name = "peas", title = "Pears")) {
            assertEquals(5 to 8, seen("Pears") to seen("Bash: ls"))
            assertTrue(seen(question) > 20)
        }
    }

    @Test
    fun `a session that works has its title as before`() = rows(300, 1f, session(asks = null, state = "running")) { assertEquals(1, count(title)) }

    @Test
    fun `a row is as high whether it asks or not`() {
        val last = Session(name = "last", state = "idle")
        for (scale in listOf(1f, 1.5f)) {
            val under = listOf(session(), session().copy(title = null), session(asks = null, state = "running")).map { s -> var at = 0f; rows(300, scale, s, last) { at = top("last") }; at }
            assertEquals(1, under.distinct().size, "$under at $scale")
        }
    }
}
