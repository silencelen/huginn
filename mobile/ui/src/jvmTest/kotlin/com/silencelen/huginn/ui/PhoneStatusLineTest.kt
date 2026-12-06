package com.silencelen.huginn.ui

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.AgentRun
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * The phone's work line sits ABOVE THE INPUT BOX (F3c, 12-06: "lets also move the
 * status line on mobile back to above the chat input box like it is on desktop"),
 * the way the desktop's status line does since F5b: OVER the conversation's bottom
 * edge ([ConversationFoot]), just above the suggestion chips and the composer,
 * nothing drawn while there is nothing to say, and the line's room below the list's
 * last row ([workLineRoom]) ONLY WHILE THE LINE SHOWS (F5d, 12-06: "margin only while
 * it shows"): idle, the last line sits right above the chips. The pills stay over the
 * top edge, in a room of their own height.
 *
 * And the end stays the end: while the reader is at the end, the chips coming or
 * going, the input growing and the keyboard opening or closing keep the LAST LINE
 * fully in view, with no "Back to bottom", and so does the line coming or going (the
 * last line may move by the line's height); a reader scrolled up keeps the row they
 * are reading where it is.
 *
 * Measured in `SessionScreen.kt`'s arrangement of the shared pieces (`:app` has no
 * Compose test runner; see PhoneSessionShiftTest), with the shared latch
 * ([FollowNewest]) wired as the screen wires it and the keyboard paid by the whole
 * column, as `keyboardPadding()` pays it. The reader's finger is a drag on the
 * latch's interaction source, as the ruler's band hands its drags over. Before
 * F3c this rig drew F3's arrangement (the line in the top band, 10 dp under the
 * last row), and the two tests marked RED failed there.
 *
 * Frames are stepped by hand: the work line's dot breathes forever.
 */
@OptIn(ExperimentalTestApi::class)
class PhoneStatusLineTest {

    /** GUARD (green before F3c: the latch already followed the chips): the turn ends, the chips come. */
    @Test
    fun `idle with suggestion chips leaves no blank band and keeps the last line, 411x860`() = idleWithChips(411, 860)

    /** GUARD, as above, on a narrow phone. */
    @Test
    fun `idle with suggestion chips leaves no blank band and keeps the last line, 360x740`() = idleWithChips(360, 740)

    private fun idleWithChips(width: Int, height: Int) = session(width, height) {
        assertNotNull(settle("working").line, "no work line while the turn runs:\n${table()}")
        screen.working = false
        screen.chips = true
        val l = settle("turn ended, chips came")
        val last = lastRow(l)
        val chips = assertNotNull(l.chips, "no chips after the turn:\n${table()}")
        val gap = chips.top - last.bottom
        // F5d: no room is kept while there is no line. RED on 56fdf921 (the fixed room).
        assertTrue(
            gap <= 8f + ROW_SPACING + SLACK,
            "a blank band of $gap px between the last line and the chips (at most 8 + the row spacing $ROW_SPACING):\n${table()}",
        )
        assertEquals(null, l.strip, "the line is drawn while there is nothing to say:\n${table()}")
        assertEquals(null, l.pill, "\"Back to bottom\" while the reader is at the end:\n${table()}")
    }

    /** GUARD (green before F3c: [FollowNewest] puts a following reader back on the end after a re-measure). */
    @Test
    fun `at the end the last line stays in view as the chips come, the input grows and the keyboard opens`() =
        session(411, 860) {
            fun atEnd(phase: String) {
                val l = settle(phase)
                lastRow(l)
                assertEquals(null, l.pill, "$phase: \"Back to bottom\" while the reader is at the end:\n${table()}")
            }
            atEnd("working")
            screen.working = false
            screen.chips = true
            atEnd("turn ended, chips came")
            screen.keyboard = KEYBOARD
            atEnd("keyboard opened")
            screen.chips = false
            atEnd("typing, chips left")
            screen.composerLines = 3
            atEnd("input grew to 3 lines")
            screen.keyboard = 0.dp
            atEnd("keyboard closed")
            screen.composerLines = 1
            atEnd("sent, input 1 line")
            screen.working = true
            atEnd("work started")
        }

