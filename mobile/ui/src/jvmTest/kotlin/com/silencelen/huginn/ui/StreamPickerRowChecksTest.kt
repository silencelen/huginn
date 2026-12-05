package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import com.silencelen.huginn.data.AgentRun
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * E14 hostile check (Compose half): the one-row strip, measured.
 *
 * Widths are set in exact PIXELS through a layout modifier, under a LocalDensity
 * of the test's choosing (a phone's 2.625, a desktop's 1.5) and a font scale, so
 * the boundary between "every chip" and "by run" can be hit to the pixel. The
 * oracle for "does A fit" is the strip's own width with no width limit.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
@OptIn(ExperimentalTestApi::class)
class StreamPickerRowChecksTest {

    private companion object {
        const val NOW = 1_800_000_000L
        const val STRIP = "check-e14-strip"
        const val WINDOW_W = 2_100
        const val WINDOW_H = 700
        val RUN = Regex("^Run .+ · \\d+ running$")
    }

    /** A Density whose every read is counted: a proxy for how much layout work ran under it. */
    private class CountingDensity(private val d: Float, private val fs: Float) : Density {
        var reads = 0L
        override val density: Float get() { reads++; return d }
        override val fontScale: Float get() { reads++; return fs }
    }

    private class Case(agents: List<AgentRun>) {
        var agents by mutableStateOf(agents)
        var widthPx by mutableStateOf<Int?>(null)
        var density by mutableStateOf(CountingDensity(2.625f, 1f))
        var enabled by mutableStateOf(true)
        var selected by mutableStateOf<String?>(null)
        var expanded by mutableStateOf(false)
        var note by mutableStateOf<String?>(null)
        val picks = ArrayList<String?>()
        var measures = 0
    }

    private fun running(i: Int, long: Boolean = false) = AgentRun(
        id = "a" + i.toString().padStart(7, '0') + "ff",
        description = if (long) "Review module $i of the release and report each finding with its file and line, then rate it" else "Check part $i",
        active = true,
        updatedAt = NOW - 30,
        startedAt = NOW - 1_000 + i,
        workflowId = if (i % 6 == 5) null else "wf_run" + (i / 6).toString().padStart(4, '0'),
        agentType = "general-purpose",
    )

    private fun settled(i: Int) = AgentRun(
        id = "b" + i.toString().padStart(7, '0') + "ee",
        description = "Old part $i",
        active = false,
        updatedAt = NOW - 5_000 + i,
        agentType = "general-purpose",
    )

    /** Runs of five with every sixth agent on its own (run k = agents 6k..6k+4, lone 6k+5). */
    private fun agents(running: Int, settled: Int, long: Boolean = false): List<AgentRun> =
        (0 until running).map { running(it, long) } + (0 until settled).map { settled(it) }

    private fun AgentRun.finish() = copy(active = false, updatedAt = NOW - 4_000)

