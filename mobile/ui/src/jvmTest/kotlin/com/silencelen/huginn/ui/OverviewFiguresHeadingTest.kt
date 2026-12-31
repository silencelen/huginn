package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

/** "The last 24 hours" stood over what a session of a week had cost, and over its helpers of a week. */
@OptIn(ExperimentalTestApi::class)
class OverviewFiguresHeadingTest {
    private fun drawn(wide: Int, letters: Float) = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, letters)) {
                MaterialTheme { Column(Modifier.width(wide.dp)) { FiguresBlock(OverviewFacts(totals = com.silencelen.huginn.data.GraphTotals(agentCount = 3), rate = null), 0) } }
            }
        }
        val heading = onNode(hasText(OverviewWords.WHOLE) and hasAnyAncestor(hasTestTag("overview.figures")))
        heading.assertExists("nothing says what the figures are of")
        val helpers = onAllNodesWithText("helpers", substring = true).onFirst()
        assertTrue(heading.fetchSemanticsNode().boundsInRoot.bottom <= helpers.fetchSemanticsNode().boundsInRoot.top, "it does not stand over them")
    }

    @Test fun `the figures say that they are of the whole session`() = drawn(400, 1f)
    @Test fun `and on a narrow phone with large letters`() = drawn(300, 2f)
}