    /**
     * GUARD (green before F3c: the list keeps its top where it is when the viewport
     * changes, and the latch let go with the finger). Also: "Back to bottom" never
     * lies over the work line, which sits where the pill used to float alone.
     */
    @Test
    fun `scrolled up the row being read stays put as the chips come, the input grows and the keyboard opens`() =
        session(411, 860) {
            settle("working")
            val read = readerScrollsTo(12)
            val first = assertNotNull(read.rows.firstOrNull(), "no row on screen after the reader scrolled up:\n${table()}")
            assertNotNull(read.pill, "premise: scrolled up, the reader is offered the way back:\n${table()}")
            fun still(phase: String) {
                val l = settle(phase, PILL_FRAMES)
                val now = l.rows.firstOrNull()
                assertTrue(
                    now != null && now.first == first.first && abs(now.second.top - first.second.top) <= SLACK,
                    "$phase: the row being read moved: ${first.first} at ${first.second.top} -> " +
                        "${now?.first} at ${now?.second?.top}:\n${table()}",
                )
                val pill = l.pill
                val line = l.strip
                assertTrue(
                    pill == null || line == null || pill.bottom <= line.top + SLACK || pill.top >= line.bottom - SLACK,
                    "$phase: \"Back to bottom\" lies over the work line (${pill?.top}..${pill?.bottom} " +
                        "over ${line?.top}..${line?.bottom}):\n${table()}",
                )
            }
            still("reading, work running")
            screen.working = false
            screen.chips = true
            still("turn ended, chips came")
            screen.keyboard = KEYBOARD
            still("keyboard opened")
            screen.chips = false
            still("typing, chips left")
            screen.composerLines = 3
            still("input grew to 3 lines")
            screen.keyboard = 0.dp
            still("keyboard closed")
            screen.composerLines = 1
            screen.working = true
            still("sent, work started")
        }

    /**
     * F5d (12-06, "margin only while it shows"): at the end the last line sits right
     * above the list's end while there is no line and right above the line while it
     * shows; the line coming may move it by the line's height, the line going puts it
     * back; never cut, never "Back to bottom". RED on 56fdf921 at "idle at the end": the
     * fixed room left a line's gap under the last line. Scrolled up, the line coming or
     * going moves no row (a GUARD: the list keeps its first visible row).
     */
    @Test
    fun `at the end the last line sits right above the line while it shows, scrolled up nothing moves`() = session(360, 740) {
        fun atEnd(phase: String, shows: Boolean): Rect {
            val l = settle(phase)
            assertEquals(shows, l.strip != null, "$phase: the work line is ${if (shows) "missing" else "still drawn"}:\n${table()}")
            val last = lastRow(l)
            val floor = l.strip?.top ?: l.list.bottom
            assertTrue(
                floor - last.bottom <= 8f + ROW_SPACING + SLACK,
                "$phase: an empty band of ${floor - last.bottom} px under the last line (bottom ${last.bottom}, floor $floor):\n${table()}",
            )
            assertEquals(null, l.pill, "$phase: \"Back to bottom\" while the reader is at the end:\n${table()}")
            return last
        }
        fun noMove(before: Look, phase: String): Look {
            val l = settle(phase)
            before.rows.forEach { (name, box) ->
                val now = l.rows.firstOrNull { it.first == name }?.second
                assertTrue(now != null && abs(now.top - box.top) <= SLACK, "$phase: $name moved ${box.top} -> ${now?.top}:\n${table()}")
            }
            if (before.rows.any { it.first == LAST }) lastRow(l)
            return l
        }
        screen.working = false
        val idle = atEnd("idle at the end", shows = false)
        screen.working = true
        val on = atEnd("work started at the end", shows = true)
        assertTrue(
            abs(on.top - idle.top) <= screen.lineRoom + SLACK,
            "work starting moved the last line ${idle.top} -> ${on.top}, more than the line's ${screen.lineRoom}:\n${table()}",
        )
        screen.working = false
        val off = atEnd("work ended at the end", shows = false)
        assertTrue(abs(off.top - idle.top) <= SLACK, "work ending left the last line at ${off.top}, not ${idle.top}:\n${table()}")
        screen.working = true
        val again = atEnd("work started again at the end", shows = true)
        assertTrue(abs(again.top - on.top) <= SLACK, "work starting again put the last line at ${again.top}, not ${on.top}:\n${table()}")
        val up = readerScrollsTo(12)
        screen.working = false
        val upIdle = noMove(up, "work ended, scrolled up")
        screen.working = true
        noMove(upIdle, "work started, scrolled up")
    }

