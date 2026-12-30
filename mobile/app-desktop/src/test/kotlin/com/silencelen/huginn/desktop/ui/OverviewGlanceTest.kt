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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.Counting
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
import com.silencelen.huginn.data.WeekShare
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.ui.OverviewOpen
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Overview at a glance: its last day as a picture and three figures, the rest behind "More", and nothing that moves under anybody's hands. */
@OptIn(ExperimentalTestApi::class)
class OverviewGlanceTest {
    private val now = 1_798_545_600_000L
    private val s = now / 1000

    /** It worked from 20 to 8 hours ago with up to four helpers, and has waited since. */
    private fun day(helpers: Boolean = true): SessionPicture {
        val from = (s - 8 * 3_600).floorDiv(900) * 900 - 100 * 900
        fun at(i: Int, a: Int, b: Int) = from + i * 900 >= s - a * 3_600 && from + i * 900 < s - b * 3_600
        val rows = PictureSteps(from, 900, List(101) { if (at(it, 20, 8)) 100 else 0 }, List(101) { if (at(it, 40, 20)) 100 else 0 }, helpers = if (helpers) List(101) { if (at(it, 16, 9)) 1 + it % 4 else 0 } else emptyList())
        val life = PictureSteps(s - 20 * 86_400 - (s % 7_200), 7_200, List(237) { if (it % 12 < 4) 100 else 0 }, List(237) { if (it % 12 < 4) 0 else 100 }, helpers = List(237) { it % 3 })
        return SessionPicture(s - 8 * 3_600, "wait", day = rows, life = life)
    }
    private fun graph(active: Boolean = false, helpers: Int = 417, usd: Double = 11_937.18, week: WeekShare? = WeekShare(14.27, 1), p: SessionPicture? = day(), blocks: Int = 40) = SessionGraph(
        generatedAt = s, rate = GraphRate(tokensPerMin10 = 18_100, activeRecently = active), week = week, picture = p,
        totals = GraphTotals(wallMs = 3_600_000, startedAt = s - 20 * 86_400, turns = 7_123, userMessages = 91, agentCount = helpers, estCost = EstCost(usd), models = listOf("claude-opus-5-6")),
        nodes = (0 until blocks).map { GraphNode("n$it", "action", label = "block $it") },
    )
    private var held by mutableStateOf<SessionGraph?>(null)
    private var standing by mutableStateOf(MapStanding())
    private var goals by mutableStateOf("")
    private var row by mutableStateOf<Session?>(Session("alex", state = "idle"))
    private val open = OverviewOpen()
    private var older = false
    private var list = LazyListState()

