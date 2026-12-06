package com.silencelen.huginn.desktop.ui

import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Hostile checks of the desktop half of "an ended member is never opened into a
 * gone session" (AppStore.openProjectMember / noteSessionEnded, ProjectsDetail).
 *
 * Store-level, no Compose: the members poll is played by seeding the store's
 * flows, the way ProjectsEndedMemberTest does.
 */
class ProjectsEndedMemberHostileTest {
    private val endedSec = System.currentTimeMillis() / 1000 - 180
    private val older = ProjectRow(id = "pa", name = "older", slug = "older", kind = "team", status = "active", memberCount = 2, alive = 1)
    private val newer = ProjectRow(id = "pb", name = "newer", slug = "newer", kind = "team", status = "active", memberCount = 2, alive = 2)
    private val release = ProjectRow(id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 2, alive = 2)

    private fun lead(name: String) = ProjectLive(role = "lead", name = name, present = true, alive = true, lead = true, state = "idle")
    private fun live(name: String) = ProjectLive(role = "worker", name = name, present = true, alive = true, state = "idle")
    private fun winding(name: String) = ProjectLive(role = "worker", name = name, present = true, alive = true, state = "idle", endedAt = endedSec)
    private fun gone(name: String) = ProjectLive(role = "worker", name = name, endedAt = endedSec)

    private val dir = Files.createTempDirectory("projects-ended-hostile").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        dir.deleteRecursively()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> AppStore.seed(field: String, value: T) {
        val f = AppStore::class.java.getDeclaredField(field).apply { isAccessible = true }
        (f.get(this) as MutableStateFlow<T>).value = value
    }

    private fun store(projects: List<ProjectRow>, members: Map<String, List<ProjectLive>>): AppStore {
        val s = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), scope)
        s.seed("_projects", projects)
        s.seed("_projectMembers", members)
        return s
    }

    /** Every member the store was asked to show, in order: a session view mounted each. */
    private fun AppStore.opened(): MutableList<String> {
        val seen = mutableListOf<String>()
        scope.launch { projectMember.collect { if (it != null) seen += it } }
        return seen
    }

    @Test
    fun `a live member opens though another project's cached row of the same tmux name reads ended and gone`() {
        // Project "older" was looked at while its member "shared" had ended and
        // gone, then folded: its cached membership is never asked again. The same
        // tmux name now runs as a live member of "newer".
        val store = store(
            listOf(older, newer),
            linkedMapOf(
                "pa" to listOf(lead("older-lead"), gone("shared")),
                "pb" to listOf(lead("newer-lead"), live("shared")),
            ),
        )
        store.openProject("pb")
        store.openProjectMember("shared")
        assertEquals("shared", store.projectMember.value, "a click on a LIVE member of the open project opens it")
    }

    @Test
    fun `the open member's row turning ended and gone on a poll does not leave it set to be mounted again unasked`() {
        val store = store(listOf(release), mapOf("p1" to listOf(lead("release-lead"), winding("release-w"))))
        val opened = store.opened()
        store.openProject("p1")
        store.openProjectMember("release-w")
        assertEquals(listOf("release-w"), opened)
        // The members poll sees the session gone before the view's own read 404s:
        // ProjectsDetail stops drawing the view (opensSession), nothing calls
        // noteSessionEnded. Then the row leaves the roster.
        store.seed("_projectMembers", mapOf("p1" to listOf(lead("release-lead"), gone("release-w"))))
        store.seed("_projectMembers", mapOf("p1" to listOf(lead("release-lead"))))
        // Later the same tmux name is on the roster again, live (the role spawned
        // anew). Nobody clicked it.
        store.seed("_projectMembers", mapOf("p1" to listOf(lead("release-lead"), live("release-w"))))
        assertNull(store.projectMember.value, "a member the reader did not click again is not the open detail (ProjectsDetail would mount it)")
    }

    @Test
    fun `a member's session ending under the viewer, then every way back to Projects, mounts it once only`() {
        val store = store(listOf(release), mapOf("p1" to listOf(lead("release-lead"), winding("release-w"))))
        val opened = store.opened()
        store.openProject("p1")
        store.openProjectMember("release-w")
        store.noteSessionEnded("release-w", null)   // the view's 404
        store.seed("_projectMembers", mapOf("p1" to listOf(lead("release-lead"), gone("release-w"))))
        store.openSession(null)
        store.openProjects()
        store.openProject("p1")
        store.back()
        store.openProject("p1")
        store.openProjectMember("release-w")   // the dashboard row, tapped anyway
        assertEquals(listOf("release-w"), opened, "one mount, no loop")
        assertEquals(View.PROJECTS, store.view.value)
        assertEquals("p1", store.projectId.value)
    }

    @Test
    fun `a member brought back later under the same name opens again`() {
        val store = store(listOf(release), mapOf("p1" to listOf(lead("release-lead"), gone("release-w"))))
        store.openProject("p1")
        store.openProjectMember("release-w")
        assertNull(store.projectMember.value)
        // A reopen rebuilds the row from formerMembers with endedAt cleared, and
        // its session runs again.
        store.seed("_projectMembers", mapOf("p1" to listOf(lead("release-lead"), live("release-w"))))
        store.openProjectMember("release-w")
        assertEquals("release-w", store.projectMember.value)
    }
}
