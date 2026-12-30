package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.EstCost
import com.silencelen.huginn.data.GraphNode
import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.PictureSteps
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.SessionPicture
import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.data.WeekShare
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.ui.OverviewOpen
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Overview under a finger and beside a keyboard: what comes from the server moves nothing that somebody is at. */
@OptIn(ExperimentalTestApi::class)
class OverviewHandsTest {
    private val now = 1_798_545_600_000L
    private val s = now / 1000
    private val from = (s - 1_800).floorDiv(900) * 900 - 100 * 900

    /** It waited all day, but for a turn of eight minutes twelve hours ago. */
    private fun quiet(): SessionPicture {
        val turn = ((s - 12 * 3_600 - from) / 900).toInt()
        val rows = PictureSteps(from, 900, List(101) { if (it == turn) 53 else 0 }, List(101) { if (it == turn) 47 else 100 })
        return SessionPicture(s - 1_800, "wait", day = rows, life = PictureSteps(s - 20 * 86_400 - (s % 7_200), 7_200, List(240) { 50 }, List(240) { 50 }))
    }
    private fun graph(p: SessionPicture = quiet(), helpers: Int = 4) = SessionGraph(
        generatedAt = s, rate = GraphRate(tokensPerMin10 = 18_100), week = WeekShare(14.27, 1), picture = p,
        totals = GraphTotals(wallMs = 3_600_000, startedAt = s - 20 * 86_400, turns = 7_123, userMessages = 91, agentCount = helpers, estCost = EstCost(11.9), models = listOf("claude-opus-5-6")),
        nodes = (0 until 40).map { GraphNode("n$it", "action", label = "block $it") },
    )
    private var held by mutableStateOf<SessionGraph?>(null)
    private var standing by mutableStateOf(MapStanding())
    private var goals by mutableStateOf("")
    private var row by mutableStateOf<Session?>(Session("alex", state = "idle"))
    private var runtime by mutableStateOf<SessionRuntime?>(null)
    private var outcome by mutableStateOf<String?>(null)
    private val open = OverviewOpen()
    private val list = LazyListState()

    private fun drawn(wide: Int = 412, tall: Int = 900, look: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                HuginnTheme {
                    Box(Modifier.size(wide.dp, tall.dp)) {
                        SessionOverviewView(null, held, null, now, goals, "", SessionMetaSaver.State.IDLE, OverviewDensity.COMPACT, { goals = it }, {}, {}, standing = standing, session = row, listState = list, unfolded = open, runtime = runtime, restartOutcome = outcome)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(500)
        look()
    }
    private fun ComposeUiTest.news(what: () -> Unit) { what(); mainClock.advanceTimeBy(600) }
    private fun ComposeUiTest.goal() = onAllNodes(hasSetTextAction())[0]
    private fun ComposeUiTest.goalAt() = goal().fetchSemanticsNode().boundsInRoot.top
    private fun ComposeUiTest.said() = onNodeWithTag("overview.said").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.joinToString()

    /** One question that gets lost twice is all it takes, and the next answer takes the line away again. */
    @Test
    fun `the line one writes on stays where it is when the connection goes and comes back`() { held = graph(); drawn {
        goal().performClick(); mainClock.advanceTimeBy(300)
        val at = goalAt()
        news { standing = MapStanding(unanswered = true, numbersFromMs = now - 600_000) }
        goal().performTextInput("a"); goal().assertIsFocused()
        val gone = goalAt() - at
        news { standing = MapStanding() }
        assertTrue(abs(gone) <= 1f && abs(goalAt() - at) <= 1f, "moved by $gone dp under the cursor, and by ${goalAt() - at - gone} dp when it came back")
    } }

    @Test
    fun `and when an update begins to wait`() { held = graph(); drawn {
        goal().performClick(); mainClock.advanceTimeBy(300)
        val at = goalAt()
        news { runtime = SessionRuntime(stale = true) }
        goal().performTextInput("a")
        assertEquals(at, goalAt(), 1f)
    } }

    /** A turn of a few minutes is a line of two dots; the tip of a finger is forty wide. */
    @Test
    fun `a finger beside a short turn finds it`() { held = graph(); drawn {
        val found = (-10..10 step 2).filter { off ->
            news { onNodeWithTag("overview.picture").performTouchInput { val x = width * 0.5f + off; down(Offset(x, 20f)); up() } }
            val hit = "Worked" in said().substringAfter(". ")
            // Off again.
            news { onNodeWithTag("overview.picture").performTouchInput { down(Offset(width * 0.5f + off, 20f)); up() } }
            hit
        }
        assertTrue(found.size >= 5, "it is told only for a finger at ${found.joinToString()} of -10 to 10 dp beside it")
    } }

    @Test
    fun `More goes where it is meant to while a goal is being written, and stays there`() { held = graph(); drawn(tall = 700) {
        goal().performClick(); goal().performTextInput("sort them"); mainClock.advanceTimeBy(300)
        news { onNodeWithText("More").performClick() }
        mainClock.advanceTimeBy(2_000)
        val first = list.layoutInfo.visibleItemsInfo.first().key to list.firstVisibleItemScrollOffset
        repeat(3) { i -> news { held = graph(helpers = 5 + i) }; mainClock.advanceTimeBy(5_000) }
        assertEquals(first, list.layoutInfo.visibleItemsInfo.first().key to list.firstVisibleItemScrollOffset)
        assertEquals("more", first.first)
        assertEquals("sort them", goals)
    } }

    @Test
    fun `a finger that scrolls the page over the picture scrolls the page and asks nothing`() { held = graph(); open.more = true; drawn(tall = 600) {
        val all = said()
        onNodeWithTag("overview.picture").performTouchInput { down(Offset(width * 0.5f, 30f)); repeat(10) { moveBy(Offset(1f, -12f)) } }
        mainClock.advanceTimeBy(100)
        assertTrue(list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 50, "the page did not go along")
        onNodeWithTag("overview.picture").performTouchInput { up() }
        mainClock.advanceTimeBy(1_000)
        news { runOnUiThread { list.requestScrollToItem(0) } }
        assertEquals(all, said())
    } }

    @Test
    fun `after a right-click into the goals news come in again`() { held = graph(); drawn {
        goal().performMouseInput { rightClick() }
        mainClock.advanceTimeBy(600)
        onAllNodes(isRoot()).onFirst().performMouseInput { click(Offset(2f, 2f)) }
        news { held = graph(helpers = 77) }
        onNodeWithText("77 helpers").assertExists()
    } }
}
