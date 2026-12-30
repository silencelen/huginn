package com.silencelen.huginn

import com.silencelen.huginn.data.Counting
import com.silencelen.huginn.data.EstCost
import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.PlanLimit
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionOverview
import com.silencelen.huginn.data.localTimeFormat
import com.silencelen.huginn.ui.ModelLabels
import com.silencelen.huginn.ui.OverviewCadence
import com.silencelen.huginn.ui.OverviewFacts
import com.silencelen.huginn.ui.OverviewFormat
import com.silencelen.huginn.ui.PlanFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the Overview knows, without any drawing of it. */
class OverviewFactsTest {
    private val end = "2026-08-31T17:00:00+00:00"
    private val now = PlanFormat.parseIsoToEpochMs(end)!! - 7_200_000
    private val plan = Plan(listOf(
        PlanLimit("session", "session", "Current session", 17.0, resetsAt = end),
        PlanLimit("weekly_all", "weekly", "Current week, all models", 50.0, resetsAt = end),
        PlanLimit("weekly_scoped", "weekly", "Current week (Fable)", 60.0, resetsAt = end),
    ))
    private val totals = GraphTotals(wallMs = 3_600_000, turns = 7, models = listOf("claude-opus-5-6"), efforts = listOf("high", "xhigh"), activeAgents = 2)
    private fun graph(active: Boolean = true, t: GraphTotals = totals) = SessionGraph(sessionId = "c1", generatedAt = 10, totals = t, rate = GraphRate(tokensPerMin10 = 1_000, activeRecently = active))
    private fun facts(g: SessionGraph?, s: MapStanding = MapStanding(), row: Session? = null, o: SessionOverview? = null) = OverviewFacts.of(o, g, s, row, plan)
    private fun words(f: OverviewFacts) = f.words(now, localTimeFormat(now))

    @Test
    fun `a session that rests has no pace`() {
        assertTrue(facts(graph()).hasPace)
        assertFalse(facts(graph(active = false)).hasPace, "it would count on with a rate of yesterday")
        assertEquals(false, facts(graph(active = false)).working)
    }

    @Test
    fun `the pace is measured against the limit that fits the model, by its name`() {
        fun line(model: String?, t: GraphTotals = totals) = facts(graph(t = t), row = Session("alex", model = model)).let { OverviewFormat.pace(it.rate!!, it.limits, now, 3_600_000)!!.line }
        assertEquals("At this pace, about 120.0k tokens more before this week's limit for all models resets in 2h 0m", line("Opus 5.6"))
        assertEquals("At this pace, about 120.0k tokens more before this week's limit for Fable resets in 2h 0m", line("Fable 5.1"))
        assertTrue("all models" in line(null), "by what it used, when its row does not say")
        assertTrue("for Fable" in line(null, totals.copy(models = listOf("claude-fable-5-1"))))
        assertTrue("all models" in line(null, totals.copy(models = listOf("claude-fable-5-1", "claude-opus-5-6"))), "nobody knows which of the two it is on")
        assertEquals(listOf("the 5-hour limit", "this week's limit for all models"), OverviewFormat.limitsFor(plan, "claude-opus-5-6")?.limits?.map { it.label })
        assertNull(OverviewFormat.limitsFor(null, "Opus"))
        val versions = Plan(listOf(PlanLimit("weekly_scoped", "weekly", "Current week (Opus 5)", resetsAt = end), PlanLimit("weekly_scoped", "weekly", "Current week", resetsAt = end), PlanLimit("monthly", null, "Current month")))
        assertEquals(listOf("this week's limit for Opus 5", "Current month"), OverviewFormat.limitsFor(versions, "Opus 5.6")?.limits?.map { it.label })
        assertEquals(listOf("Current month"), OverviewFormat.limitsFor(versions, "Opus 4.8")?.limits?.map { it.label })
    }

    @Test
    fun `nothing counted yet is not zero, and what the row knows is there`() {
        val f = facts(null, MapStanding(counting = Counting(14, 100)), Session("alex", state = "running", model = "Opus 5.6", effort = "high"))
        val figures = listOf(f.totals, f.rate, f.startedAt, f.lastedMs, f.tokens, f.tokensWritten, f.turns, f.yourMessages, f.toolCalls, f.toolErrors, f.files, f.agents, f.agentsNow, f.compactions, f.cost)
        assertTrue(figures.all { it == null }, "$figures")
        assertFalse(f.hasPace)
        assertEquals(true, f.working)
        assertEquals("Model: Opus 5.6 · Effort: high", f.modelLine)
        assertEquals(listOf("Still counting. This is a long conversation.", "14% of it is read. The numbers come here by themselves."), words(f))
        assertEquals("The numbers come here by themselves.", words(facts(null, MapStanding(counting = Counting()))).last(), "others are before it")
        assertNull(facts(null).modelLine)
        assertNull(facts(null).working)
    }

