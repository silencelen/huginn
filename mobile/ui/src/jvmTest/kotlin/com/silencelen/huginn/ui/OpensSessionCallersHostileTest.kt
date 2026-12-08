package com.silencelen.huginn.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.ProjectDashboardMember
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Check 2 on the empty-name rule in `ProjectRules.opensSession`, through its
 * callers on the phone side: the tree's rows and the dashboard's gate. A member
 * WITH a session name must open exactly when it opened before the rule (unless
 * it is ended and gone); a member with none must not open.
 *
 * `mainClock.autoAdvance = false` BEFORE `setContent`; frames stepped by hand.
 */
@OptIn(ExperimentalTestApi::class)
class OpensSessionCallersHostileTest {
    private val nowMs = 1_800_000_000_000L
    private val endedAt = 1_700_000_000_000L
    private val project = ProjectRow(
        id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 9, alive = 4,
    )

    /** Every flag set of a member that HAS a session name, with whether it opened before the rule. */
    private val named: List<Pair<ProjectLive, Boolean>> = buildList {
        var i = 0
        for (ended in listOf(false, true)) for (present in listOf(false, true)) for (alive in listOf(false, true)) {
            val m = ProjectLive(
                role = "r$i", name = "release-r$i", present = present, alive = alive, endedAt = if (ended) endedAt else null,
            )
            add(m to !(ended && !present && !alive))
            i++
        }
    }

    @Test
    fun `the phone's tree opens every named member that opened before, and no other`() = runComposeUiTest {
        val opened = mutableListOf<String>()
        val planned = ProjectLive(role = "planned", name = "")
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectsListView(
                    projects = listOf(project), nowMs = nowMs, expanded = setOf("p1"),
                    members = mapOf("p1" to (named.map { it.first } + planned)),
                    onToggle = {}, onOpenProject = {}, onOpenMember = { _, m -> opened += m.name },
                )
            }
        }
        repeat(3) { mainClock.advanceTimeByFrame() }
        (named.map { it.first.role } + planned.role).forEach { role ->
            onNodeWithText(role).performClick()
            repeat(3) { mainClock.advanceTimeByFrame() }
        }
        assertEquals(named.filter { it.second }.map { it.first.name }, opened)
    }

    @Test
    fun `the dashboard's gate opens every named member that opened before, and no other`() {
        val misses = named.mapNotNull { (m, before) ->
            val d = ProjectDashboardMember(role = m.role, name = m.name, present = m.present, alive = m.alive, endedAt = m.endedAt)
            val now = ProjectRules.opensSession(d)
            if (now != before) "${m.role} present=${m.present} alive=${m.alive} endedAt=${m.endedAt}: opens=$now, before=$before" else null
        }
        val unnamed = ProjectDashboardMember(role = "planned", name = "")
        assertTrue(misses.isEmpty() && !ProjectRules.opensSession(unnamed), misses.joinToString("\n"))
    }
}
