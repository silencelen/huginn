package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.data.Session
import com.silencelen.huginn.data.SessionRuntime
import com.silencelen.huginn.desktop.ui.common.MenuSection
import com.silencelen.huginn.desktop.ui.common.ProjectVerbs
import com.silencelen.huginn.desktop.ui.common.RestartWords
import com.silencelen.huginn.desktop.ui.common.TerminalVerb
import com.silencelen.huginn.desktop.ui.common.labelsOf
import com.silencelen.huginn.desktop.ui.common.projectHeaderMenu
import com.silencelen.huginn.desktop.ui.common.projectMenu
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What the project menus offer: the project's own, a member's, and the detail
 * header's ONE menu that holds both.
 *
 * ⚠ A MEMBER RENAMES ITS DISPLAY NAME ONLY. "Rename…" on a member sets its
 * `label`; the tmux name `<slug>-<role>` and the peer name `<slug>/<role>` never
 * move, because the daemon, the lead and every sibling address it by them. The
 * session row's rename (which DOES move the tmux name) must never be wired here.
 *
 * NOTE kotlin.test's argument order is (expected, actual, message).
 */
class ProjectMenusTest {

    private fun verbs(
        openTerminal: TerminalVerb? = null,
        restart: ((Session) -> Unit)? = null,
        sessions: List<Session> = emptyList(),
        log: MutableList<String> = mutableListOf(),
    ) = ProjectVerbs(
        open = { log += "open ${it.id}" },
        rename = { log += "rename project" },
        setStatus = { _, _ -> },
        delete = {},
        openMember = { _, m -> log += "open ${m.name}" },
        message = { _, m -> log += "message ${m.role}" },
        endMember = { _, m -> log += "kill ${m.name}" },
        openTerminal = openTerminal,
        renameMember = { _, m -> log += "label ${m.role}" },
        interrupt = { log += "interrupt $it" },
        copyName = { log += "copy $it" },
        compact = { log += "compact $it" },
        restart = restart,
        newTask = { _, m -> log += "task ${m.role}" },
        wrapUp = { _, m -> log += "wrap ${m.role}" },
        sessionOf = { name -> sessions.firstOrNull { it.name == name } },
    )

    private fun project(status: String) = ProjectRow(
        id = "6f0d2c41-0000-4000-8000-0000000000b2",
        name = "Status page flap",
        slug = "statusflap",
        kind = "software",
        status = status,
        memberCount = 4,
        alive = 3,
        busy = 1,
        waiting = 1,
        rev = 4,
    )

    private val member = ProjectLive(
        role = "db",
        name = "statusflap-db",
        claudeName = "statusflap/db",
        present = true,
        alive = true,
        status = "busy",
        state = "running",
    )
    private val lead = member.copy(role = "lead", name = "statusflap-lead", claudeName = "statusflap/lead", lead = true)
    private val ended = member.copy(endedAt = 1_700_000_000L, present = false, alive = false)
    private val windingDown = member.copy(endedAt = 1_700_000_000L)
    private val absent = member.copy(present = false, alive = false)

    private val full = listOf(
        "Open", "Open in terminal", "Rename…", "Message…", "Interrupt (Esc)", "Copy session name",
        "Compact context", RestartWords.MENU, "New task…", "Ask to wrap up", "Kill session",
    )
    private val restartable = listOf(Session(name = "statusflap-db", runtime = SessionRuntime()), Session(name = "statusflap-lead", runtime = SessionRuntime()))
    private val terminal = TerminalVerb("Open in terminal") {}

    @Test
    fun `a live member offers the whole session menu, in the session row's order`() {
        val labels = labelsOf(projectMenu(project("active"), member, verbs(terminal, restart = {}, sessions = restartable)))
        assertEquals(full, labels)
    }

    @Test
    fun `the lead is offered no new task and no wrap-up - the daemon refuses one and the lead is the project`() {
        val labels = labelsOf(projectMenu(project("active"), lead, verbs(terminal, restart = {}, sessions = restartable)))
        assertEquals(full - "New task…" - "Ask to wrap up", labels)
    }