    /** RED before F3c (the line was in the band over the conversation's TOP edge). */
    @Test
    fun `the work line lies over the conversation's bottom edge, just above the chips, and opens nothing`() =
        session(411, 860) {
            // Background work after the turn: the line and the chips at once.
            screen.chips = true
            val l = settle("background work, chips")
            val line = assertNotNull(l.line, "no work line:\n${table()}")
            val foot = assertNotNull(l.foot, "no strip under the work line:\n${table()}")
            val chips = assertNotNull(l.chips, "no chips:\n${table()}")
            assertTrue(
                foot.top < l.list.bottom && foot.bottom >= l.list.bottom - SLACK,
                "the line is not over the conversation's bottom edge (strip ${foot.top}..${foot.bottom}, " +
                    "list ${l.list.top}..${l.list.bottom}):\n${table()}",
            )
            assertTrue(line.top >= foot.top - SLACK && line.bottom <= foot.bottom + SLACK, "the line is outside its strip:\n${table()}")
            assertTrue(foot.bottom <= chips.top + SLACK, "the line is not above the chips (to ${foot.bottom}, chips from ${chips.top}):\n${table()}")
            assertTrue(abs(foot.height - screen.lineRoom) <= 2f, "the strip is ${foot.height} high, its room ${screen.lineRoom}:\n${table()}")
            t.onNodeWithTag(WORK_LINE_TAG).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
            t.onNodeWithTag(CONVERSATION_FOOT_TAG).assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        }

    /** RED before F3c (the room over the first row held the work line too): no blank band under the pills. */
    @Test
    fun `at the very top the pills sit right over the first row`() = session(360, 740, agents = true) {
        screen.working = false
        settle("idle, agents listed")
        val l = readerScrollsTo(0)
        val band = assertNotNull(l.band, "no pills with agents listed:\n${table()}")
        val first = assertNotNull(l.rows.firstOrNull { it.first == "${ROW_HEAD}0" }?.second, "the first row is not on screen:\n${table()}")
        val gap = first.top - band.bottom
        assertTrue(gap >= 8f - SLACK && gap <= 8f + 2f + SLACK, "between the pills and the first row: $gap px, not the list's 8 dp:\n${table()}")
    }

    // ------------------------------------------------------------------ rig

    private class Screen(agents: Boolean) {
        var working by mutableStateOf(true)
        var chips by mutableStateOf(false)
        var composerLines by mutableStateOf(1)
        var keyboard by mutableStateOf(0.dp)
        var agents by mutableStateOf(agents)
        /** The line's height, the room the list keeps below its last row while the line shows ([workLineRoom]), in px (density 1). */
        var lineRoom = 0f
    }

    /** One frame as the reader sees it; [rows] are the rows in the list's bounds, top to bottom. */
    private data class Look(
        val phase: String,
        val list: Rect,
        val rows: List<Pair<String, Rect>>,
        val line: Rect?,
        val foot: Rect?,
        val band: Rect?,
        val chips: Rect?,
        val pill: Rect?,
    ) {
        /** What the work line covers: its strip, or the line itself where there is none. */
        val strip: Rect? get() = foot ?: line

        override fun toString(): String =
            "%-30s list %s  first %s  last %s  line %s  strip %s  band %s  chips %s  pill %s".format(
                phase, list.span(), rows.firstOrNull()?.let { "${it.first}@" + it.second.span() } ?: "-",
                rows.lastOrNull()?.let { "${it.first}@" + it.second.span() } ?: "-",
                line.span(), foot.span(), band.span(), chips.span(), pill.span(),
            )

        private fun Rect?.span(): String = this?.let { "%.1f..%.1f".format(it.top, it.bottom) } ?: "-"
    }

