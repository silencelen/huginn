package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.EstCost
import com.silencelen.huginn.data.GraphAgent
import com.silencelen.huginn.data.GraphNode
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.PictureSteps
import com.silencelen.huginn.data.PictureSums
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.data.SessionPicture
import com.silencelen.huginn.data.WeekShare
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.ui.OverviewOpen
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.util.TimeZone
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is on the glass, counted in points of each colour, against what stands under it. */
@OptIn(ExperimentalTestApi::class)
class OverviewDrawnTest {
    private val s = 1_798_545_600L
    private val open = OverviewOpen()
    private lateinit var scheme: ColorScheme
    private var held by mutableStateOf<SessionGraph?>(null)

    /** So many days in which the first [work] of each four steps are work, and it waits for the rest. */
    private fun life(days: Int, step: Int, work: Int, helpers: Int = 0): SessionPicture {
        val until = s - 3_600
        val from = (until - days * 86_400L).floorDiv(step.toLong()) * step
        fun row(first: Long, each: Int): PictureSteps {
            val n = ((until - first) / each).toInt()
            fun works(i: Int) = ((first + i * each.toLong()) / each) % 4 < work
            val w = (0 until n).count(::works) * each.toLong()
            return PictureSteps(first, each.toLong(), List(n) { if (works(it)) 100 else 0 }, List(n) { if (works(it)) 0 else 100 }, helpers = if (helpers > 0) List(n) { helpers } else emptyList(), sums = PictureSums(w, n.toLong() * each - w))
        }
        return SessionPicture(until, "wait", day = row(until - until % 900 - 100 * 900, 900), life = row(from, step))
    }
    private fun graph(p: SessionPicture?, helpers: Int = 0, agents: List<GraphAgent> = emptyList()) = SessionGraph(
        generatedAt = s, week = WeekShare(14.27, 1), picture = p,
        totals = GraphTotals(wallMs = 3_600_000, startedAt = p?.life?.from ?: (s - 86_400), turns = 7_123, agentCount = helpers, estCost = EstCost(11.9)),
        nodes = (0 until 4).map { GraphNode("n$it", "action", label = "block $it", ts = s - 600 + it) }, agents = agents,
    )

