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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import com.silencelen.huginn.ui.PROJECT_MEMBER_DOT_TAG
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.desktop.ui.common.ProjectVerbs
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.desktop.ui.common.labelsOf
import com.silencelen.huginn.desktop.ui.common.projectMenu
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Check 2 on the member rows' keys (role, end, session name) and the detail
 * header's layout: two rows that share one key, a row whose end changes under an
 * open menu, the header at 360-600 dp with long names and a long status, and the
 * empty-name rule as the desktop menus see it.
 *
 * Every UI test sets `mainClock.autoAdvance = false` BEFORE `setContent` and
 * steps frames by hand.
 */
@OptIn(ExperimentalTestApi::class)
class MemberKeysHeaderHostileTest {
    private val project = ProjectRow(
        id = "p1", name = "Status page flap", slug = "statusflap", kind = "software", status = "active", memberCount = 2, alive = 2,
    )
    private val longProject = ProjectRow(
        id = "p1", name = "W".repeat(40), slug = "statusflap", kind = "software", status = "proposed", memberCount = 12, alive = 9,
    )
    private val db = ProjectLive(
        role = "db", name = "statusflap-db", claudeName = "statusflap/db", present = true, alive = true, state = "idle", label = "Schema",
    )
    private val docs = ProjectLive(
        role = "docs", name = "statusflap-docs", claudeName = "statusflap/docs", present = true, alive = true, state = "idle", label = "Docs",
    )
    private val api = ProjectLive(role = "api", name = "")
    private val endedSec = 1_765_000_000L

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
        sessionOf = { null },
    )

    private fun ComposeUiTest.frames(n: Int = 40) = repeat(n) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.tree(log: MutableList<String>, members: () -> List<ProjectLive>) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus {
                    Box(Modifier.width(900.dp)) {
                        ProjectTree(
                            projects = listOf(project),
                            nowMs = 0L,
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

    private fun ComposeUiTest.shown(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().size

    private fun ComposeUiTest.top(label: String) =
        onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.top

    /** The member row (by its dot) on the same line as the row that shows [label]. */
    private fun ComposeUiTest.doorOf(label: String): Int {
        val y = onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.center.y
        val doors = onAllNodesWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        return doors.indices.minBy { abs(doors[it].boundsInRoot.center.y - y) }
    }

    /** A right-click on member row [i], just past its dot: the row is the member menu's door (it has no ⋮). */
    private fun ComposeUiTest.rightClickRow(i: Int) =
        onAllNodesWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true)[i].performMouseInput { rightClick(Offset(width + 4f, height / 2f)) }

    // ------------------------------------------------------------ attack 1: keys

    @Test
    fun `a menu open on one of two rows keyed alike stays on the row it was opened on when a poll swaps them`() = runComposeUiTest {
        val log = mutableListOf<String>()
        // One role, one end second and one session name (the tmux name was reused):
        // one key twice. One row is still winding down (its session is there), one is gone.
        val winding = db.copy(label = "Winding", endedAt = endedSec)
        val gone = db.copy(label = "Gone", present = false, alive = false, endedAt = endedSec)
        var cluster by mutableStateOf(listOf(docs, winding, gone))
        tree(log) { cluster }
        val before = listOf("Winding", "Gone").sortedBy { top(it) }
        rightClickRow(doorOf("Gone"))
        frames()
        val own = listOf(shown("Open"), shown("Copy session name"))
        cluster = listOf(docs, gone, winding)
        frames()
        val after = listOf("Winding", "Gone").sortedBy { top(it) }
        val moved = shown("Open")
        if (moved > 0) {
            onAllNodesWithText("Open")[0].performClick()
            frames()
        }
        // RESTATED by the lead (12-08): rows with one role, one end second and one session name are
        // two records of ONE member, and every verb names a member by exactly those (its tmux name,
        // its role), so which of the two the open menu belongs to after a swap cannot reach anyone
        // else. What must hold, and does: the menu opened on the gone row offered only what the gone
        // row may, and whatever ran after the swap ran on this member's own session.
        assertTrue(
            own == listOf(0, 1) && log.all { it == "open p1 statusflap-db" },
            "opened on the gone row (its menu: Open x${own[0]}, Copy x${own[1]}); after a poll swapped the two rows keyed " +
                "(db, $endedSec, statusflap-db), rows $before -> $after, the open menu offers Open x$moved; log $log",
        )
    }

    @Test
    fun `rows keyed alike twice over, with a menu open, survive a reshuffle, an empty poll and a refill`() = runComposeUiTest {
        val log = mutableListOf<String>()
        val gone = db.copy(present = false, alive = false, endedAt = endedSec)
        var cluster by mutableStateOf(listOf(gone, gone, api, api))
        tree(log) { cluster }
        onAllNodesWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true).assertCountEquals(4)
        rightClickRow(1)
        frames()
        cluster = listOf(api, gone, api, gone, gone)
        frames()
        cluster = emptyList()
        frames()
        cluster = listOf(gone, api)
        frames()
        onAllNodesWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true).assertCountEquals(2)
        listOf("Copy session name", "Rename…").forEach { verb ->
            if (shown(verb) > 0) {
                onAllNodesWithText(verb)[0].performClick()
                frames()
            }
        }
        assertTrue(log.all { it == "copy statusflap-db" || it == "label p1 api" }, "a verb reached something these rows do not share: $log")
    }

    @Test
    fun `a row asked to end while its menu is open never hands the ended row its Kill`() = runComposeUiTest {
        val log = mutableListOf<String>()
        var cluster by mutableStateOf(listOf(docs, db))
        tree(log) { cluster }
        rightClickRow(doorOf("Schema"))
        frames()
        val offered = shown("Kill session")
        // The poll: asked to wrap up and still winding down. Its end changes, so its key does.
        cluster = listOf(docs, db.copy(endedAt = endedSec))
        frames()
        val still = shown("Kill session")
        if (still > 0) {
            onAllNodesWithText("Kill session")[0].performClick()
            frames()
        }
        assertTrue(offered == 1 && log.isEmpty(), "the live menu offered Kill x$offered; once the row ended: Kill x$still; log $log")
    }

    // ------------------------------------------------------------ attack 2: the header

    /** The header at 600-360 dp: each time the menu button or a name gives out, against its width at 900 dp. */
    private fun ComposeUiTest.crumbMisses(row: ProjectRow, member: ProjectLive?, door: String, names: List<String>): List<String> {
        var paneDp by mutableStateOf(900)
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus {
                    Box(Modifier.width(paneDp.dp)) {
                        ProjectCrumb(row, member, verbs(mutableListOf()), onBackToProject = {})
                    }
                }
            }
        }
        frames(3)
        fun nameWidth(text: String) = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.width
        val natural = names.map { nameWidth(it) }
        val naturalDoor = onNodeWithContentDescription(door).fetchSemanticsNode().boundsInRoot.width
        val floor = with(density) { 32.dp.toPx() }
        val misses = mutableListOf<String>()
        listOf(600, 480, 420, 360).forEach { at ->
            paneDp = at
            frames(3)
            val pane = with(density) { at.dp.toPx() }
            val d = onNodeWithContentDescription(door).fetchSemanticsNode().boundsInRoot
            if (d.width < naturalDoor * 0.75f || d.right > pane + 0.5f) {
                misses += "${at}dp: the menu button is ${d.width}px wide at ${d.left}..${d.right} (${naturalDoor}px at 900dp)"
            }
            names.forEachIndexed { i, n ->
                val w = nameWidth(n)
                if (w < minOf(natural[i], floor)) misses += "${at}dp: name ${i + 1} is ${w}px wide (${natural[i]}px at 900dp)"
            }
        }
        return misses
    }

    @Test
    fun `the member header at 360-600 dp keeps its menu button and the start of both long names`() = runComposeUiTest {
        val member = db.copy(label = "M".repeat(40), needsYou = true)
        val misses = crumbMisses(longProject, member, "Member and project actions", listOf(ProjectRules.label(longProject), "M".repeat(40)))
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `the project-only header at 360-600 dp keeps its menu button and the start of a long name beside a long status`() = runComposeUiTest {
        val misses = crumbMisses(longProject, null, "Project actions", listOf(ProjectRules.label(longProject)))
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    // ------------------------------------------------------------ attack 3: opensSession in the menus

    @Test
    fun `every named member that opened before still offers Open in its menu, and opensSession agrees`() {
        val misses = mutableListOf<String>()
        for (ended in listOf(false, true)) for (present in listOf(false, true)) for (alive in listOf(false, true)) {
            val m = db.copy(present = present, alive = alive, endedAt = if (ended) endedSec else null)
            val before = !(ended && !present && !alive)
            val labels = labelsOf(projectMenu(project, m, verbs(mutableListOf())))
            if (("Open" in labels) != before || ProjectRules.opensSession(m) != before) {
                misses += "ended=$ended present=$present alive=$alive: opensSession=${ProjectRules.opensSession(m)}, menu $labels"
            }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `a member never spawned offers Rename only, whatever a poll says of it`() {
        val misses = mutableListOf<String>()
        for (present in listOf(false, true)) for (alive in listOf(false, true)) for (needsYou in listOf(false, true)) {
            val m = api.copy(present = present, alive = alive, needsYou = needsYou)
            val labels = labelsOf(projectMenu(project, m, verbs(mutableListOf())))
            if (labels != listOf("Rename…")) misses += "present=$present alive=$alive needsYou=$needsYou: $labels"
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }
}
