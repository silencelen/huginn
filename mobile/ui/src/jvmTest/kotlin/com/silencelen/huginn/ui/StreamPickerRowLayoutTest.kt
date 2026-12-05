package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.AgentRun
import com.silencelen.huginn.ui.theme.HuginnTheme
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ⚠⚠ THE STRIP WRAPPED. A FlowRow of one chip per running agent was three, five,
 * eight rows tall during a fan-out, and on a phone that is the top third of the
 * screen gone before the conversation starts. The rule now: ONE ROW, always —
 * every stream's chip while they fit (A), one chip per run when they do not (D),
 * and that row scrolling sideways, Main pinned, when even D does not fit.
 *
 * These are measured, not grepped: the failure is a height.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
@OptIn(ExperimentalTestApi::class)
class StreamPickerRowLayoutTest {

    private val now = 1_800_000_000L

    private companion object {
        const val HOST = "stream-strip"
        val WIDTHS = listOf(360.dp, 411.dp, 1280.dp)
        val RUNNING = listOf(0, 5, 20, 40)
    }

    /**
     * [running] live agents in runs of five with every sixth one on its own, and
     * [settled] finished ones behind the pill.
     */
    private fun agents(running: Int, settled: Int = 24): List<AgentRun> {
        val out = ArrayList<AgentRun>()
        for (i in 0 until running) {
            out += AgentRun(
                id = "a" + i.toString().padStart(7, '0') + "ff",
                description = "Check part $i",
                active = true,
                updatedAt = now - 30,
                startedAt = now - 1_000 + i,
                workflowId = if (i % 6 == 5) null else "wf_run" + (i / 6).toString().padStart(4, '0'),
            )
        }
        for (i in 0 until settled) {
            out += AgentRun(
                id = "b" + i.toString().padStart(7, '0') + "ee",
                description = "Old part $i",
                active = false,
                updatedAt = now - 5_000 + i,
            )
        }
        return out
    }

    private class Case(width: Dp, agents: List<AgentRun>, enabled: Boolean = true) {
        var width by mutableStateOf(width)
        var agents by mutableStateOf(agents)
        var enabled by mutableStateOf(enabled)
        var selected by mutableStateOf<String?>(null)
        var expanded by mutableStateOf(false)
        val picks = ArrayList<String?>()
    }