    private fun drawn(wide: Int = 412, tall: Int = 900, text: Float = 1f, dark: Boolean = false, look: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(Size(wide.toFloat(), tall.toFloat())) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, text)) {
                HuginnTheme(darkTheme = dark) {
                    scheme = MaterialTheme.colorScheme
                    Box(Modifier.size(wide.dp, tall.dp).background(MaterialTheme.colorScheme.background)) {
                        SessionOverviewView(null, held, null, s * 1000, "", "", SessionMetaSaver.State.IDLE, OverviewDensity.COMPACT, {}, {}, {}, session = Session("alex", state = "idle"), listState = remembered, unfolded = open)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(500)
        look()
    }
    private val remembered = LazyListState()
    private fun ComposeUiTest.said() = onNodeWithTag("overview.said").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)!!.joinToString()
    private fun ComposeUiTest.goalAt() = onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().boundsInRoot.top
    private fun Color.near(o: Color) = abs(red - o.red) < 0.06f && abs(green - o.green) < 0.06f && abs(blue - o.blue) < 0.06f
    private fun contrast(a: Color, b: Color): Float { val (x, y) = a.luminance() to b.luminance(); return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f) }

    /** Minutes in "Worked 4 days 1 h, waited for you 12 days." */
    private fun told(said: String): Pair<Int, Int> {
        fun of(w: String) = Regex("""(\d+) (days?|h|min)""").findAll(said.substringAfter("$w ").substringBefore(",").substringBefore(".")).sumOf { m -> m.groupValues[1].toInt() * when (m.groupValues[2]) { "h" -> 60; "min" -> 1; else -> 1_440 } }
        return of("orked") to of("waited for you")
    }

    @Test
    fun `there is as much green and grey on the glass as is told under it, by day and night, at home and away`() {
        val home = TimeZone.getDefault()
        try {
            for ((zone, dark) in listOf("UTC" to false, "Asia/Kathmandu" to true, "Pacific/Honolulu" to false, "Europe/Berlin" to true)) for ((days, step) in listOf(1 to 900, 16 to 3_600, 240 to 86_400)) for (work in 1..3) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                held = graph(life(days, step, work)); open.life = days > 1
                drawn(dark = dark) {
                    val (green, grey) = scheme.primary to scheme.outline
                    val map = onNodeWithTag("overview.picture").captureToImage().toPixelMap()
                    var (g, w) = 0 to 0
                    for (y in 0 until 28) for (x in 0 until map.width) { if (map[x, y].near(green)) g++ else if (map[x, y].near(grey)) w++ }
                    val (worked, waited) = told(said())
                    val (drawn, said) = g.toDouble() / (g + w) to worked.toDouble() / (worked + waited)
                    assertTrue(g + w > map.width * 28 * 0.6, "$zone, $days days: only ${g + w} points")
                    assertTrue(abs(drawn - said) < 0.05, "$zone, $days days, $work of 4: ${(drawn * 100).toInt()} of 100 are green, and it says \"${said()}\"")
                }
            }
        } finally { TimeZone.setDefault(home) }
    }

    @Test
    fun `each colour of the picture can be told from the ground, and each has its word`() {
        held = graph(life(1, 900, 2), helpers = 3)
        for (dark in listOf(false, true)) drawn(dark = dark) {
            for (word in listOf("Working", "Waiting for you", "Resting", "Helpers")) onNodeWithText(word).assertExists()
            for (c in listOf(scheme.primary, scheme.outline, scheme.secondary)) assertTrue(contrast(c, scheme.background) >= 3f, "${contrast(c, scheme.background)}")
        }
    }

    @Test
    fun `a tap on any part moves nothing, however large the letters are`() {
        for (life in listOf(false, true)) for ((wide, text) in listOf(412 to 1f, 412 to 1.4f, 412 to 2f, 320 to 1f, 320 to 1.15f, 320 to 1.5f, 320 to 2f)) {
            held = graph(life(240, 86_400, 2, helpers = 40), helpers = 417); open.life = life
            drawn(wide, tall = 1_800, text = text) {
                val at = goalAt()
                val seen = HashSet<String>()
                for (i in 0 until 40) {
                    onNodeWithTag("overview.picture").performTouchInput { down(Offset(width * (i + 0.5f) / 40, 20f)); up() }
                    mainClock.advanceTimeBy(200)
                    seen += said()
                    assertEquals(at, goalAt(), 0.5f, "$wide dp, letters $text: \"${said()}\"")
                }
                assertTrue(seen.size > 20, "$seen")
            }
        }
    }

    @Test
    fun `it is not said that it waits before anything is known`() { held = null; drawn {
        onAllNodesWithTag("overview.now").assertCountEquals(0)
        held = graph(life(1, 900, 2)); mainClock.advanceTimeBy(500)
        onNodeWithTag("overview.now").assertExists()
        assertTrue(said().startsWith("Worked "), said())
    } }

    /** Eight curves on one another were a black band. */
    @Test
    fun `beside a message that called four hundred helpers there is one quiet line with a dot for each lane, and how many more`() {
        val agents = (1..400).map { GraphAgent("a$it", description = "Part $it", spawnNodeId = "n1", mergeNodeId = "n1", status = "done") }
        open.more = true
        for (dark in listOf(false, true)) {
            held = graph(life(1, 900, 2), helpers = 400, agents = agents)
            drawn(tall = 2_400, dark = dark) {
                onNodeWithContentDescription("and 392 more").assertExists()
                val map = onNodeWithText("block 1").captureToImage().toPixelMap()
                // From the right: past the end's margin, eight lanes. What is drawn there, line by line.
                val lanes = map.width - 130 until map.width - 14
                val inks = (0 until map.height).map { y -> lanes.count { x -> !map[x, y].near(scheme.background) } }
                val (line, dots) = inks.count { it > 80 } to inks.count { it in 8..80 }
                assertTrue(line in 1..3, "one line, and not $line of them: $inks")
                assertTrue(dots in 1..18, "$inks")
                val darkest = lanes.maxOf { x -> (map.height / 3 until map.height * 2 / 3).maxOf { y -> contrast(map[x, y], scheme.background) } }
                assertTrue(darkest in 2.5f..8f, "$darkest to 1, where the words have ${contrast(scheme.onSurface, scheme.background)}")
            }
        }
    }

    /** With a line as dark as this one the word under it was struck out. */
    @Test
    fun `the line where a conversation was compacted begins behind its word`() {
        open.more = true
        for (dark in listOf(false, true)) {
            held = graph(life(1, 900, 2)).let { g -> g.copy(nodes = g.nodes.take(2) + GraphNode("c", "compact", label = "Compacted", ts = s - 599) + g.nodes.drop(2)) }
            drawn(tall = 2_400, dark = dark) {
                val map = onNodeWithText("Compacted").captureToImage().toPixelMap()
                fun inked(x: Int, y: Int) = !map[x, y].near(scheme.background)
                val across = (0 until map.height).filter { y -> (200 until 300).all { x -> inked(x, y) } }
                assertTrue(across.size in 1..2, "control: the line is there: $across")
                for (y in across) assertTrue((24 until 60).any { x -> !inked(x, y) }, "it goes through the word")
            }
        }
    }
}