    @Test
    fun `an ended member offers only what still applies`() {
        // Its session gone: nothing to open, nothing to type into or stop. And no Rename… on an
        // ended row (12-08): the route names a member by its ROLE, and a role re-added since
        // belongs to the live member beside it, which the rename would reach.
        assertEquals(
            listOf("Copy session name"),
            labelsOf(projectMenu(project("active"), ended, verbs(terminal, restart = {}, sessions = restartable))),
        )
        // Still winding down: Open while its session exists, and nothing else that acts on it.
        assertEquals(
            listOf("Open", "Copy session name"),
            labelsOf(projectMenu(project("active"), windingDown, verbs(terminal, restart = {}, sessions = restartable))),
        )
    }

    @Test
    fun `an absent member keeps the verbs the daemon carries and loses the ones that need its pane`() {
        val labels = labelsOf(projectMenu(project("active"), absent, verbs(terminal, restart = {}, sessions = restartable)))
        assertEquals(listOf("Open", "Rename…", "Message…", "Copy session name", "New task…", "Ask to wrap up"), labels)
    }

    @Test
    fun `restart is offered as on a session row - only where the runtime says so`() {
        val none = labelsOf(projectMenu(project("active"), member, verbs(restart = {}, sessions = emptyList())))
        assertFalse(RestartWords.MENU in none, "no session row known: no restart: $none")
        val cycling = listOf(Session(name = "statusflap-db", runtime = SessionRuntime(restarting = true)))
        assertFalse(RestartWords.MENU in labelsOf(projectMenu(project("active"), member, verbs(restart = {}, sessions = cycling))))
        assertFalse(RestartWords.MENU in labelsOf(projectMenu(project("active"), member, verbs(restart = null, sessions = restartable))))
    }

    @Test
    fun `a member row opens in a terminal while its session lives, and not after`() {
        var opened: String? = null
        val verb = TerminalVerb("Open in terminal") { opened = it }
        projectMenu(project("active"), member, verbs(verb)).first { it.label == "Open in terminal" }.onClick()
        assertEquals("statusflap-db", opened, "the tmux name, which is what the CLI attaches to")
        assertFalse("Open in terminal" in labelsOf(projectMenu(project("active"), ended, verbs(verb))))
        assertFalse("Open in terminal" in labelsOf(projectMenu(project("active"), absent, verbs(verb))))
    }

    @Test
    fun `every member verb reaches the member it names, and Rename sets the label, never the session name`() {
        val log = mutableListOf<String>()
        val v = verbs(restart = { log += "restart ${it.name}" }, sessions = restartable, log = log)
        val items = projectMenu(project("active"), member, v)
        listOf("Open", "Rename…", "Message…", "Interrupt (Esc)", "Copy session name", "Compact context", RestartWords.MENU, "New task…", "Ask to wrap up", "Kill session")
            .forEach { label -> items.first { it.label == label }.onClick() }
        assertEquals(
            listOf(
                "open statusflap-db", "label db", "message db", "interrupt statusflap-db", "copy statusflap-db",
                "compact statusflap-db", "restart statusflap-db", "task db", "wrap db", "kill statusflap-db",
            ),
            log,
        )
        assertFalse("rename project" in log, "a member's Rename… must never reach the project's rename")
    }

    // ------------------------------------------------- the header's one menu

    @Test
    fun `the header menu is one list in two sections, each headed by what it acts on`() {
        val labelled = member.copy(label = "Schema work")
        val items = projectHeaderMenu(project("active"), labelled, verbs(terminal, restart = {}, sessions = restartable))
        val sections = items.filterIsInstance<MenuSection>().map { it.label }
        assertEquals(listOf("Schema work", "Status page flap"), sections, "the member's display name first, then the project's")
        val member = labelsOf(projectMenu(project("active"), labelled, verbs(terminal, restart = {}, sessions = restartable)))
        val project = labelsOf(projectMenu(project("active"), verbs()))
        assertEquals(listOf("Schema work") + member + listOf("Status page flap") + project, labelsOf(items), "the SAME lists, never a copy")
        // No member open: the project's menu as it always was.
        assertEquals(project, labelsOf(projectHeaderMenu(project("active"), null, verbs())))
        // A section header does nothing when pressed.
        items.filterIsInstance<MenuSection>().forEach { it.onClick() }
    }

