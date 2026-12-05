package com.silencelen.huginn

import com.silencelen.huginn.data.AgentRun
import com.silencelen.huginn.ui.StreamPicker
import com.silencelen.huginn.ui.StreamPicker.Fit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * THE STRIP IS ONE ROW: every stream's chip while they fit (A), one chip per run
 * when they do not (D), and that one row scrolling sideways when even D does
 * not fit. Never a second row, on the phone or the desktop.
 *
 * A strip of thirty wrapping chips was a third of a phone screen before the
 * conversation started. The decision is a pure function over measured widths so
 * the edges — an exact fit, one pixel over — are asserted here and not eyeballed.
 *
 * And what a chip says: the agent's own short description when Claude Code
 * recorded one, else its type and id — "general-purpose · a5d71968" does not
 * tell two agents apart; "Read the changelog" does.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class StreamPickerStripTest {

    private companion object {
        const val NOW = 1_789_460_000L
        const val GAP = 6
    }

    private fun agent(
        id: String,
        description: String? = null,
        task: String? = null,
        summary: String? = null,
        active: Boolean = true,
        updatedAt: Long = NOW - 30,
        startedAt: Long = 0,
        workflowId: String? = null,
        agentType: String? = null,
        status: String? = null,
    ) = AgentRun(
        id = id,
        description = description,
        task = task,
        summary = summary,
        active = active,
        updatedAt = updatedAt,
        startedAt = startedAt,
        workflowId = workflowId,
        agentType = agentType,
        status = status,
    )

    /** [count] running agents of one run, first seen in id order. */
    private fun run(wf: String, count: Int, from: Int = 0): List<AgentRun> = List(count) { i ->
        agent(
            "a${wf.takeLast(2)}${(from + i).toString().padStart(4, '0')}",
            description = "Task ${from + i} of $wf",
            workflowId = wf,
            startedAt = NOW - 600 + from + i,
        )
    }

    // ------------------------------------------------------------ the decision

    @Test
    fun `an exact fit is A and one pixel over is D`() {
        // Main 60, three chips of 120, the pill 50, five gaps of 6: 494.
        val all = listOf(120, 120, 120)
        val byRun = listOf(150)
        assertEquals(Fit.ALL, StreamPicker.fit(60, all, byRun, listOf(50), GAP, 494), "exactly the room there is")
        assertEquals(Fit.BY_RUN, StreamPicker.fit(60, all, byRun, listOf(50), GAP, 493), "one pixel short")
    }

    @Test
    fun `D that fits exactly is D, and one pixel over scrolls`() {
        // D: Main 60, one run chip 150, the pill 50, two gaps: 272.
        val all = listOf(120, 120, 120)
        val byRun = listOf(150)
        assertEquals(Fit.BY_RUN, StreamPicker.fit(60, all, byRun, listOf(50), GAP, 272))
        assertEquals(Fit.BY_RUN_SCROLLS, StreamPicker.fit(60, all, byRun, listOf(50), GAP, 271))
    }

    @Test
    fun `Main alone is A, with or without the pill`() {
        assertEquals(Fit.ALL, StreamPicker.fit(60, emptyList(), emptyList(), emptyList(), GAP, 328))
        assertEquals(Fit.ALL, StreamPicker.fit(60, emptyList(), emptyList(), listOf(64), GAP, 328))
    }

    @Test
    fun `forty running in four runs is D on the desktop and scrolls on a phone`() {
        val all = List(40) { 140 }
        val byRun = List(4) { 160 }
        assertEquals(Fit.BY_RUN, StreamPicker.fit(60, all, byRun, listOf(64), GAP, 1248), "1280 dp less the padding")
        assertEquals(Fit.BY_RUN_SCROLLS, StreamPicker.fit(60, all, byRun, listOf(64), GAP, 328), "360 dp less the padding")
    }

    @Test
    fun `two hundred settled is still one pill and A`() {
        // The pill carries the count; the count does not add chips.
        assertEquals(Fit.ALL, StreamPicker.fit(60, listOf(140, 140), listOf(140, 140), listOf(72), GAP, 500))
    }

    @Test
    fun `with no runs D is A's own chips, so a row that does not fit scrolls`() {
        val lone = List(12) { 140 }
        assertEquals(Fit.BY_RUN_SCROLLS, StreamPicker.fit(60, lone, lone, listOf(64), GAP, 328))
        assertEquals(Fit.ALL, StreamPicker.fit(60, lone, lone, listOf(64), GAP, 2_000))
    }

    @Test
    fun `an unbounded width is A, and a wide row cannot overflow the sum`() {
        val huge = List(200) { Int.MAX_VALUE / 100 }
        assertEquals(Fit.ALL, StreamPicker.fit(60, huge, huge, listOf(64), GAP, Int.MAX_VALUE))
        assertEquals(Fit.BY_RUN_SCROLLS, StreamPicker.fit(60, huge, huge, listOf(64), GAP, 10_000),
            "an Int sum would wrap negative and call this a fit")
    }

    // -------------------------------------------------------------- grouping

    @Test
    fun `a run with two or more running is one chip that says how many`() {
        val agents = run("wf_review01", 3) + agent("b0lone", description = "Solo pass", startedAt = NOW - 10)
        val strip = StreamPicker.strip(StreamPicker.items(agents, NOW))
        assertEquals(2, strip.byRun.size, "one chip for the run, one for the lone agent: ${strip.byRun}")
        val runChip = strip.byRun.first()
        assertTrue(runChip.isRun)
        assertEquals("Run review01 · 3 running", runChip.item.label)
        assertEquals("run:wf_review01", runChip.item.key)
        assertNull(runChip.item.agentId, "a run chip is not a stream")
        assertFalse(runChip.item.header, "it is a chip, not a label")
        assertTrue(runChip.item.running, "it carries the live dot")
        assertEquals(3, runChip.item.count)
        assertEquals(
            strip.all.filter { it.workflowId == "wf_review01" }.map { it.agentId },
            runChip.members.map { it.agentId },
            "the members, in the strip's own order",
        )
        val lone = strip.byRun.last()
        assertFalse(lone.isRun, "a lone agent keeps its own chip")
        assertEquals("b0lone", lone.item.agentId)
    }

    @Test
    fun `a run with only one running is that agent's own chip`() {
        val agents = run("wf_single1", 1) +
            agent("c0done", description = "Done already", workflowId = "wf_single1", active = false, updatedAt = NOW - 900)
        val strip = StreamPicker.strip(StreamPicker.items(agents, NOW))
        assertEquals(1, strip.byRun.size)
        assertFalse(strip.byRun.single().isRun)
        assertEquals("Task 0 of wf_single1", strip.byRun.single().item.label)
    }

    @Test
    fun `the finished agent being read rides inside its run's chip`() {
        val held = agent("d0held", description = "Held open", workflowId = "wf_review01", active = false, updatedAt = NOW - 900)
        val strip = StreamPicker.strip(StreamPicker.items(run("wf_review01", 2) + held, NOW, selectedKey = "d0held"))
        val runChip = strip.byRun.single()
        assertTrue(runChip.isRun)
        assertEquals("Run review01 · 2 running", runChip.item.label, "the count is what is RUNNING")
        assertEquals(listOf(true, true, false), runChip.members.map { it.running }, "running first")
        assertEquals("d0held", runChip.members.last().agentId)
    }

    @Test
    fun `A is every stream's chip with no headers, Main first and the pill apart`() {
        val agents = run("wf_review01", 3) + run("wf_audit002", 2, from = 10) +
            agent("e0lone", description = "Solo") +
            agent("f0settled", description = "Settled", active = false, updatedAt = NOW - 900)
        val items = StreamPicker.items(agents, NOW)
        val strip = StreamPicker.strip(items)
        assertEquals(StreamPicker.MAIN_KEY, strip.main.key)
        assertEquals(6, strip.all.size, "five run members and the lone agent")
        assertTrue(strip.all.none { it.header || it.overflow || it.key == StreamPicker.MAIN_KEY })
        assertTrue(strip.pill?.overflow == true)
        assertEquals(1, strip.pill?.count)
        assertTrue(strip.folded.isEmpty(), "shut: nothing unfolded")
        assertEquals(3, strip.byRun.size, "two runs and the lone agent")

        val open = StreamPicker.strip(StreamPicker.items(agents, NOW, expanded = true))
        assertEquals(listOf("f0settled"), open.folded.mapNotNull { it.agentId }, "open: what the pill stands for")
        assertTrue(open.all.none { it.agentId == "f0settled" }, "and never on the strip as well")
    }

    @Test
    fun `with no runs D is exactly A`() {
        val agents = List(12) { i -> agent("g$i", description = "Lone $i", startedAt = NOW - 100 + i) }
        val strip = StreamPicker.strip(StreamPicker.items(agents, NOW))
        assertEquals(strip.all, strip.byRun.map { it.item })
        assertTrue(strip.byRun.none { it.isRun })
    }

    @Test
    fun `forty running in four runs are four chips with unique keys`() {
        val agents = (0 until 4).flatMap { r -> run("wf_batch0$r", 10, from = r * 10) }
        val strip = StreamPicker.strip(StreamPicker.items(agents, NOW))
        assertEquals(4, strip.byRun.size)
        assertTrue(strip.byRun.all { it.isRun && it.item.count == 10 })
        val keys = strip.byRun.map { it.item.key } + strip.all.map { it.key } + strip.main.key
        assertEquals(keys.size, keys.toSet().size, "a duplicate key is a crash, not a style note")
    }

    // ---------------------------------------------------------------- labels

    @Test
    fun `a recorded description is what the chip says`() {
        val item = StreamPicker.items(listOf(agent("af7ca864cee1939de", description = "Auth smoke test", agentType = "general-purpose")), NOW)[1]
        assertEquals("Auth smoke test", item.label)
        assertEquals("Auth smoke test", item.fullLabel)
        assertEquals("Auth smoke test · af7ca864", StreamPicker.sheetLabel(item))
    }

    @Test
    fun `a long description is clipped on the chip and whole in the list`() {
        val long = "Compare the two mockup variants against the release notes and the screenshots from the phone"
        val item = StreamPicker.items(listOf(agent("a85dfc1f22", description = long)), NOW)[1]
        assertEquals(StreamPicker.LABEL_MAX, item.label.length)
        assertTrue(item.label.endsWith("…"))
        assertEquals(long, item.fullLabel, "the overlay list shows the whole description")
    }

    @Test
    fun `no description is the type and id, as today`() {
        val item = StreamPicker.items(
            listOf(agent("a5d71968aa", task = "You are a READ-ONLY agent on this host", agentType = "general-purpose")),
            NOW,
        )[1]
        assertEquals("general-purpose · a5d71968", item.label)
    }

    @Test
    fun `a blank description counts as none`() {
        val item = StreamPicker.items(listOf(agent("a5d71968aa", description = "  ", agentType = "Explore")), NOW)[1]
        assertEquals("Explore · a5d71968", item.label)
    }

    @Test
    fun `the description outranks the summary and the task`() {
        val item = StreamPicker.items(
            listOf(agent("a1", description = "Read the changelog", summary = "Found three typos", task = "check the changelog")),
            NOW,
        )[1]
        assertEquals("Read the changelog", item.label)
    }

    @Test
    fun `two agents with the same description are told apart`() {
        val items = StreamPicker.items(
            listOf(
                agent("aaaa1111bbbb", description = "Hostile check", startedAt = NOW - 20),
                agent("cccc2222dddd", description = "Hostile check", startedAt = NOW - 10),
            ),
            NOW,
        )
        val a = items[1]
        val b = items[2]
        assertNotEquals(a.label, b.label)
        assertEquals("Hostile check · aaaa1111", a.label)
        assertEquals("Hostile check · cccc2222", b.label)
    }

    @Test
    fun `a description on two lines shows its first`() {
        val item = StreamPicker.items(listOf(agent("a1", description = "Fix the build\nand then the tests")), NOW)[1]
        assertEquals("Fix the build", item.label)
    }
}
