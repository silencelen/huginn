package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.desktop.AppStore
import com.silencelen.huginn.desktop.DesktopSettings
import com.silencelen.huginn.desktop.Presence
import com.silencelen.huginn.desktop.View
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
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
 * The desktop half of "an ended member is never opened into a gone session".
 *
 * ⚠ THE LOOP (2026-12-05). A click on an ended member opened the project and
 * set the member as the open detail; the detail mounted the ordinary session
 * view, whose first screen read 404'd, and the view called noteSessionEnded,
 * which moved the window to Sessions and left the member set. Every return to
 * Projects mounted the gone session again and was thrown out again. Counted
 * here over five seconds of frames: what the store was asked to open.
 */
@OptIn(ExperimentalTestApi::class)
class ProjectsEndedMemberTest {
    private val endedSec = System.currentTimeMillis() / 1000 - 180
    private val project = ProjectRow(
        id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 4, alive = 3,
    )
    private val live = listOf(
        ProjectLive(role = "lead", name = "release-lead", present = true, alive = true, lead = true, state = "idle"),
        ProjectLive(role = "gone-one", name = "release-gone-one", endedAt = endedSec),
        ProjectLive(role = "winding-one", name = "release-winding-one", present = true, alive = true, state = "idle", endedAt = endedSec),
        ProjectLive(role = "live-one", name = "release-live-one", present = true, alive = true, state = "idle"),
    )

    private val dir = Files.createTempDirectory("projects-ended").toFile()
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

    // ⚠ Not `apply { … }`: inside it `project` is the STORE's own flow, not this row.
    private fun store(): AppStore {
        val s = AppStore(DesktopSettings(File(dir, "settings.json")), Presence(), scope)
        s.seed("_projects", listOf(project))
        s.seed("_projectMembers", mapOf("p1" to live))
        s.seed("_projectsExpanded", setOf("p1"))
        return s
    }

    /** Every member the store was asked to show, in order — a navigation each. */
    private fun AppStore.opened(): MutableList<String> {
        val seen = mutableListOf<String>()
        scope.launch { projectMember.collect { if (it != null) seen += it } }
        return seen
    }

    private fun ComposeUiTest.pane(store: AppStore) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) {
                Box(Modifier.width(360.dp).height(600.dp)) { ProjectsList(store) }
            }
        }
        repeat(3) { mainClock.advanceTimeByFrame() }
    }

    private fun ComposeUiTest.tap(label: String) {
        onNodeWithText(label).performClick()
        repeat(5_000 / 16 + 1) { mainClock.advanceTimeByFrame() }
    }

    @Test
    fun `a click on an ended member whose session is gone opens nothing, over five seconds`() = runComposeUiTest {
        val store = store()
        val opened = store.opened()
        pane(store)
        tap("gone-one")
        tap("gone-one")
        assertEquals(emptyList(), opened)
        assertNull(store.projectMember.value)
    }

    @Test
    fun `a winding-down member and a live member still open, once per click`() = runComposeUiTest {
        val store = store()
        val opened = store.opened()
        pane(store)
        tap("winding-one")
        tap("live-one")
        assertEquals(listOf("release-winding-one", "release-live-one"), opened)
    }

    @Test
    fun `the store refuses to open an ended member whose session is gone`() {
        val store = store()
        store.openProject("p1")
        store.openProjectMember("release-gone-one")
        assertNull(store.projectMember.value, "no session view for a session that is gone")
        store.openProjectMember("release-winding-one")
        assertEquals("release-winding-one", store.projectMember.value, "a winding-down member still opens")
    }

    @Test
    fun `a member's session ending under the viewer closes onto the project, and does not bounce`() {
        val store = store()
        store.openProject("p1")
        store.openProjectMember("release-winding-one")
        // The session view's 404 path.
        store.noteSessionEnded("release-winding-one", null)
        assertNull(store.projectMember.value, "the gone member is no longer the open detail")
        assertEquals(View.PROJECTS, store.view.value, "the reader stays on the project")
        assertEquals("p1", store.projectId.value)
    }
}
