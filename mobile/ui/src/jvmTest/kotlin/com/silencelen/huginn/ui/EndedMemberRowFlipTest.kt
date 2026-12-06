package com.silencelen.huginn.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.ProjectDashboard
import com.silencelen.huginn.data.ProjectDashboardMember
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Hostile checks of the ended-member rows: a row that turns from "winding down"
 * to "ended" (its session gone) while the reader is on it, on the projects list
 * and on the dashboard; and that a row which SAYS ended is exactly a row which
 * does not open, for every present/alive combination.
 *
 * ⚠ The clock is stepped by hand (autoAdvance off before setContent).
 */
@OptIn(ExperimentalTestApi::class)
class EndedMemberRowFlipTest {
    private val nowMs = System.currentTimeMillis()
    private val endedSec = nowMs / 1000 - 180

    private val project = ProjectRow(
        id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 2, alive = 2,
    )
    private val lead = ProjectLive(role = "lead", name = "release-lead", present = true, alive = true, lead = true, state = "idle")
    private val winding = ProjectLive(role = "winding-one", name = "release-winding-one", present = true, alive = true, state = "idle", endedAt = endedSec)
    private val ended = ProjectLive(role = "winding-one", name = "release-winding-one", endedAt = endedSec)

    private fun ComposeUiTest.frames(ms: Int = 1_000) = repeat(ms / 16 + 1) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.tap(label: String) {
        onNodeWithText(label).performClick()
        frames()
    }

    @Test
    fun `list - a row that turns ended under the reader stops opening at once, and says ended`() = runComposeUiTest {
        val opened = mutableListOf<String>()
        var members by mutableStateOf(listOf(lead, winding))
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectsListView(
                    projects = listOf(project),
                    nowMs = nowMs,
                    expanded = setOf("p1"),
                    members = mapOf("p1" to members),
                    onToggle = {},
                    onOpenProject = {},
                    onOpenMember = { _, m -> opened += m.name },
                )
            }
        }
        frames(48)
        tap("winding-one")
        assertEquals(listOf("release-winding-one"), opened, "winding down: it opens")
        members = listOf(lead, ended)   // the poll: its session is gone
        frames()
        tap("winding-one")
        tap("winding-one")
        assertEquals(listOf("release-winding-one"), opened, "ended and gone: the same row no longer opens")
        assertTrue(onAllNodesWithText("ended", substring = true).fetchSemanticsNodes().isNotEmpty(), "it says ended")
    }

    @Test
    fun `dashboard - a row that turns ended under the reader stops opening at once, and says ended`() = runComposeUiTest {
        val opened = mutableListOf<String>()
        val windingRow = ProjectDashboardMember(
            role = "winding-one", name = "release-winding-one", present = true, alive = true, state = "idle", endedAt = endedSec,
        )
        val endedRow = ProjectDashboardMember(role = "winding-one", name = "release-winding-one", endedAt = endedSec)
        var board by mutableStateOf(ProjectDashboard(members = listOf(windingRow)))
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectDashboardView(dashboard = board, nowMs = nowMs, onOpenMember = { opened += it.name })
            }
        }
        frames(48)
        tap("winding-one")
        assertEquals(listOf("release-winding-one"), opened, "winding down: it opens")
        board = ProjectDashboard(members = listOf(endedRow))
        frames()
        tap("winding-one")
        tap("winding-one")
        assertEquals(listOf("release-winding-one"), opened, "ended and gone: the same row no longer opens")
        assertTrue(onAllNodesWithText("ended", substring = true).fetchSemanticsNodes().isNotEmpty(), "it says ended")
    }

    @Test
    fun `a row that says ended is exactly a row that does not open, for every present and alive`() {
        for (endedAt in listOf(null, endedSec)) for (present in listOf(false, true)) for (alive in listOf(false, true)) {
            val m = ProjectLive(role = "r", name = "n", present = present, alive = alive, state = "idle", endedAt = endedAt)
            val says = ProjectRules.endedWords(m, nowMs) != null
            assertEquals(!ProjectRules.opensSession(m), says, "endedAt=$endedAt present=$present alive=$alive")
        }
    }
}
