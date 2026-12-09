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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.ProjectLive
import com.silencelen.huginn.data.ProjectRow
import com.silencelen.huginn.ui.system.Scale
import com.silencelen.huginn.ui.theme.HuginnTheme
import com.silencelen.huginn.ui.theme.StateDot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A project's member rows look like the session rows: the session row's state dot, the
 * name, and on the right how long since the member was last active. No status word, no ⋮.
 *
 * Hostile: the shell's lookup answers for an EMPTY name (a member never spawned has none),
 * it still knows an ended member, and a name is long enough to push the time off the row.
 *
 * `mainClock.autoAdvance = false` BEFORE `setContent`; frames stepped by hand.
 */
@OptIn(ExperimentalTestApi::class)
class MemberRowSessionLookTest {
    private val nowMs = 1_800_000_000_000L
    private val nowSec = nowMs / 1000
    private val fourHoursAgo = nowSec - 4 * 3600
    private val project = ProjectRow(
        id = "p1", name = "release", slug = "release", kind = "team", status = "active", memberCount = 2, alive = 2,
    )
    private val running = ProjectLive(role = "api", name = "release-api", present = true, alive = true, state = "running")
    private val attention = ProjectLive(
        role = "db", name = "release-db", present = true, alive = true, needsYou = true, waitingFor = "permission",
    )
    private val idle = ProjectLive(role = "docs", name = "release-docs", present = true, alive = true, state = "idle")
    private val noState = ProjectLive(role = "ops", name = "release-ops", present = true, alive = true)
    private val winding = ProjectLive(role = "ux", name = "release-ux", present = true, alive = true, state = "idle", endedAt = nowSec - 60)
    private val ended = ProjectLive(role = "web", name = "release-web", endedAt = nowSec - 180)
    private val unspawned = ProjectLive(role = "qa", name = "")
    private val unlisted = ProjectLive(role = "ui", name = "release-ui", present = true, alive = true, state = "idle")

    /** The shell's session list, hostile: four hours for every name but [unlisted]'s, the empty name included. */
    private val activityAt: (ProjectLive) -> Long? = { m -> if (m.name == unlisted.name) null else fourHoursAgo }

    private fun ComposeUiTest.frames(n: Int = 3) = repeat(n) { mainClock.advanceTimeByFrame() }

