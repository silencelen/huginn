package com.silencelen.huginn.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * D12 K5/R3: "Restart now" in a project member's Overview tab.
 *
 * The Sessions page's verb (Shell `sessionVerbs.restart`) asks the attached
 * question and forces only on its confirm; the phone's Restart now does the
 * same. The Projects page passes a plain unforced `store.restartSession`, so on
 * a member with a terminal attached the daemon holds it on `attached` for the
 * lane's ten minutes and drops it — and the hold ([AppStore.restartHolds]) is
 * drawn only on the Sessions list, which never shows a project member. The
 * person presses Restart now and nothing visible happens, while the line keeps
 * saying the update is applied on its own.
 */
class ProjectsRestartNowTest {
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }
    private val pane = File(root, "app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/ui/ProjectsPane.kt").readText()

    @Test
    fun `Restart now on a project member asks the attached question, as the Sessions verb and the phone do`() {
        val call = pane.substringAfter("SessionView(store, member.name").substringBefore("\n")
        assertTrue(
            call.contains("attachedClients") || call.contains("RestartAttached") || call.contains("sessionVerbs"),
            "ProjectsPane's Restart now never asks about an attached terminal: $call",
        )
    }

    @Test
    fun `the attached confirm forces only after the person says go ahead`() {
        val dialog = pane.substringAfter("restartAttached?.let")
        assertTrue(dialog.contains("force = true"), "the confirmed restart is never forced")
        assertTrue(!pane.contains("restartSession(s.name, force = true)"), "an unconfirmed press must not force")
    }

    @Test
    fun `a Restart now the daemon holds is drawn where it was pressed, in the member's Overview`() {
        val view = File(root, "app-desktop/src/main/kotlin/com/silencelen/huginn/desktop/ui/SessionView.kt").readText()
        val overview = view.substringAfter("private fun OverviewTab(")
        assertTrue(overview.contains("store.restartHolds"), "the Overview never reads the holds")
        assertTrue(overview.contains("restartOutcome"), "the Overview never draws the outcome")
    }
}
