package com.silencelen.huginn

import com.silencelen.huginn.data.ProjectDashboardMember
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.ui.ProjectRules
import com.silencelen.huginn.ui.agoWords
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The rule both shells' member rows ask before a tap opens a session
 * (2026-12-05): an ENDED member whose session is gone is not a session link; a
 * member winding down, a live one, and one not asked to end all still are.
 */
class ProjectMemberOpensTest {
    private val nowMs = 1_800_000_000_000L
    private val endedSec = nowMs / 1000 - 180

    @Test
    fun anEndedMemberWhoseSessionIsGoneOpensNothing() {
        assertFalse(ProjectRules.opensSession(ProjectLive(name = "a", endedAt = endedSec)))
        assertFalse(ProjectRules.opensSession(ProjectDashboardMember(name = "a", endedAt = endedSec)))
    }

    @Test
    fun aMemberWindingDownStillOpens() {
        assertTrue(ProjectRules.opensSession(ProjectLive(name = "a", present = true, endedAt = endedSec)))
        assertTrue(ProjectRules.opensSession(ProjectLive(name = "a", alive = true, endedAt = endedSec)))
    }

    @Test
    fun aLiveMemberAndOneNotAskedToEndStillOpen() {
        assertTrue(ProjectRules.opensSession(ProjectLive(name = "a", present = true, alive = true)))
        // Missed by one live join, never asked to end: the link stays.
        assertTrue(ProjectRules.opensSession(ProjectLive(name = "a")))
    }

    @Test
    fun anEndedRowSaysEndedAndWhen() {
        val gone = ProjectLive(name = "a", endedAt = endedSec)
        assertEquals("ended ${agoWords(endedSec, nowMs)}", ProjectRules.endedWords(gone, nowMs))
        assertEquals("ended", ProjectRules.memberWords(gone))
    }

    @Test
    fun aWindingDownOrLiveRowHasNoEndedWords() {
        assertNull(ProjectRules.endedWords(ProjectLive(name = "a", present = true, endedAt = endedSec), nowMs))
        assertNull(ProjectRules.endedWords(ProjectLive(name = "a", present = true, alive = true), nowMs))
    }
}
