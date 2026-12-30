package com.silencelen.huginn.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.Counting
import com.silencelen.huginn.data.GraphRate
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.MapStanding
import com.silencelen.huginn.data.Plan
import com.silencelen.huginn.data.PlanLimit
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionGraph
import com.silencelen.huginn.data.SessionMetaSaver
import com.silencelen.huginn.ui.OverviewDensity
import com.silencelen.huginn.ui.SessionOverviewView
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test

/** What Overview draws of a session that is not counted yet, that rests, and that works. The figures' own rules: OverviewFactsTest. */
@OptIn(ExperimentalTestApi::class)
class OverviewStandingTest {
    private val now = 1_788_188_400_000L
    private val plan = Plan(listOf(
        PlanLimit("weekly_all", "weekly", "Current week, all models", 50.0, resetsAt = "2026-09-02T17:00:00+00:00"),
        PlanLimit("weekly_scoped", "weekly", "Current week (Fable)", 60.0, resetsAt = "2026-09-02T17:00:00+00:00"),
    ))

    private fun drawn(graph: SessionGraph?, standing: MapStanding = MapStanding(), look: androidx.compose.ui.test.ComposeUiTest.() -> Unit) = runComposeUiTest {
        // The dot of a working session breathes for ever: the clock stands still, or nothing here is ever idle.
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme {
                SessionOverviewView(
                    null, graph, plan, now, "goal", "", SessionMetaSaver.State.IDLE, OverviewDensity.COMPACT, {}, {}, {},
                    standing = standing, session = Session("alex", model = "Opus 5.6", effort = "high"),
                )
            }
        }
        mainClock.advanceTimeBy(500)
        look()
    }

    private fun graph(active: Boolean) = SessionGraph(
        generatedAt = now / 1000, totals = GraphTotals(wallMs = 3_600_000, turns = 7, models = listOf("claude-opus-5-6"), efforts = listOf("high", "xhigh")),
        rate = GraphRate(tokensPerMin10 = 18_100, activeRecently = active),
    )

    @Test
    fun `a session that is still counted says so, and shows no zeros`() = drawn(null, MapStanding(counting = Counting(14, 100))) {
        onNodeWithText("Still counting. This is a long conversation.").assertExists()
        onNodeWithText("Model: Opus 5.6 · Effort: high").assertExists()
        onAllNodesWithText("turns").assertCountEquals(0)
        onAllNodesWithText("0", substring = false).assertCountEquals(0)
        onNodeWithText("goal").assertExists()
    }

    @Test
    fun `a session that rests has no pace card`() = drawn(graph(active = false)) {
        onNodeWithText("7").assertExists()
        onAllNodesWithText("Pace").assertCountEquals(0)
        onNodeWithText("Model: Opus 5.6 · Effort: high, xhigh").assertExists()
    }

    @Test
    fun `one that works is measured against its own limit, by its name`() = drawn(graph(active = true)) {
        onNodeWithText("Pace").assertExists()
        onNodeWithText("before this week's limit for all models", substring = true).assertExists()
        onAllNodesWithText("Fable", substring = true).assertCountEquals(0)
    }

    @Test
    fun `old numbers stand with their time, and no pace`() = drawn(graph(active = true), MapStanding(counting = Counting(14, 100), numbersFromMs = now - 300_000)) {
        onNodeWithText("Numbers from 5m ago. The server is counting this conversation again: 14% so far.").assertExists()
        onNodeWithText("7").assertExists()
        onAllNodesWithText("Pace").assertCountEquals(0)
    }
}