    @Test
    fun `old numbers say since when, and tell no pace`() {
        val again = facts(graph(), MapStanding(counting = Counting(14, 100), numbersFromMs = now - 300_000), Session("alex", state = "idle"))
        assertEquals(listOf("Numbers from 5m ago. The server is counting this conversation again: 14% so far."), words(again))
        assertEquals(7, again.turns)
        assertFalse(again.hasPace)
        assertNull(again.agentsNow)
        assertEquals(false, again.working, "by its row, not by what was so five minutes ago")
        assertEquals(listOf("Numbers from a moment ago. The server has not answered since."), words(facts(graph(), MapStanding(unanswered = true, numbersFromMs = now - 5_000))))
        assertEquals(listOf("No answer from the server yet. The numbers come here once it answers."), words(facts(null, MapStanding(unanswered = true))))
        assertEquals(emptyList(), words(facts(null, MapStanding(unanswered = true, note = "busy"))), "the server's own words stand there")
        assertEquals(emptyList(), words(facts(graph())))
    }

    @Test
    fun `the later of the header and the map is what counts`() {
        fun header(at: Long) = SessionOverview(sessionId = "c1", generatedAt = at, totals = totals.copy(turns = 9))
        assertEquals(9, facts(graph(), o = header(11)).turns)
        assertEquals(7, facts(graph(), o = header(10)).turns)
        assertEquals(9, facts(null, o = header(1)).turns)
    }

    @Test
    fun `a wrong clock on the device does not move the end of a limit`() {
        // Two hours slow: it would tell of four hours left.
        val f = facts(graph(), MapStanding(clockAheadMs = 7_200_000))
        assertEquals(now, f.serverNowMs(now - 7_200_000))
    }

    @Test
    fun `each word of the model line says what it is, once`() {
        assertEquals("Model: Opus 5.6 · Effort: high, xhigh", facts(graph()).modelLine)
        assertEquals("Models: Opus 5.5, Haiku 4.5", OverviewFormat.modelLine(listOf("claude-opus-5-5", "claude-haiku-4-5-20251001").map { ModelLabels.named(it) }, emptyList()))
        assertEquals("Effort: high", OverviewFormat.modelLine(emptyList(), listOf("high")))
        assertNull(OverviewFormat.modelLine(emptyList(), emptyList()))
        for ((id, name) in mapOf("claude-opus-5" to "Opus 5", "claude-3-5-sonnet-20241022" to "Sonnet 3.5", "claude-opus-latest" to "Opus", "qwen3:8b" to "qwen3:8b", "claude-" to "claude-", "" to "", "<synthetic>" to "<synthetic>")) assertEquals(name, ModelLabels.named(id))
    }

    @Test
    fun `no price is not known, which is not nothing`() {
        assertNull(facts(graph()).cost)
        assertEquals("~$4.00", facts(graph(t = totals.copy(estCost = EstCost(4.0)))).cost?.value)
    }

    @Test
    fun `a phone that saves data asks for nothing behind another tab`() {
        assertFalse(OverviewCadence.asks(onTab = false, savesData = true))
        assertTrue(OverviewCadence.asks(onTab = true, savesData = true))
        assertTrue(OverviewCadence.asks(onTab = false, savesData = false))
    }

    @Test
    fun `a limit is known by the model it names, wherever that stands, and by its version`() {
        fun limit(label: String, model: String?) = OverviewFormat.limitsFor(Plan(listOf(PlanLimit("weekly_scoped", "weekly", label, resetsAt = end))), model)!!.limits.map { it.label }
        assertEquals(listOf("this week's limit for Sonnet"), limit("Current week (Sonnet only)", "claude-sonnet-5-1"))
        assertEquals(listOf("this week's limit for Opus 5"), limit("Current week (Opus 5)", "Opus 5.6"))
        for ((label, model) in listOf("Current week (Opus 5)" to "Opus 4.5", "Current week (Opus 5.6)" to "Opus 5", "Opus 5 week" to "Opus 50.1", "Current week" to "Opus 5.6", "Current week (Sonnet only)" to "Opus 5.6", "Current week (Sonnet only)" to null, "Weekly" to "week", "Current week (Opus)" to "")) {
            assertEquals(emptyList(), limit(label, model), "\"$label\" for $model")
        }
    }

    @Test
    fun `an answer that is of no use is told apart from none`() {
        val odd = MapStanding(unanswered = true, unfit = true, numbersFromMs = now - 300_000)
        assertEquals(listOf("Numbers from 5m ago. The app could not use what the server has sent since."), words(facts(graph(), odd)))
        assertEquals(listOf("The app could not use the server's answer. It goes on asking."), words(facts(null, odd.copy(numbersFromMs = null))))
        assertEquals(listOf("Numbers from 5m ago."), words(facts(graph(), MapStanding(numbersFromMs = now - 300_000))))
    }
}
