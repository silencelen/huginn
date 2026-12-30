package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import com.silencelen.huginn.data.TranscriptEvent
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TwinRowsTest {
    private fun call(seq: Int, result: String) = TranscriptEvent(seq = seq, kind = "tool", ts = 100, name = "Bash", input = "git status", result = result, ok = true)

    /** The same command twice in one second: a transcript's time is in whole ones. */
    @Test
    fun `one that is opened opens no other`() = runComposeUiTest {
        val rows = TranscriptGroups.group(listOf(call(1, "first\nclean before"), call(2, "second\nclean after")))
        setContent { CompositionLocalProvider(LocalOpenedRows provides OpenedRows()) { Column { rows.forEach { TranscriptRowItem(it, onCopy = {}) } } } }
        onAllNodesWithText("Bash")[0].performClick()
        waitForIdle()
        assertEquals(0, onAllNodesWithText("clean after", substring = true).fetchSemanticsNodes().size, "the other one lies open, too")
    }
}
