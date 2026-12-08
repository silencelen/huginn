package com.silencelen.huginn.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.test.Test

/**
 * Hostile checks on the SHARED project tree as the phone draws it (no member
 * slots): member rows are now keyed by their session name, so members with an
 * EMPTY name (not spawned yet) or a REPEATED one (a re-added role: the ended row
 * beside its successor) must still draw, through every reshuffle a poll brings.
 *
 * `mainClock.autoAdvance = false` BEFORE `setContent`; frames stepped by hand.
 */
@OptIn(ExperimentalTestApi::class)
class MemberRowsHostileTest {
    private val nowMs = 1_800_000_000_000L
    private val project = ProjectRow(
        id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 5, alive = 2,
    )
    private val lead = ProjectLive(role = "lead", name = "release-lead", present = true, alive = true, lead = true, state = "idle")
    private val db = ProjectLive(role = "db", name = "release-db", present = true, alive = true, state = "idle")
    private val dbEnded = db.copy(present = false, alive = false, endedAt = 1_700_000_000_000L)
    private val api = ProjectLive(role = "api", name = "")
    private val web = ProjectLive(role = "web", name = "")

    private fun ComposeUiTest.frames(n: Int = 3) = repeat(n) { mainClock.advanceTimeByFrame() }

    @Test
    fun `the phone's tree draws empty and repeated session names through every reshuffle`() = runComposeUiTest {
        var cluster by mutableStateOf(listOf(dbEnded, web, lead, db, api))
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectsListView(
                    projects = listOf(project), nowMs = nowMs, expanded = setOf("p1"), members = mapOf("p1" to cluster),
                    onToggle = {}, onOpenProject = {}, onOpenMember = { _, _ -> },
                )
            }
        }
        frames()
        onAllNodesWithText("db").assertCountEquals(2)
        onAllNodesWithText("api").assertCountEquals(1)
        onAllNodesWithText("web").assertCountEquals(1)
        cluster = listOf(api.copy(endedAt = 1L), web, db.copy(needsYou = true), dbEnded)
        frames()
        onAllNodesWithText("db").assertCountEquals(2)
        cluster = listOf(dbEnded, dbEnded, api, api, web)
        frames()
        onAllNodesWithText("db").assertCountEquals(2)
        onAllNodesWithText("api").assertCountEquals(2)
        cluster = emptyList()
        frames()
        onAllNodesWithText("db").assertCountEquals(0)
    }

    @Test
    fun `a member never spawned has no session name, so its row is not a session link`() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                ProjectsListView(
                    projects = listOf(project), nowMs = nowMs, expanded = setOf("p1"), members = mapOf("p1" to listOf(lead, api)),
                    onToggle = {}, onOpenProject = {}, onOpenMember = { _, _ -> },
                )
            }
        }
        frames()
        onNodeWithText("api").assertHasNoClickAction()
    }
}