    private fun ComposeUiTest.strip(case: Case) {
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                // ⚠ A Box between the root Surface and the width (AskAnsweredRowTest):
                // a Surface hands its minimum size down. UNBOUNDED and anchored at the
                // start, so 1280 dp is 1280 dp in a test window narrower than that and
                // Main stays on screen — a centred overflow put it off the left edge,
                // where its clipped bounds read as zero high.
                Box {
                    Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(case.width).testTag(HOST)) {
                        StreamPickerRow(
                            items = StreamPicker.items(case.agents, now, case.selected, case.expanded),
                            selected = case.selected,
                            onPick = { case.selected = it; case.picks += it },
                            enabled = case.enabled,
                            expanded = case.expanded,
                            onToggleExpanded = { case.expanded = !case.expanded },
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.heightOf(tag: String): Dp = onNodeWithTag(tag).getBoundsInRoot().let { it.bottom - it.top }

    private fun ComposeUiTest.chipHeight(): Dp = onNodeWithText("Main").getBoundsInRoot().let { it.bottom - it.top }

    private fun ComposeUiTest.shown(text: String, substring: Boolean = false): Int =
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().size

    @Test
    fun `the strip is one chip row tall at every width and every fan-out`() = runComposeUiTest {
        val case = Case(WIDTHS.first(), agents(0))
        strip(case)
        val wrong = ArrayList<String>()
        for (w in WIDTHS) {
            for (n in RUNNING) {
                case.width = w
                case.agents = agents(n)
                waitForIdle()
                // One row: the chip's own height and the strip's 6 dp above and below.
                val want = chipHeight() + 12.dp
                val got = heightOf(HOST)
                if (abs((got - want).value) > 1f) wrong += "$w with $n running: ${got.value} dp, one row is ${want.value}"
            }
        }
        assertTrue(wrong.isEmpty(), "the strip grew past one row:\n" + wrong.joinToString("\n"))
    }

    @Test
    fun `the same agents are every chip when wide and one chip per run when narrow`() = runComposeUiTest {
        val case = Case(1280.dp, agents(5))
        strip(case)
        for (i in 0 until 5) assertEquals(1, shown("Check part $i"), "wide: every stream has its own chip (A)")
        assertEquals(0, shown("Run run0000 · 5 running"), "wide: no run chip")

        for (w in listOf(360.dp, 411.dp)) {
            case.width = w
            waitForIdle()
            assertEquals(1, shown("Run run0000 · 5 running"), "$w: one chip for the run (D)")
            for (i in 0 until 5) assertEquals(0, shown("Check part $i"), "$w: members are behind their run's chip")
            assertEquals(1, shown("Main"), "$w: Main is still there, once")
        }
    }

    @Test
    fun `tapping a run chip lists that run, and picking from it marks the run`() = runComposeUiTest {
        val case = Case(360.dp, agents(20))
        strip(case)
        onNodeWithText("Run run0000 · 5 running").assertIsNotSelected().performClick()
        waitForIdle()
        for (i in 0 until 5) assertEquals(1, shown("Check part $i ·", substring = true), "the run's member $i is listed")
        assertEquals(0, shown("Check part 6 ·", substring = true), "a member of ANOTHER run is not")
        assertEquals(0, shown("Old part", substring = true), "nor the finished ones behind the pill")

        onNodeWithText("Check part 2 ·", substring = true).performClick()
        waitForIdle()
        assertEquals(listOf<String?>("a0000002ff"), case.picks, "the pick is the agent's own id")
        assertEquals(0, shown("Check part 0 ·", substring = true), "the list closed")
        onNodeWithText("Run run0000 · 5 running").assertIsSelected()
        onNodeWithText("Main").assertIsNotSelected()
    }

    @Test
    fun `the picked agent's own chip is marked when the strip is wide`() = runComposeUiTest {
        val case = Case(1280.dp, agents(5))
        strip(case)
        onNodeWithText("Check part 3").performClick()
        waitForIdle()
        assertEquals(listOf<String?>("a0000003ff"), case.picks)
        onNodeWithText("Check part 3").assertIsSelected()
        onNodeWithText("Check part 1").assertIsNotSelected()
    }

    @Test
    fun `Main is always pickable, even when the host cannot serve agents`() = runComposeUiTest {
        val case = Case(360.dp, agents(20), enabled = false)
        case.selected = "a0000002ff"
        strip(case)
        onNodeWithText("Main").performClick()
        waitForIdle()
        assertEquals(listOf<String?>(null), case.picks)
        onNodeWithText("Main").assertIsSelected()
    }

    @Test
    fun `the pill still opens the finished list from a one-row strip`() = runComposeUiTest {
        val case = Case(360.dp, agents(40))
        strip(case)
        onNodeWithText("…").performClick()
        waitForIdle()
        assertTrue(case.expanded, "the pill toggled the fold")
        assertTrue(shown("Old part 23 ·", substring = true) == 1, "the newest finished agent is listed")
        val want = chipHeight() + 12.dp
        assertTrue(abs((heightOf(HOST) - want).value) <= 1f, "the open list is an overlay, not a second row")
    }

    // ------------------------------------------------------------ the source

    private fun source(path: String): String {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root from ${File("").absolutePath}")
        val f = File(root, path)
        assertTrue(f.isFile, "$path not found at ${f.absolutePath}")
        return f.readText().also { assertTrue(it.length > 2_000, "$path read as ${it.length} chars: wrong file") }
    }

    @Test
    fun `the strip never wraps, and a strip that scrolls says so`() {
        val body = source("ui/src/commonMain/kotlin/com/silencelen/huginn/ui/StreamPickerRow.kt")
        assertFalse("FlowRow(" in body, "a FlowRow is how the strip grew to eight rows")
        val fade = body.indexOf("horizontalEdgeFade(")
        val scroll = body.indexOf("horizontalScroll(")
        assertTrue(fade > 0 && scroll > 0, "the scrolling row lost its edge fade: fade=$fade scroll=$scroll")
        assertTrue(fade < scroll, "the fade goes before the scroll, where the viewport is (EdgeFadeRow.kt)")
    }
}