    private fun ComposeUiTest.strip(case: Case) {
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) {
                Box {
                    Box(
                        Modifier.wrapContentWidth(Alignment.Start, unbounded = true).layout { m, c ->
                            val w = case.widthPx
                            val p = m.measure(Constraints(0, w ?: Constraints.Infinity, 0, c.maxHeight))
                            layout(p.width, p.height) { p.place(0, 0) }
                        },
                    ) {
                        CompositionLocalProvider(LocalDensity provides case.density) {
                            StreamPickerRow(
                                items = StreamPicker.items(case.agents, NOW, case.selected, case.expanded),
                                selected = case.selected,
                                onPick = { case.selected = it; case.picks += it },
                                modifier = Modifier.testTag(STRIP).layout { m, c ->
                                    case.measures++
                                    val p = m.measure(c)
                                    layout(p.width, p.height) { p.place(0, 0) }
                                },
                                enabled = case.enabled,
                                note = case.note,
                                expanded = case.expanded,
                                onToggleExpanded = { case.expanded = !case.expanded },
                            )
                        }
                    }
                }
            }
        }
        waitForIdle()
        assertEquals(1f, density.density, "the root is 1 px per dp, so bounds read as pixels")
    }

    // ------------------------------------------------------------ reading the strip

    private fun SemanticsNode.text(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
    private fun SemanticsNode.isPill(): Boolean = config.getOrNull(SemanticsProperties.Text)?.any { it.text == "…" } == true
    private fun SemanticsNode.unclipped(): Rect = Rect(positionInRoot, size.toSize())
    private fun SemanticsNode.whole(): Boolean {
        val u = unclipped()
        val c = boundsInRoot
        return u.width >= 1f && c.width >= u.width - 0.5f && c.height >= u.height - 0.5f
    }

    private fun byId(id: Int) = SemanticsMatcher("node $id") { it.id == id }
    private fun ComposeUiTest.stripNode(): SemanticsNode? = onAllNodes(hasTestTag(STRIP)).fetchSemanticsNodes().firstOrNull()
    private fun ComposeUiTest.chipNodes(): List<SemanticsNode> =
        onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(STRIP))).fetchSemanticsNodes()
    private fun ComposeUiTest.scrollNode(): SemanticsNode? = onAllNodes(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and hasAnyAncestor(hasTestTag(STRIP)),
    ).fetchSemanticsNodes().firstOrNull()
    private fun ComposeUiTest.scrollMax(): Float =
        scrollNode()?.config?.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)?.maxValue?.invoke() ?: 0f
    private fun ComposeUiTest.mode(): String = when {
        scrollMax() > 0f -> "scrolls"
        chipNodes().any { RUN.matches(it.text()) } -> "byRun"
        else -> "all"
    }
    private fun ComposeUiTest.stripWidth(): Int = stripNode()!!.unclipped().width.roundToInt()
    /** A's own width: the strip under a width it cannot fail to fit (bounded: a scroll row may not be measured unbounded). */
    private fun ComposeUiTest.naturalWidth(case: Case): Int {
        val keep = case.widthPx
        case.widthPx = 100_000
        waitForIdle()
        val w = stripWidth()
        case.widthPx = keep
        waitForIdle()
        return w
    }

    /** Nothing changes for [frames] frames: no remeasure, the same decision. */
    private fun ComposeUiTest.holdsStill(case: Case, frames: Int = 30): String? {
        val mode0 = mode()
        val m0 = case.measures
        mainClock.autoAdvance = false
        repeat(frames) { mainClock.advanceTimeByFrame() }
        val m1 = case.measures
        mainClock.autoAdvance = true
        val mode1 = mode()
        return if (m0 == m1 && mode0 == mode1) null else "measures $m0 -> $m1, $mode0 -> $mode1 over $frames idle frames"
    }

    /** The one-row invariants, collected into [wrong]. */
    private fun ComposeUiTest.check(tag: String, d: Float, runs: Boolean, wantStrip: Boolean, settled: Int, note: String?, wrong: MutableList<String>) {
        val strip = stripNode()
        if (strip == null) {
            if (wantStrip) wrong += "$tag: no strip"
            return
        }
        val chips = chipNodes()
        val main = chips.firstOrNull { it.text() == "Main" } ?: run { wrong += "$tag: no Main chip"; return }
        val pill = chips.firstOrNull { it.isPill() }
        val noteNode = note?.let { n -> onAllNodes(hasText(n) and hasAnyAncestor(hasTestTag(STRIP))).fetchSemanticsNodes().firstOrNull() }
        val padV = (6 * d).roundToInt()
        val padH = (16 * d).roundToInt()
        val su = strip.unclipped()
        val mu = main.unclipped()
        val oneRow = mu.height + 2 * padV
        if (abs(su.height - oneRow) > 1f) wrong += "$tag: ${su.height} px tall, one row is $oneRow"
        if (!main.whole()) wrong += "$tag: Main clipped"
        if (abs(mu.left - su.left - padH) > 1f) wrong += "$tag: Main is not first (${mu.left - su.left} px in)"
        if (settled > 0 && pill == null) wrong += "$tag: no pill"
        if (pill != null && (!pill.whole() || pill.unclipped().right > su.right - padH + 1f)) {
            wrong += "$tag: the pill is cut off (${pill.boundsInRoot} of ${pill.unclipped()}, strip ${su.right})"
        }
        if (note != null && noteNode == null) wrong += "$tag: the note is gone"
        val middle = chips.filter { it.id != main.id && it.id != pill?.id } + listOfNotNull(noteNode)
        if (scrollMax() <= 0f) {
            val cut = middle.filter { !it.whole() || it.unclipped().right > su.right - padH + 1f || it.unclipped().left < su.left }
            if (cut.isNotEmpty()) wrong += "$tag: nothing scrolls, yet ${cut.size} cut off, e.g. '${cut.first().text()}'"
            return
        }
        if (runs && middle.none { RUN.matches(it.text()) }) wrong += "$tag: it scrolls, but is not grouped by run (A that did not fit)"
        val last = middle.maxByOrNull { it.unclipped().left } ?: return
        onNode(byId(last.id)).performScrollTo()
        val after = onNode(byId(last.id)).fetchSemanticsNode()
        val viewport = scrollNode()!!.boundsInRoot
        if (after.boundsInRoot.width < minOf(after.unclipped().width, viewport.width) - 1f) {
            wrong += "$tag: '${after.text()}' cannot be scrolled into view (${after.boundsInRoot} in $viewport)"
        }
        if (!onNode(byId(main.id)).fetchSemanticsNode().whole()) wrong += "$tag: Main scrolled away"
        if (pill != null && !onNode(byId(pill.id)).fetchSemanticsNode().whole()) wrong += "$tag: the pill scrolled away"
    }

    // ------------------------------------------------------------ attack 1

    @Test
    fun `attack 1 - one row at every width, font scale and fan-out, nothing out of reach, A only when it all fits`() =
        runDesktopComposeUiTest(WINDOW_W, WINDOW_H) {
            val case = Case(agents(0, 0))
            strip(case)
            val wrong = ArrayList<String>()
            var states = 0
            for ((wDp, d) in listOf(320 to 2.625f, 360 to 2.625f, 411 to 2.625f, 600 to 1.5f, 1280 to 1.5f)) {
                for (fs in listOf(1f, 1.3f, 2f)) {
                    case.density = CountingDensity(d, fs)
                    case.widthPx = (wDp * d).roundToInt()
                    for (n in listOf(0, 1, 5, 20, 40, 80)) {
                        for (s in listOf(0, 200)) {
                            case.agents = agents(n, s, long = true)
                            waitForIdle()
                            states++
                            check("$wDp dp x$fs, $n running, $s settled", d, runs = n >= 2, wantStrip = n + s > 0, settled = s, note = null, wrong = wrong)
                        }
                    }
                    // The host-cannot-serve note rides in the same row.
                    case.enabled = false
                    case.note = "Agent transcripts need a newer huginn-appd on this host"
                    case.agents = agents(20, 24, long = true)
                    waitForIdle()
                    states++
                    check("$wDp dp x$fs, 20 running + note", d, runs = true, wantStrip = true, settled = 24, note = case.note, wrong = wrong)
                    case.enabled = true
                    case.note = null
                }
            }
            println("attack 1: $states states, ${wrong.size} wrong")
            assertTrue(wrong.isEmpty(), "${wrong.size} of $states states broke the one-row rule:\n" + wrong.take(40).joinToString("\n"))
        }

    // ------------------------------------------------------------ attack 2

    @Test
    fun `attack 2 - the decision flips at the exact pixel, both ways, and holds still`() = runDesktopComposeUiTest(3_400, WINDOW_H) {
        val case = Case((0 until 5).map { running(it) } + running(5) + (0 until 24).map { settled(it) })
        case.density = CountingDensity(2.625f, 1.3f)
        case.widthPx = 100_000
        strip(case)
        val wrong = ArrayList<String>()

        val wA = naturalWidth(case)
        case.widthPx = wA - 1
        waitForIdle()
        val wD = stripWidth()
        assertTrue(wD < wA, "D is narrower than A: $wD vs $wA")
        fun expect(w: Int) = when {
            w >= wA -> "all"
            w >= wD -> "byRun"
            else -> "scrolls"
        }
        // Pixel by pixel, back and forth across both boundaries.
        val sweep = listOf(wA, wA - 1, wA, wA - 1, wA + 1, wA - 2, wA, wD, wD - 1, wD, wD - 1, wD + 1, wD - 2, wD) +
            (-8..8).map { wA + (it * 2.625f).roundToInt() } + (8 downTo -8).map { wD + (it * 2.625f).roundToInt() }
        for (w in sweep) {
            case.widthPx = w
            waitForIdle()
            val got = mode()
            if (got != expect(w)) wrong += "$w px: drew $got, the widths say ${expect(w)} (A=$wA, D=$wD)"
            holdsStill(case)?.let { wrong += "$w px: $it" }
            check("$w px", 2.625f, runs = true, wantStrip = true, settled = 24, note = null, wrong = wrong)
        }

        // A chip whose label changes width as its agent finishes, at A's exact fit.
        case.selected = "a0000005ff"
        waitForIdle()
        val wSel = naturalWidth(case)
        case.widthPx = wSel
        waitForIdle()
        if (mode() != "all") wrong += "selected lone agent, exact fit: drew ${mode()}"
        case.agents = case.agents.map { if (it.id == "a0000005ff") it.finish() else it }
        waitForIdle()
        val wFin = naturalWidth(case)
        val want = if (wFin <= wSel) "all" else "byRun"
        if (mode() != want) wrong += "the selected agent finished (A now $wFin px in $wSel): drew ${mode()}, want $want"
        holdsStill(case, 60)?.let { wrong += "after the finish: $it" }
        check("finished, held", 2.625f, runs = true, wantStrip = true, settled = 24, note = null, wrong = wrong)
        // And back: it runs again (a resumed agent).
        case.agents = case.agents.map { if (it.id == "a0000005ff") running(5) else it }
        waitForIdle()
        if (mode() != "all") wrong += "running again at the exact fit: drew ${mode()}"
        holdsStill(case, 60)?.let { wrong += "after the resume: $it" }

        println("attack 2: A=$wA px, D=$wD px, selected A=$wSel px, after the finish A=$wFin px; ${wrong.size} wrong")
        wrong.forEach { println("attack 2 wrong: $it") }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    // ------------------------------------------------------------ attack 3

    @Test
    fun `attack 3 - Main, a run chip far along a scrolling row, its member, a lone agent`() = runDesktopComposeUiTest(WINDOW_W, WINDOW_H) {
        val case = Case(agents(80, 200))
        case.density = CountingDensity(2.625f, 2f)
        case.widthPx = (320 * 2.625f).roundToInt()
        strip(case)
        assertEquals("scrolls", mode())

        val run7 = "Run run0007 · 5 running"
        onNodeWithText(run7).performScrollTo().assertIsNotSelected().performClick()
        waitForIdle()
        for (i in 42..46) assertEquals(1, onAllNodesWithText("Check part $i ·", substring = true).fetchSemanticsNodes().size, "run 7's member $i listed")
        for (i in listOf(41, 47, 48)) assertEquals(0, onAllNodesWithText("Check part $i ·", substring = true).fetchSemanticsNodes().size, "$i is not run 7's")
        assertTrue(onAllNodesWithText("Filter Run run0007").fetchSemanticsNodes().isNotEmpty(), "the list says what it filters")

        onNodeWithText("Check part 44 ·", substring = true).performClick()
        waitForIdle()
        assertEquals("a0000044ff", case.picks.last())
        assertEquals(0, onAllNodesWithText("Check part 42 ·", substring = true).fetchSemanticsNodes().size, "the list closed")
        onNodeWithText(run7).assertIsSelected()
        val marked = chipNodes().filter { it.config.getOrNull(SemanticsProperties.Selected) == true }.map { it.text() }
        assertEquals(listOf(run7), marked, "exactly one chip marked")

        // Main: pinned while the row is scrolled far along, and pickable with agents unavailable.
        case.enabled = false
        waitForIdle()
        assertTrue(onNodeWithText("Main").fetchSemanticsNode().whole(), "Main is whole while scrolled")
        onNodeWithText("Main").performClick()
        waitForIdle()
        assertEquals(null, case.picks.last())
        onNodeWithText("Main").assertIsSelected()
        onNodeWithText(run7).assertIsNotSelected()

        // A lone agent keeps its own chip and picks itself.
        case.enabled = true
        waitForIdle()
        onNodeWithText("Check part 47").performScrollTo().performClick()
        waitForIdle()
        assertEquals("a0000047ff", case.picks.last())
        onNodeWithText("Check part 47").assertIsSelected()
    }

    @Test
    fun `attack 3 - a selected member settles, an open list keeps its filter while another run leaves, a run that ends closes its list`() =
        runDesktopComposeUiTest(WINDOW_W, WINDOW_H) {
            val case = Case(agents(20, 24))
            case.density = CountingDensity(2.625f, 1f)
            case.widthPx = (411 * 2.625f).roundToInt()
            strip(case)
            val wrong = ArrayList<String>()

            // Pick member 7 of run 1 through its chip.
            onNodeWithText("Run run0001 · 5 running").performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Check part 7 ·", substring = true).performClick()
            waitForIdle()
            assertEquals("a0000007ff", case.picks.last())

            // It settles while selected: the run counts four, still marked, and lists it.
            case.agents = case.agents.map { if (it.id == "a0000007ff") it.finish() else it }
            waitForIdle()
            if (onAllNodesWithText("Run run0001 · 4 running").fetchSemanticsNodes().size != 1) wrong += "run 1 does not say 4 running"
            else {
                onNodeWithText("Run run0001 · 4 running").assertIsSelected()
                onNodeWithText("Run run0001 · 4 running").performScrollTo().performClick()
                waitForIdle()
                val row = onAllNodesWithText("Check part 7 ·", substring = true).fetchSemanticsNodes()
                if (row.size != 1) wrong += "the settled selected member is not in its run's list (${row.size})"
                else if (row.single().config.getOrNull(SemanticsProperties.Selected) != true) wrong += "its list row is not marked"
                // A second tap on the open run chip says nothing here: in this desktop test harness the list's
                // focusable popup swallows the tap outside it (its onDismissRequest never runs), while on a device
                // the outside tap closes the list. Checked by hand on the phone and desktop test builds instead
                // (decided 12-04). The list must still close on Escape.
                onNodeWithText("Run run0001 · 4 running").performClick()
                waitForIdle()
                if (onAllNodesWithText("Filter Run run0001").fetchSemanticsNodes().isNotEmpty()) {
                    onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
                    waitForIdle()
                    if (onAllNodesWithText("Filter Run run0001").fetchSemanticsNodes().isNotEmpty()) wrong += "Escape does not close it"
                }
            }

            // Open run 2's list and filter it; then, while it is open: a poll, a run AFTER it
            // ends (controls), and finally run 0 — a chip BEFORE it — ends and leaves the strip.
            onNodeWithText("Run run0002 · 5 running").performScrollTo().performClick()
            waitForIdle()
            onNode(hasSetTextAction()).performTextInput("14")
            waitForIdle()
            if (onAllNodesWithText("Check part 12 ·", substring = true).fetchSemanticsNodes().isNotEmpty()) wrong += "the filter did not apply"
            fun listState(): String {
                val open = onAllNodesWithText("Check part 14 ·", substring = true).fetchSemanticsNodes().size == 1
                val kept = onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
                    .any { n -> n.config.getOrNull(SemanticsProperties.EditableText)?.text == "14" }
                val unfiltered = onAllNodesWithText("Check part 12 ·", substring = true).fetchSemanticsNodes().isNotEmpty()
                return "open=$open filterKept=$kept unfiltered=$unfiltered"
            }
            val good = "open=true filterKept=true unfiltered=false"
            fun listRows(): List<String> = onAllNodes(hasClickAction() and !hasAnyAncestor(hasTestTag(STRIP)))
                .fetchSemanticsNodes().map { it.text() }
            println("attack 3b: after typing: ${listState()} rows=${listRows()} openOnStrip=${chipNodes().map { it.text() }}")
            listState().let { if (it != good) wrong += "run 2's list right after typing its filter: $it rows=${listRows()}" }
            case.agents = case.agents.map { if (it.active) it.copy(updatedAt = it.updatedAt + 1) else it }
            waitForIdle()
            listState().let { if (it != good) wrong += "a poll while run 2's list is open: $it rows=${listRows()}" }
            case.agents = case.agents.map { if (it.workflowId == "wf_run0003") it.finish() else it }
            waitForIdle()
            listState().let { if (it != good) wrong += "run 3 (after it) ended while run 2's list is open: $it" }
            case.agents = case.agents.map { if (it.workflowId == "wf_run0000") it.finish() else it }
            waitForIdle()
            listState().let { if (it != good) wrong += "run 0 (BEFORE it) ended while run 2's list is open: $it rows=${listRows()}" }
            wrong.forEach { println("attack 3b wrong: $it") }
            if (onAllNodesWithText("Check part 14 ·", substring = true).fetchSemanticsNodes().isEmpty()) {
                // Closed under the reader: reopen so the next step still has a list to close.
                onNodeWithText("Run run0002 · 5 running").performScrollTo().performClick()
                waitForIdle()
            }

            // Run 2 ends while its list is open: the chip goes, the list closes.
            case.agents = case.agents.map { if (it.workflowId == "wf_run0002") it.finish() else it }
            waitForIdle()
            if (onAllNodesWithText("Run run0002", substring = true).fetchSemanticsNodes().isNotEmpty()) wrong += "run 2's chip stayed"
            for (i in 12..16) {
                if (onAllNodesWithText("Check part $i ·", substring = true).fetchSemanticsNodes().isNotEmpty()) wrong += "run 2's list is still open ($i)"
            }

            // Run 1 ends, the selected member with it: that agent keeps its own chip, finished and marked.
            case.agents = case.agents.map { if (it.workflowId == "wf_run0001") it.finish() else it }
            waitForIdle()
            val held = chipNodes().filter { it.text().startsWith("Check part 7") }
            if (held.size != 1) wrong += "the selected agent's chip: ${held.map { it.text() }}"
            else {
                if (!held.single().text().contains(STREAM_FINISHED_HINT)) wrong += "the held chip does not say finished: ${held.single().text()}"
                if (held.single().config.getOrNull(SemanticsProperties.Selected) != true) wrong += "the held chip is not marked"
            }
            assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
        }

    // ------------------------------------------------------------ attack 4

    @Test
    fun `attack 4 - 80 running and frequent updates - one measure per update, none per frame, settled never measured`() =
        runDesktopComposeUiTest(WINDOW_W, WINDOW_H) {
            val case = Case(agents(80, 0))
            case.widthPx = (411 * 2.625f).roundToInt()
            strip(case)
            val report = ArrayList<String>()
            val perSettled = HashMap<Int, Long>()
            for (s in listOf(0, 200, 0, 200)) {
                case.agents = agents(80, s)
                waitForIdle()
                val dens = case.density
                val m0 = case.measures
                dens.reads = 0
                val t0 = System.nanoTime()
                repeat(20) { k ->
                    case.agents = case.agents.map { if (it.active) it.copy(updatedAt = NOW - 30 + k + 1) else it }
                    waitForIdle()
                }
                val ms = (System.nanoTime() - t0) / 1_000_000
                val passes = case.measures - m0
                perSettled[s] = dens.reads
                report += "$s settled: $passes measure passes for 20 updates, ${dens.reads} density reads, $ms ms"
                assertTrue(passes <= 40, "$s settled: $passes measure passes for 20 updates")
                assertTrue(ms < 20_000, "$s settled: 20 updates took $ms ms")
            }
            // Idle: no measuring per frame, with and without a run's list open.
            holdsStill(case, 120)?.let { error("idle: $it") }
            onNodeWithText("Run run0000 · 5 running").performScrollTo().performClick()
            waitForIdle()
            holdsStill(case, 120)?.let { error("a run's list open: $it") }
            println("attack 4: " + report.joinToString(" | "))
            val with = perSettled.getValue(200)
            val without = perSettled.getValue(0)
            assertTrue(with <= without + without / 10 + 2_000, "200 settled agents cost layout work per update: $with reads vs $without")

            // The proxy has to SEE chip measuring for its silence to mean anything: 40 more
            // running chips must cost reads; 200 more settled ones must cost (next to) none.
            case.agents = agents(80, 0)
            waitForIdle()
            case.density.reads = 0
            case.agents = agents(120, 0)
            waitForIdle()
            val moreRunning = case.density.reads
            case.agents = agents(80, 1)
            waitForIdle()
            case.density.reads = 0
            case.agents = agents(80, 201)
            waitForIdle()
            val moreSettled = case.density.reads
            println("attack 4: +40 running = $moreRunning density reads, +200 settled = $moreSettled")
            assertTrue(moreRunning > 40, "the proxy does not see chips being measured ($moreRunning)")
            assertTrue(moreSettled * 4 < moreRunning, "the settled list is measured: $moreSettled reads vs $moreRunning for 40 chips")
        }

    // ------------------------------------------------------------ attack 5

    @Test
    fun `attack 5 - selected state, readable labels, a scroll row that is reachable`() = runDesktopComposeUiTest(WINDOW_W, WINDOW_H) {
        val case = Case(agents(20, 24))
        case.widthPx = (411 * 2.625f).roundToInt()
        case.selected = "a0000002ff"
        strip(case)
        val chips = chipNodes().filter { !it.isPill() }
        val noSelected = chips.filter { !it.config.contains(SemanticsProperties.Selected) }.map { it.text() }
        assertEquals(emptyList(), noSelected, "chips without a selected state")
        for (c in chips) {
            assertTrue(c.text().isNotBlank(), "a chip with no words")
            assertEquals(1, onAllNodesWithText(c.text()).fetchSemanticsNodes().size, "'${c.text()}' is in the tree more than once")
        }
        onNodeWithText("Run run0000 · 5 running").assertIsSelected()

        case.agents = agents(80, 200)
        case.density = CountingDensity(2.625f, 2f)
        case.widthPx = (320 * 2.625f).roundToInt()
        waitForIdle()
        val scroll = scrollNode()
        assertTrue(scroll != null && scroll.config.contains(SemanticsActions.ScrollBy), "the scroll row offers a scroll action")
        val last = chipNodes().filter { !it.isPill() && it.text() != "Main" }.maxBy { it.unclipped().left }
        onNode(byId(last.id)).performScrollTo()
        val seen = onNode(byId(last.id)).fetchSemanticsNode()
        val viewport = scrollNode()!!.boundsInRoot
        println("attack 5: last chip '${seen.text()}' ${seen.unclipped().width} px wide, scroll viewport ${viewport.width} px")
        assertTrue(
            seen.boundsInRoot.width >= minOf(seen.unclipped().width, viewport.width) - 1f,
            "the last chip scrolls into view as far as the viewport allows: ${seen.boundsInRoot} of ${seen.unclipped()} in $viewport",
        )
        onNode(byId(last.id)).performClick()
        waitForIdle()
        assertTrue(case.picks.isNotEmpty() || onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty(), "the last chip did something")
    }

    @Test
    fun `side - a parent with no width limit (fit's Int MAX_VALUE case) does not crash the strip`() = runDesktopComposeUiTest(WINDOW_W, WINDOW_H) {
        val case = Case(agents(5, 24))
        case.widthPx = 1_000
        strip(case)
        val thrown = runCatching {
            case.widthPx = null
            waitForIdle()
            stripNode()
        }.exceptionOrNull()
        assertEquals(null, thrown?.let { it::class.simpleName + ": " + it.message?.take(160) }, "unbounded width")
    }

    @Test
    fun `attack 5 - every chip and run chip says what it is (a role)`() = runDesktopComposeUiTest(WINDOW_W, WINDOW_H) {
        val case = Case(agents(20, 24))
        case.widthPx = (411 * 2.625f).roundToInt()
        strip(case)
        val noRole = chipNodes().filter { !it.config.contains(SemanticsProperties.Role) }.map { it.text() }
        assertEquals(emptyList(), noRole, "chips a screen reader announces with no role")
    }
}