    private inner class Rig(
        val t: ComposeUiTest,
        val screen: Screen,
        val listState: LazyListState,
        val drags: MutableInteractionSource,
        val scope: () -> CoroutineScope,
    ) {
        val looks = mutableListOf<Look>()

        fun settle(phase: String, frames: Int = SETTLE_FRAMES): Look {
            repeat(frames) { t.mainClock.advanceTimeByFrame() }
            return t.look(phase).also { looks += it }
        }

        /** The reader's finger takes the list to [index]: the latch lets go, the list moves, the finger lifts. */
        fun readerScrollsTo(index: Int): Look {
            val press = DragInteraction.Start()
            drags.tryEmit(press)
            settle("finger down", 2)
            scope().launch { listState.scrollToItem(index) }
            settle("dragged", 4)
            drags.tryEmit(DragInteraction.Stop(press))
            return settle("finger up", PILL_FRAMES)
        }

        fun table(): String = looks.joinToString("\n")
    }

    /** The conversation's last row, asserted FULLY in view: inside the list, and not under the work line. */
    private fun Rig.lastRow(l: Look): Rect {
        val last = assertNotNull(l.rows.firstOrNull { it.first == LAST }?.second, "${l.phase}: the last row is not on screen:\n${table()}")
        val line = l.strip
        val covered = line != null && last.bottom > line.top + SLACK && last.top < line.bottom - SLACK
        assertTrue(
            !covered && last.bottom <= l.list.bottom + SLACK && last.top >= l.list.top - SLACK,
            "${l.phase}: the last row ${last.top}..${last.bottom} is cut (list ${l.list.top}..${l.list.bottom}, " +
                "line ${line?.top}..${line?.bottom}):\n${table()}",
        )
        return last
    }

    private fun session(width: Int, height: Int, agents: Boolean = false, block: Rig.() -> Unit) =
        runSkikoComposeUiTest(Size(width.toFloat(), height.toFloat()), Density(1f)) {
            val screen = Screen(agents)
            val listState = LazyListState()
            val drags = MutableInteractionSource()
            var scope: CoroutineScope? = null
            mainClock.autoAdvance = false
            setContent {
                scope = rememberCoroutineScope()
                HuginnTheme(darkTheme = true, rootSurface = true) { PhoneSession(screen, listState, drags) }
            }
            val rig = Rig(this, screen, listState, drags) { checkNotNull(scope) }
            rig.settle("opened")
            rig.block()
        }

    /** Where a node really is: not `boundsInRoot`, which every parent clips. */
    private val SemanticsNode.unclipped: Rect
        get() = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun ComposeUiTest.look(phase: String): Look {
        var list: Rect? = null
        var line: Rect? = null
        var foot: Rect? = null
        var band: Rect? = null
        var chips: Rect? = null
        var pill: Rect? = null
        val rows = mutableListOf<Pair<String, Rect>>()
        fun walk(n: SemanticsNode) {
            when (n.config.getOrNull(SemanticsProperties.TestTag)) {
                LIST -> list = n.unclipped
                WORK_LINE_TAG -> line = n.unclipped
                CONVERSATION_FOOT_TAG -> foot = n.unclipped
                CONVERSATION_BAND_TAG -> band = n.unclipped
                CHIPS_TAG -> chips = n.unclipped
                BACK_TO_BOTTOM_TAG -> pill = n.unclipped
            }
            val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }
            if (text != null && text.startsWith(ROW_HEAD) && n.layoutInfo.isPlaced) rows += text.substringBefore('.') to n.unclipped
            n.children.forEach { walk(it) }
        }
        walk(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        val v = checkNotNull(list) { "no conversation list on screen at $phase" }
        val inView = rows.filter { (_, b) -> b.bottom > v.top && b.top < v.bottom }.sortedBy { it.second.top }
        return Look(phase, v, inView, line, foot, band, chips, pill)
    }

