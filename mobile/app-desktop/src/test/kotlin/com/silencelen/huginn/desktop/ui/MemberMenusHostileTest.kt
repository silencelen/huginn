package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.desktop.ui.common.ProjectVerbs
import com.silencelen.huginn.desktop.ui.common.RestartWords
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import com.silencelen.huginn.desktop.ui.common.WithHuginnMenus
import com.silencelen.huginn.desktop.ui.common.labelsOf
import com.silencelen.huginn.desktop.ui.common.projectMenu
import com.silencelen.huginn.ui.system.HOUSE_MENU_SECTION_TAG
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Hostile checks on the member menus and display names, desktop side: which
 * member and which project each verb reaches (another project's member, a list
 * that reorders while a menu is open, members with an empty or a repeated
 * session name), what a member with no session offers, a 40-character display
 * name in the header and the tree, and the overlay class under a
 * SelectionContainer with a MOUSE press.
 *
 * Every UI test sets `mainClock.autoAdvance = false` BEFORE `setContent` and
 * steps frames by hand.
 */
@OptIn(ExperimentalTestApi::class)
class MemberMenusHostileTest {
    private val project = ProjectRow(
        id = "p1", name = "Status page flap", slug = "statusflap", kind = "software", status = "active", memberCount = 2, alive = 2,
    )
    private val db = ProjectLive(role = "db", name = "statusflap-db", claudeName = "statusflap/db", present = true, alive = true, state = "idle")
    private val docs = ProjectLive(role = "docs", name = "statusflap-docs", claudeName = "statusflap/docs", present = true, alive = true, state = "idle")

    /** Planned and not spawned yet: no tmux session, so no session name. */
    private val api = ProjectLive(role = "api", name = "")
    private val web = ProjectLive(role = "web", name = "")

