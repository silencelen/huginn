package com.silencelen.huginn.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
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

/**
 * An ENDED member whose session is gone is a static row, on both shells.
 *
 * 2026-12-05: three members were asked to wrap up; for the minutes between
 * their sessions exiting and the daemon taking the rows off the roster, the
 * rows read "ended", and a tap on one opened a session view of a session that
 * no longer existed. The view 404'd and threw the reader out of the project,
 * and every way back to the row did it again. Both shells draw these two shared
 * rows (the projects list and the dashboard), so the rule is tested here, at
 * the row, by counting what a tap asks for over five seconds of frames.
 *
 * A member still WINDING DOWN (asked to end, session present) opens as before,
 * once per tap; so does a live member.
 *
 * ⚠ The clock is stepped by hand (autoAdvance off before setContent): a row's
 * mark can animate, and an animation that never idles hangs waitForIdle.
 */
@OptIn(ExperimentalTestApi::class)
class EndedMemberRowTest {
    private val nowMs = 1_800_000_000_000L
    private val endedSec = nowMs / 1000 - 180

    private val project = ProjectRow(
        id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 4, alive = 3,
    )
    private val live = listOf(
        ProjectLive(role = "lead", name = "release-lead", present = true, alive = true, lead = true, state = "idle"),
        ProjectLive(role = "gone-one", name = "release-gone-one", endedAt = endedSec),
        ProjectLive(role = "winding-one", name = "release-winding-one", present = true, alive = true, state = "idle", endedAt = endedSec),
        ProjectLive(role = "live-one", name = "release-live-one", present = true, alive = true, state = "idle"),
    )
    private val dashboard = ProjectDashboard(
        members = listOf(
            ProjectDashboardMember(role = "gone-one", name = "release-gone-one", endedAt = endedSec),
            ProjectDashboardMember(
                role = "winding-one", name = "release-winding-one", present = true, alive = true, state = "idle", endedAt = endedSec,
            ),
            ProjectDashboardMember(role = "live-one", name = "release-live-one", present = true, alive = true, state = "idle"),
        ),
    )

    /** Five seconds of frames, by hand. */
    private fun ComposeUiTest.fiveSeconds() = repeat(5_000 / 16 + 1) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.list(opened: MutableList<String>) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectsListView(
                    projects = listOf(project),
                    nowMs = nowMs,
                    expanded = setOf("p1"),
                    members = mapOf("p1" to live),
                    onToggle = {},
                    onOpenProject = {},
                    onOpenMember = { _, m -> opened += m.name },
                )
            }
        }
        repeat(3) { mainClock.advanceTimeByFrame() }
    }

    private fun ComposeUiTest.board(opened: MutableList<String>) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectDashboardView(dashboard = dashboard, nowMs = nowMs, onOpenMember = { opened += it.name })
            }
        }
        repeat(3) { mainClock.advanceTimeByFrame() }
    }

    private fun ComposeUiTest.tap(label: String) {
        onNodeWithText(label).performClick()
        fiveSeconds()
    }

    @Test
    fun `list - a tap on an ended member whose session is gone opens nothing, over five seconds`() = runComposeUiTest {
        val opened = mutableListOf<String>()
        list(opened)
        tap("gone-one")
        tap("gone-one")
        assertEquals(emptyList(), opened, "an ended member with no session is not a session link")
    }

    @Test
    fun `list - the ended row says ended, and when`() = runComposeUiTest {
        list(mutableListOf())
        onNodeWithText("ended ${agoWords(endedSec, nowMs)}", substring = true).assertExists()
    }

    @Test
    fun `list - a winding-down member and a live member still open their sessions, once per tap`() = runComposeUiTest {
        val opened = mutableListOf<String>()
        list(opened)
        tap("winding-one")
        tap("live-one")
        assertEquals(listOf("release-winding-one", "release-live-one"), opened)
    }

    @Test
    fun `dashboard - a tap on an ended member whose session is gone opens nothing, over five seconds`() = runComposeUiTest {
        val opened = mutableListOf<String>()
        board(opened)
        tap("gone-one")
        tap("gone-one")
        assertEquals(emptyList(), opened, "an ended member with no session is not a session link")
    }

    @Test
    fun `dashboard - the ended row says ended, and when`() = runComposeUiTest {
        board(mutableListOf())
        onNodeWithText("ended ${agoWords(endedSec, nowMs)}", substring = true).assertExists()
    }

    @Test
    fun `dashboard - a winding-down member and a live member still open their sessions, once per tap`() = runComposeUiTest {
        val opened = mutableListOf<String>()
        board(opened)
        tap("winding-one")
        tap("live-one")
        assertEquals(listOf("release-winding-one", "release-live-one"), opened)
    }
}
