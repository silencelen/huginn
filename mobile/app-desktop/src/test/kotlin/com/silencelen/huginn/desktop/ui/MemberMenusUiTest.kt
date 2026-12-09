package com.silencelen.huginn.desktop.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.desktop.ui.common.ProjectVerbs
import com.silencelen.huginn.desktop.ui.common.RowMenu
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.desktop.ui.common.projectHeaderMenu
import com.silencelen.huginn.ui.system.HOUSE_MENU_SECTION_TAG
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The member menus as drawn: a tree member row answers a right-click (no ⋮ on it
 * since member rows look like session rows), the detail header draws ONE ⋮ whose
 * menu is two headed sections, and the display-name dialog sends what was typed
 * and shows a refusal word for word.
 *
 * ⚠ `mainClock.autoAdvance = false` BEFORE `setContent`, frames stepped by hand:
 * a live row's pulse never goes idle under an advancing clock.
 */
@OptIn(ExperimentalTestApi::class)
class MemberMenusUiTest {
    private val project = ProjectRow(
        id = "p1", name = "Release", slug = "release", kind = "software", status = "active", memberCount = 2, alive = 2,
    )
    private val lead = ProjectLive(role = "lead", name = "release-lead", present = true, alive = true, lead = true, state = "idle")
    private val db = ProjectLive(
        role = "db", name = "release-db", claudeName = "release/db", present = true, alive = true, state = "idle", label = "Schema work",
    )

    private fun verbs(log: MutableList<String>) = ProjectVerbs(
        open = { log += "open project" },
        rename = { log += "rename project" },
        setStatus = { _, _ -> },
        delete = {},
        openMember = { _, m -> log += "open ${m.name}" },
        message = { _, m -> log += "message ${m.role}" },
        endMember = { _, m -> log += "kill ${m.name}" },
        renameMember = { _, m -> log += "label ${m.role}" },
        interrupt = { log += "interrupt $it" },
        copyName = { log += "copy $it" },
        compact = { log += "compact $it" },
        newTask = { _, m -> log += "task ${m.role}" },
        wrapUp = { _, m -> log += "wrap ${m.role}" },
    )

    private fun ComposeUiTest.frames(n: Int = 40) = repeat(n) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.tree(log: MutableList<String>) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus {
                    ProjectTree(
                        projects = listOf(project),
                        nowMs = 0L,
                        expanded = setOf("p1"),
                        members = mapOf("p1" to listOf(lead, db)),
                        verbs = verbs(log),
                        onToggle = {},
                        onOpenProject = {},
                        onOpenMember = { _, _ -> },
                    )
                }
            }
        }
        frames(3)
    }

    @Test
    fun `a tree member row opens the member menu on a right-click`() = runComposeUiTest {
        val log = mutableListOf<String>()
        tree(log)
        onNodeWithText("Schema work").performMouseInput { rightClick() }
        frames()
        onNodeWithText("Kill session").assertExists()
        onNodeWithText("Rename…").performClick()
        frames()
        assertEquals(listOf("label db"), log, "Rename… on a member sets its display name")
    }

    @Test
    fun `a tree member row has its own right-click menu with the same list`() = runComposeUiTest {
        val log = mutableListOf<String>()
        tree(log)
        // One node per member row (its dot); the row, just past the dot, is the menu's door (no ⋮).
        val rows = onAllNodesWithTag(com.silencelen.huginn.ui.PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true)
        rows.assertCountEquals(2)
        rows[1].performMouseInput { rightClick(androidx.compose.ui.geometry.Offset(width + 4f, height / 2f)) }
        frames()
        onNodeWithText("Ask to wrap up").performClick()
        frames()
        assertEquals(listOf("wrap db"), log)
    }

    @Test
    fun `the detail header draws one menu button holding both sections`() = runComposeUiTest {
        val log = mutableListOf<String>()
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus { ProjectCrumb(project, db, verbs(log), onBackToProject = {}) }
            }
        }
        frames(3)
        onNodeWithText("Schema work").assertExists()
        val doors = onAllNodes(hasContentDescription("actions", substring = true, ignoreCase = true))
        doors.assertCountEquals(1)
        doors[0].performClick()
        frames()
        val sections = onAllNodesWithTag(HOUSE_MENU_SECTION_TAG, useUnmergedTree = true)
        sections.assertCountEquals(2)
        sections[0].assertHasNoClickAction()
        sections[1].assertHasNoClickAction()
        // Each verb once per thing it acts on: the member's Rename… and the project's.
        onAllNodesWithText("Rename…").assertCountEquals(2)
        onAllNodesWithText("Kill session").assertCountEquals(1)
        onAllNodesWithText("Delete…").assertCountEquals(1)
    }

    @Test
    fun `a right-click menu draws a section header too, and pressing it does nothing`() = runComposeUiTest {
        val log = mutableListOf<String>()
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus {
                    RowMenu({ projectHeaderMenu(project, db, verbs(log)) }) { Text("target") }
                }
            }
        }
        frames(3)
        onNodeWithText("target").performMouseInput { rightClick() }
        frames()
        val sections = onAllNodesWithTag(HOUSE_MENU_SECTION_TAG, useUnmergedTree = true)
        sections.assertCountEquals(2)
        sections[0].assertHasNoClickAction()
        onAllNodesWithText("Rename…").assertCountEquals(2)
        assertEquals(emptyList(), log)
    }

    @Test
    fun `the display-name dialog sends what was typed, an empty field clears, and a refusal shows verbatim`() = runComposeUiTest {
        val sent = mutableListOf<String?>()
        var open by mutableStateOf(true)
        val refusal = "a display name is at most 40 characters"
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                if (open) {
                    MemberLabelDialog(
                        member = db,
                        onDismiss = { open = false },
                        onSave = { label -> sent += label; if (label != null && label.length > 40) refusal else null },
                    )
                }
            }
        }
        frames(3)
        val long = "x".repeat(41)
        onNodeWithTag(MEMBER_LABEL_FIELD).performTextReplacement(long)
        frames(3)
        onNodeWithText("Save").performClick()
        frames()
        assertEquals(listOf<String?>(long), sent)
        onNodeWithText(refusal).assertExists()
        assertEquals(true, open, "a refused name keeps the dialog open, with what was typed still in it")
        onNodeWithTag(MEMBER_LABEL_FIELD).performTextReplacement("")
        frames(3)
        onNodeWithText("Save").performClick()
        frames()
        assertEquals(listOf<String?>(long, null), sent, "an empty field clears the display name")
        assertEquals(false, open, "an accepted name closes the dialog")
    }
}