    private fun verbs(log: MutableList<String>, sessions: List<Session> = emptyList()) = ProjectVerbs(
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

    private fun cp(codePoint: Int): String = String(Character.toChars(codePoint))

    /** 40 characters three ways: Latin, wide (CJK), astral (20 code points = 40 UTF-16 units). */
    private fun longNames() = listOf("latin" to "W".repeat(40), "wide" to cp(0x754C).repeat(40), "astral" to cp(0x1F680).repeat(20))

    /** One node per member row (its dot), in the tree's order. */
    private fun ComposeUiTest.memberRows() = onAllNodesWithTag(com.silencelen.huginn.ui.PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true)

    /** A right-click on member row [i], just past its dot: the row is the member menu's door (it has no ⋮). */
    private fun ComposeUiTest.rightClickRow(i: Int) = memberRows()[i].performMouseInput { rightClick(Offset(width + 4f, height / 2f)) }

    private fun ComposeUiTest.tree(
        log: MutableList<String>,
        projects: List<ProjectRow> = listOf(project),
        sessions: List<Session> = emptyList(),
        widthDp: Int = 900,
        members: () -> Map<String, List<ProjectLive>>,
    ) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus {
                    Box(Modifier.width(widthDp.dp)) {
                        ProjectTree(
                            projects = projects,
                            nowMs = 0L,
                            expanded = projects.map { it.id }.toSet(),
                            members = members(),
                            verbs = verbs(log, sessions),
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

    // ------------------------------------------------------- 2. the right session

    @Test
    fun `a member of the second project is acted on in ITS project and by ITS session name`() = runComposeUiTest {
        val log = mutableListOf<String>()
        val one = ProjectRow(id = "p1", name = "One", slug = "one", kind = "software", status = "active", memberCount = 1, alive = 1)
        val two = ProjectRow(id = "p2", name = "Two", slug = "two", kind = "software", status = "active", memberCount = 1, alive = 1)
        val oneDb = db.copy(name = "one-db", claudeName = "one/db", label = "One schema")
        val twoDb = db.copy(name = "two-db", claudeName = "two/db", label = "Two schema")
        val sessions = listOf(Session(name = "one-db", runtime = SessionRuntime()), Session(name = "two-db", runtime = SessionRuntime()))
        tree(log, projects = listOf(one, two), sessions = sessions) { mapOf("p1" to listOf(oneDb), "p2" to listOf(twoDb)) }
        val everyVerb = listOf(
            "Open", "Open in terminal", "Rename…", "Message…", "Interrupt (Esc)", "Copy session name",
            "Compact context", RestartWords.MENU, "New task…", "Ask to wrap up", "Kill session",
        )
        everyVerb.forEach { verb ->
            onNodeWithText("Two schema").performMouseInput { rightClick() }
            frames()
            onNodeWithText(verb).performClick()
            frames()
        }
        assertEquals(
            listOf(
                "open p2 two-db", "terminal two-db", "label p2 db", "message p2 db", "interrupt two-db", "copy two-db",
                "compact two-db", "restart two-db", "task p2 db", "wrap p2 db", "kill p2 two-db",
            ),
            log,
        )
    }

    @Test
    fun `a menu open on a member stays on that member when a poll reorders the cluster`() = runComposeUiTest {
        val log = mutableListOf<String>()
        var cluster by mutableStateOf(listOf(db, docs))
        tree(log) { mapOf("p1" to cluster) }
        // Role breaks the tie: db, then docs. Open docs' menu (a right-click on its row).
        rightClickRow(1)
        frames()
        // The next poll: docs needs you, so it moves to the top under the open menu.
        cluster = listOf(db, docs.copy(needsYou = true))
        frames()
        onNodeWithText("Kill session").performClick()
        frames()
        assertEquals(listOf("kill p1 statusflap-docs"), log)
    }

    @Test
    fun `a menu open on an unspawned member never acts on another unspawned member after a reorder`() = runComposeUiTest {
        val log = mutableListOf<String>()
        var cluster by mutableStateOf(listOf(api, web))
        tree(log) { mapOf("p1" to cluster) }
        // Both have no session, so role breaks the tie: api, then web. Open api's menu (a right-click on its row).
        rightClickRow(0)
        frames()
        // The next poll: api was asked to end before it ever spawned, so it sinks below web.
        cluster = listOf(api.copy(endedAt = 1_700_000_000_000L), web)
        frames()
        // api, ended, offers no wrap-up; one on screen now belongs to somebody else.
        if (onAllNodesWithText("Ask to wrap up").fetchSemanticsNodes().isNotEmpty()) {
            onNodeWithText("Ask to wrap up").performClick()
            frames()
        }
        assertFalse(
            "wrap p1 web" in log,
            "the menu opened on api wrapped up web: both rows are keyed by the same empty session name ($log)",
        )
    }

    // ------------------------------------------------------------- 3. states

    @Test
    fun `an unspawned member offers no Copy session name - it has none`() {
        val labels = labelsOf(projectMenu(project, api, verbs(mutableListOf())))
        assertFalse("Copy session name" in labels, "a member whose session name is empty offers $labels")
    }

    @Test
    fun `an unspawned member offers no Open - there is no session to open`() {
        val log = mutableListOf<String>()
        val items = projectMenu(project, api, verbs(log))
        items.firstOrNull { it.label == "Open" }?.onClick?.invoke()
        assertEquals(emptyList(), log, "Open on a member with no session opens a session view for an empty name: ${labelsOf(items)}")
    }

    // -------------------------------------------------------------- 1. crashes

    @Test
    fun `the header keeps its one menu button on screen beside a 40-character display name`() = runComposeUiTest {
        var label by mutableStateOf<String?>(null)
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus {
                    Box(Modifier.width(600.dp)) {
                        ProjectCrumb(project, db.copy(label = label), verbs(mutableListOf()), onBackToProject = {})
                    }
                }
            }
        }
        frames(3)
        val pane = with(density) { 600.dp.toPx() }
        val misses = mutableListOf<String>()
        longNames().forEach { (kind, name) ->
            label = name
            frames(3)
            val door = onNodeWithContentDescription("Member and project actions").fetchSemanticsNode().boundsInRoot
            if (door.width < 1f || door.right > pane + 0.5f) {
                misses += "$kind (${name.length} UTF-16 units): the menu button at $door in a ${pane}px header"
            }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `the tree keeps a member's last-activity time on screen beside a 40-character display name`() = runComposeUiTest {
        var label by mutableStateOf<String?>(null)
        // The row's trailing mark is its time since the ⋮ went: its session, active at the
        // test clock's zero, reads "now".
        tree(mutableListOf(), sessions = listOf(Session(name = db.name, activityAt = 1L)), widthDp = 320) {
            mapOf("p1" to listOf(db.copy(label = label)))
        }
        val pane = with(density) { 320.dp.toPx() }
        val misses = mutableListOf<String>()
        longNames().forEach { (kind, name) ->
            label = name
            frames(3)
            val door = onAllNodesWithText("now", useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
            if (door.width < 1f || door.right > pane + 0.5f) {
                misses += "$kind: the member's time at $door in a ${pane}px tree"
            }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    /** The detail header (and, by [dialog], a member dialog), inside a SelectionContainer when [selectable]. */
    private fun ComposeUiTest.header(log: MutableList<String>, selectable: Boolean, dialog: () -> Int = { 0 }) {
        val labelled = db.copy(label = "Schema work")
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                WithHuginnMenus {
                    val body: @Composable () -> Unit = {
                        Column {
                            Text("A transcript line somebody might select")
                            ProjectCrumb(project, labelled, verbs(log), onBackToProject = {})
                            if (dialog() == 1) MemberLabelDialog(labelled, onDismiss = {}, onSave = { null })
                            if (dialog() == 2) NewTaskDialog(labelled, onDismiss = {}, onSend = { log += "task sent" })
                        }
                    }
                    if (selectable) SelectionContainer { body() } else body()
                }
            }
        }
        frames(3)
    }

    @Test
    fun `under a SelectionContainer a MOUSE press and drag on the header menu's section title throws nothing`() = runComposeUiTest {
        val log = mutableListOf<String>()
        header(log, selectable = true)
        onNodeWithContentDescription("Member and project actions").performMouseInput { click() }
        frames()
        onAllNodesWithTag(HOUSE_MENU_SECTION_TAG, useUnmergedTree = true)[0]
            .performMouseInput { press(); moveBy(Offset(40f, 0f)); release() }
        frames()
        // Whatever the press did to the menu, its verbs still answer the mouse.
        if (onAllNodesWithText("Interrupt (Esc)").fetchSemanticsNodes().isEmpty()) {
            onNodeWithContentDescription("Member and project actions").performMouseInput { click() }
            frames()
        }
        onNodeWithText("Interrupt (Esc)").performMouseInput { click() }
        frames()
        assertEquals(listOf("interrupt statusflap-db"), log)
    }

    @Test
    fun `a click on the header menu's section title does nothing - the menu stays open`() = runComposeUiTest {
        header(mutableListOf(), selectable = false)
        onNodeWithContentDescription("Member and project actions").performMouseInput { click() }
        frames()
        onAllNodesWithTag(HOUSE_MENU_SECTION_TAG, useUnmergedTree = true)[0].performMouseInput { click() }
        frames()
        onAllNodesWithText("Interrupt (Esc)").assertCountEquals(1)
    }

    @Test
    fun `both member dialogs take a MOUSE press and drag under a SelectionContainer`() = runComposeUiTest {
        val log = mutableListOf<String>()
        var dialog by mutableStateOf(1)
        header(log, selectable = true) { dialog }
        onNodeWithText("The name the apps show for this member. Its session keeps its own name.")
            .performMouseInput { press(); moveBy(Offset(40f, 0f)); release() }
        frames()
        onNodeWithText("Rename Schema work").performMouseInput { press(); moveBy(Offset(40f, 0f)); release() }
        frames()
        dialog = 2
        frames()
        onNodeWithText("New task for Schema work").performMouseInput { press(); moveBy(Offset(40f, 0f)); release() }
        frames()
        assertEquals(emptyList(), log)
    }

    @Test
    fun `members with empty and repeated session names draw, each menu button opens its own member, and a reshuffle does not crash`() = runComposeUiTest {
        val log = mutableListOf<String>()
        val lead = ProjectLive(
            role = "lead", name = "statusflap-lead", claudeName = "statusflap/lead", present = true, alive = true, lead = true, state = "idle",
        )
        // A re-added role: the ended row and its successor share the role AND the tmux name.
        val dbEnded = db.copy(present = false, alive = false, endedAt = 1_700_000_000_000L)
        var cluster by mutableStateOf(listOf(dbEnded, web, lead, db, api))
        tree(log) { mapOf("p1" to cluster) }
        memberRows().assertCountEquals(5)
        // Each menu is probed by an item it holds: Rename… on a live row; Copy session name on the
        // ENDED db row, which offers no Rename… since the lead's 12-08 fix — the route names a member
        // by its role, and this ended row's role is its live successor's, which a rename here reached.
        repeat(5) { i ->
            rightClickRow(i)
            frames()
            if (onAllNodesWithText("Rename…").fetchSemanticsNodes().isNotEmpty()) onNodeWithText("Rename…").performClick()
            else onNodeWithText("Copy session name").performClick()
            frames()
        }
        assertEquals(listOf("label p1 lead", "label p1 db", "label p1 api", "label p1 web", "copy statusflap-db"), log)
        cluster = listOf(api.copy(endedAt = 1L), web, db.copy(needsYou = true), dbEnded)
        frames()
        cluster = listOf(dbEnded, dbEnded, api, api, web)
        frames()
        memberRows().assertCountEquals(5)
    }
}
