package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.GraphAgent
import com.silencelen.huginn.data.GraphNode
import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.ui.GraphLayout
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/** Overview while its answers come in: what is written, where the list stands, what is open, and lines that are laid out later. */
@OptIn(ExperimentalTestApi::class)
class OverviewUnderHandsTest {
    private val now = 1_788_188_400_000L
    private val agent = GraphAgent("a1", description = "Looks at the rows", spawnNodeId = "n1", status = "running")
    private fun graph(active: Boolean, blocks: Int = 40, ts: Long = 0) = SessionGraph(
        generatedAt = now / 1000, totals = GraphTotals(wallMs = 3_600_000, turns = 7, agentCount = 1, activeAgents = 1), rate = GraphRate(tokensPerMin10 = 18_100, activeRecently = active),
        nodes = (0 until blocks).map { GraphNode("n$it", "action", ts = ts + it, label = "block $it", agents = if (it == 1) listOf("a1") else emptyList()) }, agents = listOf(agent),
    )
    private var held by mutableStateOf<SessionGraph?>(null)
    private var standing by mutableStateOf(MapStanding())
    private var layout by mutableStateOf<GraphLayout.Result?>(null)
    private var goals by mutableStateOf("")
    private var unavailable by mutableStateOf<String?>(null)
    private val list = LazyListState()

    private fun drawn(look: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme {
                SessionOverviewView(null, held, null, now, goals, "", SessionMetaSaver.State.IDLE, OverviewDensity.COMPACT, { goals = it }, {}, {}, unavailable = unavailable, standing = standing, listState = list, layout = layout)
            }
        }
        mainClock.advanceTimeBy(500)
        look()
    }
    private fun ComposeUiTest.news(what: () -> Unit) { what(); mainClock.advanceTimeBy(500) }

    @Test
    fun `whatever comes and goes above it, a goal is written on where it was`() { held = graph(true); drawn {
        onNodeWithText("What this run is for").performClick(); mainClock.advanceTimeBy(200)
        val all = listOf<() -> Unit>(
            { held = graph(false) }, { standing = MapStanding(unanswered = true, numbersFromMs = now - 60_000) }, { standing = MapStanding(); held = graph(true) },
            { held = null; unavailable = "no transcript recorded" }, { unavailable = null }, { held = graph(true, 3) }, { held = graph(false, 200) },
        )
        for ((i, one) in all.withIndex()) {
            onAllNodes(hasSetTextAction())[0].performTextInput("$i")
            news(one)
            onAllNodes(hasSetTextAction())[0].assertIsFocused()
        }
        assertEquals("0123456", goals)
    } }

    @Test
    fun `a line that comes above the first one is seen at the top, and moves nobody further down`() { held = graph(false, 200); drawn {
        news { standing = MapStanding(unanswered = true, numbersFromMs = now - 60_000) }
        onNodeWithText("Numbers from 1m ago.", substring = true).assertIsDisplayed()
        assertEquals(0 to 0, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
        news { standing = MapStanding() }
        assertEquals(0 to 0, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
        news { runOnUiThread { list.requestScrollToItem(0, 10) } }
        val at = list.layoutInfo.visibleItemsInfo.first().let { it.key to it.offset }
        news { standing = MapStanding(unanswered = true, numbersFromMs = now - 60_000) }
        assertEquals(at, list.layoutInfo.visibleItemsInfo.first().let { it.key to it.offset }, "ten pixels down is further down")
    } }

    /** The transcript was shortened: another block has the number now. The one that is read stays on the sheet. */
    @Test
    fun `an open block that is gone, or another one by now, stays as it was read`() { held = graph(false, 3); drawn {
        news { onNodeWithText("block 2").performClick() }
        news { held = graph(false, 2) }
        onAllNodesWithText("block 2").assertCountEquals(1)
        news { held = graph(false, 3, ts = 900).let { g -> g.copy(nodes = g.nodes.map { it.copy(label = "another ${it.id}") }) } }
        onAllNodesWithText("block 2").assertCountEquals(1)
        onAllNodesWithText("another n2").assertCountEquals(1)
    } }

    @Test
    fun `an agent of hours ago was working, and is not said to be`() { held = graph(false, 3); drawn {
        news { onNodeWithText("block 1").performClick() }
        onNodeWithText("working").assertExists()
        news { standing = MapStanding(numbersFromMs = now - 3 * 3_600_000) }
        onNodeWithText("was working").assertExists()
        onAllNodesWithText("working").assertCountEquals(0)
    } }

    @Test
    fun `the lines that are handed in are drawn, not made anew`() { held = graph(false, 3); layout = GraphLayout.layout(graph(false, 3)); drawn {
        news { held = graph(false, 5) }
        onAllNodesWithText("block 4").assertCountEquals(0)
        onNodeWithText("block 2").assertExists()
        news { layout = GraphLayout.layout(held!!) }
        onNodeWithText("block 4").assertExists()
    } }
}
