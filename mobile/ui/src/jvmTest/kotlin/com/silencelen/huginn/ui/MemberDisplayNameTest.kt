package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.silencelen.huginn.data.ProjectDashboard
import com.silencelen.huginn.data.ProjectDashboardMember
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.system.HOUSE_MENU_SECTION_TAG
import com.silencelen.huginn.ui.system.HouseMenu
import com.silencelen.huginn.ui.system.HouseMenuItem
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A member's DISPLAY NAME (`label`) is what both shells call it in every project
 * view; without one, its role. The session's own name never changes, so neither
 * the tmux name nor the peer name is ever drawn in its place.
 */
@OptIn(ExperimentalTestApi::class)
class MemberDisplayNameTest {
    private val nowMs = 1_800_000_000_000L
    private val project = ProjectRow(
        id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 3, alive = 3,
    )
    private val live = listOf(
        ProjectLive(role = "lead", name = "release-lead", present = true, alive = true, lead = true, state = "idle", label = "Coordinator"),
        ProjectLive(role = "db", name = "release-db", present = true, alive = true, state = "idle", label = "Schema work"),
        ProjectLive(role = "docs", name = "release-docs", present = true, alive = true, state = "idle"),
    )

    private fun ComposeUiTest.frames(n: Int = 3) = repeat(n) { mainClock.advanceTimeByFrame() }

    @Test
    fun `a label names the member, and a missing or blank one falls back to the role`() {
        assertEquals("Schema work", memberLabel(live[1]))
        assertEquals("docs", memberLabel(live[2]))
        assertEquals("docs", memberLabel(live[2].copy(label = "   ")), "a blank label is no label")
        assertEquals("Coordinator (lead)", memberLabel(live[0]), "the lead is still said out loud")
        assertEquals("lead", memberLabel(live[0].copy(label = null)))
        assertEquals("Schema work", memberLabel(ProjectDashboardMember(role = "db", name = "release-db", label = "Schema work")))
    }

    @Test
    fun `the tree names members by label, and by role without one`() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectsListView(
                    projects = listOf(project), nowMs = nowMs, expanded = setOf("p1"), members = mapOf("p1" to live),
                    onToggle = {}, onOpenProject = {}, onOpenMember = { _, _ -> },
                )
            }
        }
        frames()
        onNodeWithText("Schema work").assertExists()
        onNodeWithText("docs").assertExists()
        onNodeWithText("Coordinator (lead)").assertExists()
        onAllNodesWithText("db").assertCountEquals(0)
    }

    @Test
    fun `the dashboard names members by label too`() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectDashboardView(
                    dashboard = ProjectDashboard(
                        members = listOf(
                            ProjectDashboardMember(role = "db", name = "release-db", present = true, alive = true, state = "idle", label = "Schema work"),
                            ProjectDashboardMember(role = "docs", name = "release-docs", present = true, alive = true, state = "idle"),
                        ),
                    ),
                    nowMs = nowMs,
                    onOpenMember = {},
                )
            }
        }
        frames()
        onNodeWithText("Schema work").assertExists()
        onNodeWithText("docs").assertExists()
        onAllNodesWithText("db").assertCountEquals(0)
    }

    @Test
    fun `a member row draws the shell's own control when given one, and the phone's default draws none`() = runComposeUiTest {
        var withSlot by androidx.compose.runtime.mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectsListView(
                    projects = listOf(project), nowMs = nowMs, expanded = setOf("p1"), members = mapOf("p1" to live),
                    onToggle = {}, onOpenProject = {}, onOpenMember = { _, _ -> },
                    memberTrailing = if (withSlot) ({ _, m -> Box(Modifier.testTag("trail.${m.role}")) }) else null,
                )
            }
        }
        frames()
        onAllNodesWithTag("trail.db", useUnmergedTree = true).assertCountEquals(0)
        withSlot = true
        frames()
        listOf("lead", "db", "docs").forEach { onAllNodesWithTag("trail.$it", useUnmergedTree = true).assertCountEquals(1) }
    }

    @Test
    fun `a house menu draws a section header that cannot be pressed`() = runComposeUiTest {
        val pressed = mutableListOf<String>()
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                HouseMenu(
                    expanded = true,
                    onDismiss = {},
                    items = listOf(
                        HouseMenuItem("Schema work", header = true) { pressed += "header" },
                        HouseMenuItem("Rename…") { pressed += "rename" },
                    ),
                )
            }
        }
        frames(40)
        val header = onAllNodesWithTag(HOUSE_MENU_SECTION_TAG, useUnmergedTree = true)
        header.assertCountEquals(1)
        header[0].assertHasNoClickAction()
        onNodeWithText("Rename…").assertExists()
        assertEquals(emptyList(), pressed)
    }
}