    private fun drawn(wide: Int = 412, tall: Int = 760, text: Float = 1f, way: LayoutDirection = LayoutDirection.Ltr, look: ComposeUiTest.() -> Unit) = runComposeUiTest {
        mainClock.autoAdvance = false
        list = LazyListState()
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, text), LocalLayoutDirection provides way) {
                HuginnTheme {
                    Box(Modifier.size(wide.dp, tall.dp)) {
                        SessionOverviewView(null, held, null, now, goals, "", SessionMetaSaver.State.IDLE, OverviewDensity.COMPACT, { goals = it }, {}, {}, standing = standing, session = row, listState = list, unfolded = open, olderServer = older)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(500)
        look()
    }
    private fun ComposeUiTest.news(what: () -> Unit) { what(); mainClock.advanceTimeBy(600) }
    private fun ComposeUiTest.said() = onNodeWithTag("overview.said").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.joinToString()
    private fun ComposeUiTest.top(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top
    private fun ComposeUiTest.goalAt() = onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `one glance says what it does, how its day was, and the three figures in their order`() { held = graph(); drawn {
        onNodeWithText("Waiting for you, 8 h").assertIsDisplayed()
        onNodeWithText("The last 24 hours").assertIsDisplayed()
        onNodeWithTag("overview.picture").assertIsDisplayed()
        assertEquals("Worked 12 h, waited for you 12 h, up to 4 helpers at once.", said())
        val figures = listOf("About 14% of the week", "About $11,900 at API prices, covered by your plan", "417 helpers").map { onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot }
        assertEquals(figures.sortedBy { it.left }, figures)
        assertTrue(top("overview.picture") < figures.first().top && figures.first().top < goalAt())
        onAllNodesWithText("7,123", substring = true).assertCountEquals(0)
        onAllNodesWithText("block 0").assertCountEquals(0)
    } }

    @Test
    fun `everything else is behind More, which comes up to be read, and goes again`() { held = graph(active = true); row = Session("alex", state = "running"); drawn {
        onNodeWithText("Working now").assertExists()
        onAllNodesWithText("Pace").assertCountEquals(0)
        news { onNodeWithText("More").performClick() }
        mainClock.advanceTimeBy(2_000)
        assertEquals("more", list.layoutInfo.visibleItemsInfo.first().key)
        for (what in listOf("7,123", "91", "~$11,937.18", "Opus 5.6")) onNodeWithText(what, substring = true).assertExists()
        news { runOnUiThread { list.requestScrollToItem(6) } }
        onNodeWithText("Pace").assertExists()
        onNodeWithText("block 0").assertExists()
        news { runOnUiThread { list.requestScrollToItem(4) } }
        news { onNodeWithText("Less").performClick() }
        onAllNodesWithText("Pace").assertCountEquals(0)
        onNodeWithText("More").assertExists()
    } }

    @Test
    fun `a server that says neither has the Overview it always had`() { held = graph(week = null, p = null); drawn {
        onNodeWithText("7123").assertExists()
        onNodeWithText("block 0").assertExists()
        onAllNodesWithText("More").assertCountEquals(0)
        onAllNodesWithText("The last 24 hours").assertCountEquals(0)
    } }

    @Test
    fun `a finger or the pointer on a part of the day says when and what, and moves nothing`() { held = graph(); drawn {
        val (all, below) = said() to goalAt()
        fun tap(x: Float) = news { onNodeWithTag("overview.picture").performTouchInput { down(Offset(width * x, 40f)); up() } }
        tap(0.5f)
        assertTrue(said().endsWith(". Worked 12 h, up to 4 helpers at once."), said())
        tap(0.97f)
        assertTrue(said().endsWith(" until now. Waited for you 8 h."), said())
        // News come, and the clock goes on: it is still the same part.
        news { held = graph(helpers = 418) }
        assertTrue(said().endsWith(" until now. Waited for you 8 h."), said())
        assertEquals(below, goalAt())
        tap(0.99f)
        assertEquals(all, said(), "tapped again it is the whole day")
        news { onNodeWithTag("overview.picture").performMouseInput { moveTo(Offset(width * 0.02f, 40f)) } }
        assertTrue("Waited for you 4 h" in said(), said())
        news { onNodeWithTag("overview.picture").performMouseInput { moveTo(Offset(width * 0.02f, height + 60f)) } }
        assertEquals(all, said())
        news { onNodeWithTag("overview.picture").performTouchInput { down(Offset(width * 0.98f, 40f)); moveBy(Offset(-60f, 0f)); moveBy(Offset(-width * 0.4f, 0f)); up() } }
        assertTrue("Worked 12 h" in said(), said())
        assertEquals(below, goalAt())
    } }

    @Test
    fun `the arrow keys go through the parts`() { held = graph(); drawn {
        val all = said()
        news { onNodeWithTag("overview.picture").requestFocus() }
        assertTrue("until now" in said(), said())
        news { onNodeWithTag("overview.picture").performKeyInput { pressKey(Key.DirectionLeft) } }
        assertTrue("Worked 12 h" in said(), said())
        news { onAllNodes(hasSetTextAction())[0].performClick() }
        assertEquals(all, said())
    } }

    @Test
    fun `all of its life is one tap away, and the way back`() { held = graph(); drawn {
        val below = goalAt()
        news { onNodeWithText("Since it began").performClick() }
        onNodeWithText("Since it began, ", substring = true).assertExists()
        assertTrue(Regex("""Worked \d+ days .*waited for you \d+ days.*""").matches(said()), said())
        assertEquals(below, goalAt(), "it is as tall as the day")
        news { onNodeWithTag("overview.picture").performTouchInput { down(Offset(width * 0.5f, 60f)); up() } }
        assertTrue(Regex("""\w{3} \d+ \w{3}\. Worked .*""").matches(said()), said())
        news { onNodeWithText("Last 24 hours").performClick() }
        onNodeWithText("The last 24 hours").assertExists()
    } }

    /** Whatever comes, the line that is written on stands still, and the keyboard with it. */
    @Test
    fun `a goal that is written on stays where it is on the screen`() { held = graph(); drawn(tall = 900) {
        onAllNodes(hasSetTextAction())[0].performClick(); mainClock.advanceTimeBy(300)
        val at = goalAt()
        val all = listOf<() -> Unit>(
            { held = graph(helpers = 3_000, usd = 11.9) }, { held = graph(week = WeekShare(), helpers = 0) }, { held = graph(p = day(helpers = false)) }, { held = graph(active = true); row = Session("alex", state = "running") },
            { standing = MapStanding(week = WeekShare(20.0, 2, s - 86_400)) }, { row = Session("alex", state = "attention") }, { held = graph(week = WeekShare(20.0, 1, elsewhere = true)) },
        )
        for ((i, one) in all.withIndex()) {
            onAllNodes(hasSetTextAction())[0].performTextInput("$i")
            news(one)
            onAllNodes(hasSetTextAction())[0].assertIsFocused()
            assertEquals(at, goalAt(), 1f, "after news $i")
        }
        assertEquals("0123456", goals)
        // That the numbers are old is a line that has to be seen, and it goes on being written all the same.
        news { standing = MapStanding(unanswered = true, numbersFromMs = now - 3 * 3_600_000) }
        onAllNodes(hasSetTextAction())[0].assertIsFocused()
    } }

    @Test
    fun `and so does what a finger is on`() { held = graph(); drawn(tall = 900) {
        val at = onNodeWithText("More").fetchSemanticsNode().boundsInRoot
        onNodeWithText("More").performTouchInput { down(center) }
        news { standing = MapStanding(unanswered = true, numbersFromMs = now - 3 * 3_600_000) }
        news { held = graph(p = day(helpers = false)); standing = MapStanding() }
        assertEquals(at, onNodeWithText("More").fetchSemanticsNode().boundsInRoot)
        onNodeWithText("417 helpers").assertExists()
        news { held = graph(helpers = 418) }
        onNodeWithText("More").performTouchInput { up() }
        mainClock.advanceTimeBy(500)
        onNodeWithText("418 helpers").assertExists("what came meanwhile is there at once")
        assertTrue(open.more, "the tap goes where it was meant to")
    } }

    @Test
    fun `while it is counted for the first time there is no zero, and the figures come to where they are waited for`() { standing = MapStanding(counting = Counting(14, 100), week = WeekShare(3.0, 1)); row = Session("alex", state = "running", model = "Opus 5.6"); drawn {
        onNodeWithText("Still counting. This is a long conversation.").assertIsDisplayed()
        onNodeWithText("Working now").assertExists()
        onNodeWithText("About 3% of the week").assertExists()
        onAllNodesWithText("Still counting").assertCountEquals(2)
        for (none in listOf("0", "No helpers", "$0", "Worked", "At rest")) onAllNodesWithText(none, substring = none.length > 1).assertCountEquals(0)
        news { standing = MapStanding(); held = graph() }
        onAllNodesWithText("Still counting", substring = true).assertCountEquals(0)
        onNodeWithText("417 helpers").assertIsDisplayed()
    } }

    @Test
    fun `before the first answer everything stands where it will be`() { drawn {
        val at = goalAt()
        for (none in listOf("Not known", "Still counting", "No", "$", "About")) onAllNodesWithText(none, substring = true).assertCountEquals(0)
        news { held = graph() }
        onNodeWithText("417 helpers").assertIsDisplayed()
        assertEquals(at, goalAt(), 1f)
    } }

    @Test
    fun `where the server is known to be an older one nothing is kept free for a picture`() { older = true; drawn {
        onAllNodesWithText("The last 24 hours").assertCountEquals(0)
        assertTrue(goalAt() < 100)
    } }

    @Test
    fun `on a small phone with large letters nothing is cut off or runs over its neighbour`() { held = graph(week = WeekShare(115.0, 2, s - 86_400)); for ((wide, text) in listOf(320 to 1f, 320 to 2f, 412 to 1.3f, 412 to 2f, 730 to 1f, 1_000 to 1f)) drawn(wide, 2_400, text) {
        val told = listOf("About 115% of one week, on 2 accounts, since ", "About $11,900 at API prices, covered by your plan", "417 helpers", "The last 24 hours", "Working", "Waiting for you", "Helpers").map { onNodeWithText(it, substring = it.endsWith(" ")).fetchSemanticsNode() } + onNodeWithTag("overview.said").fetchSemanticsNode()
        for (a in told) {
            assertTrue(a.boundsInRoot.left >= 0 && a.boundsInRoot.right <= wide, "$wide dp, text $text: ${a.boundsInRoot}")
            for (b in told) if (a.id != b.id) assertTrue(!a.boundsInRoot.overlaps(b.boundsInRoot), "$wide dp, text $text: one over the other")
        }
        val picture = onNodeWithTag("overview.picture").fetchSemanticsNode().boundsInRoot
        assertTrue(picture.width <= 760f && picture.height < 90 + 20 * text, "$picture")
    } }

    @Test
    fun `where the writing goes from right to left, time still goes from left to right`() { held = graph(); drawn(way = LayoutDirection.Rtl) {
        news { onNodeWithTag("overview.picture").performTouchInput { down(Offset(width * 0.97f, 40f)); up() } }
        assertTrue("until now" in said(), said())
        val figures = listOf("About 14% of the week", "417 helpers").map { onNodeWithText(it).fetchSemanticsNode().boundsInRoot.left }
        assertTrue(figures[0] > figures[1], "the figures go with the writing")
    } }
}
