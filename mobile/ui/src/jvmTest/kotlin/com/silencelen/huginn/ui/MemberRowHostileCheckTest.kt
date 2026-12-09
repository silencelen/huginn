package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.LocalMonoStyle
import com.silencelen.huginn.ui.theme.StateDot
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Hostile checks on the member rows drawn as session rows (12-08): whose time a row
 * shows when a tmux name is reused or the session list and the tree were polled apart,
 * which dot a member winding down gets now that no word says it, and whether the time
 * moves with the clock and keeps its width.
 *
 * Red against the change = a finding; green = a guard (named so).
 * `mainClock.autoAdvance = false` BEFORE `setContent`; frames stepped by hand.
 */
@OptIn(ExperimentalTestApi::class)
class MemberRowHostileCheckTest {
    private val nowMs = 1_800_000_000_000L
    private val nowSec = nowMs / 1000
    private val fourHoursAgo = nowSec - 4 * 3600
    private val project = ProjectRow(
        id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 2, alive = 2,
    )

    private fun ComposeUiTest.frames(n: Int = 3) = repeat(n) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.tree(
        members: () -> List<ProjectLive>,
        activityAt: (ProjectLive) -> Long?,
        widthDp: () -> Int = { 600 },
        now: () -> Long = { nowMs },
        nameStyle: @Composable () -> TextStyle? = { null },
        below: @Composable () -> Unit = {},
    ) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                Column {
                    Box(Modifier.width(widthDp().dp)) {
                        ProjectsListView(
                            projects = listOf(project), nowMs = now(), expanded = setOf("p1"),
                            members = mapOf("p1" to members()), onToggle = {}, onOpenProject = {}, onOpenMember = { _, _ -> },
                            memberActivityAt = activityAt, memberNameStyle = nameStyle(),
                        )
                    }
                    below()
                }
            }
        }
        frames()
    }

    /** Every text drawn, one entry per Text (the unmerged tree). */
    private fun ComposeUiTest.texts(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
            .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }

    /** How the member's dot differs from the reference session dot drawn below the tree; null when it does not. */
    private fun ComposeUiTest.dotDiff(): String? {
        val got = onNodeWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true).captureToImage().toPixelMap()
        val want = onNodeWithTag("session.dot").captureToImage().toPixelMap()
        if (got.width != want.width || got.height != want.height) {
            return "the member dot is ${got.width}x${got.height}, the session dot ${want.width}x${want.height}"
        }
        var off = 0
        for (x in 0 until want.width) for (y in 0 until want.height) {
            val a = got[x, y]
            val b = want[x, y]
            val d = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue), abs(a.alpha - b.alpha))
            if (d > 0.06f) off++
        }
        return if (off > 0) "$off of ${want.width * want.height} pixels differ from the session row's dot" else null
    }

    // ------------------------------------------------------------ attack 1: whose time

    @Test
    fun `a reused tmux name lends its session's time to the live member only, never to the ended record listed under it`() =
        runComposeUiTest {
            // A role re-added after its member ended gets the same session name (ProjectRules.shownMember):
            // the ended record is still listed and, its name answering in tmux, reads as winding down.
            val live = ProjectLive(role = "api", name = "release-api", present = true, alive = true, state = "running")
            val endedRecord = ProjectLive(
                role = "api", name = "release-api", present = true, alive = true, state = "idle", endedAt = nowSec - 600,
            )
            var cluster by mutableStateOf(listOf(endedRecord, live))
            tree({ cluster }, activityAt = { m -> if (m.name == "release-api") fourHoursAgo else null })
            val misses = mutableListOf<String>()
            listOf(listOf(endedRecord, live), listOf(live, endedRecord)).forEach { order ->
                cluster = order
                frames()
                val rows = texts().count { it == "4h" }
                if (rows != 1) {
                    misses += "order ${order.map { if (it.endedAt == null) "live" else "ended" }}: " +
                        "$rows rows show the one session's \"4h\" as their own"
                }
            }
            assertTrue(misses.isEmpty(), misses.joinToString("\n"))
        }

    @Test
    fun `a member whose session is gone shows no time, though the session list still lists its name`() = runComposeUiTest {
        // Killed: the tree says no tmux session and no process. The session list, polled apart, still
        // holds the old entry, or an unrelated session took the name since.
        val gone = ProjectLive(role = "api", name = "release-api", present = false, alive = false, state = "running")
        tree({ listOf(gone) }, activityAt = { fourHoursAgo })
        val drawn = texts()
        assertTrue("4h" !in drawn, "a row with no session shows a listed session's time as its own: $drawn")
    }

    @Test
    fun `a member spawned a minute ago never shows an activity older than its own spawn`() = runComposeUiTest {
        // The session list was polled before the spawn: under this reused name it still holds the
        // previous session, last active four hours ago.
        val fresh = ProjectLive(
            role = "api", name = "release-api", present = true, alive = true, state = "running", spawnedAt = nowSec - 60,
        )
        tree({ listOf(fresh) }, activityAt = { fourHoursAgo })
        val drawn = texts()
        assertTrue("4h" !in drawn, "a member spawned 1m ago shows the previous session's \"4h\": $drawn")
    }

    // ------------------------------------------------------------ attack 2: the state with no word

    @Test
    fun `a member winding down gets the dot its session's row gets, and one that needs you is not hidden`() = runComposeUiTest {
        // Asked to end and still running (endedAt set, the session present): the Sessions list draws this
        // session's own state. With the status word gone the dot is all the phone says.
        val cases = listOf(
            ProjectLive(role = "ux", name = "release-ux", present = true, alive = true, state = "running", endedAt = nowSec - 60) to
                "running",
            ProjectLive(
                role = "ux", name = "release-ux", present = true, alive = true, state = "attention",
                needsYou = true, waitingFor = "permission", endedAt = nowSec - 60,
            ) to "attention",
        )
        var case by mutableStateOf(cases[0])
        tree({ listOf(case.first) }, activityAt = { fourHoursAgo }, below = {
            Box(Modifier.size(Scale.dot).testTag("session.dot"), contentAlignment = Alignment.Center) { StateDot(case.second) }
        })
        val misses = mutableListOf<String>()
        cases.forEach { c ->
            case = c
            frames()
            dotDiff()?.let { misses += "winding down, its session ${c.second}: $it (the member's state word: ${ProjectRules.stateWord(c.first)})" }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    // ------------------------------------------------------------ attack 4: the look

    @Test
    fun `the time moves on as the clock does - an hour later it is not still now (guard)`() = runComposeUiTest {
        val m = ProjectLive(role = "api", name = "release-api", present = true, alive = true, state = "running")
        var now by mutableStateOf(nowMs)
        tree({ listOf(m) }, activityAt = { nowSec - 10 }, now = { now })
        onNodeWithText("now", useUnmergedTree = true).assertExists()
        now = nowMs + 3_600_000L
        frames()
        val drawn = texts()
        assertTrue("now" !in drawn && "1h" in drawn, "an hour on, the row reads: $drawn")
    }

    @Test
    fun `at 360 and 600 px a long name in a mono row type ellipsizes and the time keeps its width (guard)`() = runComposeUiTest {
        var width by mutableStateOf(360)
        var label by mutableStateOf<String?>(null)
        val base = ProjectLive(role = "api", name = "release-api", present = true, alive = true, state = "running")
        tree(
            { listOf(base.copy(label = label)) }, activityAt = { fourHoursAgo }, widthDp = { width },
            // A desktop-sized mono name, larger than the phone's.
            nameStyle = { LocalMonoStyle.current.copy(fontSize = 15.sp) },
        )
        val misses = mutableListOf<String>()
        listOf(360, 600).forEach { w ->
            width = w
            label = null
            frames()
            val short = onNodeWithText("4h", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val long = "W".repeat(200)
            label = long
            frames()
            val time = onNodeWithText("4h", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val name = onNodeWithText(long, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val pane = with(density) { w.dp.toPx() }
            if (time.width != short.width) misses += "$w px: the time's width went ${short.width} -> ${time.width}"
            if (time.width < 1f || time.right > pane + 0.5f) misses += "$w px: the time at $time is outside the ${pane}px pane"
            if (name.right > time.left + 0.5f) misses += "$w px: the name $name runs into the time $time"
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `on the phone the name is in the session rows' mono face (guard)`() = runComposeUiTest {
        var mono: TextStyle? = null
        val m = ProjectLive(role = "api", name = "release-api", present = true, alive = true, state = "running", label = "api-label")
        tree({ listOf(m) }, activityAt = { fourHoursAgo }, below = { mono = LocalMonoStyle.current })
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithText(memberLabel(m), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertEquals(mono?.fontFamily, results.single().layoutInput.style.fontFamily, "the member name's face")
    }
}
