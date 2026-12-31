package com.silencelen.huginn.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.ProjectDashboard
import com.silencelen.huginn.data.ProjectRate
import com.silencelen.huginn.data.TranscriptEvent
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SmallWordsTest {
    private fun named(result: String, ok: Boolean?): Pair<Int, Int> {
        var found = 0 to 0
        runComposeUiTest {
            setContent { MaterialTheme { TranscriptEventItem(TranscriptEvent(seq = 1, kind = "tool", name = "Bash", input = "ls", result = result, ok = ok), onCopy = {}) } }
            fun count(word: String) = onAllNodesWithContentDescription(word, useUnmergedTree = true).fetchSemanticsNodes().size
            found = count("Refused") to count("Failed")
        }
        return found
    }

    /** Somebody has said no to it. Nothing went wrong. */
    @Test
    fun `a call that was refused is not called failed`() {
        assertEquals(1 to 0, named("The user doesn't want to proceed with this tool use. The tool use was rejected.", ok = false))
        assertEquals(0 to 1, named("Exit code 2", ok = false))
        assertEquals(0 to 0, named("The user doesn't want to proceed, says the file that was read", ok = true))
    }

    /** "13.1k/min in the last 10 minutes · nothing recent" */
    @Test
    fun `a project that has just stopped has a pace and is at rest`() {
        fun pace(ten: Long, active: Boolean) = dashboardPace(ProjectDashboard(rate = ProjectRate(tokensPerMin10 = ten, tokensPerMin60 = 1_400, activeRecently = active)))
        assertEquals("13.1k/min in the last 10 minutes · 1.4k/min in the last hour · at rest now", pace(13_100, active = false))
        assertEquals("idle in the last 10 minutes · 1.4k/min in the last hour · at rest now", pace(0, active = false))
        assertEquals("13.1k/min in the last 10 minutes · 1.4k/min in the last hour", pace(13_100, active = true))
    }

    /** The map of a session shows a row in one style. What is a pattern for files stays one. */
    @Test
    fun `a step has no marks around its bold words`() {
        assertEquals("Lines and colours are done", BlockLabel.words("**Lines and colours** are done"))
        assertEquals("Lines and colours are d…", BlockLabel.words("**Lines and colours are d…"), "the server has cut it before its end")
        assertEquals("Two bold, words.", BlockLabel.words("Two **bold**, **words**."))
        for (same in listOf("rm src/**/a/**/b.kt", "ls **/*.kt", "2 ** 3 ** 4", "f(**kwargs)", "****")) assertEquals(same, BlockLabel.words(same))
    }
}
