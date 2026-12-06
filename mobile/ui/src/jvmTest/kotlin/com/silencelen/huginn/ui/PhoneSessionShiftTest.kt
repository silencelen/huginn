package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import com.silencelen.huginn.data.AgentRun
import com.silencelen.huginn.data.PersonIndex
import com.silencelen.huginn.data.PersonMark
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Opening a session on the PHONE never moves the conversation (F3, the phone's
 * port of the desktop's E20).
 *
 * The phone's session screen lives in `:app`, which has no Compose test runner,
 * so its conversation area is laid out by `:ui` pieces ([SessionHeaderFrame],
 * [ConversationFrame], [ConversationBand], [WorkLine], [conversationBandRoom])
 * and measured here in the same arrangement `SessionScreen.kt` puts them in:
 * the tabs and the context strip over the frame, the composer under it.
 *
 * The session opens through its phases one at a time: no page (the spinner),
 * the first page, the earlier page asked for, the ruler's index, the agents
 * listed, the turn's work line coming or going, the earlier page landing.
 * EVERY FRAME is read: the tabs' top, the conversation area's top, the first
 * row on screen (which, its top, its left and right edges), the history loading
 * line and the band. The reader does nothing, so any move is a shift.
 *
 * Frames are stepped by hand: the spinner, the loading line and the work line's
 * dot animate forever.
 */
@OptIn(ExperimentalTestApi::class)
class PhoneSessionShiftTest {

    @Test
    fun `a working session with agents opens without a shift`() =
        assertNoShift(open(411, 860, agents = true, working = true), right = 411f - LANE)

    @Test
    fun `an idle session with agents opens without a shift, narrow`() =
        assertNoShift(open(360, 740, agents = true, working = false), right = 360f - LANE)

    @Test
    fun `a working session without agents opens without a shift, large text`() =
        assertNoShift(open(411, 860, agents = false, working = true, fontScale = 1.5f), right = 411f - LANE)

    @Test
    fun `an idle session without agents opens without a shift`() =
        assertNoShift(open(360, 740, agents = false, working = false), right = 360f - LANE)

    /** An agent's stream draws no ruler: no lane is kept, the conversation has the whole width. */
    @Test
    fun `an agent's stream opens without a shift and keeps the whole width`() =
        assertNoShift(open(360, 740, agents = true, working = true, lane = 0.dp), right = 360f)

    /**
     * The rig can see a shift: the arrangement before F3 (red at the start of F3)
     * shows all three, the pills pushing the list down, the ruler's column
     * narrowing it, and the loading line over it.
     */
    @Test
    fun `the arrangement before F3 shows the three shifts`() {
        val frames = open(411, 860, agents = true, working = false, layout = Layout.BEFORE)
        val shifts = shifts(frames)
        val all = shifts.joinToString("\n") + "\n\n" + table(frames)
        assertTrue(shifts.any { it.startsWith("agents listed:") && "conversation's top moved" in it }, "the pills' push went unseen:\n$all")
        assertTrue(shifts.any { it.startsWith("ruler: $ROW_HEAD0 moved across") }, "the ruler's narrowing went unseen:\n$all")
        assertTrue(
            shifts.any { it.startsWith("ruler: the conversation's column moved across") },
            "the column's narrowing went unseen:\n$all",
        )
        assertTrue(shifts.any { "loading line lies over the conversation" in it }, "the line over the list went unseen:\n$all")
    }

    /**
     * GUARD (new with F3; F3c moved the work line to the bottom edge, 12-06): the room
     * above the first row holds the pills' band, and the room below the last row the
     * work line's strip, each at its own height, at every text size.
     */
    @Test
    fun `the rooms above the first row and below the last hold the pills and the work line, at every text size`() {
        for (scale in listOf(1f, 1.3f, 2f)) {
            var room = 0.dp
            var lineRoom = 0.dp
            runSkikoComposeUiTest(Size(360f, 400f), Density(1f, scale)) {
                setContent {
                    HuginnTheme(darkTheme = true, rootSurface = true) {
                        room = conversationBandRoom()
                        lineRoom = workLineRoom()
                        // At the width the band has on a 360 dp phone: beside the ruler's lane.
                        ConversationFrame(ruler = null, rulerRoom = RULER_TOUCH_WIDTH, modifier = Modifier.fillMaxSize()) {
                            ConversationBand {
                                StreamPickerRow(items = StreamPicker.items(FAN_OUT, NOW, null, false), selected = null, onPick = {})
                            }
                            ConversationFoot {
                                WorkLine(WorkSummary.sentence("Crafting response… · 12s", true, emptyList(), 2, true), live = false)
                            }
                        }
                    }
                }
                waitForIdle()
                val band = onNodeWithTag(CONVERSATION_BAND_TAG).fetchSemanticsNode().unclipped
                assertTrue(
                    room.value >= band.height - SLACK && room.value <= band.height + 2f,
                    "at font scale $scale the band is ${band.height} high and the room ${room.value}",
                )
                val foot = onNodeWithTag(CONVERSATION_FOOT_TAG).fetchSemanticsNode().unclipped
                assertTrue(
                    lineRoom.value >= foot.height - SLACK && lineRoom.value <= foot.height + 2f,
                    "at font scale $scale the work line's strip is ${foot.height} high and its room ${lineRoom.value}",
                )
            }
        }
    }

    /** GUARD (new with F3): the work line is one sentence on one line, and not a control. */
    @Test
    fun `the work line stays one line and opens nothing`() = runSkikoComposeUiTest(Size(360f, 200f), Density(1f)) {
        var sentence by mutableStateOf("Crafting response…")
        setContent {
            HuginnTheme(darkTheme = true, rootSurface = true) { Box { WorkLine(sentence, live = false) } }
        }
        waitForIdle()
        val one = onNodeWithTag(WORK_LINE_TAG).fetchSemanticsNode().size.height
        sentence = "Waiting for 4 background agents to finish, " + "and the words go on ".repeat(12)
        waitForIdle()
        assertEquals(one, onNodeWithTag(WORK_LINE_TAG).fetchSemanticsNode().size.height, "the line grew with its sentence")
        onNodeWithTag(WORK_LINE_TAG).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        assertEquals(0, onAllNodesWithContentDescription("Open work details").fetchSemanticsNodes().size)
    }

    // ------------------------------------------------------------------ rig

    /** Which arrangement the session opens in: the phone's before F3, or through the shared pieces. */
    private enum class Layout { BEFORE, NOW }

    private class Open(working: Boolean) {
        var rows by mutableStateOf<Int?>(null)
        var loading by mutableStateOf(false)
        var index by mutableStateOf<PersonIndex?>(null)
        var agents by mutableStateOf<List<AgentRun>>(emptyList())
        var working by mutableStateOf(working)
    }

    /** One frame as the reader sees it. */
    private data class Look(
        val phase: String,
        val tabsTop: Float,
        val viewTop: Float,
        val first: String?,
        val firstBox: Rect?,
        val bar: Rect?,
        val band: Rect?,
        /** The spinner's box or the list: where the conversation's column is, left to right. */
        val content: Rect?,
    ) {
        override fun toString(): String =
            "%-15s tabs %6.1f  view %6.1f  first %-11s %s  bar %s  band %s  column %s".format(
                phase, tabsTop, viewTop, first ?: "-", firstBox?.let { "top %.1f left %.1f right %.1f".format(it.top, it.left, it.right) } ?: "-",
                bar?.let { "%.1f..%.1f".format(it.top, it.bottom) } ?: "-", band?.let { "%.1f..%.1f".format(it.top, it.bottom) } ?: "-",
                content?.let { "%.1f..%.1f".format(it.left, it.right) } ?: "-",
            )
    }

    /** Where a node really is: not `boundsInRoot`, which every parent clips. */
    private val SemanticsNode.unclipped: Rect
        get() = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    /** The 2 dp line a progress indicator draws, the middle of its padded semantics box. */
    private fun drawnLine(semantics: Rect): Rect {
        val mid = (semantics.top + semantics.bottom) / 2
        return Rect(semantics.left, mid - 1f, semantics.right, mid + 1f)
    }

    private fun ComposeUiTest.look(phase: String): Look {
        var view: Rect? = null
        var tabs: Rect? = null
        var bar: Rect? = null
        var band: Rect? = null
        var content: Rect? = null
        val rows = mutableListOf<Pair<String, Rect>>()
        fun walk(n: SemanticsNode) {
            val tag = n.config.getOrNull(SemanticsProperties.TestTag)
            if (tag == VIEW) view = n.unclipped
            if (tag == EARLIER_LOADING_TAG) bar = drawnLine(n.unclipped)
            if (tag == BAND) band = n.unclipped
            if (tag == CONTENT) content = n.unclipped
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            if (text == "Conversation") tabs = n.unclipped
            if (text != null && text.startsWith(ROW_HEAD) && n.layoutInfo.isPlaced) rows += text.substringBefore('.') to n.unclipped
            n.children.forEach { walk(it) }
        }
        walk(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        val v = checkNotNull(view) { "no conversation area on screen at $phase" }
        val first = rows.filter { (_, b) -> b.bottom > v.top && b.top < v.bottom }.minByOrNull { (_, b) -> b.top }
        return Look(phase, checkNotNull(tabs) { "no tabs at $phase" }.top, v.top, first?.first, first?.second, bar, band, content)
    }

    /** @param lane the ruler's lane: [RULER_TOUCH_WIDTH] on the session's own stream, 0 on an agent's (no ruler there). */
    private fun open(
        width: Int,
        height: Int,
        agents: Boolean,
        working: Boolean,
        fontScale: Float = 1f,
        layout: Layout = Layout.NOW,
        lane: Dp = RULER_TOUCH_WIDTH,
    ): List<Look> {
        val o = Open(working)
        val frames = mutableListOf<Look>()
        runSkikoComposeUiTest(Size(width.toFloat(), height.toFloat()), Density(1f, fontScale)) {
            mainClock.autoAdvance = false
            setContent {
                HuginnTheme(darkTheme = true, rootSurface = true) {
                    when (layout) {
                        Layout.BEFORE -> PhoneSessionBefore(o)
                        Layout.NOW -> PhoneSessionNow(o, lane)
                    }
                }
            }
            fun phase(name: String) = repeat(SETTLE_FRAMES) {
                mainClock.advanceTimeByFrame()
                frames += look(name)
            }
            phase("opened")
            o.rows = 40
            phase("first page")
            o.loading = true
            phase("earlier asked")
            o.index = INDEX
            phase("ruler")
            if (agents) o.agents = AGENTS
            phase(if (agents) "agents listed" else "no agents")
            o.working = !working
            phase(if (working) "turn ended" else "work started")
            o.loading = false
            phase("earlier landed")
        }
        return frames
    }

    /** The shifts the frames show, each named by the phase it happened in. */
    private fun shifts(frames: List<Look>): Set<String> {
        val shifts = linkedSetOf<String>()
        val start = frames.first()
        // The column as the FIRST frame that had one laid it out (the spinner's box, before any page).
        val column = frames.firstNotNullOfOrNull { it.content }
        frames.forEach { l ->
            if (abs(l.tabsTop - start.tabsTop) > SLACK) shifts += "${l.phase}: the tabs moved ${start.tabsTop} -> ${l.tabsTop}"
            if (abs(l.viewTop - start.viewTop) > SLACK) shifts += "${l.phase}: the conversation's top moved ${start.viewTop} -> ${l.viewTop}"
            val c = l.content
            if (column != null && c != null && (abs(c.left - column.left) > SLACK || abs(c.right - column.right) > SLACK)) {
                shifts += "${l.phase}: the conversation's column moved across ${column.left}..${column.right} -> ${c.left}..${c.right}"
            }
            val bar = l.bar
            if (bar != null && bar.bottom > l.viewTop + SLACK) {
                shifts += "${l.phase}: the loading line lies over the conversation (${bar.top}..${bar.bottom}, conversation from ${l.viewTop})"
            }
            if (bar != null && bar.top < l.tabsTop - SLACK) {
                shifts += "${l.phase}: the loading line lies above the header (${bar.top}..${bar.bottom}, tabs from ${l.tabsTop})"
            }
            val band = l.band
            val box = l.firstBox
            if (band != null && box != null && l.first == "$ROW_HEAD0" && band.bottom > box.top + SLACK) {
                shifts += "${l.phase}: the band covers the first row at the top (${band.bottom} over ${box.top})"
            }
        }
        val base = frames.last { it.phase == "first page" }
        frames.dropWhile { it.phase != "first page" }.dropWhile { it.phase == "first page" }.forEach { l ->
            val a = base.firstBox
            val b = l.firstBox
            when {
                l.first != base.first -> shifts += "${l.phase}: the first row on screen changed ${base.first} -> ${l.first}"
                a == null || b == null -> Unit
                abs(b.top - a.top) > SLACK -> shifts += "${l.phase}: ${l.first} moved down ${a.top} -> ${b.top}"
                abs(b.left - a.left) > SLACK || abs(b.right - a.right) > SLACK ->
                    shifts += "${l.phase}: ${l.first} moved across ${a.left}..${a.right} -> ${b.left}..${b.right}"
            }
        }
        return shifts
    }

    private fun table(frames: List<Look>): String =
        frames.filterIndexed { i, l -> i == frames.lastIndex || frames[i + 1].phase != l.phase }.joinToString("\n")

    /** @param right where the conversation's column ends from the FIRST frame on: the window less the ruler's lane. */
    private fun assertNoShift(frames: List<Look>, right: Float) {
        val table = table(frames)
        println("PHONE-OPEN-SHIFT\n$table")
        assertTrue(frames.any { it.phase == "first page" && it.first != null }, "no row on screen after the first page:\n$table")
        assertTrue(frames.any { it.bar != null }, "the history loading line never showed while the earlier page was asked for:\n$table")
        val opened = checkNotNull(frames.first().content) { "no conversation column in the first frame:\n$table" }
        assertTrue(abs(opened.right - right) <= SLACK, "the first frame's column ends at ${opened.right}, not $right:\n$table")
        val shifts = shifts(frames)
        assertTrue(shifts.isEmpty(), "opening the session shifted it:\n" + shifts.joinToString("\n") + "\n\n$table")
    }

    // ------------------------------------------------------- arrangements

    @Composable
    private fun Tabs() {
        TabRow(selectedTabIndex = 0) {
            Tab(selected = true, onClick = {}, text = { Text("Conversation") })
            Tab(selected = false, onClick = {}, text = { Text("Screen") })
            Tab(selected = false, onClick = {}, text = { Text("Overview") })
        }
    }

    /** `SessionControls` (`:app`): one chip row of a fixed height under the tabs. */
    @Composable
    private fun ContextStrip() = Box(Modifier.fillMaxWidth().height(44.dp))

    /** The composer and what stacks over it (`:app`), under the conversation. */
    @Composable
    private fun Composer() = Box(Modifier.fillMaxWidth().height(56.dp))

    @Composable
    private fun Rows(listState: LazyListState, rows: Int, top: androidx.compose.ui.unit.Dp, bottom: Dp = 10.dp) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag(CONTENT),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = top, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            items(rows, key = { it }) { i -> Text("$ROW_HEAD$i. $FILLER", Modifier.fillMaxWidth()) }
        }
    }

    @Composable
    private fun Ruler(index: PersonIndex, listState: LazyListState) {
        ConversationRuler(
            index = index, rows = emptyList(), lead = 0, start = 0L, end = index.size,
            listState = listState, touch = true, onJump = {},
        )
    }

    /** The phone's session screen as it was before F3 (SessionScreen.kt at 7d3a0fd7). */
    @Composable
    private fun PhoneSessionBefore(o: Open) {
        val listState = rememberLazyListState()
        val items = StreamPicker.items(o.agents, NOW, null, false)
        Column(Modifier.fillMaxSize()) {
            Tabs()
            ContextStrip()
            Column(Modifier.weight(1f).fillMaxWidth()) {
                if (items.size > 1 || o.working) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.testTag(BAND)) {
                        Column(Modifier.fillMaxWidth()) {
                            StreamPickerRow(items = items, selected = null, onPick = {})
                            if (o.working) {
                                Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                                    Text("Crafting response…  ·  2 background agents", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                val rows = o.rows
                if (rows == null) {
                    Box(Modifier.weight(1f).fillMaxWidth().testTag(VIEW), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                } else {
                    Row(Modifier.weight(1f).fillMaxWidth().testTag(VIEW)) {
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            Rows(listState, rows, 8.dp)
                            EarlierLoadingLine(if (o.loading) EarlierLoad.LOADING else EarlierLoad.IDLE)
                        }
                        o.index?.let { Ruler(it, listState) }
                    }
                }
            }
            Composer()
        }
    }

    /**
     * The phone's session screen since F3: SessionScreen.kt's arrangement of the shared
     * pieces, with the work line over the bottom edge since F3c (12-06).
     */
    @Composable
    private fun PhoneSessionNow(o: Open, lane: Dp) {
        val listState = rememberLazyListState()
        val items = StreamPicker.items(o.agents, NOW, null, false)
        Column(Modifier.fillMaxSize()) {
            SessionHeaderFrame(if (o.loading) EarlierLoad.LOADING else EarlierLoad.IDLE) {
                Tabs()
                ContextStrip()
            }
            val room = conversationBandRoom()
            val lineHeight = workLineRoom()
            // F5d: the line's room only while the line is drawn, as SessionScreen keeps it.
            val lineRoom = if (o.working) lineHeight else 0.dp
            val rows = o.rows
            val index = o.index
            ConversationFrame(
                ruler = if (rows == null || index == null || lane == 0.dp) null else { { Ruler(index, listState) } },
                rulerRoom = lane,
                modifier = Modifier.weight(1f).fillMaxWidth().testTag(VIEW),
            ) {
                if (rows == null) {
                    Box(Modifier.fillMaxSize().testTag(CONTENT), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                } else {
                    Rows(listState, rows, 8.dp + room, 4.dp + lineRoom)
                }
                if (items.size > 1) {
                    ConversationBand {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Column(Modifier.fillMaxWidth()) {
                                StreamPickerRow(items = items, selected = null, onPick = {})
                            }
                        }
                    }
                }
                if (o.working) {
                    ConversationFoot {
                        WorkLine(WorkSummary.sentence("Crafting response… · 12s", true, emptyList(), 2, true), live = true)
                    }
                }
            }
            Composer()
        }
    }

    private companion object {
        const val VIEW = "phoneConversation"
        const val BAND = "conversationBand"
        const val CONTENT = "phoneColumn"
        /** [RULER_TOUCH_WIDTH] in pixels at density 1. */
        val LANE = RULER_TOUCH_WIDTH.value
        const val SETTLE_FRAMES = 12
        const val SLACK = 0.5f
        const val ROW_HEAD = "Message "
        const val ROW_HEAD0 = "Message 0"
        const val FILLER = "The parser keeps the offsets it was given and walks the records in order, " +
            "so a page that lands above never renumbers the rows below it."
        const val NOW = 1_700_000_000L
        val INDEX = PersonIndex(messages = (0 until 20).map { PersonMark(at = it * 800L, text = "ask $it") }, size = 16_000L)
        /** A fan-out wide enough for run chips and the settled pill on a phone. */
        val FAN_OUT = (0 until 9).map { i ->
            AgentRun(
                id = "c${i}d2e3f4a5", description = "Check part $i", active = i < 6,
                updatedAt = if (i < 6) NOW - 30 else NOW - 5_000, startedAt = NOW - 1_000 + i,
                workflowId = if (i < 6) "wf_run000${i / 3}" else null,
            )
        }
        val AGENTS = (0 until 3).map { i ->
            AgentRun(
                id = "a${i}b2c3d4e5", description = "Read the parser tests $i", active = true,
                updatedAt = NOW - 30, startedAt = NOW - 1_000 + i,
            )
        }
    }
}