    private fun ComposeUiTest.tree(
        members: () -> List<ProjectLive>,
        widthDp: Int = 600,
        tip: (@Composable (String, @Composable () -> Unit) -> Unit)? = null,
        below: @Composable () -> Unit = {},
    ) {
        mainClock.autoAdvance = false
        setContent {
            HuginnTheme(darkTheme = true) {
                Column {
                    Box(Modifier.width(widthDp.dp)) {
                        ProjectsListView(
                            projects = listOf(project), nowMs = nowMs, expanded = setOf("p1"),
                            members = mapOf("p1" to members()), onToggle = {}, onOpenProject = {}, onOpenMember = { _, _ -> },
                            memberActivityAt = activityAt, memberTip = tip,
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

    @Test
    fun `a live member shows how long since it was last active, as a session row does`() = runComposeUiTest {
        tree({ listOf(running) })
        onNodeWithText("4h", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `an ended member keeps its ended words where the time goes, though the list still knows it (guard)`() = runComposeUiTest {
        tree({ listOf(ended) })
        val words = ProjectRules.endedWords(ended, nowMs) ?: error("an ended member has ended words")
        assertTrue(words.startsWith("ended "), "ended words: $words")
        onNodeWithText(words, useUnmergedTree = true).assertExists()
        onAllNodesWithText("4h", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a member never spawned, or missing from the session list, shows no time and nothing in its place`() = runComposeUiTest {
        tree({ listOf(unspawned, unlisted) })
        val drawn = texts()
        assertTrue("4h" !in drawn, "a time on a row with no session: $drawn")
        listOf(unspawned, unlisted).forEach { m ->
            assertTrue(ProjectRules.memberWords(m) !in drawn, "${m.role} says \"${ProjectRules.memberWords(m)}\" in its place: $drawn")
        }
        assertTrue(drawn.none { it.isBlank() }, "an empty text in its place: $drawn")
    }

    @Test
    fun `no member row draws a status word or a menu button`() = runComposeUiTest {
        val cluster = listOf(running, attention, idle, noState, winding, unspawned, unlisted)
        tree({ cluster })
        val drawn = texts()
        cluster.forEach { m ->
            val word = ProjectRules.memberWords(m)
            assertTrue(word !in drawn, "${m.role} prints its status \"$word\": $drawn")
        }
        onAllNodes(hasContentDescription("actions", substring = true, ignoreCase = true)).assertCountEquals(0)
        onAllNodesWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true).assertCountEquals(cluster.size)
    }

    @Test
    fun `the dot is the session row's dot for running, attention, idle and no state`() = runComposeUiTest {
        val cases = listOf(running to "running", attention to "attention", idle to "idle", noState to null)
        var case by mutableStateOf(cases[0])
        tree({ listOf(case.first) }, below = {
            // The session rows' dot column: one 8 dp box, the shared dot centred in it.
            Box(Modifier.size(Scale.dot).testTag("session.dot"), contentAlignment = Alignment.Center) { StateDot(case.second) }
        })
        val misses = mutableListOf<String>()
        cases.forEach { c ->
            case = c
            frames()
            assertEquals(c.second, ProjectRules.stateWord(c.first), "the fixture's own state word")
            val got = onNodeWithTag(PROJECT_MEMBER_DOT_TAG, useUnmergedTree = true).captureToImage().toPixelMap()
            val want = onNodeWithTag("session.dot").captureToImage().toPixelMap()
            if (got.width != want.width || got.height != want.height) {
                misses += "${c.second}: the member dot is ${got.width}x${got.height}, the session dot ${want.width}x${want.height}"
            } else {
                // Within a few 255ths: drawn inside the tree's layers, an antialiased EDGE pixel can round
                // a little differently from the same dot drawn bare. A wrong colour, a wrong size or no dot
                // moves the covered pixels by far more than this.
                var worst = 0f
                var off = 0
                for (x in 0 until want.width) for (y in 0 until want.height) {
                    val a = got[x, y]
                    val b = want[x, y]
                    val d = maxOf(
                        kotlin.math.abs(a.red - b.red), kotlin.math.abs(a.green - b.green),
                        kotlin.math.abs(a.blue - b.blue), kotlin.math.abs(a.alpha - b.alpha),
                    )
                    worst = maxOf(worst, d)
                    if (d > 0.06f) off++
                }
                if (off > 0) misses += "${c.second}: $off of ${want.width * want.height} pixels differ from the session row's dot (worst $worst)"
            }
        }
        assertTrue(misses.isEmpty(), misses.joinToString("\n"))
    }

    @Test
    fun `a long name ellipsizes and the time keeps its width`() = runComposeUiTest {
        var label by mutableStateOf<String?>(null)
        tree({ listOf(running.copy(label = label)) }, widthDp = 280)
        val before = onNodeWithText("4h", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val long = "W".repeat(200)
        label = long
        frames()
        val time = onNodeWithText("4h", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val name = onNodeWithText(long, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val pane = with(density) { 280.dp.toPx() }
        assertEquals(before.width, time.width, "the time kept its width beside a long name")
        assertTrue(time.width >= 1f && time.right <= pane + 0.5f, "the time stays inside the ${pane}px pane: $time")
        assertTrue(name.right <= time.left + 0.5f, "the name gives way before the time: name $name, time $time")
    }

    @Test
    fun `the shell's tip slot gets the state words on the dot and the last activity on the time`() = runComposeUiTest {
        tree({ listOf(running, attention) }, tip = { words, content -> Box(Modifier.testTag("tip:$words")) { content() } })
        onNodeWithTag("tip:${ProjectRules.memberWords(running)}", useUnmergedTree = true).assertExists()
        onNodeWithTag("tip:${ProjectRules.memberWords(attention)}", useUnmergedTree = true).assertExists()
        onAllNodesWithTag("tip:Last activity ${TimeWords.ago(fourHoursAgo, nowMs)}", useUnmergedTree = true).assertCountEquals(2)
    }
}