    // ------------------------------------------------------- arrangement

    @Composable
    private fun Tabs() {
        TabRow(selectedTabIndex = 0) {
            Tab(selected = true, onClick = {}, text = { Text("Conversation") })
            Tab(selected = false, onClick = {}, text = { Text("Screen") })
        }
    }

    /**
     * The phone's session screen since F3c (SessionScreen.kt): the header, the
     * conversation frame with the pills over its top edge, the work line over its
     * bottom edge and the pill lifted by the line's room, then the chips and the
     * composer, in one column that pays the keyboard.
     */
    @Composable
    private fun PhoneSession(s: Screen, listState: LazyListState, drags: MutableInteractionSource) {
        Column(Modifier.fillMaxSize().padding(bottom = s.keyboard)) {
            SessionHeaderFrame(EarlierLoad.IDLE) {
                Tabs()
                Box(Modifier.fillMaxWidth().height(44.dp))
            }
            val follow = FollowNewest(listState = listState, itemCount = ROWS, revision = ROWS, key = "s", scrollbar = drags)
            val items = StreamPicker.items(if (s.agents) AGENTS else emptyList(), NOW, null, false)
            val sentence = WorkSummary.sentence("Crafting response… · 12s", true, emptyList(), 2, true)
            val bandRoom = conversationBandRoom()
            val lineHeight = workLineRoom()
            s.lineRoom = lineHeight.value
            // F5d: the line's room only while the line is drawn, as SessionScreen keeps it.
            val lineRoom = if (s.working) lineHeight else 0.dp
            ConversationFrame(ruler = null, rulerRoom = RULER_TOUCH_WIDTH, modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag(LIST),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp + bandRoom, bottom = 4.dp + lineRoom),
                    verticalArrangement = Arrangement.spacedBy(ROW_SPACING.dp),
                ) {
                    items(ROWS, key = { it }) { i -> Text("$ROW_HEAD$i. $FILLER", Modifier.fillMaxWidth()) }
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
                if (s.working) ConversationFoot { WorkLine(sentence, live = true) }
                BackToBottomPill(follow.away, follow.unseen, modifier = Modifier.padding(bottom = lineRoom)) {}
            }
            if (s.chips) SuggestionChips(CHIPS, onPick = {}, modifier = Modifier.testTag(CHIPS_TAG))
            Box(Modifier.fillMaxWidth().height(COMPOSER + COMPOSER_LINE * (s.composerLines - 1)))
        }
    }

    private companion object {
        const val LIST = "phoneList"
        const val CHIPS_TAG = "phoneChips"
        const val ROWS = 40
        const val ROW_HEAD = "Message "
        const val LAST = "Message 39"
        const val SETTLE_FRAMES = 12
        /** Long enough for the pill's slide in or out to finish. */
        const val PILL_FRAMES = 40
        const val SLACK = 0.5f
        /** The gap between rows, as the screen's list sets it. */
        const val ROW_SPACING = 9f
        val KEYBOARD = 300.dp
        val COMPOSER = 56.dp
        val COMPOSER_LINE = 20.dp
        const val NOW = 1_700_000_000L
        val CHIPS = listOf("Run the tests again", "Show me the diff")
        const val FILLER = "The parser keeps the offsets it was given and walks the records in order, " +
            "so a page that lands above never renumbers the rows below it."
        val AGENTS = (0 until 3).map { i ->
            AgentRun(
                id = "a${i}b2c3d4e5", description = "Read the parser tests $i", active = true,
                updatedAt = NOW - 30, startedAt = NOW - 1_000 + i,
            )
        }
    }
}
