package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.GraphAgent
import com.silencelen.huginn.data.GraphNode
import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** What somebody has under their hands on Overview stays there when an answer comes. */
@OptIn(ExperimentalTestApi::class)
class OverviewReviewDrawnTest {
    private val now = 1_788_188_400_000L
    private fun graph(active: Boolean, blocks: Int = 40) = SessionGraph(
        generatedAt = now / 1000, totals = GraphTotals(wallMs = 3_600_000, turns = 7), rate = GraphRate(tokensPerMin10 = 18_100, activeRecently = active),
        nodes = (0 until blocks).map { GraphNode("n$it", "action", label = "block $it") },
    )
    private var held by mutableStateOf<SessionGraph?>(null)
    private var standing by mutableStateOf(MapStanding())
    private val list = LazyListState()

    private fun drawn(look: androidx.compose.ui.test.ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme {
                SessionOverviewView(null, held, null, now, "goal", "", SessionMetaSaver.State.IDLE, OverviewDensity.COMPACT, {}, {}, {}, standing = standing, listState = list)
            }
        }
        mainClock.advanceTimeBy(500)
        look()
    }

    @Test
    fun `whoever writes a goal goes on writing when the session comes to rest`() { held = graph(true); drawn {
        onNodeWithText("goal").performClick(); mainClock.advanceTimeBy(200)
        onNodeWithText("goal").assertIsFocused()
        held = graph(false); mainClock.advanceTimeBy(500)
        onAllNodesWithText("Pace").assertCountEquals(0)
        onNodeWithText("goal").assertIsFocused()
    } }

    @Test
    fun `and when two answers are lost`() { held = graph(false); drawn {
        onNodeWithText("goal").performClick(); mainClock.advanceTimeBy(200)
        onNodeWithText("goal").assertIsFocused()
        standing = MapStanding(unanswered = true, numbersFromMs = now - 60_000); mainClock.advanceTimeBy(500)
        onNodeWithText("Numbers from 1m ago. The server has not answered since.").assertExists()
        onNodeWithText("goal").assertIsFocused()
    } }

    @Test
    fun `an open block stays open, and shows what is new in it`() { held = graph(false, 3); drawn {
        onNodeWithText("block 1").performClick(); mainClock.advanceTimeBy(1_000)
        onAllNodesWithText("block 1").assertCountEquals(2)
        val g = graph(true, 5)
        held = g.copy(nodes = g.nodes.map { if (it.id == "n1") it.copy(agents = listOf("a1")) else it }, agents = listOf(GraphAgent("a1", description = "Looks at the rows", spawnNodeId = "n1", status = "running")))
        mainClock.advanceTimeBy(1_000)
        onAllNodesWithText("block 1").assertCountEquals(2)
        onNodeWithText("Looks at the rows", substring = true).assertExists()
    } }

    /** "Numbers from 3h ago", and in the same breath "2 live": the figure is taken from the totals, past [OverviewFacts.agentsNow]. */
    @Test
    fun `agents of three hours ago are not told as live beside the line that says how old the numbers are`() {
        val g = graph(true)
        held = g.copy(totals = g.totals.copy(agentCount = 3, activeAgents = 2)); standing = MapStanding(unanswered = true, numbersFromMs = now - 3 * 3_600_000)
        drawn {
            onNodeWithText("Numbers from 3h ago. The server has not answered since.").assertExists()
            onAllNodesWithText("live", substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun `the block at the top of the window stays there when news come`() { held = graph(true, 200); drawn {
        val at = 60
        runOnUiThread { list.requestScrollToItem(at) }
        mainClock.advanceTimeBy(500)
        val top = list.layoutInfo.visibleItemsInfo.first().key
        held = graph(false, 203); standing = MapStanding(); mainClock.advanceTimeBy(500)
        assertEquals(top, list.layoutInfo.visibleItemsInfo.first().key)
    } }
}
