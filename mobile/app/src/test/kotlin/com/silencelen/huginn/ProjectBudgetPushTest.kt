package com.silencelen.huginn

import com.silencelen.huginn.notify.ChatAttention
import com.silencelen.huginn.notify.HeadroomNotices
import com.silencelen.huginn.notify.ProjectIdle
import com.silencelen.huginn.notify.ProjectNotices
import com.silencelen.huginn.notify.ProjectPushes
import com.silencelen.huginn.ui.CleanupRules
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `project_budget` (appd 3.24): a project with a soft weekly budget reached 50%,
 * 80% or 100% of it. The daemon sends title and text, `options` empty, and
 * `payload: {projectId, percent, spentUsd, weeklyUsd}`. Like `sessions_lost` it
 * rides the app's GENERIC path: a plain notification, no buttons — the budget
 * is soft, and there is nothing to press. Opening the project from it is not
 * wired yet.
 */
class ProjectBudgetPushTest {
    private val payload = """{"projectId":"p1","percent":80,"spentUsd":8.0,"weeklyUsd":10.0}"""
    private val title = "Stick — 80% of its weekly budget"
    private val text = "About \$8.00 of \$10.00 this week (estimated). The lead hears it in its next digest; nothing is stopped."

    @Test
    fun `no special router claims a project_budget push, so it posts as a plain notification`() {
        assertNull(ProjectNotices.fromPush(kind = "project_budget", title = title, text = text, subject = "p1", payload = payload))
        assertNull(ProjectIdle.fromPush("project_budget", title, text, "p1", payload))
        assertNull(ChatAttention.fromPush("project_budget", title, text, "p1"))
        assertFalse(HeadroomNotices.isHeadroomKind("project_budget"))
        assertFalse(CleanupRules.opensServerStorage("project_budget"))
        assertNull("and it re-reads no project page", ProjectPushes.projectOf("project_budget", "p1", payload))
    }

    /**
     * The generic path's buttons come from `options` alone, and the service
     * names no budget kind anywhere: nothing can draw a verb for it. A source
     * grep, as the other push routing tests here do.
     */
    @Test
    fun `the messaging service has no branch of its own for the budget push`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("cannot find the gradle root")
        val text = File(root, "app/src/main/kotlin/com/silencelen/huginn/notify/HuginnMessagingService.kt").readText()
        assertTrue("wrong file", text.contains("val answers = parseAnswers(data[\"options\"])"))
        assertFalse("no special case for project_budget", text.contains("project_budget"))
    }
}
