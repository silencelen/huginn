package com.silencelen.huginn.desktop.ui

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performMouseInput
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.desktop.ui.common.ProjectVerbs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What ends a member or puts a project away asks first: from the menu, and from Ctrl+K, where one Enter takes the line. */
@OptIn(ExperimentalTestApi::class)
class MemberEndAsksTest {
    private val project = ProjectRow(id = "p1", name = "Orchard")
    private val member = ProjectLive(role = "pears", name = "orchard-pears", present = true, alive = true)

    @Test
    fun `killing or wrapping up a member and archiving a project ask, and Cancel does nothing`() {
        val dialogs = MemberDialogState()
        lateinit var verbs: ProjectVerbs
        inWindow(content = { app ->
            val scope = rememberCoroutineScope()
            verbs = projectVerbs(app, scope, dialogs, {}, {}, { _, _ -> })
            MemberDialogs(app, dialogs, scope)
        }) {
            fun press(word: String) { test.onNode(hasText(word) and hasClickAction() and hasAnyAncestor(isDialog())).performMouseInput { click() }; frames(8) }
            // Each only asks. None of these is answered with yes here: that would go to a server.
            for ((what, target) in listOf<Pair<() -> Unit, String>>(
                { verbs.endMember(project, member) } to "orchard-pears",
                { verbs.wrapUp(project, member) } to "pears",
                { verbs.setStatus(project, "archived") } to "Orchard",
            )) {
                test.runOnUiThread { what() }; frames(8)
                assertTrue(target in assertNotNull(dialogs.ending, "$target is asked about").target)
                press("Cancel")
                assertNull(dialogs.ending)
            }
            // The answer is taken once, and only the button gives it.
            var done = 0
            test.runOnUiThread { dialogs.ending = EndingAsk("Kill session", "orchard-pears", "It stops.", "Kill session", red = true) { done++ } }; frames(8)
            assertEquals(0, done)
            press("Kill session")
            assertEquals(1, done); assertNull(dialogs.ending)
        }
    }
}