    @Test
    fun `an unlabelled member's section is headed by its role`() {
        val sections = projectHeaderMenu(project("active"), member, verbs()).filterIsInstance<MenuSection>().map { it.label }
        assertEquals(listOf("db", "Status page flap"), sections)
    }

    // --------------------------------------------------------- the project

    @Test
    fun `the project itself renames, because the slug is what does not move`() {
        val labels = labelsOf(projectMenu(project("active"), verbs()))
        assertTrue("Rename…" in labels, labels.toString())
        assertEquals("Open", labels.first(), labels.toString())
        assertEquals("Delete…", labels.last(), "the destructive verb is last, as in every other menu here")
    }

    /**
     * ⚠ `canTransition` ANSWERS TRUE FOR A MOVE TO WHERE YOU ALREADY ARE, which is
     * right for a save that changes nothing and wrong for a menu. Asked alone it
     * puts "Resume" on a running project and "Pause" on a paused one — two items
     * that read as the state rather than as the move.
     */
    @Test
    fun `pause and resume are one slot, and it carries the move rather than the state`() {
        val active = labelsOf(projectMenu(project("active"), verbs()))
        assertTrue("Pause" in active, active.toString())
        assertFalse("Resume" in active, "a running project cannot be resumed: $active")

        val paused = labelsOf(projectMenu(project("paused"), verbs()))
        assertTrue("Resume" in paused, paused.toString())
        assertFalse("Pause" in paused, "a paused project cannot be paused again: $paused")

        // Drafting and proposed are neither, and offering either word there would
        // be inventing a state the daemon's table does not have.
        val drafting = labelsOf(projectMenu(project("drafting"), verbs()))
        assertFalse("Pause" in drafting || "Resume" in drafting, drafting.toString())
    }

    /** `archived` is terminal in the daemon's transition table, so nothing may move it. */
    @Test
    fun `an archived project is not offered a move it cannot make`() {
        val labels = labelsOf(projectMenu(project("archived"), verbs()))
        assertFalse("Archive" in labels, "archived is terminal: $labels")
        assertFalse("Pause" in labels || "Resume" in labels, labels.toString())
        // Still deletable: forgetting the record is not a status move.
        assertTrue("Delete…" in labels, labels.toString())
    }

    // ------------------------------------------------------ a way to find them
    //
    // Source-level, because the failure is something DRAWN TWICE or MISSING:
    // two identical dots side by side opening two different menus (the 12-08
    // screenshot), or a right-click half that lost its own menu.

    @Test
    fun `the detail header draws ONE menu button, and each half keeps its own right-click`() {
        val src = File("src/main/kotlin/com/silencelen/huginn/desktop/ui/ProjectsPane.kt").readText()
        assertTrue(src.length > 10_000, "read as ${src.length} chars — wrong file")
        val crumb = src.substringAfter("fun ProjectCrumb(").substringBefore("\n}\n")
        assertTrue(crumb.length in 1..6_000, "ProjectCrumb was not found (${crumb.length} chars)")
        assertEquals(1, Regex("""\bMenuButton\(""").findAll(crumb).count(), "one ⋮ in the header:\n$crumb")
        assertTrue("MenuButton({ projectHeaderMenu(project, member, verbs) }" in crumb, crumb)
        // ⚠ THE SAME LISTS AS THE RIGHT-CLICK, one per half of the crumb.
        assertTrue("RowMenu({ projectMenu(project, verbs) }" in crumb, crumb)
        assertTrue("RowMenu({ projectMenu(project, member, verbs) }" in crumb, crumb)
        assertFalse("member.role.ifBlank" in crumb, "the crumb names a member by its display name:\n$crumb")
    }

    @Test
    fun `the verbs are wired to the thing the row names`() {
        val log = mutableListOf<String>()
        val row = project("active")
        projectMenu(row, verbs(log = log)).first { it.label == "Open" }.onClick()
        projectMenu(row, member, verbs(log = log)).first { it.label == "Open" }.onClick()
        projectMenu(row, member, verbs(log = log)).first { it.label == "Kill session" }.onClick()
        assertEquals(listOf("open ${row.id}", "open statusflap-db", "kill statusflap-db"), log)
    }
}
