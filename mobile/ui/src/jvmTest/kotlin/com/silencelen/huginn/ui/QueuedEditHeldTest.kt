package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.InternalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runInternalSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.silencelen.huginn.data.CcQueue
import com.silencelen.huginn.data.CcQueueItem
import com.silencelen.huginn.data.QueueEditResult
import com.silencelen.huginn.ui.theme.HuginnTheme
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Messages wait because the session is at work, and so it goes on writing over them while somebody changes one: that
 * one stays right where they have it, with both its buttons.
 */
@OptIn(ExperimentalTestApi::class, InternalTestApi::class, InternalComposeUiApi::class)
class QueuedEditHeldTest {
    /** The list's height, the rows over the messages that wait, how much the last of those has grown, and one before it that is late: all but the rows in dp. */
    private var high by mutableStateOf(500)
    private var above by mutableStateOf(30)
    private var grown by mutableStateOf(0)
    private var late by mutableStateOf(0)
    private var queue = mutableStateOf<CcQueue?>(null)
    private var working by mutableStateOf(true)
    private var dense = 1f
    private var list = LazyListState()
    private var follow = Follow.State()
    private var back = 0

    private fun waiting(many: Int) = CcQueue(certain = true, items = List(many) { CcQueueItem(id = "aaaaaaaaaaa$it", text = "Message $it\nof two lines", at = 1_000_000L, editable = true) })
    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }
    private fun ComposeUiTest.keyboard() { repeat(16) { high -= 16; frames(1) }; frames(60) }
    private fun ComposeUiTest.tapInto() { onNode(hasSetTextAction()).performTouchInput { click() }; frames(20) }

    /** Where a button is with all of what can be pressed of it, in dp from the list's upper edge. */
    private fun ComposeUiTest.button(what: String): Rect? = runCatching { onNode(hasText(what) and hasClickAction()).fetchSemanticsNode() }.getOrNull()?.run {
        Rect(positionInRoot.x / dense, positionInRoot.y / dense, (positionInRoot.x + size.width) / dense, (positionInRoot.y + size.height) / dense)
    }
    private fun ComposeUiTest.save(): Float = button("Save")?.bottom ?: Float.NaN
    private fun ComposeUiTest.pill(): Rect? = onAllNodesWithTag(BACK_TO_BOTTOM_TAG, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.run {
        Rect(positionInRoot.x / dense, positionInRoot.y / dense, (positionInRoot.x + size.width) / dense, (positionInRoot.y + size.height) / dense)
    }

    /** What keeps somebody from pressing Cancel or Save, or null. */
    private fun ComposeUiTest.wrong(): String? = listOf("Cancel", "Save").firstNotNullOfOrNull { what ->
        val b = button(what) ?: return@firstNotNullOfOrNull "$what is not there"
        val floor = high - if (working) LINE else 0
        when {
            b.bottom > floor + 0.5f -> "$what ends ${(b.bottom - floor).toInt()} dp under the edge"
            b.top < 0f -> "$what is ${-b.top.toInt()} dp over the upper edge"
            pill()?.overlaps(b) == true -> "the pill lies over $what"
            else -> null
        }
    }

    /** Of [many] messages that wait the one at [which] is opened. */
    private fun edited(many: Int, which: Int = 0, busy: Boolean = true, density: Float = 2.625f, test: ComposeUiTest.() -> Unit) {
        high = 500; above = 30; grown = 0; late = 0; back = 0; working = busy; dense = density
        queue = mutableStateOf(waiting(many))
        // As a phone and a desktop run it: an effect waits for its turn.
        runInternalSkikoComposeUiTest((411 * density).toInt() + 1, (500 * density).toInt() + 1, Density(density), EmptyCoroutineContext, null, StandardTestDispatcher()) {
            mainClock.autoAdvance = false
            list = LazyListState()
            setContent {
                HuginnTheme(darkTheme = true) {
                    val host = rememberQueuedMessages(key = "w1", chat = false, onDelete = { QueueEditResult(ok = true) }, onEdit = { _, _ -> QueueEditResult(ok = true) }, polled = queue)
                    val rows = TranscriptGroups.group(QueuedEdits.withQueued(emptyList(), host.queue))
                    val keys = TranscriptGroups.keys(rows)
                    val room = if (working) workLineRoom() else 0.dp
                    CompositionLocalProvider(LocalQueuedMessages provides host) {
                        Column(Modifier.size(411.dp, 500.dp)) {
                            Box(Modifier.height(high.dp).fillMaxWidth()) {
                                follow = FollowNewest(list, itemCount = above + rows.size, revision = grown, key = 0, writing = host.writing(rows, keys, above))
                                // As a session on the phone has it.
                                LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp + room), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    items(above, key = { "a$it" }) { Box(Modifier.fillMaxWidth().height((if (it == above - 1) 30 + grown else if (it == 28) 30 + late else 30).dp)) }
                                    items(rows.size, key = { keys[it] }) { TranscriptRowItem(rows[it], onCopy = {}) }
                                    item("queued-notes") { QueuedEditNotes(host, onCopy = {}) }
                                }
                                if (working) ConversationFoot { WorkLine("Thinking about it", live = true) }
                                BackToBottomPill(follow.away, follow.unseen, Modifier.padding(bottom = room)) { back++ }
                            }
                        }
                    }
                }
            }
            frames(120)
            onAllNodesWithText("Edit", useUnmergedTree = true)[which].performTouchInput { click() }
            frames(40)
            test()
        }
    }

    private companion object {
        /** How high the line is that says what the session does. */
        const val LINE = 28

        /** Which of how many: the only one, the first and the last of some, and one that has more under it than fits. */
        val SOME = listOf(0 to 1, 0 to 3, 2 to 3, 1 to 4)
    }

    @Test
    fun `what arrives goes past it, and nobody sees it move`() {
        val wrong = mutableListOf<String>()
        for ((which, many) in SOME) for (into in listOf(true, false)) edited(many, which) {
            if (into) { tapInto(); keyboard() }
            val at = save()
            var most = 0f
            // An answer that grows line by line, and new rows between.
            for (n in 1..7) {
                if (n % 3 == 0) { above += 1; grown = 0 } else grown += 20
                repeat(12) { frames(1); most = maxOf(most, abs(save() - at).let { if (it.isNaN()) 999f else it }) }
            }
            if (most > 1f) wrong += "message ${which + 1} of $many, ${if (into) "written in" else "only open"}: it goes ${most.toInt()} dp away"
        }
        assertEquals(emptyList(), wrong)
    }

    private fun pressed(busy: Boolean) {
        val wrong = mutableListOf<String>()
        for ((which, many) in SOME) edited(many, which, busy) {
            fun look(what: String) { wrong()?.let { wrong += "message ${which + 1} of $many, $what: $it" } }
            look("open")
            tapInto(); look("tapped into")
            keyboard(); look("with the keyboard")
            onNode(hasSetTextAction()).performTextInput("x"); frames(45); look("a letter more")
            above += 1; frames(45); look("something new above it")
            onNode(hasSetTextAction()).performTextInput("\nmore"); frames(45); look("a line more")
            repeat(3) { onNode(hasSetTextAction()).performTextInput("\nmore"); frames(20) }; frames(30); look("four lines more")
            high -= 24; frames(45); look("under a bar that comes")
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `both its buttons can be pressed while the session works`() = pressed(busy = true)

    @Test
    fun `and while it rests`() = pressed(busy = false)

    @Test
    fun `however long it gets, it is the buttons that stay`() {
        val wrong = mutableListOf<String>()
        // Up to one that is higher than what the keyboard leaves of the list.
        for (lines in listOf(3, 5, 7, 9)) edited(1) {
            tapInto()
            onNode(hasSetTextAction()).performTextInput("\nmore".repeat(lines)); frames(45)
            fun look(what: String) { wrong()?.let { wrong += "$lines lines more, $what: $it" } }
            look("written")
            keyboard(); look("with the keyboard")
            high -= 24; frames(60); look("under a bar that comes")
            above += 1; frames(45); look("something new above it")
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `open, and nobody in it, it keeps its buttons when a bar comes`() = edited(3) {
        assertEquals(null, wrong())
        repeat(5) { high -= 8; frames(1) }
        frames(60)
        assertEquals(null, wrong())
    }

    @Test
    fun `another message that comes in after one that is only open is gone to, and not from one they write in`() {
        for (into in listOf(false, true)) edited(3) {
            if (into) tapInto()
            val at = save()
            queue.value = waiting(4)
            frames(120)
            if (into) assertEquals(at, save(), 1f) else assertFalse(list.canScrollForward, "their next message is in view")
        }
    }

    @Test
    fun `whoever scrolls it out of view has the way back again, and is not fetched`() = edited(2) {
        tapInto()
        keyboard()
        assertFalse(follow.away)
        // The finger takes the list down until the buttons are under its edge. Until then the way back does not lie over them.
        onRoot().performTouchInput { down(Offset(20f * dense, 40f * dense)) }
        repeat(22) {
            onRoot().performTouchInput { moveBy(Offset(0f, 9f * dense)) }
            frames(20)
            button("Save")?.let { b -> assertFalse(pill()?.overlaps(b) == true && b.top < high - LINE, "$b under ${pill()}") }
        }
        onRoot().performTouchInput { up() }
        frames(90)
        assertTrue(button("Save").let { it == null || it.top > high - LINE }, "${button("Save")} of $high")
        assertTrue(follow.away)
        assertTrue(pill() != null)
        val at = list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset
        above += 1
        frames(90)
        assertEquals(at, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
        assertTrue(follow.unseen)
    }

    @Test
    fun `a picture that is late takes it away for a moment at the most`() = edited(2) {
        tapInto()
        keyboard()
        val at = save()
        above += 1
        frames(10)
        late = 90
        frames(4)
        assertEquals(at, save(), 1f)
        assertEquals(null, wrong())
    }

    @Test
    fun `once it is closed the newest is followed again`() = edited(3) {
        tapInto()
        above += 1
        frames(60)
        assertTrue(list.canScrollForward)
        onNode(hasText("Cancel") and hasClickAction()).performTouchInput { click() }
        frames(60)
        above += 1
        frames(120)
        assertFalse(list.canScrollForward)
        assertFalse(follow.away)
    }
}
