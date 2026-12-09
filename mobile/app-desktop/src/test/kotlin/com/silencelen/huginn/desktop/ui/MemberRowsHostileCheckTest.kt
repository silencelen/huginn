package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.desktop.ui.common.ProjectVerbs
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.desktop.ui.common.labelsOf
import com.silencelen.huginn.desktop.ui.common.projectMenu
import com.silencelen.huginn.ui.PROJECT_MEMBER_DOT_TAG
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.memberLabel
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Hostile checks on the desktop's member rows without their ⋮ (12-08): a right-click
 * reaches the right member's menu on every kind of row after a poll reorders the
 * cluster, the project row keeps its own ⋮, and a winding-down dot says on hover the
 * word its row used to print.
 *
 * Red against the change = a finding; green = a guard (named so).
 * `mainClock.autoAdvance = false` BEFORE `setContent`; frames and the tooltip delay stepped by hand.
 */
@OptIn(ExperimentalTestApi::class)
class MemberRowsHostileCheckTest {
    private val nowMs = 1_800_000_000_000L
    private val nowSec = nowMs / 1000
    private val project = ProjectRow(
        id = "p1", name = "statusflap", slug = "statusflap", kind = "software", status = "active", memberCount = 5, alive = 3,
    )
    private val lead = ProjectLive(
        role = "lead", name = "statusflap-lead", claudeName = "statusflap/lead", present = true, alive = true, state = "idle", lead = true,
    )
    private val docs = ProjectLive(role = "docs", name = "statusflap-docs", claudeName = "statusflap/docs", present = true, alive = true, state = "idle")
    private val db = ProjectLive(role = "db", name = "statusflap-db", claudeName = "statusflap/db", present = true, alive = true, state = "running")

    /** Ended, its session gone: a static row. */
    private val web = ProjectLive(role = "web", name = "statusflap-web", endedAt = nowSec - 180)

    /** Never spawned: no session name. */
    private val qa = ProjectLive(role = "qa", name = "")
    private val sessions = listOf(
        Session(name = "statusflap-lead", activityAt = nowSec - 600),
        Session(name = "statusflap-docs", activityAt = nowSec - 1200),
        Session(name = "statusflap-db", activityAt = nowSec - 60),
    )

    private fun verbs(log: MutableList<String>) = ProjectVerbs(
        open = { log += "open project ${it.id}" },
        rename = { log += "rename project ${it.id}" },
        setStatus = { _, _ -> },
        delete = {},
        openMember = { p, m -> log += "open ${p.id} ${m.name}" },
        message = { p, m -> log += "message ${p.id} ${m.role}" },
        endMember = { p, m -> log += "kill ${p.id} ${m.name}" },
        openTerminal = TerminalVerb("Open in terminal") { log += "terminal $it" },
        renameMember = { p, m -> log += "label ${p.id} ${m.role}" },
        interrupt = { log += "interrupt $it" },
        copyName = { log += "copy $it" },
        compact = { log += "compact $it" },
        restart = { s -> log += "restart ${s.name}" },
        newTask = { p, m -> log += "task ${p.id} ${m.role}" },
        wrapUp = { p, m -> log += "wrap ${p.id} ${m.role}" },
        sessionOf = { name -> sessions.firstOrNull { it.name == name } },
    )

    private fun ComposeUiTest.frames(n: Int = 40) = repeat(n) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.tree(log: MutableList<String>, members: () -> List<ProjectLive>) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus {
                    Box(Modifier.width(600.dp)) {
                        ProjectTree(
                            projects = listOf(project),
                            nowMs = nowMs,
                            expanded = setOf("p1"),
                            members = mapOf("p1" to members()),
                            verbs = verbs(log),
                            onToggle = {},
                            onOpenProject = {},
                            onOpenMember = { _, _ -> },
                        )
                    }
                }
            }
        }
        frames(3)
    }

    /** Past the tooltip's delay, by the test clock. */
    private fun ComposeUiTest.hoverWait() {
        mainClock.advanceTimeBy(1_000)
        frames(5)
    }

    @Test
    fun `a right-click reaches the right member's menu after a poll reorders the cluster, on the lead, an ended row and one never spawned`() =
        runComposeUiTest {
            val log = mutableListOf<String>()
            val before = listOf(lead, docs, web, qa)
            var cluster by mutableStateOf(before)
            tree(log) { cluster }
            onAllNodesWithContentDescription("Member actions").assertCountEquals(0)
            val misses = mutableListOf<String>()
            for (target in listOf(lead, web, qa)) {
                cluster = before
                frames()
                log.clear()
                val labels = labelsOf(projectMenu(project, target, verbs(mutableListOf())))
                val verb = listOf("Ask to wrap up", "Rename…", "Kill session", "Copy session name").firstOrNull { it in labels }
                    ?: labels.firstOrNull()
                if (verb == null) {
                    misses += "${target.role}: its menu is empty"
                    continue
                }
                onNodeWithText(memberLabel(target), useUnmergedTree = true).performMouseInput { rightClick() }
                frames()
                if (onAllNodesWithText(verb).fetchSemanticsNodes().isEmpty()) {
                    misses += "${target.role}: a right-click on its row shows no \"$verb\" (its menu: $labels)"
                    continue
                }
                // The next poll: a member who needs you arrives at the top and every row moves down one.
                cluster = listOf(db.copy(needsYou = true), qa, web, docs, lead)
                frames()
                onNodeWithText(verb).performClick()
                frames()
                val mine = listOfNotNull(target.role, target.name.takeIf { it.isNotEmpty() })
                val line = log.singleOrNull()
                if (line == null || mine.none { line.endsWith(" $it") }) {
                    misses += "${target.role}: \"$verb\" after the reorder did $log"
                }
            }
            assertTrue(misses.isEmpty(), misses.joinToString("\n"))
        }

    @Test
    fun `the project row keeps its own menu button and it still opens the project's menu (guard)`() = runComposeUiTest {
        tree(mutableListOf()) { listOf(lead, docs, web, qa) }
        onAllNodesWithContentDescription("Member actions").assertCountEquals(0)
        onNodeWithContentDescription("Project actions").performClick()
        frames()
        val labels = labelsOf(projectMenu(project, verbs(mutableListOf())))
        val missing = labels.filter { onAllNodesWithText(it).fetchSemanticsNodes().isEmpty() }
        assertTrue(labels.isNotEmpty() && missing.isEmpty(), "the project's menu lacks $missing of $labels")
    }

    @Test
    fun `a winding-down member's dot says winding down on hover, the word its row used to print (guard)`() = runComposeUiTest {
        val winding = ProjectLive(role = "ux", name = "statusflap-ux", present = true, alive = true, state = "idle", endedAt = nowSec - 60)
        tree(mutableListOf()) { listOf(winding) }
        val words = ProjectRules.memberWords(winding)
        assertEquals("winding down", words)
        onAllNodesWithText(words).assertCountEquals(0)
        onNodeWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true).performMouseInput { moveTo(center) }
        hoverWait()
        onNodeWithText(words).assertExists()
    }
}
