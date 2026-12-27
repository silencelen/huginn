package com.silencelen.huginn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.InternalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val ABOVE = 30

/** How far up from the edge "Back to bottom" reaches, in dp. */
private const val PILL = 42

/** A message that waits its turn is opened for editing at the end of its conversation: Save is there to be pressed. */
@OptIn(ExperimentalTestApi::class, InternalTestApi::class, InternalComposeUiApi::class)
class QueuedEditInViewTest {
    private var high by mutableStateOf(500)
    private var dense = 1f
    private val list = mutableStateOf(LazyListState())
    /** What the pill reads. */
    private var follow = Follow.State()

    /** The end of Save, counted from the list's lower edge down, in dp. */
    private fun ComposeUiTest.save(): Int = onNodeWithText("Save", useUnmergedTree = true).fetchSemanticsNode().run { ((positionInRoot.y + size.height) / dense).toInt() - high }

    private fun ComposeUiTest.frames(n: Int) = repeat(n) { mainClock.advanceTimeByFrame() }

    /** The keyboard comes, as fast as a phone's. */
    private fun ComposeUiTest.keyboard() { repeat(16) { high -= 16; frames(1) }; frames(60) }

    /** @param waiting how many messages wait, of which the one at [which] is opened */
    private fun edited(waiting: Int, which: Int = 0, density: Float = 1f, test: ComposeUiTest.() -> Unit) {
        high = 500
        dense = density
        // As a phone and a desktop run it: an effect waits for its turn.
        runInternalSkikoComposeUiTest((411 * density).toInt() + 1, (500 * density).toInt() + 1, Density(density), EmptyCoroutineContext, null, StandardTestDispatcher()) {
            mainClock.autoAdvance = false
            val list = LazyListState().also { this@QueuedEditInViewTest.list.value = it }
            val queue = CcQueue(certain = true, items = List(waiting) { CcQueueItem(id = "aaaaaaaaaaa$it", text = "Message $it\nof two lines", at = 1_000_000L, editable = true) })
            setContent {
                HuginnTheme(darkTheme = true) {
                    val host = rememberQueuedMessages(
                        key = "w1", chat = false, onDelete = { QueueEditResult(ok = true) }, onEdit = { _, _ -> QueueEditResult(ok = true) },
                        polled = remember { mutableStateOf<CcQueue?>(queue) },
                    )
                    val rows = QueuedEdits.withQueued(emptyList(), host.queue)
                    CompositionLocalProvider(LocalQueuedMessages provides host) {
                        Column(Modifier.size(411.dp, 500.dp)) {
                            Box(Modifier.height(high.dp).fillMaxWidth()) {
                                follow = FollowNewest(list, itemCount = ABOVE + rows.size, revision = 0, key = 0)
                                // As a session on the phone has it.
                                LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    items(ABOVE) { Box(Modifier.fillMaxWidth().height(30.dp)) }
                                    items(rows.size) { TranscriptEventItem(rows[it], onCopy = {}) }
                                    item { QueuedEditNotes(host, onCopy = {}) }
                                }
                            }
                        }
                    }
                }
            }
            frames(200)
            onAllNodesWithText("Edit", useUnmergedTree = true)[which].performTouchInput { click() }
            frames(60)
            test()
        }
    }

    @Test
    fun `save is in view when it is opened, and stays there when the keyboard comes`() {
        val wrong = mutableListOf<String>()
        for (density in listOf(1f, 2.625f)) for ((waiting, which) in listOf(1 to 0, 2 to 0, 2 to 1, 3 to 0, 3 to 1)) for (n in listOf(4, 20)) edited(waiting, which, density) {
            val what = "message ${which + 1} of $waiting at density $density"
            if (save() > 0) wrong += "$what is opened: Save ends ${save()} dp under the edge"
            onNode(hasSetTextAction()).performTouchInput { click() }
            frames(n)
            keyboard()
            if (save() !in -high + 20..0) wrong += "$what, the keyboard $n frames after a tap into the words: Save ends ${save()} dp under the edge"
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `a line more in it leaves save in view`() = edited(2) {
        onNode(hasSetTextAction()).performTouchInput { click() }
        frames(20)
        keyboard()
        onNode(hasSetTextAction()).performTextInput("\nand one\nand another\nand a third")
        frames(60)
        assertTrue(save() in -high + 20..0, "Save ends ${save()} dp under the edge")
    }

    @Test
    fun `line by line nothing comes to lie over the buttons`() {
        val wrong = mutableListOf<String>()
        for (density in listOf(1f, 2.625f, 3.5f)) for (waiting in 1..2) edited(waiting, 0, density) {
            onNode(hasSetTextAction()).performTouchInput { click() }
            frames(20)
            keyboard()
            for (line in 1..3) {
                onNode(hasSetTextAction()).performTextInput("\nmore")
                frames(60)
                val what = "line $line, 1 of $waiting at density $density"
                if (save() !in -high + 20..0) wrong += "$what: Save ends ${save()} dp under the edge"
                // To another message under it there is a way back, and that floats right over the edge.
                if (follow.away && (waiting == 1 || save() > -PILL)) wrong += "$what: the pill is up, and Save ends ${save()} dp under the edge"
            }
        }
        assertEquals(emptyList(), wrong)
    }

    @Test
    fun `whoever does not write in it and scrolls on is left there, whatever comes`() = edited(2) {
        val before = save()
        runOnUiThread { list.value.dispatchRawDelta(-90f) }
        frames(60)
        val at = list.value.firstVisibleItemIndex to list.value.firstVisibleItemScrollOffset
        assertTrue(save() > before + 60)
        keyboard()
        assertEquals(at, list.value.firstVisibleItemIndex to list.value.firstVisibleItemScrollOffset)
    }

    @Test
    fun `whoever scrolls it out of view is left there`() = edited(2) {
        onNode(hasSetTextAction()).performTouchInput { click() }
        frames(20)
        keyboard()
        val before = save()
        runOnUiThread { list.value.dispatchRawDelta(-90f) }
        frames(60)
        assertTrue(save() > before + 60, "it came back by itself: ${save()} dp, and $before before")
    }
}
