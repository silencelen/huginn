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
import com.silencelen.huginn.ui.TimeWords
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The tree's member rows on the desktop since they look like session rows: no ⋮, the
 * right-click menu as it was, and a session row's hover words on the dot and the time.
 *
 * ⚠ `mainClock.autoAdvance = false` BEFORE `setContent`, frames and the tooltip delay
 * stepped by hand.
 */
@OptIn(ExperimentalTestApi::class)
class MemberRowLookTest {
    private val nowMs = 1_800_000_000_000L
    private val nowSec = nowMs / 1000
    private val project = ProjectRow(
        id = "p1", name = "statusflap", slug = "statusflap", kind = "software", status = "active", memberCount = 2, alive = 2,
    )
    private val db = ProjectLive(role = "db", name = "statusflap-db", claudeName = "statusflap/db", present = true, alive = true, state = "running")
    private val docs = ProjectLive(role = "docs", name = "statusflap-docs", claudeName = "statusflap/docs", present = true, alive = true, state = "idle")
    private val sessions = listOf(
        Session(name = "statusflap-db", activityAt = nowSec - 4 * 3600),
        Session(name = "statusflap-docs", activityAt = nowSec - 20 * 60),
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
    fun `member rows draw no Member actions button, and the project row keeps its own`() = runComposeUiTest {
        tree(mutableListOf()) { listOf(db, docs) }
        onAllNodesWithContentDescription("Member actions").assertCountEquals(0)
        onAllNodesWithContentDescription("Project actions").assertCountEquals(1)
    }

    @Test
    fun `a right-click on a member row opens its menu with the same verbs, on the right member after a poll reorders the cluster (guard)`() =
        runComposeUiTest {
            val log = mutableListOf<String>()
            var cluster by mutableStateOf(listOf(db, docs))
            tree(log) { cluster }
            // Role breaks the tie: db, then docs. Right-click docs' row.
            onNodeWithText("docs").performMouseInput { rightClick() }
            frames()
            val verbs = labelsOf(projectMenu(project, docs, verbs(mutableListOf())))
            assertTrue("Kill session" in verbs && "Rename…" in verbs, "the member menu: $verbs")
            val missing = verbs.filter { onAllNodesWithText(it).fetchSemanticsNodes().isEmpty() }
            assertTrue(missing.isEmpty(), "the right-click menu lacks $missing of $verbs")
            // The next poll: docs needs you, so it moves to the top under the open menu.
            cluster = listOf(db, docs.copy(needsYou = true))
            frames()
            onNodeWithText("Kill session").performClick()
            frames()
            assertEquals(listOf("kill p1 statusflap-docs"), log)
        }

    @Test
    fun `the dot says the member's state words on hover and the time says when it was last active`() = runComposeUiTest {
        tree(mutableListOf()) { listOf(db) }
        // The row itself says no state word: the hover does.
        onAllNodesWithText("working").assertCountEquals(0)
        onNodeWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true).performMouseInput { moveTo(center) }
        hoverWait()
        onNodeWithText("working").assertExists()
        onNodeWithText("4h", useUnmergedTree = true).performMouseInput { moveTo(center) }
        hoverWait()
        onNodeWithText("Last activity ${TimeWords.ago(nowSec - 4 * 3600, nowMs)}").assertExists()
    }
}
