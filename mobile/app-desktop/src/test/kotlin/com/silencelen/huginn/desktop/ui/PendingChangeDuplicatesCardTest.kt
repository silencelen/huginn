package com.silencelen.huginn.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.PendingDuplicate
import com.silencelen.huginn.data.ProjectPendingChange
import com.silencelen.huginn.ui.PendingChangeCard
import com.silencelen.huginn.ui.PendingChangeRules
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.MonoStyleDesktop
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The roster-change card when the lead proposed roles that duplicate running
 * members: each refused role is drawn with the member it duplicates, and when
 * nothing else is left Approve is disabled with the reason beside it — the card
 * never offers an approve the daemon would refuse. The phone draws the same
 * shared card. ⚠ The test clock is stepped by hand (Compose clock rule).
 */
@OptIn(ExperimentalTestApi::class)
class PendingChangeDuplicatesCardTest {
    @Test
    fun `refused duplicates are drawn with their reasons and Approve is disabled when nothing is left`() = runComposeUiTest {
        val reason = "duplicates andvari-release, already running as release: the role andvari-release is its name"
        val change = ProjectPendingChange(
            rev = 2,
            token = "t",
            summary = "the release cluster",
            duplicates = listOf(PendingDuplicate(role = "andvari-release", member = "andvari-release", name = "andvari-release", memberRole = "release", reason = reason)),
            problem = "nothing here can be approved",
        )
        val approved = mutableListOf<Int>()
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true, monoStyle = MonoStyleDesktop, rootSurface = true) { Unhurried {
                Box(Modifier.width(600.dp)) {
                    PendingChangeCard(change = change, onApprove = { rev, _ -> approved += rev }, onDecline = { })
                }
            } }
        }
        repeat(5) { mainClock.advanceTimeByFrame() }
        onNodeWithTag("change.role.andvari-release", useUnmergedTree = true).assertTextContains("andvari-release")
        onNodeWithTag("change.meta.andvari-release", useUnmergedTree = true).assertTextContains(reason)
        onNodeWithTag("change.approve", useUnmergedTree = true).assertIsNotEnabled()
        onNodeWithTag("change.unshown", useUnmergedTree = true).assertTextContains(PendingChangeRules.NOTHING_LEFT)
        assertEquals(emptyList(), approved)
    }
}
