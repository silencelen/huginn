package com.silencelen.huginn.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.EstCost
import com.silencelen.huginn.data.GraphTotals
import com.silencelen.huginn.data.GraphTokens
import com.silencelen.huginn.data.ProjectDashboard
import com.silencelen.huginn.data.ProjectDashboardMember
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

/** A project's total is not shown as the whole while some of its sessions are still being counted. */
@OptIn(ExperimentalTestApi::class)
class ProjectCountingTest {
    private fun member(role: String, pending: Boolean, turns: Int = 0, usd: Double? = null) =
        ProjectDashboardMember(role = role, name = "orchard-$role", present = true, alive = true, state = "idle", turns = turns, estCostUsd = usd, pending = pending)

    private fun dashboard(pending: Int) = ProjectDashboard(
        project = ProjectRow(id = "p", name = "Orchard", slug = "orchard", kind = "software", status = "active"),
        totals = GraphTotals(turns = 9, tokens = GraphTokens(output = 1_000_000), estCost = EstCost(usd = 9054.22)),
        members = listOf(member("lead", false, 9, 9054.22), member("engine", pending > 0), member("web", pending > 1)),
        pending = pending,
    )

    @Test fun `it says how many are counted, and nothing once all are`() {
        assertEquals("Counted so far: 1 of 3 sessions. Cost and tokens are too low until all are counted.", dashboardCounting(dashboard(2)))
        assertNull(dashboardCounting(dashboard(0)))
        assertNull(dashboardCounting(ProjectDashboard(pending = 2)))
    }

    @Test fun `a member says that it is still being counted`() {
        fun work(m: ProjectDashboardMember) = memberDetailLines(m).filter { it.startsWith("work") }
        assertEquals(listOf("work  still being counted"), work(member("engine", true)))
        assertEquals(listOf("work  4 turns · 0 tokens · $2.00 · more is being counted"), work(member("engine", true, 4, 2.0)))
        assertEquals(listOf("work  4 turns · 0 tokens · $2.00"), work(member("engine", false, 4, 2.0)))
        assertEquals(emptyList(), work(member("engine", false)))
    }

    @Test fun `both are read from what the server sends, and an older server says neither`() {
        val json = Json { ignoreUnknownKeys = true }
        val now = json.decodeFromString<ProjectDashboard>("""{"pending":7,"members":[{"role":"a","pending":true},{"role":"b","pending":false}]}""")
        assertEquals(listOf(7, true, false), listOf(now.pending, now.members[0].pending, now.members[1].pending))
        val before = json.decodeFromString<ProjectDashboard>("""{"members":[{"role":"a"}]}""")
        assertEquals(listOf(0, false), listOf(before.pending, before.members[0].pending))
    }

    @Test fun `on the page, the cost is one so far until all are counted`() = runComposeUiTest {
        setContent { HuginnTheme { ProjectDashboardView(dashboard = dashboard(2), nowMs = 1_800_000_000_000L, onOpenMember = {}) } }
        onNodeWithText("Counted so far: 1 of 3 sessions", substring = true).assertIsDisplayed()
        onNodeWithText("api cost so far", substring = true).assertExists()
    }

    @Test fun `and then it is the cost`() = runComposeUiTest {
        setContent { HuginnTheme { ProjectDashboardView(dashboard = dashboard(0), nowMs = 1_800_000_000_000L, onOpenMember = {}) } }
        assertEquals(0, onAllNodesWithText("Counted so far", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, onAllNodesWithText("so far", substring = true).fetchSemanticsNodes().size)
        onNodeWithText("api cost", substring = true).assertExists()
    }
}
